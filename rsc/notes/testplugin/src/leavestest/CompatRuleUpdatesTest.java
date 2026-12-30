package leavestest;

import io.papermc.paper.configuration.WorldConfiguration.Misc.RedstoneImplementation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import net.minecraft.ReportedException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RedstoneSide;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.redstone.CollectingNeighborUpdater;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.org.OrgUpdateSuppression;
import org.leavesmc.leaves.util.UpdateSuppressionException;

/** Real neighbour chains, including queued redstone updates and Paper's block event callbacks. */
final class CompatRuleUpdatesTest implements Listener {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE;
    private static final BlockPos CENTER = new BlockPos(54, 41, 54);
    private static final BlockPos WEST = CENTER.west();
    private static final BlockPos WIRE = CENTER.east();
    private static final BlockPos LAMP = CENTER.east(2);
    private static final BoundingBox BOUNDS = BoundingBox.fromCorners(CENTER.offset(-2, -1, -1), CENTER.offset(2, 1, 1));
    private final ServerLevel level;
    private final BiConsumer<String, Object> rule;
    private final List<BlockPos> sources = new ArrayList<>();
    private boolean recording, veto;
    private int vetoes;

    CompatRuleUpdatesTest(ServerPlayer player, BiConsumer<String, Object> rule) {
        this.level = player.level();
        this.rule = rule;
    }

    private static void check(boolean pass, String detail) {
        if (!pass) throw new AssertionError(detail);
    }

    @EventHandler public void current(BlockRedstoneEvent event) {
        if (veto && event.getBlock().equals(org.bukkit.craftbukkit.block.CraftBlock.at(level, WEST))) {
            vetoes++;
            event.setNewCurrent(event.getOldCurrent());
        }
    }

    @EventHandler public void update(BlockPhysicsEvent event) {
        if (!recording) return;
        var from = event.getSourceBlock();
        var target = event.getBlock();
        // Every six-way wire notification emits one update due west of its source.
        if (target.getX() + 1 == from.getX() && target.getY() == from.getY() && target.getZ() == from.getZ()) {
            sources.add(new BlockPos(from.getX(), from.getY(), from.getZ()));
        }
    }

    private void put(BlockPos pos, BlockState state) {
        level.setBlock(pos, state, QUIET);
    }

    private void put(BlockPos pos, Block block) {
        put(pos, block.defaultBlockState());
    }

    private void clear() {
        for (var block : BlockPos.betweenClosed(CENTER.offset(-2, -1, -1), CENTER.offset(2, 1, 1))) {
            put(block, Blocks.AIR);
        }
        level.getBlockTicks().clearArea(BOUNDS);
    }

    void run() {
        level.getChunkAt(CENTER);
        for (var block : BlockPos.betweenClosed(CENTER.offset(-2, -1, -1), CENTER.offset(2, 1, 1))) {
            check(level.isEmptyBlock(block), "occupied update fixture " + block);
        }
        var misc = level.paperConfig().misc;
        var oldImplementation = misc.redstoneImplementation;
        var updater = LeavesConfig.modify.oldMC.updater;
        boolean nativeCCE = updater.cceUpdateSuppression;
        try {
            misc.redstoneImplementation = RedstoneImplementation.VANILLA;
            updater.cceUpdateSuppression = false;
            rule.accept("amsUpdateSuppressionCrashFix", "silence");
            rule.accept("fastRedstoneDust", false);
            rule.accept("totallyNoBlockUpdate", false);
            rule.accept("maxChainUpdateDepth", 512);
            rule.accept("updateSuppressionSimulator", "false");
            rule.accept("updateSkippingSimulator", false);
            rule.accept("updateSuppressionBlock", -1);
            crashGuard();
            railUpdates();
            barrier();
            comparator();
            dust();
        } finally {
            veto = recording = false;
            misc.redstoneImplementation = oldImplementation;
            updater.cceUpdateSuppression = nativeCCE;
            clear();
        }
        Bukkit.getLogger().info("[ACTIONS] PASS rail skipping, guarded suppression (Leaves, AMS and yeet), barrier rearming, real shulker comparator CCE and redstone dust order");
    }

    // WEST receives the same update as WIRE, first in vanilla neighbour order. The
    // later wire can still change power, but must not queue the second hop to LAMP.
    private void circuit() {
        put(WIRE.below(), Blocks.REDSTONE_BLOCK);
        put(WIRE, Blocks.REDSTONE_WIRE.defaultBlockState().setValue(RedstoneWireBlock.EAST, RedstoneSide.SIDE)
            .setValue(RedstoneWireBlock.WEST, RedstoneSide.SIDE));
        put(LAMP, Blocks.REDSTONE_LAMP);
        check(!lit() && level.getBlockState(WIRE).getValue(RedstoneWireBlock.POWER) == 0, "unpowered wire fixture");
    }

    private boolean lit() {
        return level.getBlockState(LAMP).getValue(RedstoneLampBlock.LIT);
    }

