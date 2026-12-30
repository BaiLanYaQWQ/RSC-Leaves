package leavestest;

import io.papermc.paper.event.block.BlockPreDispenseEvent;
import java.util.List;
import net.minecraft.advancements.predicates.ItemPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.LockCode;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.util.HopperCounter;

final class PhaseFourContainerTest implements Listener {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos = new BlockPos(7, 202, 7);
    private final AABB area = new AABB(pos).inflate(3);
    private boolean veto;
    private int opens, preDispenses, moves;

    PhaseFourContainerTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void open(InventoryOpenEvent event) { opens++; if (veto) event.setCancelled(true); }
    @EventHandler public void dispense(BlockPreDispenseEvent event) { preDispenses++; if (veto) event.setCancelled(true); }
    @EventHandler public void move(InventoryMoveItemEvent event) { moves++; if (veto) event.setCancelled(true); }
    @EventHandler public void destroy(BlockBreakEvent event) { if (veto) event.setCancelled(true); }

    void run() throws Exception {
        check(level.isFlat() && Bukkit.getOnlinePlayers().isEmpty() && level.getChunkIfLoaded(pos) != null
            && drops().isEmpty(), "container fixture");
        for (var p : List.of(pos, pos.east(), pos.above(), pos.below())) check(level.isEmptyBlock(p), "occupied " + p);
        var player = PhaseTwoPlayer.create(level, "PhaseContainer", pos);
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            try {
                CarpetRuleRegistry.get("forceOpenContainer").parse("true");
                throw new AssertionError("invalid forceOpenContainer value accepted");
            } catch (IllegalArgumentException expected) {}
            for (GameType mode : List.of(GameType.SURVIVAL, GameType.CREATIVE)) {
                player.setGameMode(mode);
                for (String force : List.of("false", "shulker_box", "any")) {
                    rules.set("forceOpenContainer", force);
                    for (boolean creative : List.of(false, true)) {
                        rules.set("creativeOpenContainerForcibly", creative);
                        for (Block block : List.of(Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.ENDER_CHEST, Blocks.SHULKER_BOX)) {
                            boolean allowed = force.equals("any") || force.equals("shulker_box") && block == Blocks.SHULKER_BOX
                                || creative && player.isCreative();
                            open(player, block, allowed, false);
                        }
                    }
                }
            }
            player.setGameMode(GameType.SURVIVAL);
            open(player, Blocks.CHEST, false, true);
            veto = true;
            open(player, Blocks.SHULKER_BOX, true, false);
            veto = false;
            rules.set("forceOpenContainer", "false");
            rules.set("creativeOpenContainerForcibly", false);
            player.setGameMode(GameType.CREATIVE);
            for (boolean disabled : List.of(false, true)) {
                rules.set("creativeShulkerBoxDropsDisabled", disabled);
                put(pos, Blocks.DYED_SHULKER_BOX.pick(DyeColor.BLUE)).setItem(1, new ItemStack(Items.EMERALD, 3));
                veto = true;
                player.gameMode.destroyBlock(pos);
                check(!level.isEmptyBlock(pos) && drops().isEmpty(), "creative break veto");
                veto = false;
                player.gameMode.destroyBlock(pos);
                check(level.isEmptyBlock(pos) && drops().size() == (disabled ? 0 : 1), "creative shulker drop " + disabled);
                if (!disabled) check(drops().getFirst().getItem().is(Items.DYED_SHULKER_BOX.pick(DyeColor.BLUE)), "shulker item");
                clear();
            }
            hopper();
            for (boolean free : List.of(false, true)) {
                for (boolean dropper : List.of(false, true)) {
                    rules.set("dropperNoItemCost", dropper == free);
                    rules.set("dispenserNoItemCost", dropper != free);
                    dispense(dropper, false, free);
                    if (dropper) dispense(true, true, free);
                }
            }
        } finally {
            HandlerList.unregisterAll(this);
            player.closeContainer();
            PhaseTwoPlayer.remove(player);
            clear();
        }
        Bukkit.getLogger().info("[PHASE4] PASS blocked containers, locks, creative shulker drops, hopper intake, dispenser/dropper costs and vetoes");
    }

    private void open(ServerPlayer player, Block block, boolean allowed, boolean locked) {
        var state = block.defaultBlockState();
        if (block == Blocks.SHULKER_BOX) state = state.setValue(ShulkerBoxBlock.FACING, Direction.UP);
        level.setBlock(pos, state, FLAGS);
        level.setBlock(pos.above(), Blocks.STONE.defaultBlockState(), FLAGS);
        if (locked) {
            ((BaseContainerBlockEntity)level.getBlockEntity(pos)).lockKey = new LockCode(ItemPredicate.Builder.item()
                .of(level.registryAccess().lookupOrThrow(Registries.ITEM), Items.DIAMOND).build());
        }
        opens = 0;
        state.useWithoutItem(level, player, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
        check((player.containerMenu != player.inventoryMenu) == (allowed && !veto) && opens == (allowed ? 1 : 0),
            "container " + block + " expected " + allowed + " veto " + veto + " opens " + opens);
        player.closeContainer();
        clear();
    }

    private void hopper() throws Exception {
        var state = Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN);
        level.setBlock(pos, state, FLAGS);
        var hopper = (HopperBlockEntity)level.getBlockEntity(pos);
        var above = put(pos.above(), Blocks.BARREL);
        var below = put(pos.below(), Blocks.BARREL);
        above.setItem(0, new ItemStack(Items.GOLD_INGOT, 3));
        hopper.setItem(0, new ItemStack(Items.IRON_INGOT));
        rules.set("hopperSuctionDisabled", true);
        tick(hopper, state);
        check(hopper.isEmpty() && below.getItem(0).is(Items.IRON_INGOT) && above.getItem(0).getCount() == 3, "hopper output");
        below.clearContent();
        level.setBlock(pos.below(), Blocks.WOOL.pick(DyeColor.PINK).defaultBlockState(), FLAGS);
        var config = LeavesConfig.modify.hopperCounter;
        boolean enabled = config.enable, unlimited = config.unlimitedSpeed;
        config.enable = true;
        boolean counting = HopperCounter.isEnabled();
        try {
            HopperCounter.setEnabled(true);
            config.unlimitedSpeed = true;
            tick(hopper, state);
            check(above.getItem(0).getCount() == 3 && hopper.isEmpty(), "unlimited counter took items");
        } finally {
            config.enable = enabled;
            config.unlimitedSpeed = unlimited;
            HopperCounter.setEnabled(counting);
        }
        level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), FLAGS);
        rules.set("hopperSuctionDisabled", false);
        tick(hopper, state);
        check(hopper.getItem(0).is(Items.GOLD_INGOT) && above.getItem(0).getCount() < 3, "re-enabled hopper intake");
        clear();
        level.setBlock(pos, state, FLAGS);
        hopper = (HopperBlockEntity)level.getBlockEntity(pos);
        var item = new ItemEntity(level, pos.getX() + .5, pos.getY() + 1.02, pos.getZ() + .5, new ItemStack(Items.COAL));
        check(level.addFreshEntity(item), "spawn hopper item");
        for (boolean disabled : List.of(true, false)) {
            rules.set("hopperSuctionDisabled", disabled);
            hopper.setCooldown(0);
            HopperBlockEntity.entityInside(level, pos, state, item, hopper);
            check(item.isRemoved() != disabled && hopper.isEmpty() == disabled, "entity intake " + disabled);
        }
        clear();
    }

    private void tick(HopperBlockEntity hopper, BlockState state) {
        hopper.setCooldown(0);
        HopperBlockEntity.pushItemsTick(level, pos, state, hopper);
    }

    private void dispense(boolean dropper, boolean transfer, boolean free) {
        var block = (DispenserBlock)(dropper ? Blocks.DROPPER : Blocks.DISPENSER);
        var state = block.defaultBlockState().setValue(DispenserBlock.FACING, Direction.EAST);
        level.setBlock(pos, state, FLAGS);
        var from = (Container)level.getBlockEntity(pos);
        from.setItem(3, new ItemStack(Items.IRON_INGOT, 2));
        var into = transfer ? put(pos.east(), Blocks.BARREL) : null;
        preDispenses = moves = 0;
        veto = true;
        block.dispenseFrom(level, state, pos);
        check(from.getItem(3).getCount() == 2 && drops().isEmpty() && (into == null || into.isEmpty()), "dispense veto");
        veto = false;
        block.dispenseFrom(level, state, pos);
        check(from.getItem(3).getCount() == (free && !transfer ? 2 : 1), "item cost " + block + " " + transfer + " " + free);
        if (transfer) {
            check(moves == 2 && into.getItem(0).getCount() == 1 && drops().isEmpty(), "transfer events");
        } else {
            check(preDispenses == 2 && drops().size() == 1 && drops().getFirst().getItem().getCount() == 1, "world dispense");
        }
        clear();
    }

    private Container put(BlockPos p, Block block) {
        level.setBlock(p, block.defaultBlockState(), FLAGS);
        return (Container)level.getBlockEntity(p);
    }

    private List<ItemEntity> drops() { return level.getEntitiesOfClass(ItemEntity.class, area); }
    private void clear() {
        for (var p : List.of(pos, pos.east(), pos.above(), pos.below())) {
            if (level.getBlockEntity(p) instanceof Container container) container.clearContent();
            level.setBlock(p, Blocks.AIR.defaultBlockState(), FLAGS);
        }
        for (var item : drops()) item.discard();
    }
    private static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
}
