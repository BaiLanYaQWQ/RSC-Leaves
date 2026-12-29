package leavestest;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.leavesmc.leaves.carpet.CarpetOrgMail;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.nio.file.Files;
import java.nio.file.Path;

/** Use CompatFakeMailDraftTest with inventorySave, inventoryVerify, inventoryRecheck in a fresh isolated directory. */
final class CompatFakeOrgCustodyTest {
    static void run(String pass, ServerPlayer viewer, ServerPlayer target) throws Exception {
        var server = viewer.level().getServer();
        var players = server.getPlayerList();
        var dir = players.playerIo.getPlayerDir().toPath();
        var file = dir.resolve(target.getStringUUID() + ".dat");
        var viewerFile = dir.resolve(viewer.getStringUUID() + ".dat");
        var journal = dir.resolve("carpet-org-offline-inventory").resolve(target.getStringUUID() + ".txn");
        GeneralCompatConfig.playerCommandOpenPlayerInventory = "true";
        GeneralCompatConfig.playerCommandOpenPlayerInventoryOption = "all_player";
        check(!Files.exists(journal), "journal resolved before native login");
        if (pass.equals("inventorySave")) {
            target.getInventory().setItem(2, new ItemStack(Items.EMERALD, 8));
            target.getBukkitEntity().saveData();
            viewer.getInventory().setItem(0, new ItemStack(Items.IRON_INGOT, 3));
        } else {
            check(target.getInventory().isEmpty() && viewer.getInventory().countItem(Items.EMERALD) == 8, "restored native files");
            if (pass.equals("inventoryVerify")) check(viewer.getInventory().countItem(Items.IRON_INGOT) == 0, "pending cursor at login");
            viewer.tickCount = 2;
            var observe = CarpetOrgMail.class.getDeclaredMethod("observe", ServerPlayer.class);
            observe.setAccessible(true);
            observe.invoke(null, viewer);
            observe.invoke(null, viewer);
            check(viewer.getInventory().countItem(Items.IRON_INGOT) == 3, "offline cursor returned exactly once");
        }
        PhaseTwoPlayer.remove(target);
        String command = "player " + target.getStringUUID() + " inventory";
        players.op(viewer.nameAndId());
        try {
            check(server.getCommands().getDispatcher().execute(command, viewer.createCommandSourceStack().withSuppressedOutput()) == 1,
                "open disposable offline target");
            var menu = viewer.containerMenu;
            if (pass.equals("inventoryRecheck")) {
                viewer.getBukkitEntity().setPersistent(false);
                menu.clicked(2, 0, ContainerInput.SWAP, viewer);
                viewer.getBukkitEntity().setPersistent(true);
                check(viewer.getInventory().countItem(Items.EMERALD) == 8 && viewer.containerMenu == viewer.inventoryMenu
                    && read(file).getListOrEmpty("Inventory").isEmpty() && !Files.exists(journal), "failed mutation rolls back viewer and target");
                return;
            }
            if (pass.equals("inventorySave")) {
                menu.clicked(2, 0, ContainerInput.SWAP, viewer);
                check(viewer.getInventory().countItem(Items.EMERALD) == 8 && menu.getSlot(2).getItem().getCount() == 3, "number key swap");
            }
            var before = read(file);
            var viewerBefore = read(viewerFile);
            menu.clicked(2, 0, pass.equals("inventorySave") ? ContainerInput.PICKUP : ContainerInput.SWAP, viewer);
            var after = read(file);
            check(!after.equals(before), "updated native target");
            String receipt = read(viewerFile).getCompoundOrEmpty("BukkitValues").getStringOr("leaves:carpet_org_inventory_receipt", "");
            check(receipt.startsWith(target.getStringUUID() + "/"), "verified viewer receipt");
            var pending = new CompoundTag();
            pending.putString("viewer", viewer.getStringUUID());
            pending.putString("token", receipt);
            pending.put("before", before);
            pending.put("after", after);
            NbtIo.writeCompressed(pending, journal);
            if (pass.equals("inventorySave")) {
                check(menu.getCarried().getCount() == 3 && !read(viewerFile).getListOrEmpty("CarpetOrgEscrowCursor").isEmpty(),
                    "saved real cursor");
                // The viewer's receipt owns this transfer even when the target reverts to its old backup.
                NbtIo.writeCompressed(before, file);
            } else {
                // The inverse crash window. The viewer's file never reached the committed token.
                NbtIo.writeCompressed(viewerBefore, viewerFile);
            }
            viewer.containerMenu = viewer.inventoryMenu;
        } finally {
            players.deop(viewer.nameAndId());
        }
    }

    private static CompoundTag read(Path file) throws Exception {
        return NbtIo.readCompressed(file, NbtAccounter.create(64L << 20));
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
