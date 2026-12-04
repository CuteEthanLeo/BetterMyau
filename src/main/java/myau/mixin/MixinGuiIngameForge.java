package myau.mixin;

import myau.Myau;
import myau.event.EventManager;
import myau.events.Render2DEvent;
import myau.module.modules.NickHider;
import myau.util.perf.HudCache;
import myau.util.perf.HudElements;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraftforge.client.GuiIngameForge;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@SideOnly(Side.CLIENT)
@Mixin(value = {GuiIngameForge.class}, priority = 9999)
public abstract class MixinGuiIngameForge {
    @Inject(
            method = {"renderGameOverlay"},
            at = {@At(
                    value = "INVOKE",
                    target = "Lnet/minecraftforge/client/GuiIngameForge;renderTitle(IIF)V",
                    shift = At.Shift.AFTER,
                    remap = false
            )}
    )
    private void renderGameOverlay(float float1, CallbackInfo callbackInfo) {
        myau.ui.glass.GlassBlur.invalidate();
        // Whatever ran before (vanilla, other mods, the 3D pass) may have left GL out of step
        // with GlStateManager's cache; resync so glass text and shadows blend correctly.
        myau.ui.glass.GlState.hudDefaults();
        EventManager.call(new Render2DEvent(float1));
        myau.ui.glass.GlState.hudDefaults();
    }

