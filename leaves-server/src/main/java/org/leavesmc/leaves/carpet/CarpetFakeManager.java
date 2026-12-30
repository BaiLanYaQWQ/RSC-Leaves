package org.leavesmc.leaves.carpet;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.util.Mth;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Location;
import org.jetbrains.annotations.Nullable;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.CarpetBotIdentity;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.actions.ServerAttackAction;
import org.leavesmc.leaves.bot.agent.actions.ServerDropAction;
import org.leavesmc.leaves.bot.agent.actions.ServerUseItemAutoAction;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.bot.BotCreateEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

/** World-scoped Org profiles. Delayed work never retains an entity or a command sender. */
public final class CarpetFakeManager {
    private static final Logger LOGGER = LogUtils.getLogger();
    private final MinecraftServer server;
    final CarpetFakeProfiles profiles;
    private final Map<String, Job> jobs = new LinkedHashMap<>();
    private final Map<Integer, Float> safe = new HashMap<>();
    private final Map<String, Float> permanentSafe = new HashMap<>();
    private boolean started;
    private long clock;

    private record ReturnState(UUID identity, JsonObject profile) {}

    private record Job(String kind, String name, long due, int interval, UUID requester, int entity, ReturnState returning) {
        String key() { return kind + ":" + name.toLowerCase(Locale.ROOT); }
    }

    public CarpetFakeManager(MinecraftServer server) {
        this.server = server;
        this.profiles = new CarpetFakeProfiles(server);
    }

    private static boolean admin(CommandSourceStack source) {
        return Commands.LEVEL_GAMEMASTERS.check(source.permissions());
    }

    private static UUID requester(CommandSourceStack source) {
        return source.getPlayer() == null ? null : source.getPlayer().getUUID();
    }

