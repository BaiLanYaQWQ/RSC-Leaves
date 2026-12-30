package org.leavesmc.leaves.bot;

import carpet.script.external.ScarpetRuntime;
import com.google.common.collect.Maps;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.logging.LogUtils;
import io.papermc.paper.adventure.PaperAdventure;
import io.papermc.paper.profile.MutablePropertyMap;
import io.papermc.paper.util.MCUtil;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetFakeManager;
import org.leavesmc.leaves.carpet.CarpetFakeShadow;
import org.leavesmc.leaves.carpet.CarpetScriptCommand;
import org.leavesmc.leaves.carpet.ams.AmsManagementCommands;
import org.leavesmc.leaves.carpet.ams.AmsRecipeLifecycle;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisPossession;
import org.leavesmc.leaves.event.bot.BotCreateEvent;
import org.leavesmc.leaves.event.bot.BotJoinEvent;
import org.leavesmc.leaves.event.bot.BotLoadEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;
import org.leavesmc.leaves.event.bot.BotSpawnLocationEvent;
import org.slf4j.Logger;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

public class BotList {

    public static BotList INSTANCE;

    private static final Logger LOGGER = LogUtils.getLogger();

    private final MinecraftServer server;

    public final List<ServerBot> bots = new CopyOnWriteArrayList<>();
    private final BotDataStorage manualSaveDataStorage;
    private final BotDataStorage resumeDataStorage;
    private final BotDataStorage carpetDataStorage;
    private final CarpetBotIdentity carpetIdentity;
    public final CarpetFakeManager carpetManager;
    private final CarpetBotInventoryStore carpetInventories;
    private final Set<UUID> removingCarpetBots = new HashSet<>();
    private final Set<UUID> unloadingCarpetWorlds = new HashSet<>();

    private boolean saveResume(ServerBot bot) {
        if (bot.isCarpetShadow()) return bot.carpetShadow.checkpoint(bot, false);
        if (bot.isCarpetBot()) return this.carpetDataStorage.saveCarpet(bot, !bot.isResident());
        return this.resumeDataStorage.saveLegacy(bot, null);
    }

    private final Set<String> pendingCarpetNames = new HashSet<>();
    private final Map<UUID, ServerBot> botsByUUID = Maps.newHashMap();
    private final Map<String, ServerBot> botsByLowerName = Maps.newHashMap();
    private final Map<String, Set<String>> botsNameByWorldUuid = Maps.newHashMap();
    private final Map<String, Set<String>> legacyBotsNameByWorldUuid = Maps.newHashMap();

    public BotList(@NotNull MinecraftServer server) {
        this.server = server;
        this.carpetIdentity = new CarpetBotIdentity(server);
        this.carpetManager = new CarpetFakeManager(server);
        this.carpetInventories = new CarpetBotInventoryStore(server);
        this.manualSaveDataStorage = new BotDataStorage(server.storageSource, "fakeplayerdata", "fakeplayer.dat");
        this.resumeDataStorage = new BotDataStorage(server.storageSource, "resume_fakeplayerdata", "resume_fakeplayer.dat");
        this.carpetDataStorage = new BotDataStorage(server.storageSource, "carpet_fakeplayerdata", "carpet_fakeplayer.dat", true);
        INSTANCE = this;
    }

    public void saveAllResumeBots(final int interval) {
        MCUtil.ensureMain("Save Bots", () -> {
            final long now = MinecraftServer.currentTick;
            for (ServerBot bot : bots) {
                if (interval == -1 || now - bot.lastSave >= interval) {
                    // Retrying a failing disk every tick would flood logs and stall the main thread.
                    boolean saved = saveResume(bot);
                    bot.lastSave = saved || interval < 200 ? now : now - interval + 200;
                }
            }
            return null;
        });
    }

    public void saveAllResumeBots() {
        for (ServerBot bot : this.bots) {
            if (bot.isCarpetBot() || bot.isResident()) saveResume(bot);
        }
    }

    public ServerBot createNewBot(@NotNull BotCreateState state) {
        return this.createNewBot(state, false, GameType.SURVIVAL, false, null);
    }

    public boolean hasSavedCarpetBot(String name) {
        return this.carpetDataStorage.getSavedBotList().contains(name.toLowerCase(Locale.ROOT));
    }

    public boolean canCreateCarpetBot(String name) {
        return !this.pendingCarpetNames.contains(name.toLowerCase(Locale.ROOT)) && this.carpetNameAvailable(name);
    }

