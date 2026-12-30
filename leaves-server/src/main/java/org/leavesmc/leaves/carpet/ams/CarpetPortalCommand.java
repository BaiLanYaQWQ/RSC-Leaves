// SPDX-License-Identifier: LGPL-3.0-or-later
// Adapted from Lophine's AMS playerNoNetherPortalTeleport management command.
package org.leavesmc.leaves.carpet.ams;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.leavesmc.leaves.carpet.CarpetCommandPermissions;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

public final class CarpetPortalCommand {
    private static final Set<UUID> DISABLED = new HashSet<>();
    private static boolean global;

    private CarpetPortalCommand() {
    }

    private static boolean allowed(CommandSourceStack source) {
        return CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandPlayerNoNetherPortalTeleport);
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var node = Commands.literal("playerNoNetherPortalTeleport").requires(CarpetPortalCommand::allowed);
        node.then(Commands.literal("globalMode").executes(ctx -> mode(ctx.getSource()))
            .then(Commands.argument("boolean", BoolArgumentType.bool()).executes(ctx -> {
                global = BoolArgumentType.getBool(ctx, "boolean");
                return mode(ctx.getSource());
            })));
        for (boolean add : new boolean[] {true, false}) {
            node.then(Commands.literal(add ? "add" : "remove")
                .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    var target = EntityArgument.getPlayer(ctx, "player");
                    boolean changed = add ? DISABLED.add(target.getUUID()) : DISABLED.remove(target.getUUID());
                    String state = add ? "disabled" : "enabled";
                    return reply(ctx.getSource(), target.getScoreboardName() + " nether portals "
                        + (changed ? "" : "already ") + state + ".");
                })));
        }
        node.then(Commands.literal("clear").executes(ctx -> {
            DISABLED.clear();
            return reply(ctx.getSource(), "Cleared individual nether portal restrictions.");
        }));
        node.then(Commands.literal("list").executes(ctx -> {
            var source = ctx.getSource();
            reply(source, "Players with nether portals disabled (" + DISABLED.size() + ")");
            DISABLED.stream().sorted().forEach(id -> reply(source, id.toString()));
            return 1;
        }));
        node.then(Commands.literal("help").executes(ctx -> reply(ctx.getSource(),
            "/playerNoNetherPortalTeleport globalMode [true|false] | add <player> | remove <player> | clear | list")));
        var root = dispatcher.register(node);
        dispatcher.register(Commands.literal("playernonetherportalteleport").requires(CarpetPortalCommand::allowed).redirect(root));
    }

    private static int reply(CommandSourceStack source, String text) {
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int mode(CommandSourceStack source) {
        return reply(source, "Global nether portal restriction " + global);
    }

    public static boolean blocked(Entity entity) {
        return entity instanceof Player && !"false".equalsIgnoreCase(GeneralCompatConfig.commandPlayerNoNetherPortalTeleport)
            && (global || DISABLED.contains(entity.getUUID()));
    }

    public static void reset() {
        global = false;
        DISABLED.clear();
    }
}
