package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserWhiteListEntry;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.Configs;
import org.leavesmc.leaves.bot.agent.actions.ServerSwapAction;
import org.leavesmc.leaves.bot.agent.actions.ServerUseItemToAction;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.event.bot.BotActionExecuteEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;
import org.leavesmc.leaves.event.bot.BotSpawnLocationEvent;

import java.util.List;
import net.minecraft.commands.CommandSourceStack;

/** Synthetic entities only. The fixtures exercise both bot origins without opening a connection. */
final class CompatFakeTest implements Listener {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final ServerLevel level = server.overworld();
    private final BotList bots = server.getBotList();
    private final Location at = new Location(level.getWorld(), 7.5, 224, 7.5);
    private ServerBot bot;
    private int executed;
    private boolean flip;
    private ServerBot traveler;
    private int dimensionEvents;
    private int teleports;

    @EventHandler public void travel(PlayerTeleportEvent event) {
        if (traveler == null || event.getPlayer() != traveler.getBukkitEntity()) return;
        teleports++;
        if (teleports == 1) event.setCancelled(true);
        if (teleports == 2) event.setTo(new Location(event.getFrom().getWorld(), 8.5, 224, 8.5));
    }

    @EventHandler public void changed(PlayerChangedWorldEvent event) {
        if (traveler != null && event.getPlayer() == traveler.getBukkitEntity()) dimensionEvents++;
    }

    CompatFakeTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void spawn(BotSpawnLocationEvent event) {
        if (!event.getBot().getName().equals("CFStatus")) return;
        ServerBot target = (ServerBot) ((org.bukkit.craftbukkit.entity.CraftPlayer) event.getBot()).getHandle();
        target.fallDistance = 5;
        target.setDeltaMovement(0, -0.2, 0);
        target.setRemainingFireTicks(77);
        target.addEffect(new MobEffectInstance(MobEffects.POISON, 200));
        target.addEffect(new MobEffectInstance(MobEffects.SPEED, 200));
    }

    @EventHandler public void input(BotActionExecuteEvent event) {
        if (bot == null || event.getBot() != bot.getBukkitEntity() || !event.getActionName().equals("swap")) return;
        executed++;
        if (flip) {
            FakePlayerCompatConfig.fakePlayerTicksLikeRealPlayer = true;
            flip = false;
        }
    }

    void run() throws Exception {
        check(Bukkit.isPrimaryThread() && level.isFlat() && Bukkit.getOnlinePlayers().isEmpty()
            && level.getChunkIfLoaded(new BlockPos(7, 224, 7)) != null, "isolated fixture");
        String storage = System.getProperty("carpet.test.fakeStorage");
        if (storage != null) {
            new CompatFakeStorageTest(rules).run(storage);
            return;
        }
        Bukkit.getPluginManager().registerEvents(this, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            for (String key : List.of("fakePlayerAutoReplaceTool", "fakePlayerAutoReplenishment",
                    "fakePlayerAutoReplenishmentFormShulkerBox", "fakePlayerAutoFish", "fakePlayerHeal",
                    "fakePlayerAutoRestock", "fakePlayerShulkerBoxItemHandling",
                    "fakePlayerSpawnNoKnockback", "fakePlayerTicksLikeRealPlayer")) {
                rules.set(key, false);
            }
            rules.set("fakePlayerUseOfflinePlayerUUID", false);
            rules.set("fancyFakePlayerName", "false");
            rules.set("allowSpawningOfflinePlayers", true);
            rules.set("fakePlayerNamePrefix", "#none");
            rules.set("fakePlayerNameSuffix", "#none");
            identity();
            dimensions();
            new CompatFakePersistenceTest(rules).run();
            new CompatFakeOfflineTest(rules).run();
            new CompatFakeManagerTest(rules).run();
            new CompatFakeActionTest(rules).run();
            new CompatFakeOrgTest(rules).run();
            new CompatFakeRealActionsTest(rules).run();
            rules.set("commandPlayer", "ops");
            rules.set("fakePlayerPickUpController", "false");
            for (boolean enabled : List.of(false, true)) {
                rules.set("fakePlayerSpawnNoKnockback", enabled);
                var fresh = create("CFStatus", true);
                try {
                    check((fresh.fallDistance == 0) == enabled && (fresh.getRemainingFireTicks() == 0) == enabled
                        && (!enabled || fresh.getDeltaMovement().equals(Vec3.ZERO))
                        && fresh.hasEffect(MobEffects.POISON) != enabled && fresh.hasEffect(MobEffects.SPEED), "spawn effects " + enabled + " " + fresh.fallDistance + " " + fresh.getRemainingFireTicks() + " " + fresh.getDeltaMovement() + " " + fresh.getActiveEffects());
                } finally {
                    remove(fresh);
                }
            }
            bot = create("CFInput", true);
            ServerBot leaf = create("CFLeaves", false);
            try {
                ticks();
                restock();
                pickup(leaf);
                new CompatFakeInteractionsTest().run(bot, leaf);
                interaction();
                scoreboard();
                new CompatFakeMenuTest(rules).run(bot, leaf);
            } finally {
                remove(leaf);
            }
        } finally {
            HandlerList.unregisterAll(this);
            remove(bot);
        }
        Bukkit.getLogger().info("[FAKE] PASS identity, whitelist, remote grant, tick phases, per-tick command, spawn effects, healing, supplies, pickup, interaction and statistics");
    }

