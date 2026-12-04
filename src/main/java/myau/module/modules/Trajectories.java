package myau.module.modules;

import myau.event.EventTarget;
import myau.events.Render3DEvent;
import myau.mixin.IAccessorRenderManager;
import myau.module.Module;
import myau.util.RenderUtil;
import myau.property.properties.BooleanProperty;
import myau.property.properties.PercentProperty;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.item.*;
import net.minecraft.util.*;
import org.lwjgl.opengl.GL11;

import java.awt.*;
import java.util.ArrayList;

public class Trajectories extends Module {
    private static final Minecraft mc = Minecraft.getMinecraft();
    public final PercentProperty opacity = new PercentProperty("opacity", 100);
    public final BooleanProperty bow = new BooleanProperty("bow", true);
    public final BooleanProperty projectiles = new BooleanProperty("projectiles", false);
    public final BooleanProperty pearls = new BooleanProperty("pearls", true);

    public Trajectories() {
        super("Trajectories", false, true);
    }

    @EventTarget
    public void onRender3D(Render3DEvent event) {
        if (this.isEnabled() && mc.thePlayer.getHeldItem() != null && mc.gameSettings.thirdPersonView == 0) {
            Item item = mc.thePlayer.getHeldItem().getItem();
            RenderManager renderManager = mc.getRenderManager();
            boolean isBow = false;
            float velocityMultiplier = 1.5F;
            float drag = 0.99F;
            float gravity;
            float hitboxExpand;
            if (item instanceof ItemBow && this.bow.getValue()) {
                if (!mc.thePlayer.isUsingItem()) {
                    return;
                }
                isBow = true;
                gravity = 0.05F;
                hitboxExpand = 0.3F;
                float charge = (float) mc.thePlayer.getItemInUseDuration() / 20.0F;
                charge = (charge * charge + charge * 2.0F) / 3.0F;
                if (charge < 0.1F) {
                    return;
                }
                if (charge > 1.0F) {
                    charge = 1.0F;
                }
                velocityMultiplier = charge * 3.0F;
            } else if (item instanceof ItemFishingRod && this.projectiles.getValue()) {
                gravity = 0.04F;
                hitboxExpand = 0.25F;
                drag = 0.92F;
            } else if ((item instanceof ItemSnowball || item instanceof ItemEgg) && this.projectiles.getValue()) {
                gravity = 0.03F;
                hitboxExpand = 0.25F;
            } else {
                if (!(item instanceof ItemEnderPearl) || !this.pearls.getValue()) {
                    return;
                }
                gravity = 0.03F;
                hitboxExpand = 0.25F;
            }
            float yaw = mc.thePlayer.rotationYaw;
            float pitch = mc.thePlayer.rotationPitch;
            double renderX = ((IAccessorRenderManager) renderManager).getRenderPosX();
            double renderY = ((IAccessorRenderManager) renderManager).getRenderPosY();
            double renderZ = ((IAccessorRenderManager) renderManager).getRenderPosZ();
            long worldTime = mc.theWorld.getTotalWorldTime();
            // Same start, aim, projectile and game tick as last frame: the path cannot differ
            // (blocks and entities only move once per tick), so draw the stored one.
            if (!(this.cacheValid && this.cacheWorld == mc.theWorld && this.cacheTime == worldTime
                    && this.cacheX == renderX && this.cacheY == renderY && this.cacheZ == renderZ
                    && this.cacheYaw == yaw && this.cachePitch == pitch && this.cacheItem == item
                    && this.cacheVelocity == velocityMultiplier && this.cacheEye == mc.thePlayer.getEyeHeight())) {
                this.simulate(renderX, renderY, renderZ, yaw, pitch, isBow, velocityMultiplier, drag, gravity, hitboxExpand);
                this.cacheValid = true;
                this.cacheWorld = mc.theWorld;
                this.cacheTime = worldTime;
                this.cacheX = renderX;
                this.cacheY = renderY;
                this.cacheZ = renderZ;
                this.cacheYaw = yaw;
                this.cachePitch = pitch;
                this.cacheItem = item;
                this.cacheVelocity = velocityMultiplier;
                this.cacheEye = mc.thePlayer.getEyeHeight();
            }
            WorldRenderer worldRenderer = Tessellator.getInstance().getWorldRenderer();
            boolean hasHitEntity = this.pathHitEntity;
            double x = this.pathEndX, y = this.pathEndY, z = this.pathEndZ;
            int pointCount = this.pointCount;
            double[] points = this.points;
            if (pointCount > 1) {
                RenderUtil.enableRenderState();
                RenderUtil.setColor(new Color(hasHitEntity ? 85 : 255, 255, hasHitEntity ? 85 : 255, (int) (this.opacity.getValue().floatValue() / 100.0F * 255.0F)).getRGB());
                GL11.glLineWidth(1.5F);
                GL11.glEnable(GL11.GL_LINE_SMOOTH);
                GL11.glHint(GL11.GL_LINE_SMOOTH_HINT, GL11.GL_NICEST);
                worldRenderer.begin(GL11.GL_LINE_STRIP, DefaultVertexFormats.POSITION);
                for (int i = 0; i < pointCount; i++) {
                    worldRenderer.pos(points[i * 3], points[i * 3 + 1], points[i * 3 + 2]).endVertex();
                }
                Tessellator.getInstance().draw();
                GlStateManager.pushMatrix();
                GlStateManager.translate(x - renderX, y - renderY, z - renderZ);
                if (this.pathSideAxis >= 0) {
                    switch (this.pathSideAxis) {
                        case 0:
                            GlStateManager.rotate(90.0F, 0.0F, 1.0F, 0.0F);
                            break;
                        case 1:
                            GlStateManager.rotate(90.0F, 1.0F, 0.0F, 0.0F);
                    }
                    RenderUtil.drawLine(
                            -0.25F,
                            -0.25F,
                            0.25F,
                            0.25F,
                            1.5F,
                            new Color(hasHitEntity ? 85 : 255, 255, hasHitEntity ? 85 : 255, (int) (this.opacity.getValue().floatValue() / 100.0F * 255.0F)).getRGB()
                    );
                    RenderUtil.drawLine(
                            -0.25F,
                            0.25F,
                            0.25F,
                            -0.25F,
                            1.5F,
                            new Color(hasHitEntity ? 85 : 255, 255, hasHitEntity ? 85 : 255, (int) (this.opacity.getValue().floatValue() / 100.0F * 255.0F)).getRGB()
                    );
                }
                GlStateManager.popMatrix();
                GL11.glDisable(GL11.GL_LINE_SMOOTH);
                GL11.glLineWidth(2.0F);
                GlStateManager.resetColor();
                RenderUtil.disableRenderState();
            }
        }
    }

