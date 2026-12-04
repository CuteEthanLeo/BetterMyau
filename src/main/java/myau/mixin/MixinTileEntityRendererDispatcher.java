package myau.mixin;

import myau.util.perf.OcclusionCuller;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Occlusion culling for tile entities: chests, signs, skulls, banners and the like that are
 * completely hidden behind opaque blocks are not drawn. Item-form tile entities (the chest in
 * the hand or inventory) have no world and are never culled.
 */
@SideOnly(Side.CLIENT)
@Mixin(value = {TileEntityRendererDispatcher.class}, priority = 9999)
public abstract class MixinTileEntityRendererDispatcher {
    @Inject(method = "renderTileEntityAt(Lnet/minecraft/tileentity/TileEntity;DDDFI)V", at = @At("HEAD"), cancellable = true)
    private void onRenderTileEntity(TileEntity tileEntityIn, double x, double y, double z, float partialTicks, int destroyStage, CallbackInfo ci) {
        if (OcclusionCuller.isCulled(tileEntityIn)) {
            ci.cancel();
        }
    }
}
