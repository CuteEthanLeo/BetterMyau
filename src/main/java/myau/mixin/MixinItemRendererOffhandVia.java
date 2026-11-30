package myau.mixin;

import myau.via.ViaModernItemUsePhysics;
import myau.via.ViaModernShieldRenderer;
import myau.via.ViaModernWeaponRenderer;
import myau.via.ViaOffhandBridge;
import myau.via.ViaOffhandState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.ItemRenderer;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.item.EnumAction;
import net.minecraft.item.ItemStack;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Renders the server-confirmed offhand using the native item renderer and its use transforms. */
@Mixin(ItemRenderer.class)
public abstract class MixinItemRendererOffhandVia {
    @Shadow private Minecraft mc;
    @Shadow private ItemStack itemToRender;
    @Shadow private float equippedProgress;
    @Shadow private float prevEquippedProgress;
    @Unique private ItemStack myau$offhandToRender;
    @Unique private float myau$offhandEquipped;
    @Unique private float myau$previousOffhandEquipped;
    @Unique private Object myau$offhandWorld;
    @Unique private AbstractClientPlayer myau$offhandOwner;

    @Shadow protected abstract void transformFirstPersonItem(float equipProgress, float swingProgress);

    @Shadow protected abstract void performDrinking(AbstractClientPlayer player, float partialTicks);

    @Shadow protected abstract void doBlockTransformations();

    @Shadow protected abstract void doBowTransformations(float partialTicks, AbstractClientPlayer player);

    @Shadow protected abstract void rotateArroundXAndY(float pitch, float yaw);

    @Shadow protected abstract void setLightMapFromPlayer(AbstractClientPlayer player);

    @Shadow protected abstract void rotateWithPlayerRotations(EntityPlayerSP player, float partialTicks);

    /** A shield owns its hand transform; native sword/bow animations must not be accumulated. */
    @Inject(method = "renderItemInFirstPerson", at = @At("HEAD"), cancellable = true,
            require = 1, expect = 1, allow = 1)
    private void myau$renderUnfairMainShield(float partialTicks, CallbackInfo callback) {
        if (!ViaOffhandBridge.active() || mc == null || mc.thePlayer == null
                || !(ViaModernItemUsePhysics.isShield(itemToRender) || ViaModernWeaponRenderer.handles(itemToRender)
                || !ViaModernWeaponRenderer.shouldRenderHand(mc.thePlayer, false))) return;
        EntityPlayerSP player = mc.thePlayer;
        rotateArroundXAndY(player.prevRotationPitch + (player.rotationPitch - player.prevRotationPitch) * partialTicks,
                player.prevRotationYaw + (player.rotationYaw - player.prevRotationYaw) * partialTicks);
        setLightMapFromPlayer(player);
        rotateWithPlayerRotations(player, partialTicks);
        GlStateManager.enableRescaleNormal();
        GlStateManager.pushMatrix();
        try {
            boolean blocking = !ViaOffhandState.using(player)
                    && ViaModernShieldRenderer.isActivelyBlocking(player, itemToRender);
            float equip = 1F - (prevEquippedProgress + (equippedProgress - prevEquippedProgress) * partialTicks);
            if (!ViaModernWeaponRenderer.shouldRenderHand(player, false)) {
                // Charging a two-handed weapon in the offhand hides the main-hand item.
            } else if (ViaModernWeaponRenderer.handles(itemToRender)) {
                ViaModernWeaponRenderer.renderFirstPerson(player, itemToRender, false, equip,
                        player.getSwingProgress(partialTicks), partialTicks);
            } else ViaModernShieldRenderer.renderFirstPerson(player, itemToRender, false, blocking, equip,
                    blocking ? 0F : player.getSwingProgress(partialTicks));
        } finally {
            GlStateManager.popMatrix();
            GlStateManager.disableRescaleNormal();
            RenderHelper.disableStandardItemLighting();
        }
        myau$renderOffhand(partialTicks, callback);
        callback.cancel();
    }

