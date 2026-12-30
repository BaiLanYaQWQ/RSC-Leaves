package leavestest;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ambient.Bat;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.goat.Goat;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;

/** Synchronous isolated-server fixture. Mobs stay unregistered and projectile launches are vetoed. */
final class PhaseFourMobRulesTest implements Listener {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final List<Boolean> shots = new ArrayList<>();
    private Creeper creeper;
    private Zombie victim;
    private boolean cancelTarget, cancelDeath;
    private int targetEvents, heads;

    PhaseFourMobRulesTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase4.test")) return;
        var spawn = level.getWorld().getSpawnLocation();
        var pos = new BlockPos(spawn.getBlockX(), 210, spawn.getBlockZ());
        check(level.isFlat() && level.getChunkIfLoaded(pos) != null && Bukkit.getOnlinePlayers().isEmpty(), "flat mob fixture");
        var oldDifficulty = level.getDifficulty();
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            level.serverLevelData.setDifficulty(Difficulty.NORMAL);
            bats(new BlockPos(pos.getX(), level.getMinY() + 1, pos.getZ()));
            creeper = new Creeper(EntityTypes.CREEPER, level);
            creeper.setPos(Vec3.atCenterOf(pos));
            targets();
            heads();
            leaders();
            skulls(pos);
        } finally {
            HandlerList.unregisterAll(this);
            level.serverLevelData.setDifficulty(oldDifficulty);
        }
        Bukkit.getLogger().info("[PHASE4] PASS bat placement, creeper targets and death drops, leader health, wither skull modes");
    }

    private void bats(BlockPos pos) throws Exception {
        // Probe the placement predicate under the flat world's surface, before obstruction tests.
        var floor = level.getBlockState(pos.below());
        check(!floor.hasBlockEntity(), "bat floor");
        try {
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            for (boolean disabled : List.of(false, true, false)) {
                rules.set("disableBatCanSpawn", disabled);
                check(Bat.checkBatSpawnRules(EntityTypes.BAT, level, EntitySpawnReason.NATURAL, pos, RandomSource.create(4096L))
                    == !disabled, "bat spawn " + disabled);
            }
        } finally {
            level.setBlock(pos.below(), floor, Block.UPDATE_CLIENTS);
        }
    }

    @EventHandler public void target(EntityTargetLivingEntityEvent event) {
        if (event.getEntity() != creeper.getBukkitEntity()) return;
        targetEvents++;
        if (cancelTarget) event.setCancelled(true);
    }

    private void targets() throws Exception {
        var cow = new Cow(EntityTypes.COW, level);
        var goat = new Goat(EntityTypes.GOAT, level);
        var reason = org.bukkit.event.entity.EntityTargetEvent.TargetReason.CLOSEST_ENTITY;
        rules.set("peacefulCreeper", false);
        check(!creeper.setTarget(goat, reason) && targetEvents == 0, "goat exemption");
        cancelTarget = true;
        check(!creeper.setTarget(cow, reason) && targetEvents == 1 && creeper.getTarget() == null, "target veto");
        cancelTarget = false;
        check(creeper.setTarget(cow, reason) && targetEvents == 2 && creeper.getTarget() == cow, "normal target");
        rules.set("peacefulCreeper", true);
        check(creeper.setTarget(null, null) && creeper.getTarget() == null, "clear existing target");
        check(!creeper.setTarget(cow, reason) && targetEvents == 2 && creeper.getTarget() == null, "peaceful acquisition");
        rules.set("peacefulCreeper", false);
    }

    @EventHandler public void death(EntityDeathEvent event) {
        if (victim == null || event.getEntity() != victim.getBukkitEntity()) return;
        heads = (int) event.getDrops().stream().filter(item -> item.getType() == Material.ZOMBIE_HEAD).count();
        event.getDrops().clear();
        event.setDroppedExp(0);
        event.setCancelled(cancelDeath);
    }

    private void kill(boolean cancel, int expectedHeads, String message) {
        heads = -1;
        cancelDeath = cancel;
        victim = new Zombie(level);
        victim.setPos(creeper.position());
        victim.setSilent(true);
        victim.die(level.damageSources().explosion(creeper, creeper));
        check(heads == expectedHeads && victim.isAlive() == cancel, message + " heads=" + heads);
    }

    private void heads() throws Exception {
        var game = level.getGameRules();
        boolean drops = game.get(GameRules.MOB_DROPS);
        try {
            game.set(GameRules.MOB_DROPS, true, null);
            rules.set("superChargedCreeper", false);
            creeper.setPowered(true);
            kill(true, 1, "cancelled death");
            kill(false, 1, "first committed death");
            kill(false, 0, "single head limit");
            rules.set("superChargedCreeper", true);
            kill(false, 1, "second head");
            kill(false, 1, "third head");
            creeper.setPowered(false);
            kill(false, 0, "unpowered");
            creeper.setPowered(true);
            game.set(GameRules.MOB_DROPS, false, null);
            kill(false, 0, "mob drops off");
        } finally {
            game.set(GameRules.MOB_DROPS, drops, null);
        }
    }

    private void leaders() throws Exception {
        class Leader extends Zombie {
            Leader(ServerLevel world) { super(world); }
            void roll(EntitySpawnReason reason) {
                // Guarantee the 5% leader roll without reseeding Paper's shared entity RNG.
                handleAttributes(20.0F, reason);
            }
        }
        for (boolean disabled : List.of(false, true)) {
            rules.set("leaderZombieSpawnWithMaxHealthDisabled", disabled);
            for (var reason : List.of(EntitySpawnReason.NATURAL, EntitySpawnReason.CONVERSION,
                    EntitySpawnReason.LOAD, EntitySpawnReason.DIMENSION_TRAVEL)) {
                var mob = new Leader(level);
                float before = mob.getHealth();
                mob.roll(reason);
                check(mob.getMaxHealth() > before, "leader bonus " + reason);
                boolean heal = !disabled && reason == EntitySpawnReason.NATURAL;
                check(mob.getHealth() == (heal ? mob.getMaxHealth() : before), "leader health " + reason + " " + disabled);
            }
        }
    }

    @EventHandler public void launch(ProjectileLaunchEvent event) {
        if (((CraftEntity) event.getEntity()).getHandle() instanceof WitherSkull skull) {
            shots.add(skull.isDangerous());
            event.setCancelled(true);
        }
    }

    private void skulls(BlockPos pos) throws Exception {
        try {
            CarpetRuleRegistry.get("blueSkullController").parse("sometimes");
            throw new AssertionError("invalid skull mode accepted");
        } catch (IllegalArgumentException expected) {}
        var random = Entity.class.getDeclaredField("random");
        random.setAccessible(true);
        long seed = 0;
        while (true) {
            float roll = RandomSource.create(seed).nextFloat();
            if (roll > 0.01F && roll < 0.09F) break;
            seed++;
        }
        class Boss extends WitherBoss {
            Boss(ServerLevel world) {
                super(EntityTypes.WITHER, world);
                setPos(Vec3.atCenterOf(pos));
                setSilent(true);
            }
            void idle(ServerLevel world) {
                for (int i = 0; i < 17; i++) {
                    tickCount += 20;
                    customServerAiStep(world);
                }
            }
        }
        for (String mode : List.of("vanilla", "surely", "never")) {
            rules.set("blueSkullController", mode);
            var boss = new Boss(level);
            shots.clear();
            for (boolean more : List.of(false, true)) {
                rules.set("moreBlueSkulls", more);
                random.set(boss, RandomSource.create(seed));
                boss.performRangedAttack(creeper, 1.0F);
            }
            check(shots.equals(List.of(mode.equals("surely"), !mode.equals("never"))), "main head " + mode + " " + shots);
            shots.clear();
            boss.idle(level);
            check(shots.equals(mode.equals("never") ? List.of() : List.of(true, true)), "idle heads " + mode + " " + shots);
        }
        rules.set("blueSkullController", "vanilla");
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
