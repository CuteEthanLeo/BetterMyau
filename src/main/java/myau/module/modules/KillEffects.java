package myau.module.modules;

import com.google.common.base.CaseFormat;
import myau.event.EventTarget;
import myau.event.types.EventType;
import myau.events.AttackEvent;
import myau.events.LoadWorldEvent;
import myau.events.Render3DEvent;
import myau.events.TickEvent;
import myau.module.Module;
import myau.property.properties.ColorProperty;
import myau.property.properties.ModeProperty;
import myau.property.properties.PercentProperty;
import myau.ui.GlassTheme;
import myau.ui.glass.UiSound;
import myau.util.FxRenderUtil;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.entity.effect.EntityLightningBolt;
import net.minecraft.entity.player.EntityPlayer;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * A short, quiet send-off when a player you fought dies.
 * <ul>
 * <li>HALO: a soft column of light rises out of the body and fades, a thin ring spreads over the
 * ground and a dozen motes drift upwards. Additive, about 1.2 seconds, occluded by walls.</li>
 * <li>LIGHTNING: a lightning bolt that only this client sees.</li>
 * </ul>
 * The kill is detected locally: a player you hit in the last ten seconds reaches zero health, or
 * disappears close by within three seconds of your last hit (servers that respawn players at
 * once never show the death itself). Nothing is sent to the server.
 */
public class KillEffects extends Module {
    private static final long MEMORY_MS = 10_000L;
    /** A player removed from the world this soon after your hit, this close, counts as killed. */
    private static final long REMOVED_MS = 3_000L;
    private static final double REMOVED_RANGE_SQ = 10.0 * 10.0;
    private static final long LIFE_NANOS = 1_250_000_000L;
    private static final int MAX_EFFECTS = 16;
    private static final int MOTES = 12;
    private static final int SIDES = 20;

    public final ModeProperty style = new ModeProperty("style", 0, new String[]{"HALO", "LIGHTNING"});
    public final ModeProperty sound = new ModeProperty("sound", 0, new String[]{"CHIME", "THUNDER", "NONE"});
    public final ModeProperty colorMode = new ModeProperty("color", 0, new String[]{"ACCENT", "WHITE", "CUSTOM"},
            () -> this.style.getValue() == 0);
    public final ColorProperty customColor = new ColorProperty("custom-color", 0x8FD8FF,
            () -> this.style.getValue() == 0 && this.colorMode.getValue() == 2);
    public final PercentProperty intensity = new PercentProperty("intensity", 70, () -> this.style.getValue() == 0);

    private static final class Halo {
        final double x, y, z;
        final float height;
        final long start;
        final int color;
        final float[] moteAngle = new float[MOTES], moteRadius = new float[MOTES],
                moteDelay = new float[MOTES], moteRise = new float[MOTES], moteSpin = new float[MOTES];