    private ServerBot create(String name, boolean carpet) {
        var actor = bots.createNewBot(BotCreateState.builder(name, at.clone()).name(name).build(), carpet);
        check(actor != null && actor.isCarpetBot() == carpet, "spawn " + name);
        return actor;
    }

    private void remove(ServerBot actor) {
        if (actor != null && bots.getBot(actor.getUUID()) == actor) {
            actor.getInventory().clearContent();
            check(bots.removeBot(actor, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false), "cleanup");
        }
    }

    private int command(String tail) throws Exception {
        return execute(server.createCommandSourceStack(), "player CFInput " + tail);
    }

    private int execute(CommandSourceStack source, String text) throws Exception {
        try {
            return server.getCommands().getDispatcher().execute(text, source.withSuppressedOutput());
        } catch (CommandSyntaxException denied) {
            return 0;
        }
    }

    private void dimensions() {
        var nether = server.getLevel(Level.NETHER);
        check(nether != null, "nether world");
        traveler = create("CFTravel", true);
        var id = traveler.getUUID();
        var command = PlayerTeleportEvent.TeleportCause.COMMAND;
        var start = traveler.position();
        try {
            check(!traveler.teleportTo(nether, 8, 73, 8, java.util.Set.of(), 0, 0, true, command)
                && traveler.level() == level && traveler.position().equals(start) && dimensionEvents == 0,
                "cancelled teleport changed the bot");
            check(traveler.teleportTo(nether, 8, 73, 8, java.util.Set.of(), 0, 0, true, command)
                && traveler.level() == level && traveler.position().equals(new Vec3(8.5, 224, 8.5))
                && dimensionEvents == 0, "redirect to a same-dimension destination");
            for (var target : List.of(nether, level)) {
                var origin = traveler.level();
                check(traveler.teleportTo(target, 8, target == level ? 224 : 73, 8, java.util.Set.of(), 0, 0, true, command),
                    "cross-dimension teleport refused");
                check(!traveler.isChangingDimension() && traveler.connection.hasClientLoaded()
                    && !traveler.isRemoved() && traveler.level() == target && origin.getEntity(id) == null
                    && target.getEntity(id) == traveler && bots.getBot(id) == traveler,
                    "stale client acknowledgement or entity after dimension transfer");
            }
            check(teleports == 4 && dimensionEvents == 2, "expected one event per transfer");
        } finally {
            remove(traveler);
            traveler = null;
        }
        Bukkit.getLogger().info("[FAKE] PASS teleport cancellation, redirection, dimension ownership and acknowledgement");
    }

