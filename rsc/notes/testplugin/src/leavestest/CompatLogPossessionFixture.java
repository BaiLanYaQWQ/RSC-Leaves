package leavestest;

import net.minecraft.server.MinecraftServer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.carpet.CarpetRuleChanges;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisPossession;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

/** Disposable loopback fixture. Only the explicitly armed CarpetTester menu can trigger it. */
public final class CompatLogPossessionFixture extends JavaPlugin implements Listener {
    private Inventory menu;
    private String action;
    private String target;

    @Override public void onEnable() {
        if (!Boolean.getBoolean("carpet.possession.fixture") || !Bukkit.getIp().equals("127.0.0.1")
            || Bukkit.getOnlineMode() || !Bukkit.hasWhitelist()) throw new IllegalStateException("Requires isolated loopback server");
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof CraftPlayer player) || !player.isOp() || !sender.getName().equals("CarpetTester")
                || args.length != 2 || !args[1].matches("AttachProbe[0-9]*")) return false;
        Inventory probe = Bukkit.createInventory(null, 9);
        if (player.openInventory(probe) == null) return false;
        menu = probe;
        action = args[0];
        target = args[1];
        sender.sendMessage("armed-" + action);
        return true;
    }

    @EventHandler public void close(InventoryCloseEvent event) {
        if (menu == null || !menu.equals(event.getInventory())) return;
        menu = null;
        if (!(event.getPlayer() instanceof CraftPlayer player) || !player.getName().equals("CarpetTester")) return;
        var account = player.getHandle();
        var bots = MinecraftServer.getServer().getBotList();
        var bot = bots.getBotByName(target);
        if (bot == null || !TisPossession.busy(account) || !TisPossession.busy(bot)) return;
        boolean ok = switch (action) {
            case "detach" -> { TisPossession.returnToAccount(bot); yield true; }
            case "revoke" -> {
                var previous = GeneralCompatConfig.commandPossession;
                CarpetRuleChanges.changeFromApi("commandPossession", "false", false);
                Bukkit.getScheduler().runTask(this, () -> CarpetRuleChanges.changeFromApi("commandPossession", previous, false));
                yield true;
            }
            case "remove" -> bots.removeBot(bot, BotRemoveEvent.RemoveReason.COMMAND, player, false, false);
            case "kick" -> { player.kickPlayer("fixture-disconnect"); yield true; }
            default -> false;
        };
        if (ok && !action.equals("kick")) player.sendMessage("reentered-" + action);
        getLogger().info("reentered-" + action + " " + ok);
    }
}
