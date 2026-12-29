// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 for Leaves.
package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityTypes;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.List;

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
        for (String action : List.of("breeding", "iron_golem_spawning", "clear")) {
            entity.then(literal(action).executes(c -> {
                if (getSummonableEntityType(c, "entity").value() != EntityTypes.VILLAGER) {
                    c.getSource().sendFailure(Component.literal("Only villagers support AI tracking."));
                    return 0;
                }
                switch (action) {
                    case "breeding" -> CarpetMobAI.startTracking(CarpetMobAI.TrackingType.BREEDING);
                    case "iron_golem_spawning" -> CarpetMobAI.startTracking(CarpetMobAI.TrackingType.IRON_GOLEM_SPAWNING);
                    case "clear" -> CarpetMobAI.resetTrackers();
                }
                c.getSource().sendSuccess(() -> Component.literal("Villager AI tracking: " + action), false);
                return 1;
            }));
        }
        dispatcher.register(literal("track").requires(source ->
            CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandTrackAI)).then(entity));
    }
}
