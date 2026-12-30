package org.leavesmc.leaves.bot.agent.actions;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.entity.bot.actions.CraftBotAction;
import org.leavesmc.leaves.entity.bot.actions.CraftDropAction;

import java.util.function.Consumer;

public class ServerDropAction extends AbstractTimerBotAction<ServerDropAction> {
    public static final int MAIN_HAND = -1;
    public static final int ALL = -2;
    private int slot = MAIN_HAND;
    private boolean stack;
    private static final ScopedValue<ReturnToSlot> ACTIVE = ScopedValue.newInstance();

    // Paper filters synthetic player events. Only this command's drop may pass, once, before plugins run.
    public static boolean playerDropActive(ServerBot bot) {
        if (!ACTIVE.isBound()) return false;
        var active = ACTIVE.get();
        if (active.owner != bot || active.item == null || active.dispatched) return false;
        active.dispatched = true;
        return true;
    }

    /** Keep the source slot intact through callbacks, even if a plugin retires the bot during the event. */
    public static final class ReturnToSlot implements Consumer<org.bukkit.entity.Item> {
        private final ServerBot owner;
        private final int index;
        private final ItemStack source;
        private final ItemStack before;
        private final int count;
        private ItemEntity item;
        private boolean dispatched;

        private ReturnToSlot(ServerBot owner, int index, ItemStack source, int count) {
            this.owner = owner;
            this.index = index;
            this.source = source;
            this.before = source.copy();
            this.count = count;
        }

        @Override
        public void accept(org.bukkit.entity.Item drop) {
            this.item = ((org.bukkit.craftbukkit.entity.CraftItem) drop).getHandle();
        }

        public boolean commit(org.bukkit.entity.Player player, ItemEntity entity, boolean cancelled) {
            if (cancelled || !dispatched || !ACTIVE.isBound() || ACTIVE.get() != this || player != owner.getBukkitEntity() || entity != item
                    || owner.isRemoved() || owner.isDeadOrDying() || owner.isSpectator() || owner.level() != entity.level()
                    || owner.getInventory().getItem(index) != source || !ItemStack.matches(source, before)) return false;
            owner.getInventory().removeItem(index, count);
            if (owner.isUsingItem() && owner.getUseItem().isEmpty()) owner.stopUsingItem();
            return true;
        }
    }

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
        var inventory = bot.getInventory();
        int first = slot == ALL ? 0 : slot == MAIN_HAND ? inventory.getSelectedSlot() : slot;
        int last = slot == ALL ? inventory.getContainerSize() - 1 : first;
        if (first < 0 || last >= inventory.getContainerSize()) return false;
        boolean dropped = false;
        for (int i = last; i >= first; --i) {
            if (bot.isRemoved() || bot.isDeadOrDying() || bot.isSpectator() || isCancelled()) break;
            ItemStack current = inventory.getItem(i);
            if (!current.isEmpty()) {
                var attempt = new ReturnToSlot(bot, i, current, stack ? current.getCount() : 1);
                var output = current.copyWithCount(attempt.count);
                dropped |= ScopedValue.where(ACTIVE, attempt).call(() ->
                    bot.drop(output, slot == MAIN_HAND, Prediction.SERVER_ONLY, true, attempt) != null);
            }
        }
        if (bot.isRemoved()) return false;
        if (slot == MAIN_HAND) bot.resetAttackStrengthTicker();
        inventory.setChanged();
        bot.detectEquipmentUpdates();
        return dropped;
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
