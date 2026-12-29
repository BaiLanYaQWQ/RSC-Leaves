package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.server.level.ServerPlayer;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.math.BigInteger;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;

/**
 * Constant-time, overflow-safe equivalent of Org's piecewise XP amount formulas.
 */
public final class CarpetOrgExperience {
    public static final int MAX_EFFECTIVE_LEVEL = 238609312;
    public static final BigInteger MAX_TOTAL = forLevel(MAX_EFFECTIVE_LEVEL);

    private CarpetOrgExperience() {
    }

    public static BigInteger forLevel(int level) {
        if (level < 0 || level > MAX_EFFECTIVE_LEVEL)
            throw new IllegalArgumentException("Experience level is outside the finite vanilla range");
        BigInteger value = BigInteger.valueOf(level);
        BigInteger square = value.multiply(value);
        if (level <= 16) return square.add(value.multiply(BigInteger.valueOf(6)));
        if (level <= 31)
            return square.multiply(BigInteger.valueOf(5)).subtract(value.multiply(BigInteger.valueOf(81))).add(BigInteger.valueOf(720)).divide(BigInteger.TWO);
        return square.multiply(BigInteger.valueOf(9)).subtract(value.multiply(BigInteger.valueOf(325))).add(BigInteger.valueOf(4440)).divide(BigInteger.TWO);
    }

    public static BigInteger upgrade(int current, int target) {
        return forLevel(target).subtract(forLevel(current));
    }

    public static BigInteger read(ServerPlayer player) {
        return read(player.experienceLevel, player.experienceProgress);
    }

    public static BigInteger read(int rawLevel, float progress) {
        int level = Math.max(0, Math.min(rawLevel, MAX_EFFECTIVE_LEVEL));
        long needed = level >= 30 ? 112L + (level - 30L) * 9 : level >= 15 ? 37L + (level - 15L) * 5 : 7L + level * 2L;
        // Vanilla stores whole points as a float fraction. Flooring its round-off
        // can turn nine points into eight on every transfer or offline reload.
        long partial = level == MAX_EFFECTIVE_LEVEL ? 0 : Math.max(0L, Math.round((double) progress * needed));
        return forLevel(level).add(BigInteger.valueOf(partial));
    }

    public static void write(ServerPlayer player, BigInteger points) {
        if (points.signum() < 0 || points.compareTo(MAX_TOTAL) > 0)
            throw new IllegalArgumentException("Experience amount is outside the finite vanilla range");
        int low = 0;
        int high = MAX_EFFECTIVE_LEVEL;
        while (low < high) {
            int middle = low + (high - low + 1) / 2;
            if (forLevel(middle).compareTo(points) <= 0) low = middle;
            else high = middle - 1;
        }
        player.setExperienceLevels(low);
        player.setExperiencePoints(points.subtract(forLevel(low)).intValueExact());
        player.totalExperience = points.min(BigInteger.valueOf(Integer.MAX_VALUE)).intValue();
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var modes = Commands.argument("to", EntityArgument.player());
        for (String mode : java.util.List.of("all", "half")) {
            modes.then(Commands.literal(mode).executes(context -> request(context.getSource(), CarpetOrgCommands.player(context, "from"), CarpetOrgCommands.player(context, "to"), mode, 0)));
        }
        for (String mode : java.util.List.of("points", "level", "upgrade", "upgradeto")) {
            String argument = mode.equals("points") ? "number" : "level";
            modes.then(Commands.literal(mode).then(Commands.argument(argument, IntegerArgumentType.integer(1)).executes(context ->
                    request(context.getSource(), CarpetOrgCommands.player(context, "from"), CarpetOrgCommands.player(context, "to"), mode, IntegerArgumentType.getInteger(context, argument)))));
        }
        dispatcher.register(Commands.literal("xpTransfer")
                .requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandXpTransfer))
                .then(Commands.argument("from", EntityArgument.player()).then(modes)));
    }


    static int request(CommandSourceStack source, ServerPlayer from, ServerPlayer to, String mode, int value) throws CommandSyntaxException {
        ServerPlayer actor = source.getPlayerOrException();
        if (!CarpetOrgCommands.controls(source, from) || !CarpetOrgCommands.available(to)
                || from.isDeadOrDying() || to.isDeadOrDying() || from.isRemoved() || to.isRemoved()) {
            source.sendFailure(Component.literal("The source player must be yourself or a Carpet player you control"));
            return 0;
        }
        BigInteger total = read(from), receiving = read(to);
        try {
            BigInteger amount = switch (mode) {
                case "all" -> total;
                case "half" -> total.divide(BigInteger.TWO);
                case "points" -> BigInteger.valueOf(value);
                case "level" -> forLevel(value);
                case "upgrade" -> upgrade(to.experienceLevel, Math.addExact(to.experienceLevel, value));
                case "upgradeto" -> upgrade(to.experienceLevel, value);
                default -> throw new IllegalArgumentException("Unknown transfer mode");
            };
            if (amount.signum() < 0 || amount.compareTo(total) > 0) throw new IllegalArgumentException("Insufficient experience");
            if (!from.getUUID().equals(to.getUUID()) && amount.signum() > 0) {
                BigInteger after = receiving.add(amount);
                if (after.compareTo(MAX_TOTAL) > 0) throw new IllegalArgumentException("Experience exceeds the vanilla range");
                // Both players are owned by this server tick. No task, command or plugin runs between the two writes.
                try {
                    write(from, total.subtract(amount));
                    write(to, after);
                    if (!read(from).add(read(to)).equals(total.add(receiving))) {
                        throw new IllegalArgumentException("The target amount cannot be represented exactly");
                    }
                } catch (RuntimeException failure) {
                    write(from, total);
                    write(to, receiving);
                    throw failure;
                }
                if (actor != to) to.sendSystemMessage(Component.literal("Received " + amount + " experience points"));
            }
            source.sendSuccess(() -> Component.literal(from.getScoreboardName() + " → " + to.getScoreboardName() + " +" + amount + " XP"), false);
            return amount.min(BigInteger.valueOf(Integer.MAX_VALUE)).intValue();
        } catch (ArithmeticException | IllegalArgumentException failure) {
            source.sendFailure(Component.literal(failure.getMessage()));
            return 0;
        }
    }
}
