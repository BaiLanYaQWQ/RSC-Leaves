package org.leavesmc.leaves.bot.agent.actions;

import net.minecraft.world.phys.EntityHitResult;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.entity.bot.actions.CraftAttackAction;
import org.leavesmc.leaves.entity.bot.actions.CraftBotAction;

public class ServerAttackAction extends AbstractTimerBotAction<ServerAttackAction> {

    private ServerBreakBlockAction mining;

    public ServerAttackAction() {
        super("attack");
    }

    @Override
    public boolean doTick(@NotNull ServerBot bot) {
        EntityHitResult hitResult = bot.getEntityHitResult(target -> target.isAttackable() && !target.skipAttackInteraction(bot));
        if (bot.isCarpetBot()) {
            if (hitResult == null) {
                if (mining == null) mining = new ServerBreakBlockAction();
                return mining.doTick(bot);
            }
            resetProgress(bot);
            var target = hitResult.getEntity();
            if (bot.isRemoved() || bot.isSpectator() || target.isRemoved() || target.level() != bot.level()
                    || !bot.level().getWorldBorder().isWithinBounds(target.blockPosition())
                    || target instanceof net.minecraft.world.entity.player.Player other && !bot.canHarmPlayer(other)) return false;
        }
        if (hitResult == null) {
            return false;
        } else {
            bot.attack(hitResult.getEntity());
            return true;
        }
    }

    void resetProgress(ServerBot bot) {
        if (mining != null) mining.resetProgress(bot);
    }

    @Override
    public void stop(@NotNull ServerBot bot, org.leavesmc.leaves.event.bot.BotActionStopEvent.Reason reason) {
        resetProgress(bot);
        super.stop(bot, reason);
    }

    @Override
    public CraftBotAction<?, ServerAttackAction> asCraft() {
        return new CraftAttackAction(this);
    }
}
