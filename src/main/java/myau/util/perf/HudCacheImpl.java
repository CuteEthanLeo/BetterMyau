package myau.util.perf;

import myau.Myau;
import myau.ui.glass.GlCache;
import myau.ui.glass.GlState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.shader.Framebuffer;
import net.minecraftforge.client.GuiIngameForge;
import org.lwjgl.opengl.GL11;

import java.lang.reflect.Method;
import java.util.List;

/** Implementation behind {@link HudCache}. Render thread only, except the volatile settings. */
final class HudCacheImpl {
    private HudCacheImpl() { }

    private static final Minecraft mc = Minecraft.getMinecraft();
    private static final HudCache.Element[] ELEMENTS = HudCache.Element.values();
    private static final HudLayer[] layers = new HudLayer[ELEMENTS.length];

    private static final int STATUS_REPLAY = 1, STATUS_SOFT = 2, STATUS_HARD = 3;
    private static final long DISABLE_NS = 10_000_000_000L;
    private static final long MIN_BUDGET_NS = 15_000L;

    static {
        for (int i = 0; i < ELEMENTS.length; i++) layers[i] = new HudLayer(ELEMENTS[i]);
    }

    // ── Settings ──
    private static volatile boolean settingOn = true;
    private static volatile int spread = 3;
    private static volatile boolean outline;
    private static volatile int override = -1;

    // ── This frame ──
    static int sw, sh, sf;
    private static double swD, shD;
    private static int lastDisplayW = -1, lastDisplayH = -1, lastScale = -1;
    private static long frameNo;
    private static int tick;
    private static int generation;
    private static boolean active;
    private static String reason, windowReason;
    private static long budgetNs, spentNs, costThisFrame, costLastFrame;
    private static boolean allocated;
    private static int incompatibleGeneration = -1;

    // ── Recording ──
    static HudCache.Element recording;
    private static HudLayer recLayer;
    private static int recPrevFbo, recEntryLeft, recEntryRight, recStatus;
    private static long recKey, recStart;
    private static final int[] blend = new int[4];

    // ── Blend hook self-test ──
    private static int probeState; // 0 untested, 1 hooked, -1 missing
    private static boolean probing;
    private static int probeHits;

    // ── OptiFine Fast Render ──
    private static boolean fastRenderLookupDone, fastRender;
    private static Method fastRenderMethod;
    private static long fastRenderCheckedAt;

    // ── Statistics ──
    static int liveItems;
    private static int windowFrames, windowActiveFrames;

    // ─────────────────────────────────────────────────────────────────────────────────────
    // Settings

    static void configure(boolean enabled, int spreadFrames, boolean outlines) {
        settingOn = enabled;
        spread = Math.max(1, Math.min(8, spreadFrames));
        outline = outlines;
    }

    static void setOverride(int mode) {
        override = mode;
    }

    static boolean wanted() {
        int mode = override;
        return mode >= 0 ? mode == 1 : settingOn;
    }

    static boolean active() {
        return active;
    }

    // ─────────────────────────────────────────────────────────────────────────────────────
    // Frame

    static void frame() {
        frameNo++;
        if (recording != null) abort("recording left open");
        costLastFrame = costThisFrame;
        costThisFrame = 0;
        spentNs = 0;
        windowFrames++;

        if (!wanted()) {
            active = false;
            reason = null;
            // Switched off in the settings: free the framebuffers. A/B "off" keeps them warm.
            if (allocated && override != 0) releaseAll();
            return;
        }

        ScaledResolution res = new ScaledResolution(mc);
        sw = res.getScaledWidth();
        sh = res.getScaledHeight();
        sf = res.getScaleFactor();
        swD = res.getScaledWidth_double();
        shD = res.getScaledHeight_double();
        if (mc.displayWidth != lastDisplayW || mc.displayHeight != lastDisplayH || sf != lastScale) {
            lastDisplayW = mc.displayWidth;
            lastDisplayH = mc.displayHeight;
            lastScale = sf;
            generation++;
        }
        tick = mc.ingameGUI != null ? mc.ingameGUI.getUpdateCounter() : 0;

        reason = compatibility();
        active = reason == null;
        if (reason != null) windowReason = reason;
        if (active) {
            windowActiveFrames++;
            budgetNs = Math.max(MIN_BUDGET_NS, costLastFrame / spread);
        }
    }

