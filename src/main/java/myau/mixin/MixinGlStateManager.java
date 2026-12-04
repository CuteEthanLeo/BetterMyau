package myau.mixin;

import myau.util.perf.HudCache;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * While a HUD layer is being drawn into its framebuffer, every blend function keeps its colour
 * factors but gets {@code (ONE, ONE_MINUS_SRC_ALPHA)} as alpha factors, so the layer holds
 * premultiplied colour and composites back exactly (see {@link HudCache}). Redirects of the GL
 * calls only, so nothing is allocated and nothing runs when GlStateManager skips the call.
 */
@SideOnly(Side.CLIENT)
@Mixin(GlStateManager.class)
public abstract class MixinGlStateManager {
    @Redirect(method = "blendFunc", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glBlendFunc(II)V", remap = false), require = 0)
    private static void bettermyau$blendFunc(int src, int dst) {
        HudCache.glBlendFunc(src, dst);
    }

    @Redirect(method = "tryBlendFuncSeparate", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/OpenGlHelper;glBlendFunc(IIII)V"), require = 0)
    private static void bettermyau$blendFuncSeparate(int src, int dst, int srcAlpha, int dstAlpha) {
        HudCache.glBlendFuncSeparate(src, dst, srcAlpha, dstAlpha);
    }
}
