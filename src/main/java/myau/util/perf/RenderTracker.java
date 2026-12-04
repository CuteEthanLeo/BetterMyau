package myau.util.perf;

import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.entity.Entity;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Small per-frame facts that several render hooks share.
 * <ul>
 *   <li>which entities vanilla actually drew this frame (so Chams can draw the ones in
 *       occlusion-culled chunk sections itself, instead of turning occlusion culling off);</li>
 *   <li>the frustum vanilla used for the entity pass;</li>
 *   <li>{@link #maskPass}: ESP is re-drawing players into its glow mask, so per-entity hooks
 *       (Chams, name tags, culling, the rendered set) must stay out of it;</li>
 *   <li>{@link #cameraInOpaque}: the third-person camera sits inside an opaque block (ViewClip),
 *       so chunk occlusion is relaxed for this frame the way vanilla does for spectators.</li>
 * </ul>
 * All of it is render-thread only.
 */
public final class RenderTracker {
    private RenderTracker() { }

    private static final Map<Entity, Long> rendered = new IdentityHashMap<>();
    private static long frame;
    private static ICamera camera;

    /** ESP is drawing its silhouette mask: hooks must not react to these draws. */
    public static boolean maskPass;

    /** The camera is inside an opaque block this frame (third person with ViewClip). */
    public static boolean cameraInOpaque;

    /** Start of a rendered frame. */
    public static void beginFrame() {
        frame++;
        camera = null;
        if (rendered.size() > 512) rendered.clear();
    }

    public static long frame() {
        return frame;
    }

    /** Vanilla is about to draw the given entity this frame. */
    public static void markRendered(Entity entity) {
        if (entity != null && !maskPass) rendered.put(entity, frame);
    }

    /** Whether vanilla drew the entity earlier in this frame. */
    public static boolean wasRendered(Entity entity) {
        Long f = rendered.get(entity);
        return f != null && f == frame;
    }

    /** Drop entities that left the world so the map does not hold them. */
    public static void forget(Entity entity) {
        rendered.remove(entity);
    }

    public static void setCamera(ICamera c) {
        camera = c;
    }

    /** The frustum of this frame's entity pass, or null before it. */
    public static ICamera camera() {
        return camera;
    }
}
