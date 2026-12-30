// SPDX-License-Identifier: LGPL-3.0-only
package org.leavesmc.leaves.carpet;

import carpet.script.external.WeakIdentityMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import java.lang.ref.WeakReference;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;

/**
 * A prediction ack cannot pass a block interaction whose actual native result is still pending.
 */
public final class CarpetBlockPredictionFence {
    private static final WeakIdentityMap<ServerGamePacketListenerImpl, State> STATES = new WeakIdentityMap<>();

    private static final class State {
        final TreeMap<Integer, CompletableFuture<?>> pending = new TreeMap<>();
        WeakReference<ServerPlayer> player = new WeakReference<>(null);
        WeakReference<ServerLevel> world = new WeakReference<>(null);

        // ClientLevel owns the prediction sequence; a different level/player is a new epoch.
        // Weak references keep a value in STATES from retaining its weak connection key.
        void ensureOwner(ServerGamePacketListenerImpl connection) {
            if (this.player.get() != connection.player || this.world.get() != connection.player.level()) {
                this.pending.clear();
                this.player = new WeakReference<>(connection.player);
                this.world = new WeakReference<>(connection.player.level());
            }
        }
    }

    private CarpetBlockPredictionFence() {
    }

    /** A fresh client play listener starts its block prediction counter from zero, even within the same level. */
    public static void reset(ServerGamePacketListenerImpl connection) {
        STATES.remove(connection);
    }

    public static void retain(ServerGamePacketListenerImpl connection, int sequence, CompletableFuture<?> actual) {
        if (sequence < 0) throw new IllegalArgumentException("Block prediction sequence must be nonnegative");
        if (actual.isDone()) return;
        State state = STATES.computeIfAbsent(connection, ignored -> new State());
        CompletableFuture<?> retained;
        synchronized (state) {
            state.ensureOwner(connection);
            CompletableFuture<?> previous = state.pending.get(sequence);
            retained = previous == null || previous.isDone() ? actual : CompletableFuture.allOf(previous, actual);
            state.pending.put(sequence, retained);
        }
        var job = retained;
        retained.whenComplete((ignored, failure) -> {
            synchronized (state) {
                state.pending.remove(sequence, job);
            }
        });
    }

    public static int readyThrough(ServerGamePacketListenerImpl connection, int requested) {
        State state = STATES.get(connection);
        if (state == null) return requested;
        synchronized (state) {
            state.ensureOwner(connection);
            return state.pending.isEmpty() || state.pending.firstKey() > requested
                    ? requested : state.pending.firstKey() - 1;
        }
    }

    /** Native continuations on Leaves resume on the server thread. Never load a chunk to send a correction. */
    public static void resyncBlocks(ServerGamePacketListenerImpl connection, ServerLevel world, BlockPos... positions) {
        var player = connection.player;
        if (player.connection != connection || player.level() != world || player.hasDisconnected()) return;
        for (BlockPos position : positions) {
            var state = world.getBlockStateIfLoaded(position);
            if (state == null) continue;
            connection.send(new ClientboundBlockUpdatePacket(position, state));
            if (state.hasBlockEntity()) {
                var blockEntity = world.getBlockEntity(position);
                var packet = blockEntity == null ? null : blockEntity.getUpdatePacket();
                if (packet != null) connection.send(packet);
            }
        }
    }
}
