// SPDX-License-Identifier: LGPL-3.0-or-later
// Adapted from Lophine be99dfe for Leaves' main-thread tick loop.
package org.leavesmc.leaves.protocol;

import io.papermc.paper.adventure.PaperAdventure;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundTabListPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerTickRateManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.DyeColor;
import org.leavesmc.leaves.carpet.CarpetExplosionLogger;
import org.leavesmc.leaves.carpet.CarpetLoggerStorage;
import org.leavesmc.leaves.carpet.CarpetMobcaps;
import org.leavesmc.leaves.carpet.CarpetPacketCounter;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisLifetimeTracker;
import org.leavesmc.leaves.carpet.tis.TisMicroTiming;
import org.leavesmc.leaves.carpet.tis.TisMicroTimingMarkers;
import org.leavesmc.leaves.carpet.tis.TisMovementLogger;
import org.leavesmc.leaves.carpet.tis.TisProjectileVisualizer;
import org.leavesmc.leaves.carpet.tis.TisRaidCommand;
import org.leavesmc.leaves.carpet.tis.TisSamplingLoggers;
import org.leavesmc.leaves.carpet.tis.TisTranslations;
import org.leavesmc.leaves.carpet.tis.TisXpCounter;
import org.leavesmc.leaves.protocol.core.LeavesProtocol;
import org.leavesmc.leaves.protocol.core.ProtocolHandler;
import org.leavesmc.leaves.util.HopperCounter;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Chat and tab-list logging work for vanilla players as well. The existing
 * CarpetServerProtocol still owns the mod handshake and all custom payloads.
 */
@LeavesProtocol.Register(namespace = "carpet")
public final class CarpetLoggerProtocol implements LeavesProtocol {
    private static final Map<String, LoggerOptions> LOGGERS = new ConcurrentHashMap<>();
    private static final Map<UUID, Map<String, String>> SUBSCRIPTIONS = new HashMap<>();
    private static final Map<String, ServerPlayer> ONLINE = new HashMap<>();
    private static final Set<UUID> HAS_HUD = new HashSet<>();
    private static final Map<UUID, Component> HEADERS = new HashMap<>();
    private static final Map<UUID, Component> FOOTERS = new HashMap<>();
    // Atomic, immutable views for hot entity hooks and allocation on chunk workers.
    private static volatile Map<String, Set<String>> active = Map.of();
    private static Map<String, String> defaults = Map.of();

    static {
        // No references to registries, server singletons or helper initializers.
        // Entity construction and network bootstrap may load this class first.
        registerLogger("tps", "", List.of(), false);
        registerLogger("packets", "", List.of(), false);
        registerLogger("tnt", "brief", List.of("brief", "full"), true);
        registerLogger("projectiles", "brief", List.of("brief", "full", "visualize"), false);
        registerLogger("fallingBlocks", "brief", List.of("brief", "full"), false);
        registerLogger("explosions", "brief", List.of("brief", "full"), true);
        registerLogger("pathfinding", "20", List.of("2", "5", "10"), false);
        registerLogger("raid", "", List.of(), false);
        registerLogger("entityIdCounter", "hud", List.of("hud", "increment", "all"), false);
        registerLogger("lightQueue", "dynamic", List.of("dynamic", "overworld", "the_nether", "the_end"), false);
        registerLogger("movement", "", List.of("non_zero:@a[distance=..10]", "@s", "non_zero:@e[type=creeper,distance=..5]", "Steve"), false);
        registerLogger("lifetime", "", List.of(), false);
        registerLogger("item", "die", List.of("create", "die", "despawn", "all"), false);
        registerLogger("xporb", "die", List.of("create", "die", "despawn", "all"), false);
        registerLogger("phantom", "spawning", List.of("spawning"), false);
        registerLogger("microTiming", "merged", List.of("merged", "all", "unique"), true);
        registerLogger("mobcaps", "dynamic", List.of("dynamic", "overworld", "nether", "end"), false);
        var colors = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");
        registerLogger("counter", "white", colors, false);
        registerLogger("xcounter", "white", colors, false);
    }

    @Override
    public boolean isActive() {
        return true;
    }

