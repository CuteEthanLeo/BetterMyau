package myau.mixin;

import myau.via.ViaCosmeticSwordController;
import myau.via.ViaHooks;
import myau.via.ViaModernItemUsePhysics;
import myau.via.ViaModernSwimmingState;
import myau.via.ViaOffhandState;
import myau.via.ViaOffhandBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Real modern item use retains its modern movement cut after native input listeners: the priority
 * puts these hooks after the client's own at the same points. Whether using an item stops a
 * sprint is decided in MixinEntityPlayerSP, which already redirects those checks (ViaHooks.usingPreventsSprint).
 */
@Mixin(value = EntityPlayerSP.class, priority = 1500)
public abstract class MixinEntityPlayerSPItemUseVia {
    @Shadow protected int sprintToggleTimer;
    @Unique private ItemStack myau$realUseStack;
    @Unique private Object myau$realUseSession;
    @Unique private boolean myau$realUseOffhand;
    @Unique private float myau$realUseStrafe;
    @Unique private float myau$realUseForward;
    @Unique private int myau$realUseSprintToggle;

    @Inject(method = "onLivingUpdate", at = @At("HEAD"), require = 1, expect = 1, allow = 1)
    private void myau$resetRealUse(CallbackInfo callback) {
        myau$realUseStack = null;
        myau$realUseSession = null;
        myau$realUseOffhand = false;
    }

    @Inject(method = "onLivingUpdate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/entity/EntityPlayerSP;isUsingItem()Z", ordinal = 0),
            require = 1, expect = 1, allow = 1)
    private void myau$captureRealUse(CallbackInfo callback) {
        EntityPlayerSP player = (EntityPlayerSP) (Object) this;
        Object session = ViaHooks.nativeInteractionSessionIdentity(player);
        myau$realUseOffhand = session == null && ViaOffhandState.using(player);
        if (myau$realUseOffhand) session = ViaOffhandBridge.sessionIdentity();
        if (session == null || player.isRiding()) return;
        // Capture before the conditional legacy .2 cut, including a currently idle hand.
        // Input listeners can start/release use or replace the stack before travel.
        myau$realUseStack = player.isUsingItem() && !myau$cosmeticUse(player) ? player.getItemInUse() : null;
        myau$realUseSession = session;
        myau$realUseStrafe = player.movementInput.moveStrafe;
        myau$realUseForward = player.movementInput.moveForward;
        myau$realUseSprintToggle = sprintToggleTimer;
    }

    @Inject(method = "onLivingUpdate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/entity/EntityPlayerSP;getFoodStats()Lnet/minecraft/util/FoodStats;"),
            require = 1, expect = 1, allow = 1)
    private void myau$realUseBeforeSprint(CallbackInfo callback) {
        EntityPlayerSP player = (EntityPlayerSP) (Object) this;
        if (myau$realUseSession == null || !player.isUsingItem() || myau$cosmeticUse(player)
                || (myau$realUseOffhand ? ViaOffhandBridge.sessionIdentity()
                    : ViaHooks.nativeInteractionSessionIdentity(player)) != myau$realUseSession) return;
        // Sprint eligibility reads scaled input, so correct the carrier's .2 cut here too,
        // before native forward-threshold checks can stop an otherwise valid spear sprint.
        ItemStack current = player.getItemInUse();
        // A sprint that is already running goes on while an item is used (26.3 only keeps one
        // from starting), so the check that follows reads the input unscaled then; the movement
        // itself is scaled before travel, below.
        float multiplier = player.isSprinting() ? 1.0F : ViaModernItemUsePhysics.speedMultiplier(current);
        player.movementInput.moveStrafe = myau$realUseStrafe * multiplier;
        player.movementInput.moveForward = myau$realUseForward * multiplier;
        if (ViaModernItemUsePhysics.canSprint(current)) sprintToggleTimer = myau$realUseSprintToggle;
    }

    @Inject(method = "onLivingUpdate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/entity/AbstractClientPlayer;onLivingUpdate()V"),
            require = 1, expect = 1, allow = 1)
    private void myau$realUseBeforeTravel(CallbackInfo callback) {
        EntityPlayerSP player = (EntityPlayerSP) (Object) this;
        if (myau$realUseSession == null
                || (myau$realUseOffhand ? ViaOffhandBridge.sessionIdentity()
                    : ViaHooks.nativeInteractionSessionIdentity(player)) != myau$realUseSession
                || player.isRiding() || myau$cosmeticUse(player)) return;
        if (!player.isUsingItem()) {
            if (myau$realUseStack != null) {
                // Release/completion can run after native's earlier .2 multiplication.
                // Modern modifyInput checks current use, for consumables and weapons alike.
                player.movementInput.moveStrafe = myau$realUseStrafe;
                player.movementInput.moveForward = myau$realUseForward;
            }
            return;
        }
        ItemStack current = player.getItemInUse();
        float multiplier = ViaModernItemUsePhysics.speedMultiplier(current);
        player.movementInput.moveStrafe = myau$realUseStrafe * multiplier;
        player.movementInput.moveForward = myau$realUseForward * multiplier;
        // Using an item keeps a sprint from starting (ViaHooks.usingPreventsSprint); it does not end one.
    }

    @Unique
    private static boolean myau$cosmeticUse(EntityPlayerSP player) {
        return ViaCosmeticSwordController.isCosmeticSwordUse(player);
    }
}
