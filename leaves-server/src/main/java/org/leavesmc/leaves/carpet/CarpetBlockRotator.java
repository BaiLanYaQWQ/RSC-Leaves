// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from gnembon/fabric-carpet f358000b175ddbcf1dd0bc59641c715fb0545664,
// carpet.helpers.BlockRotator, via Lophine be99dfe (0131/0135).
package org.leavesmc.leaves.carpet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.CrafterBlock;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EndRodBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.ShelfBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

public final class CarpetBlockRotator {
    private CarpetBlockRotator() {}

    public static boolean flippinEligibility(@Nullable Entity entity) {
        return GeneralCompatConfig.flippinCactus && entity instanceof Player player && player.getOffhandItem().is(Items.CACTUS);
    }

    public static boolean flipBlockWithCactus(BlockState state, Level level, Player player, InteractionHand hand, BlockHitResult hit) {
        if (!GeneralCompatConfig.flippinCactus || hand != InteractionHand.MAIN_HAND || !player.getMainHandItem().is(Items.CACTUS)
            || !player.mayBuild() || player.isSpectator()) {
            return false;
        }
        BlockPos pos = hit.getBlockPos();
        // PlayerInteractEvent may already have replaced the block. Never write the old state back over it.
        if (!level.mayInteract(player, pos) || level.getBlockState(pos) != state) return false;
        BlockState flipped = flip(state, hit, player.isSecondaryUseActive());
        // Only this same-block change is silent. Leave normal placement and dispenser updates alone.
        if (flipped == state || !level.setBlock(pos, flipped, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE)) {
            return false;
        }
        playFlipSound(player, level);
        return true;
    }

    private static void playFlipSound(Player player, Level level) {
        int mode = GeneralCompatConfig.flippinCactusSoundEffect;
        if (mode < 1 || mode > 5) return;
        SoundEvent sound = switch (mode) {
            case 4 -> SoundEvents.VILLAGER_AMBIENT;
            case 5 -> SoundEvents.ENDERMAN_TELEPORT;
            default -> SoundEvents.LEVER_CLICK;
        };
        float pitch = switch (mode) {
            case 1 -> 0.95F;
            case 2 -> 2.5F;
            case 3 -> 0.75F;
            default -> 1.0F;
        };
        level.playSound(null, player.blockPosition(), sound, SoundSource.BLOCKS, 1.0F, pitch);
    }

    // Never rotate one part of a bed, door, chest or piston assembly in isolation.
    public static boolean isProtectedTarget(Block block) {
        return block instanceof AbstractBedBlock || block instanceof DoorBlock || block instanceof AbstractChestBlock<?>
            || block instanceof PistonHeadBlock || block instanceof MovingPistonBlock;
    }

    // One continuous cycle: four clockwise sides, then the legal vertical outputs.
    private static Direction nextFacing(Direction facing, boolean allowUp) {
        return switch (facing) {
            case WEST -> allowUp ? Direction.UP : Direction.DOWN;
            case UP -> Direction.DOWN;
            case DOWN -> Direction.NORTH;
            default -> facing.getClockWise();
        };
    }

    private static BlockState flip(BlockState state, BlockHitResult hit, boolean sneaking) {
        Block block = state.getBlock();
        if (isProtectedTarget(block)) return state;
        if (GeneralCompatConfig.flippinCactusExtras) {
            if (block instanceof BarrelBlock) {
                return state.setValue(BarrelBlock.FACING, state.getValue(BarrelBlock.FACING).getOpposite());
            }
            if (block instanceof CrafterBlock || block instanceof ChiseledBookShelfBlock) {
                return state.rotate(Rotation.CLOCKWISE_180);
            }
            if (block instanceof ShelfBlock) {
                return state.setValue(ShelfBlock.FACING, state.getValue(ShelfBlock.FACING).getClockWise());
            }
        }
        if (block instanceof ObserverBlock || block instanceof EndRodBlock || block instanceof DispenserBlock
            || (block instanceof PistonBaseBlock && !state.getValue(PistonBaseBlock.EXTENDED))) {
            Direction facing = state.getValue(DirectionalBlock.FACING);
            return state.setValue(DirectionalBlock.FACING, sneaking ? facing.getOpposite() : nextFacing(facing, true));
        }
        // Keep vanilla secondary use for non-six-way targets, including cactus placement.
        if (sneaking) return state;
        if (block instanceof HorizontalDirectionalBlock || block instanceof BaseRailBlock) {
            return state.rotate(Rotation.CLOCKWISE_90);
        }
        if (block instanceof SlabBlock) {
            SlabType type = state.getValue(SlabBlock.TYPE);
            return type == SlabType.DOUBLE ? state : state.setValue(SlabBlock.TYPE, type == SlabType.BOTTOM ? SlabType.TOP : SlabType.BOTTOM);
        }
        if (block instanceof HopperBlock) {
            Direction facing = state.getValue(HopperBlock.FACING);
            return state.setValue(HopperBlock.FACING, nextFacing(facing, false));
        }
        if (block instanceof StairBlock) {
            Vec3 local = hit.getLocation().subtract(Vec3.atLowerCornerOf(hit.getBlockPos()));
            Direction face = hit.getDirection();
            if ((face == Direction.UP && local.y == 1.0) || (face == Direction.DOWN && local.y == 0.0)) {
                return state.cycle(StairBlock.HALF);
            }
            boolean counterClockwise = switch (face) {
                case NORTH -> local.x <= 0.5;
                case SOUTH -> local.x > 0.5;
                case EAST -> local.z <= 0.5;
                case WEST -> local.z > 0.5;
                default -> false;
            };
            return state.rotate(counterClockwise ? Rotation.COUNTERCLOCKWISE_90 : Rotation.CLOCKWISE_90);
        }
        if (block instanceof RotatedPillarBlock) {
            return state.setValue(RotatedPillarBlock.AXIS, switch (state.getValue(RotatedPillarBlock.AXIS)) {
                case X -> Direction.Axis.Z;
                case Y -> Direction.Axis.X;
                case Z -> Direction.Axis.Y;
            });
        }
        return state;
    }
}
