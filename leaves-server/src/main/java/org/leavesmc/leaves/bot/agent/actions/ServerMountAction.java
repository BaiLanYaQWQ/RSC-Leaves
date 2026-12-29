package org.leavesmc.leaves.bot.agent.actions;

import org.bukkit.Location;
import org.bukkit.craftbukkit.entity.CraftVehicle;
import org.bukkit.entity.Vehicle;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.entity.bot.actions.CraftBotAction;
import org.leavesmc.leaves.entity.bot.actions.CraftMountAction;

import java.util.Comparator;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.entity.vehicle.minecart.Minecart;

public class ServerMountAction extends AbstractBotAction<ServerMountAction> {

    private boolean anything;

    public ServerMountAction(boolean anything) {
        this();
        this.anything = anything;
    }

    public ServerMountAction() {
        super("mount");
    }

    @Override
    public boolean doTick(@NotNull ServerBot bot) {
        if (bot.isCarpetBot()) {
            var candidates = bot.level().getEntities(bot, bot.getBoundingBox().inflate(3.0, 1.0, 3.0), entity ->
                entity != bot.getVehicle() && !(entity instanceof Player) && entity.isAlive()
                    && (anything || entity instanceof Boat || entity instanceof Minecart || entity instanceof AbstractHorse));
            var nearest = candidates.stream().min(Comparator.comparingDouble(bot::distanceToSqr)).orElse(null);
            if (nearest == null) return false;
            if (!anything && nearest instanceof AbstractHorse horse) {
                return horse.mobInteract(bot, InteractionHand.MAIN_HAND).consumesAction();
            }
            return bot.startRiding(nearest, true, true);
        }
        Location center = bot.getBukkitEntity().getLocation();
        List<Vehicle> vehicles = center.getNearbyEntitiesByType(
            Vehicle.class,
            bot.entityInteractionRange()
        ).stream().sorted(Comparator.comparingDouble(
            (vehicle) -> center.distanceSquared(vehicle.getLocation())
        )).toList();

        for (Vehicle vehicle : vehicles) {
            CraftVehicle craftVehicle = (CraftVehicle) vehicle;
            if (!bot.hasLineOfSight(craftVehicle.getHandle())) {
                continue;
            }
            if (bot.startRiding(craftVehicle.getHandle())) {
                return true;
            }
        }

        return false;
    }

    @Override
    public @NotNull CompoundTag save(@NotNull CompoundTag tag) {
        super.save(tag);
        if (anything) tag.putBoolean("carpetMountAnything", true);
        return tag;
    }

    @Override
    public void load(@NotNull CompoundTag tag) {
        super.load(tag);
        anything = tag.getBooleanOr("carpetMountAnything", false);
    }

    @Override
    public CraftBotAction<?, ServerMountAction> asCraft() {
        return new CraftMountAction(this);
    }
}
