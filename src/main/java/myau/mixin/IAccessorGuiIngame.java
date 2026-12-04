package myau.mixin;

import net.minecraft.client.gui.GuiIngame;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The HUD cache draws glinting and bouncing hotbar items live and reads the held-item name state. */
@SideOnly(Side.CLIENT)
@Mixin(GuiIngame.class)
public interface IAccessorGuiIngame {
    @Invoker("renderHotbarItem")
    void callRenderHotbarItem(int index, int xPos, int yPos, float partialTicks, EntityPlayer player);

    @Accessor("remainingHighlightTicks")
    int getRemainingHighlightTicks();

    @Accessor("highlightingItemStack")
    ItemStack getHighlightingItemStack();
}
