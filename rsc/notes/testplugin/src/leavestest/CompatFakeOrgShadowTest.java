package leavestest;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import org.leavesmc.leaves.carpet.CarpetOrgMail;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.nio.file.Files;
import java.nio.file.Path;

/** Run CompatFakeMailDraftTest with shadowSave, shadowVerify, shadowRecheck, shadowConflict (disposable world). */
final class CompatFakeOrgShadowTest {
    private final MinecraftServer server;
    private final ServerPlayer actor;
    private final ServerPlayer target;
    private final Path world, file, actorFile, parcel;

    private CompatFakeOrgShadowTest(ServerPlayer actor, ServerPlayer target) {
        this.server = actor.level().getServer();
        this.actor = actor;
        this.target = target;
        this.world = server.getWorldPath(LevelResource.ROOT);
        this.parcel = world.resolve("config/carpet-org-addition/express/1.nbt");
        var data = server.getPlayerList().playerIo.getPlayerDir().toPath();
        file = data.resolve(target.getStringUUID() + ".dat");
        actorFile = data.resolve(actor.getStringUUID() + ".dat");
    }

    static void run(String pass, ServerPlayer from, ServerPlayer to) throws Exception {
        GeneralCompatConfig.commandItemShadowing = "true";
        var test = new CompatFakeOrgShadowTest(from, to);
        switch (pass) {
            case "shadowSave" -> test.save();
            case "shadowVerify" -> test.verify();
            case "shadowRecheck" -> test.recheck();
            case "shadowConflict" -> test.conflict();
            default -> throw new IllegalArgumentException(pass);
        }
    }

    private ItemStack share(int count) throws Exception {
        actor.getInventory().clearContent();
        actor.getInventory().setItem(0, new ItemStack(Items.DIAMOND, count));
        int result = server.getCommands().getDispatcher().execute("itemshadowing", actor.createCommandSourceStack());
        check(result == 1 && actor.getMainHandItem() == actor.getOffhandItem(), "registered real alias");
        return actor.getMainHandItem();
    }

    private Path receipt(CompoundTag identity) {
        return world.resolve("carpet-org-item-shadow-receipts").resolve(identity.getStringOr("id", "") + ".nbt");
    }

    private void save() throws Exception {
        check(!Files.exists(parcel), "isolated mailbox");
        var shared = share(8);
        actor.getBukkitEntity().saveData();
        check(!read(actorFile).contains("CarpetOrgEscrowShadows"), "unbound stack stays vanilla");
        check(CarpetOrgMail.multiple(actor, target.nameAndId()) == 1, "draft opened");
        var menu = actor.containerMenu;
        actor.getBukkitEntity().setPersistent(false);
        menu.clicked(0, 0, ContainerInput.SWAP, actor);
        actor.getBukkitEntity().setPersistent(true);
        check(menu.getSlot(0).getItem().isEmpty() && shared == actor.getMainHandItem() && shared == actor.getOffhandItem()
            && !NbtIo.read(parcel).contains("draft_slots_shadows"), "failed transaction preserves the actual aliases");
        menu.clicked(0, 0, ContainerInput.SWAP, actor);
        check(menu.getSlot(0).getItem() == shared && actor.getOffhandItem() == shared && actor.getMainHandItem().isEmpty(), "full pointer swap");
        var identity = NbtIo.read(parcel).getListOrEmpty("draft_slots_shadows").getCompoundOrEmpty(0);
        var nativeTag = read(actorFile).getListOrEmpty("CarpetOrgEscrowShadows").getCompoundOrEmpty(0);
        check(identity.getIntOr("slot", -1) == 0 && nativeTag.getIntOr("slot", -1) == 40
            && nativeTag.getStringOr("id", "").equals(identity.getStringOr("id", "x")), "draft and native identity agree");
        shared.shrink(2);
        shared.set(DataComponents.CUSTOM_NAME, Component.literal("canonical"));
        // No click or player autosave occurs after this change. An active pin still has
        // to checkpoint the changed alias, even though both native slot copies are stale.
        actor.tickCount = 2;
        var observe = CarpetOrgMail.class.getDeclaredMethod("observe", ServerPlayer.class);
        observe.setAccessible(true);
        observe.invoke(null, actor);
        var latest = read(receipt(identity)).getCompoundOrEmpty("state");
        check(latest.getIntOr("count", -1) == 6 && latest.getLongOr("revision", -1) > identity.getLongOr("revision", -1),
            "canonical update wins over stale draft");
        target.getBukkitEntity().saveData();
        actor.containerMenu = actor.inventoryMenu;
    }

