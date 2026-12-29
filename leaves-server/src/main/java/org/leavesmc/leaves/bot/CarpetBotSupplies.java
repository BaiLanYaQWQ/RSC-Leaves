package org.leavesmc.leaves.bot;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;

import java.util.ArrayList;

/** Inventory and rod automation for Carpet-origin bots only. */
final class CarpetBotSupplies {
    private int fishCooldown;

    void tickFishing(ServerBot bot) {
        if (!FakePlayerCompatConfig.fakePlayerAutoFish) {
            fishCooldown = 0;
            return;
        }
        if (fishCooldown > 0) {
            fishCooldown--;
            return;
        }
        if (!(bot.getMainHandItem().getItem() instanceof FishingRodItem) || bot.isUsingItem()) return;
        // An explicit right-click action takes priority over automatic casting.
        if (bot.getBotActions().stream().anyMatch(a -> !a.isCancelled() && a.getName().startsWith("use"))) return;
        FishingHook hook = bot.fishing;
        boolean caughtEntity = hook != null && hook.currentState == FishingHook.FishHookState.HOOKED_IN_ENTITY;
        if (hook != null && !caughtEntity && hook.nibble <= 0) return;
        bot.getMainHandItem().use(bot.level(), bot, InteractionHand.MAIN_HAND);
        fishCooldown = caughtEntity ? 20 : 4;
        bot.updateItemInHand(InteractionHand.MAIN_HAND);
    }

    static void updateHand(ServerBot bot, InteractionHand hand, ItemStack held) {
        boolean boxes = FakePlayerCompatConfig.fakePlayerAutoReplenishmentFormShulkerBox;
        boolean replace = FakePlayerCompatConfig.fakePlayerAutoReplaceTool && BotUtil.isDamage(held, 10);
        int capacity = held.getMaxStackSize() - held.getCount();
        if (!replace && (!(FakePlayerCompatConfig.fakePlayerAutoReplenishment || boxes)
                || capacity <= 0 || held.getCount() > held.getMaxStackSize() / 2)) return;

        var inventory = bot.getInventory();
        // Prefer loose items, including the opposite hand. Never take from armour slots.
        for (int i = 0; i <= 36; i++) {
            int slot = i == 36 ? 40 : i;
            ItemStack source = inventory.getItem(slot);
            if (source == held || !matches(source, held, replace)) continue;
            if (replace) {
                inventory.setItem(slot, held);
                bot.setItemInHand(hand, source);
            } else {
                held.grow(source.split(capacity).getCount());
            }
            inventory.setChanged();
            return;
        }
        if (boxes) {
            for (int i = 0; i <= 36; i++) {
                ItemStack box = inventory.getItem(i == 36 ? 40 : i);
                if (box == held || !(box.getItem() instanceof BlockItem block) || !(block.getBlock() instanceof ShulkerBoxBlock)) continue;
                var contents = box.get(DataComponents.CONTAINER);
                if (contents == null || contents.size() == 0) continue;
                // Never edit all boxes in a stacked slot, or drop an edited box when storage is full.
                int free = box.getCount() > 1 ? inventory.getFreeSlot() : -1;
                if (box.getCount() > 1 && free < 0) continue;
                var items = new ArrayList<>(contents.itemCopies().toList());
                for (int index = 0; index < items.size(); index++) {
                    ItemStack source = items.get(index);
                    if (!matches(source, held, replace)) continue;
                    if (replace && (source.getCount() != 1 || !held.getItem().canFitInsideContainerItems())) continue;
                    ItemStack taken = source.split(replace ? 1 : capacity);
                    if (replace) items.set(index, held.copy());
                    ItemStack edited = free < 0 ? box : box.split(1);
                    edited.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
                    if (free >= 0) inventory.setItem(free, edited);
                    if (replace) {
                        bot.setItemInHand(hand, taken);
                    } else {
                        held.grow(taken.getCount());
                    }
                    inventory.setChanged();
                    return;
                }
            }
        }
        if (replace) {
            int free = inventory.getFreeSlot();
            if (free >= 0) {
                inventory.setItem(free, held);
                bot.setItemInHand(hand, ItemStack.EMPTY);
                inventory.setChanged();
            }
        }
    }

    private static boolean matches(ItemStack source, ItemStack held, boolean replace) {
        if (source.isEmpty()) return false;
        return replace ? source.is(held.getItem()) && !BotUtil.isDamage(source, 10)
            : ItemStack.isSameItemSameComponents(source, held);
    }
}