    private void pulse(boolean skipped, String label) {
        if (skipped) {
            // The intentional cut must emit exactly one diagnostic at the fixture. Keep every
            // other error visible to the server's strict log verifier.
            String expected = "Too many chained neighbor updates. Skipping the rest. First skipped position: " + CENTER.toShortString();
            var logger = (Logger) LogManager.getLogger(CollectingNeighborUpdater.class);
            var capture = new AbstractFilter() {
                final Thread owner = Thread.currentThread();
                int matches;

                @Override public Result filter(LogEvent event) {
                    if (Thread.currentThread() == owner && event.getLevel() == Level.ERROR
                        && expected.equals(event.getMessage().getFormattedMessage())) {
                        matches++;
                        return Result.DENY;
                    }
                    return Result.NEUTRAL;
                }
            };
            capture.start();
            logger.addFilter(capture);
            try {
                level.updateNeighborsAt(CENTER, Blocks.STONE);
                check(capture.matches == 1, label + " depth-limit messages " + capture.matches);
            } finally {
                logger.get().removeFilter(capture);
                capture.stop();
            }
        } else {
            level.updateNeighborsAt(CENTER, Blocks.STONE);
        }
        check(level.getBlockState(WIRE).getValue(RedstoneWireBlock.POWER) == 15, label + " pending wire update lost");
        check(lit() != skipped, label + " queued lamp was " + lit());
        level.neighborChanged(LAMP, Blocks.REDSTONE_WIRE, null);
        check(lit(), label + " next update chain still blocked");
    }

    private void crashGuard() {
        var modify = LeavesConfig.modify;
        boolean initial = modify.updateSuppressionCrashFix;
        try {
            put(WEST.below(), Blocks.LAPIS_ORE);
            put(WEST, Blocks.POWERED_RAIL.defaultBlockState().setValue(PoweredRailBlock.POWERED, true));
            rule.accept("updateSuppressionSimulator", "IllegalArgumentException");
            for (String guard : List.of("off", "yeet", "off", "native", "ams", "off")) {
                modify.updateSuppressionCrashFix = guard.equals("native");
                rule.accept("amsUpdateSuppressionCrashFix", guard.equals("ams") ? "silence" : "false");
                rule.accept("yeetUpdateSuppressionCrash", guard.equals("yeet"));
                try {
                    // Synchronously intercept both outcomes inside the plugin. Only use the
                    // simulator's safe IllegalArgumentException, never a JVM resource error.
                    level.neighborChanged(WEST, Blocks.REDSTONE_BLOCK, null);
                    throw new AssertionError("missing rail exception " + guard);
                } catch (ReportedException unguarded) {
                    check(guard.equals("off") && unguarded.getCause() instanceof IllegalArgumentException,
                        "missing crash guard " + guard + " " + unguarded.getCause());
                } catch (UpdateSuppressionException guarded) {
                    check(!guard.equals("off") && guarded.getCause() instanceof IllegalArgumentException,
                        "guard precedence " + guard + " " + guarded.getCause());
                }
                check(level.getBlockState(WEST).getValue(PoweredRailBlock.POWERED), "rail changed during suppression " + guard);
            }
            rule.accept("updateSuppressionSimulator", "false");
            level.neighborChanged(WEST, Blocks.REDSTONE_BLOCK, null);
            check(!level.getBlockState(WEST).getValue(PoweredRailBlock.POWERED), "chain did not recover");
        } finally {
            modify.updateSuppressionCrashFix = initial;
            rule.accept("amsUpdateSuppressionCrashFix", "silence");
            rule.accept("yeetUpdateSuppressionCrash", false);
            rule.accept("updateSuppressionSimulator", "false");
            clear();
        }
    }

    private void railUpdates() {
        for (Block rail : List.of(Blocks.POWERED_RAIL, Blocks.ACTIVATOR_RAIL)) {
            for (boolean enabled : List.of(false, true, false)) {
                rule.accept("updateSkippingSimulator", enabled);
                circuit();
                put(WEST.below(), Blocks.DEEPSLATE_LAPIS_ORE);
                put(WEST, rail.defaultBlockState().setValue(PoweredRailBlock.POWERED, true));
                pulse(enabled, "skip " + rail + " " + enabled);
                check(level.getBlockState(WEST).getValue(PoweredRailBlock.POWERED) == enabled, "rail failed to skip depowering");
                clear();
            }
            rule.accept("updateSuppressionSimulator", "IllegalArgumentException");
            put(WEST.below(), Blocks.LAPIS_ORE);
            put(WEST, rail.defaultBlockState().setValue(PoweredRailBlock.POWERED, true));
            veto = true;
            vetoes = 0;
            level.neighborChanged(WEST, Blocks.REDSTONE_BLOCK, null);
            veto = false;
            check(vetoes == 1 && level.getBlockState(WEST).getValue(PoweredRailBlock.POWERED), "plugin rail veto");
            expectSuppression(WEST, IllegalArgumentException.class, "rail " + rail);
            rule.accept("updateSuppressionSimulator", "false");
            level.neighborChanged(WEST, Blocks.REDSTONE_BLOCK, null);
            check(!level.getBlockState(WEST).getValue(PoweredRailBlock.POWERED), "rail after suppression");
            clear();
        }
    }

