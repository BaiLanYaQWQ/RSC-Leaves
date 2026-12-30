// SPDX-License-Identifier: MIT
package carpet.script.external;

import net.minecraft.server.MinecraftServer;

/** Use the normal Leaves save path, including player data, level metadata and disk flush. */
public final class ScarpetWorldSave {
    private ScarpetWorldSave() {}

    public static void save(MinecraftServer server) {
        ScarpetRuntime.atGlobal(server, () -> server.saveEverything(true, true, true));
    }
}
