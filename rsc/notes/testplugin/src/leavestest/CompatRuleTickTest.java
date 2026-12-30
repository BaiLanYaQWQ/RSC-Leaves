package leavestest;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.SculkSensorBlockEntity;
import net.minecraft.world.level.gameevent.GameEvent;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.MoistureChangeEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.leavesmc.leaves.carpet.CarpetRuleChanges;

/** Check event counts and world state over real server ticks in a disposable forced chunk. */
final class CompatRuleTickTest extends BukkitRunnable implements Listener {
    private static final BlockPos ORIGIN = new BlockPos(96, 96, 96);
    private static final BlockPos STEP = new BlockPos(328, 115, 328);
    private static final BlockPos SENSOR = STEP.east(32);
    private SculkSensorBlockEntity previous;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private final ServerLevel level;
    private int events;
    private int step;
    private int elapsed;
    private int last;
    private boolean forced;

    CompatRuleTickTest(ServerLevel level) {
        this.level = level;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    void start(JavaPlugin plugin) {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        forced = level.getWorld().isChunkForceLoaded(6, 6);
        if (!forced) level.getWorld().setChunkForceLoaded(6, 6, true);
        runTaskTimer(plugin, 1, 1);
    }

    @EventHandler public void moisture(MoistureChangeEvent event) {
        var block = event.getBlock();
        if (block.getWorld() != level.getWorld() || block.getX() >> 4 != 6 || block.getY() >> 4 != 6 || block.getZ() >> 4 != 6) return;
        events++;
        event.setCancelled(true);
    }

    private void randomTicks() {
        var chunk = level.getChunkAt(ORIGIN);
        var section = chunk.getSection(level.getSectionIndex(ORIGIN.getY()));
        check(section.hasOnlyAir(), "random tick section occupied");
        // Every possible index hits wet farmland. Cancelling the event keeps the test deterministic.
        var wet = Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 3);
        try {
            for (int i = 0; i < 4096; i++) section.setBlockState(i & 15, i >> 8, i >> 4 & 15, wet);
            check(section.moonrise$getTickingBlockList().size() == 4096, "farmland ticking list");
            for (int rate : List.of(0, 1, 3, 1)) {
                CarpetRuleChanges.changeFromApi("chunkTickSpeed", Integer.toString(rate), false);
                events = 0;
                level.tickChunk(chunk, 5);
                check(events == rate * 5, "chunkTickSpeed=" + rate + " moisture events=" + events);
            }
        } finally {
            for (int i = 0; i < 4096; i++) section.setBlockState(i & 15, i >> 8, i >> 4 & 15, Blocks.AIR.defaultBlockState());
            CarpetRuleChanges.changeFromApi("chunkTickSpeed", null, false);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS chunkTickSpeed 0/1/3/1 moisture events 0/5/15/5");
    }

    private void lamps(int limit) {
        CarpetRuleChanges.changeFromApi("tileTickLimit", String.valueOf(limit), false);
        for (int i = 0; i < 6; i++) {
            var pos = ORIGIN.east(i * 2);
            level.setBlock(pos, Blocks.REDSTONE_LAMP.defaultBlockState().setValue(RedstoneLampBlock.LIT, true), FLAGS);
            level.scheduleTick(pos, Blocks.REDSTONE_LAMP, 1);
        }
        last = 6;
        step++;
    }

    private void pulse(SculkSensorBlockEntity sensor, boolean expected) {
        var selection = sensor.getVibrationData().getSelectionStrategy();
        selection.startOver();
        level.gameEvent(GameEvent.STEP, STEP, GameEvent.Context.of(Blocks.STONE.defaultBlockState()));
        check(selection.chosenCandidate(level.getGameTime() + 1).isPresent() == expected, "sensor delivery expected=" + expected);
        selection.startOver();
    }

    private void unload() {
        CarpetRuleChanges.changeFromApi("yeetIdleMspt", "true", false);
        CarpetRuleChanges.changeFromApi("sculkSensorRange", "32", false);
        level.getChunkAt(STEP);
        level.getChunkAt(STEP.east(16));
        level.getChunkAt(SENSOR);
        level.setBlock(SENSOR.below(), Blocks.STONE.defaultBlockState(), FLAGS);
        level.setBlock(SENSOR, Blocks.SCULK_SENSOR.defaultBlockState(), FLAGS);
        previous = (SculkSensorBlockEntity) level.getBlockEntity(SENSOR);
        check(previous != null, "missing initial listener");
        pulse(previous, true);
        level.getWorld().unloadChunk(SENSOR.getX() >> 4, SENSOR.getZ() >> 4, true);
        step++;
        elapsed = 0;
    }

    private void reload() {
        check(elapsed++ < 500, "sensor unload timeout");
        if (level.hasChunkAt(SENSOR) || !previous.isRemoved()) return;
        pulse(previous, false);
        check(!level.hasChunkAt(SENSOR), "event loaded a removed sensor chunk");
        level.getChunkAt(STEP);
        level.getChunkAt(STEP.east(16));
        level.getChunkAt(SENSOR);
        var current = (SculkSensorBlockEntity) level.getBlockEntity(SENSOR);
        check(current != null && current != previous && !current.isRemoved(), "sensor was not deserialized");
        pulse(current, true);
        check(previous.getVibrationData().getSelectionStrategy().chosenCandidate(level.getGameTime() + 1).isEmpty(),
            "old sensor received after reload");
        level.setBlock(SENSOR, Blocks.AIR.defaultBlockState(), FLAGS);
        level.setBlock(SENSOR.below(), Blocks.AIR.defaultBlockState(), FLAGS);
        Bukkit.getLogger().info("[ACTIONS] PASS long-range sensor before unload, inactive while unloaded and restored on reload");
        close();
        Bukkit.getLogger().info("[ACTIONS] PASS all interactions");
    }

    @Override public void run() {
        try {
            if (step == 4) {
                reload();
                return;
            }
            check(++elapsed < 120, "lamp ticks timeout stage=" + step + " lit=" + last);
            if (step == 0) {
                if (!level.isPositionEntityTicking(ORIGIN)) return;
                randomTicks();
                lamps(1);
                return;
            }
            int lit = 0;
            for (int i = 0; i < 6; i++) {
                var state = level.getBlockState(ORIGIN.east(i * 2));
                check(state.is(Blocks.REDSTONE_LAMP), "missing lamp");
                if (state.getValue(RedstoneLampBlock.LIT)) lit++;
            }
            if (lit == last) return; // Other due ticks may be ahead of this row.
            int limit = step == 1 ? 1 : step == 2 ? 2 : 6;
            check(last - lit == limit, "scheduled lamp limit " + limit + " got " + last + " -> " + lit);
            last = lit;
            if (lit != 0) return;
            if (step == 1) lamps(2);
            else if (step == 2) lamps(65536);
            else {
                Bukkit.getLogger().info("[ACTIONS] PASS tileTickLimit 1/2/default drained six scheduled lamps in 6/3/1 active ticks");
                unload();
            }
        } catch (RuntimeException | AssertionError failure) {
            close();
            throw failure;
        }
    }

    private void close() {
        cancel();
        CarpetRuleChanges.changeFromApi("yeetIdleMspt", null, false);
        CarpetRuleChanges.changeFromApi("sculkSensorRange", null, false);
        CarpetRuleChanges.changeFromApi("tileTickLimit", null, false);
        for (int i = 0; i < 6; i++) level.setBlock(ORIGIN.east(i * 2), Blocks.AIR.defaultBlockState(), FLAGS);
        if (!forced) level.getWorld().setChunkForceLoaded(6, 6, false);
    }
}
