package org.leavesmc.leaves.carpet;

import net.minecraft.server.MinecraftServer;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent;
import org.leavesmc.leaves.protocol.CarpetServerProtocol;

import java.util.Map;

import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.format;

final class CarpetRuleObservers {
    private CarpetRuleObservers() {}

    static void changed(Map<String, Object> previous, CarpetRuleChangeEvent.Cause cause) {
        if (previous.isEmpty()) return;
        CarpetServerProtocol.broadcast(previous.keySet());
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
        if (previous.containsKey("commandPlayer") || previous.containsKey("carpetCommandPermissionLevel") || previous.containsKey("commandTick")
                || previous.containsKey("perfPermissionLevel") || previous.containsKey("commandDistance") || previous.containsKey("commandInfo")
                || previous.containsKey("commandProfile") || previous.containsKey("commandScript") || previous.containsKey("commandScriptACE")) {
            Bukkit.getOnlinePlayers().forEach(org.bukkit.entity.Player::updateCommands);
        }
        previous.forEach((name, old) -> new CarpetRuleChangeEvent(name, format(old),
            format(CarpetRuleRegistry.get(name).value()), cause).callEvent());
    }
}