    private boolean carpetNameAvailable(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        return this.carpetDataStorage.readable() && !key.equals("list") && BotUtil.isCreateLegal(name)
            && LeavesConfig.modify.fakeplayer.unableNames.stream().noneMatch(name::equalsIgnoreCase)
            && (!this.hasSavedCarpetBot(name) || this.carpetDataStorage.manualCarpetLogin(key))
            && !this.getResumeBotList().contains(key) && !this.getManualSavedBotList().contains(key);
    }

    public ServerBot createNewBot(@NotNull BotCreateState state, boolean carpet) {
        return carpet ? this.createCarpetBot(state, GameType.SURVIVAL, false) : this.createNewBot(state);
    }

    public ServerBot createCarpetBot(@NotNull BotCreateState state, @NotNull GameType mode, boolean flying) {
        return this.createCarpetBot(state, mode, flying, null);
    }

    /** Only an explicit scheduled return can reuse an existing player list entry. */
    public ServerBot createCarpetBot(@NotNull BotCreateState state, @NotNull GameType mode, boolean flying, @Nullable UUID returning) {
        // Reserve the final case-insensitive identity across synchronous plugin callbacks.
        String key = state.fullName().toLowerCase(Locale.ROOT);
        if (!this.pendingCarpetNames.add(key)) return null;
        try {
            return this.createNewBot(state, true, mode, flying, returning);
        } finally {
            this.pendingCarpetNames.remove(key);
        }
    }

    private ServerBot createNewBot(BotCreateState state, boolean carpet, GameType mode, boolean flying, @Nullable UUID returning) {
        // Never replace a resident Carpet player whose world or rule is currently disabled.
        if (carpet && !this.carpetNameAvailable(state.fullName())) return null;
        BotCreateEvent event = new BotCreateEvent(state.fullName(), state.skinName(), state.location(), state.createReason(), state.creator());
        event.setCancelled(!BotUtil.isCreateLegal(state.fullName()));
        this.server.server.getPluginManager().callEvent(event);

        if (event.isCancelled() || (carpet && !this.carpetNameAvailable(state.fullName()))) {
            return null;
        }

        Location location = event.getCreateLocation();
        ServerLevel world = ((CraftWorld) location.getWorld()).getHandle();

        UUID id = carpet ? CarpetBotIdentity.id(state.fullName()) : BotUtil.getBotUUID(state);
        if (returning != null && !returning.equals(id)) return null;
        if (carpet && this.server.getPlayerList().getPlayer(id) != null) return null;
        GameProfile profile = createBotProfile(id, state.fullName(), state.skin());
        ServerBot bot = new ServerBot(this.server, world, profile, carpet);
        bot.createState = state;
        if (event.getCreator() instanceof org.bukkit.entity.Player player) {
            bot.createPlayer = player.getUniqueId();
        }

        if (carpet && this.hasSavedCarpetBot(state.fullName())) {
            if (this.carpetInventories.unclaimed(state.fullName())) return null;
            bot.connection = new ServerBotPacketListenerImpl(this.server, bot);
            var login = this.carpetDataStorage.manualLogin(bot).orElse(null);
            if (login == null) return null;
            bot.initCarpetMode(mode, flying);
            return this.placeNewBot(bot, world, location, login.input(), login.id(), returning);
        }
        if (carpet) bot.initCarpetMode(mode, flying);
        return this.placeNewBot(bot, world, location, null, null, returning);
    }

    public boolean canShadow(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        return this.carpetDataStorage.readable() && !key.equals("list") && name.matches("[a-zA-Z0-9_]{4,16}")
            && !this.pendingCarpetNames.contains(key) && this.getBotByName(name) == null
            && this.bots.size() < LeavesConfig.modify.fakeplayer.limit
            && LeavesConfig.modify.fakeplayer.unableNames.stream().noneMatch(name::equalsIgnoreCase)
            && !this.hasSavedCarpetBot(name) && !this.getResumeBotList().contains(key) && !this.getManualSavedBotList().contains(key);
    }

