package myau.util.perf;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityItemFrame;
import net.minecraft.entity.item.EntityPainting;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBanner;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEnchantmentTable;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.tileentity.TileEntitySkull;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.Vec3;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Occlusion culling for entities and tile entities, in the spirit of the EntityCulling mod:
 * objects completely hidden behind opaque blocks are not drawn at all.
 * <p>
 * A daemon thread casts voxel rays (Amanatides &amp; Woo) from the camera to the centre and the
 * eight corners of each candidate's box. If every ray hits an opaque cube on the way, the object
 * is hidden. Each round publishes a fresh, immutable identity set of hidden objects; render hooks
 * only test membership. Nothing is added to Entity or TileEntity, so the inject edition (which
 * cannot change class shapes) works the same.
 * <p>
 * Everything uncertain counts as visible: unloaded chunks, rays longer than the render distance,
 * concurrent-modification exceptions while reading the world, a camera inside an opaque block,
 * and results from a round whose camera position is too far from the current one.
 * Players are never candidates (ESP, Chams and name tags rely on them being drawn).
 */
public final class OcclusionCuller {
    private OcclusionCuller() { }

    private static final Minecraft mc = Minecraft.getMinecraft();
    /** Objects this close to the camera are always drawn. */
    private static final double NEAR = 3.0;
    /** A result is used only while the camera stays this close to where it was computed. */
    private static final double STALE = 0.75;
    /** How far the boxes are grown before the rays are cast (blocks). */
    private static final double ENTITY_GROW = 0.5;

    /** Main-thread candidate list, rebuilt every tick. */
    private static final class Snapshot {
        final WorldClient world;
        final Entity[] entities;
        final TileEntity[] tiles;
        final double maxDistance;

        Snapshot(WorldClient world, Entity[] entities, TileEntity[] tiles, double maxDistance) {
            this.world = world;
            this.entities = entities;
            this.tiles = tiles;
            this.maxDistance = maxDistance;
        }
    }

    /** One round's verdict. */
    private static final class Result {
        final Set<Object> hidden;
        final double camX, camY, camZ;
        final WorldClient world;

        Result(Set<Object> hidden, double camX, double camY, double camZ, WorldClient world) {
            this.hidden = hidden;
            this.camX = camX;
            this.camY = camY;
            this.camZ = camZ;
            this.world = world;
        }
    }

    private static final Result EMPTY = new Result(Collections.<Object>emptySet(), 0, 0, 0, null);

    private static volatile Snapshot snapshot;
    private static volatile Result result = EMPTY;
    private static volatile double camX, camY, camZ;
    private static volatile boolean cameraKnown, cameraBlocked;
    private static volatile boolean running;
    /** Whether hooks may skip drawing; false while stopped. */
    private static volatile boolean active;
    /** Bumped on every start, so a thread left over from a quick stop/start exits. */
    private static volatile int generation;
    private static Thread thread;

    // ── Lifecycle (main thread) ──────────────────────────────────────────────────────────

    public static synchronized void start() {
        if (running) return;
        result = EMPTY;
        running = true;
        final int gen = ++generation;
        thread = new Thread(() -> loop(gen), "BetterMyau-Culling");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        thread.start();
        active = true;
    }

    public static synchronized void stop() {
        active = false;
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
        reset();
    }

    /** Forget every candidate and verdict (world change, module off). */
    public static void reset() {
        snapshot = null;
        result = EMPTY;
        cameraKnown = false;
    }

    public static boolean isRunning() {
        return running;
    }

