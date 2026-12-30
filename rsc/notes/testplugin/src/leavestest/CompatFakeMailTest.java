package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.leavesmc.leaves.carpet.CarpetOrgMail;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

final class CompatFakeMailTest {
    private final PhaseOneTest rules;

    CompatFakeMailTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        var server = MinecraftServer.getServer();
        var dir = server.getWorldPath(LevelResource.ROOT).resolve("config/carpet-org-addition/express");
        Path parcel = dir.resolve("1.nbt");
        Path journal = dir.resolve("1.txn");
        check(!Files.exists(parcel) && !Files.exists(journal), "isolated mailbox");
        var from = PhaseTwoPlayer.create(server.overworld(), "CFMailFrom", new BlockPos(6, 224, 6));
        var to = PhaseTwoPlayer.create(server.overworld(), "CFMailTo", new BlockPos(8, 224, 8));
        var playerDir = server.getPlayerList().playerIo.getPlayerDir().toPath();
        var files = List.of(playerDir.resolve(from.getUUID() + ".dat"), playerDir.resolve(from.getUUID() + ".dat_old"),
            playerDir.resolve(to.getUUID() + ".dat"), playerDir.resolve(to.getUUID() + ".dat_old"));
        check(files.stream().noneMatch(Files::exists), "fresh synthetic UUIDs");
        try {
            rules.set("commandMail", "true");
            from.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 7));
            int id = CarpetOrgMail.send(from, to.nameAndId());
            check(id == 1 && from.getMainHandItem().isEmpty() && Files.exists(parcel), "send");
            check(!CarpetOrgMail.take(from, id, CarpetOrgMail.Operation.COLLECT), "recipient ownership");
            check(!CarpetOrgMail.take(from, id, CarpetOrgMail.Operation.INTERCEPT), "intercept permission");

            // Simulate a power loss after the sender's inventory save but before parcel publication.
            String token = from.getBukkitEntity().getPersistentDataContainer().get(
                new NamespacedKey("leaves", "carpet_mail_receipt"), PersistentDataType.STRING);
            var pending = new CompoundTag();
            pending.putString("player", from.getStringUUID());
            pending.putString("token", token);
            pending.put("after", NbtIo.read(parcel));
            NbtIo.write(pending, journal);
            Files.delete(parcel);
            for (int i = 0; i < 36; i++) to.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
            to.getInventory().setItem(0, new ItemStack(Items.APPLE, 62));
            check(CarpetOrgMail.take(to, id, CarpetOrgMail.Operation.COLLECT) && !Files.exists(journal)
                && to.getInventory().getItem(0).getCount() == 64, "partial collection after recovery");
            to.getInventory().clearContent();
            check(CarpetOrgMail.take(to, id, CarpetOrgMail.Operation.COLLECT)
                && to.getInventory().countItem(Items.APPLE) == 5, "remainder");
            check(!CarpetOrgMail.take(to, id, CarpetOrgMail.Operation.COLLECT), "no double claim");

            from.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.GOLD_INGOT, 3));
            check(CarpetOrgMail.send(from, to.nameAndId()) == 1 && CarpetOrgMail.take(from, 1, CarpetOrgMail.Operation.RECALL)
                && from.getInventory().countItem(Items.GOLD_INGOT) == 3, "recall");
            check(CarpetOrgMail.multiple(from, to.nameAndId()) == 1, "draft");
            from.containerMenu.clicked(54, 0, ContainerInput.QUICK_MOVE, from);
            from.closeContainer();
            check(from.getInventory().countItem(Items.GOLD_INGOT) == 0 && CarpetOrgMail.take(to, 1, CarpetOrgMail.Operation.COLLECT)
                && to.getInventory().countItem(Items.GOLD_INGOT) == 3, "draft close");
            Bukkit.getLogger().info("[FAKE] PASS mail ownership, intercept permission, crash replay, partial and repeated collection, recall and draft");
        } finally {
            from.closeContainer();
            to.closeContainer();
            PhaseTwoPlayer.remove(from);
            PhaseTwoPlayer.remove(to);
            for (Path file : files) Files.deleteIfExists(file);
            Files.deleteIfExists(parcel);
            Files.deleteIfExists(journal);
            rules.set("commandMail", "ops");
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Carpet mail " + detail);
    }
}