    public record LoggerOptions(String defaultOption, List<String> options, boolean strict) {
        public LoggerOptions {
            options = List.copyOf(options);
        }
    }

    public static void registerLogger(String name, String defaultOption, List<String> options, boolean strict) {
        LOGGERS.put(name, new LoggerOptions(defaultOption, options, strict));
    }

    public static Set<String> loggerNames() {
        return Collections.unmodifiableSet(LOGGERS.keySet());
    }

    public static LoggerOptions loggerOptions(String name) {
        if ("lifetime".equals(name)) return new LoggerOptions("", TisLifetimeTracker.loggerOptions(), false);
        LoggerOptions options = LOGGERS.get(name);
        if (options == null) throw new IllegalArgumentException("Unknown logger: " + name);
        return options;
    }

    public static Map<String, String> subscriptions(String name) {
        ServerPlayer player = ONLINE.get(name);
        return player == null ? Map.of() : subscriptions(player);
    }

    private static Map<String, String> subscriptions(ServerPlayer player) {
        return SUBSCRIPTIONS.getOrDefault(player.getUUID(), Map.of());
    }

    public static boolean hasSubscribers(String name) {
        return active.containsKey(name);
    }

    public static boolean hasSubscribers(String name, Predicate<String> accepts) {
        var options = active.get(name);
        if (options != null) for (String option : options) if (accepts.test(option)) return true;
        return false;
    }

    private static void refreshActive() {
        Map<String, Set<String>> options = new HashMap<>();
        for (var player : ONLINE.values()) {
            subscriptions(player).forEach((key, value) -> options.computeIfAbsent(key, ignored -> new HashSet<>()).add(value));
        }
        active = Map.copyOf(options);
    }

