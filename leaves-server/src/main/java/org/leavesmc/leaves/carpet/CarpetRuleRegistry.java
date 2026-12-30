package org.leavesmc.leaves.carpet;

import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.RemovedConfig;
import org.leavesmc.leaves.carpet.config.modules.WoolHopperCounterConfig;
import org.leavesmc.leaves.config.annotations.GlobalConfig;

import java.lang.reflect.Field;
import java.util.*;

/** Typed bindings and validation adapted from Lophine be99dfe. */
public final class CarpetRuleRegistry {
    private static final Map<String, Binding> RULES = createBindings();

    private static final Set<String> GAMEPLAY = Set.of(
        "language", "carpetCommandPermissionLevel",
        "commandPlayer", "openFakePlayerInventory", "fakePlayerResident", "fakePlayerReloadAction",
        "fakePlayerAutoReplaceTool", "fakePlayerAutoReplenishment",
        "commandDistance", "commandInfo", "commandTick", "perfPermissionLevel",
        "forceloadLimit", "superSecretSetting", "customMOTD", "pingPlayerListLimit",
        "viewDistance", "simulationDistance", "placementRotationFix", "missingTools",
        "pushLimit", "railPowerLimit", "quasiConnectivity", "sculkSensorRange",
        "liquidDamageDisabled", "tntDoNotUpdate", "structureBlockLimit", "structureBlockIgnored",
        "creativeFlySpeed", "creativeFlyDrag", "maxEntityCollisions",
        "commandProfile", "simpleInGameCalculator", "allowListingFakePlayers",
        "setBedrockHardness", "pickaxeMinedBedrock", "hardcodeTNTangle", "tntPrimerMomentumRemoved",
        "moreBlueSkulls", "thickFungusGrowth", "disableBlazeFire", "disableGhastFire",
        "noGhastBlockBreaking", "noCreeperBlockBreaking", "explosionNoBlockDamage",
        "fakePlayerAutoFish", "fakePlayerAutoReplenishmentFormShulkerBox", "xpNoCooldown",
        "renewableBlackstone", "lightningKillsDropsFix", "desertShrubs",
        "huskSpawningInTemples", "shulkerSpawningInEndCities", "piglinsSpawningInBastions",
        "summonNaturalLightning", "xpFromExplosions", "disableDamageImmunity", "persistentParrots", "chainStone",
        "fillUpdates", "interactionUpdates", "flippinCactus", "rotatorBlock", "mergeTNT", "lagFreeSpawning",
        "movableBlockEntities", "optimizedTNT", "tntRandomRange", "fakePlayerNamePrefix", "fakePlayerNameSuffix",
        "fakePlayerDefaultSurvivalMode", "commandScript", "commandScriptACE", "scriptsDebugging", "scriptsOptimization",
        "farmlandTrampledDisabled", "turtleEggTrampledDisabled", "snowMeltMinLightLevel", "undeadDontBurnInSunlight",
        "toughWitherRose", "silverFishDropGravel", "disableWaterFreezes",
        "scheduledRandomTickAllPlants", "scheduledRandomTickBamboo", "scheduledRandomTickCactus",
        "scheduledRandomTickChorusFlower", "scheduledRandomTickStem", "scheduledRandomTickSugarCane",
        "endermanPickUpDisabled", "endermanTeleportRandomlyDisabled", "meekEnderman", "sensibleEnderman",
        "staringEndermanNotAngry", "repeaterHalfDelay", "observerNoDetection",
        "redstoneDustRepeaterComparatorIgnoreUpwardsStateUpdate", "tntPowerController", "tntFuseDuration",
        "tntIgnoreRedstoneSignal", "voidDamageAmount", "voidDamageIgnorePlayer", "voidRelatedAltitude",
        "useItemCooldownDisabled", "creativeNoItemCooldown", "fireworkRocketUseCooldown", "healthNotFullCanEat",
        "noEnchantedGoldenAppleEating", "noCakeEating", "sneakToEatCake", "cakeBlockDropOnBreak",
        "breedingCooldownDisabled", "customPiglinBarteringTime", "turtleEggFastHatch",
        "netherWaterPlacement", "creativeNetherWaterPlacement", "disableRespawnBlocksExplode",
        "xpTrackingDistance", "disableFurnaceDropExperience", "powerfulExpMending",
        "immuneShulkerBullet", "shulkerHitLevitationDisabled", "mitePearl", "notDamageEnderPearl", "disableOpenOrWaterDetection",
        "forceOpenContainer", "creativeOpenContainerForcibly", "creativeShulkerBoxDropsDisabled",
        "hopperSuctionDisabled", "dispenserNoItemCost", "dropperNoItemCost",
        "infiniteTrades", "villagerInfiniteTrade", "easyRefreshTrades", "quickVillagerLevelUp",
        "disableBatCanSpawn", "peacefulCreeper", "superChargedCreeper", "leaderZombieSpawnWithMaxHealthDisabled",
        "blueSkullController", "undyingCoral", "easyCompost", "extinguishedCampfire", "easyMineDragonEgg",
        "safePointedDripstone", "explosionNoEntityInfluence", "wetExplosionReintroduced",
        "disableWindChargeEffect", "itemAntiExplosion", "itemEntitySkipMovementDisabled",
        // Additional behaviours ported from the 26.3 compatibility patches.
        "CCEUpdateSuppression", "HUDLoggerUpdateInterval", "allowSpawningOfflinePlayers",
        "amsNetworkProtocol", "amsTranslationMode", "amsUpdateSuppressionCrashFix",
        "antiCheatDisabled", "antiSpamDisabled", "applyToolEffectsImmediately",
        "autoSyncPlayerStatus", "bambooCollisionBoxDisabled", "bambooModelNoOffset",
        "beaconRangeExpand", "beaconWorldHeight", "bellBlockChunkLoader",
        "betterCraftableBoneBlock", "betterCraftableDispenser", "betterCraftablePolishedBlackStoneButton",
        "betterTotemOfUndying", "bindingCurseInvalidation", "blockChunkLoaderKeepWorldTickUpdate",
        "blockChunkLoaderRangeController", "blockChunkLoaderTimeController", "blockDropsDirectlyEnterInventory",
        "blockEventPacketRange", "blockHardnessSyncProtocol", "blockPlacementIgnoreEntity",
        "blowUpEverything", "breedableParrots", "canActivatesObserver",
        "canMineSpawner", "carpetAlwaysSetDefault", "carpets",
        "channelingIgnoreConditions", "chatMessageLengthLimitUnlocked",
        "chunkTickSpeed", "chunkUpdatePacketThreshold", "cleanLogs",
        "clientSettingsLostOnRespawnFix", "climbingBoat", "commandAmspDebug",
        "commandAnvilInteractionDisabled", "commandAtSomeOnePlayer", "commandBellChunkloader",
        "commandCarpetExtensionModWikiHyperlink", "commandCreeper", "commandCustomAntiFireItems",
        "commandCustomBlockBlastResistance", "commandCustomBlockHardness", "commandCustomCommandPermissionLevel",
        "commandCustomMovableBlock", "commandDraw", "commandFinder",
        "commandGetClientPlayerFps", "commandGetHeldItemID", "commandGetPlayerSkull",
        "commandGetSaveSize", "commandGetSystemInfo", "commandGoto",
        "commandHere", "commandItemShadowing", "commandKillMe",
        "commandLifeTime", "commandLocationTag", "commandLocations",
        "commandLog", "commandMail", "commandManipulate",
        "commandNavigate", "commandNoteblockChunkloader", "commandPacketInternetGroper",
        "commandPerimeterInfo", "commandPistonChunkloader", "commandPlayerAction",
        "commandPlayerActionPerTick", "commandPlayerChunkLoadController", "commandPlayerLeader",
        "commandPlayerManager", "commandPlayerNoNetherPortalTeleport", "commandPossession",
        "commandRaid", "commandRaycast", "commandRefresh",
        "commandRemoveEntity", "commandRuleSearch", "commandSetPlayerPose",
        "commandSleep", "commandSpawn", "commandSpectator",
        "commandSpeedTest", "commandTrackAI", "commandWhere",
        "commandXpTransfer", "craftableCarvedPumpkin", "craftableElytra",
        "craftableEnchantedGoldenApples", "creativeHitRemoveEntity", "creativeImmuneKill",
        "creativeInstantTame", "creativeOneHitKill", "creativePlayersLoadChunks",
        "cryingObsidianNetherPortal", "customBlockUpdateSuppressor", "customizedNetherPortal",
        "damageEnchantmentCompatible", "debugNbtQueryNoPermission", "defaultLoggers",
        "deobfuscateCrashReportStackTrace", "destroyBlockPosWarningDisabled", "disableCreativeContainerDrops",
        "disableMobPeacefulDespawn", "dispensersFireDragonBreath", "displayPlayerSummoner",
        "dustTrapdoorReintroduced", "easyGetPitcherPod", "easyMaxLevelBeacon",
        "easyWitherSkeletonSkullDrop", "elytraFireworkKeepLeashConnection", "enchantCommandNoRestriction",
        "endPortalChunkLoadDisabled", "endPortalOpenedSoundDisabled", "enderDragonNoDestroyBlock",
        "enhancedWorldEater", "entityBrainMemoryUnfreedFix", "entityChunkSectionIndexXOverflowFix",
        "entityIdCounterLoggerSamplingDuration", "entityInstantDeathRemoval", "entityMomentumLoss",
        "entityPathNavigationStuckDetectionUseRealTimeReintroduced", "entityPlacementIgnoreCollision", "entityTrackerDistance",
        "entityTrackerInterval", "experienceOrbMerge", "experimentalMinecartEnabled",
        "experimentalMinecartSpeed", "explosionPacketRange", "failSoftBlockStateParsing",
        "fakePeace", "fakePlayerActionKeepItem", "fakePlayerAutoRestock",
        "fakePlayerHeal", "fakePlayerInteractLikeClient", "fakePlayerKeepInventory",
        "fakePlayerKeepInventoryCondition", "fakePlayerMaxItemOperationCount", "fakePlayerNoScoreboardCounter",
        "fakePlayerPickUpController", "fakePlayerRemoteSpawning", "fakePlayerShulkerBoxItemHandling",
        "fakePlayerSpawnMemoryLeakFix", "fakePlayerSpawnNoKnockback", "fakePlayerTicksLikeRealPlayer",
        "fakePlayerUseOfflinePlayerUUID", "fancyFakePlayerName", "farmlandPreventStepping",
        "fastRedstoneDust", "fasterMovement", "fasterMovementController",
        "fertilizableSmallFlower", "fillCommandModeEnhance", "flattenTriangularDistribution",
        "flippinCactusExtras", "flippinCactusSoundEffect", "fluidDestructionDisabled",
        "foliageGenerateDisabled", "forceRestock", "fullMoonEveryDay",
        "furnaceSmeltingTimeController", "gazeDisguiseEquipmentExtended", "headHunter",
        "hopperNoItemCost", "hopperXpCounters", "incompatibleNetworkProtocolWarningDisabled",
        "infiniteDurability", "instantBlockUpdaterReintroduced", "instantCommandBlock",
        "invulnerable", "ironGolemNoDropFlower", "itemEntityCreateNetherPortalDisabled",
        "itemPickupRangeExpand", "itemPickupRangeExpandPlayerControl", "jebSheepDropRandomColorWool",
        "keepMobInLazyChunks", "keepWorldTickUpdate", "kirinArm",
        "knockbackStick", "largeBarrel", "largeBundle",
        "largeEnderChest", "largeShulkerBox", "lifeTimeTrackerConsidersMobcap",
        "lightQueueLoggerSamplingDuration", "lightUpdates", "limitPhantomSpawn",
        "loggerMovement", "manipulateBlockLimit", "maxBlockPlaceDistance",
        "maxBlockPlaceDistanceReferToEntity", "maxChainUpdateDepth", "maxLinesPerPage",
        "maxPlayerBlockInteractionRange", "maxPlayerBlockInteractionRangeScope", "maxPlayerEntityInteractionRange",
        "maxPlayerEntityInteractionRangeScope", "microTiming", "microTimingDyeMarker",
        "microTimingTarget", "microTimingTickDivision",
        "minecartPlaceableOnGround", "minecartTakePassengerMinVelocity", "mobcapsDisplayIgnoreMisc",
        "moveableReinforcedDeepslate", "naturalSpawningUse13Heightmap", "naturalSpawningUse13HeightmapExtra",
        "netherPortalMaxSize", "noFamilyPlanning", "noToolBreak",
        "noteBlockChunkLoader", "oakBalloonPercent", "onlyOpCanSpawnRealPlayerInWhitelist",
        "onlyPlayerCanCreateNetherPortal", "opPlayerNoCheat", "openGameRulePermission",
        "openPlayerInventory", "openSeedPermission", "openTpPermission",
        "openVillagerInventory", "optimizedDragonRespawn", "optimizedFastEntityMovement",
        "optimizedHardHitBoxEntityCollision", "optimizedTNTHighPriority", "overspawningReintroduced",
        "perfectInvisibility", "persistentLoggerSubscription", "phantomSpawnAlert",
        "pistonBlockChunkLoader", "playerCommandCloseScreen", "playerCommandOpenPlayerInventory",
        "playerCommandOpenPlayerInventoryGcaStyle", "playerCommandOpenPlayerInventoryOption", "playerCommandSummonMannequin",
        "playerCommandTeleportFakePlayer", "playerDropHead", "playerDropsNotDespawning",
        "playerManagerForceComment", "poiUpdates", "pointedDripstoneCollisionBoxDisabled",
        "preciseEntityPlacement", "preventAdministratorCheat", "preventEndSpikeRespawn",
        "preventServerPause", "protectionEnchantmentCompatible", "quickSettingFakePlayerCraft",
        "quickShulker", "realPlayerControlDisabled", "recordServerCommand",
        "redstoneComponentSound", "redstoneDustRandomUpdateOrder", "regeneratingDragonEgg",
        "renewableDragonEgg", "renewableDragonHead", "renewableElytra",
        "renewableNetheriteScrap", "reusableSmithingTemplate", "riptideIgnoreConditions",
        "rottenFleshBurnedIntoLeather", "safeFlight", "sandDupingFix",
        "scriptsAppStore", "scriptsAutoload", "sendPlayerDeathLocation",
        "setAnvilExperienceConsumptionLimit", "sharedVillagerDiscounts", "shulkerBoxCCEReintroduced",
        "shulkerBoxStackable", "shulkerGolem", "simpleUpdateSkipper",
        "sneakInvisibility", "sneakToEditSign", "softDeepslate",
        "softNetherite", "softObsidian", "softOres",
        "soundSuppressionSimulator", "spawnBabyProbably", "spawnJockeyProbably",
        "spawnLeaderZombieProbably", "speedTestCommandMaxTestSize", "stackableDiscounts",
        "stackableShulkerBoxes", "stopCommandDoubleConfirmation", "stringDupeReintroduced",
        "strongLeash", "structureBlockDoNotPreserveFluid", "superBow",
        "superLeash", "superZombieDoctor", "suppressionMismatchInDestroyBlockPosWarn",
        "syncServerMsptMetricsData", "synchronizedLightThread", "tickCommandCarpetfied",
        "tickCommandEnhance", "tickCommandPermission", "tickFreezeCommandToggleable",
        "tickFreezeDeepCommand", "tickProfilerCommandsReintroduced", "tickSprintZeroMeansStop",
        "tickWarpCommandAsAnAlias", "tileTickLimit", "tiscmNetworkProtocol",
        "tntDupingFix", "tooledTNT", "totallyNoBlockUpdate",
        "totemOfUndyingInvincibleTime", "truePeacefulMode", "turtleEggFastMine",
        "ultraSecretSetting", "updateSkippingSimulator", "updateSuppressionBlock",
        "updateSuppressionSimulator", "vaultBlacklistDisabled", "villagerHeal",
        "villagerVoidTrading", "violentNetherPortalCreation", "visualizeProjectileLoggerEnabled",
        "welcomeMessage", "witchGlowstoneDustDropController", "witchRedstoneDustDropController",
        "witherSpawnedSoundDisabled", "yeetAsyncTaskExecutionDelay", "yeetIdleMspt",
        "yeetOutOfOrderChatKick", "yeetUpdateSuppressionCrash", "zombifiedPiglinDropLootIfAngryReintroduced"
    );

