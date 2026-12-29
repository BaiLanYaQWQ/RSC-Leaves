// SPDX-License-Identifier: LGPL-3.0-only
package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.regex.Pattern;

import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.greedyString;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public class CarpetInfoCommand {
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> command = literal("info").
                requires((player) -> CarpetCommandPermissions.canUse(player, org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig.commandInfo)).
                then(literal("block").
                        then(argument("block position", BlockPosArgument.blockPos()).
                                executes((c) -> infoBlock(
                                        c.getSource(),
                                        BlockPosArgument.getLoadedBlockPos(c, "block position"), null)).
                                then(literal("grep").
                                        then(argument("regexp", greedyString()).
                                                executes((c) -> infoBlock(
                                                        c.getSource(),
                                                        BlockPosArgument.getLoadedBlockPos(c, "block position"),
                                                        getString(c, "regexp")))))));

        dispatcher.register(command);
    }

    private static int infoBlock(CommandSourceStack source, BlockPos pos, String grep) {
        // The public command must not run arbitrary backtracking regexes on the tick thread.
        final Pattern filter;
        try {
            boolean regex = Commands.LEVEL_GAMEMASTERS.check(source.permissions());
            filter = grep == null ? null : Pattern.compile(grep, regex ? 0 : Pattern.LITERAL);
        } catch (java.util.regex.PatternSyntaxException invalid) {
            source.sendFailure(Component.literal("Invalid regular expression " + invalid.getDescription()));
            return 0;
        }
        for (Component line : CarpetBlockInfo.blockInfo(pos, source.getLevel())) {
            if (filter == null || filter.matcher(line.getString()).find()) {
                source.sendSuccess(() -> line, false);
            }
        }
        return 1;
    }
}
