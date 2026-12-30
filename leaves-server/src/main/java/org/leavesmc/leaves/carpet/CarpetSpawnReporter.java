// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 211e647 and fabric-carpet f358000b175ddbcf1dd0bc59641c715fb0545664.
package org.leavesmc.leaves.carpet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** On Leaves the command, chunk loop and reporter all run on the server thread. */
public final class CarpetSpawnReporter {
    // A large unchecked argument would lock the main thread in the per-chunk loop.
    static final int MAX_ROUNDS = 1000;
    private static final MobCategory[] CATEGORIES = MobCategory.values();
    private static final int[] ROUNDS = new int[CATEGORIES.length];
    private static @Nullable Session session;
    private static @Nullable Cycle cycle;
    public static boolean mockSpawns;

    static {
        resetRates();
    }

    private CarpetSpawnReporter() {}

    private record Key(String dimension, MobCategory category) {}
    private record Recent(String type, BlockPos pos) {}

    private static final class Stats {
        long ticks, cap, full, failed, succeeded, spawned;
        final Map<String, Long> types = new TreeMap<>();
        final ArrayDeque<Recent> recent = new ArrayDeque<>();

        void addRecent(Recent value) {
            types.merge(value.type(), 1L, Long::sum);
            recent.remove(value);
            recent.addLast(value);
            if (recent.size() > 10) recent.removeFirst();
        }
    }

    private static final class Session {
        final long start = gameTime();
        final @Nullable BoundingBox area;
        final Map<Key, Stats> stats = new HashMap<>();

        Session(@Nullable BoundingBox area) {
            this.area = area;
        }
    }

    private static final class Cycle {
        final Session tracking;
        final String dimension;
        final Stats[] stats = new Stats[CATEGORIES.length];
        final int[] spawned = new int[CATEGORIES.length];
        final int[] rounds = ROUNDS.clone();
        final boolean[] tried = new boolean[CATEGORIES.length];

        Cycle(Session tracking, String dimension) {
            this.tracking = tracking;
            this.dimension = dimension;
            for (var category : CATEGORIES) {
                stats[category.ordinal()] = tracking.stats.computeIfAbsent(new Key(dimension, category), key -> new Stats());
            }
        }
    }

    private static long gameTime() {
        return MinecraftServer.getServer().overworld().getGameTime();
    }

    public static int rounds(MobCategory category) {
        return ROUNDS[category.ordinal()];
    }

    public static void setRounds(MobCategory category, int rounds) {
        if (rounds < 0 || rounds > MAX_ROUNDS) throw new IllegalArgumentException("Invalid spawn round count");
        ROUNDS[category.ordinal()] = rounds;
    }

    public static void resetRates() {
        Arrays.fill(ROUNDS, 1);
    }

    public static boolean fakePeace(ServerLevel level) {
        String rule = org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig.fakePeace;
        if (rule == null || rule.equals("false")) return false;
        if (rule.equals("true")) return true;
        String dimension = level.dimension().identifier().toString();
        for (String entry : rule.split(",")) if (entry.trim().equals(dimension)) return true;
        return false;
    }

