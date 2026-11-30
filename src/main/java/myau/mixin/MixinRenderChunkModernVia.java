package myau.mixin;

import myau.via.ViaModernBlockVisuals;
import myau.via.ViaModernBlockRenderCatalog;
import myau.via.ViaModernSpecialBlockVisuals;
import myau.via.ViaModernWorldProtocol;
import java.util.Iterator;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumWorldBlockLayer;
import net.minecraft.world.IBlockAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Lets source geometry reach the dispatcher when ViaBackwards used an air proxy. */
@Mixin(RenderChunk.class)
public abstract class MixinRenderChunkModernVia {
    @Unique private BlockPos myau$sourceRenderPosition;
    @Unique private int myau$sourceRenderState=-1;

    // Both vanilla/Forge's MutableBlockPos and OptiFine's BlockPosM use this iterator.
    // Capturing here avoids depending on their different chunk-cache types or locals.
    @Redirect(method="rebuildChunk(FFFLnet/minecraft/client/renderer/chunk/ChunkCompileTaskGenerator;)V",
            at=@At(value="INVOKE",target="Ljava/util/Iterator;next()Ljava/lang/Object;",remap=false),
            require=1,expect=1,allow=1)
    private Object myau$captureSourceRenderPosition(Iterator<?> iterator) {
        Object next=iterator.next();
        myau$sourceRenderPosition=next instanceof BlockPos?(BlockPos)next:null;
        myau$sourceRenderState=ViaModernWorldProtocol.state(myau$sourceRenderPosition);
        return next;
    }

    @Redirect(method="rebuildChunk(FFFLnet/minecraft/client/renderer/chunk/ChunkCompileTaskGenerator;)V",
            at=@At(value="INVOKE",target="Lnet/minecraft/block/Block;getRenderType()I"),
            require=1,expect=1,allow=1)
    private int myau$renderSourceAirProxy(Block block) {
        return ViaModernBlockVisuals.renderType(block,myau$sourceRenderPosition);
    }

    @Redirect(method="rebuildChunk(FFFLnet/minecraft/client/renderer/chunk/ChunkCompileTaskGenerator;)V",
            at=@At(value="INVOKE",target="Lnet/minecraft/world/IBlockAccess;extendedLevelsInChunkCache()Z"),require=0,allow=1)
    private boolean myau$sourceSectionIsNotEmpty(IBlockAccess cache) {
        return cache.extendedLevelsInChunkCache()&&!ViaModernWorldProtocol.hasRenderableSection(((RenderChunk)(Object)this).getPosition());
    }

    @Redirect(method="rebuildChunk(FFFLnet/minecraft/client/renderer/chunk/ChunkCompileTaskGenerator;)V",
            at=@At(value="INVOKE",target="Lnet/minecraft/block/Block;isOpaqueCube()Z"),require=1,expect=1,allow=1)
    private boolean myau$sourceChunkOcclusion(Block block) {
        return ViaModernBlockRenderCatalog.opaque(myau$sourceRenderState,block.isOpaqueCube());
    }

    // Forge admits each layer through canRenderInLayer, while vanilla/OptiFine query getBlockLayer.
    @Redirect(method="rebuildChunk(FFFLnet/minecraft/client/renderer/chunk/ChunkCompileTaskGenerator;)V",
            at=@At(value="INVOKE",target="Lnet/minecraft/block/Block;canRenderInLayer(Lnet/minecraft/util/EnumWorldBlockLayer;)Z",remap=false),require=0,allow=1)
    private boolean myau$sourceForgeLayer(Block block,EnumWorldBlockLayer layer) {
        if(!ViaModernBlockVisuals.hasModel(myau$sourceRenderState))return block.canRenderInLayer(layer);
        return layer==ViaModernBlockRenderCatalog.renderLayer(myau$sourceRenderState,block.getBlockLayer());
    }

    @Redirect(method="rebuildChunk(FFFLnet/minecraft/client/renderer/chunk/ChunkCompileTaskGenerator;)V",
            at=@At(value="INVOKE",target="Lnet/minecraft/block/Block;getBlockLayer()Lnet/minecraft/util/EnumWorldBlockLayer;"),require=0,allow=1)
    private EnumWorldBlockLayer myau$sourceNativeLayer(Block block) {
        return ViaModernBlockVisuals.hasModel(myau$sourceRenderState)?ViaModernBlockRenderCatalog.renderLayer(myau$sourceRenderState,block.getBlockLayer()):block.getBlockLayer();
    }

    @Redirect(method="rebuildChunk(FFFLnet/minecraft/client/renderer/chunk/ChunkCompileTaskGenerator;)V",
            at=@At(value="INVOKE",target="Lnet/minecraft/block/Block;hasTileEntity(Lnet/minecraft/block/state/IBlockState;)Z",remap=false),require=0,allow=1)
    private boolean myau$sourceForgeTileRenderer(Block block,IBlockState state) {
        return !ViaModernSpecialBlockVisuals.replacesNativeRenderer(myau$sourceRenderState)&&block.hasTileEntity(state);
    }

    @Redirect(method="rebuildChunk(FFFLnet/minecraft/client/renderer/chunk/ChunkCompileTaskGenerator;)V",
            at=@At(value="INVOKE",target="Lnet/minecraft/block/Block;hasTileEntity()Z"),require=0,allow=1)
    private boolean myau$sourceNativeTileRenderer(Block block) {
        return !ViaModernSpecialBlockVisuals.replacesNativeRenderer(myau$sourceRenderState)&&block.hasTileEntity();
    }

    // OptiFine M5 replaces both native/Forge calls with its reflection bridge.
    @Redirect(method="rebuildChunk(FFFLnet/minecraft/client/renderer/chunk/ChunkCompileTaskGenerator;)V",
            at=@At(value="INVOKE",target="Lnet/optifine/reflect/ReflectorForge;blockHasTileEntity(Lnet/minecraft/block/state/IBlockState;)Z",remap=false),require=0,allow=1)
    private boolean myau$sourceOptifineTileRenderer(IBlockState state) {
        return !ViaModernSpecialBlockVisuals.replacesNativeRenderer(myau$sourceRenderState)&&state.getBlock().hasTileEntity(state);
    }
}
