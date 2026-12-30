// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script.value;

import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.carpet.script.InventoryAccess;
import org.leavesmc.leaves.carpet.script.exception.InternalExpressionException;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** An app global can outlive the loaded entity. Players follow their online UUID across dimensions. */
public final class EntityValue extends Value {
    private final UUID uuid;
    private final @Nullable ResourceKey<Level> dimension;

    private EntityValue(Entity entity) {
        uuid = entity.getUUID();
        dimension = entity instanceof ServerPlayer ? null : entity.level().dimension();
    }

    public static Value of(@Nullable Entity entity) {
        return entity == null ? NULL : new EntityValue(entity);
    }

    public @Nullable Entity resolve() {
        var server = MinecraftServer.getServer();
        if (!server.isSameThread()) throw new IllegalStateException("Entity queries require the server thread");
        Entity entity;
        if (dimension == null) {
            entity = server.getPlayerList().getPlayer(uuid);
        } else {
            var level = server.getLevel(dimension);
            entity = level == null ? null : level.getEntity(uuid);
        }
        return entity == null || entity.isRemoved() ? null : entity;
    }

    @Override public String getTypeString() { return "entity"; }
    @Override public boolean getBoolean() { return true; }
    @Override public boolean equals(Object other) { return other instanceof EntityValue value && uuid.equals(value.uuid); }
    @Override public int hashCode() { return uuid.hashCode(); }

    @Override
    public String getString() {
        Entity entity = resolve();
        return entity == null ? uuid.toString() : entity.getName().getString();
    }

    @Override
    public Tag toTag(boolean force, RegistryAccess regs) {
        throw new IncompatibleTypeException(this);
    }

    @Override
    public Value in(Value key) {
        if (key instanceof ListValue list) return query(list.getItems());
        return query(List.of(key));
    }

    public Value position() {
        Entity entity = resolve();
        return entity == null ? NULL : vector(entity.position());
    }

    private static Value vector(Vec3 vec) {
        return ListValue.fromTriple(vec.x, vec.y, vec.z);
    }

