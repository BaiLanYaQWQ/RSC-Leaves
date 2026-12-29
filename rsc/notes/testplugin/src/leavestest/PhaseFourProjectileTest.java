package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.monster.Endermite;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.ShulkerBullet;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.leavesmc.leaves.LeavesConfig;

/** Synchronous flat server fixture. PhaseOneTest restores the Carpet bindings. */
final class PhaseFourProjectileTest implements Listener {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos = new BlockPos(7, 224, 7);
    private final AABB area = new AABB(pos).inflate(4);
    private ServerPlayer player;
    private enum Veto { NONE, HIT, DAMAGE, EFFECT, TELEPORT, SPAWN }
    private Veto veto;
    private int hits, damageEvents, effects, teleports, spawns;
    private double damage;

    PhaseFourProjectileTest(PhaseOneTest rules) {
        this.rules = rules;
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase4.test")) return;
        check(Bukkit.isPrimaryThread() && level.isFlat() && Bukkit.getOnlinePlayers().isEmpty()
            && level.getChunkIfLoaded(pos) != null && level.getEntitiesOfClass(Endermite.class, area).isEmpty(), "projectile fixture");
        var game = level.getGameRules();
        var oldDifficulty = level.getDifficulty();
        boolean mobs = game.get(GameRules.SPAWN_MOBS);
        boolean monsters = game.get(GameRules.SPAWN_MONSTERS);
        player = PhaseTwoPlayer.create(level, "P4Projectiles", pos);
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            player.setGameMode(GameType.SURVIVAL);
            level.serverLevelData.setDifficulty(Difficulty.NORMAL);
            game.set(GameRules.SPAWN_MOBS, true, null);
            game.set(GameRules.SPAWN_MONSTERS, true, null);
            bullets();
            var target = level.getBlockState(pos.below());
            check(target.isAir(), "pearl path occupied");
            try {
                // Projectile.hitTargetOrDeflectSelf ignores stale block hits on air.
                level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                pearls();
            } finally {
                level.setBlock(pos.below(), target, Block.UPDATE_CLIENTS);
            }
            fishing();
        } finally {
            HandlerList.unregisterAll(this);
            for (var mite : level.getEntitiesOfClass(Endermite.class, area)) mite.discard();
            PhaseTwoPlayer.remove(player);
            game.set(GameRules.SPAWN_MONSTERS, monsters, null);
            game.set(GameRules.SPAWN_MOBS, mobs, null);
            level.serverLevelData.setDifficulty(oldDifficulty);
        }
        Bukkit.getLogger().info("[PHASE4] PASS shulker hits, pearl teleport/damage/endermites, fishing open water and plugin vetoes");
    }

    @EventHandler public void hit(ProjectileHitEvent event) {
        if (event.getHitEntity() != player.getBukkitEntity()) return;
        hits++;
        if (veto == Veto.HIT) event.setCancelled(true);
    }

    @EventHandler public void hurt(EntityDamageEvent event) {
        if (event.getEntity() != player.getBukkitEntity()) return;
        damageEvents++;
        damage = event.getDamage();
        if (veto == Veto.DAMAGE) event.setCancelled(true);
    }

    @EventHandler public void effect(EntityPotionEffectEvent event) {
        if (event.getEntity() != player.getBukkitEntity() || event.getCause() != EntityPotionEffectEvent.Cause.ATTACK) return;
        effects++;
        if (veto == Veto.EFFECT) event.setCancelled(true);
    }

    @EventHandler public void teleport(PlayerTeleportEvent event) {
        if (event.getPlayer() != player.getBukkitEntity() || event.getCause() != PlayerTeleportEvent.TeleportCause.ENDER_PEARL) return;
        teleports++;
        if (veto == Veto.TELEPORT) event.setCancelled(true);
    }

    @EventHandler public void spawn(CreatureSpawnEvent event) {
        if (event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.ENDER_PEARL) return;
        spawns++;
        if (veto == Veto.SPAWN) event.setCancelled(true);
    }

    private void reset(Veto cancel) {
        veto = cancel;
        player.setHealth(player.getMaxHealth());
        player.damageCooldownTime = 0;
        player.removeEffect(MobEffects.LEVITATION);
        hits = damageEvents = effects = teleports = spawns = 0;
        damage = 0;
    }

    private void bullets() throws Exception {
        rules.set("immuneShulkerBullet", false);
        rules.set("shulkerHitLevitationDisabled", false);
        bullet(Veto.NONE, true, true);
        bullet(Veto.DAMAGE, true, false);
        bullet(Veto.EFFECT, true, true);
        bullet(Veto.HIT, false, false);
        rules.set("shulkerHitLevitationDisabled", true);
        bullet(Veto.NONE, true, false);
        rules.set("immuneShulkerBullet", true);
        bullet(Veto.NONE, false, false);
        cowBullet(false, false);
        rules.set("shulkerHitLevitationDisabled", false);
        bullet(Veto.NONE, false, false);
        cowBullet(false, false);
        rules.set("immuneShulkerBullet", false);
        rules.set("shulkerHitLevitationDisabled", true);
        cowBullet(true, false);
        rules.set("shulkerHitLevitationDisabled", false);
        cowBullet(true, true);
    }

    private void cowBullet(boolean damage, boolean levitation) {
        var cow = new Cow(EntityTypes.COW, level);
        cow.snapTo(Vec3.atBottomCenterOf(pos));
        fire(cow);
        check(cow.getHealth() == cow.getMaxHealth() - (damage ? 4 : 0)
            && cow.hasEffect(MobEffects.LEVITATION) == levitation, "mob hit " + damage + "/" + levitation);
    }

    private void fire(LivingEntity target) {
        var bullet = new ShulkerBullet(EntityTypes.SHULKER_BULLET, level);
        bullet.snapTo(Vec3.atCenterOf(pos));
        try {
            bullet.preHitTargetOrDeflectSelf(new EntityHitResult(target));
            check(bullet.isRemoved() == (veto != Veto.HIT), "bullet removal " + veto);
        } finally {
            if (!bullet.isRemoved()) bullet.discard();
        }
    }

    private void bullet(Veto cancel, boolean hurts, boolean levitates) {
        reset(cancel);
        fire(player);
        check(hits == 1 && damageEvents == (hurts ? 1 : 0) && damage == (hurts ? 4 : 0), "bullet events " + cancel);
        check(player.getHealth() == player.getMaxHealth() - (hurts && cancel != Veto.DAMAGE ? 4 : 0), "bullet damage " + cancel);
        var effect = player.getEffect(MobEffects.LEVITATION);
        check(effects == (levitates ? 1 : 0) && (effect != null) == (levitates && cancel != Veto.EFFECT)
            && (effect == null || effect.getDuration() == 200), "levitation " + cancel);
    }

    private void pearls() throws Exception {
        rules.set("notDamageEnderPearl", false);
        rules.set("mitePearl", false);
        // The impact emits 32 particles before rolling. Seeds 0 and 10 then yield 0.614 and 0.030.
        pearl(0, Veto.NONE, true, false);
        pearl(10, Veto.DAMAGE, true, true);
        rules.set("mitePearl", true);
        pearl(0, Veto.NONE, true, true);
        pearl(0, Veto.SPAWN, true, true);
        pearl(0, Veto.TELEPORT, false, false);
        rules.set("notDamageEnderPearl", true);
        pearl(0, Veto.NONE, false, true);
        level.getGameRules().set(GameRules.SPAWN_MONSTERS, false, null);
        pearl(0, Veto.NONE, false, false);
        level.getGameRules().set(GameRules.SPAWN_MONSTERS, true, null);
        level.serverLevelData.setDifficulty(Difficulty.PEACEFUL);
        pearl(0, Veto.NONE, false, false);
    }

    private void pearl(int seed, Veto cancel, boolean hurts, boolean spawn) {
        reset(cancel);
        var start = Vec3.atBottomCenterOf(pos.south(2));
        var end = Vec3.atBottomCenterOf(pos);
        player.snapTo(start);
        player.fallDistance = 8;
        // Give only this pearl a seedable RNG. Paper shares a locked random source by default.
        var config = LeavesConfig.modify;
        boolean vanilla = config.useVanillaRandom;
        ThrownEnderpearl pearl;
        try {
            config.useVanillaRandom = true;
            pearl = new ThrownEnderpearl(EntityTypes.ENDER_PEARL, level);
        } finally {
            config.useVanillaRandom = vanilla;
        }
        try {
            pearl.setOwner(player);
            pearl.snapTo(end);
            // Exercise registration and removal through the normal entity lookup.
            check(level.addFreshEntity(pearl) && player.getEnderPearls().contains(pearl), "pearl registration");
            check(pearl.random != Entity.SHARED_RANDOM, "private pearl RNG");
            pearl.random.setSeed(seed);
            pearl.preHitTargetOrDeflectSelf(new BlockHitResult(end, Direction.UP, pos.below(), false));
            check(pearl.isRemoved() && !player.getEnderPearls().contains(pearl), "pearl removal, removed=" + pearl.isRemoved() + " teleports=" + teleports);
            check(teleports == 1 && player.position().equals(cancel == Veto.TELEPORT ? start : end), "pearl teleport " + cancel);
            if (cancel != Veto.TELEPORT) check(player.fallDistance == 0, "pearl fall reset");
            check(damageEvents == (hurts ? 1 : 0) && damage == (hurts ? 5 : 0)
                && player.getHealth() == player.getMaxHealth() - (hurts && cancel != Veto.DAMAGE ? 5 : 0), "pearl damage " + cancel);
            var mites = level.getEntitiesOfClass(Endermite.class, area);
            check(spawns == (spawn ? 1 : 0) && mites.size() == (spawn && cancel != Veto.SPAWN ? 1 : 0)
                && mites.stream().allMatch(mite -> mite.position().equals(start)), "endermite at origin seed=" + seed + " " + cancel + " events=" + spawns);
            for (var mite : mites) mite.discard();
        } finally {
            if (!pearl.isRemoved()) pearl.discard();
        }
    }

    private void fishing() throws Exception {
        var pool = BlockPos.betweenClosedStream(pos.offset(-2, -1, -2), pos.offset(2, 0, 2)).map(BlockPos::immutable).toList();
        check(pool.stream().allMatch(level::isEmptyBlock), "fishing pool occupied");
        var hook = new FishingHook(EntityTypes.FISHING_BOBBER, level);
        try {
            for (var block : pool) level.setBlock(block, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
            rules.set("disableOpenOrWaterDetection", false);
            check(hook.calculateOpenWater(pos), "open pool");
            level.setBlock(pos.east(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            check(!hook.calculateOpenWater(pos), "obstructed pool");
            rules.set("disableOpenOrWaterDetection", true);
            check(hook.calculateOpenWater(pos), "open water bypass");
            rules.set("disableOpenOrWaterDetection", false);
            check(!hook.calculateOpenWater(pos), "open water check restored");
        } finally {
            for (var block : pool) level.setBlock(block, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
