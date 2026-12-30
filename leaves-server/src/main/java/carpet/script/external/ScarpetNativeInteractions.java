// SPDX-License-Identifier: MIT
package carpet.script.external;

import carpet.script.CarpetEventServer.Event;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.leavesmc.leaves.carpet.CarpetBlockPredictionFence;
import org.leavesmc.leaves.carpet.CarpetBlockUpdates;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** Run script decisions between validation and mutation, outside Paper's block capture scope. */
public final class ScarpetNativeInteractions {
    private ScarpetNativeInteractions() {}

    private static boolean live(ServerPlayer player, ServerLevel level, InteractionHand hand, ItemStack item, ItemStack snapshot) {
        return player.level() == level && player.isAlive() && !player.isImmobile() && !player.hasDisconnected()
                && player.connection != null && player.connection.player == player
                && player.getItemInHand(hand) == item && ItemStack.matches(snapshot, item);
    }

    private static void refresh(ServerPlayer player) {
        if (!player.isRemoved() && !player.hasDisconnected()) {
            player.containerMenu.sendAllDataToRemote();
            player.detectEquipmentUpdates();
        }
    }

    private record Interaction(Entity target, InteractionHand hand, Vec3 location) {}

    public static boolean interact(ServerPlayer player, Entity target, InteractionHand hand, Vec3 location) {
        if (!ScarpetNativeEvents.enabled() || !Event.PLAYER_INTERACTS_WITH_ENTITY.isNeeded()) return false;
        var key = new Interaction(target, hand, location);
        if (ScarpetRuntime.isReplaying(key)) return false;
        var level = player.level();
        ItemStack item = player.getItemInHand(hand);
        ItemStack snapshot = item.copy();
        boolean spectator = player.isSpectator();
        return ScarpetRuntime.defer(player, key,
                () -> Event.PLAYER_INTERACTS_WITH_ENTITY.onEntityHandAction(player, target, hand),
                () -> live(player, level, hand, item, snapshot) && spectator == player.isSpectator()
                        && !target.isRemoved() && target.level() == level && player.isWithinEntityInteractionRange(target, 1.0)
                        && level.getWorldBorder().isWithinBounds(target.blockPosition()) && player.getBukkitEntity().canSee(target.getBukkitEntity()),
                () -> {
                    InteractionResult result = player.interactOn(target, hand, location);
                    if (result instanceof InteractionResult.Success success) {
                        CriteriaTriggers.PLAYER_INTERACTED_WITH_ENTITY.trigger(player, success.wasItemInteraction() ? snapshot : ItemStack.EMPTY, target);
                        if (success.shouldSwing()) player.swingAndResetAttackStrength(hand, snapshot.getInteractAnimation(),
                                success.swingSource() != InteractionResult.SwingSource.PREDICTED);
                    }
                    refresh(player);
                }, () -> {
                    refresh(player);
                    if (!target.isRemoved() && target.level() == player.level() && player.getBukkitEntity().canSee(target.getBukkitEntity())) {
                        target.refreshEntityData(player);
                    }
                });
    }

    /** Keep the original Paper item-use transaction for a resumed placement. Never replay the packet or PlayerInteractEvent. */
    public static final class BlockUse extends UseOnContext {
        private final BlockHitResult hit;
        private final Consumer<Supplier<InteractionResult>> resume;

        public BlockUse(ServerPlayer player, InteractionHand hand, BlockHitResult hit, Consumer<Supplier<InteractionResult>> resume) {
            super(player, hand, hit);
            this.hit = hit;
            this.resume = resume;
        }
    }

    public static final class Placement extends BlockPlaceContext {
        private final UseOnContext source;
        private boolean deferred;

        public Placement(UseOnContext source) {
            super(source);
            this.source = source;
        }

        public boolean deferred() {
            return deferred;
        }
    }

    public static boolean needsPlacement() {
        return ScarpetNativeEvents.enabled() && Event.PLAYER_PLACING_BLOCK.isNeeded();
    }

    public static boolean placement(BlockPlaceContext original, BlockPlaceContext updated, BlockState state,
                                    Supplier<InteractionResult> place) {
        if (!(updated.getPlayer() instanceof ServerPlayer player) || !needsPlacement()) return false;
        ServerLevel level = player.level();
        BlockPos pos = updated.getClickedPos().immutable();
        BlockState previous = level.getBlockState(pos);
        InteractionHand hand = updated.getHand();
        ItemStack item = updated.getItemInHand();
        ItemStack snapshot = item.copy();
        Placement context = original instanceof Placement captured ? captured : null;
        BlockUse use = context != null && context.source instanceof BlockUse packet ? packet : null;
        Object key = use == null ? original : use.hit;
        BlockPos clicked = use == null ? pos : use.hit.getBlockPos();
        BlockState support = level.getBlockState(clicked);
        var gameMode = player.gameMode.getGameModeForPlayer();
        Runnable refresh = () -> {
            refresh(player);
            if (player.connection != null) CarpetBlockPredictionFence.resyncBlocks(player.connection, level, clicked, pos);
        };
        boolean deferred = ScarpetRuntime.defer(player, key,
                () -> Event.PLAYER_PLACING_BLOCK.onBlockPlaced(player, pos, hand, snapshot),
                () -> live(player, level, hand, item, snapshot) && player.gameMode.getGameModeForPlayer() == gameMode
                        && level.getBlockStateIfLoaded(pos) == previous && level.getBlockStateIfLoaded(clicked) == support
                        && player.isWithinBlockInteractionRange(clicked, 1.0) && player.isWithinBlockInteractionRange(pos, 1.0)
                        && level.mayInteract(player, clicked) && !level.getServer().isUnderSpawnProtection(level, clicked, player)
                        && state.canSurvive(level, pos),
                () -> {
                    try (var ignored = CarpetBlockUpdates.interaction()) {
                        if (use != null) use.resume.accept(place);
                        else place.get();
                    } finally {
                        refresh.run();
                    }
                }, refresh);
        if (context != null) context.deferred = deferred;
        return deferred;
    }

    public static void finish(ServerPlayer player, BlockHitResult hit, InteractionHand hand, ItemStack item, InteractionResult result) {
        if (result.consumesAction()) CriteriaTriggers.ANY_BLOCK_USE.trigger(player, hit.getBlockPos(), item);
        if (result instanceof InteractionResult.Success success && success.shouldSwing()) {
            player.swingAndResetAttackStrength(hand, item.getInteractAnimation(), success.swingSource() != InteractionResult.SwingSource.PREDICTED);
        }
    }
}
