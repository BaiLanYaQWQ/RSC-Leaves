package org.leavesmc.leaves.carpet;

import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * Run the native menu click, including Paper's drag event, on its owning tick. Keep the
 * original references for rollback. In particular, restoring copies would sever shadows.
 */
public final class CarpetOrgMenuTransaction {
    private static final ScopedValue<CarpetOrgMenuTransaction> CLICK = ScopedValue.newInstance();

    private record State(int count, int popTime, DataComponentPatch patch) {
        State(ItemStack stack) {
            this(stack.getCount(), stack.getPopTime(), stack.components.asPatch());
        }

        boolean changed(ItemStack stack) {
            return count != stack.getCount() || !patch.equals(stack.components.asPatch());
        }

        void restore(ItemStack stack) {
            stack.setCount(count);
            stack.setPopTime(popTime);
            stack.restorePatch(patch);
        }
    }

    private final ServerPlayer player;
    private final ChestMenu menu;
    private final IdentityHashMap<ItemStack, State> states = new IdentityHashMap<>();
    private final List<ItemStack> inventory;
    private final List<ItemStack> top;
    private final List<ItemStack> drops = new ArrayList<>();
    private boolean staged;
    private final ItemStack cursor;

    CarpetOrgMenuTransaction(ServerPlayer player, ChestMenu menu) {
        this.player = player;
        this.menu = menu;
        inventory = snapshot(player.getInventory());
        top = snapshot(menu.getContainer());
        cursor = remember(menu.getCarried());
    }

    private ItemStack remember(ItemStack stack) {
        if (stack != ItemStack.EMPTY) states.computeIfAbsent(stack, State::new);
        return stack;
    }

    private List<ItemStack> snapshot(Container container) {
        var result = new ArrayList<ItemStack>(container.getContainerSize());
        for (int i = 0; i < container.getContainerSize(); i++) result.add(remember(container.getItem(i)));
        return result;
    }

    private static boolean moved(Container container, List<ItemStack> snapshot) {
        for (int i = 0; i < snapshot.size(); i++) if (container.getItem(i) != snapshot.get(i)) return true;
        return false;
    }

    Collection<ItemStack> touched() {
        return states.keySet();
    }

    boolean changed() {
        if (!drops.isEmpty() || menu.getCarried() != cursor || moved(menu.getContainer(), top)
            || moved(player.getInventory(), inventory)) return true;
        for (var entry : states.entrySet()) if (entry.getValue().changed(entry.getKey())) return true;
        return false;
    }

    private static void restore(Container container, List<ItemStack> snapshot) {
        for (int i = 0; i < snapshot.size(); i++) {
            if (container.getItem(i) != snapshot.get(i)) container.setItem(i, snapshot.get(i));
        }
    }

    void rollback() {
        if (staged) CarpetOrgMenuDrops.clear(player);
        states.forEach((stack, state) -> state.restore(stack));
        restore(menu.getContainer(), top);
        restore(player.getInventory(), inventory);
        menu.setCarried(cursor);
        menu.quickcraftStatus = 0;
        menu.quickcraftSlots.clear();
        player.getInventory().setChanged();
    }

    void preview(Runnable click) {
        if (CarpetOrgMenuDrops.pending(player)) throw new IllegalStateException("Awaiting a previous menu drop");
        ScopedValue.where(CLICK, this).run(click);
    }

    /** Only native, predicted menu drops are deferred. API and other players' drops keep Paper semantics. */
    public static boolean capture(ServerPlayer actor, ItemStack stack, boolean thrownFromHand, Prediction prediction,
                                  boolean callEvent, java.util.function.Consumer<org.bukkit.entity.Item> operation) {
        if (!CLICK.isBound() || !thrownFromHand || prediction != Prediction.PREDICTED || !callEvent || operation != null) return false;
        var click = CLICK.get();
        if (click.player != actor || actor.containerMenu != click.menu || stack.isEmpty()) return false;
        click.drops.add(stack.copy());
        return true;
    }

    void stageDrops() {
        if (drops.isEmpty()) return;
        CarpetOrgMenuDrops.stage(player, drops);
        staged = true;
    }

    void finish() throws IOException {
        if (staged) CarpetOrgMenuDrops.deliver(player, false);
    }
}
