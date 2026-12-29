// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 for Leaves.
package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.util.HopperCounter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;

import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.string;
import static com.mojang.brigadier.arguments.StringArgumentType.word;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import static net.minecraft.commands.SharedSuggestionProvider.suggest;

public final class CarpetSpawnCommand {
    private CarpetSpawnCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        var root = literal("spawn").requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandSpawn));
        root.then(literal("list").then(argument("pos", BlockPosArgument.blockPos())
            .executes(c -> report(c.getSource(), CarpetSpawnProbe.report(BlockPosArgument.getLoadedBlockPos(c, "pos"), c.getSource().getLevel())))));
        root.then(literal("tracking")
            .executes(c -> report(c.getSource(), CarpetSpawnReporter.report()))
            .then(literal("start").executes(c -> startTracking(c.getSource(), null))
                .then(argument("from", BlockPosArgument.blockPos())
                    .then(argument("to", BlockPosArgument.blockPos())
                        .executes(c -> startTracking(c.getSource(), BoundingBox.fromCorners(
                            BlockPosArgument.getSpawnablePos(c, "from"), BlockPosArgument.getSpawnablePos(c, "to")))))))
            .then(literal("stop").executes(c -> {
                report(c.getSource(), CarpetSpawnReporter.stop());
                return feedback(c.getSource(), "Spawning tracking stopped.");
            }))
            .then(argument("type", word())
                .suggests((c, b) -> suggest(Arrays.stream(MobCategory.values()).map(MobCategory::getName), b))
                .executes(c -> report(c.getSource(), CarpetSpawnReporter.recent(c.getSource().getLevel(), category(getString(c, "type")))))));
        root.then(literal("test").executes(c -> runTest(c.getSource(), 72000, null))
            .then(argument("ticks", integer(10)).executes(c -> runTest(c.getSource(), getInteger(c, "ticks"), null))
                .then(argument("counter", word())
                    .suggests((c, b) -> suggest(Arrays.stream(DyeColor.values()).map(DyeColor::getName), b))
                    .executes(c -> runTest(c.getSource(), getInteger(c, "ticks"), getString(c, "counter"))))));
        root.then(literal("mocking").then(argument("enabled", BoolArgumentType.bool()).executes(c -> {
            CarpetSpawnReporter.mockSpawns = BoolArgumentType.getBool(c, "enabled");
            return feedback(c.getSource(), CarpetSpawnReporter.mockSpawns ? "Mob spawns will now be mocked." : "Normal mob spawning.");
        })));
        root.then(literal("rates").executes(c -> report(c.getSource(), mobcaps(c.getSource().getLevel())))
            .then(literal("reset").executes(c -> {
                CarpetSpawnReporter.resetRates();
                return feedback(c.getSource(), "Spawn rates brought to 1 round per tick for all groups.");
            }))
            .then(argument("type", word())
                .suggests((c, b) -> suggest(Arrays.stream(MobCategory.values()).map(MobCategory::getName), b))
                .then(argument("rounds", integer(0, CarpetSpawnReporter.MAX_ROUNDS))
                    .suggests((c, b) -> suggest(List.of("1"), b))
                    .executes(c -> {
                        MobCategory category = category(getString(c, "type"));
                        int rounds = getInteger(c, "rounds");
                        CarpetSpawnReporter.setRounds(category, rounds);
                        return feedback(c.getSource(), category.getName() + " mobs will now spawn " + rounds + " times per tick");
                    }))));
        root.then(literal("mobcaps").executes(c -> report(c.getSource(), mobcaps(c.getSource().getLevel())))
            .then(literal("set").then(argument("hostile", integer(1, 1400)).executes(c -> {
                int hostile = getInteger(c, "hostile");
                CarpetMobcaps.setHostileCap(hostile);
                return feedback(c.getSource(), "Mobcaps for hostile mobs changed to " + hostile + ", other groups will follow");
            })))
            .then(argument("dimension", DimensionArgument.dimension())
                .executes(c -> report(c.getSource(), mobcaps(DimensionArgument.getDimension(c, "dimension"))))));
        root.then(literal("entities").executes(c -> report(c.getSource(), mobcaps(c.getSource().getLevel())))
            .then(argument("type", string())
                .suggests((c, b) -> suggest(Arrays.stream(MobCategory.values()).map(MobCategory::getName), b))
                .executes(c -> report(c.getSource(), entityReport(c.getSource().getLevel(), category(getString(c, "type")), false)))
                .then(literal("all").executes(c -> report(c.getSource(),
                    entityReport(c.getSource().getLevel(), category(getString(c, "type")), true))))));
        dispatcher.register(root);
    }

    private static MobCategory category(String name) throws CommandSyntaxException {
        for (var category : MobCategory.values()) if (category.getName().equalsIgnoreCase(name)) return category;
        throw new SimpleCommandExceptionType(Component.literal("Wrong mob type: " + name)).create();
    }

    private static int feedback(CommandSourceStack source, String text) {
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int report(CommandSourceStack source, List<Component> lines) {
        for (var line : lines) source.sendSuccess(() -> line, false);
        return 1;
    }

    private static int startTracking(CommandSourceStack source, @Nullable BoundingBox filter) {
        if (!CarpetSpawnReporter.start(filter)) {
            source.sendFailure(Component.literal("You are already tracking spawning."));
            return 0;
        }
        return feedback(source, "Spawning tracking started.");
    }

    private static int runTest(CommandSourceStack source, int ticks, @Nullable String color) {
        if (color == null) {
            HopperCounter.resetAll(source.getServer(), false);
        } else {
            var dye = DyeColor.byName(color, null);
            if (dye == null) {
                source.sendFailure(Component.literal("Unknown wool color: " + color));
                return 0;
            }
            HopperCounter.getCounter(dye).reset(source.getServer());
        }
        CarpetSpawnReporter.restart(null);
        source.getServer().tickRateManager().requestGameToSprint(ticks);
        return feedback(source, "Started spawn test for " + ticks + " ticks");
    }

    public static List<Component> mobcaps(ServerLevel level) {
        var snapshot = CarpetMobcaps.globalOrElseLocal(level);
        var lines = new ArrayList<Component>();
        lines.add(Component.literal("Mobcaps for " + level.dimension().identifier() + ":"));
        if (snapshot == null) {
            lines.add(Component.literal(" --UNAVAILABLE--"));
            return lines;
        }
        for (var category : MobCategory.values()) {
            if (category == MobCategory.MISC && GeneralCompatConfig.mobcapsDisplayIgnoreMisc) continue;
            lines.add(Component.literal(" " + category.getName() + ": " + snapshot.counts().getOrDefault(category, 0)
                + " / " + snapshot.limits().getOrDefault(category, 0) + " (" + CarpetSpawnReporter.rounds(category) + " rounds/tick)"));
        }
        return lines;
    }

    static List<Component> entityReport(ServerLevel level, MobCategory category, boolean all) {
        var byId = new TreeMap<UUID, Component>();
        for (var entity : level.getAllEntities()) {
            if (entity.isRemoved() || entity.getType().getCategory() != category) continue;
            boolean persistent = entity instanceof Mob mob && (mob.isPersistenceRequired() || mob.requiresCustomPersistence());
            if (!all && persistent) continue;
            byId.put(entity.getUUID(), Component.literal(" - ").append(CarpetSpawnReporter.position(entity.blockPosition()))
                .append(" : ").append(entity.getType().getDescription())
                .withStyle(persistent ? ChatFormatting.GRAY : ChatFormatting.WHITE));
        }
        var lines = new ArrayList<Component>(byId.size() + 1);
        lines.add(Component.literal("Loaded entities for " + category.getName() + " category:"));
        if (byId.isEmpty()) lines.add(Component.literal(" - Empty."));
        else lines.addAll(byId.values());
        return lines;
    }
}
