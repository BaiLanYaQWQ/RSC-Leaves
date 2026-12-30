package org.leavesmc.leaves.carpet;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.bukkit.craftbukkit.entity.CraftItem;
import org.bukkit.craftbukkit.inventory.CraftItemStack;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/**
 * The native viewer save is already the commit point for both offline edits and mail
 * drafts. Include the remaining throws in that same save. Each subsequent player save
 * acknowledges one world effect, including Paper's inventory return on cancellation.
 */
public final class CarpetOrgMenuDrops implements java.util.function.Consumer<org.bukkit.entity.Item> {
    private static final String KEY = "leaves:carpet_org_menu_drops";
    private static final String QUARANTINE = KEY + "_quarantine";
    private static final ScopedValue<ServerPlayer> DELIVERING = ScopedValue.newInstance();

    private final ServerPlayer viewer;
    private final UUID entityId;
    private ItemEntity spawned;

    private CarpetOrgMenuDrops(ServerPlayer viewer, UUID entityId) {
        this.viewer = viewer;
        this.entityId = entityId;
    }

    @Override public void accept(org.bukkit.entity.Item item) {
        spawned = ((CraftItem) item).getHandle();
        spawned.setUUID(entityId);
    }

    /** Only this specific throw may retain Paper's leftover, even during a nested drop event. */
    public void holdCancelled(org.bukkit.entity.Player actor, ItemEntity entity, org.bukkit.inventory.ItemStack remainder) {
        if (viewer.getBukkitEntity() != actor || spawned != entity) return;
        CarpetOrgInventoryData.hold(viewer, CraftItemStack.asNMSCopy(remainder));
    }

    static boolean pending(ServerPlayer player) {
        return player.getBukkitEntity().getPersistentDataContainer().getRaw().containsKey(KEY);
    }

    /** A backup may predate the receipt of an already picked-up drop. Preserve the
     * original payload for inspection, without presenting it to the login retry loop. */
    public static void quarantineBackup(UUID player, CompoundTag data) {
        var values = data.getCompoundOrEmpty("BukkitValues");
        if (!(values.get(KEY) instanceof CompoundTag queue)) return;
        String destination = QUARANTINE;
        for (int i = 1; values.contains(destination); i++) destination = QUARANTINE + "_" + i;
        values.put(destination, queue);
        values.remove(KEY);
        var first = queue.getListOrEmpty("items").getCompoundOrEmpty(0).read("entity", UUIDUtil.CODEC).orElse(null);
        com.mojang.logging.LogUtils.getLogger().warn(
            "Loaded {} from .dat_old. Held pending menu drops in BukkitValues/{}. Check owner, items, entity UUIDs (first: {}) "
                + "and pickup or cancellation records before returning any items.", player, destination, first);
    }

    static void clear(ServerPlayer player) {
        player.getBukkitEntity().getPersistentDataContainer().getRaw().remove(KEY);
    }

    static void stage(ServerPlayer player, List<ItemStack> drops) {
        var queue = new CompoundTag();
        queue.store("owner", UUIDUtil.CODEC, player.getUUID());
        origin(player, queue);
        var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var entries = new ListTag();
        for (var stack : drops) {
            var entry = new CompoundTag();
            entry.store("entity", UUIDUtil.CODEC, UUID.randomUUID());
            entry.store("item", ItemStack.CODEC, ops, stack);
            entries.add(entry);
        }
        queue.put("items", entries);
        if (player.getBukkitEntity().getPersistentDataContainer().getRaw().putIfAbsent(KEY, queue) != null)
            throw new IllegalStateException("Previous menu drop still pending");
    }

    private static void origin(ServerPlayer player, CompoundTag queue) {
        queue.store("level", Level.RESOURCE_KEY_CODEC, player.level().dimension());
        queue.putLong("chunk", player.chunkPosition().pack());
    }

    private static void verify(ServerPlayer player, CompoundTag expected) throws IOException {
        var directory = player.level().getServer().getPlayerList().playerIo.getPlayerDir().toPath();
        var file = CarpetFakeOfflineInventory.read(directory.resolve(player.getStringUUID() + ".dat"));
        if (!player.getUUID().equals(file.read("UUID", UUIDUtil.CODEC).orElse(null))
            || !java.util.Objects.equals(expected, file.getCompoundOrEmpty("BukkitValues").get(KEY)))
            throw new IOException("Cannot verify saved menu drop state for " + player.getUUID());
    }

    private static void persist(ServerPlayer player, CompoundTag next) throws IOException {
        if (next == null) clear(player);
        else player.getBukkitEntity().getPersistentDataContainer().put(KEY, next);
        player.getBukkitEntity().saveData();
        verify(player, next);
    }

    static void deliver(ServerPlayer player, boolean recovering) throws IOException {
        if (DELIVERING.isBound()) throw new IOException("Reentrant menu drop");
        ScopedValue.where(DELIVERING, player).call(() -> {
            deliverQueued(player, recovering);
            return null;
        });
    }

    private static void deliverQueued(ServerPlayer player, boolean recovering) throws IOException {
        var data = player.getBukkitEntity().getPersistentDataContainer();
        if (!(data.getRaw().get(KEY) instanceof CompoundTag queue)
            || !player.getUUID().equals(queue.read("owner", UUIDUtil.CODEC).orElse(null))
            || queue.getListOrEmpty("items").isEmpty()) throw new IOException("Invalid menu drop queue");
        if (org.spigotmc.SpigotConfig.disablePlayerDataSaving || !player.getBukkitEntity().isPersistent())
            throw new IOException("Menu drop recovery requires persistent player data");
        if (recovering) {
            // A player may log in elsewhere. Resolve UUIDs in the original entity chunk even
            // when its blocks are unloaded, without generating terrain or teleporting anyone.
            var level = player.level().getServer().getLevel(queue.read("level", Level.RESOURCE_KEY_CODEC).orElseThrow());
            if (level == null) throw new IOException("Missing menu drop world");
            long chunk = queue.getLong("chunk").orElseThrow();
            level.moonrise$getChunkTaskScheduler().chunkHolderManager.getOrCreateEntityChunk(ChunkPos.getX(chunk), ChunkPos.getZ(chunk), false);
        }
        verify(player, queue);
        var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        while (true) {
            var entry = queue.getListOrEmpty("items").getCompound(0).orElseThrow();
            var id = entry.read("entity", UUIDUtil.CODEC).orElseThrow();
            // The normal UUID lookup hides entities in a non-ticking chunk. Moonrise's ID
            // index also covers the just-loaded entity slices at a previous login location.
            if (!exists(player, id)) {
                var here = queue.copy();
                origin(player, here);
                if (!here.equals(queue)) persist(player, here);
                var stack = ItemStack.CODEC.parse(ops, entry.get("item")).getOrThrow();
                player.drop(stack, true, Prediction.SERVER_ONLY, true, new CarpetOrgMenuDrops(player, id));
            }
            // Paper may cancel and return the stack. Keep that inventory and its receipt
            // together. Never put an emitted entry back into the live queue on save failure.
            var next = queue.copy();
            var remaining = next.getListOrEmpty("items");
            remaining.removeFirst();
            persist(player, remaining.isEmpty() ? null : next);
            if (remaining.isEmpty()) return;
            queue = next;
        }
    }

    private static boolean exists(ServerPlayer player, UUID id) {
        for (var level : player.level().getServer().getAllLevels())
            if (level.moonrise$getEntityLookup().hasEntity(id)) return true;
        return false;
    }
}
