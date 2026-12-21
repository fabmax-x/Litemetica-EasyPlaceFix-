package de.xxfab.invalidmoveguard;

import com.aell.easyplacefixplus.config.FixConfigs;
import com.aell.easyplacefixplus.core.AutoPlaceState;
import com.aell.easyplacefixplus.core.Pacing;
import com.aell.easyplacefixplus.core.PlaceSolver;
import com.aell.easyplacefixplus.core.PlacementGuard;
import com.aell.easyplacefixplus.core.PoseAhead;
import com.google.gson.internal.UnsafeAllocator;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.Rot;
import net.minecraft.util.TimeSource;
import net.minecraft.util.Util;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Test-only stand-ins for a level and a player without rendering or a network session. */
public final class PistonScenario {
    public static void run() throws Exception {
        var client = UnsafeAllocator.INSTANCE.newInstance(Minecraft.class);
        var folder = Minecraft.class.getDeclaredField("gameDirectory");
        folder.setAccessible(true);
        folder.set(client, new java.io.File(".").getAbsoluteFile());
        var instance = Minecraft.class.getDeclaredField("instance");
        instance.setAccessible(true);
        var original = Minecraft.getInstance();
        try {
            instance.set(null, client);
            exercisePlacement();
        } finally {
            instance.set(null, original);
        }
    }

    private static void exercisePlacement() throws Exception {
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(VanillaRegistries.createWorldLookup())
                .forEach(components -> components.apply());
        var level = UnsafeAllocator.INSTANCE.newInstance(BuildLevel.class);
        var player = UnsafeAllocator.INSTANCE.newInstance(Builder.class);
        player.input = new ClientInput();
        player.setXRot(17);
        player.setYRot(20);
        var target = Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.DOWN);
        var hit = new BlockHitResult(new Vec3(0.5, 0, 0.5), Direction.UP, BlockPos.ZERO.below(), false);
        var stack = new ItemStack(Items.PISTON);
        player.level = level;
        player.held = stack;
        FixConfigs.EP_POSE_AHEAD.setBooleanValue(false);
        InvalidMoveGuardClient.selectServer("BUILD.example.test:25565");
        check(InvalidMoveGuardClient.poseAhead(), "Configured server was missed");

        // Recreate the no-turn constraint of 1.2.0 with the add-on's own switch.
        FixConfigs.EP_NO_TURN.setBooleanValue(true);
        check(!Pacing.mayTurn() && !PoseAhead.enabled(), "Manual no-turn option ignored");
        var blocked = PlaceSolver.solve(level, player, InteractionHand.MAIN_HAND, stack, BlockPos.ZERO, target, hit);
        check(blocked == null || !blocked.perfect(), "No-turn unexpectedly solved the downward piston");

