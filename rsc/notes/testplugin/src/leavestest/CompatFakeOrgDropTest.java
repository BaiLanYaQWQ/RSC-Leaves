package leavestest;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.bukkit.Material;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.leavesmc.leaves.carpet.CarpetOrgMail;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Three isolated JVMs. Rewind only the viewer to the pre-spawn image captured in a real drop event. */
final class CompatFakeOrgDropTest {
    private static final String KEY = "leaves:carpet_org_menu_drops";
    private static final String HELD = KEY + "_quarantine";
    private final ServerPlayer viewer;
    private final ServerPlayer target;
    private final Path file;
    private final List<CompoundTag> snapshots = new ArrayList<>();
    private final List<UUID> events = new ArrayList<>();
    private int nested;

    CompatFakeOrgDropTest(ServerPlayer viewer, ServerPlayer target) {
        this.viewer = viewer;
        this.target = target;
        file = viewer.level().getServer().getPlayerList().playerIo.getPlayerDir().toPath().resolve(viewer.getStringUUID() + ".dat");
    }

    private CompoundTag read() throws IOException {
        return NbtIo.readCompressed(file, NbtAccounter.create(64L << 20));
    }

    private static CompoundTag queue(CompoundTag nativeData) {
        return nativeData.getCompoundOrEmpty("BukkitValues").getCompoundOrEmpty(KEY);
    }

    private static UUID id(CompoundTag data, int index) {
        return queue(data).getListOrEmpty("items").getCompound(index).orElseThrow().read("entity", UUIDUtil.CODEC).orElseThrow();
    }

    void snapshot(PlayerDropItemEvent event) throws IOException {
        var type = event.getItemDrop().getItemStack().getType();
        if (type == Material.REDSTONE) {
            nested++;
            event.setCancelled(true);
            return;
        }
        snapshots.add(read());
        events.add(event.getItemDrop().getUniqueId());
        if (type == Material.EMERALD || type == Material.LAPIS_LAZULI) event.setCancelled(true);
        if (type == Material.LAPIS_LAZULI && viewer.getInventory().getFreeSlot() < 0) {
            // A nested API drop on the same actor must never append to the menu cursor.
            viewer.drop(new ItemStack(Items.REDSTONE, 7), true, Prediction.SERVER_ONLY, true, null);
        }
    }

