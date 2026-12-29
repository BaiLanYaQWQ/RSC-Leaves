package org.leavesmc.leaves.carpet.config.modules;

import org.leavesmc.leaves.config.annotations.GlobalConfig;

/** Rule declarations from Lophine ver/26.3 (be99dfe); behaviour patches are separate. */
public final class WoolHopperCounterConfig {
    private WoolHopperCounterConfig() {}

    @GlobalConfig("carpet.hopperCounters")
    public static volatile boolean hopperCounters = false;

    @GlobalConfig("tis.hopperCountersUnlimitedSpeed")
    public static volatile boolean hopperCountersUnlimitedSpeed = false;
}
