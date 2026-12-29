package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.carpet.CarpetAmsPlayerActions;
import org.leavesmc.leaves.carpet.CarpetClientCommandResult;

final class CompatFakeRealActionsTest implements Listener {
    private final PhaseOneTest rules;
    private boolean veto;

    CompatFakeRealActionsTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void hotbar(PlayerItemHeldEvent event) {
        if (veto) event.setCancelled(true);
    }

    @EventHandler public void swap(PlayerSwapHandItemsEvent event) {
        if (veto) event.setCancelled(true);
    }

    void run() throws Exception {
        var server = MinecraftServer.getServer();
        var player = PhaseTwoPlayer.create(server.overworld(), "CFControl", new BlockPos(2, 224, 2));
        var stranger = PhaseTwoPlayer.create(server.overworld(), "CFGuest", new BlockPos(3, 224, 3));
        var operators = server.getPlayerList();
        boolean op = false;
        Bukkit.getPluginManager().registerEvents(this, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            var dispatcher = server.getCommands().getDispatcher();
            var source = player.createCommandSourceStack().withSuppressedOutput();
            var other = stranger.createCommandSourceStack().withSuppressedOutput();
            var console = server.createCommandSourceStack().withSuppressedOutput();
            var throughClient = source.withSource(new CarpetClientCommandResult(player, false));
            String prefix = "player CFControl ";
            rules.set("commandPlayer", "true");
            rules.set("realPlayerControlDisabled", false);
            check(CarpetAmsPlayerActions.allowed(source, player) && !CarpetAmsPlayerActions.allowed(other, player)
                && CarpetAmsPlayerActions.allowed(console, player), "self, stranger and console");
            check(!CarpetAmsPlayerActions.allowed(other.withEntity(player), player)
                && !CarpetAmsPlayerActions.allowed(console.withEntity(player), player), "execute as");
            check(dispatcher.execute(prefix + "hotbar 3", other.withEntity(player)) == 0, "reject delegated sender");
            check(dispatcher.execute(prefix + "hotbar 2", throughClient) == 1 && player.getInventory().getSelectedSlot() == 1,
                "authenticated client hotbar");
            veto = true;
            check(dispatcher.execute(prefix + "hotbar 4", source) == 0 && player.getInventory().getSelectedSlot() == 1, "held item veto");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COPPER_INGOT, 4));
            check(dispatcher.execute(prefix + "swapHands once", source) == 1, "schedule swap");
            CarpetAmsPlayerActions.tick(player);
            check(player.getMainHandItem().getCount() == 4, "swap event veto");
            veto = false;
            check(dispatcher.execute(prefix + "swapHands interval 2", source) == 1, "swap interval");
            CarpetAmsPlayerActions.tick(player);
            check(player.getOffhandItem().isEmpty(), "swap delayed");
            CarpetAmsPlayerActions.tick(player);
            check(player.getOffhandItem().getCount() == 4, "swap fired");
            check(dispatcher.execute(prefix + "move forward", source) == 1 && dispatcher.execute(prefix + "move left", source) == 1,
                "move");
            CarpetAmsPlayerActions.tick(player);
            check(player.zza > 0 && player.xxa > 0, "both axes");
            rules.set("realPlayerControlDisabled", true);
            CarpetAmsPlayerActions.tick(player);
            check(player.zza == 0 && player.xxa == 0 && dispatcher.execute(prefix + "hotbar 5", source) == 0
                    && !CarpetAmsPlayerActions.allowed(console, player), "rule invalidation");
            operators.op(stranger.nameAndId());
            op = true;
            check(!CarpetAmsPlayerActions.allowed(other, player), "disabled for operator");
            rules.set("realPlayerControlDisabled", false);
            check(CarpetAmsPlayerActions.allowed(other, player) && !CarpetAmsPlayerActions.allowed(other.withEntity(player), player),
                "operator identity");
            check(dispatcher.execute(prefix + "look east", source) == 1 && player.getYRot() == -90.0f, "player look");
            check(dispatcher.execute(prefix + "kill", source) == 0 && player.isAlive(), "real kill prohibited");
            check(dispatcher.execute(prefix + "respawn", source) == 0 && player.isAlive(), "live respawn prohibited");
            check(dispatcher.execute(prefix + "stop", source) == 1, "stop");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHIELD));
            var release = new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN);
            check(dispatcher.execute(prefix + "use continuous", source) == 1, "continuous shield");
            CarpetAmsPlayerActions.tick(player);
            check(player.isUsingItem(), "shield raised");
            player.connection.handlePlayerAction(release);
            check(player.isUsingItem(), "client release interrupted continuous use");
            check(dispatcher.execute(prefix + "use interval 1", source) == 1, "replace with one-tick interval");
            CarpetAmsPlayerActions.tick(player);
            check(player.isUsingItem(), "interval shield raised");
            player.connection.handlePlayerAction(release);
            check(!player.isUsingItem(), "interval release blocked");
            check(dispatcher.execute(prefix + "stop", source) == 1, "stop interval");
            player.startUsingItem(InteractionHand.MAIN_HAND);
            check(player.isUsingItem(), "manual shield raised");
            player.connection.handlePlayerAction(release);
            check(!player.isUsingItem(), "manual release after stop");
            check(dispatcher.getRoot().getChild("player").getChild("player").getChild("attach") != null, "attach alias");
            Bukkit.getLogger().info("[FAKE] PASS real action ownership, OP, console, client sender, impersonation rejection, timing, cancellation and disabled rule");
        } finally {
            CarpetAmsPlayerActions.stop(player);
            HandlerList.unregisterAll(this);
            if (op) operators.deop(stranger.nameAndId());
            rules.set("realPlayerControlDisabled", false);
            rules.set("commandPlayer", "ops");
            PhaseTwoPlayer.remove(player);
            PhaseTwoPlayer.remove(stranger);
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Carpet real action " + detail);
    }
}
