// Adapted from Lophine 211e647. Keep the published plugin signatures in leaves-api.
package org.leavesmc.leaves.carpet.api;

import carpet.script.CarpetExpression;
import carpet.script.exception.InternalExpressionException;
import carpet.script.external.ScarpetRuntime;
import fun.bm.lophine.api.carpet.CarpetApi;
import fun.bm.lophine.api.carpet.CarpetRule;
import fun.bm.lophine.api.carpet.CarpetRuleChangeEvent;
import fun.bm.lophine.api.carpet.CarpetRuleUpdate;
import fun.bm.lophine.api.carpet.ScarpetFunction;
import fun.bm.lophine.api.carpet.ScarpetRegistration;
import net.minecraft.server.MinecraftServer;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.leavesmc.leaves.carpet.CarpetConfigLifecycle;
import org.leavesmc.leaves.carpet.CarpetRuleChanges;
import org.leavesmc.leaves.carpet.CarpetRuleMetadata;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** A single main-thread queue owns snapshots, file transactions and change notifications. */
public final class LeavesCarpetApi implements CarpetApi {
    private static final ScopedValue<String> OWNER = ScopedValue.newInstance();
    private static volatile LeavesCarpetApi current;
    private final MinecraftServer server;
    private final ScarpetExtensions extensions = new ScarpetExtensions();
    private final CarpetApiTasks tasks;

    private LeavesCarpetApi(MinecraftServer server) {
        this.server = server;
        this.tasks = new CarpetApiTasks(server.processQueue::add);
    }

    public static LeavesCarpetApi get(MinecraftServer server) {
        LeavesCarpetApi api = current;
        if (api != null && api.server == server) return api;
        synchronized (LeavesCarpetApi.class) {
            if (current == null || current.server != server) {
                current = new LeavesCarpetApi(Objects.requireNonNull(server));
            }
            return current;
        }
    }

    public static void enabling(Plugin plugin) {
        get(MinecraftServer.getServer()).extensions.enable(plugin);
    }

    public static void disabling(Plugin plugin) {
        get(MinecraftServer.getServer()).extensions.unregister(plugin, true);
    }

    public static void shutdown() {
        var api = current;
        if (api != null) {
            api.extensions.close();
            api.tasks.close();
        }
    }

    private static String text(Object value) {
        return value instanceof List<?> list
            ? String.join(",", list.stream().map(Object::toString).toList()) : value.toString();
    }

    private static CarpetRule snapshot(String name) {
        return snapshot(name, CarpetRuleRegistry.get(name).value());
    }

    private static CarpetRule snapshot(String name, Object value) {
        var binding = CarpetRuleRegistry.get(name);
        var metadata = CarpetRuleMetadata.get(name);
        return new CarpetRule(name, binding.path(), metadata.project(), binding.field().getType().getSimpleName(), text(value),
            text(binding.defaultValue()), metadata.description(), metadata.categories(), CarpetRuleMetadata.options(name),
            !name.equals("removed") && CarpetRuleRegistry.isAvailable(name), binding.restart());
    }

    public static void changed(String name, Object previous, Object current, Cause cause) {
        if (Objects.equals(previous, current)) return;
        var reason = switch (cause) {
            case API -> CarpetRuleChangeEvent.Cause.API;
            case COMMAND, PROTOCOL -> CarpetRuleChangeEvent.Cause.COMMAND;
            case CONFIGURATION -> CarpetRuleChangeEvent.Cause.CONFIGURATION;
            case RELOAD -> CarpetRuleChangeEvent.Cause.RELOAD;
        };
        String owner = cause == Cause.API && OWNER.isBound() ? OWNER.get() : null;
        Bukkit.getPluginManager().callEvent(new CarpetRuleChangeEvent(
            snapshot(name, previous), snapshot(name, current), reason, owner));
    }

    @Override
    public CompletableFuture<List<CarpetRule>> rules() {
        return tasks.submit(() -> CarpetRuleRegistry.names().stream().map(LeavesCarpetApi::snapshot).toList());
    }

    @Override
    public CompletableFuture<Optional<CarpetRule>> rule(String name) {
        Objects.requireNonNull(name, "name");
        return tasks.submit(() -> CarpetRuleRegistry.names().contains(name) ? Optional.of(snapshot(name)) : Optional.empty());
    }

    @Override
    public CompletableFuture<CarpetRuleUpdate> setRule(Plugin owner, String name, String value, boolean persist) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        try {
            extensions.checkOwner(owner);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        return tasks.submit(() -> {
            extensions.checkOwner(owner);
            var binding = CarpetRuleRegistry.get(name);
            var old = binding.value();
            ScopedValue.where(OWNER, owner.getName()).run(() -> CarpetRuleChanges.changeFromApi(name, value, persist));
            var status = binding.restart() && !binding.value().equals(CarpetConfigLifecycle.savedValue(name))
                ? CarpetRuleUpdate.Status.SAVED_FOR_RESTART
                : !old.equals(binding.value()) ? CarpetRuleUpdate.Status.UPDATED : CarpetRuleUpdate.Status.UNCHANGED;
            return new CarpetRuleUpdate(snapshot(name), value, status, persist);
        });
    }

    @Override
    public ScarpetRegistration registerScarpetFunction(Plugin owner, String name, ScarpetFunction function) {
        return extensions.register(owner, Objects.requireNonNull(name, "name"), function);
    }

    @Override
    public void unregisterScarpetFunctions(Plugin owner) {
        extensions.unregister(Objects.requireNonNull(owner, "owner"), false);
    }

    public static void attach(MinecraftServer server, CarpetExpression expression) {
        for (var entry : get(server).extensions.snapshot()) {
            if (expression.getExpr().getFunctionNames().contains(entry.functionName())) {
                throw new InternalExpressionException("Scarpet extension name conflict: " + entry.functionName());
            }
            expression.getExpr().addImpureFunction(entry.functionName(), arguments -> {
                if (!ScarpetRuntime.of(server).isInterpreterThread()) {
                    throw new InternalExpressionException("Plugin Scarpet functions require the interpreter thread");
                }
                var result = entry.invoke(new ScarpetValues().arguments(arguments));
                try {
                    return new ScarpetValues().nativeValue(ScarpetRuntime.await(result));
                } catch (RuntimeException failure) {
                    throw new InternalExpressionException("Scarpet extension " + entry.functionName() + " failed: " + failure);
                }
            });
        }
    }
}
