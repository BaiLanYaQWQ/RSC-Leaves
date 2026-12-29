package leavestest;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.bukkit.Material;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.leavesmc.leaves.carpet.CarpetOrgMail;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Three isolated JVMs. Rewind only the viewer to the pre-spawn image captured in a real drop event. */
final class CompatFakeOrgDropTest {
    private static final String KEY = "leaves:carpet_org_menu_drops";
    private final ServerPlayer viewer;
    private final ServerPlayer target;
    private final Path file;
    private final List<CompoundTag> snapshots = new ArrayList<>();
    private final List<UUID> events = new ArrayList<>();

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
        snapshots.add(read());
        events.add(event.getItemDrop().getUniqueId());
        if (event.getItemDrop().getItemStack().getType() == Material.EMERALD) event.setCancelled(true);
    }

    void run(String pass) throws Exception {
        if (pass.equals("dropSave")) {
            save();
            return;
        }
        check(target.getInventory().isEmpty(), "the original offline debit survived restart");
        var before = read();
        boolean replay = pass.equals("dropVerify");
        if (replay) {
            check(queue(before).getListOrEmpty("items").size() == 3, "pending batch persisted");
            check(viewer.getInventory().isEmpty(), "no early inventory return");
            check(!viewer.level().moonrise$getEntityLookup().hasEntity(id(before, 0)), "previous drop chunk unloaded");
        }
        viewer.tickCount = 2;
        var observe = CarpetOrgMail.class.getDeclaredMethod("observe", ServerPlayer.class);
        observe.setAccessible(true);
        observe.invoke(null, viewer);
        observe.invoke(null, viewer);
        check(events.size() == (replay ? 2 : 0), "only missing drops are replayed once");
        if (replay) {
            check(events.equals(List.of(id(before, 1), id(before, 2))), "stable UUIDs and delivery order");
            check(queue(snapshots.get(0)).getListOrEmpty("items").size() == 2
                && queue(snapshots.get(1)).getListOrEmpty("items").size() == 1, "verified individual receipts");
            var source = viewer.level().moonrise$getChunkTaskScheduler().chunkHolderManager.getChunkHolder(40, 40);
            check(source != null && source.getEntityChunk() != null && source.getEntityChunk().getAllEntities().stream()
                .anyMatch(entity -> entity.getUUID().equals(id(before, 0)) && entity instanceof ItemEntity original
                    && original.getItem().is(Items.DIAMOND) && original.getItem().getCount() == 4),
                "existing item found in previously unloaded chunk");
            check(item(id(before, 2), Items.GOLD_INGOT, 6), "missing entity delivered");
        }
        check(viewer.getInventory().countItem(Items.EMERALD) == 3 && viewer.getInventory().countItem(Items.DIAMOND) == 0
            && viewer.getInventory().countItem(Items.GOLD_INGOT) == 0, "cancelled drop returned exactly once");
        check(queue(read()).isEmpty(), "acknowledged drops retired");
    }

    private boolean item(UUID id, net.minecraft.world.item.Item type, int count) {
        return viewer.level().getEntityInAnyDimension(id) instanceof ItemEntity entity
            && entity.getItem().is(type) && entity.getItem().getCount() == count;
    }

    private void save() throws Exception {
        GeneralCompatConfig.playerCommandOpenPlayerInventory = "true";
        GeneralCompatConfig.playerCommandOpenPlayerInventoryOption = "all_player";
        target.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 4));
        target.getInventory().setItem(1, new ItemStack(Items.EMERALD, 3));
        target.getInventory().setItem(2, new ItemStack(Items.GOLD_INGOT, 6));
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
            for (int slot = 0; slot < 3; slot++) {
                menu.clicked(slot, 1, ContainerInput.THROW, viewer);
                check(menu.getSlot(slot).getItem().isEmpty() && events.size() == slot + 1, "committed drop " + slot);
                check(id(snapshots.get(slot), 0).equals(events.get(slot)), "saved before native event " + slot);
                check(queue(read()).isEmpty(), "live receipt finalized " + slot);
            }
            viewer.closeContainer();
            check(item(events.getFirst(), Items.DIAMOND, 4), "retained first entity");
            check(viewer.getInventory().countItem(Items.EMERALD) == 3, "native event cancellation");
            viewer.level().getEntityInAnyDimension(events.getLast()).discard();
            // Model an interrupted multi-drop. The first entity exists, the second and third
            // are still owed. Login occurs in a different chunk from the original world effect.
            var interrupted = snapshots.getLast();
            var items = queue(interrupted).getListOrEmpty("items");
            items.addFirst(queue(snapshots.get(1)).getListOrEmpty("items").getFirst());
            items.addFirst(queue(snapshots.getFirst()).getListOrEmpty("items").getFirst());
            interrupted.remove("Inventory");
            viewer.snapTo(5.5, 224, 6.5, 180, 32);
            viewer.getBukkitEntity().saveData();
            interrupted.put("Pos", read().get("Pos"));
            NbtIo.writeCompressed(interrupted, file);
        } finally {
            players.deop(viewer.nameAndId());
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
