package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.CarpetMobAI;
import org.leavesmc.leaves.carpet.CarpetMobcaps;
import org.leavesmc.leaves.carpet.CarpetPerimeterInfoCommand;
import org.leavesmc.leaves.carpet.CarpetSpawnOdds;
import org.leavesmc.leaves.carpet.CarpetSpawnReporter;

import java.util.ArrayList;
import java.util.List;

import static leavestest.CompatCounterTest.FLAGS;
import static leavestest.CompatCounterTest.check;

final class CompatCounterSpawnTest {
    private final CompatCounterTest test;
    private final PhaseOneTest rules;
    private final ServerLevel level;
    private final BlockPos pos;

    CompatCounterSpawnTest(CompatCounterTest test) {
        this.test = test;
        rules = test.rules;
        level = test.level;
        pos = test.pos;
    }

    void run(ServerPlayer player) throws Exception {
        try {
            commands();
            heights();
            rates();
            villager(player);
            perimeter();
            mock(player);
        } finally {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
            level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), FLAGS);
            CarpetMobAI.resetTrackers();
            CarpetSpawnReporter.reset();
            CarpetPerimeterInfoCommand.reset();
        }
        Bukkit.getLogger().info("[COUNTER] PASS spawn permissions, rates, mobcaps, height sampling, mock spawn tracking, villager overlays and perimeter report");
    }

    private void commands() throws Exception {
        rules.set("commandSpawn", "false");
        rules.set("commandTrackAI", "false");
        rules.set("commandPerimeterInfo", "false");
        check(test.command("spawn mobcaps") == 0 && test.command("track villager breeding") == 0
            && test.command("perimeterinfo") == 0, "disabled diagnostics");
        rules.set("commandSpawn", "ops");
        rules.set("commandTrackAI", "ops");
        rules.set("commandPerimeterInfo", "ops");
        check(test.command("spawn rates monster 3") == 1 && CarpetSpawnReporter.rounds(MobCategory.MONSTER) == 3, "rounds " + test.output());
        check(test.command("spawn rates monster -1") == 0 && test.command("spawn rates unknown 2") == 0, "invalid rounds/category");
        check(test.command("spawn rates reset") == 1 && CarpetSpawnReporter.rounds(MobCategory.MONSTER) == 1, "rounds reset");
        check(test.command("spawn mobcaps set 140") == 1 && MobCategory.MONSTER.getMaxInstancesPerChunk() == 140
            && MobCategory.CREATURE.getMaxInstancesPerChunk() == 20 && CarpetMobcaps.scaleCap(-1) == -1, "scaled mob caps");
        check(test.command("spawn mobcaps set 70") == 1 && MobCategory.MONSTER.getMaxInstancesPerChunk() == 70, "restored caps");
        if (level.getChunkSource().getLastSpawnState() != null) {
            rules.set("mobcapsDisplayIgnoreMisc", false);
            check(test.command("spawn mobcaps minecraft:overworld") == 1 && test.output().contains("misc:"), "misc visible " + test.output());
            rules.set("mobcapsDisplayIgnoreMisc", true);
            check(test.command("spawn mobcaps") == 1 && !test.output().contains("misc:") && test.output().contains("monster:"),
                "misc hidden");
            rules.set("mobcapsDisplayIgnoreMisc", false);
        }
        check(test.command("spawn entities creature all") == 1, "loaded creature list");
        check(test.command("spawn list 8 245 8") == 1 && test.output().contains("Maximum spawn Y"), "probe " + test.output());
        check(test.command("spawn list 20123456 50 20123456") == 0, "probe loaded an absent target");
    }

    private void heights() throws Exception {
        var chunk = level.getChunk(pos);
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), FLAGS);
        level.setBlock(pos, Blocks.GLASS.defaultBlockState(), FLAGS);
        int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX(), pos.getZ());
        check(surface == pos.getY(), "height fixture");
        rules.set("naturalSpawningUse13Heightmap", true);
        rules.set("naturalSpawningUse13HeightmapExtra", false);
        check(NaturalSpawner.carpetSample13SpawnHeight(level, chunk, pos.getX(), pos.getZ(), surface) == surface - 1, "glass height");
        level.setBlock(pos, Blocks.PISTON.defaultBlockState(), FLAGS);
        rules.set("naturalSpawningUse13HeightmapExtra", true);
        check(NaturalSpawner.carpetSample13SpawnHeight(level, chunk, pos.getX(), pos.getZ(), surface) == surface - 1, "piston height");
        check(test.command("spawn list 8 245 8") == 1 && test.output().contains("(1.13)"), "1.13 probe");
        rules.set("naturalSpawningUse13Heightmap", false);
        rules.set("naturalSpawningUse13HeightmapExtra", false);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
        level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), FLAGS);
    }

    private void rates() throws Exception {
        for (int chance : List.of(-1, 0, 1)) {
            rules.set("spawnBabyProbably", chance);
            rules.set("spawnJockeyProbably", chance);
            rules.set("spawnLeaderZombieProbably", chance);
            for (boolean vanilla : List.of(false, true)) {
                boolean expected = chance == -1 ? vanilla : chance == 1;
                check(CarpetSpawnOdds.baby(vanilla) == expected && CarpetSpawnOdds.leader(vanilla) == expected
                    && CarpetSpawnOdds.jockey(vanilla) == expected, "probability " + chance);
            }
            var rider = CarpetSpawnOdds.strider();
            check((rider.piglin(false) ^ rider.baby(false)) == (chance == 1)
                && (rider.piglin(true) && rider.baby(true)) == (chance == -1), "strider selection");
            // The disposable server is peaceful. Exercise natural initialization without adding a hostile mob.
            var zombie = new net.minecraft.world.entity.monster.zombie.Zombie(level);
            zombie.snapTo(pos, 0, 0);
            // Disallow extra chicken spawns while testing the vanilla group initialization.
            rules.set("spawnJockeyProbably", 0);
            zombie.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), EntitySpawnReason.NATURAL, null);
            if (chance >= 0) check(zombie.isBaby() == (chance == 1), "zombie baby rule " + chance);
        }
        rules.set("spawnBabyProbably", -1);
        rules.set("spawnJockeyProbably", -1);
        rules.set("spawnLeaderZombieProbably", -1);
    }

    private void villager(ServerPlayer player) throws Exception {
        var villager = EntityTypes.VILLAGER.create(level, EntitySpawnReason.COMMAND);
        villager.snapTo(pos, 0, 0);
        var name = Component.literal("Keep this name");
        villager.setCustomName(name);
        villager.setCustomNameVisible(false);
        check(level.addFreshEntity(villager), "villager fixture");
        try {
            check(test.command("track pig breeding") == 0 && test.command("track villager breeding") == 1
                && CarpetMobAI.isTracking(CarpetMobAI.TrackingType.BREEDING), "breeding tracker " + test.output());
            CarpetMobAI.tick(villager);
            check(name.equals(villager.getCustomName()) && !villager.isCustomNameVisible(), "overlay changed saved name");
            villager.getInventory().setItem(0, new ItemStack(Items.BREAD, 6));
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.ROTTEN_FLESH));
            villager.mobInteract(player, InteractionHand.MAIN_HAND);
            check(villager.countFoodPointsInInventory() < 12, "breeding food diagnostic");
            check(test.command("track villager iron_golem_spawning") == 1, "golem tracking");
            CarpetMobAI.tick(villager);
            check(test.command("track minecraft:villager clear") == 1 && name.equals(villager.getCustomName())
                && !villager.isCustomNameVisible() && !CarpetMobAI.isTracking(CarpetMobAI.TrackingType.BREEDING), "clear overlays");
        } finally {
            villager.discard();
        }
    }

    private void perimeter() throws Exception {
        check(test.command("perimeterinfo 8 245 8 minecraft:item") == 0, "non-mob probe");
        check(test.command("perimeterinfo 8 245 8 minecraft:cow") == 1, "scan queue " + test.output());
        check(test.command("perimeterinfo 8 245 8") == 0, "duplicate admission");
        for (int i = 0; i < 500 && !test.output().contains("potential on-ground"); i++) {
            CarpetPerimeterInfoCommand.tick(test.server);
        }
        check(test.output().contains("potential on-ground") && test.output().contains("potential in-liquid")
            && test.output().contains("spawning spaces:"), "scan result " + test.output());
    }

    private void mock(ServerPlayer player) throws Exception {
        var state = NaturalSpawner.createState(289, level, (key, out) -> {}, null);
        var zero = NaturalSpawner.createState(0, level, (key, out) -> {}, null);
        check(state.carpetCanSpawnPhantom(MobCategory.MONSTER, level.getChunk(pos).getPos())
            && !zero.carpetCanSpawnPhantom(MobCategory.MONSTER, level.getChunk(pos).getPos()), "phantom cap");
        List<Mob> simulated = new ArrayList<>();
        player.snapTo(pos.below(64), 0, 0);
        for (var location : BlockPos.betweenClosed(pos.offset(-5, -1, -5), pos.offset(5, -1, 5))) {
            check(level.isEmptyBlock(location), "occupied mock floor");
        }
        try {
            for (var location : BlockPos.betweenClosed(pos.offset(-5, -1, -5), pos.offset(5, -1, 5))) {
                level.setBlock(location, Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
            }
            check(test.command("spawn tracking start 3 245 3 13 245 13") == 1
                && test.command("spawn tracking start") == 0, "tracking admission");
            check(test.command("spawn mocking true") == 1 && CarpetSpawnReporter.mockSpawns, "mock command");
            CarpetSpawnReporter.beginCycle(level, state);
            CarpetSpawnReporter.attempted(MobCategory.CREATURE);
            for (int attempt = 0; attempt < 160 && simulated.isEmpty(); ++attempt) {
                NaturalSpawner.spawnCategoryForPosition(MobCategory.CREATURE, level, level.getChunk(pos), pos,
                    (type, world, where, chunk) -> Math.abs(where.getX() - pos.getX()) <= 5 && Math.abs(where.getZ() - pos.getZ()) <= 5,
                    (mob, chunk) -> simulated.add(mob), 1, null);
            }
            CarpetSpawnReporter.finishCycle(level);
            check(simulated.size() == 1 && level.getEntity(simulated.getFirst().getId()) == null, "mock added actual entity or did not run");
            check(test.command("spawn tracking creature") == 1 && test.output().contains("minecraft:"), "recent spawns " + test.output());
            check(test.command("spawn tracking") == 1 && test.output().contains("[SIMULATED]") && test.output().contains("1 spawns"),
                "simulation report " + test.output());
            check(test.command("spawn tracking stop") == 1 && !CarpetSpawnReporter.tracking() && test.command("spawn mocking false") == 1,
                "stop simulation");
        } finally {
            for (var mob : simulated) if (level.getEntity(mob.getId()) == mob) mob.discard();
            for (var location : BlockPos.betweenClosed(pos.offset(-5, -1, -5), pos.offset(5, -1, 5))) {
                level.setBlock(location, Blocks.AIR.defaultBlockState(), FLAGS);
            }
            player.snapTo(pos.south(2), 0, 0);
        }
    }
}
