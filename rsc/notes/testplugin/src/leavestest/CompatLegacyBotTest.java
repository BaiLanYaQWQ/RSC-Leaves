package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.command.bot.BotCommand;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Standalone regression plugin. Run save, then verify on the same disposable world. Use fault on a fresh copy. */
public final class CompatLegacyBotTest extends JavaPlugin {
    private static final String MANUAL = "LegacyManual", RESIDENT = "LegacyResident", PEER = "CarpetPeer";
    private MinecraftServer server;
    private BotList bots;

    @Override public void onEnable() {
        String pass = System.getProperty("carpet.test.legacyBot");
        if (pass == null || !Files.isRegularFile(Path.of("leaves-legacy-bot-test-only"))
                || !"127.0.0.1".equals(getServer().getIp()) || getServer().getOnlineMode()) return;
        getServer().getScheduler().runTaskLater(this, () -> {
            try {
                server = MinecraftServer.getServer();
                bots = server.getBotList();
                check(server.overworld().isFlat() && Bukkit.getOnlinePlayers().isEmpty() && LeavesConfig.modify.fakeplayer.enable
                    && LeavesConfig.modify.fakeplayer.canResident && LeavesConfig.modify.fakeplayer.canManualSaveAndLoad
                    && FakePlayerCompatConfig.fakePlayerResident, "fixture flags");
                server.overworld().getWorld().getChunkAt(0, 0);
                switch (pass) {
                    case "save" -> save();
                    case "verify" -> verify();
                    case "fault" -> fault();
                    case "unload" -> unload();
                    case "restore" -> restore();
                    default -> throw new IllegalArgumentException(pass);
                }
                getLogger().info("PASS legacy bot " + pass);
            } catch (Exception | AssertionError failure) {
                getLogger().log(java.util.logging.Level.SEVERE, "FAILED legacy bot " + pass, failure);
            } finally {
                // Finish synchronous fixture saves on a running server. Paper uses a one-second
                // shutdown watchdog budget measured from the start of the current tick.
                Bukkit.getScheduler().runTask(this, Bukkit::shutdown);
            }
        }, 7L);
    }

    private void save() throws Exception {
        check(bots.bots.isEmpty() && bots.getManualSavedBotList().isEmpty(), "clean start");
        var manual = create(MANUAL, false, 3);
        var peer = create(PEER, true, 6);
        var account = PhaseTwoPlayer.create(server.overworld(), "BotTester", new BlockPos(8, 224, 7));
        var player = account.getBukkitEntity();
        var source = account.createCommandSourceStack();
        var grants = player.addAttachment(this);
        try {
            var root = server.getCommands().getDispatcher().getRoot().getChild("bot");
            check(root != null && !player.isOp() && !root.canUse(source) && !BotCommand.hasPermission(player, "save"),
                "unprivileged command root");
            check(!command(source, "bot save " + MANUAL) && bots.getBotByName(MANUAL) == manual, "save forbidden");
            grants.setPermission("bukkit.command.bot.save", true);
            check(root.canUse(source) && BotCommand.hasPermission(player, "save") && !BotCommand.hasPermission(player, "load"),
                "single bukkit grant");
            check(!command(source, "bot save " + PEER) && bots.getBotByName(PEER) == peer, "no Carpet target");
            check(command(source, "bot save " + MANUAL) && bots.getBotByName(MANUAL) == null, "manual save");
            check(indexed("fakeplayer.dat", MANUAL) && !bots.hasSavedCarpetBot(MANUAL), "manual storage");
            check(!command(source, "bot load " + MANUAL) && bots.getBotByName(MANUAL) == null, "load forbidden");
            grants.unsetPermission("bukkit.command.bot.save");
            grants.setPermission("leaves.command.bot.load", true);
            check(command(source, "bot load " + MANUAL.toLowerCase(Locale.ROOT)), "legacy load grant");
            verifyActor(MANUAL, false, 3);
            check(!indexed("fakeplayer.dat", MANUAL) && !BotCommand.hasPermission(player, "save"), "consumed manual file");
            grants.unsetPermission("leaves.command.bot.load");
            for (String base : new String[]{"bukkit.command.bot", "leaves.command.bot"}) {
                grants.setPermission(base, true);
                check(BotCommand.hasPermission(player, "save") && BotCommand.hasPermission(player, "load")
                    && root.getChild("remove").canUse(source) && command(source, "bot list"), "base grant " + base);
                grants.unsetPermission(base);
            }
            check(!root.canUse(source), "revoked grant");
            var op = server.createCommandSourceStack();
            check(command(op, "bot save " + MANUAL), "console manual save");
            var resident = create(RESIDENT, false, 9);
            check(!command(op, "player " + RESIDENT + " kill") && bots.getBotByName(RESIDENT) == resident, "no Leaves target");
            check(!command(op, "bot remove " + PEER) && bots.getBotByName(PEER) == peer, "no crossed remove");
            bots.saveAllResumeBots();
            check(indexed("resume_fakeplayer.dat", RESIDENT) && !indexed("resume_fakeplayer.dat", PEER)
                && indexed("carpet_fakeplayer.dat", PEER) && !indexed("carpet_fakeplayer.dat", RESIDENT), "independent indexes");
        } finally {
            player.removeAttachment(grants);
            PhaseTwoPlayer.remove(account);
        }
    }

