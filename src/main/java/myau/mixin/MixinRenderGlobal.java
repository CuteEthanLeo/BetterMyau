package myau.mixin;

import myau.util.perf.RenderTracker;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.entity.Entity;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.EnumSet;
import java.util.Set;

@SideOnly(Side.CLIENT)
@Mixin(value = {RenderGlobal.class}, priority = 9999)
public abstract class MixinRenderGlobal {
    /** The frustum of the entity pass, for Chams' draw of players in occlusion-culled sections. */
    @Inject(method = {"renderEntities"}, at = {@At("HEAD")}, require = 0)
    private void bettermyau$entityCamera(Entity renderViewEntity, ICamera camera, float partialTicks, CallbackInfo ci) {
        RenderTracker.setCamera(camera);
    }

    /**
     * ViewClip: from inside an opaque block the flood fill of the camera's own section finds
     * nothing and vanilla would draw that single section. Let it start in every direction.
     */
    @Inject(method = {"getVisibleFacings"}, at = {@At("HEAD")}, cancellable = true, require = 0)
    private void bettermyau$cameraInBlock(BlockPos pos, CallbackInfoReturnable<Set<EnumFacing>> cir) {
        if (RenderTracker.cameraInOpaque) cir.setReturnValue(EnumSet.allOf(EnumFacing.class));
    }
}
