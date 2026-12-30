// SPDX-License-Identifier: MIT
// Adapted from Carpet Org Addition c2142c213269f85fb1851263bf60f147849224a1.
package org.leavesmc.leaves.carpet;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Original world permission.json and orange permission operate on the real subcommand predicates.
 */
public final class CarpetOrgPermissions {
    private static final Map<String, String> DEFAULTS = Map.ofEntries(
            Map.entry("finder.block", "true"), Map.entry("finder.item", "true"), Map.entry("finder.item.from.offline_player", "true"), Map.entry("finder.trade", "true"), Map.entry("finder.worldEater", "true"),
            Map.entry("mail.intercept", "2"), Map.entry("navigate.death", "true"), Map.entry("playerAction.player.bedrock.ai", "true"), Map.entry("playerManager.autologin", "true"), Map.entry("playerManager.schedule.relogin", "true"));
    private static final Map<MinecraftServer, State> STATES = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static final class State {
        final Path file;
        final Object fileLock = new Object();
        final AtomicReference<Map<String, String>> levels;

        State(MinecraftServer server) {
            file = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("config/carpet-org-addition").resolve("permission.json");
            levels = new AtomicReference<>(read(file));
        }
    }

    private CarpetOrgPermissions() {
    }

    static String canonical(String value) {
        return switch (value) {
            case "true", "0" -> "true";
            case "false" -> "false";
            case "ops", "2" -> "2";
            case "1", "3", "4" -> value;
            default -> throw new IllegalArgumentException("Invalid Org permission level");
        };
    }

    static int ordinal(String level) {
        return switch (level) {
            case "true" -> 0;
            case "1" -> 1;
            case "2" -> 2;
            case "3" -> 3;
            case "4" -> 4;
            case "false" -> 5;
            default -> throw new IllegalArgumentException("Invalid Org permission level");
        };
    }

    static List<String> nodes() {
        return DEFAULTS.keySet().stream().filter(node -> CarpetOrgFinder.hidden() || !node.equals("finder.worldEater") && !node.equals("playerAction.player.bedrock.ai")).sorted().toList();
    }

    static Map<String, String> read(Path file) {
        var levels = new LinkedHashMap<String, String>(DEFAULTS);
        if (Files.isRegularFile(file))
            try (var reader = Files.newBufferedReader(file, java.nio.charset.StandardCharsets.UTF_8)) {
                JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                JsonObject permissions = root.getAsJsonObject("permission");
                if (permissions != null) for (var entry : permissions.entrySet()) {
                    if (!nodes().contains(entry.getKey())) continue;
                    try {
                        levels.put(entry.getKey(), canonical(entry.getValue().getAsString()));
                    } catch (RuntimeException failure) {
                        MinecraftServer.LOGGER.warn("Unable to parse Org permission node {}", entry.getKey());
                    }
                }
            } catch (IOException | RuntimeException failure) {
                MinecraftServer.LOGGER.warn("Cannot load Carpet Org world permissions", failure);
            }
        return Map.copyOf(levels);
    }

    /**
     * Source initialization is synchronous once, before a predicate can temporarily grant a denied node.
     */
    public static void initialize(MinecraftServer server) {
        STATES.computeIfAbsent(server, State::new);
    }

    public static void close(MinecraftServer server) {
        State state = STATES.get(server);
        if (state != null) STATES.remove(server, state);
    }

    public static boolean allowed(CommandSourceStack source, String node) {
        String level = DEFAULTS.get(node);
        if (level == null) throw new IllegalArgumentException("Unknown Org permission node");
        MinecraftServer server = source.getServer();
        if (server != null) {
            initialize(server);
            level = STATES.get(server).levels.get().get(node);
        }
        if (!CarpetCommandPermissions.canUse(source, level)) return false;
        var sender = source.getBukkitSender();
        return sender == null || !sender.isPermissionSet(node) || sender.hasPermission(node);
    }

    static int set(CommandSourceStack source, String node, String requested) {
        if (!nodes().contains(node)) return 0;
        try {
            String level = canonical(requested);
            initialize(source.getServer());
            State state = STATES.get(source.getServer());
            synchronized (state.fileLock) {
                Map<String, String> after = new LinkedHashMap<>(state.levels.get());
                after.put(node, level);
                JsonObject data = new JsonObject();
                data.addProperty("data_version", 3);
                JsonObject permissions = new JsonObject();
                after.forEach(permissions::addProperty);
                data.add("permission", permissions);
                CarpetFakeProfiles.atomic(state.file, data.toString());
                state.levels.set(Map.copyOf(after));
            }
            for (var player : List.copyOf(source.getServer().getPlayerList().getPlayers())) {
                if (!player.isRemoved()) source.getServer().getCommands().sendCommands(player);
            }
            source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(node + " = " + level), false);
            return ordinal(level);
        } catch (IOException | IllegalArgumentException failure) {
            source.sendFailure(net.minecraft.network.chat.Component.literal(failure.getMessage()));
            return 0;
        }
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        // This is the first registration of /orange. Preserve public access to ruleself
        // when Paper assigns the default minecraft.command.* permissions.
        dispatcher.register(Commands.literal("orange").requires(source -> true)
                .then(Commands.literal("permission").requires(Commands.hasPermission(Commands.LEVEL_OWNERS))
                .then(Commands.argument("node", StringArgumentType.string()).suggests((context, builder) -> SharedSuggestionProvider.suggest(nodes().stream().map(StringArgumentType::escapeIfRequired), builder))
                        .then(Commands.argument("level", StringArgumentType.string()).suggests((context, builder) -> SharedSuggestionProvider.suggest(new String[]{"true", "false", "ops", "0", "1", "2", "3", "4"}, builder))
                                .executes(context -> set(context.getSource(), StringArgumentType.getString(context, "node"), StringArgumentType.getString(context, "level")))))));
    }
}
