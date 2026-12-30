package org.leavesmc.leaves.carpet;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/**
 * Coordinates two native player files under the PlayerDataStorage lock. A crash after
 * changing the offline target, but before the viewer was saved, rolls back that target.
 * A confirmed viewer receipt commits both sides. Unrelated player changes are never overwritten.
 */
final class CarpetOrgInventoryJournal {
    private static final NamespacedKey RECEIPT = new NamespacedKey("leaves", "carpet_org_inventory_receipt");
    private static final String DIRECTORY = "carpet-org-offline-inventory";
    private static boolean transferring;

    private CarpetOrgInventoryJournal() {}

    private static Path directory(MinecraftServer server) {
        return server.getPlayerList().playerIo.getPlayerDir().toPath().resolve(DIRECTORY);
    }

    private static void check(Path journal) throws IOException {
        if (Files.isSymbolicLink(journal) || Files.isSymbolicLink(journal.getParent()) || Files.isSymbolicLink(journal.getParent().getParent()))
            throw new IOException("Invalid offline inventory journal path");
        if (transferring) throw new IOException("An offline inventory transfer is in progress");
    }

    private static CompoundTag read(Path directory, UUID id) throws IOException {
        var file = directory.resolve(id + ".dat");
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing player file " + id);
        var player = CarpetFakeOfflineInventory.read(file);
        if (!id.equals(player.read("UUID", UUIDUtil.CODEC).orElse(null))) throw new IOException("Mismatching player identity " + id);
        return player;
    }

    private static void prepare(Path file, UUID viewer, String token, CompoundTag before, CompoundTag after, CompoundTag record) throws IOException {
        record.putString("viewer", viewer.toString());
        record.putString("token", token);
        record.put("before", before);
        record.put("after", after);
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), "pending-", ".tmp");
        try {
            NbtIo.writeCompressed(record, temp);
            try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static void recover(MinecraftServer server, UUID target) throws IOException {
        synchronized (server.getPlayerList().playerIo) {
            recoverLocked(server, target);
        }
    }

    private static void recoverLocked(MinecraftServer server, UUID target) throws IOException {
        Path journal = directory(server).resolve(target + ".txn");
        if (Files.notExists(journal, LinkOption.NOFOLLOW_LINKS)) return;
        check(journal);
        if (!Files.isRegularFile(journal)) throw new IOException("Invalid inventory journal " + journal);
        var record = NbtIo.readCompressed(journal, NbtAccounter.create(132L << 20));
        var viewer = UUID.fromString(record.getStringOr("viewer", ""));
        String token = record.getStringOr("token", "");
        var before = record.getCompoundOrEmpty("before");
        var after = record.getCompoundOrEmpty("after");
        if (token.isBlank() || target.equals(viewer) || !target.equals(before.read("UUID", UUIDUtil.CODEC).orElse(null))
            || !target.equals(after.read("UUID", UUIDUtil.CODEC).orElse(null))) throw new IOException("Invalid inventory journal identity");
        Path players = journal.getParent().getParent();
        boolean saved = token.equals(read(players, viewer).getCompoundOrEmpty("BukkitValues").getStringOr(RECEIPT.toString(), ""));
        var current = read(players, target);
        var desired = saved ? after : before;
        if (!desired.equals(current)) {
            if (!(saved ? before : after).equals(current)) throw new IOException("Unresolved concurrent player change: " + journal);
            CarpetFakeOfflineInventory.replace(players.resolve(target + ".dat"), current, desired);
        }
        if (saved) CarpetOrgItemShadows.publish(server, record);
        Files.delete(journal);
    }

    // Before reusing a player's receipt resolve the last target, if cleanup was interrupted.
    static void checkpoint(ServerPlayer viewer) throws IOException {
        if (!viewer.getBukkitEntity().isPersistent() || org.spigotmc.SpigotConfig.disablePlayerDataSaving)
            throw new IOException("Offline editing requires persistent player data");
        var server = viewer.level().getServer();
        var previous = viewer.getBukkitEntity().getPersistentDataContainer().get(RECEIPT, PersistentDataType.STRING);
        if (previous != null && previous.indexOf('/') == 36) recover(server, UUID.fromString(previous.substring(0, 36)));
        // A first-time operator may not yet have a native data file to recover from.
        viewer.getBukkitEntity().saveData();
        read(directory(server).getParent(), viewer.getUUID());
    }

    static void commit(ServerPlayer viewer, UUID target, Path file, CompoundTag before, CompoundTag after, CarpetOrgMenuTransaction click) throws IOException {
        var server = viewer.level().getServer();
        var journal = directory(server).resolve(target + ".txn");
        check(journal);
        if (Files.exists(journal) || org.spigotmc.SpigotConfig.disablePlayerDataSaving || !viewer.getBukkitEntity().isPersistent())
            throw new IOException("Offline changes require persistent player data and no pending transfer");
        var data = viewer.getBukkitEntity().getPersistentDataContainer();
        String previous = data.get(RECEIPT, PersistentDataType.STRING);
        String token = target + "/" + UUID.randomUUID();
        var record = new CompoundTag();
        boolean updateTarget = !before.equals(after);
        boolean journaled = CarpetOrgItemShadows.stage(viewer, click.touched(), record) || updateTarget;
        boolean installed = false;
        transferring = true;
        try {
            if (journaled) prepare(journal, viewer.getUUID(), token, before, after, record);
            if (updateTarget) {
                CarpetFakeOfflineInventory.replace(file, before, after);
                installed = true;
            }
            click.stageDrops();
            data.set(RECEIPT, PersistentDataType.STRING, token);
            viewer.getInventory().setChanged();
            CarpetOrgItemShadows.save(viewer);
            if (!token.equals(read(file.getParent(), viewer.getUUID()).getCompoundOrEmpty("BukkitValues").getStringOr(RECEIPT.toString(), "")))
                throw new IOException("Cannot verify offline inventory receipt");
        } catch (IOException | RuntimeException failed) {
            if (previous == null) data.remove(RECEIPT);
            else data.set(RECEIPT, PersistentDataType.STRING, previous);
            if (installed) CarpetFakeOfflineInventory.replace(file, after, before);
            if (journaled) Files.deleteIfExists(journal);
            throw failed;
        } finally {
            transferring = false;
        }
        if (journaled) try {
            CarpetOrgItemShadows.publish(server, record);
            Files.delete(journal);
        } catch (IOException | RuntimeException failure) {
            // Keep the verified transfer for idempotent recovery if receipt publication or cleanup fails.
            com.mojang.logging.LogUtils.getLogger().error("Committed offline transfer awaits recovery: {}", journal, failure);
        }
    }
}
