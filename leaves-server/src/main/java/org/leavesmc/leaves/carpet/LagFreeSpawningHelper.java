package org.leavesmc.leaves.carpet;

import ca.spottedleaf.moonrise.patches.collisions.CollisionUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/** Main-thread natural spawning only. No world, mob or thread-local state survives a spawn pass. */
public final class LagFreeSpawningHelper {
    private LagFreeSpawningHelper() {}

    public static boolean enabled(ServerLevel level) {
        return GeneralCompatConfig.lagFreeSpawning && Thread.currentThread() == level.getServer().getRunningThread();
    }

    /** Apply Carpet's outer limit after Paper's pre-event. Leave mixed-category tables and shorter ranges to vanilla. */
    public static boolean tooFar(MobCategory category, EntityType<?> type, double distanceSq) {
        return category != MobCategory.CREATURE && type.getCategory() == category
            && distanceSq > NaturalSpawner.SPAWN_DISTANCE_BLOCK * NaturalSpawner.SPAWN_DISTANCE_BLOCK;
    }

    /** Only called for a rejected position, never for a finalized mob. Check again on checkout after plugin callbacks. */
    public static boolean canRetry(ServerLevel level, EntityType<?> type, Mob mob) {
        return enabled(level) && mob.level() == level && mob.getType() == type && type.canSpawn(level)
            && mob.isAlive() && !mob.valid && !mob.inWorld && mob.spawnReason == null && mob.getBukkitEntityRaw() == null
            && !mob.isPassenger() && !mob.isVehicle();
    }

    public static boolean hasNoCollision(ServerLevel level, AABB box) {
        if (!enabled(level) || !level.getWorldBorder().isWithinBounds(box) || !emptyColumn(level, box)) {
            return level.noCollision(box);
        }
        // Same hard-entity query as Level.noCollision(null, box); clear blocks alone do not exclude boats.
        return !CollisionUtil.getEntityHardCollisions(level, null, box, null, CollisionUtil.COLLISION_FLAG_CHECK_ONLY, null);
    }

    private static boolean emptyColumn(ServerLevel level, AABB box) {
        // Keep Moonrise's entire one-block search margin inside a single loaded section. If it contains
        // oversized/dynamic shapes (fences, walls, moving pistons, ...), only the normal scan is safe.
        int x = Mth.floor(box.minX - CollisionUtil.COLLISION_EPSILON);
        int z = Mth.floor(box.minZ - CollisionUtil.COLLISION_EPSILON);
        int bottom = Mth.floor(box.minY - CollisionUtil.COLLISION_EPSILON) - 1;
        int top = Mth.floor(box.maxY + CollisionUtil.COLLISION_EPSILON) + 1;
        if (x != Mth.floor(box.maxX + CollisionUtil.COLLISION_EPSILON) || z != Mth.floor(box.maxZ + CollisionUtil.COLLISION_EPSILON)
            || (x & 15) == 0 || (x & 15) == 15 || (z & 15) == 0 || (z & 15) == 15
            || (bottom >> 4) != (top >> 4) || level.isOutsideBuildHeight(bottom) || level.isOutsideBuildHeight(top)) {
            return false;
        }
        LevelChunk chunk = level.getChunkIfLoaded(x >> 4, z >> 4);
        if (chunk == null) return false;
        LevelChunkSection section = chunk.getSection(level.getSectionIndex(bottom));
        if (section.moonrise$hasSpecialCollidingBlocks()) return false;
        for (int y = Mth.floor(box.minY), end = Mth.ceil(box.maxY); y < end; y++) {
            if (!section.getBlockState(x & 15, y & 15, z & 15).moonrise$emptyContextCollisionShape()) return false;
        }
        return true;
    }
}
