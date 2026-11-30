package myau.mixin;

import myau.via.ViaHooks;
import myau.via.ViaModernWorldProtocol;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Captures the view at interaction time, which the old C08 format cannot carry. */
@Mixin(PlayerControllerMP.class)
public abstract class MixinPlayerControllerMPVia {
    @Unique private ViaModernWorldProtocol.Prediction myau$blockPrediction;
    @Inject(method = "sendUseItem", at = @At("HEAD"))
    private void myau$captureUseItemRotation(EntityPlayer player, World world, ItemStack item,
                                             CallbackInfoReturnable<Boolean> callback) {
        ViaHooks.onNativeUseItem(player);
    }

    @Inject(method = "onPlayerRightClick", at = @At("HEAD"))
    private void myau$captureBlockUseRotation(EntityPlayerSP player, WorldClient world, ItemStack item,
                                              BlockPos pos, EnumFacing face, Vec3 hit,
                                              CallbackInfoReturnable<Boolean> callback) {
        ViaHooks.onNativeUseItem(player);
        myau$blockPrediction=ViaModernWorldProtocol.beginPrediction(world,pos);
    }

    @Inject(method="onPlayerRightClick",at=@At("RETURN"),require=1)
    private void myau$finishBlockPrediction(EntityPlayerSP player,WorldClient world,ItemStack item,
                                            BlockPos pos,EnumFacing face,Vec3 hit,CallbackInfoReturnable<Boolean> callback){
        ViaModernWorldProtocol.endPrediction(myau$blockPrediction);myau$blockPrediction=null;
    }

    @Inject(method="onPlayerDestroyBlock",at=@At("HEAD"),require=1)
    private void myau$beginDestroyPrediction(BlockPos pos,EnumFacing face,CallbackInfoReturnable<Boolean> callback){
        myau$blockPrediction=ViaModernWorldProtocol.beginPrediction(Minecraft.getMinecraft().theWorld,pos);
    }

    @Inject(method="onPlayerDestroyBlock",at=@At("RETURN"),require=1)
    private void myau$finishDestroyPrediction(BlockPos pos,EnumFacing face,CallbackInfoReturnable<Boolean> callback){
        ViaModernWorldProtocol.endPrediction(myau$blockPrediction);myau$blockPrediction=null;
    }
}
