package org.leavesmc.leaves.protocol;

import org.leavesmc.leaves.carpet.CarpetOrgFinderByName;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import org.leavesmc.leaves.protocol.core.LeavesProtocol;
import org.leavesmc.leaves.protocol.core.ProtocolHandler;

@LeavesProtocol.Register(namespace = "carpet-org-addition")
public final class CarpetOrgFinderProtocol implements LeavesProtocol {
    static final String CHANNEL = "carpet-org-addition:object_search_task";

    @Override
    public boolean isActive() {
        return org.leavesmc.leaves.LeavesConfig.protocol.leavesCarpetSupport;
    }

    @ProtocolHandler.BytebufReceiver(key = CHANNEL)
    public static boolean receive(ServerPlayer player, FriendlyByteBuf buffer) {
        return CarpetOrgFinderByName.receive(player, buffer);
    }
}
