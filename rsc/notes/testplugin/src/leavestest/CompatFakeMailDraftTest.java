package leavestest;

import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.carpet.CarpetOrgMail;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Standalone isolated regression. Run save, verify, recheck in three JVMs against the same
 * disposable flat world, with leaves-mail-test-only and -Dcarpet.test.mailDraft=<pass>.
 */
public final class CompatFakeMailDraftTest extends JavaPlugin implements Listener {
    private static final NamespacedKey RECEIPT = new NamespacedKey("leaves", "carpet_mail_receipt");
    private MinecraftServer server;
    private ServerPlayer from;
    private ServerPlayer to;
    private Path folder;
    private boolean denyOpen, closeOnDrag;
    private int drops, drags;
    private CompatFakeOrgDropTest dropTest;

    @Override public void onEnable() {
        String pass = System.getProperty("carpet.test.mailDraft");
        if (pass == null || !Files.isRegularFile(Path.of("leaves-mail-test-only"))
            || !"127.0.0.1".equals(getServer().getIp()) || getServer().getOnlineMode()) return;
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskLater(this, () -> {
            try {
                server = MinecraftServer.getServer();
                check(server.overworld().isFlat() && Bukkit.getOnlinePlayers().isEmpty(), "disposable world");
                server.overworld().getWorld().getChunkAt(0, 0);
                folder = server.getWorldPath(LevelResource.ROOT).resolve("config/carpet-org-addition/express");
                GeneralCompatConfig.commandMail = "true";
                boolean fresh = pass.equals("save") || pass.equals("inventorySave") || pass.equals("shadowSave")
                    || pass.equals("dropSave") || pass.equals("dropBackupSave");
                from = player("MailboxFrom", fresh);
                to = player("MailboxTo", fresh);
                switch (pass) {
                    case "dropSave", "dropVerify", "dropRecheck", "dropBackupSave", "dropBackupVerify" -> {
                        dropTest = new CompatFakeOrgDropTest(from, to);
                        dropTest.run(pass);
                    }
                    case "shadowSave", "shadowVerify", "shadowRecheck", "shadowConflict" -> CompatFakeOrgShadowTest.run(pass, from, to);
                    case "inventorySave", "inventoryVerify", "inventoryRecheck" -> CompatFakeOrgCustodyTest.run(pass, from, to);
                    case "save" -> save();
                    case "verify" -> verify();
                    case "recheck" -> recheck();
                    default -> throw new IllegalArgumentException(pass);
                }
                getLogger().info("PASS mail draft " + pass);
            } catch (Exception | AssertionError failure) {
                getLogger().log(java.util.logging.Level.SEVERE, "FAILED mail draft " + pass, failure);
            } finally {
                PhaseTwoPlayer.remove(from);
                PhaseTwoPlayer.remove(to);
                // Finish synchronous fixture saves on a running server. Paper uses a one-second
                // shutdown watchdog budget measured from the start of the current tick.
                Bukkit.getScheduler().runTask(this, Bukkit::shutdown);
            }
        }, 7L);
    }

