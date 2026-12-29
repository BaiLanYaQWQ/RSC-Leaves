/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Adapted from Carpet TIS Addition, Fallen_Breath and contributors.
 * Upstream revision: 62c3cb6fff26cd9c4e12aa616b403c184a4a6ca0.
 */
package org.leavesmc.leaves.carpet.tis;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.leavesmc.leaves.carpet.CarpetCommandPermissions;
import org.leavesmc.leaves.carpet.CarpetUpdateSuppression;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.Collection;

public final class TisUtilityCommands {
    private TisUtilityCommands() {
    }

    public static boolean canCheat(final CommandSourceStack source) {
        return !GeneralCompatConfig.opPlayerNoCheat || !(source.getEntity() instanceof ServerPlayer);
    }

    public static void tick(MinecraftServer server) {
        CarpetUpdateSuppression.tick(server);
        TisManipulateBlocks.tick(server);
        TisManipulateChunks.tick(server);
    }

    public static void reset() {
        CarpetUpdateSuppression.reset();
        TisManipulateBlocks.reset();
        TisManipulateChunks.reset();
    }

    public static void register(final CommandDispatcher<CommandSourceStack> dispatcher, final CommandBuildContext buildContext) {
        CarpetUpdateSuppression.register(dispatcher);
        TisManipulateCommand.register(dispatcher, buildContext);
        TisSpeedTestCommand.register(dispatcher);
        TisRefreshCommand.register(dispatcher);
        TisRaycastCommand.register(dispatcher);
        dispatcher.register(Commands.literal("removeentity")
                .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandRemoveEntity))
                .then(Commands.argument("target", EntityArgument.entities())
                        .executes(context -> removeEntities(context.getSource(), EntityArgument.getEntities(context, "target")))));
        var duration = Commands.argument("duration", IntegerArgumentType.integer(0, 60_000));
        for (String unit : new String[]{"s", "ms", "us"}) {
            duration.then(Commands.literal(unit).executes(context -> sleep(context.getSource(),
                    IntegerArgumentType.getInteger(context, "duration"), unit)));
        }
        dispatcher.register(Commands.literal("sleep")
                .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandSleep))
                .executes(context -> {
                    context.getSource().sendSuccess(() -> Component.literal("/sleep <duration 0..60000> <s|ms|us>; pauses the executing tick thread."), false);
                    return 0;
                })
                .then(duration));
    }

    private static int removeEntities(final CommandSourceStack source, final Collection<? extends Entity> targets) {
        var queue = new java.util.ArrayDeque<Entity>();
        for (Entity entity : targets) {
            if (!(entity instanceof net.minecraft.world.entity.player.Player)
                && net.minecraft.world.entity.EntitySelector.NO_SPECTATORS.test(entity)) queue.add(entity);
        }
        int removed = 0;
        while (!queue.isEmpty()) {
            Entity entity = queue.remove();
            if (entity.isRemoved()) continue;
            if (entity instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon dragon) {
                java.util.Collections.addAll(queue, dragon.getSubEntities());
            }
            entity.carpetDiscardCleanly();
            if (entity.isRemoved()) ++removed;
        }
        int count = removed;
        var result = TisTranslations.message(source, "command.removeentity.success", count);
        source.sendSuccess(() -> source.getEntity() instanceof ServerPlayer player ? TisTranslations.translate(result, player) : result, true);
        return count;
    }

    private static int sleep(final CommandSourceStack source, final int duration, final String unit) throws CommandSyntaxException {
        try {
            switch (unit) {
                case "s" -> Thread.sleep(duration * 1000L);
                case "ms" -> Thread.sleep(duration);
                case "us" -> Thread.sleep(java.time.Duration.of(duration, java.time.temporal.ChronoUnit.MICROS));
                default -> throw new IllegalArgumentException(unit);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            source.sendFailure(Component.literal("Sleep interrupted."));
        }
        return 0;
    }
}
