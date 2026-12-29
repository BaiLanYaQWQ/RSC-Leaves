/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Adapted from Carpet TIS Addition, Fallen_Breath and contributors.
 * Upstream revision: 62c3cb6fff26cd9c4e12aa616b403c184a4a6ca0.
 */
package org.leavesmc.leaves.carpet.tis;

import com.mojang.brigadier.CommandDispatcher;
import org.leavesmc.leaves.carpet.CarpetCommandPermissions;
import org.leavesmc.leaves.carpet.CarpetServerClock;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.protocol.CarpetLoggerProtocol;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.entity.raid.Raider;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;

public final class TisRaidCommand {
    private static final AtomicReference<Session> SESSION = new AtomicReference<>();

    private TisRaidCommand() {
    }

    public static void register(final CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("raid")
                .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandRaid))
                .then(Commands.literal("list").executes(context -> list(context.getSource(), false))
                        .then(Commands.literal("full").executes(context -> list(context.getSource(), true))))
                .then(Commands.literal("tracking").executes(context -> report(context.getSource(), false))
                        .then(Commands.literal("start").executes(context -> start(context.getSource(), false)))
                        .then(Commands.literal("stop").executes(context -> stop(context.getSource())))
                        .then(Commands.literal("restart").executes(context -> start(context.getSource(), true)))
                        .then(Commands.literal("realtime").executes(context -> report(context.getSource(), true)))));
    }

    private static int list(final CommandSourceStack source, final boolean full) {
        boolean found = false;
        for (ServerLevel level : source.getServer().getAllLevels()) {
            for (var entry : level.getRaids().raidMap.int2ObjectEntrySet()) {
                found = true;
                Raid.CarpetRaidView view = entry.getValue().carpetView();
                TisTranslations.feedback(source, level.dimension().identifier() + " - Raid #" + entry.getIntKey()
                        + "; status " + view.status() + "; center " + view.center().toShortString() + "; raid omen " + view.omenLevel()
                        + "; waves " + view.currentWave() + "/" + view.waveCount() + "; raiders " + view.raiders().size());
                List<String> raiders = new ArrayList<>();
                for (Raider raider : view.raiders()) {
                    String label = raider.isRemoved() ? "[Removed raider]" : (raider == view.captain() ? "[Captain] " : "")
                        + raider.getDisplayName().getString() + " (" + raider.getStringUUID() + ") at " + raider.position();
                    if (full) TisTranslations.feedback(source, " - " + label);
                    else raiders.add(label);
                }
                if (!raiders.isEmpty()) TisTranslations.feedback(source, String.join(" | ", raiders));
            }
        }
        if (!found) TisTranslations.feedback(source, TisTranslations.message(source, "command.raid.no_raid"));
        return 1;
    }

    private static int start(final CommandSourceStack source, final boolean restart) {
        Session fresh = new Session(CarpetServerClock.gameTime(), System.currentTimeMillis());
        Session active;
        if (restart) {
            active = SESSION.getAndSet(fresh);
        } else if (SESSION.compareAndSet(null, fresh)) {
            active = null;
        } else {
            TisTranslations.feedback(source, TisTranslations.message(source, "tracker.tracking_already_started", TisTranslations.text("tracker.tracker_name_full", TisTranslations.text("tracker.raid.name"))));
            return 0;
        }
        if (active != null) print(source, active, false);
        TisTranslations.feedback(source, TisTranslations.message(source, restart ? "tracker.tracking_restarted" : "tracker.tracking_started", TisTranslations.text("tracker.tracker_name_full", TisTranslations.text("tracker.raid.name"))));
        return 1;
    }

    private static int stop(final CommandSourceStack source) {
        Session active = SESSION.getAndSet(null);
        if (active == null) {
            TisTranslations.feedback(source, TisTranslations.message(source, "tracker.tracking_not_started", TisTranslations.text("tracker.tracker_name_full", TisTranslations.text("tracker.raid.name"))));
            return 0;
        }
        print(source, active, false);
        TisTranslations.feedback(source, TisTranslations.message(source, "tracker.tracking_stopped", TisTranslations.text("tracker.tracker_name_full", TisTranslations.text("tracker.raid.name"))));
        return 1;
    }

    private static int report(final CommandSourceStack source, final boolean realtime) {
        Session active = SESSION.get();
        if (active == null)
            TisTranslations.feedback(source, TisTranslations.message(source, "tracker.tracking_not_started", TisTranslations.text("tracker.tracker_name_full", TisTranslations.text("tracker.raid.name"))));
        else print(source, active, realtime);
        return 1;
    }

    private static void print(final CommandSourceStack source, final Session session, final boolean realtime) {
        long ticks = Math.max(1L, realtime ? (System.currentTimeMillis() - session.startMillis) / 50L
                : CarpetServerClock.gameTime() - session.startTick);
        Map<String, Long> raiders = snapshot(session.raiders), reasons = snapshot(session.invalidated);
        long totalRaiders = raiders.values().stream().mapToLong(Long::longValue).sum();
        long totalInvalidated = reasons.values().stream().mapToLong(Long::longValue).sum();
        TisTranslations.feedback(source, "Raid tracker: " + ticks + " " + (realtime ? "real-time" : "in-game") + " ticks; generated "
                + rate(session.generated.get(), ticks) + "; raiders " + rate(totalRaiders, ticks));
        raiders.forEach((type, count) -> TisTranslations.feedback(source,
                " - " + type + ": " + rate(count, ticks) + ", " + percent(count, totalRaiders)));
        if (reasons.isEmpty()) TisTranslations.feedback(source, "Invalidation reasons: none");
        else reasons.forEach((reason, count) -> TisTranslations.feedback(source,
                " - " + reason + ": " + rate(count, ticks) + ", " + percent(count, totalInvalidated)));
    }

    private static Map<String, Long> snapshot(final Map<String, LongAdder> counters) {
        Map<String, Long> values = new TreeMap<>();
        counters.forEach((key, value) -> values.put(key, value.sum()));
        return values;
    }

    private static String rate(final long count, final long ticks) {
        return String.format(java.util.Locale.ROOT, "%d (%.1f/h)", count, count * 72000.0 / ticks);
    }

    private static String percent(final long count, final long total) {
        return String.format(java.util.Locale.ROOT, "%.1f%%", total == 0L ? 0.0 : count * 100.0 / total);
    }

    public static void stopAtShutdown() {
        SESSION.set(null);
    }

    public static void onGenerated() {
        Session active = SESSION.get();
        if (active != null) active.generated.incrementAndGet();
    }

    public static void onNewRaider(final Raider raider) {
        Session active = SESSION.get();
        if (active != null)
            active.raiders.computeIfAbsent(raider.getType().toShortString(), ignored -> new LongAdder()).increment();
    }

    public static void onInvalidated(final ServerLevel level, final Raid raid, final String reason) {
        Session active = SESSION.get();
        if (active != null) active.invalidated.computeIfAbsent(reason, ignored -> new LongAdder()).increment();
        log("Raid #" + raid.idOrNegativeOne + " invalidated: " + reason + " in " + level.dimension().identifier());
    }

    public static void onCreated(final ServerLevel level, final Raid raid) {
        log("Raid #" + raid.idOrNegativeOne + " created at " + raid.getCenter().toShortString() + " in " + level.dimension().identifier());
    }

    public static void onOmenIncreased(final ServerLevel level, final Raid raid, final int omen) {
        log("Raid #" + raid.idOrNegativeOne + " raid omen increased to " + omen + " in " + level.dimension().identifier());
    }

    public static void onCenterMoved(final ServerLevel level, final Raid raid, final BlockPos center) {
        log("Raid #" + raid.idOrNegativeOne + " center moved to " + center.toShortString() + " in " + level.dimension().identifier());
    }

    private static void log(final String message) {
        if (CarpetLoggerProtocol.hasSubscribers("raid"))
            CarpetLoggerProtocol.log("raid", option -> List.of(Component.literal(message)));
    }

    private static final class Session {
        private final long startTick, startMillis;
        private final AtomicLong generated = new AtomicLong();
        private final Map<String, LongAdder> raiders = new ConcurrentHashMap<>();
        private final Map<String, LongAdder> invalidated = new ConcurrentHashMap<>();

        private Session(final long startTick, final long startMillis) {
            this.startTick = startTick;
            this.startMillis = startMillis;
        }
    }
}
