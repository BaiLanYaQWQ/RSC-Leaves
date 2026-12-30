package leavestest;

import io.netty.channel.ChannelFutureListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EntityBasedExplosionDamageCalculator;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.tis.TisMicroTiming;
import org.leavesmc.leaves.carpet.tis.TisProjectileVisualizer;
import org.leavesmc.leaves.protocol.CarpetLoggerProtocol;

/** Drive game hooks and check their output on a disposable player's native packet listener. */
final class CompatRuleTisEffectsTest {
    private final ServerPlayer player;
    private final ServerLevel level;
    private final BiConsumer<String, Object> rule;
    private final List<String> messages = new ArrayList<>();

    CompatRuleTisEffectsTest(ServerPlayer player, BiConsumer<String, Object> rule) {
        this.player = player;
        this.level = player.level();
        this.rule = rule;
    }

    private static void check(boolean passed, String detail) {
        if (!passed) throw new AssertionError(detail);
    }

    void run() {
        var pos = new BlockPos(56, 155, 56);
        var chunks = level.getChunkSource();
        var chunk = ChunkPos.containing(pos);
        try {
            chunks.addTicketWithRadius(TicketType.PLUGIN, chunk, 2);
            chunks.runDistanceManagerUpdates();
            var deadline = System.nanoTime() + 5_000_000_000L;
            chunks.mainThreadProcessor.managedBlock(() -> level.shouldTickBlocksAt(pos) || System.nanoTime() >= deadline);
            check(level.shouldTickBlocksAt(pos), "TIS effects chunk unavailable");
            explosives(pos);
            logs(pos);
        } finally {
            chunks.removeTicketWithRadius(TicketType.PLUGIN, chunk, 2);
        }
    }

