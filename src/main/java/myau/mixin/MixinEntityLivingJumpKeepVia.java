package myau.mixin;

import myau.via.ViaHooks;
import net.minecraft.entity.EntityLivingBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 26.3 jumps to the larger of the jump power and the upward speed the player already has
 * (LivingEntity.jumpFromGround: Math.max(jumpPower, movement.y)). 1.8 overwrites it, so holding
 * jump on a slime block, or when knocked upwards, would throw the bounce or the knockback away.
 */
@Mixin(EntityLivingBase.class)
public abstract class MixinEntityLivingJumpKeepVia {
    @Unique private double myau$upwardBeforeJump;
    @Unique private boolean myau$keepUpward;

    @Inject(method = "jump", at = @At("HEAD"), require = 1)
    private void myau$rememberUpward(CallbackInfo callback) {
        EntityLivingBase entity = (EntityLivingBase) (Object) this;
        myau$keepUpward = ViaHooks.nativeModernTerrainPhysics(entity);
        if (myau$keepUpward) myau$upwardBeforeJump = entity.motionY;
    }

    @Inject(method = "jump", at = @At("RETURN"), require = 1)
    private void myau$keepUpward(CallbackInfo callback) {
        if (!myau$keepUpward) return;
        myau$keepUpward = false;
        EntityLivingBase entity = (EntityLivingBase) (Object) this;
        if (myau$upwardBeforeJump > entity.motionY) entity.motionY = myau$upwardBeforeJump;
    }
}
