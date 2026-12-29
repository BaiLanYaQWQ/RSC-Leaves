package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball;
import net.minecraft.world.entity.projectile.hurtingprojectile.SmallFireball;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.world.level.levelgen.feature.HugeFungusFeature;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;

import java.util.ArrayList;
import java.util.List;

/** Only called in the opt-in, isolated phase 1 fixture. Rule changes use its restore scope. */
final class PhaseOneBatchTwoTest implements Listener {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;
    private final List<Boolean> shots = new ArrayList<>();
    private boolean cancelPrime;
    private int primes;

    PhaseOneBatchTwoTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        pos = new BlockPos(spawn.getBlockX(), level.getMaxY() - 35, spawn.getBlockZ());
    }

    void run() throws Exception {
        for (var block : area()) check(level.getBlockState(block).isAir(), "batch 2 test space occupied");
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            miningAndTnt();
            fungus();
            skulls();
            explosions();
            Bukkit.getLogger().info("[BATCH2] PASS hardness/pickaxe, TNT angle/momentum, fungus modes, wither rolls, fireballs, creeper, global protection, cancellation");
        } finally {
            HandlerList.unregisterAll(this);
            clear();
        }
    }

    private Iterable<BlockPos> area() {
        return BlockPos.betweenClosed(pos.offset(-5,-1,-5), pos.offset(5,28,5));
    }

    private void place(BlockPos where, Block block) {
        level.setBlock(where, block.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private void clear() {
        for (var block : area()) if (!level.getBlockState(block).isAir()) place(block, Blocks.AIR);
    }

    private void miningAndTnt() throws Exception {
        var bedrock = Blocks.BEDROCK.defaultBlockState();
        var stone = Blocks.STONE.defaultBlockState();
        var pick = new ItemStack(Items.DIAMOND_PICKAXE);
        var shovel = new ItemStack(Items.DIAMOND_SHOVEL);
        for (boolean enabled : List.of(false, true)) {
            rules.set("setBedrockHardness", enabled ? 3.5f : -1f);
            rules.set("pickaxeMinedBedrock", enabled);
            check(bedrock.getDestroySpeed(level, pos) == (enabled ? 3.5f : -1f), "hardness");
            check(stone.getDestroySpeed(level, pos) == 1.5f, "stone unchanged");
            check(pick.getDestroySpeed(bedrock) == (enabled ? pick.getDestroySpeed(stone) : 1f), "bedrock tool");
            check(shovel.getDestroySpeed(bedrock) == 1f, "non pickaxe");
        }
        for (String[] bad : List.of(new String[]{"setBedrockHardness", "-2"}, new String[]{"hardcodeTNTangle", "7"})) {
            try { CarpetRuleRegistry.get(bad[0]).parse(bad[1]); throw new AssertionError("invalid " + bad[0]); }
            catch (IllegalArgumentException expected) {}
        }
        rules.set("setBedrockHardness", -1);
        for (double angle : new double[]{-1, 0, Math.PI / 2}) {
            rules.set("hardcodeTNTangle", angle);
            for (boolean remove : List.of(false, true)) {
                rules.set("tntPrimerMomentumRemoved", remove);
                var v = new PrimedTnt(level, 0, 0, 0, null).getDeltaMovement();
                check(v.y == (double)0.2f && Math.abs(v.horizontalDistance() - (remove ? 0 : 0.02)) < 1e-8, "TNT magnitude");
                if (angle != -1 && !remove) check(Math.abs(v.x + Math.sin(angle)*0.02) < 1e-8 && Math.abs(v.z + Math.cos(angle)*0.02) < 1e-8, "TNT angle");
            }
        }
    }

    private void fungus() throws Exception {
        var feature = new HugeFungusFeature(Blocks.WARPED_NYLIUM.defaultBlockState(), Blocks.WARPED_STEM.defaultBlockState(),
            Blocks.WARPED_WART_BLOCK.defaultBlockState(), Blocks.SHROOMLIGHT.defaultBlockState(), BlockPredicate.alwaysTrue(), true);
        for (String mode : List.of("false", "all", "random")) {
            rules.set("thickFungusGrowth", mode);
            for (boolean pass : List.of(false, true)) {
                long seed = 0;
                while (true) {
                    var probe = RandomSource.create(seed);
                    probe.nextInt(10); probe.nextInt(12);
                    if ((probe.nextFloat() < 0.06f) == pass) break;
                    seed++;
                }
                place(pos.below(), Blocks.WARPED_NYLIUM);
                check(feature.place(level, level.getChunkSource().getGenerator(), RandomSource.create(seed), pos), "fungus placement");
                check(level.getBlockState(pos.east()).is(Blocks.WARPED_STEM) == (mode.equals("all") || mode.equals("random") && pass), "fungus " + mode + " " + pass);
                clear();
            }
        }
    }

    @EventHandler
    public void onLaunch(ProjectileLaunchEvent event) {
        if (((org.bukkit.craftbukkit.entity.CraftEntity)event.getEntity()).getHandle() instanceof WitherSkull skull) {
            shots.add(skull.isDangerous());
            event.setCancelled(true);
        }
    }

    private void skulls() throws Exception {
        var boss = new WitherBoss(EntityTypes.WITHER, level);
        boss.setPos(Vec3.atCenterOf(pos));
        boss.setSilent(true);
        var target = new Creeper(EntityTypes.CREEPER, level);
        target.setPos(Vec3.atCenterOf(pos.east(2)));
        // Never reseed Paper's shared entity RNG. Give this unregistered fixture its own roll.
        var rng = Entity.class.getDeclaredField("random");
        rng.setAccessible(true);
        long seed = 0;
        while (true) {
            float roll = RandomSource.create(seed).nextFloat();
            if (roll > 0.01f && roll < 0.09f) break;
            seed++;
        }
        for (boolean enabled : List.of(false, true)) {
            rules.set("moreBlueSkulls", enabled);
            rng.set(boss, RandomSource.create(seed));
            boss.performRangedAttack(target, 1f);
        }
        check(shots.equals(List.of(false, true)), "wither rolls " + shots);
    }

    @EventHandler
    public void prime(ExplosionPrimeEvent event) {
        primes++;
        if (cancelPrime) event.setCancelled(true);
    }

    private void explosions() throws Exception {
        var center = Vec3.atCenterOf(pos);
        var hit = new BlockHitResult(center, Direction.UP, pos.below(), false);
        var smallHit = SmallFireball.class.getDeclaredMethod("onHitBlock", BlockHitResult.class);
        var bigHit = LargeFireball.class.getDeclaredMethod("onHit", HitResult.class);
        smallHit.setAccessible(true);
        bigHit.setAccessible(true);
        rules.set("explosionNoBlockDamage", false);
        rules.set("disableGhastFire", true);
        place(pos.below(), Blocks.BEDROCK);
        for (boolean protect : List.of(false, true)) {
            rules.set("disableBlazeFire", protect);
            var small = new SmallFireball(level, new Creeper(EntityTypes.CREEPER, level), new Vec3(0,-1,0));
            small.isIncendiary = true;
            smallHit.invoke(small, hit);
            check(level.getBlockState(pos).is(Blocks.FIRE) != protect, "small fireball " + protect);
            place(pos, Blocks.GLASS);
            rules.set("noCreeperBlockBreaking", protect);
            var creeper = new Creeper(EntityTypes.CREEPER, level);
            creeper.setPos(center);
            creeper.explodeCreeper();
            check(level.getBlockState(pos).is(Blocks.GLASS) == protect, "creeper " + protect);
            place(pos, Blocks.GLASS);
            rules.set("noGhastBlockBreaking", protect);
            bigHit.invoke(fireball(), hit);
            check(level.getBlockState(pos).is(Blocks.GLASS) == protect, "large fireball " + protect);
            place(pos, Blocks.GLASS);
            rules.set("explosionNoBlockDamage", protect);
            new ServerExplosion(level, null, null, null, center, 2f, false, Explosion.BlockInteraction.DESTROY).explode();
            check(level.getBlockState(pos).is(Blocks.GLASS) == protect, "explosion " + protect);
        }
        rules.set("explosionNoBlockDamage", false);
        rules.set("noGhastBlockBreaking", false);
        cancelPrime = true;
        bigHit.invoke(fireball(), hit);
        check(primes == 5 && level.getBlockState(pos).is(Blocks.GLASS), "prime event cancellation");
        cancelPrime = false;
        clear();
        // KEEP still allows ignition. A wide nonflammable floor gives the native fire path many sites.
        rules.set("noGhastBlockBreaking", true);
        for (var floor : BlockPos.betweenClosed(pos.offset(-5,-1,-5),pos.offset(5,-1,5))) place(floor, Blocks.BEDROCK);
        for (boolean disable : List.of(true, false)) {
            rules.set("disableGhastFire", disable);
            for (int i = 0; i < 3; i++) bigHit.invoke(fireball(), hit);
            boolean fire = false;
            for (var block : area()) if (level.getBlockState(block).is(Blocks.FIRE)) fire = true;
            check(fire != disable, "ghast ignition " + disable);
        }
    }

    private LargeFireball fireball() {
        var ball = new LargeFireball(EntityTypes.FIREBALL, level);
        ball.setPos(Vec3.atCenterOf(pos));
        ball.bukkitYield = 3f;
        ball.isIncendiary = true;
        return ball;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
