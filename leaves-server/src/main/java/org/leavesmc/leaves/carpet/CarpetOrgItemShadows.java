package org.leavesmc.leaves.carpet;

import com.mojang.serialization.DynamicOps;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Leaves serializes game mutations on one tick. Both hands and full pointer swaps share the
 * actual ItemStack. A copy or split is detached. Only an explicit draft/offline transfer
 * binds the weak identity to storage, never a vanilla stack codec or client component.
 */
final class CarpetOrgItemShadows {
    static final String NATIVE = "CarpetOrgEscrowShadows";
    static final String DRAFT = "draft_slots_shadows";
    private static final String UPDATES = "shadow_updates";
    private static final Map<ItemStack, Group> GROUPS = new WeakHashMap<>();
    private static final Map<ChestMenu, List<ItemStack>> PINS = new WeakHashMap<>();
    private static final ScopedValue<Boolean> SAVING = ScopedValue.newInstance();

    private CarpetOrgItemShadows() {}

    private static Path root(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
    }

    private static final class Group {
        final UUID id = UUID.randomUUID();
        final Path root;
        final CarpetOrgShadowStore store;
        CompoundTag state;
        ItemStack observed;
        long saved = -1;

        Group(MinecraftServer server) {
            root = root(server);
            store = new CarpetOrgShadowStore(root, id);
        }

        CompoundTag capture(ItemStack stack, DynamicOps<Tag> ops) {
            // Pop animation alone does not require rewriting a canonical item receipt.
            if (observed != null && ItemStack.matches(observed, stack)) return state;
            // A consumed alias can still be referenced by another slot. Keep its original
            // type and component patch next to the zero count, even though vanilla writes {}.
            ItemStack raw = stack;
            if (stack.isEmpty()) {
                raw = stack.copy(true);
                raw.setCount(1);
            }
            var next = new CompoundTag();
            next.putString("id", id.toString());
            next.putString("item", BuiltInRegistries.ITEM.getKey(raw.getItem()).toString());
            next.putInt("count", stack.getCount());
            next.putInt("pop", stack.getPopTime());
            next.put("patch", DataComponentPatch.CODEC.encodeStart(ops, raw.getComponentsPatch()).getOrThrow());
            next.putLong("revision", state == null ? 0L : state.getLongOr("revision", 0L));
            next.putBoolean("custody_history", true);
            if (state != null && !state.equals(next)) next.putLong("revision", Math.incrementExact(state.getLongOr("revision", 0L)));
            observed = stack.copy(true);
            return state = next;
        }

        void persist(CompoundTag descriptor) throws IOException {
            long revision = descriptor.getLongOr("revision", -1L);
            if (saved >= revision) return;
            store.write(descriptor);
            saved = revision;
        }
    }

    static void share(MinecraftServer server, ItemStack stack) {
        if (stack.isEmpty()) throw new IllegalArgumentException("A shadow needs a non-empty stack");
        GROUPS.computeIfAbsent(stack, ignored -> new Group(server));
    }

    static boolean bound(ItemStack stack) {
        Group group = GROUPS.get(stack);
        return group != null && group.state != null;
    }

    static boolean empty() {
        return GROUPS.isEmpty();
    }

    static void pin(ChestMenu menu) {
        var items = new ArrayList<ItemStack>();
        var contents = menu.getContainer();
        for (int i = 0; i < contents.getContainerSize(); i++) {
            ItemStack stack = contents.getItem(i);
            if (bound(stack)) items.add(stack);
        }
        if (items.isEmpty()) PINS.remove(menu);
        else PINS.put(menu, items);
    }

    // A bound offhand may be used without another menu click. Only active custody is
    // observed here. Unchanged items and ordinary inventories perform no file operations.
    static void tick(ServerPlayer player) {
        if (!(player.containerMenu instanceof ChestMenu menu) || !PINS.containsKey(menu)) return;
        try {
            flush(player, menu);
        } catch (IOException | RuntimeException failure) {
            if (player.tickCount % 100 == 0)
                com.mojang.logging.LogUtils.getLogger().error("Cannot refresh bound item shadow for {}", player.getUUID(), failure);
        }
    }

    static boolean flush(ServerPlayer player, ChestMenu menu) throws IOException {
        var items = PINS.get(menu);
        if (items == null) return false;
        var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        for (var item : items) {
            Group group = GROUPS.get(item);
            group.persist(group.capture(item, ops));
        }
        return true;
    }

    static void release(ChestMenu menu) {
        PINS.remove(menu);
    }

    /** kind -1 is a draft slot. The native kinds are inventory (0), ender chest (1), cursor (2). */
    static void describe(ListTag out, int kind, int slot, ItemStack item, DynamicOps<Tag> ops, boolean custody) throws IOException {
        if (item == ItemStack.EMPTY) return;
        Group group = GROUPS.get(item);
        if (group == null || !custody && group.state == null) return;
        var raw = group.capture(item, ops);
        if (!custody && !SAVING.isBound()) group.persist(raw);
        var descriptor = raw.copy();
        descriptor.remove("custody_history");
        if (kind >= 0) descriptor.putInt("kind", kind);
        descriptor.putInt("slot", slot);
        out.add(descriptor);
    }