    private ServerPlayer player(String name, boolean fresh) {
        var id = UUID.nameUUIDFromBytes(("isolated-mail-test:" + name).getBytes(StandardCharsets.UTF_8));
        var path = server.getPlayerList().playerIo.getPlayerDir().toPath().resolve(id + ".dat");
        check(fresh != Files.exists(path), "fixture player data " + name);
        var profile = new GameProfile(id, name);
        var actor = new ServerPlayer(server, server.overworld(), profile, ClientInformation.createDefault());
        actor.snapTo(5.5, 224, 6.5, 180, 32);
        new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND) {
            @Override public boolean isConnected() { return true; }
            @Override public boolean isMemoryConnection() { return false; }
        }, actor, CommonListenerCookie.createInitial(profile, false)) {
            @Override public boolean hasClientLoaded() { return true; }
            @Override public void send(Packet<?> packet, ChannelFutureListener listener) {}
        };
        if (!fresh) {
            server.getPlayerList().loadPlayerData(actor.nameAndId());
            actor.getBukkitEntity().loadData();
        }
        actor.level().addNewPlayer(actor);
        return actor;
    }

    @EventHandler public void opened(InventoryOpenEvent event) {
        if (denyOpen && from != null && event.getPlayer() == from.getBukkitEntity()) event.setCancelled(true);
    }

    @EventHandler public void dropped(PlayerDropItemEvent event) throws Exception {
        if (from == null || event.getPlayer() != from.getBukkitEntity()) return;
        if (dropTest != null) {
            dropTest.snapshot(event);
            return;
        }
        drops++;
        event.setCancelled(true);
    }

    @EventHandler public void dragged(InventoryDragEvent event) {
        if (from == null || event.getWhoClicked() != from.getBukkitEntity()) return;
        drags++;
        if (closeOnDrag) from.closeContainer();
        else event.setCancelled(true);
    }

    private void drag() {
        var menu = from.containerMenu;
        menu.clicked(-999, 0, ContainerInput.QUICK_CRAFT, from);
        menu.clicked(1, 1, ContainerInput.QUICK_CRAFT, from);
        menu.clicked(2, 1, ContainerInput.QUICK_CRAFT, from);
        menu.clicked(-999, 2, ContainerInput.QUICK_CRAFT, from);
    }

    private boolean savedCursor() throws Exception {
        var path = server.getPlayerList().playerIo.getPlayerDir().toPath().resolve(from.getStringUUID() + ".dat");
        return !NbtIo.readCompressed(path, net.minecraft.nbt.NbtAccounter.create(64L << 20)).getListOrEmpty("CarpetOrgEscrowCursor").isEmpty();
    }

    private CompoundTag parcel() throws Exception {
        return NbtIo.read(folder.resolve("1.nbt"));
    }

    private boolean collect() throws Exception {
        return CarpetOrgMail.take(to, 1, CarpetOrgMail.Operation.COLLECT);
    }

    private void save() throws Exception {
        check(!Files.exists(folder.resolve("1.nbt")), "empty mailbox");
        denyOpen = true;
        check(CarpetOrgMail.multiple(from, to.nameAndId()) == 0 && !parcel().contains("_lophine_draft"), "open veto");
        denyOpen = false;
        from.getInventory().setItem(0, new ItemStack(Items.GOLD_INGOT, 12));
        check(CarpetOrgMail.multiple(from, to.nameAndId()) == 1 && parcel().getListOrEmpty("draft_slots").size() == 27, "draft opened");
        var menu = from.containerMenu;
        check(menu.quickMoveStack(from, 54).isEmpty() && from.getInventory().countItem(Items.GOLD_INGOT) == 12,
            "deny shift move outside transaction");
        menu.clicked(54, 0, ContainerInput.PICKUP, from);
        drag();
        check(drags == 1 && menu.getCarried().getCount() == 12 && parcel().getListOrEmpty("items").isEmpty(), "cancelled drag");
        closeOnDrag = true;
        drag();
        check(drags == 2 && from.containerMenu == from.inventoryMenu && from.getInventory().countItem(Items.GOLD_INGOT) == 12
            && !collect(), "reentrant drag close");
        check(CarpetOrgMail.multiple(from, to.nameAndId()) == 1, "second open");
        menu = from.containerMenu;
        menu.clicked(54, 0, ContainerInput.QUICK_MOVE, from);
        check(menu.getSlot(0).getItem().getCount() == 12 && !collect(), "active draft hidden");
        from.getBukkitEntity().setPersistent(false);
        menu.clicked(0, 0, ContainerInput.THROW, from);
        check(drops == 0 && menu.getSlot(0).getItem().getCount() == 12 && from.getInventory().countItem(Items.GOLD_INGOT) == 0,
            "rollback emits no drops");
        from.getBukkitEntity().setPersistent(true);
        menu.clicked(0, 0, ContainerInput.THROW, from);
        check(drops == 1 && menu.getSlot(0).getItem().getCount() == 11 && from.getInventory().countItem(Items.GOLD_INGOT) == 1,
            "Paper returned the cancelled drop");
        menu.clicked(0, 1, ContainerInput.PICKUP, from);
        check(menu.getSlot(0).getItem().getCount() == 5 && menu.getCarried().getCount() == 6
            && savedCursor(), "in-flight cursor");
        to.getInventory().setItem(0, new ItemStack(Items.IRON_INGOT, 2));
        check(CarpetOrgMail.send(to, from.nameAndId()) == 2 && !collect(), "open draft number protected");
        check(CarpetOrgMail.take(to, 2, CarpetOrgMail.Operation.RECALL), "recall peer");
        // Leave the last acknowledged image in a replayable journal and the older copy
        // on disk. Do not invoke removed() during fixture cleanup, as in an abrupt exit.
        var pending = new CompoundTag();
        pending.putString("player", from.getStringUUID());
        pending.putString("token", from.getBukkitEntity().getPersistentDataContainer().get(RECEIPT, PersistentDataType.STRING));
        var after = parcel();
        after.put("items", new ListTag());
        pending.put("after", after);
        NbtIo.write(pending, folder.resolve("1.txn"));
        Files.delete(folder.resolve("1.nbt"));
        from.containerMenu = from.inventoryMenu;
    }

    private void verify() throws Exception {
        check(from.getInventory().countItem(Items.GOLD_INGOT) == 1 && Files.exists(folder.resolve("1.txn")), "cold restart before recovery");
        var observe = CarpetOrgMail.class.getDeclaredMethod("observe", ServerPlayer.class);
        observe.setAccessible(true);
        GeneralCompatConfig.commandMail = "false";
        from.tickCount = 2;
        for (int i = 1; i < 36; i++) from.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
        observe.invoke(null, from);
        check(savedCursor(), "defer when inventory full");
        for (int i = 1; i < 36; i++) from.getInventory().setItem(i, ItemStack.EMPTY);
        from.tickCount = 20;
        observe.invoke(null, from);
        observe.invoke(null, from);
        check(from.getInventory().countItem(Items.GOLD_INGOT) == 7 && !savedCursor(),
            "recover cursor once while mail disabled");
        GeneralCompatConfig.commandMail = "true";
        check(!CarpetOrgMail.take(from, 1, CarpetOrgMail.Operation.COLLECT), "owner cannot claim recipient's mail");
        check(!Files.exists(folder.resolve("1.txn")) && !parcel().contains("_lophine_draft") && !parcel().contains("draft_slots"),
            "publish committed draft after restart");
        check(collect() && !collect() && to.getInventory().countItem(Items.GOLD_INGOT) == 5, "recover authoritative slots once");
    }

    private void recheck() throws Exception {
        check(!collect() && to.getInventory().countItem(Items.GOLD_INGOT) == 5 && to.getInventory().countItem(Items.IRON_INGOT) == 2
            && from.getInventory().countItem(Items.GOLD_INGOT) == 7 && !savedCursor(),
            "conserved assets across repeated restart");
        check(CarpetOrgMail.multiple(from, to.nameAndId()) == 1, "fresh draft");
        from.containerMenu.clicked(54, 0, ContainerInput.QUICK_MOVE, from);
        var malformed = parcel();
        malformed.put("draft_slots", new ListTag());
        NbtIo.write(malformed, folder.resolve("3.nbt"));
        from.containerMenu.clicked(1, 0, ContainerInput.PICKUP, from);
        GeneralCompatConfig.commandMail = "false";
        from.closeContainer();
        GeneralCompatConfig.commandMail = "true";
        check(collect() && to.getInventory().countItem(Items.GOLD_INGOT) == 6, "publish on close after rule disabled");
        try {
            CarpetOrgMail.take(to, 3, CarpetOrgMail.Operation.COLLECT);
            throw new AssertionError("malformed draft must not publish");
        } catch (java.io.IOException expected) {
            check(NbtIo.read(folder.resolve("3.nbt")).equals(malformed), "preserve malformed draft");
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