    private void identity() throws Exception {
        var player = PhaseTwoPlayer.create(level, "CFPersona", new BlockPos(7, 224, 7));
        var source = player.createCommandSourceStack().withPermission(PermissionSet.NO_PERMISSIONS);
        var board = server.getScoreboard();
        var list = server.getPlayerList().getWhiteList();
        var entry = NameAndId.createOffline("CFListed");
        boolean inserted = false;
        var previous = board.getPlayerTeam("bot");
        String name = "X_CFName_bot_Y";
        check(board.getPlayersTeam(name) == null && !list.isWhiteListed(entry), "identity fixture in use");
        try {
            rules.set("commandPlayer", "true");
            rules.set("allowSpawningOfflinePlayers", false);
            rules.set("fakePlayerRemoteSpawning", "true");
            String remote = "player CFRemote spawn at 8 224 8";
            check(execute(source, remote) == 0, "remote without explicit grant");
            var grant = player.getBukkitEntity().addAttachment(JavaPlugin.getProvidingPlugin(getClass()), "leaves.command.player.remote", true);
            try {
                rules.set("fakePlayerRemoteSpawning", "false");
                check(execute(source, remote) == 0, "remote rule disabled");
                rules.set("fakePlayerRemoteSpawning", "true");
                check(execute(source, remote) == 1 && bots.getBotByName("CFRemote").gameMode().isSurvival(), "remote permission");
                check(execute(source, "player CFRemote kill") == 1, "remote owner");
            } finally {
                grant.remove();
            }
            rules.set("fakePlayerUseOfflinePlayerUUID", true);
            rules.set("onlyOpCanSpawnRealPlayerInWhitelist", true);
            inserted = list.add(new UserWhiteListEntry(entry));
            check(inserted && execute(source, "player CFListed spawn") == 0, "protected whitelist identity");
            check(execute(server.createCommandSourceStack(), "player CFListed spawn in survival") == 1, "operator whitelist identity");
            remove(bots.getBotByName("CFListed"));
            rules.set("fancyFakePlayerName", "bot");
            rules.set("fakePlayerNamePrefix", "X_");
            rules.set("fakePlayerNameSuffix", "_Y");
            check(execute(source, "player CFName spawn") == 1, "AMS and TIS combined name");
            var actor = bots.getBotByName(name);
            check(actor != null && actor.getUUID().equals(UUIDUtil.createOfflinePlayerUUID(name))
                && board.getPlayersTeam(name) != null && board.getPlayersTeam(name) == board.getPlayerTeam("bot"), "offline identity/team");
            rules.set("fancyFakePlayerName", "false");
            bots.networkTick();
            check(board.getPlayersTeam(name) == null && board.getPlayerTeam("bot") == previous, "team refresh");
            check(execute(source, "player " + name + " kill") == 1, "literal target after name change");
        } finally {
            if (inserted) list.remove(entry);
            for (String actor : List.of(name, "CFRemote", "CFListed")) remove(bots.getBotByName(actor));
            PhaseTwoPlayer.remove(player);
            rules.set("fancyFakePlayerName", "false");
            rules.set("fakePlayerNamePrefix", "#none");
            rules.set("fakePlayerNameSuffix", "#none");
            rules.set("allowSpawningOfflinePlayers", true);
            rules.set("fakePlayerUseOfflinePlayerUUID", false);
        }
    }

