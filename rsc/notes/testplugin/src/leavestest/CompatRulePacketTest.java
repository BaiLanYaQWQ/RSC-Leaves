package leavestest;

import io.netty.channel.ChannelFutureListener;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.SignedMessageChain;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.player.PlayerKickEvent;

/** Observe the actual audience and global events through the disposable player's packet listener. */
final class CompatRulePacketTest {
    private final ServerPlayer player;
    private final ServerLevel level;
    private final BiConsumer<String, Object> rule;
    private final List<Packet<?>> packets = new ArrayList<>();

    CompatRulePacketTest(ServerPlayer player, BiConsumer<String, Object> rule) {
        this.player = player;
        this.level = player.level();
        this.rule = rule;
    }

    void run() {
        var server = level.getServer();
        var listeners = server.getPlayerList().getPlayers();
        var original = player.connection;
        var start = player.position();
        var yaw = player.getYRot();
        var pitch = player.getXRot();
        var origin = new BlockPos(55, 48, 55);
        var chunks = level.getChunkSource();
        var chunk = ChunkPos.containing(origin);
        if (listeners.contains(player)) throw new AssertionError("expected a level-only test player");
        try {
            new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND) {
                @Override public boolean isConnected() { return true; }
                @Override public boolean isMemoryConnection() { return false; }
            }, player, CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                @Override public boolean hasClientLoaded() { return true; }
                @Override public void send(Packet<?> packet, ChannelFutureListener listener) { packets.add(packet); }
            };
            // The level owns the explosion audience. Block and global events also use the server list.
            listeners.add(player);
            chunks.addTicketWithRadius(TicketType.PLUGIN, chunk, 1);
            chunks.runDistanceManagerUpdates();
            var deadline = System.nanoTime() + 5_000_000_000L;
            chunks.mainThreadProcessor.managedBlock(() -> level.shouldTickBlocksAt(origin) || System.nanoTime() >= deadline);
            if (!level.shouldTickBlocksAt(origin)) throw new AssertionError("block event chunk did not start ticking");
            chatFeedback();
            ranges(origin);
            sounds(origin.above(40));
        } finally {
            listeners.remove(player);
            player.connection = original;
            player.snapTo(start, yaw, pitch);
            chunks.removeTicketWithRadius(TicketType.PLUGIN, chunk, 1);
            packets.clear();
        }
    }

    private void chatFeedback() {
        // Exercise post-validation diagnostics only. No signed chat enters the server.
        try {
            var failure = ServerGamePacketListenerImpl.class.getDeclaredMethod("handleMessageDecodeFailure",
                SignedMessageChain.DecodeException.class);
            failure.setAccessible(true);
            for (boolean quiet : List.of(false, true, false)) {
                rule.accept("yeetOutOfOrderChatKick", quiet);
                for (var cause : List.of(PlayerKickEvent.Cause.OUT_OF_ORDER_CHAT, PlayerKickEvent.Cause.UNKNOWN)) {
                    packets.clear();
                    var message = "Clock-test " + cause.name();
                    failure.invoke(player.connection, new SignedMessageChain.DecodeException(Component.literal(message), cause));
                    var feedback = packets.stream().filter(ClientboundSystemChatPacket.class::isInstance)
                        .map(ClientboundSystemChatPacket.class::cast).map(packet -> packet.content().getString()).toList();
                    var expected = quiet && cause == PlayerKickEvent.Cause.OUT_OF_ORDER_CHAT ? List.of() : List.of(message);
                    if (!feedback.equals(expected) || player.hasDisconnected())
                        throw new AssertionError("chat failure feedback quiet=" + quiet + " cause=" + cause + " got=" + feedback);
                }
            }
            Bukkit.getLogger().info("[ACTIONS] PASS out-of-order chat feedback, other errors and connection retention");
        } catch (ReflectiveOperationException problem) {
            throw new AssertionError(problem);
        }
    }

    private void ranges(BlockPos pos) {
        var old = level.getBlockState(pos);
        try {
            var flush = ServerLevel.class.getDeclaredMethod("runBlockEvents");
            flush.setAccessible(true);
            level.setBlock(pos, Blocks.CHEST.defaultBlockState(), Block.UPDATE_CLIENTS);
            // Use integer coordinates for both emitters, including a listener exactly on the boundary.
            record Ranges(double explosion, double block) {}
            for (var range : List.of(new Ranges(64, 64), new Ranges(8, 96), new Ranges(96, 8), new Ranges(0, 0), new Ranges(64, 64))) {
                rule.accept("explosionPacketRange", range.explosion());
                rule.accept("blockEventPacketRange", range.block());
                for (double distance : List.of(0.0, 7.5, 8.0, 64.0, 72.0, 96.0)) {
                    player.snapTo(pos.getX() + distance, pos.getY(), pos.getZ(), 0, 0);
                    packets.clear();
                    level.explode(null, pos.getX(), pos.getY(), pos.getZ(), 0.5F, Level.ExplosionInteraction.NONE);
                    level.blockEvent(pos, Blocks.CHEST, 1, 1);
                    flush.invoke(level);
                    long explosions = packets.stream().filter(p -> p instanceof ClientboundExplodePacket e
                        && e.center().equals(Vec3.atLowerCornerOf(pos))).count();
                    long events = packets.stream().filter(p -> p instanceof ClientboundBlockEventPacket e
                        && e.getBlock() == Blocks.CHEST && e.getPos().equals(pos) && e.getB0() == 1 && e.getB1() == 1).count();
                    if (explosions != (distance < range.explosion() ? 1 : 0) || events != (distance < range.block() ? 1 : 0))
                        throw new AssertionError(range + " distance=" + distance + " explosion=" + explosions + " block event=" + events);
                }
            }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("block event dispatch", failure);
        } finally {
            level.setBlock(pos, old, Block.UPDATE_CLIENTS);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS native explosion and chest event packet ranges, strict boundaries and zero radius");
    }

    private void sounds(BlockPos center) {
        var held = player.getMainHandItem();
        player.snapTo(Vec3.atCenterOf(center.east(18)));
        var boss = new WitherBoss(EntityTypes.WITHER, level) {
            void finishSpawn() { super.customServerAiStep(CompatRulePacketTest.this.level); }
        };
        boss.setPos(Vec3.atCenterOf(center));
        try {
            for (boolean disabled : List.of(false, true, false)) {
                rule.accept("witherSpawnedSoundDisabled", disabled);
                boss.setInvulnerableTicks(1);
                packets.clear();
                boss.finishSpawn();
                if (boss.getInvulnerableTicks() != 0 || packets.stream().noneMatch(ClientboundExplodePacket.class::isInstance))
                    throw new AssertionError("wither did not finish spawning with an explosion");
                sound(LevelEvent.SOUND_WITHER_BOSS_SPAWN, center, disabled);
                rule.accept("endPortalOpenedSoundDisabled", disabled);
                openPortal(center);
                sound(LevelEvent.SOUND_END_PORTAL_SPAWN, center, disabled);
            }
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, held);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS Wither spawn and End portal global sound packets, explosion and portal preserved");
    }

    private void sound(int type, BlockPos pos, boolean disabled) {
        var events = packets.stream().filter(ClientboundLevelEventPacket.class::isInstance)
            .map(ClientboundLevelEventPacket.class::cast).filter(event -> event.getType() == type).toList();
        if (events.size() != (disabled ? 0 : 1) || events.stream().anyMatch(event -> !event.isGlobalEvent() || !event.getPos().equals(pos)))
            throw new AssertionError("sound=" + type + " disabled=" + disabled + " packets=" + events.size());
    }

    private void openPortal(BlockPos center) {
        var frame = Blocks.END_PORTAL_FRAME.defaultBlockState().setValue(EndPortalFrameBlock.HAS_EYE, true);
        var last = center.north(2);
        try {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                for (int offset = -1; offset <= 1; offset++) {
                    var pos = center.relative(side, 2).relative(side.getClockWise(), offset);
                    level.setBlock(pos, frame.setValue(EndPortalFrameBlock.FACING, side.getOpposite())
                        .setValue(EndPortalFrameBlock.HAS_EYE, !pos.equals(last)), Block.UPDATE_CLIENTS);
                }
            }
            var eye = new ItemStack(Items.ENDER_EYE);
            player.setItemInHand(InteractionHand.MAIN_HAND, eye);
            var hit = new BlockHitResult(Vec3.atCenterOf(last), Direction.UP, last, false);
            packets.clear();
            var result = Items.ENDER_EYE.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
            if (!result.consumesAction() || !eye.isEmpty() || !level.getBlockState(center).is(Blocks.END_PORTAL))
                throw new AssertionError("twelve-eye End portal did not open");
        } finally {
            for (var pos : BlockPos.betweenClosed(center.offset(-2, 0, -2), center.offset(2, 0, 2)))
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }
}
