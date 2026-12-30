package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.event.bot.BotCreateEvent;
import org.leavesmc.leaves.event.bot.BotDeathEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

final class CompatFakePersistenceTest implements Listener {
    private static final String NAME = "CFVault";
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final BotList bots = server.getBotList();
    private boolean veto;
    private boolean vetoDeath;
    private boolean vetoRemoval;

    CompatFakePersistenceTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void veto(BotCreateEvent event) {
        if (veto && event.getBot().equals(NAME)) event.setCancelled(true);
    }

    @EventHandler public void cancelDeath(BotDeathEvent event) {
        if (vetoDeath && event.getBot().getName().equals(NAME)) event.setCancelled(true);
    }

    @EventHandler public void cancelRemoval(BotRemoveEvent event) {
        if (vetoRemoval && event.getReason() == BotRemoveEvent.RemoveReason.DEATH && event.getBot().getName().equals(NAME)) {
            event.setCancelled(true);
        }
    }

    void run() throws Exception {
        var level = server.overworld();
        var owner = PhaseTwoPlayer.create(level, "CFKeeper", new BlockPos(9, 224, 7));
        var stranger = PhaseTwoPlayer.create(level, "CFOther", new BlockPos(9, 224, 7));
        Bukkit.getPluginManager().registerEvents(this, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            check(!level.getGameRules().get(GameRules.KEEP_INVENTORY), "gamerule must be off");
            rules.set("commandPlayer", "true");
            rules.set("fakePlayerUseOfflinePlayerUUID", false);
            rules.set("fakePlayerKeepInventory", true);
            rules.set("fakePlayerKeepInventoryCondition", "unconditional");
            rules.set("largeEnderChest", true);
            ServerBot actor = spawn(owner);
            actor.selectCarpetSlot(2);
            actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_INGOT, 6));
            actor.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            actor.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            actor.getEnderChestInventory().setItem(4, new ItemStack(Items.DIAMOND, 3));
            check(actor.getEnderChestInventory().getContainerSize() == 54, "expanded fake ender chest");
            actor.getEnderChestInventory().setItem(53, new ItemStack(Items.EMERALD, 11));
            rules.set("largeEnderChest", false);
            actor.experienceLevel = 3;
            actor.totalExperience = 31;
            actor.die(actor.damageSources().generic());
            check(bots.getBotByName(NAME) == null && !bots.hasSavedCarpetBot(NAME), "death queued a resident");
            veto = true;
            check(command(owner, "spawn") == 0, "plugin spawn veto");
            veto = false;
            check(command(stranger, "spawn") == 0 && bots.getBotByName(NAME) == null, "non-owner access");
            rules.set("fakePlayerUseOfflinePlayerUUID", true);
            actor = spawn(owner);
            checkSaved(actor);
            check(actor.getEnderChestInventory().getContainerSize() == 54
                    && actor.getEnderChestInventory().getItem(53).getCount() == 11, "restored high ender slot");
            actor.getEnderChestInventory().setItem(53, ItemStack.EMPTY);
            check(command(owner, "kill") == 1, "disconnect");
            actor = spawn(owner);
            checkSaved(actor);
            check(actor.getEnderChestInventory().getContainerSize() == 27, "shrunk empty ender rows");
            rules.set("fakePlayerKeepInventoryCondition", "killed_by_player_or_the_void");
            actor.die(actor.damageSources().fellOutOfWorld());
            actor = spawn(owner);
            checkSaved(actor);
            actor.die(actor.damageSources().playerAttack(stranger));
            actor = spawn(owner);
            checkSaved(actor);
            actor.setLastHurtByPlayer(stranger, 100);
            check(actor.getKillCredit() == stranger, "recent player kill credit");
            actor.die(actor.damageSources().generic());
            actor = spawn(owner);
            checkSaved(actor);
            actor.getInventory().clearContent();
            actor.experienceLevel = 0;
            actor.totalExperience = 0;
            actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CLAY_BALL, 5));
            var area = actor.getBoundingBox().inflate(2);
            actor.die(actor.damageSources().generic());
            actor = spawn(owner);
            check(actor.getInventory().isEmpty() && actor.getEnderChestInventory().getItem(4).getCount() == 3, "non-player death");
            var drops = level.getEntitiesOfClass(ItemEntity.class, area, item -> item.getItem().is(Items.CLAY_BALL));
            check(drops.size() == 1 && drops.getFirst().getItem().getCount() == 5, "single death drop");
            drops.forEach(ItemEntity::discard);
            actor = checkDeathLoot(owner, actor);
            actor = checkChargedCreeper(owner, actor);
            rules.set("fakePlayerResident", true);
            rules.set("fakePlayerReloadAction", true);
            rules.set("commandPlayerActionPerTick", "true");
            check(command(owner, "swapHands perTick 5") == 1, "resident action");
            actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 4));
            var identity = actor.getUUID();
            check(bots.removeBot(actor, BotRemoveEvent.RemoveReason.INTERNAL, null, true, true)
                && bots.hasSavedCarpetBot(NAME), "resident save");
            rules.set("fakePlayerUseOfflinePlayerUUID", false);
            bots.loadResume(level.uuid.toString());
            actor = bots.getBotByName(NAME);
            check(actor != null && actor.getUUID().equals(identity) && !bots.hasSavedCarpetBot(NAME)
                && actor.getMainHandItem().getCount() == 4 && actor.getEnderChestInventory().getItem(4).getCount() == 3
                && actor.getBotActions().stream().anyMatch(action -> action.getCarpetPerTick() == 5),
                "offline UUID resident recovery");
            rules.set("fakePlayerResident", false);
            Bukkit.getLogger().info("[FAKE] PASS inventory ownership, event veto, command logout, keep-on-death, void, PvP and resident recovery");
        } finally {
            var actor = bots.getBotByName(NAME);
            if (actor != null) {
                actor.getInventory().clearContent();
                actor.getEnderChestInventory().clearContent();
                bots.removeBot(actor, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false);
            }
            HandlerList.unregisterAll(this);
            PhaseTwoPlayer.remove(stranger);
            PhaseTwoPlayer.remove(owner);
            rules.set("fakePlayerUseOfflinePlayerUUID", false);
            rules.set("fakePlayerKeepInventory", false);
            rules.set("headHunter", false);
            rules.set("playerDropsNotDespawning", false);
            rules.set("commandPlayer", "ops");
        }
    }

    private ServerBot checkChargedCreeper(ServerPlayer owner, ServerBot actor) throws Exception {
        var level = actor.level();
        var creeper = new net.minecraft.world.entity.monster.Creeper(net.minecraft.world.entity.EntityTypes.CREEPER, level);
        creeper.setPos(actor.position());
        creeper.setPowered(true);
        var source = level.damageSources().explosion(creeper, creeper);
        var area = actor.getBoundingBox().inflate(2);
        var id = actor.getUUID();
        var game = level.getGameRules();
        boolean drops = game.get(net.minecraft.world.level.gamerules.GameRules.MOB_DROPS);
        try {
            rules.set("playerDropHead", true);
            game.set(net.minecraft.world.level.gamerules.GameRules.MOB_DROPS, true, null);
            vetoRemoval = true;
            actor.die(source);
            vetoRemoval = false;
            check(!creeper.droppedSkulls && bots.getBotByName(NAME) == actor
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "vetoed charged creeper loot");
            actor.die(source);
            var loot = level.getEntitiesOfClass(ItemEntity.class, area);
            check(creeper.droppedSkulls && loot.size() == 1, "charged creeper head count");
            var head = loot.getFirst().getItem();
            var profile = head.get(DataComponents.PROFILE);
            check(head.is(Items.PLAYER_HEAD) && profile != null && id.equals(profile.partialProfile().id()), "charged head owner");
            loot.forEach(ItemEntity::discard);
            actor = spawn(owner);
            actor.die(source);
            check(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "second head on same explosion");
            return spawn(owner);
        } finally {
            vetoRemoval = false;
            rules.set("playerDropHead", false);
            game.set(net.minecraft.world.level.gamerules.GameRules.MOB_DROPS, drops, null);
            level.getEntitiesOfClass(ItemEntity.class, area).forEach(ItemEntity::discard);
        }
    }

    private ServerBot checkDeathLoot(ServerPlayer owner, ServerBot actor) throws Exception {
        var area = actor.getBoundingBox().inflate(2);
        var level = actor.level();
        var id = actor.getUUID();
        rules.set("headHunter", true);
        rules.set("playerDropsNotDespawning", true);
        actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CLAY_BALL, 3));
        var cursed = new ItemStack(Items.IRON_HELMET);
        cursed.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.VANISHING_CURSE), 1);
        actor.setItemSlot(EquipmentSlot.HEAD, cursed);
        actor.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        rules.set("fakePlayerNoScoreboardCounter", false);
        var board = server.getScoreboard();
        var deaths = board.addObjective("cf_deaths", ObjectiveCriteria.DEATH_COUNT, Component.literal("deaths"),
            ObjectiveCriteria.RenderType.INTEGER, false, null);
        var custom = board.addObjective("cf_custom", Stats.CUSTOM.get(Stats.DEATHS), Component.literal("custom"),
            ObjectiveCriteria.RenderType.INTEGER, false, null);
        var rest = board.addObjective("cf_rest", Stats.CUSTOM.get(Stats.TIME_SINCE_REST), Component.literal("rest"),
            ObjectiveCriteria.RenderType.INTEGER, false, null);
        try {
            actor.awardStat(Stats.CUSTOM.get(Stats.TIME_SINCE_REST), 5);
            vetoDeath = true;
            actor.die(actor.damageSources().generic());
            vetoDeath = false;
            check(bots.getBotByName(NAME) == actor && actor.getMainHandItem().getCount() == 3, "death veto retains inventory");
            vetoRemoval = true;
            actor.die(actor.damageSources().generic());
            vetoRemoval = false;
            check(bots.getBotByName(NAME) == actor && actor.getOffhandItem().is(Items.SHIELD), "removal veto retains equipment");
            check(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "vetoed death spawned loot");
            check(board.getPlayerScoreInfo(actor, deaths) == null && board.getPlayerScoreInfo(actor, rest).value() == 5,
                "veto changed death score or reset rest timer");
            actor.die(actor.damageSources().generic());
            check(board.getPlayerScoreInfo(actor, deaths) != null && board.getPlayerScoreInfo(actor, deaths).value() == 1
                && board.getPlayerScoreInfo(actor, custom).value() == 1 && board.getPlayerScoreInfo(actor, rest).value() == 0,
                "accepted death count, custom statistic and rest timer");
        } finally {
            board.removeObjective(rest);
            board.removeObjective(custom);
            board.removeObjective(deaths);
        }
        ServerBot restored = spawn(owner);
        var loot = level.getEntitiesOfClass(ItemEntity.class, area);
        try {
            check(restored.getInventory().isEmpty() && restored.getEnderChestInventory().getItem(4).getCount() == 3,
                "death duplicated inventory or cleared ender chest");
            check(loot.size() == 3 && loot.stream().allMatch(item -> item.getAge() == -32768)
                && loot.stream().anyMatch(item -> item.getItem().is(Items.CLAY_BALL) && item.getItem().getCount() == 3)
                && loot.stream().anyMatch(item -> item.getItem().is(Items.SHIELD)), "permanent drops and vanishing curse");
            var head = loot.stream().map(ItemEntity::getItem).filter(item -> item.is(Items.PLAYER_HEAD)).findFirst().orElseThrow();
            var profile = head.get(DataComponents.PROFILE);
            check(profile != null && profile.partialProfile().id().equals(id), "fake player head profile");
        } finally {
            loot.forEach(ItemEntity::discard);
        }
        rules.set("headHunter", false);
        rules.set("playerDropsNotDespawning", false);
        return restored;
    }

    private ServerBot spawn(ServerPlayer owner) throws Exception {
        check(command(owner, "spawn") == 1, "spawn");
        return bots.getBotByName(NAME);
    }

    private void checkSaved(ServerBot actor) {
        check(actor.getInventory().getSelectedSlot() == 2 && actor.getMainHandItem().getCount() == 6
            && actor.getOffhandItem().is(Items.TOTEM_OF_UNDYING) && actor.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET)
            && actor.getEnderChestInventory().getItem(4).getCount() == 3 && actor.experienceLevel == 3 && actor.totalExperience == 31,
            "retained equipment, offhand, ender chest and experience");
    }

    private int command(ServerPlayer player, String action) throws Exception {
        return server.getCommands().getDispatcher().execute("player " + NAME + " " + action,
            player.createCommandSourceStack().withSuppressedOutput());
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Carpet fake inventory " + detail);
    }
}
