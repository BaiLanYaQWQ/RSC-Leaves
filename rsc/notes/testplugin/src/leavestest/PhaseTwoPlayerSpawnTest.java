package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.bot.BotUtil;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.bot.BotCreateEvent;
import org.leavesmc.leaves.event.bot.BotJoinEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;
import org.leavesmc.leaves.util.TagUtil;

import java.util.ArrayList;
import java.util.List;

/** Synchronous, disposable Phase 2 world only. No registry dependency, config writes or restart. */
final class PhaseTwoPlayerSpawnTest implements Listener {
    private final MinecraftServer server = MinecraftServer.getServer();
    private final BotList bots = BotList.INSTANCE;
    private final List<ServerBot> created = new ArrayList<>();
    private GameMode joinedMode;
    private boolean veto;
    private int modeEvents;
    private boolean vetoSpectator;

    @EventHandler public void mode(PlayerGameModeChangeEvent event) {
        if (!event.getPlayer().getName().equals("P2Mode")) return;
        modeEvents++;
        if (event.getNewGameMode() == GameMode.ADVENTURE
            || vetoSpectator && event.getNewGameMode() == GameMode.SPECTATOR) event.setCancelled(true);
    }

    static void run() throws Exception {
        check(Boolean.getBoolean("carpet.phase1.test") && Boolean.getBoolean("carpet.phase2.test")
            && Bukkit.isPrimaryThread() && Bukkit.getOnlinePlayers().isEmpty(), "isolated test only");
        new PhaseTwoPlayerSpawnTest().exercise();
    }

    @EventHandler public void create(BotCreateEvent event) {
        if (event.getBot().equals("Q_Veto_T")) {
            veto = !bots.canCreateCarpetBot("q_veto_t");
            event.setCancelled(true);
        }
    }

    @EventHandler public void joined(BotJoinEvent event) {
        joinedMode = event.getBot().getGameMode();
        created.add(bots.getBot(event.getBot().getUniqueId()));
    }

    private void exercise() throws Exception {
        String prefix = GeneralCompatConfig.fakePlayerNamePrefix, suffix = GeneralCompatConfig.fakePlayerNameSuffix;
        String permission = FakePlayerCompatConfig.commandPlayer;
        boolean survival = FakePlayerCompatConfig.fakePlayerDefaultSurvivalMode;
        boolean inventory = FakePlayerCompatConfig.openFakePlayerInventory;
        ServerPlayer player = null;
        Bukkit.getPluginManager().registerEvents(this, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            FakePlayerCompatConfig.commandPlayer = "true";
            FakePlayerCompatConfig.fakePlayerDefaultSurvivalMode = false;
            FakePlayerCompatConfig.openFakePlayerInventory = true;
            player = PhaseTwoPlayer.create(server.overworld(), "P2Creator", new BlockPos(5, 74, 5));
            player.setGameMode(GameType.CREATIVE);
            check(player.isCreative(), "creative sender fixture");
            player.getAbilities().flying = true;
            var ordinary = player.createCommandSourceStack().withPermission(PermissionSet.NO_PERMISSIONS);
            var admin = ordinary.withPermission(LevelBasedPermissionSet.GAMEMASTER);
            names(ordinary, admin);
            modes(player, ordinary, admin);
            dimensions(ordinary, admin);
            player.setGameMode(GameType.SPECTATOR);
            check(player.isSpectator(), "spectator sender fixture");
            spawn(ordinary, "P2Safe spawn", "P2Safe", GameType.SURVIVAL, false);
            kill(ordinary, "P2Safe");
            FakePlayerCompatConfig.commandPlayer = "ops";
            reject(ordinary, "P2Safe spawn");
            Bukkit.getLogger().info("[PHASE2] PASS /player spawn names, suggestions, access, modes, flight and dimensions");
        } finally {
            HandlerList.unregisterAll(this);
            affixes(prefix, suffix);
            FakePlayerCompatConfig.commandPlayer = permission;
            FakePlayerCompatConfig.fakePlayerDefaultSurvivalMode = survival;
            FakePlayerCompatConfig.openFakePlayerInventory = inventory;
            try {
                for (var bot : created) if (bots.getBot(bot.getUUID()) == bot) {
                    bots.removeBot(bot, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false);
                }
            } finally {
                PhaseTwoPlayer.remove(player);
            }
        }
    }

