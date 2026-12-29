package leavestest;

import io.papermc.paper.event.block.BlockPreDispenseEvent;
import java.util.List;
import net.minecraft.advancements.predicates.ItemPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.LockCode;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.DoubleChestInventory;

import static leavestest.CompatCounterTest.FLAGS;
import static leavestest.CompatCounterTest.check;

final class CompatCounterBarrelTest implements Listener {
    private enum Mode { NORMAL, DENY_OPEN, DENY_PRE, DENY_DISPENSE, DENY_CLOUD, INVALID_TARGET, REPLACE_SLOT }
    private final ServerLevel level;
    private final PhaseOneTest rules;
    private final BlockPos pos;
    private final AABB area;
    private Mode mode = Mode.NORMAL;
    private int opens, dispenses;

    CompatCounterBarrelTest(CompatCounterTest test) {
        level = test.level;
        rules = test.rules;
        pos = test.pos;
        area = new AABB(pos).inflate(2);
    }

    @EventHandler public void open(InventoryOpenEvent event) {
        if (event.getInventory() instanceof DoubleChestInventory) opens++;
        if (mode == Mode.DENY_OPEN) event.setCancelled(true);
    }

    @EventHandler public void pre(BlockPreDispenseEvent event) {
        if (mode == Mode.DENY_PRE) event.setCancelled(true);
    }

    @EventHandler public void dispense(BlockDispenseEvent event) {
        dispenses++;
        if (mode == Mode.DENY_DISPENSE) event.setCancelled(true);
        if (mode == Mode.INVALID_TARGET) event.setVelocity(new org.bukkit.util.Vector(Double.NaN, 0, 0));
        if (mode == Mode.REPLACE_SLOT) ((Container) level.getBlockEntity(pos)).setItem(0, new ItemStack(Items.APPLE));
    }

    @EventHandler public void spawn(EntitySpawnEvent event) {
        if (mode == Mode.DENY_CLOUD && event.getEntity() instanceof org.bukkit.entity.AreaEffectCloud) event.setCancelled(true);
    }

