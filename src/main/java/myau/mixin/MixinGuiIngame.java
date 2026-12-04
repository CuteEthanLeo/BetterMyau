package myau.mixin;

import myau.util.ItemUtil;
import myau.util.perf.HudCache;
import myau.util.perf.HudElements;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@SideOnly(Side.CLIENT)
@Mixin(value = {GuiIngame.class}, priority = 9999)
public abstract class MixinGuiIngame {
    @Redirect(
            method = {"updateTick"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/entity/player/InventoryPlayer;getCurrentItem()Lnet/minecraft/item/ItemStack;"
            )
    )
    private ItemStack updateTick(InventoryPlayer inventoryPlayer) {
        // Item-spoof (Scaffold / LeaderScaffold / AutoBlockIn): the held-item name stays on what you held.
        int slot = ItemUtil.spoofedDisplaySlot();
        if (slot >= 0) {
            return inventoryPlayer.getStackInSlot(slot);
        }
        return inventoryPlayer.getCurrentItem();
    }

    // ── HUD cache (see HudCache / HudElements) ──

    /** While the hotbar is being cached, glinting and bouncing items stay out of the image (drawn live on top). */
    @Inject(method = "renderHotbarItem", at = @At("HEAD"), cancellable = true, require = 0)
    private void bettermyau$hotbarItem(int index, int xPos, int yPos, float partialTicks, EntityPlayer player, CallbackInfo ci) {
        if (HudElements.skipHotbarItem(index)) ci.cancel();
    }

    /** The sidebar is redrawn when its objective changes and once per game tick, reused in between. */
    @Inject(method = "renderScoreboard", at = @At("HEAD"), cancellable = true, require = 0)
    private void bettermyau$scoreboard(ScoreObjective objective, ScaledResolution resolution, CallbackInfo ci) {
        if (HudElements.scoreboardBegin(objective, resolution) == HudCache.REPLAY) ci.cancel();
    }

    @Inject(method = "renderScoreboard", at = @At("RETURN"), require = 0)
    private void bettermyau$scoreboardEnd(ScoreObjective objective, ScaledResolution resolution, CallbackInfo ci) {
        HudElements.scoreboardEnd();
    }

    /** Sidebar text colour 0x20FFFFFF: opaque while it is drawn into the cache (blending is off there anyway). */
    @ModifyConstant(method = "renderScoreboard", constant = @Constant(intValue = 553648127), require = 0)
    private int bettermyau$scoreboardText(int color) {
        return HudElements.scoreboardTextColor(color);
    }
}
