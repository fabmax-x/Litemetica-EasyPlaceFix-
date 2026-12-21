package de.xxfab.invalidmoveguard.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import de.xxfab.invalidmoveguard.InvalidMoveGuardClient;
import de.xxfab.invalidmoveguard.MovementGuard;
import de.xxfab.invalidmoveguard.PistonGuard;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.ArrayList;
import java.util.List;

@Pseudo
@Mixin(targets = "com.aell.easyplacefixplus.core.PlaceSolver", remap = false)
abstract class EasyPlaceSolverMixin {
    // A hit on an empty schematic cell normally sorts ahead of real neighbors.
    // Give the existing solver a reachable solid face as its first choice.
    @ModifyArg(method = "solve", index = 2, require = 0, remap = false, at = @At(value = "INVOKE",
            target = "Lcom/aell/easyplacefixplus/core/PlaceSolver;anchors(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/BlockHitResult;)Ljava/util/List;"))
    private static BlockHitResult invalidmoveguard$preferSupport(BlockHitResult seed,
            @Local(argsOnly = true) ClientLevel level, @Local(argsOnly = true) LocalPlayer player,
            @Local(argsOnly = true) BlockPos pos, @Local(argsOnly = true) BlockState state) {
        if (!InvalidMoveGuardClient.poseAhead() || seed == null || !seed.getBlockPos().equals(pos)
                || (state.getBlock() != Blocks.PISTON && state.getBlock() != Blocks.STICKY_PISTON)
                || !PistonGuard.inEasyPlaceHandler()) return seed;
        var facing = state.getValue(BlockStateProperties.FACING);
        if (facing.getAxis().isVertical() || !level.getBlockState(pos).isAir()) return seed;
        return PistonGuard.supportFace(level, player, pos, facing, seed);
    }

    // PoseAhead measures time since the last exact yaw/pitch change. The solver
    // normally ranks the moving camera first, which can restart that timer forever.
    // Prefer a stable candidate already offered by the add-on and keep all fallbacks.
    @ModifyReturnValue(method = "poses", at = @At("RETURN"), require = 0, remap = false)
    private static List<?> invalidmoveguard$stablePiston(List<?> poses, LocalPlayer player, BlockState target) {
        if (!InvalidMoveGuardClient.poseAhead()
                || (target.getBlock() != Blocks.PISTON && target.getBlock() != Blocks.STICKY_PISTON)
                || !PistonGuard.inEasyPlaceHandler()) return poses;

        Direction facing = target.getValue(BlockStateProperties.FACING);
        // The add-on already ranks the real camera first. Keep that ordering
        // for an aligned row instead of forcing a new cardinal camera angle.
        if (PistonGuard.alignedHorizontal(player) == facing) return poses;
        float pitch = facing == Direction.DOWN ? -90 : facing == Direction.UP ? 90 : 0;
        float yaw;
        if (pitch == 0) {
            yaw = facing.getOpposite().toYRot();
        } else {
            // Vertical pistons ignore yaw. Keep the last transmitted quadrant,
            // even as the camera crosses a diagonal during the settling window.
            MovementGuard.Look look = player.connection != null
                    && player.connection.getConnection() instanceof MovementGuard.Source source
                    ? source.invalidmoveguard$lastLook() : null;
            yaw = Direction.fromYRot(look == null ? player.getYRot() : look.yaw()).toYRot();
        }
        var ranked = new ArrayList<Object>(poses.size());
        int preferred = 0;
        for (Object candidate : poses) {
            if (candidate instanceof EasyPlacePoseView pose && pose.invalidmoveguard$pitch() == pitch
                    && Mth.wrapDegrees(pose.invalidmoveguard$yaw() - yaw) == 0) {
                ranked.add(preferred++, candidate);
            } else {
                ranked.add(candidate);
            }
        }
        return preferred == 0 ? poses : ranked;
    }
}
