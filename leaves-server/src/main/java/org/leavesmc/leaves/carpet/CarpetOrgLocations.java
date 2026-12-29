package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

import java.util.ArrayList;

public final class CarpetOrgLocations {
    private CarpetOrgLocations() {
    }

    public static CarpetOrgWaypointStore store(MinecraftServer server) {
        return new CarpetOrgWaypointStore(server.getWorldPath(LevelResource.ROOT));
    }

    public static com.mojang.brigadier.suggestion.SuggestionProvider<CommandSourceStack> names() {
        return (context, builder) -> {
            try {
                return SharedSuggestionProvider.suggest(store(context.getSource().getServer()).names().stream().map(StringArgumentType::escapeIfRequired), builder);
            } catch (java.io.IOException exception) {
                return builder.buildFuture();
            }
        };
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("locations")
                .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandLocations))
                .then(Commands.literal("add").then(Commands.argument("name", StringArgumentType.string())
                        .executes(context -> mutate(context, "add", null, null))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(context -> mutate(context, "add", BlockPosArgument.getBlockPos(context, "pos"), null)))))
                .then(Commands.literal("set").then(Commands.argument("name", StringArgumentType.string()).suggests(names())
                        .executes(context -> mutate(context, "set", null, null))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(context -> mutate(context, "set", BlockPosArgument.getBlockPos(context, "pos"), null)))))
                .then(Commands.literal("remove").then(Commands.argument("name", StringArgumentType.string()).suggests(names())
                        .executes(context -> mutate(context, "remove", null, null))))
                .then(Commands.literal("supplement").then(Commands.argument("name", StringArgumentType.string()).suggests(names())
                        .then(Commands.literal("comment").executes(context -> mutate(context, "comment", null, ""))
                                .then(Commands.argument("comment", StringArgumentType.string()).executes(context -> mutate(context, "comment", null, StringArgumentType.getString(context, "comment")))))
                        .then(Commands.literal("another_pos").executes(context -> mutate(context, "another", null, null))
                                .then(Commands.argument("anotherPos", BlockPosArgument.blockPos()).executes(context -> mutate(context, "another", BlockPosArgument.getBlockPos(context, "anotherPos"), null))))))
                .then(Commands.literal("list").executes(context -> list(context.getSource(), null))
                        .then(Commands.argument("filter", StringArgumentType.string()).executes(context -> list(context.getSource(), StringArgumentType.getString(context, "filter")))))
                .then(Commands.literal("here").executes(context -> here(context.getSource()))));
    }

    private static int mutate(CommandContext<CommandSourceStack> context, String operation, BlockPos requested, String comment) throws CommandSyntaxException {
        ServerPlayer player = operation.equals("remove") || operation.equals("comment") ? null : context.getSource().getPlayerOrException();
        String name = StringArgumentType.getString(context, "name");
        var source = context.getSource();
        var store = store(source.getServer());
        var pos = requested == null && player != null ? player.blockPosition().immutable() : requested;
        try {
            switch (operation) {
                case "remove" -> {
                    if (!store.remove(name)) throw new IllegalArgumentException("Waypoint not found");
                }
                case "add" -> store.save(new CarpetOrgWaypointStore.Waypoint(name, pos, player.level().dimension().identifier().toString(),
                    player.getScoreboardName(), "", null), false);
                case "set" -> store.update(name, point -> point.position(pos));
                case "comment" -> store.update(name, point -> point.comment(comment));
                case "another" -> store.update(name, point -> {
                    if (!point.dimension().equals("minecraft:overworld") && !point.dimension().equals("minecraft:the_nether")) {
                        throw new IllegalArgumentException("Opposite coordinates require an overworld or nether waypoint");
                    }
                    return point.another(pos);
                });
                default -> throw new IllegalArgumentException("Unknown waypoint operation");
            }
            source.sendSuccess(() -> Component.literal("Waypoint " + operation + " " + name + (pos == null ? "" : " [" + pos.toShortString() + "]")), false);
            return 1;
        } catch (java.io.IOException | RuntimeException failure) {
            source.sendFailure(Component.literal("Cannot " + operation + " waypoint " + name + ": " + failure.getMessage()));
            return 0;
        }
    }

    private static int list(CommandSourceStack source, String filter) {
        var store = store(source.getServer());
        var rows = new ArrayList<Component>();
        try {
            for (String name : store.names()) {
                if (filter != null && !(name + ".json").contains(filter)) continue;
                try {
                    rows.add(line(store.load(name)));
                } catch (java.io.IOException | RuntimeException failure) {
                    com.mojang.logging.LogUtils.getLogger().warn("Cannot read Carpet waypoint {}", name, failure);
                }
            }
            if (rows.isEmpty()) source.sendSuccess(() -> Component.literal("No waypoints found"), false);
            else CarpetOrgPages.print(source, rows);
            return rows.size();
        } catch (java.io.IOException failure) {
            source.sendFailure(Component.literal("Cannot list waypoints"));
            return 0;
        }
    }

    private static int here(CommandSourceStack source) throws CommandSyntaxException {
        var player = source.getPlayerOrException();
        String dimension = player.level().dimension().identifier().toString();
        var row = Component.empty().append(player.getDisplayName()).append(" ").append(dimensionName(dimension)).append(" ")
            .append(coordinates(player.blockPosition(), color(dimension)));
        if (player.level().dimension() == Level.OVERWORLD || player.level().dimension() == Level.NETHER) {
            boolean overworld = player.level().dimension() == Level.OVERWORLD;
            double scale = overworld ? 0.125 : 8;
            var mapped = BlockPos.containing(player.getX() * scale, player.getY(), player.getZ() * scale);
            row.append(" ← ").append(coordinates(mapped, overworld ? net.minecraft.ChatFormatting.RED : net.minecraft.ChatFormatting.GREEN));
        }
        source.getServer().getPlayerList().broadcastSystemMessage(row, false);
        return 1;
    }

    private static Component localized(String key, String fallback, Object... values) {
        return Component.translatableWithFallback(key, fallback, values);
    }

    private static net.minecraft.ChatFormatting color(String dimension) {
        return switch (dimension) {
            case "minecraft:the_nether" -> net.minecraft.ChatFormatting.RED;
            case "minecraft:the_end" -> net.minecraft.ChatFormatting.DARK_PURPLE;
            default -> net.minecraft.ChatFormatting.GREEN;
        };
    }

    private static Component dimensionName(String dimension) {
        return switch (dimension) {
            case "minecraft:overworld" -> localized("carpet-org-addition.dimension.overworld", "Overworld");
            case "minecraft:the_nether" -> localized("carpet-org-addition.dimension.the_nether", "Nether");
            case "minecraft:the_end" -> localized("carpet-org-addition.dimension.the_end", "End");
            default -> Component.literal(dimension);
        };
    }

    private static Component coordinates(BlockPos position, net.minecraft.ChatFormatting color) {
        var value = Component.literal("[" + position.toShortString() + "]").withStyle(style -> style.withClickEvent(new net.minecraft.network.chat.ClickEvent.CopyToClipboard(position.getX() + " " + position.getY() + " " + position.getZ())));
        return color == null ? value : value.withStyle(color);
    }

    static Component line(CarpetOrgWaypointStore.Waypoint waypoint) {
        var label = Component.literal("[" + waypoint.name() + "]").withStyle(style -> style
            .withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand(CarpetOrgCommandSettings.rewriteCommand(
                "/navigate waypoint " + StringArgumentType.escapeIfRequired(waypoint.name()))))
            .withHoverEvent(new HoverEvent.ShowText(Component.literal(waypoint.creator() + " " + waypoint.comment()))));
        var row = Component.empty().append(label).append(" ").append(dimensionName(waypoint.dimension())).append(" ")
            .append(coordinates(waypoint.position(), color(waypoint.dimension())));
        if (waypoint.another() != null) row.append(" ← ").append(coordinates(waypoint.another(), null));
        if (!waypoint.comment().isBlank()) row.append(" ").append(waypoint.comment());
        return row;
    }
}
