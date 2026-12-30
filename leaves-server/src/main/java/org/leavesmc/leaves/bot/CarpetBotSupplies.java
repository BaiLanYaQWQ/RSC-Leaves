package org.leavesmc.leaves.bot;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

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

    static boolean replenish() {
        return GeneralCompatConfig.fakePlayerAutoRestock || FakePlayerCompatConfig.fakePlayerAutoReplenishment
            || FakePlayerCompatConfig.fakePlayerAutoReplenishmentFormShulkerBox;
    }

    private static boolean useBoxes() {
        return GeneralCompatConfig.fakePlayerShulkerBoxItemHandling || FakePlayerCompatConfig.fakePlayerAutoReplenishmentFormShulkerBox;
    }

    static boolean changeTools() {
        return GeneralCompatConfig.fakePlayerAutoRestock || FakePlayerCompatConfig.fakePlayerAutoReplaceTool;
    }

    private static boolean fragile(ItemStack stack) {
        return BotUtil.isDamage(stack, 10) && (FakePlayerCompatConfig.fakePlayerAutoReplaceTool
            || EnchantmentHelper.has(stack, EnchantmentEffectComponents.REPAIR_WITH_XP));
    }

    static void updateHand(ServerBot bot, InteractionHand hand, ItemStack held) {
        boolean replace = changeTools() && fragile(held);
        if (!replace && (!replenish() || held.getCount() >= held.getMaxStackSize()
            || held.getCount() > Math.max(1, held.getMaxStackSize() / 2))) return;
        if (transfer(bot, hand, held, replace, replace)) return;
        if (replace && FakePlayerCompatConfig.fakePlayerAutoReplaceTool) {
            int free = bot.getInventory().getFreeSlot();
            if (free >= 0) {
                bot.getInventory().setItem(free, held);
                bot.setItemInHand(hand, ItemStack.EMPTY);
                bot.getInventory().setChanged();
            }
        }
    }

    static void afterUse(ServerBot bot, InteractionHand hand, ItemStack before, boolean broken) {
        if (bot.isRemoved() || before.isEmpty() || !(broken ? changeTools() : replenish())) return;
        ItemStack held = bot.getItemInHand(hand);
        if (held.isEmpty()) {
            transfer(bot, hand, before, true, broken);
        } else if (!broken && ItemStack.isSameItemSameComponents(before, held)) {
            updateHand(bot, hand, held);
        }
    }

    private static boolean transfer(ServerBot bot, InteractionHand hand, ItemStack wanted, boolean swap, boolean tool) {
        ItemStack held = bot.getItemInHand(hand);
        var inventory = bot.getInventory();
        int handSlot = hand == InteractionHand.MAIN_HAND ? inventory.getSelectedSlot() : 40;
        int capacity = swap ? wanted.getMaxStackSize() : held.getMaxStackSize() - held.getCount();

        // Prefer loose items, including the opposite hand. Never take from armour slots.
        for (int i = 0; i <= 36; i++) {
            int slot = i == 36 ? 40 : i;
            ItemStack source = inventory.getItem(slot);
            if (source == held || !matches(source, wanted, tool)) continue;
            if (swap) {
                inventory.setItem(slot, held);
                bot.setItemInHand(hand, source);
            } else {
                held.grow(source.split(capacity).getCount());
            }
            inventory.setChanged();
            return true;
        }
        if (!useBoxes()) return false;
        for (int i = 0; i <= 36; i++) {
            ItemStack box = inventory.getItem(i == 36 ? 40 : i);
            if (box == held || !shulker(box)) continue;
            var contents = box.get(DataComponents.CONTAINER);
            if (contents == null || contents.size() == 0) continue;
            // Never edit all boxes in a stacked slot or fill the hand we are about to restore.
            int free = box.getCount() > 1 ? freeSlot(inventory, handSlot) : -1;
            if (box.getCount() > 1 && free < 0) continue;
            if (swap && !held.isEmpty() && !held.getItem().canFitInsideContainerItems()) continue;
            var items = new ArrayList<>(contents.itemCopies().toList());
            for (int index = 0; index < items.size(); index++) {
                ItemStack source = items.get(index);
                if (!matches(source, wanted, tool) || swap && !held.isEmpty() && source.getCount() > capacity) continue;
                ItemStack taken = source.split(capacity);
                if (swap && !held.isEmpty()) items.set(index, held.copy());
                ItemStack edited = free < 0 ? box : box.split(1);
                edited.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
                if (free >= 0) inventory.setItem(free, edited);
                if (swap) bot.setItemInHand(hand, taken);
                else held.grow(taken.getCount());
                inventory.setChanged();
                return true;
            }
        }
        return false;
    }

    private static int freeSlot(Inventory inventory, int excluded) {
        for (int i = 0; i < 36; i++) {
            if (i != excluded && inventory.getItem(i).isEmpty()) return i;
        }
        return -1;
    }

    private static boolean shulker(ItemStack item) {
        return item.getItem() instanceof BlockItem block && block.getBlock() instanceof ShulkerBoxBlock;
    }

    private static boolean matches(ItemStack source, ItemStack wanted, boolean tool) {
        if (source.isEmpty()) return false;
        return tool ? source.is(wanted.getItem()) && !fragile(source)
            : ItemStack.isSameItemSameComponents(source, wanted);
    }
}
