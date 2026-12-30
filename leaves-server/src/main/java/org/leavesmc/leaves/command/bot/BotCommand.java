package org.leavesmc.leaves.command.bot;

import com.mojang.brigadier.builder.ArgumentBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.permissions.PermissionDefault;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.leavesmc.leaves.command.RootNode;
import org.leavesmc.leaves.command.bot.subcommands.ActionCommand;
import org.leavesmc.leaves.command.bot.subcommands.ConfigCommand;
import org.leavesmc.leaves.command.bot.subcommands.CreateCommand;
import org.leavesmc.leaves.command.bot.subcommands.ListCommand;
import org.leavesmc.leaves.command.bot.subcommands.LoadCommand;
import org.leavesmc.leaves.command.bot.subcommands.RemoveCommand;
import org.leavesmc.leaves.command.bot.subcommands.SaveCommand;

import static org.leavesmc.leaves.command.CommandUtils.registerPermissions;

public class BotCommand extends RootNode {
    public static final BotCommand INSTANCE = new BotCommand();
    private static final String PERM_BASE = "bukkit.command.bot";
    /**
     * Leaves - 兼容写法：权限组插件里习惯按插件名写节点，这里同时认 leaves.command.bot。
     */
    private static final String LEGACY_PERM_BASE = "leaves.command.bot";

    private BotCommand() {
        super("bot", PERM_BASE);
        this.children(
            ListCommand::new,
            ConfigCommand::new,
            RemoveCommand::new,
            LoadCommand::new,
            SaveCommand::new,
            ActionCommand::new,
            CreateCommand::new
        );
    }

    @Override
    protected ArgumentBuilder<CommandSourceStack, ?> compile() {
        // Leaves - 默认值由 OP 降为 FALSE：不再隐含"必须是 OP"，权限完全交给权限组插件显式授予
        registerPermissions(PERM_BASE, this.children, PermissionDefault.FALSE);
        registerPermissions(LEGACY_PERM_BASE, this.children, PermissionDefault.FALSE);
        return super.compile();
    }

    public static boolean hasPermission(@NotNull CommandSender sender) {
        return hasPermission(sender, null);
    }

    /**
     * 判定规则（任一满足即可）：
     * <ul>
     *     <li>是 OP —— 保持原有体验，服主无需额外配置</li>
     *     <li>拥有 {@code bukkit.command.bot}（或兼容写法 {@code leaves.command.bot}）</li>
     *     <li>拥有对应子命令节点，如 {@code bukkit.command.bot.create}</li>
     * </ul>
     */
    public static boolean hasPermission(@NotNull CommandSender sender, @Nullable String subcommand) {
        if (sender.isOp() || sender.hasPermission(PERM_BASE) || sender.hasPermission(LEGACY_PERM_BASE)) {
            return true;
        }
        if (subcommand == null) {
            return false;
        }
        return sender.hasPermission(PERM_BASE + "." + subcommand) || sender.hasPermission(LEGACY_PERM_BASE + "." + subcommand);
    }
}
