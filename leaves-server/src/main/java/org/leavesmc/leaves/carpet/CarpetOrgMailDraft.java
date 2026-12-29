// SPDX-License-Identifier: MIT
// Adapted from Carpet Org Addition c2142c213269f85fb1851263bf60f147849224a1; copyright (c) 2024 fcsailboat.
package org.leavesmc.leaves.carpet;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.List;

/** A 27-slot mail draft. Only a committed file, never a stale menu copy, can become a parcel. */
final class CarpetOrgMailDraft extends ChestMenu {
    private static final NamespacedKey CURSOR = new NamespacedKey("leaves", "carpet_mail_cursor");
    private final ServerPlayer actor;
    private final NameAndId recipient;
    private final CarpetOrgMailStore store;
    private final int parcel;
    private CompoundTag expected;
    private boolean closed;
    private boolean clicking;

    private CarpetOrgMailDraft(int id, ServerPlayer sender, NameAndId target, CarpetOrgMailStore store, int parcel, CompoundTag empty) {
        super(MenuType.GENERIC_9x3, id, sender.getInventory(), new SimpleContainer(27), 3);
        this.actor = sender;
        this.recipient = target;
        this.store = store;
        this.parcel = parcel;
        this.expected = empty;
    }

    static int open(ServerPlayer sender, NameAndId target) throws IOException {
        if (sender.containerMenu instanceof CarpetOrgMailDraft) sender.closeContainer();
        if (!recoverCursor(sender)) throw new IOException("Free an inventory slot for an earlier draft cursor");
        var store = new CarpetOrgMailStore(sender.level().getServer());
        var ops = sender.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var metadata = CarpetOrgMailStore.document(sender.getScoreboardName(), target.name(), target.id(), List.of(), ops);
        metadata.putString("sender_uuid", sender.getStringUUID());
        metadata.putString("_lophine_draft_owner", sender.getStringUUID());
        var empty = CarpetOrgMailStore.draft(metadata, Collections.nCopies(27, ItemStack.EMPTY), ops);
        int parcel = store.openDraft(empty);
        boolean opened = false;
        try {
            var provider = new SimpleMenuProvider((id, inventory, ignored) -> new CarpetOrgMailDraft(id, sender, target, store, parcel, empty),
                Component.literal("Mail → " + target.name()));
            opened = sender.openMenu(provider).isPresent() && sender.containerMenu instanceof CarpetOrgMailDraft menu && menu.parcel == parcel;
            return opened ? 1 : 0;
        } finally {
            if (!opened) store.publish(parcel);
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        return clicking && !closed && player == actor && actor.containerMenu == this && slot >= 0 && slot < slots.size()
            ? super.quickMoveStack(player, slot) : ItemStack.EMPTY;
    }

    @Override
    public void clicked(int slot, int button, ContainerInput click, Player viewer) {
        if (viewer != actor || actor.containerMenu != this || closed || clicking || !CarpetOrgMail.BUSY.add(actor.getUUID())) return;
        clicking = true;
        CarpetOrgMenuTransaction transaction = null;
        boolean committed = false;
        try {
            if (actor.isRemoved() || !actor.isAlive() || !CarpetCommandPermissions.canUse(actor.createCommandSourceStack(), GeneralCompatConfig.commandMail))
                throw new IOException("Mail is unavailable");
            if (!expected.equals(store.get(parcel))) throw new IOException("Parcel draft changed on disk");
            transaction = new CarpetOrgMenuTransaction(actor, this);
            transaction.preview(() -> super.clicked(slot, button, click, actor));
            if (closed || actor.containerMenu != this) throw new IOException("Menu closed during the click");
            if (!transaction.changed()) return;
            var ops = actor.registryAccess().createSerializationContext(NbtOps.INSTANCE);
            var slots = java.util.stream.IntStream.range(0, 27).mapToObj(getContainer()::getItem).toList();
            var after = CarpetOrgMailStore.draft(expected, slots, ops);
            var data = actor.getBukkitEntity().getPersistentDataContainer();
            byte[] before = data.get(CURSOR, PersistentDataType.BYTE_ARRAY);
            byte[] cursor = encodeCursor();
            store.transfer(actor, parcel, after, () -> setCursor(actor, cursor), () -> setCursor(actor, before));
            committed = true;
            expected = after;
            transaction.finish();
        } catch (IOException | RuntimeException failure) {
            if (transaction != null && !committed) transaction.rollback();
            if (committed) com.mojang.logging.LogUtils.getLogger().error("Cannot finish committed draft click #{}", parcel, failure);
            if (!closed && actor.containerMenu == this) {
                actor.sendSystemMessage(Component.literal("Mail: " + failure.getMessage()));
                broadcastFullState();
            }
        } finally {
            CarpetOrgMail.BUSY.remove(actor.getUUID());
            clicking = false;
            if (closed) closeDraft();
        }
    }

    @Override
    public void removed(Player viewer) {
        if (closed || viewer != actor) return;
        closed = true;
        // InventoryDragEvent and PlayerDropItemEvent listeners may close us inside clicked().
        if (!clicking) closeDraft();
    }

    private void closeDraft() {
        try {
            boolean carried = actor.getBukkitEntity().getPersistentDataContainer().has(CURSOR);
            if (carried) setCursor(actor, null);
            super.removed(actor);
            if (carried) actor.getBukkitEntity().saveData();
        } finally {
            try {
                if (store.publish(parcel)) CarpetOrgMail.announce(actor, recipient, parcel);
            } catch (IOException | RuntimeException failure) {
                com.mojang.logging.LogUtils.getLogger().error("Draft #{} retained for the next mail recovery", parcel, failure);
            }
        }
    }

    private static void setCursor(ServerPlayer player, byte[] bytes) {
        var data = player.getBukkitEntity().getPersistentDataContainer();
        if (bytes == null) data.remove(CURSOR);
        else data.set(CURSOR, PersistentDataType.BYTE_ARRAY, bytes);
    }

    private byte[] encodeCursor() throws IOException {
        if (getCarried().isEmpty()) return null;
        var bytes = new ByteArrayOutputStream();
        var ops = actor.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var tag = new CompoundTag();
        tag.put("item", ItemStack.CODEC.encodeStart(ops, getCarried()).getOrThrow());
        try (var out = new DataOutputStream(bytes)) {
            NbtIo.write(tag, out);
        }
        return bytes.toByteArray();
    }

    // Vanilla player.dat omits the cursor. Store it under the same receipt as the inventory,
    // then reclaim it exactly once on login after an interrupted draft.
    static boolean recoverCursor(ServerPlayer player) {
        if (player.containerMenu instanceof CarpetOrgMailDraft || !player.isAlive()) return false;
        var data = player.getBukkitEntity().getPersistentDataContainer();
        if (!data.has(CURSOR)) return true;
        int slot = player.getInventory().getFreeSlot();
        if (slot < 0) {
            if (player.tickCount == 2) player.sendSystemMessage(Component.literal("Free an inventory slot to recover your draft cursor"));
            return false;
        }
        try {
            var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
            var bytes = data.get(CURSOR, PersistentDataType.BYTE_ARRAY);
            try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
                var tag = NbtIo.read(in, NbtAccounter.create(64L << 20));
                var item = ItemStack.CODEC.parse(ops, tag.get("item")).getOrThrow();
                player.getInventory().setItem(slot, item);
                setCursor(player, null);
                player.getInventory().setChanged();
                player.getBukkitEntity().saveData();
            }
            return true;
        } catch (IOException | RuntimeException failure) {
            if (player.tickCount == 2) com.mojang.logging.LogUtils.getLogger().error("Cannot recover draft cursor for {}", player.getUUID(), failure);
            return false;
        }
    }
}
