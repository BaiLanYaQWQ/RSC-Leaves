package org.leavesmc.leaves.carpet.config.modules;

import org.leavesmc.leaves.config.annotations.GlobalConfig;

/** Rule declarations from Lophine ver/26.3 (be99dfe); behaviour patches are separate. */
public final class RemovedConfig {
    private RemovedConfig() {}

    @GlobalConfig("carpet.removed")
    public static volatile boolean enabled = true;
}
