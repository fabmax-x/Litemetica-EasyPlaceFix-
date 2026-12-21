package de.xxfab.invalidmoveguard.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

@Pseudo
@Mixin(targets = "com.aell.easyplacefixplus.core.LookSpoof$Pose", remap = false)
public interface EasyPlacePoseView {
    @Accessor("yaw") float invalidmoveguard$yaw();
    @Accessor("pitch") float invalidmoveguard$pitch();
}
