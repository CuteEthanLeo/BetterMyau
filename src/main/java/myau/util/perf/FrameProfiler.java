package myau.util.perf;

/**
 * Frame-time breakdown for the PerformanceOptimizer "profiler" setting.
 * <p>
 * CPU: {@code System.nanoTime} at fixed points of the frame and around every event handler.
 * GPU: {@code GL_TIMESTAMP} queries at the same points, read back a few frames later only once
 * the driver says they are ready, so measuring never stalls the pipeline. With the setting off
 * every entry point is a single static boolean test.
 */
public final class FrameProfiler {
    private FrameProfiler() { }

    /** Set by PerformanceOptimizer; everything below is a no-op while false. */
    public static volatile boolean ON;

    /** Fixed points of a frame, in the order they happen. */
    public enum Section {
        FRAME_START("frame"),
        TERRAIN("terrain"),
        ENTITIES("entities"),
        WORLD_POST("world post"),
        HAND("hand"),
        HUD("hud"),
        /** After the in-game HUD: the open screen, screen transitions and this overlay. */
        SCREEN("screen"),
        FRAME_END("end");

        public final String label;

        Section(String label) {
            this.label = label;
        }
    }

    /** Marks the start of {@code section}; the previous section ends here. */
    public static void mark(Section section) {
        if (!ON) return;
        FrameProfilerImpl.mark(section);
    }

    /** Time spent in one event handler of {@code owner} (a module or other listener object). */
    public static void listener(Object owner, long nanos) {
        if (!ON) return;
        FrameProfilerImpl.listener(owner, nanos);
    }

    /** An event handler threw and the exception was swallowed. */
    public static void swallowedError() {
        if (!ON) return;
        FrameProfilerImpl.swallowedError();
    }

    /** Draws the overlay (called once per frame after the HUD). */
    public static void renderOverlay() {
        if (!ON) return;
        FrameProfilerImpl.renderOverlay();
    }

    /** Frees GL queries when the profiler is switched off. */
    public static void release() {
        FrameProfilerImpl.release();
    }
}