    /** Render once per distinct option on the originating thread. */
    public static void log(String name, Function<String, List<Component>> render) {
        Set<String> options = active.get(name);
        if (options == null) return;
        Map<String, List<Component>> output = new HashMap<>();
        for (String option : options) {
            var lines = render.apply(option);
            if (lines != null && !lines.isEmpty()) output.put(option, List.copyOf(lines));
        }
        if (output.isEmpty()) return;
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null || server.isStopped()) return;
        if (server.isSameThread()) deliver(name, output);
        else server.execute(() -> deliver(name, output));
    }

    private static void deliver(String name, Map<String, List<Component>> output) {
        for (var player : List.copyOf(ONLINE.values())) {
            String option = subscriptions(player).get(name);
            if (option == null || player.hasDisconnected()) continue;
            for (Component line : output.getOrDefault(option, List.of())) {
                player.sendSystemMessage(TisTranslations.translate(line, player));
            }
        }
    }

    public static void subscribe(String player, String name, String option) {
        change(player, name, option, false, false);
    }

    public static boolean toggle(String player, String name) {
        return change(player, name, null, true, false);
    }

    public static void unsubscribe(String player, String name) {
        change(player, name, null, false, true);
    }

    private static boolean change(String playerName, String name, String option, boolean toggle, boolean remove) {
        ServerPlayer player = ONLINE.get(playerName);
        if (player == null || player.hasDisconnected()) throw new IllegalArgumentException("No player specified");
        var before = subscriptions(player);
        Map<String, String> next = new LinkedHashMap<>(before);
        boolean add = false;
        if (name == null && remove) {
            next.clear();
        } else {
            LoggerOptions spec = loggerOptions(name);
            if (remove || toggle && before.containsKey(name)) {
                next.remove(name);
            } else {
                String selected = option == null ? spec.defaultOption() : option;
                if (!valid(spec, name, selected)) throw new IllegalArgumentException("Invalid option: " + selected);
                next.put(name, selected);
                add = true;
            }
        }
        var after = Map.copyOf(next);
        SUBSCRIPTIONS.put(player.getUUID(), after);
        CarpetLoggerStorage.record(player.getUUID(), after);
        refreshActive();
        if (!Objects.equals(before.get("microTiming"), after.get("microTiming"))) {
            if (after.containsKey("microTiming")) TisMicroTimingMarkers.subscribed(player);
            else TisMicroTimingMarkers.unsubscribed(player);
        }
        if (!Objects.equals(before.get("movement"), after.get("movement"))) TisMovementLogger.capture(player);
        if (before.containsKey(CarpetOrgHiddenPathProtocol.LOGGER) && !after.containsKey(CarpetOrgHiddenPathProtocol.LOGGER)) {
            CarpetOrgHiddenPathProtocol.unsubscribed(player);
        }
        if (!hasSubscribers("projectiles", "visualize"::equals)) TisProjectileVisualizer.clear();
        if (HAS_HUD.contains(player.getUUID())) sendScarpetHud(player);
        return add;
    }

    private static boolean valid(LoggerOptions spec, String name, String option) {
        return option.length() <= 1024 && (!spec.strict() || spec.options().contains(option))
            && (!"lifetime".equals(name) || option.isEmpty() || TisLifetimeTracker.isValidLoggerOption(option));
    }

    public static void refreshConfiguredDefaults(boolean initial) {
        // Read the optional ORG feature switch at server startup, outside logger class initialization.
        if (initial) CarpetOrgHiddenPathProtocol.registerLogger();
        defaults = parseConfiguredDefaults(GeneralCompatConfig.defaultLoggers);
        if (!initial) return;
        SUBSCRIPTIONS.clear();
        ONLINE.clear();
        active = Map.of();
        HAS_HUD.clear();
        HEADERS.clear();
        FOOTERS.clear();
        CarpetLoggerStorage.load();
    }

    public static String serializeConfiguredDefaults(List<String> entries) {
        if (entries == null) return "none";
        String value = String.join(",", entries.stream().filter(Objects::nonNull).map(String::trim).filter(v -> !v.isEmpty()).toList());
        return value.isEmpty() ? "none" : value;
    }

    static Map<String, String> parseConfiguredDefaults(List<String> entries) {
        if (entries == null || entries.isEmpty()) return Map.of();
        var result = new LinkedHashMap<String, String>();
        for (String entry : entries) {
            if (entry == null) continue;
            for (String token : entry.split(",")) {
                String[] parts = token.trim().split("\\s+", 2);
                for (var def : LOGGERS.entrySet()) {
                    if (!def.getKey().equalsIgnoreCase(parts[0])) continue;
                    var option = parts.length == 1 ? def.getValue().defaultOption() : parts[1].trim();
                    if (!def.getValue().strict() || def.getValue().options().contains(option)) result.put(def.getKey(), option);
                    break;
                }
            }
        }
        return Map.copyOf(result);
    }

    @ProtocolHandler.PlayerJoin
    public static void onPlayerJoin(ServerPlayer player) {
        String name = player.getScoreboardName();
        UUID id = player.getUUID();
        ONLINE.put(name, player);
        var saved = CarpetLoggerStorage.joined(id);
        var configured = GeneralCompatConfig.persistentLoggerSubscription && saved != null ? saved : defaults;
        if (!SUBSCRIPTIONS.containsKey(id)) {
            Map<String, String> accepted = new LinkedHashMap<>();
            configured.forEach((logger, value) -> {
                LoggerOptions def = LOGGERS.get(logger);
                if (def == null) return;
                if ("movement".equals(logger) && !TisMovementLogger.canSubscribe(player.createCommandSourceStack())) return;
                String option = value.isEmpty() ? def.defaultOption() : value;
                if (valid(def, logger, option)) accepted.put(logger, option);
            });
            var initial = Map.copyOf(accepted);
            SUBSCRIPTIONS.put(id, initial);
            if (configured == defaults && !defaults.isEmpty()) CarpetLoggerStorage.record(id, initial);
        }
        refreshActive();
        if (subscriptions(player).containsKey("movement")) TisMovementLogger.capture(player);
        if (subscriptions(player).containsKey("microTiming")) TisMicroTimingMarkers.subscribed(player);
    }

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLeave(ServerPlayer player) {
        if (!ONLINE.remove(player.getScoreboardName(), player)) return;
        refreshActive();
        UUID id = player.getUUID();
        HAS_HUD.remove(id);
        HEADERS.remove(id);
        FOOTERS.remove(id);
        TisMicroTimingMarkers.playerLeft(id);
        TisMovementLogger.remove(player);
        if (!hasSubscribers("projectiles", "visualize"::equals)) TisProjectileVisualizer.clear();
    }

    @ProtocolHandler.Ticker(tickerId = "log")
    public static void tick() {
        onGlobalTick(MinecraftServer.getServer().getTickCount());
    }

    public static void onGlobalTick(long tick) {
        MinecraftServer server = MinecraftServer.getServer();
        TisSamplingLoggers.globalTick(server);
        TisMovementLogger.globalTick(server);
        TisMicroTimingMarkers.globalTick(server);
        if (tick % Math.clamp(GeneralCompatConfig.HUDLoggerUpdateInterval, 1, 1000) == 0) onHudTick();
    }

    public static void shutdown() {
        CarpetLoggerStorage.flushAtShutdown();
        ONLINE.clear();
        active = Map.of();
        SUBSCRIPTIONS.clear();
        HEADERS.clear();
        FOOTERS.clear();
        HAS_HUD.clear();
        TisSamplingLoggers.reset();
        TisMovementLogger.reset();
        TisLifetimeTracker.reset();
        TisRaidCommand.stopAtShutdown();
        TisMicroTiming.reset();
        TisProjectileVisualizer.reset();
        CarpetExplosionLogger.reset();
    }

    public static void onHudTick() {
        var counts = CarpetPacketCounter.snapshot();
        if (active.isEmpty() && HEADERS.isEmpty() && FOOTERS.isEmpty() && HAS_HUD.isEmpty()) return;
        for (var player : List.copyOf(ONLINE.values())) {
            if (!player.hasDisconnected()) sendHud(player, subscriptions(player), counts);
        }
    }

    /** A null header or footer restores the corresponding plugin tab-list component. */
    public static void setScarpetHud(ServerPlayer player, Component header, Component footer) {
        UUID id = player.getUUID();
        if (header == null) HEADERS.remove(id);
        else HEADERS.put(id, header.copy());
        if (footer == null) FOOTERS.remove(id);
        else FOOTERS.put(id, footer.copy());
        sendScarpetHud(player);
    }

    public static void sendScarpetHud(ServerPlayer player) {
        sendHud(player, subscriptions(player), CarpetPacketCounter.displayed());
    }

    private static void sendHud(ServerPlayer player, Map<String, String> subscriptions, CarpetPacketCounter.Counts packetCounts) {
        MinecraftServer server = player.level().getServer();
        var lines = new ArrayList<Component>();
        for (var subscription : subscriptions.entrySet()) {
            String option = subscription.getValue();
            switch (subscription.getKey()) {
                case "tps" -> lines.add(buildTpsLine(server));
                case "packets" -> lines.add(Component.literal("I/" + packetCounts.received() + " O/" + packetCounts.sent()));
                case "mobcaps" -> lines.add(buildMobcapsLine(player, option));
                case "counter" -> lines.addAll(buildCounterLines(server, option));
                case "entityIdCounter" -> lines.addAll(TisSamplingLoggers.entityHud(option));
                case "lightQueue" -> lines.addAll(TisSamplingLoggers.lightHud(option, player));
                case "xcounter" -> lines.addAll(TisXpCounter.hud(option, server));
                case "lifetime" -> lines.addAll(TisLifetimeTracker.hud(option, player));
            }
        }

        UUID id = player.getUUID();
        boolean overlay = !lines.isEmpty() || HEADERS.containsKey(id) || FOOTERS.containsKey(id);
        if (overlay) HAS_HUD.add(id);
        else if (!HAS_HUD.remove(id)) return;

        var bukkit = player.getBukkitEntity();
        var header = HEADERS.getOrDefault(id, PaperAdventure.asVanillaNullToEmpty(bukkit.playerListHeader()));
        var base = FOOTERS.getOrDefault(id, PaperAdventure.asVanillaNullToEmpty(bukkit.playerListFooter()));
        MutableComponent footer = Component.empty();
        for (Component line : lines) {
            if (!footer.getSiblings().isEmpty()) footer.append("\n");
            footer.append(line);
        }
        if (!lines.isEmpty() && (!base.getSiblings().isEmpty() || !base.getString().isEmpty())) footer.append("\n");
        footer.append(base);
        player.connection.send(new ClientboundTabListPacket(TisTranslations.translate(header, player), TisTranslations.translate(footer, player)));
    }

    private static Component buildTpsLine(MinecraftServer server) {
        ServerTickRateManager tickManager = server.tickRateManager();
        var average = server.tickTimes5s.getTPSAverage(null, tickManager.nanosecondsPerTick());
        double tps = average == null ? tickManager.tickrate() : average;
        var report = server.getMSPTData5s();
        double mspt = report == null ? 0 : report.avg();
        ChatFormatting color = heatmapColor(mspt, tickManager.millisecondsPerTick());
        return Component.empty()
                .append(Component.literal("TPS: ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(String.format(Locale.US, "%.1f", tps)).withStyle(color))
                .append(Component.literal("  MSPT: ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(String.format(Locale.US, "%.1f", mspt)).withStyle(color));
    }

    private static Component buildMobcapsLine(ServerPlayer player, String option) {
        var dimension = switch (option) {
            case "overworld" -> net.minecraft.world.level.Level.OVERWORLD;
            case "nether", "the_nether" -> net.minecraft.world.level.Level.NETHER;
            case "end", "the_end" -> net.minecraft.world.level.Level.END;
            default -> player.level().dimension();
        };
        var world = player.level().getServer().getLevel(dimension);
        var snapshot = world == null ? null : CarpetMobcaps.globalOrElseLocal(world);
        if (snapshot == null)
            return Component.literal("Mobcaps: unavailable").withStyle(ChatFormatting.DARK_GRAY);
        var counts = snapshot.counts();
        MutableComponent line = Component.literal("Mobcaps").withStyle(ChatFormatting.GRAY);
        for (MobCategory category : MobCategory.values()) {
            if (category == MobCategory.MISC) {
                continue;
            }
            int current = counts.getOrDefault(category, 0);
            int limit = snapshot.limits().getOrDefault(category, 0);
            line.append(Component.literal("  " + shortName(category) + " ").withStyle(ChatFormatting.DARK_GRAY));
            line.append(Component.literal(current + "/" + limit).withStyle(categoryColor(current, limit)));
        }
        return line;
    }

    private static List<Component> buildCounterLines(MinecraftServer server, String option) {
        List<Component> lines = new ArrayList<>();
        String colors = option == null || option.isBlank() ? "white" : option;
        for (String rawColor : colors.split(",")) {
            String colorName = rawColor.trim();
            if (colorName.isEmpty()) {
                continue;
            }
            DyeColor color = DyeColor.byName(colorName, null);
            if (color == null) {
                continue;
            }
            HopperCounter counter = HopperCounter.getCounter(color);
            if (counter == null) {
                continue;
            }
            for (var component : counter.format(server, false)) {
                lines.add(PaperAdventure.asVanilla(component));
            }
        }
        return lines;
    }

    private static ChatFormatting heatmapColor(double actual, double reference) {
        if (actual > reference) {
            return ChatFormatting.LIGHT_PURPLE;
        }
        if (actual > 0.8D * reference) {
            return ChatFormatting.RED;
        }
        if (actual > 0.5D * reference) {
            return ChatFormatting.YELLOW;
        }
        if (actual >= 0.0D) {
            return ChatFormatting.DARK_GREEN;
        }
        return ChatFormatting.GRAY;
    }

    private static ChatFormatting categoryColor(int current, int limit) {
        if (limit <= 0) {
            return ChatFormatting.DARK_GRAY;
        }
        double ratio = current / (double) limit;
        if (ratio >= 1.0D) {
            return ChatFormatting.RED;
        }
        if (ratio >= 0.8D) {
            return ChatFormatting.YELLOW;
        }
        return ChatFormatting.GREEN;
    }

    private static String shortName(MobCategory category) {
        return switch (category) {
            case MONSTER -> "M";
            case CREATURE -> "C";
            case AMBIENT -> "A";
            case AXOLOTLS -> "Ax";
            case UNDERGROUND_WATER_CREATURE -> "UWC";
            case WATER_CREATURE -> "WC";
            case WATER_AMBIENT -> "WA";
            case MISC -> "X";
        };
    }
}
