package leavestest;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.TickPriority;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.LeavesConfig;

/** Synchronous on the isolated flat server. PhaseOneTest restores the Carpet bindings. */
final class PhaseFourRedstoneTest {
    private static final String HALF = "repeaterHalfDelay";
    private static final String OBSERVER = "observerNoDetection";
    private static final String UPWARDS = "redstoneDustRepeaterComparatorIgnoreUpwardsStateUpdate";
    private static final String SKIPPER = "simpleUpdateSkipper";
    private static final String TRAPDOOR = "dustTrapdoorReintroduced";
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;

    PhaseFourRedstoneTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        pos = new BlockPos((spawn.getBlockX() & ~15) + 8, level.getMaxY() - 58, (spawn.getBlockZ() & ~15) + 8);
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase4.test")) return;
        for (var at : BlockPos.betweenClosed(pos.offset(-2, -1, -2), pos.offset(2, 1, 2))) {
            check(level.isEmptyBlock(at), "redstone fixture occupied " + at);
        }
        check(ticks().getAll().noneMatch(t -> t.pos().equals(pos)), "redstone fixture has a pending tick");
        var updater = LeavesConfig.modify.oldMC.updater;
        boolean previous = updater.redstoneIgnoreUpwardsUpdate;
        try {
            updater.redstoneIgnoreUpwardsUpdate = false;
            rules.set(UPWARDS, false);
            rules.set(SKIPPER, false);
            rules.set(TRAPDOOR, false);
            rules.set(OBSERVER, false);
            for (boolean enabled : List.of(false, true)) {
                rules.set(HALF, enabled);
                for (int delay = 1; delay <= 4; delay++) {
                    delay(Blocks.REDSTONE_ORE, delay, enabled ? delay : 2 * delay);
                }
                delay(Blocks.STONE, 4, 8);
                delay(Blocks.DEEPSLATE_REDSTONE_ORE, 4, 8);
                var comparator = Blocks.COMPARATOR.defaultBlockState().setValue(DiodeBlock.FACING, Direction.NORTH);
                input(comparator, Blocks.REDSTONE_ORE);
                expectTick(Blocks.COMPARATOR, 2, TickPriority.NORMAL);
                clear();
            }
            observer();
            for (boolean leaves : List.of(false, true)) {
                updater.redstoneIgnoreUpwardsUpdate = leaves;
                for (boolean carpet : List.of(false, true)) {
                    rules.set(UPWARDS, carpet);
                    for (boolean skipper : List.of(false, true)) {
                        rules.set(SKIPPER, skipper);
                        for (boolean trapdoor : List.of(false, true)) {
                            rules.set(TRAPDOOR, trapdoor);
                            support(leaves || carpet || skipper, leaves || skipper || trapdoor);
                        }
                    }
                }
            }
        } finally {
            updater.redstoneIgnoreUpwardsUpdate = previous;
            clear();
        }
        Bukkit.getLogger().info("[PHASE4] PASS repeaterHalfDelay timing and short pulses, observerNoDetection and redstone support updates with Leaves overlap");
    }

    private void input(BlockState state, Block support) {
        put(pos.below(), support.defaultBlockState());
        put(pos, state);
        put(pos.north(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        state.handleNeighborChanged(level, pos, Blocks.REDSTONE_BLOCK, null, false);
    }

    private void delay(Block support, int setting, int expected) {
        var state = Blocks.REPEATER.defaultBlockState().setValue(DiodeBlock.FACING, Direction.NORTH)
            .setValue(RepeaterBlock.DELAY, setting);
        input(state, support);
        expectTick(Blocks.REPEATER, expected, TickPriority.HIGH);
        // A short pulse is already gone when the rising edge runs. The diode schedules its own falling edge.
        put(pos.north(), Blocks.AIR.defaultBlockState());
        state.tick(level, pos, level.getRandom());
        check(level.getBlockState(pos).getValue(DiodeBlock.POWERED), "repeater short pulse lost");
        expectTick(Blocks.REPEATER, expected, TickPriority.VERY_HIGH);
        clear();
    }

    private void observer() throws Exception {
        var observer = Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.NORTH);
        put(pos, observer);
        shape(observer, Direction.SOUTH, Blocks.STONE);
        expectIdle("observer detected rear update");
        shape(observer, Direction.NORTH, Blocks.STONE);
        rules.set(OBSERVER, true);
        expectTick(Blocks.OBSERVER, 2, TickPriority.NORMAL);
        // Disabling new observations must still allow an already scheduled pulse to finish.
        observer.tick(level, pos, level.getRandom());
        var powered = level.getBlockState(pos);
        check(powered.getValue(ObserverBlock.POWERED), "pending observer pulse lost");
        expectTick(Blocks.OBSERVER, 2, TickPriority.NORMAL);
        powered.tick(level, pos, level.getRandom());
        check(level.getBlockState(pos) == observer, "observer stayed powered");
        shape(observer, Direction.NORTH, Blocks.STONE);
        expectIdle("observer detected front update with rule enabled");
        clear();
    }

    private void support(boolean ignoreDiode, boolean oldWireConnection) {
        for (var block : List.of(Blocks.REDSTONE_WIRE, Blocks.REPEATER, Blocks.COMPARATOR)) {
            boolean ignore = ignoreDiode || block == Blocks.REDSTONE_WIRE && oldWireConnection;
            var state = block.defaultBlockState();
            check(shape(state, Direction.DOWN, Blocks.STONE) == state, "solid support " + state);
            var result = shape(state, Direction.DOWN, Blocks.AIR);
            check(result == (ignore ? state : Blocks.AIR.defaultBlockState()), "support removed " + state + " ignore=" + ignore);
            check(!state.canSurvive(level, pos), "unsupported placement " + state);
        }
        var locked = Blocks.REPEATER.defaultBlockState().setValue(RepeaterBlock.LOCKED, true);
        check(!shape(locked, Direction.EAST, Blocks.AIR).getValue(RepeaterBlock.LOCKED), "horizontal lock update skipped");
        var trapdoor = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true);
        put(pos.east(), trapdoor);
        put(pos.east().above(), Blocks.REDSTONE_WIRE.defaultBlockState());
        var wire = shape(Blocks.REDSTONE_WIRE.defaultBlockState(), Direction.EAST, Blocks.OAK_TRAPDOOR);
        check(wire.getValue(RedstoneWireBlock.EAST).isConnected() != oldWireConnection, "open trapdoor wire connection");
        clear();
    }

    private BlockState shape(BlockState state, Direction side, Block neighbor) {
        return state.updateShape(level, level, pos, side, pos.relative(side), neighbor.defaultBlockState(), level.getRandom());
    }

    private LevelChunkTicks<Block> ticks() {
        return (LevelChunkTicks<Block>) level.getChunkAt(pos).getBlockTicks();
    }

    private void expectIdle(String message) {
        check(ticks().getAll().noneMatch(t -> t.pos().equals(pos)), message);
    }

    private void expectTick(Block block, int delay, TickPriority priority) {
        var scheduled = ticks().getAll().filter(t -> t.pos().equals(pos)).toList();
        check(scheduled.size() == 1, "expected one tick for " + block + " got " + scheduled);
        var tick = scheduled.getFirst();
        check(tick.type() == block && tick.triggerTick() == level.getGameTime() + delay && tick.priority() == priority,
            "expected " + block + " delay=" + delay + " priority=" + priority + " got " + tick);
        level.getBlockTicks().clearArea(new BoundingBox(pos));
    }

    private void put(BlockPos at, BlockState state) {
        level.setBlock(at, state, Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
    }

    private void clear() {
        for (var at : List.of(pos, pos.north(), pos.below(), pos.east().above(), pos.east())) put(at, Blocks.AIR.defaultBlockState());
        level.getBlockTicks().clearArea(new BoundingBox(pos));
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
