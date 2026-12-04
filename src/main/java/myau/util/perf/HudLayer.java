package myau.util.perf;

import net.minecraft.client.shader.Framebuffer;

/** One cached HUD element: its framebuffer and what was drawn into it. Render thread only. */
final class HudLayer {
    final HudCache.Element element;

    // ── Target ──
    Framebuffer fbo;
    /** Allocated framebuffer size in pixels (grows in steps of 32). */
    int capW, capH;

    // ── What the framebuffer holds ──
    boolean valid;
    long key;
    int generation;
    int tick;
    /** Screen rectangle in GUI units, and its size in pixels. */
    int x, y, w, h, pw, ph;
    /** Forge {@code left_height} / {@code right_height} change made by the element's body. */
    int deltaLeft, deltaRight;
    /** {@code GlState.capture()} right after the body: the state the element leaves behind. */
    int endMask;

    // ── Scheduling ──
    long lastFrame = Long.MIN_VALUE;
    /** Frame the pending tick refresh was first seen, or -1. */
    long softSince = -1;
    /** Estimated CPU cost of a redraw (ns), exponential moving average. */
    float cost = 20_000f;
    boolean measured;
    /** Caching stays off for this element until then (System.nanoTime), after an unsafe blend. */
    long disabledUntil;
    boolean unsafe, warned;
    /** For outlines: 1 replayed, 2 tick refresh, 3 immediate refresh. */
    int lastStatus;

    // ── Counters for the current profiler window ──
    int recHard, recSoft, replays, lives;

    HudLayer(HudCache.Element element) {
        this.element = element;
    }

    void release() {
        if (this.fbo != null) {
            try {
                this.fbo.deleteFramebuffer();
            } catch (Throwable ignored) {
                // context gone
            }
        }
        this.fbo = null;
        this.capW = this.capH = 0;
        this.valid = false;
    }
}
