// SPDX-License-Identifier: MIT
// Wire format from Carpet Org Addition 1c66fe69, copyright (c) 2024 fcsailboat.
package org.leavesmc.leaves.carpet;

import com.google.gson.JsonParser;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.util.LinkedHashSet;
import java.util.List;

public final class CarpetOrgFinderByName {
    private CarpetOrgFinderByName() {}

    record Request(String type, String name, int range, List<Identifier> ids) {
    }

    static Request decode(FriendlyByteBuf buffer) {
        try {
            if (buffer.readInt() != 1) return null;
            String type = buffer.readUtf(32);
            String field = switch (type) {
                case "item", "trade_item", "offline_player_item" -> "items";
                case "block" -> "blocks";
                case "trade_enchanted_book" -> "enchantments";
                default -> null;
            };
            if (field == null) return null;
            String name = buffer.readUtf(256);
            var data = JsonParser.parseString(buffer.readUtf(4096)).getAsJsonObject();
            if (buffer.isReadable()) return null;
            int range = type.equals("offline_player_item") ? 0 : data.get("range").getAsBigDecimal().intValueExact();
            var list = data.getAsJsonArray(field);
            if (range < 0 || range > 512 || list.isEmpty() || list.size() > 256) return null;
            var ids = new LinkedHashSet<Identifier>();
            for (var element : list) {
                if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
                Identifier id = Identifier.tryParse(element.getAsString());
                if (id == null) return null;
                ids.add(id);
            }
            return new Request(type, name, range, List.copyOf(ids));
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    public static boolean receive(ServerPlayer player, FriendlyByteBuf buffer) {
        Request request = decode(buffer);
        if (request == null) return true;
        var server = player.level().getServer();
        Runnable action = () -> {
            if (!org.leavesmc.leaves.LeavesConfig.protocol.leavesCarpetSupport) return;
            try {
                CarpetOrgFinder.searchByName(player, request);
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException | IllegalArgumentException invalid) {
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Invalid Finder request"));
            }
        };
        if (server.isSameThread()) action.run();
        else server.execute(action);
        return true;
    }
}
