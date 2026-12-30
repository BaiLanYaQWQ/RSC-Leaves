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
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.actions.ServerDropAction;
import org.leavesmc.leaves.bot.agent.actions.ServerUseItemToAction;
import org.leavesmc.leaves.entity.photographer.Photographer;

import java.lang.reflect.Proxy;

final class CompatFakeInteractionsTest implements Listener {
    private int interactions, places, entities, other;
    private int held, drops, consumed;
    private boolean denyDrop = true;
    private org.bukkit.event.Event.Result itemDecision;
    private int airClicks;

    @EventHandler public void filter(PlayerToggleSprintEvent event) { other++; }

    @EventHandler public void drop(PlayerDropItemEvent event) {
        drops++;
        if (denyDrop) event.setCancelled(true);
    }

    @EventHandler public void consume(PlayerItemConsumeEvent event) {
        consumed++;
        event.setCancelled(true);
    }

    @EventHandler public void click(PlayerInteractEvent event) {
        interactions++;
        if (itemDecision == null) return;
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.hasItem()) {
            event.setUseItemInHand(itemDecision);
            if (itemDecision == org.bukkit.event.Event.Result.ALLOW) event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
        if (event.getAction() == Action.RIGHT_CLICK_AIR) {
            airClicks++;
            event.setUseItemInHand(org.bukkit.event.Event.Result.ALLOW);
        }
    }

    @EventHandler public void place(BlockPlaceEvent event) {
        places++;
        event.setCancelled(true);
    }

    @EventHandler public void hold(PlayerItemHeldEvent event) {
        held++;
        event.setCancelled(true);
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
            new PlayerToggleSprintEvent(actor.getBukkitEntity(), true).callEvent();
            new PlayerItemHeldEvent(legacy.getBukkitEntity(), 0, 1).callEvent();
            check(interactions == 0 && other == 0 && held == 0, "photographer, legacy and unrelated player events");
            inventory(actor);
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
            var origin = actor.position();
            var offhand = actor.getOffhandItem();
            float yaw = actor.getYRot(), pitch = actor.getXRot();
            try {
                level.setBlock(block, Blocks.AIR.defaultBlockState(), 2 | 16);
                actor.snapTo(8.5, 224, 7.5, -90.0F, 58.0F);
                actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHIELD));
                check(actor.getBlockHitResult().getBlockPos().equals(support) && actor.getEntityHitResult() == null, "unobstructed supporting stone");
                itemDecision = org.bukkit.event.Event.Result.DENY;
                new org.leavesmc.leaves.bot.agent.actions.ServerUseItemAutoAction().doTick(actor);
                check(interactions == 2 && airClicks == 0 && !actor.isUsingItem() && !actor.gameMode.firedInteract,
                    "item-only block veto, interactions=" + interactions + ", air=" + airClicks + ", using=" + actor.isUsingItem());
                actor.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                actor.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                new org.leavesmc.leaves.bot.agent.actions.ServerUseItemAutoAction().doTick(actor);
                check(interactions == 4 && airClicks == 0 && !actor.isUsingItem() && !actor.gameMode.firedInteract,
                    "offhand veto, interactions=" + interactions + ", air=" + airClicks);
                itemDecision = org.bukkit.event.Event.Result.ALLOW;
                new org.leavesmc.leaves.bot.agent.actions.ServerUseItemAutoAction().doTick(actor);
                check(airClicks == 1 && actor.isUsingItem() && actor.getUsedItemHand() == InteractionHand.OFF_HAND
                    && !actor.gameMode.firedInteract, "plugin allowed offhand item while denying the block, air=" + airClicks);
            } finally {
                actor.stopUsingItem();
                actor.setItemInHand(InteractionHand.OFF_HAND, offhand);
                actor.snapTo(origin, yaw, pitch);
            }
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

    private void inventory(ServerBot actor) {
        var inv = actor.getInventory();
        var saved = inv.getContents().stream().map(ItemStack::copy).toList();
        int slot = inv.getSelectedSlot();
        int food = actor.getFoodData().getFoodLevel();
        var bounds = actor.getBoundingBox().inflate(2);
        try {
            actor.selectCarpetSlot((slot + 1) % 9);
            check(held == 1 && inv.getSelectedSlot() == slot, "hotbar veto");
            inv.clearContent();
            for (int i = 0; i < 36; i++) inv.setItem(i, new ItemStack(Items.STONE, 64));
            actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 3));
            actor.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.CARROT, 2));
            actor.getFoodData().setFoodLevel(10);
            actor.startUsingItem(InteractionHand.MAIN_HAND);
            actor.completeUsingItem();
            check(consumed == 1 && actor.getMainHandItem().getCount() == 3 && !actor.isUsingItem()
                && actor.getFoodData().getFoodLevel() == 10, "item consumption veto");
            new ServerDropAction(ServerDropAction.MAIN_HAND, false).doTick(actor);
            new ServerDropAction(ServerDropAction.ALL, true).doTick(actor);
            int stones = inv.getNonEquipmentItems().stream().filter(stack -> stack.is(Items.STONE)).mapToInt(ItemStack::getCount).sum();
            check(drops == 38 && actor.getMainHandItem().getCount() == 3 && actor.getOffhandItem().getCount() == 2
                && stones == 35 * 64 && actor.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    bounds, drop -> drop.getItem().is(Items.CARROT)).isEmpty(), "cancelled batch drops, events=" + drops + ", stones=" + stones);
            denyDrop = false;
            check(new ServerDropAction(40, false).doTick(actor) && drops == 39 && actor.getOffhandItem().getCount() == 1
                && actor.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, bounds,
                    drop -> drop.getItem().is(Items.CARROT)).size() == 1, "one approved offhand drop");
        } finally {
            actor.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, bounds,
                drop -> drop.getItem().is(Items.CARROT) || drop.getItem().is(Items.STONE) || drop.getItem().is(Items.APPLE))
                .forEach(net.minecraft.world.entity.item.ItemEntity::discard);
            actor.stopUsingItem();
            actor.getFoodData().setFoodLevel(food);
            inv.setSelectedSlot(slot);
            for (int i = 0; i < saved.size(); i++) inv.setItem(i, saved.get(i));
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("Carpet interaction " + what);
    }
}
