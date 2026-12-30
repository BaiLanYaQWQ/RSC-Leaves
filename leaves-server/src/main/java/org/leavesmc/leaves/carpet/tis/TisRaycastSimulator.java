/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Adapted from Carpet TIS Addition, Fallen_Breath and contributors.
 * Upstream revision: 62c3cb6fff26cd9c4e12aa616b403c184a4a6ca0.
 */
package org.leavesmc.leaves.carpet.tis;

import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.*;

public final class TisRaycastSimulator {
    private TisRaycastSimulator() {
    }

    public static void simulate(final CommandSourceStack source, final BlockPos start, final int maximumRadius) {
        ServerLevel level = source.getLevel();
        // Reserve a bounded, loaded footprint before changing any block, as for /fill.
        long width = 2L * maximumRadius + 3L;
        long depth = (long) maximumRadius * maximumRadius + 4L * maximumRadius + 1L;
        int limit = level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.MAX_BLOCK_MODIFICATIONS);
        if (maximumRadius <= 0 || depth > limit || width * depth > limit) {
            source.sendFailure(Component.literal("Endermelon layout exceeds the block modification limit or has an invalid radius."));
            return;
        }
        BlockPos min = start.offset(-maximumRadius - 1, -1, -2);
        BlockPos max = min.offset((int) width - 1, 1, (int) depth - 1);
        if (!level.isInValidBounds(min) || !level.isInValidBounds(max) || !level.hasChunksAt(min, max)) {
            source.sendFailure(Component.translatable("argument.pos.unloaded"));
            return;
        }
        BlockPos center = start;
        for (int radius = 1; radius <= maximumRadius; ++radius) {
            dispatch(level, planLayer(center, radius));
            if (radius < maximumRadius) center = center.offset(0, 0, radius * 2 + 4);
        }
        Map<ChunkPos, List<Placement>> floor = new LinkedHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(min, center.offset(maximumRadius + 1, -1, maximumRadius + 1))) {
            add(floor, pos, Blocks.CONCRETE.white().defaultBlockState(), true);
        }
        dispatch(level, floor);
        TisTranslations.feedback(source, "Endermelon raycast simulation created.");
    }

    private static Map<ChunkPos, List<Placement>> planLayer(final BlockPos center, final int radius) {
        Map<ChunkPos, List<Placement>> changes = new LinkedHashMap<>();
        add(changes, center, Blocks.STONE_BUTTON.defaultBlockState().setValue(ButtonBlock.FACE, AttachFace.FLOOR), false);
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-radius, -1, -radius), center.offset(radius, -1, radius))) {
            add(changes, pos, Blocks.SMOOTH_STONE.defaultBlockState(), false);
        }
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-radius, 0, -radius), center.offset(radius, 0, radius))) {
            add(changes, pos, Blocks.AIR.defaultBlockState(), false);
        }
        List<BlockPos> melons = List.of(center.offset(-radius, 0, -radius), center.offset(-radius, 0, radius),
                center.offset(radius, 0, -radius), center.offset(radius, 0, radius));
        Set<BlockPos> solids = new HashSet<>(melons);
        for (BlockPos melon : melons) add(changes, melon, Blocks.MELON.defaultBlockState(), false);
        // The upstream clears this complete layer to air before placing four full-cube melons.
        // Therefore its outline ray tests depend only on the melons and candidate granite cubes,
        // evaluated here before placing the resulting layer.
        for (BlockPos mutable : BlockPos.betweenClosed(center.offset(-radius, 0, -radius), center.offset(radius, 0, radius))) {
            BlockPos pos = mutable.immutable();
            if (solids.contains(pos)) continue;
            solids.add(pos);
            add(changes, pos, Blocks.POLISHED_GRANITE.defaultBlockState(), false);
            boolean allVisible = true;
            for (BlockPos melon : melons) {
                if (!canTraceMelon(center, melon, solids, melons)) {
                    allVisible = false;
                    break;
                }
            }
            if (!allVisible) {
                solids.remove(pos);
                add(changes, pos, Blocks.AIR.defaultBlockState(), false);
            }
        }
        return changes;
    }

    private static boolean canTraceMelon(final BlockPos center, final BlockPos melon, final Set<BlockPos> solids, final List<BlockPos> melons) {
        Vec3 from = Vec3.atCenterOf(center), to = Vec3.atCenterOf(melon);
        BlockHitResult hit = BlockGetter.traverseBlocks(from, to, solids,
                (set, pos) -> set.contains(pos) ? Shapes.block().clip(from, to, pos) : null,
                set -> {
                    Vec3 delta = from.subtract(to);
                    return BlockHitResult.miss(to, Direction.getApproximateNearest(delta.x(), delta.y(), delta.z()), melon);
                });
        return hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK && melons.contains(hit.getBlockPos());
    }

    private static void add(final Map<ChunkPos, List<Placement>> changes, final BlockPos pos, final BlockState state, final boolean onlyAir) {
        BlockPos immutable = pos.immutable();
        changes.computeIfAbsent(ChunkPos.containing(immutable), ignored -> new ArrayList<>()).add(new Placement(immutable, state, onlyAir));
    }

    private static void dispatch(ServerLevel level, Map<ChunkPos, List<Placement>> changes) {
        int flags = GeneralCompatConfig.fillUpdates ? Block.UPDATE_ALL : Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
        for (var chunk : changes.values()) {
            for (var update : chunk) {
                var old = level.getBlockStateIfLoaded(update.pos());
                if (old != null && (!update.onlyAir() || old.isAir())) level.setBlock(update.pos(), update.state(), flags);
            }
        }
    }

    private record Placement(BlockPos pos, BlockState state, boolean onlyAir) {
    }
}
