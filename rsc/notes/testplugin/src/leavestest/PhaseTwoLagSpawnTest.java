package leavestest;

import ca.spottedleaf.moonrise.common.misc.NearbyPlayers;
import com.destroystokyo.paper.event.entity.PreCreatureSpawnEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.LagFreeSpawningHelper;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Opt-in, synchronous, empty flat plains test server only. Uses the spawn chunk held by TestPlugin. */
final class PhaseTwoLagSpawnTest implements Listener {
    private static final String RULE = "lagFreeSpawning";
    private static final MobCategory ANIMALS = MobCategory.CREATURE;
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos center;
    private final Map<BlockPos, BlockState> originals = new LinkedHashMap<>();
    private final List<Mob> added = new ArrayList<>();
    private final List<Integer> events = new ArrayList<>();
    private Mob blocker;
    private ServerBot bot;
    private enum Mode { ABORT, BLOCK, RETRY, VETO_FIRST, ACCEPT }
    private Mode mode;
    private int pre, attempts, firstMarker, marker, tracked;
    private EntityType<?> selected;

    PhaseTwoLagSpawnTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        center = new BlockPos((spawn.getBlockX() & ~15) + 8, level.getMaxY() - 8, (spawn.getBlockZ() & ~15) + 8);
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase2.test")) return;
        check(Bukkit.isPrimaryThread() && level.isFlat() && level.getDifficulty() == Difficulty.PEACEFUL
            && level.realPlayers().isEmpty(), "requires isolated peaceful flat overworld");
        check(level.isLoadedAndInBounds(center), "spawn chunk not available");
        for (var p : BlockPos.betweenClosed(center.offset(-6, -4, -6), center.offset(6, 3, 6))) {
            check(level.getBlockState(p).isAir(), "fixture occupied: " + p);
        }
        check(level.getEntitiesOfClass(Entity.class, new AABB(center).inflate(7)).isEmpty(), "fixture entities");
        boolean original = GeneralCompatConfig.lagFreeSpawning;
        Map<ServerPlayer, Integer> backoff = new IdentityHashMap<>();
        for (var player : level.players()) backoff.put(player, player.mobBackoffCounts[MobCategory.MONSTER.ordinal()]);
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            rules.set(RULE, true);
            guards();
            collisions();
            for (var p : BlockPos.betweenClosed(center.offset(-5, -1, -5), center.offset(5, -1, 5))) put(p, Blocks.GRASS_BLOCK);
            check(level.getRawBrightness(center, 0) > 8, "animal pad needs skylight");
            blocker = EntityTypes.COW.create(level, EntitySpawnReason.COMMAND);
            check(blocker != null, "blocker factory");
            blocker.snapTo(center.below(4), 0, 0);
            check(level.addFreshEntity(blocker), "blocker add");
            var location = new Location(level.getWorld(), center.getX() + 0.5, center.getY() - 10, center.getZ() + 0.5);
            bot = BotList.INSTANCE.createNewBot(BotCreateState.builder("P2LagSpawn", location).build(), true);
            check(bot != null && !bot.isSpectator() && level.players().contains(bot), "distance bot");
            pass(Mode.ACCEPT);
            check(pre == 0 && attempts == 0, "within player exclusion radius");
            bot.snapTo(center.below(160), 0, 0);
            check(level.getNearestPlayer(center.getX() + 0.5, center.getY(), center.getZ() + 0.5, 128, false) == null,
                "unexpected nearby player");
            // Even a monster >128 blocks away must reach Paper's pre-event and backoff path.
            var nearby = level.moonrise$getNearbyPlayers().getPlayers(center, NearbyPlayers.NearbyMapType.TICK_VIEW_DISTANCE);
            boolean counted = level.paperConfig().entities.spawning.perPlayerMobSpawns && nearby != null && nearby.contains(bot);
            int before = bot.mobBackoffCounts[MobCategory.MONSTER.ordinal()];
            pass(Mode.ABORT);
            check(pre == 1 && attempts == 0 && events.isEmpty(), "Paper pre abort");
            check(bot.mobBackoffCounts[MobCategory.MONSTER.ordinal()] == before + (counted ? 1 : 0), "Paper backoff");
            for (boolean enabled : new boolean[]{false, true, false}) {
                rules.set(RULE, enabled);
                check(LagFreeSpawningHelper.enabled(level) == enabled, "toggle");
                retry(enabled);
            }
            rules.set(RULE, true);
            veto();
        } finally {
            HandlerList.unregisterAll(this);
            clearAdded();
            if (blocker != null && !blocker.isRemoved()) blocker.discard();
            if (bot != null) BotList.INSTANCE.removeBot(bot, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false);
            backoff.forEach((player, count) -> player.mobBackoffCounts[MobCategory.MONSTER.ordinal()] = count);
            originals.forEach((p, state) -> level.setBlock(p, state, Block.UPDATE_CLIENTS));
            rules.set(RULE, original);
        }
        check(level.getEntitiesOfClass(Entity.class, new AABB(center).inflate(7)).isEmpty(), "entity cleanup");
        originals.forEach((p, state) -> check(level.getBlockState(p) == state, "block cleanup " + p));
        Bukkit.getLogger().info("[PHASE2] PASS lagFreeSpawning retries, lifecycle, collisions, distance, vetoes and cap");
    }

    private void guards() {
        check(!LagFreeSpawningHelper.tooFar(MobCategory.MONSTER, EntityTypes.ZOMBIE, 128 * 128)
            && LagFreeSpawningHelper.tooFar(MobCategory.MONSTER, EntityTypes.ZOMBIE, Math.nextUp(16384.0))
            && !LagFreeSpawningHelper.tooFar(ANIMALS, EntityTypes.COW, 160 * 160), "outer distance and animal exemption");
        var cow = EntityTypes.COW.create(level, EntitySpawnReason.NATURAL);
        check(cow != null && LagFreeSpawningHelper.canRetry(level, EntityTypes.COW, cow), "private candidate");
        check(!LagFreeSpawningHelper.canRetry(level, EntityTypes.PIG, cow), "type isolation");
        var nether = level.getServer().getLevel(Level.NETHER);
        if (nether != null) check(!LagFreeSpawningHelper.canRetry(nether, EntityTypes.COW, cow), "world isolation");
        cow.getBukkitEntity();
        check(!LagFreeSpawningHelper.canRetry(level, EntityTypes.COW, cow), "exposed candidate");
    }

    private void collisions() {
        var box = EntityTypes.COW.getSpawnAABB(center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
        compare(box, true, "air");
        put(center, Blocks.STONE);
        compare(box, false, "solid");
        put(center, Blocks.STONE_SLAB);
        compare(box, false, "partial");
        put(center, Blocks.AIR);
        put(center.below(), Blocks.OAK_FENCE);
        compare(box, false, "fence below");
        put(center.below(), Blocks.AIR);
        put(center.east(), Blocks.STONE);
        compare(box, true, "adjacent stone");
        compare(box.inflate(0.3, 0, 0.3), false, "wide box");
        put(center.east(), Blocks.AIR);
        var boat = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
        check(boat != null, "boat factory");
        try {
            boat.snapTo(center, 0, 0);
            check(level.addFreshEntity(boat), "boat add");
            compare(box, false, "hard entity in clear column");
        } finally {
            if (!boat.isRemoved()) boat.discard();
        }
        compare(box, true, "boat removed");
    }

    private void compare(AABB box, boolean expected, String name) {
        check(level.noCollision(box) == expected && LagFreeSpawningHelper.hasNoCollision(level, box) == expected, name);
    }

    private void put(BlockPos p, Block block) {
        originals.putIfAbsent(p.immutable(), level.getBlockState(p));
        level.setBlock(p, block.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    @EventHandler public void onPre(PreCreatureSpawnEvent event) {
        if (mode == null || event.getReason() != CreatureSpawnEvent.SpawnReason.NATURAL || !here(event.getSpawnLocation())) return;
        pre++;
        if (mode == Mode.ABORT) {
            event.setCancelled(true);
            event.setShouldAbortSpawn(true);
        }
    }

    @EventHandler public void onSpawn(CreatureSpawnEvent event) {
        if (mode == null || event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.NATURAL || !here(event.getLocation())) return;
        events.add(event.getEntity().getEntityId());
        if (mode == Mode.VETO_FIRST && events.size() == 1) event.setCancelled(true);
    }

    private boolean here(Location loc) {
        return loc.getWorld() == level.getWorld() && loc.getBlockY() == center.getY()
            && Math.abs(loc.getBlockX() - center.getX()) <= 5 && Math.abs(loc.getBlockZ() - center.getZ()) <= 5;
    }

    private void pass(Mode test) {
        clearAdded();
        events.clear();
        pre = attempts = tracked = firstMarker = marker = 0;
        // After a fully blocked pass, demand the SAME type so cross-pass leakage is observable.
        if (test != Mode.VETO_FIRST) selected = null;
        mode = test;
        try {
            var category = test == Mode.ABORT ? MobCategory.MONSTER : ANIMALS;
            NaturalSpawner.spawnCategoryForPosition(category, level, level.getChunk(center), center, (type, world, pos, chunk) -> {
                if (Math.abs(pos.getX() - center.getX()) > 5 || Math.abs(pos.getZ() - center.getZ()) > 5) return false;
                if (type != EntityTypes.COW && type != EntityTypes.PIG && type != EntityTypes.SHEEP && type != EntityTypes.CHICKEN) return false;
                if (selected != null && type != selected) return false;
                selected = type;
                attempts++;
                // The extra predicate runs AFTER collision but BEFORE construction. A cow can obstruct
                // checkSpawnObstruction without preventing the next attempt's hard-collision check.
                boolean block = test == Mode.BLOCK || (test == Mode.RETRY && attempts == 1);
                blocker.snapTo(block ? pos : center.below(4), 0, 0);
                // A fresh mob gets an ID above this marker. A retry was created BEFORE this marker.
                // Never reset the server counter or depend on the exact number of intervening allocations.
                marker = level.getNextEntityId();
                if (attempts == 1) firstMarker = marker;
                return true;
            }, (mob, chunk) -> added.add(mob), 1, entity -> tracked++);
        } finally {
            mode = null;
        }
        check(added.size() <= 1 && tracked == added.size(), "Paper maxSpawns and success-only tracking");
    }

    private void retry(boolean enabled) {
        // Random walks can leave the pad or select horses; require an actual same-type pair, not a skipped test.
        for (int i = 0; i < 32; i++) {
            pass(Mode.RETRY);
            if (attempts < 2) {
                check(events.isEmpty() && added.isEmpty(), "blocked candidate escaped");
                continue;
            }
            check(attempts == 2 && events.size() == 1 && added.size() == 1, "blocked then clear");
            var mob = added.getFirst();
            check(mob.getId() == events.getFirst() && mob.getId() > firstMarker && (mob.getId() < marker) == enabled, "retry identity with rule " + enabled);
            check(!LagFreeSpawningHelper.canRetry(level, selected, mob), "published mob retained");
            return;
        }
        throw new AssertionError("no same-type pair on flat plains pad");
    }

    private void veto() {
        for (int i = 0; i < 64; i++) {
            pass(Mode.BLOCK);
            check(events.isEmpty() && added.isEmpty(), "blocked pass");
            if (attempts == 0) continue;
            pass(Mode.VETO_FIRST);
            if (!events.isEmpty()) check(events.getFirst() > firstMarker, "candidate leaked between passes");
            if (events.size() < 2) {
                check(added.isEmpty(), "veto counted");
                continue;
            }
            check(events.size() == 2 && attempts == 2 && added.size() == 1 && events.getFirst() < marker
                && events.getLast() > marker && events.getLast() == added.getFirst().getId(), "fresh mob after veto");
            return;
        }
        throw new AssertionError("no same-type blocked pass followed by veto pair");
    }

    private void clearAdded() {
        for (var mob : added) if (!mob.isRemoved()) mob.discard();
        added.clear();
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError("lagFreeSpawning: " + message);
    }
}
