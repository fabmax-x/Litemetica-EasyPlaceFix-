package de.xxfab.invalidmoveguard.mixin;

import de.xxfab.invalidmoveguard.MovementGuard;
import de.xxfab.invalidmoveguard.PistonGuard;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin implements PistonGuard.RotationCache {
    @Shadow private float yRotLast;
    @Shadow private float xRotLast;

    @Override
    public void invalidmoveguard$syncLook(MovementGuard.Look look) {
        yRotLast = look.yaw();
        xRotLast = look.pitch();
    }
}
