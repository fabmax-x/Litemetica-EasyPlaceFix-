package de.xxfab.invalidmoveguard.mixin;

import de.xxfab.invalidmoveguard.MovementGuard;
import io.netty.channel.ChannelPipeline;
import net.minecraft.core.Direction;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
abstract class ConnectionMixin implements MovementGuard.Source {
    @Unique private MovementGuard invalidmoveguard$guard;

    @Override
    public MovementGuard.Look invalidmoveguard$lastLook() {
        return invalidmoveguard$guard == null ? null : invalidmoveguard$guard.lastLook();
    }

    @Override
    public boolean invalidmoveguard$stable(MovementGuard.Look look) {
        return invalidmoveguard$guard != null && invalidmoveguard$guard.stable(look);
    }

    @Override
    public Direction invalidmoveguard$horizontalPiston() {
        return invalidmoveguard$guard == null ? null : invalidmoveguard$guard.stableHorizontal();
    }

    // At this point the packet encoder is present. Outbound events travel backwards.
    @Inject(method = "configurePacketHandler(Lio/netty/channel/ChannelPipeline;)V", at = @At("HEAD"))
    private void invalidmoveguard$install(ChannelPipeline pipeline, CallbackInfo ci) {
        Connection connection = (Connection) (Object) this;
        if (connection.getSending() == PacketFlow.SERVERBOUND && pipeline.get(MovementGuard.class) == null) {
            invalidmoveguard$guard = new MovementGuard();
            pipeline.addLast("invalidmoveguard", invalidmoveguard$guard);
        }
    }
}
