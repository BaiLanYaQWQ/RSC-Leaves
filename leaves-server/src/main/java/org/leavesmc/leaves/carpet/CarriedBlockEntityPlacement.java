package org.leavesmc.leaves.carpet;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/** A single-use handoff to LevelChunk, before onPlace, comparator reads and neighbour notifications. */
public final class CarriedBlockEntityPlacement {
    private record Pending(Level level, BlockEntity cargo) {}
    private static final ThreadLocal<Pending> PENDING = new ThreadLocal<>();

    private CarriedBlockEntityPlacement() {}

    public static void place(Level level, BlockPos pos, BlockState state, int flags, BlockEntity cargo) {
        Pending parent = PENDING.get();
        PENDING.set(new Pending(level, cargo));
        try {
            level.setBlock(pos, state, flags);
        } finally {
            if (parent == null) PENDING.remove();
            else PENDING.set(parent);
        }
    }

    public static @Nullable BlockEntity take(Level level, BlockPos pos, BlockState state) {
        Pending pending = PENDING.get();
        if (pending == null || pending.level != level || !pending.cargo.getBlockPos().equals(pos)
            || !pending.cargo.isValidBlockState(state)) return null;
        PENDING.remove();
        return pending.cargo;
    }
}
