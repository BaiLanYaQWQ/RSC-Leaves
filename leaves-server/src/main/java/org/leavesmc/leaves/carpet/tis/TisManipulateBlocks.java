// SPDX-License-Identifier: LGPL-3.0-or-later
// Server adaptation of Carpet TIS Addition revision 62c3cb6fff26cd9c4e12aa616b403c184a4a6ca0.
package org.leavesmc.leaves.carpet.tis;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class TisManipulateBlocks {
    private TisManipulateBlocks() {
    }

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        var execute = literal("execute").then(literal("block_event").then(argument("type", IntegerArgumentType.integer())
                .then(argument("data", IntegerArgumentType.integer()).executes(c -> run(c, "block_event")))));
        for (String name : List.of("tile_tick", "random_tick", "precipitation_tick"))
            execute.then(literal(name).executes(c -> run(c, name)));
        var emit = literal("emit");
        for (String name : List.of("block_update", "state_update", "light_update"))
            emit.then(literal(name).executes(c -> run(c, name)));
        return literal("block").then(argument("from", BlockPosArgument.blockPos())
                .then(argument("to", BlockPosArgument.blockPos()).then(execute).then(emit)));
    }

    private static int run(CommandContext<CommandSourceStack> context, String action) {
        CommandSourceStack source = context.getSource();
        BlockPos from = BlockPosArgument.getBlockPos(context, "from"), to = BlockPosArgument.getBlockPos(context, "to");
        int type = "block_event".equals(action) ? IntegerArgumentType.getInteger(context, "type") : 0;
        int data = "block_event".equals(action) ? IntegerArgumentType.getInteger(context, "data") : 0;
        long x = Math.abs((long) from.getX() - to.getX()) + 1L;
        long y = Math.abs((long) from.getY() - to.getY()) + 1L;
        long z = Math.abs((long) from.getZ() - to.getZ()) + 1L;
        long limit = Math.max(1, GeneralCompatConfig.manipulateBlockLimit);
        if (x > limit || y > limit / x || z > limit / (x * y)) {
            TisManipulateCommand.feedback(source, "Block volume exceeds manipulateBlockLimit=" + limit);
            return 0;
        }
        if (!net.minecraft.world.level.Level.isInSpawnableBounds(from) || !net.minecraft.world.level.Level.isInSpawnableBounds(to)) {
            TisManipulateCommand.feedback(source, "Position is outside world bounds");
            return 0;
        }
        BoundingBox bounds = BoundingBox.fromCorners(from, to);
        int volume = (int) (x * y * z);
        Batch batch = new Batch(source, bounds, action, type, data);
        batch.step();
        if (!batch.done) PENDING.add(batch);
        return batch.failed ? 0 : volume;
    }

    private static final List<Batch> PENDING = new ArrayList<>();

    // Large commands yield between batches. No server tick waits on an asynchronous chunk future.
    private static final class Batch {
        final CommandSourceStack source;
        final ServerLevel level;
        final Iterator<BlockPos> positions;
        final String action;
        final int type;
        final int data;
        int completed;
        boolean loading;
        boolean done;
        boolean failed;
        BlockPos pending;

        Batch(CommandSourceStack source, BoundingBox bounds, String action, int type, int data) {
            this.source = source;
            this.level = source.getLevel();
            this.action = action;
            this.type = type;
            this.data = data;
            this.positions = BlockPos.betweenClosed(bounds.minX(), bounds.minY(), bounds.minZ(),
                    bounds.maxX(), bounds.maxY(), bounds.maxZ()).iterator();
        }

        void step() {
            if (done || loading) return;
            for (int budget = 4096; budget > 0 && (pending != null || positions.hasNext()); --budget) {
                if (pending == null) pending = positions.next().immutable();
                if (level.getChunkIfLoaded(pending) == null) {
                    loading = true;
                    TisManipulateChunks.request(level, net.minecraft.world.level.ChunkPos.containing(pending), chunk -> {
                        loading = false;
                        if (!done && chunk == null) fail("could not load chunk at " + pending.toShortString());
                    });
                    return;
                }
                apply(level, pending, action, type, data);
                pending = null;
                ++completed;
            }
            if (pending == null && !positions.hasNext()) {
                done = true;
                TisManipulateCommand.feedback(source, action + " blocks: " + completed);
            }
        }

        void fail(String reason) {
            done = failed = true;
            source.sendFailure(net.minecraft.network.chat.Component.literal(action + " failed after " + completed + " blocks: " + reason));
        }
    }

    static void tick(MinecraftServer server) {
        for (Batch batch : List.copyOf(PENDING)) {
            if (server.getLevel(batch.level.dimension()) != batch.level) {
                batch.done = true;
            } else {
                try {
                    batch.step();
                } catch (org.leavesmc.leaves.util.UpdateSuppressionException suppressed) {
                    suppressed.consume();
                    batch.fail(suppressed.getMessage());
                } catch (RuntimeException failure) {
                    batch.fail(failure.getMessage());
                }
            }
            if (batch.done) PENDING.remove(batch);
        }
    }

    static void reset() {
        for (Batch batch : PENDING) batch.done = true;
        PENDING.clear();
    }

    static int clearTicks(CommandSourceStack source, BoundingBox bounds) {
        ServerLevel level = source.getLevel();
        if (!net.minecraft.world.level.Level.isInSpawnableBounds(new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()))) {
            TisManipulateCommand.feedback(source, "Position is outside world bounds");
            return 0;
        }
        for (int x = bounds.minX() >> 4; x <= bounds.maxX() >> 4; x++) {
            for (int z = bounds.minZ() >> 4; z <= bounds.maxZ() >> 4; z++) level.getChunk(x, z);
        }
        int before = level.getBlockTicks().count() + level.getFluidTicks().count();
        level.getBlockTicks().clearArea(bounds);
        level.getFluidTicks().clearArea(bounds);
        int removed = before - level.getBlockTicks().count() - level.getFluidTicks().count();
        TisManipulateCommand.feedback(source, "Removed scheduled block/fluid ticks: " + removed);
        return removed;
    }

    private static void apply(ServerLevel level, BlockPos pos, String action, int type, int data) {
        var state = level.getBlockState(pos);
        switch (action) {
            case "block_event" -> {
                state.triggerEvent(level, pos, type, data);
                level.getServer().getPlayerList().broadcast(null, pos.getX(), pos.getY(), pos.getZ(),
                        Math.max(0.0, GeneralCompatConfig.blockEventPacketRange), level.dimension(),
                        new ClientboundBlockEventPacket(pos, state.getBlock(), type, data));
            }
            case "tile_tick" -> {
                state.tick(level, pos, level.getRandom());
                level.getFluidState(pos).tick(level, pos, state);
            }
            case "random_tick" -> {
                state.randomTick(level, pos, level.getRandom());
                level.getFluidState(pos).randomTick(level, pos, level.getRandom());
            }
            case "precipitation_tick" -> {
                Biome biome = level.getBiome(pos.above()).value();
                Biome.Precipitation precipitation = biome.getPrecipitationAt(pos, level.getSeaLevel());
                if (precipitation != Biome.Precipitation.NONE)
                    state.getBlock().handlePrecipitation(state, level, pos, precipitation);
            }
            case "block_update" -> {
                level.updateNeighborsAt(pos, state.getBlock());
                if (state.hasAnalogOutputSignal()) level.updateNeighbourForOutputSignal(pos, state.getBlock());
            }
            case "state_update" -> {
                state.updateNeighbourShapes(level, pos, 2, 512);
                state.updateIndirectNeighbourShapes(level, pos, 2, 512);
            }
            case "light_update" -> level.getChunkSource().getLightEngine().checkBlock(pos);
            default -> throw new IllegalArgumentException(action);
        }
    }
}
