package de.xxfab.invalidmoveguard.mixin;

import de.xxfab.invalidmoveguard.PistonGuard;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin {
    // EasyPlace can replace the original click at HEAD. Inspect the final click
    // before vanilla predicts the placement or consumes an item.
    @Inject(method = "useItemOn", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;ensureHasSentCarriedItem()V"), cancellable = true)
    private void invalidmoveguard$checkPiston(LocalPlayer player, InteractionHand hand, BlockHitResult hit,
                                               CallbackInfoReturnable<InteractionResult> ci) {
        if (PistonGuard.defer(player, hand, hit)) ci.setReturnValue(InteractionResult.FAIL);
    }
}
