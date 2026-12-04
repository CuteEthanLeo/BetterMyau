package myau.mixin;

import myau.Myau;
import myau.module.Module;
import myau.module.modules.Xray;
import net.minecraft.client.renderer.chunk.SetVisibility;
import net.minecraft.client.renderer.chunk.VisGraph;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Xray needs every chunk section drawn, so while it is on no block counts as opaque for the
 * occlusion graph. Nothing else turns occlusion culling off: Chams draws the players hidden in
 * culled sections itself ({@code Chams.renderHidden}) and ViewClip only relaxes the culling for
 * the frames where the camera really sits inside a block ({@code MixinCompiledChunk}).
 */
@SideOnly(Side.CLIENT)
@Mixin(value = {VisGraph.class}, priority = 9999)
public abstract class MixinVisGraph {
    private static boolean bettermyau$xray() {
        if (Myau.moduleManager == null) return false;
        Module xray = Myau.moduleManager.modules.get(Xray.class);
        return xray != null && xray.isEnabled();
    }

    @Inject(
            method = {"func_178606_a"},
            at = {@At("HEAD")},
            cancellable = true
    )
    private void func_178606_a(CallbackInfo callbackInfo) {
        if (bettermyau$xray()) {
            callbackInfo.cancel();
        }
    }

    @Inject(
            method = {"computeVisibility"},
            at = {@At("HEAD")},
            cancellable = true
    )
    private void computeVisibility(CallbackInfoReturnable<SetVisibility> callbackInfoReturnable) {
        if (bettermyau$xray()) {
            SetVisibility setVisibility = new SetVisibility();
            setVisibility.setAllVisible(true);
            callbackInfoReturnable.setReturnValue(setVisibility);
        }
    }
}
