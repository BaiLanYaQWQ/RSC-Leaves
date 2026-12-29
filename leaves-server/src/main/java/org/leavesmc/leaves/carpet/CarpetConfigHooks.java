package org.leavesmc.leaves.carpet;

import org.leavesmc.leaves.config.GlobalConfigManager;
import org.leavesmc.leaves.config.VerifiedConfig;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause;
import org.leavesmc.leaves.protocol.CarpetServerProtocol;

import java.util.Locale;
import java.util.Map;

/** Existing Leaves settings remain authoritative: never create a second writable copy. */
public final class CarpetConfigHooks {
    static final Map<String, String> SHARED = Map.of(
        "movableAmethyst", "modify.movable-budding-amethyst",
        "creativeNoClip", "modify.creative-no-clip",
        "renewableCoral", "modify.renewable-coral",
        "renewableDeepslate", "modify.renewable-deepslate",
        "renewableSponges", "modify.renewable-sponges",
        "hopperCounters", "modify.hopper-counter.enable",
        "hopperCountersUnlimitedSpeed", "modify.hopper-counter.unlimited-speed"
    );

    private CarpetConfigHooks() {}

    static VerifiedConfig shared(String name) {
        return GlobalConfigManager.getVerifiedConfig(SHARED.get(name));
    }

    static Object read(String name) {
        Object value = shared(name).get();
        return value instanceof Enum<?> e ? e.name().toLowerCase(Locale.ROOT) : value;
    }

    public static void afterSet(VerifiedConfig config, Cause cause, boolean persist) {
        if (!CarpetConfigLifecycle.initialized()) return;
        if (config.path().equals("settings.protocol.leaves-carpet-support")) {
            CarpetServerProtocol.refreshSessions();
        } else if (config.path().startsWith("settings.protocol.pca.")) {
            CarpetServerProtocol.CarpetRules.refreshPca();
        }
        SHARED.forEach((name, path) -> {
            if (config.path().equals(GlobalConfigManager.CONFIG_START + path)) {
                CarpetRuleChanges.applyShared(name, read(name), cause, persist);
            }
        });
    }
}
