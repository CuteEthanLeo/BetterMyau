package myau.mixin;

import org.spongepowered.asm.mixin.injection.ModifyArg;
import myau.via.ViaHooks;
import myau.via.ViaModernTerrainPhysics;
import myau.via.ViaTerrainSupport;
import myau.via.ViaModernWorldCollision;
import myau.via.ViaModernWorldProtocol;
import net.minecraft.block.Block;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.Blocks;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Uses a single pre-travel terrain sample, just as 26.3 travelInAir does. */
@Mixin(value = EntityLivingBase.class, priority = 900)
public abstract class MixinEntityLivingTerrainVia {
    @Unique private boolean myau$modernTerrainTravel;
    @Unique private float myau$terrainFriction;

    @Inject(method = "moveEntityWithHeading", at = @At("HEAD"), require = 1)
    private void myau$captureTerrain(float strafe, float forward, CallbackInfo callback) {
        EntityLivingBase entity = (EntityLivingBase) (Object) this;
        myau$modernTerrainTravel = ViaHooks.nativeModernTerrainPhysics(entity) && !entity.isInWater() && !entity.isInLava();
        if (myau$modernTerrainTravel && entity.onGround) myau$terrainFriction = ViaTerrainSupport.friction(entity);
    }

    @Redirect(method = "moveEntityWithHeading", at = @At(value = "FIELD", target = "Lnet/minecraft/block/Block;slipperiness:F",
            opcode = Opcodes.GETFIELD), require = 2, expect = 2, allow = 2)
    private float myau$useCapturedTerrain(Block block) {
        return myau$modernTerrainTravel ? myau$terrainFriction : block.slipperiness;
    }

    // The call itself is redirected by MixinEntityLivingBase (strafe event), so only its argument changes here.
    @ModifyArg(method = "moveEntityWithHeading", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/EntityLivingBase;moveFlying(FFF)V", ordinal = 0), index = 2, require = 1)
    private float myau$modernGroundAcceleration(float acceleration) {
        if (!myau$modernTerrainTravel) return acceleration;
        EntityLivingBase entity = (EntityLivingBase) (Object) this;
        return entity.onGround
                ? ViaModernTerrainPhysics.groundAcceleration(entity.getAIMoveSpeed(), myau$terrainFriction)
                : ViaModernTerrainPhysics.airAcceleration(entity.isSprinting());
    }

    @Inject(method = "onLivingUpdate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/EntityLivingBase;moveEntityWithHeading(FF)V", shift = At.Shift.AFTER), require = 1)
    private void myau$modernSlimeStep(CallbackInfo callback) {
        EntityLivingBase entity = (EntityLivingBase) (Object) this;
        if (!ViaHooks.nativeModernTerrainPhysics(entity) || !entity.onGround) return;
        net.minecraft.util.BlockPos sourcePos=ViaTerrainSupport.onPos(entity,0.2F);
        String source=ViaModernWorldCollision.active(entity.worldObj)?ViaModernWorldCollision.stateName(ViaModernWorldProtocol.state(sourcePos)):null;
        if(source==null?entity.worldObj.getBlockState(sourcePos).getBlock()!=Blocks.slime_block:!source.equals("slime_block"))return;
        double factor = ViaModernTerrainPhysics.slimeStepFactor(entity.motionY, entity.isSneaking());
        entity.motionX *= factor;
        entity.motionZ *= factor;
    }
}
