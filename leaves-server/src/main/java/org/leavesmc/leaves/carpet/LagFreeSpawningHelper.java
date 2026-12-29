package org.leavesmc.leaves.carpet;

import ca.spottedleaf.moonrise.patches.collisions.CollisionUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/** Natural spawning and chunk generation. No world, mob or thread-local state survives a spawn pass. */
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
        if (!enabled(level) || !level.getWorldBorder().isWithinBounds(box) || !emptySpawnBox(level, box)) {
            return level.noCollision(box);
        }
        // Same hard-entity query as Level.noCollision(null, box); clear blocks alone do not exclude boats.
        return !CollisionUtil.getEntityHardCollisions(level, null, box, null, CollisionUtil.COLLISION_FLAG_CHECK_ONLY, null);
    }

    public static boolean hasNoGenerationCollision(ServerLevelAccessor level, AABB box) {
        // WorldGenRegion has no live entity collisions. A null source also skips the border check.
        if (GeneralCompatConfig.lagFreeSpawning && level instanceof WorldGenRegion && emptySpawnBox(level, box)) return true;
        return level.noCollision(box);
    }

    private static boolean emptySpawnBox(ServerLevelAccessor level, AABB box) {
        // Keep Moonrise's entire one-block search margin inside a single loaded section. If it contains
        // oversized/dynamic shapes (fences, walls, moving pistons, ...), only the normal scan is safe.
        int x = Mth.floor(box.minX - CollisionUtil.COLLISION_EPSILON);
        int z = Mth.floor(box.minZ - CollisionUtil.COLLISION_EPSILON);
        int maxX = Mth.floor(box.maxX + CollisionUtil.COLLISION_EPSILON);
        int maxZ = Mth.floor(box.maxZ + CollisionUtil.COLLISION_EPSILON);
        int bottom = Mth.floor(box.minY - CollisionUtil.COLLISION_EPSILON) - 1;
        int top = Mth.floor(box.maxY + CollisionUtil.COLLISION_EPSILON) + 1;
        if (((x - 1) >> 4) != ((maxX + 1) >> 4) || ((z - 1) >> 4) != ((maxZ + 1) >> 4)
            || (bottom >> 4) != (top >> 4)) {
            return false;
        }
        ChunkAccess chunk;
        if (level instanceof ServerLevel world) {
            if (x != maxX || z != maxZ) return false;
            chunk = world.getChunkIfLoaded(x >> 4, z >> 4);
        } else if (level instanceof WorldGenRegion region) {
            // Generation runs on a worker. Use only its own cached centre, never the backing ServerLevel.
            var center = region.getCenter();
            if ((x >> 4) != center.x() || (z >> 4) != center.z()) return false;
            chunk = region.getChunk(center.x(), center.z(), ChunkStatus.EMPTY, false);
            // Read-only ImposterProtoChunks may return different storage from getSection and getBlockState.
            if (chunk == null || chunk.getClass() != ProtoChunk.class) return false;
        } else return false;
        if (chunk == null || chunk.isOutsideBuildHeight(bottom) || chunk.isOutsideBuildHeight(top)) return false;
        LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(bottom));
        if (section.moonrise$hasSpecialCollidingBlocks()) return false;
        // Chunk generation uses integer X/Z centres, so even a cow can intersect four columns.
        int endY = Mth.ceil(box.maxY);
        for (int dx = x; dx <= maxX; dx++) {
            for (int dz = z; dz <= maxZ; dz++) {
                for (int y = Mth.floor(box.minY); y < endY; y++) {
                    if (!section.getBlockState(dx & 15, y & 15, dz & 15).moonrise$emptyContextCollisionShape()) return false;
                }
            }
        }
        return true;
    }
}
