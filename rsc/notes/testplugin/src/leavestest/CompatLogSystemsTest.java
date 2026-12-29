package leavestest;

import ca.spottedleaf.moonrise.patches.collisions.CollisionUtil;
import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelFutureListener;
import it.unimi.dsi.fastutil.longs.LongAVLTreeSet;
import it.unimi.dsi.fastutil.longs.LongSortedSet;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.redstone.CollectingNeighborUpdater;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.carpet.CarpetUpdateSuppression;
import org.leavesmc.leaves.carpet.org.OrgUpdateSuppression;
import org.leavesmc.leaves.carpet.tis.TisFastEntityMovement;
import org.leavesmc.leaves.carpet.tis.TisSimulationRules;
import org.leavesmc.leaves.util.UpdateSuppressionException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Opt-in Phase 2 only. Uses a detached chunk and packet sinks, with no network login or save. */
final class CompatLogSystemsTest {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private final ServerLevel level = server.overworld();
    private final BlockPos pos = new BlockPos(7, 223, 7);

    CompatLogSystemsTest(PhaseOneTest rules) {
        this.rules = rules;
    }

    void run() throws Exception {
        motion();
        suppression();
        packets();
        Bukkit.getLogger().info("[LOG-SYSTEMS] PASS NBT momentum, tracking, overflow, collision equivalence, chained updates, suppression and chunk packets");
    }

    private void motion() throws Exception {
        var item = new ItemEntity(level, 7.5, 219.0, 7.5, new ItemStack(Items.STONE));
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        item.saveWithoutId(output);
        var speed = new Vec3(10.0, -12.5, 10.5);
        output.store("Motion", Vec3.CODEC, speed);
        rules.set("entityMomentumLoss", true);
        item.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        check(item.getDeltaMovement().equals(new Vec3(10.0, 0, 0)), "motion clamp");
        rules.set("entityMomentumLoss", false);
        item.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        check(item.getDeltaMovement().equals(speed), "unclamped motion");
        rules.set("entityMomentumLoss", true);

        rules.set("entityTrackerDistance", 13);
        rules.set("entityTrackerInterval", 3);
        check(item.getType().clientTrackingRange() == 13 && item.getType().updateInterval() == 3
                && org.spigotmc.TrackingRange.getEntityTrackingRange(item, 13 << 4) == (13 << 4), "Spigot tracking override");
        rules.set("entityTrackerDistance", -1);
        rules.set("entityTrackerInterval", -1);
        rules.set("entityChunkSectionIndexXOverflowFix", true);
        var method = EntitySectionStorage.class.getDeclaredMethod("carpetSafeSubset", LongSortedSet.class, long.class, long.class);
        method.setAccessible(true);
        var keys = new LongAVLTreeSet(new long[]{-1, Long.MAX_VALUE - 1, Long.MAX_VALUE});
        LongSortedSet result = (LongSortedSet) method.invoke(null, keys, Long.MAX_VALUE - 1, Long.MIN_VALUE);
        check(result.size() == 2 && result.lastLong() == Long.MAX_VALUE, "inclusive overflow boundary");

        var state = level.getBlockState(pos);
        var movement = new Vec3(8, 10, 8);
        var box = new AABB(7.25, 219, 7.25, 7.75, 219.5, 7.75);
        try {
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            rules.set("optimizedFastEntityMovement", false);
            var vanilla = Entity.collideBoundingBox(item, movement, box, level, List.of());
            rules.set("optimizedFastEntityMovement", true);
            check(TisFastEntityMovement.enabled(movement) && vanilla.y == 3.5
                && vanilla.equals(Entity.collideBoundingBox(item, movement, box, level, List.of())), "axis expansion collision");
        } finally {
            level.setBlock(pos, state, Block.UPDATE_CLIENTS);
            rules.set("optimizedFastEntityMovement", false);
        }
        var boat = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
        check(boat != null, "boat creation");
        try {
            boat.snapTo(7.5, 219, 7.5, 0, 0);
            check(level.addFreshEntity(boat), "boat registration");
            rules.set("optimizedHardHitBoxEntityCollision", true);
            List<AABB> expected = new ArrayList<>();
            CollisionUtil.getEntityHardCollisions(level, item, box, expected, 0, null);
            List<AABB> actual = new ArrayList<>();
            TisFastEntityMovement.hardCollisions(item, box, actual);
            check(!expected.isEmpty() && expected.equals(actual), "Moonrise hard-collider list");
        } finally {
            boat.discard();
            rules.set("optimizedHardHitBoxEntityCollision", false);
        }
    }

