package org.leavesmc.leaves.carpet.tis;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.bukkit.craftbukkit.inventory.CraftInventoryDoubleChest;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/** Two 27-slot barrels meeting at their bases, without changing either block's stored inventory. */
public final class CarpetLargeBarrel {
    private CarpetLargeBarrel() {}

    private static @Nullable BarrelBlockEntity partner(Level level, BarrelBlockEntity barrel) {
        if (barrel.isRemoved() || barrel.getContainerSize() != 27) return null;
        BlockState state = barrel.getBlockState();
        if (!(state.getBlock() instanceof BarrelBlock)) return null;
        Direction toward = state.getValue(BarrelBlock.FACING).getOpposite();
        BlockPos other = barrel.getBlockPos().relative(toward);
        BlockState back = level.getBlockStateIfLoaded(other);
        if (back != null && back.getBlock() instanceof BarrelBlock && back.getValue(BarrelBlock.FACING) == toward
            && level.getBlockEntity(other) instanceof BarrelBlockEntity second
            && !second.isRemoved() && second.getContainerSize() == 27) return second;
        return null;
    }

    public static void updateComparator(Level level, BarrelBlockEntity barrel) {
        BarrelBlockEntity other = partner(level, barrel);
        if (other != null) level.updateNeighbourForOutputSignal(other.getBlockPos(), other.getBlockState().getBlock());
    }

    public static @Nullable Container getContainer(BlockState state, Level level, BlockPos pos) {
        if (!(state.getBlock() instanceof BarrelBlock)
            || !(level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel)) return null;
        BarrelBlockEntity other = partner(level, barrel);
        if (other == null) return barrel;
        boolean first = state.getValue(BarrelBlock.FACING).getAxisDirection() == Direction.AxisDirection.NEGATIVE;
        return new CompoundContainer(first ? barrel : other, first ? other : barrel) {
            @Override
            public boolean stillValid(Player player) {
                return GeneralCompatConfig.largeBarrel && partner(level, barrel) == other && super.stillValid(player);
            }
        };
    }

    public static @Nullable MenuProvider menu(BlockState state, Level level, BlockPos pos) {
        Container container = getContainer(state, level, pos);
        if (container instanceof BarrelBlockEntity single) return single;
        if (!(container instanceof CompoundContainer combined)
            || !(combined.container1 instanceof BarrelBlockEntity first)
            || !(combined.container2 instanceof BarrelBlockEntity second)) return null;
        MenuProvider provider = new MenuProvider() {
            @Override
            public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
                if (!GeneralCompatConfig.largeBarrel || partner(level, first) != second
                    || !first.canOpen(player) || !second.canOpen(player)) return null;
                first.unpackLootTable(player);
                second.unpackLootTable(player);
                if (partner(level, first) != second) return null;
                return ChestMenu.sixRows(id, inventory, combined);
            }

            @Override
            public Component getDisplayName() {
                if (first.getCustomName() != null) return first.getDisplayName();
                if (second.getCustomName() != null) return second.getDisplayName();
                return Component.translatable("container.barrel");
            }
        };
        // Lets Paper close both openers if InventoryOpenEvent is cancelled.
        return CraftInventoryDoubleChest.Provider.wrap(provider, combined);
    }
}
