package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.bot.BotUtil;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Three sequential boots of a disposable, otherwise empty test world. The fault cases deliberately log IO errors. */
final class CompatFakeStorageTest implements Listener {
    private static final String NAME = "CFPersist";
    private static final String KEY = NAME.toLowerCase(Locale.ROOT);
    private final MinecraftServer server = MinecraftServer.getServer();
    private final BotList bots = server.getBotList();
    private final Path roster = server.storageSource.getLevelPath(new LevelResource("carpet_fakeplayer.dat"));
    private final String world = server.overworld().uuid.toString();
    private final PhaseOneTest rules;

    CompatFakeStorageTest(PhaseOneTest rules) { this.rules = rules; }

    void run(String pass) throws Exception {
        check(Bukkit.isPrimaryThread() && server.overworld().isFlat() && Bukkit.getOnlinePlayers().isEmpty()
            && bots.bots.isEmpty() && Files.isRegularFile(roster.resolveSibling("leaves-storage-test-only")), "disposable world required");
        rules.set("fakePlayerResident", false);
        rules.set("fakePlayerUseOfflinePlayerUUID", false);
        switch (pass) {
            case "save" -> {
                check(Files.notExists(roster) || read().isEmpty(), "empty Carpet roster");
                rules.set("largeEnderChest", true);
                var actor = create();
                actor.getInventory().setItem(0, new ItemStack(Items.HONEY_BOTTLE, 3));
                actor.getEnderChestInventory().setItem(53, new ItemStack(Items.EMERALD, 11));
                actor.experienceLevel = 8;
                actor.totalExperience = 112;
                rules.set("largeEnderChest", false);
                verify(actor);
                // Leave online until server shutdown. No explicit /player kill or resident save.
            }
            case "recover" -> {
                check(read().size() == 1 && read().getCompoundOrEmpty(KEY).getBooleanOr("manual", false), "manual roster");
                bots.loadResume(world);
                check(bots.getBotByName(NAME) == null, "residency disabled");
                var stranger = PhaseTwoPlayer.create(server.overworld(), "CFUnknown", new BlockPos(8, 224, 7));
                try {
                    var state = BotCreateState.builder(NAME, stranger.getBukkitEntity().getLocation()).name(NAME)
                        .creator(stranger.getBukkitEntity()).build();
                    check(bots.createCarpetBot(state, GameType.SURVIVAL, false) == null && bots.hasSavedCarpetBot(NAME),
                        "unauthorized manual claim");
                } finally {
                    PhaseTwoPlayer.remove(stranger);
                }
                rules.set("fakePlayerUseOfflinePlayerUUID", true);
                var actor = create();
                verify(actor);
                check(!bots.hasSavedCarpetBot(NAME), "manual claim");
                rules.set("fakePlayerResident", true);
                bots.saveAllResumeBots();
                check(bots.hasSavedCarpetBot(NAME), "active snapshot");
                var stored = roster.resolveSibling("carpet_fakeplayerdata").resolve(actor.getStringUUID() + ".dat");
                var inventory = roster.resolveSibling("carpet_fakeplayer_inventories").resolve(BotUtil.getBotUUID(KEY) + ".dat");
                var lastGood = Files.readAllBytes(stored);
                failWrite(stored, actor, true);
                check(java.util.Arrays.equals(lastGood, Files.readAllBytes(stored)), "old snapshot retained");
                failWrite(roster, actor, false);
                check(Files.notExists(inventory) && read().contains(KEY), "inventory transaction rolled back");
                actor.getInventory().getItem(0).grow(1);
                check(bots.removeBot(actor, BotRemoveEvent.RemoveReason.INTERNAL, null, true, true), "retry snapshot");
                var data = read();
                check(data.size() == 1 && data.contains(KEY), "no unrelated records");
                data.put("cfbroken", new CompoundTag());
                NbtIo.writeCompressed(data, roster);
            }
            case "verify" -> {
                check(read().size() == 2 && read().contains("cfbroken"), "malformed record in fixture");
                rules.set("fakePlayerResident", true);
                bots.loadResume(world);
                var actor = bots.getBotByName(NAME);
                check(actor != null && actor.getMainHandItem().getCount() == 4, "valid sibling restored exactly once");
                actor.getMainHandItem().shrink(1);
                verify(actor);
                check(bots.getBotByName("cfbroken") == null && read().contains("cfbroken"), "invalid record preserved");
                check(bots.removeBot(actor, BotRemoveEvent.RemoveReason.COMMAND, null, true, false), "retire");
                actor = create();
                verify(actor);
                actor.getInventory().clearContent();
                actor.getEnderChestInventory().clearContent();
                check(bots.removeBot(actor, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false), "cleanup");
                rules.set("fakePlayerResident", false);
            }
            case "unload" -> unload();
            default -> throw new IllegalArgumentException(pass);
        }
        Bukkit.getLogger().info("[FAKE] PASS storage " + pass);
    }

