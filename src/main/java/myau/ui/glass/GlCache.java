package myau.ui.glass;

import myau.Myau;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

import java.lang.reflect.Field;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * GL state that per-frame code needs, read without asking GL.
 * <p>
 * {@code glGet*} and {@code glIsEnabled} make the game thread wait until the driver has worked
 * through everything queued before them (with NVIDIA's threaded optimisation that is the whole
 * frame so far), so CPU and GPU time add up instead of overlapping. Everything here comes from
 * places that already hold the answer:
 * <ul>
 *   <li>camera matrices and viewport: {@link ActiveRenderInfo}, which vanilla fills once per
 *       world pass right after the camera transform;</li>
 *   <li>capabilities, active texture unit and bound textures: {@link GlStateManager}'s cache;</li>
 *   <li>framebuffer and shader program: tracked as they are bound ({@code MixinOpenGlHelper}
 *       and {@link #useProgram(int)}).</li>
 * </ul>
 * When OptiFine shaders are active they bind programs and framebuffers behind our back; then
 * {@link #trusted()} is false and callers fall back to querying GL.
 */
public final class GlCache {
    private GlCache() { }

    private static final Minecraft mc = Minecraft.getMinecraft();
    private static final int GL_FRAMEBUFFER_BINDING = 0x8CA6;

    // ── Tracked bindings ─────────────────────────────────────────────────────────────────

    private static int program;
    private static int framebuffer = -1;

    /** Binds a shader program and remembers it. Use instead of {@code GL20.glUseProgram}. */
    public static void useProgram(int id) {
        program = id;
        GL20.glUseProgram(id);
    }

    /** Called from the OpenGlHelper mixin for vanilla's own program binds. */
    public static void noteProgram(int id) {
        program = id;
    }

    /** Called from the OpenGlHelper mixin for every framebuffer bind. */
    public static void noteFramebuffer(int target, int id) {
        if (target == OpenGlHelper.GL_FRAMEBUFFER || target == 0x8CA9 /* DRAW */) framebuffer = id;
    }

    /** The bound shader program (0 = fixed function). */
    public static int program() {
        if (!trusted()) return GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        return program;
    }

    /** The bound draw framebuffer. */
    public static int framebuffer() {
        if (framebuffer < 0 || !trusted()) {
            framebuffer = GL11.glGetInteger(GL_FRAMEBUFFER_BINDING);
        }
        return framebuffer;
    }

    /** Binds a framebuffer through OpenGlHelper (which the mixin tracks). */
    public static void bindFramebuffer(int id) {
        OpenGlHelper.glBindFramebuffer(OpenGlHelper.GL_FRAMEBUFFER, id);
        framebuffer = id;
    }

    // ── GlStateManager cache ─────────────────────────────────────────────────────────────

    private static boolean reflected, reflectionFailed;
    private static Field activeUnitField, textureNameField, booleanStateField;
    private static Object[] textureStates;
    private static Object blendCap, alphaCap, depthCap, cullCap, lightingCap;
    private static Field texture2DCapField;
    private static Object blendStateHolder;
    private static Field blendSrcField, blendDstField, blendSrcAlphaField, blendDstAlphaField;

    private static Field field(Class<?> owner, String srg, String mcp) throws NoSuchFieldException {
        Field f;
        try {
            f = owner.getDeclaredField(srg);
        } catch (NoSuchFieldException e) {
            f = owner.getDeclaredField(mcp);
        }
        f.setAccessible(true);
        return f;
    }

    /** The BooleanState inside one of GlStateManager's nested state holders. */
    private static Object nestedCap(Object holder) throws IllegalAccessException {
        for (Field f : holder.getClass().getDeclaredFields()) {
            if (f.getType().getSimpleName().endsWith("BooleanState") || f.getType().getName().endsWith("$BooleanState")) {
                f.setAccessible(true);
                return f.get(holder);
            }
        }
        throw new IllegalStateException("no BooleanState in " + holder.getClass());
    }

    private static synchronized void reflect() {
        if (reflected) return;
        reflected = true;
        try {
            Class<?> gsm = GlStateManager.class;
            activeUnitField = field(gsm, "field_179162_o", "activeTextureUnit");
            Object[] states = (Object[]) field(gsm, "field_179174_p", "textureState").get(null);
            textureStates = states;
            Class<?> texState = states[0].getClass();
            textureNameField = field(texState, "field_179059_b", "textureName");
            texture2DCapField = field(texState, "field_179060_a", "texture2DState");

            blendStateHolder = field(gsm, "field_179157_e", "blendState").get(null);
            blendCap = nestedCap(blendStateHolder);
            Class<?> blendClass = blendStateHolder.getClass();
            blendSrcField = field(blendClass, "field_179211_b", "srcFactor");
            blendDstField = field(blendClass, "field_179212_c", "dstFactor");
            blendSrcAlphaField = field(blendClass, "field_179209_d", "srcFactorAlpha");
            blendDstAlphaField = field(blendClass, "field_179210_e", "dstFactorAlpha");
            alphaCap = nestedCap(field(gsm, "field_179160_a", "alphaState").get(null));
            depthCap = nestedCap(field(gsm, "field_179154_f", "depthState").get(null));
            cullCap = nestedCap(field(gsm, "field_179167_h", "cullState").get(null));
            lightingCap = field(gsm, "field_179158_b", "lightingState").get(null);
            booleanStateField = field(lightingCap.getClass(), "field_179201_b", "currentState");
        } catch (Throwable t) {
            reflectionFailed = true;
            Myau.LOGGER.warn("[GlCache] GlStateManager cache unreadable, falling back to GL queries", t);
        }
    }

    private static boolean cap(Object state) {
        try {
            return booleanStateField.getBoolean(state);
        } catch (IllegalAccessException e) {
            return false;
        }
    }

    /** False when the GlStateManager cache cannot be read; callers then query GL. */
    public static boolean cacheReadable() {
        reflect();
        return !reflectionFailed;
    }

    /** Active texture unit index (0 = GL_TEXTURE0). */
    public static int activeTextureUnit() {
        if (!cacheReadable()) return GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE) - GL13.GL_TEXTURE0;
        try {
            return activeUnitField.getInt(null);
        } catch (IllegalAccessException e) {
            return 0;
        }
    }

    /** The texture GlStateManager believes is bound on a unit (0..7). */
    public static int boundTexture(int unit) {
        if (!cacheReadable() || unit < 0 || unit >= textureStates.length) {
            return GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        }
        try {
            return textureNameField.getInt(textureStates[unit]);
        } catch (IllegalAccessException e) {
            return 0;
        }
    }

    /**
     * GlStateManager's cached blend factors {@code {src, dst, srcAlpha, dstAlpha}}.
     *
     * @return false when the cache cannot be read ({@code out} is then untouched)
     */
    public static boolean blendFactors(int[] out) {
        if (!cacheReadable() || blendSrcField == null) return false;
        try {
            out[0] = blendSrcField.getInt(blendStateHolder);
            out[1] = blendDstField.getInt(blendStateHolder);
            out[2] = blendSrcAlphaField.getInt(blendStateHolder);
            out[3] = blendDstAlphaField.getInt(blendStateHolder);
            return true;
        } catch (IllegalAccessException e) {
            return false;
        }
    }

    public static boolean blend() { return cacheReadable() ? cap(blendCap) : GL11.glIsEnabled(GL11.GL_BLEND); }

    public static boolean alphaTest() { return cacheReadable() ? cap(alphaCap) : GL11.glIsEnabled(GL11.GL_ALPHA_TEST); }

    public static boolean depthTest() { return cacheReadable() ? cap(depthCap) : GL11.glIsEnabled(GL11.GL_DEPTH_TEST); }

    public static boolean cullFace() { return cacheReadable() ? cap(cullCap) : GL11.glIsEnabled(GL11.GL_CULL_FACE); }

    public static boolean lighting() { return cacheReadable() ? cap(lightingCap) : GL11.glIsEnabled(GL11.GL_LIGHTING); }

    /** Whether texturing is on for the active unit. */
    public static boolean texture2D() {
        if (!cacheReadable()) return GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        try {
            int unit = activeTextureUnit();
            if (unit < 0 || unit >= textureStates.length) return GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
            return cap(texture2DCapField.get(textureStates[unit]));
        } catch (IllegalAccessException e) {
            return true;
        }
    }

    // ── Camera matrices (vanilla's ActiveRenderInfo copies) ──────────────────────────────

    private static boolean matricesReflected;
    private static FloatBuffer modelView, projection;
    private static IntBuffer viewport;

    private static synchronized void reflectMatrices() {
        if (matricesReflected) return;
        matricesReflected = true;
        try {
            Class<?> ari = ActiveRenderInfo.class;
            modelView = (FloatBuffer) field(ari, "field_178812_b", "MODELVIEW").get(null);
            projection = (FloatBuffer) field(ari, "field_178813_c", "PROJECTION").get(null);
            viewport = (IntBuffer) field(ari, "field_178814_a", "VIEWPORT").get(null);
        } catch (Throwable t) {
            modelView = projection = null;
            viewport = null;
            Myau.LOGGER.warn("[GlCache] ActiveRenderInfo matrices unreadable, falling back to GL queries", t);
        }
    }

    /**
     * This frame's world modelview matrix (camera transform), as a fresh view positioned at 0.
     * Valid during the world pass (Render3D and later); 2D code that projects must do so in 3D.
     */
    public static FloatBuffer modelView() {
        reflectMatrices();
        if (modelView == null) {
            FloatBuffer out = org.lwjgl.BufferUtils.createFloatBuffer(16);
            GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, out);
            return out;
        }
        FloatBuffer d = modelView.duplicate();
        d.clear();
        return d;
    }

    /** This frame's world projection matrix, as a fresh view positioned at 0. */
    public static FloatBuffer projection() {
        reflectMatrices();
        if (projection == null) {
            FloatBuffer out = org.lwjgl.BufferUtils.createFloatBuffer(16);
            GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, out);
            return out;
        }
        FloatBuffer d = projection.duplicate();
        d.clear();
        return d;
    }

    /** The world pass viewport, as a fresh view positioned at 0. */
    public static IntBuffer viewport() {
        reflectMatrices();
        if (viewport == null) {
            IntBuffer out = org.lwjgl.BufferUtils.createIntBuffer(16);
            GL11.glGetInteger(GL11.GL_VIEWPORT, out);
            return out;
        }
        IntBuffer d = viewport.duplicate();
        d.clear();
        return d;
    }

    /** Copies the world modelview matrix into {@code dst} (cleared, then rewound). */
    public static void copyModelView(FloatBuffer dst) {
        copy(modelView(), dst);
    }

    /** Copies the world projection matrix into {@code dst} (cleared, then rewound). */
    public static void copyProjection(FloatBuffer dst) {
        copy(projection(), dst);
    }

    /** Copies the world viewport into {@code dst} (cleared, then rewound). */
    public static void copyViewport(IntBuffer dst) {
        IntBuffer src = viewport();
        dst.clear();
        for (int i = 0; i < 4; i++) dst.put(i, src.get(i));
        dst.rewind();
    }

    private static void copy(FloatBuffer src, FloatBuffer dst) {
        dst.clear();
        for (int i = 0; i < 16; i++) dst.put(i, src.get(i));
        dst.rewind();
    }

    // ── OptiFine shaders ─────────────────────────────────────────────────────────────────

    private static Field shaderPackLoaded;
    private static boolean shaderLookupDone;

    /**
     * False while OptiFine shaders are active: they bind programs and framebuffers with raw GL
     * calls we do not see, so the tracked values cannot be relied on.
     */
    public static boolean trusted() {
        if (!shaderLookupDone) {
            shaderLookupDone = true;
            try {
                Class<?> shaders = Class.forName("shadersmod.client.Shaders", false, GlCache.class.getClassLoader());
                shaderPackLoaded = shaders.getDeclaredField("shaderPackLoaded");
                shaderPackLoaded.setAccessible(true);
            } catch (Throwable ignored) {
                try {
                    Class<?> shaders = Class.forName("net.optifine.shaders.Shaders", false, GlCache.class.getClassLoader());
                    shaderPackLoaded = shaders.getDeclaredField("shaderPackLoaded");
                    shaderPackLoaded.setAccessible(true);
                } catch (Throwable ignored2) {
                    shaderPackLoaded = null;
                }
            }
        }
        if (shaderPackLoaded == null) return true;
        try {
            return !shaderPackLoaded.getBoolean(null);
        } catch (Throwable t) {
            return true;
        }
    }

    /** The main framebuffer's id, or 0 when Minecraft draws straight to the window. */
    public static int mainFramebuffer() {
        return OpenGlHelper.isFramebufferEnabled() && mc.getFramebuffer() != null ? mc.getFramebuffer().framebufferObject : 0;
    }
}
