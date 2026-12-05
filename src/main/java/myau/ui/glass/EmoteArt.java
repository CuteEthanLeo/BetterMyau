package myau.ui.glass;

import myau.Myau;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.GeneralPath;
import java.awt.geom.Point2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;

/**
 * The pictures of the Emotes module. The built-in faces are painted at run time with Java2D in a
 * flat, softly shaded style (no image files are shipped); a picture of the user's own can be put
 * in {@code config/Myau/emotes/}. Textures are made lazily and kept. Render thread only, except
 * {@link #paint}, which touches no GL state.
 */
public final class EmoteArt {
    public static final int SMUG = 0, ANGRY = 1, CRY = 2, SKULL = 3, SWEAT = 4, LOVE = 5;
    private static final int COUNT = 6;
    private static final int SIZE = 128;
    private static final String[] NAMES = {"smug", "angry", "cry", "skull", "sweat", "love"};

    private static final Color INK = new Color(0x4A2B12);
    private static final Color YELLOW_LIGHT = new Color(0xFFE79A), YELLOW_DARK = new Color(0xF2AE3A);

    private static final ResourceLocation[] faces = new ResourceLocation[COUNT];
    private static final boolean[] failed = new boolean[COUNT];

    // The user's picture: which file, its time stamp, the texture and its width / height.
    private static String customName;
    private static long customStamp;
    private static ResourceLocation customLocation;
    private static float customAspect = 1;
    private static long customChecked;
    private static String warnedFor;
    private static int customSerial;

    private EmoteArt() {
    }

    /** Folder for the user's own pictures; created when missing. */
    public static File folder() {
        File folder = new File("./config/Myau/emotes");
        if (!folder.isDirectory()) folder.mkdirs();
        return folder;
    }

    /** Texture of a built-in face, or null when it could not be made. */
    public static ResourceLocation face(int kind) {
        if (kind < 0 || kind >= COUNT || failed[kind]) return null;
        if (faces[kind] == null) {
            try {
                faces[kind] = upload("bettermyau_emote_" + NAMES[kind], paint(kind));
            } catch (RuntimeException e) {
                failed[kind] = true;
                Myau.LOGGER.warn("Emote {} could not be made", NAMES[kind], e);
            }
        }
        return faces[kind];
    }

    /**
     * Texture of the user's picture {@code config/Myau/emotes/<name>}, or null when it is missing
     * or unreadable (one warning per file version). The file is checked again about once a second,
     * so replacing it shows up without a restart.
     */
    public static ResourceLocation custom(String name) {
        name = name == null ? "" : name.trim();
        long now = System.currentTimeMillis();
        if (name.equals(customName) && now - customChecked < 1000) return customLocation;
        customChecked = now;

        File folder = folder();
        File file = new File(folder, name);
        long stamp;
        try {
            // Only files directly inside the folder.
            boolean inside = !name.isEmpty() && file.getCanonicalFile().getParentFile().equals(folder.getCanonicalFile());
            stamp = inside && file.isFile() ? file.lastModified() : -1;
        } catch (IOException e) {
            stamp = -1;
        }
        if (name.equals(customName) && stamp == customStamp) return customLocation;

        release();
        customName = name;
        customStamp = stamp;
        if (stamp < 0) {
            warnOnce(name + "#missing", "Emote picture {} was not found in {}", name, folder.getPath());
            return null;
        }
        try {
            BufferedImage image = ImageIO.read(file);
            if (image == null) throw new IOException("not an image");
            BufferedImage argb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = argb.createGraphics();
            g.drawImage(image, 0, 0, null);
            g.dispose();
            bleed(argb);
            customAspect = argb.getWidth() / (float) Math.max(1, argb.getHeight());
            customLocation = upload("bettermyau_emote_custom_" + (customSerial++), argb);
        } catch (IOException | RuntimeException e) {
            warnOnce(name + "#" + stamp, "Emote picture {} could not be read: {}", name, e.toString());
            customLocation = null;
        }
        return customLocation;
    }

    /** Width over height of the user's picture. */
    public static float customAspect() {
        return customAspect;
    }

    private static void release() {
        if (customLocation != null) Minecraft.getMinecraft().getTextureManager().deleteTexture(customLocation);
        customLocation = null;
        customAspect = 1;
    }

    private static void warnOnce(String key, String message, Object a, Object b) {
        if (key.equals(warnedFor)) return;
        warnedFor = key;
        Myau.LOGGER.warn(message, a, b);
    }

