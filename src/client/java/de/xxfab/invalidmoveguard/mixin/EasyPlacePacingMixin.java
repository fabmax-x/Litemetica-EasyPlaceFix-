package de.xxfab.invalidmoveguard.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import de.xxfab.invalidmoveguard.InvalidMoveGuardClient;
import de.xxfab.invalidmoveguard.PistonGuard;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.aell.easyplacefixplus.core.PlacementGuard", remap = false)
abstract class EasyPlacePacingMixin {
    @Inject(method = "decide", at = @At("HEAD"), require = 0, remap = false)
    private static void invalidmoveguard$newAttempt(CallbackInfoReturnable<?> ci) {
        PistonGuard.discardAttempt();
    }

    // Keep Pacing.tooSoon() and the original mark() intact. Only charge the
    // interval once a piston actually proceeds to vanilla placement.
    @WrapOperation(method = "decideBlock", at = @At(value = "INVOKE",
            target = "Lcom/aell/easyplacefixplus/core/Pacing;mark()V"), require = 0, remap = false)
    private static void invalidmoveguard$markOnClick(Operation<Void> mark, @Local(argsOnly = true) ItemStack stack) {
        if (InvalidMoveGuardClient.poseAhead() && PistonGuard.automatedPiston(stack)) {
            PistonGuard.stageAttempt(() -> mark.call());
        } else {
            mark.call();
        }
    }
}
