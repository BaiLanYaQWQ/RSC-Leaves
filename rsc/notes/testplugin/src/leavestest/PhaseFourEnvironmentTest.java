package leavestest;

import io.papermc.paper.event.entity.EntityDamageItemEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.RemoveBlockGoal;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TurtleEggBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityInteractEvent;

/** Synchronous, isolated flat server only. PhaseOneTest restores the Carpet bindings. */
final class PhaseFourEnvironmentTest implements Listener {
    private static final String EGGS = "turtleEggTrampledDisabled";
    private static final String SUN = "undeadDontBurnInSunlight";
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;
    private enum Veto { NONE, INTERACT, CHANGE, FADE, COMBUST, HELMET }
    private Veto veto = Veto.NONE;
    private int interactions, changes, fades, ignitions, helmetHits;
    private Zombie undead;

    PhaseFourEnvironmentTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        pos = new BlockPos((spawn.getBlockX() & ~15) + 8, level.getMaxY() - 42, (spawn.getBlockZ() & ~15) + 8);
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase4.test")) return;
        var below = level.getBlockState(pos.below());
        var original = level.getBlockState(pos);
        var above = level.getBlockState(pos.above());
        check(below.isAir() && original.isAir() && above.isAir() && level.isEmptyBlock(pos.above(2)), "fixture occupied");
        var gameRules = level.getGameRules();
        boolean griefing = gameRules.get(GameRules.MOB_GRIEFING);
        try {
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            gameRules.set(GameRules.MOB_GRIEFING, true, null);
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), FLAGS);
            snow();
            farmland();
            eggs();
            sunlight();
            rose();
        } finally {
            HandlerList.unregisterAll(this);
            gameRules.set(GameRules.MOB_GRIEFING, griefing, null);
            level.setBlock(pos.above(), above, FLAGS);
            level.setBlock(pos, original, FLAGS);
            level.setBlock(pos.below(), below, FLAGS);
        }
        Bukkit.getLogger().info("[PHASE4] PASS farmland, turtle egg trampling/AI, snow melt, sunlight, wither rose and event vetoes");
    }

    private boolean here(org.bukkit.block.Block block) {
        return block.getWorld() == level.getWorld() && block.getX() == pos.getX() && block.getY() == pos.getY() && block.getZ() == pos.getZ();
    }

    @EventHandler public void interact(EntityInteractEvent event) {
        if (!here(event.getBlock())) return;
        interactions++;
        if (veto == Veto.INTERACT) event.setCancelled(true);
    }

    @EventHandler public void change(EntityChangeBlockEvent event) {
        if (!here(event.getBlock())) return;
        changes++;
        if (veto == Veto.CHANGE) event.setCancelled(true);
    }

    @EventHandler public void fade(BlockFadeEvent event) {
        if (!here(event.getBlock())) return;
        fades++;
        if (veto == Veto.FADE) event.setCancelled(true);
    }

    @EventHandler public void combust(EntityCombustEvent event) {
        if (undead == null || event.getEntity() != undead.getBukkitEntity()) return;
        ignitions++;
        if (veto == Veto.COMBUST) event.setCancelled(true);
    }

    @EventHandler public void helmet(EntityDamageItemEvent event) {
        if (undead == null || event.getEntity() != undead.getBukkitEntity()) return;
        helmetHits++;
        if (veto == Veto.HELMET) event.setCancelled(true);
    }

    private Cow cow() {
        var cow = new Cow(EntityTypes.COW, level);
        cow.setPos(Vec3.atBottomCenterOf(pos.above()));
        return cow; // No fixture mobs are added to the world.
    }

    private void farmland() throws Exception {
        rules.set("farmlandTrampledDisabled", false);
        land(Veto.NONE, Blocks.DIRT);
        land(Veto.INTERACT, Blocks.FARMLAND);
        land(Veto.CHANGE, Blocks.FARMLAND);
        rules.set("farmlandTrampledDisabled", true);
        land(Veto.NONE, Blocks.FARMLAND);
        // Scheduled reversion under a solid block is not trampling.
        level.setBlock(pos.above(), Blocks.STONE.defaultBlockState(), FLAGS);
        fades = 0;
        level.getBlockState(pos).tick(level, pos, level.getRandom());
        check(fades == 1 && level.getBlockState(pos).is(Blocks.DIRT), "covered farmland should still revert");
        level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), FLAGS);
    }

    private void land(Veto cancel, Block expected) {
        veto = cancel;
        interactions = changes = 0;
        var cow = cow();
        var state = Blocks.FARMLAND.defaultBlockState();
        level.setBlock(pos, state, FLAGS);
        Blocks.FARMLAND.fallOn(level, state, pos, cow, 6.0); // Guaranteed roll and real fall damage.
        check(cow.getHealth() < cow.getMaxHealth(), "farmland fall damage " + cancel);
        check(interactions == 1 && changes == (cancel == Veto.INTERACT ? 0 : 1), "farmland events " + cancel);
        check(level.getBlockState(pos).is(expected), "farmland result " + cancel + " expected " + expected);
    }

    private void eggs() throws Exception {
        rules.set(EGGS, false);
        trample(false, Veto.NONE, 1);
        trample(true, Veto.NONE, 1);
        trample(true, Veto.INTERACT, 2);
        rules.set(EGGS, true);
        trample(false, Veto.NONE, 2);
        trample(true, Veto.NONE, 2);

        var zombie = new Zombie(level);
        zombie.setPos(Vec3.atBottomCenterOf(pos.above()));
        var goal = new RemoveBlockGoal(Blocks.TURTLE_EGG, zombie, 1.0, 3) {
            @Override protected void moveMobToBlock() {} // Already there; don't pathfind outside the fixture.
        };
        check(goal.canUse(), "zombie locates protected eggs");
        goal.start();
        interactions = 0;
        for (int i = 0; i < 62; i++) goal.tick();
        check(interactions == 1 && level.getBlockState(pos).is(Blocks.TURTLE_EGG), "protected AI stomp");
        rules.set(EGGS, false);
        veto = Veto.INTERACT;
        for (int i = 0; i < 30; i++) goal.tick();
        check(interactions == 2 && level.getBlockState(pos).is(Blocks.TURTLE_EGG), "AI retry veto");
        veto = Veto.NONE;
        goal.tick();
        check(interactions == 3 && level.isEmptyBlock(pos), "AI stomp after disabling protection");
        goal.stop();
    }

    private void trample(boolean fall, Veto cancel, int expected) {
        veto = cancel;
        interactions = 0;
        var cow = cow();
        var eggs = Blocks.TURTLE_EGG.defaultBlockState().setValue(TurtleEggBlock.EGGS, 2);
        level.setBlock(pos, eggs, FLAGS);
        // Stop on the first successful vanilla roll (1/100 or 1/3); don't reseed the world's RNG.
        for (int i = 0; i < 4096 && interactions == 0; i++) {
            if (fall) Blocks.TURTLE_EGG.fallOn(level, eggs, pos, cow, 2.0);
            else Blocks.TURTLE_EGG.stepOn(level, pos, eggs, cow);
        }
        check(interactions == 1 && level.getBlockState(pos) == eggs.setValue(TurtleEggBlock.EGGS, expected),
            "egg count " + expected + " fall=" + fall + " veto=" + cancel);
    }

    private void snow() throws Exception {
        var snow = Blocks.SNOW.defaultBlockState();
        level.setBlock(pos, snow, FLAGS);
        int light = level.getBrightness(LightLayer.BLOCK, pos);
        check(light == 0 && level.canSeeSky(pos), "need unlit, sky-exposed snow");
        fades = 0;
        for (int threshold : new int[]{12, 16, light + 1}) {
            rules.set("snowMeltMinLightLevel", threshold);
            snow.randomTick(level, pos, level.getRandom());
            check(fades == 0 && level.getBlockState(pos) == snow, "snow below threshold " + threshold);
        }
        rules.set("snowMeltMinLightLevel", light);
        veto = Veto.FADE;
        snow.randomTick(level, pos, level.getRandom());
        check(fades == 1 && level.getBlockState(pos) == snow, "snow fade veto");
        veto = Veto.NONE;
        snow.randomTick(level, pos, level.getRandom());
        check(fades == 2 && level.isEmptyBlock(pos), "snow melts at threshold");
    }

    private void sunlight() throws Exception {
        // Fix only the weather/brightness roll. Exercise the actual Mob AI, equipment and combustion paths.
        undead = new Zombie(level) {
            @Override public boolean isSunBurnTick() { return true; }
        };
        undead.setPos(Vec3.atBottomCenterOf(pos.above()));
        undead.setNoAi(true);
        undead.setNoGravity(true);
        rules.set(SUN, false);
        veto = Veto.COMBUST;
        undead.aiStep();
        check(ignitions == 1 && undead.getRemainingFireTicks() <= 0, "sun ignition veto");
        veto = Veto.NONE;
        undead.aiStep();
        check(ignitions == 2 && undead.getRemainingFireTicks() == 160, "vanilla sun ignition");
        undead.clearFire();
        rules.set(SUN, true);
        undead.aiStep();
        check(ignitions == 2 && undead.getRemainingFireTicks() <= 0, "sun immunity");
        var helmet = new ItemStack(Items.IRON_HELMET);
        undead.setItemSlot(EquipmentSlot.HEAD, helmet);
        veto = Veto.HELMET;
        for (int i = 0; i < 64 && helmetHits == 0; i++) undead.aiStep();
        check(helmetHits == 1 && helmet.getDamageValue() == 0, "helmet damage veto");
        veto = Veto.NONE;
        for (int i = 0; i < 64 && helmet.getDamageValue() == 0; i++) undead.aiStep();
        check(helmetHits == 2 && helmet.getDamageValue() == 1 && ignitions == 2, "sun still damages helmet");
        undead.igniteForSeconds(2.0f);
        check(ignitions == 3 && undead.getRemainingFireTicks() == 40, "non-sun ignition");
    }

    private void rose() throws Exception {
        var rose = Blocks.WITHER_ROSE.defaultBlockState();
        rules.set("toughWitherRose", false);
        check(!rose.canSurvive(level, pos), "stone should reject rose");
        level.setBlock(pos.below(), Blocks.DIRT.defaultBlockState(), FLAGS);
        check(rose.canSurvive(level, pos), "normal rose support");
        level.setBlock(pos, rose, FLAGS);
        rules.set("toughWitherRose", true);
        level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), FLAGS);
        check(rose.canSurvive(level, pos) && updateBelow(rose) == rose, "unsupported rose survives update");
        rules.set("toughWitherRose", false);
        check(!rose.canSurvive(level, pos) && updateBelow(rose).isAir(), "unsupported rose breaks on next update");
    }

    private BlockState updateBelow(BlockState rose) {
        return rose.updateShape(level, level, pos, Direction.DOWN, pos.below(), level.getBlockState(pos.below()), level.getRandom());
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