    private void verify() throws Exception {
        check(actor.getOffhandItem().getCount() == 6 && named(actor.getOffhandItem(), "canonical"), "latest native shadow recovered");
        check(CarpetOrgMail.take(target, 1, CarpetOrgMail.Operation.COLLECT)
            && !CarpetOrgMail.take(target, 1, CarpetOrgMail.Operation.COLLECT), "draft redeemed once");
        var detached = target.getInventory().getItem(0);
        check(detached.getCount() == 6 && named(detached, "canonical") && detached != actor.getOffhandItem()
            && !NbtIo.read(parcel).contains("draft_slots_shadows"), "publication detaches the latest ordinary copy");
        detached.shrink(1);
        check(actor.getOffhandItem().getCount() == 6, "published copy cannot mutate its old owner");
        target.getInventory().clearContent();
        target.getBukkitEntity().saveData();
        PhaseTwoPlayer.remove(target);
        GeneralCompatConfig.playerCommandOpenPlayerInventory = "true";
        GeneralCompatConfig.playerCommandOpenPlayerInventoryOption = "all_player";
        var players = server.getPlayerList();
        players.op(actor.nameAndId());
        try {
            var shared = share(9);
            open("inventory");
            var menu = actor.containerMenu;
            menu.clicked(7, 0, ContainerInput.SWAP, actor);
            check(menu.getSlot(7).getItem() == shared && read(file).getBooleanOr("_lophine_offline_inventory_custody", false),
                "offline custody");
            menu.clicked(7, 1, ContainerInput.PICKUP, actor);
            check(menu.getCarried().getCount() == 5 && shared.getCount() == 4 && menu.getCarried() != shared, "detached split");
            menu.clicked(8, 0, ContainerInput.PICKUP, actor);
            shared.shrink(1);
            shared.set(DataComponents.CUSTOM_NAME, Component.literal("offline"));
            var loaded = players.loadPlayerData(target.nameAndId()).orElseThrow();
            check(!menu.stillValid(actor) && !loaded.contains("_lophine_offline_inventory_custody")
                && !loaded.contains("CarpetOrgEscrowShadows"), "login invalidates and finalizes");
            actor.closeContainer();
            actor.getInventory().clearContent();
            var helmet = new ItemStack(Items.IRON_HELMET);
            actor.getInventory().setItem(0, helmet);
            check(server.getCommands().getDispatcher().execute("itemshadowing", actor.createCommandSourceStack()) == 1, "share helmet");
            open("inventory");
            menu = actor.containerMenu;
            menu.clicked(36, 0, ContainerInput.SWAP, actor);
            var armor = read(file).getListOrEmpty("CarpetOrgEscrowShadows").getCompoundOrEmpty(0);
            check(helmet == menu.getSlot(36).getItem() && armor.getIntOr("slot", -1) == 39, "head slot native mapping");
            helmet.set(DataComponents.CUSTOM_NAME, Component.literal("helmet"));
            actor.closeContainer();
            shared = share(12);
            open("enderChest");
            menu = actor.containerMenu;
            menu.clicked(1, 0, ContainerInput.SWAP, actor);
            check(menu.getSlot(1).getItem() == shared, "ender pointer swap");
            shared.shrink(2);
            shared.set(DataComponents.CUSTOM_NAME, Component.literal("ender"));
            actor.getBukkitEntity().saveData();
            var identity = read(file).getListOrEmpty("CarpetOrgEscrowShadows").getCompoundOrEmpty(0);
            check(identity.getIntOr("kind", -1) == 1 && identity.getIntOr("slot", -1) == 1
                && read(receipt(identity)).getCompoundOrEmpty("state").getIntOr("count", -1) == 10, "ender receipt");
            actor.containerMenu = actor.inventoryMenu;
        } finally {
            players.deop(actor.nameAndId());
        }
    }