    private void names(CommandSourceStack ordinary, CommandSourceStack admin) throws Exception {
        affixes("Q_", "_T");
        check(bots.canCreateCarpetBot("Q_Steve_T"), "Leaves fixture name occupied");
        var leaves = BotCreateState.builder("Q_Steve_T", server.overworld().getWorld().getSpawnLocation())
            .name("Q_Steve_T").build().createNow();
        check(leaves != null && !leaves.isCarpetBot() && leaves.gameMode() == GameType.SURVIVAL, "unmodified Leaves mode");
        check(!leaves.setGameMode(GameType.CREATIVE) && leaves.gameMode() == GameType.SURVIVAL
            && !leaves.getAbilities().instabuild, "Leaves /bot must retain its fixed mode");
        var examples = suggestions(ordinary, "");
        check(examples.contains("Q_Alex_T") && !examples.contains("Q_Steve_T") && !examples.contains("Alex"), "available final examples");
        reject(admin, "sTEVE spawn");
        reject(admin, "Q_Steve_T kill");
        check(bots.getBotByName("Q_Steve_T") == leaves, "Leaves isolation");
        reject(admin, "Veto spawn");
        check(veto && bots.canCreateCarpetBot("Q_Veto_T"), "reserve final name during create and release on veto");
        var bot = spawn(ordinary, "Alex spawn", "Q_Alex_T", GameType.SURVIVAL, false);
        check(bot.position().equals(ordinary.getPosition()) && bot.createPlayer.equals(ordinary.getPlayer().getUUID())
            && bot.getUUID().equals(BotUtil.getBotUUID("Q_Alex_T")) && bot.createState.rawName().equals("Alex"), "identity/owner/local spawn");
        reject(admin, "Q_Alex_T spawn");
        reject(admin, "aLEX spawn");
        reject(ordinary, "Alex stop");
        affixes("#none", "#none");
        kill(ordinary, "Q_Alex_T");
        affixes("Q_", "_T");
        spawn(admin, "Q_Alex_T spawn in survival", "Q_Alex_T", GameType.SURVIVAL, false);
        kill(admin, "Q_Alex_T");
        check(bots.removeBot(leaves, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false), "remove Leaves fixture");
        spawn(admin, "123456789012 spawn in survival", "Q_123456789012_T", GameType.SURVIVAL, false);
        kill(admin, "Q_123456789012_T");
        reject(admin, "1234567890123 spawn");
        reject(admin, "Bad-Name spawn");
        affixes("li", "#none");
        reject(admin, "st spawn");
        affixes("!", "#none");
        reject(admin, "Invalid spawn");
        check(!suggestions(ordinary, "").contains("Alex"), "invalid fragment must not fall back");
        affixes("#none", "_T");
        spawn(admin, "P2 spawn in survival", "P2_T", GameType.SURVIVAL, false);
        kill(admin, "P2_T");
        affixes("#none", "#none");
        reject(admin, "P2 spawn");
    }

