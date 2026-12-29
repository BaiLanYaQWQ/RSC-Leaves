
// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine be99dfe. Avoid running random entity pathfinding on the server thread.
package org.leavesmc.leaves.carpet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathComputationType;

import java.util.ArrayList;
import java.util.List;

public class CarpetBlockInfo {
    public static List<Component> blockInfo(BlockPos pos, ServerLevel world) {
        BlockState state = world.getBlockState(pos);
        Block block = state.getBlock();
        String metastring = "";
        final Registry<Block> blocks = world.registryAccess().lookupOrThrow(Registries.BLOCK);
        for (net.minecraft.world.level.block.state.properties.Property<?> iproperty : state.getProperties()) {
            metastring += ", " + iproperty.getName() + '=' + state.getValue(iproperty);
        }
        List<Component> lst = new ArrayList<>();
        lst.add(Component.literal(""));
        lst.add(Component.literal("====================================="));
        lst.add(Component.literal(String.format("Block info for %s%s (id %d)", blocks.getKey(block), metastring, blocks.getId(block))));
        lst.add(Component.literal(String.format(" - Map colour: %s", CarpetBlockColors.mapColourName.get(state.getMapColor(world, pos)))));
        lst.add(Component.literal(String.format(" - Sound type: %s", CarpetBlockColors.soundName.get(state.getSoundType()))));
        lst.add(Component.literal(""));
        lst.add(Component.literal(String.format(" - Full block: %s", state.isCollisionShapeFullBlock(world, pos))));
        lst.add(Component.literal(String.format(" - Normal cube: %s", state.isRedstoneConductor(world, pos))));
        lst.add(Component.literal(String.format(" - Is liquid: %s", state.is(Blocks.WATER) || state.is(Blocks.LAVA))));
        lst.add(Component.literal(""));
        lst.add(Component.literal(String.format(" - Light in: %d, above: %d",
                Math.max(world.getBrightness(LightLayer.BLOCK, pos), world.getBrightness(LightLayer.SKY, pos)),
                Math.max(world.getBrightness(LightLayer.BLOCK, pos.above()), world.getBrightness(LightLayer.SKY, pos.above())))));
        lst.add(Component.literal(String.format(" - Brightness in: %.2f, above: %.2f", world.getLightLevelDependentMagicValue(pos), world.getLightLevelDependentMagicValue(pos.above()))));
        lst.add(Component.literal(String.format(" - Is opaque: %s", state.isSolid())));
        lst.add(Component.literal(""));
        lst.add(Component.literal(String.format(" - Causes suffocation: %s", state.isSuffocating(world, pos))));
        lst.add(Component.literal(String.format(" - Blocks movement on land: %s", !state.isPathfindable(PathComputationType.LAND))));
        lst.add(Component.literal(String.format(" - Blocks movement in air: %s", !state.isPathfindable(PathComputationType.AIR))));
        lst.add(Component.literal(String.format(" - Blocks movement in liquids: %s", !state.isPathfindable(PathComputationType.WATER))));
        lst.add(Component.literal(String.format(" - Can burn: %s", state.ignitedByLava())));
        lst.add(Component.literal(String.format(" - Hardness: %.2f", state.getDestroySpeed(world, pos))));
        lst.add(Component.literal(String.format(" - Blast resistance: %.2f", block.getExplosionResistance())));
        lst.add(Component.literal(String.format(" - Ticks randomly: %s", state.isRandomlyTicking())));
        lst.add(Component.literal(""));
        lst.add(Component.literal(String.format(" - Can provide power: %s", state.isSignalSource())));
        lst.add(Component.literal(String.format(" - Strong power level: %d", world.getDirectSignalTo(pos))));
        lst.add(Component.literal(String.format(" - Redstone power level: %d", world.getBestNeighborSignal(pos))));
        lst.add(Component.literal(""));
        return lst;
    }
}
