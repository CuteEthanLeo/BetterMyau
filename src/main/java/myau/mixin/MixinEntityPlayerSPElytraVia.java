package myau.mixin;
import myau.via.ViaElytraState;
import net.minecraft.client.entity.EntityPlayerSP;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(EntityPlayerSP.class)
public abstract class MixinEntityPlayerSPElytraVia {
    @Unique private boolean myau$previousElytraJump;
    @Unique private boolean myau$previousCreativeFlight;
    @Inject(method="onLivingUpdate",at=@At(value="INVOKE",target="Lnet/minecraft/util/MovementInput;updatePlayerMoveState()V",shift=At.Shift.BEFORE),require=1)
    private void myau$captureElytraJump(CallbackInfo callback) {
        EntityPlayerSP player=(EntityPlayerSP)(Object)this;
        myau$previousElytraJump=player.movementInput.jump;
        myau$previousCreativeFlight=player.capabilities.isFlying;
    }
    @Inject(method="onLivingUpdate",at=@At(value="INVOKE",target="Lnet/minecraft/client/entity/AbstractClientPlayer;onLivingUpdate()V"),require=1)
    private void myau$startFallFlying(CallbackInfo callback) {
        EntityPlayerSP player=(EntityPlayerSP)(Object)this;
        // LocalPlayer excludes the same jump edge which toggled creative flight, even off.
        if(myau$previousCreativeFlight==player.capabilities.isFlying)
            ViaElytraState.input(player,myau$previousElytraJump);
    }
}
