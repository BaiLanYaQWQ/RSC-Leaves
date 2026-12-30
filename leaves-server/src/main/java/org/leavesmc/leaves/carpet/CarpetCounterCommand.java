// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 211e647 for Leaves.
package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.papermc.paper.adventure.PaperAdventure;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.tis.TisXpCounter;
import org.leavesmc.leaves.command.leaves.LeavesCommand;
import org.leavesmc.leaves.util.HopperCounter;

import java.util.Arrays;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** Lophine /counter syntax and the Carpet shortcuts use the same state as /leaves counter. */
public final class CarpetCounterCommand {
    private CarpetCounterCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        var root = literal("counter").requires(CarpetCounterCommand::allowed)
            .executes(c -> status(c.getSource()))
            .then(literal("toggle").executes(c -> toggle(c.getSource(), !HopperCounter.isEnabled()))
                .then(argument("enabled", BoolArgumentType.bool()).executes(c ->
                    toggle(c.getSource(), BoolArgumentType.getBool(c, "enabled")))))
            .then(literal("enable").executes(c -> toggle(c.getSource(), true)))
            .then(literal("disable").executes(c -> toggle(c.getSource(), false)))
            .then(literal("reset").executes(c -> resetAll(c.getSource()))
                .then(literal("all").executes(c -> resetAll(c.getSource())))
                .then(argument("color", StringArgumentType.string())
                    .suggests((c, b) -> SharedSuggestionProvider.suggest(Arrays.stream(DyeColor.values()).map(DyeColor::getName), b))
                    .executes(c -> reset(c.getSource(), StringArgumentType.getString(c, "color")))))
            .then(literal("display").then(argument("color", StringArgumentType.string())
                .suggests((c, b) -> SharedSuggestionProvider.suggest(Arrays.stream(DyeColor.values()).map(DyeColor::getName), b))
                .executes(c -> display(c.getSource(), StringArgumentType.getString(c, "color"), false))
                .then(argument("time", StringArgumentType.string())
                    .suggests((c, b) -> SharedSuggestionProvider.suggest(new String[]{"gametick", "realtime"}, b))
                    .executes(c -> display(c.getSource(), StringArgumentType.getString(c, "color"), StringArgumentType.getString(c, "time"))))));
        for (DyeColor color : DyeColor.values()) {
            String name = color.getName();
            root.then(literal(name).executes(c -> display(c.getSource(), name, false))
                .then(literal("reset").executes(c -> reset(c.getSource(), name)))
                .then(literal("realtime").executes(c -> display(c.getSource(), name, true))));
        }
        dispatcher.register(root);
        TisXpCounter.register(dispatcher);
    }

    private static boolean allowed(CommandSourceStack source) {
        if (!LeavesConfig.modify.hopperCounter.enable) return false;
        if (source.source == CommandSource.NULL || source.getServer() == null) {
            return Commands.LEVEL_GAMEMASTERS.check(source.permissions());
        }
        return LeavesCommand.hasPermission(source.getBukkitSender(), "counter");
    }

    private static int status(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("Hopper counter is " + (HopperCounter.isEnabled() ? "enabled" : "disabled")), false);
        return 1;
    }

    private static int toggle(CommandSourceStack source, boolean enabled) {
        HopperCounter.setEnabled(enabled);
        return status(source);
    }

    private static int resetAll(CommandSourceStack source) {
        HopperCounter.resetAll(source.getServer(), false);
        source.sendSuccess(() -> Component.literal("Restarted all counters"), false);
        return 1;
    }

    private static int reset(CommandSourceStack source, String name) {
        if ("all".equals(name)) return resetAll(source);
        DyeColor color = DyeColor.byName(name, null);
        if (color == null) return unknown(source, name);
        HopperCounter.getCounter(color).reset(source.getServer());
        source.sendSuccess(() -> Component.literal("Restarted counter " + name), false);
        return 1;
    }

    private static int display(CommandSourceStack source, String name, String time) {
        if (!"gametick".equals(time) && !"realtime".equals(time)) {
            source.sendFailure(Component.literal("Unknown counter time mode: " + time));
            return 0;
        }
        return display(source, name, "realtime".equals(time));
    }

    private static int display(CommandSourceStack source, String name, boolean realtime) {
        DyeColor color = DyeColor.byName(name, null);
        if (color == null) return unknown(source, name);
        for (var line : HopperCounter.getCounter(color).format(source.getServer(), realtime)) {
            source.sendSuccess(() -> PaperAdventure.asVanilla(line), false);
        }
        return 1;
    }

    private static int unknown(CommandSourceStack source, String name) {
        source.sendFailure(Component.literal("Unknown wool color: " + name));
        return 0;
    }

    // Inventory rules can change without a neighbor or item update. Discard both cached inventories before waking.
    public static void refresh() {
        if (!LeavesConfig.performance.sleepingBlockEntity) return;
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null || !server.isSameThread()) return;
        for (var level : server.getAllLevels()) {
            var chunks = level.getChunkSource().fullChunks;
            for (var keys = chunks.keyIterator(); keys.hasNext();) {
                var chunk = chunks.get(keys.nextLong());
                if (chunk == null) continue;
                for (var block : chunk.getBlockEntities().values()) {
                    if (block instanceof HopperBlockEntity hopper && !hopper.isRemoved()) hopper.carpetInventoryRulesChanged();
                }
            }
        }
    }

    public static void reset() {
        TisXpCounter.resetAtShutdown();
        HopperCounter.resetAtShutdown();
    }
}
