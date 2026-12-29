package leavestest;

import fun.bm.lophine.api.carpet.CarpetApi;
import fun.bm.lophine.api.carpet.CarpetRuleChangeEvent;
import fun.bm.lophine.api.carpet.CarpetRuleUpdate;
import fun.bm.lophine.api.carpet.ScarpetRegistration;
import fun.bm.lophine.api.carpet.ScarpetValue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.leavesmc.leaves.carpet.CarpetConfigLifecycle;

final class CompatApiTest implements Listener {
    private final Plugin owner;
    private ScarpetRegistration registration;
    private int changes;
    private int leavesEvents;

    CompatApiTest(Plugin owner) {
        this.owner = owner;
    }

    @EventHandler
    public void onChange(CarpetRuleChangeEvent event) {
        if (event.getCause() != CarpetRuleChangeEvent.Cause.API) return;
        check(Bukkit.isPrimaryThread() && owner.getName().equals(event.getPluginName()), "thread and requester");
        check(!event.getRule().value().equals(event.getPreviousRule().value()), "event values");
        changes++;
    }

    @EventHandler
    public void onOriginalEvent(org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent event) {
        if (event.getCause() == org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause.API) leavesEvents++;
    }

    void start() {
        Bukkit.getPluginManager().registerEvents(this, owner);
        var api = CarpetApi.get();
        check(api == Bukkit.getServer().getCarpet(), "service identity");
        var handle = api.registerScarpetFunction(owner, "sample", args -> CompletableFuture.completedFuture(ScarpetValue.Null.INSTANCE));
        check(handle.functionName().equals("plugin_leavesselftest__sample") && handle.isRegistered(), "registration");
        try {
            api.registerScarpetFunction(owner, "sample", args -> null);
            throw new AssertionError("accepted duplicate registration");
        } catch (IllegalArgumentException expected) {}
        handle.close();
        handle.close();
        check(!handle.isRegistered(), "registration released");
        registration = api.registerScarpetFunction(owner, "echo", args -> CompletableFuture.completedFuture(new ScarpetValue.Sequence(args)));
        api.registerScarpetFunction(owner, "next_tick", args -> {
            var result = new CompletableFuture<ScarpetValue>();
            Bukkit.getScheduler().runTask(owner, () -> result.complete(new ScarpetValue.Integer(42)));
            return result;
        });
        CompletableFuture.runAsync(() -> {
            String name = "fakePlayerHeal";
            try {
                var all = api.rules().get(8, TimeUnit.SECONDS);
                check(all.size() == 495 && all.stream().filter(rule -> rule.name().equals("removed") && !rule.available()).count() == 1, "rule inventory");
                try {
                    all.clear();
                    throw new AssertionError("mutable inventory");
                } catch (UnsupportedOperationException expected) {}
                check(api.rule("missing_rule").join().isEmpty(), "unknown rule");
                var initial = api.rule(name).join().orElseThrow();
                boolean old = Boolean.parseBoolean(initial.value());
                String target = Boolean.toString(!old);
                var temp = api.setRule(owner, name, target, false).join();
                check(!temp.persisted() && temp.status() == CarpetRuleUpdate.Status.UPDATED, "temporary change");
                check(CarpetConfigLifecycle.savedValue(name).equals(old), "temporary touched saved value");
                var save = api.setRule(owner, name, target, true).join();
                check(save.persisted() && save.status() == CarpetRuleUpdate.Status.UNCHANGED, "persist same live value");
                check(CarpetConfigLifecycle.savedValue(name).equals(!old), "persistent value");
                var restore = api.setRule(owner, name, initial.value(), true).join();
                check(restore.rule().equals(initial), "restore");
                check(changes == 2 && leavesEvents == 2, "exactly two events on both APIs");
                for (String[] invalid : new String[][]{{name, "invalid"}, {"removed", "false"}, {"experimentalMinecartEnabled", "true"}}) {
                    try {
                        api.setRule(owner, invalid[0], invalid[1], false).join();
                        throw new AssertionError("accepted " + invalid[0]);
                    } catch (CompletionException rejected) {
                        check(rejected.getCause() instanceof IllegalArgumentException, "validation failure " + rejected.getCause());
                    }
                }
                Bukkit.getLogger().info("[API] PASS snapshots, off-thread requests, temporary and saved mutations, both event APIs, validation and registration");
            } catch (Exception failure) {
                throw new CompletionException(failure);
            }
        }).orTimeout(15, TimeUnit.SECONDS).exceptionally(failure -> {
            owner.getLogger().log(java.util.logging.Level.SEVERE, "[API] FAIL", failure);
            return null;
        });
    }

    void disabled() {
        check(registration != null && !registration.isRegistered(), "revocation before onDisable");
        try {
            CarpetApi.get().registerScarpetFunction(owner, "late", args -> null);
            throw new AssertionError("late registration accepted");
        } catch (IllegalStateException expected) {}
        Bukkit.getLogger().info("[API] PASS revocation before plugin disable");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
