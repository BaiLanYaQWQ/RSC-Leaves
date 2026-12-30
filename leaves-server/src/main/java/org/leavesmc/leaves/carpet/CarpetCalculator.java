package org.leavesmc.leaves.carpet;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.objecthunter.exp4j.ExpressionBuilder;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.math.BigDecimal;

/** Private, math-only replies to '=' chat, after normal chat validation. */
public final class CarpetCalculator {
    private CarpetCalculator() {}

    public static boolean handleChat(ServerPlayer player, String message) {
        if (!GeneralCompatConfig.simpleInGameCalculator || !message.startsWith("=")) return false;
        String expression = message.substring(1).trim();
        if (expression.isEmpty()) return false;
        Component response = calculate(expression);
        MinecraftServer.getServer().execute(() -> {
            if (!player.hasDisconnected()) player.sendSystemMessage(response);
        });
        return true;
    }

    private static Component calculate(String expression) {
        try {
            double result = new ExpressionBuilder(expression).build().evaluate();
            if (!Double.isFinite(result)) throw new ArithmeticException("non-finite result");
            String formatted = BigDecimal.valueOf(result).stripTrailingZeros().toPlainString();
            return Component.literal(expression + " = " + formatted).withStyle(ChatFormatting.YELLOW);
        } catch (RuntimeException invalid) {
            return Component.literal("Calculator error: " + invalid.getMessage()).withStyle(ChatFormatting.RED);
        }
    }
}