    @Inject(method = "updateEquippedItem", at = @At("HEAD"), require = 1, expect = 1, allow = 1)
    private void myau$updateOffhandEquip(CallbackInfo callback) {
        myau$previousOffhandEquipped = myau$offhandEquipped;
        if (!ViaOffhandBridge.active() || mc == null || mc.thePlayer == null) {
            myau$offhandToRender = null;
            myau$offhandEquipped = myau$previousOffhandEquipped = 0.0F;
            myau$offhandOwner = null;
            myau$offhandWorld = null;
            return;
        }
        if (myau$offhandOwner != mc.thePlayer || myau$offhandWorld != mc.theWorld) {
            myau$offhandToRender = null;
            myau$offhandEquipped = myau$previousOffhandEquipped = 0.0F;
            myau$offhandOwner = mc.thePlayer;
            myau$offhandWorld = mc.theWorld;
        }
        ItemStack stack = ViaOffhandState.get(mc.thePlayer);
        boolean same = myau$offhandToRender == stack || myau$offhandToRender != null && stack != null
                && myau$offhandToRender.isItemEqual(stack)
                && ItemStack.areItemStackTagsEqual(myau$offhandToRender, stack);
        if (same) myau$offhandToRender = stack;
        float change = (same ? 1.0F : 0.0F) - myau$offhandEquipped;
        myau$offhandEquipped += Math.max(-0.4F, Math.min(0.4F, change));
        if (myau$offhandEquipped < 0.1F) myau$offhandToRender = stack;
    }

    // Only the main-hand branch is redirected: native drink/bow helpers still see the real use count.
    @Redirect(method = "renderItemInFirstPerson", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/entity/AbstractClientPlayer;getItemInUseCount()I"),
            require = 1, expect = 1, allow = 1)
    private int myau$mainHandUseCount(AbstractClientPlayer player) {
        return ViaOffhandBridge.active() && ViaOffhandState.using(player) ? 0 : player.getItemInUseCount();
    }

    @Inject(method = "renderItemInFirstPerson", at = @At("TAIL"), require = 1, expect = 1, allow = 1)
    private void myau$renderOffhand(float partialTicks, CallbackInfo callback) {
        if (!ViaOffhandBridge.active() || mc == null || mc.thePlayer == null
                || myau$offhandOwner != mc.thePlayer || myau$offhandWorld != mc.theWorld
                || mc.gameSettings.thirdPersonView != 0 || mc.thePlayer.isSpectator()
                || !ViaModernWeaponRenderer.shouldRenderHand(mc.thePlayer, true)) return;
        ItemStack stack = myau$offhandToRender;
        if (stack == null) return;
        ItemStack saved = itemToRender;
        boolean culling = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        GlStateManager.enableRescaleNormal();
        RenderHelper.enableStandardItemLighting();
        GlStateManager.pushMatrix();
        try {
            itemToRender = stack;
            GlStateManager.disableCull();
            float equip = 1.0F - (myau$previousOffhandEquipped
                    + (myau$offhandEquipped - myau$previousOffhandEquipped) * partialTicks);
            boolean using = ViaOffhandState.using(mc.thePlayer)
                    && ViaOffhandState.get(mc.thePlayer) == stack;
            if (ViaModernItemUsePhysics.isShield(stack)) {
                ViaModernShieldRenderer.renderFirstPerson(mc.thePlayer, stack, true, using, equip,
                        using ? 0F : ViaOffhandState.swingProgress(mc.thePlayer, partialTicks));
                return;
            }
            if (ViaModernWeaponRenderer.handles(stack)) {
                ViaModernWeaponRenderer.renderFirstPerson(mc.thePlayer, stack, true, equip,
                        ViaOffhandState.swingProgress(mc.thePlayer, partialTicks), partialTicks);
                return;
            }
            GlStateManager.scale(-1.0F, 1.0F, 1.0F);
            EnumAction action = ViaModernItemUsePhysics.isShield(stack) ? EnumAction.BLOCK : stack.getItemUseAction();
            if (using && (action == EnumAction.EAT || action == EnumAction.DRINK)) {
                performDrinking(mc.thePlayer, partialTicks);
            }
            transformFirstPersonItem(equip, using ? 0.0F : ViaOffhandState.swingProgress(mc.thePlayer, partialTicks));
            if (using && action == EnumAction.BLOCK) doBlockTransformations();
            else if (using && action == EnumAction.BOW) doBowTransformations(partialTicks, mc.thePlayer);
            ((ItemRenderer) (Object) this).renderItem(mc.thePlayer, stack,
                    ItemCameraTransforms.TransformType.FIRST_PERSON);
        } finally {
            itemToRender = saved;
            GlStateManager.popMatrix();
            if (culling) GlStateManager.enableCull();
            else GlStateManager.disableCull();
            GlStateManager.disableRescaleNormal();
            RenderHelper.disableStandardItemLighting();
        }
    }
}
