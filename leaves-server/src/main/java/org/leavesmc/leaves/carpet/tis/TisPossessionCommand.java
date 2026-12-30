// SPDX-License-Identifier: LGPL-3.0-or-later
// Adapted from Carpet TIS Addition, copyright 2026 Fallen_Breath and contributors.
package org.leavesmc.leaves.carpet.tis;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import org.leavesmc.leaves.carpet.CarpetCommandPermissions;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.CarpetPlayerCommand;

public final class TisPossessionCommand {
    private TisPossessionCommand() {
    }

    static Component message(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("carpettisaddition.command.possession." + key, fallback, args);
    }

    static Component detachCommand() {
        String command = "/possession detach";
        return Component.literal(command).withStyle(style -> style.withColor(ChatFormatting.GRAY)
                .withClickEvent(new ClickEvent.SuggestCommand(command)));
    }

    static CommandSyntaxException error(ServerPlayer player, String key, String fallback, Object... args) {
        return new SimpleCommandExceptionType(TisTranslations.translate(message("error." + key, fallback, args), player)).create();
    }

    public static boolean enabled(CommandSourceStack source) {
        return CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandPossession);
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(root("possession"));
        dispatcher.register(root("possess").then(targetArgument()));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> targetArgument() {
        return Commands.argument("player", StringArgumentType.word())
                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                        context.getSource().getServer().getBotList().bots.stream()
                                .filter(bot -> available(context.getSource(), bot))
                                .map(player -> player.getGameProfile().name()), builder))
                .executes(TisPossessionCommand::attach);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> root(String name) {
        return Commands.literal(name)
                .requires(TisPossessionCommand::enabled)
                .then(Commands.literal("attach").then(targetArgument()))
                .then(Commands.literal("detach").executes(context -> {
                    var account = context.getSource().getPlayerOrException();
                    if (!ownsConnection(context.getSource(), account)) return 0;
                    if (TisPossession.detach(account)) return 1;
                    context.getSource().sendFailure(TisTranslations.translate(
                            message("error.not_attached", "You are not attached to a fake player"), account));
                    return 0;
                }));
    }

    static boolean available(CommandSourceStack source, ServerBot bot) {
        return bot != null && bot.isCarpetBot() && bot.valid && !bot.isRemoved() && !bot.isDeadOrDying()
                && !bot.suppressTrackerForLogin && source.getServer().getBotList().getBot(bot.getUUID()) == bot
                && source.getPlayer() != null && source.getPlayer().getBukkitEntity().canSee(bot.getBukkitEntity())
                && CarpetPlayerCommand.canManage(source, bot);
    }

    private static boolean ownsConnection(CommandSourceStack source, ServerPlayer account) {
        // A redirect can replace the entity while retaining the original caller's permissions.
        // Keep /execute at, /execute as @s, Carpet client commands and plugin wrappers for this player.
        var sender = source.getBukkitSender();
        if (sender instanceof org.bukkit.command.ProxiedCommandSender proxy && proxy.getCallee() == account.getBukkitEntity()) {
            sender = proxy.getCaller();
        }
        if (sender == account.getBukkitEntity() && enabled(source) && enabled(account.createCommandSourceStack())
                && source.getServer().getPlayerList().getPlayer(account.getUUID()) == account) return true;
        source.sendFailure(Component.translatableWithFallback("commands.generic.permission", "Possession requires your own player connection"));
        return false;
    }

    public static int attach(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var source = context.getSource();
        var account = source.getPlayerOrException();
        if (!source.getServer().getPlayerList().realPlayers.contains(account)) {
            source.sendFailure(TisTranslations.translate(
                    message("error.fake_player_cannot_attach", "Fake players cannot use possession"), account));
            return 0;
        }
        if (!ownsConnection(source, account)) return 0;
        var fake = source.getServer().getBotList().getBotByName(StringArgumentType.getString(context, "player"));
        if (!available(source, fake)) {
            source.sendFailure(TisTranslations.translate(
                    message("error.target_must_be_fake", "The target must be an online Carpet fake player"), account));
            return 0;
        }
        return TisPossession.attach(source, account, fake);
    }
}
