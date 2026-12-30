package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** The destructive erase branch is tested only against an unregistered copy. */
final class CompatLogManipulateTest {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final ServerLevel level = server.overworld();
    private final BlockPos pos = new BlockPos(7, 223, 7);

    CompatLogManipulateTest(PhaseOneTest rules) {
        this.rules = rules;
    }

    void run() throws Exception {
        rules.set("commandManipulate", "false");
        try {
            check(command("chunk inhabitedTime query current") == 0, "disabled permission");
        } catch (CommandSyntaxException expected) {
            // Brigadier hides unavailable roots.
        }
        rules.set("commandManipulate", "ops");
        try {
            blocks();
            entities();
            chunks();
        } finally {
            rules.set("commandManipulate", "false");
            rules.set("manipulateBlockLimit", 1000000);
        }
        Bukkit.getLogger().info("[LOG-MANIPULATE] PASS permission, volume, block and entity operations, inhabited time and relight");
    }

    private void blocks() throws Exception {
        rules.set("manipulateBlockLimit", 1);
        check(command("block 7 223 7 8 223 7 emit block_update") == 0, "block volume limit");
        var state = level.getBlockState(pos);
        try {
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            check(command("block 7 223 7 7 223 7 emit state_update") == 1, "state update");
            check(command("container blockevent add 7 223 7 stone 2 3") == 1, "block event");
            check(command("container blockevent remove 7 223 7") == 1, "block event removal count");
            check(command("container tiletick add 7 223 7 stone 200 2") == 1
                    && level.getBlockTicks().hasScheduledTick(pos, Blocks.STONE), "scheduled block tick");
            check(command("container tiletick remove 7 223 7") >= 1
                    && !level.getBlockTicks().hasScheduledTick(pos, Blocks.STONE), "tick removal");
            level.setBlock(pos, Blocks.CHEST.defaultBlockState(), Block.UPDATE_CLIENTS);
            check(command("container tileentity query 7 223 7") == 1, "block entity query");
        } finally {
            var bounds = net.minecraft.world.level.levelgen.structure.BoundingBox.fromCorners(pos, pos);
            level.clearBlockEvents(bounds);
            level.getBlockTicks().clearArea(bounds);
            level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        }
    }

    private void entities() throws Exception {
        var item = new ItemEntity(level, 7.5, 223.0, 7.5, new ItemStack(Items.STONE));
        var boat = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
        check(boat != null, "boat creation");
        try {
            boat.snapTo(7.5, 223, 7.5, 0, 0);
            check(level.addFreshEntity(item) && level.addFreshEntity(boat), "target registration");
            String target = "entity " + item.getUUID() + " ";
            check(command(target + "velocity set 0.25 0.5 1") == 1
                    && item.getDeltaMovement().equals(new Vec3(0.25, 0.5, 1)), "velocity set");
            check(command(target + "velocity add 0.25 0.5 1") == 1
                    && item.getDeltaMovement().equals(new Vec3(0.5, 1, 2)), "velocity add");
            check(command(target + "mount " + boat.getUUID()) == 1 && item.getVehicle() == boat, "mount");
            check(command(target + "dismount") == 1 && !item.isPassenger(), "dismount");
            check(command("server entity_id_counter query " + item.getUUID()) == 1, "entity id");
        } finally {
            item.discard();
            boat.discard();
        }
    }

    private void chunks() throws Exception {
        var chunk = level.getChunkAt(pos);
        long previous = chunk.getInhabitedTime();
        try {
            check(command("chunk inhabitedTime set 20 current") == 1 && chunk.getInhabitedTime() == 20L, "set ticks");
            check(command("chunk inhabitedTime add -30 at 0 0") == 1 && chunk.getInhabitedTime() == 0L, "add negative ticks");
            check(command("chunk inhabitedTime query euclidean 0") == 1, "query ticks");
            check(command("chunk inhabitedTime query at 2147483647 0") == 0, "chunk coordinate overflow");
            var detached = new LevelChunk(level, ChunkPos.containing(pos));
            try {
                detached.carpetEraseContents();
                throw new AssertionError("stale chunk erase was accepted");
            } catch (IllegalStateException expected) {
                check(expected.getMessage().contains("unloaded"), "detached copy must be rejected");
            }
            var method = Class.forName("org.leavesmc.leaves.carpet.tis.TisChunkRelighter")
                    .getDeclaredMethod("submit", ServerLevel.class, LevelChunk.class, boolean.class);
            method.setAccessible(true);
            // The worker's future resolves after ticket release, independently of server command callbacks.
            var completion = (CompletableFuture<?>) method.invoke(null, level, chunk, false);
            completion.get(5, TimeUnit.SECONDS);
        } finally {
            chunk.setInhabitedTime(previous);
        }
    }

    private int command(String command) throws CommandSyntaxException {
        return server.getCommands().getDispatcher().execute("manipulate " + command,
                server.createCommandSourceStack().withLevel(level).withPosition(Vec3.atCenterOf(pos)).withSuppressedOutput());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("[LOG-MANIPULATE] " + message);
    }
}
