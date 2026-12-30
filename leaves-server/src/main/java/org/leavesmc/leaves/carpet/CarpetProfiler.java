package org.leavesmc.leaves.carpet;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToLongFunction;

/** Main-thread sampling. Collect only complete ticks, never interrupt another sender's window. */
public final class CarpetProfiler {
    private static CarpetProfiler pending;
    private static CarpetProfiler active;

    private final CommandSourceStack source;
    private final boolean entities;
    private final int ticks;
    private final Map<String, Sample> samples = new HashMap<>();
    private long firstStart;
    private long tickStart;
    private long totalNanos;
    private int completed;

    private static final class Sample {
        long calls;
        long nanos;
    }

    private CarpetProfiler(CommandSourceStack source, int ticks, boolean entities) {
        this.source = source;
        this.ticks = ticks;
        this.entities = entities;
    }

    static int request(CommandSourceStack source, int ticks, boolean entities) {
        if (active != null || pending != null) {
            source.sendFailure(Component.literal("A profile is already running"));
            return 0;
        }
        pending = new CarpetProfiler(source, ticks, entities);
        source.sendSuccess(() -> Component.literal("Profiling " + (entities ? "entities" : "health") + " for " + ticks + " ticks"), false);
        return 1;
    }

    public static void beginTick() {
        if (pending != null) {
            active = pending;
            pending = null;
        }
        if (active == null) return;
        var player = active.source.getPlayer();
        if ((player != null && player.hasDisconnected()) || !CarpetProfileCommand.allowed(active.source)) {
            active = null;
            return;
        }
        active.tickStart = System.nanoTime();
        if (active.completed == 0) active.firstStart = active.tickStart;
    }

    public static void endTick() {
        CarpetProfiler session = active;
        if (session == null) return;
        long end = System.nanoTime();
        session.totalNanos += end - session.tickStart;
        if (++session.completed == session.ticks) {
            active = null;
            session.report(end);
        }
    }

    public static long sectionStart() {
        return active != null && !active.entities ? System.nanoTime() : 0L;
    }

    public static long entityStart() {
        return active != null && active.entities ? System.nanoTime() : 0L;
    }

    public static void endSection(long start, Level level, String section) {
        if (start != 0L) active.record(System.nanoTime() - start, level, section);
    }

    public static void endEntity(long start, Level level, String type, boolean blockEntity) {
        active.record(System.nanoTime() - start, level, (blockEntity ? "block: " : "entity: ") + type);
    }

    private void record(long elapsed, Level level, String name) {
        String key = level == null ? name : level.dimension().identifier() + " - " + name;
        Sample sample = samples.computeIfAbsent(key, ignored -> new Sample());
        sample.calls++;
        sample.nanos += elapsed;
    }

    private void report(long end) {
        send("Average tick work: %.3f ms/tick (%d ticks), wall window %.3f s", totalNanos / 1e6 / ticks, ticks, (end - firstStart) / 1e9);
        if (entities) {
            send("Top 10 counts (calls/tick):");
            top(s -> s.calls, 1.0);
            send("Top 10 CPU hogs (ms/tick):");
            top(s -> s.nanos, 1e6);
        } else {
            send("Sections (inclusive ms/tick):");
            samples.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> send("%s: %.3f", entry.getKey(), entry.getValue().nanos / 1e6 / ticks));
        }
    }

    private void top(ToLongFunction<Sample> metric, double unit) {
        samples.entrySet().stream().sorted(Map.Entry.comparingByValue(Comparator.comparingLong(metric).reversed()))
            .limit(10).forEach(entry -> send("%s: %.3f", entry.getKey(), metric.applyAsLong(entry.getValue()) / unit / ticks));
    }

    private void send(String format, Object... args) {
        source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, format, args)), false);
    }
}
