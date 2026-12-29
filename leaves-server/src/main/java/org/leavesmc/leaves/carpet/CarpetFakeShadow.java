// SPDX-License-Identifier: LGPL-3.0-or-later
package org.leavesmc.leaves.carpet;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.bukkit.Location;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.actions.AbstractBotAction;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.bot.BotCreateEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A shadow owns a real inventory from confirmed disconnect to the first login read.
 * All placement, removal and player file replacement run on the server thread.
 * Only gameplay data crosses the boundary. In particular the runtime identity,
 * command permissions, signed session, plugin data and saved fake profiles never do.
 */
public final class CarpetFakeShadow {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<UUID, CarpetFakeShadow> SESSIONS = new ConcurrentHashMap<>();
    private static final List<String> FIELDS = List.of(
        "RootVehicle", "ender_pearls", "Inventory", "EnderItems", "equipment", "SelectedItemSlot", "XpP", "XpLevel", "XpTotal", "XpSeed", "Score",
        "Health", "HurtTime", "DeathTime", "AbsorptionAmount", "active_effects", "ShoulderEntityLeft", "ShoulderEntityRight",
        "foodLevel", "foodTickTimer", "foodSaturationLevel", "foodExhaustionLevel",
        "WorldUUIDMost", "WorldUUIDLeast", "Dimension", "Pos", "Motion", "Rotation", "OnGround", "fall_distance",
        "Fire", "Air", "TicksFrozen", "PortalCooldown", "FallFlying", "LastDeathLocation", "respawn",
        "warden_spawn_tracker", "entered_nether_pos", "raid_omen_position", "recipeBook"
    );

    private final NameAndId owner;
    private final GameProfile profile;
    private GameType mode;
    private boolean flying;
    private final boolean sneaking, sprinting;
    private final Path file, recovery;
    private Location location;
    private boolean frozen, recovered;
    private long retryAt;
    private long warnAt;
    private List<AbstractBotAction<?>> actions;
    private ServerPlayer original;
    private CommandSourceStack source;
    private volatile CompoundTag baseline;
    private ServerBot actor;
    private int remaining = 40;
    private boolean placing;

    private CarpetFakeShadow(CommandSourceStack source, ServerPlayer target) {
        this.original = target;
        this.source = source;
        this.owner = target.nameAndId();
        this.profile = BotList.createBotProfile(UUID.randomUUID(), owner.name(), null);
        this.profile.properties().putAll("textures", target.getGameProfile().properties().get("textures"));
        this.sneaking = target.isShiftKeyDown();
        this.sprinting = target.isSprinting();
        this.file = source.getServer().getPlayerList().playerIo.getPlayerDir().toPath().resolve(owner.id() + ".dat");
        this.recovery = source.getServer().storageSource.getLevelPath(new LevelResource("carpet_shadow_recovery"))
            .resolve(owner.id() + "-" + profile.id() + ".dat");
        this.actions = CarpetAmsPlayerActions.transfer(target);
    }

    public GameProfile profile() {
        return profile;
    }

    static boolean start(CommandSourceStack source, ServerPlayer target) {
        var server = source.getServer();
        if (!server.isSameThread() || !CarpetAmsPlayerActions.allowed(source, target) || target.isDeadOrDying()
                || !target.getBukkitEntity().isPersistent() || org.spigotmc.SpigotConfig.disablePlayerDataSaving
                || server.getPlayerList().getPlayer(target.getUUID()) != target || server.isSingleplayerOwner(target.nameAndId())
                || !server.getBotList().canShadow(target.getScoreboardName()) || busy(target.nameAndId())
                || !target.connection.isAcceptingMessages() || target.connection.connection.handleConnectionDisconnectOnNextTick) return false;
        var session = new CarpetFakeShadow(source, target);
        if (SESSIONS.putIfAbsent(session.owner.id(), session) != null) return false;
        boolean accepted = false;
        try {
            target.connection.disconnect(Component.translatable("multiplayer.disconnect.duplicate_login"),
                io.papermc.paper.connection.DisconnectionReason.UNKNOWN);
            // Paper sets this flag only after a non-cancelled PlayerKickEvent.
            accepted = target.connection.connection.handleConnectionDisconnectOnNextTick;
            if (!accepted) return false;
            CarpetAmsPlayerActions.stop(target);
            if (target.isUsingItem()) target.releaseUsingItem();
            return true;
        } finally {
            if (!accepted) SESSIONS.remove(session.owner.id(), session);
        }
    }

    /** Capture the native quit save itself, never a potentially older file left on disk. */
    public static void recorded(Player player, CompoundTag saved) {
        if (SESSIONS.isEmpty()) return;
        var session = SESSIONS.get(player.getUUID());
        if (session != null && session.original == player && session.original.hasDisconnected() && session.actor == null) {
            // Both kick and quit subscribers may move or demote the account before the native save.
            session.mode = session.original.gameMode();
            session.flying = session.original.getAbilities().flying;
            session.location = session.original.getBukkitEntity().getLocation();
            session.baseline = saved.copy();
        }
    }

