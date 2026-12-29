package leavestest;

import io.papermc.paper.event.block.CompostItemEvent;
import io.papermc.paper.event.entity.EntityCompostItemEvent;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Compostable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.damage.DamageType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;

/** Synchronous on the isolated flat server. PhaseOneTest restores the rule bindings. */
final class PhaseFourBlockBehaviorTest implements Listener {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos pos;
    private ServerPlayer player;
    private enum Veto { NONE, FADE, COMPOST, CHANGE, TELEPORT, DAMAGE }
    private Veto veto = Veto.NONE;
    private int fades, teleports, changes, proposed, override;
    private BlockPos destination;
    private Entity falling;
    private EntityDamageEvent damage;

    PhaseFourBlockBehaviorTest(PhaseOneTest rules) {
        this.rules = rules;
        var spawn = level.getWorld().getSpawnLocation();
        pos = new BlockPos((spawn.getBlockX() & ~15) + 8, level.getMaxY() - 65, (spawn.getBlockZ() & ~15) + 8);
    }

    void run() throws Exception {
        if (!Boolean.getBoolean("carpet.phase1.test") || !Boolean.getBoolean("carpet.phase4.test")) return;
        check(level.isFlat() && Bukkit.getOnlinePlayers().isEmpty(), "need isolated flat server");
        for (var at : BlockPos.betweenClosed(pos.offset(-4, -1, -4), pos.offset(4, 1, 4))) {
            check(level.isEmptyBlock(at), "block fixture occupied " + at);
        }
        try {
            player = PhaseTwoPlayer.create(level, "BlockFixture", pos);
            player.setGameMode(GameType.SURVIVAL);
            Bukkit.getPluginManager().registerEvents(this, TestPlugin.getPlugin(TestPlugin.class));
            put(pos.below(), Blocks.STONE.defaultBlockState());
            put(pos.south(), Blocks.STONE.defaultBlockState());
            coral(Blocks.TUBE_CORAL_BLOCK, Blocks.DEAD_TUBE_CORAL_BLOCK);
            coral(Blocks.TUBE_CORAL, Blocks.DEAD_TUBE_CORAL);
            coral(Blocks.TUBE_CORAL_FAN, Blocks.DEAD_TUBE_CORAL_FAN);
            coral(Blocks.TUBE_CORAL_WALL_FAN, Blocks.DEAD_TUBE_CORAL_WALL_FAN);
            put(pos.south(), Blocks.AIR.defaultBlockState());
            campfires();
            compost();
            dripstone();
            egg();
        } finally {
            HandlerList.unregisterAll(this);
            PhaseTwoPlayer.remove(player);
            for (var at : BlockPos.betweenClosed(pos.offset(-4, -1, -4), pos.offset(4, 1, 4))) {
                if (!level.isEmptyBlock(at)) put(at.immutable(), Blocks.AIR.defaultBlockState());
            }
            level.getBlockTicks().clearArea(BoundingBox.fromCorners(pos.offset(-4, 0, -4), pos.offset(4, 1, 4)));
            level.getFluidTicks().clearArea(new BoundingBox(pos));
        }
        Bukkit.getLogger().info("[PHASE4] PASS coral survival, campfire placement, compost events, dripstone damage and dragon egg teleport");
    }

    private void put(BlockPos at, BlockState state) {
        level.setBlock(at, state, FLAGS);
    }

    private boolean here(org.bukkit.block.Block block) {
        return block.getWorld() == level.getWorld() && block.getX() == pos.getX()
            && block.getY() == pos.getY() && block.getZ() == pos.getZ();
    }

    @EventHandler public void fade(BlockFadeEvent event) {
        if (!here(event.getBlock())) return;
        fades++;
        if (veto == Veto.FADE) event.setCancelled(true);
    }

    @EventHandler public void move(BlockFromToEvent event) {
        if (!here(event.getBlock())) return;
        teleports++;
        var to = event.getToBlock();
        destination = new BlockPos(to.getX(), to.getY(), to.getZ());
        if (veto == Veto.TELEPORT) event.setCancelled(true);
    }

