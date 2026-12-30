package leavestest;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.leavesmc.leaves.carpet.CarpetRuleChanges;

/** An empty local server with a one-second pause threshold. Heartbeats run even when worlds pause. */
public final class CompatRuleClockTest extends JavaPlugin {
    private final List<String> failures = new ArrayList<>();
    private DedicatedServer server;
    private ServerLevel nether;
    private boolean previousDisable;
    private BukkitTask timer;
    private int beat, start, held, checks;
    private long clock;
    private boolean queued, observed;

    @Override public void onEnable() {
        if (!Boolean.getBoolean("carpet.test.clock") || !Files.isRegularFile(Path.of("clock-test-only"))) return;
        server = (DedicatedServer) MinecraftServer.getServer();
        nether = server.getLevel(Level.NETHER);
        previousDisable = nether.paperConfig().unsupportedSettings.disableWorldTickingWhenEmpty;
        timer = Bukkit.getScheduler().runTaskTimer(this, this::heartbeat, 1, 1);
    }

    private static void set(String name, boolean value) {
        CarpetRuleChanges.changeFromApi(name, Boolean.toString(value), false);
    }

    private void check(boolean value, String error) {
        if (!value) failures.add(error);
    }

    private static Field access(Class<?> owner, String name) throws ReflectiveOperationException {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static TickingBlockEntity once(Runnable action) {
        // Exercise the real block entity ticker sweep without adding a ticket to the empty world.
        return new TickingBlockEntity() {
            @Override public boolean isRemoved() { action.run(); return true; }
            @Override public BlockPos getPos() { return BlockPos.ZERO; }
            @Override public String getType() { return "rsc:test"; }
            @Override public void tick() {}
        };
    }

    private void activity(boolean keep) throws ReflectiveOperationException {
        check(!nether.getChunkSource().hasActiveTickets(), "unexpected active Nether tickets");
        nether.paperConfig().unsupportedSettings.disableWorldTickingWhenEmpty = true;
        access(ServerLevel.class, "emptyTime").setInt(nether, 299);
        set("keepWorldTickUpdate", keep);
        nether.addBlockEntityTicker(once(() -> checks++));
    }

    private void budget() {
        try {
            observed = server.isIteratingOverLevels;
            var deadline = access(MinecraftServer.class, "nextTickTimeNanos");
            var delayed = access(MinecraftServer.class, "delayedTasksMaxNextTickTimeNanos");
            var last = access(MinecraftServer.class, "lastMidTickExecute");
            var failed = access(MinecraftServer.class, "lastMidTickExecuteFailure");
            var pending = MinecraftServer.class.getDeclaredMethod("shouldRun", TickTask.class);
            pending.setAccessible(true);
            long end = deadline.getLong(server), max = delayed.getLong(server);
            var world = server.overworld();
            try {
                // Bound only this callback. Avoid depending on how fast the host happens to be.
                long now = Util.getNanos();
                deadline.setLong(server, now - 1);
                delayed.setLong(server, now - 1);
                var task = server.wrapRunnable(() -> queued = true);
                for (boolean force : List.of(false, true, false)) {
                    set("yeetAsyncTaskExecutionDelay", force);
                    check((boolean) pending.invoke(server, task) == force, "same-tick deadline force=" + force);
                }
                server.schedule(task);
                deadline.setLong(server, now + 5_000_000_000L);
                delayed.setLong(server, now + 5_000_000_000L);
                check((boolean) pending.invoke(server, task), "normal task should have time");
                for (boolean idle : List.of(false, true, false)) {
                    set("yeetIdleMspt", idle);
                    var ran = new java.util.concurrent.atomic.AtomicBoolean();
                    var chunks = world.getChunkSource();
                    chunks.mainThreadProcessor.schedule(() -> ran.set(true));
                    for (int i = 0; i < 20 && !ran.get(); i++) {
                        last.setLong(server, 0L);
                        failed.setLong(server, 0L);
                        world.moonrise$setLastMidTickFailure(0L);
                        world.moonrise$midTickTasks();
                    }
                    check(ran.get() != idle, "opportunistic chunk task executed=" + ran.get() + " yeetIdleMspt=" + idle);
                    for (int i = 0; i < 20 && !ran.get(); i++) chunks.pollTask();
                    check(ran.get(), "explicit chunk task blocked");
                }
            } finally {
                deadline.setLong(server, end);
                delayed.setLong(server, max);
                set("yeetIdleMspt", false);
                set("yeetAsyncTaskExecutionDelay", false);
            }
        } catch (Exception | AssertionError failure) {
            // Record failures for the scheduler check. Never propagate a failed test through a world tick.
            failures.add("budget callback " + failure);
        }
    }

    private void heartbeat() {
        try {
            beat++;
            switch (beat) {
                case 1 -> {
                    if (!Bukkit.getOnlinePlayers().isEmpty() || server.pauseWhenEmptySeconds() != 1)
                        throw new AssertionError("isolated clock test required");
                    start = server.getTickCount();
                    set("preventServerPause", true);
                }
                case 4 -> activity(false);
                case 5 -> {
                    check(checks == 0, "inactive entity sweep ran");
                    set("keepWorldTickUpdate", true);
                }
                case 6 -> {
                    check(checks == 1, "keepWorldTickUpdate failed to resume entity sweep");
                    activity(false);
                }
                case 7 -> {
                    check(checks == 1, "inactive entity sweep did not stop again");
                    nether.resetEmptyTime();
                    nether.paperConfig().unsupportedSettings.disableWorldTickingWhenEmpty = previousDisable;
                    server.overworld().addBlockEntityTicker(once(this::budget));
                }
                case 9 -> check(observed && queued, "world callback or normally queued task not drained");
                case 32 -> {
                    check(server.getTickCount() == start + 31 && !server.isTickPaused(), "paused with preventServerPause");
                    set("preventServerPause", false);
                }
                case 55 -> {
                    held = server.getTickCount();
                    clock = server.overworld().getGameTime();
                    check(server.isTickPaused(), "server did not pause");
                }
                case 60 -> {
                    check(server.getTickCount() == held && clock == server.overworld().getGameTime(), "world advanced while paused");
                    set("preventServerPause", true);
                }
                case 66 -> {
                    // The scheduler runs after incrementing the server counter but before each world tick.
                    check(server.getTickCount() == held + 6 && server.overworld().getGameTime() == clock + 5,
                        "resume ticks server=" + (server.getTickCount() - held) + " world=" + (server.overworld().getGameTime() - clock));
                    check(!server.isTickPaused(), "Paper still reports a paused server after resume");
                    set("preventServerPause", false);
                }
                case 71 -> {
                    check(!server.isTickPaused() && server.getTickCount() == held + 11, "old empty interval reused");
                    if (!failures.isEmpty()) throw new AssertionError(String.join("; ", failures));
                    finish();
                    getLogger().info("[CLOCK] PASS empty world entity sweep, pause, resume and fresh timeout");
                    getLogger().info("[CLOCK] PASS current-tick tasks and opportunistic chunk work");
                }
            }
        } catch (Exception | AssertionError failure) {
            finish();
            throw new AssertionError("clock beat=" + beat, failure);
        }
    }

    private void finish() {
        timer.cancel();
        nether.paperConfig().unsupportedSettings.disableWorldTickingWhenEmpty = previousDisable;
        nether.resetEmptyTime();
        for (var name : List.of("preventServerPause", "keepWorldTickUpdate", "yeetIdleMspt", "yeetAsyncTaskExecutionDelay"))
            CarpetRuleChanges.changeFromApi(name, null, false);
    }
}
