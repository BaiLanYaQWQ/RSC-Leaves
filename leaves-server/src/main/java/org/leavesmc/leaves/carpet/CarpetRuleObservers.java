package org.leavesmc.leaves.carpet;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import org.bukkit.Bukkit;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.carpet.ams.AmsTranslations;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisMicroTiming;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent;
import org.leavesmc.leaves.protocol.CarpetServerProtocol;

import java.util.Map;

import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.format;

final class CarpetRuleObservers {
    private CarpetRuleObservers() {}

    static void changed(Map<String, Object> previous, CarpetRuleChangeEvent.Cause cause) {
        changed(previous, cause, null);
    }

    static void changed(Map<String, Object> previous, CarpetRuleChangeEvent.Cause cause, @Nullable CommandSourceStack source) {
        if (previous.isEmpty()) return;
        var updates = new java.util.HashSet<>(previous.keySet());
        if (previous.containsKey("tickCommandCarpetfied")) updates.add("tickCommandPermission");
        if (previous.containsKey("defaultLoggers")) {
            org.leavesmc.leaves.protocol.CarpetLoggerProtocol.refreshConfiguredDefaults(false);
        }
        if (previous.containsKey("tiscmNetworkProtocol")) {
            org.leavesmc.leaves.protocol.tiscm.TISCMProtocol.ruleChanged();
        }
        if (previous.containsKey("microTiming")) {
            TisMicroTiming.enabledChanged(source);
        } else if (previous.containsKey("microTimingTarget") || previous.containsKey("microTimingDyeMarker")) {
            TisMicroTiming.ruleChanged();
        }
        if (previous.containsKey("microTimingTarget")) TisMicroTiming.targetChanged(source);
        if (previous.containsKey("largeEnderChest") && GeneralCompatConfig.largeEnderChest) {
            var server = MinecraftServer.getServer();
            String key = "observer.largeEnderChest.switch_tip";
            server.sendSystemMessage(AmsTranslations.server(key).withStyle(ChatFormatting.GREEN));
            for (var player : server.getPlayerList().getPlayers()) {
                if (!player.isRemoved()) player.sendSystemMessage(AmsTranslations.message(player.createCommandSourceStack(), key).withStyle(ChatFormatting.GREEN));
            }
        }
        if (previous.containsKey("commandTrackAI") && GeneralCompatConfig.commandTrackAI.equals("false")) {
            CarpetMobAI.resetTrackers();
        }
        if (previous.containsKey("stackableDiscounts")) {
            org.leavesmc.leaves.util.VillagerInfiniteDiscountHelper.carpet(GeneralCompatConfig.stackableDiscounts);
        }
        if (previous.containsKey("largeBarrel") || previous.containsKey("shulkerBoxStackable") || previous.containsKey("stackableShulkerBoxes")
                || previous.containsKey("hopperXpCounters") || previous.containsKey("hopperCounters")
                || previous.containsKey("hopperCountersUnlimitedSpeed") || previous.containsKey("hopperNoItemCost")
                || previous.containsKey("hopperSuctionDisabled")) CarpetCounterCommand.refresh();
        if (previous.containsKey("amsNetworkProtocol") && cause != CarpetRuleChangeEvent.Cause.RELOAD) {
            org.leavesmc.leaves.protocol.AmsNetworkProtocol.refreshSessions();
        }
        if (previous.containsKey("commandLocationTag") && !"false".equals(GeneralCompatConfig.commandLocationTag)) {
            org.leavesmc.leaves.carpet.ams.AmsLocationTags.rescan(MinecraftServer.getServer());
        }
        if (previous.containsKey("blockHardnessSyncProtocol") || previous.containsKey("commandCustomBlockHardness")) {
            org.leavesmc.leaves.protocol.AmsNetworkProtocol.syncHardness();
        }
        if (previous.containsKey("allowListingFakePlayers") || previous.containsKey("pingPlayerListLimit")
                || previous.containsKey("customMOTD")) {
            MinecraftServer.getServer().invalidateStatus();
        }
        CarpetServerProtocol.broadcast(updates);
        if (previous.containsKey("viewDistance") || previous.containsKey("simulationDistance")) {
            for (var level : MinecraftServer.getServer().getAllLevels()) {
                if (previous.containsKey("viewDistance")) {
                    int distance = GeneralCompatConfig.viewDistance;
                    level.getChunkSource().setViewDistance(distance >= 2 ? distance : level.spigotConfig.viewDistance);
                }
                if (previous.containsKey("simulationDistance")) {
                    int distance = GeneralCompatConfig.simulationDistance;
                    level.getChunkSource().setSimulationDistance(distance >= 2 ? distance : level.spigotConfig.simulationDistance);
                }
            }
        }
        if (updates.stream().anyMatch(name -> name.startsWith("command") || name.startsWith("playerCommand")
                || name.startsWith("tick") || name.endsWith("Permission") || name.endsWith("PermissionLevel")
                || name.equals("fakePlayerRemoteSpawning") || name.equals("opPlayerNoCheat")
                || name.equals("preventAdministratorCheat") || name.equals("ultraSecretSetting")
                || name.equals("fillCommandModeEnhance") || name.equals("hopperCounters") || name.equals("hopperXpCounters"))) {
            Bukkit.getOnlinePlayers().forEach(org.bukkit.entity.Player::updateCommands);
        }
        previous.forEach((name, old) -> {
            Object value = CarpetRuleRegistry.get(name).value();
            if (CarpetScriptCommand.fullEnabled()) {
                carpet.script.external.Carpet.ruleChanged(source != null ? source : MinecraftServer.getServer().createCommandSourceStack(), name, value);
            }
            new CarpetRuleChangeEvent(name, format(old), format(value), cause).callEvent();
            org.leavesmc.leaves.carpet.api.LeavesCarpetApi.changed(name, old, value, cause);
        });
    }
}
