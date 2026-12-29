package org.leavesmc.leaves.carpet.config.modules;

import org.leavesmc.leaves.config.annotations.GlobalConfig;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.SignalGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/** Rule declarations from Lophine ver/26.3 (be99dfe); behaviour patches are separate. */
public final class GeneralCompatConfig {
    private GeneralCompatConfig() {}

    @GlobalConfig("org.commandFinder")
    public static volatile String commandFinder = "true";

    @GlobalConfig("org.playerCommandOpenPlayerInventoryOption")
    public static volatile String playerCommandOpenPlayerInventoryOption = "fake_player";

    @GlobalConfig("org.commandMail")
    public static volatile String commandMail = "ops";

    @GlobalConfig("org.commandPlayerManager")
    public static volatile String commandPlayerManager = "ops";

    @GlobalConfig("org.playerManagerForceComment")
    public static volatile boolean playerManagerForceComment = false;

    @GlobalConfig("org.fakePlayerSpawnMemoryLeakFix")
    public static volatile boolean fakePlayerSpawnMemoryLeakFix = false;

    @GlobalConfig("tis.wetExplosionReintroduced")
    public static volatile boolean wetExplosionReintroduced = false;

    @GlobalConfig("org.displayPlayerSummoner")
    public static volatile boolean displayPlayerSummoner = false;

    @GlobalConfig("org.commandPlayerAction")
    public static volatile String commandPlayerAction = "ops";

    @GlobalConfig("org.fakePlayerActionKeepItem")
    public static volatile boolean fakePlayerActionKeepItem = false;

    @GlobalConfig("org.fakePlayerMaxItemOperationCount")
    public static volatile int fakePlayerMaxItemOperationCount = 3;

    @GlobalConfig("org.quickSettingFakePlayerCraft")
    public static volatile String quickSettingFakePlayerCraft = "false";

    @GlobalConfig("org.playerCommandTeleportFakePlayer")
    public static volatile String playerCommandTeleportFakePlayer = "false";

    @GlobalConfig("org.playerCommandSummonMannequin")
    public static volatile String playerCommandSummonMannequin = "false";

    @GlobalConfig("tis.cauldronBlockItemInteractFix")
    public static volatile boolean cauldronBlockItemInteractFix = false;

    @GlobalConfig("tis.chunkUpdatePacketThreshold")
    public static volatile int chunkUpdatePacketThreshold = 64;

    @GlobalConfig("tis.deobfuscateCrashReportStackTrace")
    public static volatile boolean deobfuscateCrashReportStackTrace = false;

    @GlobalConfig("tis.entityBrainMemoryUnfreedFix")
    public static volatile boolean entityBrainMemoryUnfreedFix = false;

    @GlobalConfig("tis.entityChunkSectionIndexXOverflowFix")
    public static volatile boolean entityChunkSectionIndexXOverflowFix = false;

    @GlobalConfig("tis.minecartFullDropBackport")
    public static volatile boolean minecartFullDropBackport = false;

    @GlobalConfig("tis.yeetAsyncTaskExecutionDelay")
    public static volatile boolean yeetAsyncTaskExecutionDelay = false;

    @GlobalConfig("tis.visualizeProjectileLoggerEnabled")
    public static volatile boolean visualizeProjectileLoggerEnabled = false;

    @GlobalConfig("carpet.commandScript")
    public static volatile String commandScript = "true";

    @GlobalConfig("carpet.commandScriptACE")
    public static volatile String commandScriptACE = "ops";

    @GlobalConfig("carpet.scriptsAutoload")
    public static volatile boolean scriptsAutoload = true;

    @GlobalConfig("carpet.scriptsDebugging")
    public static volatile boolean scriptsDebugging = false;

    @GlobalConfig("carpet.scriptsOptimization")
    public static volatile boolean scriptsOptimization = true;

    @GlobalConfig("carpet.scriptsAppStore")
    public static volatile String scriptsAppStore = "gnembon/scarpet/contents/programs";

    @GlobalConfig("tis.microTimingDyeMarker")
    public static volatile String microTimingDyeMarker = "true";

    @GlobalConfig("tis.microTimingTarget")
    public static volatile String microTimingTarget = "marker_only";

    @GlobalConfig("tis.microTimingTickDivision")
    public static volatile String microTimingTickDivision = "world_timer";

    @GlobalConfig("ams.amsNetworkProtocol")
    public static volatile boolean amsNetworkProtocol = false;

    @GlobalConfig("ams.blockHardnessSyncProtocol")
    public static volatile boolean blockHardnessSyncProtocol = false;

    @GlobalConfig("ams.amsTranslationMode")
    public static volatile String amsTranslationMode = "client";

    @GlobalConfig("ams.commandAmspDebug")
    public static volatile String commandAmspDebug = "false";

    @GlobalConfig("ams.commandGetClientPlayerFps")
    public static volatile String commandGetClientPlayerFps = "false";

    @GlobalConfig("ams.commandPacketInternetGroper")
    public static volatile String commandPacketInternetGroper = "false";

    @GlobalConfig("ams.commandCustomAntiFireItems")
    public static volatile String commandCustomAntiFireItems = "false";

    @GlobalConfig("ams.commandAnvilInteractionDisabled")
    public static volatile String commandAnvilInteractionDisabled = "false";

    @GlobalConfig("ams.commandCustomMovableBlock")
    public static volatile String commandCustomMovableBlock = "false";

    @GlobalConfig("ams.commandCustomBlockBlastResistance")
    public static volatile String commandCustomBlockBlastResistance = "false";

    @GlobalConfig("ams.commandCustomBlockHardness")
    public static volatile String commandCustomBlockHardness = "false";

    @GlobalConfig("ams.commandPlayerLeader")
    public static volatile String commandPlayerLeader = "false";

    @GlobalConfig("ams.commandPlayerNoNetherPortalTeleport")
    public static volatile String commandPlayerNoNetherPortalTeleport = "false";

    @GlobalConfig("ams.commandCustomCommandPermissionLevel")
    public static volatile String commandCustomCommandPermissionLevel = "false";

    @GlobalConfig("ams.commandSetPlayerPose")
    public static volatile String commandSetPlayerPose = "false";

    @GlobalConfig("ams.commandAtSomeOnePlayer")
    public static volatile String commandAtSomeOnePlayer = "false";

    @GlobalConfig("ams.commandCarpetExtensionModWikiHyperlink")
    public static volatile String commandCarpetExtensionModWikiHyperlink = "false";

    @GlobalConfig("tis.commandLifeTime")
    public static volatile String commandLifeTime = "true";

    @GlobalConfig("tis.lifeTimeTrackerConsidersMobcap")
    public static volatile boolean lifeTimeTrackerConsidersMobcap = true;

    @GlobalConfig("carpet.commandPerimeterInfo")
    public static volatile String commandPerimeterInfo = "true";

    @GlobalConfig("carpet.commandTrackAI")
    public static volatile String commandTrackAI = "ops";

    @GlobalConfig("carpet.creativeFlySpeed")
    public static volatile double creativeFlySpeed = 1.0;

    @GlobalConfig("carpet.creativeFlyDrag")
    public static volatile double creativeFlyDrag = 0.09;

    @GlobalConfig("carpet.cleanLogs")
    public static volatile boolean cleanLogs = false;

    @GlobalConfig("carpet.commandDraw")
    public static volatile String commandDraw = "ops";

    @GlobalConfig("ams.customBlockUpdateSuppressor")
    public static volatile String customBlockUpdateSuppressor = "none";

    @GlobalConfig("ams.renewableNetheriteScrap")
    public static volatile double renewableNetheriteScrap = 0.0;

