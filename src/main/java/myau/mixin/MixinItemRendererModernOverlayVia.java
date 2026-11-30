package myau.mixin;

import myau.via.ViaModernBlockOverlay;
import myau.via.ViaModernBlockVisuals;
import myau.via.ViaOffhandBridge;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.renderer.ItemRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.IBakedModel;
import net.minecraft.util.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Honey and other transparent modern states must not inherit a solid proxy's black overlay. */
@Mixin(ItemRenderer.class)
public abstract class MixinItemRendererModernOverlayVia {
    @Unique private BlockPos myau$sourceOverlay;
    @Redirect(method="renderOverlays",at=@At(value="INVOKE",target="Lnet/minecraft/client/entity/EntityPlayerSP;isEntityInsideOpaqueBlock()Z"),require=1,expect=1,allow=1)
    private boolean myau$sourceViewBlocking(EntityPlayerSP player){
        myau$sourceOverlay=null;
        if(!ViaOffhandBridge.active())return player.isEntityInsideOpaqueBlock();
        myau$sourceOverlay=ViaModernBlockOverlay.blockingPosition(player);
        return myau$sourceOverlay!=null;
    }
    @ModifyArg(method="renderOverlays",at=@At(value="INVOKE",target="Lnet/minecraft/client/renderer/ItemRenderer;renderBlockInHand(FLnet/minecraft/client/renderer/texture/TextureAtlasSprite;)V"),index=1,require=1,expect=1,allow=1)
    private TextureAtlasSprite myau$sourceOverlayTexture(TextureAtlasSprite nativeSprite){
        IBakedModel model=myau$sourceOverlay==null?null:ViaModernBlockVisuals.model(myau$sourceOverlay);
        return model==null||model.getParticleTexture()==null?nativeSprite:model.getParticleTexture();
    }
}
