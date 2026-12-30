// SPDX-License-Identifier: MIT
package carpet.script.external;

import ca.spottedleaf.moonrise.common.util.TickThread;
import carpet.script.exception.InternalExpressionException;
import carpet.script.value.EntityValue;
import carpet.script.value.ListValue;
import carpet.script.value.Value;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * Leaves owns live entity lookups on the server thread. Each query takes one snapshot there.
 */
public final class EntityActors {
    private record Match(Entity entity, double distance) {
    }

    private record Location(ServerLevel world, BlockPos position) {
    }

    private EntityActors() {
    }

    private static List<ServerPlayer> online(MinecraftServer server) {
        // Unlike Carpet's integrated fake players, Leaves bots have a separate index.
        List<ServerPlayer> players = new ArrayList<>(server.getPlayerList().getPlayers());
        for (var bot : server.getBotList().bots) {
            if (bot.isCarpetBot()) players.add(bot);
        }
        return players;
    }

    private static List<? extends Entity> candidates(CommandSourceStack source, EntitySelector selector) {
        if (selector.isSelfSelector()) return source.getEntity() == null ? List.of() : List.of(source.getEntity());
        if (!selector.includesEntities()) return online(source.getServer());
        if (selector.isWorldLimited() && selector.carpetEntityUuid() == null && selector.carpetPlayerName() == null)
            return ScarpetEntityIndex.entities(source.getLevel());
        List<Entity> entities = new ArrayList<>();
        for (ServerLevel world : source.getServer().getAllLevels()) entities.addAll(ScarpetEntityIndex.entities(world));
        return entities;
    }

    public static List<ServerPlayer> players(MinecraftServer server, ServerLevel world, Predicate<ServerPlayer> predicate) {
        return ScarpetRuntime.atGlobal(server, () -> online(server).stream()
                .filter(player -> !player.isRemoved() && (world == null || player.level() == world) && predicate.test(player))
                .toList());
    }

    public static net.minecraft.world.entity.player.Player nearestPlayer(ServerLevel world, Vec3 position) {
        return ScarpetRuntime.atGlobal(world.getServer(), () -> online(world.getServer()).stream()
                .filter(player -> player.level() == world && net.minecraft.world.entity.EntitySelector.ENTITY_STILL_ALIVE.test(player))
                .min(Comparator.comparingDouble(player -> player.distanceToSqr(position))).orElse(null));
    }

    public static ServerPlayer player(MinecraftServer server, String name) {
        return ScarpetRuntime.atGlobal(server, () -> {
            ServerPlayer player = server.getPlayerList().getPlayerByName(name);
            return player == null || player.isRemoved() ? null : player;
        });
    }

    public static Entity byId(ServerLevel world, Integer id, UUID uuid) {
        return ScarpetRuntime.atGlobal(world.getServer(), () -> {
            Entity entity = id == null ? world.getEntity(uuid) : world.getEntity(id);
            return entity == null || entity.isRemoved() || entity.level() != world ? null : entity;
        });
    }

    public static List<Entity> entities(ServerLevel world, EntityTypeTest<Entity, ?> type, Predicate<? super Entity> predicate, AABB area) {
        return ScarpetRuntime.atGlobal(world.getServer(), () -> {
            Predicate<Entity> matches = entity -> !entity.isRemoved() && entity.level() == world && predicate.test(entity);
            if (area != null) return List.<Entity>copyOf(world.getEntities(type, area, matches));
            return ScarpetEntityIndex.entities(world).stream()
                    .filter(entity -> type.tryCast(entity) != null && matches.test(entity)).toList();
        });
    }

