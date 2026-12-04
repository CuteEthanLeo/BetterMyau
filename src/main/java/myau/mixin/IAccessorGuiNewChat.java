package myau.mixin;

import net.minecraft.client.gui.ChatLine;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/** What the closed chat shows, for the HUD cache's key and its "anything visible" test. */
@SideOnly(Side.CLIENT)
@Mixin(GuiNewChat.class)
public interface IAccessorGuiNewChat {
    @Accessor("drawnChatLines")
    List<ChatLine> getDrawnChatLines();

    @Accessor("scrollPos")
    int getScrollPos();
}
