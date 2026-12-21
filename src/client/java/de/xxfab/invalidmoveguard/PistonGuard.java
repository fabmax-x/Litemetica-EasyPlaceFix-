package de.xxfab.invalidmoveguard;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;

/** Runs on the client thread, after EasyPlace has applied its planned look and hit. */
public final class PistonGuard {
    private PistonGuard() {}

    public interface RotationCache {
        void invalidmoveguard$syncLook(MovementGuard.Look look);
    }

    public static boolean automatedPiston(ItemStack stack) {
        return (stack.getItem() == Items.PISTON || stack.getItem() == Items.STICKY_PISTON)
                && inEasyPlaceHandler();
    }

    public static BlockHitResult supportFace(ClientLevel level, LocalPlayer player, BlockPos target,
                                             Direction facing, BlockHitResult seed) {
        var best = seed;
        double closest = Double.POSITIVE_INFINITY;
        for (var side : new Direction[]{facing.getClockWise(), facing.getCounterClockWise()}) {
            var support = target.relative(side);
            var block = level.getBlockState(support);
            if ((block.getBlock() != Blocks.PISTON && block.getBlock() != Blocks.STICKY_PISTON)
                    || block.getValue(BlockStateProperties.EXTENDED)) continue;
            var face = side.getOpposite();
            // EasyPlaceFixPlus uses the quarter-point on each tangent axis for
            // ordinary blocks. Check the point the solver will actually use.
            var point = face.getAxis() == Direction.Axis.X
                    ? new Vec3(support.getX() + (face == Direction.EAST ? 1 : 0), support.getY() + .25, support.getZ() + .25)
                    : new Vec3(support.getX() + .25, support.getY() + .25, support.getZ() + (face == Direction.SOUTH ? 1 : 0));
            var eye = player.getEyePosition();
            double distance = eye.distanceToSqr(point);
            double reach = player.blockInteractionRange();
            if (distance > reach * reach || distance >= closest) continue;
            var hit = level.clip(new ClipContext(eye, eye.lerp(point, 1.0001), ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE, CollisionContext.empty()));
            if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(support)
                    && hit.getDirection() == face && !hit.isInside()) {
                best = hit;
                closest = distance;
            }
        }
        return best;
    }

    // The camera can move between network ticks. Only use it directly when both
    // the local view and two outgoing tick ends agree on one horizontal facing.
    public static Direction alignedHorizontal(LocalPlayer player) {
        if (player.connection == null || !(player.connection.getConnection() instanceof MovementGuard.Source source)) {
            return null;
        }
        var facing = MovementGuard.horizontalPiston(player.getViewYRot(1), player.getViewXRot(1));
        if (facing == null || source.invalidmoveguard$horizontalPiston() != facing) return null;
        // A scheduled turn also changes outbound angles. It must still finish
        // its own settling period before it can count as a real camera match.
        try {
            return forPacket != null && forPacket.invoke(null) == null ? facing : null;
        } catch (ReflectiveOperationException | LinkageError e) {
            forPacket = null;
            LoggerFactory.getLogger("InvalidMoveGuard").warn("Cannot inspect active EasyPlace rotation", e);
            return null;
        }
    }

    private static Runnable markClick;

    public static void stageAttempt(Runnable mark) {
        markClick = mark;
    }

    public static void discardAttempt() {
        markClick = null;
    }

    public static boolean defer(LocalPlayer player, InteractionHand hand, BlockHitResult hit) {
        Runnable mark = markClick;
        discardAttempt();
        if (!InvalidMoveGuardClient.poseAhead()) return false;
        var stack = player.getItemInHand(hand);
        if (!automatedPiston(stack)) return false;
        boolean wait = wrongOrientation(player, hand, stack, hit);
        if (!wait && mark != null) mark.run();
        return wait;
    }

    private static boolean wrongOrientation(LocalPlayer player, InteractionHand hand, ItemStack stack, BlockHitResult hit) {
        var schematic = easyPlaceWorld();
        if (schematic == null) return false;

        var context = new BlockPlaceContext(player, hand, stack, hit);
        var target = schematic.getBlockState(context.getClickedPos());
        if (target.getBlock() != Blocks.PISTON && target.getBlock() != Blocks.STICKY_PISTON) return false;
        var facing = target.getValue(BlockStateProperties.FACING);
        if (stack.getItem() == target.getBlock().asItem()
                && context.getNearestLookingDirection().getOpposite() == facing
                && (alignedHorizontal(player) == facing || sentDirectionMatches(player))) return false;

        // The add-on can mark the destination pending before re-entering useItemOn.
        // No click went out, so there will be no acknowledgment to wait for.
        try {
            forget.invoke(null, context.getClickedPos());
        } catch (ReflectiveOperationException e) {
            LoggerFactory.getLogger("InvalidMoveGuard").warn("Cannot reset deferred EasyPlace click", e);
        }
        return true;
    }

    private static boolean sentDirectionMatches(LocalPlayer player) {
        // UseItemOn carries no angles. A teleport or a dropped movement can leave
        // the connection looking elsewhere even though the local preview is right.
        if (player.connection == null || !(player.connection.getConnection() instanceof MovementGuard.Source source)) {
            return true;
        }
        var look = source.invalidmoveguard$lastLook();
        if (look == null) return false;
        if (look.pitch() == player.getViewXRot(1) && Mth.wrapDegrees(look.yaw() - player.getViewYRot(1)) == 0) {
            return source.invalidmoveguard$stable(look);
        }
        // Let the next regular sendPosition include the planned rotation again.
        // Never send a second movement here or rotate the camera.
        ((RotationCache) player).invalidmoveguard$syncLook(look);
        return false;
    }

    // Both mods are optional. Resolve their public entry points only on the first
    // piston attempt on a configured server, and never cache a world across joins.
    private static Method inHandler, schematicWorld, forget, forPacket;
    private static boolean unavailable;

    public static boolean inEasyPlaceHandler() {
        if (unavailable) return false;
        try {
            if (inHandler == null) {
                var state = Class.forName("com.aell.easyplacefixplus.core.AutoPlaceState");
                inHandler = state.getMethod("inHandler");
                forget = state.getMethod("forget", BlockPos.class);
                schematicWorld = Class.forName("fi.dy.masa.litematica.world.SchematicWorldHandler")
                        .getMethod("getSchematicWorld");
                forPacket = Class.forName("com.aell.easyplacefixplus.core.PoseAhead").getMethod("forPacket");
            }
            return Boolean.TRUE.equals(inHandler.invoke(null));
        } catch (ReflectiveOperationException | LinkageError e) {
            unavailable = true;
            LoggerFactory.getLogger("InvalidMoveGuard").warn("Cannot check EasyPlace piston targets", e);
            return false;
        }
    }

    private static BlockGetter easyPlaceWorld() {
        try {
            return schematicWorld.invoke(null) instanceof BlockGetter world ? world : null;
        } catch (ReflectiveOperationException | LinkageError e) {
            unavailable = true;
            LoggerFactory.getLogger("InvalidMoveGuard").warn("Cannot read Litematica schematic", e);
            return null;
        }
    }
}
