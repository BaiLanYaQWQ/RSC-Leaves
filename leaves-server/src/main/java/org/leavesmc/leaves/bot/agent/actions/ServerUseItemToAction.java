package org.leavesmc.leaves.bot.agent.actions;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.entity.bot.actions.CraftBotAction;
import org.leavesmc.leaves.entity.bot.actions.CraftUseItemToAction;

public class ServerUseItemToAction extends AbstractUseBotAction<ServerUseItemToAction> {

    public ServerUseItemToAction() {
        super("use_to");
    }

    @Override
    protected boolean interact(@NotNull ServerBot bot) {
        EntityHitResult hitResult = bot.getEntityHitResult();
        return useItemTo(bot, hitResult, InteractionHand.MAIN_HAND).consumesAction();
    }

    public static InteractionResult useItemTo(ServerBot bot, EntityHitResult hitResult, InteractionHand hand) {
        if (hitResult == null) {
            return InteractionResult.FAIL;
        }

        Entity entity = hitResult.getEntity();
        if (!bot.level().getWorldBorder().isWithinBounds(entity.blockPosition())) {
            return InteractionResult.FAIL;
        }

        Vec3 vec3 = hitResult.getLocation().subtract(entity.getX(), entity.getY(), entity.getZ());
        bot.updateItemInHand(hand);
        var before = bot.carpetUseSnapshot(hand);
        InteractionResult interactionResult;
        if (bot.isCarpetBot()) {
            boolean client = FakePlayerCompatConfig.fakePlayerInteractLikeClient;
            // Player.interactOn already invokes Entity.interact. A second call can duplicate side effects.
            if (client && entity instanceof ArmorStand stand && !stand.isMarker() && !bot.isSpectator()
                && !bot.getItemInHand(hand).is(Items.NAME_TAG)) return InteractionResult.PASS;
            var event = new org.bukkit.event.player.PlayerInteractAtEntityEvent(bot.getBukkitEntity(), entity.getBukkitEntity(),
                org.bukkit.craftbukkit.util.CraftVector.toBukkit(vec3), org.bukkit.craftbukkit.CraftEquipmentSlot.getHand(hand));
            if (!event.callEvent() || entity.isRemoved() || bot.isRemoved() || bot.level() != entity.level()) return InteractionResult.FAIL;
            interactionResult = bot.interactOn(entity, hand, vec3);
            if (client && interactionResult != InteractionResult.FAIL && !bot.isSecondaryUseActive()
                && (entity instanceof AbstractBoat || entity instanceof AbstractMinecart cart && !cart.isVehicle())) {
                interactionResult = InteractionResult.SUCCESS;
            }
        } else {
            interactionResult = entity.interact(bot, hand, vec3);
            if (!interactionResult.consumesAction()) {
                interactionResult = bot.interactOn(entity, hand, vec3);
            }
        }

        if (interactionResult.consumesAction()) bot.carpetAfterUse(hand, before);
        if (shouldSwing(interactionResult)) {
            bot.swing(hand, bot.getItemInHand(hand).getInteractAnimation(), false);
        }

        return interactionResult;
    }

    @Override
    public CraftBotAction<?, ServerUseItemToAction> asCraft() {
        return new CraftUseItemToAction(this);
    }
}