    private void suppression() throws Exception {
        var updater = new CollectingNeighborUpdater(level, 100);
        var count = CollectingNeighborUpdater.class.getDeclaredField("count");
        count.setAccessible(true);
        rules.set("maxChainUpdateDepth", 12);
        updater.carpetSuppressAfter(0);
        check(count.getInt(updater) == 0, "idle update counter must stay idle");
        count.setInt(updater, 2);
        updater.carpetSuppressAfter(3);
        check(count.getInt(updater) == 9, "barrier remaining updates");
        updater.carpetSuppressAfter(0);
        check(count.getInt(updater) == 12, "update skipper");
        rules.set("maxChainUpdateDepth", -1);
        rules.set("simpleUpdateSkipper", true);
        check(CarpetUpdateSuppression.ignoreUpwards(), "simple update skipper");
        rules.set("simpleUpdateSkipper", false);
        rules.set("dustTrapdoorReintroduced", true);
        check(CarpetUpdateSuppression.ignoreUpwards(), "trapdoor update mode");
        rules.set("dustTrapdoorReintroduced", false);
        rules.set("CCEUpdateSuppression", "true");
        check(OrgUpdateSuppression.namedSuppressor("更新抑制器") && OrgUpdateSuppression.namedSuppressor("UpdateSuppression")
                && !OrgUpdateSuppression.namedSuppressor("untouched"), "named shulker");
        rules.set("CCEUpdateSuppression", "false");

        rules.set("amsUpdateSuppressionCrashFix", "silence");
        rules.set("updateSuppressionSimulator", "IllegalArgumentException");
        try {
            TisSimulationRules.suppress(level, pos);
            throw new AssertionError("missing suppression");
        } catch (UpdateSuppressionException simulated) {
            check(simulated.getCause() instanceof IllegalArgumentException, "simulated cause");
            simulated.provideBlock(level, pos.below(), Blocks.STONE);
            check(simulated.getMessage().contains("y:223") && simulated.getMessage().contains("STONE"), "origin and source");
        } finally {
            rules.set("updateSuppressionSimulator", "false");
        }
        rules.set("customBlockUpdateSuppressor", "minecraft:stone");
        try {
            Blocks.DIRT.defaultBlockState().handleNeighborChanged(level, pos, Blocks.AIR, null, false);
            Blocks.STONE.defaultBlockState().handleNeighborChanged(level, pos, Blocks.AIR, null, false);
            throw new AssertionError("missing custom suppressor");
        } catch (UpdateSuppressionException suppressed) {
            check(suppressed.getCause().getMessage().contains("AMS"), "custom cause");
        } finally {
            rules.set("customBlockUpdateSuppressor", "none");
            rules.set("amsUpdateSuppressionCrashFix", "false");
        }
    }

