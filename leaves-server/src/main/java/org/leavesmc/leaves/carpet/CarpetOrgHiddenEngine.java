// SPDX-License-Identifier: MIT
// Adapted from Carpet Org Addition c2142c213269f85fb1851263bf60f147849224a1.
package org.leavesmc.leaves.carpet;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import org.leavesmc.leaves.bot.ServerBot;

import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/** Hidden actions run entirely on the Leaves server thread, including Bukkit event callbacks. */
abstract class CarpetOrgHiddenEngine {
    final ServerBot player;
    final CarpetOrgHiddenInventory inventory;
    final CarpetOrgHiddenExcavator excavator;
    ServerLevel world;
    ServerPlayerGameMode interaction;
    boolean cancelled;

    CarpetOrgHiddenEngine(ServerPlayer player) {
        if (!(player instanceof ServerBot bot) || !bot.isCarpetBot() || bot.isCarpetShadow()) {
            throw new IllegalArgumentException("A Carpet fake player is required");
        }
        this.player = bot;
        this.inventory = new CarpetOrgHiddenInventory(bot);
        this.excavator = new CarpetOrgHiddenExcavator(this);
    }

    abstract String name();
    abstract AABB footprint();
    abstract CompletableFuture<Void> tick();

    List<Component> info(CarpetOrgTranslations text) {
        return List.of(text.message("carpet-org-addition.command.playerAction." + name() + ".info", "%s is planting", player.getDisplayName()));
    }

    static MutableComponent localized(String key, String fallback, Object... args) {
        return CarpetOrgTranslations.forSource(null).message(key, fallback, args);
    }

    static Component coordinates(BlockPos pos) {
        return Component.literal("[" + pos.toShortString() + "]").withStyle(ChatFormatting.GREEN)
            .withStyle(style -> style.withClickEvent(new ClickEvent.CopyToClipboard(pos.getX() + " " + pos.getY() + " " + pos.getZ())));
    }

    final boolean advance() {
        if (world == null) world = player.level();
        if (world != player.level() || !CarpetOrgFinder.hidden()) return false;
        // Keep excavation progress separate from other actions and discard it on a mode change.
        if (interaction == null || interaction.getGameModeForPlayer() != player.gameMode()) {
            if (interaction != null) excavator.stop();
            interaction = player.carpetControlledGameMode();
        }
        try {
            interaction.tick();
            var result = ownerFuture(this::tick);
            if (!result.isDone()) throw new IllegalStateException("Unexpected asynchronous action");
            result.join();
            return true;
        } catch (CancellationException | CompletionException failure) {
            if (cancelled || player.isRemoved()) return true;
            throw failure;
        }
    }

    void stop() {}

    final void close() {
        if (cancelled) return;
        cancelled = true;
        excavator.stop();
        stop();
    }

    final <T> CompletableFuture<T> owner(Supplier<T> work) {
        if (cancelled || player.isRemoved() || player.level() != world || player.isDeadOrDying()) throw new CancellationException();
        if (!world.getServer().isSameThread()) throw new IllegalStateException("Hidden action off server thread");
        return CompletableFuture.completedFuture(work.get());
    }

    final <T> CompletableFuture<T> ownerFuture(Supplier<CompletableFuture<T>> work) {
        return owner(work).thenCompose(result -> result);
    }

    final CompletableFuture<InteractionResult> click(InteractionHand hand, BlockHitResult hit) {
        return owner(() -> {
            var pos = hit.getBlockPos();
            if (!world.hasChunkAt(pos) || !player.isWithinBlockInteractionRange(pos, 0) || !world.mayInteract(player, pos)) {
                return InteractionResult.FAIL;
            }
            return interaction.useItemOn(player, world, player.getItemInHand(hand), hand, hit);
        });
    }

    final void swing(InteractionHand hand) {
        player.swing(hand, SwingAnimation.DEFAULT, true);
    }
}
