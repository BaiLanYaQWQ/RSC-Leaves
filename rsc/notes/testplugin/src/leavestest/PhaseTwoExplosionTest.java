package leavestest;

import ca.spottedleaf.moonrise.common.util.ThreadUnsafeRandom;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EntityBasedExplosionDamageCalculator;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.leavesmc.leaves.carpet.CarpetOptimizedTnt;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/** Synchronous, isolated flat server only. The test TNT is never added or ticked. */
final class PhaseTwoExplosionTest implements Listener {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;
    private final Vec3 center;
    private final PrimedTnt tnt;
    private PrimedTnt source;
    private int events, candidates;
    private boolean veto = true;

    PhaseTwoExplosionTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        pos = new BlockPos((spawn.getBlockX() & ~15) + 8, level.getMaxY() - 64, (spawn.getBlockZ() & ~15) + 8);
        center = Vec3.atCenterOf(pos);
        tnt = new PrimedTnt(EntityTypes.TNT, level);
        tnt.setPos(center);
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase2.test")) return;
        check(Bukkit.isPrimaryThread() && level.isFlat() && level.realPlayers().isEmpty(), "isolated flat server only");
        check(level.isLoadedAndInBounds(pos), "spawn chunk");
        for (var p : BlockPos.betweenClosed(pos.offset(-5, -5, -5), pos.offset(5, 5, 5))) {
            check(level.getBlockState(p).isAir(), "occupied: " + p);
        }
        check(level.getEntitiesOfClass(Entity.class, new AABB(pos).inflate(6)).isEmpty(), "fixture entities");
        boolean optimized = GeneralCompatConfig.optimizedTNT, protect = GeneralCompatConfig.explosionNoBlockDamage;
        double range = GeneralCompatConfig.tntRandomRange;
        var origin = level.getBlockState(pos);
        var east = level.getBlockState(pos.east());
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            rules.set("explosionNoBlockDamage", false);
            rules.set("optimizedTNT", true);
            pressure();
            precision();
            protection();
        } finally {
            HandlerList.unregisterAll(this);
            GeneralCompatConfig.tntRandomRange = range;
            GeneralCompatConfig.optimizedTNT = optimized;
            GeneralCompatConfig.explosionNoBlockDamage = protect;
            level.setBlock(pos, origin, Block.UPDATE_CLIENTS);
            level.setBlock(pos.east(), east, Block.UPDATE_CLIENTS);
        }
        Bukkit.getLogger().info("[PHASE2] PASS optimizedTNT, tntRandomRange, ray pressure/RNG, calculators, protection, damage and veto");
    }

    private void pressure() throws Exception {
        // Test unsafe inputs without ever asking a regression to trace an unbounded ray in the world.
        for (double bad : new double[]{-1, -Double.MIN_VALUE, Double.NaN, Double.POSITIVE_INFINITY,
            Double.MAX_VALUE, Float.MAX_VALUE, 1.0E8, 1.0E4}) {
            check(CarpetOptimizedTnt.fixedPower(4, bad) < 0, "unsafe range " + bad);
        }
        for (float radius : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.MAX_VALUE, -1}) {
            check(CarpetOptimizedTnt.fixedPower(radius, 0) < 0, "unsafe radius " + radius);
        }
        check(CarpetOptimizedTnt.fixedPower(4, Double.MIN_VALUE) == 4 * 0.7F, "tiny positive range");
        check(CarpetOptimizedTnt.fixedPower(0, 2) == 0 && CarpetOptimizedTnt.fixedPower(4, 0.5) == 4, "fixed pressure");
        check(CarpetOptimizedTnt.createRays().length == 1352 * 3, "face count");

        level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS); // cost 1.89
        rules.set("tntRandomRange", -1);
        oneRollPerRay(1.8F, 1); // First ray fails, later ones succeed.
        rules.set("tntRandomRange", 0);
        oneRollPerRay(1.8F, 0);
        rules.set("tntRandomRange", 1);
        oneRollPerRay(1.8F, 1);
        rules.set("tntRandomRange", 2.5); // 2.2 at radius 1, above every ordinary roll.
        blast(tnt, null, center, 1, 1);
        blast(null, null, center, 1, 1);
        check(level.getBlockState(pos).is(Blocks.STONE), "cancelled explosion destroyed stone");
        blast(tnt, PrimedTnt.USED_PORTAL_DAMAGE_CALCULATOR, center, 1, 0);
        blast(tnt, new EntityBasedExplosionDamageCalculator(tnt) {}, center, 1, 0);
        rules.set("optimizedTNT", false); // Even a stale range must have no effect.
        blast(tnt, null, center, 1, 0);
        rules.set("optimizedTNT", true);
    }

    private void oneRollPerRay(float radius, int expected) throws Exception {
        // Peek on a private copy; never reseed the world or reset its cached Gaussian.
        var random = level.getRandom();
        var state = ThreadUnsafeRandom.class.getDeclaredField("value");
        state.setAccessible(true);
        var copy = new ThreadUnsafeRandom(0);
        state.setLong(copy, state.getLong(random));
        for (int skip = 0; copy.nextFloat() >= 0.25F; skip++) {
            check(skip < 128, "missing weak first ray in RNG fixture");
            random.nextFloat();
        }
        boolean stronger = false;
        for (int i = 1; i < 1352; i++) stronger |= copy.nextFloat() > 0.75F;
        check(stronger, "missing stronger ray in RNG fixture");
        blast(tnt, null, center, radius, expected); // Zero or one block: no shuffle rolls.
        check(state.getLong(copy) == state.getLong(random), "wrong RNG advancement");
    }

    private void precision() throws Exception {
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(pos.east(), Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS);
        // Largest east step: Carpet 0.2986754902, Paper 0.2986755022. Fixed power 0.434
        // can break glass on the first step but cannot even start the second one.
        var edge = new Vec3(pos.getX() + 1 - 0.298675496, center.y, center.z);
        rules.set("tntRandomRange", 0);
        blast(tnt, null, edge, 0.62F, 0);
        blast(tnt, PrimedTnt.USED_PORTAL_DAMAGE_CALCULATOR, edge, 0.62F, 1);
        rules.set("optimizedTNT", false);
        blast(tnt, null, edge, 0.62F, 1);
        rules.set("optimizedTNT", true);
        level.setBlock(pos.east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private void protection() throws Exception {
        level.setBlock(pos, Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS);
        rules.set("explosionNoBlockDamage", true);
        veto = false;
        blast(null, null, center, 1, 0);
        check(level.getBlockState(pos).is(Blocks.GLASS), "explosionNoBlockDamage");
        rules.set("explosionNoBlockDamage", false);
        blast(null, null, center, 1, 1);
        check(level.getBlockState(pos).isAir(), "accepted block explosion");
        veto = true;
        level.setBlock(pos, Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        var weakBedrock = new PrimedTnt(EntityTypes.TNT, level) {
            @Override public float getBlockExplosionResistance(Explosion explosion, BlockGetter world, BlockPos p,
                                                               BlockState block, FluidState fluid, float resistance) { return 0; }
        };
        weakBedrock.setPos(center);
        blast(weakBedrock, null, center, 1, level.getBlockState(pos).isDestroyable() ? 1 : 0);

        level.setBlock(pos, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
        rules.set("tntRandomRange", -1);
        var cow = new Cow(EntityTypes.COW, level);
        cow.snapTo(pos.east(), 0, 0);
        try {
            check(level.addFreshEntity(cow), "damage fixture");
            float before = cow.getHealth();
            blast(tnt, null, center, 1, 0);
            check(cow.getHealth() < before && cow.getDeltaMovement().x > 0, "absorbed rays lost damage/knockback");
        } finally {
            cow.discard();
        }
    }

    private void blast(PrimedTnt source, ExplosionDamageCalculator calculator, Vec3 at, float radius, int expected) {
        this.source = source;
        events = candidates = 0;
        var explosion = new ServerExplosion(level, source, null, calculator, at, radius, false, Explosion.BlockInteraction.DESTROY);
        int count = explosion.explode();
        check(events == 1 && candidates == expected && count == expected && explosion.wasCanceled == veto,
            "range=" + GeneralCompatConfig.tntRandomRange + " expected=" + expected + " events=" + events + " blocks=" + candidates + "/" + count);
    }

    @EventHandler public void entity(EntityExplodeEvent event) {
        if (source == null || event.getEntity() != source.getBukkitEntity()) return;
        events++;
        candidates = event.blockList().size();
        if (veto) event.setCancelled(true);
    }

    @EventHandler public void block(BlockExplodeEvent event) {
        if (source != null || !event.getBlock().equals(level.getWorld().getBlockAt(pos.getX(), pos.getY(), pos.getZ()))) return;
        events++;
        candidates = event.blockList().size();
        if (veto) event.setCancelled(true);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError("optimizedTNT: " + message);
    }
}
