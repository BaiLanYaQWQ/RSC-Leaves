package leavestest;

import io.papermc.paper.event.block.DragonEggFormEvent;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.dimension.end.EnderDragonFight;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.feature.EndSpikeFeature;
import net.minecraft.world.phys.AABB;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.leavesmc.leaves.LeavesConfig;

/** Run isolated dragon callbacks in the disposable End without touching its active dragon fight. */
final class CompatRuleDragonTest implements Listener {
    private static final BlockPos PODIUM = new BlockPos(-120, 114, -120);
    private final ServerLevel end;
    private final BiConsumer<String, Object> rule;
    private boolean veto;
    private int attempts;
    private EnderDragon dragon;
    private BlockPos egg;

    CompatRuleDragonTest(ServerPlayer player, BiConsumer<String, Object> rule) {
        end = player.level().getServer().getLevel(Level.END);
        this.rule = rule;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    @EventHandler public void grief(EntityExplodeEvent event) {
        if (dragon == null || event.getEntity() != dragon.getBukkitEntity()) return;
        attempts++;
        if (veto) event.setCancelled(true);
    }

    void walls() {
        var pos = PODIUM.above(24);
        var bounds = new AABB(pos).deflate(0.1);
        var game = end.getGameRules();
        var griefing = game.get(GameRules.MOB_GRIEFING);
        dragon = new EnderDragon(EntityTypes.ENDER_DRAGON, end);
        dragon.setPos(pos.getX(), pos.getY(), pos.getZ());
        try {
            var hit = EnderDragon.class.getDeclaredMethod("checkWalls", ServerLevel.class, AABB.class);
            hit.setAccessible(true);
            game.set(GameRules.MOB_GRIEFING, true, null);
            end.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            rule.accept("enderDragonNoDestroyBlock", true);
            hit.invoke(dragon, end, bounds);
            check(end.getBlockState(pos).is(Blocks.STONE) && attempts == 0, "protected dragon collision");
            rule.accept("enderDragonNoDestroyBlock", false);
            veto = true;
            hit.invoke(dragon, end, bounds);
            check(end.getBlockState(pos).is(Blocks.STONE) && attempts == 1, "cancelled dragon collision");
            veto = false;
            hit.invoke(dragon, end, bounds);
            check(end.getBlockState(pos).isAir() && attempts == 2, "dragon collision restored");
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        } finally {
            dragon = null;
            veto = false;
            game.set(GameRules.MOB_GRIEFING, griefing, null);
            end.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
        Bukkit.getLogger().info("[ACTIONS] PASS dragon terrain damage and explosion veto");
    }

    void spikes() {
        var pos = PODIUM.east(32);
        var spike = new EndSpikeFeature.EndSpike(pos.getX(), pos.getZ(), 1, pos.getY(), true);
        var bounds = new AABB(pos).inflate(5);
        var random = RandomSource.create(324);
        end.getChunkAt(pos);
        for (String test : List.of("true", "keepEndCrystal", "false", "initial")) {
            boolean ritual = !test.equals("initial");
            String mode = ritual ? test : "true";
            rule.accept("preventEndSpikeRespawn", mode);
            var spikeFeature = new EndSpikeFeature(List.of(spike), ritual, Optional.empty());
            var marker = pos.below();
            end.setBlock(marker, Blocks.DIAMOND_BLOCK.defaultBlockState(), 2 | 16);
            end.setBlock(pos, Blocks.AIR.defaultBlockState(), 2 | 16);
            try {
                check(spikeFeature.place(end, end.getChunkSource().getGenerator(), random, pos), "spike feature");
                var crystals = end.getEntitiesOfClass(EndCrystal.class, bounds);
                boolean restored = !ritual || mode.equals("false");
                check(crystals.size() == (ritual && mode.equals("true") ? 0 : 1)
                    && end.getBlockState(marker).is(restored ? Blocks.OBSIDIAN : Blocks.DIAMOND_BLOCK)
                    && end.getBlockState(pos).is(restored ? Blocks.BEDROCK : Blocks.AIR),
                    "spike mode " + mode + " ritual=" + ritual + " crystals=" + crystals.size() + " base=" + end.getBlockState(pos));
            } finally {
                end.getEntitiesOfClass(EndCrystal.class, bounds).forEach(Entity::discard);
            }
        }
        Bukkit.getLogger().info("[ACTIONS] PASS spike reconstruction, crystal-only and initial terrain generation");
    }

    @EventHandler public void egg(DragonEggFormEvent event) {
        var block = event.getBlock();
        if (block.getWorld() != end.getWorld() || block.getX() != PODIUM.getX() || block.getZ() != PODIUM.getZ()) return;
        egg = new BlockPos(block.getX(), block.getY(), block.getZ());
        if (veto) event.setCancelled(true);
    }

    private void defeat(boolean previous, boolean enabled, boolean cancel, boolean expected) {
        rule.accept("regeneratingDragonEgg", enabled);
        var boss = new EnderDragon(EntityTypes.ENDER_DRAGON, end);
        boss.setPos(PODIUM.getX(), PODIUM.getY() + 20, PODIUM.getZ());
        var battle = new EnderDragonFight(false, false, previous, Optional.empty(), 0,
            Optional.of(boss.getUUID()), Optional.of(PODIUM), List.of(), List.of());
        battle.init(end, 99, PODIUM);
        battle.removeAllGateways();
        veto = cancel;
        egg = null;
        battle.setDragonKilled(boss);
        check(egg != null && end.getBlockState(egg).is(Blocks.DRAGON_EGG) == expected,
            "dragon egg previous=" + previous + " rule=" + enabled + " veto=" + cancel + " expected=" + expected);
        if (expected) end.setBlockAndUpdate(egg, Blocks.AIR.defaultBlockState());
    }

    void fights() {
        var behavior = end.paperConfig().entities.behavior;
        boolean always = behavior.enderDragonsDeathAlwaysPlacesDragonEgg;
        boolean nativeSearch = LeavesConfig.performance.optimizedDragonRespawn;
        try {
            behavior.enderDragonsDeathAlwaysPlacesDragonEgg = false;
            defeat(false, false, false, true);
            defeat(true, false, false, false);
            defeat(true, true, true, false);
            defeat(true, true, false, true);
            behavior.enderDragonsDeathAlwaysPlacesDragonEgg = true;
            defeat(true, false, false, true);
            for (String search : List.of("vanilla", "carpet", "leaves")) {
                LeavesConfig.performance.optimizedDragonRespawn = search.equals("leaves");
                rule.accept("optimizedDragonRespawn", search.equals("carpet"));
                var scanner = EnderDragonFight.createDefault();
                scanner.init(end, 99, BlockPos.ZERO);
                check(scanner.findExitPortal() != null && PODIUM.equals(scanner.exitPortalLocation),
                    "portal scan " + search + " found=" + scanner.exitPortalLocation);
                check(scanner.findExitPortal() != null && PODIUM.equals(scanner.exitPortalLocation), "repeat portal scan " + search);
            }
        } finally {
            veto = false;
            behavior.enderDragonsDeathAlwaysPlacesDragonEgg = always;
            LeavesConfig.performance.optimizedDragonRespawn = nativeSearch;
        }
        Bukkit.getLogger().info("[ACTIONS] PASS first and subsequent eggs, plugin cancellation, Paper override and repeated exit portal search");
    }
}