    private void recheck() throws Exception {
        check(named(target.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD), "helmet"), "armour receipt finalized");
        var held = target.getInventory().getItem(7);
        var split = target.getInventory().getItem(8);
        var ender = target.getEnderChestInventory().getItem(1);
        check(held.getCount() == 3 && named(held, "offline") && split.getCount() == 5 && !split.has(DataComponents.CUSTOM_NAME), "finalized slots");
        check(ender.getCount() == 10 && named(ender, "ender") && actor.getOffhandItem().getCount() == 10 && actor.getOffhandItem() != ender,
            "interrupted ender custody recovered, detached on login");
        target.getBukkitEntity().saveData();
        check(!read(file).contains("CarpetOrgEscrowShadows") && !read(file).contains("_lophine_offline_inventory_custody"), "native save retires custody");
        var shared = share(5);
        check(CarpetOrgMail.multiple(actor, target.nameAndId()) == 1, "zero draft");
        actor.containerMenu.clicked(0, 0, ContainerInput.SWAP, actor);
        shared.setCount(0);
        actor.getBukkitEntity().saveData();
        actor.closeContainer();
        check(!CarpetOrgMail.take(target, 1, CarpetOrgMail.Operation.COLLECT) && !NbtIo.read(parcel).contains("_lophine_draft"), "zero alias never resurrects");
    }

    private void conflict() throws Exception {
        var shared = share(4);
        check(CarpetOrgMail.multiple(actor, target.nameAndId()) == 1, "conflict draft");
        actor.containerMenu.clicked(0, 0, ContainerInput.SWAP, actor);
        var identity = NbtIo.read(parcel).getListOrEmpty("draft_slots_shadows").getCompoundOrEmpty(0);
        Path path = receipt(identity);
        actor.closeContainer();
        check(shared.getCount() == 4, "closing publishes copies without emptying aliases");
        var canonical = read(path);
        var bad = canonical.copy();
        bad.getCompoundOrEmpty("state").putInt("count", 64);
        NbtIo.writeCompressed(bad, path);
        actor.getBukkitEntity().loadData();
        check(actor.getInventory().isEmpty(), "conflicting native slot quarantined");
        actor.getBukkitEntity().saveData();
        var held = read(actorFile);
        check(held.getListOrEmpty("CarpetOrgEscrowShadows").getCompoundOrEmpty(0).getIntOr("kind", -1) == 2
            && held.getListOrEmpty("CarpetOrgEscrowCursor").size() == 1, "quarantine survives save");
        NbtIo.writeCompressed(canonical, path);
        actor.getBukkitEntity().loadData();
        var observe = CarpetOrgMail.class.getDeclaredMethod("observe", ServerPlayer.class);
        observe.setAccessible(true);
        actor.tickCount = 2;
        observe.invoke(null, actor);
        observe.invoke(null, actor);
        check(actor.getInventory().countItem(Items.DIAMOND) == 4 && !read(actorFile).contains("CarpetOrgEscrowCursor"), "manual repair returns held item once");

        var data = read(actorFile);
        var duplicates = new net.minecraft.nbt.ListTag();
        identity.putInt("kind", 0);
        identity.putInt("slot", 0);
        duplicates.add(identity);
        duplicates.add(identity.copy());
        data.put("CarpetOrgEscrowShadows", duplicates);
        NbtIo.writeCompressed(data, actorFile);
        actor.getBukkitEntity().loadData();
        actor.getBukkitEntity().saveData();
        held = read(actorFile);
        check(actor.getInventory().isEmpty() && held.getListOrEmpty("CarpetOrgEscrowCursor").size() == 1
            && held.getListOrEmpty("CarpetOrgEscrowShadows").getCompoundOrEmpty(1).getIntOr("slot", -1) == 0,
            "duplicate descriptors quarantine one item");
        held.getListOrEmpty("CarpetOrgEscrowShadows").remove(1);
        NbtIo.writeCompressed(held, actorFile);
        actor.getBukkitEntity().loadData();
        observe.invoke(null, actor);
        check(actor.getInventory().countItem(Items.DIAMOND) == 4, "removing duplicate cannot multiply held item");

        var forged = identity.copy();
        forged.putString("id", java.util.UUID.randomUUID().toString());
        forged.putInt("slot", 12);
        forged.putInt("count", 64);
        var orphan = new net.minecraft.nbt.ListTag();
        orphan.add(forged);
        data = read(actorFile);
        data.put("CarpetOrgEscrowShadows", orphan);
        NbtIo.writeCompressed(data, actorFile);
        actor.getBukkitEntity().loadData();
        check(actor.getInventory().countItem(Items.DIAMOND) == 4 && actor.getInventory().getItem(12).isEmpty(),
            "orphan identity cannot mint a spendable slot");
    }

    private void open(String menu) throws Exception {
        String command = "player " + target.getStringUUID() + " " + menu;
        check(server.getCommands().getDispatcher().execute(command, actor.createCommandSourceStack().withSuppressedOutput()) == 1,
            "open offline " + menu);
    }

    private static CompoundTag read(Path file) throws Exception {
        return NbtIo.readCompressed(file, NbtAccounter.create(64L << 20));
    }

    private static boolean named(ItemStack stack, String text) {
        Component value = stack.get(DataComponents.CUSTOM_NAME);
        return value != null && text.equals(value.getString());
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
