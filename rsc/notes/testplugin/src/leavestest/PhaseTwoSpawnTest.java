package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StaticCache2D;
import net.minecraft.util.random.WeightedList;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.Difficulty;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.MobSpawnSettings.SpawnerData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.structures.NetherFortressPieces;
import net.minecraft.world.phys.AABB;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.LagFreeSpawningHelper;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Only the registry, generator and normal biome fallback come from the server. Never publish the test chunk. */
final class PhaseTwoSpawnTest {
    private static final String HUSKS = "huskSpawningInTemples";
    private static final String SHULKERS = "shulkerSpawningInEndCities";
    private static final String PIGLINS = "piglinsSpawningInBastions";
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final ProtoChunk chunk;
    private final WorldGenRegion region;
    private final StructureManager structures;
    private final BlockPos inside, gap, outside;
    private int collisionScans;

    PhaseTwoSpawnTest(PhaseOneTest rules) {
        this.rules = rules;
        var pos = ChunkPos.containing(level.getRespawnData().pos());
        chunk = new ProtoChunk(pos, UpgradeData.EMPTY, level, level.palettedContainerFactory(), null);
        gap = pos.getMiddleBlockPosition(level.getSeaLevel());
        inside = gap.west(3);
        outside = gap.above(20);
        for (var p : List.of(inside, gap, outside)) chunk.setBlockState(p.below(), Blocks.STONE.defaultBlockState(), 0);
        region = regionFor(chunk);
        structures = level.structureManager().forWorldGenRegion(region);
    }

    private static GenerationChunkHolder holder(ProtoChunk candidate) {
        return new GenerationChunkHolder(candidate.getPos()) {
            @Override public ChunkAccess getChunkIfPresentUnchecked(ChunkStatus status) { return candidate; }
            @Override protected void addSaveDependency(CompletableFuture<?> sync) { throw new AssertionError("test chunk save"); }
            @Override public int getTicketLevel() { return 0; }
            @Override public int getQueueLevel() { return 0; }
        };
    }

