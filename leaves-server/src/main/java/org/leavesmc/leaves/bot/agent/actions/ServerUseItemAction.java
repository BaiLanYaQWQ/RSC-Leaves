package org.leavesmc.leaves.bot.agent.actions;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.entity.bot.actions.CraftBotAction;
import org.leavesmc.leaves.entity.bot.actions.CraftUseItemAction;

public class ServerUseItemAction extends AbstractUseBotAction<ServerUseItemAction> {

    public ServerUseItemAction() {
        super("use");
    }

    @Override
    protected boolean interact(@NotNull ServerBot bot) {
        return useItem(bot, InteractionHand.MAIN_HAND).consumesAction();
    }

    public static @NotNull InteractionResult useItem(@NotNull ServerBot bot, InteractionHand hand) {
        bot.updateItemInHand(hand);
        if (bot.isCarpetBot() && org.bukkit.craftbukkit.event.CraftEventFactory.callPlayerInteractEvent(bot,
                org.bukkit.event.block.Action.RIGHT_CLICK_AIR, bot.getItemInHand(hand), hand).useItemInHand() == org.bukkit.event.Event.Result.DENY) {
            return InteractionResult.FAIL;
        }
        var before = bot.carpetUseSnapshot(hand);
        InteractionResult result = bot.gameMode.useItem(bot, bot.level(), bot.getItemInHand(hand), hand);
        if (result.consumesAction()) bot.carpetAfterUse(hand, before);
        if (shouldSwing(result)) {
            bot.swing(hand, bot.getItemInHand(hand).getInteractAnimation(), false);
        }
        return result;
    }

    @Override
    public CraftBotAction<?, ServerUseItemAction> asCraft() {
        return new CraftUseItemAction(this);
    }
}
