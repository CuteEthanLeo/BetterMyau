package myau.module.modules;

import myau.event.EventTarget;
import myau.event.types.EventType;
import myau.events.LoadWorldEvent;
import myau.events.TickEvent;
import myau.management.RotationState;
import myau.module.Module;
import myau.property.properties.BooleanProperty;
import myau.property.properties.FloatProperty;
import myau.property.properties.IntProperty;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Capes as soft cloth. Each player wearing a cape gets a chain of points hanging from the
 * shoulders, simulated once per tick with Verlet integration: gravity, air drag (so the cape trails
 * when you run and lifts when you fall), a little flutter in the wind of your own motion, fixed
 * segment lengths, and the back (plus the chestplate, and the forward lean when sneaking) as a
 * surface it cannot pass through.
 *
 * <p>The chain is kept in the player model's own coordinates, so {@code MixinLayerCapeWavey} can
 * draw it wherever the model is drawn (the world, the inventory preview) as a strip of segments
 * that slice the ordinary 64x32 cape texture: outer face, inner face, both edges and the hem.
 */
public class WaveyCape extends Module {
    private static WaveyCape instance;

    /** Model pixels to blocks (the model's 1/16 times the player renderer's 0.9375). */
    private static final double PIXEL = 0.0625 * 0.9375;
    private static final double MODEL_Y = 1.5078125;
    private static final double CAPE_LENGTH = 16.0, CAPE_HALF_WIDTH = 5.0, HALF_THICKNESS = 0.5;
    private static final float SNEAK_LEAN = 0.5F;
    private static final long FORGET_NANOS = 3_000_000_000L;
    private static final int ITERATIONS = 4;

    public final IntProperty segments = new IntProperty("segments", 16, 8, 24);
    public final FloatProperty gravity = new FloatProperty("gravity", 1.0F, 0.2F, 2.0F);
    public final FloatProperty wind = new FloatProperty("wind", 1.0F, 0.0F, 2.0F);
    public final BooleanProperty selfOnly = new BooleanProperty("self-only", false);

    private static final class Chain {
        final int count;
        /** World positions (x, y, z interleaved) now and one tick ago: the Verlet state. */
        final double[] world, worldPrev;
        /** The same points in model pixels after the last two ticks, for drawing. */
        final float[] model, modelPrev;
        long lastDrawn;
        double lastX, lastY, lastZ;
        boolean fresh = true;

        Chain(int segments) {
            this.count = segments + 1;
            this.world = new double[this.count * 3];
            this.worldPrev = new double[this.count * 3];
            this.model = new float[this.count * 3];
            this.modelPrev = new float[this.count * 3];
        }
    }

    /** Body frame of one player for one tick: converts model pixels to world and back. */
    private static final class Frame {
        double x, y, z, rightX, rightZ, backX, backZ;

        void set(Entity player, float yawDegrees) {
            double yaw = Math.toRadians(yawDegrees);
            this.x = player.posX;
            this.y = player.posY;
            this.z = player.posZ;
            // Model +X and +Z in the world (the renderer turns the model by 180 - yaw and mirrors X/Y).
            this.rightX = Math.cos(yaw);
            this.rightZ = Math.sin(yaw);
            this.backX = Math.sin(yaw);
            this.backZ = -Math.cos(yaw);
        }

        void toWorld(double mx, double my, double mz, double[] out, int at) {
            out[at] = this.x + (this.rightX * mx + this.backX * mz) * PIXEL;
            out[at + 1] = this.y - (my * 0.0625 - MODEL_Y) * 0.9375;
            out[at + 2] = this.z + (this.rightZ * mx + this.backZ * mz) * PIXEL;
        }

        void toModel(double[] in, int at, double[] out) {
            double dx = in[at] - this.x, dy = in[at + 1] - this.y, dz = in[at + 2] - this.z;
            out[0] = (dx * this.rightX + dz * this.rightZ) / PIXEL;
            out[1] = (-dy / 0.9375 + MODEL_Y) / 0.0625;
            out[2] = (dx * this.backX + dz * this.backZ) / PIXEL;
        }
    }

    private final Map<Integer, Chain> chains = new HashMap<>();
    private final Frame frame = new Frame();
    private final double[] scratch = new double[3];
    /** Drawing scratch, big enough for the longest chain. Render thread only. */
    private final float[] points = new float[25 * 3], normals = new float[25 * 3];
    private int ticks;

    public WaveyCape() {
        super("WaveyCape", false);
        instance = this;
    }

    /** The module when it is on and applies to {@code player}, else null. */
    public static WaveyCape active(AbstractClientPlayer player) {
        WaveyCape self = instance;
        if (self == null || !self.isEnabled()) return null;
        if (self.selfOnly.getValue() && !(player instanceof EntityPlayerSP)) return null;
        return self;
    }

