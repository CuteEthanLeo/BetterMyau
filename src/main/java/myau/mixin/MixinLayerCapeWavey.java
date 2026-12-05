package myau.mixin;

import myau.module.modules.WaveyCape;
import myau.via.ViaHooks;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.layers.LayerCape;
import net.minecraft.entity.player.EnumPlayerModelParts;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * WaveyCape: draws the cape as simulated cloth instead of the rigid vanilla board. Same visibility
 * rules as vanilla (player info known, not invisible, cape part shown, a cape texture); a player
 * wearing an elytra is left to MixinLayerCapeVia, which hides the cape.
 */
@SideOnly(Side.CLIENT)
@Mixin(LayerCape.class)
public abstract class MixinLayerCapeWavey {
    @Inject(method = "doRenderLayer", at = @At("HEAD"), cancellable = true)
    private void bettermyau$waveyCape(AbstractClientPlayer player, float limbSwing, float limbSwingAmount, float partialTicks,
                                      float ageInTicks, float netHeadYaw, float headPitch, float scale, CallbackInfo callbackInfo) {
        WaveyCape cape = WaveyCape.active(player);
        if (cape == null || ViaHooks.wearsElytra(player)) return;
        if (!player.hasPlayerInfo() || player.isInvisible() || !player.isWearing(EnumPlayerModelParts.CAPE)) return;
        ResourceLocation texture = player.getLocationCape();
        if (texture == null) return;
        if (cape.render(player, texture, partialTicks)) callbackInfo.cancel();
    }
}
