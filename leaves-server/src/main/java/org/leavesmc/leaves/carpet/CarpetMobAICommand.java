// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 for Leaves.
package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityTypes;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.List;
import java.util.Locale;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import static net.minecraft.commands.SharedSuggestionProvider.suggest;
import static net.minecraft.commands.arguments.ResourceArgument.getSummonableEntityType;
import static net.minecraft.commands.arguments.ResourceArgument.resource;

public final class CarpetMobAICommand {
    private CarpetMobAICommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        var entity = argument("entity", resource(context, Registries.ENTITY_TYPE))
            .suggests((c, b) -> suggest(List.of("villager"), b));
        entity.then(literal("clear").executes(c -> track(c, "clear")));
        entity.then(argument("aspect", StringArgumentType.word())
            .suggests((c, b) -> suggest(List.of("breeding", "iron_golem_spawning"), b))
            .executes(c -> track(c, StringArgumentType.getString(c, "aspect").toLowerCase(Locale.ROOT))));
        dispatcher.register(literal("track").requires(source ->
            CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandTrackAI)).then(entity));
    }

    private static int track(CommandContext<CommandSourceStack> context, String action) throws CommandSyntaxException {
        var source = context.getSource();
        if (getSummonableEntityType(context, "entity").value() != EntityTypes.VILLAGER) {
            source.sendFailure(Component.literal("Only villagers support AI tracking."));
            return 0;
        }
        switch (action) {
            case "breeding" -> CarpetMobAI.startTracking(CarpetMobAI.TrackingType.BREEDING);
            case "iron_golem_spawning" -> CarpetMobAI.startTracking(CarpetMobAI.TrackingType.IRON_GOLEM_SPAWNING);
            case "clear" -> CarpetMobAI.resetTrackers();
            default -> {
                source.sendFailure(Component.literal("Unknown villager AI tracking aspect: " + action));
                return 0;
            }
        }
        source.sendSuccess(() -> Component.literal("Villager AI tracking: " + action), false);
        return 1;
    }
}
