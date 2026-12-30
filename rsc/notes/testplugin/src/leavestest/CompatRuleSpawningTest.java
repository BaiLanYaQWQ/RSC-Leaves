package leavestest;

import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.leavesmc.leaves.carpet.CarpetSpawnReporter;

/** Isolated flat-world probes. No sleep, no global clock substitution and no live clients. */
final class CompatRuleSpawningTest implements Listener {
    private final ServerLevel level;
    private final ServerPlayer player;
    private final BiConsumer<String, Object> rule;
    private boolean veto;
    private int attempts;
    private int alerts;
    private boolean watchingPacks;
    private final List<Entity> packs = new java.util.ArrayList<>();

    CompatRuleSpawningTest(ServerPlayer player, BiConsumer<String, Object> rule) {
        this.player = player;
        this.level = player.level();
        this.rule = rule;
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("spawn: " + detail);
    }

    void run() {
        var origin = player.position();
        var difficulty = level.getDifficulty();
        try {
            navigation();
            lazyChunks();
            level.getServer().setDifficulty(level, Difficulty.HARD, null, true);
            peace();
            packs();
            phantoms();
        } finally {
            player.snapTo(origin);
            level.getServer().setDifficulty(level, difficulty, null, true);
        }
    }

    private void peace() {
        var state = NaturalSpawner.createState(289, level, (key, out) -> {}, null);
        for (String selection : List.of("false", "minecraft:the_nether", "minecraft:overworld", "true", "false")) {
            rule.accept("fakePeace", selection);
            var groups = NaturalSpawner.getFilteredSpawningCategories(state, true, true, true, level);
            boolean suppressed = selection.equals("true") || selection.equals("minecraft:overworld");
            check(groups.contains(MobCategory.MONSTER) != suppressed && level.getDifficulty() == Difficulty.HARD,
                "fake peace " + selection + " " + groups);
            check(!NaturalSpawner.getFilteredSpawningCategories(state, true, false, true, level).contains(MobCategory.MONSTER),
                "respect disabled enemy spawning");
        }
        Bukkit.getLogger().info("[ACTIONS] PASS dimension-specific and global fakePeace filters with live monster spawn rounds");
    }

    private void lazyChunks() {
        check(level.getDifficulty() == Difficulty.PEACEFUL, "peaceful despawn fixture");
        var far = new BlockPos(264, 128, 8);
        level.getChunkAt(far);
        for (boolean enabled : List.of(false, true, false)) {
            rule.accept("keepMobInLazyChunks", enabled);
            var zombie = new Zombie(level);
            zombie.snapTo(far, 0, 0);
            try {
                check(level.addFreshEntity(zombie) && zombie.valid && !zombie.isTicking(), "non-ticking zombie");
                zombie.checkDespawn();
                check(zombie.isRemoved() != enabled, "lazy chunk despawn " + enabled);
            } finally {
                zombie.discard();
            }
        }
        Bukkit.getLogger().info("[ACTIONS] PASS valid zombie in loaded non-entity-ticking chunk survives only under lazy-chunk retention");
    }

    private void navigation() {
        var zombie = new Zombie(level);
        zombie.snapTo(player.position());
        zombie.setSpeed(1.0F);
        var target = zombie.blockPosition().east(5);
        var navigation = new GroundPathNavigation(zombie, level) {
            void begin() {
                this.path = new Path(List.of(new Node(target.getX(), target.getY(), target.getZ())), target, true);
                this.doStuckDetection(zombie.position());
            }

            void checkAfter(long elapsed) {
                // Set only this navigator's preceding observation. Paper reads the system nano clock directly.
                this.lastTimeoutCheck -= elapsed;
                this.doStuckDetection(zombie.position());
            }
        };
        String name = "entityPathNavigationStuckDetectionUseRealTimeReintroduced";
        for (boolean realtime : List.of(false, true, false)) {
            rule.accept(name, realtime);
            navigation.begin();
            navigation.checkAfter(320);
            check(navigation.isDone() != realtime, "320 elapsed units, realtime=" + realtime);
            if (realtime) {
                navigation.checkAfter(16000);
                check(navigation.isDone(), "timed out after 16 seconds on the same node");
            }
        }
        rule.accept(name, false);
        navigation.begin();
        rule.accept(name, true);
        navigation.checkAfter(32000);
        check(!navigation.isDone(), "tick-to-millisecond change preserved old timeout");
        rule.accept(name, false);
        navigation.checkAfter(32000);
        check(!navigation.isDone(), "millisecond-to-tick change preserved old timeout");
        Bukkit.getLogger().info("[ACTIONS] PASS stationary path timeout, game ticks vs milliseconds and live clock changes");
    }

