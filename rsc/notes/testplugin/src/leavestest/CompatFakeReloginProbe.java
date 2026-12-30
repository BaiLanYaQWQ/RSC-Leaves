package leavestest;

import net.minecraft.server.MinecraftServer;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.event.bot.BotCreateEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

/** Cancel exactly one operation per named test bot in the disposable relogin world. */
public final class CompatFakeReloginProbe extends JavaPlugin implements Listener {
    private int creates;
    private boolean vetoed;

    @Override public void onEnable() {
        if (!Boolean.getBoolean("carpet.relogin.fixture") || !Bukkit.getIp().equals("127.0.0.1")
            || Bukkit.getOnlineMode() || !Bukkit.hasWhitelist()) throw new IllegalStateException("Requires isolated loopback server");
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    @EventHandler public void create(BotCreateEvent event) {
        if (event.getBot().equals("TabNoCreate") && ++creates == 2) {
            event.setCancelled(true);
            reportLater(event.getBot());
        }
    }

    @EventHandler public void remove(BotRemoveEvent event) {
        var bot = event.getBot();
        if (bot.getName().equals("TabNoRemove") && !vetoed) {
            vetoed = true;
            event.setCancelled(true);
            reportLater(bot.getName());
        }
    }

    private void reportLater(String name) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            var bot = MinecraftServer.getServer().getBotList().getBotByName(name);
            int actualId = bot == null ? -1 : bot.getId();
            var observer = Bukkit.getPlayerExact("CarpetGuest");
            if (observer != null) observer.sendMessage("relogin-veto-" + name + "-" + actualId);
        }, 3L);
    }
}
