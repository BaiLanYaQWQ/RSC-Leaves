package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;

/** Synchronous fixture in the isolated server's force-loaded spawn chunk. */
final class PhaseTwoPistonReloadTest {
    private enum End { TICK, FINAL_TICK, DESTROY, REPLACE, STRICT }
    private static final String RULE = "movableBlockEntities";
    private static final int STRICT = Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos base = new BlockPos(6, 185, 7);
    private final BlockPos power = base.west(), source = base.east(), target = base.east(2);
    private final AABB area = new AABB(source).inflate(3);
    private final BlockState hopperState = Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.SOUTH);
    private final Component name = Component.literal("Phase 2 hopper");
    private final ItemStack diamonds = new ItemStack(Items.DIAMOND, 37);
    private final ItemStack emeralds = new ItemStack(Items.EMERALD, 5);

    PhaseTwoPistonReloadTest(PhaseOneTest rules) {
        this.rules = rules;
        diamonds.set(DataComponents.CUSTOM_NAME, Component.literal("Piston cargo"));
    }

    void run() throws Exception {
        check(level.isLoaded(base), "spawn chunk not loaded");
        for (var p : BlockPos.betweenClosed(power.offset(-1, -1, -1), target.offset(1, 1, 1))) {
            check(level.getBlockState(p).is(Blocks.AIR) && level.getBlockEntity(p) == null, "occupied: " + p);
        }
        check(level.getEntitiesOfClass(Entity.class, area).isEmpty(), "entities in piston reload area");
        var binding = CarpetRuleRegistry.get(RULE);
        var original = binding.value();
        var updater = LeavesConfig.modify.oldMC.updater;
        boolean legacy = updater.oldBlockRemoveBehaviour;
        try {
            updater.oldBlockRemoveBehaviour = false;
            for (var end : End.values()) {
                exercise(end, false, false);
                exercise(end, true, true);
            }
            // Isolate persistence from turning the rule off, in both directions.
            exercise(End.TICK, true, false);
            exercise(End.TICK, false, true);
            // Legacy onRemove does not receive the modern skip-side-effects flag.
            updater.oldBlockRemoveBehaviour = true;
            exercise(End.DESTROY, false, false);
            exercise(End.REPLACE, true, true);
        } finally {
            updater.oldBlockRemoveBehaviour = legacy;
            binding.field().set(null, original);
        }
        Bukkit.getLogger().info("[PHASE2D] PASS movableBlockEntities hopper, binary reload, rule off, finalTick, destroy/replace (modern + legacy), strict no drops");
    }

    private void exercise(End end, boolean reload, boolean disable) throws Exception {
        try {
            rules.set(RULE, true);
            start();
            var head = (PistonMovingBlockEntity) level.getBlockEntity(source);
            check(head != null && head.isSourcePiston(), "missing moving head");
            var moving = cargo();
            tick(head);
            tick(moving);
            check(moving.getProgress(1) == 0.5F && items().isEmpty(), "cargo not intact halfway");
            if (disable) rules.set(RULE, false);
            if (reload) {
                tick(head);
                moving = reload(moving);
                check(items().isEmpty(), "reload dropped cargo");
            }
            switch (end) {
                case TICK -> {
                    tick(moving);
                    tick(moving);
                }
                case FINAL_TICK -> {
                    moving.finalTick();
                    restored();
                    moving.finalTick();
                }
                case DESTROY -> check(level.destroyBlock(target, true), "destroy failed");
                case REPLACE -> check(level.setBlockAndUpdate(target, Blocks.STONE.defaultBlockState()), "replace failed");
                case STRICT -> check(level.setBlock(target, Blocks.STONE.defaultBlockState(), STRICT), "strict replace failed");
            }
            check(moving.isRemoved(), "moving entity still active");
            // Finish the other moving piece before counting drops or checking the restored inventory.
            if (!reload) tick(head);
            tick(head);
            check(level.getBlockState(source).is(Blocks.PISTON_HEAD) && level.getBlockEntity(source) == null, "source not vacated");
            if (end == End.TICK || end == End.FINAL_TICK) {
                restored();
            } else {
                check(level.getBlockState(target).is(end == End.DESTROY ? Blocks.AIR : Blocks.STONE), "replacement overwritten");
                check(level.getBlockEntity(target) == null, "orphaned block entity");
                if (end == End.STRICT) check(items().isEmpty(), "strict replacement dropped items");
                else drops(end);
            }
        } catch (Exception | AssertionError failure) {
            throw new AssertionError(RULE + " " + end + " reload=" + reload + " disable=" + disable
                + " legacy=" + LeavesConfig.modify.oldMC.updater.oldBlockRemoveBehaviour, failure);
        } finally {
            // Remove the base before the head. Never turn cleanup into a second destruction test.
            for (var p : List.of(base, source, target, power)) {
                level.removeBlockEntity(p);
                level.setBlock(p, Blocks.AIR.defaultBlockState(), STRICT);
            }
            items().forEach(ItemEntity::discard);
        }
    }

    private void start() {
        var piston = Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST);
        check(level.setBlock(base, piston, STRICT), "place piston");
        check(level.setBlock(source, hopperState, STRICT), "place hopper");
        var hopper = (HopperBlockEntity) level.getBlockEntity(source);
        hopper.name = name;
        hopper.setCooldown(6);
        hopper.setItem(0, diamonds.copy());
        hopper.setItem(4, emeralds.copy());
        hopper.setChanged();
        check(level.setBlock(power, Blocks.REDSTONE_BLOCK.defaultBlockState(), STRICT), "power piston");
        // Public BlockState dispatch into PistonBaseBlock.triggerEvent; no queued server tick needed.
        check(piston.triggerEvent(level, base, 0, Direction.EAST.get3DDataValue()), "extension rejected");
        check(level.getBlockState(base).getValue(PistonBaseBlock.EXTENDED), "base not extended");
    }

    private PistonMovingBlockEntity cargo() {
        check(level.getBlockState(target).is(Blocks.MOVING_PISTON), "missing moving block");
        var moving = (PistonMovingBlockEntity) level.getBlockEntity(target);
        check(moving != null && !moving.isRemoved() && moving.isExtending() && !moving.isSourcePiston()
            && moving.getDirection() == Direction.EAST && moving.getMovedState() == hopperState, "wrong moving cargo");
        return moving;
    }

    private void tick(PistonMovingBlockEntity moving) {
        var pos = moving.getBlockPos();
        check(level.getBlockEntity(pos) == moving, "ticking detached piston at " + pos);
        PistonMovingBlockEntity.tick(level, pos, level.getBlockState(pos), moving);
    }

    private PistonMovingBlockEntity reload(PistonMovingBlockEntity old) throws IOException {
        // Vanilla saves progressO, not progress. The second tick puts 0.5 in the saved field.
        tick(old);
        check(old.getProgress(0) == 0.5F, "wrong save point");
        var state = level.getBlockState(target);
        var bytes = new ByteArrayOutputStream();
        NbtIo.write(old.saveWithFullMetadata(level.registryAccess()), new DataOutputStream(bytes));
        // Unregister only: no block replacement, preRemoveSideEffects, destruction or finalTick.
        level.removeBlockEntity(target);
        check(old.isRemoved() && level.getBlockState(target) == state && level.getBlockEntity(target) == null, "detach failed");
        check(items().isEmpty(), "detach dropped cargo");
        var tag = NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        var loaded = BlockEntity.loadStatic(target, state, tag, level.registryAccess());
        check(loaded instanceof PistonMovingBlockEntity && loaded != old, "cannot reload moving entity");
        level.setBlockEntity(loaded);
        var moving = cargo();
        check(moving == loaded && moving.getProgress(1) == 0.5F, "lost saved progress");
        return moving;
    }

    private void restored() {
        check(level.getBlockState(target) == hopperState, "hopper state not restored");
        var hopper = (HopperBlockEntity) level.getChunkAt(target).getBlockEntity(target);
        check(hopper != null && !hopper.isRemoved() && hopper.getLevel() == level && hopper.getBlockPos().equals(target), "invalid hopper binding");
        check(name.equals(hopper.getCustomName()) && hopper.cooldownTime == 6, "lost hopper name/cooldown");
        for (int i = 0; i < 5; i++) {
            var expected = i == 0 ? diamonds : i == 4 ? emeralds : ItemStack.EMPTY;
            check(ItemStack.matches(expected, hopper.getItem(i)), "wrong hopper slot " + i + ": " + hopper.getItem(i));
        }
        check(items().isEmpty(), "restoring hopper dropped items");
    }

    private void drops(End end) {
        // Containers splits stacks randomly. Count units, not ItemEntity instances; block loot is separate.
        int d = 0, e = 0, shells = 0;
        for (var entity : items()) {
            var stack = entity.getItem();
            if (ItemStack.isSameItemSameComponents(stack, diamonds)) d += stack.getCount();
            else if (ItemStack.isSameItemSameComponents(stack, emeralds)) e += stack.getCount();
            else if (end == End.DESTROY && stack.is(Items.HOPPER)) shells += stack.getCount();
            else throw new AssertionError("unexpected drop: " + stack);
        }
        check(d == diamonds.getCount() && e == emeralds.getCount() && shells <= 1,
            "expected one inventory, got diamonds=" + d + " emeralds=" + e + " hoppers=" + shells);
    }

    private List<ItemEntity> items() { return level.getEntitiesOfClass(ItemEntity.class, area); }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
