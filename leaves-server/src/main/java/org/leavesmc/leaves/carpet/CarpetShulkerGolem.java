// SPDX-License-Identifier: LGPL-3.0-or-later
// Adapted from Lophine's AmsNativeShulkerGolem for the Paper construction events.
package org.leavesmc.leaves.carpet;

import io.papermc.paper.event.entity.EntityConstructEvent;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.PowerParticleOption;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarvedPumpkinBlock;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityRemoveEvent;

public final class CarpetShulkerGolem {
    private CarpetShulkerGolem() {
    }

    public static void trySpawn(ServerLevel level, BlockPos head) {
        BlockPos body = head.below();
        BlockState pumpkin = level.getBlockState(head);
        if (!(pumpkin.getBlock() instanceof CarvedPumpkinBlock)
            || !(level.getBlockEntity(body) instanceof ShulkerBoxBlockEntity box)
            || box.getLootTable() != null || !box.isEmpty()) return;
        BlockState base = level.getBlockState(body);
        Shulker entity = EntityTypes.SHULKER.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (entity == null) return;
        entity.snapTo(body.getX() + 0.5, body.getY(), body.getZ() + 0.5, 0F, 0F);
        if (!new EntityConstructEvent(entity.getBukkitEntity(),
            List.of(CraftBlock.at(level, head), CraftBlock.at(level, body))).callEvent()) return;
        if (!level.addFreshEntity(entity, CreatureSpawnEvent.SpawnReason.CUSTOM) || entity.isRemoved()) return;

        // Plugins may replace either block or add items during construction. Never consume those changes.
        if (level.getBlockState(head) != pumpkin || level.getBlockState(body) != base
            || level.getBlockEntity(body) != box || box.getLootTable() != null || !box.isEmpty()) {
            entity.discard(EntityRemoveEvent.Cause.DISCARD);
            return;
        }
        // Use the vanilla golem pattern order, with neighbour updates only once both blocks are gone.
        level.setBlock(head, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(body, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.levelEvent(LevelEvent.PARTICLES_AND_SOUND_DESTROY_BLOCK, head, Block.getId(pumpkin));
        level.levelEvent(LevelEvent.PARTICLES_AND_SOUND_DESTROY_BLOCK, body, Block.getId(base));
        level.updateNeighborsAt(head, Blocks.AIR);
        level.updateNeighborsAt(body, Blocks.AIR);
        level.sendParticles(PowerParticleOption.create(ParticleTypes.DRAGON_BREATH, 0),
            body.getX() + 0.5, body.getY(), body.getZ() + 0.5, 1688, 0.8, 0.8, 0.8, 0.0168);
    }
}