    private static ResourceLocation upload(String name, BufferedImage image) {
        DynamicTexture texture = new DynamicTexture(image);
        ResourceLocation location = Minecraft.getMinecraft().getTextureManager().getDynamicTextureLocation(name, texture);
        // Smooth when scaled: the faces are seen from every distance.
        GlStateManager.bindTexture(texture.getGlTextureId());
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_CLAMP);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_CLAMP);
        return location;
    }

    // ------------------------------------------------------------------ painting

    /** One face as a 128×128 picture with a transparent background. */
    public static BufferedImage paint(int kind) {
        BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_COLOR_RENDERING, RenderingHints.VALUE_COLOR_RENDER_QUALITY);
        switch (kind) {
            case ANGRY:
                angry(g);
                break;
            case CRY:
                cry(g);
                break;
            case SKULL:
                skull(g);
                break;
            case SWEAT:
                sweat(g);
                break;
            case LOVE:
                love(g);
                break;
            default:
                smug(g);
        }
        g.dispose();
        bleed(image);
        return image;
    }

    private static void smug(Graphics2D g) {
        face(g, YELLOW_LIGHT, YELLOW_DARK);
        ink(g, 3.6f);
        // Level brow on the left, a raised one on the right.
        g.draw(line(36, 41, 54, 40));
        GeneralPath brow = new GeneralPath();
        brow.moveTo(74, 39);
        brow.quadTo(84, 30, 93, 37);
        g.draw(brow);
        // Half-closed eyes: the lid as a line, the pupil peeking out below it.
        g.draw(line(37, 52, 57, 51));
        g.draw(line(71, 51, 91, 52));
        g.fill(new Arc2D.Float(43, 46, 11, 11, 180, 180, Arc2D.CHORD));
        g.fill(new Arc2D.Float(78, 46, 11, 11, 180, 180, Arc2D.CHORD));
        // A smirk pulled up on one side.
        ink(g, 4.2f);
        GeneralPath mouth = new GeneralPath();
        mouth.moveTo(46, 85);
        mouth.curveTo(58, 92, 74, 90, 88, 74);
        g.draw(mouth);
    }

    private static void angry(Graphics2D g) {
        Color ink = new Color(0x5A1410);
        face(g, new Color(0xFFA27E), new Color(0xD9412E));
        g.setColor(ink);
        g.setStroke(round(6f));
        g.draw(line(34, 39, 56, 50));
        g.draw(line(94, 39, 72, 50));
        g.fill(new Ellipse2D.Float(43, 54, 10, 11));
        g.fill(new Ellipse2D.Float(75, 54, 10, 11));
        g.setStroke(round(4.6f));
        GeneralPath mouth = new GeneralPath();
        mouth.moveTo(45, 91);
        mouth.quadTo(64, 74, 83, 91);
        g.draw(mouth);
        // The anger mark: four short arcs bending away from a centre.
        g.setColor(new Color(0xFFF3EE));
        g.setStroke(round(6.5f));
        angerMark(g, 101, 25);
        g.setColor(new Color(0xE0182D));
        g.setStroke(round(3.4f));
        angerMark(g, 101, 25);
    }

    private static void angerMark(Graphics2D g, float cx, float cy) {
        for (int q = 0; q < 4; q++) {
            float sx = q % 2 == 0 ? -1 : 1, sy = q < 2 ? -1 : 1;
            GeneralPath arc = new GeneralPath();
            arc.moveTo(cx + sx * 3, cy + sy * 9);
            arc.quadTo(cx + sx * 3, cy + sy * 3, cx + sx * 9, cy + sy * 3);
            g.draw(arc);
        }
    }

    private static void cry(Graphics2D g) {
        face(g, YELLOW_LIGHT, YELLOW_DARK);
        ink(g, 3.6f);
        g.draw(line(36, 42, 54, 36));
        g.draw(line(92, 42, 74, 36));
        // Eyes squeezed shut.
        g.draw(new Arc2D.Float(37, 49, 20, 14, 0, 180, Arc2D.OPEN));
        g.draw(new Arc2D.Float(71, 49, 20, 14, 0, 180, Arc2D.OPEN));
        // Open, wobbling frown.
        GeneralPath mouth = new GeneralPath();
        mouth.moveTo(44, 94);
        mouth.quadTo(64, 72, 84, 94);
        mouth.quadTo(64, 86, 44, 94);
        mouth.closePath();
        g.setColor(new Color(0x6B2E1A));
        g.fill(mouth);
        // Two streams of tears.
        tear(g, 40, 58);
        tear(g, 79, 58);
    }

    private static void tear(Graphics2D g, float x, float y) {
        RoundRectangle2D stream = new RoundRectangle2D.Float(x, y, 9, 56, 9, 9);
        g.setPaint(new GradientPaint(0, y, new Color(0xC4E9FF), 0, y + 56, new Color(80, 160, 245, 200)));
        g.fill(stream);
        g.setColor(new Color(255, 255, 255, 150));
        g.fill(new RoundRectangle2D.Float(x + 2, y + 4, 2.5f, 20, 2.5f, 2.5f));
    }

    private static void skull(Graphics2D g) {
        Area shape = new Area(new Ellipse2D.Float(16, 10, 96, 86));
        shape.add(new Area(new RoundRectangle2D.Float(38, 70, 52, 44, 26, 26)));
        softShadow(g, shape);
        g.setPaint(new RadialGradientPaint(new Point2D.Float(50, 36), 90f, new float[]{0f, 1f},
                new Color[]{new Color(0xFDFBF6), new Color(0xCFC6B3)}));
        g.fill(shape);
        g.setStroke(new BasicStroke(2.2f));
        g.setColor(new Color(120, 108, 90, 150));
        g.draw(shape);
        gloss(g, 30, 16, 68, 30);

        Color ink = new Color(0x2A2730);
        g.setColor(ink);
        g.fill(new Ellipse2D.Float(32, 44, 26, 27));
        g.fill(new Ellipse2D.Float(70, 44, 26, 27));
        g.setColor(new Color(255, 255, 255, 70));
        g.fill(new Ellipse2D.Float(38, 49, 7, 6));
        g.fill(new Ellipse2D.Float(76, 49, 7, 6));
        // Nose.
        g.setColor(ink);
        GeneralPath nose = new GeneralPath();
        nose.moveTo(64, 76);
        nose.lineTo(58, 87);
        nose.quadTo(64, 84, 70, 87);
        nose.closePath();
        g.setStroke(round(2f));
        g.fill(nose);
        g.draw(nose);
        // Teeth.
        g.setColor(new Color(42, 39, 48, 170));
        g.setStroke(round(2.2f));
        g.draw(line(46, 99, 82, 99));
        for (int x = 52; x <= 76; x += 8) g.draw(line(x, 93, x, 107));
    }

    private static void sweat(Graphics2D g) {
        face(g, YELLOW_LIGHT, YELLOW_DARK);
        ink(g, 3.6f);
        g.draw(line(36, 41, 54, 37));
        g.draw(line(92, 41, 74, 37));
        g.fill(new Ellipse2D.Float(42, 50, 13, 13));
        g.fill(new Ellipse2D.Float(73, 50, 13, 13));
        g.setColor(new Color(255, 255, 255, 220));
        g.fill(new Ellipse2D.Float(45, 52, 4.5f, 4.5f));
        g.fill(new Ellipse2D.Float(76, 52, 4.5f, 4.5f));
        // Uneasy, wavy mouth.
        ink(g, 4f);
        GeneralPath mouth = new GeneralPath();
        mouth.moveTo(45, 87);
        mouth.quadTo(50, 80, 55, 86);
        mouth.quadTo(60, 92, 64, 86);
        mouth.quadTo(69, 80, 73, 86);
        mouth.quadTo(78, 92, 83, 86);
        g.draw(mouth);
        // A drop of sweat on the temple.
        GeneralPath drop = new GeneralPath();
        drop.moveTo(99, 12);
        drop.curveTo(105, 24, 110, 31, 110, 38);
        drop.curveTo(110, 45, 105, 50, 99, 50);
        drop.curveTo(93, 50, 88, 45, 88, 38);
        drop.curveTo(88, 31, 93, 24, 99, 12);
        drop.closePath();
        g.setPaint(new GradientPaint(0, 12, new Color(0xD6F1FF), 0, 50, new Color(0x4AA3F0)));
        g.fill(drop);
        g.setStroke(new BasicStroke(1.6f));
        g.setColor(new Color(47, 127, 200, 170));
        g.draw(drop);
        g.setColor(new Color(255, 255, 255, 190));
        g.fill(new Ellipse2D.Float(92, 33, 5, 9));
    }

    private static void love(Graphics2D g) {
        face(g, YELLOW_LIGHT, YELLOW_DARK);
        // Blush.
        g.setColor(new Color(255, 110, 140, 80));
        g.fill(new Ellipse2D.Float(26, 66, 22, 12));
        g.fill(new Ellipse2D.Float(80, 66, 22, 12));
        // Heart eyes.
        heart(g, 46, 54, 29);
        heart(g, 82, 54, 29);
        // Open smile with a little tongue.
        GeneralPath mouth = new GeneralPath();
        mouth.moveTo(44, 80);
        mouth.lineTo(84, 80);
        mouth.quadTo(64, 108, 44, 80);
        mouth.closePath();
        g.setColor(new Color(0x6B2E1A));
        g.fill(mouth);
        Shape clip = g.getClip();
        g.clip(mouth);
        g.setColor(new Color(0xFF7A93));
        g.fill(new Ellipse2D.Float(53, 88, 22, 16));
        g.setClip(clip);
    }

    private static void heart(Graphics2D g, float cx, float cy, float s) {
        GeneralPath heart = new GeneralPath();
        heart.moveTo(cx, cy + s * 0.42f);
        heart.curveTo(cx - s * 0.62f, cy, cx - s * 0.5f, cy - s * 0.52f, cx, cy - s * 0.22f);
        heart.curveTo(cx + s * 0.5f, cy - s * 0.52f, cx + s * 0.62f, cy, cx, cy + s * 0.42f);
        heart.closePath();
        g.setPaint(new GradientPaint(0, cy - s * 0.5f, new Color(0xFF7D98), 0, cy + s * 0.45f, new Color(0xE11D48)));
        g.fill(heart);
        g.setColor(new Color(255, 255, 255, 160));
        g.fill(new Ellipse2D.Float(cx - s * 0.33f, cy - s * 0.3f, s * 0.16f, s * 0.12f));
    }

    // ------------------------------------------------------------------ building blocks

    /** The round face: soft shadow, radial shading, a fine rim and a gloss on top. */
    private static void face(Graphics2D g, Color light, Color dark) {
        Ellipse2D disc = new Ellipse2D.Float(10, 9, 108, 108);
        softShadow(g, disc);
        g.setPaint(new RadialGradientPaint(new Point2D.Float(48, 38), 88f, new float[]{0f, 0.7f, 1f},
                new Color[]{light, mix(light, dark, 0.55f), dark}));
        g.fill(disc);
        g.setStroke(new BasicStroke(2.2f));
        g.setColor(new Color(dark.darker().getRed(), dark.darker().getGreen(), dark.darker().getBlue(), 150));
        g.draw(disc);
        gloss(g, 30, 15, 68, 32);
    }

    private static void softShadow(Graphics2D g, Shape shape) {
        // A few faint, growing copies below the shape read as a soft shadow.
        for (int i = 3; i >= 1; i--) {
            Graphics2D copy = (Graphics2D) g.create();
            copy.translate(0, 2 + i);
            copy.setColor(new Color(0, 0, 0, 14));
            copy.setStroke(new BasicStroke(i * 2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            copy.fill(shape);
            copy.draw(shape);
            copy.dispose();
        }
    }

    private static void gloss(Graphics2D g, float x, float y, float w, float h) {
        g.setPaint(new GradientPaint(0, y, new Color(255, 255, 255, 95), 0, y + h, new Color(255, 255, 255, 0)));
        g.fill(new Ellipse2D.Float(x, y, w, h));
    }

    private static void ink(Graphics2D g, float width) {
        g.setColor(INK);
        g.setStroke(round(width));
    }

    private static BasicStroke round(float width) {
        return new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    }

    private static Shape line(float x1, float y1, float x2, float y2) {
        GeneralPath path = new GeneralPath();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        return path;
    }

    private static Color mix(Color a, Color b, float t) {
        return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    /**
     * Gives fully transparent pixels the colour of a neighbour (keeping them transparent), so
     * linear filtering does not pull a dark fringe into the edges.
     */
    private static void bleed(BufferedImage image) {
        int w = image.getWidth(), h = image.getHeight();
        int[] pixels = image.getRGB(0, 0, w, h, null, 0, w);
        boolean[] known = new boolean[pixels.length];
        for (int i = 0; i < pixels.length; i++) known[i] = (pixels[i] >>> 24) != 0;
        for (int pass = 0; pass < 4; pass++) {
            boolean[] next = known.clone();
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int i = y * w + x;
                    if (known[i]) continue;
                    int source = -1;
                    if (x > 0 && known[i - 1]) source = i - 1;
                    else if (x < w - 1 && known[i + 1]) source = i + 1;
                    else if (y > 0 && known[i - w]) source = i - w;
                    else if (y < h - 1 && known[i + w]) source = i + w;
                    if (source < 0) continue;
                    pixels[i] = pixels[source] & 0x00ffffff;
                    next[i] = true;
                }
            }
            known = next;
        }
        image.setRGB(0, 0, w, h, pixels, 0, w);
    }
}
