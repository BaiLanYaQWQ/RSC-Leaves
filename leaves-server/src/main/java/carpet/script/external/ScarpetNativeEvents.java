// SPDX-License-Identifier: MIT
package carpet.script.external;

import carpet.script.CarpetEventServer.Event;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

/**
 * Capture live arguments on the server thread. Publish event hooks after registries and apps are initialized.
 */
public final class ScarpetNativeEvents {
    static volatile boolean ready;

    public static boolean enabled() {
        return ready && org.leavesmc.leaves.carpet.CarpetScriptCommand.fullEnabled()
                && !ScarpetRuntime.EVENT_DISABLED.get();
    }

    private ScarpetNativeEvents() {
    }

    public static boolean startFallFlying(ServerPlayer player) {
        if (enabled()) Event.PLAYER_DEPLOYS_ELYTRA.onPlayerEvent(player);
        return player.tryToStartFallFlying();
    }

    public static void releaseItem(ServerPlayer player) {
        InteractionHand hand = player.getUsedItemHand();
        ItemStack stack = player.getUseItem().copy();
        player.releaseUsingItem();
        if (enabled()) Event.PLAYER_RELEASED_ITEM.onItemAction(player, hand, stack);
    }

    @SuppressWarnings("deprecation")
    public static void entityAdded(Entity entity, boolean created) {
        if (!enabled()) return;
        Event spawned = Event.ENTITY_HANDLER.get(entity.getType());
        if (spawned != null && spawned.isNeeded()) spawned.onEntityAction(entity, created);
        Event loaded = Event.ENTITY_LOAD.get(entity.getType());
        if (loaded != null && loaded.isNeeded()) loaded.onEntityAction(entity, true);
    }
}
