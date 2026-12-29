// SPDX-License-Identifier: MIT
// Carpet Org Addition fake_player_pathfinder wire, c2142c213269f85fb1851263bf60f147849224a1.
package org.leavesmc.leaves.protocol;

import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.leavesmc.leaves.carpet.CarpetOrgFinder;
import org.leavesmc.leaves.protocol.core.ProtocolUtils;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class CarpetOrgHiddenPathProtocol {
    private static final Identifier CHANNEL = Identifier.fromNamespaceAndPath("carpet-org-addition", "fake_player_pathfinder");

    private CarpetOrgHiddenPathProtocol() {
    }

    static final String LOGGER = "fakePlayerPathfinding";

    static void registerLogger() {
        if (CarpetOrgFinder.hidden()) CarpetLoggerProtocol.registerLogger(LOGGER, "", List.of(), false);
    }

    public static void path(ServerPlayer bot, List<Vec3> nodes) {
        if (!CarpetLoggerProtocol.hasSubscribers(LOGGER) || !CarpetOrgFinder.hidden()) return;
        var server = bot.level().getServer();
        var data = new DiscardedPayload(CHANNEL, encode(bot.getId(), nodes));
        for (ServerPlayer viewer : server.getPlayerList().realPlayers) {
            if (!viewer.hasDisconnected() && !viewer.isRemoved() && viewer.getBukkitEntity().canSee(bot.getBukkitEntity())
                    && CarpetLoggerProtocol.subscriptions(viewer.getScoreboardName()).containsKey(LOGGER)) {
                ProtocolUtils.sendPayloadPacket(viewer, data);
            }
        }
    }

    static void unsubscribed(ServerPlayer viewer) {
        if (!viewer.hasDisconnected() && !viewer.isRemoved()) {
            ProtocolUtils.sendPayloadPacket(viewer, new DiscardedPayload(CHANNEL, encode(-1, List.of())));
        }
    }

    static byte[] encode(int entityId, List<Vec3> nodes) {
        List<Vec3> compressed = compress(nodes);
        try {
            var bytes = new ByteArrayOutputStream();
            var output = new DataOutputStream(bytes);
            output.writeInt(entityId);
            output.writeInt(compressed.size());
            for (Vec3 node : compressed) {
                output.writeDouble(node.x);
                output.writeDouble(node.y);
                output.writeDouble(node.z);
            }
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static List<Vec3> compress(List<Vec3> nodes) {
        if (nodes.isEmpty()) return List.of();
        var result = new ArrayList<Vec3>();
        int start = 0;
        result.add(nodes.getFirst());
        for (int i = 1; i < nodes.size() - 1; i++) {
            Vec3 a = nodes.get(start), b = nodes.get(i), c = nodes.get(i + 1);
            Vec3 cross = b.subtract(a).cross(c.subtract(a));
            if (Math.abs(cross.x) < 1e-9 && Math.abs(cross.y) < 1e-9 && Math.abs(cross.z) < 1e-9
                    && inRange(a.x, c.x, b.x) && inRange(a.y, c.y, b.y) && inRange(a.z, c.z, b.z)) continue;
            result.add(b);
            start = i;
        }
        result.add(nodes.getLast());
        return result;
    }

    private static boolean inRange(double a, double b, double value) {
        return a >= value && value >= b || a <= value && value <= b;
    }
}