    /** Why caching cannot run this frame, or null. */
    private static String compatibility() {
        if (!OpenGlHelper.isFramebufferEnabled()) return "framebuffers unavailable";
        if (fastRender()) return "OptiFine Fast Render";
        if (!GlCache.trusted()) return "shader pack";
        if (!GlCache.cacheReadable()) return "GL cache unreadable";
        if (incompatibleGeneration == generation) return "framebuffer incomplete";
        int main = GlCache.mainFramebuffer();
        if (main <= 0 || GlCache.framebuffer() != main) return "foreign framebuffer bound";
        if (probeState == 0) probe();
        if (probeState < 0) return "blend hook missing";
        return null;
    }

    static void endOfOverlay() {
        if (recording != null) abort("not ended inside the overlay");
    }

    static void invalidateAll() {
        generation++;
    }

    private static HudLayer layer(HudCache.Element element) {
        return layers[element.ordinal()];
    }

    // ─────────────────────────────────────────────────────────────────────────────────────
    // Elements

    static int begin(HudCache.Element element, long key, int x, int y, int w, int h) {
        if (!active || recording != null) return HudCache.LIVE;
        HudLayer layer = layer(element);
        if (layer.disabledUntil != 0) {
            if (System.nanoTime() < layer.disabledUntil) {
                layer.lives++;
                return HudCache.LIVE;
            }
            layer.disabledUntil = 0;
        }
        int x0 = Math.max(0, x), y0 = Math.max(0, y);
        int x1 = Math.min(sw, x + w), y1 = Math.min(sh, y + h);
        if (x1 <= x0 || y1 <= y0) {
            layer.lives++;
            return HudCache.LIVE;
        }
        int rw = x1 - x0, rh = y1 - y0;
        costThisFrame += (long) layer.cost;

        boolean hard = !layer.valid || layer.generation != generation || layer.key != key
                || layer.lastFrame != frameNo - 1
                || layer.x != x0 || layer.y != y0 || layer.w != rw || layer.h != rh;
        layer.lastFrame = frameNo;

        int status;
        if (hard) {
            status = STATUS_HARD;
        } else if (layer.tick != tick) {
            if (layer.softSince < 0) layer.softSince = frameNo;
            boolean due = frameNo - layer.softSince >= spread - 1;
            status = due || spentNs == 0 || spentNs + (long) layer.cost <= budgetNs ? STATUS_SOFT : STATUS_REPLAY;
        } else {
            status = STATUS_REPLAY;
        }

        if (status == STATUS_REPLAY) {
            layer.replays++;
            layer.lastStatus = STATUS_REPLAY;
            GuiIngameForge.left_height += layer.deltaLeft;
            GuiIngameForge.right_height += layer.deltaRight;
            blit(layer);
            return HudCache.REPLAY;
        }

        if (!startRecording(layer, key, x0, y0, rw, rh, status)) {
            layer.valid = false;
            layer.lives++;
            return HudCache.LIVE;
        }
        return HudCache.RECORD;
    }

    private static boolean startRecording(HudLayer layer, long key, int x, int y, int w, int h, int status) {
        int main = GlCache.mainFramebuffer();
        int previous = GlCache.framebuffer();
        if (main <= 0 || previous != main) return false;
        int pw = w * sf, ph = h * sf;
        if (!ensureTarget(layer, pw, ph)) return false;
        if (!GlCache.blendFactors(blend)) return false;

        GlCache.bindFramebuffer(layer.fbo.framebufferObject);
        GlStateManager.viewport(0, 0, pw, ph);
        GlStateManager.depthMask(true);
        GlStateManager.clearColor(0, 0, 0, 0);
        GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);

