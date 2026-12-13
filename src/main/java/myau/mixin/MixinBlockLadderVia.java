package myau.mixin;

import myau.via.ViaHooks;
import myau.via.ViaModernFluidMovement;
import net.minecraft.block.BlockLadder;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Modern three-pixel ladder outline/collision without mutating the shared Block bounds. */
@Mixin(BlockLadder.class)
public abstract class MixinBlockLadderVia {
    @Inject(method = "getCollisionBoundingBox", at = @At("HEAD"), cancellable = true,
            require = 1, expect = 1, allow = 1)
    private void myau$ladderCollision(World world, BlockPos pos, IBlockState state,
                                      CallbackInfoReturnable<AxisAlignedBB> callback) {
        AxisAlignedBB modern = myau$modernLadderBox(world, pos, state);
        if (modern != null) callback.setReturnValue(modern);
    }

    @Inject(method = "getSelectedBoundingBox", at = @At("HEAD"), cancellable = true,
            require = 1, expect = 1, allow = 1)
    private void myau$ladderOutline(World world, BlockPos pos, CallbackInfoReturnable<AxisAlignedBB> callback) {
        AxisAlignedBB modern = myau$modernLadderBox(world, pos, world.getBlockState(pos));
        if (modern != null) callback.setReturnValue(modern);
    }

    @Unique
    private static AxisAlignedBB myau$modernLadderBox(World world, BlockPos pos, IBlockState state) {
        // Ladders are three pixels thick since 1.9: on any 1.9+ server the legacy two-pixel box lets the
        // player press 1/16 into the server's ladder, which servers and anticheats answer with a setback.
        if (world == null || !world.isRemote || !ViaHooks.usesModernCollisionShapes()
                || !(state.getBlock() instanceof BlockLadder)) return null;
        EnumFacing facing = state.getValue(BlockLadder.FACING);
        double[] b = ViaModernFluidMovement.ladderBounds(facing.getIndex(), pos.getX(), pos.getY(), pos.getZ());
        return b == null ? null : new AxisAlignedBB(b[0], b[1], b[2], b[3], b[4], b[5]);
    }
}