    /**
     * Rebuilds the candidate list. Called every client tick: the loaded lists only change during
     * ticks, so the culling thread never touches them directly.
     */
    public static void publishCandidates(boolean tiles) {
        WorldClient world = mc.theWorld;
        if (world == null) {
            reset();
            return;
        }
        Entity view = mc.getRenderViewEntity();
        List<Entity> loaded = world.loadedEntityList;
        Entity[] entities = new Entity[loaded.size()];
        int n = 0;
        for (int i = 0; i < loaded.size(); i++) {
            Entity e = loaded.get(i);
            if (isCandidate(e, view)) entities[n++] = e;
        }
        if (n != entities.length) entities = java.util.Arrays.copyOf(entities, n);

        TileEntity[] tileArray = new TileEntity[0];
        if (tiles) {
            List<TileEntity> loadedTiles = world.loadedTileEntityList;
            tileArray = new TileEntity[loadedTiles.size()];
            int m = 0;
            for (int i = 0; i < loadedTiles.size(); i++) {
                TileEntity te = loadedTiles.get(i);
                if (isCandidate(te)) tileArray[m++] = te;
            }
            if (m != tileArray.length) tileArray = java.util.Arrays.copyOf(tileArray, m);
        }
        double max = Math.max(2, mc.gameSettings.renderDistanceChunks) * 16.0 + 16.0;
        snapshot = new Snapshot(world, entities, tileArray, max);
    }

    /** The real camera position for this frame (third person included). */
    public static void publishCamera() {
        WorldClient world = mc.theWorld;
        if (world == null) return;
        RenderManager rm = mc.getRenderManager();
        Vec3 offset = ActiveRenderInfo.getPosition();
        double x = rm.viewerPosX + offset.xCoord, y = rm.viewerPosY + offset.yCoord, z = rm.viewerPosZ + offset.zCoord;
        boolean blocked;
        try {
            Block block = world.getBlockState(new BlockPos(x, y, z)).getBlock();
            blocked = block.isOpaqueCube();
        } catch (RuntimeException e) {
            blocked = true;
        }
        camX = x;
        camY = y;
        camZ = z;
        cameraBlocked = blocked || (mc.thePlayer != null && mc.thePlayer.isSpectator());
        cameraKnown = true;
    }

    private static boolean isCandidate(Entity e, Entity view) {
        if (e == null || e == view || e instanceof EntityPlayer) return false;
        if (e.riddenByEntity != null || e.ridingEntity != null) return false;
        if (e instanceof EntityLivingBase) return true;
        if (e instanceof EntityItem || e instanceof EntityXPOrb || e instanceof EntityItemFrame || e instanceof EntityPainting) {
            // Plain entities show their name only when it is custom and always shown; keep those.
            return !(e.hasCustomName() && e.getAlwaysRenderNameTagForRender());
        }
        return false;
    }

    private static boolean isCandidate(TileEntity te) {
        // Beacons are left out on purpose: their beam is visible far above a hidden base.
        return te != null && te.hasWorldObj() && (te instanceof TileEntityChest || te instanceof TileEntityEnderChest
                || te instanceof TileEntitySign || te instanceof TileEntitySkull || te instanceof TileEntityBanner
                || te instanceof TileEntityEnchantmentTable);
    }

    // ── Queries (render thread) ──────────────────────────────────────────────────────────

    /** Whether the entity was found completely hidden (always false while inactive). */
    public static boolean isCulled(Entity entity) {
        return usable() && result.hidden.contains(entity);
    }

    /** Whether the tile entity was found completely hidden (always false while inactive). */
    public static boolean isCulled(TileEntity tile) {
        if (tile == null || !tile.hasWorldObj()) return false;
        return usable() && result.hidden.contains(tile);
    }

    private static boolean usable() {
        if (!active || !cameraKnown || cameraBlocked || RenderTracker.maskPass || RenderTracker.cameraInOpaque) return false;
        Result r = result;
        if (r.hidden.isEmpty() || r.world != mc.theWorld) return false;
        double dx = camX - r.camX, dy = camY - r.camY, dz = camZ - r.camZ;
        return dx * dx + dy * dy + dz * dz <= STALE * STALE;
    }

    // ── Culling thread ───────────────────────────────────────────────────────────────────

