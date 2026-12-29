// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 211e647 for Leaves.
package org.leavesmc.leaves.carpet;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import org.jspecify.annotations.Nullable;

import java.util.EnumMap;
import java.util.Map;

/** Paper publishes one SpawnState per dimension. Never retain a world or a mutable mob map. */
public final class CarpetMobcaps {
    // Keep the scale independent of the enum initialization and of the rule registry.
    private static volatile int hostileCap = 70;

    private CarpetMobcaps() {}

    public record Snapshot(int chunks, Map<MobCategory, Integer> counts, Map<MobCategory, Integer> limits, boolean global) {
        public Snapshot {
            counts = Map.copyOf(counts);
            limits = Map.copyOf(limits);
        }
    }

    public static int scaleCap(int cap) {
        return cap <= 0 ? cap : (int) Math.min(Integer.MAX_VALUE, (long) cap * hostileCap / 70);
    }

    public static void setHostileCap(int cap) {
        if (cap < 1 || cap > 1400) throw new IllegalArgumentException("Expected hostile cap between 1 and 1400");
        hostileCap = cap;
    }

    public static @Nullable Snapshot globalOrElseLocal(ServerLevel level) {
        if (level == null) return null;
        var state = level.getChunkSource().getLastSpawnState();
        if (state == null) return null;
        int chunks = state.getSpawnableChunkCount();
        var counts = new EnumMap<MobCategory, Integer>(MobCategory.class);
        var limits = new EnumMap<MobCategory, Integer>(MobCategory.class);
        for (var category : MobCategory.values()) {
            counts.put(category, state.getMobCategoryCounts().getInt(category));
            limits.put(category, NaturalSpawner.globalLimitForCategory(level, category, chunks));
        }
        return new Snapshot(chunks, counts, limits, true);
    }
}
