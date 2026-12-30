package org.leavesmc.leaves.bot.agent.actions;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult;
import org.bukkit.block.Block;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.entity.bot.actions.CraftBotAction;
import org.leavesmc.leaves.entity.bot.actions.CraftBreakBlockAction;

import static net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK;
import static net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK;
import static net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK;

public class ServerBreakBlockAction extends AbstractTimerBotAction<ServerBreakBlockAction> {

    public ServerBreakBlockAction() {
        super("break");
    }

    private ItemStack lastItem = null;
    private BlockPos lastPos = null;
    private int destroyProgressTime = 0;
    private int lastSentState = -1;
    private Direction face;
    private int blockHitDelay;
    private net.minecraft.server.level.ServerLevel miningLevel;

    @Override
    public boolean doTick(@NotNull ServerBot bot) {
        if (bot.isCarpetBot()) return mine(bot);
        Block block = bot.getBukkitEntity().getTargetBlockExact(5);
        if (block != null) {
            BlockPos pos = ((CraftBlock) block).getPosition();

            BlockState iblockdata = bot.level().getBlockState(pos);
            if (lastPos == null || !lastPos.equals(pos) || lastItem == null || !lastItem.equals(bot.getMainHandItem())) {
                if (lastPos != null && destroyProgressTime > 0) {
                    bot.level().destroyBlockProgress(bot.getId(), lastPos, -1);
                }
                lastItem = bot.getMainHandItem();
                lastPos = pos;
                destroyProgressTime = 0;
                lastSentState = -1;

                if (!iblockdata.isAir()) {
                    bot.swing(InteractionHand.MAIN_HAND, bot.getItemInHand(InteractionHand.MAIN_HAND).getAttackAnimation(), false);
                    EnchantmentHelper.onHitBlock(
                        bot.level(), bot.getMainHandItem(), bot, bot, EquipmentSlot.MAINHAND, Vec3.atCenterOf(pos), iblockdata,
                        item -> bot.onEquippedItemBroken(item, EquipmentSlot.MAINHAND)
                    );
                    iblockdata.attack(bot.level(), pos, bot);
                    float f = iblockdata.getDestroyProgress(bot, bot.level(), pos);
                    if (f >= 1.0F) {
                        bot.gameMode.destroyAndAck(pos, 0, "insta mine");
                        bot.updateItemInHand(InteractionHand.MAIN_HAND);
                        finalBreak();
                        return true;
                    } else {
                        destroyProgressTime++;
                        int k = (int) (f * 10.0F);
                        bot.level().destroyBlockProgress(bot.getId(), pos, k);
                        lastSentState = k;
                    }
                }
            } else {
                if (!iblockdata.isAir()) {
                    bot.swing(InteractionHand.MAIN_HAND, bot.getItemInHand(InteractionHand.MAIN_HAND).getAttackAnimation(), false);
                    float damage = this.incrementDestroyProgress(bot, iblockdata, pos);
                    if (damage >= 1.0F) {
                        bot.gameMode.destroyAndAck(pos, 0, "destroyed");
                        bot.level().destroyBlockProgress(bot.getId(), pos, -1);
                        bot.updateItemInHand(InteractionHand.MAIN_HAND);
                        finalBreak();
                        return true;
                    }
                }
            }
        } else {
            if (lastPos != null) {
                bot.level().destroyBlockProgress(bot.getId(), lastPos, -1);
            }
            finalBreak();
        }
        return false;
    }

    private boolean mine(ServerBot bot) {
        if (blockHitDelay > 0) {
            blockHitDelay--;
            return false;
        }
        var level = bot.level();
        var hit = bot.getBlockHitResult();
        var pos = hit.getBlockPos();
        if (hit.getType() != HitResult.Type.BLOCK || !level.mayInteract(bot, pos)) {
            resetProgress(bot);
            return false;
        }

        // Paper's START handles creative, adventure restrictions, interact and block damage events.
        // A cancelled START never owns a native dig, so it must never receive a STOP.
        var mode = bot.gameMode;
        boolean creative = mode.isCreative();
        if (creative || level != miningLevel || !pos.equals(lastPos) || !pos.equals(mode.carpetGetBreakingBlock())
                || !ItemStack.isSameItemSameComponents(lastItem, bot.getMainHandItem())) {
            resetProgress(bot);
            if (bot.isRemoved() || bot.isSpectator() || level != bot.level()) return false;
            mode.handleBlockBreakAction(pos, START_DESTROY_BLOCK, hit.getDirection(), level.getMaxY(), -1);
            if (bot.isRemoved() || level != bot.level()) return false;
            if (pos.equals(mode.carpetGetBreakingBlock())) {
                lastPos = pos.immutable();
                lastItem = bot.getMainHandItem().copy();
                miningLevel = level;
                face = hit.getDirection();
            }
            if (creative) blockHitDelay = 5;
        } else if (mode.carpetGetBreakingProgress() >= 10) {
            // ServerPlayerGameMode.tick advances survival progress in both bot tick modes.
            mode.handleBlockBreakAction(pos, STOP_DESTROY_BLOCK, face, level.getMaxY(), -1);
            finalBreak();
            blockHitDelay = 5;
        }
        if (bot.isRemoved() || level != bot.level()) return false;
        bot.swing(InteractionHand.MAIN_HAND, bot.getMainHandItem().getAttackAnimation(), false);
        if (!level.getBlockState(pos).isAir()) return false;
        bot.updateItemInHand(InteractionHand.MAIN_HAND);
        return true;
    }

    void resetProgress(ServerBot bot) {
        var pos = lastPos;
        finalBreak();
        if (pos != null && miningLevel == bot.level() && pos.equals(bot.gameMode.carpetGetBreakingBlock())) {
            bot.gameMode.handleBlockBreakAction(pos, ABORT_DESTROY_BLOCK, face, bot.level().getMaxY(), -1);
        }
        miningLevel = null;
    }

    @Override
    public void stop(@NotNull ServerBot bot, org.leavesmc.leaves.event.bot.BotActionStopEvent.Reason reason) {
        if (bot.isCarpetBot()) resetProgress(bot);
        super.stop(bot, reason);
    }

    private void finalBreak() {
        lastPos = null;
        lastItem = null;
        destroyProgressTime = 0;
        lastSentState = -1;
    }

    private float incrementDestroyProgress(ServerBot bot, @NotNull BlockState state, BlockPos pos) {
        float f = state.getDestroyProgress(bot, bot.level(), pos) * (float) (++destroyProgressTime);
        int k = (int) (f * 10.0F);

        if (k != lastSentState) {
            bot.level().destroyBlockProgress(bot.getId(), pos, k);
            lastSentState = k;
        }

        return f;
    }

    @Override
    public CraftBotAction<?, ServerBreakBlockAction> asCraft() {
        return new CraftBreakBlockAction(this);
    }
}