    private void packs() {
        var category = MobCategory.CREATURE;
        var chunk = level.getChunkAt(new BlockPos(88, 128, 8));
        player.snapTo(40.5, level.getMinY() + 4, 8.5, 0, 0);
        var original = CarpetSpawnReporter.mockSpawns;
        var options = level.paperConfig().entities.spawning;
        boolean perPlayer = options.perPlayerMobSpawns;
        try {
            CarpetSpawnReporter.mockSpawns = false;
            options.perPlayerMobSpawns = false;
            for (boolean enabled : List.of(false, true, false)) {
                rule.accept("overspawningReintroduced", enabled);
                var local = new LocalMobCapCalculator(level.getChunkSource().chunkMap) {
                    int charged;
                    @Override public boolean canSpawn(MobCategory kind, ChunkPos where) { return true; }
                    @Override public void addMob(ChunkPos where, MobCategory kind) { charged++; }
                };
                var state = NaturalSpawner.createState(289, level, (key, out) -> {}, local);
                watchingPacks = true;
                try {
                    // Each natural round chooses a random column, height and pack. The flat world has one grass surface.
                    for (int i = 0; i < 1800 && packs.isEmpty(); i++) {
                        NaturalSpawner.spawnForChunk(level, chunk, state, List.of(category));
                    }
                    int count = state.getMobCategoryCounts().getInt(category);
                    check(!packs.isEmpty() && packs.stream().allMatch(mob -> level.getEntity(mob.getId()) == mob)
                            && (enabled ? count == 0 && local.charged == 0 : count == packs.size() && local.charged == count),
                        "overspawning=" + enabled + ", local=" + local.charged + ", counted=" + count + ", spawned=" + packs.size());
                } finally {
                    watchingPacks = false;
                    packs.forEach(Entity::discard);
                    packs.clear();
                }
            }
        } finally {
            options.perPlayerMobSpawns = perPlayer;
            CarpetSpawnReporter.mockSpawns = original;
        }
        Bukkit.getLogger().info("[ACTIONS] PASS natural spawn packs and local/global mobcap charges across an overspawning toggle");
    }

    @EventHandler public void spawn(CreatureSpawnEvent event) {
        if (watchingPacks && event.getSpawnReason() == CreatureSpawnEvent.SpawnReason.NATURAL) {
            var mob = ((org.bukkit.craftbukkit.entity.CraftLivingEntity) event.getEntity()).getHandle();
            if (mob.getType().getCategory() == MobCategory.CREATURE) packs.add(mob);
        }
        if (!(event.getEntity() instanceof org.bukkit.entity.Phantom phantom)
                || !player.getUUID().equals(((org.bukkit.craftbukkit.entity.CraftPhantom) phantom).getHandle().spawningEntity)) return;
        attempts++;
        if (veto) event.setCancelled(true);
    }

    private void phantoms() {
        var source = level.getChunkSource();
        var behavior = level.paperConfig().entities.behavior;
        int insomnia = behavior.playerInsomniaStartTicks;
        var players = level.getServer().getPlayerList().getPlayers();
        var observer = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "SpawnObserver"), ClientInformation.createDefault()) {
            @Override public void sendSystemMessage(Component message, boolean overlay) {
                if (message.getString().contains("<phantomSpawnAlert>") && message.getString().contains(player.getScoreboardName())) alerts++;
            }
        };
        player.snapTo(56.5, 168, 56.5, 0, 0);
        check(level.canSeeSky(player.blockPosition()) && level.players().size() == 1 && players.isEmpty(), "isolated insomnia fixture");
        // Install a capped and a free natural-spawn snapshot for the same server tick.
        try {
            var light = Level.class.getDeclaredField("skyDarken");
            var spawnState = ServerChunkCache.class.getDeclaredField("lastSpawnState");
            light.setAccessible(true);
            spawnState.setAccessible(true);
            int oldLight = level.getSkyDarken();
            var previous = source.getLastSpawnState();
            var full = NaturalSpawner.createState(0, level, (key, out) -> {}, null);
            var available = NaturalSpawner.createState(289, level, (key, out) -> {}, null);
            try {
                light.setInt(level, 11);
                behavior.playerInsomniaStartTicks = 0;
                players.add(observer);
                spawnState.set(source, full);
                rule.accept("limitPhantomSpawn", false);
                rule.accept("phantomSpawnAlert", false);
                attempt(true, false, false);
                rule.accept("limitPhantomSpawn", true);
                rule.accept("phantomSpawnAlert", true);
                attempt(false, true, false);
                spawnState.set(source, available);
                attempt(false, true, true);
                attempt(true, true, false);
                rule.accept("limitPhantomSpawn", false);
                rule.accept("phantomSpawnAlert", false);
                attempt(true, false, false);
            } finally {
                players.remove(observer);
                light.setInt(level, oldLight);
                spawnState.set(source, previous);
                behavior.playerInsomniaStartTicks = insomnia;
            }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("phantom spawn state fixture", failure);
        } finally {
            PhaseTwoPlayer.remove(observer);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS vanilla phantom spawner, capped and available populations, alerts and plugin veto");
    }

    private void attempt(boolean expectedSpawn, boolean alert, boolean cancel) {
        attempts = alerts = 0;
        veto = cancel;
        var area = player.getBoundingBox().inflate(12, 40, 12);
        var candidates = new java.util.ArrayList<Phantom>();
        try {
            for (int i = 0; i < 64 && attempts == 0; i++) {
                new PhantomSpawner().tick(level, true);
                candidates.addAll(level.getEntitiesOfClass(Phantom.class, area, mob -> player.getUUID().equals(mob.spawningEntity)));
                if (!candidates.isEmpty()) break;
            }
            check((attempts > 0) == (expectedSpawn || cancel) && (candidates.size() > 0) == expectedSpawn
                && alerts == (alert ? candidates.size() : 0), "phantom expected=" + expectedSpawn + ", cancel=" + cancel
                + ", attempts=" + attempts + ", spawned=" + candidates.size() + ", alerts=" + alerts + ", dark=" + level.getSkyDarken());
        } finally {
            candidates.forEach(Entity::discard);
            veto = false;
        }
    }
}