    private void modes(ServerPlayer player, CommandSourceStack ordinary, CommandSourceStack admin) throws Exception {
        for (String mode : List.of("creative", "spectator", "adventure", "survival")) reject(ordinary, "P2Mode spawn in " + mode);
        reject(ordinary.withPosition(player.position().add(100, 0, 0)), "P2Mode spawn");
        reject(admin, "P2Mode spawn in unknown");
        check(suggestions(admin, "P2Mode spawn in ").containsAll(List.of("survival", "creative", "adventure", "spectator")), "mode completion");
        var bot = spawn(admin, "P2Mode spawn", "P2Mode", GameType.CREATIVE, true);
        reject(ordinary, "P2Mode use");
        check(!suggestions(ordinary, "").contains("P2Mode"), "demoted creator sees privileged bot");
        check(bot.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO) == InteractionResult.FAIL, "privileged inventory buttons");
        var saved = TagUtil.saveEntityWithoutId(bot);
        check(saved.getIntOr("playerGameType", -1) == GameType.CREATIVE.getId()
            && saved.getCompound("abilities").orElseThrow().getBooleanOr("flying", false), "saved mode/flight");
        kill(admin, "P2Mode");
        FakePlayerCompatConfig.fakePlayerDefaultSurvivalMode = true;
        bot = spawn(admin, "P2Mode spawn", "P2Mode", GameType.SURVIVAL, false);
        modeEvents = 0;
        boolean changed = bot.setGameMode(GameType.ADVENTURE);
        check(!changed && modeEvents == 1 && bot.gameMode() == GameType.SURVIVAL && bot.getAbilities().mayBuild,
            "Bukkit veto changed=" + changed + ", events=" + modeEvents + ", mode=" + bot.gameMode()
                + ", canBuild=" + bot.getAbilities().mayBuild + ", name=" + bot.getBukkitEntity().getName());
        check(bot.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO) == InteractionResult.SUCCESS
            && player.containerMenu != player.inventoryMenu && player.containerMenu.stillValid(player), "open survival inventory");
        var opened = player.containerMenu;
        var movement = new Vec3(0.125, -0.0784, 0.25);
        bot.setDeltaMovement(movement);
        vetoSpectator = true;
        check(!bot.setGameMode(GameType.SPECTATOR) && modeEvents == 2 && bot.gameMode() == GameType.SURVIVAL
            && bot.getDeltaMovement().equals(movement) && !bot.getAbilities().flying && opened.stillValid(player),
            "vetoed spectator transition changed movement or inventory");
        vetoSpectator = false;
        check(bot.setGameMode(GameType.SPECTATOR) && modeEvents == 3 && bot.isSpectator()
            && bot.getDeltaMovement().equals(movement.multiply(1.0, 0.0, 1.0))
            && bot.getAbilities().flying && !bot.getAbilities().mayBuild, "live spectator switch");
        check(!opened.stillValid(player), "survival inventory still usable after switching to spectator");
        player.closeContainer();
        bot.doTick();
        check(bot.noPhysics && !bot.onGround() && bot.isInvisible(),
            "spectator noPhysics=" + bot.noPhysics + ", ground=" + bot.onGround() + ", invisible=" + bot.isInvisible());
        reject(ordinary, "P2Mode use");
        check(bot.setGameMode(GameType.CREATIVE) && modeEvents == 4 && bot.getAbilities().instabuild
            && bot.gameMode.getPreviousGameModeForPlayer() == GameType.SPECTATOR, "live creative switch");
        check(bot.setGameMode(GameType.SURVIVAL) && modeEvents == 5 && !bot.getAbilities().flying
            && !bot.getAbilities().invulnerable && !bot.getAbilities().instabuild, "return to survival");
        bot.doTick();
        check(!bot.noPhysics && !bot.isInvisible(), "survival collision and visibility");
        kill(admin, "P2Mode");
        spawn(admin, "P2Mode spawn in creative", "P2Mode", GameType.CREATIVE, false);
        kill(admin, "P2Mode");
        spawn(admin, "P2Mode spawn in spectator", "P2Mode", GameType.SPECTATOR, true);
        kill(admin, "P2Mode");
        spawn(server.createCommandSourceStack(), "P2Mode spawn", "P2Mode", GameType.CREATIVE, false);
        kill(admin, "P2Mode");
        FakePlayerCompatConfig.fakePlayerDefaultSurvivalMode = false;
    }

    private void dimensions(CommandSourceStack ordinary, CommandSourceStack admin) throws Exception {
        var target = server.getLevel(Level.NETHER);
        if (target == null) {
            Bukkit.getLogger().warning("[PHASE2] Nether not loaded; /player cross-world assertion requires external test");
            target = server.overworld();
        }
        String id = target.dimension().identifier().toString();
        String at = "P2World spawn at 5 74 5 facing 135 -30 in ";
        reject(ordinary, "P2World spawn at ~ ~ ~");
        reject(ordinary, at + id + " in creative");
        reject(admin, at + "phase2:missing");
        reject(admin, "P2World spawn at 5 74 5 in " + id);
        reject(admin.withPosition(new Vec3(Double.NaN, 74, 5)), "P2World spawn");
        reject(admin, "P2World spawn at 5 " + (target.getMaxY() + 1) + " 5 facing 0 0 in " + id);
        check(suggestions(admin, at).contains(id) && suggestions(admin, at + id + " in ").contains("adventure"), "argument completion");
        var bot = spawn(admin, at + id + " in adventure", "P2World", GameType.ADVENTURE, false);
        check(bot.level() == target && bot.blockPosition().equals(new BlockPos(5, 74, 5))
            && bot.getYRot() == 135 && bot.getXRot() == -30, "dimension, position, orientation");
        kill(admin, "P2World");
        spawn(admin, at + id, "P2World", GameType.CREATIVE, true);
        kill(admin, "P2World");
    }

    private static void affixes(String prefix, String suffix) {
        GeneralCompatConfig.fakePlayerNamePrefix = prefix;
        GeneralCompatConfig.fakePlayerNameSuffix = suffix;
    }

    private List<String> suggestions(CommandSourceStack source, String tail) {
        var dispatcher = server.getCommands().getDispatcher();
        var result = dispatcher.getCompletionSuggestions(dispatcher.parse("player " + tail, source)).getNow(null);
        check(result != null, "unexpected async completion");
        return result.getList().stream().map(Suggestion::getText).toList();
    }

    private int command(CommandSourceStack source, String tail) throws CommandSyntaxException {
        return server.getCommands().getDispatcher().execute("player " + tail, source.withSuppressedOutput());
    }

    private void reject(CommandSourceStack source, String tail) {
        int before = bots.bots.size();
        try { check(command(source, tail) == 0, "accepted: " + tail); }
        catch (CommandSyntaxException denied) { /* inaccessible branches and invalid typed arguments */ }
        check(before == bots.bots.size(), "side effect: " + tail);
    }

    private ServerBot spawn(CommandSourceStack source, String tail, String name, GameType mode, boolean flying) throws Exception {
        joinedMode = null;
        check(command(source, tail) == 1, tail);
        var bot = bots.getBotByName(name);
        check(bot != null && bot.isCarpetBot() && bot.getScoreboardName().equals(name) && bot.gameMode() == mode
            && joinedMode == GameMode.valueOf(mode.name()), "mode/name before join: " + tail);
        var abilities = bot.getAbilities();
        check(abilities.flying == flying && abilities.mayfly == !mode.isSurvival() && abilities.instabuild == mode.isCreative()
            && abilities.invulnerable == !mode.isSurvival() && abilities.mayBuild == !mode.isBlockPlacingRestricted(), "abilities: " + tail);
        return bot;
    }

    private void kill(CommandSourceStack source, String name) throws Exception {
        check(command(source, name + " kill") == 1 && bots.getBotByName(name) == null, "kill " + name);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError("player spawn: " + message);
    }
}
