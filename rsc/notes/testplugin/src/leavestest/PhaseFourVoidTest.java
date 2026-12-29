package leavestest;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;

/** Synchronous isolated server only. PhaseOneTest restores the Carpet bindings. */
final class PhaseFourVoidTest implements Listener {
    private static final String AMOUNT = "voidDamageAmount";
    private static final String IGNORE = "voidDamageIgnorePlayer";
    private static final String ALTITUDE = "voidRelatedAltitude";
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final int bottom = level.getMinY();
    private LivingEntity target;
    private boolean veto;
    private int hits;
    private double damage;

    PhaseFourVoidTest(PhaseOneTest rules) {
        this.rules = rules;
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase4.test")) return;
        var world = level.getWorld();
        boolean enabled = world.isVoidDamageEnabled();
        double offset = world.getVoidDamageMinBuildHeightOffset();
        float amount = world.getVoidDamageAmount();
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            reject(AMOUNT, "-1");
            reject(AMOUNT, "1e40");
            reject(ALTITUDE, "0");
            reject(ALTITUDE, "1");
            reject(IGNORE, "creative,");
            reject(IGNORE, "survival,unknown");
            rules.set(AMOUNT, 4);
            rules.set(ALTITUDE, -64);
            rules.set(IGNORE, false);
            world.setVoidDamageEnabled(true);
            world.setVoidDamageMinBuildHeightOffset(-9.5);
            world.setVoidDamageAmount(3.5F);
            var cow = new Cow(EntityTypes.COW, level);
            miss(cow, bottom - 9.5, "Paper offset equality");
            hit(cow, bottom - 9.75, 3.5F, "Paper offset and amount");
            rules.set(ALTITUDE, -2.5);
            rules.set(AMOUNT, 2.5);
            world.setVoidDamageEnabled(false);
            miss(cow, bottom - 80, "Paper disabled");
            world.setVoidDamageEnabled(true);
            miss(cow, bottom - 3, "rounded altitude equality");
            hit(cow, bottom - 3.25, 2.5F, "configured amount");
            veto = true;
            hit(cow, bottom - 4, 2.5F, "cancelled void event");
            veto = false;
            rules.set(AMOUNT, 0);
            hit(cow, bottom - 4, 0, "zero damage still fires event");
            rules.set(IGNORE, true);
            var item = new ItemEntity(level, cow.getX(), bottom - 3, cow.getZ(), new ItemStack(Items.STONE));
            item.checkBelowWorld();
            check(!item.isRemoved(), "item at threshold");
            item.setPos(item.getX(), bottom - 3.25, item.getZ());
            item.checkBelowWorld();
            check(item.isRemoved(), "item discarded even with zero damage and player immunity");
            rules.set(ALTITUDE, -1e12);
            miss(cow, bottom - 80, "large offset overflow");
            rules.set(ALTITUDE, -3);
            rules.set(AMOUNT, 2);
            hit(cow, bottom - 4, 2, "player immunity excludes mobs");
            players();
        } finally {
            HandlerList.unregisterAll(this);
            world.setVoidDamageAmount(amount);
            world.setVoidDamageMinBuildHeightOffset(offset);
            world.setVoidDamageEnabled(enabled);
        }
        Bukkit.getLogger().info("[PHASE4] PASS void altitude, item removal, Paper defaults, damage veto and player mode immunity");
    }

    private void players() throws Exception {
        var spawn = level.getWorld().getSpawnLocation();
        var player = PhaseTwoPlayer.create(level, "P4Void", new net.minecraft.core.BlockPos(spawn.getBlockX(), level.getMaxY() - 32, spawn.getBlockZ()));
        try {
            player.setGameMode(GameType.SURVIVAL);
            miss(player, bottom - 4, "all players immune");
            rules.set(IGNORE, "creative,adventure");
            hit(player, bottom - 4, 2, "survival outside list");
            player.setGameMode(GameType.ADVENTURE);
            miss(player, bottom - 4, "second listed mode");
            player.setGameMode(GameType.CREATIVE);
            miss(player, bottom - 4, "first listed mode");
            rules.set(IGNORE, false);
            hit(player, bottom - 4, 2, "creative void damage restored");
        } finally {
            PhaseTwoPlayer.remove(player);
        }
    }

    @EventHandler public void onDamage(EntityDamageEvent event) {
        if (target == null || event.getEntity() != target.getBukkitEntity() || event.getCause() != EntityDamageEvent.DamageCause.VOID) return;
        hits++;
        damage = event.getDamage();
        if (veto) event.setCancelled(true);
    }

    private void miss(LivingEntity entity, double y, String label) {
        probe(entity, y, label, 0, 0);
    }

    private void hit(LivingEntity entity, double y, float expected, String label) {
        probe(entity, y, label, 1, expected);
    }

    private void probe(LivingEntity entity, double y, String label, int expectedHits, float expectedDamage) {
        target = entity;
        hits = 0;
        damage = 0;
        entity.damageCooldownTime = 0;
        entity.setPos(entity.getX(), y, entity.getZ());
        float before = entity.getHealth();
        entity.checkBelowWorld();
        check(hits == expectedHits && damage == expectedDamage && entity.getHealth() == before - (veto ? 0 : expectedDamage),
            label + " events=" + hits + " damage=" + damage + " health=" + before + " -> " + entity.getHealth());
    }

    private static void reject(String rule, String value) {
        try {
            CarpetRuleRegistry.get(rule).parse(value);
            throw new AssertionError("accepted " + rule + " " + value);
        } catch (IllegalArgumentException expected) {
            // Invalid input must fail before mutating the binding.
        }
    }

    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError("void " + label);
    }
}