    @GlobalConfig("ams.superLeash")
    public static volatile boolean superLeash = false;

    @GlobalConfig("ams.redstoneComponentSound")
    public static volatile boolean redstoneComponentSound = false;

    @GlobalConfig("ams.preventAdministratorCheat")
    public static volatile boolean preventAdministratorCheat = false;

    @GlobalConfig("ams.testRule")
    public static volatile boolean testRule = false;

    @GlobalConfig("tis.persistentLoggerSubscription")
    public static volatile boolean persistentLoggerSubscription = false;

    @GlobalConfig("tis.commandManipulate")
    public static volatile String commandManipulate = "false";

    @GlobalConfig("tis.manipulateBlockLimit")
    public static volatile int manipulateBlockLimit = 1000000;

    @GlobalConfig("carpet.commandInfo")
    public static volatile String commandInfo = "true";

    @GlobalConfig("carpet.carpets")
    public static volatile boolean carpets = false;

    @GlobalConfig("carpet.commandSpawn")
    public static volatile String commandSpawn = "ops";

    @GlobalConfig("tis.mobcapsDisplayIgnoreMisc")
    public static volatile boolean mobcapsDisplayIgnoreMisc = false;

    @GlobalConfig("tis.commandPossession")
    public static volatile String commandPossession = "ops";

    @GlobalConfig("tis.commandSpeedTest")
    public static volatile String commandSpeedTest = "false";

    @GlobalConfig("tis.speedTestCommandMaxTestSize")
    public static volatile int speedTestCommandMaxTestSize = 10;

    @GlobalConfig("org.openPlayerInventory")
    public static volatile String openPlayerInventory = "false";

    @GlobalConfig("org.playerCommandOpenPlayerInventoryGcaStyle")
    public static volatile boolean playerCommandOpenPlayerInventoryGcaStyle = true;

    @GlobalConfig("org.playerCommandOpenPlayerInventory")
    public static volatile String playerCommandOpenPlayerInventory = "false";

    @GlobalConfig("org.playerCommandCloseScreen")
    public static volatile boolean playerCommandCloseScreen = false;

    @GlobalConfig("tis.loggerMovement")
    public static volatile String loggerMovement = "ops";

    @GlobalConfig("tis.entityIdCounterLoggerSamplingDuration")
    public static volatile int entityIdCounterLoggerSamplingDuration = 100;

    @GlobalConfig("tis.lightQueueLoggerSamplingDuration")
    public static volatile int lightQueueLoggerSamplingDuration = 60;

    @GlobalConfig("tis.fakePlayerNamePrefix")
    public static volatile String fakePlayerNamePrefix = "#none";

    @GlobalConfig("tis.fakePlayerNameSuffix")
    public static volatile String fakePlayerNameSuffix = "#none";

    @GlobalConfig("tis.fakePlayerRemoteSpawning")
    public static volatile String fakePlayerRemoteSpawning = "true";

    @GlobalConfig("tis.commandPlayerActionPerTick")
    public static volatile String commandPlayerActionPerTick = "false";

    @GlobalConfig("org.simpleUpdateSkipper")
    public static volatile boolean simpleUpdateSkipper = false;

    @GlobalConfig("org.CCEUpdateSuppression")
    public static volatile String CCEUpdateSuppression = "false";

    @GlobalConfig("org.suppressionMismatchInDestroyBlockPosWarn")
    public static volatile boolean suppressionMismatchInDestroyBlockPosWarn = false;

    @GlobalConfig("tis.hopperXpCounters")
    public static volatile boolean hopperXpCounters = false;

    @GlobalConfig("org.commandItemShadowing")
    public static volatile String commandItemShadowing = "ops";

    @GlobalConfig("org.commandLocations")
    public static volatile String commandLocations = "ops";

    @GlobalConfig("org.commandNavigate")
    public static volatile String commandNavigate = "true";

    @GlobalConfig("org.maxLinesPerPage")
    public static volatile int maxLinesPerPage = 10;

    @GlobalConfig("tis.updateSkippingSimulator")
    public static volatile boolean updateSkippingSimulator = false;

    @GlobalConfig("tis.updateSuppressionSimulator")
    public static volatile String updateSuppressionSimulator = "false";

    @GlobalConfig("tis.soundSuppressionSimulator")
    public static volatile boolean soundSuppressionSimulator = false;

    @GlobalConfig("tis.yeetIdleMspt")
    public static volatile boolean yeetIdleMspt = false;

    @GlobalConfig("carpet.allowSpawningOfflinePlayers")
    public static volatile boolean allowSpawningOfflinePlayers = true;

    @GlobalConfig("carpet.allowListingFakePlayers")
    public static volatile boolean allowListingFakePlayers = false;

    @GlobalConfig("tis.commandRaid")
    public static volatile String commandRaid = "true";

    @GlobalConfig("tis.tickSprintZeroMeansStop")
    public static volatile boolean tickSprintZeroMeansStop = false;

    @GlobalConfig("tis.tickCommandCarpetfied")
    public static volatile boolean tickCommandCarpetfied = false;

    @GlobalConfig("tis.tickCommandEnhance")
    public static volatile boolean tickCommandEnhance = false;

    @GlobalConfig("tis.tickFreezeDeepCommand")
    public static volatile boolean tickFreezeDeepCommand = false;

    @GlobalConfig("tis.tickProfilerCommandsReintroduced")
    public static volatile boolean tickProfilerCommandsReintroduced = false;

    @GlobalConfig("tis.tickWarpCommandAsAnAlias")
    public static volatile boolean tickWarpCommandAsAnAlias = false;

    @GlobalConfig("carpet.commandProfile")
    public static volatile String commandProfile = "true";

    @GlobalConfig("org.commandXpTransfer")
    public static volatile String commandXpTransfer = "ops";

    @GlobalConfig("tis.ultraSecretSetting")
    public static volatile String ultraSecretSetting = "false";

    @GlobalConfig("tis.stopCommandDoubleConfirmation")
    public static volatile boolean stopCommandDoubleConfirmation = false;

    @GlobalConfig("tis.fillCommandModeEnhance")
    public static volatile String fillCommandModeEnhance = "true";

    @GlobalConfig("tis.commandRaycast")
    public static volatile String commandRaycast = "ops";

    @GlobalConfig("org.commandKillMe")
    public static volatile String commandKillMe = "ops";

    @GlobalConfig("org.commandRuleSearch")
    public static volatile String commandRuleSearch = "ops";

    @GlobalConfig("org.commandSpectator")
    public static volatile String commandSpectator = "ops";

    @GlobalConfig("org.commandCreeper")
    public static volatile String commandCreeper = "false";

    @GlobalConfig("tis.commandRefresh")
    public static volatile String commandRefresh = "true";

    @GlobalConfig("ams.fancyFakePlayerName")
    public static volatile String fancyFakePlayerName = "false";

    @GlobalConfig("ams.fakePlayerUseOfflinePlayerUUID")
    public static volatile boolean fakePlayerUseOfflinePlayerUUID = false;

    @GlobalConfig("ams.onlyOpCanSpawnRealPlayerInWhitelist")
    public static volatile boolean onlyOpCanSpawnRealPlayerInWhitelist = false;

    @GlobalConfig("ams.welcomeMessage")
    public static volatile boolean welcomeMessage = false;

    @GlobalConfig("tis.opPlayerNoCheat")
    public static volatile boolean opPlayerNoCheat = false;

    @GlobalConfig("tis.commandRemoveEntity")
    public static volatile String commandRemoveEntity = "ops";