        FixConfigs.EP_NO_TURN.setBooleanValue(false);
        check(Pacing.mayTurn() && PoseAhead.enabled(), "Deferred rotation was not enabled");
        var plan = PlaceSolver.solve(level, player, InteractionHand.MAIN_HAND, stack, BlockPos.ZERO, target, hit);
        check(plan != null && plan.perfect() && target.equals(plan.expected()), "Downward piston was not solved");
        var hand = InteractionHand.MAIN_HAND;
        check(!PistonGuard.automatedPiston(stack), "Manual piston should not trigger a wait");
        boolean wait;
        AutoPlaceState.enter();
        try {
            wait = PoseAhead.headMatters(player, hand, plan.hit(), plan.pose());
        } finally {
            AutoPlaceState.exit();
        }
        check(wait, "Pitch-only change did not require a settled look");
        check(PoseAhead.deferring(player, plan.pose(), wait), "Click must wait for orientation");
        check(plan.pose().equals(PoseAhead.forPacket()), "Planned look was not scheduled");
        PoseAhead.packetSent(plan.pose(), player.tickCount);
        check(PoseAhead.deferring(player, plan.pose(), wait), "Click released in the same tick");
        player.tickCount++;
        Thread.sleep(110);
        check(!PoseAhead.deferring(player, plan.pose(), wait), "Settled click was still blocked");
        check(PoseAhead.applied(player, plan.pose(), () -> player.getXRot() == plan.pose().pitch()),
                "Placement did not use the requested orientation");
        check(player.getXRot() == 17 && player.getYRot() == 20, "View was not restored");
        checkPlacement(player, plan, target);
        PoseAhead.clear();
        check(!FixConfigs.EP_POSE_AHEAD.getBooleanValue(), "Saved preference changed");
        InvalidMoveGuardClient.selectServer(null);
        check(!PoseAhead.enabled(), "Session preference leaked on disconnect");
        InvalidMoveGuardClient.selectServer("build.example.test:25566");
        check(!PoseAhead.enabled(), "Wrong port matched");
        InvalidMoveGuardClient.selectServer("other.example.test");
        check(!PoseAhead.enabled(), "Wrong server matched");
        FixConfigs.EP_POSE_AHEAD.setBooleanValue(true);
        check(PoseAhead.enabled(), "Existing user preference suppressed");
        System.out.println("PASS: piston and sticky piston, moving aim, six directions, settled pitch, teleport, manual placement, server scope");
    }

    private static void checkMovingAim(Builder player, BlockHitResult hit, Checks.Channel channel, Blueprint schematic)
            throws Exception {
        var hand = InteractionHand.MAIN_HAND;
        AutoPlaceState.enter();
        try {
            for (var block : new Block[]{Blocks.PISTON, Blocks.STICKY_PISTON}) {
                player.held = new ItemStack(block);
                for (var dir : Direction.values()) {
                    var target = block.defaultBlockState().setValue(BlockStateProperties.FACING, dir);
                    schematic.state = target;
                    PoseAhead.clear();
                    channel.send(new Rot(dir == Direction.UP ? -90 : 44.8F, 20, true, false), true);
                    boolean released = false;
                    var trace = new StringBuilder();
                    for (int tick = 0; tick < 6; tick++) {
                        player.tickCount++;
                        player.setXRot(dir == Direction.DOWN ? -75 + tick : 20 + tick);
                        player.setYRot(dir.getAxis().isVertical() ? (tick % 2 == 0 ? 44.8F : 45.2F)
                                : dir.getOpposite().toYRot() + tick);
                        var plan = PlaceSolver.solve(player.level, player, hand, player.held, BlockPos.ZERO, target, hit);
                        check(plan != null && target.equals(plan.expected()), "Moving aim lost target");
                        trace.append(plan.pose()).append(" ");
                        boolean wait = PoseAhead.headMatters(player, hand, plan.hit(), plan.pose());
                        if (!PoseAhead.deferring(player, plan.pose(), wait)) {
                            check(tick > 0 && PoseAhead.ready(plan.pose()), "Premature release");
                            check(!PoseAhead.applied(player, plan.pose(), () -> PistonGuard.defer(player, hand, plan.hit())),
                                    "Settled moving click blocked " + dir);
                            released = true;
                            break;
                        }
                        var next = PoseAhead.forPacket();
                        check(next != null, "Waiting without a scheduled rotation");
                        channel.send(new Rot(next.yaw(), next.pitch(), true, false), true);
                        PoseAhead.packetSent(next, player.tickCount);
                        channel.send(ServerboundClientTickEndPacket.INSTANCE, true);
                        Thread.sleep(55);
                    }
                    check(released, "Piston stalled while moving mouse: " + trace);
                }
            }
        } finally {
            AutoPlaceState.exit();
            PoseAhead.clear();
        }
    }

    // At 10 blocks/second the next attempt occurs two ticks later. Frame timing
    // can put that attempt just short of 100 ms and cost another two ticks.
    private static void checkRow(Builder player, BlockHitResult hit, Checks.Channel channel, Blueprint schematic)
            throws Exception {
        var client = Minecraft.getInstance();
        var clock = Util.class.getDeclaredField("timeSource");
        clock.setAccessible(true);
        var previousClock = (TimeSource.NanoTimeSource) clock.get(null);
        var now = new java.util.concurrent.atomic.AtomicLong(Util.getNanos());
        var hand = InteractionHand.MAIN_HAND;
        var oldPlayer = client.player;
        int oldRate = FixConfigs.EP_PLACE_RATE.getIntegerValue();
        client.player = player;
        FixConfigs.EP_PLACE_RATE.setIntegerValue(10);
        Pacing.clear();
        PoseAhead.clear();
        AutoPlaceState.enter();
        try {
            Util.setTimeSource(now::get);
            player.held = new ItemStack(Items.PISTON);
            schematic.state = Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.DOWN);
            player.setXRot(34);
            player.setYRot(20);
            var plan = PlaceSolver.solve(player.level, player, hand, player.held, BlockPos.ZERO, schematic.state, hit);
            check(plan != null && plan.perfect(), "Missing row placement plan");
            var pose = plan.pose();
            var decide = PlacementGuard.class.getDeclaredMethod("decideBlock", ClientLevel.class, WorldSchematic.class,
                    LocalPlayer.class, InteractionHand.class, ItemStack.class, BlockHitResult.class);
            decide.setAccessible(true);
            var decision = decide.invoke(null, player.level, schematic, player, hand, player.held, hit);
            check(decision instanceof PlacementGuard.Decision.Click, "Piston decision failed " + decision);
            boolean wait = PoseAhead.headMatters(player, hand, plan.hit(), pose);
            check(PoseAhead.deferring(player, pose, wait), "New aim did not wait");
            channel.send(new Rot(pose.yaw(), pose.pitch(), true, false), true);
            PoseAhead.packetSent(pose, player.tickCount);
            channel.send(ServerboundClientTickEndPacket.INSTANCE, true);
            player.tickCount++;
            now.addAndGet(47_000_000L);
            check(!Pacing.tooSoon() && !PoseAhead.settled(player, pose), "Planning consumed a click or released too soon");
            channel.send(ServerboundClientTickEndPacket.INSTANCE, true);
            player.tickCount++;
            now.addAndGet(48_000_000L);
            check(!Pacing.tooSoon(), "Fixture rate is not 10 blocks per second");
            decide.invoke(null, player.level, schematic, player, hand, player.held, hit);
            wait = PoseAhead.headMatters(player, hand, plan.hit(), pose);
            check(PoseAhead.deferring(player, pose, wait), "Released before 100 ms");
            channel.send(ServerboundClientTickEndPacket.INSTANCE, true);
            player.tickCount++;
            now.addAndGet(50_000_000L);
            check(!Pacing.tooSoon(), "Deferred plan consumed another placement interval");
            decide.invoke(null, player.level, schematic, player, hand, player.held, hit);
            check(!PoseAhead.deferring(player, pose, wait), "Missed the next tick at 145 ms");
            check(!PoseAhead.applied(player, pose, () -> PistonGuard.defer(player, hand, plan.hit())),
                    "Row was blocked at the final click");
            check(Pacing.tooSoon(), "Actual click rate limit lost");
            for (int i = 1; i <= 12; i++) {
                var pos = new BlockPos(i, 0, 0);
                schematic.pos = pos;
                var rowHit = new BlockHitResult(new Vec3(i + .5, 0, .5), Direction.UP, pos.below(), false);
                channel.send(ServerboundClientTickEndPacket.INSTANCE, true);
                now.addAndGet(49_000_000L);
                player.tickCount++;
                check(Pacing.tooSoon(), "Two real clicks too close in row");
                channel.send(ServerboundClientTickEndPacket.INSTANCE, true);
                now.addAndGet(51_000_000L);
                player.tickCount++;
                player.setYRot(20 + i * 6);
                var action = decide.invoke(null, player.level, schematic, player, hand, player.held, rowHit);
                check(action instanceof PlacementGuard.Decision.Click, "Row stopped at " + i + " " + action);
                var click = (PlacementGuard.Decision.Click) action;
                var mustWait = PoseAhead.headMatters(player, hand, click.hit(), click.pose());
                check(!PoseAhead.deferring(player, click.pose(), mustWait), "Unnecessary re-aim at " + i);
                check(!PoseAhead.applied(player, click.pose(), () -> PistonGuard.defer(player, hand, click.hit())),
                        "Unnecessary wait at " + i);
                check(Pacing.tooSoon(), "Pacing lost after " + i);
            }
            System.out.println("PASS: 95 ms retry, 12 consecutive piston targets with click interval preserved");
        } finally {
            schematic.pos = BlockPos.ZERO;
            Util.setTimeSource(previousClock);
            AutoPlaceState.exit();
            PoseAhead.clear();
            Pacing.clear();
            FixConfigs.EP_PLACE_RATE.setIntegerValue(oldRate);
            client.player = oldPlayer;
        }
    }

    private static void checkPlacement(Builder player, PlaceSolver.Plan plan, BlockState target) throws Exception {
        var hand = InteractionHand.MAIN_HAND;
        var hit = plan.hit();
        var schematic = UnsafeAllocator.INSTANCE.newInstance(Blueprint.class);
        schematic.state = target;
        var worldField = SchematicWorldHandler.class.getDeclaredField("world");
        worldField.setAccessible(true);
        var oldWorld = worldField.get(SchematicWorldHandler.INSTANCE);
        var connectionField = LocalPlayer.class.getDeclaredField("connection");
        connectionField.setAccessible(true);
        var listener = UnsafeAllocator.INSTANCE.newInstance(Listener.class);
        try (var channel = new Checks.Channel(PacketFlow.CLIENTBOUND)) {
            worldField.set(SchematicWorldHandler.INSTANCE, schematic);
            listener.link = channel.connection;
            connectionField.set(player, listener);
            player.setXRot(86);
            check(!PistonGuard.defer(player, hand, hit), "Manual placement affected");
            AutoPlaceState.enter();
            try {
                var context = new BlockPlaceContext(player, hand, player.held, hit);
                check(context.getClickedPos().equals(BlockPos.ZERO), "Wrong destination");
                check(Blocks.PISTON.getStateForPlacement(context).getValue(BlockStateProperties.FACING)
                        == Direction.UP, "Fixture must reproduce an upside-down piston");
                var rotation = new Rot(plan.pose().yaw(), plan.pose().pitch(), true, false);
                channel.send(rotation, true);
                settle(channel);
                checkRejectedClick(player, hand, hit);
                check(!PoseAhead.applied(player, plan.pose(), () -> PistonGuard.defer(player, hand, hit)),
                        "Correct downward placement blocked");
                channel.send(new ServerboundAcceptTeleportationPacket(2, 0, 0, 0, 20, 86), true);
                check(PoseAhead.applied(player, plan.pose(), () -> PistonGuard.defer(player, hand, hit)),
                        "Stale plan after teleport allowed");
                var pitch = LocalPlayer.class.getDeclaredField("xRotLast");
                pitch.setAccessible(true);
                check(pitch.getFloat(player) == 86 && player.getXRot() == 86, "Rotation cache not repaired");
                channel.send(rotation, true);
                check(PoseAhead.applied(player, plan.pose(), () -> PistonGuard.defer(player, hand, hit)),
                        "A fresh rotation inherited the old plan's timing");
                settle(channel);
                check(!PoseAhead.applied(player, plan.pose(), () -> PistonGuard.defer(player, hand, hit)),
                        "Corrected placement never released");
                check(player.getXRot() == 86, "Camera moved during placement");
                for (var block : new Block[]{Blocks.PISTON, Blocks.STICKY_PISTON}) {
                    player.held = new ItemStack(block);
                    check(PistonGuard.automatedPiston(player.held), "Piston did not trigger a wait");
                    var placement = new BlockPlaceContext(player, hand, player.held, hit);
                    for (var dir : Direction.values()) {
                        schematic.state = block.defaultBlockState().setValue(BlockStateProperties.FACING, dir);
                        float x = dir == Direction.DOWN ? -90 : dir == Direction.UP ? 90 : 0;
                        float y = x == 0 ? dir.getOpposite().toYRot() : 0;
                        player.setXRot(x);
                        player.setYRot(y);
                        channel.send(new Rot(y, x, true, false), true);
                        settle(channel);
                        check(block.getStateForPlacement(placement).equals(schematic.state), "Invalid fixture " + dir);
                        check(!PistonGuard.defer(player, hand, hit), "Valid orientation blocked " + dir);
                        schematic.state = schematic.state.setValue(BlockStateProperties.FACING, dir.getOpposite());
                        check(PistonGuard.defer(player, hand, hit), "Inverted orientation allowed " + dir);
                    }
                }
                player.held = new ItemStack(Items.PISTON);
                schematic.state = Blocks.STICKY_PISTON.defaultBlockState().setValue(BlockStateProperties.FACING,
                        new BlockPlaceContext(player, hand, player.held, hit).getNearestLookingDirection().getOpposite());
                check(PistonGuard.defer(player, hand, hit), "Wrong piston type allowed");
                player.held = new ItemStack(Items.STONE);
                check(!PistonGuard.defer(player, hand, hit), "Ordinary item blocked");
            } finally {
                AutoPlaceState.exit();
            }
            checkHorizontalRun(player, channel, schematic);
            checkSupportFace(player, channel, schematic);
            checkMovingAim(player, hit, channel, schematic);
            checkRow(player, hit, channel, schematic);
        } finally {
            worldField.set(SchematicWorldHandler.INSTANCE, oldWorld);
            connectionField.set(player, null);
        }
    }

    // The clip shows a west-facing row. The camera moves sideways and changes
    // height while the player aims at the fronts of the next pistons.
    private static void checkHorizontalRun(Builder player, Checks.Channel channel, Blueprint schematic) {
        var hand = InteractionHand.MAIN_HAND;
        var end = ServerboundClientTickEndPacket.INSTANCE;
        AutoPlaceState.enter();
        PoseAhead.clear();
        try {
            for (var block : new Block[]{Blocks.PISTON, Blocks.STICKY_PISTON}) {
                player.held = new ItemStack(block);
                for (var facing : new Direction[]{Direction.WEST, Direction.EAST, Direction.SOUTH, Direction.NORTH}) {
                    var state = block.defaultBlockState().setValue(BlockStateProperties.FACING, facing);
                    schematic.state = state;
                    var yaw = facing.getOpposite().toYRot();
                    channel.send(new Rot(yaw - 14, 14, true, false), true);
                    channel.send(end, true);
                    channel.send(new Rot(yaw - 11, 12, true, false), true);
                    channel.send(end, true);
                    for (int i = 0; i < 7; i++) {
                        var target = BlockPos.ZERO.relative(facing.getClockWise(), i);
                        schematic.pos = target;
                        var hit = new BlockHitResult(Vec3.atCenterOf(target), facing, target, false);
                        player.setYRot(yaw - 9 + 3 * i);
                        player.setXRot(11 - 2 * i);
                        var plan = PlaceSolver.solve(player.level, player, hand, player.held, target, state, hit);
                        check(plan != null && state.equals(plan.expected()), "Row target not solved");
                        boolean wait = PoseAhead.headMatters(player, hand, plan.hit(), plan.pose());
                        check(!PoseAhead.deferring(player, plan.pose(), wait),
                                "Unnecessary turn for an already aligned piston " + facing + " " + i);
                        check(plan.pose().pitch() == player.getXRot() && plan.pose().yaw() == player.getYRot(),
                                "Solver replaced a correct camera direction");
                        check(!PoseAhead.applied(player, plan.pose(), () -> PistonGuard.defer(player, hand, plan.hit())),
                                "Aligned row click stopped");
                        check(PoseAhead.forPacket() == null, "Extra rotation scheduled while aligned");
                        channel.send(new Rot(player.getYRot(), player.getXRot(), true, false), true);
                        channel.send(end, true);
                    }
                }
            }
            System.out.println("PASS: 56 horizontal targets with changing camera angles and no extra turn");
        } finally {
            schematic.pos = BlockPos.ZERO;
            PoseAhead.clear();
            AutoPlaceState.exit();
        }
    }

    private static void checkSupportFace(Builder player, Checks.Channel channel, Blueprint schematic) throws Exception {
        var position = Entity.class.getDeclaredField("position");
        position.setAccessible(true);
        var previous = position.get(player);
        var hand = InteractionHand.MAIN_HAND;
        var target = BlockPos.ZERO;
        var seed = new BlockHitResult(Vec3.atCenterOf(target), Direction.WEST, target, false);
        player.held = new ItemStack(Items.PISTON);
        schematic.state = Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.WEST);
        player.setYRot(-90);
        player.setXRot(11);
        channel.send(new Rot(-90, 11, true, false), true);
        settle(channel);
        AutoPlaceState.enter();
        try {
            position.set(player, new Vec3(-2, 1.1, .5));
            player.level.neighbor = target.north();
            var plan = PlaceSolver.solve(player.level, player, hand, player.held, target, schematic.state, seed);
            check(plan != null && plan.perfect(), "No plan beside the existing piston");
            check(plan.hit().getBlockPos().equals(target.north()) && plan.hit().getDirection() == Direction.SOUTH,
                    "Solver chose air although the adjacent piston face is available");
            check(new BlockPlaceContext(player, hand, player.held, plan.hit()).getClickedPos().equals(target),
                    "New support changed the target cell");
            check(!PistonGuard.defer(player, hand, plan.hit()), "Valid support face failed final check");
            player.setYRot(90);
            check(PistonGuard.defer(player, hand, plan.hit()), "An opposite local view used a stale west-facing aim");
            player.setYRot(-90);
            channel.send(new Rot(90, 11, true, false), true);
            check(PistonGuard.defer(player, hand, plan.hit()), "An opposite outbound look used a stale west-facing aim");
            channel.send(new Rot(-90, 11, true, false), true);
            settle(channel);
            player.level.obstacle = target.west();
            var blocked = PlaceSolver.solve(player.level, player, hand, player.held, target, schematic.state, seed);
            check(blocked != null && blocked.hit().getBlockPos().equals(target), "Occluded support preferred");
            player.level.obstacle = null;
            position.set(player, new Vec3(-6, 1.1, .5));
            var far = PlaceSolver.solve(player.level, player, hand, player.held, target, schematic.state, seed);
            check(far != null && far.hit().getBlockPos().equals(target), "Unreachable support preferred");
            System.out.println("PASS: west-facing row, adjacent piston, occluded and out-of-range supports");
        } finally {
            position.set(player, previous);
            player.level.neighbor = player.level.obstacle = null;
            AutoPlaceState.exit();
        }
    }

    private static void settle(Checks.Channel channel) {
        channel.send(ServerboundClientTickEndPacket.INSTANCE, true);
        channel.send(ServerboundClientTickEndPacket.INSTANCE, true);
    }

    private static void checkRejectedClick(Builder player, InteractionHand hand, BlockHitResult hit) throws Exception {
        var mode = UnsafeAllocator.INSTANCE.newInstance(MultiPlayerGameMode.class);
        var before = player.level.getBlockState(BlockPos.ZERO);
        AutoPlaceState.markClicked(BlockPos.ZERO, before);
        check(AutoPlaceState.isConfirmationPending(BlockPos.ZERO, before, 1000), "Pending click missing");
        var result = AutoPlaceState.ownClick(() -> mode.useItemOn(player, hand, hit));
        check(result == InteractionResult.FAIL, "Inverted piston reached prediction");
        check(!AutoPlaceState.isConfirmationPending(BlockPos.ZERO, before, 1000), "Retry blocked by stale click");
        check(player.held.getCount() == 1, "Rejected placement consumed item");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static final class Builder extends LocalPlayer {
        ItemStack held;
        BuildLevel level;
        private Builder() { super(null, null, null, null, null, null, false, null, null); }
        @Override public void setShiftKeyDown(boolean value) {}
        @Override public ItemStack getItemInHand(InteractionHand hand) { return held; }
        @Override public ClientLevel level() { return level; }
        @Override public double blockInteractionRange() { return 4.5; }
    }

    private static final class Listener extends ClientPacketListener {
        Connection link;
        private Listener() { super(null, null, null); }
        @Override public Connection getConnection() { return link; }
    }

    private static final class Blueprint extends WorldSchematic {
        BlockState state;
        BlockPos pos;
        private Blueprint() { super(null, null, null, null); }
        @Override public BlockState getBlockState(BlockPos pos) {
            return pos.equals(this.pos == null ? BlockPos.ZERO : this.pos) ? state : Blocks.AIR.defaultBlockState();
        }
    }

    private static final class BuildLevel extends ClientLevel {
        BlockPos neighbor, obstacle;
        private BuildLevel() { super(null, null, null, null, 0, 0, null, false, 0L, 0); }
        @Override public BlockState getBlockState(BlockPos pos) {
            if (pos.equals(neighbor)) return Blocks.PISTON.defaultBlockState()
                    .setValue(BlockStateProperties.FACING, Direction.WEST);
            if (pos.equals(obstacle)) return Blocks.STONE.defaultBlockState();
            return (pos.getY() < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public boolean isUnobstructed(BlockState state, BlockPos pos, CollisionContext ctx) {
            return true;
        }
    }
}
