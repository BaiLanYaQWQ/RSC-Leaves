package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;

import java.util.Set;

/**
 * Org's player-specific rule switches, saved with the player's existing data.
 */
public final class CarpetOrgCommands {
    private static final Set<String> RULES = Set.of("blockDropsDirectlyEnterInventory", "itemPickupRangeExpand");
    private static final SimpleCommandExceptionType INVALID = new SimpleCommandExceptionType(Component.literal("Unknown player-controlled Carpet rule"));
    private static final SimpleCommandExceptionType OTHER = new SimpleCommandExceptionType(Component.literal("You can only change this rule for yourself or a fake player"));

    private CarpetOrgCommands() {
    }

    private static NamespacedKey key(String rule) {
        return new NamespacedKey("leaves", "carpet_org_" + rule.toLowerCase(java.util.Locale.ROOT));
    }

    public static boolean preference(ServerPlayer player, String rule) {
        return player.getBukkitEntity().getPersistentDataContainer().getOrDefault(key(rule), PersistentDataType.BYTE, (byte) 0) != 0;
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext access) {
        dispatcher.register(Commands.literal("orange")
                .then(Commands.literal("ruleself")
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("rule", StringArgumentType.word())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(RULES, builder))
                                        .executes(context -> apply(context.getSource(), EntityArgument.getPlayer(context, "player"),
                                                StringArgumentType.getString(context, "rule"), null))
                                        .then(Commands.argument("value", BoolArgumentType.bool())
                                                .executes(context -> apply(context.getSource(), EntityArgument.getPlayer(context, "player"),
                                                        StringArgumentType.getString(context, "rule"), BoolArgumentType.getBool(context, "value"))))))));
    }

    private static int apply(CommandSourceStack source, ServerPlayer player, String rule, Boolean value) throws CommandSyntaxException {
        if (!RULES.contains(rule)) throw INVALID.create();
        if (source.getEntity() != player && !(player instanceof org.leavesmc.leaves.bot.ServerBot bot
                && bot.isCarpetBot() && CarpetPlayerCommand.canManage(source, bot))) throw OTHER.create();
        if (value != null) {
            player.getBukkitEntity().getPersistentDataContainer().set(key(rule), PersistentDataType.BYTE, (byte) (value ? 1 : 0));
        }
        source.sendSuccess(() -> Component.literal(player.getScoreboardName() + " " + rule + " = " + preference(player, rule)), false);
        return 1;
    }
}
