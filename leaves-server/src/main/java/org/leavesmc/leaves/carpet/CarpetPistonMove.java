package org.leavesmc.leaves.carpet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.jetbrains.annotations.Nullable;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Guard one synchronous piston event. Never detach or serialize a container before plugins accept the move. */
public final class CarpetPistonMove {
    private final int count;
    private final Map<BlockPos, BlockState> expected = new HashMap<>();
    private final Map<BlockPos, BlockEntity> sources = new HashMap<>();
    private final Map<BlockPos, BlockEntity> cargo = new HashMap<>();

    public static boolean movable(BlockState state) {
        return GeneralCompatConfig.movableBlockEntities
            && !state.is(Blocks.ENDER_CHEST) && !state.is(Blocks.ENCHANTING_TABLE)
            && !state.is(Blocks.END_GATEWAY) && !state.is(Blocks.END_PORTAL) && !state.is(Blocks.MOVING_PISTON)
            && !state.is(Blocks.SPAWNER) && !state.is(Blocks.TRIAL_SPAWNER) && !state.is(Blocks.VAULT)
            && !state.is(Blocks.SCULK_SENSOR) && !state.is(Blocks.CALIBRATED_SCULK_SENSOR);
    }

    public CarpetPistonMove(Level level, BlockPos base, BlockPos arm, Direction movement, List<BlockPos> moved, List<BlockPos> broken) {
        count = moved.size();
        expected.put(base, level.getBlockState(base));
        expected.put(arm, level.getBlockState(arm));
        for (BlockPos pos : moved) {
            BlockState state = level.getBlockState(pos);
            expected.put(pos, state);
            BlockPos target = pos.relative(movement);
            expected.put(target, level.getBlockState(target));
            if (state.hasBlockEntity()) sources.put(pos, level.getChunkAt(pos).getBlockEntity(pos));
        }
        for (BlockPos pos : broken) expected.put(pos, level.getBlockState(pos));
    }

    public boolean intact(Level level) {
        if (!sources.isEmpty() && (level.captureBlockStates || level.captureTreeGeneration
            || count > GeneralCompatConfig.pushLimit)) return false;
        for (var entry : expected.entrySet()) {
            if (level.getBlockState(entry.getKey()) != entry.getValue()) return false;
        }
        for (BlockPos pos : sources.keySet()) {
            if (!validSource(level, pos)) return false;
        }
        return true;
    }

    private boolean validSource(Level level, BlockPos pos) {
        BlockEntity entity = sources.get(pos);
        // A viewer still has a writable reference to the original inventory.
        BlockState state = expected.get(pos);
        boolean custom = org.leavesmc.leaves.carpet.ams.AmsManagementSettings.customMovable(state)
            && !(entity instanceof net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity);
        return (movable(state) || custom) && entity != null && !entity.isRemoved() && entity.isValidBlockState(state)
            && level.getChunkAt(pos).getBlockEntity(pos) == entity
            && (!(entity instanceof Container inventory) || inventory.getViewers().isEmpty());
    }

    public boolean ready(Level level, BlockPos pos) {
        // Comparator callbacks while vacating an earlier block can mutate a later source.
        if (level.getBlockState(pos) != expected.get(pos)) return false;
        if (!sources.containsKey(pos)) return true;
        if (!validSource(level, pos)) return false;
        if (sources.get(pos) instanceof Container before && cargo.get(pos) instanceof Container after) {
            // Raw contents, not getItem: checking should never generate a loot table.
            var original = before.getContents();
            var copy = after.getContents();
            if (original.size() != copy.size()) return false;
            for (int i = 0; i < original.size(); i++) {
                if (!ItemStack.matches(original.get(i), copy.get(i))) return false;
            }
        }
        return true;
    }

    public void destroyed(BlockPos pos) {
        expected.put(pos, Blocks.AIR.defaultBlockState());
    }

    public boolean prepare(Level level, Direction movement) {
        // Recreate at the destination, not by mutating a final position or reusing a removed ticker/listener.
        // Preflight the entire line before moving even the first block. A codec error must not empty a slot.
        var problems = new ProblemReporter.Collector();
        for (var entry : sources.entrySet()) {
            BlockPos pos = entry.getKey();
            BlockState state = expected.get(pos);
            BlockEntity copy = ((EntityBlock) state.getBlock()).newBlockEntity(pos.relative(movement), state);
            if (copy == null || copy.getType() != entry.getValue().getType()) return false;
            TagValueOutput output = TagValueOutput.createWithContext(problems, level.registryAccess());
            entry.getValue().saveWithoutMetadata(output);
            copy.loadWithComponents(TagValueInput.create(problems, level.registryAccess(), output.buildResult()));
            if (!problems.isEmpty()) return false;
            cargo.put(pos, copy);
            if (!ready(level, pos)) return false;
        }
        return true;
    }

    public @Nullable BlockEntity cargo(BlockPos source) {
        return cargo.get(source);
    }
}