    static void save(ServerPlayer player) {
        ScopedValue.where(SAVING, true).run(player.getBukkitEntity()::saveData);
    }

    /** Journal the canonical after state with the owning inventory receipt, including aliases consumed by the click. */
    static boolean stage(ServerPlayer player, Collection<ItemStack> touched, CompoundTag record) throws IOException {
        if (GROUPS.isEmpty()) return false;
        var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var updates = new ListTag();
        var seen = new HashSet<Group>();
        var candidates = new ArrayList<>(touched);
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) candidates.add(player.getInventory().getItem(i));
        for (int i = 0; i < player.getEnderChestInventory().getContainerSize(); i++) candidates.add(player.getEnderChestInventory().getItem(i));
        candidates.add(player.containerMenu.getCarried());
        for (var stack : candidates) {
            var group = GROUPS.get(stack);
            if (group == null || group.state == null || !seen.add(group)) continue;
            var state = group.capture(stack, ops);
            if (group.saved >= state.getLongOr("revision", 0)) continue;
            if (group.store.latest(state, group.store.read()) != state) throw new IOException("Stale item shadow " + group.id);
            updates.add(state.copy());
        }
        if (!updates.isEmpty()) record.put(UPDATES, updates);
        return !updates.isEmpty();
    }

    static void publish(MinecraftServer server, CompoundTag record) throws IOException {
        for (var tag : record.getListOrEmpty(UPDATES)) {
            if (!(tag instanceof CompoundTag state)) throw new IOException("Invalid shadow journal");
            var id = UUID.fromString(state.getStringOr("id", ""));
            new CarpetOrgShadowStore(root(server), id).write(state);
            for (var group : GROUPS.values()) if (group.id.equals(id))
                group.saved = Math.max(group.saved, state.getLongOr("revision", -1));
        }
    }

    record Slot(int kind, int slot) {}

    static Map<Slot, ItemStack> resolve(MinecraftServer server, ListTag descriptors, boolean draft) throws IOException {
        var ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var slots = new HashMap<Slot, UUID>();
        var values = new HashMap<UUID, CompoundTag>();
        Path world = root(server);
        for (Tag tag : descriptors) {
            if (!(tag instanceof CompoundTag descriptor)) throw new IOException("Malformed private shadow descriptor");
            int kind = draft ? -1 : descriptor.getIntOr("kind", -1);
            int slot = descriptor.getIntOr("slot", -1);
            if (slot < 0 || draft && slot >= 27 || !draft && (kind < 0 || kind > 2 || kind == 0 && slot >= 41 || kind == 1 && slot >= 54))
                throw new IOException("Malformed private shadow position");
            UUID id = UUID.fromString(descriptor.getStringOr("id", ""));
            if (slots.put(new Slot(kind, slot), id) != null) throw new IOException("Duplicate private shadow position");
            var store = new CarpetOrgShadowStore(world, id);
            var previous = values.get(id);
            if (draft && previous != null && descriptor.getLongOr("revision", -1) != previous.getLongOr("revision", -1))
                throw new IOException("Conflicting draft shadow revisions");
            values.put(id, store.latest(descriptor, previous));
        }
        var groups = new HashMap<UUID, ItemStack>();
        for (var entry : values.entrySet()) {
            UUID id = entry.getKey();
            var store = new CarpetOrgShadowStore(world, id);
            var receipt = store.read();
            var latest = store.latest(entry.getValue(), receipt);
            boolean trusted = draft || receipt != null && receipt.getBooleanOr("custody_history", false);
            ItemStack active = null;
            for (var managed : GROUPS.entrySet()) {
                var group = managed.getValue();
                if (!group.id.equals(id) || !world.equals(group.root) || group.state == null) continue;
                ItemStack stack = managed.getKey();
                var live = group.capture(stack, ops);
                if (store.latest(live, latest) != live) throw new IOException("Stale live shadow " + id);
                latest = live;
                trusted = true;
                if (PINS.values().stream().anyMatch(items -> items.contains(stack))) active = stack;
                break;
            }
            // Ordinary native data is authoritative when no receipt has ever bound this identity.
            if (!trusted) continue;
            if (active == null) {
                var item = BuiltInRegistries.ITEM.get(Identifier.parse(latest.getStringOr("item", ""))).orElseThrow();
                int count = latest.getIntOr("count", -1);
                if (count < 0 || item.value() == Items.AIR) throw new IOException("Malformed shadow type/count");
                var patch = DataComponentPatch.CODEC.parse(ops, latest.get("patch")).getOrThrow();
                active = new ItemStack(item, count, patch);
                active.setPopTime(latest.getIntOr("pop", 0));
                if (!active.isEmpty()) ItemStack.CODEC.encodeStart(ops, active).getOrThrow();
            }
            groups.put(id, active);
        }
        var resolved = new HashMap<Slot, ItemStack>();
        slots.forEach((position, id) -> {
            var item = groups.get(id);
            if (item == null) return;
            resolved.put(position, !draft && bound(item) ? item : item.copy());
        });
        return resolved;
    }
}
