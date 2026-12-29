package leavestest;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.ChorusFlowerBlock;
import net.minecraft.world.level.block.GrowingPlantHeadBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.leavesmc.leaves.LeavesConfig;

/** Synchronous on the isolated flat server. PhaseOneTest restores the Carpet bindings. */
final class PhaseFourPlantTest implements Listener {
    private static final String ALL = "scheduledRandomTickAllPlants";
    private static final String STEM = "scheduledRandomTickStem";
    private static final String CACTUS = "scheduledRandomTickCactus";
    private static final String CANE = "scheduledRandomTickSugarCane";
    private static final String BAMBOO = "scheduledRandomTickBamboo";
    private static final String CHORUS = "scheduledRandomTickChorusFlower";
    private static final List<String> INDIVIDUAL = List.of(BAMBOO, CACTUS, CHORUS, STEM, CANE);
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;
    private final BlockPos bambooPos;
    private BlockPos target;
    private boolean veto;
    private int spreads, grows;

    PhaseFourPlantTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        pos = new BlockPos((spawn.getBlockX() & ~15) + 8, level.getMaxY() - 48, (spawn.getBlockZ() & ~15) + 8);
        // Keep the growth target at the sky boundary in its own column. Other fixtures place
        // opaque blocks high above spawn and Paper may still be relighting those sections.
        bambooPos = new BlockPos(pos.getX() + 4, level.getMaxY() - 1, pos.getZ() + 4);
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase4.test")) return;
        for (var p : BlockPos.betweenClosed(pos.offset(-1, -2, -1), pos.offset(1, 2, 1))) {
            check(level.getBlockState(p).is(Blocks.AIR), "plant fixture occupied " + p);
        }
        for (var p : BlockPos.betweenClosed(bambooPos.below(), bambooPos.above())) {
            check(level.isEmptyBlock(p), "bamboo fixture occupied " + p);
        }
        var old = LeavesConfig.modify.oldMC;
        boolean previous = old.zeroTickPlants;
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            old.zeroTickPlants = false;
            rules.set(ALL, false);
            for (String rule : INDIVIDUAL) rules.set(rule, false);
            matrix(false, null, false, "disabled");
            matrix(true, null, true, "ordinary random tick");
            for (String rule : INDIVIDUAL) {
                rules.set(rule, true);
                matrix(false, rule, false, rule);
                rules.set(rule, false);
            }
            old.zeroTickPlants = true;
            matrix(false, null, true, "Leaves zero tick");
            old.zeroTickPlants = false;
            rules.set(ALL, true);
            matrix(false, null, true, ALL);
            for (String rule : INDIVIDUAL) rules.set(rule, true);
            old.zeroTickPlants = true;
            matrix(false, null, true, "overlap");
            boundaries();
        } finally {
            HandlerList.unregisterAll(this);
            old.zeroTickPlants = previous;
            clear();
        }
        Bukkit.getLogger().info("[PHASE4] PASS scheduledRandomTick plants, individual/all, Leaves overlap, grow/spread vetoes and survival");
    }

    private void matrix(boolean random, String selected, boolean all, String label) {
        for (var plant : plants()) {
            boolean active = all || plant.rule().equals(selected);
            BlockPos origin = plant.rule().equals(BAMBOO) ? bambooPos : pos;
            exercise(plant, origin, random, active, false, label);
            if (active) exercise(plant, origin, random, true, true, label);
        }
    }

    private record Plant(String rule, BlockState state, Block support, boolean downward) {}

    private List<Plant> plants() {
        return List.of(
            new Plant(BAMBOO, Blocks.BAMBOO.defaultBlockState(), Blocks.DIRT, false),
            new Plant(CACTUS, Blocks.CACTUS.defaultBlockState().setValue(CactusBlock.AGE, 15), Blocks.SAND, false),
            new Plant(CHORUS, Blocks.CHORUS_FLOWER.defaultBlockState(), Blocks.END_STONE, false),
            new Plant(CANE, Blocks.SUGAR_CANE.defaultBlockState().setValue(SugarCaneBlock.AGE, 15), Blocks.SAND, false),
            new Plant(STEM, Blocks.KELP.defaultBlockState(), Blocks.STONE, false),
            new Plant(STEM, Blocks.TWISTING_VINES.defaultBlockState(), Blocks.STONE, false),
            new Plant(STEM, Blocks.WEEPING_VINES.defaultBlockState(), Blocks.STONE, true),
            new Plant(STEM, Blocks.CAVE_VINES.defaultBlockState(), Blocks.STONE, true)
        );
    }

    private void exercise(Plant plant, BlockPos pos, boolean random, boolean active, boolean cancel, String label) {
        clear();
        target = plant.downward() ? pos.below() : pos.above();
        var support = plant.downward() ? pos.above() : pos.below();
        put(support, plant.support().defaultBlockState());
        if (plant.rule().equals(CANE)) put(support.east(), Blocks.WATER.defaultBlockState());
        if (plant.state().is(Blocks.KELP)) put(target, Blocks.WATER.defaultBlockState());
        var initial = level.getBlockState(target);
        var state = plant.state();
        put(pos, state);
        String context = label + " " + state + " veto=" + cancel;
        check(state.canSurvive(level, pos), "invalid support " + context);
        if (plant.rule().equals(BAMBOO)) {
            int light = level.getRawBrightness(target, 0);
            check(light >= 9, "bamboo skylight " + light + " at " + target + " " + context);
        }
        veto = cancel;
        spreads = grows = 0;
        // This seed rolls below 0.1 for either nextFloat or nextDouble, including vines.
        var rng = RandomSource.create(4096L);
        if (random) state.randomTick(level, pos, rng);
        else state.tick(level, pos, rng);
        boolean growEvent = plant.rule().equals(CACTUS) || plant.rule().equals(CANE);
        check(grows == (active && growEvent ? 1 : 0) && spreads == (active && !growEvent ? 1 : 0),
            context + " grow=" + grows + " spread=" + spreads);
        if (active && !cancel) {
            check(level.getBlockState(target).is(state.getBlock()), "missing growth " + context);
        } else {
            check(level.getBlockState(target) == initial, "unexpected growth " + context);
        }
        // CraftBukkit resets cane age even on veto. Paper preserves cactus age on veto.
        if (growEvent) {
            boolean reset = active && (!cancel || plant.rule().equals(CANE));
            check(level.getBlockState(pos) == (reset ? state.getBlock().defaultBlockState() : state), "age " + context);
        } else if (!active || cancel) {
            check(level.getBlockState(pos) == state, "source changed " + context);
        }
    }

    private void boundaries() {
        clear();
        target = pos.above();
        veto = false;
        grows = spreads = 0;
        put(pos.below(), Blocks.SAND.defaultBlockState());
        var cactus = Blocks.CACTUS.defaultBlockState();
        put(pos, cactus);
        cactus.tick(level, pos, RandomSource.create(0));
        check(level.getBlockState(pos) == cactus.setValue(CactusBlock.AGE, 1), "overlap must age once");
        put(pos.above(), Blocks.STONE.defaultBlockState());
        var current = level.getBlockState(pos);
        current.tick(level, pos, RandomSource.create(0));
        check(level.getBlockState(pos) == current, "blocked cactus");
        put(pos.above(), Blocks.AIR.defaultBlockState());
        put(pos.below(), Blocks.END_STONE.defaultBlockState());
        var dead = Blocks.CHORUS_FLOWER.defaultBlockState().setValue(ChorusFlowerBlock.AGE, 5);
        put(pos, dead);
        dead.tick(level, pos, RandomSource.create(4096));
        check(level.getBlockState(pos) == dead && level.isEmptyBlock(target), "dead chorus");
        var mature = Blocks.TWISTING_VINES.defaultBlockState().setValue(GrowingPlantHeadBlock.AGE, 25);
        put(pos, mature);
        mature.tick(level, pos, RandomSource.create(4096));
        check(level.getBlockState(pos) == mature && level.isEmptyBlock(target), "mature vine");

        var gameRules = level.getGameRules();
        boolean drops = gameRules.get(GameRules.BLOCK_DROPS);
        try {
            gameRules.set(GameRules.BLOCK_DROPS, false, null);
            put(pos.below(), Blocks.AIR.defaultBlockState());
            var unsupported = cactus.setValue(CactusBlock.AGE, 15);
            put(pos, unsupported);
            unsupported.tick(level, pos, RandomSource.create(0));
            check(level.isEmptyBlock(pos) && level.isEmptyBlock(target), "unsupported cactus removed");
            check(grows == 0 && spreads == 0, "growth event at boundary");
        } finally {
            gameRules.set(GameRules.BLOCK_DROPS, drops, null);
        }
    }

    @EventHandler public void spread(BlockSpreadEvent event) {
        if (!here(event.getBlock())) return;
        spreads++;
        if (veto) event.setCancelled(true);
    }

    @EventHandler public void grow(BlockGrowEvent event) {
        if (!here(event.getBlock())) return;
        grows++;
        if (veto) event.setCancelled(true);
    }

    private boolean here(org.bukkit.block.Block block) {
        return block.getWorld() == level.getWorld() && block.getX() == target.getX()
            && block.getY() == target.getY() && block.getZ() == target.getZ();
    }

    private void put(BlockPos at, BlockState state) {
        level.setBlock(at, state, Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
    }

    private void clear() {
        for (var at : List.of(pos.above(), pos, pos.below(), pos.below().east(),
                bambooPos.above(), bambooPos, bambooPos.below())) put(at, Blocks.AIR.defaultBlockState());
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
