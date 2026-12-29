// SPDX-License-Identifier: MIT
package org.leavesmc.leaves.carpet.ams;

import carpet.script.external.ScarpetNativeWork;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Complete actual AMS command bodies, their file receipts and every actual recipient child.
 */
public final class AmsNativeCommandEffects {
    private static final ThreadLocal<Sequence> SEQUENCE = new ThreadLocal<>();

    private static final class Sequence {
        CompletableFuture<?> last = CompletableFuture.completedFuture(null);
    }

    private AmsNativeCommandEffects() {
    }

    private static <T> T value(Supplier<T> body) {
        T actual = body.get();
        if (actual instanceof CompletableFuture<?> work) ScarpetNativeWork.record(work);
        return actual;
    }

    private static <T> CompletableFuture<T> protectedValue(MinecraftServer server, Supplier<CompletableFuture<T>> body) {
        var actual = new CompletableFuture<T>() {
            @Override
            public boolean cancel(boolean interrupt) {
                return false;
            }
        };
        ScarpetNativeWork.record(actual);
        if (server != null) ScarpetNativeWork.trackNative(server, actual);
        try {
            var work = body.get();
            ScarpetNativeWork.aliasDependency(actual, work);
            work.whenComplete((result, failure) -> {
                if (failure == null) actual.complete(result);
                else actual.completeExceptionally(failure);
            });
        } catch (Throwable failure) {
            actual.completeExceptionally(failure);
        }
        return actual;
    }

    public static <T> CompletableFuture<T> nativeReceipt(MinecraftServer server, Supplier<CompletableFuture<T>> body) {
        return protectedValue(server, body);
    }

    public static <T> CompletableFuture<T> world(net.minecraft.server.level.ServerLevel world, net.minecraft.core.BlockPos position, Supplier<T> body) {
        return global(world.getServer(), body);
    }

    public static int command(CommandContext<CommandSourceStack> context, Command<CommandSourceStack> nativeBody) {
        var source = context.getSource();
        return AmsNativeCommandEffects.command(source, 1, () -> source(source, () -> {
            Sequence previous = SEQUENCE.get(), sequence = new Sequence();
            SEQUENCE.set(sequence);
            try {
                return nativeBody.run(context);
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException failure) {
                throw new java.util.concurrent.CompletionException(failure);
            } finally {
                ScarpetNativeWork.record(sequence.last);
                SEQUENCE.set(previous);
            }
        }));
    }

    /**
     * A source save's actual receipt fences subsequent messages and refresh/packet effects.
     */
    public static void receipt(CompletableFuture<?> actual) {
        Sequence sequence = SEQUENCE.get();
        if (sequence != null) sequence.last = then(sequence.last, ignored -> actual);
        ScarpetNativeWork.record(actual);
    }

    public static void effect(Supplier<CompletableFuture<?>> body) {
        Sequence sequence = SEQUENCE.get();
        if (sequence == null) {
            ScarpetNativeWork.record(body.get());
            return;
        }
        sequence.last = then(sequence.last, ignored -> body.get());
    }

    public static void reply(CommandSourceStack source, Runnable body) {
        Sequence sequence = SEQUENCE.get();
        if (sequence == null) {
            ScarpetNativeWork.record(source(source, () -> {
                body.run();
                return (Void) null;
            }));
            return;
        }
        sequence.last = then(sequence.last, ignored -> source(source, () -> {
            body.run();
            return (Void) null;
        }));
    }

    public static <T> CompletableFuture<T> source(CommandSourceStack source, Supplier<T> body) {
        return global(source.getServer(), body);
    }

    public static <T> CompletableFuture<T> global(MinecraftServer server, Supplier<T> body) {
        return protectedValue(server, () -> {
            var captured = carpet.script.external.ScarpetRuntime.captureNativeContinuation(() -> value(body));
            if (server.isSameThread()) return CompletableFuture.completedFuture(captured.get());
            return server.submit(captured);
        });
    }

    public static <T> CompletableFuture<T> owned(ServerPlayer player, Supplier<T> body) {
        return global(player.level().getServer(), () -> {
            if (player.isRemoved()) throw new IllegalStateException("AMS player is no longer online");
            return body.get();
        });
    }

    public static CompletableFuture<Void> packet(ServerPlayer player, net.minecraft.network.protocol.Packet<?> packet) {
        return owned(player, () -> {
            player.connection.send(packet);
            return null;
        });
    }

    public static <T, R> CompletableFuture<R> then(CompletableFuture<T> before, Function<T, CompletableFuture<R>> after) {
        return before.thenCompose(carpet.script.external.ScarpetRuntime.captureNativeFunction(after));
    }

    public static CompletableFuture<Void> broadcast(MinecraftServer server, Consumer<ServerPlayer> body) {
        return global(server, () -> {
            List.copyOf(server.getPlayerList().getPlayers()).forEach(body);
            return null;
        });
    }

