// SPDX-License-Identifier: LGPL-3.0-only
// Adapted from Lophine 26.3 for Leaves.
package org.leavesmc.leaves.carpet;

import io.papermc.paper.adventure.PaperAdventure;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.phys.Vec3;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.util.HopperCounter;
import org.leavesmc.leaves.util.WoolUtils;

import java.util.List;

public final class CarpetWoolTool {
    private CarpetWoolTool() {}

    public static void placed(DyeColor color, ServerPlayer player, BlockPos pos, ServerLevel level) {
        if (!GeneralCompatConfig.carpets) return;
        switch (color) {
            case PINK -> {
                if (!"false".equals(GeneralCompatConfig.commandSpawn)) send(player, CarpetSpawnProbe.report(pos, level));
            }
            case GRAY -> {
                if (!"false".equals(GeneralCompatConfig.commandInfo)) send(player, CarpetBlockInfo.blockInfo(pos.below(), level));
            }
            case BROWN -> {
                if ("false".equals(GeneralCompatConfig.commandDistance)) return;
                var source = player.createCommandSourceStack();
                if (player.isShiftKeyDown() || !CarpetDistanceCalculator.hasStartingPoint(source)) {
                    CarpetDistanceCalculator.setStart(source, Vec3.atLowerCornerOf(pos));
                } else {
                    CarpetDistanceCalculator.setEnd(source, Vec3.atLowerCornerOf(pos));
                }
            }
            case BLACK -> {
                if ("false".equals(GeneralCompatConfig.commandSpawn)) return;
                var category = switch (WoolUtils.getWoolColorAtPosition(level, pos.below())) {
                    case RED -> MobCategory.MONSTER;
                    case GREEN -> MobCategory.CREATURE;
                    case BLUE -> MobCategory.WATER_CREATURE;
                    case BROWN -> MobCategory.AMBIENT;
                    case CYAN -> MobCategory.WATER_AMBIENT;
                    case null, default -> null;
                };
                if (category == null) {
                    send(player, CarpetSpawnReporter.tracking() ? CarpetSpawnReporter.report() : CarpetSpawnCommand.mobcaps(level));
                } else {
                    send(player, CarpetSpawnReporter.tracking() ? CarpetSpawnReporter.recent(level, category)
                        : CarpetSpawnCommand.entityReport(level, category, true));
                }
            }
            case GREEN, RED -> {
                if (!LeavesConfig.modify.hopperCounter.enable) return;
                DyeColor under = WoolUtils.getWoolColorAtPosition(level, pos.below());
                if (under == null) return;
                var counter = HopperCounter.getCounter(under);
                if (color == DyeColor.GREEN) {
                    for (var line : counter.format(level.getServer(), false)) player.sendSystemMessage(PaperAdventure.asVanilla(line));
                } else {
                    counter.reset(level.getServer());
                    player.sendSystemMessage(Component.literal(under.getName() + " counter reset"));
                }
            }
            default -> {}
        }
    }

    private static void send(ServerPlayer player, List<Component> lines) {
        for (var line : lines) player.sendSystemMessage(line);
    }
}
