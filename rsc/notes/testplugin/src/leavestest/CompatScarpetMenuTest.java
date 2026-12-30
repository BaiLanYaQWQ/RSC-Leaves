package leavestest;

import carpet.script.value.ScreenValue.ScarpetScreenHandlerListener;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import org.bukkit.Bukkit;
import org.bukkit.event.inventory.InventoryCloseEvent;

/** A closing screen must not leave a new menu open on only one side of the connection. */
final class CompatScarpetMenuTest implements ScarpetScreenHandlerListener {
    private static final SimpleMenuProvider MENU = new SimpleMenuProvider(
        (id, inventory, ignored) -> ChestMenu.oneRow(id, inventory), Component.literal("RSC close"));
    private int closed;

    static void run() {
        var level = MinecraftServer.getServer().overworld();
        var player = PhaseTwoPlayer.create(level, "CSMenu", new BlockPos(8, 224, 8));
        try {
            var listener = new CompatScarpetMenuTest();
            for (boolean unloaded : new boolean[]{false, true}) {
                if (player.openMenu(MENU).isEmpty()) throw new AssertionError("open before close");
                player.containerMenu.addSlotListener(listener);
                long generation = player.carpetMenuGeneration;
                if (unloaded) player.closeUnloadedInventory(InventoryCloseEvent.Reason.UNKNOWN);
                else player.closeContainer();
                if (player.carpetClosingMenu || player.containerMenu != player.inventoryMenu
                    || player.carpetMenuGeneration != generation + 1 || listener.closed != (unloaded ? 2 : 1))
                    throw new AssertionError("session close, unloaded=" + unloaded + ", callbacks=" + listener.closed);
                player.closeUnloadedInventory(InventoryCloseEvent.Reason.UNKNOWN);
                if (player.carpetMenuGeneration != generation + 1)
                    throw new AssertionError("empty inventory close invalidated another session");
            }
            if (player.openMenu(MENU).isEmpty()) throw new AssertionError("guard not released");
            player.closeContainer();
        } finally {
            PhaseTwoPlayer.remove(player);
        }
        Bukkit.getLogger().info("[SCARPET-MENU] PASS close re-entry, unload generation and next open");
    }

    @Override public void onClose(ServerPlayer player) {
        closed++;
        if (!player.carpetClosingMenu || player.openMenu(MENU).isPresent())
            throw new AssertionError("reopened a closing screen");
        player.doCloseContainer();
    }

    @Override public boolean onSlotClick(ServerPlayer player, ContainerInput type, int slot, int button) { return false; }
    @Override public boolean onButtonClick(ServerPlayer player, int button) { return false; }
    @Override public boolean onSelectRecipe(ServerPlayer player, RecipeHolder<?> recipe, boolean all) { return false; }
    @Override public void slotChanged(AbstractContainerMenu container, int index, ItemStack stack) {}
    @Override public void dataChanged(AbstractContainerMenu container, int id, int value) {}
}
