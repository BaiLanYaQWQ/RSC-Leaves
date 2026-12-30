package leavestest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.List;
import java.util.Set;

/** Move both halves as one structure, including when the leading half lands first. */
final class PhaseTwoChestTest {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
    private final PhaseOneTest rules;
    private final ServerLevel level = MinecraftServer.getServer().overworld();
    private final BlockPos base = new BlockPos(6, 205, 6), first = base.east();
    private final BlockPos min = base.offset(-1,-1,-2), max = base.offset(4,1,2);
    private final AABB area = new AABB(min).minmax(new AABB(max)).inflate(1);

    PhaseTwoChestTest(PhaseOneTest rules) { this.rules = rules; }

    void run() throws Exception {
        for (var p : BlockPos.betweenClosed(min, max)) check(level.getBlockState(p).isAir(), "occupied: " + p);
        check(level.getEntities(null, area).isEmpty(), "entities in chest area");
        boolean enabled = GeneralCompatConfig.movableBlockEntities;
        int limit = GeneralCompatConfig.pushLimit;
        var unsupported = io.papermc.paper.configuration.GlobalConfiguration.get().unsupportedSettings;
        boolean dupes = unsupported.allowPistonDuplication;
        try {
            rules.set("movableBlockEntities", true);
            rules.set("pushLimit", 2);
            for (Block block : List.of(Blocks.CHEST, Blocks.TRAPPED_CHEST)) {
                for (Direction side : List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST)) {
                    unsupported.allowPistonDuplication = side == Direction.NORTH;
                    movePair(block, side);
                    clear();
                }
            }
            blocked();
            clear();
            occupied();
        } finally {
            unsupported.allowPistonDuplication = dupes;
            GeneralCompatConfig.movableBlockEntities = enabled;
            GeneralCompatConfig.pushLimit = limit;
            clear();
        }
        Bukkit.getLogger().info("[PHASE2D] PASS double and trapped chests, both landing orders, push limit, blocked/invalid pair, viewer guard, Paper dupe setting");
    }

    private void movePair(Block block, Direction side) throws Exception {
        BlockPos second = first.relative(side);
        var face = side.getCounterClockWise();
        setup();
        chest(first, block, face, ChestType.LEFT, 9);
        chest(second, block, face, ChestType.RIGHT, 21);
        level.setBlock(first.above(), Blocks.STONE.defaultBlockState(), QUIET);
        var resolver = new PistonStructureResolver(level, base, Direction.EAST, true);
        rules.set("pushLimit", 1);
        check(!resolver.resolve(), "split a pair at limit 1");
        rules.set("pushLimit", 2);
        check(resolver.resolve() && Set.copyOf(resolver.getToPush()).equals(Set.of(first, second)), "wrong pair: " + side);
        check(fire(), "pair refused: " + side);
        var order = side == Direction.SOUTH ? List.of(first.east(), second.east()) : List.of(second.east(), first.east());
        for (var p : order) {
            var mover = (PistonMovingBlockEntity)level.getBlockEntity(p);
            check(mover != null && !mover.getUpdateTag(level.registryAccess()).contains("carriedTileEntityCM"), "client exposed inventory");
            check(mover.saveWithFullMetadata(level.registryAccess()).contains("carriedTileEntityCM"), "missing saved inventory");
            for (int tick = 0; tick < 3; tick++) PistonMovingBlockEntity.tick(level,p,level.getBlockState(p),mover);
        }
        ((PistonMovingBlockEntity)level.getBlockEntity(first)).finalTick();
        verify(first.east(), block, face, ChestType.LEFT, 9);
        verify(second.east(), block, face, ChestType.RIGHT, 21);
        check(level.getBlockState(first.above()).is(Blocks.STONE), "unrelated neighbour moved");
        check(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "pair dropped items");
    }

    private void blocked() {
        setup();
        chest(first, Blocks.CHEST, Direction.EAST, ChestType.LEFT, 9);
        check(!fire(), "orphan moved");
        chest(first.south(), Blocks.TRAPPED_CHEST, Direction.EAST, ChestType.RIGHT, 21);
        check(!fire(), "mixed pair moved");
        level.removeBlockEntity(first.south());
        chest(first.south(), Blocks.CHEST, Direction.EAST, ChestType.RIGHT, 21);
        level.setBlock(first.south().east(), Blocks.OBSIDIAN.defaultBlockState(), QUIET);
        check(!fire(), "blocked pair moved");
        verify(first, Blocks.CHEST, Direction.EAST, ChestType.LEFT, 9);
        verify(first.south(), Blocks.CHEST, Direction.EAST, ChestType.RIGHT, 21);
    }

    private void occupied() {
        setup();
        chest(first, Blocks.CHEST, Direction.NORTH, ChestType.SINGLE, 12);
        var entity = (ChestBlockEntity)level.getBlockEntity(first);
        var player = PhaseTwoPlayer.create(level, "ChestViewer", first);
        try {
            check(player.openMenu(entity).isPresent() && !entity.getViewers().isEmpty(), "no active viewer");
            check(!fire(), "moved open chest");
            verify(first, Blocks.CHEST, Direction.NORTH, ChestType.SINGLE, 12);
        } finally {
            player.closeContainer();
            PhaseTwoPlayer.remove(player);
        }
        check(entity.getViewers().isEmpty() && fire(), "did not resume after closing chest");
        ((PistonMovingBlockEntity)level.getBlockEntity(first.east())).finalTick();
        verify(first.east(), Blocks.CHEST, Direction.NORTH, ChestType.SINGLE, 12);
    }

    private void setup() {
        level.setBlock(base, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST), QUIET);
        level.setBlock(base.west(), Blocks.REDSTONE_BLOCK.defaultBlockState(), QUIET);
    }

    private boolean fire() {
        return level.getBlockState(base).triggerEvent(level, base, PistonBaseBlock.TRIGGER_EXTEND, Direction.EAST.get3DDataValue());
    }

    private void chest(BlockPos p, Block block, Direction face, ChestType type, int count) {
        level.setBlock(p, block.defaultBlockState().setValue(ChestBlock.FACING,face).setValue(ChestBlock.TYPE,type), QUIET);
        ((ChestBlockEntity)level.getBlockEntity(p)).setItem(4, new ItemStack(Items.GOLD_INGOT, count));
    }

    private void verify(BlockPos p, Block block, Direction face, ChestType type, int count) {
        var state = level.getBlockState(p);
        check(state.is(block) && state.getValue(ChestBlock.TYPE) == type && state.getValue(ChestBlock.FACING) == face,
            "expected " + type + " facing " + face + " at " + p + ", got " + state);
        var be = (ChestBlockEntity)level.getBlockEntity(p);
        check(be != null && be.getBlockPos().equals(p) && !be.isRemoved(), "bad binding at " + p);
        for (int i = 0; i < 27; i++) {
            var item = be.getItem(i);
            check(i == 4 ? item.is(Items.GOLD_INGOT) && item.getCount() == count : item.isEmpty(), "slot " + i + " at " + p);
        }
    }

    private void clear() {
        for (var p : BlockPos.betweenClosed(min, max)) {
            level.removeBlockEntity(p);
            level.setBlock(p, Blocks.AIR.defaultBlockState(), QUIET);
        }
        level.clearBlockEvents(BoundingBox.fromCorners(min, max));
        level.getEntitiesOfClass(ItemEntity.class, area).forEach(ItemEntity::discard);
    }

    private void check(boolean ok, String message) { if (!ok) throw new AssertionError("chest: " + message); }
}