    @EventHandler public void layer(CompostItemEvent event) {
        if (!here(event.getBlock())) return;
        proposed = event.getLevelsToRaise();
        if (override >= 0) event.setLevelsToRaise(override);
        if (veto == Veto.COMPOST && event instanceof EntityCompostItemEvent entityEvent) entityEvent.setCancelled(true);
    }

    @EventHandler public void change(EntityChangeBlockEvent event) {
        if (!here(event.getBlock())) return;
        changes++;
        if (veto == Veto.CHANGE) event.setCancelled(true);
    }

    @EventHandler public void damage(EntityDamageEvent event) {
        if (falling == null || event.getEntity() != falling.getBukkitEntity()) return;
        damage = event;
        if (veto == Veto.DAMAGE) event.setCancelled(true);
    }

    private BlockPlaceContext context(Block block) {
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        return new BlockPlaceContext(player, InteractionHand.MAIN_HAND, new ItemStack(block), hit);
    }

    private void coral(Block live, Block dead) throws Exception {
        rules.set("undyingCoral", true);
        var dry = live == Blocks.TUBE_CORAL_BLOCK ? live.getStateForPlacement(context(live))
            : live.defaultBlockState().setValue(BaseCoralPlantTypeBlock.WATERLOGGED, false);
        put(pos, dry);
        check(!level.getBlockTicks().hasScheduledTick(pos, live), "death scheduled while protected " + live);
        put(pos, Blocks.AIR.defaultBlockState());
        rules.set("undyingCoral", false);
        if (live == Blocks.TUBE_CORAL_BLOCK) dry = live.getStateForPlacement(context(live));
        put(pos, dry);
        check(level.getBlockTicks().hasScheduledTick(pos, live), "missing vanilla dry tick " + live);
        rules.set("undyingCoral", true);
        fades = 0;
        dry.tick(level, pos, level.getRandom());
        check(fades == 0 && level.getBlockState(pos) == dry, "pending coral death " + live);
        rules.set("undyingCoral", false);
        veto = Veto.FADE;
        dry.tick(level, pos, level.getRandom());
        check(fades == 1 && level.getBlockState(pos) == dry, "fade veto " + live);
        veto = Veto.NONE;
        dry.tick(level, pos, level.getRandom());
        check(fades == 2 && level.getBlockState(pos).is(dead), "dry coral death " + live);
        put(pos, Blocks.AIR.defaultBlockState());
        level.getBlockTicks().clearArea(new BoundingBox(pos));
    }

    private void campfires() throws Exception {
        put(pos.below(), Blocks.HAY_BLOCK.defaultBlockState());
        for (boolean off : List.of(false, true)) {
            rules.set("extinguishedCampfire", off);
            for (boolean wet : List.of(false, true)) {
                put(pos, (wet ? Blocks.WATER : Blocks.AIR).defaultBlockState());
                for (var block : List.of(Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE)) {
                    var state = block.getStateForPlacement(context(block));
                    check(state.getValue(CampfireBlock.LIT) == (!off && !wet)
                        && state.getValue(CampfireBlock.WATERLOGGED) == wet && state.getValue(CampfireBlock.SIGNAL_FIRE)
                        && state.getValue(CampfireBlock.FACING) == player.getDirection(), "campfire placement " + state);
                }
            }
        }
        put(pos, Blocks.AIR.defaultBlockState());
    }

    private void compost() throws Exception {
        rules.set("easyCompost", false);
        insert(0, 0, -1, Veto.NONE, 0);
        insert(3, 3, -1, Veto.NONE, 3);
        rules.set("easyCompost", true);
        insert(0, 1, -1, Veto.NONE, 1);
        insert(3, 1, -1, Veto.NONE, 1);
        insert(0, 1, 2, Veto.NONE, 2);
        insert(0, 1, 0, Veto.NONE, 0);
        insert(0, 1, -1, Veto.COMPOST, 0);
        insert(0, 1, -1, Veto.CHANGE, 0);
        var state = Blocks.COMPOSTER.defaultBlockState();
        put(pos, state);
        var stone = new ItemStack(Items.STONE);
        proposed = -1;
        ComposterBlock.insertItem(player, state, level, stone, pos);
        check(stone.getCount() == 1 && proposed == -1 && level.getBlockState(pos) == state, "non-compostable item");
        var input = ((ComposterBlock) Blocks.COMPOSTER).getContainer(state, level, pos);
        var seeds = new ItemStack(Items.WHEAT_SEEDS);
        seeds.set(DataComponents.COMPOSTABLE, new Compostable(new ResolvableInt.Constant(0)));
        override = 2;
        input.setItem(0, seeds);
        input.setChanged();
        check(input.isEmpty() && proposed == 1 && level.getBlockState(pos).getValue(ComposterBlock.LEVEL) == 2,
            "hopper compost event override");
    }

