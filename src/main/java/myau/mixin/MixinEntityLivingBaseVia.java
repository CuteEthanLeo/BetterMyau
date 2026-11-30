package myau.mixin;

import myau.via.ViaHooks;
import myau.via.ViaModernMovementPhysics;
import net.minecraft.entity.EntityLivingBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps the local native movement cutoff consistent with the selected translated protocol. */
@Mixin(EntityLivingBase.class)
public abstract class MixinEntityLivingBaseVia {
    @Unique
    private int myau$movementPhysicsMode;

    @Inject(method = "onLivingUpdate", at = @At(value = "INVOKE", target = "Ljava/lang/Math;abs(D)D", ordinal = 0),
            require = 1, expect = 1, allow = 1)
    private void myau$filterModernMotion(CallbackInfo callback) {
        EntityLivingBase entity = (EntityLivingBase) (Object) this;
        myau$movementPhysicsMode = ViaHooks.nativeMovementPhysicsMode(entity);
        if (myau$movementPhysicsMode != ViaModernMovementPhysics.MODERN_HORIZONTAL_VECTOR) return;
        if (ViaModernMovementPhysics.stopHorizontal(entity.motionX, entity.motionZ)) {
            entity.motionX = 0.0D;
            entity.motionZ = 0.0D;
        }
        entity.motionY = ViaModernMovementPhysics.stopVertical(entity.motionY);
    }

    @ModifyConstant(method = "onLivingUpdate", constant = @Constant(doubleValue = 0.005D),
            require = 3, expect = 3, allow = 3)
    private double myau$modernMotionThreshold(double original) {
        return ViaModernMovementPhysics.threshold(myau$movementPhysicsMode, original);
    }
}
