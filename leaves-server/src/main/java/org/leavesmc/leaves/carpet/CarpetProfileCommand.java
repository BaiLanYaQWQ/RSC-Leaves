// SPDX-License-Identifier: LGPL-3.0-only
// Command grammar adapted from Lophine be99dfe / fabric-carpet f358000b.
package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public final class CarpetProfileCommand {
    private CarpetProfileCommand() {}

    static boolean allowed(CommandSourceStack source) {
        return CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandProfile);
    }

    public static int tickProfile(CommandSourceStack source, int ticks, boolean entities) {
        return allowed(source) ? CarpetProfiler.request(source, ticks, entities) : 0;
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root = literal("profile").requires(CarpetProfileCommand::allowed)
            .executes(ctx -> CarpetProfiler.request(ctx.getSource(), 100, false));
        for (String mode : new String[]{"health", "entities"}) {
            boolean entities = mode.equals("entities");
            root.then(literal(mode).executes(ctx -> CarpetProfiler.request(ctx.getSource(), 100, entities))
                .then(argument("ticks", IntegerArgumentType.integer(20, 24000))
                    .executes(ctx -> CarpetProfiler.request(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "ticks"), entities))));
        }
        dispatcher.register(root);
    }
}
