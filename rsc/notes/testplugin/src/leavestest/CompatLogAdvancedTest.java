package leavestest;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.commands.arguments.ArgumentSignatures;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundTagQueryPacket;
import net.minecraft.network.protocol.game.ServerboundBlockEntityTagQueryPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundEntityTagQueryPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.TickThrottler;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.redstone.CollectingNeighborUpdater;
import net.minecraft.world.level.redstone.InstantNeighborUpdater;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.tis.TisStackTraces;

import java.time.Instant;
import java.util.BitSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual packet codecs, server handlers and native lighting queues on the disposable Phase 2 server. */
final class CompatLogAdvancedTest {
    private final PhaseOneTest rules;

    CompatLogAdvancedTest(PhaseOneTest rules) {
        this.rules = rules;
    }

    void run(ServerPlayer player, List<Packet<?>> sink, BlockPos pos) throws Exception {
        var level = player.level();
        codecs();
        new CompatLogAccessTest(rules).run(player, sink);
        new CompatLogMovementTest(rules).run(player, pos);
        player(player, sink, pos);
        updates(level, pos);
        lighting(level, pos);
        Bukkit.getLogger().info("[LOG-ADVANCED] PASS live chat codecs, spam counters, debug NBT, respawn, creative removal, updates and lighting");
    }

    private void codecs() throws Exception {
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            String longMessage = "球".repeat(32_000);
            var seen = new LastSeenMessages.Update(0, new BitSet(), (byte) 0);
            rules.set("chatMessageLengthLimitUnlocked", true);
            ServerboundChatPacket.STREAM_CODEC.encode(bytes,
                    new ServerboundChatPacket(longMessage, Instant.now(), 0, Optional.empty(), seen));
            check(ServerboundChatPacket.STREAM_CODEC.decode(bytes).message().equals(longMessage), "32k chat");
            bytes.clear();
            ServerboundChatCommandSignedPacket.STREAM_CODEC.encode(bytes, new ServerboundChatCommandSignedPacket(
                    longMessage, Instant.now(), 0, ArgumentSignatures.EMPTY, seen));
            check(ServerboundChatCommandSignedPacket.STREAM_CODEC.decode(bytes).command().equals(longMessage), "32k command");
            bytes.clear();
            ServerboundChatCommandPacket.STREAM_CODEC.encode(bytes, new ServerboundChatCommandPacket(longMessage));
            check(ServerboundChatCommandPacket.STREAM_CODEC.decode(bytes).command().equals(longMessage), "32k plain command");
            rules.set("chatMessageLengthLimitUnlocked", false);
            bytes.clear();
            bytes.writeUtf("x".repeat(257));
            try {
                ServerboundChatPacket.STREAM_CODEC.decode(bytes);
                throw new AssertionError("chat length limit not restored");
            } catch (DecoderException expected) {
                // The stream codec is static. Its bound must be resolved per packet.
            }
        } finally {
            bytes.release();
            rules.set("chatMessageLengthLimitUnlocked", false);
        }