    private void verify() throws Exception {
        check(bots.getBotByName(MANUAL) == null && indexed("fakeplayer.dat", MANUAL), "manual bot remained offline");
        verifyActor(RESIDENT, false, 9);
        verifyActor(PEER, true, 6);
        check(!indexed("resume_fakeplayer.dat", RESIDENT) && !indexed("carpet_fakeplayer.dat", PEER), "fresh resident claims");
        var source = server.createCommandSourceStack();
        check(!command(source, "bot load " + PEER), "no manual Carpet record");
        check(command(source, "bot load " + MANUAL), "manual load after restart");
        verifyActor(MANUAL, false, 3);
        check(bots.bots.size() == 3, "three actors exactly once");
        for (String name : new String[]{MANUAL, RESIDENT, PEER}) {
            var actor = bots.getBotByName(name);
            actor.getInventory().clearContent();
            actor.getEnderChestInventory().clearContent();
            check(bots.removeBot(actor, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false), "cleanup " + name);
        }
    }

    private void fault() throws Exception {
        check(bots.bots.isEmpty() && bots.getManualSavedBotList().isEmpty(), "clean fault fixture");
        testMoveFallback();
        var actor = create(MANUAL, false, 3);
        bots.saveAllResumeBots();
        check(indexed("resume_fakeplayer.dat", MANUAL), "pre-existing automatic backup");
        var target = root("fakeplayerdata").resolve(actor.getStringUUID() + ".dat");
        for (var file : new Path[]{target, root("fakeplayer.dat")}) {
            check(Files.notExists(file), "no existing file at " + file);
            Files.createDirectory(file);
            try {
                boolean result = command(server.createCommandSourceStack(), "bot save " + MANUAL);
                check(!result && bots.getBotByName(MANUAL) == actor && !actor.hasDisconnected()
                    && bots.getManualSavedBotList().isEmpty(), "failed save must retain the actor and its old index: " + file);
                verifyActor(MANUAL, false, 3);
                check(indexed("resume_fakeplayer.dat", MANUAL), "automatic backup retained");
            } finally {
                Files.delete(file);
            }
        }
        var index = root("resume_fakeplayer.dat");
        var backup = index.resolveSibling("resume_fakeplayer.dat.test-hold");
        Files.move(index, backup);
        try {
            Files.createDirectory(index);
            check(!command(server.createCommandSourceStack(), "bot save " + MANUAL) && bots.getBotByName(MANUAL) == actor
                && bots.getManualSavedBotList().isEmpty() && bots.getResumeBotList().contains(MANUAL.toLowerCase(Locale.ROOT)),
                "failed index transfer keeps the old owner");
        } finally {
            Files.delete(index);
            Files.move(backup, index);
        }
        check(command(server.createCommandSourceStack(), "bot save " + MANUAL) && !indexed("resume_fakeplayer.dat", MANUAL),
            "retry save");
        check(command(server.createCommandSourceStack(), "bot load " + MANUAL), "retry load");
        verifyActor(MANUAL, false, 3);
    }

    private void unload() throws Exception {
        var nether = server.getLevel(Level.NETHER);
        check(nether != null && nether.players().isEmpty() && bots.bots.isEmpty(), "clean nether");
        var manual = create(MANUAL, false, 3, nether.getWorld());
        var resident = create(RESIDENT, false, 9, nether.getWorld());
        var source = server.createCommandSourceStack();
        check(command(source, "bot save " + MANUAL), "manual nether snapshot");
        var path = root("resume_fakeplayerdata").resolve(resident.getStringUUID() + ".dat");
        LeavesConfig.modify.fakeplayer.canResident = false;
        try {
            check(!Bukkit.unloadWorld(nether.getWorld(), true) && bots.getBotByName(RESIDENT) == resident,
                "existing non-resident still owns its world");
        } finally {
            LeavesConfig.modify.fakeplayer.canResident = true;
        }
        boolean failedSafely;
        Files.createDirectory(path);
        try {
            failedSafely = !Bukkit.unloadWorld(nether.getWorld(), true) && bots.getBotByName(RESIDENT) == resident
                && !resident.hasDisconnected() && server.getLevel(Level.NETHER) == nether;
        } finally {
            Files.delete(path);
        }
        if (server.getLevel(Level.NETHER) != null) check(Bukkit.unloadWorld(nether.getWorld(), true), "retry nether unload");
        check(!command(source, "bot load " + MANUAL), "no target world");
        boolean retained = indexed("fakeplayer.dat", MANUAL)
            && Files.isRegularFile(root("fakeplayerdata").resolve(manual.getStringUUID() + ".dat"));
        check(failedSafely && retained, "unload failure protected=" + failedSafely + ", absent world snapshot retained=" + retained);
    }

