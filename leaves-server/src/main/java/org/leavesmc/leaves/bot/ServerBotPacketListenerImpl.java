package org.leavesmc.leaves.bot;

import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.leavesmc.leaves.carpet.tis.TisPossession;

public class ServerBotPacketListenerImpl extends ServerGamePacketListenerImpl {

    public ServerBotPacketListenerImpl(MinecraftServer server, ServerBot bot) {
        super(server, bot.isCarpetBot() ? new BotConnection() : BotConnection.INSTANCE, bot, CommonListenerCookie.createInitial(bot.gameProfile, false));
        if (bot.isCarpetBot()) ((BotConnection) this.connection).bind(this);
    }

    @Override
    public void send(@NotNull Packet<?> packet, @Nullable ChannelFutureListener listener) {
        if (this.connection.tisPossession != null) this.connection.send(packet, listener);
    }

    @Override
    public void disconnect(@NotNull DisconnectionDetails disconnectionInfo) {
    }

    @Override
    public boolean isAcceptingMessages() {
        return true;
    }

    @Override
    public void tick() {
        if (TisPossession.controlled(this.player)) super.tick();
    }

    @Override
    public boolean hasClientLoaded() {
        return !TisPossession.controlled(this.player) || super.hasClientLoaded();
    }

    public static class BotConnection extends Connection {

        private static final BotConnection INSTANCE = new BotConnection();

        public BotConnection() {
            super(PacketFlow.SERVERBOUND);
        }

        private void bind(ServerBotPacketListenerImpl listener) {
            this.packetListener = listener;
        }

        @Override
        public void tick() {
        }

        @Override
        public void flushChannel() {
            // Bot connections do not have a physical channel.
        }

        @Override
        public boolean isConnected() {
            return true;
        }

        @Override
        public boolean isConnecting() {
            return false;
        }

        @Override
        public boolean isMemoryConnection() {
            return false;
        }

        @Override
        public void send(@NotNull Packet<?> packet, @javax.annotation.Nullable ChannelFutureListener channelFutureListener, boolean flag) {
            var session = this.tisPossession;
            if (session != null) session.send(this, packet, channelFutureListener, flag);
        }
    }
}