    private static void loop(int gen) {
        double lastX = Double.NaN, lastY = 0, lastZ = 0;
        while (running && gen == generation) {
            boolean moved = true;
            try {
                Snapshot s = snapshot;
                if (s != null && cameraKnown && !cameraBlocked) {
                    double x = camX, y = camY, z = camZ;
                    moved = Double.isNaN(lastX) || Math.abs(x - lastX) + Math.abs(y - lastY) + Math.abs(z - lastZ) > 0.01;
                    lastX = x;
                    lastY = y;
                    lastZ = z;
                    result = round(s, x, y, z);
                }
            } catch (Throwable t) {
                // A world read raced the main thread: drop this round, everything stays drawn.
                result = EMPTY;
            }
            try {
                Thread.sleep(moved ? 4L : 10L);
            } catch (InterruptedException e) {
                if (!running || gen != generation) break;
            }
        }
    }

    private static Result round(Snapshot s, double cx, double cy, double cz) {
        Map<Object, Boolean> hidden = new IdentityHashMap<>();
        Rays rays = new Rays(s.world, cx, cy, cz, s.maxDistance);
        for (Entity e : s.entities) {
            if (!running) break;
            AxisAlignedBB bb = e.getEntityBoundingBox();
            if (bb == null) continue;
            if (hiddenBox(rays, bb.minX - ENTITY_GROW, bb.minY - ENTITY_GROW, bb.minZ - ENTITY_GROW,
                    bb.maxX + ENTITY_GROW, bb.maxY + ENTITY_GROW, bb.maxZ + ENTITY_GROW)) {
                hidden.put(e, Boolean.TRUE);
            }
        }
        for (TileEntity te : s.tiles) {
            if (!running) break;
            BlockPos p = te.getPos();
            if (p == null) continue;
            double x0 = p.getX(), y0 = p.getY(), z0 = p.getZ(), x1 = x0 + 1, y1 = y0 + 1, z1 = z0 + 1;
            if (te instanceof TileEntityChest) {
                TileEntityChest chest = (TileEntityChest) te;
                // The half that draws a double chest draws its neighbour too.
                if (chest.adjacentChestXPos != null) x1 += 1;
                if (chest.adjacentChestZPos != null) z1 += 1;
                if (chest.adjacentChestXNeg != null) x0 -= 1;
                if (chest.adjacentChestZNeg != null) z0 -= 1;
            } else if (te instanceof TileEntityBanner) {
                // Standing banners are two blocks tall, wall banners hang into the block below.
                y0 -= 1;
                y1 += 1;
            }
            // Inset a little so the end points sit inside the object's own blocks.
            if (hiddenBox(rays, x0 + 0.05, y0 + 0.05, z0 + 0.05, x1 - 0.05, y1 - 0.05, z1 - 0.05)) {
                hidden.put(te, Boolean.TRUE);
            }
        }
        Set<Object> set = hidden.isEmpty() ? Collections.<Object>emptySet() : Collections.unmodifiableSet(hidden.keySet());
        return new Result(set, cx, cy, cz, s.world);
    }

    /** True only if every ray to the box's centre and corners is blocked. */
    private static boolean hiddenBox(Rays rays, double x0, double y0, double z0, double x1, double y1, double z1) {
        double mx = (x0 + x1) * 0.5, my = (y0 + y1) * 0.5, mz = (z0 + z1) * 0.5;
        // Near the camera, or the camera inside the box: always drawn.
        double nx = Math.max(x0, Math.min(rays.sx, x1)) - rays.sx;
        double ny = Math.max(y0, Math.min(rays.sy, y1)) - rays.sy;
        double nz = Math.max(z0, Math.min(rays.sz, z1)) - rays.sz;
        if (nx * nx + ny * ny + nz * nz < NEAR * NEAR) return false;
        double dx = mx - rays.sx, dy = my - rays.sy, dz = mz - rays.sz;
        if (dx * dx + dy * dy + dz * dz > rays.maxDistance * rays.maxDistance) return false;

        if (rays.clear(mx, my, mz)) return false;
        if (rays.clear(x0, y0, z0)) return false;
        if (rays.clear(x1, y0, z0)) return false;
        if (rays.clear(x0, y1, z0)) return false;
        if (rays.clear(x1, y1, z0)) return false;
        if (rays.clear(x0, y0, z1)) return false;
        if (rays.clear(x1, y0, z1)) return false;
        if (rays.clear(x0, y1, z1)) return false;
        return !rays.clear(x1, y1, z1);
    }

