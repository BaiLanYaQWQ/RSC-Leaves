package leavestest;

import io.papermc.paper.event.block.BlockPreDispenseEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.List;

import static net.minecraft.core.Direction.*;
import static net.minecraft.world.InteractionHand.*;

/** Synchronous, opt-in isolated server only. No packet injection, scheduled tasks or persistent bots. */
final class PhaseTwoRotationTest implements Listener {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE;
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;
    private ServerPlayer player;
    private BlockPos source;
    private enum Mode { NORMAL, DENY_BLOCK, DENY_ITEM, REPLACE_BLOCK, DENY_PRE, DENY_DISPENSE, REPLACE_ITEM, SWAP_ITEMS }
    private Mode mode = Mode.NORMAL;
    private int interactions, placements, pre, dispenses, drops;
    private Material dropped;

    PhaseTwoRotationTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        pos = new BlockPos(spawn.getBlockX() + 40, level.getMaxY() - 16, spawn.getBlockZ());
    }

    void run() throws Exception {
        check(Boolean.getBoolean("carpet.phase1.test") && Boolean.getBoolean("carpet.phase2.test") && Bukkit.isPrimaryThread(), "isolated test only");
        // Remove the piston base before the head even on failure (legacy Leaves removal behavior).
        var area = List.of(pos.south(), pos, pos.east(), pos.west(), pos.above(), pos.below(), pos.north(), pos.east().above(), pos.east().below());
        for (BlockPos p : area) check(level.getBlockState(p).is(Blocks.AIR), "occupied fixture " + p);
        boolean flip = GeneralCompatConfig.flippinCactus, rotate = GeneralCompatConfig.rotatorBlock;
        boolean fix = GeneralCompatConfig.placementRotationFix, wrench = LeavesConfig.modify.redstoneShearsWrench;
        try {
            player = PhaseTwoPlayer.create(level, "P2Rotor", pos);
            check(player.mayBuild() && level.mayInteract(player, pos), "player needs build permission outside spawn protection");
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            hand();
            placement();
            dispenser();
            multipart();
        } finally {
            HandlerList.unregisterAll(this);
            LeavesConfig.modify.redstoneShearsWrench = wrench;
            GeneralCompatConfig.flippinCactus = flip;
            GeneralCompatConfig.rotatorBlock = rotate;
            GeneralCompatConfig.placementRotationFix = fix;
            try {
                for (BlockPos p : area) clear(p);
            } finally {
                PhaseTwoPlayer.remove(player);
            }
        }
        Bukkit.getLogger().info("[PHASE2C] PASS cactus six-way cycle, sneak reverse, hopper five-way cycle, offhand placement, wrench, dispenser axes, pistons and event vetoes");
    }

    @EventHandler public void interact(PlayerInteractEvent event) {
        if (event.getPlayer() != player.getBukkitEntity()) return;
        interactions++;
        switch (mode) {
            case DENY_BLOCK -> event.setUseInteractedBlock(Event.Result.DENY);
            case DENY_ITEM -> event.setUseItemInHand(Event.Result.DENY);
            case REPLACE_BLOCK -> put(pos, Blocks.STONE.defaultBlockState());
        }
    }

    @EventHandler public void placed(BlockPlaceEvent event) {
        if (event.getPlayer() == player.getBukkitEntity()) placements++;
    }

    private boolean isSource(org.bukkit.block.Block block) {
        return source != null && block.getWorld() == level.getWorld() && source.getX() == block.getX()
            && source.getY() == block.getY() && source.getZ() == block.getZ();
    }

    @EventHandler public void before(BlockPreDispenseEvent event) {
        if (!isSource(event.getBlock())) return;
        pre++;
        if (mode == Mode.DENY_PRE) event.setCancelled(true);
    }

    @EventHandler public void dispense(BlockDispenseEvent event) {
        if (!isSource(event.getBlock())) return;
        if (++dispenses > 4) { // Fail by event count instead of overflowing even if the guard regresses.
            event.setCancelled(true);
            return;
        }
        if (mode == Mode.SWAP_ITEMS) {
            event.setItem(new org.bukkit.inventory.ItemStack(event.getItem().getType() == Material.CACTUS ? Material.STICK : Material.CACTUS));
        }
        if (mode == Mode.DENY_DISPENSE) event.setCancelled(true);
        if (mode == Mode.REPLACE_ITEM && event.getItem().getType() == Material.CACTUS) {
            event.setItem(new org.bukkit.inventory.ItemStack(Material.STONE));
        }
    }

    @EventHandler public void drop(ItemSpawnEvent event) {
        var loc = event.getLocation();
        if (source == null || loc.getWorld() != level.getWorld() || !source.closerThan(new BlockPos(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ()), 3)) return;
        dropped = event.getEntity().getItemStack().getType();
        drops++;
        event.setCancelled(true); // observe vanilla ejection without leaving an item entity
    }

    private void hand() throws Exception {
        rules.set("rotatorBlock", true);
        rules.set("flippinCactus", false);
        player.setItemInHand(MAIN_HAND, new ItemStack(Items.CACTUS, 3));
        var log = Blocks.OAK_LOG.defaultBlockState();
        put(pos, log);
        click(MAIN_HAND, NORTH);
        check(state() == log, "disabled hand");
        rules.set("flippinCactus", true);
        for (Mode veto : List.of(Mode.DENY_BLOCK, Mode.DENY_ITEM)) {
            mode = veto;
            click(MAIN_HAND, NORTH);
            check(state() == log, "interact " + veto);
        }
        mode = Mode.REPLACE_BLOCK;
        click(MAIN_HAND, NORTH);
        check(state().is(Blocks.STONE), "stale state after interact");
        mode = Mode.NORMAL;
        put(pos, log);
        player.getAbilities().mayBuild = false;
        click(MAIN_HAND, NORTH);
        check(state() == log, "mayBuild");
        player.getAbilities().mayBuild = true;
        player.setShiftKeyDown(true);
        click(MAIN_HAND, NORTH);
        check(state() == log, "secondary use");
        player.setShiftKeyDown(false);
        var cooldowns = player.getCooldowns();
        cooldowns.addCooldown(player.getMainHandItem(), 10);
        click(MAIN_HAND, NORTH);
        check(state() == log, "cooldown");
        cooldowns.removeCooldown(cooldowns.getCooldownGroup(player.getMainHandItem()));
        player.setItemInHand(OFF_HAND, new ItemStack(Items.CACTUS));
        click(OFF_HAND, NORTH);
        check(state() == log, "offhand click must not flip even with two cacti");
        player.setItemInHand(OFF_HAND, ItemStack.EMPTY);
        for (var axis : List.of(Axis.X, Axis.Z, Axis.Y)) {
            check(click(MAIN_HAND, NORTH).consumesAction() && state().getValue(RotatedPillarBlock.AXIS) == axis, "pillar " + axis);
        }
        var slab = Blocks.STONE_SLAB.defaultBlockState();
        flip(slab, UP, slab.setValue(SlabBlock.TYPE, SlabType.TOP));
        var both = slab.setValue(SlabBlock.TYPE, SlabType.DOUBLE);
        flip(both, NORTH, both);
        var stair = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, NORTH).setValue(StairBlock.HALF, Half.BOTTOM);
        flip(stair, UP, stair.setValue(StairBlock.HALF, Half.TOP));
        flip(stair, NORTH, stair.setValue(StairBlock.FACING, WEST)); // exact half boundary
        flip(stair, SOUTH, stair.setValue(StairBlock.FACING, EAST));
        var rail = Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH);
        put(pos.below(), Blocks.STONE.defaultBlockState());
        flip(rail, UP, rail.setValue(RailBlock.SHAPE, RailShape.EAST_WEST));
        clear(pos.below());
        var piston = Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, NORTH);
        for (Block block : List.of(Blocks.OBSERVER, Blocks.PISTON, Blocks.STICKY_PISTON, Blocks.DISPENSER, Blocks.DROPPER, Blocks.END_ROD)) {
            var initial = block.defaultBlockState().setValue(DirectionalBlock.FACING, NORTH);
            put(pos, initial);
            var originalEntity = level.getBlockEntity(pos);
            for (Direction next : List.of(EAST, SOUTH, WEST, UP, DOWN, NORTH)) {
                check(click(MAIN_HAND, NORTH).consumesAction() && state() == initial.setValue(DirectionalBlock.FACING, next),
                    "six-way cycle " + block + " -> " + next);
                check(level.getBlockEntity(pos) == originalEntity, "lost block entity " + block);
            }
            player.setShiftKeyDown(true);
            try {
                for (Direction facing : Direction.values()) {
                    flip(initial.setValue(DirectionalBlock.FACING, facing), UP, initial.setValue(DirectionalBlock.FACING, facing.getOpposite()));
                }
                for (Mode veto : List.of(Mode.DENY_ITEM, Mode.DENY_BLOCK)) {
                    mode = veto;
                    flip(initial, UP, initial);
                }
            } finally {
                mode = Mode.NORMAL;
                player.setShiftKeyDown(false);
            }
        }
        var extended = piston.setValue(PistonBaseBlock.EXTENDED, true);
        flip(extended, NORTH, extended);
        var hopper = Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, NORTH);
        put(pos, hopper);
        for (Direction next : List.of(EAST, SOUTH, WEST, DOWN, NORTH)) {
            check(click(MAIN_HAND, UP).consumesAction() && state() == hopper.setValue(HopperBlock.FACING, next), "hopper output " + next);
        }
        var observer = Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, NORTH);
        put(pos.east(), observer.setValue(ObserverBlock.FACING, WEST));
        flip(observer, UP, observer.setValue(ObserverBlock.FACING, EAST));
        check(!level.getBlockTicks().hasScheduledTick(pos.east(), Blocks.OBSERVER), "hand flip sent shape update");
        clear(pos.east());
        check(player.getMainHandItem().getCount() == 3, "cactus consumed");
        LeavesConfig.modify.redstoneShearsWrench = true;
        player.setItemInHand(MAIN_HAND, new ItemStack(Items.SHEARS));
        put(pos, observer);
        check(click(MAIN_HAND, UP).consumesAction() && state() != observer, "Leaves shears wrench");
    }

    private void placement() throws Exception {
        put(pos, Blocks.STONE.defaultBlockState());
        player.setItemInHand(OFF_HAND, new ItemStack(Items.CACTUS));
        player.setYRot(0); player.setYHeadRot(90); player.setXRot(0);
        for (boolean enabled : List.of(false, true)) {
            rules.set("flippinCactus", enabled);
            check(place(Items.LOOM, UP).getValue(HorizontalDirectionalBlock.FACING) == (enabled ? SOUTH : NORTH), "horizontal placement");
            check(place(Items.HOPPER, EAST).getValue(HopperBlock.FACING) == (enabled ? EAST : WEST), "hopper side");
            check(place(Items.HOPPER, UP).getValue(HopperBlock.FACING) == DOWN, "hopper vertical clamp");
            for (boolean fix : List.of(false, true)) {
                rules.set("placementRotationFix", fix);
                Direction normal = fix ? SOUTH : WEST;
                check(place(Items.OBSERVER, UP).getValue(ObserverBlock.FACING) == (enabled ? normal.getOpposite() : normal), "yaw/fix " + fix);
            }
            player.setXRot(85);
            check(place(Items.OBSERVER, UP).getValue(ObserverBlock.FACING) == (enabled ? UP : DOWN), "pitch");
            player.setXRot(0);
        }
        player.setItemInHand(OFF_HAND, ItemStack.EMPTY);
        check(place(Items.HOPPER, EAST).getValue(HopperBlock.FACING) == WEST, "no offhand cactus");
    }

    private void dispenser() throws Exception {
        var observer = Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, NORTH);
        rules.set("rotatorBlock", false);
        put(pos, observer);
        fire(Blocks.DISPENSER, EAST, Items.CACTUS, Mode.NORMAL, Material.CACTUS);
        check(state() == observer, "disabled dispenser");
        rules.set("rotatorBlock", true);
        rules.set("flippinCactus", false);
        fire(Blocks.DROPPER, EAST, Items.CACTUS, Mode.NORMAL, Material.CACTUS);
        fire(Blocks.DISPENSER, EAST, Items.STONE, Mode.NORMAL, Material.STONE);
        fire(Blocks.DISPENSER, EAST, Items.CACTUS, Mode.DENY_PRE, null);
        fire(Blocks.DISPENSER, EAST, Items.CACTUS, Mode.DENY_DISPENSE, null);
        fire(Blocks.DISPENSER, EAST, Items.CACTUS, Mode.REPLACE_ITEM, Material.STONE);
        fire(Blocks.DISPENSER, EAST, Items.CACTUS, Mode.SWAP_ITEMS, null);
        fire(Blocks.DISPENSER, EAST, Items.STICK, Mode.SWAP_ITEMS, null);
        check(state() == observer, "dropper/non-cactus/event veto/replacement");
        // The very next activation must not inherit the forwarding guard.
        turn(observer, EAST, observer.setValue(ObserverBlock.FACING, DOWN));
        turn(observer, WEST, observer.setValue(ObserverBlock.FACING, UP));
        turn(observer, SOUTH, observer.setValue(ObserverBlock.FACING, SOUTH));
        var four = Blocks.LOOM.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, NORTH);
        turn(four, DOWN, four.setValue(HorizontalDirectionalBlock.FACING, WEST));
        turn(four, UP, four.setValue(HorizontalDirectionalBlock.FACING, EAST));
        var hopper = Blocks.HOPPER.defaultBlockState();
        turn(hopper, EAST, hopper);
        turn(hopper.setValue(HopperBlock.FACING, NORTH), DOWN, hopper.setValue(HopperBlock.FACING, EAST));
        var piston = Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, NORTH);
        var extended = piston.setValue(PistonBaseBlock.EXTENDED, true);
        turn(extended, EAST, extended);
        put(pos.below(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        turn(piston, EAST, piston); // powered and able to extend
        put(pos.north(), Blocks.OBSIDIAN.defaultBlockState());
        turn(piston, EAST, piston.setValue(PistonBaseBlock.FACING, DOWN)); // powered but blocked
        clear(pos.below()); clear(pos.north());
        var stone = Blocks.STONE.defaultBlockState();
        turn(stone, EAST, stone);
    }

    private void multipart() throws Exception {
        rules.set("flippinCactus", true);
        player.setItemInHand(MAIN_HAND, new ItemStack(Items.CACTUS));
        var left = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.HINGE, DoorHingeSide.LEFT);
        var right = left.setValue(DoorBlock.HINGE, DoorHingeSide.RIGHT);
        var topLeft = left.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
        var topRight = right.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
        put(pos.below(), Blocks.STONE.defaultBlockState());
        put(pos.east().below(), Blocks.STONE.defaultBlockState());
        put(pos, left); put(pos.above(), topLeft);
        put(pos.east(), right); put(pos.east().above(), topRight);
        untouched(left);
        check(level.getBlockState(pos.above()) == topLeft && level.getBlockState(pos.east()) == right
            && level.getBlockState(pos.east().above()) == topRight, "double doors");
        clear(pos.east().above()); clear(pos.east().below()); clear(pos.below());

        var first = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, NORTH).setValue(ChestBlock.TYPE, ChestType.LEFT);
        var second = first.setValue(ChestBlock.TYPE, ChestType.RIGHT);
        put(pos.above(), Blocks.STONE.defaultBlockState()); // prevent opening the inventory
        put(pos, first); put(pos.east(), second);
        var a = level.getBlockEntity(pos);
        var b = level.getBlockEntity(pos.east());
        untouched(first);
        check(level.getBlockState(pos.east()) == second && a != null && b != null && a == level.getBlockEntity(pos)
            && b == level.getBlockEntity(pos.east()), "double chest halves and inventories");
        clear(pos.above()); clear(pos.east());

        var base = Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, NORTH).setValue(PistonBaseBlock.EXTENDED, true);
        var head = Blocks.PISTON_HEAD.defaultBlockState().setValue(PistonHeadBlock.FACING, NORTH);
        put(pos.south(), base); put(pos, head);
        untouched(head);
        check(level.getBlockState(pos.south()) == base, "attached piston base");
    }

    private void untouched(BlockState expected) {
        click(MAIN_HAND, NORTH);
        check(state() == expected, "hand split " + expected);
        fire(Blocks.DISPENSER, EAST, Items.CACTUS, Mode.NORMAL, null);
        check(state() == expected, "dispenser split " + expected);
    }

    private void fire(Block block, Direction face, Item item, Mode action, Material expectedDrop) {
        source = pos.relative(face.getOpposite());
        mode = action;
        pre = dispenses = drops = 0;
        dropped = null;
        BlockState before = state();
        try {
            var dispenser = block.defaultBlockState().setValue(DispenserBlock.FACING, face);
            put(source, dispenser);
            var inventory = (DispenserBlockEntity) level.getBlockEntity(source);
            inventory.setItem(0, new ItemStack(item, 3));
            ((DispenserBlock) block).dispenseFrom(level, dispenser, source);
            int expectedEvents = switch (action) {
                case DENY_PRE -> 0;
                case REPLACE_ITEM -> 2;
                case SWAP_ITEMS -> item == Items.CACTUS ? 2 : 3;
                default -> 1;
            };
            check(pre == 1 && dispenses == expectedEvents, "dispense events " + action + ": " + pre + "/" + dispenses);
            check(dropped == expectedDrop && drops == (expectedDrop == null ? 0 : 1), "unexpected ejection: " + dropped);
            boolean vanilla = expectedDrop != null && action != Mode.REPLACE_ITEM;
            check(inventory.getItem(0).is(item) && inventory.getItem(0).getCount() == (vanilla ? 2 : 3), "dispense cost " + action);
            if (vanilla || action != Mode.NORMAL) check(state() == before, "target changed on " + action);
        } finally {
            clear(source);
            source = null;
            mode = Mode.NORMAL;
        }
    }

    private void turn(BlockState initial, Direction axis, BlockState expected) {
        put(pos, initial);
        fire(Blocks.DISPENSER, axis, Items.CACTUS, Mode.NORMAL, null);
        check(state() == expected, "dispenser " + axis + ": wanted " + expected + ", got " + state());
    }

    private BlockState place(Item item, Direction face) {
        player.setItemInHand(MAIN_HAND, new ItemStack(item));
        int before = placements;
        check(click(MAIN_HAND, face).consumesAction() && placements == before + 1, "BlockPlaceEvent " + item);
        var placed = pos.relative(face);
        var result = level.getBlockState(placed);
        clear(placed);
        return result;
    }

    private void flip(BlockState initial, Direction face, BlockState expected) {
        put(pos, initial);
        var result = click(MAIN_HAND, face);
        check(state() == expected && (expected == initial || result.consumesAction()), "hand " + face + ": wanted " + expected + ", got " + state());
    }

    private InteractionResult click(InteractionHand hand, Direction face) {
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).relative(face, 0.5), face, pos, false);
        int before = interactions;
        var result = player.gameMode.useItemOn(player, level, player.getItemInHand(hand), hand, hit);
        check(interactions == before + 1, "PlayerInteractEvent");
        return result;
    }

    private BlockState state() { return level.getBlockState(pos); }
    private void put(BlockPos p, BlockState state) { level.setBlock(p, state, QUIET); }
    private void clear(BlockPos p) {
        if (level.getBlockEntity(p) instanceof DispenserBlockEntity inventory) inventory.clearContent();
        put(p, Blocks.AIR.defaultBlockState());
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError("rotation: " + message); }
}
