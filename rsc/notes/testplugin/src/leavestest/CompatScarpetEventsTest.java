package leavestest;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;

/** Opt-in fixtures for the survival client in compat_scarpet.py. */
final class CompatScarpetEventsTest implements Listener {
    private static boolean probe(Player player, String operation) {
        if (!player.getName().equals("CarpetTester") || !player.getScoreboardTags().contains("rsc_probe_" + operation)) return false;
        if (!player.addScoreboardTag("rsc_seen_" + operation)) player.addScoreboardTag("rsc_duplicate_" + operation);
        return true;
    }

    @EventHandler
    public void rightClick(PlayerInteractEvent event) {
        if (event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) probe(event.getPlayer(), "click");
    }

    @EventHandler
    public void place(BlockPlaceEvent event) {
        if (probe(event.getPlayer(), "place")) event.setCancelled(true);
    }

    @EventHandler
    public void interact(PlayerInteractAtEntityEvent event) {
        if (probe(event.getPlayer(), "entity")) event.setCancelled(true);
    }

    @EventHandler
    public void damage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && probe(player, "damage")) event.setCancelled(true);
    }

    @EventHandler
    public void death(PlayerDeathEvent event) {
        if (probe(event.getEntity(), "death")) {
            event.setCancelled(true);
            event.setReviveHealth(13.0);
        }
    }
}
