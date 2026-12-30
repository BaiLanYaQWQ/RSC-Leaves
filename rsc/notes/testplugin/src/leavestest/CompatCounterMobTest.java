package leavestest;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.leavesmc.leaves.carpet.CarpetCreeperCommand;
import org.leavesmc.leaves.carpet.CarpetMobDrops;

import static leavestest.CompatCounterTest.check;

final class CompatCounterMobTest implements Listener {
    private final CompatCounterTest test;
    private final ServerLevel level;
    private final PhaseOneTest rules;
    private int creepers, primes, redstone, glowstone;
    private boolean cancelSpawn;
    private Creeper last;
    private Witch dying;
    private WitherSkeleton skeleton;
    private boolean vetoSkeleton;
    private int normalSkulls, extraSkulls;

    CompatCounterMobTest(CompatCounterTest test) {
        this.test = test;
        level = test.level;
        rules = test.rules;
    }

    @EventHandler public void spawn(CreatureSpawnEvent event) {
        if (((CraftEntity) event.getEntity()).getHandle() instanceof Creeper creeper) {
            last = creeper;
            creepers++;
            if (cancelSpawn) event.setCancelled(true);
        }
    }

    @EventHandler public void prime(ExplosionPrimeEvent event) {
        if (((CraftEntity) event.getEntity()).getHandle() == last) {
            primes++;
            event.setCancelled(true);
        }
    }

    @EventHandler public void extraSkull(org.bukkit.event.entity.EntityDropItemEvent event) {
        if (((CraftEntity) event.getEntity()).getHandle() != skeleton) return;
        if (event.getItemDrop().getItemStack().getType() == Material.WITHER_SKELETON_SKULL) extraSkulls++;
        event.setCancelled(true); // this is the separate post-death drop
    }

    @EventHandler public void death(EntityDeathEvent event) {
        if (((CraftEntity) event.getEntity()).getHandle() == skeleton) {
            for (var item : event.getDrops()) {
                if (item.getType() == Material.WITHER_SKELETON_SKULL) normalSkulls += item.getAmount();
            }
            event.getDrops().clear();
            if (vetoSkeleton) event.setCancelled(true);
            return;
        }
        if (((CraftEntity) event.getEntity()).getHandle() != dying) return;
        for (var drop : event.getDrops()) {
            if (drop.getType() == Material.REDSTONE) redstone += drop.getAmount();
            if (drop.getType() == Material.GLOWSTONE_DUST) glowstone += drop.getAmount();
        }
        event.setCancelled(true);
    }

    void run(ServerPlayer player) throws Exception {
        Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
        try {
            player.setGameMode(GameType.SURVIVAL);
            player.snapTo(test.pos.getX() + 0.5, test.pos.getY(), test.pos.getZ() + 2.5, 180, 32);
            visibility(player);
            drops();
            memory();
            creeper(player);
        } finally {
            HandlerList.unregisterAll(this);
            CarpetCreeperCommand.reset();
            if (last != null && !last.isRemoved()) last.discard();
            if (dying != null && !dying.isRemoved()) dying.discard();
        }
        Bukkit.getLogger().info("[COUNTER] PASS visibility, leashes, parrots, death event loot and vetoes, memory preservation, creeper lifecycle");
    }

