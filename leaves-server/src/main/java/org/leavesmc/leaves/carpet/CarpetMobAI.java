// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 for Leaves.
package org.leavesmc.leaves.carpet;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Map;
import java.util.WeakHashMap;

/** Transient client overlays avoid changing saved names, persistence, or name-tag behavior. */
public final class CarpetMobAI {
    public enum TrackingType { IRON_GOLEM_SPAWNING, BREEDING }

    private static final EnumSet<TrackingType> TRACKERS = EnumSet.noneOf(TrackingType.class);
    private static final Map<Villager, Component> OVERLAYS = new WeakHashMap<>();

    private CarpetMobAI() {}

    public static boolean isTracking(TrackingType type) {
        return TRACKERS.contains(type);
    }

    static void startTracking(TrackingType type) {
        TRACKERS.add(type);
    }

    public static void resetTrackers() {
        TRACKERS.clear();
        for (var villager : new ArrayList<>(OVERLAYS.keySet())) {
            if (villager != null && !villager.isRemoved() && villager.level() instanceof ServerLevel level) {
                level.getChunkSource().sendToTrackingPlayers(villager, villager.carpetNamePacket(null));
            }
        }
        OVERLAYS.clear();
    }

    public static void tick(Villager villager) {
        if (TRACKERS.isEmpty() || !(villager.level() instanceof ServerLevel level)) return;
        var brain = villager.getBrain();
        Component label;
        if (isTracking(TrackingType.IRON_GOLEM_SPAWNING)) {
            long remaining = brain.getMemory(MemoryModuleType.GOLEM_DETECTED_RECENTLY).isPresent()
                ? brain.getTimeUntilExpiry(MemoryModuleType.GOLEM_DETECTED_RECENTLY) : 0;
            boolean slept = brain.getMemory(MemoryModuleType.LAST_SLEPT).map(t -> level.getGameTime() - t < 24000L).orElse(false);
            label = Component.empty().append(icon("☽ ", slept, ChatFormatting.YELLOW))
                .append(icon("☣ ", brain.isActive(Activity.PANIC), ChatFormatting.GREEN))
                .append(Component.literal(Long.toString(remaining)).withStyle(remaining > 0 ? ChatFormatting.RED : ChatFormatting.GREEN));
        } else {
            int age = villager.getAge();
            if (villager.tickCount % 20 != 0 && Math.abs(age) >= 100 && OVERLAYS.containsKey(villager)) return;
            int meals = villager.countFoodPointsInInventory() / 12;
            label = Component.empty().append(icon("☖ ", brain.getMemory(MemoryModuleType.HOME).isPresent(), ChatFormatting.YELLOW))
                .append(icon("♨" + meals + " ", meals > 0, ChatFormatting.YELLOW))
                .append(icon("♡" + (age == 0 ? "" : age), age == 0, ChatFormatting.YELLOW));
        }
        // Periodically repeat unchanged overlays for clients that just started tracking this villager.
        if (!label.equals(OVERLAYS.put(villager, label)) || villager.tickCount % 20 == 0) {
            level.getChunkSource().sendToTrackingPlayers(villager, villager.carpetNamePacket(label));
        }
    }

    private static Component icon(String text, boolean active, ChatFormatting color) {
        return Component.literal(text).withStyle(active ? color : ChatFormatting.WHITE, ChatFormatting.BOLD);
    }

    public static boolean interact(Villager villager, Player player, InteractionHand hand) {
        if (!isTracking(TrackingType.BREEDING) || !(player instanceof ServerPlayer source)
            || !(villager.level() instanceof ServerLevel level)) return false;
        var handItem = player.getItemInHand(hand);
        if (handItem.is(Items.EMERALD)) {
            var home = villager.getBrain().getMemory(MemoryModuleType.HOME).orElse(null);
            if (home == null || !home.dimension().equals(level.dimension())) {
                villager.setUnhappy();
                barrier(level, villager.getX(), villager.getEyeY() + 1, villager.getZ());
            } else {
                Vec3 bed = Vec3.atCenterOf(home.pos());
                var dust = new DustParticleOptions(0xff000000, 1);
                int steps = Math.clamp((int) Math.ceil(villager.position().distanceTo(bed) * 5), 1, 100);
                for (int step = 0; step < steps; step++) {
                    Vec3 point = villager.position().lerp(bed, (double) step / steps);
                    level.sendParticles(source, dust, true, false, point.x, point.y, point.z, 1, 0, 0, 0, 0);
                }
                level.sendParticles(source, ParticleTypes.HAPPY_VILLAGER, true, false, bed.x, bed.y, bed.z, 10, 0.2, 0.2, 0.2, 0);
            }
        } else if (handItem.is(Items.ROTTEN_FLESH)) {
            // Bound the work even for custom food components with extremely high nutrition.
            for (int i = 0; i < 2048 && villager.countFoodPointsInInventory() >= 12; ++i) villager.eatAndDigestFood();
        } else if (handItem.is(ItemTags.BEDS)) {
            showNearbyBeds(villager, level);
        }
        return true;
    }

    public static void golemCheck(Villager villager, ServerLevel level) {
        if (isTracking(TrackingType.IRON_GOLEM_SPAWNING)) barrier(level, villager.getX(), villager.getY() + 3, villager.getZ());
    }

    private static void barrier(ServerLevel level, double x, double y, double z) {
        level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK_MARKER, Blocks.BARRIER.defaultBlockState()),
            x, y, z, 1, 0.1, 0.1, 0.1, 0);
    }

    private static void showNearbyBeds(Villager villager, ServerLevel level) {
        var beds = level.getPoiManager().getInRange(type -> type.is(PoiTypes.HOME), villager.blockPosition(), 48, PoiManager.Occupancy.ANY);
        beds.forEach(poi -> {
            Vec3 bed = Vec3.atCenterOf(poi.getPos());
            if (!poi.hasSpace()) {
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER, bed.x, bed.y + 1.5, bed.z, 50, 0.1, 0.3, 0.1, 0);
            } else {
                var path = villager.getNavigation().createPath(poi.getPos(), poi.getPoiType().value().validRange());
                if (path != null && path.canReach()) {
                    level.sendParticles(ParticleTypes.END_ROD, bed.x, bed.y + 1, bed.z, 50, 0.1, 0.3, 0.1, 0);
                } else {
                    barrier(level, bed.x, bed.y + 1, bed.z);
                }
            }
        });
    }
}