        var cause = new IllegalStateException();
        cause.setStackTrace(new StackTraceElement[]{new StackTraceElement("loader", "mod", "1", "Probe", "test", "Probe.java", 9)});
        TisStackTraces.rebuildCauseChain(new RuntimeException(cause));
        var frame = cause.getStackTrace()[0];
        check("Probe".equals(frame.getClassName()) && frame.getLineNumber() == 9 && frame.getModuleName() == null, "stack frame");
    }

    private void player(ServerPlayer player, List<Packet<?>> sink, BlockPos pos) throws Exception {
        var level = player.level();
        var before = level.getBlockState(pos);
        var stand = EntityTypes.ARMOR_STAND.create(level, EntitySpawnReason.COMMAND);
        check(stand != null, "armor stand");
        try {
            var throttle = new TickThrottler(2, 1000);
            var spam = ServerGamePacketListenerImpl.class.getDeclaredMethod("detectRateSpam", TickThrottler.class, String.class);
            var count = TickThrottler.class.getDeclaredField("count");
            spam.setAccessible(true);
            count.setAccessible(true);
            rules.set("antiSpamDisabled", true);
            spam.invoke(player.connection, throttle, "test");
            check(((AtomicInteger) count.get(throttle)).get() == 0, "spam counter disabled");
            rules.set("antiSpamDisabled", false);
            spam.invoke(player.connection, throttle, "test");
            if (!org.leavesmc.leaves.LeavesConfig.modify.disablePacketLimit) {
                check(((AtomicInteger) count.get(throttle)).get() == 2, "spam counter restored");
            }

            rules.set("clientSettingsLostOnRespawnFix", true);
            var cached = player.clientInformation();
            player.updateOptionsNoEvents(cached);
            player.setMainArm(cached.mainHand() == HumanoidArm.RIGHT ? HumanoidArm.LEFT : HumanoidArm.RIGHT);
            player.restoreFrom(player, false);
            check(player.getMainArm() == cached.mainHand(), "restored hand");

            level.setBlock(pos, Blocks.CHEST.defaultBlockState(), Block.UPDATE_CLIENTS);
            stand.snapTo(7.5, 224.0, 7.5, 0, 0);
            check(level.addFreshEntity(stand), "live entity");
            var blockQuery = new ServerboundBlockEntityTagQueryPacket(81, pos);
            var entityQuery = new ServerboundEntityTagQueryPacket(82, stand.getId());
            sink.clear();
            rules.set("debugNbtQueryNoPermission", false);
            player.connection.handleBlockEntityTagQuery(blockQuery);
            player.connection.handleEntityTagQuery(entityQuery);
            check(sink.stream().noneMatch(ClientboundTagQueryPacket.class::isInstance), "debug disabled");
            rules.set("debugNbtQueryNoPermission", true);
            player.connection.handleBlockEntityTagQuery(blockQuery);
            player.connection.handleEntityTagQuery(entityQuery);
            for (int id : new int[]{81, 82}) {
                check(sink.stream().anyMatch(p -> p instanceof ClientboundTagQueryPacket reply && reply.getTransactionId() == id
                        && reply.getTag() != null), "debug NBT " + id);
            }

            player.snapTo(7.5, 224.0, 8.5, 0, 0);
            player.setGameMode(GameType.CREATIVE);
            rules.set("creativeHitRemoveEntity", true);
            player.attack(stand);
            check(stand.isRemoved() && !player.isRemoved(), "creative hit removal");
        } finally {
            if (!stand.isRemoved()) stand.discard();
            level.setBlock(pos, before, Block.UPDATE_CLIENTS);
            rules.set("clientSettingsLostOnRespawnFix", false);
            rules.set("debugNbtQueryNoPermission", false);
            rules.set("creativeHitRemoveEntity", false);
            rules.set("antiSpamDisabled", false);
        }
    }

    private void updates(ServerLevel level, BlockPos pos) throws Exception {
        try {
            rules.set("customBlockUpdateSuppressor", "minecraft:stone");
            rules.set("amsUpdateSuppressionCrashFix", "silence");
            rules.set("totallyNoBlockUpdate", true);
            for (var updater : List.of(new CollectingNeighborUpdater(level, 1024), new InstantNeighborUpdater(level))) {
                updater.neighborChanged(Blocks.STONE.defaultBlockState(), pos, Blocks.DIRT, null, false);
            }
            rules.set("poiUpdates", false);
            level.updatePOIOnBlockStateChange(pos, Blocks.AIR.defaultBlockState(), Blocks.BELL.defaultBlockState());
            check(!level.getPoiManager().existsAtPosition(PoiTypes.MEETING, pos), "POI registration disabled");
        } finally {
            rules.set("customBlockUpdateSuppressor", "none");
            rules.set("amsUpdateSuppressionCrashFix", "false");
            rules.set("totallyNoBlockUpdate", false);
            rules.set("poiUpdates", true);
        }
    }

    private void lighting(ServerLevel level, BlockPos pos) throws Exception {
        var light = level.getChunkSource().getLightEngine();
        var queue = light.starlight$getLightEngine().getServerLightQueue();
        try {
            rules.set("lightUpdates", "on");
            rules.set("synchronizedLightThread", true);
            light.carpetWaitForPendingTasks();
            rules.set("synchronizedLightThread", false);
            rules.set("lightUpdates", "suppressed");
            light.checkBlock(pos);
            var pending = queue.carpetSnapshotPendingTasks();
            check(queue.carpetPaused() && !pending.getAsBoolean(), "paused pending light");
            rules.set("lightUpdates", "off");
            check(queue.queueBlockChange(pos.above()) == null, "off rejects new light");
            rules.set("lightUpdates", "ignored");
            check(queue.queueBlockChange(pos.above()) == null, "ignore new block light");
            rules.set("synchronizedLightThread", true);
            light.carpetWaitForPendingTasks();
            check(!queue.carpetPaused() && pending.getAsBoolean(), "deferred light completion");
        } finally {
            rules.set("lightUpdates", "on");
            rules.set("synchronizedLightThread", false);
            light.carpetWaitForPendingTasks();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("[LOG-ADVANCED] " + message);
    }
}
