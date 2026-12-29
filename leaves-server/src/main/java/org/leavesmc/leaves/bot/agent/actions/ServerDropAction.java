package org.leavesmc.leaves.bot.agent.actions;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Prediction;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.entity.bot.actions.CraftBotAction;
import org.leavesmc.leaves.entity.bot.actions.CraftDropAction;

public class ServerDropAction extends AbstractTimerBotAction<ServerDropAction> {
    public static final int MAIN_HAND = -1;
    public static final int ALL = -2;
    private int slot = MAIN_HAND;
    private boolean stack;

    public ServerDropAction() {
        super("drop");
    }

    public ServerDropAction(int slot, boolean stack) {
        this();
        this.slot = slot;
        this.stack = stack;
    }

    public int getSelectedSlot() {
        return this.slot;
    }

    @Override
    public boolean doTick(@NotNull ServerBot bot) {
        if (!bot.isCarpetBot()) {
            bot.dropAll(false);
            return true;
        }
        if (bot.isSpectator()) return false;
        if (slot == MAIN_HAND) return bot.drop(stack);
        var inventory = bot.getInventory();
        int first = slot == ALL ? 0 : slot;
        int last = slot == ALL ? inventory.getContainerSize() - 1 : slot;
        if (first < 0 || last >= inventory.getContainerSize()) return false;
        for (int i = last; i >= first; --i) {
            ItemStack current = inventory.getItem(i);
            if (!current.isEmpty()) {
                bot.drop(inventory.removeItem(i, stack ? current.getCount() : 1), false, Prediction.SERVER_ONLY);
            }
        }
        inventory.setChanged();
        bot.detectEquipmentUpdates();
        return true;
    }

    @Override
    public @NotNull CompoundTag save(@NotNull CompoundTag tag) {
        super.save(tag);
        tag.putInt("dropSlot", slot);
        tag.putBoolean("dropStack", stack);
        return tag;
    }

    @Override
    public void load(@NotNull CompoundTag tag) {
        super.load(tag);
        slot = tag.getIntOr("dropSlot", MAIN_HAND);
        stack = tag.getBooleanOr("dropStack", false);
    }

    @Override
    public CraftBotAction<?, ServerDropAction> asCraft() {
        return new CraftDropAction(this);
    }
}
