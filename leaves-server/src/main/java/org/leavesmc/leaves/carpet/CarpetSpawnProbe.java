// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 for Leaves.
package org.leavesmc.leaves.carpet;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.util.random.WeightedList;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.structures.NetherFortressStructure;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class CarpetSpawnProbe {
    private CarpetSpawnProbe() {}

    // ChunkGenerator.getMobsAt follows references to structure starts, possibly in other chunks.
    static boolean ready(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        if (!level.hasChunksAt(pos.getX() - 8, pos.getZ() - 8, pos.getX() + 8, pos.getZ() + 8)) return false;
        for (var references : chunk.getAllReferences().values()) {
            for (var it = references.iterator(); it.hasNext();) {
                long key = it.nextLong();
                if (level.getChunkIfLoaded(ChunkPos.getX(key), ChunkPos.getZ(key)) == null) return false;
            }
        }
        return true;
    }

    static WeightedList<MobSpawnSettings.SpawnerData> entries(ServerLevel level, MobCategory category, BlockPos pos) {
        return NaturalSpawner.isInNetherFortressBounds(pos, level, category, level.structureManager())
            ? NetherFortressStructure.FORTRESS_ENEMIES
            : level.getChunkSource().getGenerator().getMobsAt(level, level.structureManager(), category, pos);
    }

    public static List<Component> report(BlockPos pos, ServerLevel level) {
        int x = pos.getX(), z = pos.getZ();
        var chunk = level.getChunkIfLoaded(pos);
        if (chunk == null) return List.of(Component.translatable("argument.pos.unloaded"));
        var lines = new ArrayList<Component>();
        int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        lines.add(height(pos, surface + 1, ""));
        if (GeneralCompatConfig.naturalSpawningUse13Heightmap) {
            lines.add(height(pos, NaturalSpawner.carpetSample13SpawnHeight(level, chunk, x, z, surface) + 1, " (1.13)"));
        }
        if (!ready(level, chunk, pos)) {
            lines.add(Component.literal("Spawn probe skipped: neighboring or structure chunks are not loaded."));
            return lines;
        }
        lines.add(Component.literal("Spawns:"));
        var random = RandomSource.create();
        for (MobCategory category : MobCategory.values()) {
            for (var weighted : entries(level, category, pos).unwrap()) {
                var entry = weighted.value();
                if (!(entry.type().create(level, new net.minecraft.world.entity.EntitySpawnRequest(EntitySpawnReason.NATURAL, true)) instanceof Mob mob)) continue;
                // Never finalize or insert a diagnostic mob. Even a temporary jockey can alter a real mount.
                var text = Component.literal(category.getName() + ": ").append(entry.type().getDescription())
                    .append(" (" + weighted.weight() + ":" + entry.count().minInclusive() + "-"
                        + entry.count().maxInclusive() + "/" + mob.getMaxSpawnClusterSize() + "), can: ");
                if (!entry.type().canSpawn(level) || !SpawnPlacements.isSpawnPositionOk(entry.type(), level, pos)) {
                    lines.add(text.append("NO").withStyle(ChatFormatting.GRAY));
                    continue;
                }

                mob.snapTo(x + 0.5, pos.getY(), z + 0.5, 0, 0);
                boolean fits = level.noCollision(mob);
                int successes = 0;
                if (entry.type() != EntityTypes.OCELOT || ocelotPosition(level, pos)) {
                    for (int i = 0; i < 1000; ++i) {
                        if (SpawnPlacements.checkSpawnRules(entry.type(), level, EntitySpawnReason.NATURAL, pos, random)
                            && mob.checkSpawnRules(level, EntitySpawnReason.NATURAL)) successes++;
                    }
                }
                lines.add(text.append("YES, fits: " + (fits ? "YES" : "NO") + ", will: " + successes / 10.0 + "%")
                    .withStyle(fits && successes > 0 ? ChatFormatting.YELLOW : ChatFormatting.GRAY));
            }
        }
        return lines;
    }

    private static Component height(BlockPos pos, int height, String suffix) {
        int delta = pos.getY() - height;
        return Component.literal(String.format(Locale.ROOT, "Maximum spawn Y value for (%+d, %+d) is %d. You are %s%s",
            pos.getX(), pos.getZ(), height, delta == 0 ? "right at it." : Math.abs(delta) + " blocks "
                + (delta > 0 ? "above" : "below") + " it.", suffix));
    }

    private static boolean ocelotPosition(ServerLevel level, BlockPos pos) {
        var below = level.getBlockState(pos.below());
        return pos.getY() >= level.getSeaLevel() && (below.is(Blocks.GRASS_BLOCK) || below.is(BlockTags.LEAVES));
    }
}