    public ServerBot placeShadow(CarpetFakeShadow shadow, BotCreateState state, GameType mode, boolean flying) {
        String key = state.fullName().toLowerCase(Locale.ROOT);
        if (!this.canCreateCarpetBot(state.fullName()) || !this.pendingCarpetNames.add(key)) return null;
        try {
            BotCreateEvent event = new BotCreateEvent(state.fullName(), state.skinName(), state.location(), state.createReason(), state.creator());
            this.server.server.getPluginManager().callEvent(event);
            if (event.isCancelled() || !this.carpetNameAvailable(state.fullName())) return null;
            Location location = event.getCreateLocation();
            ServerLevel level = ((CraftWorld) location.getWorld()).getHandle();
            var bot = new ServerBot(this.server, level, shadow.profile(), true);
            bot.carpetShadow = shadow;
            // A resident command sender would keep the closed account and its connection alive.
            bot.createState = BotCreateState.builder(state.fullName(), location).name(state.fullName())
                .createReason(state.createReason()).build();
            bot.initCarpetMode(mode, flying);
            return this.placeNewBot(bot, level, location, null);
        } finally {
            this.pendingCarpetNames.remove(key);
        }
    }

    public ServerBot loadNewManualSavedBot(String fullName) {
        return this.loadNewBot(fullName, this.manualSaveDataStorage);
    }

    public ServerBot loadNewResumeBot(String fullName) {
        return this.loadNewBot(fullName, this.resumeDataStorage);
    }

    public ServerBot loadNewBot(String inputName, BotDataStorage storage) {
        String lowerName = inputName.toLowerCase(Locale.ROOT);
        if (storage != this.carpetDataStorage) return loadReservedBot(inputName, storage, lowerName);
        if (!this.pendingCarpetNames.add(lowerName)) return null;
        try {
            return loadReservedBot(inputName, storage, lowerName);
        } finally {
            this.pendingCarpetNames.remove(lowerName);
        }
    }

