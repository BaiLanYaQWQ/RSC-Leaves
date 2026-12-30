package leavestest;

import net.minecraft.server.MinecraftServer;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.CarpetAsyncCommandResults;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** The full engine completes off the dispatch stack. Waiting on the tick thread would deadlock it. */
final class CompatScarpetTest {
    private CompatScarpetTest() {}

    static void run() {
        CompatScarpetMenuTest.run();
        MinecraftServer server = MinecraftServer.getServer();
        var root = server.getCommands().getDispatcher().getRoot().getChild("script");
        for (String command : new String[]{"run", "load", "load_app", "invoke", "event", "in", "scan", "fill"}) {
            if (root == null || root.getChild(command) == null) throw new AssertionError("Missing /script " + command);
        }
        var reply = new CompletableFuture<Integer>();
        var source = server.createCommandSourceStack().withSuppressedOutput().withCallback((success, result) -> {
            if (!server.isSameThread() || !success || result != 42 || !reply.complete(result)) {
                Bukkit.getLogger().severe("[SCARPET] FAIL invalid or duplicate command callback " + success + ", " + result);
            }
        });
        String expr = Boolean.getBoolean("carpet.testWire") ? "plugin_leavesselftest__next_tick()" : "task_join(task(_() -> 6*7))";
        try (var scope = CarpetAsyncCommandResults.open()) {
            server.getCommands().performPrefixedCommand(source, "script run " + expr);
            if (scope.pendingFutures().isEmpty()) throw new AssertionError("Missing Scarpet continuation");
            CompletableFuture.allOf(scope.completionFuture(), reply).orTimeout(10, TimeUnit.SECONDS).whenComplete((ignored, failure) -> {
                if (failure == null) Bukkit.getLogger().info("[SCARPET] PASS full dispatch, callback on server thread and asynchronous result 42");
                else Bukkit.getLogger().log(java.util.logging.Level.SEVERE, "[SCARPET] FAIL completion", failure);
            });
        }
    }
}
