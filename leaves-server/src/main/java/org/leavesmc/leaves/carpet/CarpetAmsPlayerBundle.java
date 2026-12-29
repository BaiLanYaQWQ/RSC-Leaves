// SPDX-License-Identifier: LGPL-3.0-or-later
// Container behavior adapted from Carpet AMS Addition revision 750310179368b2569dd6121a2769b2fb1bbc7343.
package org.leavesmc.leaves.carpet;

import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BundleItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ShulkerBoxBlock;

import java.util.List;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.ContainerInput;

/**
 * A server container stored in the bundle's standard CONTAINER component.
 */
public final class CarpetAmsPlayerBundle extends SimpleContainer {
    private final ItemStack bundle;
    private final Player owner;

    private ItemContainerContents loaded;
    private List<ItemStack> overflow = List.of();

    private CarpetAmsPlayerBundle(ItemStack bundle, Player owner) {
        super(size(bundle), owner.getBukkitEntity());
        this.bundle = bundle;
        this.owner = owner;
        refresh();
    }

    private static int size(ItemStack bundle) {
        return "9x6".equals(GeneralCompatConfig.largeBundle)
            || bundle.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).size() > 27 ? 54 : 27;
    }

    private void refresh() {
        var current = bundle.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
        if (current == loaded) return;
        loaded = current;
        var stored = current.itemCopies().toList();
        int capacity = getContainerSize();
        overflow = stored.size() > capacity ? stored.subList(capacity, stored.size()) : List.of();
        for (int i = 0; i < capacity; i++) getContents().set(i, i < stored.size() ? stored.get(i) : ItemStack.EMPTY);
    }

    public static net.minecraft.world.MenuProvider menuProvider(ItemStack stack) {
        return new net.minecraft.world.SimpleMenuProvider((id, inventory, owner) ->
            new Menu(id, inventory, new CarpetAmsPlayerBundle(stack, owner)), stack.getHoverName());
    }

    private static final class Menu extends ChestMenu {
        private final CarpetAmsPlayerBundle contents;

        Menu(int id, net.minecraft.world.entity.player.Inventory inventory, CarpetAmsPlayerBundle contents) {
            super(contents.getContainerSize() == 54 ? MenuType.GENERIC_9x6 : MenuType.GENERIC_9x3, id, inventory, contents,
                contents.getContainerSize() / 9);
            this.contents = contents;
        }

        @Override
        public void clicked(int slot, int button, ContainerInput input, Player player) {
            if (!contents.stillValid(player)) return;
            if (input == ContainerInput.SWAP && (button >= 0 && button < 9 || button == 40)
                    && player.getInventory().getItem(button) == contents.bundle) return;
            if (slot >= 0 && slot < slots.size() && getSlot(slot).getItem() == contents.bundle) return;
            contents.refresh();
            super.clicked(slot, button, input, player);
        }

        @Override
        public ItemStack quickMoveStack(Player player, int slot) {
            if (!contents.stillValid(player) || slot < 0 || slot >= slots.size()) return ItemStack.EMPTY;
            if (slot >= contents.getContainerSize() && !canInsert(getSlot(slot).getItem())) return ItemStack.EMPTY;
            contents.refresh();
            return super.quickMoveStack(player, slot);
        }

        @Override
        public boolean canDragTo(Slot slot) {
            return slot.getItem() != contents.bundle && super.canDragTo(slot);
        }

        @Override
        public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
            return slot.getItem() != contents.bundle && super.canTakeItemForPickAll(stack, slot);
        }

        @Override
        public void broadcastChanges() {
            contents.refresh();
            super.broadcastChanges();
        }
    }

    @Override
    public void setItem(final int slot, final ItemStack stack) {
        this.getContents().set(slot, stack.copy());
        this.setChanged();
    }

    @Override
    public ItemStack removeItem(final int slot, final int amount) {
        ItemStack removed = net.minecraft.world.ContainerHelper.removeItem(this.getContents(), slot, amount);
        this.setChanged();
        return removed;
    }

    public static boolean canInsert(final ItemStack stack) {
        return !stack.isEmpty() && !(stack.getItem() instanceof BundleItem)
                && !(Block.byItem(stack.getItem()) instanceof ShulkerBoxBlock);
    }

    @Override
    public boolean canPlaceItem(final int slot, final ItemStack stack) {
        return canInsert(stack);
    }

    @Override
    public void setChanged() {
        var items = new java.util.ArrayList<>(getContents());
        items.addAll(overflow);
        this.bundle.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
        this.loaded = this.bundle.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
        this.owner.getInventory().setChanged();
        super.setChanged();
    }

    @Override
    public ItemStack removeItemNoUpdate(final int slot) {
        final ItemStack removed = super.removeItemNoUpdate(slot);
        this.setChanged();
        return removed;
    }

    @Override
    public boolean stillValid(final Player player) {
        if (player != this.owner || this.bundle.getCount() != 1 || !(this.bundle.getItem() instanceof BundleItem) || "false".equals(GeneralCompatConfig.largeBundle)) {
            return false;
        }
        // Close before another packet can mutate a dropped or transferred bundle.
        for (int slot = 0; slot < player.getInventory().getContainerSize(); ++slot) {
            if (player.getInventory().getItem(slot) == this.bundle) {
                return true;
            }
        }
        return false;
    }
}
