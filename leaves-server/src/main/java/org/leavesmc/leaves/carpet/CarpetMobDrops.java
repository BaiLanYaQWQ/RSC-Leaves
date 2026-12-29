// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine's Carpet AMS death hooks for the synchronous Paper event pipeline.
package org.leavesmc.leaves.carpet;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/** Adds to Paper's captured drops, after the loot table and before equipment or plugin changes. */
public final class CarpetMobDrops {
    private CarpetMobDrops() {
    }

    public static ItemStack playerHead(Player player) {
        ItemStack head = new ItemStack(Items.PLAYER_HEAD);
        head.set(DataComponents.PROFILE, ResolvableProfile.createResolved(player.getGameProfile()));
        return head;
    }

    public static void apply(LivingEntity mob, ServerLevel level) {
        if (mob.deathDropItems == null) return;
        if (mob instanceof IronGolem && GeneralCompatConfig.ironGolemNoDropFlower) {
            mob.deathDropItems.removeIf(drop -> drop.item() == Items.POPPY);
        } else if (mob instanceof WitherSkeleton && GeneralCompatConfig.easyWitherSkeletonSkullDrop) {
            // A successful normal loot roll or a charged creeper has already guaranteed the skull.
            if (mob.deathDropItems.stream().noneMatch(drop -> drop.item() == Items.WITHER_SKELETON_SKULL)) {
                mob.spawnAtLocation(level, Items.WITHER_SKELETON_SKULL);
            }
        } else if (mob instanceof Witch) {
            addDust(mob, level, Items.REDSTONE, GeneralCompatConfig.witchRedstoneDustDropController);
            addDust(mob, level, Items.GLOWSTONE_DUST, GeneralCompatConfig.witchGlowstoneDustDropController);
        } else if (mob instanceof ZombifiedPiglin && !mob.isBaby()) {
            double chance = GeneralCompatConfig.renewableNetheriteScrap;
            if (chance > 0.0 && mob.getRandom().nextDouble() < chance) {
                mob.spawnAtLocation(level, Items.NETHERITE_SCRAP);
            }
        }
    }

    private static void addDust(LivingEntity mob, ServerLevel level, Item item, int amount) {
        if (amount > 0) mob.spawnAtLocation(level, new ItemStack(item, Math.min(amount, item.getDefaultMaxStackSize())));
    }
}
