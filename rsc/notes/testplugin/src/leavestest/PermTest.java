package leavestest;

import org.bukkit.command.CommandSender;
import org.bukkit.permissions.PermissibleBase;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.permissions.PermissionDefault;

import java.lang.reflect.*;
import java.util.*;

/**
 * 直接测试 BotCommand.hasPermission 的判定逻辑：
 * 模拟"非 OP 玩家 + 权限组授予节点"的场景。
 */
public class PermTest {

    public static String run() {
        StringBuilder sb = new StringBuilder("\n===== 权限判定实测 =====\n");
        try {
            Class<?> botCmd = Class.forName("org.leavesmc.leaves.command.bot.BotCommand");
            Method hasPerm2 = botCmd.getMethod("hasPermission", CommandSender.class, String.class);

            // 场景 A：非 OP、无任何权限
            CommandSender plain = fakeSender(false, Set.of());
            sb.append("[A] 非OP + 无权限  /bot create -> ")
              .append(hasPerm2.invoke(null, plain, "create")).append("  (期望 false)\n");

            // 场景 B：非 OP、权限组给了总节点 bukkit.command.bot
            CommandSender withBase = fakeSender(false, Set.of("bukkit.command.bot"));
            sb.append("[B] 非OP + bukkit.command.bot        /bot create -> ")
              .append(hasPerm2.invoke(null, withBase, "create")).append("  (期望 true)\n");
            sb.append("                                                     /bot list   -> ")
              .append(hasPerm2.invoke(null, withBase, "list")).append("  (期望 true)\n");

            // 场景 C：非 OP、只给了子节点 bukkit.command.bot.create
            CommandSender withSub = fakeSender(false, Set.of("bukkit.command.bot.create"));
            sb.append("[C] 非OP + bukkit.command.bot.create /bot create -> ")
              .append(hasPerm2.invoke(null, withSub, "create")).append("  (期望 true)\n");
            sb.append("                                                     /bot remove -> ")
              .append(hasPerm2.invoke(null, withSub, "remove")).append("  (期望 false)\n");

            // 场景 D：非 OP、权限组用了插件名写法 leaves.command.bot
            CommandSender withLegacy = fakeSender(false, Set.of("leaves.command.bot"));
            sb.append("[D] 非OP + leaves.command.bot        /bot create -> ")
              .append(hasPerm2.invoke(null, withLegacy, "create")).append("  (期望 true)\n");

            // 场景 E：OP 但没显式给权限（保持原体验）
            CommandSender op = fakeSender(true, Set.of());
            sb.append("[E] OP   + 无显式权限                /bot create -> ")
              .append(hasPerm2.invoke(null, op, "create")).append("  (期望 true)\n");

        } catch (Throwable t) {
            sb.append("!! 测试失败: ").append(t).append("\n");
            for (Throwable c = t.getCause(); c != null; c = c.getCause()) {
                sb.append("   cause: ").append(c).append("\n");
            }
        }
        sb.append("========================\n");
        return sb.toString();
    }

    /** 用动态代理伪造一个 CommandSender：hasPermission 只看给定集合，isOp 可控 */
    private static CommandSender fakeSender(boolean op, Set<String> granted) {
        InvocationHandler h = (proxy, method, args) -> {
            switch (method.getName()) {
                case "hasPermission":
                    return granted.contains((String) args[0]);
                case "isOp":
                    return op;
                case "isPermissionSet":
                    return granted.contains((String) args[0]);
                case "getEffectivePermissions":
                    return Set.of();
                case "getName":
                case "toString":
                    return "FakeSender";
                case "sendMessage":
                case "sendMessage0":
                    return null;
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                default:
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    return null;
            }
        };
        return (CommandSender) Proxy.newProxyInstance(
            PermTest.class.getClassLoader(),
            new Class<?>[]{CommandSender.class},
            h
        );
    }
}
