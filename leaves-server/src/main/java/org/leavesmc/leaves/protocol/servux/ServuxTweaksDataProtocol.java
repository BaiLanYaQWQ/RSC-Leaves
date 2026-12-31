package org.leavesmc.leaves.protocol.servux;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.Container;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.protocol.core.LeavesCustomPayload;
import org.leavesmc.leaves.protocol.core.LeavesProtocol;
import org.leavesmc.leaves.protocol.core.ProtocolHandler;
import org.leavesmc.leaves.protocol.core.ProtocolUtils;
import org.leavesmc.leaves.protocol.servux.ServuxEntityDataProtocol.EntityDataPayloadType;
import org.leavesmc.leaves.util.TagFactory;
import org.leavesmc.leaves.util.TagUtil;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import static org.leavesmc.leaves.protocol.servux.ServuxEntityDataProtocol.EntityDataPayloadType.*;

/** Tweakeroo's Servux v2 inventory preview. Registration is independent of MiniHUD's entity_data. */
@LeavesProtocol.Register(namespace = "servux")
public final class ServuxTweaksDataProtocol implements LeavesProtocol {
    private static final int VERSION = 2;
    private static final Set<ServerGamePacketListenerImpl> REGISTERED = Collections.newSetFromMap(new WeakHashMap<>());

    @Override
    public boolean isActive() {
        return LeavesConfig.protocol.servux.tweaksDataProtocol;
    }

    @ProtocolHandler.PlayerLeave
    public static void leave(ServerPlayer player) {
        REGISTERED.remove(player.connection);
    }

    @ProtocolHandler.PayloadReceiver(payload = TweaksDataPayload.class)
    public static void receive(ServerPlayer player, TweaksDataPayload packet) {
        MinecraftServer server = MinecraftServer.getServer();
        if (!server.isSameThread()) {
            server.execute(() -> receive(player, packet));
            return;
        }
        if (player.hasDisconnected() || player.connection.player != player) return;
        var config = LeavesConfig.protocol.servux;
        if (!config.tweaksDataProtocol || packet.packetType == PACKET_C2S_UNREGISTER_REPLY
                || !player.permissions().hasPermission(new Permission.HasCommandLevel(PermissionLevel.byId(config.tweaksPermissionLevel)))) {
            leave(player);
            return;
        }
        if (packet.packetType == PACKET_C2S_METADATA_REQUEST) {
            if (packet.nbt.getIntOr("version", -1) < VERSION) {
                leave(player);
                return;
            }
            REGISTERED.add(player.connection);
            var tag = new CompoundTag();
            tag.putString("name", TweaksDataPayload.CHANNEL.getPath());
            tag.putString("id", TweaksDataPayload.CHANNEL.toString());
            tag.putInt("version", VERSION);
            tag.putString("servux", ServuxProtocol.SERVUX_STRING);
            ProtocolUtils.sendPayloadPacket(player, new TweaksDataPayload(PACKET_S2C_METADATA, BlockPos.ZERO, -1, tag));
        } else if (REGISTERED.contains(player.connection)) {
            if (packet.packetType == PACKET_C2S_BLOCK_ENTITY_REQUEST) previewBlock(player, packet.pos);
            if (packet.packetType == PACKET_C2S_ENTITY_REQUEST) previewEntity(player, packet.entityId);
        }
    }

    private static void previewBlock(ServerPlayer player, BlockPos pos) {
        if (!player.isWithinBlockInteractionRange(pos, 32) || !player.level().hasChunkAt(pos)) return;
        BlockEntity block = player.level().getBlockEntity(pos);
        if (!(block instanceof Container || block instanceof EnderChestBlockEntity || block instanceof CampfireBlockEntity)) return;
        if (block instanceof BaseContainerBlockEntity container && !container.lockKey.canUnlock(player, player.getMainHandItem())) return;
        // The client requests both halves of a double chest separately. Keep their local slot numbers.
        CompoundTag tag = block.saveWithFullMetadata(player.registryAccess());
        ProtocolUtils.sendPayloadPacket(player, new TweaksDataPayload(PACKET_S2C_BLOCK_NBT_RESPONSE_SIMPLE, pos, -1, tag));
    }

    private static void previewEntity(ServerPlayer player, int entityId) {
        Entity entity = player.level().getEntity(entityId);
        if (!(entity instanceof LivingEntity || entity instanceof Container) || !player.isWithinEntityInteractionRange(entity, 32)) return;
        // Looking at an ender chest requests the viewer's own player entity.
        CompoundTag tag;
        if (entity instanceof Player target) {
            if (target != player && !player.getBukkitEntity().isOp()) return;
            // Keep unrelated player data (including plugin data) off the wire.
            var output = TagFactory.output();
            target.getInventory().save(output.list("Inventory", ItemStackWithSlot.CODEC));
            target.getEnderChestInventory().storeAsSlots(output.list("EnderItems", ItemStackWithSlot.CODEC));
            output.putInt("SelectedItemSlot", target.getInventory().getSelectedSlot());
            tag = output.buildResult();
        } else {
            tag = TagUtil.saveEntityWithoutId(entity);
        }
        tag.putString("id", EntityType.getKey(entity.getType()).toString());
        ProtocolUtils.sendPayloadPacket(player, new TweaksDataPayload(PACKET_S2C_ENTITY_NBT_RESPONSE_SIMPLE, BlockPos.ZERO, entityId, tag));
    }

    public record TweaksDataPayload(EntityDataPayloadType packetType, BlockPos pos, int entityId, CompoundTag nbt) implements LeavesCustomPayload {
        @ID
        public static final Identifier CHANNEL = ServuxProtocol.id("tweaks_data");

        // Metadata uses network NBT. Only the server's inventory replies use length-prefixed gzip.
        @Codec
        public static final StreamCodec<FriendlyByteBuf, TweaksDataPayload> CODEC = StreamCodec.of(
            (buf, packet) -> {
                buf.writeVarInt(packet.packetType.type);
                switch (packet.packetType) {
                    case PACKET_S2C_METADATA -> buf.writeNbt(packet.nbt);
                    case PACKET_S2C_BLOCK_NBT_RESPONSE_SIMPLE -> {
                        buf.writeBlockPos(packet.pos);
                        ServuxDataByteBuf.write(buf, packet.nbt);
                    }
                    case PACKET_S2C_ENTITY_NBT_RESPONSE_SIMPLE -> {
                        buf.writeVarInt(packet.entityId);
                        ServuxDataByteBuf.write(buf, packet.nbt);
                    }
                    default -> throw new IllegalArgumentException("Unexpected outgoing Servux preview packet");
                }
            },
            buf -> {
                var type = EntityDataPayloadType.fromId(buf.readVarInt());
                if (type == PACKET_C2S_METADATA_REQUEST) {
                    var tag = buf.readNbt();
                    return new TweaksDataPayload(type, BlockPos.ZERO, -1, tag == null ? new CompoundTag() : tag);
                }
                if (type == PACKET_C2S_BLOCK_ENTITY_REQUEST) return new TweaksDataPayload(type, buf.readBlockPos(), -1, new CompoundTag());
                if (type == PACKET_C2S_ENTITY_REQUEST) return new TweaksDataPayload(type, BlockPos.ZERO, buf.readVarInt(), new CompoundTag());
                // Unregister can carry compressed EmptyData. Never inflate unsolicited uploads.
                buf.skipBytes(buf.readableBytes());
                return new TweaksDataPayload(type, BlockPos.ZERO, -1, new CompoundTag());
            }
        );
    }
}
