package org.leavesmc.leaves.carpet;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;
import net.minecraft.SharedConstants;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Org parcel v0–3 storage. One server tick owns all mutations. Pending records survive a
 * crash between player.dat replacement and publication of the corresponding parcel.
 */
final class CarpetOrgMailStore {
    private static final NamespacedKey RECEIPT = new NamespacedKey("leaves", "carpet_mail_receipt");
    // Only the server tick may mutate these. An open draft must never be listed or reused.
    private static final Set<Path> OPEN = new HashSet<>();
    private static boolean transferring;
    private final MinecraftServer server;
    private final Path root;
    private final Path directory;

    CarpetOrgMailStore(MinecraftServer server) {
        this.server = server;
        root = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        directory = root.resolve("config/carpet-org-addition/express");
    }

    static void validateMetadata(CompoundTag raw) {
        CompoundTag tag = format(raw);
        if (tag.getStringOr("sender", "").isBlank() || tag.getStringOr("recipient", "").isBlank())
            throw new IllegalArgumentException("Parcel is missing its sender or recipient");
        int version = tag.getIntOr("data_version", 0);
        if (version != 3) throw new IllegalArgumentException("Unsupported parcel format " + version);
        if (!(tag.get("items") instanceof ListTag))
            throw new IllegalArgumentException("Parcel is missing its item list");
        String uuid = tag.getStringOr("uuid", "");
        if (!uuid.isEmpty()) UUID.fromString(uuid);
    }

    static CompoundTag format(CompoundTag raw) {
        CompoundTag tag = raw.copy();
        if (tag.getIntOr("data_version", 0) < 3) {
            if (tag.contains("NbtDataVersion")) tag.put("minecraft_data_version", tag.get("NbtDataVersion").copy());
            if (tag.contains("cancel")) tag.put("recall", tag.get("cancel").copy());
            if (tag.contains("item")) {
                var list = new ListTag();
                list.add(tag.get("item").copy());
                tag.put("items", list);
            }
            tag.remove("NbtDataVersion");
            tag.remove("cancel");
            tag.remove("item");
            tag.putInt("data_version", 3);
        }
        return tag;
    }

    static List<ItemStack> items(MinecraftServer server, CompoundTag raw, DynamicOps<Tag> ops) {
        CompoundTag tag = format(raw);
        int current = SharedConstants.getCurrentVersion().dataVersion().version();
        int version = tag.getIntOr("minecraft_data_version", raw.getIntOr("NbtDataVersion", -1));
        if (version < 0 && raw.get("item") instanceof CompoundTag old)
            version = old.contains("Count") || old.contains("tag") ? 3465 : 3837;
        List<ItemStack> result = new ArrayList<>();
        for (Tag entry : tag.getListOrEmpty("items")) {
            Tag fixed = version >= 0 && version < current ? server.getFixerUpper().update(References.ITEM_STACK, new Dynamic<Tag>(NbtOps.INSTANCE, entry), version, current).getValue() : entry;
            ItemStack stack = ItemStack.CODEC.parse(ops, fixed).getOrThrow();
            if (!stack.isEmpty()) result.add(stack);
        }
        return result;
    }

    static CompoundTag withItems(CompoundTag before, List<ItemStack> stacks, DynamicOps<Tag> ops) {
        CompoundTag after = format(before);
        var list = new ListTag();
        for (ItemStack stack : stacks)
            if (!stack.isEmpty()) list.add(ItemStack.CODEC.encodeStart(ops, stack.copy()).getOrThrow());
        after.put("items", list);
        after.putInt("minecraft_data_version", SharedConstants.getCurrentVersion().dataVersion().version());
        return after;
    }

    static CompoundTag document(String sender, String recipient, UUID uuid, List<ItemStack> items, DynamicOps<Tag> ops) {
        var tag = new CompoundTag();
        tag.putInt("data_version", 3);
        tag.putString("sender", sender);
        tag.putString("recipient", recipient);
        if (uuid != null) tag.putString("uuid", uuid.toString());
        tag.putBoolean("recall", false);
        LocalDateTime time = LocalDateTime.now();
        tag.putIntArray("time", new int[]{time.getYear(), time.getMonthValue(), time.getDayOfMonth(), time.getHour(), time.getMinute(), time.getSecond()});
        return withItems(tag, items, ops);
    }

    static boolean active(CompoundTag parcel) {
        return parcel != null && !parcel.getBooleanOr("_lophine_draft", false) && !parcel.getListOrEmpty("items").isEmpty();
    }

    private Path file(int id, String extension) throws IOException {
        if (id <= 0) throw new IOException("Invalid parcel number");
        Path target = directory.resolve(id + extension);
        for (Path path = target; path != null && !path.equals(root); path = path.getParent()) {
            if (Files.isSymbolicLink(path)) throw new IOException("Refusing a symbolic link in the parcel path");
        }
        return target;
    }

