package leavestest;

import io.papermc.paper.configuration.type.number.IntOr;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.List;

/** Synchronous, isolated flat server only. Tick only TNT in the empty fixture. */
final class PhaseFourTntControlTest implements Listener {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;
    private final AABB area;
    private boolean veto;
    private TNTPrimeEvent.PrimeCause cause;
    private PrimedTnt active;
    private int primes, blasts;
    private float radius, blastYield;

    PhaseFourTntControlTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        pos = new BlockPos((spawn.getBlockX() & ~15) + 8, level.getMaxY() - 52, (spawn.getBlockZ() & ~15) + 8);
        area = new AABB(pos).inflate(6);
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase4.test")) return;
        check(level.isFlat() && Bukkit.isPrimaryThread(), "isolated flat server required");
        for (var p : BlockPos.betweenClosed(pos.offset(-4, -4, -4), pos.offset(4, 4, 4))) {
            check(level.getBlockState(p).isAir(), "occupied fixture " + p);
        }
        check(level.getEntitiesOfClass(Entity.class, area).isEmpty(), "entities near fixture");
        var game = level.getGameRules();
        boolean explodes = game.get(GameRules.TNT_EXPLODES), decay = game.get(GameRules.TNT_EXPLOSION_DROP_DECAY);
        boolean suppress = LeavesConfig.modify.noTNTPlaceUpdate;
        boolean ignore = GeneralCompatConfig.tntIgnoreRedstoneSignal, placement = GeneralCompatConfig.tntDoNotUpdate;
        double initialPower = GeneralCompatConfig.tntPowerController;
        int initialFuse = GeneralCompatConfig.tntFuseDuration;
        var spigot = level.spigotConfig;
        int cap = spigot.maxTntTicksPerTick, count = spigot.currentPrimedTnt;
        var fixes = level.paperConfig().fixes;
        var height = fixes.tntEntityHeightNerf;
        var original = level.getBlockState(pos);
        var power = level.getBlockState(pos.east());
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            game.set(GameRules.TNT_EXPLODES, true, null);
            game.set(GameRules.TNT_EXPLOSION_DROP_DECAY, true, null);
            LeavesConfig.modify.noTNTPlaceUpdate = false;
            spigot.maxTntTicksPerTick = 0;
            fixes.tntEntityHeightNerf = IntOr.Disabled.DISABLED;
            defaultsAndReload();
            redstone();
            chainReaction();
        } finally {
            HandlerList.unregisterAll(this);
            clear();
            level.setBlock(pos, original, Block.UPDATE_CLIENTS);
            level.setBlock(pos.east(), power, Block.UPDATE_CLIENTS);
            fixes.tntEntityHeightNerf = height;
            spigot.maxTntTicksPerTick = cap;
            spigot.currentPrimedTnt = count;
            LeavesConfig.modify.noTNTPlaceUpdate = suppress;
            GeneralCompatConfig.tntDoNotUpdate = placement;
            GeneralCompatConfig.tntIgnoreRedstoneSignal = ignore;
            GeneralCompatConfig.tntPowerController = initialPower;
            GeneralCompatConfig.tntFuseDuration = initialFuse;
            game.set(GameRules.TNT_EXPLOSION_DROP_DECAY, decay, null);
            game.set(GameRules.TNT_EXPLODES, explodes, null);
        }
        Bukkit.getLogger().info("[PHASE4] PASS TNT controls, redstone, fuse, NBT, chain reaction and Paper events");
    }

    private void defaultsAndReload() throws Exception {
        for (String value : List.of("-2", "-0.5", "128.01", "NaN", "Infinity")) reject("tntPowerController", value);
        for (String value : List.of("-1", "32768")) reject("tntFuseDuration", value);
        rules.set("tntPowerController", -1);
        rules.set("tntFuseDuration", 80);
        var vanilla = new PrimedTnt(EntityTypes.TNT, level);
        check(vanilla.getFuse() == 80 && vanilla.explosionPower == 4, "vanilla defaults");
        GeneralCompatConfig.tntPowerController = Double.NaN;
        GeneralCompatConfig.tntFuseDuration = Integer.MAX_VALUE;
        var invalid = new PrimedTnt(EntityTypes.TNT, level);
        check(invalid.getFuse() == Short.MAX_VALUE && invalid.explosionPower == 4, "out-of-band configuration");
        rules.set("tntPowerController", 128);
        rules.set("tntFuseDuration", Short.MAX_VALUE);
        var tnt = new PrimedTnt(EntityTypes.TNT, level);
        check(tnt.getFuse() == Short.MAX_VALUE && tnt.explosionPower == 128, "upper bounds");
        tnt.setFuse(17);
        tnt.explosionPower = 1.25F;
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        check(tnt.save(out), "save");
        var tag = out.buildResult();
        rules.set("tntPowerController", 0);
        rules.set("tntFuseDuration", 40);
        var restored = new PrimedTnt(EntityTypes.TNT, level);
        check(restored.explosionPower == 0 && restored.getFuse() == 40, "new defaults");
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        check(restored.getFuse() == 17 && restored.explosionPower == 1.25F, "saved values take priority");
        tag.remove("fuse");
        tag.remove("explosion_power");
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        check(restored.getFuse() == 40 && restored.explosionPower == 4, "missing fuse and implicit vanilla power");
    }

    private void reject(String rule, String value) {
        try {
            CarpetRuleRegistry.get(rule).parse(value);
            throw new AssertionError(rule + " accepted " + value);
        } catch (IllegalArgumentException expected) {
            // Invalid command inputs must be rejected before changing the binding.
        }
    }

    private void redstone() throws Exception {
        rules.set("tntDoNotUpdate", false);
        rules.set("tntIgnoreRedstoneSignal", true);
        rules.set("tntPowerController", 2.5);
        level.setBlock(pos.east(), Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(pos, Blocks.TNT.defaultBlockState(), Block.UPDATE_CLIENTS);
        check(level.getBlockState(pos).is(Blocks.TNT) && cause == null, "ignored powered placement");
        level.neighborChanged(pos, Blocks.REDSTONE_BLOCK, null);
        check(level.getBlockState(pos).is(Blocks.TNT) && cause == null && entities().isEmpty(), "ignored neighbor power");
        check(TntBlock.prime(level, pos), "direct ignition while ignoring redstone");
        var direct = onlyTnt();
        check(direct.getFuse() == 40 && direct.explosionPower == 2.5F, "direct ignition defaults");
        clear();

        rules.set("tntIgnoreRedstoneSignal", false);
        rules.set("tntDoNotUpdate", true);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(pos, Blocks.TNT.defaultBlockState(), Block.UPDATE_CLIENTS);
        check(level.getBlockState(pos).is(Blocks.TNT) && cause == null, "placement-only suppression");
        veto = true;
        level.neighborChanged(pos, Blocks.REDSTONE_BLOCK, null);
        check(cause == TNTPrimeEvent.PrimeCause.REDSTONE && level.getBlockState(pos).is(Blocks.TNT)
            && entities().isEmpty(), "Paper prime veto");
        veto = false;
        cause = null;
        level.neighborChanged(pos, Blocks.REDSTONE_BLOCK, null);
        check(cause == TNTPrimeEvent.PrimeCause.REDSTONE && level.getBlockState(pos).isAir(), "neighbor ignition");
        check(onlyTnt().getFuse() == 40, "neighbor fuse");
        clear();
        rules.set("tntDoNotUpdate", false);
        rules.set("tntFuseDuration", 80);
        rules.set("tntPowerController", -1);
        cause = null;
        level.setBlock(pos, Blocks.TNT.defaultBlockState(), Block.UPDATE_CLIENTS);
        var vanilla = onlyTnt();
        check(cause == TNTPrimeEvent.PrimeCause.REDSTONE && level.getBlockState(pos).isAir()
            && vanilla.getFuse() == 80 && vanilla.explosionPower == 4, "vanilla powered placement");
        clear();
        level.setBlock(pos.east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private void chainReaction() throws Exception {
        rules.set("tntIgnoreRedstoneSignal", true);
        rules.set("tntPowerController", 3.5);
        var explosion = new ServerExplosion(level, null, null, null, Vec3.atCenterOf(pos), 1, false, Explosion.BlockInteraction.DESTROY);
        rules.set("tntFuseDuration", 40);
        Blocks.TNT.wasExploded(level, pos, explosion);
        var chain = onlyTnt();
        check(chain.getFuse() >= 5 && chain.getFuse() < 15 && chain.explosionPower == 3.5F, "shortened chain fuse");
        clear();
        rules.set("tntFuseDuration", 0);
        Blocks.TNT.wasExploded(level, pos, explosion);
        active = onlyTnt();
        check(active.getFuse() == 0, "zero chain fuse");
        rules.set("tntPowerController", -1);
        rules.set("tntFuseDuration", 80);
        level.tickNonPassenger(active);
        check(active.isRemoved() && primes == 1 && radius == 3.5F, "configured radius on first tick");
        check(blasts == 1 && blastYield == 0.5F, "Paper radius override");
    }

    private List<PrimedTnt> entities() {
        return level.getEntitiesOfClass(PrimedTnt.class, area);
    }

    private PrimedTnt onlyTnt() {
        var found = entities();
        check(found.size() == 1, "expected one TNT, got " + found.size());
        return found.getFirst();
    }

    private void clear() {
        for (var tnt : entities()) tnt.discard();
    }

    @EventHandler public void onRedstone(TNTPrimeEvent event) {
        var block = event.getBlock();
        if (block.getWorld() != level.getWorld() || block.getX() != pos.getX() || block.getY() != pos.getY() || block.getZ() != pos.getZ()) return;
        cause = event.getCause();
        if (veto) event.setCancelled(true);
    }

    @EventHandler public void onPrime(ExplosionPrimeEvent event) {
        if (active == null || active.getBukkitEntity() != event.getEntity()) return;
        primes++;
        radius = event.getRadius();
        event.setRadius(2.0F);
    }

    @EventHandler public void onBlast(EntityExplodeEvent event) {
        if (active == null || active.getBukkitEntity() != event.getEntity()) return;
        blasts++;
        blastYield = event.getYield();
        event.setCancelled(true);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError("TNT controls: " + label);
    }
}