    private static CarpetFakeShadow find(NameAndId profile) {
        var exact = SESSIONS.get(profile.id());
        if (exact != null) return exact;
        for (var session : SESSIONS.values()) {
            if (profile.name().equalsIgnoreCase(session.owner.name())) return session;
        }
        return null;
    }

    static boolean pending(ServerPlayer player) {
        if (player == null || SESSIONS.isEmpty()) return false;
        var session = SESSIONS.get(player.getUUID());
        return session != null && session.original == player;
    }

    public boolean suspended() {
        return frozen || GeneralCompatConfig.realPlayerControlDisabled || "false".equalsIgnoreCase(FakePlayerCompatConfig.commandPlayer);
    }

    static boolean busy(NameAndId profile) {
        return !SESSIONS.isEmpty() && find(profile) != null;
    }

    static void beforeLogin(MinecraftServer server, NameAndId profile) {
        if (SESSIONS.isEmpty()) return;
        var session = find(profile);
        if (session == null) return;
        if (!server.isSameThread() || session.placing) throw new IllegalStateException("Shadow handoff already in progress");
        if (session.actor == null) SESSIONS.remove(session.owner.id(), session);
        else if (!server.getBotList().removeBot(session.actor, BotRemoveEvent.RemoveReason.INTERNAL, null, true, false)) {
            throw new IllegalStateException("Cannot return shadow inventory to " + session.owner.id());
        }
    }

    public static void tick(MinecraftServer server) {
        if (SESSIONS.isEmpty()) return;
        for (var session : List.copyOf(SESSIONS.values())) {
            if (session.actor != null) {
                if (session.suspended() && MinecraftServer.currentTick >= session.retryAt) {
                    session.retryAt = MinecraftServer.currentTick + 200L;
                    server.getBotList().removeBot(session.actor, BotRemoveEvent.RemoveReason.INTERNAL, null, true, false);
                }
                continue;
            }
            if (session.placing) continue;
            if (server.getPlayerList().getPlayer(session.owner.id()) == session.original && --session.remaining > 0) continue;
            try {
                session.placing = true;
                if (!session.place(server)) LOGGER.warn("Could not place Carpet shadow for {}", session.owner.id());
            } catch (RuntimeException failure) {
                LOGGER.error("Could not place Carpet shadow for {}", session.owner.id(), failure);
            } finally {
                session.placing = false;
                session.source = null;
                session.original = null;
                session.actions = List.of();
                if (session.actor == null || server.getBotList().getBot(session.profile.id()) != session.actor) {
                    SESSIONS.remove(session.owner.id(), session);
                }
            }
        }
    }

    private boolean canPlace(MinecraftServer server) {
        if (baseline == null || suspended() || !original.isRemoved() || server.getPlayerList().getPlayer(owner.id()) != null
                || server.getPlayerList().getPlayerByName(owner.name()) != null || server.getPlayerList().getBans().isBanned(owner)
                || !location.isWorldLoaded() || baseline.getFloatOr("Health", 0) <= 0) return false;
        return source.getPlayer() == original
            ? CarpetCommandPermissions.canUse(original.createCommandSourceStack(), FakePlayerCompatConfig.commandPlayer)
            : CarpetAmsPlayerActions.authorized(source, false);
    }

    private boolean place(MinecraftServer server) {
        if (!canPlace(server)) return false;
        var state = BotCreateState.builder(owner.name(), location).name(owner.name()).creator(source.getBukkitSender())
            .createReason(BotCreateEvent.CreateReason.COMMAND).build();
        var placed = server.getBotList().placeShadow(this, state, mode, flying);
        if (placed == null || placed.isRemoved()) return false;
        placed.setShiftKeyDown(sneaking);
        placed.setSprinting(sprinting);
        for (var action : actions) placed.scheduleCarpetAction(action, source.getBukkitSender());
        return true;
    }

    private boolean unchanged() throws IOException {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
            && owner.id().equals(baseline.read("UUID", UUIDUtil.CODEC).orElse(null))
            && NbtUtils.getDataVersion(baseline) == ca.spottedleaf.dataconverter.minecraft.util.Version.getCurrentVersion()
            && baseline.equals(CarpetFakeOfflineInventory.read(file));
    }

    public boolean restore(ServerBot bot) {
        if (SESSIONS.get(owner.id()) != this || !placing || actor != null || !profile.id().equals(bot.getUUID())) return false;
        try {
            if (!canPlace(bot.level().getServer()) || !unchanged()) return false;
            var data = new CompoundTag();
            for (var key : FIELDS) if (baseline.contains(key)) data.put(key, baseline.get(key).copy());
            // Read attributes for health and equipment, but keep the human's persisted modifiers independent.
            if (baseline.contains("attributes")) data.put("attributes", baseline.get("attributes").copy());
            data.putInt("playerGameType", mode.getId());
            var reporter = new ProblemReporter.Collector();
            bot.load(TagValueInput.create(reporter, bot.registryAccess(), data));
            if (!reporter.isEmpty()) throw new IOException("Invalid player data: " + reporter.getReport());
            actor = bot;
            return true;
        } catch (Exception failure) {
            LOGGER.error("Cannot load Carpet shadow for {}", owner.id(), failure);
            return false;
        }
    }