    private void visibility(ServerPlayer player) throws Exception {
        var zombie = new Zombie(level);
        rules.set("superLeash", false);
        check(!zombie.canBeLeashed(), "hostile leash disabled");
        rules.set("superLeash", true);
        rules.set("strongLeash", true);
        check(zombie.canBeLeashed() && zombie.leashSnapDistance() == Double.MAX_VALUE, "leash overrides");
        rules.set("superLeash", false);
        rules.set("strongLeash", false);

        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CREEPER_HEAD));
        rules.set("gazeDisguiseEquipmentExtended", true);
        check(!LivingEntity.PLAYER_NOT_WEARING_DISGUISE_ITEM.test(player), "gaze disguise");
        rules.set("gazeDisguiseEquipmentExtended", false);
        player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        player.setInvisible(true);
        rules.set("perfectInvisibility", false);
        check(player.getVisibilityPercent(level, zombie) > 0, "vanilla visible fraction");
        rules.set("perfectInvisibility", true);
        check(player.getVisibilityPercent(level, zombie) == 0, "perfect invisibility");
        player.setInvisible(false);
        rules.set("perfectInvisibility", false);
        player.setShiftKeyDown(true);
        rules.set("sneakInvisibility", true);
        check(player.getVisibilityPercent(level, zombie) == 0, "sneak invisibility");
        player.setShiftKeyDown(false);
        rules.set("sneakInvisibility", false);
        var first = EntityTypes.PARROT.create(level, EntitySpawnReason.COMMAND);
        var second = EntityTypes.PARROT.create(level, EntitySpawnReason.COMMAND);
        rules.set("breedableParrots", "none");
        var food = new ItemStack(Items.WHEAT_SEEDS);
        check(!first.isFood(food) && first.getBreedOffspring(level, second) == null, "unmodified parrot");
        rules.set("breedableParrots", "minecraft:wheat_seeds");
        check(first.isFood(food) && !first.isFood(new ItemStack(Items.APPLE)), "configured parrot food");
        var child = first.getBreedOffspring(level, second);
        check(child != null && child.isBaby(), "baby parrot");
        rules.set("breedableParrots", "none");
        check(child.isBaby() && !first.isFood(food), "baby survives rule toggle");
    }

    private int count(LivingEntity mob, Item expected) {
        return mob.deathDropItems.stream().filter(drop -> drop.item() == expected).mapToInt(drop -> drop.stack().getAmount()).sum();
    }

    private void skull(boolean enabled, boolean normalLoot, boolean veto) throws Exception {
        rules.set("easyWitherSkeletonSkullDrop", enabled);
        normalSkulls = extraSkulls = 0;
        vetoSkeleton = veto;
        skeleton = new WitherSkeleton(EntityTypes.WITHER_SKELETON, level) {
            @Override protected boolean shouldDropLoot(ServerLevel world) { return normalLoot; }
            @Override protected void dropFromLootTable(ServerLevel world, net.minecraft.world.damagesource.DamageSource source, boolean byPlayer) {
                spawnAtLocation(world, Items.WITHER_SKELETON_SKULL);
            }
        };
        try {
            skeleton.snapTo(test.pos, 0, 0);
            check(level.addFreshEntity(skeleton, CreatureSpawnEvent.SpawnReason.CUSTOM), "skull fixture");
            skeleton.die(skeleton.damageSources().generic());
            check(normalSkulls == (normalLoot ? 1 : 0) && extraSkulls == (enabled && !veto ? 1 : 0),
                "normal and additional skulls " + enabled + "/" + normalLoot + "/" + veto + ": " + normalSkulls + "/" + extraSkulls);
            if (!veto) {
                skeleton.die(skeleton.damageSources().generic());
                check(extraSkulls == (enabled ? 1 : 0), "repeated die cannot duplicate the extra skull");
            }
        } finally {
            skeleton.discard();
            skeleton = null;
        }
    }

    private void drops() throws Exception {
        var golem = new IronGolem(EntityTypes.IRON_GOLEM, level);
        golem.deathDropItems = new ArrayList<>();
        golem.spawnAtLocation(level, Items.POPPY);
        golem.spawnAtLocation(level, Items.IRON_INGOT);
        rules.set("ironGolemNoDropFlower", true);
        CarpetMobDrops.apply(golem, level);
        golem.spawnAtLocation(level, new ItemStack(Items.POPPY));
        check(count(golem, Items.POPPY) == 0 && count(golem, Items.IRON_INGOT) == 1, "flower filter");
        rules.set("ironGolemNoDropFlower", false);

        skull(true, true, false);
        skull(true, false, false);
        skull(true, true, true);
        skull(false, true, false);

        var piglin = new ZombifiedPiglin(EntityTypes.ZOMBIFIED_PIGLIN, level);
        piglin.deathDropItems = new ArrayList<>();
        rules.set("renewableNetheriteScrap", 1);
        piglin.setBaby(true);
        CarpetMobDrops.apply(piglin, level);
        check(piglin.deathDropItems.isEmpty(), "baby scrap");
        piglin.spawnAtLocation(level, new ItemStack(Items.ROTTEN_FLESH));
        check(count(piglin, Items.NETHERITE_SCRAP) == 0, "no extra drop for babies");
        piglin.setBaby(false);
        piglin.deathDropItems.clear();
        CarpetMobDrops.apply(piglin, level);
        check(piglin.deathDropItems.isEmpty(), "empty loot table has no scrap roll");
        piglin.spawnAtLocation(level, new ItemStack(Items.ROTTEN_FLESH));
        piglin.spawnAtLocation(level, new ItemStack(Items.GOLD_NUGGET));
        check(count(piglin, Items.NETHERITE_SCRAP) == 1 && count(piglin, Items.GOLD_NUGGET) == 1
            && count(piglin, Items.ROTTEN_FLESH) == 1, "one scrap roll per adult with ordinary loot");
        rules.set("renewableNetheriteScrap", 0);

        rules.set("witchRedstoneDustDropController", 11);
        rules.set("witchGlowstoneDustDropController", 12);
        dying = new Witch(EntityTypes.WITCH, level);
        dying.snapTo(test.pos, 0, 0);
        check(level.addFreshEntity(dying, CreatureSpawnEvent.SpawnReason.CUSTOM), "witch fixture");
        dying.die(dying.damageSources().generic());
        check(redstone >= 11 && glowstone >= 12 && dying.isAlive(), "vetoed witch death");
        dying.discard();
        rules.set("witchRedstoneDustDropController", -1);
        rules.set("witchGlowstoneDustDropController", -1);
    }

    private void memory() throws Exception {
        rules.set("entityBrainMemoryUnfreedFix", true);
        for (var reason : List.of(Entity.RemovalReason.DISCARDED, Entity.RemovalReason.UNLOADED_TO_CHUNK,
            Entity.RemovalReason.CHANGED_DIMENSION)) {
            var villager = EntityTypes.VILLAGER.create(level, EntitySpawnReason.COMMAND);
            villager.getBrain().setMemory(MemoryModuleType.LAST_WOKEN, 23L);
            check(villager.getBrain().hasMemoryValue(MemoryModuleType.LAST_WOKEN), "villager memory fixture");
            if (reason.shouldDestroy()) villager.setRemoved(reason, org.bukkit.event.entity.EntityRemoveEvent.Cause.DISCARD);
            else villager.remove(reason, org.bukkit.event.entity.EntityRemoveEvent.Cause.UNLOAD);
            check(villager.getBrain().hasMemoryValue(MemoryModuleType.LAST_WOKEN) != reason.shouldDestroy(), "memory " + reason);
        }
        rules.set("entityBrainMemoryUnfreedFix", false);
        class Probe extends Zombie {
            Probe(ServerLevel world) { super(world); }
            void progressDeath() { tickDeath(); }
        }
        var probe = new Probe(level);
        rules.set("entityInstantDeathRemoval", false);
        probe.progressDeath();
        check(!probe.isRemoved(), "default death animation");
        rules.set("entityInstantDeathRemoval", true);
        probe.progressDeath();
        check(probe.isRemoved(), "immediate death");
        rules.set("entityInstantDeathRemoval", false);
    }

    private void creeper(ServerPlayer player) throws Exception {
        var dispatcher = test.server.getCommands().getDispatcher();
        var source = test.server.createCommandSourceStack().withEntity(player).withSource(test);
        rules.set("commandCreeper", "true");
        cancelSpawn = true;
        check(dispatcher.execute("creeper @s", source) == 0 && creepers == 1, "creeper spawn veto");
        cancelSpawn = false;
        check(dispatcher.execute("creeper @s", source) == 1 && creepers == 2 && !last.persist && last.isNoAi(), "temporary creeper");
        check(dispatcher.execute("creeper @s", source) == 0 && creepers == 2, "duplicate countdown");
        for (int i = 0; i < 29; i++) CarpetCreeperCommand.tick(test.server);
        check(primes == 0 && !last.isRemoved(), "early prime");
        CarpetCreeperCommand.tick(test.server);
        check(primes == 1 && last.isRemoved(), "creeper prime veto");
        check(dispatcher.execute("creeper @s", source) == 1, "creeper second task");
        rules.set("commandCreeper", "false");
        CarpetCreeperCommand.tick(test.server);
        check(last.isRemoved() && primes == 1, "disabled creeper cleanup");
    }
}
