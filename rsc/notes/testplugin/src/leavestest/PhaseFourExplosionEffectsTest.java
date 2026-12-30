package leavestest;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.BreezeWindCharge;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.LeavesConfig;

/** Single-tick fixture. Only the targets are added to the level, never the explosive sources. */
final class PhaseFourExplosionEffectsTest {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos = new BlockPos(7, 212, 7);
    private final Vec3 center = Vec3.atCenterOf(pos);
    private final AABB area = new AABB(pos).inflate(4);

    PhaseFourExplosionEffectsTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        check(Bukkit.isPrimaryThread() && level.isFlat() && Bukkit.getOnlinePlayers().isEmpty()
            && level.getChunkIfLoaded(pos) != null && level.getEntitiesOfClass(Entity.class, area).isEmpty(), "isolated fixture");
        for (var p : BlockPos.betweenClosed(pos.offset(-4, -4, -4), pos.offset(4, 4, 4))) {
            check(level.getBlockState(p).is(Blocks.AIR), "occupied " + p);
        }
        var game = level.getGameRules();
        boolean griefing = game.get(GameRules.MOB_GRIEFING);
        var old = LeavesConfig.modify.oldMC;
        boolean wet = old.tntWetExplosionNoItemDamage;
        try {
            rules.set("explosionNoBlockDamage", false);
            rules.set("explosionNoEntityInfluence", false);
            rules.set("disableWindChargeEffect", false);
            rules.set("wetExplosionReintroduced", false);
            rules.set("itemAntiExplosion", "false");
            old.tntWetExplosionNoItemDamage = false;
            game.set(GameRules.MOB_GRIEFING, true, null);
            entityEffects();
            items();
            water();
            wind();
            movement();
        } finally {
            old.tntWetExplosionNoItemDamage = wet;
            game.set(GameRules.MOB_GRIEFING, griefing, null);
            put(pos, Blocks.AIR);
            put(pos.below(), Blocks.AIR);
            for (var item : level.getEntitiesOfClass(ItemEntity.class, area)) item.discard();
        }
        Bukkit.getLogger().info("[PHASE4] PASS explosion damage and impulse, wind charges, wet TNT, item blast modes and grounded movement");
    }

    private void put(BlockPos at, Block block) {
        level.setBlock(at, block.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private ItemEntity drop() {
        var item = new ItemEntity(level, center.x + 0.8, center.y, center.z, new ItemStack(Items.APPLE));
        item.setDeltaMovement(Vec3.ZERO);
        check(level.addFreshEntity(item), "spawn item");
        return item;
    }

    private Cow target() {
        var cow = new Cow(EntityTypes.COW, level);
        cow.setPos(center.add(-1, 0, 0));
        cow.setDeltaMovement(Vec3.ZERO);
        check(level.addFreshEntity(cow), "spawn cow");
        return cow;
    }

    private void detonate(Entity source) {
        new ServerExplosion(level, source, null, null, center, 1, false, Explosion.BlockInteraction.DESTROY).explode();
    }

    private void entityEffects() throws Exception {
        for (boolean disabled : List.of(false, true)) {
            rules.set("explosionNoEntityInfluence", disabled);
            var cow = target();
            try {
                var item = drop();
                float health = cow.getHealth();
                detonate(null);
                check((cow.getHealth() < health) == !disabled && (cow.getDeltaMovement().x < 0) == !disabled
                    && item.isRemoved() == !disabled, "entity effects " + disabled);
                if (disabled) {
                    check(item.getDeltaMovement().equals(Vec3.ZERO), "disabled item impulse");
                    put(pos, Blocks.GLASS);
                    detonate(null);
                    check(level.isEmptyBlock(pos), "entity protection also protected blocks");
                }
            } finally {
                cow.discard();
                for (var drop : level.getEntitiesOfClass(ItemEntity.class, area)) drop.discard();
            }
        }
        rules.set("explosionNoEntityInfluence", false);
    }

    private void items() throws Exception {
        for (var mode : List.of("false", "true", "no_blast_wave")) {
            rules.set("itemAntiExplosion", mode);
            var item = drop();
            detonate(null);
            if (mode.equals("false")) {
                check(item.isRemoved(), "default explosion damage");
            } else {
                check(!item.isRemoved() && item.health == 5 && (item.getDeltaMovement().x > 0) == mode.equals("true"),
                    "explosion protection " + mode);
                check(item.hurtServer(level, level.damageSources().generic(), 8) && item.isRemoved(), "non-explosion damage " + mode);
            }
        }
        rules.set("itemAntiExplosion", "false");
    }

    private void water() throws Exception {
        var tnt = new PrimedTnt(EntityTypes.TNT, level);
        tnt.setPos(center);
        put(pos, Blocks.WATER);
        tnt.baseTick();
        check(tnt.isInWater(), "wet TNT");
        for (boolean legacy : List.of(false, true)) {
            LeavesConfig.modify.oldMC.tntWetExplosionNoItemDamage = legacy;
            for (boolean enabled : List.of(false, true)) {
                rules.set("wetExplosionReintroduced", enabled);
                var cow = target();
                try {
                    var item = drop();
                    float health = cow.getHealth();
                    detonate(tnt);
                    boolean protectedItem = legacy || enabled;
                    check(item.isRemoved() != protectedItem && (!protectedItem || item.getDeltaMovement().equals(Vec3.ZERO))
                        && cow.getHealth() < health && cow.getDeltaMovement().x < 0, "wet TNT legacy=" + legacy + " Carpet=" + enabled);
                    if (!item.isRemoved()) item.discard();
                } finally {
                    cow.discard();
                }
            }
        }
        // Both protections are active. The source's water state controls the exemption.
        var noSource = drop();
        detonate(null);
        check(noSource.isRemoved(), "sourceless blast in water");
        put(pos, Blocks.AIR);
        tnt.baseTick();
        check(!tnt.isInWater(), "dry TNT");
        var dry = drop();
        detonate(tnt);
        check(dry.isRemoved(), "dry TNT");
    }

    private void wind() throws Exception {
        var player = PhaseTwoPlayer.create(level, "PhaseWind", pos);
        try {
            player.setPos(center.add(0, 0, 1));
            var charge = new WindCharge(player, level, center.x, center.y, center.z);
            var unowned = new WindCharge(EntityTypes.WIND_CHARGE, level);
            unowned.setPos(center);
            var breeze = new BreezeWindCharge(EntityTypes.BREEZE_WIND_CHARGE, level);
            breeze.setPos(center);
            for (boolean disabled : List.of(false, true)) {
                rules.set("disableWindChargeEffect", disabled);
                player.setDeltaMovement(Vec3.ZERO);
                trigger(charge, !disabled);
                check(player.getDeltaMovement().z > 0, "player charge lost propulsion " + disabled);
                trigger(unowned, true);
                trigger(breeze, true);
            }
            level.getGameRules().set(GameRules.MOB_GRIEFING, false, null);
            trigger(breeze, false);
            trigger(unowned, true);
        } finally {
            PhaseTwoPlayer.remove(player);
        }
    }

    private void trigger(AbstractWindCharge charge, boolean expected) {
        put(pos, Blocks.OAK_TRAPDOOR);
        var blast = new ServerExplosion(level, charge, null, AbstractWindCharge.EXPLOSION_DAMAGE_CALCULATOR,
            center, 1.2F, false, Explosion.BlockInteraction.TRIGGER_BLOCK);
        blast.explode();
        var state = level.getBlockState(pos);
        check(state.is(Blocks.OAK_TRAPDOOR) && state.getValue(TrapDoorBlock.OPEN) == expected,
            charge.getType() + " owner=" + charge.getOwner() + " expected open=" + expected);
        put(pos, Blocks.AIR);
    }

    private void movement() throws Exception {
        put(pos.below(), Blocks.STONE);
        for (boolean disabled : List.of(false, true)) {
            rules.set("itemEntitySkipMovementDisabled", disabled);
            move(true, 1, 0.002, disabled);
            move(true, 0, 0.002, true);
            move(true, 1, 0.01, true);
            move(false, 1, 0.002, true);
        }
    }

    private void move(boolean grounded, int phase, double speed, boolean shouldMove) {
        var item = drop();
        try {
            item.setPos(center.x, pos.getY() + (grounded ? 0 : 0.5), center.z);
            item.setOnGround(grounded);
            item.setDeltaMovement(speed, 0, 0);
            // Direct ItemEntity.tick() omits the server's commonTick() increment.
            item.tickCount = 4 + Math.floorMod(phase - item.getId(), 4);
            item.tick();
            check(Math.abs(item.getX() - center.x - (shouldMove ? speed : 0)) < 1.0E-7,
                "movement ground=" + grounded + " phase=" + phase + " speed=" + speed + " dx=" + (item.getX() - center.x));
        } finally {
            item.discard();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("explosion effects: " + message);
    }
}