    private static float yawOf(AbstractClientPlayer player) {
        // The local player's body is drawn with the silent-rotation yaw (MixinRenderManager); follow it.
        if (player instanceof EntityPlayerSP && RotationState.isRotated(1)) return RotationState.getRenderYawOffset();
        return player.renderYawOffset;
    }

    private static boolean chestplate(AbstractClientPlayer player) {
        return player.getCurrentArmor(2) != null;
    }

    /** Where the top edge of the cape sits, in model pixels: on the back, or the leaning back when sneaking. */
    private static void anchor(boolean sneaking, boolean chest, double[] out) {
        double depth = 2.0 + HALF_THICKNESS + (chest ? 1.0 : 0.0);
        if (sneaking) {
            out[0] = 0.0;
            out[1] = -depth * Math.sin(SNEAK_LEAN);
            out[2] = depth * Math.cos(SNEAK_LEAN);
        } else {
            out[0] = 0.0;
            out[1] = 0.0;
            out[2] = depth;
        }
    }

    @EventTarget
    public void onTick(TickEvent event) {
        if (!this.isEnabled() || event.getType() != EventType.POST || mc.theWorld == null) return;
        this.ticks++;
        if (this.chains.isEmpty()) return;
        long now = System.nanoTime();
        Iterator<Map.Entry<Integer, Chain>> iterator = this.chains.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Integer, Chain> entry = iterator.next();
            Entity entity = mc.theWorld.getEntityByID(entry.getKey());
            Chain chain = entry.getValue();
            if (!(entity instanceof AbstractClientPlayer) || entity.isDead || now - chain.lastDrawn > FORGET_NANOS
                    || chain.count != this.segments.getValue() + 1) {
                iterator.remove();
                continue;
            }
            this.step((AbstractClientPlayer) entity, chain);
        }
    }

    private void step(AbstractClientPlayer player, Chain chain) {
        boolean sneaking = player.isSneaking(), chest = chestplate(player);
        this.frame.set(player, yawOf(player));
        int count = chain.count;
        double length = CAPE_LENGTH / (count - 1);
        double segmentWorld = length * PIXEL;
        double[] world = chain.world, prev = chain.worldPrev;

        anchor(sneaking, chest, this.scratch);
        double ax = this.scratch[0], ay = this.scratch[1], az = this.scratch[2];

        // A teleport or a brand new chain: hang straight down from the shoulders.
        double moved = (player.posX - chain.lastX) * (player.posX - chain.lastX)
                + (player.posY - chain.lastY) * (player.posY - chain.lastY)
                + (player.posZ - chain.lastZ) * (player.posZ - chain.lastZ);
        if (chain.fresh || moved > 16.0) {
            for (int i = 0; i < count; i++) {
                this.frame.toWorld(ax, ay + i * length, az, world, i * 3);
                System.arraycopy(world, i * 3, prev, i * 3, 3);
            }
            chain.fresh = false;
        }
        chain.lastX = player.posX;
        chain.lastY = player.posY;
        chain.lastZ = player.posZ;

        double g = 0.032 * this.gravity.getValue();
        double windStrength = this.wind.getValue();
        double vx = player.posX - player.prevPosX, vz = player.posZ - player.prevPosZ;
        double speed = Math.sqrt(vx * vx + vz * vz);
        double flutter = Math.min(speed / 0.28, 1.2) * windStrength;
        double time = this.ticks + player.getEntityId() * 3.7;

        this.frame.toWorld(ax, ay, az, world, 0);
        System.arraycopy(world, 0, prev, 0, 3);
        for (int i = 1; i < count; i++) {
            int at = i * 3;
            double share = (double) i / (count - 1);
            double nx = world[at] + (world[at] - prev[at]) * 0.87 - vx * 0.08 * windStrength;
            double ny = world[at + 1] + (world[at + 1] - prev[at + 1]) * 0.87 - g;
            double nz = world[at + 2] + (world[at + 2] - prev[at + 2]) * 0.87 - vz * 0.08 * windStrength;
            if (flutter > 0.01) {
                // A slow travelling ripple, stronger towards the hem.
                double wave = Math.sin(time * 0.9 - i * 0.75) * 0.012 * flutter * share;
                double side = Math.sin(time * 0.55 + i * 0.4) * 0.006 * flutter * share;
                ny += wave;
                nx += this.frame.rightX * side;
                nz += this.frame.rightZ * side;
            }
            prev[at] = world[at];
            prev[at + 1] = world[at + 1];
            prev[at + 2] = world[at + 2];
            world[at] = nx;
            world[at + 1] = ny;
            world[at + 2] = nz;
        }

        double leanSin = sneaking ? Math.sin(SNEAK_LEAN) : 0.0, leanCos = sneaking ? Math.cos(SNEAK_LEAN) : 1.0;
        double surface = 2.0 + HALF_THICKNESS + (chest ? 1.0 : 0.0);
        for (int pass = 0; pass < ITERATIONS; pass++) {
            for (int i = 1; i < count; i++) {
                int a = (i - 1) * 3, b = i * 3;
                double dx = world[b] - world[a], dy = world[b + 1] - world[a + 1], dz = world[b + 2] - world[a + 2];
                double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (distance < 1.0E-6) continue;
                double error = (distance - segmentWorld) / distance;
                if (i == 1) {
                    world[b] -= dx * error;
                    world[b + 1] -= dy * error;
                    world[b + 2] -= dz * error;
                } else {
                    world[a] += dx * error * 0.5;
                    world[a + 1] += dy * error * 0.5;
                    world[a + 2] += dz * error * 0.5;
                    world[b] -= dx * error * 0.5;
                    world[b + 1] -= dy * error * 0.5;
                    world[b + 2] -= dz * error * 0.5;
                }
            }
            // Keep the cloth behind the back, below the shoulders and roughly behind the body.
            for (int i = 1; i < count; i++) {
                this.frame.toModel(world, i * 3, this.scratch);
                double mx = this.scratch[0], my = this.scratch[1], mz = this.scratch[2];
                double depth = -leanSin * my + leanCos * mz;
                boolean changed = false;
                if (depth < surface) {
                    double push = surface - depth;
                    my += -leanSin * push;
                    mz += leanCos * push;
                    changed = true;
                }
                if (my < ay - 1.0) {
                    my = ay - 1.0;
                    changed = true;
                }
                if (Math.abs(mx) > 4.0) {
                    mx = Math.signum(mx) * 4.0;
                    changed = true;
                }
                if (changed) this.frame.toWorld(mx, my, mz, world, i * 3);
            }
        }

        // A few relaxation passes cannot hold 16 links against gravity and the running wind: the
        // chain stretched to two or three cape lengths. Walk it from the shoulders and put every
        // point back at exactly one segment from the one before, so the cloth never grows.
        for (int i = 1; i < count; i++) {
            int a = (i - 1) * 3, b = i * 3;
            double dx = world[b] - world[a], dy = world[b + 1] - world[a + 1], dz = world[b + 2] - world[a + 2];
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (distance < 1.0E-6) {
                // Collapsed onto its neighbour: hang it straight down.
                dx = 0;
                dy = -1;
                dz = 0;
                distance = 1;
            }
            double k = segmentWorld / distance;
            world[b] = world[a] + dx * k;
            world[b + 1] = world[a + 1] + dy * k;
            world[b + 2] = world[a + 2] + dz * k;
        }

        System.arraycopy(chain.model, 0, chain.modelPrev, 0, chain.model.length);
        for (int i = 0; i < count; i++) {
            this.frame.toModel(world, i * 3, this.scratch);
            chain.model[i * 3] = (float) this.scratch[0];
            chain.model[i * 3 + 1] = (float) this.scratch[1];
            chain.model[i * 3 + 2] = (float) this.scratch[2];
        }
    }

    /**
     * Draws {@code player}'s cape as cloth in the current (model) matrix. Returns false when there is
     * nothing to draw yet, so the caller can leave the vanilla cape in place for that frame.
     */
    public boolean render(AbstractClientPlayer player, ResourceLocation texture, float partialTicks) {
        int segments = this.segments.getValue();
        Chain chain = this.chains.get(player.getEntityId());
        if (chain == null || chain.count != segments + 1) {
            chain = new Chain(segments);
            this.chains.put(player.getEntityId(), chain);
            this.step(player, chain);
            System.arraycopy(chain.model, 0, chain.modelPrev, 0, chain.model.length);
        }
        chain.lastDrawn = System.nanoTime();

        int count = chain.count;
        float[] points = this.points, normals = this.normals;
        anchor(player.isSneaking(), chestplate(player), this.scratch);
        points[0] = (float) this.scratch[0];
        points[1] = (float) this.scratch[1];
        points[2] = (float) this.scratch[2];
        for (int i = 3; i < count * 3; i++) {
            points[i] = chain.modelPrev[i] + (chain.model[i] - chain.modelPrev[i]) * partialTicks;
        }
        // Outward normal of the cloth at each point (perpendicular to the chain, across the width).
        for (int i = 0; i < count; i++) {
            int a = Math.max(i - 1, 0) * 3, b = Math.min(i + 1, count - 1) * 3;
            float ty = points[b + 1] - points[a + 1], tz = points[b + 2] - points[a + 2];
            float ny = -tz, nz = ty;
            float length = (float) Math.sqrt(ny * ny + nz * nz);
            if (length < 1.0E-4F) {
                ny = 0.0F;
                nz = 1.0F;
            } else {
                ny /= length;
                nz /= length;
            }
            normals[i * 3 + 1] = ny;
            normals[i * 3 + 2] = nz;
        }

        mc.getTextureManager().bindTexture(texture);
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        Tessellator tessellator = Tessellator.getInstance();
        WorldRenderer buffer = tessellator.getWorldRenderer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_NORMAL);
        float half = (float) HALF_THICKNESS, width = (float) CAPE_HALF_WIDTH;
        for (int i = 0; i < count - 1; i++) {
            int a = i * 3, b = (i + 1) * 3;
            float v0 = (float) (1.0 + CAPE_LENGTH * i / (count - 1)) / 32.0F;
            float v1 = (float) (1.0 + CAPE_LENGTH * (i + 1) / (count - 1)) / 32.0F;
            float ax = points[a], ay = points[a + 1], az = points[a + 2];
            float bx = points[b], by = points[b + 1], bz = points[b + 2];
            float any = normals[a + 1], anz = normals[a + 2], bny = normals[b + 1], bnz = normals[b + 2];
            // Outer face (u 1..11): model +X edge is u 1.
            vertex(buffer, ax + width, ay + any * half, az + anz * half, 1, v0, 0, any, anz);
            vertex(buffer, ax - width, ay + any * half, az + anz * half, 11, v0, 0, any, anz);
            vertex(buffer, bx - width, by + bny * half, bz + bnz * half, 11, v1, 0, bny, bnz);
            vertex(buffer, bx + width, by + bny * half, bz + bnz * half, 1, v1, 0, bny, bnz);
            // Inner face (u 12..22): model +X edge is u 22.
            vertex(buffer, ax + width, ay - any * half, az - anz * half, 22, v0, 0, -any, -anz);
            vertex(buffer, bx + width, by - bny * half, bz - bnz * half, 22, v1, 0, -bny, -bnz);
            vertex(buffer, bx - width, by - bny * half, bz - bnz * half, 12, v1, 0, -bny, -bnz);
            vertex(buffer, ax - width, ay - any * half, az - anz * half, 12, v0, 0, -any, -anz);
            // Edges: +X side u 0..1, -X side u 11..12 (outer to inner).
            vertex(buffer, ax + width, ay + any * half, az + anz * half, 1, v0, 1, 0, 0);
            vertex(buffer, bx + width, by + bny * half, bz + bnz * half, 1, v1, 1, 0, 0);
            vertex(buffer, bx + width, by - bny * half, bz - bnz * half, 0, v1, 1, 0, 0);
            vertex(buffer, ax + width, ay - any * half, az - anz * half, 0, v0, 1, 0, 0);
            vertex(buffer, ax - width, ay + any * half, az + anz * half, 11, v0, -1, 0, 0);
            vertex(buffer, ax - width, ay - any * half, az - anz * half, 12, v0, -1, 0, 0);
            vertex(buffer, bx - width, by - bny * half, bz - bnz * half, 12, v1, -1, 0, 0);
            vertex(buffer, bx - width, by + bny * half, bz + bnz * half, 11, v1, -1, 0, 0);
        }
        // Top and bottom hems.
        int top = 0, end = (count - 1) * 3;
        hem(buffer, points, normals, top, half, width, 1, 11, -1);
        hem(buffer, points, normals, end, half, width, 11, 21, 1);
        tessellator.draw();
        return true;
    }

    private static void hem(WorldRenderer buffer, float[] points, float[] normals, int at, float half, float width,
                            float uPlus, float uMinus, int facing) {
        float x = points[at], y = points[at + 1], z = points[at + 2], ny = normals[at + 1], nz = normals[at + 2];
        // Facing up (-Y in the model) at the top, down at the hem; roughly along the chain.
        float hy = facing, hz = 0.0F;
        float outer = 0.0F, inner = 1.0F / 32.0F;
        vertex(buffer, x + width, y + ny * half, z + nz * half, uPlus, outer, 0, hy, hz);
        vertex(buffer, x - width, y + ny * half, z + nz * half, uMinus, outer, 0, hy, hz);
        vertex(buffer, x - width, y - ny * half, z - nz * half, uMinus, inner, 0, hy, hz);
        vertex(buffer, x + width, y - ny * half, z - nz * half, uPlus, inner, 0, hy, hz);
    }

    /** One vertex: position in model pixels, u in cape-texture pixels (of 64), v already 0..1, and a normal. */
    private static void vertex(WorldRenderer buffer, float x, float y, float z, float u, float v, float nx, float ny, float nz) {
        buffer.pos(x * 0.0625, y * 0.0625, z * 0.0625).tex(u / 64.0F, v).normal(nx, ny, nz).endVertex();
    }

    @EventTarget
    public void onLoadWorld(LoadWorldEvent event) {
        this.chains.clear();
    }

    @Override
    public void onDisabled() {
        this.chains.clear();
    }
}
