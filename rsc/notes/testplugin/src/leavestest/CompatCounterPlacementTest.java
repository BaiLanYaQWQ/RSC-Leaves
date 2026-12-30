package leavestest;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartChest;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockCanBuildEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityPlaceEvent;

import static leavestest.CompatCounterTest.FLAGS;
import static leavestest.CompatCounterTest.check;

final class CompatCounterPlacementTest implements Listener {
    private final CompatCounterTest test;
    private final ServerLevel level;
    private final PhaseOneTest rules;
    private final BlockPos pos;
    private final Vec3 click;
    private final List<Entity> created = new ArrayList<>();
    private boolean cancel;
    private Entity placed;
    private int placements;

    CompatCounterPlacementTest(CompatCounterTest test) {
        this.test = test;
        level = test.level;
        rules = test.rules;
        pos = test.pos;
        click = new Vec3(pos.getX() + 0.375, pos.getY(), pos.getZ() + 0.625);
    }

    @EventHandler public void place(EntityPlaceEvent event) {
        placed = ((CraftEntity) event.getEntity()).getHandle();
        placements++;
        if (cancel) event.setCancelled(true);
        else created.add(placed);
    }

    @EventHandler public void spawn(CreatureSpawnEvent event) {
        if (event.getSpawnReason() == CreatureSpawnEvent.SpawnReason.SPAWNER_EGG) {
            placed = ((CraftEntity) event.getEntity()).getHandle();
            created.add(placed);
        }
    }

    @EventHandler public void build(BlockCanBuildEvent event) {
        if (cancel) event.setBuildable(false);
    }

