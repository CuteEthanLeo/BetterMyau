package myau.mixin;

import myau.util.perf.HudElements;
import myau.via.ViaOffhandHud;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.ScaledResolution;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps the confirmed extra hand visible beside the existing nine-slot hotbar. */
@Mixin(GuiIngame.class)
public abstract class MixinGuiIngameOffhandVia {
    @Inject(method = "renderTooltip", at = @At("TAIL"), require = 1, expect = 1, allow = 1)
    private void myau$offhandSlot(ScaledResolution resolution, float partialTicks, CallbackInfo callback) {
        // While the hotbar is being cached, a glinting or bouncing item is left out of the cached
        // image and drawn live on top of it (HudElements.drawLiveHotbar).
        ViaOffhandHud.render(resolution, !HudElements.offhandLiveWhileRecording());
    }
}
