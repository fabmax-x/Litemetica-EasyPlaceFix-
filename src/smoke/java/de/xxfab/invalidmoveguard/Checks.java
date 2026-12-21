package de.xxfab.invalidmoveguard;

import io.netty.channel.ChannelInitializer;
import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.configuration.ServerboundFinishConfigurationPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.*;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class Checks {
    public static void run(boolean compat) throws Exception {
        var loader = FabricLoader.getInstance();
        check(loader.isModLoaded("invalidmoveguard"), "Guard JAR not loaded");
        check(loader.isModLoaded("easyplacefixplus") == compat, "Unexpected EasyPlaceFixPlus setup");
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        new InvalidMoveGuardClient().onInitializeClient();
        try (var first = new Channel(PacketFlow.CLIENTBOUND); var next = new Channel(PacketFlow.CLIENTBOUND);
             var server = new Channel(PacketFlow.SERVERBOUND)) {
            var pos = new Pos(10, 64, 0, true, false);
            var both = new PosRot(11, 64, 0, 60, 30, true, false);
            var rot = new Rot(180, 90, false, true);
            var end = ServerboundClientTickEndPacket.INSTANCE;
            first.send(new Rot(Float.NaN, 0, true, false), false);
            first.send(new Pos(10, Double.POSITIVE_INFINITY, 0, true, false), false);
            first.send(new PosRot(0, 0, 0, 0, Float.NEGATIVE_INFINITY, true, false), false);
            check(first.look() == null, "Invalid rotation reached placement guard");
            first.send(rot, true);
            first.send(pos, true);
            first.send(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.ZERO, Direction.UP, BlockPos.ZERO, false), 1), true);
            first.send(end, true);
            first.send(new Pos(20, 64, 0, true, false), false);
            first.send(new ServerboundAcceptTeleportationPacket(8), true);
            first.send(new Pos(20, 64, 0, true, false), true);
            first.send(new StatusOnly(false, true), true);
            first.send(rot, true);
            first.send(both, false);
            check(new MovementGuard.Look(180, 90).equals(first.look()), "Filtered movement changed orientation");
            first.send(new ServerboundAcceptTeleportationPacket(7), true);
            check(first.look() == null, "ID-only teleport acknowledgment carried over old aim");
            first.send(new PosRot(100, 64, 0, 90, 0, false, false), true);
            first.send(pos, false);
            next.send(both, true);
            check(new MovementGuard.Look(90, 0).equals(first.look()), "Teleport orientation missed");
            check(new MovementGuard.Look(60, 30).equals(next.look()), "Rotation leaked across connections");
            first.send(end, true);
            first.send(new PosRot(101, 64, 0, 60, 30, true, false), true);
            first.send(pos, false);
            first.send(ServerboundFinishConfigurationPacket.INSTANCE, true);
            check(first.look() == null, "Old orientation survived reconfiguration");
            first.send(pos, true);
            first.send(end, true);
            first.send(new Pos(9000, 64, 0, true, false), false);
            check(server.channel.pipeline().get(MovementGuard.class) == null, "Installed on server");
        }
        Class.forName("net.minecraft.client.player.LocalPlayer");
        Class.forName("net.minecraft.client.multiplayer.ClientPacketListener");
        Class.forName("net.minecraft.client.multiplayer.MultiPlayerGameMode");
        checkCorrections();
        if (compat) {
            Class.forName("de.xxfab.invalidmoveguard.PistonScenario").getMethod("run").invoke(null);
        }
        System.out.println("PASS: Fabric movement guard, connection isolation, client mixins, compat=" + compat);
    }

    private static void checkCorrections() {
        var guard = new MovementGuard();
        var channel = new EmbeddedChannel(guard);
        try {
            var up = new Rot(0, -90, true, false);
            var end = ServerboundClientTickEndPacket.INSTANCE;
            channel.writeOutbound(up, end);
            var original = guard.lastLook();
            check(!guard.stable(original), "Same-tick orientation was trusted");
            channel.writeOutbound(up, end);
            check(guard.stable(original), "Repeated identical aim reset stability");
            var teleport = new ClientboundPlayerPositionPacket(12,
                    new PositionMoveRotation(Vec3.ZERO, Vec3.ZERO, 0, 90), java.util.Set.of());
            channel.writeInbound(teleport);
            check(channel.readInbound() == teleport && !guard.stable(original), "Queued correction ignored");
            channel.writeOutbound(up, new ServerboundAcceptTeleportationPacket(11),
                    new PosRot(0, 0, 0, 0, -90, false, false), end, end);
            check(guard.lastLook() == null, "Old confirmation restored a stale aim");
            channel.writeOutbound(new ServerboundAcceptTeleportationPacket(12),
                    new PosRot(0, 0, 0, 0, 90, false, false), up, end);
            check(!guard.stable(guard.lastLook()), "New aim inherited stability after teleport");
            channel.writeOutbound(end);
            check(guard.stable(guard.lastLook()) && !guard.stable(original), "Correction recovery failed");
            var turn = new ClientboundPlayerRotationPacket(0, false, 90, false);
            channel.writeInbound(turn);
            check(channel.readInbound() == turn && guard.lastLook() == null, "Rotation correction ignored");
            channel.writeOutbound(new Rot(0, 90, true, false), end, end);
            check(guard.stable(guard.lastLook()), "Rotation correction stalled the connection");
            channel.writeOutbound(new Rot(-91, 13, true, false), end);
            check(guard.stableHorizontal() == null, "Horizontal direction released before two ticks");
            channel.writeOutbound(new Rot(268, 14, true, false), end);
            check(guard.stableHorizontal() == Direction.WEST, "Moving horizontal look lost its direction");
            channel.writeOutbound(new Rot(-45, 0, true, false), end, end);
            check(guard.stableHorizontal() == null, "Diagonal aim opened a horizontal placement");
            channel.writeOutbound(new Rot(-90, 45, true, false), end, end);
            check(guard.stableHorizontal() == null, "Vertical boundary opened a horizontal placement");
            channel.writeOutbound(new Rot(-90, 12, true, false), end, end);
            check(guard.stableHorizontal() == Direction.WEST, "Horizontal aim failed to recover");
            channel.writeInbound(turn);
            check(guard.stableHorizontal() == null, "Horizontal aim survived a server correction");
            System.out.println("PASS: pending and overlapping corrections, rotation recovery, stable repeated aim");
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static final class Channel implements AutoCloseable {
        final Connection connection;
        final EmbeddedChannel channel;

        Channel(PacketFlow receiving) {
            connection = new Connection(receiving);
            channel = new EmbeddedChannel(new ChannelInitializer<>() {
                protected void initChannel(io.netty.channel.Channel ch) {
                    connection.configurePacketHandler(ch.pipeline());
                }
            });
        }

        void send(Packet<?> packet, boolean pass) {
            connection.send(packet);
            channel.runPendingTasks();
            channel.checkException();
            check(channel.readOutbound() == (pass ? packet : null), "Wrong decision for " + packet.getClass());
        }

        MovementGuard.Look look() {
            return ((MovementGuard.Source) connection).invalidmoveguard$lastLook();
        }

        public void close() {
            channel.finishAndReleaseAll();
        }
    }
}