    private void explosives(BlockPos pos) {
        var center = Vec3.atCenterOf(pos);
        var tnt = new PrimedTnt(EntityTypes.TNT, level);
        tnt.setPos(center);
        var original = level.getBlockState(pos);
        try {
            rule.accept("optimizedTNT", true);
            // Radius 1 normally cannot pay stone's 1.89 cost. A fixed roll of 2.5 gives 2.2.
            rule.accept("tntRandomRange", 2.5);
            for (boolean priority : List.of(false, true, false)) {
                rule.accept("optimizedTNTHighPriority", priority);
                for (boolean reject : List.of(false, true)) {
                    var custom = new EntityBasedExplosionDamageCalculator(tnt) {
                        @Override public boolean shouldBlockExplode(Explosion blast, BlockGetter world, BlockPos block, BlockState state, float power) {
                            return !reject && super.shouldBlockExplode(blast, world, block, state, power);
                        }
                    };
                    level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                    int destroyed = new ServerExplosion(level, tnt, null, custom, center, 1, false, Explosion.BlockInteraction.DESTROY).explode();
                    boolean expected = priority && !reject;
                    check(destroyed == (expected ? 1 : 0) && level.getBlockState(pos).isAir() == expected,
                        "TNT priority=" + priority + " veto=" + reject + " destroyed=" + destroyed);
                }
            }
        } finally {
            level.setBlock(pos, original, Block.UPDATE_CLIENTS);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS optimized TNT priority changes custom-calculator blast damage while retaining its veto");
    }

    private void logs(BlockPos pos) {
        var original = player.connection;
        // Seed only this fixture's ephemeral subscriptions, avoiding a write to the UUID preferences file.
        try {
            var field = CarpetLoggerProtocol.class.getDeclaredField("SUBSCRIPTIONS");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            var sessions = (Map<java.util.UUID, Map<String, String>>) field.get(null);
            var initial = sessions.put(player.getUUID(), Map.of("microTiming", "all", "projectiles", "visualize"));
            try {
                new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND) {
                    @Override public boolean isConnected() { return true; }
                    @Override public boolean isMemoryConnection() { return false; }
                }, player, CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                    @Override public boolean hasClientLoaded() { return true; }
                    @Override public void send(Packet<?> packet, ChannelFutureListener listener) {
                        if (packet instanceof ClientboundSystemChatPacket chat) messages.add(chat.content().getString());
                    }
                };
                CarpetLoggerProtocol.onPlayerJoin(player);
                timing(pos);
                projectiles(pos);
            } finally {
                CarpetLoggerProtocol.onPlayerLeave(player);
                if (initial == null) sessions.remove(player.getUUID());
                else sessions.put(player.getUUID(), initial);
                player.connection = original;
            }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("TIS logger fixture", failure);
        }
    }

    private void timing(BlockPos pos) {
        var previous = level.getBlockState(pos);
        rule.accept("microTiming", true);
        rule.accept("microTimingTarget", "all");
        try {
            for (String mode : List.of("world_timer", "player_action", "world_timer")) {
                rule.accept("microTimingTickDivision", mode);
                messages.clear();
                level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                boolean world = mode.equals("world_timer");
                if (world) TisMicroTiming.endServerTick();
                else TisMicroTiming.timeBoundary(level);
                check(messages.isEmpty(), "timing flushed on wrong boundary " + mode + messages);
                if (world) TisMicroTiming.timeBoundary(level);
                else TisMicroTiming.endServerTick();
                check(messages.stream().filter(text -> text.contains("[GameTime ")).count() == 1
                    && messages.stream().anyMatch(text -> text.contains("block_replace") && text.contains("stone")),
                    "missing block replacement report " + mode + messages);
                level.setBlock(pos, previous, Block.UPDATE_CLIENTS);
                TisMicroTiming.timeBoundary(level);
                TisMicroTiming.endServerTick();
            }
        } finally {
            rule.accept("microTiming", false);
            level.setBlock(pos, previous, Block.UPDATE_CLIENTS);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS micro timing emits block replacements at the selected world timer or player action boundary");
    }

    private void projectiles(BlockPos pos) {
        var old = level.getBlockState(pos);
        var start = Vec3.atCenterOf(pos.above());
        try {
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            for (boolean enabled : List.of(false, true, false)) {
                rule.accept("visualizeProjectileLoggerEnabled", enabled);
                var snowball = new Snowball(level, start.x, start.y, start.z, new ItemStack(Items.SNOWBALL));
                snowball.setDeltaMovement(0, -1, 0);
                messages.clear();
                try {
                    check(level.addFreshEntity(snowball), "spawn projectile");
                    snowball.tick();
                    check(snowball.isRemoved(), "projectile must hit the stone");
                } finally {
                    if (!snowball.isRemoved()) snowball.discard();
                }
                // The visualizer queues spawns after projectile removal. Fence that queue before counting.
                var fence = new java.util.concurrent.CompletableFuture<Void>();
                level.getServer().scheduleOnMain(() -> fence.complete(null));
                level.getServer().managedBlock(fence::isDone);
                var markers = level.getEntitiesOfClass(Snowball.class, new AABB(pos).inflate(2), TisProjectileVisualizer::isVisualizer);
                String text = enabled ? "Visualized projectile trajectory: 1 ticks" : "Projectile visualization is disabled";
                check(messages.stream().anyMatch(message -> message.contains(text)), "trajectory feedback " + messages);
                check(markers.size() == (enabled ? 2 : 0), "trajectory markers " + enabled + ": " + markers.size());
                for (Snowball marker : markers) {
                    String tag = marker.getCustomName().getString();
                    check(tag.equals("0") || tag.equals("Hit"), "marker name " + tag);
                    var point = tag.equals("0") ? start : start.add(0, -.5, 0);
                    check(!marker.persist && marker.isNoGravity() && marker.isCustomNameVisible()
                        && marker.position().distanceToSqr(point) < 1.0e-8, "wrong marker " + tag + " " + marker.position());
                    var packets = new ArrayList<Packet<?>>();
                    marker.moonrise$getTrackedEntity().serverEntity.sendPairingData(player, packets::add);
                    check(packets.stream().anyMatch(p -> p instanceof ClientboundAddEntityPacket add && add.getId() == marker.getId()
                        && add.getType() == EntityTypes.SNOWBALL && new Vec3(add.getX(), add.getY(), add.getZ()).equals(point)), "marker spawn packet " + tag);
                }
                if (enabled) {
                    rule.accept("visualizeProjectileLoggerEnabled", false);
                    markers.forEach(Snowball::tick);
                    check(markers.stream().allMatch(Snowball::isRemoved), "disabled markers survived");
                }
            }
        } finally {
            TisProjectileVisualizer.clear();
            level.setBlock(pos, old, Block.UPDATE_CLIENTS);
        }
        Bukkit.getLogger().info("[ACTIONS] PASS projectile visualization feedback, start and Hit spawn packets and disabled marker cleanup");
    }
}
