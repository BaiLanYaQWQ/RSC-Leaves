// SPDX-License-Identifier: MIT
package org.leavesmc.leaves.carpet;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.execution.ExecutionContext;
import net.minecraft.server.MinecraftServer;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keep a native function's queue and return frame alive while a Carpet command awaits its actual result.
 */
public final class CarpetCommandContextContinuations {
    private static final Map<ExecutionContext<?>, MinecraftServer> ACTIVE = new ConcurrentHashMap<>();

    private CarpetCommandContextContinuations() {
    }

    public static void configure(CommandSourceStack source, ExecutionContext<?> context, Runnable resume) {
        var owner = source.getEntity();
        var restore = carpet.script.external.ScarpetRuntime.captureNativeFunction((Runnable action) -> {
            action.run();
            return null;
        });
        context.carpetConfigureContinuation(action -> source.getServer().execute(() -> {
            if (owner != null && owner.isRemoved()) {
                context.carpetFail(new IllegalStateException("Carpet command source was removed"));
                return;
            }
            restore.apply(action);
        }), resume);
        var actual = context.carpetCompletion();
        carpet.script.external.ScarpetNativeWork.record(actual);
        var server = source.getServer();
        if (server != null) {
            ACTIVE.put(context, server);
            carpet.script.external.ScarpetNativeWork.trackNative(server, actual);
        }
        actual.whenComplete((result, failure) -> ACTIVE.remove(context));
        CarpetAsyncCommandResults.trackContext(actual);
    }

    public static void shutdown(MinecraftServer server) {
        for (var entry : List.copyOf(ACTIVE.entrySet()))
            if (entry.getValue() == server)
                entry.getKey().carpetFail(new IllegalStateException("Server stopped during native command context"));
    }
}