        // Same mapping as setupOverlayRendering, limited to this rectangle: GUI unit = sf pixels.
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.loadIdentity();
        GlStateManager.ortho(x, x + w, y + h, y, 1000.0D, 3000.0D);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);

        recording = layer.element;
        recLayer = layer;
        recPrevFbo = previous;
        recEntryLeft = GuiIngameForge.left_height;
        recEntryRight = GuiIngameForge.right_height;
        recStatus = status;
        recKey = key;
        layer.unsafe = false;
        layer.x = x;
        layer.y = y;
        layer.w = w;
        layer.h = h;
        layer.pw = pw;
        layer.ph = ph;
        // The element may not set a blend function itself: premultiply from the first pixel.
        checkBlend(blend[0], blend[1]);
        OpenGlHelper.glBlendFunc(blend[0], blend[1], GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        spentNs += (long) layer.cost;
        recStart = System.nanoTime();
        return true;
    }

    static void end(HudCache.Element element) {
        if (recording != element || recLayer == null) return;
        HudLayer layer = recLayer;
        long took = System.nanoTime() - recStart;
        layer.cost = layer.measured ? layer.cost * 0.8f + took * 0.2f : took;
        layer.measured = true;
        restoreAfterRecording();

        layer.deltaLeft = GuiIngameForge.left_height - recEntryLeft;
        layer.deltaRight = GuiIngameForge.right_height - recEntryRight;
        layer.endMask = GlState.capture();
        layer.key = recKey;
        layer.generation = generation;
        layer.tick = tick;
        layer.softSince = -1;
        layer.valid = true;
        layer.lastStatus = recStatus;
        if (recStatus == STATUS_HARD) layer.recHard++;
        else layer.recSoft++;
        if (layer.unsafe) {
            // A blend mode that does not survive premultiplication: show this frame, then go live.
            layer.valid = false;
            layer.disabledUntil = System.nanoTime() + DISABLE_NS;
            if (!layer.warned) {
                layer.warned = true;
                Myau.LOGGER.info("[HudCache] {} uses a blend mode that cannot be cached; drawing it live for 10 s", layer.element.label);
            }
        }
        blit(layer);
    }

    /** GL back to how the HUD expects it: blend as GlStateManager believes, HUD ortho, main target. */
    private static void restoreAfterRecording() {
        recording = null;
        recLayer = null;
        if (GlCache.blendFactors(blend)) OpenGlHelper.glBlendFunc(blend[0], blend[1], blend[2], blend[3]);
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.loadIdentity();
        GlStateManager.ortho(0.0D, swD, shD, 0.0D, 1000.0D, 3000.0D);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlCache.bindFramebuffer(recPrevFbo);
        Framebuffer main = mc.getFramebuffer();
        GlStateManager.viewport(0, 0, main.framebufferWidth, main.framebufferHeight);
    }

    private static void abort(String why) {
        HudLayer layer = recLayer;
        restoreAfterRecording();
        if (layer != null) {
            layer.valid = false;
            layer.disabledUntil = System.nanoTime() + DISABLE_NS;
            Myau.LOGGER.warn("[HudCache] {}: {}; drawing it live for 10 s", layer.element.label, why);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────────────────
    // Framebuffers

    private static boolean ensureTarget(HudLayer layer, int pw, int ph) {
        boolean fits = layer.fbo != null && layer.capW >= pw && layer.capH >= ph;
        // Shrink after a resize to something much smaller, so memory follows the window.
        if (fits && (long) layer.capW * layer.capH <= 4L * Math.max(1, pw) * Math.max(1, ph) + 4096) return true;
        int cw = (pw + 31) & ~31, ch = (ph + 31) & ~31;
        int previousFbo = GlCache.framebuffer();
        int unit = GlCache.activeTextureUnit();
        int previousTexture = GlCache.boundTexture(unit);
        // Framebuffer.createBindFramebuffer turns the depth test on: the element must not notice.
        boolean depth = GlCache.depthTest();
        boolean ok = true;
        try {
            if (layer.fbo == null) {
                layer.fbo = new Framebuffer(cw, ch, true);
            } else {
                layer.fbo.createBindFramebuffer(cw, ch);
            }
            layer.fbo.setFramebufferColor(0, 0, 0, 0);
            layer.fbo.setFramebufferFilter(GL11.GL_NEAREST);
            if (layer.fbo.framebufferObject <= 0) throw new IllegalStateException("no framebuffer object");
            layer.capW = cw;
            layer.capH = ch;
            allocated = true;
        } catch (Throwable t) {
            ok = false;
            incompatibleGeneration = generation;
            Myau.LOGGER.warn("[HudCache] could not create a {}x{} HUD layer, using the normal path", cw, ch, t);
            layer.release();
        } finally {
            GlCache.bindFramebuffer(previousFbo);
            GlStateManager.bindTexture(previousTexture);
            if (depth) GlStateManager.enableDepth(); else GlStateManager.disableDepth();
            Framebuffer main = mc.getFramebuffer();
            GlStateManager.viewport(0, 0, main.framebufferWidth, main.framebufferHeight);
        }
        return ok;
    }

    private static void releaseAll() {
        int previousFbo = GlCache.framebuffer();
        for (HudLayer layer : layers) layer.release();
        GlCache.bindFramebuffer(previousFbo);
        allocated = false;
    }

    // ─────────────────────────────────────────────────────────────────────────────────────
    // Composite

    /**
     * Draws a layer at its rectangle: premultiplied colour over the screen, 1:1 pixels, under
     * the bare HUD transform whatever the element was drawn under. Leaves the GL state the
     * element itself leaves, so replayed and redrawn frames continue identically.
     */
    private static void blit(HudLayer layer) {
        if (layer.fbo == null) return;
        int unit = GlCache.activeTextureUnit();
        int previousTexture = GlCache.boundTexture(unit);

        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.translate(0.0F, 0.0F, -2000.0F);
        GlStateManager.disableDepth();
        GlStateManager.depthMask(false);
        GlStateManager.disableAlpha();
        GlStateManager.disableLighting();
        GlStateManager.enableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE);
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        GlStateManager.bindTexture(layer.fbo.framebufferTexture);

        double x0 = layer.x, y0 = layer.y, x1 = layer.x + layer.w, y1 = layer.y + layer.h;
        double u1 = (double) layer.pw / layer.fbo.framebufferTextureWidth;
        double v1 = (double) layer.ph / layer.fbo.framebufferTextureHeight;
        Tessellator tessellator = Tessellator.getInstance();
        WorldRenderer buffer = tessellator.getWorldRenderer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX);
        buffer.pos(x0, y1, 0).tex(0, 0).endVertex();
        buffer.pos(x1, y1, 0).tex(u1, 0).endVertex();
        buffer.pos(x1, y0, 0).tex(u1, v1).endVertex();
        buffer.pos(x0, y0, 0).tex(0, v1).endVertex();
        tessellator.draw();

        if (outline) drawOutline(layer);

        GlStateManager.popMatrix();
        GlStateManager.depthMask(true);
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        applyMask(layer.endMask);
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        GlStateManager.bindTexture(previousTexture);
    }

    private static void drawOutline(HudLayer layer) {
        int color = layer.lastStatus == STATUS_HARD ? 0xFFFF453A : layer.lastStatus == STATUS_SOFT ? 0xFFFFD60A : 0xFF30D158;
        GlStateManager.disableTexture2D();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GlStateManager.color((color >> 16 & 255) / 255f, (color >> 8 & 255) / 255f, (color & 255) / 255f, 0.9f);
        double t = 1.0D / Math.max(1, sf);
        double x0 = layer.x, y0 = layer.y, x1 = layer.x + layer.w, y1 = layer.y + layer.h;
        Tessellator tessellator = Tessellator.getInstance();
        WorldRenderer buffer = tessellator.getWorldRenderer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION);
        quad(buffer, x0, y0, x1, y0 + t);
        quad(buffer, x0, y1 - t, x1, y1);
        quad(buffer, x0, y0 + t, x0 + t, y1 - t);
        quad(buffer, x1 - t, y0 + t, x1, y1 - t);
        tessellator.draw();
        GlStateManager.enableTexture2D();
    }

    private static void quad(WorldRenderer buffer, double x0, double y0, double x1, double y1) {
        buffer.pos(x0, y1, 0).endVertex();
        buffer.pos(x1, y1, 0).endVertex();
        buffer.pos(x1, y0, 0).endVertex();
        buffer.pos(x0, y0, 0).endVertex();
    }

    /** Sets capabilities through GlStateManager's cache (it already matches GL here). */
    private static void applyMask(int mask) {
        if ((mask & GlState.BLEND) != 0) GlStateManager.enableBlend(); else GlStateManager.disableBlend();
        if ((mask & GlState.ALPHA) != 0) GlStateManager.enableAlpha(); else GlStateManager.disableAlpha();
        if ((mask & GlState.DEPTH) != 0) GlStateManager.enableDepth(); else GlStateManager.disableDepth();
        if ((mask & GlState.CULL) != 0) GlStateManager.enableCull(); else GlStateManager.disableCull();
        if ((mask & GlState.LIGHTING) != 0) GlStateManager.enableLighting(); else GlStateManager.disableLighting();
        if ((mask & GlState.TEXTURE) != 0) GlStateManager.enableTexture2D(); else GlStateManager.disableTexture2D();
    }

    // ─────────────────────────────────────────────────────────────────────────────────────
    // Blend hooks

    static void glBlendFunc(int src, int dst) {
        if (probing) probeHits |= 1;
        if (recording != null) {
            checkBlend(src, dst);
            OpenGlHelper.glBlendFunc(src, dst, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        } else {
            GL11.glBlendFunc(src, dst);
        }
    }

    static void glBlendFuncSeparate(int src, int dst, int srcAlpha, int dstAlpha) {
        if (probing) probeHits |= 2;
        if (recording != null) {
            checkBlend(src, dst);
            OpenGlHelper.glBlendFunc(src, dst, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        } else {
            OpenGlHelper.glBlendFunc(src, dst, srcAlpha, dstAlpha);
        }
    }

    /** Only "source over" survives premultiplied caching; anything else turns the layer live. */
    private static void checkBlend(int src, int dst) {
        if (recLayer == null) return;
        boolean over = dst == GL11.GL_ONE_MINUS_SRC_ALPHA && (src == GL11.GL_SRC_ALPHA || src == GL11.GL_ONE);
        if (!over) recLayer.unsafe = true;
    }

    /**
     * Makes GlStateManager issue both blend calls once and checks that the redirects ran
     * (another mod or OptiFine may have changed those methods). The state is put back exactly.
     */
    private static void probe() {
        int[] saved = new int[4];
        if (!GlCache.blendFactors(saved)) {
            probeState = -1;
            return;
        }
        probing = true;
        probeHits = 0;
        try {
            GlStateManager.blendFunc(saved[0] == GL11.GL_ONE ? GL11.GL_ZERO : GL11.GL_ONE, saved[1] == GL11.GL_ZERO ? GL11.GL_ONE : GL11.GL_ZERO);
            GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_COLOR, GL11.GL_DST_COLOR, GL11.GL_SRC_COLOR, GL11.GL_DST_COLOR);
        } finally {
            probing = false;
            GlStateManager.tryBlendFuncSeparate(saved[0], saved[1], saved[2], saved[3]);
        }
        probeState = probeHits == 3 ? 1 : -1;
        if (probeState < 0) Myau.LOGGER.warn("[HudCache] GlStateManager blend hooks not applied (hits={}), HUD cache disabled", probeHits);
    }

    // ─────────────────────────────────────────────────────────────────────────────────────
    // Fallback checks

    private static boolean fastRender() {
        long now = System.nanoTime();
        if (fastRenderLookupDone && now - fastRenderCheckedAt < 1_000_000_000L) return fastRender;
        fastRenderCheckedAt = now;
        if (!fastRenderLookupDone) {
            fastRenderLookupDone = true;
            ClassLoader loader = HudCacheImpl.class.getClassLoader();
            for (String name : new String[]{"Config", "net.optifine.Config"}) {
                try {
                    Method m = Class.forName(name, false, loader).getMethod("isFastRender");
                    if (m.getReturnType() == boolean.class) {
                        fastRenderMethod = m;
                        break;
                    }
                } catch (Throwable ignored) {
                    // not OptiFine
                }
            }
        }
        if (fastRenderMethod == null) return fastRender = false;
        try {
            fastRender = (Boolean) fastRenderMethod.invoke(null);
        } catch (Throwable t) {
            fastRender = false;
        }
        return fastRender;
    }

    // ─────────────────────────────────────────────────────────────────────────────────────
    // Statistics

    static void statsLines(List<String> out, double seconds) {
        double s = Math.max(1e-3, seconds);
        if (!wanted()) {
            out.add("hud cache  off");
        } else if (windowActiveFrames == 0) {
            out.add("hud cache  fallback: " + (windowReason != null ? windowReason : "-"));
        } else {
            int rec = 0, hard = 0, replays = 0, lives = 0;
            StringBuilder names = new StringBuilder();
            for (HudLayer layer : layers) {
                int r = layer.recHard + layer.recSoft;
                rec += r;
                hard += layer.recHard;
                replays += layer.replays;
                lives += layer.lives;
                if (r + layer.replays > 0) {
                    if (names.length() > 0) names.append(' ');
                    names.append(layer.element.label);
                }
            }
            double reuse = rec + replays > 0 ? 100.0 * replays / (rec + replays) : 0;
            out.add(String.format("hud cache  rec %.0f/s (hard %.0f)  reuse %.0f%%  live items %.0f/s",
                    rec / s, hard / s, reuse, liveItems / s));
            out.add("cached: " + (names.length() > 0 ? names.toString() : "-")
                    + (lives > 0 ? "  (live " + Math.round(lives / s) + "/s)" : ""));
            if (windowActiveFrames < windowFrames && windowReason != null) {
                out.add("fallback part of the time: " + windowReason);
            }
        }
        for (HudLayer layer : layers) layer.recHard = layer.recSoft = layer.replays = layer.lives = 0;
        liveItems = 0;
        windowFrames = windowActiveFrames = 0;
        windowReason = null;
    }
}
