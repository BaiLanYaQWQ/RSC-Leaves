package org.leavesmc.leaves.carpet.tis;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.DefaultDispenseItemBehavior;
import net.minecraft.core.dispenser.DispenseItemBehavior;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.PowerParticleOption;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.craftbukkit.util.CraftVector;
import org.bukkit.event.block.BlockDispenseEvent;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/** A separate instance for each dispense. Keep Paper's pre-event, sound and animation paths. */
public final class CarpetDragonBreathDispenseBehavior extends DefaultDispenseItemBehavior {
    private int slot = -1;
    private ItemStack original = ItemStack.EMPTY;
    private ItemStack snapshot = ItemStack.EMPTY;

    public void dispenseSelected(BlockSource source, int slot, ItemStack original) {
        this.slot = slot;
        this.original = original;
        this.snapshot = original.copy();
        if (!valid(source)) return;
        boolean noCost = GeneralCompatConfig.dispenserNoItemCost;
        ItemStack remaining = dispense(source, snapshot.copy());
        // A plugin can remove the dispenser or replace the selected stack while handling either event.
        if (!noCost && remaining.getCount() != snapshot.getCount() && valid(source)) {
            source.blockEntity().setItem(slot, remaining);
        }
    }

    private boolean valid(BlockSource source) {
        return !source.blockEntity().isRemoved() && (slot < 0 || source.blockEntity().getItem(slot) == original
            && ItemStack.matches(original, snapshot));
    }

    @Override
    protected ItemStack execute(BlockSource source, ItemStack dispensed) {
        Vec3 target = Vec3.atCenterOf(source.pos().relative(source.state().getValue(DispenserBlock.FACING)));
        var item = CraftItemStack.asBukkitCopy(dispensed.copyWithCount(1));
        var event = new BlockDispenseEvent(CraftBlock.at(source.level(), source.pos()), item.clone(), CraftVector.toBukkit(target));
        source.level().getCraftServer().getPluginManager().callEvent(event);
        if (event.isCancelled() || !valid(source)) return dispensed;

        boolean consume = item.equals(event.getItem());
        if (!consume) {
            ItemStack replacement = CraftItemStack.asNMSCopy(event.getItem());
            if (replacement.isEmpty()) return dispensed;
            DispenseItemBehavior next = DispenserBlock.getDispenseBehavior(source, replacement);
            if (next == DispenseItemBehavior.NOOP) return dispensed;
            if (!(next instanceof CarpetDragonBreathDispenseBehavior)) {
                next.dispense(source, replacement);
                return dispensed;
            }
        }

        target = CraftVector.toVec3(event.getVelocity());
        if (!Double.isFinite(target.x()) || !Double.isFinite(target.y()) || !Double.isFinite(target.z())) return dispensed;
        BlockPos pos = BlockPos.containing(target);
        if (!source.level().isInWorldBounds(pos) || !source.level().hasChunkAt(pos)) return dispensed;
        var cloud = new AreaEffectCloud(source.level(), target.x(), target.y(), target.z());
        cloud.setOwner(null);
        cloud.setCustomParticle(PowerParticleOption.create(ParticleTypes.DRAGON_BREATH, 1.0F));
        cloud.setRadius(3.0F);
        cloud.setDuration(600);
        cloud.setRadiusPerTick((7.0F - cloud.getRadius()) / cloud.getDuration());
        var damage = new MobEffectInstance(MobEffects.INSTANT_DAMAGE, 1, 1);
        cloud.addEffect(damage);
        TisLifetimeTracker.markSpawn(cloud, "dispensed");
        if (source.level().addFreshEntity(cloud)) {
            source.level().levelEvent(LevelEvent.PARTICLES_INSTANT_POTION_SPLASH, pos,
                PotionContents.getColorOptional(List.of(damage)).orElse(0xFF385DC6));
            if (consume) dispensed.shrink(1);
        }
        return dispensed;
    }
}