    @EventHandler public void veto(WorldUnloadEvent event) {
        if (event.getWorld().getEnvironment() == org.bukkit.World.Environment.NETHER) event.setCancelled(true);
    }

    private void unload() throws Exception {
        var level = server.getLevel(Level.NETHER);
        check(level != null && level.players().isEmpty() && !bots.hasSavedCarpetBot(NAME), "empty nether");
        var at = new Location(level.getWorld(), 7.5, 125, 7.5);
        var actor = bots.createCarpetBot(BotCreateState.builder(NAME, at).name(NAME).build(), GameType.SURVIVAL, false);
        check(actor != null, "nether actor");
        actor.getInventory().setItem(0, new ItemStack(Items.EMERALD, 7));
        Bukkit.getPluginManager().registerEvents(this, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            check(!Bukkit.unloadWorld(level.getWorld(), true) && bots.getBotByName(NAME) == actor
                && !bots.hasSavedCarpetBot(NAME), "world plugin veto");
        } finally {
            HandlerList.unregisterAll(this);
        }
        var file = roster.resolveSibling("carpet_fakeplayerdata").resolve(actor.getStringUUID() + ".dat");
        Files.createDirectory(file);
        try {
            check(!Bukkit.unloadWorld(level.getWorld(), true) && server.getLevel(Level.NETHER) == level
                && bots.getBotByName(NAME) == actor && !actor.hasDisconnected() && actor.getMainHandItem().getCount() == 7,
                "IO failure must cancel unload");
        } finally {
            Files.delete(file);
        }
        check(Bukkit.unloadWorld(level.getWorld(), true) && server.getLevel(Level.NETHER) == null
            && bots.getBotByName(NAME) == null && bots.hasSavedCarpetBot(NAME), "retry unload");
        actor = create();
        check(actor.getMainHandItem().getCount() == 7, "inventory survived retried unload");
        actor.getInventory().clearContent();
        check(bots.removeBot(actor, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false), "nether cleanup");
    }

    private CompoundTag read() throws Exception {
        return NbtIo.readCompressed(roster, NbtAccounter.create(1L << 20));
    }

    private ServerBot create() {
        var at = new Location(server.overworld().getWorld(), 7.5, 224, 7.5);
        var actor = bots.createCarpetBot(BotCreateState.builder(NAME, at).name(NAME).build(), GameType.SURVIVAL, false);
        check(actor != null, "spawn");
        return actor;
    }

    private void verify(ServerBot actor) {
        check(actor == bots.getBotByName(NAME) && !actor.hasDisconnected() && !actor.getAbilities().instabuild
            && actor.getMainHandItem().is(Items.HONEY_BOTTLE) && actor.getMainHandItem().getCount() == 3
            && actor.getEnderChestInventory().getItem(53).getCount() == 11 && actor.experienceLevel == 8
            && actor.totalExperience == 112, "inventory and experience");
    }

    private void failWrite(Path target, ServerBot actor, boolean resume) throws Exception {
        var backup = target.resolveSibling(target.getFileName() + ".storage-test");
        Files.move(target, backup);
        try {
            Files.createDirectory(target);
            check(!bots.removeBot(actor, resume ? BotRemoveEvent.RemoveReason.INTERNAL : BotRemoveEvent.RemoveReason.COMMAND,
                    null, true, resume), "write failure rejected");
            verify(actor);
            check(bots.hasSavedCarpetBot(NAME), "previous index retained");
        } finally {
            if (Files.isDirectory(target)) Files.delete(target);
            Files.move(backup, target);
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Carpet storage " + detail);
    }
}
