package myau.mixin;

import myau.module.modules.ChunkAnimator;
import net.minecraft.client.renderer.ChunkRenderContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ChunkAnimator: both chunk drawing paths (VBO and display lists) push the matrix, call
 * preRenderChunk to move to the section, draw it and pop, so an extra translation added here
 * moves exactly that section. require = 0: OptiFine's render regions skip this method, and then
 * the animation simply does not show.
 */
@SideOnly(Side.CLIENT)
@Mixin(ChunkRenderContainer.class)
public abstract class MixinChunkRenderContainer {
    @Inject(method = "preRenderChunk", at = @At("RETURN"), require = 0)
    private void bettermyau$animateChunk(RenderChunk renderChunk, CallbackInfo callbackInfo) {
        float offset = ChunkAnimator.offset(renderChunk.getPosition());
        if (offset != 0.0F) GlStateManager.translate(0.0F, offset, 0.0F);
    }
}