    // ── Cached path (render-thread only) ──
    private boolean cacheValid;
    private Object cacheWorld;
    private long cacheTime;
    private double cacheX, cacheY, cacheZ;
    private float cacheYaw, cachePitch, cacheVelocity, cacheEye;
    private Item cacheItem;
    private double[] points = new double[96 * 3];
    private int pointCount;
    private boolean pathHitEntity;
    /** Axis ordinal of the hit side, or -1 when nothing was hit. */
    private int pathSideAxis = -1;
    private double pathEndX, pathEndY, pathEndZ;
    // Per-step data of the block-only pass.
    private double[] steps = new double[96 * 6];
    private final java.util.List<Entity> candidates = new ArrayList<>();

    /**
     * The projectile's flight, step by step, exactly as before: a block ray trace per step, the
     * entities around each step tested against the step's segment (the last one that intersects
     * wins), water slowing it down. Entities are gathered once for the whole flight instead of
     * once per step; per step only those whose box touches the step's search box are tested,
     * in the same order the per-step search returned them, so the result is the same.
     */
    private void simulate(double renderX, double renderY, double renderZ, float yaw, float pitch, boolean isBow,
                          float velocityMultiplier, float drag, float gravity, float hitboxExpand) {
        double x = renderX - (double) MathHelper.cos(yaw / 180.0F * (float) Math.PI) * 0.16;
        double y = renderY + (double) mc.thePlayer.getEyeHeight() - 0.1F;
        double z = renderZ - (double) MathHelper.sin(yaw / 180.0F * (float) Math.PI) * 0.16;
        double mx = (double) (MathHelper.sin(yaw / 180.0F * (float) Math.PI) * MathHelper.cos(pitch / 180.0F * (float) Math.PI))
                * (isBow ? 1.0 : 0.4)
                * -1.0;
        double my = (double) MathHelper.sin(pitch / 180.0F * (float) Math.PI) * (isBow ? 1.0 : 0.4) * -1.0;
        double mz = (double) (MathHelper.cos(yaw / 180.0F * (float) Math.PI) * MathHelper.cos(pitch / 180.0F * (float) Math.PI)) * (isBow ? 1.0 : 0.4);
        float mag = MathHelper.sqrt_double(mx * mx + my * my + mz * mz);
        mx /= mag;
        my /= mag;
        mz /= mag;
        mx *= velocityMultiplier;
        my *= velocityMultiplier;
        mz *= velocityMultiplier;

        // 1. Blocks only: segments, positions and the search box of every step.
        int stepCount = 0;
        int blockSideAxis = -1;
        boolean hitBlock = false;
        double unionMinX = Double.MAX_VALUE, unionMinY = Double.MAX_VALUE, unionMinZ = Double.MAX_VALUE;
        double unionMaxX = -Double.MAX_VALUE, unionMaxY = -Double.MAX_VALUE, unionMaxZ = -Double.MAX_VALUE;
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        // step layout: startX,Y,Z, endX,Y,Z, then the position after the step in "points"
        while (!hitBlock && y > 0.0) {
            double ex = x + mx, ey = y + my, ez = z + mz;
            MovingObjectPosition mop = mc.theWorld.rayTraceBlocks(new Vec3(x, y, z), new Vec3(ex, ey, ez), false, true, false);
            if (mop != null) {
                hitBlock = true;
                ex = mop.hitVec.xCoord;
                ey = mop.hitVec.yCoord;
                ez = mop.hitVec.zCoord;
                blockSideAxis = mop.sideHit.getAxis().ordinal();
            }
            // The per-step entity search box, as before: around the position, stretched by
            // the motion, grown by one block.
            double bMinX = x - hitboxExpand, bMinY = y - hitboxExpand, bMinZ = z - hitboxExpand;
            double bMaxX = x + hitboxExpand, bMaxY = y + hitboxExpand, bMaxZ = z + hitboxExpand;
            if (mx < 0) bMinX += mx; else bMaxX += mx;
            if (my < 0) bMinY += my; else bMaxY += my;
            if (mz < 0) bMinZ += mz; else bMaxZ += mz;
            bMinX -= 1.0; bMinY -= 1.0; bMinZ -= 1.0;
            bMaxX += 1.0; bMaxY += 1.0; bMaxZ += 1.0;
            unionMinX = Math.min(unionMinX, bMinX); unionMinY = Math.min(unionMinY, bMinY); unionMinZ = Math.min(unionMinZ, bMinZ);
            unionMaxX = Math.max(unionMaxX, bMaxX); unionMaxY = Math.max(unionMaxY, bMaxY); unionMaxZ = Math.max(unionMaxZ, bMaxZ);

            int need = (stepCount + 1) * 12;
            if (this.steps.length < need) this.steps = java.util.Arrays.copyOf(this.steps, need * 2);
            int o = stepCount * 12;
            this.steps[o] = x; this.steps[o + 1] = y; this.steps[o + 2] = z;
            this.steps[o + 3] = ex; this.steps[o + 4] = ey; this.steps[o + 5] = ez;
            this.steps[o + 6] = bMinX; this.steps[o + 7] = bMinY; this.steps[o + 8] = bMinZ;
            this.steps[o + 9] = bMaxX; this.steps[o + 10] = bMaxY; this.steps[o + 11] = bMaxZ;

            x += mx;
            y += my;
            z += mz;
            probe.set(MathHelper.floor_double(x), MathHelper.floor_double(y), MathHelper.floor_double(z));
            if (mc.theWorld.getBlockState(probe).getBlock().getMaterial() == Material.water) {
                mx *= 0.6;
                my *= 0.6;
                mz *= 0.6;
            } else {
                mx *= drag;
                my *= drag;
                mz *= drag;
            }
            my -= gravity;
            int pNeed = (stepCount + 1) * 3;
            if (this.points.length < pNeed) this.points = java.util.Arrays.copyOf(this.points, pNeed * 2);
            this.points[stepCount * 3] = x - renderX;
            this.points[stepCount * 3 + 1] = y - renderY;
            this.points[stepCount * 3 + 2] = z - renderZ;
            stepCount++;
        }

        // 2. Entities: one search over the whole flight, chunk by chunk in the same order the
        //    per-step search used.
        java.util.List<Entity> found = this.candidates;
        found.clear();
        if (stepCount > 0) {
            AxisAlignedBB union = new AxisAlignedBB(unionMinX, unionMinY, unionMinZ, unionMaxX, unionMaxY, unionMaxZ);
            int minChunkX = MathHelper.floor_double((union.minX - 2.0) / 16.0);
            int maxChunkX = MathHelper.floor_double((union.maxX + 2.0) / 16.0);
            int minChunkZ = MathHelper.floor_double((union.minZ - 2.0) / 16.0);
            int maxChunkZ = MathHelper.floor_double((union.maxZ + 2.0) / 16.0);
            for (int x1 = minChunkX; x1 <= maxChunkX; ++x1) {
                for (int z1 = minChunkZ; z1 <= maxChunkZ; ++z1) {
                    mc.theWorld.getChunkFromChunkCoords(x1, z1).getEntitiesWithinAABBForEntity(mc.thePlayer, union, found, null);
                }
            }
            for (int i = found.size() - 1; i >= 0; i--) {
                Entity entity = found.get(i);
                if (!entity.canBeCollidedWith() || entity == mc.thePlayer) found.remove(i);
            }
        }

        // 3. The first step whose segment meets an entity ends the flight there.
        int end = stepCount;
        boolean hitEntity = false;
        int sideAxis = blockSideAxis;
        if (!found.isEmpty()) {
            for (int s = 0; s < stepCount && !hitEntity; s++) {
                int o = s * 12;
                Vec3 start = null, stop = null;
                for (int i = 0; i < found.size(); i++) {
                    Entity entity = found.get(i);
                    AxisAlignedBB bb = entity.getEntityBoundingBox();
                    if (bb.maxX <= this.steps[o + 6] || bb.minX >= this.steps[o + 9]
                            || bb.maxY <= this.steps[o + 7] || bb.minY >= this.steps[o + 10]
                            || bb.maxZ <= this.steps[o + 8] || bb.minZ >= this.steps[o + 11]) {
                        continue;
                    }
                    if (start == null) {
                        start = new Vec3(this.steps[o], this.steps[o + 1], this.steps[o + 2]);
                        stop = new Vec3(this.steps[o + 3], this.steps[o + 4], this.steps[o + 5]);
                    }
                    MovingObjectPosition intercept = bb.expand(hitboxExpand, hitboxExpand, hitboxExpand).calculateIntercept(start, stop);
                    if (intercept != null) {
                        hitEntity = true;
                        sideAxis = intercept.sideHit.getAxis().ordinal();
                    }
                }
                if (hitEntity) end = s + 1;
            }
        }
        found.clear();

        this.pointCount = end;
        this.pathHitEntity = hitEntity;
        this.pathSideAxis = hitEntity || (hitBlock && end == stepCount) ? sideAxis : -1;
        if (end > 0) {
            this.pathEndX = this.points[(end - 1) * 3] + renderX;
            this.pathEndY = this.points[(end - 1) * 3 + 1] + renderY;
            this.pathEndZ = this.points[(end - 1) * 3 + 2] + renderZ;
        } else {
            this.pathEndX = x;
            this.pathEndY = y;
            this.pathEndZ = z;
        }
    }
}
