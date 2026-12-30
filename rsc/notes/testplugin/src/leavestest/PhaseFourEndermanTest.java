package leavestest;

import com.destroystokyo.paper.event.entity.EndermanAttackPlayerEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityTeleportEvent;

/** Synchronous flat-server fixture. Only the temporary player joins the level. */
final class PhaseFourEndermanTest implements Listener {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;
    private final TestEnderman mob;
    private int attacks, changes, teleports;
    private boolean veto, initiallyCancelled;

    PhaseFourEndermanTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        pos = new BlockPos((spawn.getBlockX() & ~15) + 8, level.getMaxY() - 52, (spawn.getBlockZ() & ~15) + 8);
        mob = new TestEnderman(level, pos);
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase4.test")) return;
        var original = level.getBlockState(pos);
        check(original.isAir(), "occupied enderman fixture");
        var game = level.getGameRules();
        boolean griefing = game.get(GameRules.MOB_GRIEFING);
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            stare();
            pickup();
            teleport();
        } finally {
            HandlerList.unregisterAll(this);
            game.set(GameRules.MOB_GRIEFING, griefing, null);
            level.setBlock(pos, original, FLAGS);
        }
        Bukkit.getLogger().info("[PHASE4] PASS enderman stare event order, block pickup, random and directed teleport");
    }

    @EventHandler public void attack(EndermanAttackPlayerEvent event) {
        if (event.getEntity() != mob.getBukkitEntity()) return;
        attacks++;
        initiallyCancelled = event.isCancelled();
        event.setCancelled(veto);
    }

    @EventHandler public void change(EntityChangeBlockEvent event) {
        if (event.getEntity() != mob.getBukkitEntity()) return;
        changes++;
        event.setCancelled(veto);
    }

    @EventHandler public void teleport(EntityTeleportEvent event) {
        if (event.getEntity() != mob.getBukkitEntity()) return;
        teleports++;
        event.setCancelled(veto);
    }

    private void stare() throws Exception {
        var stare = Enderman.class.getDeclaredMethod("isBeingStaredBy", Player.class);
        stare.setAccessible(true);
        var player = PhaseTwoPlayer.create(level, "PhaseEnder", pos);
        try {
            player.snapTo(mob.getX(), mob.getEyeY() - player.getEyeHeight(), mob.getZ() + 4, 180, 0);
            rules.set("staringEndermanNotAngry", false);
            rules.set("meekEnderman", false);
            check((boolean) stare.invoke(mob, player) && attacks == 1 && !initiallyCancelled, "direct gaze");
            veto = true;
            check(!(boolean) stare.invoke(mob, player) && attacks == 2, "Paper gaze veto");
            veto = false;
            rules.set("meekEnderman", true);
            check(!(boolean) stare.invoke(mob, player) && attacks == 3 && !initiallyCancelled, "AMS after event");
            rules.set("staringEndermanNotAngry", true);
            check(!(boolean) stare.invoke(mob, player) && attacks == 3, "ORG precedes AMS");
            rules.set("meekEnderman", false);
            check(!(boolean) stare.invoke(mob, player) && attacks == 3, "ORG bypasses event");
            rules.set("staringEndermanNotAngry", false);
            // LivingEntity.getViewVector() uses head yaw, independent of body rotation.
            player.setYHeadRot(0);
            check((boolean) stare.invoke(mob, player) && attacks == 4 && initiallyCancelled, "Paper gaze override");
            rules.set("meekEnderman", true);
            check(!(boolean) stare.invoke(mob, player) && attacks == 5 && initiallyCancelled, "AMS after override");
        } finally {
            PhaseTwoPlayer.remove(player);
        }
    }

    private void pickup() throws Exception {
        var goal = mob.pickupGoal();
        var game = level.getGameRules();
        game.set(GameRules.MOB_GRIEFING, true, null);
        rules.set("endermanPickUpDisabled", true);
        rules.set("sensibleEnderman", false);
        check(!canStart(goal), "disabled pickup");
        rules.set("sensibleEnderman", true);
        check(!canStart(goal), "disabled pickup takes priority");
        rules.set("endermanPickUpDisabled", false);
        game.set(GameRules.MOB_GRIEFING, false, null);
        check(!canStart(goal), "mob griefing off");
        game.set(GameRules.MOB_GRIEFING, true, null);
        take(goal, Blocks.DIRT, false, false);
        take(goal, Blocks.CARVED_PUMPKIN, false, false);
        take(goal, Blocks.MELON, true, false);
        take(goal, Blocks.MELON, false, true);
        take(goal, Blocks.PUMPKIN, false, true);
        rules.set("sensibleEnderman", false);
        take(goal, Blocks.DIRT, false, true);
        take(goal, Blocks.STONE, false, false);
    }

    private boolean canStart(Goal goal) {
        mob.rolls.setSeed(0L);
        for (int i = 0; i < 128; i++) {
            if (goal.canUse()) return true;
        }
        return false;
    }

    private void take(Goal goal, Block block, boolean cancel, boolean allowed) {
        veto = cancel;
        changes = 0;
        level.setBlock(pos, block.defaultBlockState(), FLAGS);
        check(canStart(goal), "pickup goal should start");
        // Fixed local draws select (+1, 0, +1) from the mob, without reseeding Paper's shared RNG.
        mob.rolls.setSeed(0L);
        goal.tick();
        check(changes == (allowed || cancel ? 1 : 0), "pickup event " + block + " veto=" + cancel);
        check(allowed ? level.isEmptyBlock(pos) && mob.getCarriedBlock() == block.defaultBlockState()
            : level.getBlockState(pos).is(block) && mob.getCarriedBlock() == null, "pickup result " + block);
        check(!allowed || !canStart(goal), "already carrying " + block);
        mob.setCarriedBlock(null);
    }

    private void teleport() throws Exception {
        level.setBlock(pos, Blocks.STONE.defaultBlockState(), FLAGS);
        rules.set("endermanTeleportRandomlyDisabled", false);
        veto = true;
        check(!mob.teleport() && teleports == 1, "random teleport event veto");
        veto = false;
        rules.set("endermanTeleportRandomlyDisabled", true);
        check(!mob.teleport() && teleports == 1, "random teleport suppressed");
        check(mob.teleport(0, 0, 0) && teleports == 2 && mob.blockPosition().equals(pos.above()), "directed teleport");
        rules.set("endermanTeleportRandomlyDisabled", false);
        mob.setPos(Vec3.atBottomCenterOf(pos.offset(-1, 0, -1)));
        check(mob.teleport() && teleports == 3 && mob.blockPosition().equals(pos.above()), "random teleport restored");
    }

    private static final class TestEnderman extends Enderman {
        private final RandomSource rolls = RandomSource.create(0L);
        private final BlockPos destination;

        TestEnderman(ServerLevel level, BlockPos pos) {
            super(EntityTypes.ENDERMAN, level);
            destination = pos.above();
            setPos(Vec3.atBottomCenterOf(pos.offset(-1, 0, -1)));
        }

        @Override public RandomSource getRandom() {
            return rolls == null ? super.getRandom() : rolls;
        }

        Goal pickupGoal() {
            return goalSelector.getAvailableGoals().stream().map(wrapper -> wrapper.getGoal())
                .filter(goal -> goal.getClass().getSimpleName().equals("EndermanTakeBlockGoal"))
                .findFirst().orElseThrow();
        }

        // Keep random attempts inside a loaded chunk and exercise the actual teleport event and collision checks.
        @Override public boolean teleport(double x, double y, double z) {
            return super.teleport(destination.getX() + 0.5, destination.getY(), destination.getZ() + 0.5);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