    /** Voxel ray caster with a one-chunk cache; unknown terrain counts as clear. */
    private static final class Rays {
        final WorldClient world;
        final IChunkProvider provider;
        final double sx, sy, sz, maxDistance;
        private int cachedX = Integer.MIN_VALUE, cachedZ = Integer.MIN_VALUE;
        private Chunk cached;
        private boolean cachedLoaded;

        Rays(WorldClient world, double sx, double sy, double sz, double maxDistance) {
            this.world = world;
            this.provider = world.getChunkProvider();
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.maxDistance = maxDistance;
        }

        /**
         * Whether nothing opaque lies between the camera and the point. The camera's own block
         * and the point's own block are not tested.
         */
        boolean clear(double ex, double ey, double ez) {
            int x = floor(sx), y = floor(sy), z = floor(sz);
            int endX = floor(ex), endY = floor(ey), endZ = floor(ez);
            double dx = ex - sx, dy = ey - sy, dz = ez - sz;
            int stepX = dx > 0 ? 1 : dx < 0 ? -1 : 0;
            int stepY = dy > 0 ? 1 : dy < 0 ? -1 : 0;
            int stepZ = dz > 0 ? 1 : dz < 0 ? -1 : 0;
            double tDeltaX = stepX != 0 ? Math.abs(1.0 / dx) : Double.MAX_VALUE;
            double tDeltaY = stepY != 0 ? Math.abs(1.0 / dy) : Double.MAX_VALUE;
            double tDeltaZ = stepZ != 0 ? Math.abs(1.0 / dz) : Double.MAX_VALUE;
            double tMaxX = stepX > 0 ? (x + 1 - sx) * tDeltaX : stepX < 0 ? (sx - x) * tDeltaX : Double.MAX_VALUE;
            double tMaxY = stepY > 0 ? (y + 1 - sy) * tDeltaY : stepY < 0 ? (sy - y) * tDeltaY : Double.MAX_VALUE;
            double tMaxZ = stepZ > 0 ? (z + 1 - sz) * tDeltaZ : stepZ < 0 ? (sz - z) * tDeltaZ : Double.MAX_VALUE;
            int steps = Math.abs(endX - x) + Math.abs(endY - y) + Math.abs(endZ - z);
            for (int i = 0; i < steps; i++) {
                if (tMaxX < tMaxY) {
                    if (tMaxX < tMaxZ) {
                        x += stepX;
                        tMaxX += tDeltaX;
                    } else {
                        z += stepZ;
                        tMaxZ += tDeltaZ;
                    }
                } else if (tMaxY < tMaxZ) {
                    y += stepY;
                    tMaxY += tDeltaY;
                } else {
                    z += stepZ;
                    tMaxZ += tDeltaZ;
                }
                if (x == endX && y == endY && z == endZ) return true;
                int opaque = opaque(x, y, z);
                if (opaque < 0) return true;  // unknown terrain: assume visible
                if (opaque > 0) return false;
            }
            return true;
        }

        /** 1 opaque, 0 not, -1 unknown. */
        private int opaque(int x, int y, int z) {
            if (y < 0 || y > 255) return 0;
            int cx = x >> 4, cz = z >> 4;
            if (cx != cachedX || cz != cachedZ) {
                cachedX = cx;
                cachedZ = cz;
                cachedLoaded = provider.chunkExists(cx, cz);
                cached = cachedLoaded ? world.getChunkFromChunkCoords(cx, cz) : null;
            }
            if (!cachedLoaded || cached == null || cached.isEmpty()) return -1;
            Block block = cached.getBlock(x & 15, y, z & 15);
            return block != null && block.isOpaqueCube() ? 1 : 0;
        }

        private static int floor(double v) {
            int i = (int) v;
            return v < i ? i - 1 : i;
        }
    }

    /** For logs: how many objects the last round hid. */
    public static int hiddenCount() {
        return result.hidden.size();
    }
}