    void run(ServerPlayer player) throws Exception {
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            player.setGameMode(GameType.SURVIVAL);
            player.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 3.5, 180, 32);
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), FLAGS);
            minecart(player);
            entities(player);
            blocks(player);
        } finally {
            HandlerList.unregisterAll(this);
            clear();
            player.setGameMode(GameType.SURVIVAL);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
            level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), FLAGS);
        }
        Bukkit.getLogger().info("[COUNTER] PASS minecart movement, speed and passengers, precise item placement, creative collisions and plugin vetoes");
    }

    private void clear() {
        for (Entity entity : created) if (!entity.isRemoved()) entity.discard();
        created.clear();
    }

    private boolean use(ServerPlayer player, Item item) {
        var held = new ItemStack(item);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        var hit = new BlockHitResult(click, Direction.UP, pos.below(), false);
        return held.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction();
    }

    private void minecart(ServerPlayer player) throws Exception {
        rules.set("experimentalMinecartEnabled", false);
        rules.set("experimentalMinecartSpeed", -1);
        rules.set("minecartPlaceableOnGround", false);
        rules.set("entityPlacementIgnoreCollision", false);
        check(!use(player, Items.MINECART) && placements == 0, "ground placement disabled");
        rules.set("minecartPlaceableOnGround", true);
        cancel = true;
        check(!use(player, Items.MINECART) && placements == 1 && !player.getMainHandItem().isEmpty(), "minecart placement veto");
        cancel = false;
        check(use(player, Items.MINECART) && placed instanceof Minecart && placed.valid && placed.blockPosition().equals(pos),
            "minecart ground placement");
        var cart = (Minecart) placed;
        check(cart.getBehavior() instanceof OldMinecartBehavior, "default movement");
        rules.set("minecartFullDropBackport", true);
        var chest = new MinecartChest(EntityTypes.CHEST_MINECART, level);
        check(chest.getDropItem() == Items.CHEST_MINECART, "complete minecart drop");
        rules.set("minecartFullDropBackport", false);
        var cow = EntityTypes.COW.create(level, EntitySpawnReason.COMMAND);
        cow.snapTo(cart.position(), 0, 0);
        created.add(cow);
        check(level.addFreshEntity(cow), "minecart passenger fixture");
        rules.set("minecartTakePassengerMinVelocity", Double.NaN);
        cart.setDeltaMovement(0.4, 0, 0);
        cart.getBehavior().pushAndPickupEntities();
        check(!cow.isPassenger(), "disabled automatic boarding");
        rules.set("minecartTakePassengerMinVelocity", 0);
        cart.setDeltaMovement(Vec3.ZERO);
        cart.getBehavior().pushAndPickupEntities();
        check(cow.getVehicle() == cart, "stationary boarding");
        cow.stopRiding();
        cow.discard();
        rules.set("minecartTakePassengerMinVelocity", 0.1);

        var nativeRules = level.getGameRules().rules;
        var prior = nativeRules.get(GameRules.MAX_MINECART_SPEED);
        try {
            rules.set("experimentalMinecartEnabled", true);
            check(AbstractMinecart.useExperimentalMovement(level), "minecart feature");
            cart.tick();
            check(cart.getBehavior() instanceof NewMinecartBehavior, "live experimental movement");
            check(test.command("gamerule max_minecart_speed 26") == 26, "experimental speed command " + test.output());
            check(cart.getBehavior().getMaxSpeed(level) == 1.3D, "game rule speed");
            rules.set("experimentalMinecartSpeed", 40);
            check(cart.getBehavior().getMaxSpeed(level) == 2.0D && test.command("gamerule max_minecart_speed 25") == 0,
                "experimental speed override");
            cart.maxSpeed = 0.35;
            check(cart.getBehavior().getMaxSpeed(level) == 0.35D, "per-cart plugin limit");
            rules.set("experimentalMinecartEnabled", false);
            cart.tick();
            check(cart.getBehavior() instanceof OldMinecartBehavior, "restore existing cart");
        } finally {
            if (prior == null) nativeRules.remove(GameRules.MAX_MINECART_SPEED);
            else nativeRules.set(GameRules.MAX_MINECART_SPEED, prior);
            rules.set("experimentalMinecartEnabled", false);
            rules.set("experimentalMinecartSpeed", -1);
        }
        rules.set("minecartPlaceableOnGround", false);
        clear();
    }

    private void entities(ServerPlayer player) throws Exception {
        rules.set("preciseEntityPlacement", true);
        check(use(player, Items.ARMOR_STAND) && placed.getType() == EntityTypes.ARMOR_STAND && placed.position().equals(click),
            "precise armor stand");
        check(!use(player, Items.ARMOR_STAND), "armor stand collision");
        rules.set("entityPlacementIgnoreCollision", true);
        check(use(player, Items.ARMOR_STAND), "ignored stand collision");
        clear();
        check(use(player, Items.COW_SPAWN_EGG) && placed.getType() == EntityTypes.COW && placed.position().equals(click),
            "precise spawn egg");
        clear();
        level.setBlock(pos.below(), Blocks.OBSIDIAN.defaultBlockState(), FLAGS);
        check(use(player, Items.END_CRYSTAL) && placed.getType() == EntityTypes.END_CRYSTAL && placed.position().equals(click),
            "precise end crystal");
        clear();
        rules.set("entityPlacementIgnoreCollision", false);
        rules.set("preciseEntityPlacement", false);
    }

    private void blocks(ServerPlayer player) throws Exception {
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), FLAGS);
        player.snapTo(Vec3.atBottomCenterOf(pos), 0, 0);
        rules.set("blockPlacementIgnoreEntity", true);
        check(!use(player, Items.STONE) && level.isEmptyBlock(pos), "survival collision");
        player.setGameMode(GameType.CREATIVE);
        cancel = true;
        check(!use(player, Items.STONE) && level.isEmptyBlock(pos), "creative collision plugin veto");
        cancel = false;
        check(use(player, Items.STONE) && level.getBlockState(pos).is(Blocks.STONE), "creative collision override");
        rules.set("blockPlacementIgnoreEntity", false);
    }
}
