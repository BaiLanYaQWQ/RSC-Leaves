package leavestest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.CrashReport;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.LeavesConfig;
import org.spigotmc.SpigotConfig;

/** Capture only the two specific diagnostic messages. No reports are saved and no exception is thrown into the server. */
final class CompatRuleDiagnosticsTest {
    private final ServerLevel level;
    private final ServerPlayer player;
    private final BiConsumer<String, Object> rule;

    CompatRuleDiagnosticsTest(ServerPlayer player, BiConsumer<String, Object> rule) {
        this.player = player;
        this.level = player.level();
        this.rule = rule;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError("diagnostics: " + message);
    }

    void run() {
        reports();
        mismatches();
        deaths();
    }

    private static final class Capture extends AbstractFilter {
        final List<String> messages = new ArrayList<>();
        final String prefix;
        final Thread thread = Thread.currentThread();

        Capture(String prefix) {
            this.prefix = prefix;
        }

        @Override public Result filter(LogEvent event) {
            if (Thread.currentThread() == thread && event.getMessage().getFormat().startsWith(prefix)) {
                messages.add(event.getMessage().getFormattedMessage());
                return Result.DENY;
            }
            return Result.NEUTRAL;
        }
    }

    private static void capture(Class<?> owner, Level level, String prefix, Consumer<List<String>> body) {
        var logger = (Logger) LogManager.getLogger(owner);
        var prior = logger.getLevel();
        var configuration = logger.getContext().getConfiguration();
        boolean inherited = !configuration.getLoggers().containsKey(logger.getName());
        var capture = new Capture(prefix);
        capture.start();
        logger.addFilter(capture);
        try {
            logger.setLevel(level);
            body.accept(capture.messages);
        } finally {
            logger.setLevel(prior);
            logger.get().removeFilter(capture);
            if (inherited) {
                configuration.removeLogger(logger.getName());
                logger.getContext().updateLoggers();
            }
            capture.stop();
        }
    }

    private void mismatches() {
        var target = player.blockPosition().below();
        var prior = level.getBlockState(target);
        var mode = player.gameMode;
        try {
            level.setBlock(target, Blocks.OBSIDIAN.defaultBlockState(), 2 | 16);
            capture(ServerPlayerGameMode.class, Level.DEBUG, "Mismatch in destroy block pos:", messages -> {
                for (int mask : List.of(0, 1, 3, 2, 0)) {
                    rule.accept("destroyBlockPosWarningDisabled", (mask & 1) != 0);
                    rule.accept("suppressionMismatchInDestroyBlockPosWarn", (mask & 2) != 0);
                    messages.clear();
                    mode.handleBlockBreakAction(target, Action.START_DESTROY_BLOCK, Direction.UP, level.getMaxY(), -1);
                    check(target.equals(mode.carpetGetBreakingBlock()), "start digging " + target);
                    mode.handleBlockBreakAction(target.east(), Action.ABORT_DESTROY_BLOCK, Direction.UP, level.getMaxY(), -1);
                    check(mode.carpetGetBreakingBlock() == null && level.getBlockState(target).is(Blocks.OBSIDIAN)
                        && messages.size() == (mask == 0 ? 1 : 0), "mismatched abort, mask=" + mask + ", logs=" + messages);
                }
            });
        } finally {
            if (target.equals(mode.carpetGetBreakingBlock())) {
                mode.handleBlockBreakAction(target, Action.ABORT_DESTROY_BLOCK, Direction.UP, level.getMaxY(), -1);
            }
            level.setBlock(target, prior, 2 | 16);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS both block position warning switches, mismatched dig abort and log restoration");
    }

    private void deaths() {
        var game = level.getGameRules();
        boolean messages = game.get(GameRules.SHOW_DEATH_MESSAGES);
        boolean drops = game.get(GameRules.MOB_DROPS);
        boolean named = SpigotConfig.logNamedDeaths;
        boolean protocol = LeavesConfig.protocol.leavesCarpetSupport;
        try {
            game.set(GameRules.MOB_DROPS, false, null);
            capture(LivingEntity.class, Level.INFO, "Named entity ", lines -> {
                // Bit 0 = Carpet cleanLogs, bit 1 = death messages, bit 2 = Spigot named deaths.
                // Bit 3 checks the original Leaves behavior outside the Carpet protocol.
                var matrix = new StringBuilder();
                for (int mask : List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 12, 13, 14, 15, 6)) {
                    LeavesConfig.protocol.leavesCarpetSupport = true;
                    rule.accept("cleanLogs", (mask & 1) != 0);
                    LeavesConfig.protocol.leavesCarpetSupport = (mask & 8) == 0;
                    game.set(GameRules.SHOW_DEATH_MESSAGES, (mask & 2) != 0, null);
                    SpigotConfig.logNamedDeaths = (mask & 4) != 0;
                    var cow = new Cow(EntityTypes.COW, level);
                    String name = "AuditCow" + mask;
                    cow.setCustomName(Component.literal(name));
                    cow.snapTo(player.position());
                    try {
                        check(level.addFreshEntity(cow), "spawn named cow");
                        lines.clear();
                        cow.setHealth(0);
                        cow.die(level.damageSources().generic());
                        check(cow.isDeadOrDying(), "cow death cancelled");
                        check(lines.size() <= 1 && (lines.isEmpty() || lines.getFirst().contains(name)), "unexpected death record");
                        matrix.append(lines.size());
                    } finally {
                        cow.discard();
                    }
                }
                check(matrix.toString().equals("000000010011110"), "named death matrix 0..7,8,9,12..15,6=" + matrix);
            });
        } finally {
            LeavesConfig.protocol.leavesCarpetSupport = protocol;
            SpigotConfig.logNamedDeaths = named;
            game.set(GameRules.MOB_DROPS, drops, null);
            game.set(GameRules.SHOW_DEATH_MESSAGES, messages, null);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS named mob death records, Spigot switch, death messages and cleanLogs rollback");
    }

    private static StackTraceElement frame(String method) {
        return new StackTraceElement("probe-loader", "probe.module", "26.3", "probe.Target", method, "Target.java", 47);
    }

    private void reports() {
        for (boolean active : List.of(false, true, false)) {
            rule.accept("deobfuscateCrashReportStackTrace", active);
            var cause = new Throwable("inner");
            cause.setStackTrace(new StackTraceElement[]{frame("inner")});
            var top = new Throwable("outer", cause);
            var trace = new StackTraceElement[Thread.currentThread().getStackTrace().length + 2];
            Arrays.fill(trace, frame("header"));
            top.setStackTrace(trace);
            var report = new CrashReport("diagnostics fixture", top);
            var section = report.addCategory("Fixture");
            section.getStacktrace()[0] = frame("section");
            String details = report.getDetails();
            String message = report.getExceptionMessage();
            for (String method : List.of("header", "section", "inner")) {
                String text = method.equals("section") ? details : message;
                var original = frame(method);
                var plain = new StackTraceElement(original.getClassName(), method, original.getFileName(), 47);
                String expected = (active ? plain : original).toString();
                check(text.contains(expected) && (!active || !text.contains(original.toString())), method + " stack frame " + active);
                if (method.equals("header")) check(details.contains(expected) && (!active || !details.contains(original.toString())),
                    "uncategorized report frame " + active);
            }
        }
        Bukkit.getLogger().info("[ACTIONS] PASS in-memory crash metadata for report head, category, throwable and cause chain");
    }
}