    @GlobalConfig("tis.commandSleep")
    public static volatile String commandSleep = "ops";

    @GlobalConfig("org.applyToolEffectsImmediately")
    public static volatile boolean applyToolEffectsImmediately = false;

    @GlobalConfig("org.autoSyncPlayerStatus")
    public static volatile boolean autoSyncPlayerStatus = false;

    @GlobalConfig("org.recordServerCommand")
    public static volatile String recordServerCommand = "false";

    @GlobalConfig("org.fakePlayerAutoRestock")
    public static volatile boolean fakePlayerAutoRestock = false;

    @GlobalConfig("org.fakePlayerShulkerBoxItemHandling")
    public static volatile boolean fakePlayerShulkerBoxItemHandling = false;

    @GlobalConfig("org.fakePlayerKeepInventory")
    public static volatile boolean fakePlayerKeepInventory = false;

    @GlobalConfig("org.fakePlayerKeepInventoryCondition")
    public static volatile String fakePlayerKeepInventoryCondition = "unconditional";

    @GlobalConfig("tis.instantCommandBlock")
    public static volatile boolean instantCommandBlock = false;

    @GlobalConfig("tis.entityPathNavigationStuckDetectionUseRealTimeReintroduced")
    public static volatile boolean entityPathNavigationStuckDetectionUseRealTimeReintroduced = false;

    @GlobalConfig("tis.zombifiedPiglinDropLootIfAngryReintroduced")
    public static volatile boolean zombifiedPiglinDropLootIfAngryReintroduced = false;

    @GlobalConfig("tis.keepMobInLazyChunks")
    public static volatile boolean keepMobInLazyChunks = false;

    @GlobalConfig("tis.overspawningReintroduced")
    public static volatile boolean overspawningReintroduced = false;

    @GlobalConfig("ams.commandPlayerChunkLoadController")
    public static volatile String commandPlayerChunkLoadController = "false";

    @GlobalConfig("carpet.creativePlayersLoadChunks")
    public static volatile boolean creativePlayersLoadChunks = true;

    @GlobalConfig("ams.incompatibleNetworkProtocolWarningDisabled")
    public static volatile boolean incompatibleNetworkProtocolWarningDisabled = false;

    @GlobalConfig("ams.commandLocationTag")
    public static volatile String commandLocationTag = "false";

    @GlobalConfig("ams.commandNoteblockChunkloader")
    public static volatile String commandNoteblockChunkloader = "false";

    @GlobalConfig("ams.commandPistonChunkloader")
    public static volatile String commandPistonChunkloader = "false";

    @GlobalConfig("ams.commandBellChunkloader")
    public static volatile String commandBellChunkloader = "false";

    @GlobalConfig("ams.destroyBlockPosWarningDisabled")
    public static volatile boolean destroyBlockPosWarningDisabled = false;

    @GlobalConfig("ams.realPlayerControlDisabled")
    public static volatile boolean realPlayerControlDisabled = false;

    @GlobalConfig("ams.noteBlockChunkLoader")
    public static volatile String noteBlockChunkLoader = "false";

    @GlobalConfig("ams.pistonBlockChunkLoader")
    public static volatile String pistonBlockChunkLoader = "false";

    @GlobalConfig("ams.bellBlockChunkLoader")
    public static volatile boolean bellBlockChunkLoader = false;

    @GlobalConfig("ams.blockChunkLoaderKeepWorldTickUpdate")
    public static volatile boolean blockChunkLoaderKeepWorldTickUpdate = false;

    @GlobalConfig("ams.keepWorldTickUpdate")
    public static volatile boolean keepWorldTickUpdate = false;

    @GlobalConfig("ams.blockChunkLoaderTimeController")
    public static volatile int blockChunkLoaderTimeController = 300;

    @GlobalConfig("ams.blockChunkLoaderRangeController")
    public static volatile int blockChunkLoaderRangeController = 3;

    @GlobalConfig("tis.lightUpdates")
    public static volatile String lightUpdates = "on";

    @GlobalConfig("tis.synchronizedLightThread")
    public static volatile boolean synchronizedLightThread = false;

    @GlobalConfig("tis.largeBarrel")
    public static volatile boolean largeBarrel = false;

    @GlobalConfig("org.quickShulker")
    public static volatile boolean quickShulker = false;

    @GlobalConfig("org.shulkerBoxStackable")
    public static volatile boolean shulkerBoxStackable = false;

    @GlobalConfig("org.openVillagerInventory")
    public static volatile boolean openVillagerInventory = false;

    @GlobalConfig("ams.flippinCactusExtras")
    public static volatile boolean flippinCactusExtras = false;

    @GlobalConfig("ams.flippinCactusSoundEffect")
    public static volatile int flippinCactusSoundEffect = 0;

    @GlobalConfig("carpet.perfPermissionLevel")
    public static volatile int perfPermissionLevel = 4;

    @GlobalConfig("carpet.superSecretSetting")
    public static volatile boolean superSecretSetting = false;

    @GlobalConfig("carpet.updateSuppressionBlock")
    public static volatile int updateSuppressionBlock = -1;

    @GlobalConfig("carpet.commandLog")
    public static volatile String commandLog = "true";

    @GlobalConfig("ams.endPortalChunkLoadDisabled")
    public static volatile boolean endPortalChunkLoadDisabled = false;

    @GlobalConfig("ams.preventServerPause")
    public static volatile boolean preventServerPause = false;

    @GlobalConfig("ams.customizedNetherPortal")
    public static volatile boolean customizedNetherPortal = false;

    @GlobalConfig("ams.stringDupeReintroduced")
    public static volatile boolean stringDupeReintroduced = false;

    @GlobalConfig("ams.largeBundle")
    public static volatile String largeBundle = "false";

    @GlobalConfig("tis.creativeHitRemoveEntity")
    public static volatile boolean creativeHitRemoveEntity = false;

    @GlobalConfig("org.noToolBreak")
    public static volatile boolean noToolBreak = false;

    @GlobalConfig("org.betterTotemOfUndying")
    public static volatile String betterTotemOfUndying = "vanilla";

    @GlobalConfig("org.knockbackStick")
    public static volatile boolean knockbackStick = false;

    @GlobalConfig("org.disableCreativeContainerDrops")
    public static volatile boolean disableCreativeContainerDrops = false;

    @GlobalConfig("org.blockDropsDirectlyEnterInventory")
    public static volatile String blockDropsDirectlyEnterInventory = "false";

    @GlobalConfig("org.itemPickupRangeExpand")
    public static volatile int itemPickupRangeExpand = 0;

    @GlobalConfig("org.itemPickupRangeExpandPlayerControl")
    public static volatile boolean itemPickupRangeExpandPlayerControl = false;

    @GlobalConfig("tis.naturalSpawningUse13Heightmap")
    public static volatile boolean naturalSpawningUse13Heightmap = false;

    @GlobalConfig("tis.naturalSpawningUse13HeightmapExtra")
    public static volatile boolean naturalSpawningUse13HeightmapExtra = false;

    @GlobalConfig("tis.preciseEntityPlacement")
    public static volatile boolean preciseEntityPlacement = false;

    @GlobalConfig("tis.dispensersFireDragonBreath")
    public static volatile boolean dispensersFireDragonBreath = false;

    @GlobalConfig("tis.redstoneDustRandomUpdateOrder")
    public static volatile String redstoneDustRandomUpdateOrder = "false";

    @GlobalConfig("tis.redstoneDustRepeaterComparatorIgnoreUpwardsStateUpdate")
    public static volatile boolean redstoneDustRepeaterComparatorIgnoreUpwardsStateUpdate = false;

