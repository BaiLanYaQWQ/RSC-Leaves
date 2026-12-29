package org.leavesmc.leaves.carpet.config.modules;

import org.leavesmc.leaves.config.annotations.GlobalConfig;

/** Rule declarations from Lophine ver/26.3 (be99dfe); behaviour patches are separate. */
public final class FakePlayerCompatConfig {
    private FakePlayerCompatConfig() {}

    @GlobalConfig("carpet.commandPlayer")
    public static volatile String commandPlayer = "ops";

    @GlobalConfig("carpet.fakePlayerResident")
    public static volatile boolean fakePlayerResident = false;

    @GlobalConfig("carpet.openFakePlayerInventory")
    public static volatile boolean openFakePlayerInventory = false;

    @GlobalConfig("tis.fakePlayerTicksLikeRealPlayer")
    public static volatile boolean fakePlayerTicksLikeRealPlayer = false;

    @GlobalConfig("ams.fakePlayerDefaultSurvivalMode")
    public static volatile boolean fakePlayerDefaultSurvivalMode = false;

    @GlobalConfig("ams.fakePlayerInteractLikeClient")
    public static volatile boolean fakePlayerInteractLikeClient = false;

    @GlobalConfig("carpet.fakePlayerAutoReplaceTool")
    public static volatile boolean fakePlayerAutoReplaceTool = false;

    @GlobalConfig("carpet.fakePlayerAutoReplenishment")
    public static volatile boolean fakePlayerAutoReplenishment = false;

    @GlobalConfig("carpet.fakePlayerAutoReplenishmentFormShulkerBox")
    public static volatile boolean fakePlayerAutoReplenishmentFormShulkerBox = false;

    @GlobalConfig("carpet.fakePlayerAutoFish")
    public static volatile boolean fakePlayerAutoFish = false;

    @GlobalConfig("carpet.fakePlayerReloadAction")
    public static volatile boolean fakePlayerReloadAction = false;
}
