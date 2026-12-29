package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.block.BlockFace;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.actions.ServerUseItemToAction;
import org.leavesmc.leaves.entity.photographer.Photographer;

import java.lang.reflect.Proxy;

final class CompatFakeInteractionsTest implements Listener {
    private int interactions, places, entities, other;

    @EventHandler public void click(PlayerInteractEvent event) {
        interactions++;
    }

    @EventHandler public void place(BlockPlaceEvent event) {
        places++;
        event.setCancelled(true);
    }

    @EventHandler public void hold(PlayerItemHeldEvent event) {
        other++;
    }

    @EventHandler public void entity(PlayerInteractAtEntityEvent event) {
        entities++;
        event.setCancelled(true);
    }

    void run(ServerBot actor, ServerBot legacy) {
        var level = actor.level();
        var support = new BlockPos(9, 223, 7);
        var block = support.above();
        var oldSupport = level.getBlockState(support);
        var oldBlock = level.getBlockState(block);
        var stand = new ArmorStand(level, actor.getX(), actor.getY(), actor.getZ() + 1);
        var oldItem = actor.getMainHandItem();
        var oldLegacy = legacy.getMainHandItem();
        Bukkit.getPluginManager().registerEvents(this, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            var camera = (Photographer) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Photographer.class},
                (proxy, method, args) -> method.invoke(legacy.getBukkitEntity(), args));
            new PlayerInteractEvent(camera, Action.RIGHT_CLICK_AIR, null, null, BlockFace.SELF).callEvent();
            new PlayerInteractEvent(legacy.getBukkitEntity(), Action.RIGHT_CLICK_AIR, null, null, BlockFace.SELF).callEvent();
            new PlayerItemHeldEvent(actor.getBukkitEntity(), 0, 1).callEvent();
            check(interactions == 0 && other == 0, "photographer, legacy and unrelated player events");
            check(level.addFreshEntity(stand), "spawn stand");
            actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.NAME_TAG));
            var entityHit = new EntityHitResult(stand, stand.position().add(0, 1.7, 0));
            check(ServerUseItemToAction.useItemTo(actor, entityHit, InteractionHand.MAIN_HAND) == InteractionResult.FAIL
                && entities == 1, "entity action cancelled");
            level.setBlock(support, Blocks.STONE.defaultBlockState(), 2 | 16);
            level.setBlock(block, Blocks.AIR.defaultBlockState(), 2 | 16);
            var hit = new BlockHitResult(Vec3.atCenterOf(support), Direction.UP, support, false);
            actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GOLD_BLOCK, 2));
            actor.gameMode.useItemOn(actor, level, actor.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
            check(interactions == 1 && places == 1 && level.getBlockState(block).isAir() && actor.getMainHandItem().getCount() == 2,
                "Carpet placement cancellation");
            legacy.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GOLD_BLOCK, 2));
            legacy.gameMode.useItemOn(legacy, level, legacy.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
            check(interactions == 1 && places == 2 && level.getBlockState(block).is(Blocks.GOLD_BLOCK)
                && legacy.getMainHandItem().getCount() == 1, "Leaves legacy placement intact");
            Bukkit.getLogger().info("[FAKE] PASS Carpet interaction and placement veto, /bot, photographer and other player event filters");
        } finally {
            HandlerList.unregisterAll(this);
            stand.discard();
            actor.setItemInHand(InteractionHand.MAIN_HAND, oldItem);
            legacy.setItemInHand(InteractionHand.MAIN_HAND, oldLegacy);
            level.setBlock(block, oldBlock, 2 | 16);
            level.setBlock(support, oldSupport, 2 | 16);
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("Carpet interaction " + what);
    }
}
