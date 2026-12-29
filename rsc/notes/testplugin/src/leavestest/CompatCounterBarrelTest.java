package leavestest;

import io.papermc.paper.event.block.BlockPreDispenseEvent;
import java.nio.file.Files;
import java.util.List;
import net.minecraft.advancements.predicates.ItemPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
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
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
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
            chests(player);
            clear();
            opens = 0;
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

    private void chests(ServerPlayer player) throws Exception {
        var chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH);
        level.setBlock(pos, chest, FLAGS);
        check(player.openMenu(chest.getMenuProvider(level, pos)).isPresent()
                && player.containerMenu instanceof ChestMenu single && single.getContainer().getContainerSize() == 27,
            "vanilla single chest");
        player.closeContainer();
        level.setBlock(pos, chest.setValue(ChestBlock.TYPE, ChestType.LEFT), FLAGS);
        level.setBlock(pos.east(), chest.setValue(ChestBlock.TYPE, ChestType.RIGHT), FLAGS);
        for (boolean enabled : List.of(false, true)) {
            rules.set("largeBarrel", enabled);
            for (var at : List.of(pos, pos.east())) {
                check(player.openMenu(level.getBlockState(at).getMenuProvider(level, at)).isPresent()
                        && player.containerMenu instanceof ChestMenu pair && pair.getRowCount() == 6
                        && pair.getContainer().getContainerSize() == 54
                        && pair.getBukkitView().getTopInventory() instanceof DoubleChestInventory view && view.getSize() == 54,
                    "vanilla double chest from " + at + ", largeBarrel=" + enabled);
                player.closeContainer();
            }
        }
        rules.set("largeBarrel", false);
        clear();
        enderChests();
        Bukkit.getLogger().info("[COUNTER] PASS single and double chest 27/54, playerdata ender chest 27/54/54/54/27 and slot 53");
    }

    private void enderChests() throws Exception {
        level.setBlock(pos, Blocks.ENDER_CHEST.defaultBlockState(), FLAGS);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        rules.set("largeEnderChest", false);
        var probe = PhaseTwoPlayer.create(level, "EnderProbe", pos);
        var io = level.getServer().getPlayerList().playerIo;
        var file = io.getPlayerDir().toPath().resolve(probe.getStringUUID() + ".dat");
        var backup = file.resolveSibling(file.getFileName() + "_old");
        boolean unused = Files.notExists(file) && Files.notExists(backup);
        try {
            check(unused, "unused player fixture UUID");
            var profile = probe.getGameProfile();
            check(probe.getEnderChestInventory().getContainerSize() == 27, "initial ender capacity");
            rules.set("largeEnderChest", true);
            check(probe.getEnderChestInventory().getContainerSize() == 27, "existing ender chest must wait for rejoin");
            probe.getEnderChestInventory().setItem(26, new ItemStack(Items.GOLD_INGOT, 7));
            io.save(probe);
            PhaseTwoPlayer.remove(probe);
            probe = null;
            var expanded = PhaseTwoPlayer.create(level, "EnderMenuProbe", pos);
            try {
                level.getBlockState(pos).useWithoutItem(level, expanded, hit);
                check(expanded.containerMenu instanceof ChestMenu menu && menu.getRowCount() == 6
                    && menu.getContainer() == expanded.getEnderChestInventory() && menu.getSlot(53).container == menu.getContainer(),
                    "expanded ender chest block menu");
            } finally {
                expanded.closeContainer();
                PhaseTwoPlayer.remove(expanded);
            }
            // Recreate the same non-bot profile for every login using the compressed player data on disk.
            for (int step = 0; step < 4; step++) {
                var restored = new ServerPlayer(level.getServer(), level, profile, ClientInformation.createDefault());
                try {
                    int initial = step == 0 ? 54 : 27;
                    check(restored.getBukkitEntity().getEnderChest().getSize() == initial, "pre-load ender size " + step);
                    var tag = level.getServer().getPlayerList().loadPlayerData(restored.nameAndId()).orElseThrow();
                    restored.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
                    var inventory = restored.getEnderChestInventory();
                    var bukkit = restored.getBukkitEntity().getEnderChest();
                    int size = step == 3 ? 27 : 54;
                    check(inventory.getContainerSize() == size && bukkit.getSize() == size
                            && inventory.getItem(26).is(Items.GOLD_INGOT) && inventory.getItem(26).getCount() == 7,
                        "ender data and Bukkit view after load " + step);
                    if (step == 0) {
                        inventory.setItem(53, new ItemStack(Items.EMERALD, 11));
                        rules.set("largeEnderChest", false);
                    }
                    if (size == 54) {
                        check(inventory.getItem(53).is(Items.EMERALD) && inventory.getItem(53).getCount() == 11
                                && bukkit.getItem(53) != null && bukkit.getItem(53).getAmount() == 11,
                            "occupied ender slot 53 after load " + step);
                    }
                    if (step == 2) inventory.setItem(53, ItemStack.EMPTY);
                    if (step < 3) io.save(restored);
                } finally {
                    PhaseTwoPlayer.remove(restored);
                }
            }
        } finally {
            PhaseTwoPlayer.remove(probe);
            rules.set("largeEnderChest", false);
            if (unused) {
                Files.deleteIfExists(file);
                Files.deleteIfExists(backup);
            }
        }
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
