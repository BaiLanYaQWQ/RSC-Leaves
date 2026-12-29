// SPDX-License-Identifier: MIT
package carpet.script.external;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Query Moonrise's live entity lookup on the server thread, including preexisting entities. */
public final class ScarpetEntityIndex {
    private ScarpetEntityIndex() {
    }

    public static List<Entity> entities(ServerLevel world) {
        return ScarpetRuntime.atGlobal(world.getServer(), () -> {
            var snapshot = new ArrayList<Entity>();
            world.getAllEntities().forEach(snapshot::add);
            return List.copyOf(snapshot);
        });
    }

    public static Entity reference(ServerLevel world, UUID identity) {
        return ScarpetRuntime.atGlobal(world.getServer(), () -> world.getEntity(identity));
    }
}