    private ServerPlayer receiver(String name, List<Packet<?>> sink) {
        var profile = new GameProfile(UUID.randomUUID(), name);
        var player = new ServerPlayer(server, level, profile, ClientInformation.createDefault());
        new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND) {
            @Override public boolean isConnected() { return true; }
            @Override public boolean isMemoryConnection() { return false; }
        }, player, CommonListenerCookie.createInitial(profile, false)) {
            @Override public boolean hasClientLoaded() { return true; }
            @Override public void send(Packet<?> packet, ChannelFutureListener listener) { sink.add(packet); }
        };
        return player;
    }

    private void packets() throws Exception {
        boolean antiXray = Boolean.getBoolean("carpet.log.antixray");
        var chunk = new LevelChunk(level, net.minecraft.world.level.ChunkPos.containing(pos));
        var section = chunk.getSection(0);
        for (int x = 6; x <= 10; ++x) for (int y = 6; y <= 10; ++y) for (int z = 6; z <= 10; ++z) {
            section.setBlockState(x, y, z, Blocks.STONE.defaultBlockState());
        }
        section.setBlockState(8, 8, 8, Blocks.DIAMOND_ORE.defaultBlockState());
        var holder = new ChunkHolder(chunk.getPos(), 0, level, level.getLightEngine(), null, null) {
            @Override public LevelChunk getChunkToSend() { return chunk; }
        };
        var normal = new ArrayList<Packet<?>>();
        var bypass = new ArrayList<Packet<?>>();
        var guest = receiver("LogNormal", normal);
        var staff = receiver("LogStaff", bypass);
        var plugin = JavaPlugin.getProvidingPlugin(CompatLogTest.class);
        var grant = staff.getBukkitEntity().addAttachment(plugin, "paper.antixray.bypass", true);
        try {
            holder.moonrise$addReceivedChunk(guest);
            holder.moonrise$addReceivedChunk(staff);
            normal.clear();
            bypass.clear();
            rules.set("chunkUpdatePacketThreshold", 64);
            for (int i = 0; i < 72; i++) holder.blockChanged(new BlockPos(i % 12, level.getMinY() + 3, i / 12));
            holder.broadcastChanges(chunk);
            check(normal.size() == 1 && normal.getFirst() instanceof ClientboundSectionBlocksUpdatePacket, "default delta");
            normal.clear();
            bypass.clear();
            rules.set("chunkUpdatePacketThreshold", 2);
            holder.blockChanged(pos);
            holder.blockChanged(pos);
            holder.broadcastChanges(chunk);
            check(normal.size() == 1 && normal.getFirst() instanceof net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket,
                    "deduplicate positions");
            normal.clear();
            bypass.clear();
            holder.blockChanged(pos);
            holder.blockChanged(pos.below(16));
            holder.broadcastChanges(chunk);
            check(!holder.hasChangesToBroadcast() && normal.size() == 1 && bypass.size() == 1, "cross-section threshold and drain");
            var normalPacket = (ClientboundLevelChunkWithLightPacket) normal.getFirst();
            var staffPacket = (ClientboundLevelChunkWithLightPacket) bypass.getFirst();
            if (antiXray) {
                check(level.chunkPacketBlockController.shouldModify(guest, chunk)
                        && !level.chunkPacketBlockController.shouldModify(staff, chunk), "anti-xray and bypass configuration");
                check(!ore(normalPacket) && ore(staffPacket), "per-recipient hidden and visible ore bytes");
                Bukkit.getLogger().info("[LOG-SYSTEMS] PASS anti-xray recipient and bypass packet section decoding");
            } else if (!level.paperConfig().anticheat.antiXray.enabled) {
                check(ore(normalPacket) && ore(staffPacket), "default packet decoding");
            }
            new CompatLogAdvancedTest(rules).run(guest, normal, pos);
        } finally {
            if (grant != null) grant.remove();
            PhaseTwoPlayer.remove(guest);
            PhaseTwoPlayer.remove(staff);
            rules.set("chunkUpdatePacketThreshold", 64);
        }
    }

    private boolean ore(ClientboundLevelChunkWithLightPacket packet) {
        long deadline = System.nanoTime() + 3_000_000_000L;
        while (!packet.isReady() && System.nanoTime() < deadline) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000L);
        check(packet.isReady(), "chunk packet obfuscation timeout");
        var decoded = new LevelChunkSection(level.palettedContainerFactory());
        var buffer = packet.chunkData().getReadBuffer();
        try {
            decoded.read(buffer);
            return decoded.getBlockState(8, 8, 8).is(Blocks.DIAMOND_ORE);
        } finally {
            buffer.release();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("[LOG-SYSTEMS] " + message);
    }
}
