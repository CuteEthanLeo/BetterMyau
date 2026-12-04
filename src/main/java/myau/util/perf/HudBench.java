package myau.util.perf;

import myau.Myau;
import myau.util.ChatUtil;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The PerformanceOptimizer "hud-ab-test" setting: an A/B comparison of the HUD layer cache in
 * the same scene, measured by {@link FrameProfiler}.
 * <p>
 * The cache is switched off and on every {@link #PHASE_WINDOWS} profiler windows (one second
 * each) through {@link HudCache#setOverride}, never touching the saved setting. The first window
 * after each switch is thrown away (it holds the switch itself and every layer being redrawn).
 * Per mode it keeps a histogram of frame times (10 us bins), so the 1% low is taken over all
 * frames of that mode without sorting anything on the render thread, plus the average frame
 * time and the HUD section's CPU and GPU time per frame.
 */
public final class HudBench {
    private HudBench() { }

    private static final int PHASE_WINDOWS = 5;
    private static final long BIN_NS = 10_000L;
    private static final int BINS = 5000; // 50 ms; slower frames go to the overflow bin

    private static boolean running;
    private static int phase; // 0 = cache off, 1 = cache on
    private static int windowInPhase;
    private static int cycles;
    private static final Mode[] modes = {new Mode("off"), new Mode("on")};
    private static final List<String> shown = new ArrayList<>();

    private static final class Mode {
        final String name;
        final long[] histogram = new long[BINS + 1];
        long frames, frameNs, hudCpuNs, hudFrames;
        double hudGpuMs;
        int hudGpuCount, windows;

        Mode(String name) {
            this.name = name;
        }

        void reset() {
            java.util.Arrays.fill(histogram, 0);
            frames = frameNs = hudCpuNs = hudFrames = 0;
            hudGpuMs = 0;
            hudGpuCount = windows = 0;
        }

        boolean empty() {
            return frames == 0;
        }

        double avgMs() {
            return frames == 0 ? 0 : frameNs / 1e6 / frames;
        }

        /** 1e9 / the 99th percentile frame time, like the profiler's own "1% low". */
        double lowFps() {
            if (frames == 0) return 0;
            long rank = (long) Math.floor(frames * 0.99) + 1;
            long seen = 0;
            for (int b = 0; b <= BINS; b++) {
                seen += histogram[b];
                if (seen >= rank) {
                    double ns = b == BINS ? BINS * BIN_NS : (b + 0.5) * BIN_NS;
                    return 1e9 / ns;
                }
            }
            return 1e9 / (BINS * BIN_NS);
        }

        double hudCpuMs() {
            return hudFrames == 0 ? 0 : hudCpuNs / 1e6 / hudFrames;
        }

        double hudGpuMs() {
            return hudGpuCount == 0 ? -1 : hudGpuMs / hudGpuCount;
        }
    }

    /** From PerformanceOptimizer: on while both "profiler" and "hud-ab-test" are on. */
    public static void configure(boolean on) {
        if (on == running) return;
        if (on) start();
        else stop();
    }

    public static boolean running() {
        return running;
    }

    private static void start() {
        running = true;
        phase = 0;
        windowInPhase = 0;
        cycles = 0;
        for (Mode m : modes) m.reset();
        shown.clear();
        HudCache.setOverride(0);
        Myau.LOGGER.info("[Perf][HUD A/B] started: the HUD cache switches off/on every {} s", PHASE_WINDOWS);
    }

    private static void stop() {
        running = false;
        HudCache.setOverride(-1);
        if (!modes[0].empty() || !modes[1].empty()) {
            String summary = summary();
            Myau.LOGGER.info("[Perf][HUD A/B] stopped after {} cycles | {}", cycles, summary);
            if (Minecraft.getMinecraft().thePlayer != null) {
                ChatUtil.sendFormatted(Myau.clientName + "HUD cache A/B (" + cycles + " cycles):");
                ChatUtil.sendFormatted("&7» &rcache off: " + modeText(modes[0]));
                ChatUtil.sendFormatted("&7» &rcache on: " + modeText(modes[1]));
                ChatUtil.sendFormatted("&7» &r" + deltaText());
            }
        }
        shown.clear();
    }

    /**
     * One closed profiler window.
     *
     * @param frameTimes frame times of the window in ns, {@code count} of them
     * @param hudCpuNs   CPU time of the "hud" section summed over the window
     * @param frames     frames in the window
     * @param hudGpuMs   average GPU time of the "hud" section per frame, or -1
     */
    static void window(long[] frameTimes, int count, long hudCpuNs, int frames, double hudGpuMs) {
        if (!running) return;
        Mode mode = modes[phase];
        if (windowInPhase > 0 && count > 0) {
            for (int i = 0; i < count; i++) {
                long t = frameTimes[i];
                mode.histogram[(int) Math.min(BINS, Math.max(0, t / BIN_NS))]++;
                mode.frameNs += t;
            }
            mode.frames += count;
            mode.hudCpuNs += hudCpuNs;
            mode.hudFrames += Math.max(1, frames);
            if (hudGpuMs >= 0) {
                mode.hudGpuMs += hudGpuMs;
                mode.hudGpuCount++;
            }
            mode.windows++;
        }
        if (++windowInPhase >= PHASE_WINDOWS) {
            windowInPhase = 0;
            if (phase == 1) {
                cycles++;
                Myau.LOGGER.info("[Perf][HUD A/B] cycle {} | {}", cycles, summary());
            }
            phase ^= 1;
            HudCache.setOverride(phase);
        }
        shown.clear();
        shown.add(modeLine(modes[0]));
        shown.add(modeLine(modes[1]));
        shown.add(deltaText());
    }

    /** Adds the A/B lines to the profiler overlay. */
    static void lines(List<String> out) {
        if (running) out.addAll(shown);
    }

    // ── Text ─────────────────────────────────────────────────────────────────────────────

    private static String modeLine(Mode m) {
        String now = modes[phase] == m ? "*" : " ";
        return "A/B " + m.name + now + (m.name.length() < 3 ? " " : "") + " " + modeText(m);
    }

    private static String modeText(Mode m) {
        if (m.empty()) return "collecting...";
        double gpu = m.hudGpuMs();
        return String.format(Locale.ROOT, "%.2f ms  1%% low %.0f  hud cpu/gpu %.2f/%s",
                m.avgMs(), m.lowFps(), m.hudCpuMs(), gpu < 0 ? "-" : String.format(Locale.ROOT, "%.2f", gpu));
    }

    private static String deltaText() {
        Mode off = modes[0], on = modes[1];
        if (off.empty() || on.empty()) {
            return String.format(Locale.ROOT, "delta: collecting...  n=%d+%d s", off.windows, on.windows);
        }
        double d = on.avgMs() - off.avgMs();
        double pct = off.avgMs() > 0 ? d / off.avgMs() * 100 : 0;
        double low = on.lowFps() - off.lowFps();
        return String.format(Locale.ROOT, "delta frame %+.2f ms (%+.1f%%)  1%% low %+.0f  n=%d+%d s",
                d, pct, low, off.windows, on.windows);
    }

    private static String summary() {
        return "off: " + modeText(modes[0]) + ", frames " + modes[0].frames
                + " | on: " + modeText(modes[1]) + ", frames " + modes[1].frames
                + " | " + deltaText();
    }
}
