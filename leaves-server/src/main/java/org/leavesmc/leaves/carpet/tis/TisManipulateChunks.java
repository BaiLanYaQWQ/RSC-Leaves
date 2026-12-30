// SPDX-License-Identifier: LGPL-3.0-or-later
// Server adaptation of Carpet TIS Addition revision 62c3cb6fff26cd9c4e12aa616b403c184a4a6ca0.
package org.leavesmc.leaves.carpet.tis;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import ca.spottedleaf.concurrentutil.util.Priority;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.LongSummaryStatistics;
import java.util.function.Consumer;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public final class TisManipulateChunks {
    // Only the server thread mutates batches. Light workers publish a result back to that thread.
    private static final List<Batch> RUNNING = new ArrayList<>();

    private enum Action {ERASE, RELIGHT, QUERY, SET, ADD}

    private TisManipulateChunks() {
    }

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return literal("chunk")
                .then(range(literal("erase"), Action.ERASE))
                .then(range(literal("relight").then(literal("abort").executes(c -> abort(c.getSource()))), Action.RELIGHT))
                .then(literal("inhabitedTime").then(range(literal("query"), Action.QUERY))
                        .then(literal("set").then(range(argument("ticks", LongArgumentType.longArg(0)), Action.SET)))
                        .then(literal("add").then(range(argument("deltaTicks", LongArgumentType.longArg()), Action.ADD))));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> range(ArgumentBuilder<CommandSourceStack, ?> root, Action action) {
        root.executes(c -> {
            TisManipulateCommand.feedback(c.getSource(), "This operation changes chunk state. Choose current,"
                    + " square/chebyshev/circle/euclidean <radius0..32>, or at <chunkX> <chunkZ>");
            return 0;
        });
        root.then(literal("current").executes(c -> operate(c, action, selection(c.getSource(), 0, false), false)));
        for (String name : List.of("square", "chebyshev", "circle", "euclidean")) {
            boolean circle = "circle".equals(name) || "euclidean".equals(name);
            root.then(literal(name).then(argument("radius", IntegerArgumentType.integer(0, 32)).executes(c ->
                    operate(c, action, selection(c.getSource(), IntegerArgumentType.getInteger(c, "radius"), circle), false))));
        }
        root.then(literal("at").then(argument("chunkX", IntegerArgumentType.integer()).then(argument("chunkZ", IntegerArgumentType.integer())
                .executes(c -> operate(c, action, List.of(new ChunkPos(IntegerArgumentType.getInteger(c, "chunkX"),
                        IntegerArgumentType.getInteger(c, "chunkZ"))), true)))));
        return root;
    }

    private static List<ChunkPos> selection(CommandSourceStack source, int radius, boolean circle) {
        ChunkPos center = ChunkPos.containing(BlockPos.containing(source.getPosition()));
        List<ChunkPos> result = new ArrayList<>();
        for (int dz = -radius; dz <= radius; ++dz)
            for (int dx = -radius; dx <= radius; ++dx)
                if (!circle || dx * dx + dz * dz <= radius * radius)
                    result.add(new ChunkPos(center.x() + dx, center.z() + dz));
        return result;
    }

    private static int operate(CommandContext<CommandSourceStack> context, Action action, List<ChunkPos> chunks, boolean loadedOnly) {
        CommandSourceStack source = context.getSource();
        for (ChunkPos pos : chunks) {
            long x = (long) pos.x() * 16, z = (long) pos.z() * 16;
            if (x < Integer.MIN_VALUE || x > Integer.MAX_VALUE || z < Integer.MIN_VALUE || z > Integer.MAX_VALUE
                    || !net.minecraft.world.level.Level.isInSpawnableBounds(new BlockPos((int) x, 0, (int) z))) {
                TisManipulateCommand.feedback(source, "Chunk is outside world bounds");
                return 0;
            }
        }
        long value = action == Action.SET ? LongArgumentType.getLong(context, "ticks") : action == Action.ADD
                ? LongArgumentType.getLong(context, "deltaTicks") : 0L;
        if ((action == Action.ERASE || action == Action.RELIGHT)
                && RUNNING.stream().anyMatch(batch -> batch.action == action)) {
            TisManipulateCommand.feedback(source, "This chunk operation is already running");
            return 0;
        }
        Batch batch = new Batch(source, action, chunks, loadedOnly, value);
        RUNNING.add(batch);
        TisManipulateCommand.feedback(source, "Starting " + action.name().toLowerCase(Locale.ROOT) + " for " + chunks.size() + " chunks");
        batch.step();
        return batch.failure != null ? 0 : chunks.size();
    }

    private static int abort(CommandSourceStack source) {
        for (Batch batch : RUNNING) {
            if (batch.action != Action.RELIGHT) continue;
            batch.cancelled = true;
            TisManipulateCommand.feedback(source, "Relight will stop once accepted work completes");
            return 1;
        }
        TisManipulateCommand.feedback(source, "No chunk relight is running");
        return 0;
    }

    static void tick(MinecraftServer server) {
        for (var batch : List.copyOf(RUNNING)) {
            if (server.getLevel(batch.world.dimension()) != batch.world) {
                batch.closed = true;
                RUNNING.remove(batch);
            } else batch.step();
        }
    }

    static void reset() {
        for (Batch batch : RUNNING) batch.closed = true;
        RUNNING.clear();
    }

    static void request(ServerLevel world, ChunkPos position, Consumer<LevelChunk> onLoad) {
        world.moonrise$getChunkTaskScheduler().scheduleChunkLoad(position.x(), position.z(), ChunkStatus.FULL, true,
                Priority.NORMAL, chunk -> {
                    if (world.getServer().isSameThread()) {
                        onLoad.accept(chunk instanceof LevelChunk full ? full : null);
                    } else {
                        world.getServer().execute(() -> onLoad.accept(world.getChunkIfLoaded(position.x(), position.z())));
                    }
                });
    }

    private static final class Batch {
        final CommandSourceStack source;
        final ServerLevel world;
        final Action action;
        final List<ChunkPos> chunks;
        final boolean loadedOnly;
        final long value;
        final long started = System.nanoTime();
        final long[] erased = new long[5];
        final LongSummaryStatistics inhabited = new LongSummaryStatistics();
        int next, active, completed;
        boolean cancelled, closed;
        Throwable failure;
        long lastProgress = started;

        Batch(CommandSourceStack source, Action action, List<ChunkPos> chunks, boolean loadedOnly, long value) {
            this.source = source;
            this.world = source.getLevel();
            this.action = action;
            this.chunks = List.copyOf(chunks);
            this.loadedOnly = loadedOnly;
            this.value = value;
        }

        void step() {
            if (closed) return;
            int budget = action == Action.ERASE || action == Action.RELIGHT ? 5 : 64;
            while (!cancelled && failure == null && active < 5 && next < chunks.size() && budget-- > 0) {
                ChunkPos pos = chunks.get(next++);
                ++active;
                try {
                    LevelChunk chunk = world.getChunkIfLoaded(pos.x(), pos.z());
                    if (chunk != null || loadedOnly) apply(pos, chunk);
                    else request(world, pos, loaded -> apply(pos, loaded));
                } catch (RuntimeException error) {
                    finish(error);
                }
            }
            if (active == 0 && (cancelled || failure != null || next == chunks.size())) {
                closed = true;
                RUNNING.remove(this);
                report();
            } else if (System.nanoTime() - lastProgress > 3_000_000_000L) {
                lastProgress = System.nanoTime();
                TisManipulateCommand.feedback(source, "Processed " + completed + "/" + chunks.size() + " chunks");
            }
        }

        private void apply(ChunkPos pos, LevelChunk chunk) {
            if (closed || failure != null || cancelled) {
                --active;
                return;
            }
            try {
                if (chunk == null || world.getChunkIfLoaded(pos.x(), pos.z()) != chunk)
                    throw new IllegalStateException("Chunk is not loaded: " + pos);
                if (action == Action.QUERY || action == Action.SET || action == Action.ADD) {
                    if (action == Action.SET) chunk.setInhabitedTime(value);
                    if (action == Action.ADD) {
                        long old = chunk.getInhabitedTime();
                        chunk.setInhabitedTime(value > 0 && old > Long.MAX_VALUE - value ? Long.MAX_VALUE : Math.max(0L, old + value));
                    }
                    if (action != Action.QUERY) chunk.markUnsaved();
                    inhabited.accept(chunk.getInhabitedTime());
                    finish(null);
                    return;
                }
                if (action == Action.ERASE) {
                    int[] removed = chunk.carpetEraseContents();
                    for (int i = 0; i < removed.length; ++i) erased[i] += removed[i];
                    refreshViewers(world, chunk);
                }
                TisChunkRelighter.submit(world, chunk, action == Action.ERASE).whenCompleteAsync((ignored, error) -> {
                    if (closed) return;
                    try {
                        if (error == null && world.getChunkIfLoaded(pos.x(), pos.z()) == chunk) refreshViewers(world, chunk);
                        finish(error);
                    } catch (RuntimeException sendError) {
                        finish(sendError);
                    }
                }, world.getServer());
            } catch (RuntimeException error) {
                finish(error);
            }
        }

        private void finish(Throwable error) {
            --active;
            if (error == null) ++completed;
            else if (failure == null) failure = error;
        }

        void report() {
            String status = failure != null ? "failed: " + failure.getMessage() : cancelled ? "aborted" : "done";
            TisManipulateCommand.feedback(source, String.format(Locale.ROOT, "%s %s: %d/%d chunks in %.2f seconds",
                    action.name().toLowerCase(Locale.ROOT), status, completed, chunks.size(), (System.nanoTime() - started) / 1e9));
            if (action == Action.ERASE) TisManipulateCommand.feedback(source, "Erased entities=" + erased[0]
                    + ", block entities=" + erased[1] + ", scheduled ticks=" + erased[2]
                    + ", block events=" + erased[3] + ", chunk sections=" + erased[4]);
            if (inhabited.getCount() != 0) {
                TisManipulateCommand.feedback(source, "Inhabited time ticks: min=" + inhabited.getMin() + ", max=" + inhabited.getMax()
                        + ", average=" + (long) inhabited.getAverage());
            }
        }
    }

    private static void refreshViewers(ServerLevel world, LevelChunk chunk) {
        var pos = chunk.getPos();
        for (ServerPlayer player : List.copyOf(world.getChunkSource().chunkMap.getPlayers(pos, false))) {
            var loader = player.moonrise$getChunkLoader();
            if (player.level() != world || player.hasDisconnected() || player.isRemoved()
                    || loader == null || !loader.getSentChunksRaw().contains(pos.pack())) continue;
            boolean modify = world.chunkPacketBlockController.shouldModify(player, chunk);
            player.connection.send(new ClientboundLevelChunkWithLightPacket(chunk, world.getLightEngine(), null, null, modify));
        }
    }
}