    static CompoundTag read(Path path) throws IOException {
        if (!Files.isRegularFile(path) || Files.size(path) > 64L * 1024 * 1024) throw new IOException("Invalid parcel file");
        try (var in = new java.io.DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(path)))) {
            CompoundTag result = NbtIo.read(in, NbtAccounter.create(64L << 20));
            if (result == null) throw new IOException("Empty parcel");
            return result;
        }
    }

    private static void atomic(Path path, CompoundTag tag) throws IOException {
        Files.createDirectories(path.getParent());
        Path tmp = Files.createTempFile(path.getParent(), ".parcel-", ".tmp");
        try {
            NbtIo.write(tag, tmp);
            if (Files.size(tmp) > (64L << 20)) throw new IOException("Parcel exceeds the storage limit");
            try (var channel = java.nio.channels.FileChannel.open(tmp, java.nio.file.StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            try {
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException fallback) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private String savedReceipt(UUID id) throws IOException {
        Path data = server.getPlayerList().playerIo.getPlayerDir().toPath().resolve(id + ".dat");
        if (Files.isSymbolicLink(data)) throw new IOException("Invalid player file");
        if (!Files.exists(data)) return "";
        var player = NbtIo.readCompressed(data, NbtAccounter.create(64L << 20));
        if (!id.equals(player.read("UUID", UUIDUtil.CODEC).orElse(null))) throw new IOException("Wrong parcel player file");
        return player.getCompoundOrEmpty("BukkitValues").getStringOr(RECEIPT.toString(), "");
    }

    private void recover() throws IOException {
        if (!server.isSameThread() || transferring) throw new IOException("Mail transaction already in progress");
        if (!Files.exists(directory)) return;
        file(1, ".txn");
        try (var files = Files.list(directory)) {
            for (Path path : files.filter(p -> p.getFileName().toString().matches("[1-9][0-9]*[.]txn")).toList()) {
                String name = path.getFileName().toString();
                int id = Integer.parseInt(name.substring(0, name.length() - 4));
                CompoundTag transaction = read(file(id, ".txn"));
                UUID player = UUID.fromString(transaction.getStringOr("player", ""));
                String token = transaction.getStringOr("token", "");
                if (token.isEmpty()) throw new IOException("Invalid pending parcel token");
                if (token.equals(savedReceipt(player))) {
                    CompoundTag after = transaction.getCompoundOrEmpty("after");
                    validateMetadata(after);
                    CarpetOrgItemShadows.publish(server, transaction);
                    atomic(file(id, ".nbt"), after);
                }
                Files.delete(path);
            }
        }
    }

    TreeMap<Integer, CompoundTag> all() throws IOException {
        var result = new TreeMap<Integer, CompoundTag>();
        if (server.isSameThread()) recover();
        if (!Files.isDirectory(directory)) return result;
        try (var files = Files.list(directory)) {
            for (Path path : files.filter(p -> p.getFileName().toString().matches("[1-9][0-9]*[.]nbt")).toList()) {
                try {
                    String name = path.getFileName().toString();
                    int id = Integer.parseInt(name.substring(0, name.length() - 4));
                    var entry = parcel(id);
                    if (active(entry)) result.put(id, entry);
                } catch (IOException | RuntimeException failure) {
                    com.mojang.logging.LogUtils.getLogger().warn("Cannot read Carpet mail file {}", path.getFileName(), failure);
                }
            }
        }
        return result;
    }

    private CompoundTag parcel(int id) throws IOException {
        Path path = file(id, ".nbt");
        if (!Files.exists(path)) return null;
        var doc = format(read(path));
        validateMetadata(doc);
        if (doc.getIntOr("minecraft_data_version", 0) > SharedConstants.getCurrentVersion().dataVersion().version()) {
            throw new IOException("Parcel saved by a newer version");
        }
        if (!doc.getBooleanOr("_lophine_draft", false) || !server.isSameThread() || OPEN.contains(path)) return doc;
        // Process restart or a previously interrupted close. Only publish the authoritative
        // 27 slots. The compact 'items' mirror can be stale and is never a recovery source.
        String owner = doc.getStringOr("_lophine_draft_owner", "");
        if (!UUID.fromString(owner).toString().equals(doc.getStringOr("sender_uuid", owner))
            || !(doc.get("draft_slots") instanceof ListTag slots) || slots.size() != 27
            || doc.contains(CarpetOrgItemShadows.DRAFT) && !(doc.get(CarpetOrgItemShadows.DRAFT) instanceof ListTag)) {
            throw new IOException("Invalid or unsupported parcel draft #" + id);
        }
        var ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var stacks = new ArrayList<>(ItemStack.OPTIONAL_CODEC.listOf().parse(ops, slots).getOrThrow());
        CarpetOrgItemShadows.resolve(server, doc.getListOrEmpty(CarpetOrgItemShadows.DRAFT), true)
            .forEach((position, stack) -> stacks.set(position.slot(), stack));
        var collector = new CarpetOrgItemStackCollector();
        stacks.forEach(collector::collect);
        var merged = new ArrayList<ItemStack>();
        collector.drain(merged::add);
        CompoundTag published = withItems(doc, merged, ops);
        published.putString("sender_uuid", owner);
        published.remove("_lophine_draft");
        published.remove("_lophine_draft_owner");
        published.remove("draft_slots");
        published.remove("draft_slots_shadows");
        atomic(path, published);
        return published;
    }

    static CompoundTag draft(CompoundTag before, List<ItemStack> slots, DynamicOps<Tag> ops) throws IOException {
        if (slots.size() != 27) throw new IllegalArgumentException("Expected 27 parcel slots");
        CompoundTag after = withItems(before, slots, ops);
        after.putBoolean("_lophine_draft", true);
        after.put("draft_slots", ItemStack.OPTIONAL_CODEC.listOf().encodeStart(ops, slots).getOrThrow());
        var shadows = new ListTag();
        for (int i = 0; i < slots.size(); i++) CarpetOrgItemShadows.describe(shadows, -1, i, slots.get(i), ops, true);
        if (shadows.isEmpty()) after.remove(CarpetOrgItemShadows.DRAFT);
        else after.put(CarpetOrgItemShadows.DRAFT, shadows);
        return after;
    }

    int openDraft(CompoundTag empty) throws IOException {
        int id = reserve();
        Path path = file(id, ".nbt");
        atomic(path, empty);
        OPEN.add(path);
        return id;
    }

    boolean publish(int id) throws IOException {
        // Always release the reservation, including on storage failure. A pending journal
        // will be settled before any subsequent parcel read.
        if (!OPEN.remove(directory.resolve(id + ".nbt"))) return false;
        return active(get(id));
    }

    CompoundTag get(int id) throws IOException {
        recover();
        return parcel(id);
    }

    int reserve() throws IOException {
        recover();
        for (int id = 1; id < Integer.MAX_VALUE; id++) {
            Path path = file(id, ".nbt");
            if (OPEN.contains(path)) continue;
            if (!Files.exists(path)) return id;
            try {
                var doc = parcel(id);
                if (!active(doc) && !doc.getBooleanOr("_lophine_draft", false)) return id;
            } catch (IOException | RuntimeException ignored) {
                // Never reclaim the number of a malformed or unreadable parcel.
            }
        }
        throw new IOException("Parcel ID limit reached");
    }

    void transfer(ServerPlayer player, int id, CompoundTag after, Collection<ItemStack> touched, Runnable apply, Runnable rollback) throws IOException {
        if (!server.isSameThread()) throw new IllegalStateException("Parcel mutation outside the server tick");
        if (org.spigotmc.SpigotConfig.disablePlayerDataSaving || !player.getBukkitEntity().isPersistent()) {
            throw new IOException("Persistent player data is required to send and receive parcels");
        }
        if (transferring) throw new IOException("Mail transaction already in progress");
        transferring = true;
        try {
            commit(player, id, after, touched, apply, rollback);
        } finally {
            transferring = false;
        }
    }

    private void commit(ServerPlayer player, int id, CompoundTag after, Collection<ItemStack> touched, Runnable apply, Runnable rollback) throws IOException {
        String token = UUID.randomUUID().toString();
        Path pending = file(id, ".txn");
        if (Files.exists(pending)) throw new IOException("Unresolved parcel " + id);
        Path target = file(id, ".nbt");
        var transaction = new CompoundTag();
        transaction.putString("player", player.getStringUUID());
        transaction.putString("token", token);
        transaction.put("after", after);
        var data = player.getBukkitEntity().getPersistentDataContainer();
        String previous = data.get(RECEIPT, PersistentDataType.STRING);
        try {
            apply.run();
            CarpetOrgItemShadows.stage(player, touched, transaction);
            atomic(pending, transaction);
            data.set(RECEIPT, PersistentDataType.STRING, token);
            player.getInventory().setChanged();
            CarpetOrgItemShadows.save(player);
            if (!token.equals(savedReceipt(player.getUUID()))) throw new IOException("Cannot verify parcel inventory save");
        } catch (IOException | RuntimeException failure) {
            rollback.run();
            if (previous == null) data.remove(RECEIPT);
            else data.set(RECEIPT, PersistentDataType.STRING, previous);
            player.getInventory().setChanged();
            Files.deleteIfExists(pending);
            throw failure;
        }
        try {
            CarpetOrgItemShadows.publish(server, transaction);
            atomic(target, after);
            Files.deleteIfExists(pending);
        } catch (IOException | RuntimeException failure) {
            // The saved receipt owns this parcel. Replaying the pending file is idempotent.
            com.mojang.logging.LogUtils.getLogger().error("Carpet mail {} pending publication", id, failure);
        }
        try {
            player.containerMenu.broadcastChanges();
        } catch (RuntimeException failure) {
            // Do not hand committed assets back to the sender after a failed outbound packet.
            com.mojang.logging.LogUtils.getLogger().warn("Cannot synchronize committed parcel {}", id, failure);
        }
    }
}