    static boolean permitted(CommandSourceStack source) {
        return !(source.getPlayer() instanceof ServerBot) && CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandPlayerManager);
    }

    void start() {
        if (started) return;
        started = true;
        try {
            profiles.reload();
            Path file = profiles.directory.getParent().resolve("safeafk.properties");
            if (Files.isRegularFile(file)) {
                var properties = new Properties();
                try (var reader = Files.newBufferedReader(file)) { properties.load(reader); }
                properties.forEach((key, value) -> {
                    float threshold = Float.parseFloat(value.toString());
                    if (threshold > 0 && Float.isFinite(threshold)) permanentSafe.put(key.toString().toLowerCase(Locale.ROOT), threshold);
                });
            }
            var source = server.createCommandSourceStack();
            if (!permitted(source)) return;
            for (var name : profiles.names(source)) {
                var profile = profiles.load(source, name);
                if (profile.has("autologin") && profile.get("autologin").getAsBoolean()) spawn(source, name, profile, true);
            }
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Could not initialize Carpet player profiles", failure);
        }
    }

    public void tick() {
        if (!started) {
            if (!server.isReady()) return;
            start();
        }
        ++clock;
        if (jobs.isEmpty()) return;
        for (var job : List.copyOf(jobs.values())) {
            if (job.due > clock || jobs.get(job.key()) != job) continue;
            jobs.remove(job.key());
            try {
                var source = resolve(job);
                if (source != null) run(job, source);
            } catch (Exception failure) {
                LOGGER.warn("Could not run Carpet player job {}", job.key(), failure);
            } finally {
                finishReturn(job);
            }
        }
    }

    private CommandSourceStack resolve(Job job) {
        var source = server.createCommandSourceStack();
        if (job.requester != null) {
            var player = server.getPlayerList().getPlayer(job.requester);
            if (player == null || player instanceof ServerBot || player.isRemoved() || player.hasDisconnected()) return null;
            source = player.createCommandSourceStack();
        }
        if (!permitted(source)) return null;
        if (job.kind.equals("relogin") && (!admin(source) || !CarpetOrgPermissions.allowed(source, "playerManager.schedule.relogin"))) return null;
        return source;
    }

    private void finishReturn(@Nullable Job job) {
        if (job != null && job.returning != null) {
            server.getBotList().finishCarpetRelogin(job.name, job.returning.identity);
        }
    }

    private boolean restore(Job job, CommandSourceStack source) {
        // The gap is a transfer of one captured identity. A later same-name login takes priority.
        if (server.getPlayerList().getPlayerByName(job.name) != null || !job.returning.identity.equals(CarpetBotIdentity.id(job.name)))
            return false;
        return spawn(source, job.name, job.returning.profile, true, job.returning.identity);
    }

    private void run(Job job, CommandSourceStack source) throws IOException {
        if (job.kind.equals("login")) {
            spawn(source, job.name, profiles.load(source, job.name), false);
            return;
        }
        var actor = server.getBotList().getBotByName(job.name);
        if (job.returning != null) {
            if (restore(job, source) && GeneralCompatConfig.fakePlayerSpawnMemoryLeakFix && !jobs.containsKey(job.key())) {
                schedule(source, job.name, job.kind, job.interval, job.interval);
            }
            return;
        }
        if (!CarpetPlayerCommand.canManage(source, actor) || actor.getId() != job.entity) return;
        switch (job.kind) {
            case "logout", "trial", "startup:kill" -> kill(source, actor);
            case "startup:attack" -> actor.scheduleCarpetAction(new ServerAttackAction(), source.getBukkitSender());
            case "startup:use" -> actor.scheduleCarpetAction(new ServerUseItemAutoAction(), source.getBukkitSender());
            case "relogin" -> {
                String name = actor.getScoreboardName();
                if (!GeneralCompatConfig.fakePlayerSpawnMemoryLeakFix || !actor.getUUID().equals(CarpetBotIdentity.id(name))) return;
                var snapshot = new ReturnState(actor.getUUID(), CarpetFakeProfiles.capture(actor));
                var next = new Job(job.kind, name, clock + 1, job.interval, job.requester, -1, snapshot);
                try {
                    if (server.getBotList().removeForCarpetRelogin(actor, source.getBukkitSender())) put(next);
                } finally {
                    // An interrupted removal must not leave an unowned TAB entry.
                    if (jobs.get(next.key()) != next) finishReturn(next);
                }
            }
            default -> {
                if (job.kind.startsWith("startup:command:") && allowStartupCommands(source)) {
                    // Execute as the fake player with the lowest vanilla level, never as the manager or server.
                    server.getCommands().performPrefixedCommand(actor.createCommandSourceStack().withPermission(PermissionSet.NO_PERMISSIONS),
                        job.kind.substring("startup:command:".length()));
                }
            }
        }
    }

    static boolean allowStartupCommands(CommandSourceStack source) {
        if (!Commands.LEVEL_OWNERS.check(source.permissions())) return false;
        Path file = Path.of("config/carpetorgaddition/carpet-org-addition.json");
        try {
            if (!Files.isRegularFile(file)) return false;
            var config = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            return config.has("allow_mp_player_startup_cmd") && config.get("allow_mp_player_startup_cmd").getAsBoolean();
        } catch (IOException | RuntimeException failure) {
            return false;
        }
    }

    void save(CommandSourceStack source, String name, String comment, boolean replace) throws IOException {
        var actor = actor(source, name);
        if (!replace && GeneralCompatConfig.playerManagerForceComment && comment.isBlank()) throw new IllegalArgumentException("A comment is required");
        JsonObject value = CarpetFakeProfiles.capture(actor);
        if (replace) {
            var previous = profiles.load(source, name);
            for (String property : List.of("annotation", "autologin", "group", "startup_action")) {
                if (previous.has(property)) value.add(property, previous.get(property));
            }
        } else {
            value.addProperty("annotation", comment);
        }
        profiles.save(actor.getScoreboardName(), value, replace);
    }

    ServerBot actor(CommandSourceStack source, String name) {
        var actor = server.getBotList().getBotByName(name);
        if (!CarpetPlayerCommand.canManage(source, actor)) throw new IllegalArgumentException("An accessible Carpet player is required");
        return actor;
    }

    boolean kill(CommandSourceStack source, ServerBot actor) {
        return CarpetPlayerCommand.canManage(source, actor) && server.getBotList().removeBot(actor,
            BotRemoveEvent.RemoveReason.COMMAND, source.getBukkitSender(), true, false);
    }

    boolean spawn(CommandSourceStack source, String name, JsonObject profile, boolean silent) {
        return spawn(source, name, profile, silent, null);
    }

    private boolean spawn(CommandSourceStack source, String name, JsonObject profile, boolean silent, @Nullable UUID returning) {
        CarpetFakeProfiles.validate(profile);
        if (!CarpetFakeProfiles.valid(name) || !server.getBotList().canCreateCarpetBot(name)
                || !CarpetBotIdentity.allowed(source, name)) return false;
        if (!GeneralCompatConfig.fakePlayerUseOfflinePlayerUUID && !GeneralCompatConfig.allowSpawningOfflinePlayers
                && io.papermc.paper.configuration.GlobalConfiguration.get().proxies.isProxyOnlineMode()
                && server.services().nameToIdCache().getIfCached(name) == null) return false;
        Vec3 position = CarpetFakeProfiles.position(profile);
        var world = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(profile.get("dimension").getAsString())));
        var block = BlockPos.containing(position);
        if (world == null || !world.isInWorldBounds(block) || !world.getWorldBorder().isWithinBounds(block)) return false;
        var mode = GameType.byName(profile.get("gamemode").getAsString());
        var sender = source.getPlayer();
        if (!admin(source) && (sender == null || sender.getBukkitEntity() != source.getBukkitSender()
                || mode != GameType.SURVIVAL || !CarpetPlayerCommand.remote(source)
                && (sender.level() != world || !sender.position().equals(position)))) return false;
        var actions = CarpetFakeProfiles.actions(profile, source);
        Location location = new Location(world.getWorld(), position.x, position.y, position.z,
            Mth.wrapDegrees(CarpetFakeProfiles.yaw(profile)), Mth.clamp(CarpetFakeProfiles.pitch(profile), -90, 90));
        var state = BotCreateState.builder(name, location).name(name).creator(source.getBukkitSender())
            .createReason(BotCreateEvent.CreateReason.COMMAND).build();
        var actor = server.getBotList().createCarpetBot(state, mode, profile.has("flying") && profile.get("flying").getAsBoolean(), returning);
        if (actor == null || actor.isRemoved()) return false;
        if (admin(source) && profile.has("_leaves_owner")) actor.createPlayer = UUID.fromString(profile.get("_leaves_owner").getAsString());
        else if (returning != null) actor.createPlayer = null;
        if (profile.has("_leaves_slot")) actor.selectCarpetSlot(profile.get("_leaves_slot").getAsInt());
        actor.setShiftKeyDown(profile.has("sneaking") && profile.get("sneaking").getAsBoolean());
        actor.setSprinting(profile.has("_leaves_sprinting") && profile.get("_leaves_sprinting").getAsBoolean());
        for (var action : actions) actor.scheduleCarpetAction(action, source.getBukkitSender());
        if (profile.has("script_action") && CarpetFakeActionCommands.permitted(source)) {
            actor.carpetActions.load(profile.getAsJsonObject("script_action").toString());
        }
        if (profile.has("startup_action")) {
            for (var item : profile.getAsJsonArray("startup_action")) {
                var function = item.getAsJsonObject().getAsJsonObject("function");
                String kind = function.get("type").getAsString();
                String value = function.get("value").getAsString();
                long delay = Math.max(1, item.getAsJsonObject().get("delay").getAsInt());
                if ("simple".equals(kind) && List.of("use", "attack", "kill").contains(value)) {
                    put(new Job("startup:" + value, name, clock + delay, 0, requester(source), actor.getId(), null));
                } else if ("command".equals(kind) && allowStartupCommands(source)) {
                    put(new Job("startup:command:" + value, name, clock + delay, 0, requester(source), actor.getId(), null));
                }
            }
        }
        if (!silent) CarpetBotIdentity.announce(source, actor);
        return returning == null || server.getBotList().getBotByName(name) == actor;
    }

    private void put(Job job) {
        var previous = jobs.put(job.key(), job);
        if (previous != null && previous.returning != job.returning) finishReturn(previous);
    }

    private Job relogin(String name) {
        return jobs.get("relogin:" + name.toLowerCase(Locale.ROOT));
    }

    void schedule(CommandSourceStack source, String name, String kind, long delay, int interval) {
        if (!admin(source)) throw new IllegalArgumentException("Scheduling requires an operator");
        if (kind.equals("relogin")) {
            if (!GeneralCompatConfig.fakePlayerSpawnMemoryLeakFix)
                throw new IllegalArgumentException("Enable fakePlayerSpawnMemoryLeakFix before scheduling relogin");
            var pending = relogin(name);
            if (pending != null && pending.returning != null && server.getPlayerList().getPlayerByName(name) == null) {
                // Adjust the next interval without postponing the pending one-tick return.
                put(new Job(kind, pending.name, pending.due, interval, pending.requester, -1, pending.returning));
                return;
            }
        }
        int entity = -1;
        if (kind.equals("login")) profiles.load(source, name);
        else entity = actor(source, name).getId();
        put(new Job(kind, name, clock + delay, interval, requester(source), entity, null));
    }

    void forget(String name) {
        var pending = relogin(name);
        jobs.values().removeIf(job -> job.name.equalsIgnoreCase(name));
        finishReturn(pending);
    }

    int cancel(CommandSourceStack source, String name, String kind) {
        if (!admin(source) || !permitted(source)) return 0;
        var pending = relogin(name);
        int before = jobs.size();
        jobs.values().removeIf(job -> job.name.equalsIgnoreCase(name) && (kind == null || job.kind.equals(kind)));
        int cancelled = before - jobs.size();
        if (pending != null && pending.returning != null && !jobs.containsKey(pending.key())) {
            // A stop during the offline tick owes one last login. Never promote a disconnected
            // requester to console or use a cancelling operator as the bot's new owner.
            try {
                if (server.getPlayerList().getPlayerByName(pending.name) == null) {
                    var original = resolve(pending);
                    if (original == null || !restore(pending, original))
                        throw new IllegalStateException("Cancelled relogin could not restore " + pending.name);
                }
            } finally {
                finishReturn(pending);
            }
        }
        return cancelled;
    }

    List<String> scheduled() {
        return jobs.values().stream().map(job -> job.name + " " + (job.kind.startsWith("startup:") ? "startup" : job.kind)
            + " (" + Math.max(0, job.due - clock) + "t)").toList();
    }

    int batch(CommandSourceStack source, String prefix, int first, int last, String operation, Vec3 position) {
        int start = Math.min(first, last), end = Math.max(first, last);
        if ((long) end - start >= 256) throw new IllegalArgumentException("A batch may contain at most 256 fake players");
        var sender = source.getPlayer();
        if (!admin(source) && (sender == null || sender.getBukkitEntity() != source.getBukkitSender()
                || !CarpetPlayerCommand.remote(source) && (sender.level() != source.getLevel() || !sender.position().equals(position)))) return 0;
        var template = CarpetFakeProfiles.blank(source.getLevel().dimension().identifier().toString(), position,
            source.getRotation().y, source.getRotation().x, sender != null && admin(source) ? sender.gameMode() : GameType.SURVIVAL,
            sender != null && admin(source) && sender.getAbilities().flying, requester(source));
        int count = 0;
        for (long i = start; i <= end; i++) {
            String name = (prefix.endsWith("_") ? prefix : prefix + "_") + i;
            String before = GeneralCompatConfig.fakePlayerNamePrefix, after = GeneralCompatConfig.fakePlayerNameSuffix;
            if (!"#none".equals(before) && !name.startsWith(before)) name = before + name;
            if (!"#none".equals(after) && !name.endsWith(after)) name += after;
            if (operation.equals("spawn") || operation.equals("trial")) {
                if (spawn(source, name, template, true)) {
                    count++;
                    if (operation.equals("trial")) put(new Job("trial", name, clock + 30, 0, requester(source), actor(source, name).getId(), null));
                }
            } else {
                ServerBot target = server.getBotList().getBotByName(name);
                if (!CarpetPlayerCommand.canManage(source, target)) continue;
                if (operation.equals("kill") ? kill(source, target)
                    : target.scheduleCarpetAction(new ServerDropAction(ServerDropAction.ALL, true), source.getBukkitSender())) count++;
            }
        }
        return count;
    }

    public float threshold(ServerBot bot) {
        return safe.getOrDefault(bot.getId(), permanentSafe.getOrDefault(bot.getScoreboardName().toLowerCase(Locale.ROOT), -1F));
    }

    void setThreshold(ServerBot bot, float value, boolean save) throws IOException {
        if (!Float.isFinite(value)) throw new IllegalArgumentException("Invalid health threshold");
        if (save) {
            var copy = new HashMap<>(permanentSafe);
            var name = bot.getScoreboardName().toLowerCase(Locale.ROOT);
            if (value > 0) copy.put(name, value);
            else copy.remove(name);
            var text = new StringBuilder();
            copy.forEach((key, threshold) -> text.append(key).append('=').append(threshold).append('\n'));
            CarpetFakeProfiles.atomic(profiles.directory.getParent().resolve("safeafk.properties"), text.toString());
            permanentSafe.clear();
            permanentSafe.putAll(copy);
        }
        safe.put(bot.getId(), value);
    }

    public void afterDamage(ServerBot actor) {
        float value = threshold(actor);
        if (value <= 0 || actor.getHealth() > value || actor.isDeadOrDying() || actor.isRemoved()) return;
        if (kill(server.createCommandSourceStack(), actor)) {
            server.getPlayerList().broadcastSystemMessage(Component.literal(actor.getScoreboardName() + " triggered SafeAFK"), false);
        }
    }

    public void retired(ServerBot actor) {
        safe.remove(actor.getId());
        // A replacement may be created and retired inside the gap. Its offline state
        // must not be combined with an earlier actor's captured profile.
        var pending = relogin(actor.getScoreboardName());
        if (pending != null && pending.returning != null) finishReturn(jobs.remove(pending.key()));
    }

    private Path graveyard() { return profiles.directory.resolve("graveyard"); }

    List<String> history() throws IOException {
        if (!Files.isDirectory(graveyard())) return List.of();
        try (var files = Files.list(graveyard())) {
            return files.map(path -> path.getFileName().toString())
                .filter(name -> name.matches("resident_[0-9_-]+\\.json")).map(name -> name.substring(9, name.length() - 5)).sorted().toList();
        }
    }

    int respawn(CommandSourceStack source, String date) throws IOException {
        List<String> times = history();
        if (times.isEmpty()) return 0;
        String selected = date == null ? times.getLast() : date;
        if (!times.contains(selected)) return 0;
        var actors = JsonParser.parseString(Files.readString(graveyard().resolve("resident_" + selected + ".json"))).getAsJsonObject().getAsJsonObject("players");
        int count = 0;
        for (var entry : actors.entrySet()) if (spawn(source, entry.getKey(), entry.getValue().getAsJsonObject(), true)) count++;
        return count;
    }

    public void beforeShutdown(List<ServerBot> bots) {
        jobs.values().forEach(this::finishReturn);
        jobs.clear();
        safe.clear();
        try {
            var actors = new JsonObject();
            for (var actor : bots) {
                if (actor.isCarpetBot() && actor.isResident()) actors.add(actor.getScoreboardName(), CarpetFakeProfiles.capture(actor));
            }
            if (actors.isEmpty()) return;
            JsonObject snapshot = new JsonObject();
            snapshot.addProperty("data_version", 3);
            snapshot.add("players", actors);
            String date = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").format(LocalDateTime.now());
            CarpetFakeProfiles.atomic(graveyard().resolve("resident_" + date + ".json"), snapshot + "\n");
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Could not save Carpet resident history", failure);
        }
    }
}
