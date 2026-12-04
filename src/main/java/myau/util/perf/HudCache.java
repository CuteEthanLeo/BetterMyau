package myau.util.perf;

import java.util.List;

/**
 * Gnetum-style layer cache for the vanilla HUD (PerformanceOptimizer "hud-cache").
 * <p>
 * Every cached element owns a small framebuffer covering only its own rectangle. The element's
 * body (what sits between Forge's {@code pre(TYPE)} and {@code post(TYPE)}) is drawn into that
 * framebuffer when it is dirty and copied back to the screen in its own place in the draw order
 * on every frame, so draw order, Forge events and the status-bar layout stay exactly as they were.
 * <ul>
 *   <li>Hard dirty (never drawn, key changed, gap in use, resize, reload): redrawn this frame.</li>
 *   <li>Soft dirty (the game tick moved on: blinking, regen wave, jitter, chat fade, animated
 *       item textures): redrawn when the per-frame budget allows, spread over {@code spread}
 *       frames by measured cost, like Gnetum's pass distributor.</li>
 * </ul>
 * Render thread only, except {@link #configure} and {@link #setOverride}.
 */
public final class HudCache {
    private HudCache() { }

    /** Cached elements, in draw order. */
    public enum Element {
        HOTBAR("hotbar"),
        HEALTH("health"),
        ARMOR("armor"),
        FOOD("food"),
        MOUNT("mount"),
        AIR("air"),
        EXPERIENCE("xp"),
        JUMPBAR("jump"),
        HELD_NAME("held-name"),
        SCOREBOARD("scoreboard"),
        CHAT("chat"),
        DOCK_ITEMS("dock-items");

        public final String label;

        Element(String label) {
            this.label = label;
        }
    }

    /** {@link #begin} results. */
    public static final int LIVE = 0, REPLAY = 1, RECORD = 2;

    /** Start value for element keys built with {@link #mix}. */
    public static final long KEY_SEED = 0x9E3779B97F4A7C15L;

    // ── Settings ─────────────────────────────────────────────────────────────────────────

    /** From PerformanceOptimizer: master switch, frames to spread soft refreshes over, outlines. */
    public static void configure(boolean enabled, int spread, boolean outline) {
        HudCacheImpl.configure(enabled, spread, outline);
    }

    /** A/B test: -1 follows the setting, 0 forces off, 1 forces on. Framebuffers are kept while forced off. */
    public static void setOverride(int mode) {
        HudCacheImpl.setOverride(mode);
    }

    /** On/off as asked for this frame (setting or A/B override), before compatibility checks. */
    public static boolean wanted() {
        return HudCacheImpl.wanted();
    }

    // ── Frame ────────────────────────────────────────────────────────────────────────────

    /** Once per frame, right before {@code renderGameOverlay}. */
    public static void frame() {
        HudCacheImpl.frame();
    }

    /** Right after {@code renderGameOverlay}: aborts a recording that never ended. */
    public static void endOfOverlay() {
        HudCacheImpl.endOfOverlay();
    }

    /** Resource reload, world change: every layer is redrawn on its next use. */
    public static void invalidateAll() {
        HudCacheImpl.invalidateAll();
    }

    /** Whether caching can be used this frame (wanted and compatible). */
    public static boolean active() {
        return HudCacheImpl.active();
    }

    /** This frame's ScaledResolution values (valid after {@link #frame()}). */
    public static int scaledWidth() {
        return HudCacheImpl.sw;
    }

    public static int scaledHeight() {
        return HudCacheImpl.sh;
    }

    public static int scaleFactor() {
        return HudCacheImpl.sf;
    }

    // ── Elements ─────────────────────────────────────────────────────────────────────────

    /**
     * Decide how {@code element} is drawn this frame. The rectangle is in GUI units on the
     * screen (after any transform the element is drawn under) and must contain everything the
     * body draws; it is clamped to the screen.
     *
     * @return {@link #LIVE}: draw normally, nothing was touched.<br>
     *         {@link #REPLAY}: the cached image was drawn, the Forge {@code left_height} /
     *         {@code right_height} change and the GL end state of the element were applied; the
     *         caller skips the body (firing {@code post(TYPE)} itself where Forge would).<br>
     *         {@link #RECORD}: the element's framebuffer is bound; the caller lets the body run
     *         and then calls {@link #end}, which draws the result to the screen.
     */
    public static int begin(Element element, long key, int x, int y, int w, int h) {
        return HudCacheImpl.begin(element, key, x, y, w, h);
    }

    /** Ends a recording started by {@link #begin}; a no-op when {@code element} is not recording. */
    public static void end(Element element) {
        HudCacheImpl.end(element);
    }

    /** Whether any element is being recorded right now. */
    public static boolean recording() {
        return HudCacheImpl.recording != null;
    }

    /** Whether {@code element} is being recorded right now. */
    public static boolean recording(Element element) {
        return HudCacheImpl.recording == element;
    }

    /** Statistics: {@code n} items were drawn live on top of a cached layer this frame. */
    public static void countLive(int n) {
        HudCacheImpl.liveItems += n;
    }

    // ── Keys ─────────────────────────────────────────────────────────────────────────────

    public static long mix(long h, long v) {
        h ^= v + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
        h *= 0xBF58476D1CE4E5B9L;
        return h ^ (h >>> 31);
    }

    /** Mixes in an object's identity (0 for null). */
    public static long mix(long h, Object identity) {
        return mix(h, identity == null ? 0 : System.identityHashCode(identity));
    }

    // ── Statistics ───────────────────────────────────────────────────────────────────────

    /** Profiler overlay lines for the window that just closed; resets the counters. */
    public static void statsLines(List<String> out, double seconds) {
        HudCacheImpl.statsLines(out, seconds);
    }

    // ── GL hooks (MixinGlStateManager) ───────────────────────────────────────────────────

    /** Stands in for {@code GL11.glBlendFunc} inside {@code GlStateManager.blendFunc}. */
    public static void glBlendFunc(int src, int dst) {
        HudCacheImpl.glBlendFunc(src, dst);
    }

    /** Stands in for {@code OpenGlHelper.glBlendFunc} inside {@code GlStateManager.tryBlendFuncSeparate}. */
    public static void glBlendFuncSeparate(int src, int dst, int srcAlpha, int dstAlpha) {
        HudCacheImpl.glBlendFuncSeparate(src, dst, srcAlpha, dstAlpha);
    }
}