    /** Coverage is measured against the upstream contract, which can be a native fix or a test value. */
    enum Support {
        GAMEPLAY("menu.active", true),
        NATIVE("menu.native", true),
        TEST("menu.test", true),
        STORAGE("menu.storage", false),
        REMOVED("menu.readOnly", false);

        final String message;
        final boolean implemented;

        Support(String message, boolean implemented) {
            this.message = message;
            this.implemented = implemented;
        }
    }

    static Support support(String name) {
        return switch (name) {
            // In 26.3 these fixes are unconditional. Never disable vanilla behavior when the flag is false.
            case "ctrlQCraftingFix", "cauldronBlockItemInteractFix", "minecartFullDropBackport" -> Support.NATIVE;
            case "testRule" -> Support.TEST; // AMS exercises the rule lifecycle without changing the world.
            case "removed" -> Support.REMOVED;
            default -> CarpetConfigHooks.SHARED.containsKey(name) || GAMEPLAY.contains(name) ? Support.GAMEPLAY : Support.STORAGE;
        };
    }

    public static boolean implemented(String name) {
        return support(name).implemented;
    }

    private CarpetRuleRegistry() {}

    public static Set<String> names() {
        return RULES.keySet();
    }

    /** Commands and wire data use this view. Configuration and API snapshots retain all bindings. */
    public static Set<String> availableNames() {
        return Available.NAMES;
    }

