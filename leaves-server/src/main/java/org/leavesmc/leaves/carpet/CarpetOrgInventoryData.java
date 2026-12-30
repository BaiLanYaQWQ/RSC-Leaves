package org.leavesmc.leaves.carpet;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Private NBT beside the native inventory, never a client-provided item component. */
public final class CarpetOrgInventoryData {
    static final String CURSOR = "CarpetOrgEscrowCursor";
    private static final Map<ServerPlayer, List<ItemStack>> PENDING = new WeakHashMap<>();

    private static final Map<ServerPlayer, List<CompoundTag>> QUARANTINED = new WeakHashMap<>();

    private CarpetOrgInventoryData() {}

    private static boolean transactional(ServerPlayer player) {
        return player.containerMenu instanceof CarpetOrgMailDraft || player.containerMenu instanceof CarpetFakeOfflineInventory;
    }

    static void hold(ServerPlayer player, ItemStack remainder) {
        if (!remainder.isEmpty()) PENDING.computeIfAbsent(player, ignored -> new ArrayList<>()).add(remainder);
    }

    public static void load(ServerPlayer player, ValueInput input) {
        var items = new ArrayList<>(input.read(CURSOR, ItemStack.OPTIONAL_CODEC.listOf()).orElseGet(List::of));
        var descriptors = input.read(CarpetOrgItemShadows.NATIVE, CompoundTag.CODEC.listOf()).orElseGet(List::of);
        QUARANTINED.remove(player);
        if (!descriptors.isEmpty()) {
            var tags = new ListTag();
            tags.addAll(descriptors);
            try {
                var resolved = CarpetOrgItemShadows.resolve(player.level().getServer(), tags, false);
                for (var position : resolved.keySet()) {
                    int size = position.kind() == 2 ? items.size() : container(player, position.kind()).getContainerSize();
                    if (position.slot() >= size) throw new IOException("Native shadow slot out of range");
                }
                resolved.forEach((position, stack) -> {
                    if (position.kind() == 2) items.set(position.slot(), stack);
                    else container(player, position.kind()).setItem(position.slot(), stack);
                });
            } catch (IOException | RuntimeException failure) {
                quarantine(player, descriptors, items);
                com.mojang.logging.LogUtils.getLogger().error("Held unresolved private inventory slots for {} until receipts are repaired", player.getUUID(), failure);
            }
        }
        if (!QUARANTINED.containsKey(player)) items.removeIf(ItemStack::isEmpty);
        if (items.isEmpty()) PENDING.remove(player);
        else PENDING.put(player, items);
    }

    private static Container container(ServerPlayer player, int kind) {
        return kind == 0 ? player.getInventory() : player.getEnderChestInventory();
    }

    // Preserve the material and descriptors in private cursor positions instead of exposing a
    // stale native copy or saving over an unrelated item the player puts in a formerly held slot.
    private static void quarantine(ServerPlayer player, List<CompoundTag> descriptors, List<ItemStack> held) {
        var pending = new ArrayList<CompoundTag>();
        var moved = new HashMap<CarpetOrgItemShadows.Slot, Integer>();
        for (var original : descriptors) {
            var descriptor = original.copy();
            int kind = original.getIntOr("kind", -1), slot = original.getIntOr("slot", -1);
            if (kind == 0 || kind == 1) {
                var inventory = container(player, kind);
                if (slot >= 0 && slot < inventory.getContainerSize()) {
                    // Duplicated descriptors must continue to point to ONE held position. Giving
                    // each a fresh cursor slot would turn a malformed record into two valid items.
                    var position = new CarpetOrgItemShadows.Slot(kind, slot);
                    int index = moved.computeIfAbsent(position, ignored -> {
                        held.add(inventory.getItem(slot));
                        inventory.setItem(slot, ItemStack.EMPTY);
                        return held.size() - 1;
                    });
                    descriptor.putInt("kind", 2);
                    descriptor.putInt("slot", index);
                }
            }
            pending.add(descriptor);
        }
        QUARANTINED.put(player, pending);
    }

    public static void save(ServerPlayer player, ValueOutput output) {
        List<ItemStack> held = PENDING.getOrDefault(player, List.of());
        if (transactional(player) && !player.containerMenu.getCarried().isEmpty()) {
            held = new ArrayList<>(held);
            held.add(player.containerMenu.getCarried());
        }
        if (!held.isEmpty()) output.store(CURSOR, ItemStack.OPTIONAL_CODEC.listOf(), held);
        var quarantine = QUARANTINED.get(player);
        if (quarantine == null && CarpetOrgItemShadows.empty()) return;
        var descriptors = new ListTag();
        var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        try {
            for (int kind = 0; kind <= 1; kind++) {
                Container items = container(player, kind);
                for (int slot = 0; slot < items.getContainerSize(); slot++)
                    CarpetOrgItemShadows.describe(descriptors, kind, slot, items.getItem(slot), ops, false);
            }
            for (int i = 0; i < held.size(); i++)
                CarpetOrgItemShadows.describe(descriptors, 2, i, held.get(i), ops, false);
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot store private inventory receipts", failure);
        }
        if (quarantine != null) descriptors.addAll(quarantine);
        if (!descriptors.isEmpty()) output.store(CarpetOrgItemShadows.NATIVE, CompoundTag.CODEC.listOf(),
            descriptors.stream().map(tag -> (CompoundTag) tag).toList());
    }

    /** A full inventory defers delivery. Never drop an unseen item during the login sequence. */
    static boolean recover(ServerPlayer player) {
        if (QUARANTINED.containsKey(player)) return false;
        if (CarpetOrgMenuDrops.pending(player)) {
            if (transactional(player) || !player.isAlive() || player.isRemoved()) return false;
            try {
                CarpetOrgMenuDrops.deliver(player, true);
            } catch (IOException | RuntimeException failure) {
                if (player.tickCount == 2 || player.tickCount % 1200 == 0)
                    com.mojang.logging.LogUtils.getLogger().error("Cannot replay pending menu drops for {}", player.getUUID(), failure);
                return false;
            }
        }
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
