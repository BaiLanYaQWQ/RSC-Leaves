// SPDX-License-Identifier: MIT
// Adapted from Carpet Org Addition c2142c213269f85fb1851263bf60f147849224a1; copyright (c) 2024 fcsailboat.
package org.leavesmc.leaves.carpet;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.minecraft.commands.CommandSourceStack;
import com.mojang.logging.LogUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Original Org global command configuration, applied after the complete server command tree is built.
 */
public final class CarpetOrgCommandSettings {
    private static final List<String> SERVER_COMMANDS = List.of("itemshadowing", "creeper", "xpTransfer", "spectator", "finder", "killMe", "locations", "playerAction", "ruleSearch", "playerManager", "navigate", "mail", "orange");
    private static final Path DIRECTORY = Path.of("config", "carpetorgaddition");

    private static volatile Settings installed = new Settings(16, Map.of());

    private static final class Holder {
        static final Settings VALUE = read(DIRECTORY.resolve("carpet-org-addition.json"), DIRECTORY.resolve("custom_command_name.json"));
    }

    record Settings(int sortingItems, Map<String, List<String>> commands) {
        Settings {
            commands = Map.copyOf(commands);
        }

        List<String> names(String original) {
            return commands.getOrDefault(original, List.of(original));
        }
    }

    private CarpetOrgCommandSettings() {
    }

    public static int sortingItemLimit() {
        return Holder.VALUE.sortingItems();
    }

    /** Resolve only aliases accepted by the live dispatcher, never a rejected configuration. */
    static String originalName(String label) {
        for (var entry : installed.commands().entrySet()) {
            if (entry.getValue().contains(label)) return entry.getKey();
        }
        return label;
    }

    static boolean isOriginal(String label) {
        return SERVER_COMMANDS.contains(label);
    }

    public static String availableName(String original) {
        return installed.names(original).getFirst();
    }

    /**
     * Generated server buttons use the same configured name as the installed real command tree.
     */
    public static String rewriteCommand(String command) {
        return rewriteCommand(installed, command);
    }

    static String rewriteCommand(Settings settings, String command) {
        int start = command.startsWith("/") ? 1 : 0, space = command.indexOf(' ', start);
        if (space < 0) space = command.length();
        String original = command.substring(start, space);
        if (!SERVER_COMMANDS.contains(original)) return command;
        return command.substring(0, start) + settings.names(original).getFirst() + command.substring(space);
    }

    static Settings read(Path file, Path legacy) {
        JsonObject object = new JsonObject();
        if (Files.isRegularFile(file)) try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            object = JsonParser.parseReader(reader).getAsJsonObject();
        } catch (Exception failure) {
            LogUtils.getLogger().warn("Cannot read Carpet Org global command configuration; using defaults", failure);
        }
        if (!object.has("custom_command_name") && Files.isRegularFile(legacy))
            try (var reader = Files.newBufferedReader(legacy, StandardCharsets.UTF_8)) {
                JsonObject old = JsonParser.parseReader(reader).getAsJsonObject();
                if (old.has("commands")) object.add("custom_command_name", old.get("commands").deepCopy());
            } catch (Exception failure) {
                LogUtils.getLogger().warn("Cannot read legacy Carpet Org command names; using defaults", failure);
            }
        return parse(object);
    }

    static Settings parse(JsonObject object) {
        int max = 16;
        try {
            if (object.has("player_action_max_sorting_items"))
                max = object.get("player_action_max_sorting_items").getAsInt();
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("Invalid Carpet Org sorting item limit; using 16", failure);
        }
        var names = new LinkedHashMap<String, List<String>>();
        JsonElement configured = object.get("custom_command_name");
        if (configured instanceof JsonObject custom) for (String original : SERVER_COMMANDS) {
            JsonElement value = custom.get(original);
            if (value == null) continue;
            var aliases = new LinkedHashSet<String>();
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) aliases.add(value.getAsString());
            else if (value.isJsonArray()) for (JsonElement element : value.getAsJsonArray())
                if (element.isJsonPrimitive()) aliases.add(element.getAsString());
            aliases.removeIf(name -> name.isBlank() || name.length() > 256 || name.startsWith("/") || name.indexOf(':') >= 0
                || name.codePoints().anyMatch(code -> Character.isWhitespace(code) || Character.isISOControl(code)));
            if (aliases.isEmpty()) aliases.add(original);
            names.put(original, List.copyOf(aliases));
        }
        return new Settings(Math.clamp(max, 1, 256), names);
    }

    /**
     * Invoke once after public, hidden and Finder Org roots have all been registered.
     */
    public static void apply(CommandDispatcher<CommandSourceStack> dispatcher) {
        installed = apply(dispatcher, Holder.VALUE);
    }

    static Settings apply(CommandDispatcher<CommandSourceStack> dispatcher, Settings settings) {
        var roots = new LinkedHashMap<String, LiteralCommandNode<CommandSourceStack>>();
        for (String original : SERVER_COMMANDS) {
            var node = dispatcher.getRoot().getChild(original);
            if (node instanceof LiteralCommandNode<CommandSourceStack> literal) roots.put(original, literal);
        }
        // Brigadier merges identical roots, keeping only the first requirement. Reject overlapping
        // aliases before removing any node so an alias never inherits another command's permissions.
        var aliases = new LinkedHashSet<String>();
        for (String original : roots.keySet()) {
            for (String alias : settings.names(original)) {
                // Paper registers these Leaves roots after the native command dispatcher is built.
                if (alias.equals("carpet") || alias.equals("leaves") || alias.equals("bot") || !aliases.add(alias)
                        || dispatcher.getRoot().getChild(alias) != null && !roots.containsKey(alias)) {
                    LogUtils.getLogger().warn("Ignoring conflicting Carpet Org command aliases at {}", alias);
                    return new Settings(settings.sortingItems(), Map.of());
                }
            }
        }
        for (String original : roots.keySet())
            if (!settings.names(original).contains(original)) dispatcher.getRoot().removeCommand(original);
        roots.forEach((original, node) -> {
            for (String alias : settings.names(original)) {
                if (alias.equals(original) && dispatcher.getRoot().getChild(original) == node) continue;
                var renamed = new LiteralCommandNode<>(alias, node.getCommand(), node.getRequirement(), node.getRedirect(), node.getRedirectModifier(), node.isFork());
                node.getChildren().forEach(renamed::addChild);
                dispatcher.getRoot().addChild(renamed);
            }
        });
        return settings;
    }
}
