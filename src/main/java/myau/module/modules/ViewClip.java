package myau.module.modules;

import myau.module.Module;

/**
 * Lets the third-person camera pass through blocks. The camera collision and fog changes live
 * in MixinEntityRenderer; chunk occlusion is only relaxed while the camera actually sits inside
 * an opaque block (RenderTracker.cameraInOpaque), so toggling needs no chunk rebuild.
 */
public class ViewClip extends Module {
    public ViewClip() {
        super("ViewClip", false);
    }
}