    @GlobalConfig("ams.maxPlayerBlockInteractionRange")
    public static volatile double maxPlayerBlockInteractionRange = -1.0;

    @GlobalConfig("ams.maxPlayerEntityInteractionRange")
    public static volatile double maxPlayerEntityInteractionRange = -1.0;

    @GlobalConfig("ams.maxPlayerBlockInteractionRangeScope")
    public static volatile String maxPlayerBlockInteractionRangeScope = "server";

    @GlobalConfig("ams.maxPlayerEntityInteractionRangeScope")
    public static volatile String maxPlayerEntityInteractionRangeScope = "server";

    @GlobalConfig("ams.enhancedWorldEater")
    public static volatile double enhancedWorldEater = -1.0;

    @GlobalConfig("ams.fakePlayerNoScoreboardCounter")
    public static volatile boolean fakePlayerNoScoreboardCounter = false;

    @GlobalConfig("ams.fakePlayerPickUpController")
    public static volatile String fakePlayerPickUpController = "false";

    @GlobalConfig("ams.fertilizableSmallFlower")
    public static volatile boolean fertilizableSmallFlower = false;

    @GlobalConfig("ams.sendPlayerDeathLocation")
    public static volatile String sendPlayerDeathLocation = "false";

    @GlobalConfig("ams.maxChainUpdateDepth")
    public static volatile int maxChainUpdateDepth = -1;

    @GlobalConfig("ams.phantomSpawnAlert")
    public static volatile boolean phantomSpawnAlert = false;

    @GlobalConfig("ams.experimentalMinecartSpeed")
    public static volatile int experimentalMinecartSpeed = -1;

    @GlobalConfig(value = "ams.experimentalMinecartEnabled", lock = true)
    public static volatile boolean experimentalMinecartEnabled = false;

    @GlobalConfig("tis.chunkTickSpeed")
    public static volatile int chunkTickSpeed = 1;

    @GlobalConfig("tis.elytraFireworkKeepLeashConnection")
    public static volatile boolean elytraFireworkKeepLeashConnection = false;

    @GlobalConfig("tis.sandDupingFix")
    public static volatile boolean sandDupingFix = false;

    @GlobalConfig("tis.oakBalloonPercent")
    public static volatile int oakBalloonPercent = -1;

    @GlobalConfig("tis.violentNetherPortalCreation")
    public static volatile String violentNetherPortalCreation = "false";

    @GlobalConfig("tis.renewableDragonEgg")
    public static volatile boolean renewableDragonEgg = false;

    @GlobalConfig("org.beaconRangeExpand")
    public static volatile int beaconRangeExpand = 0;

    @GlobalConfig("org.beaconWorldHeight")
    public static volatile boolean beaconWorldHeight = false;

    @GlobalConfig("org.limitPhantomSpawn")
    public static volatile boolean limitPhantomSpawn = false;

    @GlobalConfig("ams.commandHere")
    public static volatile String commandHere = "false";

    @GlobalConfig("ams.commandWhere")
    public static volatile String commandWhere = "false";

    @GlobalConfig("ams.commandGoto")
    public static volatile String commandGoto = "false";

    @GlobalConfig("ams.commandGetPlayerSkull")
    public static volatile String commandGetPlayerSkull = "false";

    @GlobalConfig("ams.commandGetHeldItemID")
    public static volatile String commandGetHeldItemID = "false";

    @GlobalConfig("ams.commandGetSaveSize")
    public static volatile String commandGetSaveSize = "false";

    @GlobalConfig("ams.commandGetSystemInfo")
    public static volatile String commandGetSystemInfo = "false";

    @GlobalConfig("tis.HUDLoggerUpdateInterval")
    public static volatile int HUDLoggerUpdateInterval = 20;

    @GlobalConfig("org.canMineSpawner")
    public static volatile boolean canMineSpawner = false;

    @GlobalConfig("tis.tooledTNT")
    public static volatile boolean tooledTNT = false;

    @GlobalConfig("tis.tileTickLimit")
    public static volatile int tileTickLimit = 65536;

    @GlobalConfig("tis.failSoftBlockStateParsing")
    public static volatile boolean failSoftBlockStateParsing = false;

    @GlobalConfig("tis.chatMessageLengthLimitUnlocked")
    public static volatile boolean chatMessageLengthLimitUnlocked = false;

    @GlobalConfig("ams.craftableEnchantedGoldenApples")
    public static volatile boolean craftableEnchantedGoldenApples = false;

    @GlobalConfig("ams.craftableElytra")
    public static volatile boolean craftableElytra = false;

    @GlobalConfig("ams.betterCraftablePolishedBlackStoneButton")
    public static volatile boolean betterCraftablePolishedBlackStoneButton = false;

    @GlobalConfig("ams.rottenFleshBurnedIntoLeather")
    public static volatile boolean rottenFleshBurnedIntoLeather = false;

    @GlobalConfig("ams.craftableCarvedPumpkin")
    public static volatile boolean craftableCarvedPumpkin = false;

    @GlobalConfig("ams.stackableDiscounts")
    public static volatile boolean stackableDiscounts = false;

    @GlobalConfig("carpet.commandDistance")
    public static volatile String commandDistance = "true";

    @GlobalConfig("org.channelingIgnoreConditions")
    public static volatile String channelingIgnoreConditions = "false";

    @GlobalConfig("tis.gazeDisguiseEquipmentExtended")
    public static volatile boolean gazeDisguiseEquipmentExtended = false;

    @GlobalConfig("tis.renewableDragonHead")
    public static volatile boolean renewableDragonHead = false;

    @GlobalConfig("ams.easyRefreshTrades")
    public static volatile boolean easyRefreshTrades = false;

    @GlobalConfig("carpet.movableBlockEntities")
    public static volatile boolean movableBlockEntities = false;

    @GlobalConfig("carpet.flippinCactus")
    public static volatile boolean flippinCactus = false;

    @GlobalConfig("carpet.rotatorBlock")
    public static volatile boolean rotatorBlock = false;

    @GlobalConfig("ams.strongLeash")
    public static volatile boolean strongLeash = false;

    @GlobalConfig("ams.regeneratingDragonEgg")
    public static volatile boolean regeneratingDragonEgg = false;

    @GlobalConfig("ams.cryingObsidianNetherPortal")
    public static volatile boolean cryingObsidianNetherPortal = false;

    @GlobalConfig("tis.creativeNetherWaterPlacement")
    public static volatile boolean creativeNetherWaterPlacement = false;

    @GlobalConfig("tis.netherPortalMaxSize")
    public static volatile int netherPortalMaxSize = 21;

    @GlobalConfig("ams.sharedVillagerDiscounts")
    public static volatile boolean sharedVillagerDiscounts = false;

    @GlobalConfig("tis.debugNbtQueryNoPermission")
    public static volatile boolean debugNbtQueryNoPermission = false;

    @GlobalConfig("tis.flattenTriangularDistribution")
    public static volatile boolean flattenTriangularDistribution = false;

    @GlobalConfig("tis.leaderZombieSpawnWithMaxHealthDisabled")
    public static volatile boolean leaderZombieSpawnWithMaxHealthDisabled = false;

    @GlobalConfig("tis.moveableReinforcedDeepslate")
    public static volatile boolean moveableReinforcedDeepslate = false;

    @GlobalConfig("tis.vaultBlacklistDisabled")
    public static volatile boolean vaultBlacklistDisabled = false;

    @GlobalConfig("ams.blowUpEverything")
    public static volatile boolean blowUpEverything = false;

