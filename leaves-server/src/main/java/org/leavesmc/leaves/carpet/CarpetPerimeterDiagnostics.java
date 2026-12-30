// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 for Leaves.
package org.leavesmc.leaves.carpet;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Scan the 24..128 block spawning shell without loading chunks or keeping chunk references between ticks. */
final class CarpetPerimeterDiagnostics {
    private static final int OUTER = 128;
    private static final int INNER = 24;
    private static final int WIDTH = 2 * OUTER + 1;
    private final ServerLevel level;
    private final BlockPos center;
    private final @Nullable Mob mob;
    private final EntityType<?> type;
    private final RandomSource random = RandomSource.create();
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos below = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos above = new BlockPos.MutableBlockPos();
    private final List<BlockPos> examples = new ArrayList<>(10);
    private int nextColumn;
    private int water, ground, specific, missing, missingProbe;

    CarpetPerimeterDiagnostics(ServerLevel level, BlockPos center, @Nullable Mob mob) {
        this.level = level;
        this.center = center.immutable();
        this.mob = mob;
        type = mob == null ? EntityTypes.ZOMBIE : mob.getType();
    }

    boolean advance() {
        int dx = nextColumn % WIDTH - OUTER;
        int dz = nextColumn / WIDTH - OUTER;
        int horizontal = dx * dx + dz * dz;
        if (horizontal <= OUTER * OUTER) scanColumn(center.getX() + dx, center.getZ() + dz, horizontal);
        return ++nextColumn == WIDTH * WIDTH;
    }

    private void scanColumn(int x, int z, int horizontal) {
        var chunk = level.getChunkIfLoaded(x >> 4, z >> 4);
        if (chunk == null) {
            missing++;
            return;
        }
        int reach = (int) Math.sqrt(OUTER * OUTER - horizontal);
        int from = Math.max(level.getMinY(), center.getY() - reach);
        int to = Math.min(Math.min(level.getMaxY() - 1, center.getY() + reach), chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) + 1);
        if (from > to) return;
        boolean probe = mob != null && CarpetSpawnProbe.ready(level, chunk, pos.set(x, from, z));
        if (mob != null && !probe) missingProbe++;
        for (int y = from; y <= to; ++y) {
            int dy = center.getY() - y;
            if (horizontal + dy * dy < INNER * INNER) continue;
            pos.set(x, y, z);
            above.set(x, y + 1, z);
            below.set(x, y - 1, z);
            var here = chunk.getBlockState(pos);
            var up = chunk.getBlockState(above);
            if (here.getFluidState().is(FluidTags.WATER) && !up.isRedstoneConductor(chunk, above)) {
                water++;
            } else {
                var down = chunk.getBlockState(below);
                if (down.is(Blocks.BEDROCK) || down.is(Blocks.BARRIER) || !down.isRedstoneConductor(chunk, below)
                    || !NaturalSpawner.isValidEmptySpawnBlock(chunk, pos, here, here.getFluidState(), type)
                    || !NaturalSpawner.isValidEmptySpawnBlock(chunk, above, up, up.getFluidState(), type)) continue;
                ground++;
            }
            if (probe && mob != null && canSpawn(mob)) {
                specific++;
                if (examples.size() < 10) examples.add(pos.immutable());
            }
        }
    }

    private boolean canSpawn(Mob candidate) {
        if (!SpawnPlacements.isSpawnPositionOk(type, level, pos)) return false;
        for (var weighted : CarpetSpawnProbe.entries(level, type.getCategory(), pos).unwrap()) {
            if (weighted.value().type() != type) continue;
            candidate.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
            return candidate.checkSpawnObstruction(level) && candidate.checkSpawnRules(level, EntitySpawnReason.NATURAL)
                && SpawnPlacements.checkSpawnRules(type, level, EntitySpawnReason.NATURAL, pos, random) && level.noCollision(candidate);
        }
        return false;
    }

    List<Component> report() {
        var lines = new ArrayList<Component>();
        lines.add(Component.literal("Spawning spaces around ").append(CarpetSpawnReporter.position(center)).append(":"));
        lines.add(Component.literal("  potential in-liquid: " + water));
        lines.add(Component.literal("  potential on-ground: " + ground));
        if (mob != null) {
            lines.add(Component.literal("  ").append(type.getDescription()).append(" spawning spaces: " + specific));
            for (BlockPos example : examples) lines.add(Component.literal("   - ").append(CarpetSpawnReporter.position(example)));
        }
        if (missing > 0) lines.add(Component.literal("Skipped " + missing + " unloaded columns."));
        if (missingProbe > 0) lines.add(Component.literal("Mob-specific checks skipped in " + missingProbe
            + " columns with unloaded neighboring or structure chunks."));
        return lines;
    }
}