    public static void phantomAlert(net.minecraft.server.level.ServerPlayer player, Mob phantom) {
        var name = Component.literal(player.getGameProfile().name()).withStyle(net.minecraft.ChatFormatting.YELLOW);
        var location = Component.literal("[ " + phantom.getX() + ", " + phantom.getY() + ", " + phantom.getZ() + " ]")
            .withStyle(net.minecraft.ChatFormatting.GREEN);
        var message = Component.literal("<phantomSpawnAlert> ").withStyle(net.minecraft.ChatFormatting.AQUA)
            .append(Component.translatableWithFallback("carpetamsaddition.rule.phantomSpawnAlert.msg",
                CarpetTranslations.languageFor(null).startsWith("zh") ? "%s 在 %s 召唤了幻翼" : "%s summoned a phantom at %s",
                name, location).withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
        player.level().getServer().getPlayerList().broadcastSystemMessage(message, false);
    }

    public static boolean tracking() {
        return session != null;
    }

    public static boolean start(@Nullable BoundingBox area) {
        if (session != null) return false;
        restart(area);
        return true;
    }

    public static void restart(@Nullable BoundingBox area) {
        session = new Session(area);
    }

    public static List<Component> stop() {
        var lines = report();
        session = null;
        return lines;
    }

    public static void beginCycle(ServerLevel level, NaturalSpawner.SpawnState state) {
        cycle = null;
        if (session == null || state == null) return;
        cycle = new Cycle(session, level.dimension().identifier().toString());
        for (var category : CATEGORIES) {
            int i = category.ordinal();
            Stats stats = cycle.stats[i];
            stats.ticks += cycle.rounds[i];
            stats.cap += state.getMobCategoryCounts().getInt(category);
        }
    }

    public static void attempted(MobCategory category) {
        if (cycle != null) cycle.tried[category.ordinal()] = true;
    }

    public static void spawned(Mob mob, MobCategory category, BlockPos pos) {
        if (cycle == null || cycle.tracking != session
            || cycle.tracking.area != null && !cycle.tracking.area.isInside(pos)
            || !cycle.dimension.equals(mob.level().dimension().identifier().toString())) return;
        int i = category.ordinal();
        cycle.spawned[i]++;
        String type = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString();
        cycle.stats[i].addRecent(new Recent(type, pos.immutable()));
    }

    public static void finishCycle(ServerLevel level) {
        var completed = cycle;
        cycle = null;
        if (completed == null || completed.tracking != session) return;
        for (var category : CATEGORIES) {
            int i = category.ordinal();
            Stats stats = completed.stats[i];
            int rounds = completed.rounds[i];
            if (!completed.tried[i]) {
                if (!category.isPersistent() || level.getGameTime() % 400L == 0L) stats.full += rounds;
            } else if (completed.spawned[i] == 0) {
                stats.failed += rounds;
            } else {
                stats.succeeded += rounds;
                stats.spawned += completed.spawned[i];
            }
        }
    }

    public static List<Component> report() {
        if (session == null) return List.of(Component.literal("Spawn tracking is disabled; /spawn tracking start to enable"));
        long duration = Math.max(1, gameTime() - session.start);
        List<Component> result = new ArrayList<>();
        result.add(Component.literal(String.format(Locale.ROOT, "%sSpawn statistics%s: %.1f min",
            mockSpawns ? "[SIMULATED] " : "", session.area == null ? "" : " in " + session.area, duration / 1200.0)));
        var ordered = session.stats.entrySet().stream()
            .sorted(Comparator.comparing(e -> e.getKey().dimension + "/" + e.getKey().category.getName())).toList();
        for (var entry : ordered) {
            var key = entry.getKey();
            var stats = entry.getValue();
            long attempts = stats.failed + stats.succeeded;
            long samples = attempts + stats.full;
            if (samples == 0) continue;
            result.add(Component.literal(String.format(Locale.ROOT,
                " > %s %s: %.2f mobs/tick; %.1f%% full, %.1f%% failed, %.1f%% successful; %.2f spawns/attempt (%d ticks)",
                key.category.getName(), key.dimension, stats.cap / (double) Math.max(1, stats.ticks),
                100.0 * stats.full / samples, 100.0 * stats.failed / samples, 100.0 * stats.succeeded / samples,
                stats.spawned / (double) Math.max(1, attempts), stats.ticks)));
            stats.types.forEach((type, count) -> result.add(Component.literal(
                "   - " + type + ": " + count + " spawns, " + 72000L * count / duration + " per hour")));
        }
        return result;
    }

    public static List<Component> recent(ServerLevel level, MobCategory category) {
        if (session == null) return List.of(Component.literal("Spawn tracking not started"));
        var stats = session.stats.get(new Key(level.dimension().identifier().toString(), category));
        List<Component> output = new ArrayList<>();
        output.add(Component.literal("Recent " + category.getName() + " spawns:"));
        if (stats != null) {
            for (var recent : stats.recent) {
                output.add(Component.literal(" - " + recent.type + " ").append(position(recent.pos)));
            }
        }
        if (output.size() == 1) output.add(Component.literal(" - Nothing spawned yet"));
        return output;
    }

    static Component position(BlockPos pos) {
        return Component.literal(pos.toShortString()).withStyle(style -> style.withClickEvent(
            new ClickEvent.SuggestCommand("/tp " + pos.getX() + " " + pos.getY() + " " + pos.getZ())));
    }

    public static void reset() {
        session = null;
        cycle = null;
        mockSpawns = false;
        CarpetMobcaps.setHostileCap(70);
        resetRates();
    }
}
