package myau.mixin;

import myau.util.perf.RenderTracker;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ViewClip: while the third-person camera is inside an opaque block, the chunk flood fill may
 * pass through any section, the same relaxation vanilla applies to a spectator inside a block.
 * Every other frame keeps normal occlusion culling.
 */
@SideOnly(Side.CLIENT)
@Mixin(value = {CompiledChunk.class}, priority = 9999)
public abstract class MixinCompiledChunk {
    @Inject(method = {"isVisible"}, at = {@At("HEAD")}, cancellable = true, require = 0)
    private void bettermyau$cameraInBlock(EnumFacing from, EnumFacing to, CallbackInfoReturnable<Boolean> cir) {
        if (RenderTracker.cameraInOpaque) cir.setReturnValue(true);
    }
}
