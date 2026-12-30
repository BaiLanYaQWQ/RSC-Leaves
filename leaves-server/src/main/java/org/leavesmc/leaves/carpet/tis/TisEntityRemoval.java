/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Derived from Carpet TIS Addition, Fallen_Breath and contributors.
 * Upstream revision: 62c3cb6fff26cd9c4e12aa616b403c184a4a6ca0.
 */
package org.leavesmc.leaves.carpet.tis;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.player.Player;

public final class TisEntityRemoval {
    private TisEntityRemoval() {
    }

    public static boolean canRemove(final Entity entity) {
        return !(entity instanceof Player) && EntitySelector.NO_SPECTATORS.test(entity);
    }

    public static boolean remove(final Entity entity) {
        if (!canRemove(entity)) {
            return false;
        }
        if (entity.isRemoved()) {
            return false;
        }
        if (entity instanceof EnderDragon dragon) {
            for (Entity part : dragon.getSubEntities()) {
                part.carpetDiscardCleanly();
            }
        }
        entity.carpetDiscardCleanly();
        return true;
    }

    public static void removeHit(final ServerPlayer player, final Entity victim) {
        boolean sweep = player.getItemInHand(InteractionHand.MAIN_HAND).is(ItemTags.SWORDS)
            && player.onGround() && !player.isSprinting();
        if (sweep) {
            for (Entity nearby : player.level().getEntitiesOfClass(Entity.class, victim.getBoundingBox().inflate(1.0, 0.25, 1.0))) {
                if (nearby != player && nearby != victim && canRemove(nearby) && player.distanceToSqr(nearby) < 9.0) {
                    remove(nearby);
                }
            }
        }
        remove(victim);
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
            sweep ? SoundEvents.PLAYER_ATTACK_SWEEP : SoundEvents.PLAYER_ATTACK_STRONG, player.getSoundSource(), 0.7F, 0.9F);
    }
}
