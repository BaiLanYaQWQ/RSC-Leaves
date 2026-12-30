// SPDX-License-Identifier: MIT
package carpet.script.external;

import carpet.script.exception.InternalExpressionException;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Keep retirement events bound to the captured entity, even after another player reuses its UUID.
 */
public final class ScarpetRetiredActors {
    private record Location(ServerLevel world, BlockPos position, boolean removed) {
    }

    public record LastOwner(ServerLevel world, BlockPos position) {
    }

    public static LastOwner lastOwner(Entity entity) {
        Location location = LOCATIONS.get(entity);
        return location == null ? null : new LastOwner(location.world(), location.position());
    }

    public static boolean matchesLastOwner(Entity entity, LastOwner owner) {
        Location current = LOCATIONS.get(entity);
        return current != null && current.world() == owner.world() && current.position().equals(owner.position());
    }

    private static final WeakIdentityMap<Entity, Location> LOCATIONS = new WeakIdentityMap<>();

    private ScarpetRetiredActors() {
    }

    /**
     * Called on the actual owner before and after Native removal, or while capturing a retirement event.
     */
    public static void capture(Entity entity) {
        if (entity.level() instanceof ServerLevel world)
            LOCATIONS.put(entity, new Location(world, entity.blockPosition().immutable(), entity.isRemoved()));
    }

    public static boolean knownRetired(Entity entity) {
        Location location = LOCATIONS.get(entity);
        return location != null && location.removed();
    }

    public static <T> CompletableFuture<T> accessFuture(Entity entity, Supplier<T> operation) {
        return ScarpetRuntime.atGlobalFuture(MinecraftServer.getServer(), () -> accessOnServer(entity, operation));
    }

    public static <T> T access(Entity entity, Supplier<T> operation) {
        return ScarpetRuntime.atGlobal(MinecraftServer.getServer(), () -> accessOnServer(entity, operation));
    }

    // A player can retire between queuing a callback and executing its first query. Leaves
    // owns both states on the server thread. Decide there, within a single native operation:
    // a failed live-entity probe would also fail the enclosing event's work receipt.
    private static <T> T accessOnServer(Entity entity, Supplier<T> operation) {
        if (entity.isRemoved() && LOCATIONS.get(entity) == null)
            throw new InternalExpressionException("Entity retired before scarpet operation");
        try {
            return operation.get();
        } finally {
            capture(entity);
        }
    }
}