        Halo(double x, double y, double z, float height, int color, long start, long seed) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.height = height;
            this.color = color;
            this.start = start;
            Random random = new Random(seed);
            for (int i = 0; i < MOTES; i++) {
                this.moteAngle[i] = (float) (i * Math.PI * 2 / MOTES + random.nextFloat() * 0.5);
                this.moteRadius[i] = 0.15F + random.nextFloat() * 0.3F;
                this.moteDelay[i] = random.nextFloat() * 0.25F;
                this.moteRise[i] = 1.1F + random.nextFloat() * 1.1F;
                this.moteSpin[i] = (random.nextFloat() - 0.5F) * 1.6F;
            }
        }
    }

    /** Players hit lately and the time of the last hit (ms). Client thread only. */
    private final Map<EntityPlayer, Long> fought = new LinkedHashMap<>();
    private final List<Halo> halos = new ArrayList<>();
    private final double[] axes = new double[6];
    private final Random random = new Random();

    public KillEffects() {
        super("KillEffects", false);
    }

    @EventTarget
    public void onAttack(AttackEvent event) {
        if (!this.isEnabled() || event.isCancelled()) return;
        Entity target = event.getTarget();
        if (target instanceof EntityPlayer && target != mc.thePlayer && target.isEntityAlive()) {
            this.fought.remove(target);
            this.fought.put((EntityPlayer) target, System.currentTimeMillis());
        }
    }

    @EventTarget
    public void onTick(TickEvent event) {
        if (!this.isEnabled() || event.getType() != EventType.POST) return;
        if (mc.thePlayer == null || mc.theWorld == null || this.fought.isEmpty()) return;
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<EntityPlayer, Long>> iterator = this.fought.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<EntityPlayer, Long> entry = iterator.next();
            EntityPlayer enemy = entry.getKey();
            long since = now - entry.getValue();
            boolean died = enemy.getHealth() <= 0.0F || enemy.deathTime > 0;
            boolean vanished = enemy.isDead && since <= REMOVED_MS
                    && mc.thePlayer.getDistanceSqToEntity(enemy) <= REMOVED_RANGE_SQ;
            if (died || vanished) {
                iterator.remove();
                this.play(enemy);
            } else if (enemy.isDead || since > MEMORY_MS || enemy.worldObj != mc.theWorld) {
                iterator.remove();
            }
        }
    }

    private void play(EntityPlayer enemy) {
        double x = enemy.posX, y = enemy.posY, z = enemy.posZ;
        switch (this.sound.getValue()) {
            case 0:
                UiSound.KILL.playEffect();
                break;
            case 1:
                mc.theWorld.playSound(x, y, z, "ambient.weather.thunder", 1.0F, 0.85F + this.random.nextFloat() * 0.2F, false);
                break;
            default:
                break;
        }
        if (this.style.getValue() == 1) {
            // Client side only: the bolt lights the sky and renders, but sets nothing on fire.
            mc.theWorld.addWeatherEffect(new EntityLightningBolt(mc.theWorld, x, y, z));
            return;
        }
        if (this.halos.size() >= MAX_EFFECTS) this.halos.remove(0);
        this.halos.add(new Halo(x, y, z, Math.max(enemy.height, 1.2F), this.haloColor(), System.nanoTime(), this.random.nextLong()));
    }

    private int haloColor() {
        switch (this.colorMode.getValue()) {
            case 1:
                return 0xFFFFFF;
            case 2:
                return this.customColor.getValue() & 0xFFFFFF;
            default:
                return GlassTheme.vividAccent() & 0xFFFFFF;
        }
    }

    @EventTarget
    public void onRender3D(Render3DEvent event) {
        if (!this.isEnabled() || this.halos.isEmpty() || mc.theWorld == null) return;
        long now = System.nanoTime();
        this.halos.removeIf(halo -> now - halo.start >= LIFE_NANOS);
        if (this.halos.isEmpty()) return;

        double renderX = FxRenderUtil.renderX(), renderY = FxRenderUtil.renderY(), renderZ = FxRenderUtil.renderZ();
        FxRenderUtil.cameraAxes(this.axes);
        float strength = this.intensity.getValue() / 100.0F;

        GlStateManager.pushMatrix();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
        GlStateManager.disableTexture2D();
        GlStateManager.disableCull();
        GlStateManager.disableLighting();
        GlStateManager.depthMask(false);
        GlStateManager.shadeModel(GL11.GL_SMOOTH);
        Tessellator tessellator = Tessellator.getInstance();
        WorldRenderer buffer = tessellator.getWorldRenderer();
        for (Halo halo : this.halos) {
            float t = (now - halo.start) / (float) LIFE_NANOS;
            double x = halo.x - renderX, y = halo.y - renderY, z = halo.z - renderZ;
            int r = halo.color >> 16 & 255, g = halo.color >> 8 & 255, b = halo.color & 255;
            this.pillar(buffer, tessellator, x, y, z, halo, t, r, g, b, strength);
            this.ring(buffer, tessellator, x, y, z, t, r, g, b, strength);
            this.motes(buffer, tessellator, x, y, z, halo, t, r, g, b, strength);
        }
        GlStateManager.shadeModel(GL11.GL_FLAT);
        GlStateManager.depthMask(true);
        GlStateManager.enableCull();
        GlStateManager.enableTexture2D();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GlStateManager.disableBlend();
        GlStateManager.resetColor();
        GlStateManager.popMatrix();
    }

    private static float outCubic(float t) {
        float u = 1.0F - Math.min(Math.max(t, 0.0F), 1.0F);
        return 1.0F - u * u * u;
    }

    /** A column of light: the top climbs quickly and slows, the whole thing fades and narrows. */
    private void pillar(WorldRenderer buffer, Tessellator tessellator, double x, double y, double z, Halo halo,
                        float t, int r, int g, int b, float strength) {
        float rise = outCubic(t / 0.7F);
        float fade = (float) Math.pow(1.0F - t, 1.6F);
        float top = halo.height + 1.8F * rise;
        float bottom = 0.6F * outCubic(t);
        // Two shells: a wide faint veil and a thin bright core.
        for (int shell = 0; shell < 2; shell++) {
            float radius = shell == 0 ? 0.42F - 0.12F * t : 0.12F - 0.05F * t;
            int alpha = (int) (255 * fade * strength * (shell == 0 ? 0.32F : 0.55F));
            if (alpha <= 1) continue;
            buffer.begin(GL11.GL_QUAD_STRIP, DefaultVertexFormats.POSITION_COLOR);
            for (int i = 0; i <= SIDES; i++) {
                double angle = i * Math.PI * 2 / SIDES;
                double cx = x + Math.cos(angle) * radius, cz = z + Math.sin(angle) * radius;
                buffer.pos(cx, y + bottom, cz).color(r, g, b, alpha).endVertex();
                buffer.pos(cx, y + top, cz).color(r, g, b, 0).endVertex();
            }
            tessellator.draw();
        }
    }

    /** A thin ring on the ground spreading out, soft on both edges. */
    private void ring(WorldRenderer buffer, Tessellator tessellator, double x, double y, double z,
                      float t, int r, int g, int b, float strength) {
        float spread = outCubic(t);
        float radius = 0.35F + 1.55F * spread, width = 0.16F * (1.0F - 0.5F * t);
        int alpha = (int) (255 * (1.0F - t) * (1.0F - t) * strength * 0.8F);
        if (alpha <= 1) return;
        double ground = y + 0.03;
        float[] radii = {radius - width, radius, radius + width};
        int[] alphas = {0, alpha, 0};
        for (int band = 0; band < 2; band++) {
            buffer.begin(GL11.GL_QUAD_STRIP, DefaultVertexFormats.POSITION_COLOR);
            for (int i = 0; i <= SIDES * 2; i++) {
                double angle = i * Math.PI / SIDES, cos = Math.cos(angle), sin = Math.sin(angle);
                float inner = Math.max(radii[band], 0.0F), outer = radii[band + 1];
                buffer.pos(x + cos * inner, ground, z + sin * inner).color(r, g, b, alphas[band]).endVertex();
                buffer.pos(x + cos * outer, ground, z + sin * outer).color(r, g, b, alphas[band + 1]).endVertex();
            }
            tessellator.draw();
        }
    }

    /** Small camera-facing diamonds drifting up in a loose spiral, each fading in and out. */
    private void motes(WorldRenderer buffer, Tessellator tessellator, double x, double y, double z, Halo halo,
                       float t, int r, int g, int b, float strength) {
        double rightX = this.axes[0], rightY = this.axes[1], rightZ = this.axes[2];
        double upX = this.axes[3], upY = this.axes[4], upZ = this.axes[5];
        buffer.begin(GL11.GL_TRIANGLES, DefaultVertexFormats.POSITION_COLOR);
        for (int i = 0; i < MOTES; i++) {
            float local = (t - halo.moteDelay[i]) / (1.0F - halo.moteDelay[i]);
            if (local <= 0.0F || local >= 1.0F) continue;
            float lift = outCubic(local) * halo.moteRise[i];
            double angle = halo.moteAngle[i] + halo.moteSpin[i] * local;
            double radius = halo.moteRadius[i] * (1.0F + 0.6F * local);
            double cx = x + Math.cos(angle) * radius, cy = y + halo.height * 0.45 + lift, cz = z + Math.sin(angle) * radius;
            // Fade in over the first fifth, out over the rest.
            float life = local < 0.2F ? local / 0.2F : 1.0F - (local - 0.2F) / 0.8F;
            int alpha = (int) (255 * life * strength);
            if (alpha <= 1) continue;
            double size = 0.045 * (1.0F - 0.4F * local);
            double ax = cx + upX * size, ay = cy + upY * size, az = cz + upZ * size;
            double bx = cx + rightX * size, by = cy + rightY * size, bz = cz + rightZ * size;
            double dx = cx - upX * size, dy = cy - upY * size, dz = cz - upZ * size;
            double ex = cx - rightX * size, ey = cy - rightY * size, ez = cz - rightZ * size;
            buffer.pos(ax, ay, az).color(r, g, b, alpha).endVertex();
            buffer.pos(bx, by, bz).color(r, g, b, alpha).endVertex();
            buffer.pos(dx, dy, dz).color(r, g, b, alpha).endVertex();
            buffer.pos(ax, ay, az).color(r, g, b, alpha).endVertex();
            buffer.pos(dx, dy, dz).color(r, g, b, alpha).endVertex();
            buffer.pos(ex, ey, ez).color(r, g, b, alpha).endVertex();
        }
        tessellator.draw();
    }

    private void reset() {
        this.fought.clear();
        this.halos.clear();
    }

    @EventTarget
    public void onLoadWorld(LoadWorldEvent event) {
        this.reset();
    }

    @Override
    public void onDisabled() {
        this.reset();
    }

    @Override
    public String[] getSuffix() {
        return new String[]{CaseFormat.UPPER_UNDERSCORE.to(CaseFormat.UPPER_CAMEL, this.style.getModeString())};
    }
}