    void run(String pass) throws Exception {
        if (pass.equals("dropSave") || pass.equals("dropBackupSave")) {
            save();
            if (pass.equals("dropBackupSave")) backup();
            return;
        }
        if (pass.equals("dropBackupVerify")) {
            verifyBackup();
            return;
        }
        check(target.getInventory().isEmpty(), "the original offline debit survived restart");
        var before = read();
        boolean replay = pass.equals("dropVerify");
        if (replay) {
            check(queue(before).getListOrEmpty("items").size() == 4, "pending batch persisted");
            check(viewer.getInventory().countItem(Items.EMERALD) == 62 && viewer.getInventory().getFreeSlot() < 0,
                "full viewer starts with space for two emeralds");
            check(!viewer.level().moonrise$getEntityLookup().hasEntity(id(before, 0)), "previous drop chunk unloaded");
        } else {
            check(before.getListOrEmpty("CarpetOrgEscrowCursor").size() == 2, "two unpaid remainders survived restart");
            viewer.getInventory().setItem(4, ItemStack.EMPTY);
            viewer.getInventory().setItem(5, ItemStack.EMPTY);
        }
        viewer.tickCount = 2;
        var observe = CarpetOrgMail.class.getDeclaredMethod("observe", ServerPlayer.class);
        observe.setAccessible(true);
        observe.invoke(null, viewer);
        observe.invoke(null, viewer);
        check(events.size() == (replay ? 3 : 0), "only missing drops are replayed once");
        if (replay) {
            check(events.equals(List.of(id(before, 1), id(before, 2), id(before, 3))), "stable UUIDs and delivery order");
            for (int i = 0; i < 3; i++) {
                check(queue(snapshots.get(i)).getListOrEmpty("items").size() == 3 - i
                    && snapshots.get(i).getListOrEmpty("CarpetOrgEscrowCursor").size() == i, "individual receipt " + i);
            }
            var source = viewer.level().moonrise$getChunkTaskScheduler().chunkHolderManager.getChunkHolder(40, 40);
            check(source != null && source.getEntityChunk() != null && source.getEntityChunk().getAllEntities().stream()
                .anyMatch(entity -> entity.getUUID().equals(id(before, 0)) && entity instanceof ItemEntity original
                    && original.getItem().is(Items.DIAMOND) && original.getItem().getCount() == 4),
                "existing item found in previously unloaded chunk");
            check(item(id(before, 3), Items.GOLD_INGOT, 6), "missing entity delivered");
            check(nested == 1, "listener made a nested cancelled throw");
        }
        check(viewer.getInventory().countItem(Items.EMERALD) == (replay ? 64 : 65)
            && viewer.getInventory().countItem(Items.LAPIS_LAZULI) == (replay ? 0 : 5)
            && viewer.getInventory().countItem(Items.REDSTONE) == 0, "partial and full returns delivered exactly once");
        check(read().getListOrEmpty("CarpetOrgEscrowCursor").size() == (replay ? 2 : 0), "return custody finalized");
        check(viewer.getInventory().countItem(Items.DIAMOND) == 0 && viewer.getInventory().countItem(Items.GOLD_INGOT) == 0,
            "uncancelled items never credited to inventory");
        check(queue(read()).isEmpty(), "acknowledged drops retired");
    }

    private boolean item(UUID id, net.minecraft.world.item.Item type, int count) {
        return viewer.level().getEntityInAnyDimension(id) instanceof ItemEntity entity
            && entity.getItem().is(type) && entity.getItem().getCount() == count;
    }

    private void backup() throws Exception {
        var storage = viewer.level().getServer().getPlayerList().playerIo;
        var committed = read();
        var backup = file.resolveSibling(file.getFileName() + "_old");
        var nativeData = committed.copy();
        var values = nativeData.getCompoundOrEmpty("BukkitValues");
        values.putString("leavestest:ordinary", "retained");
        values.putString(HELD, "earlier hold");
        NbtIo.writeCompressed(nativeData, backup);
        check(storage.load(viewer.nameAndId()).orElseThrow().equals(committed), "valid primary with pending effects is authoritative");
        var ordinary = nativeData.copy();
        ordinary.getCompoundOrEmpty("BukkitValues").remove(KEY);
        NbtIo.writeCompressed(ordinary, backup);
        Files.delete(file);
        check(storage.load(viewer.nameAndId()).orElseThrow().equals(ordinary), "ordinary fallback data is untouched");
        NbtIo.writeCompressed(nativeData, backup);
        Files.write(file, new byte[] {0x1f, (byte) 0x8b}); // Truncated disposable primary forces the native backup path.
    }

