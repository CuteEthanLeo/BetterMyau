package myau.ui.glass;

import myau.Myau;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Antialiased text from the fonts installed on the machine (Segoe UI first, with a CJK
 * fallback and a Korean one after it, as the Chinese fonts have no Hangul). Glyphs are rasterised at the exact pixel size of the current {@link Draw#scale()},
 * so text stays sharp at every GUI scale. Colours are ARGB; "§" colour codes are honoured.
 */
public final class SmoothFont {
    private static final String[] LATIN = {"Segoe UI", "SF Pro Text", "Helvetica Neue", "Inter", "Noto Sans"};
    private static final String[] LATIN_BOLD = {"Segoe UI Semibold", "SF Pro Text Semibold", "Inter SemiBold"};
    private static final String[] CJK = {"Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC", "Noto Sans CJK SC", "Source Han Sans SC"};
    private static final String[] HANGUL = {"Malgun Gothic", "맑은 고딕", "Apple SD Gothic Neo", "Noto Sans CJK KR", "Source Han Sans K", "Gulim"};
    private static final int[] CODES = {
            0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};
    private static final int PAD = 3;

    // Least recently used first. Dropping only the oldest font (instead of clearing all of them)
    // keeps fonts that callers are still holding this frame alive.
    private static final java.util.LinkedHashMap<Long, SmoothFont> cache = new java.util.LinkedHashMap<>(64, 0.75f, true);
    private static Set<String> families;

    /** @param size font size in units (roughly the cap-to-descender height) */
    public static SmoothFont of(float size, boolean bold) {
        int pixels = Math.max(6, Math.round(size * Draw.scale()));
        long key = ((long) Math.round(size * 100) << 32) | ((long) pixels << 1) | (bold ? 1 : 0);
        SmoothFont font = cache.get(key);
        if (font == null) {
            if (cache.size() >= 40) {
                java.util.Iterator<SmoothFont> eldest = cache.values().iterator();
                eldest.next().dispose();
                eldest.remove();
            }
            font = new SmoothFont(pixels, bold, Draw.scale());
            cache.put(key, font);
        }
        return font;
    }

    public static SmoothFont regular(float size) { return of(size, false); }
    public static SmoothFont bold(float size) { return of(size, true); }

    private static Font pick(String[] names, int style, int pixels) {
        if (families == null) {
            try {
                families = new HashSet<>(Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
            } catch (Throwable e) {
                families = new HashSet<>();
                Myau.LOGGER.warn("[Glass] cannot list system fonts, using the default sans-serif", e);
            }
        }
        for (String name : names) if (families.contains(name)) return new Font(name, style, pixels);
        return null;
    }

    private static final class Page {
        int texture, x, y, rowHeight;
    }

    private static final class Glyph {
        int texture, width, height;
        float u0, v0, u1, v1, advance;
    }

    private final Font primary, fallback, hangul, last;
    private final float unit;          // units per pixel
    private final int ascent, lineHeight, pageSize;
    private final Graphics2D metricsGraphics;
    private final List<Page> pages = new ArrayList<>();
    private final Glyph[] ascii = new Glyph[256];
    private final Map<Character, Glyph> others = new HashMap<>();

    private SmoothFont(int pixels, boolean bold, float scale) {
        Font latin = bold ? pick(LATIN_BOLD, Font.PLAIN, pixels) : null;
        if (latin == null) latin = pick(LATIN, bold ? Font.BOLD : Font.PLAIN, pixels);
        this.last = new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, pixels);
        this.primary = latin != null ? latin : last;
        Font cjk = pick(CJK, bold ? Font.BOLD : Font.PLAIN, pixels);
        this.fallback = cjk != null ? cjk : last;
        Font korean = pick(HANGUL, bold ? Font.BOLD : Font.PLAIN, pixels);
        this.hangul = korean != null ? korean : last;
        this.unit = 1f / scale;
        this.pageSize = pixels > 40 ? 1024 : 512;
        BufferedImage probe = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        this.metricsGraphics = hints(probe.createGraphics());
        FontMetrics metrics = metricsGraphics.getFontMetrics(primary);
        this.ascent = metrics.getAscent();
        this.lineHeight = metrics.getAscent() + metrics.getDescent();
        for (char c = 32; c < 127; c++) glyph(c);
    }

    private static Graphics2D hints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        return g;
    }

    private void dispose() {
        for (Page page : pages) GL11.glDeleteTextures(page.texture);
        pages.clear();
        metricsGraphics.dispose();
    }

    private Glyph glyph(char c) {
        Glyph glyph = c < 256 ? ascii[c] : others.get(c);
        if (glyph == null) {
            glyph = upload(raster(c, metricsGraphics));
            store(c, glyph);
        }
        return glyph;
    }

    private void store(char c, Glyph glyph) {
        if (c < 256) ascii[c] = glyph; else others.put(c, glyph);
    }

    private boolean has(char c) {
        return c < 256 ? ascii[c] != null : others.containsKey(c);
    }

    /** A glyph's pixels, made by AWT; no GL, so it may be built on any thread. */
    private static final class Raster {
        char c;
        int width, height;
        float advance;
        ByteBuffer pixels;
    }

    /**
     * Rasterises one character. Only touches immutable fonts and the given metrics context, so
     * the background thread can run it with its own context.
     */
    private Raster raster(char c, Graphics2D metricsContext) {
        Font font = primary.canDisplay(c) ? primary : fallback.canDisplay(c) ? fallback : hangul.canDisplay(c) ? hangul : last;
        String text = String.valueOf(c);
        FontMetrics metrics = metricsContext.getFontMetrics(font);
        float advance = (float) metrics.getStringBounds(text, metricsContext).getWidth();
        int width = (int) Math.ceil(advance) + PAD * 2, height = lineHeight + PAD * 2;

        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = hints(image.createGraphics());
        g.setFont(font);
        g.setColor(java.awt.Color.WHITE);
        g.drawString(text, PAD, PAD + ascent);
        g.dispose();
        int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        ByteBuffer buffer = BufferUtils.createByteBuffer(width * height * 4);
        for (int pixel : pixels) buffer.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) (pixel >>> 24));
        buffer.flip();

        Raster raster = new Raster();
        raster.c = c;
        raster.width = width;
        raster.height = height;
        raster.advance = advance;
        raster.pixels = buffer;
        return raster;
    }

    /** Puts a rasterised glyph into the atlas (render thread). */
    private Glyph upload(Raster raster) {
        int width = raster.width, height = raster.height;
        Page page = pages.isEmpty() ? null : pages.get(pages.size() - 1);
        if (page != null && page.x + width > pageSize) {
            page.x = 0;
            page.y += page.rowHeight;
            page.rowHeight = 0;
        }
        if (page == null || page.y + height > pageSize) {
            page = new Page();
            page.texture = GL11.glGenTextures();
            GlStateManager.bindTexture(page.texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, pageSize, pageSize, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
                    BufferUtils.createByteBuffer(pageSize * pageSize * 4));
            pages.add(page);
        }
        GlStateManager.bindTexture(page.texture);
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, page.x, page.y, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, raster.pixels);

        Glyph glyph = new Glyph();
        glyph.texture = page.texture;
        glyph.width = width;
        glyph.height = height;
        glyph.advance = raster.advance;
        glyph.u0 = page.x / (float) pageSize;
        glyph.v0 = page.y / (float) pageSize;
        glyph.u1 = (page.x + width) / (float) pageSize;
        glyph.v1 = (page.y + height) / (float) pageSize;
        page.x += width;
        page.rowHeight = Math.max(page.rowHeight, height);
        return glyph;
    }

    // ---------------------------------------------------------------- background rasterising

    // One low-priority thread for all fonts: AWT text rendering is the slow part of a new glyph
    // (about 50 us each), the atlas upload after it is cheap.
    private static final ExecutorService RASTER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "BetterMyau-GlyphRaster");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    /** Rasterised off-thread, waiting for the render thread to upload them. */
    private final ConcurrentLinkedQueue<Raster> ready = new ConcurrentLinkedQueue<>();
    /** Characters handed to the background thread and not uploaded yet (render thread only). */
    private final Set<Character> pending = new HashSet<>();

    /**
     * Rasterises the characters of {@code text} this font lacks on a background thread; they are
     * uploaded on a later draw or measure. A character needed before then is still rasterised
     * on the spot, so nothing is ever drawn missing.
     */
    public void prefetch(String text) {
        if (text == null || text.isEmpty()) return;
        drainReady();
        StringBuilder wanted = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (has(c) || !pending.add(c)) continue;
            if (wanted == null) wanted = new StringBuilder();
            wanted.append(c);
        }
        if (wanted == null) return;
        final String chars = wanted.toString();
        try {
            RASTER.execute(() -> {
                Graphics2D context = hints(new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics());
                try {
                    for (int i = 0; i < chars.length(); i++) {
                        try {
                            ready.add(raster(chars.charAt(i), context));
                        } catch (Throwable ignored) {
                            // Left pending: the render thread rasterises it when it is needed.
                        }
                    }
                } finally {
                    context.dispose();
                }
            });
        } catch (RuntimeException e) {
            for (int i = 0; i < chars.length(); i++) pending.remove(chars.charAt(i));
        }
    }

    /** Uploads glyphs the background thread has finished (render thread). */
    private void drainReady() {
        if (ready.isEmpty()) return;
        Raster raster;
        while ((raster = ready.poll()) != null) {
            pending.remove(raster.c);
            if (!has(raster.c)) store(raster.c, upload(raster));
        }
    }

    /** Line height in units. */
    public float height() {
        return lineHeight * unit;
    }

    /** The y at which to draw so the line is vertically centred in a row. */
    public float centerY(float top, float rowHeight) {
        return top + (rowHeight - height()) / 2f;
    }

    /**
     * The same text substitutions the vanilla font renderer gets through MixinFontRenderer
     * (NickHider, AntiObfuscate), so names drawn with this font stay hidden too.
     */
    public static String filter(String text) {
        if (text == null || text.isEmpty() || myau.Myau.moduleManager == null) return text;
        try {
            // Modules are registered once at start-up, so the two lookups are done once.
            myau.module.modules.AntiObfuscate anti = antiObfuscate;
            if (anti == null) antiObfuscate = anti = (myau.module.modules.AntiObfuscate) myau.Myau.moduleManager.modules.get(myau.module.modules.AntiObfuscate.class);
            if (anti != null && anti.isEnabled()) text = anti.stripObfuscated(text);
            myau.module.modules.NickHider nick = nickHider;
            if (nick == null) nickHider = nick = (myau.module.modules.NickHider) myau.Myau.moduleManager.modules.get(myau.module.modules.NickHider.class);
            if (nick != null && nick.isEnabled()) text = nick.replaceNick(text);
        } catch (RuntimeException ignored) {
        }
        return text;
    }

    private static myau.module.modules.AntiObfuscate antiObfuscate;
    private static myau.module.modules.NickHider nickHider;

    public float width(String text) {
        if (text == null) return 0;
        drainReady();
        text = filter(text);
        float width = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§' && i + 1 < text.length()) { i++; continue; }
            width += glyph(c).advance;
        }
        return width * unit;
    }

    /** Shorten {@code text} with an ellipsis so it fits in {@code maxWidth} units. */
    public String trim(String text, float maxWidth) {
        if (text == null || width(text) <= maxWidth) return text;
        String shown = filter(text);
        float limit = maxWidth - width("…");
        float width = 0;
        int end = 0;
        for (int i = 0; i < shown.length(); i++) {
            char c = shown.charAt(i);
            if (c == '§' && i + 1 < shown.length()) { i++; end = i + 1; continue; }
            width += glyph(c).advance * unit;
            if (width > limit) break;
            end = i + 1;
        }
        return shown.substring(0, end) + "…";
    }

    public void drawCentered(String text, float centerX, float y, int color) {
        draw(text, centerX - width(text) / 2f, y, color);
    }

    public void drawRight(String text, float rightX, float y, int color) {
        draw(text, rightX - width(text), y, color);
    }

    public void drawShadowed(String text, float x, float y, int color) {
        draw(text, x, y + 0.5f, Draw.fade(0xff000000, (color >>> 24) / 255f * 0.45f), false);
        draw(text, x, y, color, true);
    }

    // The halo under light text: three dark copies, mostly below. Offset x, offset y (units) and
    // share of the halo strength, for each copy.
    private static final float[] HALO_X = {0f, -0.45f, 0.45f}, HALO_Y = {0.6f, 0.3f, 0.3f}, HALO_SHARE = {0.30f, 0.13f, 0.13f};
    private final float[] haloPen = new float[3], haloTop = new float[3], haloAlpha = new float[3];

    /** @return the x after the last glyph */
    public float draw(String text, float x, float y, int color) {
        float halo = myau.ui.GlassTheme.inkHalo();
        if (halo > 0 && text != null && !text.isEmpty()) {
            // Light text on clear glass sits on whatever the scene shows: a soft dark halo under
            // it, mostly below, keeps it readable on bright backdrops without a visible outline.
            float light = ((color >> 16 & 255) * 0.2126f + (color >> 8 & 255) * 0.7152f + (color & 255) * 0.0722f) / 255f;
            float a = (color >>> 24) / 255f * halo;
            if (light > 0.45f && a > 0.01f) {
                // Filtered once here: NickHider's substitution must not be applied twice.
                String shown = filter(text);
                drawHalo(shown, x, y, a);
                return drawFiltered(shown, x, y, color, true);
            }
        }
        return draw(text, x, y, color, true);
    }

    /**
     * {@link #draw(String, float, float, int)} for text that has already been through
     * {@link #filter(String)} (callers that cache the filtered text, so NickHider's
     * substitution is neither run every frame nor applied twice).
     */
    public float drawPrefiltered(String shown, float x, float y, int color) {
        float halo = myau.ui.GlassTheme.inkHalo();
        if (halo > 0 && shown != null && !shown.isEmpty()) {
            float light = ((color >> 16 & 255) * 0.2126f + (color >> 8 & 255) * 0.7152f + (color & 255) * 0.0722f) / 255f;
            float a = (color >>> 24) / 255f * halo;
            if (light > 0.45f && a > 0.01f) {
                drawHalo(shown, x, y, a);
                return drawFiltered(shown, x, y, color, true);
            }
        }
        return drawFiltered(shown, x, y, color, true);
    }

    /** {@link #drawShadowed(String, float, float, int)} for already filtered text. */
    public void drawShadowedPrefiltered(String shown, float x, float y, int color) {
        drawFiltered(shown, x, y + 0.5f, Draw.fade(0xff000000, (color >>> 24) / 255f * 0.45f), false);
        drawFiltered(shown, x, y, color, true);
    }

    /** {@link #width(String)} for already filtered text. */
    public float widthPrefiltered(String shown) {
        if (shown == null) return 0;
        drainReady();
        float width = 0;
        for (int i = 0; i < shown.length(); i++) {
            char c = shown.charAt(i);
            if (c == '§' && i + 1 < shown.length()) { i++; continue; }
            width += glyph(c).advance;
        }
        return width * unit;
    }

    /**
     * The three halo copies in one pass: every glyph is emitted three times, each copy from its own
     * rounded start, exactly where three separate draws would put it. Black blended over the
     * scene gives the same result in any order, so the pixels match drawing the copies one by one.
     */
    private void drawHalo(String text, float x, float y, float strength) {
        if (text == null || text.isEmpty()) return;
        float scale = 1f / unit;
        int copies = 0;
        for (int k = 0; k < 3; k++) {
            int color = Draw.fade(0xff000000, Math.min(1, strength * HALO_SHARE[k]));
            float alpha = (color >>> 24) / 255f * Draw.alpha();
            if (alpha <= 0.003f) continue;
            haloAlpha[copies] = alpha;
            haloPen[copies] = Math.round((x + HALO_X[k]) * scale);
            haloTop[copies] = Math.round((y + HALO_Y[k]) * scale) - PAD;
            copies++;
        }
        if (copies == 0) return;
        drainReady();
        for (int i = 0; i < text.length(); i++) glyph(text.charAt(i));

        Draw.fixedFunction();
        if (Draw.PERF) Draw.statTexts++;
        GlStateManager.enableBlend();
        GlStateManager.disableAlpha();
        GlStateManager.enableTexture2D();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        for (int k = 0; k < copies; k++) haloA[k] = alpha255(haloAlpha[k]);
        WorldRenderer wr = TESS.getWorldRenderer();
        int bound = -1;
        boolean drawing = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§' && i + 1 < text.length()) {
                i++;
                continue;
            }
            Glyph glyph = glyph(c);
            if (glyph.texture != bound) {
                if (drawing) TESS.draw();
                GlStateManager.bindTexture(glyph.texture);
                bound = glyph.texture;
                wr.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
                drawing = true;
            }
            for (int k = 0; k < copies; k++) {
                float x0 = (Math.round(haloPen[k]) - PAD) * unit, y0 = haloTop[k] * unit;
                quad(wr, glyph, x0, y0, 0, 0, 0, haloA[k]);
                haloPen[k] += glyph.advance;
            }
        }
        if (drawing) TESS.draw();
        if (Draw.batching()) {
            Draw.holdState();
            return;
        }
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GlStateManager.enableAlpha();
        GlStateManager.resetColor();
        GlStateManager.color(1, 1, 1, 1);
    }

    // Text goes through vertex arrays: one draw per string and glyph page instead of eight
    // immediate-mode GL calls per glyph. The colour is per vertex (same values the old
    // glColor4f calls set), so the pixels do not change. A private tessellator, so text can
    // never collide with someone else's half-built vanilla buffer.
    private static final int TESS_BYTES = 65536;
    private static final Tessellator TESS = new Tessellator(TESS_BYTES);
    /**
     * 1.8.9's WorldRenderer never grows a buffer filled through pos/tex/color (it only checks
     * the int view, whose position those calls do not move), so a long string, or a halo that
     * draws every glyph three times, ran off the end. quad() flushes before that happens.
     */
    private static final int TESS_MAX_VERTICES = TESS_BYTES / DefaultVertexFormats.POSITION_TEX_COLOR.getNextOffset();
    private final int[] haloA = new int[3];

    private static int alpha255(float alpha) {
        return Math.max(0, Math.min(255, Math.round(alpha * 255f)));
    }

    /** One glyph quad, in the same corner order the immediate-mode code used. */
    private void quad(WorldRenderer wr, Glyph glyph, float x0, float y0, int r, int g, int b, int a) {
        if (wr.getVertexCount() + 4 > TESS_MAX_VERTICES) {
            // Same texture stays bound, so drawing what is there and carrying on is invisible.
            TESS.draw();
            wr.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
        }
        float x1 = x0 + glyph.width * unit, y1 = y0 + glyph.height * unit;
        wr.pos(x0, y1, 0).tex(glyph.u0, glyph.v1).color(r, g, b, a).endVertex();
        wr.pos(x1, y1, 0).tex(glyph.u1, glyph.v1).color(r, g, b, a).endVertex();
        wr.pos(x1, y0, 0).tex(glyph.u1, glyph.v0).color(r, g, b, a).endVertex();
        wr.pos(x0, y0, 0).tex(glyph.u0, glyph.v0).color(r, g, b, a).endVertex();
    }

    private float draw(String text, float x, float y, int color, boolean codes) {
        return drawFiltered(filter(text), x, y, color, codes);
    }

    private float drawFiltered(String text, float x, float y, int color, boolean codes) {
        if (text == null || text.isEmpty()) return x;
        float alpha = (color >>> 24) / 255f * Draw.alpha();
        if (alpha <= 0.003f) return x + width(text);
        drainReady();
        for (int i = 0; i < text.length(); i++) glyph(text.charAt(i));

        float scale = 1f / unit;
        float pen = Math.round(x * scale), top = Math.round(y * scale) - PAD;
        int r = color >> 16 & 255, g = color >> 8 & 255, b = color & 255, a = alpha255(alpha);

        Draw.fixedFunction();
        if (Draw.PERF) Draw.statTexts++;
        GlStateManager.enableBlend();
        GlStateManager.disableAlpha();
        GlStateManager.enableTexture2D();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        WorldRenderer wr = TESS.getWorldRenderer();
        int bound = -1;
        boolean drawing = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§' && i + 1 < text.length()) {
                int code = "0123456789abcdef".indexOf(Character.toLowerCase(text.charAt(++i)));
                if (codes) {
                    int rgb = code >= 0 ? CODES[code] : color;
                    if (code >= 0 || Character.toLowerCase(text.charAt(i)) == 'r') {
                        r = rgb >> 16 & 255; g = rgb >> 8 & 255; b = rgb & 255;
                    }
                }
                continue;
            }
            Glyph glyph = glyph(c);
            if (glyph.texture != bound) {
                if (drawing) TESS.draw();
                GlStateManager.bindTexture(glyph.texture);
                bound = glyph.texture;
                wr.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
                drawing = true;
            }
            float x0 = (Math.round(pen) - PAD) * unit, y0 = top * unit;
            quad(wr, glyph, x0, y0, r, g, b, a);
            pen += glyph.advance;
        }
        if (drawing) TESS.draw();
        if (Draw.batching()) {
            Draw.holdState();
            return pen * unit;
        }
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GlStateManager.enableAlpha();
        GlStateManager.resetColor();
        GlStateManager.color(1, 1, 1, 1);
        return pen * unit;
    }
}
