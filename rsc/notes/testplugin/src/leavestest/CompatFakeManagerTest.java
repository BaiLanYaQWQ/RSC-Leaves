package leavestest;

import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.nio.file.Files;
import java.util.List;

final class CompatFakeManagerTest {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final BotList bots = server.getBotList();

    CompatFakeManagerTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        CompatFakeProfileUpgradeTest.run();
        var file = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
            .resolve("config/carpet-org-addition/player_data/CFManager.json");
        check(Files.notExists(file), "unused profile");
        try {
            rules.set("commandPlayer", "ops");
            rules.set("commandPlayerManager", "false");
            rules.set("fakePlayerResident", false);
            rules.set("playerManagerForceComment", true);
            rules.set("fakePlayerSpawnMemoryLeakFix", false);
            check(command("player CFManager spawn at 8 224 8 facing 60 10 in minecraft:overworld in survival") == 1, "spawn");
            check(manager("save CFManager comment") == 0 && Files.notExists(file), "disabled manager");
            rules.set("commandPlayerManager", "ops");
            check(command("player CFManager hotbar 5") == 1 && command("player CFManager jump interval 17") == 1, "actions");
            check(manager("save CFManager") == 0 && manager("save CFManager \"   \"") == 0, "forced comment");
            check(manager("save CFManager sample") == 1 && Files.isRegularFile(file), "save");
            check(manager("save CFManager duplicate") == 0 && manager("save ../CFManager injected") == 0, "duplicate/path");
            check(manager("group add CFManager farm") == 1 && manager("group add CFManager farm") == 0, "group");
            check(manager("modify CFManager comment newName") == 1 && manager("autologin CFManager true") == 1
                && manager("modify CFManager autologin false") == 1 && manager("modify CFManager resave") == 1, "metadata");
            check(manager("modify CFManager startup attack 3t") == 1 && manager("reload") == 1
                && manager("list newName") == 1 && manager("group list group farm") == 1, "reload");
            actor().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 3));
            check(manager("group kill farm") == 1 && bots.getBotByName("CFManager") == null, "group kill");
            // Use a real pre-v4 Org profile, without Leaves' action snapshot. Only an
            // explicit save may replace it.
            var legacy = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            legacy.addProperty("data_version", 3);
            legacy.remove("_leaves_actions");
            legacy.add("hand_action", legacy.remove("simple_action"));
            legacy.remove("startup_action");
            legacy.add("startup", JsonParser.parseString("""
                [{"delay":3,"action":"attack"}]
                """));
            Files.writeString(file, legacy.toString());
            check(manager("reload") == 1 && Files.readString(file).equals(legacy.toString()), "read-only legacy reload");
            check(manager("group spawn farm") == 1 && actor().getInventory().getSelectedSlot() == 4
                && actor().getMainHandItem().getCount() == 3 && actor().getBotActions().stream().anyMatch(a -> a.getName().equals("jump")),
                "recover without duplicating");
            tick(2);
            check(actor().getBotActions().stream().noneMatch(a -> a.getName().equals("attack")), "early startup");
            tick(1);
            check(actor().getBotActions().stream().anyMatch(a -> a.getName().equals("attack")), "startup");
            check(manager("modify CFManager startup attack clear") == 1 && manager("schedule relogin CFManager 2") == 0, "relogin gate");
            var upgraded = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            check(upgraded.get("data_version").getAsInt() == 5 && upgraded.has("simple_action")
                && !upgraded.has("hand_action") && !upgraded.has("startup"), "explicit save writes v5");
            rules.set("fakePlayerSpawnMemoryLeakFix", true);
            var original = actor();
            check(manager("schedule relogin CFManager 2") == 2, "relogin");
            tick(2);
            check(bots.getBotByName("CFManager") == null, "relogin gap");
            tick(1);
            check(actor() != original && actor().getUUID().equals(original.getUUID()) && actor().getMainHandItem().getCount() == 3,
                "relogin identity");
            check(manager("schedule relogin CFManager stop") == 1, "stop online");
            interruptedRelogin();
            reloginTab();
            check(manager("schedule logout CFManager 1 t") == 1, "schedule logout");
            tick(1);
            check(bots.getBotByName("CFManager") == null && manager("schedule login CFManager 2 t") == 1, "schedule login");
            tick(2);
            check(actor().getMainHandItem().getCount() == 3 && manager("safeafk set CFManager 5") == 1
                && manager("safeafk query CFManager") == 5, "safe AFK");
            actor().setHealth(5);
            actor().hurtServer(actor().level(), actor().damageSources().generic(), 1);
            check(bots.getBotByName("CFManager") == null && manager("spawn CFManager") == 1, "safe AFK logout");
            check(manager("batch CFB 1 257 spawn") == 0 && manager("batch CFB 2 1 trial 9 224 9") == 2, "batch limit");
            tick(30);
            check(bots.getBotByName("CFB_1") == null && bots.getBotByName("CFB_2") == null, "trial cleanup");
            check(manager("group remove CFManager farm") == 1 && manager("remove CFManager") == 1 && Files.notExists(file), "cleanup");
            Bukkit.getLogger().info("[FAKE] PASS profiles, groups, startup, scheduled login/logout/relogin, SafeAFK, trial and batch bounds");
        } finally {
            for (var name : List.of("CFManager", "CFB_1", "CFB_2")) {
                var actor = bots.getBotByName(name);
                if (actor == null) continue;
                actor.getInventory().clearContent();
                bots.removeBot(actor, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false);
            }
            if (Files.exists(file)) manager("remove CFManager");
            rules.set("playerManagerForceComment", false);
            rules.set("fakePlayerSpawnMemoryLeakFix", false);
        }
    }

    private void interruptedRelogin() throws Exception {
        var original = actor();
        var owner = java.util.UUID.randomUUID();
        original.createPlayer = owner;
        check(manager("schedule relogin cfmanager 1") == 1, "case-insensitive relogin request");
        tick(1);
        check(bots.getBotByName("CFManager") == null && manager("schedule relogin CFMANAGER stop") == 1, "stop during offline tick");
        var stopped = actor();
        check(stopped != original && stopped.getUUID().equals(original.getUUID()) && owner.equals(stopped.createPlayer)
            && stopped.getScoreboardName().equals("CFManager") && stopped.getMainHandItem().getCount() == 3
            && stopped.getBotActions().stream().anyMatch(action -> action.getName().equals("jump")), "one-shot identity, owner and action restore");
        tick(3);
        check(actor() == stopped && manager("schedule list") == 0, "stop does not restart the cycle");

        check(manager("schedule login CFManager 5 t") == 1 && manager("schedule relogin CFManager 1") == 1, "two pending requests");
        tick(1);
        check(bots.getBotByName("CFManager") == null && manager("schedule cancel CFManager") == 2, "cancel all during offline tick");
        var cancelled = actor();
        tick(6);
        check(actor() == cancelled && owner.equals(cancelled.createPlayer) && manager("schedule list") == 0, "no stale scheduled login");

        check(manager("schedule relogin CFManager 1") == 1, "replacement schedule");
        tick(1);
        check(manager("spawn CFManager") == 1, "new occupant in offline tick");
        var replacement = actor();
        replacement.selectCarpetSlot(2);
        check(manager("schedule relogin CFManager stop") == 1, "stop while replacement is online");
        tick(3);
        check(actor() == replacement && replacement.getInventory().getSelectedSlot() == 2
            && replacement.getInventory().countItem(Items.APPLE) == 3 && manager("schedule list") == 0,
            "new occupant was neither replaced nor modified");
        replacement.selectCarpetSlot(4);
    }

    private void reloginTab() throws Exception {
        var board = server.getScoreboard();
        var previous = board.getPlayersTeam("CFManager");
        var identity = actor().getUUID();
        rules.set("fancyFakePlayerName", "bot");
        bots.networkTick();
        try {
            var team = board.getPlayersTeam("CFManager");
            check(team != null && team == board.getPlayerTeam("bot"), "bot team missing");
            check(manager("schedule relogin CFManager 1") == 1, "start TAB cycle");
            tick(1);
            check(bots.getBot(identity) == null && board.getPlayersTeam("CFManager") == team, "team lost during offline tick");
            check(manager("schedule relogin CFManager 4") == 4, "change period while returning");
            tick(1);
            var returned = actor();
            check(returned.getUUID().equals(identity) && board.getPlayersTeam("CFManager") == team,
                "interval change lost the original return or team");
            tick(3);
            check(actor() == returned, "shortened new period");
            tick(1);
            check(bots.getBot(identity) == null, "new period did not trigger");
            rules.set("commandPlayerManager", "false");
            tick(1);
            check(bots.getBot(identity) == null && board.getPlayersTeam("CFManager") == previous,
                "permission revocation left a decoration or restored without permission");
            rules.set("commandPlayerManager", "ops");
            check(manager("schedule list") == 0 && manager("spawn CFManager") == 1, "return after permission loss");
            check(actor().getUUID().equals(identity) && actor().getInventory().countItem(Items.APPLE) == 3, "return lost identity or items");
            Bukkit.getLogger().info("[FAKE] PASS relogin TAB team, changed interval, lost permission and inventory recovery");
        } finally {
            rules.set("commandPlayerManager", "ops");
            rules.set("fancyFakePlayerName", "false");
            bots.networkTick();
        }
    }

    private void tick(int count) {
        for (int i = 0; i < count; i++) bots.carpetManager.tick();
    }

    private ServerBot actor() {
        var actor = bots.getBotByName("CFManager");
        check(actor != null, "missing actor");
        return actor;
    }

    private int manager(String text) throws Exception { return command("playerManager " + text); }

    private int command(String text) throws Exception {
        try {
            return server.getCommands().getDispatcher().execute(text, server.createCommandSourceStack().withSuppressedOutput());
        } catch (CommandSyntaxException rejected) {
            return 0;
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Carpet manager " + detail);
    }
}