    @GlobalConfig("ams.blueSkullController")
    public static volatile String blueSkullController = "vanilla";

    @GlobalConfig("ams.itemAntiExplosion")
    public static volatile String itemAntiExplosion = "false";

    @GlobalConfig("ams.superZombieDoctor")
    public static volatile boolean superZombieDoctor = false;

    @GlobalConfig("ams.easyCompost")
    public static volatile boolean easyCompost = false;

    @GlobalConfig("org.setAnvilExperienceConsumptionLimit")
    public static volatile int setAnvilExperienceConsumptionLimit = -1;

    @GlobalConfig("carpet.language")
    public static volatile String language = "en_us";

    @GlobalConfig("ams.amsUpdateSuppressionCrashFix")
    public static volatile String amsUpdateSuppressionCrashFix = "false";

    @GlobalConfig("tis.yeetUpdateSuppressionCrash")
    public static volatile boolean yeetUpdateSuppressionCrash = false;

    @GlobalConfig("tis.dustTrapdoorReintroduced")
    public static volatile boolean dustTrapdoorReintroduced = false;

    @GlobalConfig("tis.shulkerBoxCCEReintroduced")
    public static volatile boolean shulkerBoxCCEReintroduced = false;

    @GlobalConfig("tis.instantBlockUpdaterReintroduced")
    public static volatile boolean instantBlockUpdaterReintroduced = false;

    @GlobalConfig("carpet.commandTick")
    public static volatile String commandTick = "ops";

    @GlobalConfig("carpet.creativeNoClip")
    public static volatile boolean creativeNoClip = false;

    @GlobalConfig("ams.optimizedDragonRespawn")
    public static volatile boolean optimizedDragonRespawn = false;

    @GlobalConfig("tis.antiSpamDisabled")
    public static volatile boolean antiSpamDisabled = false;

    @GlobalConfig("tis.blockPlacementIgnoreEntity")
    public static volatile boolean blockPlacementIgnoreEntity = false;

    @GlobalConfig("tis.creativeOpenContainerForcibly")
    public static volatile boolean creativeOpenContainerForcibly = false;

    @GlobalConfig("ams.creativeOneHitKill")
    public static volatile boolean creativeOneHitKill = false;

    @GlobalConfig("tis.observerNoDetection")
    public static volatile boolean observerNoDetection = false;

    @GlobalConfig("ams.bambooModelNoOffset")
    public static volatile boolean bambooModelNoOffset = false;

    @GlobalConfig("tis.creativeNoItemCooldown")
    public static volatile boolean creativeNoItemCooldown = false;

    @GlobalConfig("carpet.ctrlQCraftingFix")
    public static volatile boolean ctrlQCraftingFix = false;

    @GlobalConfig("ams.carpetAlwaysSetDefault")
    public static volatile boolean carpetAlwaysSetDefault = false;

    @GlobalConfig("carpet.placementRotationFix")
    public static volatile boolean placementRotationFix = false;

    @GlobalConfig("carpet.tntDoNotUpdate")
    public static volatile boolean tntDoNotUpdate = false;

    @GlobalConfig("tis.totallyNoBlockUpdate")
    public static volatile boolean totallyNoBlockUpdate = false;

    @GlobalConfig("tis.tiscmNetworkProtocol")
    public static volatile boolean tiscmNetworkProtocol = false;

    @GlobalConfig("tis.hopperNoItemCost")
    public static volatile boolean hopperNoItemCost = false;

    @GlobalConfig("carpet.explosionNoBlockDamage")
    public static volatile boolean explosionNoBlockDamage = false;

    @GlobalConfig("carpet.noCreeperBlockBreaking")
    public static volatile boolean noCreeperBlockBreaking = false;

    @GlobalConfig("carpet.noGhastBlockBreaking")
    public static volatile boolean noGhastBlockBreaking = false;

    @GlobalConfig("carpet.disableBlazeFire")
    public static volatile boolean disableBlazeFire = false;

    @GlobalConfig("carpet.disableGhastFire")
    public static volatile boolean disableGhastFire = false;

    @GlobalConfig("tis.optimizedTNTHighPriority")
    public static volatile boolean optimizedTNTHighPriority = false;

    @GlobalConfig("carpet.tntPrimerMomentumRemoved")
    public static volatile boolean tntPrimerMomentumRemoved = false;

    @GlobalConfig("tis.tntIgnoreRedstoneSignal")
    public static volatile boolean tntIgnoreRedstoneSignal = false;

    @GlobalConfig("tis.tntDupingFix")
    public static volatile boolean tntDupingFix = false;

    @GlobalConfig("carpet.interactionUpdates")
    public static volatile boolean interactionUpdates = true;

    @GlobalConfig("carpet.xpNoCooldown")
    public static volatile boolean xpNoCooldown = false;

    @GlobalConfig("carpet.liquidDamageDisabled")
    public static volatile boolean liquidDamageDisabled = false;

    @GlobalConfig("carpet.silverFishDropGravel")
    public static volatile boolean silverFishDropGravel = false;

    @GlobalConfig("carpet.moreBlueSkulls")
    public static volatile boolean moreBlueSkulls = false;

    @GlobalConfig("carpet.sculkSensorRange")
    public static volatile int sculkSensorRange = 8;

    @GlobalConfig("carpet.missingTools")
    public static volatile boolean missingTools = false;

    @GlobalConfig("carpet.pingPlayerListLimit")
    public static volatile int pingPlayerListLimit = 12;

    @GlobalConfig("carpet.customMOTD")
    public static volatile String customMOTD = "_";

    @GlobalConfig("carpet.xpFromExplosions")
    public static volatile boolean xpFromExplosions = false;

    @GlobalConfig("carpet.movableAmethyst")
    public static volatile boolean movableAmethyst = false;

    @GlobalConfig("tis.endPortalOpenedSoundDisabled")
    public static volatile boolean endPortalOpenedSoundDisabled = false;

    @GlobalConfig("tis.fluidDestructionDisabled")
    public static volatile boolean fluidDestructionDisabled = false;

    @GlobalConfig("tis.poiUpdates")
    public static volatile boolean poiUpdates = true;

    @GlobalConfig("tis.enchantCommandNoRestriction")
    public static volatile boolean enchantCommandNoRestriction = false;

    @GlobalConfig("tis.entityMomentumLoss")
    public static volatile boolean entityMomentumLoss = true;

    @GlobalConfig("tis.dispenserNoItemCost")
    public static volatile boolean dispenserNoItemCost = false;

    @GlobalConfig("tis.dropperNoItemCost")
    public static volatile boolean dropperNoItemCost = false;

    @GlobalConfig("tis.explosionNoEntityInfluence")
    public static volatile boolean explosionNoEntityInfluence = false;

    @GlobalConfig("ams.scheduledRandomTickCactus")
    public static volatile boolean scheduledRandomTickCactus = false;

    @GlobalConfig("ams.scheduledRandomTickBamboo")
    public static volatile boolean scheduledRandomTickBamboo = false;

    @GlobalConfig("ams.scheduledRandomTickChorusFlower")
    public static volatile boolean scheduledRandomTickChorusFlower = false;

    @GlobalConfig("ams.scheduledRandomTickSugarCane")
    public static volatile boolean scheduledRandomTickSugarCane = false;

    @GlobalConfig("ams.scheduledRandomTickStem")
    public static volatile boolean scheduledRandomTickStem = false;

    @GlobalConfig("ams.scheduledRandomTickAllPlants")
    public static volatile boolean scheduledRandomTickAllPlants = false;