    private void verifyBackup() throws Exception {
        var backup = file.resolveSibling(file.getFileName() + "_old");
        var original = NbtIo.readCompressed(backup, NbtAccounter.create(64L << 20));
        check(queue(original).getListOrEmpty("items").size() == 4, "disk backup retained raw queue");
        var values = viewer.getBukkitEntity().getPersistentDataContainer().getRaw();
        check(!values.containsKey(KEY) && queue(original).equals(values.get(HELD + "_1")), "whole payload isolated before login");
        check(original.getCompoundOrEmpty("BukkitValues").get(HELD).equals(values.get(HELD))
            && original.getCompoundOrEmpty("BukkitValues").get("leavestest:ordinary").equals(values.get("leavestest:ordinary")),
            "prior hold and other persistent data survive fallback");
        viewer.tickCount = 2;
        var observe = CarpetOrgMail.class.getDeclaredMethod("observe", ServerPlayer.class);
        observe.setAccessible(true);
        observe.invoke(null, viewer);
        check(events.isEmpty() && viewer.getInventory().countItem(Items.EMERALD) == 62, "no backup replay or inventory loss");
        viewer.getBukkitEntity().saveData();
        var saved = read();
        check(queue(saved).isEmpty() && queue(original).equals(saved.getCompoundOrEmpty("BukkitValues").get(HELD + "_1")),
            "native save preserves quarantine without reactivating delivery");
        PhaseTwoPlayer.remove(target);
        GeneralCompatConfig.playerCommandOpenPlayerInventory = "true";
        GeneralCompatConfig.playerCommandOpenPlayerInventoryOption = "all_player";
        var server = viewer.level().getServer();
        var players = server.getPlayerList();
        players.op(viewer.nameAndId());
        try {
            check(server.getCommands().getDispatcher().execute("player " + target.getStringUUID() + " inventory",
                viewer.createCommandSourceStack().withSuppressedOutput()) == 1, "backup hold permits another independent menu");
            viewer.closeContainer();
        } finally {
            players.deop(viewer.nameAndId());
        }
    }

    private void save() throws Exception {
        GeneralCompatConfig.playerCommandOpenPlayerInventory = "true";
        GeneralCompatConfig.playerCommandOpenPlayerInventoryOption = "all_player";
        target.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 4));
        target.getInventory().setItem(1, new ItemStack(Items.EMERALD, 3));
        target.getInventory().setItem(2, new ItemStack(Items.LAPIS_LAZULI, 5));
        target.getInventory().setItem(3, new ItemStack(Items.GOLD_INGOT, 6));
        target.getBukkitEntity().saveData();
        PhaseTwoPlayer.remove(target);
        var server = viewer.level().getServer();
        viewer.level().getChunk(40, 40);
        viewer.snapTo(648.5, 224, 648.5, 180, 32);
        var players = server.getPlayerList();
        players.op(viewer.nameAndId());
        try {
            String command = "player " + target.getStringUUID() + " inventory";
            check(server.getCommands().getDispatcher().execute(command, viewer.createCommandSourceStack().withSuppressedOutput()) == 1,
                "open disposable offline source");
            var menu = viewer.containerMenu;
            for (int slot = 0; slot < 4; slot++) {
                menu.clicked(slot, 1, ContainerInput.THROW, viewer);
                check(menu.getSlot(slot).getItem().isEmpty() && events.size() == slot + 1, "committed drop " + slot);
                check(id(snapshots.get(slot), 0).equals(events.get(slot)), "saved before native event " + slot);
                check(queue(read()).isEmpty(), "live receipt finalized " + slot);
            }
            viewer.closeContainer();
            check(item(events.getFirst(), Items.DIAMOND, 4), "retained first entity");
            check(viewer.getInventory().countItem(Items.EMERALD) == 3 && viewer.getInventory().countItem(Items.LAPIS_LAZULI) == 5,
                "native cancellation with free space");
            viewer.level().getEntityInAnyDimension(events.getLast()).discard();
            // The first entity already exists. Three other deliveries are still owed.
            var interrupted = snapshots.getLast();
            var items = queue(interrupted).getListOrEmpty("items");
            for (int i = 2; i >= 0; i--) items.addFirst(queue(snapshots.get(i)).getListOrEmpty("items").getFirst());
            for (int i = 0; i < 36; i++) viewer.getInventory().setItem(i, new ItemStack(Items.COBBLESTONE, 64));
            viewer.getInventory().setItem(1, new ItemStack(Items.EMERALD, 62));
            viewer.snapTo(5.5, 224, 6.5, 180, 32);
            viewer.getBukkitEntity().saveData();
            var login = read();
            interrupted.put("Inventory", login.get("Inventory"));
            interrupted.put("Pos", login.get("Pos"));
            NbtIo.writeCompressed(interrupted, file);
        } finally {
            players.deop(viewer.nameAndId());
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
