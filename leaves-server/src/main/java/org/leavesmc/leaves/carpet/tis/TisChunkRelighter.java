// SPDX-License-Identifier: LGPL-3.0-or-later
package org.leavesmc.leaves.carpet.tis;

import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler;
import ca.spottedleaf.moonrise.patches.starlight.light.SWMRNibbleArray;
import ca.spottedleaf.moonrise.patches.starlight.light.StarLightInterface;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Starlight owns the affected radius until the worker publishes and releases its ticket. */
final class TisChunkRelighter {
    private TisChunkRelighter() {}

    static CompletableFuture<Void> submit(ServerLevel world, LevelChunk chunk, boolean erase) {
        var scheduler = world.moonrise$getChunkTaskScheduler();
        var pos = chunk.getPos();
        var result = new CompletableFuture<Void>();
        if (!chunk.isLightCorrect() || !chunk.getPersistedStatus().isOrAfter(ChunkStatus.LIGHT)) {
            return CompletableFuture.failedFuture(new IllegalStateException("Cannot relight " + pos));
        }
        long id = ChunkTaskScheduler.getNextChunkRelightId();
        var claimed = new AtomicBoolean();
        scheduler.chunkHolderManager.addTicketAtLevel(ChunkTaskScheduler.CHUNK_RELIGHT, pos, StarLightInterface.LIGHT_TICKET_LEVEL, id);
        Runnable release = () -> scheduler.chunkHolderManager.removeTicketAtLevel(
                ChunkTaskScheduler.CHUNK_RELIGHT, pos, StarLightInterface.LIGHT_TICKET_LEVEL, id);
        try {
            var task = scheduler.radiusAwareScheduler.createTask(pos.x() - 1, pos.z() - 1, pos.x() + 1, pos.z() + 1, () -> {
                if (!claimed.compareAndSet(false, true)) return;
                Throwable error = null;
                try {
                    var view = world.getChunkSource().getChunkForLighting(pos.x(), pos.z());
                    if (view != chunk && !(view instanceof net.minecraft.world.level.chunk.ImposterProtoChunk proxy
                            && proxy.getWrapped() == chunk)) {
                        throw new IllegalStateException("Lost lighting chunk " + pos);
                    }
                    if (erase && Arrays.stream(chunk.getSections()).allMatch(section -> section.hasOnlyAir())) {
                        chunk.starlight$setBlockNibbles(filled(chunk.starlight$getBlockNibbles().length, false));
                        if (world.dimensionType().hasSkyLight())
                            chunk.starlight$setSkyNibbles(filled(chunk.starlight$getSkyNibbles().length, true));
                        boolean[] empty = new boolean[chunk.getSections().length];
                        Arrays.fill(empty, true);
                        chunk.starlight$setBlockEmptinessMap(empty.clone());
                        chunk.starlight$setSkyEmptinessMap(empty);
                    } else {
                        int[] count = {0};
                        world.getChunkSource().getLightEngine().starlight$getLightEngine().relightChunks(
                                Collections.singleton(pos), null, n -> count[0] = n);
                        if (count[0] == 0) throw new IllegalStateException("No chunks were relit for " + pos);
                    }
                } catch (Throwable failure) {
                    error = failure;
                }
                try {
                    release.run();
                } catch (Throwable failure) {
                    if (error == null) error = failure;
                    else error.addSuppressed(failure);
                }
                if (error == null) result.complete(null);
                else result.completeExceptionally(error);
            });
            if (!task.queue()) throw new RejectedExecutionException("Relight worker rejected");
        } catch (Throwable failure) {
            if (claimed.compareAndSet(false, true)) {
                try {
                    release.run();
                } catch (Throwable cleanup) {
                    failure.addSuppressed(cleanup);
                }
                result.completeExceptionally(failure);
            }
        }
        return result;
    }

    private static SWMRNibbleArray[] filled(int size, boolean sky) {
        var arrays = new SWMRNibbleArray[size];
        for (int i = 0; i < size; ++i) {
            var nibble = new SWMRNibbleArray();
            if (sky) nibble.setFull();
            else nibble.setZero();
            nibble.updateVisible();
            arrays[i] = nibble;
        }
        return arrays;
    }
}