    private void restore() throws Exception {
        check(bots.getBotByName(MANUAL) == null, "nether manual bot remained offline");
        verifyActor(RESIDENT, false, 9);
        check(command(server.createCommandSourceStack(), "bot load " + MANUAL), "manual nether restore");
        verifyActor(MANUAL, false, 3);
        for (String name : new String[]{MANUAL, RESIDENT}) {
            var actor = bots.getBotByName(name);
            check(actor.level() == server.getLevel(Level.NETHER), "restored dimension");
            actor.getInventory().clearContent();
            actor.getEnderChestInventory().clearContent();
            check(bots.removeBot(actor, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false), "nether cleanup");
        }
    }

    private void testMoveFallback() throws Exception {
        String directory = System.getProperty("carpet.test.legacyBotOtherVolume");
        if (directory == null) return;
        var method = Class.forName("org.leavesmc.leaves.bot.CarpetBotInventoryStore")
            .getDeclaredMethod("movePrepared", Path.class, Path.class, boolean.class);
        method.setAccessible(true);
        var staged = Files.createTempFile(Path.of(directory), "legacy-bot-test-", ".tmp");
        var target = Files.createTempFile(root("fakeplayerdata"), "legacy-bot-test-", ".tmp");
        try {
            Files.writeString(staged, "validated");
            try {
                method.invoke(null, staged, target, true);
                throw new AssertionError("Use a different filesystem for the move fallback test");
            } catch (java.lang.reflect.InvocationTargetException expected) {
                check(expected.getCause() instanceof java.nio.file.AtomicMoveNotSupportedException,
                    "Carpet rejected unsupported atomic move");
            }
            method.invoke(null, staged, target, false);
            check(Files.notExists(staged) && Files.readString(target).equals("validated"), "Leaves move fallback");
            getLogger().info("PASS legacy move fallback and strict Carpet replacement");
        } finally {
            Files.deleteIfExists(staged);
            Files.deleteIfExists(target);
        }
    }

    private boolean command(CommandSourceStack source, String command) throws Exception {
        try {
            return server.getCommands().getDispatcher().execute(command, source.withSuppressedOutput()) > 0;
        } catch (CommandSyntaxException denied) {
            return false;
        }
    }

    private ServerBot create(String name, boolean carpet, int count) {
        return create(name, carpet, count, server.overworld().getWorld());
    }

    private ServerBot create(String name, boolean carpet, int count, org.bukkit.World world) {
        var at = new Location(world, 7.5, Math.min(224, world.getMaxHeight() - 3), 7.5);
        var bot = bots.createNewBot(BotCreateState.builder(name, at).name(name).build(), carpet);
        check(bot != null && bot.isCarpetBot() == carpet, "create " + name);
        bot.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.EMERALD, count));
        bot.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        bot.getEnderChestInventory().setItem(18, new ItemStack(Items.DIAMOND, count));
        bot.experienceLevel = count;
        return bot;
    }

    private void verifyActor(String name, boolean carpet, int count) {
        var bot = bots.getBotByName(name);
        check(bot != null && bot.isCarpetBot() == carpet && bot.getScoreboardName().equals(name)
            && bot.getMainHandItem().is(Items.EMERALD) && bot.getMainHandItem().getCount() == count
            && bot.getOffhandItem().is(Items.SHIELD) && bot.getEnderChestInventory().getItem(18).getCount() == count
            && bot.experienceLevel == count, "actor restored " + name);
    }

    private Path root(String name) {
        return server.storageSource.getLevelPath(new LevelResource(name));
    }

    private boolean indexed(String path, String name) throws Exception {
        return NbtIo.readCompressed(root(path), NbtAccounter.create(1L << 20)).contains(name.toLowerCase(Locale.ROOT));
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Legacy bot " + detail);
    }
}