    public static boolean isAvailable(String name) {
        return availableNames().contains(name);
    }

    public static void requireAvailable(String name) {
        if (!isAvailable(name)) throw new CarpetTranslations.RuleError("error.unknownRule", name);
    }

    // Read the same startup setting as the other Org actions, after binding initialization.
    private static final class Available {
        static final Set<String> NAMES = load();

        private static Set<String> load() {
            if (CarpetOrgFinder.hidden()) return names();
            var visible = new TreeSet<>(names());
            visible.removeIf(CarpetRuleMetadata::isHidden);
            return Collections.unmodifiableSet(visible);
        }
    }

    public static Binding get(String name) {
        Binding binding = RULES.get(name);
        if (binding == null) throw new CarpetTranslations.RuleError("error.unknownRule", name);
        return binding;
    }

    private static Map<String, Binding> createBindings() {
        Map<String, Binding> result = new TreeMap<>();
        for (Class<?> type : List.of(GeneralCompatConfig.class, FakePlayerCompatConfig.class,
                WoolHopperCounterConfig.class, RemovedConfig.class)) {
            for (Field field : type.getFields()) {
                GlobalConfig info = field.getAnnotation(GlobalConfig.class);
                if (info == null) continue;
                String name = info.value().split("[.]", 2)[1];
                try {
                    var binding = new Binding(name, info.value(), field, field.get(null), info.lock());
                    if (result.putIfAbsent(name, binding) != null) throw new IllegalStateException("Duplicate rule " + name);
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    // Check the entire candidate state, independent of YAML order or which side changed.
    static void validateTogether(Map<String, Object> values) {
        if (Boolean.TRUE.equals(values.get("synchronizedLightThread"))
                && Set.of("suppressed", "off").contains(values.get("lightUpdates"))) {
            throw new IllegalArgumentException("synchronizedLightThread requires lightUpdates=on or ignored.");
        }
        if (!Boolean.TRUE.equals(values.get("optimizedTNT")) && !Double.valueOf(-1).equals(values.get("tntRandomRange"))) {
            throw new CarpetTranslations.RuleError("error.requiresOptimizedTnt");
        }
    }

    public static String format(Object value) {
        if (value instanceof List<?> list) {
            return list.isEmpty() ? "none" : String.join(",", list.stream().map(Object::toString).toList());
        }
        return value.toString();
    }

    public record Binding(String name, String path, Field field, Object defaultValue, boolean restart) {
        public String section() {
            return path.substring(0, path.indexOf('.'));
        }

        public Object value() {
            try {
                return field.get(null);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }

        void apply(Object value) {
            try {
                field.set(null, value);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }

        public Object parse(String text) {
            if (text.length() > 1024 || text.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("Invalid or oversized rule value.");
            if (name.equals("language")) text = text.toLowerCase(Locale.ROOT).replace('-', '_');
            var definition = CarpetRuleMetadata.get(this.name);
            if (this.name.equals("updateSuppressionSimulator")) {
                for (String choice : definition.options()) {
                    if (choice.equalsIgnoreCase(text)) {
                        text = choice;
                        break;
                    }
                }
            }
            if (!definition.project().equals("Carpet Org Addition") && definition.strict() && !definition.options().isEmpty()
                    && !definition.options().contains(text))
                throw new CarpetTranslations.RuleError("error.options", String.join(", ", definition.options()));
            Class<?> type = this.field.getType();
            Object value;
            if (type == boolean.class) {
                if (!"true".equalsIgnoreCase(text) && !"false".equalsIgnoreCase(text)) {
                    throw new CarpetTranslations.RuleError("error.boolean");
                }
                value = Boolean.parseBoolean(text);
            } else if (type == int.class) {
                value = Integer.parseInt(text);
            } else if (type == long.class) {
                value = Long.parseLong(text);
            } else if (type == float.class) {
                value = Float.parseFloat(text);
            } else if (type == double.class) {
                value = Double.parseDouble(text);
            } else if (type == String.class) {
                String lower = text.toLowerCase(Locale.ROOT);
                boolean enumValue = !Set.of("", "String", "boolean", "int", "long", "double", "float").contains(definition.type());
                value = switch (this.name) {
                    case "scriptsAppStore" -> text.replaceFirst("/+$", "");
                    case "fakePlayerPickUpController" -> switch (lower) {
                        case "mainhandonly" -> "MainHandOnly";
                        case "nopickup" -> "NoPickUp";
                        default -> lower;
                    };
                    case "sendPlayerDeathLocation" -> switch (lower) {
                        case "realplayeronly" -> "realPlayerOnly";
                        case "fakeplayeronly" -> "fakePlayerOnly";
                        default -> lower;
                    };
                    case "maxPlayerBlockInteractionRangeScope", "maxPlayerEntityInteractionRangeScope", "lightUpdates",
                         "betterTotemOfUndying", "blockDropsDirectlyEnterInventory", "largeBundle",
                         "violentNetherPortalCreation",
                         "noteBlockChunkLoader", "pistonBlockChunkLoader", "fakePlayerKeepInventoryCondition",
                         "openPlayerInventory", "amsUpdateSuppressionCrashFix", "blueSkullController",
                         "itemAntiExplosion", "channelingIgnoreConditions", "renewableCoral", "thickFungusGrowth", "redstoneDustRandomUpdateOrder",
                         "chainStone",
                         "forceOpenContainer", "carpetCommandPermissionLevel", "microTimingDyeMarker",
                         "microTimingTarget", "microTimingTickDivision" -> lower;
                    default ->
                            enumValue || definition.project().equals("Carpet Org Addition") || (this.name.startsWith("command") || this.name.startsWith("playerCommand") || this.name.equals("loggerMovement") || this.name.equals("fakePlayerRemoteSpawning")) && Set.of("true", "false", "ops", "0", "1", "2", "3", "4").contains(lower) ? lower : text;
                };
            } else if (List.class.isAssignableFrom(type)) {
                value = text.isBlank() || "none".equalsIgnoreCase(text) ? List.of()
                        : Arrays.stream(text.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
            } else {
                throw new IllegalArgumentException("Unsupported rule type: " + type.getSimpleName());
            }
            // TIS uses NaN specifically to disable automatic passenger pickup.
            boolean noPassengers = name.equals("minecartTakePassengerMinVelocity") && value instanceof Double v && v.isNaN();
            if (value instanceof Double d && !Double.isFinite(d) && !noPassengers || value instanceof Float f && !Float.isFinite(f))
                throw new IllegalArgumentException("Expected a finite number.");
            validate(this.name, value);
            return value;
        }
    }

    public static void validate(final String name, final Object value) {
        var metadata = CarpetRuleMetadata.get(name);
        String optionValue = metadata.type().equals("String") ? value.toString() : value.toString().toLowerCase(Locale.ROOT);
        if (metadata.project().equals("Carpet Org Addition") && metadata.strict() && !metadata.options().isEmpty() && !(value instanceof Boolean)
                && !metadata.options().contains(optionValue)) {
            throw new CarpetTranslations.RuleError("error.options", String.join(", ", metadata.options()));
        }
        Set<String> choices = switch (name) {
            case "renewableCoral" -> Set.of("false", "true", "expanded");
            case "redstoneDustRandomUpdateOrder" -> Set.of("false", "true", "none", "shuffle", "random_pos");
            case "thickFungusGrowth" -> Set.of("false", "random", "all");
            case "chainStone" -> Set.of("false", "true", "stick_to_all");
            case "forceOpenContainer" -> Set.of("false", "any", "shulker_box");
            case "carpetCommandPermissionLevel" -> Set.of("ops", "2", "4");
            case "commandScriptACE" -> Set.of("ops", "0", "1", "2", "3", "4");
            case "commandScript", "commandDistance", "commandLog", "commandRemoveEntity", "commandSleep", "commandRefresh",
                 "commandRaycast", "fillCommandModeEnhance", "commandPlayerChunkLoadController", "commandHere",
                 "commandWhere", "commandGoto", "commandGetPlayerSkull", "commandGetHeldItemID",
                 "commandGetSaveSize", "commandGetSystemInfo", "commandKillMe", "commandRuleSearch", "commandSpectator",
                 "commandCreeper",
                 "commandXpTransfer", "commandProfile", "commandTick", "commandPlayer", "tickCommandPermission",
                 "commandRaid", "commandLifeTime", "commandPossession",
                 "commandItemShadowing", "commandLocations", "commandNavigate", "fakePlayerRemoteSpawning",
                 "commandPlayerActionPerTick",
                 "playerCommandOpenPlayerInventory", "loggerMovement", "commandSpeedTest", "commandSpawn",
                 "commandInfo", "commandManipulate", "commandDraw", "commandTrackAI", "commandPerimeterInfo" ->
                    Set.of("true", "false", "ops", "0", "1", "2", "3", "4");
            case "microTimingDyeMarker" -> Set.of("true", "false", "clear");
            case "microTimingTarget" -> Set.of("marker_only", "labelled", "in_range", "all");
            case "microTimingTickDivision" -> Set.of("world_timer", "player_action");
            case "amsTranslationMode" -> Set.of("client", "server");
            case "amsUpdateSuppressionCrashFix" -> Set.of("false", "true", "silence");
            case "updateSuppressionSimulator" ->
                    Set.of("false", "true", "stackoverflowerror", "outofmemoryerror", "classcastexception", "illegalargumentexception", "illegalstateexception");
            case "blueSkullController" -> Set.of("vanilla", "surely", "never");
            case "itemAntiExplosion" -> Set.of("false", "true", "no_blast_wave");
            case "channelingIgnoreConditions" -> Set.of("false", "ignore_weather", "ignore_weather_and_sky");
            case "violentNetherPortalCreation" -> Set.of("false", "replaceable", "all");
            case "maxPlayerBlockInteractionRangeScope", "maxPlayerEntityInteractionRangeScope" ->
                    Set.of("server", "global");
            case "fakePlayerPickUpController" -> Set.of("false", "mainhandonly", "nopickup");
            case "sendPlayerDeathLocation" -> Set.of("false", "all", "realplayeronly", "fakeplayeronly");
            case "betterTotemOfUndying" -> Set.of("vanilla", "inventory", "inventory_with_shulker_box");
            case "blockDropsDirectlyEnterInventory" -> Set.of("false", "true", "custom");
            case "largeBundle" -> Set.of("false", "9x3", "9x6");
            case "lightUpdates" -> Set.of("on", "suppressed", "ignored", "off");
            case "noteBlockChunkLoader" -> Set.of("false", "bone_block", "wither_skeleton_skull", "note_block");
            case "pistonBlockChunkLoader" -> Set.of("false", "bone_block", "bedrock", "all");
            case "openPlayerInventory" -> Set.of("false", "fake_player", "any_player");
            case "playerCommandOpenPlayerInventoryOption" ->
                    Set.of("fake_player", "online_player", "non_whitelist", "all_player");
            case "fakePlayerKeepInventoryCondition" -> Set.of("unconditional", "killed_by_player_or_the_void");
            default ->
                    name.startsWith("command") && value instanceof String ? Set.of("true", "false", "ops", "0", "1", "2", "3", "4") : Set.of();
        };
        if (!choices.isEmpty() && !choices.contains(value.toString().toLowerCase(Locale.ROOT))) {
            throw new CarpetTranslations.RuleError("error.options", String.join(", ", choices));
        }
        if (name.equals("witchRedstoneDustDropController") || name.equals("witchGlowstoneDustDropController")) {
            if ((int) value < -1 || (int) value > 64) throw new IllegalArgumentException("Expected -1 or 0 to 64.");
        }
        if (name.equals("breedableParrots") && !value.equals("none")
                && net.minecraft.resources.Identifier.tryParse((String) value) == null) {
            throw new IllegalArgumentException("Expected an item identifier or none.");
        }
        if (name.equals("chunkUpdatePacketThreshold") && ((int) value < 2 || (int) value > 65536))
            throw new IllegalArgumentException("Expected 2 to 65536.");
        if (name.equals("setBedrockHardness") && (float) value != -1.0F && (float) value < 0.0F)
            throw new IllegalArgumentException("Expected -1 or a nonnegative hardness.");
        if (name.equals("hardcodeTNTangle")) {
            double angle = (double) value;
            if (!(angle == -1 || angle >= 0 && angle < Math.PI * 2))
                throw new IllegalArgumentException("Expected -1 or an angle from 0 up to 2 pi.");
        }
        if (name.equals("quasiConnectivity")) {
            int maximum = Integer.MAX_VALUE;
            var server = net.minecraft.server.MinecraftServer.getServer();
            if (server != null && server.isReady()) {
                maximum = 1;
                for (var world : server.getAllLevels()) maximum = Math.max(maximum, world.getHeight() - 1);
            }
            if ((int) value < 0 || (int) value > maximum)
                throw new IllegalArgumentException("Expected a quasi connectivity range from 0 to " + maximum + ".");
        }
        if (name.equals("structureBlockIgnored")) {
            var id = net.minecraft.resources.Identifier.tryParse(value.toString());
            if (id == null) throw new IllegalArgumentException("Unknown block: " + value);
            var server = net.minecraft.server.MinecraftServer.getServer();
            if (server != null && server.isReady() && !net.minecraft.core.registries.BuiltInRegistries.BLOCK.containsKey(id))
                throw new IllegalArgumentException("Unknown block: " + value);
        }
        if ((name.equals("pushLimit") || name.equals("railPowerLimit") || name.equals("sculkSensorRange")) && ((int) value < 1 || (int) value > 1024))
            throw new IllegalArgumentException("Expected 1 to 1024.");
        if (name.equals("forceloadLimit") && ((int) value < 1 || (int) value > 20_000_000))
            throw new IllegalArgumentException("Expected 1 to 20000000.");
        if ((name.equals("maxEntityCollisions") || name.equals("pingPlayerListLimit") || name.equals("fillLimit")) && (int) value < 0)
            throw new IllegalArgumentException("Expected a nonnegative value.");
        if ((name.equals("viewDistance") || name.equals("simulationDistance")) && ((int) value < 0 || (int) value > 32))
            throw new IllegalArgumentException("Expected 0 to 32.");
        if (name.equals("easyGetPitcherPod") && (int) value != 0 && ((int) value < 2 || (int) value > 100))
            throw new IllegalArgumentException("Expected 0 or 2 to 100.");
        if (name.equals("creativeFlySpeed") && !((double) value >= 0))
            throw new IllegalArgumentException("Expected a nonnegative flight multiplier.");
        if (name.equals("creativeFlyDrag") && (!Double.isFinite((double) value) || (double) value < 0 || (double) value > 1))
            throw new IllegalArgumentException("Expected drag from 0 to 1.");
        if (name.equals("renewableNetheriteScrap") && (!Double.isFinite((double) value) || (double) value < 0 || (double) value > 1))
            throw new IllegalArgumentException("Expected a finite probability from 0 to 1.");
        if (name.equals("structureBlockLimit") && (int) value < 48)
            throw new IllegalArgumentException("Minimum structure block limit is 48.");
        if (name.equals("chunkTickSpeed") && (int) value < 0)
            throw new IllegalArgumentException("Expected a nonnegative chunk tick speed.");
        if (name.equals("oakBalloonPercent") && ((int) value < -1 || (int) value > 100))
            throw new IllegalArgumentException("Expected -1 or a percentage from 0 to 100.");
        if (name.equals("beaconRangeExpand") && (int) value > 1024)
            throw new IllegalArgumentException("Maximum beacon range expansion is 1024.");
        if (name.equals("maxPlayerBlockInteractionRange") || name.equals("maxPlayerEntityInteractionRange")
                || name.equals("maxClientInteractionReachDistance")) {
            double range = (double) value;
            if (!(range == -1.0 || range >= 0.0 && range <= 512.0))
                throw new IllegalArgumentException("Expected -1 or a range from 0 to 512.");
        }
        if (name.equals("enhancedWorldEater")) {
            double resistance = (double) value;
            if (!(resistance == -1.0 || resistance >= 0.0 && resistance <= 16.0))
                throw new IllegalArgumentException("Expected -1 or a resistance from 0 to 16.");
        }
        if (name.equals("minecartTakePassengerMinVelocity") && (double) value < 0)
            throw new IllegalArgumentException("Expected a nonnegative minecart speed or NaN.");
        if (name.equals("experimentalMinecartSpeed") && ((int) value < -1 || (int) value > 1000))
            throw new IllegalArgumentException("Expected a minecart speed from -1 to 1000.");
        if (name.equals("itemPickupRangeExpand") && (int) value < 0)
            throw new IllegalArgumentException("Expected a nonnegative pickup expansion.");
        if (name.equals("maxLinesPerPage") && (int) value <= 0)
            throw new IllegalArgumentException("Expected a positive page size.");
        if (name.equals("perfPermissionLevel") && (int) value != 2 && (int) value != 4)
            throw new IllegalArgumentException("Expected permission level 2 or 4.");
        if (name.equals("flippinCactusSoundEffect") && ((int) value < 0 || (int) value > 5))
            throw new IllegalArgumentException("Expected a sound effect from 0 to 5.");
        if (name.equals("updateSuppressionBlock") && (int) value < -1)
            throw new IllegalArgumentException("Expected -1 or a nonnegative update allowance.");
        if ((name.equals("blockChunkLoaderTimeController") || name.equals("blockChunkLoaderRangeController")) && ((int) value < 1 || (int) value > 300))
            throw new IllegalArgumentException("Expected a value from 1 to 300.");
        if ((name.equals("entityIdCounterLoggerSamplingDuration") || name.equals("lightQueueLoggerSamplingDuration")) && (int) value <= 0)
            throw new IllegalArgumentException("Expected a positive sampling duration.");
        if (name.equals("speedTestCommandMaxTestSize") && (int) value <= 0)
            throw new IllegalArgumentException("Expected a positive test size.");
        if (name.equals("manipulateBlockLimit") && (int) value <= 0)
            throw new IllegalArgumentException("Expected a positive block limit.");
        if (name.equals("tileTickLimit") && (int) value <= 0)
            throw new IllegalArgumentException("Expected a positive scheduled tick limit.");
        if (name.equals("HUDLoggerUpdateInterval") && ((int) value < 1 || (int) value > 1000))
            throw new IllegalArgumentException("Expected a HUD interval from 1 to 1000.");
        if (name.equals("netherPortalMaxSize") && ((int) value < 2 || (int) value > 384))
            throw new IllegalArgumentException("Expected a portal size from 2 to 384.");
        if (name.equals("setAnvilExperienceConsumptionLimit")) {
            int limit = (int) value;
            if (limit != -1 && (limit < 1 || limit > 10000))
                throw new IllegalArgumentException("Expected -1 or a limit from 1 to 10000.");
        }
        if ((name.equals("fakePlayerNamePrefix") || name.equals("fakePlayerNameSuffix"))
                && !"#none".equals(value) && !value.toString().matches("[A-Za-z0-9_]{1,16}"))
            throw new CarpetTranslations.RuleError("error.affix");
        if (name.equals("tntRandomRange")) {
            double range = (double) value;
            if (!(range == -1.0D || range >= 0.0D && range <= Float.MAX_VALUE))
                throw new CarpetTranslations.RuleError("error.tntRange");
        }
        if (Set.of("blockEventPacketRange", "explosionPacketRange", "voidDamageAmount").contains(name) && !((double) value >= 0))
            throw new IllegalArgumentException("Expected a nonnegative value.");
        if (name.equals("snowMeltMinLightLevel") && (int) value < 0)
            throw new IllegalArgumentException("Expected a nonnegative light threshold.");
        if (name.equals("maxBlockPlaceDistance") && !((double) value == -1 || (double) value >= 0 && (double) value <= 256))
            throw new IllegalArgumentException("Expected -1 or a placement distance from 0 to 256.");
        if (name.equals("customPiglinBarteringTime") && (long) value < -1)
            throw new IllegalArgumentException("Expected -1 or a nonnegative bartering time.");
        if (name.equals("fakePlayerMaxItemOperationCount") && (int) value != -1 && (int) value < 1)
            throw new IllegalArgumentException("Expected -1 or a positive action count.");
        if (name.equals("voidRelatedAltitude") && !((double) value < 0))
            throw new IllegalArgumentException("Expected a negative altitude.");
        if (name.equals("renewableElytra") && !((double) value >= 0 && (double) value <= 1))
            throw new IllegalArgumentException("Expected a probability from 0 to 1.");
        if (Set.of("spawnBabyProbably", "spawnJockeyProbably", "spawnLeaderZombieProbably").contains(name)
                && !((double) value >= -1 && (double) value <= 1))
            throw new IllegalArgumentException("Expected a probability from -1 to 1.");
        if (name.equals("tntPowerController") && !((double) value == -1 || (double) value >= 0 && (double) value <= 128))
            throw new IllegalArgumentException("Expected -1 or an explosion power from 0 to 128.");
        if (name.equals("voidDamageAmount") && (double) value > Float.MAX_VALUE)
            throw new IllegalArgumentException("Void damage exceeds the maximum damage amount.");
        if (name.equals("tntFuseDuration") && ((int) value < 0 || (int) value > Short.MAX_VALUE))
            throw new IllegalArgumentException("Expected a fuse from 0 to 32767.");
        if (name.equals("xpTrackingDistance") && !((double) value >= 0 && (double) value <= 128))
            throw new IllegalArgumentException("Expected a tracking distance from 0 to 128.");
        if (name.equals("voidDamageIgnorePlayer")) {
            String modes = value.toString();
            if (!Set.of("true", "false").contains(modes) && (modes.isEmpty()
                    || Arrays.stream(modes.split(",", -1)).anyMatch(mode -> net.minecraft.world.level.GameType.byName(mode, null) == null)))
                throw new IllegalArgumentException("Expected true, false, or a comma separated list of game modes.");
        }
        if (name.equals("stackableShulkerBoxes") && !Set.of("true", "false").contains(value.toString().toLowerCase(Locale.ROOT))) {
            int size = Integer.parseInt(value.toString());
            if (size < 2 || size > 64)
                throw new IllegalArgumentException("Expected false, true, or a size from 2 to 64.");
        }
    }
}
