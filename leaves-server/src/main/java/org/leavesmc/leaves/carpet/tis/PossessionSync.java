// SPDX-License-Identifier: LGPL-3.0-or-later
// Adapted from Carpet TIS Addition, copyright 2026 Fallen_Breath and contributors.
package org.leavesmc.leaves.carpet.tis;

import io.papermc.paper.FeatureHooks;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.ArrayList;
import java.util.Set;
import java.util.List;

final class PossessionSync {
    private PossessionSync() {
    }

    static ClientboundPlayerInfoUpdatePacket visiblePlayers(MinecraftServer server, ServerPlayer account) {
        var viewer = account.getBukkitEntity();
        var visible = new ArrayList<ServerPlayer>();
        // Leaves keeps bots in a separate list. Do not include entries while a join is still in progress.
        for (var player : server.getPlayerList().getPlayers()) {
            if (viewer.canSee(player.getBukkitEntity())) visible.add(player);
        }
        for (var bot : server.getBotList().bots) {
            if (bot.valid && !bot.isRemoved() && !bot.suppressTrackerForLogin && viewer.canSee(bot.getBukkitEntity())) {
                visible.add(bot);
            }
        }
        return ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(visible, account);
    }

    static ClientboundLoginPacket login(MinecraftServer server, ServerPlayer player) {
        var level = player.level();
        var rules = level.getGameRules();
        return new ClientboundLoginPacket(player.getId(), level.getLevelData().isHardcore(), server.levelKeys(),
                server.getPlayerList().getMaxPlayers(), FeatureHooks.getViewDistance(level), FeatureHooks.getSimulationDistance(level),
                rules.get(GameRules.REDUCED_DEBUG_INFO), !rules.get(GameRules.IMMEDIATE_RESPAWN), rules.get(GameRules.LIMITED_CRAFTING),
                player.createCommonSpawnInfo(level), server.usesAuthentication(), server.enforceSecureProfile());
    }

    /** Runs on the main thread, following PlayerList's play initialization order. */
    static void resend(MinecraftServer server, ServerPlayer player, LevelBasedPermissionSet permissions) {
        var connection = player.connection;
        var level = player.level();
        var players = server.getPlayerList();
        var levelData = level.getLevelData();
        connection.tisResetMovement();
        connection.send(new ClientboundChangeDifficultyPacket(levelData.getDifficulty(), levelData.isDifficultyLocked()));
        connection.send(new ClientboundPlayerAbilitiesPacket(player.getAbilities()));
        var recipes = server.getRecipeManager();
        connection.send(new ClientboundUpdateRecipesPacket(recipes.getSynchronizedItemProperties(), recipes.getSynchronizedStonecutterRecipes()));
        players.sendPlayerPermissionLevel(player, permissions, false);
        player.getStats().markAllDirty();
        player.getRecipeBook().sendInitialRecipeBook(player);
        players.sendLevelInfo(player, level);
        players.sendAllPlayerInfo(player);
        player.getBukkitEntity().sendHealthUpdate();
        connection.send(new ClientboundSetExperiencePacket(player.experienceProgress, player.totalExperience, player.experienceLevel));
        players.sendActivePlayerEffects(player);
        player.sendPostEffects();
        player.getCooldowns().tisResend(player);
        player.getAdvancements().tisResend(player);

        // Unpair only this viewer. Normal local entity tracking pairs entities again after their chunks are ready.
        for (var tracker : List.copyOf(level.getChunkSource().chunkMap.entityMap.values())) {
            tracker.removePlayer(player);
        }
        var loader = player.moonrise$getChunkLoader();
        if (loader != null) loader.tisResetClientView();
        connection.internalTeleport(new PositionMoveRotation(player.position(), player.getDeltaMovement(),
                player.getYRot(), player.getXRot()), Set.of());
        connection.send(new ClientboundSetEntityMotionPacket(player));
        if (!player.isAlive()) {
            connection.send(new ClientboundPlayerCombatKillPacket(player.getId(), player.getCombatTracker().getDeathMessage()));
        }
    }
}
