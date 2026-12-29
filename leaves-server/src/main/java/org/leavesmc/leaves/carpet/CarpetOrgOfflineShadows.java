package org.leavesmc.leaves.carpet;

import com.mojang.serialization.DynamicOps;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Container;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.util.ArrayList;

/** Resolve only explicit server-side identities. Preserve unrelated native tags. */
final class CarpetOrgOfflineShadows {
    private static final String CUSTODY = "_lophine_offline_inventory_custody";

    private CarpetOrgOfflineShadows() {}

    static void describe(CompoundTag next, Container contents, boolean ender, DynamicOps<Tag> ops) throws IOException {
        var tags = new ListTag();
        int count = ender ? contents.getContainerSize() : 41;
        for (int index = 0; index < count; index++) {
            int slot = !ender && index >= 36 && index < 40 ? 75 - index : index;
            CarpetOrgItemShadows.describe(tags, ender ? 1 : 0, slot, contents.getItem(index), ops, true);
        }
        if (tags.isEmpty()) return;
        next.put(CarpetOrgItemShadows.NATIVE, tags);
        next.putBoolean(CUSTODY, true);
    }

    static CompoundTag effective(MinecraftServer server, CompoundTag nativeData) throws IOException {
        if (!nativeData.contains(CarpetOrgItemShadows.NATIVE) && !nativeData.contains(CUSTODY)) return nativeData;
        if (nativeData.contains(CarpetOrgItemShadows.NATIVE) && !(nativeData.get(CarpetOrgItemShadows.NATIVE) instanceof ListTag))
            throw new IOException("Malformed offline shadow list");
        for (String key : java.util.List.of("Inventory", "EnderItems", CarpetOrgInventoryData.CURSOR)) {
            if (nativeData.contains(key) && !(nativeData.get(key) instanceof ListTag)) throw new IOException("Malformed " + key);
        }
        if (nativeData.contains("equipment") && !(nativeData.get("equipment") instanceof CompoundTag))
            throw new IOException("Malformed equipment");
        var next = nativeData.copy();
        var ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var resolved = CarpetOrgItemShadows.resolve(server, nativeData.getListOrEmpty(CarpetOrgItemShadows.NATIVE), false);
        for (var entry : resolved.entrySet()) {
            var position = entry.getKey();
            var item = entry.getValue();
            int index = position.slot();
            if (position.kind() == 2) {
                var held = new ArrayList<>(ItemStack.OPTIONAL_CODEC.listOf().parse(ops, next.get(CarpetOrgInventoryData.CURSOR)).getOrThrow());
                if (index >= held.size()) throw new IOException("Offline cursor slot outside saved positions");
                held.set(index, item);
                next.put(CarpetOrgInventoryData.CURSOR, ItemStack.OPTIONAL_CODEC.listOf().encodeStart(ops, held).getOrThrow());
            } else if (position.kind() == 0 && index >= Inventory.INVENTORY_SIZE) {
                String key = Inventory.EQUIPMENT_SLOT_MAPPING.get(index).getSerializedName();
                var gear = next.getCompoundOrEmpty("equipment");
                if (item.isEmpty()) gear.remove(key);
                else gear.put(key, ItemStack.CODEC.encodeStart(ops, item).getOrThrow());
                next.put("equipment", gear);
            } else {
                String key = position.kind() == 0 ? "Inventory" : "EnderItems";
                var list = next.getListOrEmpty(key);
                int previousSize = list.size();
                list.removeIf(tag -> ItemStackWithSlot.CODEC.parse(ops, tag).getOrThrow().slot() == index);
                if (previousSize - list.size() > 1) throw new IOException("Duplicate native slot " + index);
                if (!item.isEmpty()) list.add(ItemStackWithSlot.CODEC.encodeStart(ops, new ItemStackWithSlot(index, item)).getOrThrow());
                next.put(key, list);
            }
        }
        next.remove(CarpetOrgItemShadows.NATIVE);
        next.remove(CUSTODY);
        return next;
    }
}
