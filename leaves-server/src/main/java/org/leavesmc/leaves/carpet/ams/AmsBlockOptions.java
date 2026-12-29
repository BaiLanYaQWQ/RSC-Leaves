package org.leavesmc.leaves.carpet.ams;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/** AMS block-level rules. Paper still checks whether an explosion can destroy the block. */
public final class AmsBlockOptions {
    private AmsBlockOptions() {}

    public static float blastResistance(Block block, float original) {
        if (GeneralCompatConfig.blowUpEverything) return 0.0F;
        double resistance = GeneralCompatConfig.enhancedWorldEater;
        if (resistance >= 0 && original >= 17.0F && block != Blocks.BEDROCK
            && block != Blocks.ANVIL && block != Blocks.CHIPPED_ANVIL && block != Blocks.DAMAGED_ANVIL
            && block != Blocks.END_PORTAL_FRAME && block != Blocks.END_PORTAL && block != Blocks.END_GATEWAY) {
            return (float) resistance;
        }
        return original;
    }

    public static void pitcherPods(ServerLevel level, BlockPos pos) {
        int limit = GeneralCompatConfig.easyGetPitcherPod;
        if (limit < 2 || limit > 100) return;
        // Use the world's RNG and split stacks before Paper captures the drops.
        ItemStack pods = new ItemStack(Items.PITCHER_POD, 2 + level.getRandom().nextInt(limit - 1));
        while (!pods.isEmpty()) Block.popResource(level, pos, pods.split(pods.getMaxStackSize()));
    }
}
