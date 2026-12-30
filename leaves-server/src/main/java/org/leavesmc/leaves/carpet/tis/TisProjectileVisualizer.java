// SPDX-License-Identifier: LGPL-3.0-or-later
// Adapted from Lophine be99dfe and Carpet TIS Addition 62c3cb6f for the Leaves tick thread.
package org.leavesmc.leaves.carpet.tis;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.leavesmc.leaves.carpet.CarpetTrajectoryLogger;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.protocol.CarpetLoggerProtocol;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** Non-persistent, stationary snowballs. Replacing a trajectory retires every old marker. */
public final class TisProjectileVisualizer {
    public static final String TAG = "##TISCM_VISPROJ_LOGGER##";
    private static final Set<Snowball> MARKERS = Collections.newSetFromMap(new IdentityHashMap<>());
    private static long generation;

    private TisProjectileVisualizer() {}

    public static boolean isVisualizer(Entity entity) {
        return entity instanceof Snowball && entity.entityTags().contains(TAG);
    }

    public static boolean tick(Snowball marker) {
        if (!isVisualizer(marker)) return false;
        marker.persist = false;
        if (!MARKERS.contains(marker) || !GeneralCompatConfig.visualizeProjectileLoggerEnabled
                || !CarpetLoggerProtocol.hasSubscribers("projectiles", "visualize"::equals)) {
            MARKERS.remove(marker);
            marker.discard(EntityRemoveEvent.Cause.DISCARD);
        } else if (marker.getDeltaMovement().lengthSqr() > 0.0) {
            marker.needsSync = true;
            marker.setDeltaMovement(Vec3.ZERO);
        }
        return true;
    }

    public static void removed(Entity entity) {
        if (entity instanceof Snowball marker) MARKERS.remove(marker);
    }

    public static void clear() {
        ++generation;
        if (MARKERS.isEmpty()) return;
        for (Snowball marker : List.copyOf(MARKERS)) {
            if (MARKERS.remove(marker) && !marker.isRemoved()) marker.discard(EntityRemoveEvent.Cause.DISCARD);
        }
    }

    public static void reset() {
        clear();
    }

    public static void visualize(ServerLevel level, List<Vec3> positions, Vec3 hit) {
        long version = generation;
        // A projectile often dies during the entity tick. Spawn its markers after the
        // current operation, avoiding nested section changes and any chunk loads.
        level.getServer().scheduleOnMain(() -> {
            if (level.getServer().getLevel(level.dimension()) != level || !GeneralCompatConfig.visualizeProjectileLoggerEnabled) return;
            for (int index = 0; index < positions.size() && version == generation; ++index) {
                spawn(level, positions.get(index), Integer.toString(index), version);
            }
            if (hit != null && version == generation) spawn(level, hit, "Hit", version);
        });
    }

    private static void spawn(ServerLevel level, Vec3 point, String name, long version) {
        if (level.getChunkIfLoaded(BlockPos.containing(point)) == null) return;
        var marker = new Snowball(level, point.x, point.y, point.z, new ItemStack(Items.SNOWBALL));
        marker.persist = false;
        marker.setNoGravity(true);
        marker.setCustomName(Component.literal(name));
        marker.setCustomNameVisible(true);
        marker.addTag(TAG);
        if (level.addFreshEntity(marker) && !marker.isRemoved()) {
            if (version == generation) MARKERS.add(marker);
            else marker.discard(EntityRemoveEvent.Cause.DISCARD);
        }
    }

    public record Hit(Vec3 position, String kind, String target) {
        public static Hit capture(HitResult result) {
            if (result instanceof BlockHitResult block)
                return new Hit(result.getLocation(), "block", block.getBlockPos().toShortString());
            if (result instanceof EntityHitResult entity)
                return new Hit(result.getLocation(), "entity", BuiltInRegistries.ENTITY_TYPE.getKey(entity.getEntity().getType()).toString());
            return new Hit(result.getLocation(), "?", "");
        }

        public String text() {
            return "Hit: " + kind + " " + target + "\n" + CarpetTrajectoryLogger.coordinates(position, true);
        }
    }
}
