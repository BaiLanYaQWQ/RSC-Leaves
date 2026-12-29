package org.leavesmc.leaves.carpet;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Private NBT beside the native inventory, never a client-provided item component. */
public final class CarpetOrgInventoryData {
    static final String CURSOR = "CarpetOrgEscrowCursor";
    private static final Map<ServerPlayer, List<ItemStack>> PENDING = new WeakHashMap<>();

    private CarpetOrgInventoryData() {}

    private static boolean transactional(ServerPlayer player) {
        return player.containerMenu instanceof CarpetOrgMailDraft || player.containerMenu instanceof CarpetFakeOfflineInventory;
    }

    public static void load(ServerPlayer player, ValueInput input) {
        var items = new ArrayList<>(input.read(CURSOR, ItemStack.OPTIONAL_CODEC.listOf()).orElseGet(List::of));
        items.removeIf(ItemStack::isEmpty);
        if (items.isEmpty()) PENDING.remove(player);
        else PENDING.put(player, items);
    }

    public static void save(ServerPlayer player, ValueOutput output) {
        List<ItemStack> held = PENDING.getOrDefault(player, List.of());
        if (transactional(player) && !player.containerMenu.getCarried().isEmpty()) {
            held = new ArrayList<>(held);
            held.add(player.containerMenu.getCarried());
        }
        if (!held.isEmpty()) output.store(CURSOR, ItemStack.OPTIONAL_CODEC.listOf(), held);
    }

    /** A full inventory defers delivery. Never drop an unseen item during the login sequence. */
    static boolean recover(ServerPlayer player) {
        var held = PENDING.get(player);
        if (held == null) return true;
        if (transactional(player) || !player.isAlive() || player.isRemoved()) return false;
        var inventory = player.getInventory();
        int count = held.size();
        while (!held.isEmpty()) {
            int slot = inventory.getFreeSlot();
            if (slot < 0) break;
            inventory.setItem(slot, held.removeFirst());
        }
        if (held.isEmpty()) PENDING.remove(player);
        else if (player.tickCount == 2) player.sendSystemMessage(Component.literal("Free an inventory slot to recover held items"));
        if (count != held.size()) {
            inventory.setChanged();
            player.getBukkitEntity().saveData();
        }
        return held.isEmpty();
    }
}