    private ServerBot loadReservedBot(String inputName, BotDataStorage storage, String lowerName) {
        if (botsByLowerName.containsKey(lowerName)) {
            return null;
        }
        try {
            if (!storage.getSavedBotList().contains(lowerName)) {
                return null;
            }
            String name = storage.getNameFromLower(lowerName);
            UUID uuid = storage.getUUIDFromLower(lowerName);
            BotLoadEvent event = new BotLoadEvent(name, uuid);
            this.server.server.getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                return null;
            }

            ServerBot bot = new ServerBot(this.server, this.server.getLevel(Level.OVERWORLD), new GameProfile(uuid, name), storage == this.carpetDataStorage);
            bot.connection = new ServerBotPacketListenerImpl(this.server, bot);
            Optional<ValueInput> optional;
            if (bot.isCarpetBot()) {
                var reporter = new ProblemReporter.Collector();
                optional = storage.load(bot, reporter);
                if (!reporter.isEmpty()) {
                    LOGGER.warn("Invalid Carpet snapshot for {}, retained on disk: {}", name, reporter.getReport());
                    return null;
                }
            } else {
                try (var scoped = new ProblemReporter.ScopedCollector(bot.problemPath(), LOGGER)) {
                    optional = storage.load(bot, scoped);
                }
            }

            if (optional.isEmpty()) {
                return null;
            }
            ValueInput nbt = optional.get();

            ServerLevel world = BotDataStorage.savedWorld(nbt);
            if (world == null || this.server.getLevel(world.dimension()) != world) return null;
            return this.placeNewBot(bot, world, bot.getLocation(), nbt);
        } catch (Exception e) {
            LOGGER.error("Failed to load bot {}", inputName, e);
            return null;
        }
    }

    public ServerBot placeNewBot(@NotNull ServerBot bot, ServerLevel world, Location location, ValueInput save) {
        return this.placeNewBot(bot, world, location, save, null, null);
    }

    private ServerBot placeNewBot(ServerBot bot, ServerLevel world, Location location, ValueInput save,
                                  @Nullable UUID manual, @Nullable UUID returning) {
        Optional<ValueInput> optional = Optional.ofNullable(save);

        bot.isRealPlayer = true;
        bot.loginTime = System.currentTimeMillis();
        bot.connection = new ServerBotPacketListenerImpl(this.server, bot);
        bot.setServerLevel(world);

        BotSpawnLocationEvent event = new BotSpawnLocationEvent(bot.getBukkitEntity(), location);
        this.server.server.getPluginManager().callEvent(event);
        location = event.getSpawnLocation();
        // A plugin can switch the UUID policy during either creation event.
        if (returning != null && !returning.equals(CarpetBotIdentity.id(bot.getScoreboardName()))) return null;
        // A plugin may have synchronously filled the last slot or claimed the name during either event.
        // Loaded bots already own their saved identity; never apply new-spawn checks to them.
        if (bot.isCarpetBot() && (this.unloadingCarpetWorlds.contains(world.uuid) || this.server.getLevel(world.dimension()) != world
                || this.server.getPlayerList().getPlayer(bot.getUUID()) != null
                || this.server.getPlayerList().getPlayerByName(bot.getScoreboardName()) != null
                || (save == null || manual != null) && !this.carpetNameAvailable(bot.getScoreboardName()))) return null;

        if (bot.isCarpetShadow() && !bot.carpetShadow.restore(bot)) return null;
        bot.setServerLevel(world); // Leaves - 26.2: spawnIn renamed
        bot.gameMode.setLevel(bot.level());

        bot.setPosRaw(location.getX(), location.getY(), location.getZ());
        bot.setRot(location.getYaw(), location.getPitch());

        bot.connection.teleport(bot.getX(), bot.getY(), bot.getZ(), bot.getYRot(), bot.getXRot());

        if (bot.isCarpetBot() && !bot.isCarpetShadow()) {
            String name = bot.getScoreboardName();
            if (save == null) {
                if (!this.carpetInventories.restore(bot)) return null;
            } else if (this.carpetInventories.unclaimed(name)
                    || !this.carpetDataStorage.retireCarpet(name, manual == null ? bot.getUUID() : manual)) return null;
        }
        this.bots.add(bot);
        this.botsByLowerName.put(bot.getScoreboardName().toLowerCase(Locale.ROOT), bot);
        this.botsByUUID.put(bot.getUUID(), bot);

        bot.suppressTrackerForLogin = true;
        world.addNewPlayer(bot);
        if (bot.isCarpetBot()) {
            this.carpetIdentity.refresh(this.bots);
            this.carpetIdentity.join(bot);
            if (GeneralCompatConfig.allowListingFakePlayers) this.server.invalidateStatus();
        }
        if (bot.isCarpetBot() && !bot.isCarpetShadow() && GeneralCompatConfig.fakePlayerSpawnNoKnockback) {
            bot.setDeltaMovement(Vec3.ZERO);
            bot.setRemainingFireTicks(0);
            bot.fallDistance = 0.0F;
            for (var effect : List.copyOf(bot.getActiveEffects())) {
                if (effect.getEffect().value().getCategory() == MobEffectCategory.HARMFUL) {
                    bot.removeEffect(effect.getEffect());
                }
            }
        }
        if (bot.isCarpetShadow()) bot.carpetShadow.restoreEntities(bot);
        optional.ifPresent(nbt -> {
            bot.loadAndSpawnEnderPearls(nbt);
            bot.loadAndSpawnParentVehicle(nbt);
        });

        BotJoinEvent event1 = new BotJoinEvent(bot.getBukkitEntity(), returning != null ? null : PaperAdventure.asAdventure(Component.translatable("multiplayer.player.joined", bot.getDisplayName())).style(Style.style(NamedTextColor.YELLOW)));
        this.server.server.getPluginManager().callEvent(event1);

        // A listener may already have retired this bot. Never put a removed entity back on TAB.
        if (bot.isCarpetBot() && !activeCarpetBot(bot)) return null;
        net.kyori.adventure.text.Component joinMessage = event1.joinMessage();
        if (returning == null && joinMessage != null && !joinMessage.equals(net.kyori.adventure.text.Component.empty())) {
            this.server.getPlayerList().broadcastSystemMessage(PaperAdventure.asVanilla(joinMessage), false);
        }

        bot.renderInfo();
        bot.suppressTrackerForLogin = false;

        bot.level().getChunkSource().chunkMap.addEntity(bot);
        bot.renderData();
        bot.initInventoryMenu();
        if (bot.isCarpetBot()) {
            // No network login for synthetic connections. Effects and recipe grants can each
            // invoke plugins that remove this bot or replace it with another of the same UUID.
            if (LeavesConfig.protocol.leavesCarpetSupport) {
                AmsManagementCommands.onJoin(bot);
                if (!activeCarpetBot(bot)) return null;
            }
            AmsRecipeLifecycle.loggedIn(bot);
            if (!activeCarpetBot(bot)) return null;
            if (CarpetScriptCommand.fullEnabled()) {
                bot.scarpetJoined = true;
                ScarpetRuntime.onJoin(bot);
            }
        } else {
            botsNameByWorldUuid.computeIfAbsent(bot.level().uuid.toString(), k -> new HashSet<>()).add(bot.getBukkitEntity().getName());
        }
        if (returning == null) BotList.LOGGER.info("{}[{}] logged in with entity id {} at ([{}]{}, {}, {})", bot.getName().getString(), "Local", bot.getId(), bot.level().serverLevelData.getLevelName(), bot.getX(), bot.getY(), bot.getZ());
        return bot;
    }

    private boolean activeCarpetBot(ServerBot bot) {
        return this.botsByUUID.get(bot.getUUID()) == bot && !bot.isRemoved();
    }

    public boolean removingCarpetBot(ServerBot bot) {
        return this.removingCarpetBots.contains(bot.getUUID());
    }

    public boolean removeBot(@NotNull ServerBot bot, @NotNull BotRemoveEvent.RemoveReason reason, @Nullable CommandSender remover, boolean save, boolean resume) {
        if (!bot.isCarpetBot()) return removeTrackedBot(bot, reason, remover, save, resume, false, null);
        return removeCarpetBot(bot, reason, remover, save, resume, false, null);
    }

    boolean removeForCarpetDeath(ServerBot bot, DamageSource source, boolean keep) {
        return removeCarpetBot(bot, BotRemoveEvent.RemoveReason.DEATH, null, keep, false, false, source);
    }

    public boolean removeForCarpetRelogin(@NotNull ServerBot bot, @NotNull CommandSender requester) {
        return bot.isCarpetBot() && !bot.isCarpetShadow()
            && removeCarpetBot(bot, BotRemoveEvent.RemoveReason.COMMAND, requester, true, false, true, null);
    }

    /** A cancelled or failed return must release only the old identity, never a new occupant. */
    public void finishCarpetRelogin(String name, UUID identity) {
        if (this.server.getPlayerList().getPlayer(identity) == null) {
            var remove = new ClientboundPlayerInfoRemovePacket(List.of(identity));
            this.server.getPlayerList().getPlayers().forEach(player -> player.connection.send(remove));
        }
        var active = this.getBotByName(name);
        if (active == null || !active.isCarpetBot() || active.isCarpetShadow() || !active.getScoreboardName().equals(name)) {
            this.carpetIdentity.leave(name);
        }
    }

    private boolean removeCarpetBot(ServerBot bot, BotRemoveEvent.RemoveReason reason, @Nullable CommandSender remover,
                                    boolean save, boolean resume, boolean relogin, @Nullable DamageSource deathSource) {
        if (this.botsByUUID.get(bot.getUUID()) != bot || !this.removingCarpetBots.add(bot.getUUID())) return false;
        try {
            return removeTrackedBot(bot, reason, remover, save, resume, relogin, deathSource);
        } finally {
            this.removingCarpetBots.remove(bot.getUUID());
        }
    }

    private boolean removeTrackedBot(ServerBot bot, BotRemoveEvent.RemoveReason reason, @Nullable CommandSender remover,
                                     boolean save, boolean resume, boolean relogin, @Nullable DamageSource deathSource) {
        BotRemoveEvent event = new BotRemoveEvent(bot.getBukkitEntity(), reason, remover, relogin ? null : PaperAdventure.asAdventure(Component.translatable("multiplayer.player.left", bot.getDisplayName())).style(Style.style(NamedTextColor.YELLOW)), save);
        this.server.server.getPluginManager().callEvent(event);

        if (event.isCancelled() && event.getReason() != BotRemoveEvent.RemoveReason.INTERNAL) {
            return false;
        }

        boolean inventoryOnly = bot.isCarpetBot() && !resume
            && (reason == BotRemoveEvent.RemoveReason.DEATH || reason == BotRemoveEvent.RemoveReason.COMMAND);
        if (bot.isCarpetBot()) {
            TisPossession.returnToAccount(bot);
            // Native screen teardown returns the cursor and pending crafting ingredients before saving.
            if (bot.containerMenu != bot.inventoryMenu) bot.closeContainer();
            if (!bot.inventoryMenu.getCarried().isEmpty() || !bot.inventoryMenu.getCraftSlots().isEmpty()) {
                bot.inventoryMenu.removed(bot);
            }
        }
        boolean shadowDrops = bot.isCarpetShadow() && reason == BotRemoveEvent.RemoveReason.DEATH && !event.shouldSave();
        if (bot.isCarpetShadow()) {
            if (!bot.carpetShadow.checkpoint(bot, shadowDrops)) return false;
        } else if (bot.isCarpetBot()) {
            if (inventoryOnly) {
                if (!this.carpetInventories.save(bot, event.shouldSave(), () -> retireSnapshot(bot))) return false;
            } else if (event.shouldSave()) {
                if (!this.carpetDataStorage.saveCarpet(bot, !resume)) return false;
            } else if (!retireSnapshot(bot)) return false;
        } else if (event.shouldSave()) {
            var storage = resume ? this.resumeDataStorage : this.manualSaveDataStorage;
            if (!storage.saveLegacy(bot, resume ? null : this.resumeDataStorage)) return false;
        }
        if (bot.removeTaskId != -1) {
            Bukkit.getScheduler().cancelTask(bot.removeTaskId);
            bot.removeTaskId = -1;
        }

        // A cancelled removal or failed save leaves this session live. Snapshot before
        // disconnect so Scarpet still sees the retiring actor during a shadow handoff.
        if (bot.scarpetJoined) {
            bot.scarpetJoined = false;
            if (CarpetScriptCommand.fullEnabled() && !this.server.isStopped()) {
                ScarpetRuntime.onLeave(bot, Component.literal(reason.name().toLowerCase(Locale.ROOT)));
            }
        }
        bot.disconnect();
        if (bot.isCarpetBot()) {
            if (!relogin) this.carpetIdentity.leave(bot.getScoreboardName());
            this.carpetManager.retired(bot);
        }

        if (!bot.isCarpetBot() && !event.shouldSave()) this.resumeDataStorage.removeSavedData(bot.nameAndId().name());
        if (bot.isCarpetShadow() ? shadowDrops : !event.shouldSave()) {
            bot.dropExperience();
            if (bot.isCarpetBot() && reason == BotRemoveEvent.RemoveReason.DEATH) {
                bot.dropCarpetDeathLoot(deathSource);
            } else {
                bot.dropAll(true);
            }
            if (!bot.isCarpetBot()) {
                botsNameByWorldUuid.getOrDefault(bot.level().uuid.toString(), new HashSet<>()).remove(bot.getBukkitEntity().getName());
            }
        }

        if (bot.isPassenger() && (bot.isCarpetShadow() || event.shouldSave() && !inventoryOnly)) {
            Entity entity = bot.getRootVehicle();
            if (entity.hasExactlyOnePlayerPassenger()) {
                bot.stopRiding();
                entity.getPassengersAndSelf().forEach((entity1) -> {
                    if (!org.leavesmc.leaves.LeavesConfig.modify.oldMC.voidTrade && entity1 instanceof AbstractVillager villager) {
                        final Player human = villager.getTradingPlayer();
                        if (human != null) {
                            villager.setTradingPlayer(null);
                        }
                    }
                    entity1.setRemoved(Entity.RemovalReason.UNLOADED_WITH_PLAYER);
                });
            }
        }

        bot.unRide();
        for (ThrownEnderpearl thrownEnderpearl : bot.getEnderPearls()) {
            if (!thrownEnderpearl.level().paperConfig().misc.legacyEnderPearlBehavior) {
                thrownEnderpearl.setRemoved(Entity.RemovalReason.UNLOADED_WITH_PLAYER, EntityRemoveEvent.Cause.PLAYER_QUIT);
            } else {
                thrownEnderpearl.setOwner(null);
            }
        }

        bot.level().removePlayerImmediately(bot, Entity.RemovalReason.UNLOADED_WITH_PLAYER);
        this.bots.remove(bot);
        if (bot.isCarpetBot() && GeneralCompatConfig.allowListingFakePlayers) this.server.invalidateStatus();
        this.botsByLowerName.remove(bot.getScoreboardName().toLowerCase(Locale.ROOT));

        UUID uuid = bot.getUUID();
        ServerBot bot1 = this.botsByUUID.get(uuid);
        if (bot1 == bot) {
            this.botsByUUID.remove(uuid);
        }

        if (bot.isCarpetShadow()) bot.carpetShadow.retire(bot);
        // Keep the UUID and its scoreboard decoration through the one-tick gap.
        // The old entity ID still has to go, and the new entity still sends its full player info.
        if (!relogin) bot.removeTab();
        ClientboundRemoveEntitiesPacket packet = new ClientboundRemoveEntitiesPacket(bot.getId());
        for (ServerPlayer player : bot.level().players()) {
            if (!(player instanceof ServerBot)) {
                player.connection.send(packet);
            }
        }

        net.kyori.adventure.text.Component removeMessage = event.removeMessage();
        if (!relogin && removeMessage != null && !removeMessage.equals(net.kyori.adventure.text.Component.empty())) {
            this.server.getPlayerList().broadcastSystemMessage(PaperAdventure.asVanilla(removeMessage), false);
        }
        return true;
    }

    public void removeAllIn(String worldUuid) {
        for (ServerBot bot : this.bots) {
            if ((bot.isCarpetBot() || bot.isResident()) && bot.level().uuid.toString().equals(worldUuid)) removeOnUnload(bot);
        }
    }

    /** Preserve Leaves' original pre-listener behavior for /bot. */
    public void removeLeavesIn(UUID world) {
        for (ServerBot bot : this.bots) {
            if (!bot.isCarpetBot() && bot.isResident() && bot.level().uuid.equals(world)) removeOnUnload(bot);
        }
    }

    /** Run only after plugins accept the unload. Never let a live actor outlast its world. */
    public boolean prepareCarpetUnload(UUID world) {
        if (!this.unloadingCarpetWorlds.add(world)) {
            LOGGER.warn("Cancelled recursive unload of world {} during Carpet player retirement", world);
            return false;
        }
        try {
            // A failed /bot save leaves the actor registered. Ticking it after chunk shutdown would crash the server.
            for (var bot : this.bots) {
                if (!bot.isCarpetBot() && bot.level().uuid.equals(world)) return failedUnload(world, bot);
            }
            var actors = this.bots.stream().filter(bot -> bot.isCarpetBot() && bot.level().uuid.equals(world)).toList();
            // Catch a failing volume or changed shadow data before removing another actor from that world.
            if (actors.size() > 1) {
                for (var actor : actors) {
                    if (!saveResume(actor)) return failedUnload(world, actor);
                }
            }
            for (var actor : actors) {
                if (actor.level().uuid.equals(world) && this.botsByUUID.get(actor.getUUID()) == actor && !removeOnUnload(actor)) {
                    return failedUnload(world, actor);
                }
            }
            for (var actor : this.bots) {
                if (actor.level().uuid.equals(world)) return failedUnload(world, actor);
            }
            return true;
        } finally {
            this.unloadingCarpetWorlds.remove(world);
        }
    }

    private static boolean failedUnload(UUID world, ServerBot actor) {
        LOGGER.error("Cancelled unload of world {} to keep bot {} online. Check any storage or shadow conflict, verify the snapshot, then save or move the bot before retrying.", world, actor.getScoreboardName());
        return false;
    }

    private boolean retireSnapshot(ServerBot bot) {
        return !this.hasSavedCarpetBot(bot.getScoreboardName())
            || this.carpetDataStorage.retireCarpet(bot.getScoreboardName(), bot.getUUID());
    }

    private boolean removeOnUnload(ServerBot bot) {
        bot.resume = bot.isResident();
        // Carpet always saves a clean shutdown. The resident rule controls automatic login.
        boolean removed = this.removeBot(bot, BotRemoveEvent.RemoveReason.INTERNAL, null, bot.isCarpetBot() || bot.resume, bot.resume);
        if (!removed && bot.isCarpetBot()) LOGGER.error("Failed to retire Carpet player {} on unload", bot.getScoreboardName());
        return removed;
    }

    public void removeAll() {
        this.carpetManager.beforeShutdown(this.bots);
        this.bots.forEach(this::removeOnUnload);
    }

    public void removeLeavesBots() {
        this.bots.stream().filter(bot -> !bot.isCarpetBot()).forEach(this::removeOnUnload);
    }

    public void loadResumeBotInfo() {
        if (!LeavesConfig.modify.fakeplayer.enable || !LeavesConfig.modify.fakeplayer.canResident) {
            return;
        }
        CompoundTag savedBotList = this.getResumeBotList().copy();
        for (Map.Entry<String, Tag> entry : savedBotList.entrySet()) {
            String lowerName = entry.getKey();
            String fullName = ((CompoundTag) entry.getValue()).getStringOr("name", lowerName);
            UUID levelUuid = BotUtil.getBotLevel(fullName, this.resumeDataStorage);
            if (levelUuid == null) {
                LOGGER.warn("Bot {} has no world UUID, skipping loading.", fullName);
                continue;
            }
            this.botsNameByWorldUuid
                .computeIfAbsent(levelUuid.toString(), (k) -> new HashSet<>())
                .add(fullName);
        }
        loadLegacyResumeBotInfo();
    }

    private void loadLegacyResumeBotInfo() {
        CompoundTag savedBotList = this.getManualSavedBotList().copy();
        for (String fullName : savedBotList.keySet()) {
            // Legacy format saved fullName as the key
            CompoundTag nbt = savedBotList.getCompound(fullName).orElseThrow();
            if (!nbt.getBoolean("resume").orElse(false)) {
                continue;
            }
            UUID levelUuid = BotUtil.getBotLevel(fullName, this.manualSaveDataStorage);
            if (levelUuid == null) {
                LOGGER.warn("Bot {} has no world UUID, skipping loading.", fullName);
                continue;
            }
            this.legacyBotsNameByWorldUuid
                .computeIfAbsent(levelUuid.toString(), (k) -> new HashSet<>())
                .add(fullName);
        }
    }

    public void loadResume(String worldUuid) {
        if (FakePlayerCompatConfig.fakePlayerResident && this.carpetDataStorage.readable()) {
            for (String key : Set.copyOf(this.carpetDataStorage.getSavedBotList().keySet())) {
                if (this.botsByLowerName.containsKey(key)) continue;
                var name = this.carpetDataStorage.carpetName(key).orElse(null);
                if (name == null || this.carpetInventories.unclaimed(name)) {
                    LOGGER.warn("Skipping invalid or conflicting Carpet roster entry {}", key);
                    continue;
                }
                UUID level = BotUtil.getBotLevel(name, this.carpetDataStorage);
                if (level != null && worldUuid.equals(level.toString()) && BotUtil.isCreateLegal(name)) {
                    this.loadNewBot(name, this.carpetDataStorage);
                }
            }
        }
        if (!LeavesConfig.modify.fakeplayer.enable || !LeavesConfig.modify.fakeplayer.canResident) {
            return;
        }
        new HashSet<>(this.botsNameByWorldUuid.getOrDefault(worldUuid, new HashSet<>())).forEach(this::loadNewResumeBot);
        new HashSet<>(this.legacyBotsNameByWorldUuid.getOrDefault(worldUuid, new HashSet<>())).forEach(this::loadNewManualSavedBot);
    }

    public void updateBotLevel(@NotNull ServerBot bot, @NotNull ServerLevel level) {
        if (bot.isCarpetBot()) return;
        String prevUuid = bot.level().uuid.toString();
        String newUuid = level.uuid.toString();
        this.botsNameByWorldUuid
            .computeIfAbsent(newUuid, (k) -> new HashSet<>())
            .add(bot.getBukkitEntity().getName());
        this.botsNameByWorldUuid
            .computeIfAbsent(prevUuid, (k) -> new HashSet<>())
            .remove(bot.getBukkitEntity().getName());
    }

    public void networkTick() {
        CarpetFakeShadow.tick(this.server);
        this.carpetManager.tick();
        this.carpetIdentity.refresh(this.bots);
        this.bots.forEach(ServerBot::networkTick);
    }

    @Nullable
    public ServerBot getBot(@NotNull UUID uuid) {
        return this.botsByUUID.get(uuid);
    }

    @Nullable
    public ServerBot getBotByName(@NotNull String name) {
        return this.botsByLowerName.get(name.toLowerCase(Locale.ROOT));
    }

    public CompoundTag getManualSavedBotList() {
        return this.getSavedBotList(this.manualSaveDataStorage);
    }

    public CompoundTag getResumeBotList() {
        return this.getSavedBotList(this.resumeDataStorage);
    }

    public CompoundTag getSavedBotList(@NotNull BotDataStorage storage) {
        return storage.getSavedBotList();
    }

    @Contract("_, _, _ -> new")
    public static @NotNull GameProfile createBotProfile(UUID uuid, String name, String[] skin) {
        GameProfile profile = new GameProfile(uuid, name, new MutablePropertyMap());
        profile.properties().put("is_bot", new Property("is_bot", "true"));
        if (skin != null) {
            profile.properties().put("textures", new Property("textures", skin[0], skin[1]));
        }
        return profile;
    }
}