    /** The drawn crosshair replaces the vanilla texture, in the same layer. */
    @Inject(method = "renderCrosshairs", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void bettermyau$crosshair(int width, int height, CallbackInfo ci) {
        myau.module.modules.Crosshair crosshair = myau.module.modules.Crosshair.instance();
        if (crosshair != null && crosshair.isEnabled() && crosshair.render()) ci.cancel();
    }

    // ── The glass dock (Hotbar module) draws these itself in the 2D pass.

    @Inject(method = "renderTooltip", at = @At("HEAD"), cancellable = true, require = 0)
    private void bettermyau$hotbar(net.minecraft.client.gui.ScaledResolution res, float partialTicks, CallbackInfo ci) {
        if (myau.module.modules.Hotbar.replacesHotbar()) ci.cancel();
    }

    @Inject(method = "renderToolHightlight", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void bettermyau$heldItemName(net.minecraft.client.gui.ScaledResolution res, CallbackInfo ci) {
        if (myau.module.modules.Hotbar.replacesHotbar()) {
            ci.cancel();
            return;
        }
        // HUD cache: the name fades by game ticks, so it is redrawn once per tick and reused between.
        if (HudElements.heldNameBegin((GuiIngame) (Object) this, res) == HudCache.REPLAY) ci.cancel();
    }

    @Inject(method = "renderToolHightlight", at = @At("RETURN"), remap = false, require = 0)
    private void bettermyau$heldItemNameEnd(net.minecraft.client.gui.ScaledResolution res, CallbackInfo ci) {
        HudElements.heldNameEnd();
    }

    @Inject(method = {"renderHealth", "renderArmor", "renderFood", "renderAir", "renderHealthMount", "renderExperience", "renderJumpBar"},
            at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void bettermyau$status(int width, int height, CallbackInfo ci) {
        if (!myau.module.modules.Hotbar.replacesStatus()) return;
        // Whatever other mods stack above the vanilla bars should clear the dock instead.
        int reserved = myau.module.modules.Hotbar.reservedHeight();
        if (GuiIngameForge.left_height < reserved) GuiIngameForge.left_height = reserved;
        if (GuiIngameForge.right_height < reserved) GuiIngameForge.right_height = reserved;
        ci.cancel();
    }

    @Redirect(
            method = {"renderExperience"},
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/client/entity/EntityPlayerSP;experience:F"
            )
    )
    private float renderExperience(EntityPlayerSP entityPlayerSP) {
        if (Myau.moduleManager == null) {
            return entityPlayerSP.experience;
        } else {
            NickHider event = (NickHider) Myau.moduleManager.modules.get(NickHider.class);
            return event.isEnabled() && event.level.getValue() ? 0.0F : entityPlayerSP.experience;
        }
    }

    @Redirect(
            method = {"renderExperience"},
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/client/entity/EntityPlayerSP;experienceLevel:I"
            )
    )
    private int renderExperienceLevel(EntityPlayerSP entityPlayerSP) {
        if (Myau.moduleManager == null) {
            return entityPlayerSP.experienceLevel;
        } else {
            NickHider event = (NickHider) Myau.moduleManager.modules.get(NickHider.class);
            return event.isEnabled() && event.level.getValue() ? 0 : entityPlayerSP.experienceLevel;
        }
    }

    // ── HUD cache (PerformanceOptimizer "hud-cache"): each element's body, between Forge's
    //    pre(TYPE) and post(TYPE), is drawn into its own framebuffer when it changes and copied
    //    back in place otherwise. pre(TYPE) and post(TYPE) still fire every frame, in order;
    //    a cancelled pre still skips the element. See HudCache and HudElements.

    @Shadow(remap = false)
    private void post(RenderGameOverlayEvent.ElementType type) {
    }

    /** On a replay the cached image is already on screen: fire post(TYPE) as Forge would and skip the body. */
    @Unique
    private boolean bettermyau$replayed(HudCache.Element element, RenderGameOverlayEvent.ElementType type, int width, int height) {
        if (HudElements.status(element, width, height) != HudCache.REPLAY) return false;
        this.post(type);
        return true;
    }

    // Health, armour, hunger, air: the body starts with mc.mcProfiler.startSection(...).
    @Inject(method = "renderHealth", at = @At(value = "INVOKE", target = "Lnet/minecraft/profiler/Profiler;startSection(Ljava/lang/String;)V", ordinal = 0, remap = true),
            cancellable = true, remap = false, require = 0)
    private void bettermyau$healthBegin(int width, int height, CallbackInfo ci) {
        if (this.bettermyau$replayed(HudCache.Element.HEALTH, RenderGameOverlayEvent.ElementType.HEALTH, width, height)) ci.cancel();
    }

    @Inject(method = "renderHealth", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/client/GuiIngameForge;post(Lnet/minecraftforge/client/event/RenderGameOverlayEvent$ElementType;)V", remap = false), remap = false, require = 0)
    private void bettermyau$healthEnd(int width, int height, CallbackInfo ci) {
        HudElements.statusEnd(HudCache.Element.HEALTH);
    }

    @Inject(method = "renderArmor", at = @At(value = "INVOKE", target = "Lnet/minecraft/profiler/Profiler;startSection(Ljava/lang/String;)V", ordinal = 0, remap = true),
            cancellable = true, remap = false, require = 0)
    private void bettermyau$armorBegin(int width, int height, CallbackInfo ci) {
        if (this.bettermyau$replayed(HudCache.Element.ARMOR, RenderGameOverlayEvent.ElementType.ARMOR, width, height)) ci.cancel();
    }

    @Inject(method = "renderArmor", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/client/GuiIngameForge;post(Lnet/minecraftforge/client/event/RenderGameOverlayEvent$ElementType;)V", remap = false), remap = false, require = 0)
    private void bettermyau$armorEnd(int width, int height, CallbackInfo ci) {
        HudElements.statusEnd(HudCache.Element.ARMOR);
    }

    @Inject(method = "renderFood", at = @At(value = "INVOKE", target = "Lnet/minecraft/profiler/Profiler;startSection(Ljava/lang/String;)V", ordinal = 0, remap = true),
            cancellable = true, remap = false, require = 0)
    private void bettermyau$foodBegin(int width, int height, CallbackInfo ci) {
        if (this.bettermyau$replayed(HudCache.Element.FOOD, RenderGameOverlayEvent.ElementType.FOOD, width, height)) ci.cancel();
    }

    @Inject(method = "renderFood", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/client/GuiIngameForge;post(Lnet/minecraftforge/client/event/RenderGameOverlayEvent$ElementType;)V", remap = false), remap = false, require = 0)
    private void bettermyau$foodEnd(int width, int height, CallbackInfo ci) {
        HudElements.statusEnd(HudCache.Element.FOOD);
    }

    @Inject(method = "renderAir", at = @At(value = "INVOKE", target = "Lnet/minecraft/profiler/Profiler;startSection(Ljava/lang/String;)V", ordinal = 0, remap = true),
            cancellable = true, remap = false, require = 0)
    private void bettermyau$airBegin(int width, int height, CallbackInfo ci) {
        if (this.bettermyau$replayed(HudCache.Element.AIR, RenderGameOverlayEvent.ElementType.AIR, width, height)) ci.cancel();
    }

    @Inject(method = "renderAir", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/client/GuiIngameForge;post(Lnet/minecraftforge/client/event/RenderGameOverlayEvent$ElementType;)V", remap = false), remap = false, require = 0)
    private void bettermyau$airEnd(int width, int height, CallbackInfo ci) {
        HudElements.statusEnd(HudCache.Element.AIR);
    }

    // Mount health: the body starts with mc.mcProfiler.endStartSection("mountHealth").
    @Inject(method = "renderHealthMount",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/profiler/Profiler;endStartSection(Ljava/lang/String;)V", ordinal = 0, remap = true),
            cancellable = true, remap = false, require = 0)
    private void bettermyau$mountBegin(int width, int height, CallbackInfo ci) {
        if (this.bettermyau$replayed(HudCache.Element.MOUNT, RenderGameOverlayEvent.ElementType.HEALTHMOUNT, width, height)) ci.cancel();
    }

    @Inject(method = "renderHealthMount", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/client/GuiIngameForge;post(Lnet/minecraftforge/client/event/RenderGameOverlayEvent$ElementType;)V", remap = false), remap = false, require = 0)
    private void bettermyau$mountEnd(int width, int height, CallbackInfo ci) {
        HudElements.statusEnd(HudCache.Element.MOUNT);
    }

    // Experience: the body starts with GlStateManager.color(1, 1, 1, 1).
    @Inject(method = "renderExperience",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;color(FFFF)V", ordinal = 0, remap = true),
            cancellable = true, remap = false, require = 0)
    private void bettermyau$experienceBegin(int width, int height, CallbackInfo ci) {
        if (this.bettermyau$replayed(HudCache.Element.EXPERIENCE, RenderGameOverlayEvent.ElementType.EXPERIENCE, width, height)) ci.cancel();
    }

    @Inject(method = "renderExperience", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/client/GuiIngameForge;post(Lnet/minecraftforge/client/event/RenderGameOverlayEvent$ElementType;)V", remap = false), remap = false, require = 0)
    private void bettermyau$experienceEnd(int width, int height, CallbackInfo ci) {
        HudElements.statusEnd(HudCache.Element.EXPERIENCE);
    }

    // Horse jump bar: the body starts with GL11.glColor4f(1, 1, 1, 1).
    @Inject(method = "renderJumpBar",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glColor4f(FFFF)V", ordinal = 0, remap = false),
            cancellable = true, remap = false, require = 0)
    private void bettermyau$jumpBarBegin(int width, int height, CallbackInfo ci) {
        if (this.bettermyau$replayed(HudCache.Element.JUMPBAR, RenderGameOverlayEvent.ElementType.JUMPBAR, width, height)) ci.cancel();
    }

    @Inject(method = "renderJumpBar", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/client/GuiIngameForge;post(Lnet/minecraftforge/client/event/RenderGameOverlayEvent$ElementType;)V", remap = false), remap = false, require = 0)
    private void bettermyau$jumpBarEnd(int width, int height, CallbackInfo ci) {
        HudElements.statusEnd(HudCache.Element.JUMPBAR);
    }

    // Hotbar: vanilla's renderTooltip (called as super, after pre(HOTBAR); the spectator menu
    // takes the other branch and stays live). Glinting or bouncing items are drawn live on top.
    @Inject(method = "renderTooltip",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiIngame;renderTooltip(Lnet/minecraft/client/gui/ScaledResolution;F)V"),
            cancellable = true, require = 0)
    private void bettermyau$hotbarBegin(ScaledResolution res, float partialTicks, CallbackInfo ci) {
        if (HudElements.hotbarBegin(res, partialTicks) != HudCache.REPLAY) return;
        HudElements.drawLiveHotbar((GuiIngame) (Object) this);
        this.post(RenderGameOverlayEvent.ElementType.HOTBAR);
        ci.cancel();
    }

    @Inject(method = "renderTooltip", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/client/GuiIngameForge;post(Lnet/minecraftforge/client/event/RenderGameOverlayEvent$ElementType;)V", remap = false), require = 0)
    private void bettermyau$hotbarEnd(ScaledResolution res, float partialTicks, CallbackInfo ci) {
        HudElements.hotbarEnd((GuiIngame) (Object) this);
    }

    // Chat: remember where Forge's Chat event put it, then draw the closed chat from the cache.
    @Redirect(method = "renderChat",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;translate(FFF)V", ordinal = 0, remap = true),
            remap = false, require = 0)
    private void bettermyau$chatOrigin(float x, float y, float z) {
        HudElements.chatOrigin(x, y);
        GlStateManager.translate(x, y, z);
    }

    @Redirect(method = "renderChat",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiNewChat;drawChat(I)V", remap = true),
            remap = false, require = 0)
    private void bettermyau$chat(GuiNewChat chat, int updateCounter) {
        int mode = HudElements.chatBegin(chat, updateCounter);
        if (mode == HudCache.REPLAY) return;
        chat.drawChat(updateCounter);
        if (mode == HudCache.RECORD) HudCache.end(HudCache.Element.CHAT);
    }
}