    private static Value identifier(Identifier id) {
        return StringValue.of(id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) ? id.getPath() : id.toString());
    }

    public Value query(List<Value> args) {
        if (args.isEmpty()) throw new InternalExpressionException("Missing entity feature");
        String feature = args.getFirst().getString().toLowerCase(Locale.ROOT);
        Entity e = resolve();
        if (feature.equals("removed")) return BooleanValue.of(e == null);
        if (feature.equals("uuid")) return StringValue.of(uuid.toString());
        if (e == null) return NULL;
        return switch (feature) {
            case "id" -> NumericValue.of(e.getId());
            case "name" -> StringValue.of(e.getName().getString());
            case "display_name" -> StringValue.of(e.getDisplayName().getString());
            case "command_name" -> StringValue.of(e.getScoreboardName());
            case "custom_name" -> e.hasCustomName() ? StringValue.of(e.getCustomName().getString()) : NULL;
            case "type" -> identifier(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()));
            case "category" -> StringValue.of(e.getType().getCategory().getName());
            case "dimension" -> identifier(e.level().dimension().identifier());
            case "pos" -> vector(e.position());
            case "location" -> ListValue.ofNums(e.getX(), e.getY(), e.getZ(), e.getYRot(), e.getXRot());
            case "x" -> NumericValue.of(e.getX());
            case "y" -> NumericValue.of(e.getY());
            case "z" -> NumericValue.of(e.getZ());
            case "motion" -> vector(e.getDeltaMovement());
            case "motion_x" -> NumericValue.of(e.getDeltaMovement().x);
            case "motion_y" -> NumericValue.of(e.getDeltaMovement().y);
            case "motion_z" -> NumericValue.of(e.getDeltaMovement().z);
            case "yaw" -> NumericValue.of(e.getYRot());
            case "pitch" -> NumericValue.of(e.getXRot());
            case "head_yaw" -> e instanceof LivingEntity ? NumericValue.of(e.getYHeadRot()) : NULL;
            case "body_yaw" -> e instanceof LivingEntity living ? NumericValue.of(living.yBodyRot) : NULL;
            case "look" -> vector(e.getLookAngle());
            case "facing" -> {
                long index = args.size() == 1 ? 0 : NumericValue.asNumber(args.get(1)).getLong();
                if (index < -6 || index > 5) throw new InternalExpressionException("Facing order must be between -6 and 5");
                yield StringValue.of(Direction.orderedByNearest(e)[Math.floorMod(index, 6)].getSerializedName());
            }
            case "height" -> NumericValue.of(e.getDimensions(Pose.STANDING).height());
            case "width" -> NumericValue.of(e.getDimensions(Pose.STANDING).width());
            case "eye_height" -> NumericValue.of(e.getEyeHeight());
            case "age" -> NumericValue.of(e.tickCount);
            case "holds" -> InventoryAccess.held(e, args);
            case "item" -> e instanceof ItemEntity drop ? InventoryAccess.snapshot(drop.getItem())
                : e instanceof ItemFrame frame ? InventoryAccess.snapshot(frame.getItem()) : NULL;
            case "count" -> e instanceof ItemEntity drop ? NumericValue.of(drop.getItem().getCount()) : NULL;
            case "pickup_delay" -> e instanceof ItemEntity drop ? NumericValue.of(drop.pickupDelay) : NULL;
            case "health" -> e instanceof LivingEntity living ? NumericValue.of(living.getHealth()) : NULL;
            case "is_baby" -> e instanceof LivingEntity living ? BooleanValue.of(living.isBaby()) : NULL;
            case "air" -> NumericValue.of(e.getAirSupply());
            case "on_ground" -> BooleanValue.of(e.onGround());
            case "is_burning" -> BooleanValue.of(e.isOnFire());
            case "fire" -> NumericValue.of(e.getRemainingFireTicks());
            case "is_freezing" -> BooleanValue.of(e.isFullyFrozen());
            case "frost" -> NumericValue.of(e.getTicksFrozen());
            case "silent" -> BooleanValue.of(e.isSilent());
            case "gravity" -> BooleanValue.of(!e.isNoGravity());
            case "pose" -> StringValue.of(e.getPose().name().toLowerCase(Locale.ROOT));
            case "sneaking" -> BooleanValue.of(e.isShiftKeyDown());
            case "sprinting" -> BooleanValue.of(e.isSprinting());
            case "swimming" -> BooleanValue.of(e.isSwimming());
            case "is_riding" -> BooleanValue.of(e.isPassenger());
            case "is_ridden" -> BooleanValue.of(e.isVehicle());
            case "mount" -> of(e.getVehicle());
            case "passengers" -> ListValue.wrap(e.getPassengers().stream().map(EntityValue::of));
            case "tags", "scoreboard_tags" -> ListValue.wrap(e.entityTags().stream().map(StringValue::of));
            case "has_tag", "has_scoreboard_tag" -> {
                if (args.size() != 2) throw new InternalExpressionException("Expected a scoreboard tag");
                yield BooleanValue.of(e.entityTags().contains(args.get(1).getString()));
            }
            case "team" -> e.getTeam() == null ? NULL : StringValue.of(e.getTeam().getName());
            case "language" -> e instanceof ServerPlayer p ? StringValue.of(p.clientInformation().language()) : NULL;
            case "gamemode" -> e instanceof ServerPlayer p ? StringValue.of(p.gameMode.getGameModeForPlayer().getName()) : NULL;
            case "gamemode_id" -> e instanceof ServerPlayer p ? NumericValue.of(p.gameMode.getGameModeForPlayer().getId()) : NULL;
            case "ping" -> e instanceof ServerPlayer p && p.connection != null ? NumericValue.of(p.connection.latency()) : NULL;
            case "hunger" -> e instanceof ServerPlayer p ? NumericValue.of(p.getFoodData().getFoodLevel()) : NULL;
            case "saturation" -> e instanceof ServerPlayer p ? NumericValue.of(p.getFoodData().getSaturationLevel()) : NULL;
            case "xp" -> e instanceof ServerPlayer p ? NumericValue.of(p.totalExperience) : NULL;
            case "xp_level" -> e instanceof ServerPlayer p ? NumericValue.of(p.experienceLevel) : NULL;
            case "xp_progress" -> e instanceof ServerPlayer p ? NumericValue.of(p.experienceProgress) : NULL;
            case "selected_slot" -> e instanceof ServerPlayer p ? NumericValue.of(p.getInventory().getSelectedSlot()) : NULL;
            case "flying" -> e instanceof ServerPlayer p ? BooleanValue.of(p.getAbilities().flying) : NULL;
            case "may_fly" -> e instanceof ServerPlayer p ? BooleanValue.of(p.getAbilities().mayfly) : NULL;
            case "may_build" -> e instanceof ServerPlayer p ? BooleanValue.of(p.getAbilities().mayBuild) : NULL;
            case "insta_build" -> e instanceof ServerPlayer p ? BooleanValue.of(p.getAbilities().instabuild) : NULL;
            case "fly_speed" -> e instanceof ServerPlayer p ? NumericValue.of(p.getAbilities().getFlyingSpeed()) : NULL;
            case "walk_speed" -> e instanceof ServerPlayer p ? NumericValue.of(p.getAbilities().getWalkingSpeed()) : NULL;
            default -> throw new InternalExpressionException("Unknown entity feature: " + feature);
        };
    }
}