    private void barrier() {
        for (int remaining : List.of(-1, 0, 128, -1)) {
            rule.accept("updateSuppressionBlock", remaining);
            circuit();
            put(WEST, Blocks.BARRIER);
            put(WEST.above(), Blocks.ACTIVATOR_RAIL);
            pulse(remaining == 0, "barrier allowance " + remaining);
            check(level.getBlockTicks().hasScheduledTick(WEST, Blocks.BARRIER) == (remaining >= 0), "barrier rearm tick " + remaining);
            if (remaining >= 0) level.getBlockState(WEST).tick(level, WEST, level.getRandom());
            check(level.getBlockState(WEST.above()).getValue(PoweredRailBlock.POWERED) == (remaining >= 0), "barrier rearm " + remaining);
            check(!level.hasNeighborSignal(WEST.above()), "barrier leaked temporary power");
            clear();
        }
    }

    private void expectSuppression(BlockPos target, Class<? extends Throwable> type, String label) {
        try {
            level.neighborChanged(target, Blocks.REDSTONE_BLOCK, null);
            throw new AssertionError(label + " missing guarded exception");
        } catch (UpdateSuppressionException failure) {
            check(type.isInstance(failure.getCause()), label + " unexpected cause " + failure.getCause());
        }
    }

    private void comparator() {
        rule.accept("CCEUpdateSuppression", "false");
        rule.accept("shulkerBoxCCEReintroduced", false);
        put(CENTER, Blocks.SHULKER_BOX);
        put(WIRE.below(), Blocks.STONE);
        put(WIRE, Blocks.COMPARATOR.defaultBlockState().setValue(ComparatorBlock.FACING, Direction.WEST));
        var box = (ShulkerBoxBlockEntity) level.getBlockEntity(CENTER);
        var output = (ComparatorBlockEntity) level.getBlockEntity(WIRE);
        check(box != null && output != null, "missing comparator or shulker");
        box.setItem(0, new ItemStack(Items.DIAMOND, 64));
        level.getBlockState(WIRE).tick(level, WIRE, level.getRandom());
        check(output.getOutputSignal() == 1, "normal comparator did not read shulker");

        // Mimic a suppressed replacement: expose a non-container block entity to the
        // comparator through Paper's temporary block entity view, keeping real NBT intact.
        check(level.capturedBlockEntities.isEmpty(), "nested block capture");
        level.capturedBlockEntities.put(CENTER, new SignBlockEntity(CENTER, Blocks.OAK_SIGN.defaultBlockState()));
        try {
            level.neighborChanged(WIRE, Blocks.SHULKER_BOX, null);
            rule.accept("shulkerBoxCCEReintroduced", true);
            expectSuppression(WIRE, ClassCastException.class, "legacy shulker CCE");
            rule.accept("shulkerBoxCCEReintroduced", false);
            level.neighborChanged(WIRE, Blocks.SHULKER_BOX, null);
        } finally {
            level.capturedBlockEntities.remove(CENTER);
        }
        box.name = Component.literal("UpdateSuppression");
        rule.accept("CCEUpdateSuppression", "true");
        expectSuppression(WIRE, OrgUpdateSuppression.CCE.class, "named shulker");
        rule.accept("CCEUpdateSuppression", "false");
        level.neighborChanged(WIRE, Blocks.SHULKER_BOX, null);
        check(level.getBlockEntity(CENTER) == box && box.getItem(0).getCount() == 64, "comparator changed inventory");
        box.clearContent();
        clear();
    }

    private List<BlockPos> wireOrder() {
        put(CENTER, Blocks.REDSTONE_WIRE);
        sources.clear();
        recording = true;
        try {
            level.neighborChanged(CENTER, Blocks.REDSTONE_BLOCK, null);
        } finally {
            recording = false;
        }
        check(level.getBlockState(CENTER).getValue(RedstoneWireBlock.POWER) == 15, "dust did not power");
        var expected = new HashSet<BlockPos>();
        expected.add(CENTER);
        for (Direction side : Direction.values()) expected.add(CENTER.relative(side));
        check(sources.size() == 7 && expected.equals(Set.copyOf(sources)), "missing or repeated dust update " + sources);
        return List.copyOf(sources);
    }

    private void dust() {
        put(CENTER.below(), Blocks.REDSTONE_BLOCK);
        rule.accept("redstoneDustRandomUpdateOrder", "false");
        var original = wireOrder();
        for (String mode : List.of("none", "shuffle", "true", "random_pos", "false")) {
            rule.accept("redstoneDustRandomUpdateOrder", mode);
            boolean natural = mode.equals("none") || mode.equals("false");
            var observed = new HashSet<List<BlockPos>>();
            for (int i = 0; i < (natural ? 3 : 16); i++) observed.add(wireOrder());
            check(natural ? observed.size() == 1 && observed.contains(original) : observed.size() > 1,
                "wire order " + mode + " produced " + observed.size() + " distinct sequences");
        }
    }
}