    private void ticks() throws Exception {
        rules.set("commandPlayerActionPerTick", "false");
        check(command("swapHands perTick 3") == 0 && bot.getBotActions().isEmpty(), "disabled burst");
        rules.set("commandPlayerActionPerTick", "ops");
        check(command("swapHands perTick 0") == 0 && command("swapHands perTick 65") == 0, "burst bounds");
        bot.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE));
        check(command("swapHands perTick 3") == 1, "enable burst");
        var action = bot.getBotActions().getFirst();
        var copy = new ServerSwapAction();
        copy.load(action.save(new CompoundTag()));
        check(copy.getCarpetPerTick() == 3, "saved burst");
        bot.getConfig(Configs.TICK_TYPE).setValue(ServerBot.TickType.NETWORK);
        flip = true;
        bot.tick();
        check(executed == 3 && bot.getOffhandItem().is(Items.APPLE), "entity phase");
        bot.networkTick();
        check(executed == 3, "changed mid-tick, double input");
        bot.getConfig(Configs.TICK_TYPE).setValue(ServerBot.TickType.ENTITY_LIST);
        bot.tick();
        check(executed == 3, "real player mode ran early");
        bot.networkTick();
        check(executed == 6 && bot.getMainHandItem().is(Items.APPLE), "network phase");
        check(command("stop") == 1, "stop");
        rules.set("fakePlayerTicksLikeRealPlayer", false);
        bot.getInventory().clearContent();
        long before = level.getGameTime();
        try {
            bot.tickCount = 1; // Keep vanilla peaceful regeneration off its own 10/20-tick boundary.
            bot.setHealth(10);
            bot.getFoodData().setFoodLevel(10);
            level.serverLevelData.setGameTime(4000);
            bot.tick();
            check(bot.getHealth() == 10 && bot.getFoodData().getFoodLevel() == 10, "healing off");
            rules.set("fakePlayerHeal", true);
            level.serverLevelData.setGameTime(4001);
            bot.tick();
            check(bot.getHealth() == 10 && bot.getFoodData().getFoodLevel() == 10, "non-healing tick");
            level.serverLevelData.setGameTime(4040);
            bot.tick();
            check(bot.getHealth() == 11 && bot.getFoodData().getFoodLevel() == 11, "healing tick");
        } finally {
            level.serverLevelData.setGameTime(before);
        }
    }

    private void restock() throws Exception {
        var inventory = bot.getInventory();
        var logs = new ItemStack(Items.OAK_LOG);
        inventory.setItem(9, new ItemStack(Items.OAK_LOG, 4));
        bot.carpetAfterUse(InteractionHand.OFF_HAND, logs);
        check(bot.getOffhandItem().isEmpty(), "disabled restock");
        rules.set("fakePlayerAutoRestock", true);
        bot.carpetAfterUse(InteractionHand.OFF_HAND, logs);
        check(bot.getOffhandItem().getCount() == 4 && inventory.getItem(9).isEmpty(), "last item");
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.OAK_LOG, 7))));
        inventory.setItem(9, box);
        bot.updateItemInHand(InteractionHand.OFF_HAND);
        check(bot.getOffhandItem().getCount() == 4, "boxes disabled");
        rules.set("fakePlayerShulkerBoxItemHandling", true);
        bot.updateItemInHand(InteractionHand.OFF_HAND);
        check(bot.getOffhandItem().getCount() == 11 && box.get(DataComponents.CONTAINER).nonEmptyItems().iterator().hasNext() == false,
            "box restock");
        var tool = new ItemStack(Items.IRON_AXE);
        tool.setDamageValue(tool.getMaxDamage() - 1);
        bot.setItemInHand(InteractionHand.MAIN_HAND, tool);
        inventory.setItem(10, new ItemStack(Items.IRON_AXE));
        tool.hurtAndBreak(2, bot, EquipmentSlot.MAINHAND);
        check(tool.isEmpty() && bot.getMainHandItem().is(Items.IRON_AXE) && inventory.getItem(10).isEmpty(), "broken tool");
        inventory.clearContent();
        rules.set("fakePlayerAutoRestock", false);
        rules.set("fakePlayerShulkerBoxItemHandling", false);
    }

    private void pickup(ServerBot leaf) throws Exception {
        for (String mode : List.of("false", "NoPickUp", "MainHandOnly")) {
            rules.set("fakePlayerPickUpController", mode);
            for (boolean empty : List.of(false, true)) {
                bot.getInventory().clearContent();
                if (!empty) bot.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE));
                var drop = new ItemEntity(level, bot.getX(), bot.getY(), bot.getZ(), new ItemStack(Items.DIAMOND));
                try {
                    check(level.addFreshEntity(drop), "item");
                    drop.playerTouch(bot);
                    boolean expected = mode.equals("false") || mode.equals("MainHandOnly") && empty;
                    check(drop.isRemoved() == expected, "pickup " + mode + " empty=" + empty);
                    check(leaf.allowsCarpetPickup(), "Leaves pickup");
                } finally {
                    if (!drop.isRemoved()) drop.discard();
                }
            }
        }
        bot.getInventory().clearContent();
        rules.set("fakePlayerPickUpController", "false");
    }

    private void interaction() throws Exception {
        var stand = new ArmorStand(level, bot.getX(), bot.getY(), bot.getZ() + 1);
        try {
            check(level.addFreshEntity(stand), "armor stand");
            bot.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_HELMET));
            var hit = new EntityHitResult(stand, stand.position().add(0, 1.7, 0));
            rules.set("fakePlayerInteractLikeClient", true);
            check(ServerUseItemToAction.useItemTo(bot, hit, InteractionHand.MAIN_HAND) == InteractionResult.PASS
                && stand.getItemBySlot(EquipmentSlot.HEAD).isEmpty(), "client stand exception");
            rules.set("fakePlayerInteractLikeClient", false);
            check(ServerUseItemToAction.useItemTo(bot, hit, InteractionHand.MAIN_HAND).consumesAction()
                && stand.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET), "stand interaction");
        } finally {
            stand.discard();
        }
    }

    private void scoreboard() throws Exception {
        var board = server.getScoreboard();
        var stat = Stats.CUSTOM.get(Stats.JUMP);
        check(board.getObjective("cft_stat") == null, "occupied objective");
        var objective = board.addObjective("cft_stat", stat, Component.literal("test"),
            ObjectiveCriteria.RenderType.INTEGER, false, null);
        var kills = board.addObjective("cft_kills", ObjectiveCriteria.KILL_COUNT_ALL, Component.literal("kills"),
            ObjectiveCriteria.RenderType.INTEGER, false, null);
        var mobs = board.addObjective("cft_mobs", Stats.CUSTOM.get(Stats.MOB_KILLS), Component.literal("mob kills"),
            ObjectiveCriteria.RenderType.INTEGER, false, null);
        var timers = List.of(Stats.PLAY_TIME, Stats.TOTAL_WORLD_TIME, Stats.TIME_SINCE_DEATH, Stats.CROUCH_TIME, Stats.TIME_SINCE_REST)
            .stream().map(id -> board.addObjective("cft_" + id.getPath(), Stats.CUSTOM.get(id),
                Component.literal("timer"), ObjectiveCriteria.RenderType.INTEGER, false, null)).toList();
        boolean sneaking = bot.isShiftKeyDown();
        try {
            rules.set("fakePlayerNoScoreboardCounter", false);
            bot.awardStat(stat);
            check(board.getPlayerScoreInfo(bot, objective).value() == 1, "stat recorded");
            var victim = new ArmorStand(level, bot.getX(), bot.getY(), bot.getZ() + 1);
            bot.awardKillScore(victim, bot.damageSources().playerAttack(bot));
            check(board.getPlayerScoreInfo(bot, kills) != null && board.getPlayerScoreInfo(bot, kills).value() == 1
                && board.getPlayerScoreInfo(bot, mobs).value() == 1, "native kill counters");
            check(bot.getStats().getValue(Stats.CUSTOM.get(Stats.MOB_KILLS)) == 0, "kill leaked to profile stats");
            bot.resetStat(stat);
            check(board.getPlayerScoreInfo(bot, objective).value() == 0, "reset jump counter");
            bot.awardStat(stat);
            bot.setShiftKeyDown(true);
            for (boolean network : List.of(false, true)) {
                rules.set("fakePlayerTicksLikeRealPlayer", network);
                bot.tick();
                bot.networkTick();
                int expected = network ? 2 : 1;
                for (var timer : timers) {
                    var score = board.getPlayerScoreInfo(bot, timer);
                    check(score != null && score.value() == expected, timer.getName() + " tick count in network mode " + network);
                }
            }
            rules.set("fakePlayerNoScoreboardCounter", true);
            bot.awardStat(stat);
            bot.awardStat(stat, 5);
            bot.resetStat(stat);
            bot.awardKillScore(victim, bot.damageSources().playerAttack(bot));
            check(board.getPlayerScoreInfo(bot, kills).value() == 2
                && board.getPlayerScoreInfo(bot, mobs).value() == 1, "only stat criteria are suppressed");
            bot.tick();
            bot.networkTick();
            for (var timer : timers) check(board.getPlayerScoreInfo(bot, timer).value() == 2, timer.getName() + " suppressed");
            check(board.getPlayerScoreInfo(bot, objective).value() == 1, "stat suppressed");
        } finally {
            bot.setShiftKeyDown(sneaking);
            rules.set("fakePlayerTicksLikeRealPlayer", false);
            board.removeObjective(mobs);
            board.removeObjective(kills);
            timers.forEach(board::removeObjective);
            board.removeObjective(objective);
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Carpet fake player " + detail);
    }
}
