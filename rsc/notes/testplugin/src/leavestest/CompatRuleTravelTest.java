package leavestest;

import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.block.TurtleEggBlock;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.LeavesConfig;

/** Uses a flat temporary floor and real item use, collision, portal and block breaking code. */
final class CompatRuleTravelTest {
    private final ServerLevel level;
    private final ServerPlayer player;
    private final BiConsumer<String, Object> rule;

    CompatRuleTravelTest(ServerPlayer player, BiConsumer<String, Object> rule) {
        this.player = player;
        this.level = player.level();
        this.rule = rule;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    void boat() {
        var origin = new BlockPos(54, 30, 54);
        for (var block : BlockPos.betweenClosed(origin.offset(-1, -1, -1), origin.offset(4, -1, 1)))
            level.setBlock(block, Blocks.STONE.defaultBlockState(), 2 | 16);
        for (int z = -1; z <= 1; z++) level.setBlock(origin.offset(2, 0, z), Blocks.STONE.defaultBlockState(), 2 | 16);
        for (boolean enabled : List.of(false, true, false)) {
            rule.accept("climbingBoat", enabled);
            Boat boat = new Boat(EntityTypes.OAK_BOAT, level, () -> Items.OAK_BOAT);
            boat.setPos(Vec3.atBottomCenterOf(origin));
            try {
                check(level.addFreshEntity(boat) && boat.maxUpStep() == 0, "empty boat");
                player.snapTo(boat.position());
                check(player.startRiding(boat) && boat.getControllingPassenger() == player, "boat driver");
                boat.setOnGround(true);
                boat.move(MoverType.SELF, new Vec3(1.8, -0.01, 0));
                check(enabled ? boat.getY() == 31 && boat.getX() > 56 : boat.getY() == 30 && boat.getX() < 56,
                    "boat step " + enabled + " " + boat.position());
            } finally {
                player.stopRiding();
                boat.discard();
            }
        }
        Bukkit.getLogger().info("[ACTIONS] PASS mounted boat climbs a full block only with climbingBoat");
    }

    void eggs() {
        var pos = player.blockPosition().north();
        var area = new AABB(pos).inflate(2);
        level.setBlock(pos.below(), Blocks.SAND.defaultBlockState(), 2 | 16);
        var tool = new ItemStack(Items.DIAMOND_PICKAXE);
        tool.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
        player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        for (boolean enabled : List.of(false, true, false)) {
            rule.accept("turtleEggFastMine", enabled);
            var eggs = Blocks.TURTLE_EGG.defaultBlockState().setValue(TurtleEggBlock.EGGS, 4);
            level.setBlock(pos, eggs, 2 | 16);
            try {
                check(player.gameMode.destroyBlock(pos), "break eggs");
                var state = level.getBlockState(pos);
                int count = level.getEntitiesOfClass(ItemEntity.class, area).stream().map(ItemEntity::getItem)
                    .filter(item -> item.is(Items.TURTLE_EGG)).mapToInt(ItemStack::getCount).sum();
                check(enabled ? state.isAir() && count == 4 : state == eggs.setValue(TurtleEggBlock.EGGS, 3) && count == 1,
                    "silk touch eggs " + enabled + " " + state + " count " + count);
            } finally {
                level.getEntitiesOfClass(ItemEntity.class, area, it -> it.getItem().is(Items.TURTLE_EGG)).forEach(Entity::discard);
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2 | 16);
            }
        }
        Bukkit.getLogger().info("[ACTIONS] PASS Silk Touch turtle eggs, actual drops and remaining clutches");
    }

    void leash() {
        var pos = player.blockPosition();
        var area = new AABB(pos).inflate(6);
        boolean nativeRule = LeavesConfig.modify.oldMC.keepLeashConnectWhenUseFirework;
        var cow = new Cow(EntityTypes.COW, level);
        cow.setPos(player.position().add(2, 0, 0));
        try {
            check(level.addFreshEntity(cow), "leash animal");
            var rockets = new ItemStack(Items.FIREWORK_ROCKET, 6);
            player.setItemInHand(InteractionHand.MAIN_HAND, rockets);
            player.startFallFlying();
            for (String mode : List.of("off", "carpet", "native", "strong", "off")) {
                LeavesConfig.modify.oldMC.keepLeashConnectWhenUseFirework = mode.equals("native");
                rule.accept("strongLeash", mode.equals("strong"));
                rule.accept("elytraFireworkKeepLeashConnection", mode.equals("carpet"));
                cow.setLeashedTo(player, false);
                check(cow.getLeashHolder() == player && player.isFallFlying(), "leash and gliding");
                int before = rockets.getCount();
                Items.FIREWORK_ROCKET.use(level, player, InteractionHand.MAIN_HAND);
                check(rockets.getCount() == before - 1 && (cow.getLeashHolder() != null) != mode.equals("off"),
                    "boost leash " + mode + " held=" + cow.isLeashed() + " count=" + rockets.getCount());
                cow.removeLeash();
            }
        } finally {
            LeavesConfig.modify.oldMC.keepLeashConnectWhenUseFirework = nativeRule;
            player.stopFallFlying();
            cow.discard();
            level.getEntitiesOfClass(FireworkRocketEntity.class, area).forEach(Entity::discard);
            level.getEntitiesOfClass(ItemEntity.class, area, it -> it.getItem().is(Items.LEAD)).forEach(Entity::discard);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS boost and leash release across Leaves, AMS and strongLeash");
    }

    void endPortal() {
        var end = level.getServer().getLevel(Level.END);
        check(end != null, "end world");
        var pos = ServerLevel.END_SPAWN_POINT;
        var traveler = new ItemEntity(end, pos.getX(), pos.getY(), pos.getZ(), new ItemStack(Items.IRON_INGOT));
        for (boolean disabled : List.of(false, true, false)) {
            rule.accept("endPortalChunkLoadDisabled", disabled);
            var exit = ((EndPortalBlock) Blocks.END_PORTAL).getPortalDestination(end, traveler, pos);
            check(exit != null && exit.newLevel() == level && (exit.postTeleportTransition() == TeleportTransition.DO_NOTHING) == disabled,
                "end portal transition " + disabled);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS End exit destination and portal sound/ticket callback selection");
    }
}