    public static <T> CompletableFuture<T> file(MinecraftServer server, Supplier<T> body) {
        return protectedValue(server, () -> CompletableFuture.supplyAsync(
                carpet.script.external.ScarpetRuntime.captureNativeContinuation(body), net.minecraft.util.Util.ioPool()));
    }

    public static CompletableFuture<Boolean> teleport(ServerPlayer player, org.bukkit.Location target, Runnable arrived) {
        return then(owned(player, () -> player.getBukkitEntity().teleportAsync(target,
                org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.COMMAND)), notice ->
                then(notice, ok -> owned(player, () -> {
                    if (ok) arrived.run();
                    return ok;
                })));
    }

    public static void broadcastMessage(MinecraftServer server, net.minecraft.network.chat.Component message) {
        server.getPlayerList().broadcastSystemMessage(message, false);
    }

    public static void send(CommandSourceStack source, List<net.minecraft.network.chat.Component> messages) {
        for (var message : messages) source.sendSuccess(() -> message, false);
    }

    public static CompletableFuture<Void> sendAsync(CommandSourceStack source, List<? extends net.minecraft.network.chat.Component> messages) {
        return source(source, () -> {
            messages.forEach(message -> source.sendSuccess(() -> message, false));
            return null;
        });
    }

    public static CompletableFuture<Void> sendAsync(ServerPlayer player, List<? extends net.minecraft.network.chat.Component> messages) {
        return owned(player, () -> {
            messages.forEach(player::sendSystemMessage);
            return null;
        });
    }

    public static CompletableFuture<Void> broadcastMessageAsync(MinecraftServer server, net.minecraft.network.chat.Component message) {
        return global(server, () -> {
            broadcastMessage(server, message);
            return null;
        });
    }

    private static void commandFailure(CommandSourceStack source, Throwable problem) {
        while (problem instanceof java.util.concurrent.CompletionException && problem.getCause() != null)
            problem = problem.getCause();
        source.sendFailure(net.minecraft.network.chat.Component.literal(
                problem instanceof com.mojang.brigadier.exceptions.CommandSyntaxException ? problem.getMessage() : "AMS command failed"));
        if (!(problem instanceof com.mojang.brigadier.exceptions.CommandSyntaxException))
            org.leavesmc.leaves.LeavesLogger.LOGGER.warn("AMS command failed", problem);
    }

    public static int command(CommandSourceStack source, int immediate, Supplier<CompletableFuture<Integer>> body) {
        var future = protectedValue(source.getServer(), body);
        if (future.isDone()) {
            try {
                return future.join();
            } catch (RuntimeException problem) {
                commandFailure(source, problem);
                return 0;
            }
        }
        var completed = org.leavesmc.leaves.carpet.CarpetAsyncCommandResults.defer(source);
        future.whenComplete((result, failure) -> source.getServer().execute(() -> {
            if (failure != null) commandFailure(source, failure);
            completed.complete(failure == null, failure == null ? result : 0);
        }));
        return immediate;
    }

    public static <T> CompletableFuture<Void> sequence(MinecraftServer server, Iterator<T> values, Function<T, CompletableFuture<?>> operation) {
        return protectedValue(server, () -> {
            var done = new CompletableFuture<Void>();
            ScarpetNativeWork.record(done);
            var captured = carpet.script.external.ScarpetRuntime.captureNativeFunction(operation);
            class Pump {
                final java.util.concurrent.atomic.AtomicInteger running = new java.util.concurrent.atomic.AtomicInteger();
                CompletableFuture<?> current;

                void run() {
                    if (running.getAndIncrement() != 0) return;
                    do {
                        try {
                            while (!done.isDone()) {
                                if (current == null) {
                                    if (!values.hasNext()) {
                                        done.complete(null);
                                        break;
                                    }
                                    current = java.util.Objects.requireNonNull(captured.apply(values.next()));
                                    ScarpetNativeWork.record(current);
                                    if (!current.isDone())
                                        current.whenComplete(carpet.script.external.ScarpetRuntime.captureNativeConsumer((value, failure) -> run()));
                                }
                                if (!current.isDone()) break;
                                current.join(); // Only inspect an already completed phase; never wait an owner.
                                current = null;
                            }
                        } catch (Throwable failure) {
                            done.completeExceptionally(failure);
                        }
                    } while (running.decrementAndGet() != 0);
                }
            }
            new Pump().run();
            return done;
        });
    }

    public static CompletableFuture<Void> pause(MinecraftServer server, long millis) {
        var actual = new CompletableFuture<Void>() {
            @Override
            public boolean cancel(boolean interrupt) {
                return false;
            }
        };
        ScarpetNativeWork.record(actual);
        ScarpetNativeWork.trackNative(server, actual);
        CompletableFuture.delayedExecutor(millis, java.util.concurrent.TimeUnit.MILLISECONDS).execute(() -> actual.complete(null));
        return actual;
    }
}