    public static List<Entity> select(CommandSourceStack source, EntitySelector selector) {
        List<Match> selected = ScarpetRuntime.atGlobal(source.getServer(), () -> {
            Entity caller = source.getEntity();
            if (caller != null && caller.isRemoved()) ScarpetRuntime.checkCapturedSelectorPermissions(source, selector);
            else {
                try {
                    selector.carpetCheckSelectorPermissions(source);
                } catch (RuntimeException failure) {
                    throw new InternalExpressionException("Entity selector permissions rejected: " + failure.getMessage());
                }
            }
            Vec3 position = selector.carpetSelectorAnchor(source.getPosition());
            var features = source.enabledFeatures();
            UUID callerId = caller == null ? null : caller.getUUID();
            Set<UUID> found = new HashSet<>();
            List<Match> result = new ArrayList<>();
            for (Entity entity : candidates(source, selector)) {
                if (!entity.isRemoved() && selector.carpetMatchesScarpet(entity, source.getPosition(), source.getLevel(), callerId, features)
                        && found.add(entity.getUUID())) {
                    result.add(new Match(entity, entity.distanceToSqr(position)));
                }
            }
            return result;
        });
        switch (selector.carpetSelectorOrderKind()) {
            case 1 -> selected.sort(Comparator.comparingDouble(Match::distance));
            case 2 -> selected.sort(Comparator.comparingDouble(Match::distance).reversed());
            case 3 -> java.util.Collections.shuffle(selected);
            default -> {
            }
        }
        return selected.subList(0, Math.min(selector.getMaxResults(), selected.size())).stream().map(Match::entity).toList();
    }

    private static EntityValue fixed(Entity entity) {
        return new EntityValue(entity) {
            @Override
            public Entity getEntity() {
                return entity;
            }
        };
    }

    private static Value detachReferences(Value value, List<Entity> related) {
        if (value instanceof EntityValue ev) {
            Entity entity = ev.getEntity();
            related.add(entity);
            return fixed(entity);
        }
        if (value instanceof ListValue list) {
            List<Value> values = new ArrayList<>();
            for (Value element : list.getItems()) values.add(detachReferences(element, related));
            return ListValue.wrap(values);
        }
        return value;
    }

    /**
     * Execute passenger mutations only while all related entities belong to one acquired region.
     */
    public static boolean relationship(Entity source, String action, Value value, BiConsumer<Entity, Value> operation) {
        if (!java.util.Set.of("mount", "mount_passengers", "dismount", "drop_passengers").contains(action))
            return false;
        List<Entity> related = new ArrayList<>();
        related.add(source);
        Value captured = detachReferences(value, related);
        related.addAll(ScarpetRetiredActors.access(source, () -> {
            List<Entity> result = new ArrayList<>(source.getPassengers());
            Entity vehicle = source.getVehicle();
            if (vehicle != null) result.add(vehicle);
            return result;
        }));
        for (int attempt = 0; attempt < 8; attempt++) {
            List<Location> locations = new ArrayList<>();
            for (Entity entity : related)
                locations.add(ScarpetRetiredActors.access(entity, () -> new Location((ServerLevel) entity.level(), entity.blockPosition().immutable())));
            ServerLevel world = locations.getFirst().world();
            if (locations.stream().anyMatch(location -> location.world() != world))
                throw new InternalExpressionException("Passenger operations require entities in the same dimension");
            int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (Location location : locations) {
                int x = location.position().getX() >> 4, z = location.position().getZ() >> 4;
                minX = Math.min(minX, x);
                minZ = Math.min(minZ, z);
                maxX = Math.max(maxX, x);
                maxZ = Math.max(maxZ, z);
            }
            boolean completed = ScarpetRuntime.withArea(world, minX, minZ, maxX, maxZ, () -> {
                for (Entity entity : related)
                    if (entity.level() != world
                            || !TickThread.isTickThreadFor(entity) && !(ScarpetRetiredActors.knownRetired(entity) && TickThread.isTickThreadFor(world, entity.blockPosition()))
                            || entity.isRemoved() && !ScarpetRetiredActors.knownRetired(entity)) return false;
                try {
                    operation.accept(source, captured);
                    return true;
                } finally {
                    for (Entity entity : related) ScarpetRetiredActors.capture(entity);
                }
            });
            if (completed) return true;
        }
        throw new InternalExpressionException("Entities kept changing regions during passenger operation");
    }
}
