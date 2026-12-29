package leavestest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.AABB;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/** Real fluid ticks in a disposable superflat world. Look towards the trapdoors and shear the left wire. */
public final class CompatStringFarmTest extends JavaPlugin {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final Direction[] FACING = { Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST };
    private final int[] first = new int[4], reference = new int[4];
    private ServerLevel level;
    private int tick;

    @Override public void onEnable() {
        if (!Boolean.getBoolean("carpet.test.stringFarm") || !Files.isRegularFile(Path.of("string-test-only"))) return;
        level = MinecraftServer.getServer().overworld();
        Bukkit.getScheduler().runTaskTimer(this, this::advance, 10, 1);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    // Use fresh clips of terrain so pending water and hook ticks never cross between passes.
    private static BlockPos left(int pass, int index) {
        return new BlockPos(8 + pass * 32 + index / 2 * 16, -60, 8 + index % 2 * 16);
    }

    private void advance() {
        int pass = tick / 100;  // 0 off, 1 native Leaves, 2 Carpet AMS
        int step = tick++ % 100;
        if (step == 0) {
            var legacy = LeavesConfig.modify.oldMC.tripwire;
            if (pass == 0) check(!legacy.stringTripwireHookDuplicate && !GeneralCompatConfig.stringDupeReintroduced, "defaults");
            legacy.stringTripwireHookDuplicate = pass == 1;
            if (pass == 2) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "carpet setDefault stringDupeReintroduced true");
            check(GeneralCompatConfig.stringDupeReintroduced == (pass == 2), "AMS config " + pass);
            check(legacy.stringTripwireHookDuplicate == (pass == 1), "legacy config " + pass);
        }
        for (int i = 0; i < FACING.length; i++) {
            var pos = left(pass, i);
            var facing = FACING[i];
            var right = facing.getClockWise();
            var other = pos.relative(right);
            var lever = pos.relative(facing).above();
            String label = "pass=" + pass + " facing=" + facing + " tick=" + step;
            switch (step) {
                case 0 -> level.getWorld().setChunkForceLoaded(pos.getX() >> 4, pos.getZ() >> 4, true);
                case 5 -> build(pos, facing);
                case 20 -> {
                    check(attached(pos, other), "unattached pair " + label);
                    var player = PhaseTwoPlayer.create(level, "WireProbe", pos);
                    try {
                        if (i < 2) player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
                        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHEARS));
                        player.gameMode.destroyBlock(pos);
                    } finally {
                        PhaseTwoPlayer.remove(player);
                    }
                    check(pass == 0 ? level.getBlockState(pos).isAir() : sheared(pos), "shear " + label);
                }
                case 40 -> {
                    if (pass != 0) check(attached(pos, other) && sheared(pos) && !sheared(other), "rearm " + label);
                    for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(5))) item.discard();
                    var state = level.getBlockState(lever);
                    ((LeverBlock) state.getBlock()).pull(state, level, lever, null);
                    for (var wire : new BlockPos[]{pos, other}) {
                        check(!level.getBlockState(wire.relative(facing)).getValue(TrapDoorBlock.OPEN), "release " + label);
                    }
                }
                case 60 -> first[i] = drops(pos);
                case 95 -> {
                    int count = drops(pos);
                    boolean running = pass != 0 && (facing == Direction.NORTH || facing == Direction.WEST);
                    check((attached(pos, other) && sheared(pos) && !sheared(other)) == running, "wire pair " + label);
                    check(first[i] > 0 && (running ? count >= first[i] + 8 : count == first[i]),
                        "string drops " + label + " " + first[i] + " -> " + count);
                    if (pass == 1) reference[i] = count;
                    if (pass == 2) check(count == reference[i], "Leaves/AMS drops " + label + " " + count + "/" + reference[i]);
                    level.getWorld().setChunkForceLoaded(pos.getX() >> 4, pos.getZ() >> 4, false);
                }
            }
        }
        if (step == 95 && pass == 2) {
            Bukkit.getScheduler().cancelTasks(this);
            getLogger().info("[STRING] PASS twin waterlogged trapdoors, shears, natural ticks, off/Leaves/AMS, drops N/S/W/E "
                + Arrays.toString(reference));
        }
    }

    private int drops(BlockPos pos) {
        return level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(5)).stream()
            .filter(item -> item.getItem().is(Items.STRING)).mapToInt(item -> item.getItem().getCount()).sum();
    }

    private boolean attached(BlockPos a, BlockPos b) {
        return level.getBlockState(a).getOptionalValue(TripWireBlock.ATTACHED).orElse(false)
            && level.getBlockState(b).getOptionalValue(TripWireBlock.ATTACHED).orElse(false);
    }

    private boolean sheared(BlockPos p) {
        return level.getBlockState(p).getOptionalValue(TripWireBlock.DISARMED).orElse(false);
    }

    private void build(BlockPos pos, Direction facing) {
        var right = facing.getClockWise();
        var left = right.getOpposite();
        var stone = Blocks.SMOOTH_STONE.defaultBlockState();
        for (var outer : new Direction[]{left, right}) {
            var wire = outer == left ? pos : pos.relative(right);
            var door = wire.relative(facing);
            level.setBlock(wire.below(), Blocks.AIR.defaultBlockState(), FLAGS);
            level.setBlock(wire.relative(outer, 2), stone, FLAGS);
            level.setBlock(wire.relative(outer), Blocks.TRIPWIRE_HOOK.defaultBlockState()
                .setValue(TripWireHookBlock.FACING, outer.getOpposite()), FLAGS);
            level.setBlock(door.relative(facing), stone, FLAGS);
            level.setBlock(door.relative(outer), stone, FLAGS);
            level.setBlock(door, Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.FACING, facing)
                .setValue(TrapDoorBlock.HALF, Half.TOP).setValue(TrapDoorBlock.WATERLOGGED, true)
                .setValue(TrapDoorBlock.POWERED, true).setValue(TrapDoorBlock.OPEN, true), FLAGS);
        }
        var lever = pos.relative(facing).above();
        level.setBlock(lever.relative(right), stone, FLAGS);
        level.setBlock(lever, Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.WALL)
            .setValue(LeverBlock.FACING, left).setValue(LeverBlock.POWERED, true), FLAGS);
        var wire = Blocks.TRIPWIRE.defaultBlockState();
        wire = right.getAxis() == Direction.Axis.X ? wire.setValue(TripWireBlock.EAST, true).setValue(TripWireBlock.WEST, true)
            : wire.setValue(TripWireBlock.NORTH, true).setValue(TripWireBlock.SOUTH, true);
        level.setBlockAndUpdate(pos, wire);
        level.setBlockAndUpdate(pos.relative(right), wire);
    }
}
