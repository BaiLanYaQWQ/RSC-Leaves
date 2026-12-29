package org.leavesmc.leaves.carpet;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.jetbrains.annotations.Nullable;

/** Suppression is local to a synchronous operation, never a change to Leaves' global switch. */
public final class CarpetBlockUpdates implements AutoCloseable {
    private static final ThreadLocal<CarpetBlockUpdates> ACTIVE = new ThreadLocal<>();
    private final CarpetBlockUpdates previous;

    private CarpetBlockUpdates() {
        this.previous = ACTIVE.get();
        ACTIVE.set(this);
    }

    public static @Nullable CarpetBlockUpdates interaction() {
        return GeneralCompatConfig.interactionUpdates ? null : new CarpetBlockUpdates();
    }

    // Vanilla strict controls placement, not the separate destruction step of /fill and /setblock.
    public static boolean destroyWithDrops(ServerLevel level, BlockPos pos) {
        if (GeneralCompatConfig.fillUpdates) return level.destroyBlock(pos, true);
        try (var ignored = new CarpetBlockUpdates()) {
            return level.destroyBlock(pos, true);
        }
    }

    public static boolean suppressed() {
        return ACTIVE.get() != null;
    }

    public static int flags(int flags) {
        if (!suppressed()) return flags;
        // Keep updates to clients, POI tracking and container drops on actual breaks.
        return (flags & ~Block.UPDATE_NEIGHBORS) | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE;
    }

    @Override
    public void close() {
        if (this.previous == null) ACTIVE.remove();
        else ACTIVE.set(this.previous);
    }
}
