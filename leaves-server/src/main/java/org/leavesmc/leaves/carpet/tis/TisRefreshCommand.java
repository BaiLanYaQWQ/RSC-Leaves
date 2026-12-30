/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Adapted from Carpet TIS Addition, Fallen_Breath and contributors.
 * Upstream revision: 62c3cb6fff26cd9c4e12aa616b403c184a4a6ca0.
 */
package org.leavesmc.leaves.carpet.tis;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import org.leavesmc.leaves.carpet.CarpetCommandPermissions;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class TisRefreshCommand {
    private static final Set<UUID> REFRESHING = ConcurrentHashMap.newKeySet();

    private TisRefreshCommand() {
    }

    public static void register(final CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("refresh")
                .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandRefresh))
                .then(Commands.literal("inventory")
                        .executes(context -> refreshInventories(context.getSource(), List.of(context.getSource().getPlayerOrException())))
                        .then(Commands.argument("players", EntityArgument.players())
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .executes(context -> refreshInventories(context.getSource(), EntityArgument.getPlayers(context, "players")))))
                .then(Commands.literal("chunk")
                        .executes(context -> refresh(context.getSource(), new Selection(true, null, null)))
                        .then(Commands.literal("current").executes(context -> refresh(context.getSource(), new Selection(true, null, null))))
                        .then(Commands.literal("all").executes(context -> refresh(context.getSource(), new Selection(false, null, null))))
                        .then(Commands.literal("inrange").then(Commands.argument("chebyshevDistance", IntegerArgumentType.integer(0))
                                .executes(context -> {
                                    int distance = IntegerArgumentType.getInteger(context, "chebyshevDistance");
                                    return refresh(context.getSource(), new Selection(false, null, distance));
                                })))
                        .then(Commands.literal("at").then(Commands.argument("chunkX", IntegerArgumentType.integer())
                                .then(Commands.argument("chunkZ", IntegerArgumentType.integer()).executes(context -> refresh(context.getSource(),
                                        new Selection(false, new ChunkPos(IntegerArgumentType.getInteger(context, "chunkX"), IntegerArgumentType.getInteger(context, "chunkZ")), null))))))));
    }


    private static int refreshInventories(CommandSourceStack source, Collection<ServerPlayer> players) {
        int count = 0;
        for (ServerPlayer player : List.copyOf(players)) {
            if (player.isRemoved() || player.hasDisconnected()) continue;
            source.getServer().getPlayerList().sendAllPlayerInfo(player);
            player.sendSystemMessage(TisTranslations.translate(TisTranslations.text("command.refresh.inventory.done"), player));
            ++count;
        }
        return count;
    }

    private record Selection(boolean current, ChunkPos selected, Integer distance) {
    }

    private static int refresh(CommandSourceStack source, Selection selection) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        UUID id = player.getUUID();
        if (!REFRESHING.add(id)) {
            source.sendFailure(TisTranslations.translate(TisTranslations.text("command.refresh.chunk.overloaded"), player));
            return 0;
        }
        try {
            var loader = player.moonrise$getChunkLoader();
            if (loader == null || player.isRemoved() || player.hasDisconnected()) return 0;
            ServerLevel world = player.level();
            ChunkPos selected = selection.current() ? player.chunkPosition() : selection.selected();
            var chunks = new ArrayList<ChunkPos>();
            if (selected != null) {
                if (!loader.getSentChunksRaw().contains(selected.pack())) {
                    source.sendFailure(TisTranslations.translate(TisTranslations.text("command.refresh.chunk.too_far"), player));
                    return 0;
                }
                chunks.add(selected);
            } else {
                var watched = player.getLastSectionPos();
                var iterator = loader.getSentChunksRaw().iterator();
                while (iterator.hasNext()) {
                    ChunkPos pos = ChunkPos.unpack(iterator.nextLong());
                    if (selection.distance() == null || Math.max(Math.abs((long) pos.x() - watched.x()),
                            Math.abs((long) pos.z() - watched.z())) <= selection.distance()) chunks.add(pos);
                }
            }
            int count = 0;
            for (ChunkPos pos : chunks) {
                if (player.level() != world || player.isRemoved() || player.hasDisconnected()
                        || player.moonrise$getChunkLoader() != loader) break;
                if (!loader.getSentChunksRaw().contains(pos.pack())) continue;
                var chunk = world.getChunkIfLoaded(pos.x(), pos.z());
                if (chunk == null) continue;
                boolean modify = world.chunkPacketBlockController.shouldModify(player, chunk);
                player.connection.send(new ClientboundLevelChunkWithLightPacket(chunk, world.getLightEngine(), null, null, modify));
                if (io.papermc.paper.event.packet.PlayerChunkLoadEvent.getHandlerList().getRegisteredListeners().length > 0) {
                    new io.papermc.paper.event.packet.PlayerChunkLoadEvent(new org.bukkit.craftbukkit.CraftChunk(chunk),
                            player.getBukkitEntity()).callEvent();
                }
                ++count;
            }
            if (!player.hasDisconnected()) {
                player.sendSystemMessage(TisTranslations.translate(TisTranslations.text("command.refresh.chunk.done", count), player));
            }
            return count;
        } finally {
            REFRESHING.remove(id);
        }
    }
}
