package de.xxfab.invalidmoveguard.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import de.xxfab.invalidmoveguard.InvalidMoveGuardClient;
import de.xxfab.invalidmoveguard.PistonGuard;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Slice;

/** Enable the add-on's own deferred placement mode without changing the saved options. */
@Pseudo
@Mixin(targets = "com.aell.easyplacefixplus.core.PoseAhead", remap = false)
abstract class EasyPlacePoseAheadMixin {
    // Both the scheduling and the holding check must see the same option.
    // Leave the add-on's no-turn preference, stall handling and release logic intact.
    @ModifyExpressionValue(
            method = {"enabled()Z", "holding()Z"},
            slice = @Slice(from = @At(value = "FIELD", target =
                    "Lcom/aell/easyplacefixplus/config/FixConfigs;EP_POSE_AHEAD:Lfi/dy/masa/malilib/config/options/ConfigBoolean;")),
            at = @At(value = "INVOKE", ordinal = 0, target =
                    "Lfi/dy/masa/malilib/config/options/ConfigBoolean;getBooleanValue()Z"),
            require = 0, remap = false)
    private static boolean invalidmoveguard$usePoseAhead(boolean configured) {
        return configured || InvalidMoveGuardClient.poseAhead();
    }

    // The add-on compares different yaw angles here. Vertical pistons also depend on
    // pitch, even when both yaw simulations produce exactly the same block state.
    @ModifyReturnValue(method = "headMatters", at = @At("RETURN"), require = 0, remap = false)
    private static boolean invalidmoveguard$waitForPitch(boolean original, LocalPlayer player, InteractionHand hand,
                                                         BlockHitResult hit, @Coerce Object pose) {
        if (!InvalidMoveGuardClient.poseAhead() || !PistonGuard.automatedPiston(player.getItemInHand(hand))) {
            return original;
        }
        // Only a plan using the unmodified camera can skip the turn wait.
        return !(pose instanceof EasyPlacePoseView aim && aim.invalidmoveguard$yaw() == player.getYRot()
                && aim.invalidmoveguard$pitch() == player.getXRot() && PistonGuard.alignedHorizontal(player) != null);
    }
}