    void run(ServerPlayer player) throws Exception {
        int oldAmount = level.spigotConfig.hopperAmount;
        for (var p : positions()) check(level.isEmptyBlock(p), "barrel occupied " + p);
        check(clouds().isEmpty() && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "barrel area occupied");
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            level.spigotConfig.hopperAmount = 1;
            player.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 3.5, 180, 32);
            barrels(player);
            clear();
            cloudsAndEvents();
        } finally {
            HandlerList.unregisterAll(this);
            if (player.containerMenu instanceof ChestMenu) player.closeContainer();
            level.spigotConfig.hopperAmount = oldAmount;
            clear();
        }
        Bukkit.getLogger().info("[COUNTER] PASS large barrel locks, open veto, comparator and hopper access, dragon breath cloud and dispense callbacks");
    }

    private List<BlockPos> positions() { return List.of(pos, pos.east(), pos.west(), pos.below()); }
    private List<AreaEffectCloud> clouds() { return level.getEntitiesOfClass(AreaEffectCloud.class, area); }

    private void clear() {
        for (var p : positions()) {
            if (level.getBlockEntity(p) instanceof Container inventory) inventory.clearContent();
            level.setBlock(p, Blocks.AIR.defaultBlockState(), FLAGS);
        }
        for (var cloud : clouds()) cloud.discard();
        for (var item : level.getEntitiesOfClass(ItemEntity.class, area)) item.discard();
    }

    private void tick(BlockPos p, HopperBlockEntity hopper) {
        hopper.setCooldown(0);
        HopperBlockEntity.pushItemsTick(level, p, level.getBlockState(p), hopper);
    }

    private void barrels(ServerPlayer player) throws Exception {
        rules.set("hopperNoItemCost", false);
        rules.set("hopperSuctionDisabled", false);
        rules.set("largeBarrel", false);
        var west = Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.WEST);
        var east = west.setValue(BarrelBlock.FACING, Direction.EAST);
        level.setBlock(pos, west, FLAGS);
        level.setBlock(pos.east(), east, FLAGS);
        var first = (BarrelBlockEntity) level.getBlockEntity(pos);
        var second = (BarrelBlockEntity) level.getBlockEntity(pos.east());
        second.name = Component.literal("Outer barrel");
        second.setItem(0, new ItemStack(Items.GOLD_INGOT, 5));
        check(HopperBlockEntity.getContainerAt(level, pos) == first && west.getAnalogOutputSignal(level, pos, Direction.WEST) == 0,
            "single barrel");
        level.setBlock(pos.below(), Blocks.HOPPER.defaultBlockState(), FLAGS);
        var extract = (HopperBlockEntity) level.getBlockEntity(pos.below());
        tick(pos.below(), extract);
        check(extract.isEmpty(), "single extraction");
        rules.set("largeBarrel", true);
        for (var at : List.of(pos, pos.east())) {
            check(HopperBlockEntity.getContainerAt(level, at) instanceof CompoundContainer pair
                && pair.container1 == first && pair.container2 == second && pair.getContainerSize() == 54, "barrel order " + at);
        }
        check(west.getAnalogOutputSignal(level, pos, Direction.WEST) == 1, "shared comparator");
        tick(pos.below(), extract);
        check(extract.getItem(0).is(Items.GOLD_INGOT) && second.getItem(0).getCount() == 4, "paired extraction");
        for (int slot = 0; slot < 27; slot++) first.setItem(slot, new ItemStack(Items.STONE, 64));
        level.setBlock(pos.west(), Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST), FLAGS);
        var insert = (HopperBlockEntity) level.getBlockEntity(pos.west());
        insert.setItem(0, new ItemStack(Items.EMERALD));
        tick(pos.west(), insert);
        check(insert.isEmpty() && second.getItem(1).is(Items.EMERALD), "paired insertion");
        var menu = west.getMenuProvider(level, pos);
        check(menu != null && menu.getDisplayName().getString().equals("Outer barrel"), "paired title");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        second.lockKey = new LockCode(ItemPredicate.Builder.item().of(level.registryAccess().lookupOrThrow(Registries.ITEM), Items.TRIAL_KEY).build());
        check(player.openMenu(menu).isEmpty() && opens == 0, "far-side lock");
        second.lockKey = LockCode.NO_LOCK;
        mode = Mode.DENY_OPEN;
        var denied = player.openMenu(menu);
        check(denied.isEmpty() && opens == 1, "InventoryOpenEvent denied " + denied + "/" + opens);
        // Paper defers the close callback by one tick.
        first.recheckOpen();
        second.recheckOpen();
        check(first.openersCounter.getOpenerCount() == 0 && second.openersCounter.getOpenerCount() == 0,
            "InventoryOpenEvent cleanup " + first.openersCounter.getOpenerCount() + "/" + second.openersCounter.getOpenerCount());
        mode = Mode.NORMAL;
        check(player.openMenu(menu).isPresent() && opens == 2 && player.containerMenu instanceof ChestMenu chest
            && chest.getContainer().getContainerSize() == 54 && first.openersCounter.isOwnContainer(player)
            && second.openersCounter.isOwnContainer(player), "double menu");
        level.setBlock(pos.east(), west, FLAGS);
        check(!player.containerMenu.stillValid(player) && HopperBlockEntity.getContainerAt(level, pos) == first,
            "rotated barrel invalidates pair");
        player.closeContainer();
        rules.set("largeBarrel", false);
    }

    private void cloudsAndEvents() throws Exception {
        var state = Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.EAST);
        level.setBlock(pos, state, FLAGS);
        var dispenser = (DispenserBlockEntity) level.getBlockEntity(pos);
        var block = (DispenserBlock) state.getBlock();
        rules.set("dispenserNoItemCost", false);
        rules.set("dispensersFireDragonBreath", true);
        for (Mode veto : List.of(Mode.DENY_PRE, Mode.DENY_DISPENSE, Mode.INVALID_TARGET, Mode.REPLACE_SLOT, Mode.DENY_CLOUD)) {
            mode = veto;
            dispenses = 0;
            dispenser.setItem(0, new ItemStack(Items.DRAGON_BREATH));
            block.dispenseFrom(level, state, pos);
            check(dispenses == (veto == Mode.DENY_PRE ? 0 : 1) && clouds().isEmpty()
                && dispenser.getItem(0).is(veto == Mode.REPLACE_SLOT ? Items.APPLE : Items.DRAGON_BREATH), "dragon veto " + veto);
        }
        mode = Mode.NORMAL;
        for (boolean free : List.of(true, false)) {
            rules.set("dispenserNoItemCost", free);
            dispenser.setItem(0, new ItemStack(Items.DRAGON_BREATH, 2));
            block.dispenseFrom(level, state, pos);
            var clouds = clouds();
            check(clouds.size() == 1 && dispenser.getItem(0).getCount() == (free ? 2 : 1), "dragon cost " + free);
            var cloud = clouds.getFirst();
            check(cloud.position().equals(Vec3.atCenterOf(pos.east())) && cloud.getDuration() == 600
                && cloud.getRadius() == 3F && Math.abs(cloud.getRadiusPerTick() - 4F / 600) < 1E-7, "cloud parameters");
            cloud.discard();
        }
        rules.set("dispensersFireDragonBreath", false);
        block.dispenseFrom(level, state, pos);
        check(clouds().isEmpty() && !level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "normal dragon item");
    }
}
