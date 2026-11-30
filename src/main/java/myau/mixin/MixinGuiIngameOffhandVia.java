package myau.mixin;

import myau.via.ViaOffhandBridge;
import myau.via.ViaOffhandState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.RenderItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps the confirmed extra hand visible beside the existing nine-slot hotbar. */
@Mixin(GuiIngame.class)
public abstract class MixinGuiIngameOffhandVia {
    private static final ResourceLocation myau$offhandBackground = new ResourceLocation("minecraft:textures/gui/sprites/hud/hotbar_offhand_left.png");
    @Inject(method = "renderTooltip", at = @At("TAIL"), require = 1, expect = 1, allow = 1)
    private void myau$offhandSlot(ScaledResolution resolution, float partialTicks, CallbackInfo callback) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (!ViaOffhandBridge.active() || minecraft.thePlayer == null || minecraft.gameSettings.hideGUI
                || minecraft.thePlayer.isSpectator()
                || minecraft.getRenderViewEntity() != minecraft.thePlayer) return;
        ItemStack stack = ViaOffhandState.get(minecraft.thePlayer);
        if (stack == null) return;
        int x = resolution.getScaledWidth() / 2 - 120;
        int y = resolution.getScaledHeight() - 23;
        RenderItem renderer = minecraft.getRenderItem();
        float savedZ = renderer.zLevel;
        try {
            GlStateManager.color(1F, 1F, 1F, 1F);
            GlStateManager.enableBlend();
            GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
            minecraft.getTextureManager().bindTexture(myau$offhandBackground);
            Gui.drawModalRectWithCustomSizedTexture(x, y, 0, 0, 29, 24, 29F, 24F);
            GlStateManager.enableRescaleNormal();
            RenderHelper.enableGUIStandardItemLighting();
            renderer.zLevel = 200.0F;
            renderer.renderItemAndEffectIntoGUI(stack, x + 3, y + 3);
            renderer.renderItemOverlays(minecraft.fontRendererObj, stack, x + 3, y + 3);
        } finally {
            renderer.zLevel = savedZ;
            RenderHelper.disableStandardItemLighting();
            GlStateManager.disableRescaleNormal();
            GlStateManager.disableBlend();
        }
    }
}
