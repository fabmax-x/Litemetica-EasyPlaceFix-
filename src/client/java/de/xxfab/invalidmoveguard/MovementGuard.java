package de.xxfab.invalidmoveguard;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.configuration.ServerboundFinishConfigurationPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.util.Mth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One instance per client connection. Only the immutable rotation snapshot crosses threads. */
public final class MovementGuard extends ChannelDuplexHandler {
    public record Look(float yaw, float pitch) {}
    public interface Source {
        Look invalidmoveguard$lastLook();
        boolean invalidmoveguard$stable(Look look);
        Direction invalidmoveguard$horizontalPiston();
    }

    private volatile Look lastLook;
    private volatile Look stableLook;
    private int changedAtTick;
    private Direction horizontal;
    private volatile Direction stableHorizontal;
    private int horizontalSince;
    private Integer pendingTeleport;
    private boolean allowPositionJump;
    private double lastX, lastY, lastZ;
    private boolean havePosition;

    // Vanilla disconnects when one movement packet jumps more than ten blocks.
    // Keep a margin for rounding and let the normal teleport handshake reset it.
    private static final double MAX_POSITION_JUMP_SQUARED = 9.0 * 9.0;

    // At the edges of a quadrant Minecraft can pick a different axis. Use only
    // its interior, where the desired horizontal component dominates both others.
    public static Direction horizontalPiston(float yaw, float pitch) {
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch) || Math.abs(pitch) > 32) return null;
        var view = Direction.fromYRot(yaw);
        return Math.abs(Mth.wrapDegrees(yaw - view.toYRot())) <= 38 ? view.getOpposite() : null;
    }

    public Direction stableHorizontal() {
        return stableHorizontal;
    }

    public Look lastLook() {
        return lastLook;
    }

    public boolean stable(Look look) {
        return look != null && look == stableLook && look == lastLook;
    }

    private void invalidateLook() {
        stableHorizontal = null;
        horizontal = null;
        stableLook = null;
        lastLook = null;
    }

    private void observeLook(float yaw, float pitch) {
        if (pendingTeleport != null) return;
        var old = lastLook;
        if (old != null && old.yaw() == yaw && old.pitch() == pitch) return;
        var next = horizontalPiston(yaw, pitch);
        if (next != horizontal) {
            stableHorizontal = null;
            horizontal = next;
            horizontalSince = ticks;
        }
        stableLook = null;
        changedAtTick = ticks;
        lastLook = new Look(yaw, pitch);
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object message) throws Exception {
        // The server can already be using the new rotation while the correction
        // is still queued for the game thread. Discard the old snapshot now.
        if (message instanceof ClientboundPlayerPositionPacket correction) {
            pendingTeleport = correction.id();
            // A pearl or another server teleport replaces the client's position.
            // Do not compare the first packet after the correction with the old
            // location. The correction itself is the permission to rebase.
            havePosition = false;
            allowPositionJump = true;
            invalidateLook();
        } else if (message instanceof ClientboundPlayerRotationPacket) {
            invalidateLook();
        }
        ctx.fireChannelRead(message);
    }

    private static final Logger LOG = LoggerFactory.getLogger("InvalidMoveGuard");
    private boolean sentPosition;
    private int ticks, positions, rotations, placements, teleports;
    private int invalid, duplicates;
    // Bounded diagnostic history. No server, coordinates, chat, or inventory data.
    private final StringBuilder trace = new StringBuilder(128);

    @Override
    public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) throws Exception {
        if (message instanceof ServerboundMovePlayerPacket move) {
            if (!finite(move)) {
                if (++invalid == 1) LOG.warn("Blocked a non-finite movement packet");
                record('!');
                promise.trySuccess();
                return;
            }
            if (move.hasPosition()) {
                if (sentPosition) {
                    if (++duplicates == 1) LOG.warn("Blocked a second position before client_tick_end");
                    record('D');
                    promise.trySuccess();
                    return;
                }
                if (havePosition && !allowPositionJump
                        && distanceSquared(move.getX(0), move.getY(0), move.getZ(0),
                        lastX, lastY, lastZ) > MAX_POSITION_JUMP_SQUARED) {
                    if (++invalid == 1) LOG.warn("Blocked an excessive movement packet");
                    record('J');
                    promise.trySuccess();
                    return;
                }
                sentPosition = true;
                lastX = move.getX(0);
                lastY = move.getY(0);
                lastZ = move.getZ(0);
                havePosition = true;
                allowPositionJump = false;
                positions++;
                record(move.hasRotation() ? 'B' : 'P');
            } else if (move.hasRotation()) {
                rotations++;
                record('R');
            } else {
                record('S');
            }
            // A suppressed PosRot must never make a pending placement look ready.
            if (move.hasRotation()) observeLook(move.getYRot(0), move.getXRot(0));
        } else if (message instanceof ServerboundClientTickEndPacket) {
            sentPosition = false;
            ticks++;
            if (ticks - changedAtTick == 2) stableLook = lastLook;
            if (ticks - horizontalSince == 2) stableHorizontal = horizontal;
            record('|');
        } else if (message instanceof ServerboundFinishConfigurationPacket) {
            // A new play listener starts with a fresh position budget.
            sentPosition = false;
            pendingTeleport = null;
            havePosition = false;
            allowPositionJump = false;
            invalidateLook();
            record('C');
        } else if (message instanceof ServerboundAcceptTeleportationPacket teleport) {
            if (pendingTeleport == null || pendingTeleport == teleport.getId()) {
                pendingTeleport = null;
                invalidateLook();
                // In 1.21.11 the acknowledgment contains only an ID. Vanilla
                // immediately follows it with a required position and rotation.
                sentPosition = false;
                allowPositionJump = true;
            }
            teleports++;
            record('T');
        } else if (message instanceof ServerboundUseItemOnPacket) {
            placements++;
            record('U');
        }
        ctx.write(message, promise);
    }

    private static boolean finite(ServerboundMovePlayerPacket move) {
        return Double.isFinite(move.getX(0)) && Double.isFinite(move.getY(0))
                && Double.isFinite(move.getZ(0)) && Float.isFinite(move.getYRot(0))
                && Float.isFinite(move.getXRot(0));
    }

    private static double distanceSquared(double x, double y, double z, double ox, double oy, double oz) {
        double dx = x - ox;
        double dy = y - oy;
        double dz = z - oz;
        return dx * dx + dy * dy + dz * dz;
    }

    private void record(char code) {
        if (trace.length() == 128) trace.delete(0, 32);
        trace.append(code);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        if (!trace.isEmpty()) {
            LOG.info("Disconnected: ticks={} positions={} rotationOnly={} useOn={} teleports={} "
                    + "blockedDuplicate={} blockedInvalid={} recent={}",
                    ticks, positions, rotations, placements, teleports, duplicates, invalid, trace);
        }
        ctx.fireChannelInactive();
    }
}
