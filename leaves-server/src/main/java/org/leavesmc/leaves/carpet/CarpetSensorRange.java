package org.leavesmc.leaves.carpet;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.level.block.entity.SculkSensorBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gameevent.GameEventListenerRegistry;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Extra listeners outside the event's native section box. Owned by one world on its tick thread. */
public final class CarpetSensorRange {
    // Group 16x16 columns so even a 1024-block pulse visits at most 81 buckets.
    private static final int REGION_SHIFT = 8;
    private @Nullable Long2ObjectOpenHashMap<Set<SculkSensorBlockEntity>> regions;

    private static long region(BlockPos pos) {
        return ChunkPos.pack(pos.getX() >> REGION_SHIFT, pos.getZ() >> REGION_SHIFT);
    }

    public void register(SculkSensorBlockEntity sensor) {
        if (sensor.getType() != BlockEntityTypes.SCULK_SENSOR) return;
        if (regions == null) regions = new Long2ObjectOpenHashMap<>();
        regions.computeIfAbsent(region(sensor.getBlockPos()), ignored -> new HashSet<>()).add(sensor);
    }

    public void remove(SculkSensorBlockEntity sensor) {
        if (regions == null) return;
        long key = region(sensor.getBlockPos());
        var bucket = regions.get(key);
        if (bucket != null && bucket.remove(sensor) && bucket.isEmpty()) {
            regions.remove(key);
            if (regions.isEmpty()) regions = null;
        }
    }

    public boolean visitExtra(ServerLevel level, BlockPos origin, int radius, int range,
                              GameEventListenerRegistry.ListenerVisitor visitor) {
        if (range <= 8 || regions == null) return false;
        int minX = (origin.getX() - radius) >> 4, maxX = (origin.getX() + radius) >> 4;
        int minY = (origin.getY() - radius) >> 4, maxY = (origin.getY() + radius) >> 4;
        int minZ = (origin.getZ() - radius) >> 4, maxZ = (origin.getZ() + radius) >> 4;
        // Callbacks may place, replace or remove other receivers. Only snapshot matching candidates.
        ArrayList<SculkSensorBlockEntity> extra = null;
        for (int x = (origin.getX() - range) >> REGION_SHIFT; x <= (origin.getX() + range) >> REGION_SHIFT; x++) {
            for (int z = (origin.getZ() - range) >> REGION_SHIFT; z <= (origin.getZ() + range) >> REGION_SHIFT; z++) {
                var bucket = regions.get(ChunkPos.pack(x, z));
                if (bucket == null) continue;
                for (var sensor : bucket) {
                    BlockPos pos = sensor.getBlockPos();
                    int sx = pos.getX() >> 4, sy = pos.getY() >> 4, sz = pos.getZ() >> 4;
                    if (sx >= minX && sx <= maxX && sy >= minY && sy <= maxY && sz >= minZ && sz <= maxZ) continue;
                    if (pos.distSqr(origin) > range * range) continue;
                    if (extra == null) extra = new ArrayList<>();
                    extra.add(sensor);
                }
            }
        }
        if (extra == null) return false;
        boolean visited = false;
        for (var sensor : extra) {
            BlockPos pos = sensor.getBlockPos();
            if (sensor.isRemoved() || sensor.getLevel() != level) continue;
            if (!(level.getChunkIfLoadedImmediately(pos.getX() >> 4, pos.getZ() >> 4) instanceof LevelChunk chunk)
                || chunk.getBlockEntities().get(pos) != sensor) continue;
            visitor.visit(sensor.getListener(), Vec3.atCenterOf(pos));
            visited = true;
        }
        return visited;
    }
}
