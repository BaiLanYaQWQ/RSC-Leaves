package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.bukkit.Bukkit;

import java.nio.file.Files;
import java.nio.file.Path;

/** All player files are newly generated UUIDs inside the isolated test world. */
final class CompatFakeOfflineTest {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();

    CompatFakeOfflineTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        var level = server.overworld();
        var list = server.getPlayerList();
        var viewer = PhaseTwoPlayer.create(level, "CFOperator", new BlockPos(8, 224, 7));
        var fixture = PhaseTwoPlayer.create(level, "CFOffline", new BlockPos(7, 224, 7));
        NameAndId target = fixture.nameAndId();
        Path file = list.playerIo.getPlayerDir().toPath().resolve(target.id() + ".dat");
        Path backup = file.resolveSibling(file.getFileName() + "_old");
        check(Files.notExists(file) && Files.notExists(backup) && !list.isOp(viewer.nameAndId()), "unused UUIDs");
        Path viewerFile = file.resolveSibling(viewer.getStringUUID() + ".dat");
        Path viewerBackup = viewerFile.resolveSibling(viewerFile.getFileName() + "_old");
        check(Files.notExists(viewerFile) && Files.notExists(viewerBackup), "unused viewer UUID");
        boolean op = false;
        try {
            rules.set("playerCommandOpenPlayerInventory", "true");
            rules.set("playerCommandOpenPlayerInventoryOption", "all_player");
            fixture.getInventory().setItem(2, new ItemStack(Items.GOLD_INGOT, 3));
            fixture.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            fixture.carpetLoadEnderChest(java.util.List.of(new net.minecraft.world.ItemStackWithSlot(53, new ItemStack(Items.EMERALD, 5))));
            check(fixture.getBukkitEntity().getEnderChest().getSize() == 54, "expanded Bukkit view");
            fixture.getEnderChestInventory().setItem(4, new ItemStack(Items.BREAD, 2));
            org.leavesmc.leaves.carpet.CarpetOrgExperience.write(fixture, java.math.BigInteger.valueOf(90));
            list.playerIo.save(fixture);
            PhaseTwoPlayer.remove(fixture);
            fixture = null;
            var before = read(file);
            check(open(viewer, target, false) == 0 && Files.notExists(backup), "non-operator access");
            list.op(viewer.nameAndId());
            op = true;
            rules.set("playerCommandOpenPlayerInventoryOption", "online_player");
            check(open(viewer, target, false) == 0, "online only");
            rules.set("playerCommandOpenPlayerInventoryOption", "non_whitelist");
            check(open(viewer, target, false) == 1, "open by UUID");
            var menu = viewer.containerMenu;
            check(menu.getSlot(36).getItem().is(Items.IRON_HELMET) && menu.getSlot(2).getItem().getCount() == 3,
                "decoded inventory and equipment");
            menu.clicked(2, 0, ContainerInput.PICKUP, viewer);
            check(menu.getCarried().getCount() == 3 && before.equals(read(backup)), "atomic backup");
            menu.clicked(5, 0, ContainerInput.PICKUP, viewer);
            viewer.closeContainer();
            var after = read(file);
            var untouched = before.copy();
            untouched.put("Inventory", after.get("Inventory"));
            check(untouched.equals(after) && !before.equals(after), "only Inventory changed");
            rules.set("playerCommandOpenPlayerInventoryOption", "all_player");
            check(open(viewer, target, true) == 1, "open ender chest");
            menu = viewer.containerMenu;
            check(menu.getSlot(4).getItem().getCount() == 2, "decoded ender chest");
            check(menu.getSlot(53).getItem().getCount() == 5 && menu.getType() == net.minecraft.world.inventory.MenuType.GENERIC_9x6,
                "retained offline high ender slots");
            menu.clicked(4, 0, ContainerInput.PICKUP, viewer);
            menu.clicked(6, 0, ContainerInput.PICKUP, viewer);
            var ender = read(file);
            after.put("EnderItems", ender.get("EnderItems"));
            check(ender.equals(after), "only EnderItems changed");
            var loaded = list.loadPlayerData(target).orElseThrow();
            check(!menu.stillValid(viewer), "login closes edits");
            menu.clicked(6, 0, ContainerInput.PICKUP, viewer);
            check(menu.getCarried().isEmpty() && loaded.equals(read(file)), "logged-in data preserved");
            viewer.closeContainer();
            check(open(viewer, target, false) == 1, "reopen");
            menu = viewer.containerMenu;
            check(menu.getSlot(5).getItem().getCount() == 3, "committed transfer");
            var concurrent = read(file);
            concurrent.putInt("Unrelated", 1);
            NbtIo.writeCompressed(concurrent, file);
            menu.clicked(5, 0, ContainerInput.PICKUP, viewer);
            check(menu.getCarried().isEmpty() && viewer.getInventory().isEmpty() && concurrent.equals(read(file))
                && !menu.stillValid(viewer), "stale edit rollback");
            viewer.closeContainer();
            offlineXp(viewer, target, file, viewerFile, viewerBackup);
            Bukkit.getLogger().info("[FAKE] PASS offline access, equipment decoding, backup, login invalidation and stale edit rollback");
        } finally {
            viewer.closeContainer();
            if (op) list.deop(viewer.nameAndId());
            PhaseTwoPlayer.remove(viewer);
            PhaseTwoPlayer.remove(fixture);
            Files.deleteIfExists(file);
            Files.deleteIfExists(backup);
            Files.deleteIfExists(viewerFile);
            Files.deleteIfExists(viewerBackup);
            rules.set("playerCommandOpenPlayerInventory", "false");
            rules.set("playerCommandOpenPlayerInventoryOption", "fake_player");
        }
    }

    private void offlineXp(ServerPlayer viewer, NameAndId target, Path file, Path viewerFile, Path viewerBackup) throws Exception {
        var id = net.minecraft.resources.Identifier.fromNamespaceAndPath("carpet-org-addition", "take_offline_experience");
        var data = new CompoundTag();
        data.putString("uuid", target.id().toString());
        data.putInt("data_version", 1);
        var source = viewer.createCommandSourceStack();
        var finder = server.getCommands().getDispatcher().getRoot().getChild("finder");
        Runnable click = () -> org.leavesmc.leaves.carpet.CarpetOrgPages.customClick(viewer, id, java.util.Optional.of(data));
        var savedViewer = read(viewerFile);
        rules.set("commandXpTransfer", "false");
        click.run();
        check(read(file).getIntOr("XpLevel", -1) > 0 && savedViewer.equals(read(viewerFile)), "XP disabled");
        rules.set("commandXpTransfer", "ops");
        if (!finder.getChild("xp").canUse(source)) {
            click.run();
            check(read(file).getIntOr("XpLevel", -1) > 0 && savedViewer.equals(read(viewerFile)), "hidden XP disabled");
            return;
        }
        click.run();
        var claimed = org.leavesmc.leaves.carpet.CarpetOrgExperience.read(viewer);
        check(read(file).getIntOr("XpLevel", -1) == 0 && claimed.intValueExact() == 90, "XP claim");
        click.run();
        check(org.leavesmc.leaves.carpet.CarpetOrgExperience.read(viewer).equals(claimed), "XP duplicate");
        // Restore the viewer state just before the first credit. The source save already holds its debit.
        var key = new org.bukkit.NamespacedKey("leaves", "carpet_org_xp_claim");
        String token = read(viewerBackup).getCompoundOrEmpty("BukkitValues").getStringOr(key.toString(), "");
        check(!token.isEmpty(), "XP saved receipt");
        viewer.getBukkitEntity().getPersistentDataContainer().set(key, org.bukkit.persistence.PersistentDataType.STRING, token);
        org.leavesmc.leaves.carpet.CarpetOrgExperience.write(viewer, java.math.BigInteger.ZERO);
        viewer.getBukkitEntity().saveData();
        click.run();
        check(org.leavesmc.leaves.carpet.CarpetOrgExperience.read(viewer).equals(claimed)
                && !read(viewerFile).getCompoundOrEmpty("BukkitValues").contains(key.toString()), "XP recovery");
        Bukkit.getLogger().info("[FAKE] PASS opt-in offline XP permission, atomic debit, duplicate rejection and restart recovery");
    }

    private int open(ServerPlayer viewer, NameAndId target, boolean ender) throws Exception {
        return server.getCommands().getDispatcher().execute("player " + target.id() + (ender ? " enderChest" : " inventory"),
            viewer.createCommandSourceStack().withSuppressedOutput());
    }

    private static CompoundTag read(Path file) throws Exception {
        return NbtIo.readCompressed(file, NbtAccounter.create(64L << 20));
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Carpet offline inventory " + detail);
    }
}