    private void insert(int layers, int expected, int adjusted, Veto cancel, int result) {
        var state = Blocks.COMPOSTER.defaultBlockState();
        put(pos, state);
        var stack = new ItemStack(Items.WHEAT_SEEDS, 2);
        stack.set(DataComponents.COMPOSTABLE, new Compostable(new ResolvableInt.Constant(layers)));
        proposed = -1;
        changes = 0;
        override = adjusted;
        veto = cancel;
        var updated = ComposterBlock.insertItem(player, state, level, stack, pos);
        check(proposed == expected && updated == level.getBlockState(pos) && updated.getValue(ComposterBlock.LEVEL) == result
            && stack.getCount() == (cancel == Veto.NONE ? 1 : 2) && changes == (result > 0 || cancel == Veto.CHANGE ? 1 : 0),
            "compost layers=" + layers + " proposed=" + proposed + " adjusted=" + adjusted + " veto=" + cancel + " state=" + updated);
        veto = Veto.NONE;
    }

    private void dripstone() throws Exception {
        var tip = Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.UP)
            .setValue(PointedDripstoneBlock.THICKNESS, SpeleothemThickness.TIP);
        put(pos, tip);
        var cow = new Cow(EntityTypes.COW, level);
        cow.setPos(Vec3.atBottomCenterOf(pos.above()));
        veto = Veto.DAMAGE;
        rules.set("safePointedDripstone", false);
        double spike = fall(tip, player, DamageType.STALAGMITE);
        double normal = fall(tip.setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN), player, DamageType.FALL);
        check(spike > normal && normal > 0 && player.getHealth() == player.getMaxHealth(), "dripstone damage veto");
        rules.set("safePointedDripstone", true);
        check(fall(tip, cow, DamageType.STALAGMITE) == spike, "mob spike damage");
        veto = Veto.NONE;
        float before = player.getHealth();
        check(fall(tip, player, DamageType.FALL) == normal && before - player.getHealth() == normal, "ordinary player fall");
    }

    private double fall(BlockState state, Entity entity, DamageType expected) {
        falling = entity;
        damage = null;
        Blocks.POINTED_DRIPSTONE.fallOn(level, state, pos, entity, 6.0);
        falling = null;
        check(damage != null && damage.getEntity() == entity.getBukkitEntity()
            && damage.getDamageSource().getDamageType().equals(expected), "fall source " + expected + " got " + damage);
        return damage.getDamage();
    }

    private void egg() throws Exception {
        // Valid destinations within the random search are plentiful and easy to clean up.
        for (var at : BlockPos.betweenClosed(pos.offset(-4, -1, -4), pos.offset(4, -1, 4))) {
            put(at.immutable(), Blocks.STONE.defaultBlockState());
        }
        var egg = Blocks.DRAGON_EGG.defaultBlockState();
        put(pos, egg);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        rules.set("easyMineDragonEgg", true);
        egg.attack(level, pos, player);
        egg.useWithoutItem(level, player, hit);
        check(teleports == 0 && level.getBlockState(pos) == egg, "protected dragon egg moved");
        rules.set("easyMineDragonEgg", false);
        veto = Veto.TELEPORT;
        egg.attack(level, pos, player);
        check(teleports == 1 && level.getBlockState(pos) == egg, "egg teleport veto");
        veto = Veto.NONE;
        egg.useWithoutItem(level, player, hit);
        check(teleports == 2 && level.isEmptyBlock(pos) && level.getBlockState(destination) == egg, "egg teleport restored");
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
