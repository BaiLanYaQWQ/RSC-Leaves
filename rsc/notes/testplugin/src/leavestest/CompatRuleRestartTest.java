package leavestest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

/** Runs once per boot on the same world as the 494-rule protocol round trip. */
public final class CompatRuleRestartTest extends JavaPlugin {
    @Override public void onEnable() {
        String stage = System.getProperty("carpet.test.ruleStage", "");
        if (!Set.of("roundtrip", "loaded", "restored").contains(stage) || !Files.isRegularFile(Path.of("rule-test-only"))) return;
        Bukkit.getScheduler().runTaskLater(this, () -> verify(stage), 5L);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private void verify(String stage) {
        check(Bukkit.getOnlinePlayers().isEmpty() && Bukkit.isPrimaryThread(), "isolated restart required");
        boolean enabled = stage.equals("loaded");
        var level = MinecraftServer.getServer().overworld();
        var loaded = carpet.script.external.ScarpetRuntime.of(level.getServer()).loadedApps();
        check(loaded.contains("rsc_autoload") == !enabled && !loaded.contains("rsc_transient"),
            "unexpected autoload on " + stage + ": " + loaded);
        var location = new BlockPos(6, 30, 6);
        level.getChunkAt(location);
        var cart = new Minecart(EntityTypes.MINECART, level);
        check(enabled ? cart.getBehavior() instanceof NewMinecartBehavior : cart.getBehavior() instanceof OldMinecartBehavior,
            "new minecart movement after restart " + stage);

        if (stage.equals("roundtrip")) {
            check(level.isEmptyBlock(location), "occupied fixture");
            level.setBlockAndUpdate(location, Blocks.SHULKER_BOX.defaultBlockState());
        }
        var existing = (ShulkerBoxBlockEntity) level.getBlockEntity(location);
        if (stage.equals("roundtrip")) existing.setItem(26, new ItemStack(Items.QUARTZ, 11));
        if (enabled) existing.setItem(53, new ItemStack(Items.AMETHYST_SHARD, 37));
        existing.setChanged();
        int size = stage.equals("roundtrip") ? 27 : 54;
        check(existing.getContainerSize() == size && existing.getSlotsForFace(Direction.DOWN).length == size,
            "persisted box and hopper slots " + stage);
        check(existing.getItem(26).is(Items.QUARTZ) && existing.getItem(26).getCount() == 11, "lost original slot 26");
        if (size == 54) check(existing.getItem(53).is(Items.AMETHYST_SHARD) && existing.getItem(53).getCount() == 37,
            "lost extended slot 53 " + stage);
        var freshPos = location.east();
        level.setBlockAndUpdate(freshPos, Blocks.SHULKER_BOX.defaultBlockState());
        var fresh = (ShulkerBoxBlockEntity) level.getBlockEntity(freshPos);
        check(fresh.getContainerSize() == (enabled ? 54 : 27), "new box after restart " + stage);
        level.removeBlock(freshPos, false);
        var player = PhaseTwoPlayer.create(level, "RscRestart", location);
        try {
            var menu = new ShulkerBoxMenu(23, player.getInventory(), existing);
            check(menu.getType() == (size == 54 ? MenuType.GENERIC_9x6 : MenuType.SHULKER_BOX)
                && menu.slots.size() == size + 36 && menu.getSlot(size - 1).getItem() == existing.getItem(size - 1),
                "visible menu slots after restart " + stage);
        } finally {
            PhaseTwoPlayer.remove(player);
        }
        getLogger().info("[RESTART] PASS " + stage + " new=" + fresh.getContainerSize()
            + " existing=" + size + " autoload=" + loaded.contains("rsc_autoload") + " minecart=" + cart.getBehavior().getClass().getSimpleName());
    }
}