    @GlobalConfig("ams.netherWaterPlacement")
    public static volatile boolean netherWaterPlacement = false;

    @GlobalConfig("ams.bambooCollisionBoxDisabled")
    public static volatile boolean bambooCollisionBoxDisabled = false;

    @GlobalConfig("ams.useItemCooldownDisabled")
    public static volatile boolean useItemCooldownDisabled = false;

    @GlobalConfig("ams.enderDragonNoDestroyBlock")
    public static volatile boolean enderDragonNoDestroyBlock = false;

    @GlobalConfig("org.disableBatCanSpawn")
    public static volatile boolean disableBatCanSpawn = false;

    @GlobalConfig("org.disableWaterFreezes")
    public static volatile boolean disableWaterFreezes = false;

    @GlobalConfig("org.turtleEggFastHatch")
    public static volatile boolean turtleEggFastHatch = false;

    @GlobalConfig("org.farmlandPreventStepping")
    public static volatile boolean farmlandPreventStepping = false;

    @GlobalConfig("org.bindingCurseInvalidation")
    public static volatile boolean bindingCurseInvalidation = false;

    @GlobalConfig("org.peacefulCreeper")
    public static volatile boolean peacefulCreeper = false;

    @GlobalConfig("org.staringEndermanNotAngry")
    public static volatile boolean staringEndermanNotAngry = false;

    @GlobalConfig("org.healthNotFullCanEat")
    public static volatile boolean healthNotFullCanEat = false;

    @GlobalConfig("org.turtleEggFastMine")
    public static volatile boolean turtleEggFastMine = false;

    @GlobalConfig("org.disableRespawnBlocksExplode")
    public static volatile boolean disableRespawnBlocksExplode = false;

    @GlobalConfig("org.fireworkRocketUseCooldown")
    public static volatile boolean fireworkRocketUseCooldown = false;

    @GlobalConfig("ams.noCakeEating")
    public static volatile boolean noCakeEating = false;

    @GlobalConfig("ams.sneakToEatCake")
    public static volatile boolean sneakToEatCake = false;

    @GlobalConfig("ams.shulkerHitLevitationDisabled")
    public static volatile boolean shulkerHitLevitationDisabled = false;

    @GlobalConfig("ams.immuneShulkerBullet")
    public static volatile boolean immuneShulkerBullet = false;

    @GlobalConfig("ams.noEnchantedGoldenAppleEating")
    public static volatile boolean noEnchantedGoldenAppleEating = false;

    @GlobalConfig("ams.easyMineDragonEgg")
    public static volatile boolean easyMineDragonEgg = false;

    @GlobalConfig("ams.endermanPickUpDisabled")
    public static volatile boolean endermanPickUpDisabled = false;

    @GlobalConfig("ams.endermanTeleportRandomlyDisabled")
    public static volatile boolean endermanTeleportRandomlyDisabled = false;

    @GlobalConfig("carpet.renewableBlackstone")
    public static volatile boolean renewableBlackstone = false;

    @GlobalConfig("carpet.renewableDeepslate")
    public static volatile boolean renewableDeepslate = false;

    @GlobalConfig("tis.explosionPacketRange")
    public static volatile double explosionPacketRange = 64.0D;

    @GlobalConfig("carpet.renewableSponges")
    public static volatile boolean renewableSponges = false;

    @GlobalConfig("carpet.desertShrubs")
    public static volatile boolean desertShrubs = false;

    @GlobalConfig("carpet.pushLimit")
    public static volatile int pushLimit = 12;

    @GlobalConfig("carpet.railPowerLimit")
    public static volatile int railPowerLimit = 9;

    @GlobalConfig("carpet.forceloadLimit")
    public static volatile int forceloadLimit = 256;

    @GlobalConfig("ams.infiniteTrades")
    public static volatile boolean infiniteTrades = false;

    @GlobalConfig("org.villagerInfiniteTrade")
    public static volatile boolean villagerInfiniteTrade = false;

    @GlobalConfig("ams.infiniteDurability")
    public static volatile boolean infiniteDurability = false;

    @GlobalConfig("ams.noFamilyPlanning")
    public static volatile boolean noFamilyPlanning = false;

    @GlobalConfig("ams.undyingCoral")
    public static volatile boolean undyingCoral = false;

    @GlobalConfig("ams.safeFlight")
    public static volatile boolean safeFlight = false;

    @GlobalConfig("ams.invulnerable")
    public static volatile boolean invulnerable = false;

    @GlobalConfig("ams.quickVillagerLevelUp")
    public static volatile boolean quickVillagerLevelUp = false;

    @GlobalConfig("ams.fullMoonEveryDay")
    public static volatile boolean fullMoonEveryDay = false;

    @GlobalConfig("ams.fakePeace")
    public static volatile String fakePeace = "false";

    @GlobalConfig("ams.ironGolemNoDropFlower")
    public static volatile boolean ironGolemNoDropFlower = false;

    @GlobalConfig("ams.easyMaxLevelBeacon")
    public static volatile boolean easyMaxLevelBeacon = false;

    @GlobalConfig("carpet.persistentParrots")
    public static volatile boolean persistentParrots = false;

    @GlobalConfig("carpet.maxEntityCollisions")
    public static volatile int maxEntityCollisions = 0;

    @GlobalConfig("carpet.lightningKillsDropsFix")
    public static volatile boolean lightningKillsDropsFix = false;

    @GlobalConfig("tis.xpTrackingDistance")
    public static volatile double xpTrackingDistance = 8.0;

    @GlobalConfig("tis.witherSpawnedSoundDisabled")
    public static volatile boolean witherSpawnedSoundDisabled = false;

    @GlobalConfig("tis.snowMeltMinLightLevel")
    public static volatile int snowMeltMinLightLevel = 12;

    @GlobalConfig("tis.turtleEggTrampledDisabled")
    public static volatile boolean turtleEggTrampledDisabled = false;

    @GlobalConfig("tis.voidRelatedAltitude")
    public static volatile double voidRelatedAltitude = -64.0;

    @GlobalConfig("tis.voidDamageAmount")
    public static volatile double voidDamageAmount = 4.0;

    @GlobalConfig("tis.voidDamageIgnorePlayer")
    public static volatile String voidDamageIgnorePlayer = "false";

    @GlobalConfig("tis.undeadDontBurnInSunlight")
    public static volatile boolean undeadDontBurnInSunlight = false;

    @GlobalConfig("carpet.disableDamageImmunity")
    public static volatile boolean disableDamageImmunity = false;

    @GlobalConfig("org.notDamageEnderPearl")
    public static volatile boolean notDamageEnderPearl = false;

    @GlobalConfig("org.reusableSmithingTemplate")
    public static volatile String reusableSmithingTemplate = "false";

    @GlobalConfig("org.disableFurnaceDropExperience")
    public static volatile boolean disableFurnaceDropExperience = false;

    @GlobalConfig("ams.hopperSuctionDisabled")
    public static volatile boolean hopperSuctionDisabled = false;

    @GlobalConfig("ams.safePointedDripstone")
    public static volatile boolean safePointedDripstone = false;

    @GlobalConfig("ams.pointedDripstoneCollisionBoxDisabled")
    public static volatile boolean pointedDripstoneCollisionBoxDisabled = false;

    @GlobalConfig("ams.sneakToEditSign")
    public static volatile boolean sneakToEditSign = false;

    @GlobalConfig("ams.meekEnderman")
    public static volatile boolean meekEnderman = false;

    @GlobalConfig("ams.furnaceSmeltingTimeController")
    public static volatile int furnaceSmeltingTimeController = -1;

