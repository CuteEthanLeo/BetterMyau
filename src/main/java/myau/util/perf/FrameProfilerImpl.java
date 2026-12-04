package myau.util.perf;

import myau.Myau;
import myau.module.Module;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.ARBTimerQuery;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GLContext;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Implementation behind {@link FrameProfiler}. Render thread only.
 * <p>
 * Every {@link FrameProfiler#mark} closes the section that was running and opens the next one.
 * CPU times are summed per section over a one second window and shown as milliseconds per frame.
 * GPU times come from {@code GL_TIMESTAMP} queries issued at the same marks into a ring of
 * {@link #RING} frames; a slot is read just before it is reused, and only if the driver reports
 * the result as available, so nothing ever waits on the GPU.
 */
final class FrameProfilerImpl {
    private FrameProfilerImpl() { }

    private static final Minecraft mc = Minecraft.getMinecraft();
    private static final FrameProfiler.Section[] SECTIONS = FrameProfiler.Section.values();
    private static final int N = SECTIONS.length;
    private static final int RING = 6;
    private static final long WINDOW_NS = 1_000_000_000L;

    // ── CPU ──
    private static long lastMarkNs, frameStartNs, windowStartNs;
    private static int lastSection = -1;
    private static final long[] cpuSum = new long[N];
    private static int windowFrames;
    private static final long[] frameTimes = new long[4096];
    private static int frameTimeCount;

    // ── Listeners ──
    private static final Map<Object, long[]> listenerSum = new IdentityHashMap<>();
    private static int swallowed;

    // ── GPU ──
    private static int gpuMode = -1; // -1 unknown, 0 none, 1 GL33, 2 ARB
    private static int[][] queries;
    private static final boolean[][] issued = new boolean[RING][N];
    private static int slot;
    private static final long[] gpuSum = new long[N];
    private static final int[] gpuCount = new int[N];

    // ── Shown ──
    private static final List<String> lines = new ArrayList<>();
    private static int windowsSinceLog;

    static void mark(FrameProfiler.Section section) {
        long now = System.nanoTime();
        int index = section.ordinal();
        if (section == FrameProfiler.Section.FRAME_START) {
            if (frameStartNs != 0) {
                long frame = now - frameStartNs;
                if (frameTimeCount < frameTimes.length) frameTimes[frameTimeCount++] = frame;
                windowFrames++;
            }
            frameStartNs = now;
            if (windowStartNs == 0) windowStartNs = now;
            if (now - windowStartNs >= WINDOW_NS) closeWindow(now);
            beginGpuFrame();
        } else if (lastSection >= 0 && lastMarkNs != 0) {
            cpuSum[lastSection] += now - lastMarkNs;
        }
        lastSection = section == FrameProfiler.Section.FRAME_END ? -1 : index;
        lastMarkNs = now;
        gpuMark(index);
    }

    static void listener(Object owner, long nanos) {
        long[] sum = listenerSum.get(owner);
        if (sum == null) listenerSum.put(owner, sum = new long[1]);
        sum[0] += nanos;
    }

    static void swallowedError() {
        swallowed++;
    }

    // ── GPU timestamps ───────────────────────────────────────────────────────────────────

    private static boolean gpuReady() {
        if (gpuMode < 0) {
            try {
                ContextCapabilities caps = GLContext.getCapabilities();
                gpuMode = caps.OpenGL33 ? 1 : caps.GL_ARB_timer_query ? 2 : 0;
                if (gpuMode != 0) {
                    queries = new int[RING][N];
                    for (int r = 0; r < RING; r++) for (int s = 0; s < N; s++) queries[r][s] = GL15.glGenQueries();
                }
            } catch (Throwable t) {
                gpuMode = 0;
                Myau.LOGGER.warn("[Perf] GPU timer queries unavailable", t);
            }
        }
        return gpuMode > 0;
    }

    private static void beginGpuFrame() {
        if (!gpuReady()) return;
        slot = (slot + 1) % RING;
        // The slot being reused was written RING frames ago: read what is ready, never wait.
        boolean[] was = issued[slot];
        long previous = -1;
        int previousIndex = -1;
        for (int s = 0; s < N; s++) {
            if (!was[s]) continue;
            int id = queries[slot][s];
            if (GL15.glGetQueryObjecti(id, GL15.GL_QUERY_RESULT_AVAILABLE) == 0) {
                previous = -1;
                previousIndex = -1;
                continue;
            }
            long ts = gpuMode == 1 ? GL33.glGetQueryObjectui64(id, GL15.GL_QUERY_RESULT)
                    : ARBTimerQuery.glGetQueryObjectui64(id, GL15.GL_QUERY_RESULT);
            if (previous >= 0 && ts >= previous) {
                gpuSum[previousIndex] += ts - previous;
                gpuCount[previousIndex]++;
            }
            previous = ts;
            previousIndex = s;
        }
        java.util.Arrays.fill(was, false);
    }

    private static void gpuMark(int index) {
        if (gpuMode <= 0 || queries == null) return;
        if (issued[slot][index]) return; // a second world pass (anaglyph) keeps the first mark
        int id = queries[slot][index];
        if (gpuMode == 1) GL33.glQueryCounter(id, GL33.GL_TIMESTAMP);
        else ARBTimerQuery.glQueryCounter(id, ARBTimerQuery.GL_TIMESTAMP);
        issued[slot][index] = true;
    }

    // ── Window summary ───────────────────────────────────────────────────────────────────

    private static void closeWindow(long now) {
        double seconds = (now - windowStartNs) / 1e9;
        int frames = Math.max(1, windowFrames);
        lines.clear();
        double fps = windowFrames / seconds;
        double avgMs = frameTimeCount > 0 ? sum(frameTimes, frameTimeCount) / 1e6 / frameTimeCount : 0;
        double lowFps = 0;
        if (frameTimeCount > 0) {
            long[] sorted = java.util.Arrays.copyOf(frameTimes, frameTimeCount);
            java.util.Arrays.sort(sorted);
            int idx = Math.min(sorted.length - 1, (int) Math.floor(sorted.length * 0.99));
            lowFps = 1e9 / Math.max(1, sorted[idx]);
        }
        lines.add(String.format("FPS %.0f  avg %.2f ms  1%% low %.0f", fps, avgMs, lowFps));
        StringBuilder head = new StringBuilder();
        boolean gpu = gpuMode > 0;
        lines.add(gpu ? "section      cpu ms   gpu ms" : "section      cpu ms");
        for (int s = 0; s < N - 1; s++) {
            double cpu = cpuSum[s] / 1e6 / frames;
            String row = pad(SECTIONS[s].label, 12) + pad(String.format("%.2f", cpu), 9);
            if (gpu) row += gpuCount[s] > 0 ? String.format("%.2f", gpuSum[s] / 1e6 / gpuCount[s]) : "-";
            lines.add(row);
        }
        // HUD layer cache and its A/B comparison.
        HudCache.statsLines(lines, seconds);
        int hud = FrameProfiler.Section.HUD.ordinal();
        double hudGpuMs = gpu && gpuCount[hud] > 0 ? gpuSum[hud] / 1e6 / gpuCount[hud] : -1;
        HudBench.window(frameTimes, frameTimeCount, cpuSum[hud], windowFrames, hudGpuMs);
        HudBench.lines(lines);
        // Heaviest listeners.
        List<Map.Entry<Object, long[]>> entries = new ArrayList<>(listenerSum.entrySet());
        entries.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        lines.add("top modules (cpu us / frame)");
        for (int i = 0; i < Math.min(8, entries.size()); i++) {
            Map.Entry<Object, long[]> e = entries.get(i);
            double us = e.getValue()[0] / 1e3 / frames;
            if (us < 1) break;
            lines.add(pad(nameOf(e.getKey()), 18) + String.format("%.0f", us));
        }
        if (swallowed > 0) lines.add("handler errors/s: " + Math.round(swallowed / seconds));

        if (++windowsSinceLog >= 5) {
            windowsSinceLog = 0;
            StringBuilder log = new StringBuilder("[Perf]");
            for (String line : lines) head.append(" | ").append(line.trim().replaceAll(" +", " "));
            log.append(head);
            Myau.LOGGER.info(log.toString());
        }

        java.util.Arrays.fill(cpuSum, 0);
        java.util.Arrays.fill(gpuSum, 0);
        java.util.Arrays.fill(gpuCount, 0);
        listenerSum.clear();
        swallowed = 0;
        windowFrames = 0;
        frameTimeCount = 0;
        windowStartNs = now;
    }

    private static String nameOf(Object owner) {
        if (owner instanceof Module) return ((Module) owner).getName();
        return owner.getClass().getSimpleName();
    }

    private static long sum(long[] values, int count) {
        long total = 0;
        for (int i = 0; i < count; i++) total += values[i];
        return total;
    }

    private static String pad(String s, int width) {
        StringBuilder b = new StringBuilder(s);
        while (b.length() < width) b.append(' ');
        return b.toString();
    }

    // ── Overlay ──────────────────────────────────────────────────────────────────────────

    static void renderOverlay() {
        if (lines.isEmpty() || mc.fontRendererObj == null) return;
        FontRenderer font = mc.fontRendererObj;
        ScaledResolution sr = new ScaledResolution(mc);
        int width = 0;
        for (String line : lines) width = Math.max(width, font.getStringWidth(line));
        int x = sr.getScaledWidth() - width - 6, y = 4;
        int height = lines.size() * (font.FONT_HEIGHT + 1) + 4;
        GlStateManager.pushMatrix();
        Gui.drawRect(x - 3, y - 2, x + width + 3, y + height - 2, 0x90000000);
        for (String line : lines) {
            font.drawStringWithShadow(line, x, y, 0xFFE0E0E0);
            y += font.FONT_HEIGHT + 1;
        }
        GlStateManager.popMatrix();
        GlStateManager.enableBlend();
        GlStateManager.color(1, 1, 1, 1);
    }

    static void release() {
        if (queries != null) {
            try {
                for (int[] row : queries) for (int id : row) GL15.glDeleteQueries(id);
            } catch (Throwable ignored) {
                // context gone
            }
        }
        queries = null;
        gpuMode = -1;
        for (boolean[] row : issued) java.util.Arrays.fill(row, false);
        lines.clear();
        listenerSum.clear();
        java.util.Arrays.fill(cpuSum, 0);
        frameStartNs = lastMarkNs = windowStartNs = 0;
        lastSection = -1;
        frameTimeCount = windowFrames = 0;
    }
}
