package myau.mixin;

import myau.ui.glass.GlCache;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Remembers the shader program and framebuffer every OpenGlHelper bind sets, so per-frame code
 * can restore them from {@link GlCache} instead of asking GL (which stalls on the driver).
 */
@SideOnly(Side.CLIENT)
@Mixin(value = {OpenGlHelper.class}, priority = 9999)
public abstract class MixinOpenGlHelper {
    @Inject(method = {"glUseProgram"}, at = {@At("HEAD")})
    private static void bettermyau$noteProgram(int program, CallbackInfo ci) {
        GlCache.noteProgram(program);
    }

    @Inject(method = {"glBindFramebuffer"}, at = {@At("HEAD")})
    private static void bettermyau$noteFramebuffer(int target, int framebuffer, CallbackInfo ci) {
        GlCache.noteFramebuffer(target, framebuffer);
    }
}