    @GlobalConfig("ams.fasterMovement")
    public static volatile String fasterMovement = "VANILLA";

    @GlobalConfig("ams.fasterMovementController")
    public static volatile String fasterMovementController = "all";

    @GlobalConfig("ams.easyWitherSkeletonSkullDrop")
    public static volatile boolean easyWitherSkeletonSkullDrop = false;

    @GlobalConfig("ams.witchRedstoneDustDropController")
    public static volatile int witchRedstoneDustDropController = -1;

    @GlobalConfig("ams.witchGlowstoneDustDropController")
    public static volatile int witchGlowstoneDustDropController = -1;

    @GlobalConfig("ams.jebSheepDropRandomColorWool")
    public static volatile boolean jebSheepDropRandomColorWool = false;

    @GlobalConfig("ams.cakeBlockDropOnBreak")
    public static volatile boolean cakeBlockDropOnBreak = false;

    @GlobalConfig("ams.easyGetPitcherPod")
    public static volatile int easyGetPitcherPod = 0;

    @GlobalConfig("ams.creativeShulkerBoxDropsDisabled")
    public static volatile boolean creativeShulkerBoxDropsDisabled = false;

    @GlobalConfig("ams.mitePearl")
    public static volatile boolean mitePearl = false;

    @GlobalConfig("ams.kirinArm")
    public static volatile boolean kirinArm = false;

    @GlobalConfig("ams.superBow")
    public static volatile boolean superBow = false;

    @GlobalConfig("ams.tntPowerController")
    public static volatile double tntPowerController = -1.0;

    @GlobalConfig("org.truePeacefulMode")
    public static volatile boolean truePeacefulMode = false;

    @GlobalConfig("org.disableMobPeacefulDespawn")
    public static volatile boolean disableMobPeacefulDespawn = false;

    @GlobalConfig("org.disableWindChargeEffect")
    public static volatile boolean disableWindChargeEffect = false;

    @GlobalConfig("tis.itemEntitySkipMovementDisabled")
    public static volatile boolean itemEntitySkipMovementDisabled = false;

    @GlobalConfig("tis.toughWitherRose")
    public static volatile boolean toughWitherRose = false;

    @GlobalConfig("tis.structureBlockDoNotPreserveFluid")
    public static volatile boolean structureBlockDoNotPreserveFluid = false;

    @GlobalConfig("tis.renewableElytra")
    public static volatile double renewableElytra = 0.0;

    @GlobalConfig("tis.entityTrackerDistance")
    public static volatile int entityTrackerDistance = -1;

    @GlobalConfig("tis.entityTrackerInterval")
    public static volatile int entityTrackerInterval = -1;

    @GlobalConfig("tis.repeaterHalfDelay")
    public static volatile boolean repeaterHalfDelay = false;

    @GlobalConfig("ams.breedableParrots")
    public static volatile String breedableParrots = "none";

    @GlobalConfig("carpet.quasiConnectivity")
    public static volatile int quasiConnectivity = 1;

    @GlobalConfig("carpet.huskSpawningInTemples")
    public static volatile boolean huskSpawningInTemples = false;

    @GlobalConfig("carpet.shulkerSpawningInEndCities")
    public static volatile boolean shulkerSpawningInEndCities = false;

    @GlobalConfig("carpet.piglinsSpawningInBastions")
    public static volatile boolean piglinsSpawningInBastions = false;

    @GlobalConfig("carpet.antiCheatDisabled")
    public static volatile boolean antiCheatDisabled = false;

    @GlobalConfig("carpet.stackableShulkerBoxes")
    public static volatile String stackableShulkerBoxes = "false";

    @GlobalConfig("carpet.hardcodeTNTangle")
    public static volatile double hardcodeTNTangle = -1.0;

    @GlobalConfig("carpet.mergeTNT")
    public static volatile boolean mergeTNT = false;

    @GlobalConfig("tis.creativeInstantTame")
    public static volatile boolean creativeInstantTame = false;

    @GlobalConfig("org.openSeedPermission")
    public static volatile boolean openSeedPermission = false;

    @GlobalConfig("org.openTpPermission")
    public static volatile boolean openTpPermission = false;

    @GlobalConfig("org.openGameRulePermission")
    public static volatile boolean openGameRulePermission = false;

    @GlobalConfig("org.forceOpenContainer")
    public static volatile String forceOpenContainer = "false";

    @GlobalConfig("org.villagerHeal")
    public static volatile boolean villagerHeal = false;

    @GlobalConfig("org.fakePlayerHeal")
    public static volatile boolean fakePlayerHeal = false;

    @GlobalConfig("org.playerDropsNotDespawning")
    public static volatile boolean playerDropsNotDespawning = false;

    @GlobalConfig("org.totemOfUndyingInvincibleTime")
    public static volatile boolean totemOfUndyingInvincibleTime = false;

    @GlobalConfig("org.superChargedCreeper")
    public static volatile boolean superChargedCreeper = false;

    @GlobalConfig("org.playerDropHead")
    public static volatile boolean playerDropHead = false;

    @GlobalConfig("org.villagerVoidTrading")
    public static volatile boolean villagerVoidTrading = false;

    @GlobalConfig("org.forceRestock")
    public static volatile boolean forceRestock = false;

    @GlobalConfig("org.fakePlayerSpawnNoKnockback")
    public static volatile boolean fakePlayerSpawnNoKnockback = false;

    @GlobalConfig("ams.perfectInvisibility")
    public static volatile boolean perfectInvisibility = false;

    @GlobalConfig("ams.sneakInvisibility")
    public static volatile boolean sneakInvisibility = false;

    @GlobalConfig("ams.onlyPlayerCanCreateNetherPortal")
    public static volatile boolean onlyPlayerCanCreateNetherPortal = false;

    @GlobalConfig("ams.itemEntityCreateNetherPortalDisabled")
    public static volatile boolean itemEntityCreateNetherPortalDisabled = false;

    @GlobalConfig("ams.foliageGenerateDisabled")
    public static volatile boolean foliageGenerateDisabled = false;

    @GlobalConfig("ams.headHunter")
    public static volatile boolean headHunter = false;

    @GlobalConfig("carpet.setBedrockHardness")
    public static volatile float setBedrockHardness = -1.0F;

    @GlobalConfig("carpet.pickaxeMinedBedrock")
    public static volatile boolean pickaxeMinedBedrock = false;

    @GlobalConfig("org.softDeepslate")
    public static volatile boolean softDeepslate = false;

    @GlobalConfig("org.softObsidian")
    public static volatile boolean softObsidian = false;

    @GlobalConfig("org.softOres")
    public static volatile boolean softOres = false;

    @GlobalConfig("org.softNetherite")
    public static volatile boolean softNetherite = false;

    @GlobalConfig("org.riptideIgnoreConditions")
    public static volatile boolean riptideIgnoreConditions = false;

    @GlobalConfig("org.protectionEnchantmentCompatible")
    public static volatile boolean protectionEnchantmentCompatible = false;

    @GlobalConfig("org.damageEnchantmentCompatible")
    public static volatile boolean damageEnchantmentCompatible = false;

    @GlobalConfig("org.maxBlockPlaceDistance")
    public static volatile double maxBlockPlaceDistance = -1.0D;

    @GlobalConfig("org.maxBlockPlaceDistanceReferToEntity")
    public static volatile boolean maxBlockPlaceDistanceReferToEntity = false;

    @GlobalConfig("org.canActivatesObserver")
    public static volatile boolean canActivatesObserver = false;

    @GlobalConfig("org.customPiglinBarteringTime")
    public static volatile long customPiglinBarteringTime = -1L;

