package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Tracks loaded entities by UUID without holding player, level or command references. */
public final class CarpetOrgNavigation {
    private static final Map<ServerPlayer, Destination> ACTIVE = new WeakHashMap<>();

    private static final class Destination {
        final UUID entity;
        final CarpetOrgWaypointStore.Waypoint point;
        final boolean keep;
        String previousDimension;
        Vec3 previousPosition;
        int previousId;

        Destination(UUID entity, CarpetOrgWaypointStore.Waypoint point, boolean keep) {
            this.entity = entity;
            this.point = point;
            this.keep = keep;
        }
    }

    private CarpetOrgNavigation() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root = Commands.literal("navigate").requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandNavigate));
        for (String kind : java.util.List.of("entity", "player")) {
            root.then(Commands.literal(kind).then(Commands.argument(kind, kind.equals("player") ? EntityArgument.player() : EntityArgument.entity())
                    .executes(context -> entity(context.getSource(), kind.equals("player") ? CarpetOrgCommands.player(context, kind) : EntityArgument.getEntity(context, kind), false))
                    .then(Commands.literal("continue").executes(context -> entity(context.getSource(), kind.equals("player") ? CarpetOrgCommands.player(context, kind) : EntityArgument.getEntity(context, kind), true)))));
        }
        root.then(Commands.literal("uuid").then(Commands.argument("uuid", UuidArgument.uuid()).executes(context -> uuid(context.getSource(), UuidArgument.getUuid(context, "uuid")))));
        root.then(Commands.literal("waypoint").requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandLocations))
                .then(Commands.argument("waypoint", StringArgumentType.string()).suggests(CarpetOrgLocations.names()).executes(context -> waypointFile(context.getSource(), StringArgumentType.getString(context, "waypoint")))));
        root.then(Commands.literal("blockPos").then(Commands.argument("blockPos", BlockPosArgument.blockPos()).executes(context -> block(context.getSource(), BlockPosArgument.getBlockPos(context, "blockPos")))));
        root.then(Commands.literal("spawnpoint").executes(context -> spawnpoint(context.getSource())));
        root.then(Commands.literal("death").requires(source -> CarpetOrgPermissions.allowed(source, "navigate.death")).executes(context -> death(context.getSource(), context.getSource().getPlayerOrException()))
                .then(Commands.argument("player", EntityArgument.player()).executes(context -> death(context.getSource(), CarpetOrgCommands.player(context, "player")))));
        root.then(Commands.literal("stop").executes(context -> stop(context.getSource())));
        dispatcher.register(root);
    }

    private static int start(CommandSourceStack source, Destination destination) throws CommandSyntaxException {
        var player = source.getPlayerOrException();
        if (!CarpetOrgCommands.controls(source, player)) return 0;
        ACTIVE.put(player, destination);
        CarpetOrgNavigationProtocol.clear(player);
        tick(player);
        return 1;
    }

    private static int entity(CommandSourceStack source, Entity target, boolean keep) throws CommandSyntaxException {
        if (target.isRemoved() || target instanceof ServerPlayer other && !CarpetOrgCommands.available(other)) return 0;
        return start(source, new Destination(target.getUUID(), null, keep));
    }

    private static int uuid(CommandSourceStack source, UUID id) throws CommandSyntaxException {
        Entity target = source.getLevel().getEntityInAnyDimension(id);
        if (target == null) throw EntityArgument.NO_ENTITIES_FOUND.create();
        return entity(source, target, false);
    }

    private static int waypointFile(CommandSourceStack source, String name) throws CommandSyntaxException {
        try {
            return start(source, new Destination(null, CarpetOrgLocations.store(source.getServer()).load(name), false));
        } catch (java.io.IOException | RuntimeException failure) {
            source.sendFailure(Component.literal("Cannot load waypoint " + name));
            return 0;
        }
    }

    private static int block(CommandSourceStack source, BlockPos pos) throws CommandSyntaxException {
        return point(source, "", source.getPlayerOrException().level().dimension().identifier().toString(), pos);
    }

    private static int point(CommandSourceStack source, String label, String dimension, BlockPos pos) throws CommandSyntaxException {
        return start(source, new Destination(null, new CarpetOrgWaypointStore.Waypoint(label, pos.immutable(), dimension, "", "", null), false));
    }

    private static int spawnpoint(CommandSourceStack source) throws CommandSyntaxException {
        var respawn = source.getPlayerOrException().getRespawnConfig();
        if (respawn == null) return missing(source, "No personal spawn point");
        var data = respawn.respawnData();
        return point(source, "Spawn", data.dimension().identifier().toString(), data.pos());
    }

    private static int death(CommandSourceStack source, ServerPlayer selected) throws CommandSyntaxException {
        var data = selected.getLastDeathLocation();
        if (data.isEmpty()) return missing(source, "No death location");
        return point(source, selected.getScoreboardName(), data.get().dimension().identifier().toString(), data.get().pos());
    }

    private static int missing(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    private static int stop(CommandSourceStack source) throws CommandSyntaxException {
        var player = source.getPlayerOrException();
        ACTIVE.remove(player);
        CarpetOrgNavigationProtocol.clearManager(player);
        player.sendOverlayMessage(Component.empty());
        return 1;
    }

    public static boolean navigating(ServerPlayer player) {
        return ACTIVE.containsKey(player);
    }

    public static void tick(ServerPlayer player) {
        Destination target = ACTIVE.get(player);
        if (target == null) return;
        if (player.isRemoved() || player.hasDisconnected()
                || !CarpetCommandPermissions.canUse(player.createCommandSourceStack(), GeneralCompatConfig.commandNavigate)) {
            ACTIVE.remove(player);
            if (!player.hasDisconnected()) CarpetOrgNavigationProtocol.clearManager(player);
            return;
        }

        String current = player.level().dimension().identifier().toString();
        String dimension, name;
        Vec3 position;
        int id = -1;
        boolean opposite = false;
        if (target.entity != null) {
            Entity tracked = player.level().getEntityInAnyDimension(target.entity);
            if (tracked == null || tracked.isRemoved()) {
                ACTIVE.remove(player);
                player.sendOverlayMessage(Component.literal("Target is unavailable"));
                CarpetOrgNavigationProtocol.clearManager(player);
                return;
            }
            dimension = tracked.level().dimension().identifier().toString();
            name = tracked.getDisplayName().getString();
            position = tracked.position();
            id = tracked.getId();
        } else {
            dimension = target.point.dimension();
            position = Vec3.atCenterOf(target.point.position());
            name = target.point.name();
            if (target.point.another() != null && (("minecraft:overworld".equals(current) && "minecraft:the_nether".equals(dimension))
                    || ("minecraft:the_nether".equals(current) && "minecraft:overworld".equals(dimension)))) {
                opposite = true;
                dimension = current;
                position = Vec3.atCenterOf(target.point.another());
            }
        }

        var display = BlockPos.containing(position);
        int distance = (int) Math.round(Math.sqrt(player.blockPosition().distSqr(display)));
        if (!target.keep && !opposite && current.equals(dimension) && distance <= 8) {
            ACTIVE.remove(player);
            player.sendOverlayMessage(Component.literal("Reached destination"));
            CarpetOrgNavigationProtocol.clearManager(player);
            return;
        }
        if (!position.equals(target.previousPosition) || !dimension.equals(target.previousDimension) || id != target.previousId) {
            target.previousPosition = position;
            target.previousDimension = dimension;
            target.previousId = id;
            CarpetOrgNavigationProtocol.update(player, position, dimension, id);
        }
        var label = Component.literal((name.isEmpty() ? "" : name + " ") + "[" + display.toShortString() + "]");
        if (opposite) label.withStyle(ChatFormatting.ITALIC);
        if (current.equals(dimension)) {
            double yaw = Mth.wrapDegrees(player.getYRot() + Math.toDegrees(Math.atan2(position.x - player.getX(), position.z - player.getZ())));
            int count = Math.abs(yaw) <= 3 ? 0 : Math.abs(yaw) <= 60 ? 1 : Math.abs(yaw) <= 100 ? 2 : 3;
            double pitch = player.getXRot() + Math.toDegrees(Math.atan2(position.y - player.getEyeY(),
                Math.hypot(player.getX() - position.x, player.getZ() - position.z)));
            player.sendOverlayMessage(Component.literal(yaw > 0 ? "<".repeat(count) : "").append(label)
                .append(pitch < -5 ? " ↓ " : pitch > 5 ? " ↑ " : " ").append(distance + " m")
                .append(yaw < 0 ? ">".repeat(count) : ""));
        } else player.sendOverlayMessage(Component.literal(dimension + " ").append(label));
    }
}
