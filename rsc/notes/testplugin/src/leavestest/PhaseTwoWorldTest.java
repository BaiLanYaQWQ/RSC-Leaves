package leavestest;

import com.mojang.authlib.GameProfile;
import io.papermc.paper.configuration.type.number.DoubleOr;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.commands.SummonCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypeIds;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.animal.equine.SkeletonHorse;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.weather.LightningStrikeEvent;

import java.util.OptionalDouble;
import java.util.UUID;

/** Synchronous, isolated flat server only. PhaseOneTest restores the Carpet bindings. */
final class PhaseTwoWorldTest implements Listener {
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;
    private final AABB area;
    private enum Strike { BOLT_ONLY, CANCEL_BOLT, CANCEL_HORSE, TRAP }
    private Strike strike;
    private int bolts, horses, explosions, orbSpawns;
    private boolean cancelExplosion, cancelOrb;

    PhaseTwoWorldTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        // Stay inside the spawn chunk held by TestPlugin, away from the other fixtures.
        pos = new BlockPos((spawn.getBlockX() & ~15) + 8, level.getMaxY() - 50, (spawn.getBlockZ() & ~15) + 8);
        area = new AABB(pos).inflate(4);
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase2.test")) return;
        for (var p : BlockPos.betweenClosed(pos.offset(-4, -4, -4), pos.offset(4, 4, 4))) {
            check(level.getBlockState(p).isAir(), "world test space occupied: " + p);
        }
        check(level.getEntitiesOfClass(Entity.class, area).isEmpty(), "entities in world test space");
        var original = level.getBlockState(pos);
        var below = level.getBlockState(pos.below());
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            lightning();
            explosions();
        } finally {
            HandlerList.unregisterAll(this);
            clearEntities();
            level.setBlock(pos, original, Block.UPDATE_CLIENTS);
            level.setBlock(pos.below(), below, Block.UPDATE_CLIENTS);
        }
        Bukkit.getLogger().info("[PHASE2] PASS summonNaturalLightning traps, command/spawn vetoes, xpFromExplosions drops and events");
    }

    private void clearEntities() {
        for (var entity : level.getEntitiesOfClass(Entity.class, area)) {
            if (entity instanceof LightningBolt || entity instanceof SkeletonHorse || entity instanceof ExperienceOrb || entity instanceof ItemEntity) {
                entity.discard();
            }
        }
    }

    private boolean atFixture(org.bukkit.block.Block block) {
        return block.getWorld() == level.getWorld() && block.getX() == pos.getX() && block.getY() == pos.getY() && block.getZ() == pos.getZ();
    }

    @EventHandler public void lightning(LightningStrikeEvent event) {
        if (event.getCause() != LightningStrikeEvent.Cause.COMMAND || !atFixture(event.getLightning().getLocation().getBlock())) return;
        bolts++;
        if (strike == Strike.CANCEL_BOLT) event.setCancelled(true);
    }

    @EventHandler public void horse(CreatureSpawnEvent event) {
        if (event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.LIGHTNING
            || !(event.getEntity() instanceof org.bukkit.entity.SkeletonHorse) || !atFixture(event.getLocation().getBlock())) return;
        horses++;
        if (strike == Strike.CANCEL_HORSE) event.setCancelled(true);
    }

    private void lightning() throws Exception {
        var spawning = level.paperConfig().entities.spawning;
        var chance = spawning.skeletonHorseThunderSpawnChance;
        var difficulty = level.getDifficulty();
        var gameRules = level.getGameRules();
        boolean mobs = gameRules.get(GameRules.SPAWN_MOBS);
        try {
            // Change only this level, within one tick. HARD has effective difficulty >= 2.25 even in a fresh chunk.
            gameRules.set(GameRules.SPAWN_MOBS, true, null);
            spawning.skeletonHorseThunderSpawnChance = new DoubleOr.Default(OptionalDouble.of(1.0));
            level.serverLevelData.setDifficulty(Difficulty.PEACEFUL);
            rules.set("summonNaturalLightning", true);
            summon(Strike.BOLT_ONLY, "peaceful");
            level.serverLevelData.setDifficulty(Difficulty.HARD);
            rules.set("summonNaturalLightning", false);
            summon(Strike.BOLT_ONLY, "disabled");
            rules.set("summonNaturalLightning", true);
            gameRules.set(GameRules.SPAWN_MOBS, false, null);
            summon(Strike.BOLT_ONLY, "spawn_mobs off");
            gameRules.set(GameRules.SPAWN_MOBS, true, null);
            level.setBlock(pos.below(), Blocks.LIGHTNING_ROD.asList().getFirst().defaultBlockState(), Block.UPDATE_CLIENTS);
            summon(Strike.BOLT_ONLY, "lightning rod");
            level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            summon(Strike.CANCEL_BOLT, "strike veto");
            summon(Strike.CANCEL_HORSE, "horse veto");
            summon(Strike.TRAP, "trap");
        } finally {
            spawning.skeletonHorseThunderSpawnChance = chance;
            level.serverLevelData.setDifficulty(difficulty);
            gameRules.set(GameRules.SPAWN_MOBS, mobs, null);
        }
    }

    private void summon(Strike expected, String label) throws Exception {
        strike = expected;
        bolts = horses = 0;
        var source = level.getServer().createCommandSourceStack().withLevel(level);
        var type = BuiltInRegistries.ENTITY_TYPE.getOrThrow(EntityTypeIds.LIGHTNING_BOLT);
        var bolt = SummonCommand.createEntity(source, type, Vec3.atCenterOf(pos), new CompoundTag(), true);
        try {
            check(bolts == 1 && bolt.inWorld == (expected != Strike.CANCEL_BOLT), label + ": COMMAND strike");
            check(horses == (expected == Strike.TRAP || expected == Strike.CANCEL_HORSE ? 1 : 0), label + ": LIGHTNING spawn");
            var traps = level.getEntitiesOfClass(SkeletonHorse.class, area);
            check(traps.size() == (expected == Strike.TRAP ? 1 : 0), label + ": horse count");
            if (!traps.isEmpty()) {
                var horse = traps.getFirst();
                check(horse.isTrap() && horse.getAge() == 0 && horse.position().equals(bolt.position()), "adult trap at strike");
            }
        } finally {
            if (!bolt.isRemoved()) bolt.discard(); // Never let the summoned lightning tick.
            clearEntities();
        }
    }

    @EventHandler public void explode(BlockExplodeEvent event) {
        if (!atFixture(event.getBlock())) return;
        explosions++;
        if (cancelExplosion) event.setCancelled(true);
    }

    @EventHandler public void tnt(EntityExplodeEvent event) {
        if (event.getEntity() instanceof org.bukkit.entity.TNTPrimed && atFixture(event.getLocation().getBlock())) explosions++;
    }

    @EventHandler public void experience(EntitySpawnEvent event) {
        if (!(event.getEntity() instanceof org.bukkit.entity.ExperienceOrb) || !atFixture(event.getLocation().getBlock())) return;
        orbSpawns++;
        if (cancelOrb) event.setCancelled(true);
    }

    private void explosions() throws Exception {
        // Neither the owner nor the primed TNT needs to join the world or get a tick.
        var owner = new Player(level, new GameProfile(UUID.randomUUID(), "PhaseXp")) {
            @Override public GameType gameMode() { return GameType.SURVIVAL; }
        };
        var center = Vec3.atCenterOf(pos);
        var tnt = new PrimedTnt(level, center.x, center.y, center.z, owner);
        check(tnt.getOwner() == owner, "player TNT owner");
        var gameRules = level.getGameRules();
        boolean drops = gameRules.get(GameRules.BLOCK_DROPS);
        try {
            gameRules.set(GameRules.BLOCK_DROPS, true, null);
            rules.set("explosionNoBlockDamage", false);
            rules.set("xpFromExplosions", false);
            blast(null, Blocks.SCULK, true, 0, "disabled");
            blast(tnt, Blocks.SCULK, true, 1, "vanilla player TNT");
            rules.set("xpFromExplosions", true);
            blast(tnt, Blocks.SCULK, true, 1, "player TNT must not double XP");
            blast(null, Blocks.DIRT, true, 0, "ordinary loot");
            cancelExplosion = true;
            blast(null, Blocks.SCULK, false, 0, "explosion veto");
            cancelExplosion = false;
            rules.set("explosionNoBlockDamage", true);
            blast(null, Blocks.SCULK, false, 0, "protected");
            rules.set("explosionNoBlockDamage", false);
            gameRules.set(GameRules.BLOCK_DROPS, false, null);
            blast(null, Blocks.SCULK, true, 0, "block_drops off");
            gameRules.set(GameRules.BLOCK_DROPS, true, null);
            cancelOrb = true;
            blast(null, Blocks.SCULK, true, 0, "orb veto");
            cancelOrb = false;
            blast(null, Blocks.SCULK, true, 1, "unowned explosion");
        } finally {
            gameRules.set(GameRules.BLOCK_DROPS, drops, null);
        }
    }

    private void blast(PrimedTnt source, Block block, boolean destroyed, int xp, String label) {
        explosions = orbSpawns = 0;
        level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS);
        new ServerExplosion(level, source, null, null, Vec3.atCenterOf(pos), 1f, false, Explosion.BlockInteraction.DESTROY).explode();
        check(explosions == 1 && level.getBlockState(pos).is(destroyed ? Blocks.AIR : block), label + ": explosion result");
        // Sculk gives exactly 1 XP. Check both spawn attempts and stacked value to catch merging of duplicate awards.
        check(orbSpawns == (cancelOrb ? 1 : xp), label + ": orb spawn events " + orbSpawns);
        var orbs = level.getEntitiesOfClass(ExperienceOrb.class, area);
        check(orbs.size() == (xp > 0 ? 1 : 0), label + ": XP orb count");
        if (xp > 0) {
            var orb = orbs.getFirst();
            check(orb.spawnReason == org.bukkit.entity.ExperienceOrb.SpawnReason.BLOCK_BREAK && orb.getValue() * orb.count == xp, label + ": XP reason/value");
        }
        if (block == Blocks.DIRT) {
            var items = level.getEntitiesOfClass(ItemEntity.class, area);
            check(items.size() == 1 && items.getFirst().getItem().is(Items.DIRT), "ordinary explosion drop");
        }
        clearEntities();
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