    private WorldGenRegion regionFor(ProtoChunk candidate) {
        var pos = candidate.getPos();
        // The vanilla scan includes one block of margin, so supply the SPAWN step's neighbouring chunks.
        var cache = StaticCache2D.create(pos.x(), pos.z(), 1, (x, z) -> holder(x == pos.x() && z == pos.z()
            ? candidate : new ProtoChunk(new ChunkPos(x, z), UpgradeData.EMPTY, level, level.palettedContainerFactory(), null)));
        return new WorldGenRegion(level, cache,
            ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.SPAWN), candidate) {
            @Override public Difficulty getDifficulty() { return Difficulty.NORMAL; }
            @Override public boolean noCollision(AABB box) {
                collisionScans++;
                return super.noCollision(box);
            }
        };
    }

    void run() throws Exception {
        generationCollisions();
        rules.set(HUSKS, false);
        rules.set(SHULKERS, false);
        rules.set(PIGLINS, false);
        install(BuiltinStructures.DESERT_PYRAMID);
        check(!region.canSeeSky(gap) && !husk(gap), "covered husk without rule");
        check(SpawnPlacements.checkSpawnRules(EntityTypes.HUSK, region, EntitySpawnReason.SPAWNER, gap, RandomSource.create(1)), "spawner exemption");
        verify(HUSKS, true, WeightedList.of(new SpawnerData(EntityTypes.HUSK, ConstantInt.of(1))));
        check(husk(inside) && husk(gap) && !husk(outside), "husk sky exemption bounds");
        check(!husk(gap.above()), "husk still needs ground");
        check(!SpawnPlacements.checkSpawnRules(EntityTypes.CAMEL_HUSK, region, EntitySpawnReason.NATURAL, gap, RandomSource.create(1)), "camel husk still needs sky");

        install(BuiltinStructures.END_CITY);
        check(!husk(inside), "no husk exemption outside temple");
        rules.set(HUSKS, false);
        verify(SHULKERS, false, WeightedList.of(new SpawnerData(EntityTypes.SHULKER, ConstantInt.of(4))));
        rules.set(SHULKERS, false);

        install(BuiltinStructures.BASTION_REMNANT);
        check(brute(inside.above()), "brute unrestricted without rule");
        verify(PIGLINS, false, WeightedList.<SpawnerData>builder()
            .add(new SpawnerData(EntityTypes.PIGLIN_BRUTE, UniformInt.of(1, 2)), 5)
            .add(new SpawnerData(EntityTypes.PIGLIN, UniformInt.of(2, 4)), 10)
            .add(new SpawnerData(EntityTypes.HOGLIN, UniformInt.of(1, 2)), 2).build());
        check(brute(inside) && !brute(inside.above()), "brute needs ground");
        check(SpawnPlacements.isSpawnPositionOk(EntityTypes.SHULKER, region, inside.above()), "shulker placement unchanged");

        rules.set(HUSKS, true);
        rules.set(SHULKERS, true);
        var hut = install(BuiltinStructures.SWAMP_HUT);
        for (var category : List.of(MobCategory.MONSTER, MobCategory.CREATURE)) {
            check(mobs(category, inside).equals(hut.spawnOverrides().get(category).spawns()), "vanilla hut " + category);
        }
        rules.set(PIGLINS, false);
        check(brute(inside.above()), "brute placement restored");
        rules.set(HUSKS, false);
        rules.set(SHULKERS, false);
        Bukkit.getLogger().info("[PHASE2] PASS structure spawn tables, bounds, husk sky, brute placement and vanilla hut");
    }

    private void generationCollisions() throws Exception {
        var point = gap.atY((gap.getY() & ~15) + 8);
        var cow = EntityTypes.COW.getSpawnAABB(point.getX(), point.getY(), point.getZ());
        var sheep = EntityTypes.SHEEP.getSpawnAABB(point.getX(), point.getY(), point.getZ());
        boolean previous = GeneralCompatConfig.lagFreeSpawning;
        try {
            rules.set("lagFreeSpawning", false);
            generationCheck(region, cow, true, false, "off");
            rules.set("lagFreeSpawning", true);
            generationCheck(region, cow, true, true, "cow at integer coordinates");
            generationCheck(region, sheep, true, true, "sheep at integer coordinates");
            // The same private protochunk is read exclusively by the worker until the future finishes.
            CompletableFuture.runAsync(() -> {
                check(!Bukkit.isPrimaryThread(), "generation worker");
                generationCheck(region, cow, true, true, "worker");
            }).get(10, TimeUnit.SECONDS);

            for (var at : List.of(point.north().west(), point.north(), point.west(), point)) {
                chunk.setBlockState(at.above(), Blocks.STONE.defaultBlockState(), 0);
                generationCheck(region, cow, false, false, "head blocked at " + at);
                chunk.setBlockState(at.above(), Blocks.AIR.defaultBlockState(), 0);
            }
            chunk.setBlockState(point, Blocks.STONE_SLAB.defaultBlockState(), 0);
            generationCheck(region, sheep, false, false, "slab");
            chunk.setBlockState(point, Blocks.AIR.defaultBlockState(), 0);
            chunk.setBlockState(point.below(), Blocks.OAK_FENCE.defaultBlockState(), 0);
            generationCheck(region, cow, false, false, "protruding fence");
            chunk.setBlockState(point.below(), Blocks.AIR.defaultBlockState(), 0);
            generationCheck(region, cow.move(-7, 0, 0), true, false, "chunk margin");
            generationCheck(region, cow.move(0, 7, 0), true, false, "section boundary");

            var wrapped = new LevelChunk(level, chunk.getPos());
            wrapped.getSection(wrapped.getSectionIndex(point.getY())).setBlockState(point.getX() & 15, point.getY() & 15,
                point.getZ() & 15, Blocks.STONE.defaultBlockState());
            generationCheck(regionFor(new ImposterProtoChunk(wrapped, false)), cow, false, false, "read-only wrapper");
        } finally {
            rules.set("lagFreeSpawning", previous);
        }
    }

    private void generationCheck(WorldGenRegion region, AABB box, boolean clear, boolean fast, String name) {
        check(region.noCollision(box) == clear, "vanilla generation " + name);
        int before = collisionScans;
        check(LagFreeSpawningHelper.hasNoGenerationCollision(region, box) == clear, "generation collision " + name);
        check(collisionScans == before + (fast ? 0 : 1), "generation collision path " + name);
    }

    private void verify(String rule, boolean fullBox, WeightedList<SpawnerData> expected) throws Exception {
        var monsters = MobCategory.MONSTER;
        check(mobs(monsters, inside).equals(normal(monsters, inside)), rule + " off");
        rules.set(rule, true);
        check(mobs(monsters, inside).equals(expected), rule + " types, weights and counts");
        check(mobs(monsters, gap).equals(fullBox ? expected : normal(monsters, gap)), rule + " between pieces");
        check(mobs(monsters, outside).equals(normal(monsters, outside)), rule + " outside");
        check(mobs(MobCategory.CREATURE, inside).equals(normal(MobCategory.CREATURE, inside)), rule + " creature fallback");
        rules.set(rule, false);
        check(mobs(monsters, inside).equals(normal(monsters, inside)), rule + " restored");
        rules.set(rule, true);
    }

    private Structure install(ResourceKey<Structure> key) {
        var structure = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValueOrThrow(key);
        // Only piece boxes matter. Two disjoint pieces distinguish PIECE from STRUCTURE.
        var pieces = new PiecesContainer(List.of(piece(inside), piece(gap.east(3))));
        var start = new StructureStart(structure, chunk.getPos(), 0, pieces);
        chunk.setAllStarts(Map.of(structure, start));
        chunk.setAllReferences(Map.of());
        chunk.addReferenceForStructure(structure, chunk.getPos().pack());
        check(start.getBoundingBox().isInside(gap) && !structures.structureHasPieceAt(gap, start)
            && !start.getBoundingBox().isInside(outside), "invalid test boxes for " + key);
        return structure;
    }

    private static NetherFortressPieces.BridgeCrossing piece(BlockPos p) {
        return new NetherFortressPieces.BridgeCrossing(0, BoundingBox.fromCorners(p.offset(-1, -1, -1), p.offset(1, 3, 1)), Direction.SOUTH);
    }

    private WeightedList<SpawnerData> mobs(MobCategory category, BlockPos pos) {
        return level.getChunkSource().getGenerator().getMobsAt(level, structures, category, pos);
    }

    private WeightedList<SpawnerData> normal(MobCategory category, BlockPos pos) {
        return level.environmentAttributes().getValue(EnvironmentAttributes.NATURAL_MOB_SPAWNS, pos).getMobsToSpawn(category);
    }

    private boolean husk(BlockPos pos) {
        return SpawnPlacements.checkSpawnRules(EntityTypes.HUSK, region, EntitySpawnReason.NATURAL, pos, RandomSource.create(1));
    }

    private boolean brute(BlockPos pos) {
        return SpawnPlacements.isSpawnPositionOk(EntityTypes.PIGLIN_BRUTE, region, pos);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