    @GlobalConfig("org.climbingBoat")
    public static volatile boolean climbingBoat = false;

    @GlobalConfig("org.experienceOrbMerge")
    public static volatile boolean experienceOrbMerge = false;

    @GlobalConfig("tis.spawnBabyProbably")
    public static volatile double spawnBabyProbably = -1.0D;

    @GlobalConfig("tis.spawnJockeyProbably")
    public static volatile double spawnJockeyProbably = -1.0D;

    @GlobalConfig("tis.spawnLeaderZombieProbably")
    public static volatile double spawnLeaderZombieProbably = -1.0D;

    @GlobalConfig("tis.entityPlacementIgnoreCollision")
    public static volatile boolean entityPlacementIgnoreCollision = false;

    @GlobalConfig("tis.minecartPlaceableOnGround")
    public static volatile boolean minecartPlaceableOnGround = false;

    @GlobalConfig("tis.minecartTakePassengerMinVelocity")
    public static volatile double minecartTakePassengerMinVelocity = 0.1D;

    @GlobalConfig("carpet.chainStone")
    public static volatile String chainStone = "false";

    @GlobalConfig("carpet.structureBlockLimit")
    public static volatile int structureBlockLimit = 48;

    @GlobalConfig("carpet.structureBlockIgnored")
    public static volatile String structureBlockIgnored = "minecraft:structure_void";

    @GlobalConfig("carpet.summonNaturalLightning")
    public static volatile boolean summonNaturalLightning = false;

    @GlobalConfig("carpet.fillUpdates")
    public static volatile boolean fillUpdates = true;

    @GlobalConfig("carpet.renewableCoral")
    public static volatile String renewableCoral = "false";

    @GlobalConfig("carpet.thickFungusGrowth")
    public static volatile String thickFungusGrowth = "false";

    @GlobalConfig("carpet.optimizedTNT")
    public static volatile boolean optimizedTNT = false;

    @GlobalConfig("carpet.tntRandomRange")
    public static volatile double tntRandomRange = -1.0D;

    @GlobalConfig("ams.largeEnderChest")
    public static volatile boolean largeEnderChest = false;

    @GlobalConfig("carpet.carpetCommandPermissionLevel")
    public static volatile String carpetCommandPermissionLevel = "ops";

    @GlobalConfig(value = "ams.largeShulkerBox", lock = true)
    public static volatile boolean largeShulkerBox = false;

    @GlobalConfig("tis.breedingCooldownDisabled")
    public static volatile boolean breedingCooldownDisabled = false;

    @GlobalConfig("tis.blockEventPacketRange")
    public static volatile double blockEventPacketRange = 64.0D;

    @GlobalConfig("org.disableOpenOrWaterDetection")
    public static volatile boolean disableOpenOrWaterDetection = false;

    @GlobalConfig("org.creativeImmuneKill")
    public static volatile boolean creativeImmuneKill = false;

    @GlobalConfig("ams.extinguishedCampfire")
    public static volatile boolean extinguishedCampfire = false;

    @GlobalConfig("ams.powerfulExpMending")
    public static volatile boolean powerfulExpMending = false;

    @GlobalConfig("tis.clientSettingsLostOnRespawnFix")
    public static volatile boolean clientSettingsLostOnRespawnFix = false;

    @GlobalConfig("ams.sensibleEnderman")
    public static volatile boolean sensibleEnderman = false;

    @GlobalConfig("tis.entityInstantDeathRemoval")
    public static volatile boolean entityInstantDeathRemoval = false;

    @GlobalConfig("tis.farmlandTrampledDisabled")
    public static volatile boolean farmlandTrampledDisabled = false;

    @GlobalConfig("ams.shulkerGolem")
    public static volatile boolean shulkerGolem = false;

    @GlobalConfig("ams.preventEndSpikeRespawn")
    public static volatile String preventEndSpikeRespawn = "false";

    @GlobalConfig("tis.yeetOutOfOrderChatKick")
    public static volatile boolean yeetOutOfOrderChatKick = false;

    @GlobalConfig("ams.betterCraftableBoneBlock")
    public static volatile boolean betterCraftableBoneBlock = false;

    @GlobalConfig("ams.betterCraftableDispenser")
    public static volatile boolean betterCraftableDispenser = false;

    @GlobalConfig("carpet.viewDistance")
    public static volatile int viewDistance = 0;

    @GlobalConfig("carpet.simulationDistance")
    public static volatile int simulationDistance = 0;

    @GlobalConfig("tis.tickCommandPermission")
    public static volatile String tickCommandPermission = "3";

    @GlobalConfig("tis.tickFreezeCommandToggleable")
    public static volatile boolean tickFreezeCommandToggleable = false;

    @GlobalConfig("tis.syncServerMsptMetricsData")
    public static volatile boolean syncServerMsptMetricsData = false;

    @GlobalConfig("carpet.simpleInGameCalculator")
    public static volatile boolean simpleInGameCalculator = false;

    @GlobalConfig("tis.microTiming")
    public static volatile boolean microTiming = false;

    @GlobalConfig("carpet.fastRedstoneDust")
    public static volatile boolean fastRedstoneDust = false;

    @GlobalConfig("carpet.lagFreeSpawning")
    public static volatile boolean lagFreeSpawning = false;

    @GlobalConfig("tis.optimizedFastEntityMovement")
    public static volatile boolean optimizedFastEntityMovement = false;

    @GlobalConfig("tis.optimizedHardHitBoxEntityCollision")
    public static volatile boolean optimizedHardHitBoxEntityCollision = false;

    @GlobalConfig("tis.tntFuseDuration")
    public static volatile int tntFuseDuration = 80;

    @GlobalConfig("carpet.defaultLoggers")
    public static volatile List<String> defaultLoggers = List.of();

    public static boolean ignoreContainerObstructions(Player player, boolean shulker) {
        String mode = forceOpenContainer;
        return "any".equals(mode) || shulker && "shulker_box".equals(mode)
            || creativeOpenContainerForcibly && player.isCreative();
    }

    public static int normalizedTickCommandPermission() {
        return switch (tickCommandPermission.toLowerCase(java.util.Locale.ROOT)) {
            case "true", "0" -> 0;
            case "1" -> 1;
            case "ops", "2" -> 2;
            case "3" -> tickCommandCarpetfied ? 2 : 3;
            default -> 4;
        };
    }

    public static int normalizedTntFuseDuration() {
        return Math.clamp(tntFuseDuration, 0, Short.MAX_VALUE);
    }

    public static boolean hasQuasiSignal(SignalGetter level, BlockPos pos, boolean piston) {
        int range = quasiConnectivity;
        for (int i = 1; i <= range; i++) {
            BlockPos above = pos.above(i);
            if (level.isOutsideBuildHeight(above)) break;
            if (!piston) {
                if (level.hasNeighborSignal(above)) return true;
            } else {
                // Vanilla pistons exclude the downward face. Keep that distinction at every height.
                for (Direction direction : SignalGetter.DIRECTIONS) {
                    if (direction != Direction.DOWN && level.hasSignal(above.relative(direction), direction)) return true;
                }
            }
        }
        return false;
    }

    public static List<Block> structureIgnoredBlocks(List<Block> original) {
        var blocks = new ArrayList<>(original);
        blocks.add(Blocks.STRUCTURE_VOID);
        var id = Identifier.tryParse(structureBlockIgnored);
        if (id != null) BuiltInRegistries.BLOCK.getOptional(id).filter(block -> !blocks.contains(block)).ifPresent(blocks::add);
        return blocks;
    }
}