    public void restoreEntities(ServerBot bot) {
        if (actor != bot || !placing) return;
        var entities = new CompoundTag();
        if (baseline.contains("RootVehicle")) entities.put("RootVehicle", baseline.get("RootVehicle").copy());
        if (baseline.contains("ender_pearls")) entities.put("ender_pearls", baseline.get("ender_pearls").copy());
        remapPearls(entities, owner.id(), profile.id());
        var input = TagValueInput.create(ProblemReporter.DISCARDING, bot.registryAccess(), entities);
        bot.loadAndSpawnEnderPearls(input);
        bot.loadAndSpawnParentVehicle(input);
    }

    private static void remapPearls(CompoundTag data, UUID from, UUID to) {
        for (var entry : data.getListOrEmpty("ender_pearls")) {
            if (entry instanceof CompoundTag pearl && from.equals(pearl.read("Owner", UUIDUtil.CODEC).orElse(null))) {
                pearl.store("Owner", UUIDUtil.CODEC, to);
            }
        }
    }

    public boolean checkpoint(ServerBot bot, boolean deathDrops) {
        if (actor != bot || SESSIONS.get(owner.id()) != this) return false;
        CompoundTag pending = null;
        try {
            var reporter = new ProblemReporter.Collector();
            var out = TagValueOutput.createWithContext(reporter, bot.registryAccess());
            bot.saveWithoutId(out);
            var state = out.buildResult();
            if (!reporter.isEmpty()) throw new IOException("Invalid shadow snapshot: " + reporter.getReport());
            var next = baseline.copy();
            for (var key : FIELDS) {
                if (state.contains(key)) next.put(key, state.get(key).copy());
                else next.remove(key);
            }
            remapPearls(next, profile.id(), owner.id());
            // The inventory still belongs to the actor until the removal actually commits.
            pending = deathDrops ? next.copy() : next;
            if (deathDrops) {
                next.remove("Inventory");
                next.remove("equipment");
                next.putInt("XpTotal", 0);
                next.putInt("XpLevel", 0);
                next.putFloat("XpP", 0);
            }
            synchronized (bot.level().getServer().getPlayerList().playerIo) {
                if (!unchanged()) throw new IOException("The owner file changed while shadowed");
                if (!next.equals(baseline)) CarpetFakeOfflineInventory.replace(file, baseline, next);
                baseline = next;
            }
            return true;
        } catch (Exception failure) {
            freeze(bot, pending, failure);
            return false;
        }
    }

    private static CompoundTag gameplay(CompoundTag data) {
        var state = new CompoundTag();
        for (String key : FIELDS) if (data.contains(key)) state.put(key, data.get(key).copy());
        return state;
    }

    private void freeze(ServerBot bot, CompoundTag pending, Exception failure) {
        boolean first = !frozen;
        frozen = true;
        long now = MinecraftServer.currentTick;
        retryAt = now + 200L;
        if (first) {
            bot.stopCarpetActions();
            bot.stopUsingItem();
            bot.setJumping(false);
        }
        if (pending != null) {
            try {
                var record = NbtUtils.addCurrentDataVersion(new CompoundTag());
                record.store("Owner", UUIDUtil.CODEC, owner.id());
                record.store("Shadow", UUIDUtil.CODEC, profile.id());
                record.putString("Name", owner.name());
                record.putLong("Recorded", System.currentTimeMillis());
                // Recovery is a field comparison, not a replacement player file. Never copy account credentials or plugin data.
                record.put("Baseline", gameplay(baseline));
                record.put("Latest", gameplay(pending));
                Files.createDirectories(recovery.getParent());
                var temporary = Files.createTempFile(recovery.getParent(), "shadow-", ".tmp");
                try {
                    NbtIo.writeCompressed(record, temporary);
                    Files.move(temporary, recovery, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    recovered = true;
                } finally {
                    Files.deleteIfExists(temporary);
                }
            } catch (Exception backupFailure) {
                failure.addSuppressed(backupFailure);
            }
        }
        if (first || now >= warnAt || !bot.level().getServer().isRunning()) {
            warnAt = now + 1200L;
            LOGGER.error("Suspended Carpet shadow for {}. Check the owner file and retry login. Recovery comparison: {}",
                owner.id(), recovered ? recovery : "unavailable", failure);
        }
    }

    public void retire(ServerBot bot) {
        if (actor != bot || !SESSIONS.remove(owner.id(), this) || !recovered) return;
        try {
            Files.deleteIfExists(recovery);
        } catch (IOException failure) {
            LOGGER.warn("Shadow restored. The obsolete recovery file {} can be removed", recovery, failure);
        }
    }
}
