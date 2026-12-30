// SPDX-License-Identifier: LGPL-3.0-or-later
package org.leavesmc.leaves.carpet;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.ams.AmsTranslations;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

public final class CarpetAmsPlayer {
    private CarpetAmsPlayer() {}

    public static String controlledAttribute(Holder<Attribute> attribute) {
        if (attribute.equals(Attributes.BLOCK_INTERACTION_RANGE) && GeneralCompatConfig.maxPlayerBlockInteractionRange != -1.0D)
            return "maxPlayerBlockInteractionRange";
        if (attribute.equals(Attributes.ENTITY_INTERACTION_RANGE) && GeneralCompatConfig.maxPlayerEntityInteractionRange != -1.0D)
            return "maxPlayerEntityInteractionRange";
        return null;
    }

    public static void deathLocation(ServerPlayer player) {
        var message = deathMessage(player);
        if (message != null) player.level().getServer().getPlayerList().broadcastSystemMessage(message, false);
    }

    public static Component deathMessage(ServerPlayer player) {
        if (player instanceof ServerBot bot && !bot.isCarpetBot()) return null;
        final String mode = GeneralCompatConfig.sendPlayerDeathLocation;
        final boolean fake = player instanceof ServerBot bot && bot.isCarpetBot();
        if (!(mode.equals("all") || mode.equalsIgnoreCase(fake ? "fakePlayerOnly" : "realPlayerOnly"))) {
            return null;
        }
        final BlockPos pos = player.blockPosition();
        final String coordinates = pos.getX() + " " + pos.getY() + " " + pos.getZ();
        final MutableComponent message = Component.literal(player.getName().getString()
                + " " + AmsTranslations.server("rule.sendPlayerDeathLocation.location").getString() + " @ " + player.level().dimension().identifier()
                + " -> [ " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + " ]").withStyle(ChatFormatting.RED);
        message.append(Component.literal(" [C]").withStyle(style -> style.withColor(ChatFormatting.GREEN).withBold(true)
                .withClickEvent(new ClickEvent.CopyToClipboard(coordinates))
                .withHoverEvent(new HoverEvent.ShowText(AmsTranslations.server("rule.sendPlayerDeathLocation.copy").withStyle(ChatFormatting.YELLOW)))));
        message.append(Component.literal(" [+H]").withStyle(style -> style.withColor(ChatFormatting.YELLOW).withBold(true)
                .withClickEvent(new ClickEvent.RunCommand("/coordCompass set " + coordinates))
                .withHoverEvent(new HoverEvent.ShowText(AmsTranslations.server("fuzz.command.highlightCoordButtonHoverText").withStyle(ChatFormatting.YELLOW)))));
        return message;
    }
}
