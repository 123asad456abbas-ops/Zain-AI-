package com.zainai.config;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * Forge configuration for Zain AI.
 * API keys are NEVER stored in config files or hardcoded in source.
 */
public final class ZainConfig {
    public static final ForgeConfigSpec COMMON_SPEC;
    public static final Common COMMON;

    public static final ForgeConfigSpec CLIENT_SPEC;
    public static final Client CLIENT;

    static {
        ForgeConfigSpec.Builder commonBuilder = new ForgeConfigSpec.Builder();
        COMMON = new Common(commonBuilder);
        COMMON_SPEC = commonBuilder.build();

        ForgeConfigSpec.Builder clientBuilder = new ForgeConfigSpec.Builder();
        CLIENT = new Client(clientBuilder);
        CLIENT_SPEC = clientBuilder.build();
    }

    private ZainConfig() {}

    public static final class Common {
        public final ForgeConfigSpec.ConfigValue<String> apiKeyEnvVar;
        public final ForgeConfigSpec.ConfigValue<String> liveModel;
        public final ForgeConfigSpec.ConfigValue<String> textVisionModel;
        public final ForgeConfigSpec.ConfigValue<String> voiceName;
        public final ForgeConfigSpec.ConfigValue<String> defaultLanguage;
        public final ForgeConfigSpec.BooleanValue autonomousDefault;
        public final ForgeConfigSpec.IntValue followDistanceBlocks;
        public final ForgeConfigSpec.IntValue scanRadiusBlocks;
        public final ForgeConfigSpec.IntValue maxBlocksPerBuildTick;
        public final ForgeConfigSpec.IntValue largeBuildPermissionThreshold;
        public final ForgeConfigSpec.IntValue aiScanCooldownTicks;
        public final ForgeConfigSpec.BooleanValue allowEmergencyRecallTeleport;
        public final ForgeConfigSpec.IntValue emergencyRecallDistance;
        public final ForgeConfigSpec.BooleanValue strictSurvivalBuilding;
        public final ForgeConfigSpec.BooleanValue autoJoinOnWorldLoad;
        public final ForgeConfigSpec.BooleanValue autoRespawnOnDeath;
        public final ForgeConfigSpec.IntValue respawnDelaySeconds;
        public final ForgeConfigSpec.BooleanValue keepInventoryOnDeath;

        public final ForgeConfigSpec.IntValue brainDecisionIntervalTicks;
        public final ForgeConfigSpec.BooleanValue independentAwayFromOwner;
        public final ForgeConfigSpec.BooleanValue autonomousShelterBuilding;
        public final ForgeConfigSpec.BooleanValue autonomousBasePlacement;
        public final ForgeConfigSpec.IntValue minFoodTarget;
        public final ForgeConfigSpec.IntValue minWoodTarget;
        public final ForgeConfigSpec.IntValue minCobbleTarget;
        public final ForgeConfigSpec.IntValue minTorchTarget;
        public final ForgeConfigSpec.IntValue minCoalTarget;
        public final ForgeConfigSpec.IntValue minIronTarget;
        public final ForgeConfigSpec.IntValue lowToolDurabilityThreshold;
        public final ForgeConfigSpec.IntValue unproductiveCooldownMinutes;
        public final ForgeConfigSpec.IntValue askOwnerHelpCooldownSeconds;
        public final ForgeConfigSpec.BooleanValue requireCraftingTableFor3x3;
        public final ForgeConfigSpec.BooleanValue keepZainChunkLoaded;
        public final ForgeConfigSpec.BooleanValue autonomousSmallBridges;
        public final ForgeConfigSpec.IntValue maxAutonomousBridgeLength;
        public final ForgeConfigSpec.BooleanValue requirePermissionForBosses;
        public final ForgeConfigSpec.BooleanValue deathRecoveryReminder;
        public final ForgeConfigSpec.BooleanValue enableDay1000Report;
        public final ForgeConfigSpec.IntValue proactiveChatCooldownSeconds;
        public final ForgeConfigSpec.ConfigValue<String> chatVerbosity;
        public final ForgeConfigSpec.ConfigValue<String> progressionMode;
        public final ForgeConfigSpec.ConfigValue<String> gearShareMode;

        public final ForgeConfigSpec.IntValue baseWoodTarget;
        public final ForgeConfigSpec.IntValue baseIronTarget;
        public final ForgeConfigSpec.IntValue baseDiamondTarget;
        public final ForgeConfigSpec.IntValue baseFoodTarget;
        public final ForgeConfigSpec.IntValue baseCobbleTarget;
        public final ForgeConfigSpec.IntValue baseCoalTarget;
        public final ForgeConfigSpec.IntValue baseRedstoneTarget;
        public final ForgeConfigSpec.IntValue baseLapisTarget;
        public final ForgeConfigSpec.IntValue storageAuditCooldownSeconds;
        public final ForgeConfigSpec.IntValue maxTerrainModifyBlocks;
        public final ForgeConfigSpec.IntValue maxBuildFootprintSize;
        public final ForgeConfigSpec.IntValue maxAreaSideLength;
        public final ForgeConfigSpec.IntValue maxAreaVolume;
        public final ForgeConfigSpec.IntValue maxAreaOpsPerTick;
        public final ForgeConfigSpec.IntValue areaConfirmThreshold;
        public final ForgeConfigSpec.IntValue pvpDecisionIntervalTicks;
        public final ForgeConfigSpec.BooleanValue enableAdvancedPvpMechanics;
        public final ForgeConfigSpec.BooleanValue enableFallClutching;
        public final ForgeConfigSpec.BooleanValue enableOpponentAdaptation;
        public final ForgeConfigSpec.BooleanValue preserveLowDurabilityGear;
        public final ForgeConfigSpec.BooleanValue enableSmartFallRecovery;
        public final ForgeConfigSpec.IntValue stuckDetectionTicks;
        public final ForgeConfigSpec.IntValue escapeScanRadius;
        public final ForgeConfigSpec.IntValue maxEscapeHeight;
        public final ForgeConfigSpec.BooleanValue allowEmergencyEscapeTeleport;
        public final ForgeConfigSpec.ConfigValue<String> tabDisplayName;
        public final ForgeConfigSpec.BooleanValue enableTabListEntry;
        public final ForgeConfigSpec.BooleanValue showHealthInTab;
        public final ForgeConfigSpec.BooleanValue enableTpaSystem;
        public final ForgeConfigSpec.BooleanValue autoAcceptSingleplayerTpa;
        public final ForgeConfigSpec.BooleanValue allowNonOwnerTpa;
        public final ForgeConfigSpec.IntValue tpaRequestTimeoutSeconds;
        public final ForgeConfigSpec.IntValue tpaCooldownSeconds;
        public final ForgeConfigSpec.IntValue autoRequestTpaDistance;
        public final ForgeConfigSpec.IntValue criticalDistanceBlocks;
        public final ForgeConfigSpec.BooleanValue enableDailyRoutine;
        public final ForgeConfigSpec.BooleanValue enableCombatAssistance;
        public final ForgeConfigSpec.BooleanValue enableAutoResourceGathering;
        public final ForgeConfigSpec.IntValue explorationRadiusBlocks;
        public final ForgeConfigSpec.BooleanValue enableMistakeLearning;
        public final ForgeConfigSpec.ConfigValue<String> defaultPersonality;
        public final ForgeConfigSpec.IntValue independenceLevel;
        public final ForgeConfigSpec.BooleanValue enablePersonalLife;
        public final ForgeConfigSpec.BooleanValue enableKingdomManagement;
        public final ForgeConfigSpec.BooleanValue enableDailyGoals;
        public final ForgeConfigSpec.BooleanValue autonomyPausedDefault;
        public final ForgeConfigSpec.BooleanValue enableAnimalAndPetCare;
        public final ForgeConfigSpec.BooleanValue enableAutoBaseDefense;
        public final ForgeConfigSpec.BooleanValue enableCreeperRepair;

        Common(ForgeConfigSpec.Builder builder) {
            builder.push("gemini");
            apiKeyEnvVar = builder
                .comment("Environment variable name holding the Gemini API key.")
                .define("apiKeyEnvVar", "GEMINI_API_KEY");
            liveModel = builder
                .comment("Gemini Live API model for real-time voice conversations.")
                .define("liveModel", "gemini-4-live");
            textVisionModel = builder
                .comment("Gemini model for async text chat, planning, reference images, and video frames.")
                .define("textVisionModel", "gemini-helium");
            voiceName = builder
                .comment("Prebuilt Gemini Live voice preset (e.g., Puck, Zephyr, Fenrir, Charon).")
                .define("voiceName", "Puck");
            defaultLanguage = builder
                .comment("Preferred language mode: roman_urdu (recommended for MC font), en, or ur.")
                .define("defaultLanguage", "roman_urdu");
            builder.pop();

            builder.push("behavior");
            autonomousDefault = builder
                .comment("Whether Zain begins in autonomous decision mode when first summoned.")
                .define("autonomousDefault", true);
            followDistanceBlocks = builder
                .comment("Preferred follow distance from the player in blocks.")
                .defineInRange("followDistanceBlocks", 3, 2, 12);
            scanRadiusBlocks = builder
                .comment("Maximum radius for mining/farming/exploration scans (lower helps low-end PCs).")
                .defineInRange("scanRadiusBlocks", 14, 6, 32);
            maxBlocksPerBuildTick = builder
                .comment("Maximum build steps executed per build cycle to avoid lag spikes.")
                .defineInRange("maxBlocksPerBuildTick", 2, 1, 4);
            largeBuildPermissionThreshold = builder
                .comment("Structures with more blocks than this require explicit player approval.")
                .defineInRange("largeBuildPermissionThreshold", 12, 4, 200);
            aiScanCooldownTicks = builder
                .comment("Ticks between environment scans for low-end PC performance.")
                .defineInRange("aiScanCooldownTicks", 14, 6, 100);
            allowEmergencyRecallTeleport = builder
                .comment("Only allows teleporting if explicitly recalled from extreme distance (> emergencyRecallDistance).")
                .define("allowEmergencyRecallTeleport", true);
            emergencyRecallDistance = builder
                .comment("Minimum distance before an explicit /zain recall can warp Zain across unloaded chunks.")
                .defineInRange("emergencyRecallDistance", 192, 64, 1024);
            strictSurvivalBuilding = builder
                .comment("If true, Zain only places structure blocks that actually exist in his backpack (never conjures free blocks).")
                .define("strictSurvivalBuilding", true);
            autoJoinOnWorldLoad = builder
                .comment("If true, Zain automatically joins the world near the owner without needing any summon command or egg.")
                .define("autoJoinOnWorldLoad", true);
            autoRespawnOnDeath = builder
                .comment("If true, Zain automatically respawns after death following respawnDelaySeconds.")
                .define("autoRespawnOnDeath", true);
            respawnDelaySeconds = builder
                .comment("Recovery period in seconds before Zain respawns after dying.")
                .defineInRange("respawnDelaySeconds", 12, 3, 120);
            keepInventoryOnDeath = builder
                .comment("If false (survival-authentic), Zain drops his real items on death. If true, items are backed up without duplicating.")
                .define("keepInventoryOnDeath", false);
            builder.pop();

            builder.push("autonomy");
            brainDecisionIntervalTicks = builder
                .comment("Ticks between autonomous survival brain evaluations (60 = 3 seconds).")
                .defineInRange("brainDecisionIntervalTicks", 60, 20, 400);
            independentAwayFromOwner = builder
                .comment("If true, Zain continues managing survival goals even when the owner is far away.")
                .define("independentAwayFromOwner", true);
            autonomousShelterBuilding = builder
                .comment("If true, Zain may plan and gather materials for a small survival shelter when homeless near nightfall.")
                .define("autonomousShelterBuilding", true);
            autonomousBasePlacement = builder
                .comment("If true, Zain automatically places crafted crafting tables, furnaces, chests, and beds near home.")
                .define("autonomousBasePlacement", true);
            minFoodTarget = builder
                .comment("Minimum edible food items Zain proactively tries to keep in his backpack.")
                .defineInRange("minFoodTarget", 6, 2, 24);
            minWoodTarget = builder
                .comment("Minimum plank-equivalent wood value Zain tries to keep available (1 log = 4).")
                .defineInRange("minWoodTarget", 16, 4, 64);
            minCobbleTarget = builder
                .comment("Minimum cobblestone/stone blocks Zain tries to keep available.")
                .defineInRange("minCobbleTarget", 24, 8, 128);
            minTorchTarget = builder
                .comment("Minimum torches Zain tries to maintain.")
                .defineInRange("minTorchTarget", 8, 2, 32);
            minCoalTarget = builder
                .comment("Minimum coal/charcoal fuel items Zain tries to maintain.")
                .defineInRange("minCoalTarget", 8, 2, 32);
            minIronTarget = builder
                .comment("Minimum iron ingots Zain aims for during progression.")
                .defineInRange("minIronTarget", 8, 2, 32);
            lowToolDurabilityThreshold = builder
                .comment("Remaining durability threshold at which Zain pauses and crafts/fetches a replacement tool.")
                .defineInRange("lowToolDurabilityThreshold", 8, 2, 40);
            unproductiveCooldownMinutes = builder
                .comment("Minutes before Zain retries an area where a resource search found nothing.")
                .defineInRange("unproductiveCooldownMinutes", 10, 1, 60);
            askOwnerHelpCooldownSeconds = builder
                .comment("Minimum seconds between Zain asking the owner for help when stuck on an independent goal.")
                .defineInRange("askOwnerHelpCooldownSeconds", 180, 30, 900);
            requireCraftingTableFor3x3 = builder
                .comment("If true, Zain walks to (or places from real planks/inventory) a Crafting Table for 3x3 survival recipes.")
                .define("requireCraftingTableFor3x3", true);
            keepZainChunkLoaded = builder
                .comment("If true, keeps Zain's current chunk loaded via Forge chunk tickets when far from the owner (OFF by default for low-end PCs).")
                .define("keepZainChunkLoaded", false);
            autonomousSmallBridges = builder
                .comment("If true, Zain may place real backpack blocks for small survival bridges across gaps/rivers without asking each time.")
                .define("autonomousSmallBridges", true);
            maxAutonomousBridgeLength = builder
                .comment("Maximum gap span (in blocks) for autonomous small survival bridges; larger bridges ask permission.")
                .defineInRange("maxAutonomousBridgeLength", 6, 2, 16);
            requirePermissionForBosses = builder
                .comment("If true, Zain always asks owner permission before starting major boss fights (Ender Dragon, Wither).")
                .define("requirePermissionForBosses", true);
            deathRecoveryReminder = builder
                .comment("If true, records exact death coordinates and reminds you on respawn if items dropped.")
                .define("deathRecoveryReminder", true);
            enableDay1000Report = builder
                .comment("If true, automatically sends a survival summary report once the world reaches Day 1000.")
                .define("enableDay1000Report", true);
            proactiveChatCooldownSeconds = builder
                .comment("Minimum seconds between Zain's natural proactive survival commentary messages.")
                .defineInRange("proactiveChatCooldownSeconds", 120, 30, 600);
            chatVerbosity = builder
                .comment("Chat verbosity mode: quiet (alerts only), balanced (default), expressive (extra commentary), or minimal (critical only).")
                .define("chatVerbosity", "balanced");
            progressionMode = builder
                .comment("Nether/enchanting/boss autonomy: ask (prepare & ask first), auto (full autonomy), command (wait for player), or overworld (stay in Overworld).")
                .define("progressionMode", "ask");
            gearShareMode = builder
                .comment("Tool/armor priority: upgrade_and_share (self + chest spares + player surplus gear), ask_rare (ask before diamond/netherite), spare_player (match player gear too), or player_first (save rare ores for player).")
                .define("gearShareMode", "upgrade_and_share");
            builder.pop();

            builder.push("storage_targets");
            baseWoodTarget = builder
                .comment("Total combined base stock target (all known chests + backpack) for wood logs.")
                .defineInRange("baseWoodTarget", 128, 16, 1024);
            baseIronTarget = builder
                .comment("Total combined base stock target (all known chests + backpack) for iron ingots.")
                .defineInRange("baseIronTarget", 64, 8, 512);
            baseDiamondTarget = builder
                .comment("Total combined base stock target (all known chests + backpack) for diamonds.")
                .defineInRange("baseDiamondTarget", 16, 2, 256);
            baseFoodTarget = builder
                .comment("Total combined base stock target (all known chests + backpack) for edible food.")
                .defineInRange("baseFoodTarget", 64, 8, 512);
            baseCobbleTarget = builder
                .comment("Total combined base stock target (all known chests + backpack) for cobblestone/stone.")
                .defineInRange("baseCobbleTarget", 128, 16, 2048);
            baseCoalTarget = builder
                .comment("Total combined base stock target (all known chests + backpack) for coal/charcoal.")
                .defineInRange("baseCoalTarget", 32, 4, 512);
            baseRedstoneTarget = builder
                .comment("Total combined base stock target (all known chests + backpack) for redstone dust.")
                .defineInRange("baseRedstoneTarget", 16, 4, 512);
            baseLapisTarget = builder
                .comment("Total combined base stock target (all known chests + backpack) for lapis lazuli.")
                .defineInRange("baseLapisTarget", 16, 4, 512);
            storageAuditCooldownSeconds = builder
                .comment("Minimum seconds between automatic full base chest audits when storage is unchanged.")
                .defineInRange("storageAuditCooldownSeconds", 30, 5, 300);
            builder.pop();

            builder.push("builder_safety");
            maxTerrainModifyBlocks = builder
                .comment("Maximum terrain prep/foundation support blocks added per build plan.")
                .defineInRange("maxTerrainModifyBlocks", 180, 16, 600);
            maxBuildFootprintSize = builder
                .comment("Maximum horizontal footprint side length allowed for terrain analysis/terraforming.")
                .defineInRange("maxBuildFootprintSize", 18, 6, 32);
            maxAreaSideLength = builder
                .comment("Maximum single-axis length (X, Y, or Z) allowed for Builder Wand area selections.")
                .defineInRange("maxAreaSideLength", 32, 4, 128);
            maxAreaVolume = builder
                .comment("Maximum total volume (blocks) allowed for Builder Wand area tasks.")
                .defineInRange("maxAreaVolume", 4096, 64, 32768);
            maxAreaOpsPerTick = builder
                .comment("Maximum physical block operations Zain executes per cycle during Builder Wand tasks.")
                .defineInRange("maxAreaOpsPerTick", 2, 1, 8);
            areaConfirmThreshold = builder
                .comment("Minimum affected blocks before a non-destructive area task asks for confirmation.")
                .defineInRange("areaConfirmThreshold", 12, 1, 500);
            builder.pop();

            builder.push("combat_intelligence");
            pvpDecisionIntervalTicks = builder
                .comment("Ticks between higher-level opponent pattern adaptation updates (1 = every tick, 2-4 saves CPU).")
                .defineInRange("pvpDecisionIntervalTicks", 2, 1, 10);
            enableAdvancedPvpMechanics = builder
                .comment("Enable authentic W-tap, S-tap, sprint resets, counter-strafing, crit-jump timing, and projectile dodging.")
                .define("enableAdvancedPvpMechanics", true);
            enableFallClutching = builder
                .comment("Enable legitimate water-bucket and block clutching from Zain's backpack during dangerous falls.")
                .define("enableFallClutching", true);
            enableOpponentAdaptation = builder
                .comment("Adapt combat tactics based on observed visible opponent styles and persistent CombatExperienceMemory.")
                .define("enableOpponentAdaptation", true);
            preserveLowDurabilityGear = builder
                .comment("Avoid using tools/weapons with <= 3 durability left during combat so precious gear isn't broken.")
                .define("preserveLowDurabilityGear", true);
            builder.pop();

            builder.push("fall_recovery");
            enableSmartFallRecovery = builder
                .comment("Enable automatic stuck/pit detection, smart pillar climbing, staircase building, and task resumption.")
                .define("enableSmartFallRecovery", true);
            stuckDetectionTicks = builder
                .comment("Ticks stuck at the same spot or repeatedly bumping walls before triggering vertical escape planning.")
                .defineInRange("stuckDetectionTicks", 40, 20, 200);
            escapeScanRadius = builder
                .comment("Horizontal radius scanned when searching for a natural staircase, ladder, or escape exit.")
                .defineInRange("escapeScanRadius", 8, 4, 16);
            maxEscapeHeight = builder
                .comment("Maximum vertical height (blocks) Zain will pillar/staircase in one escape attempt.")
                .defineInRange("maxEscapeHeight", 24, 6, 64);
            allowEmergencyEscapeTeleport = builder
                .comment("Last-resort emergency teleport if EVERY legitimate escape route fails. FALSE by default.")
                .define("allowEmergencyEscapeTeleport", false);
            builder.pop();

            builder.push("player_identity");
            tabDisplayName = builder
                .comment("Username displayed for Zain in the Minecraft TAB player list (1-16 chars).")
                .define("tabDisplayName", "Zain");
            enableTabListEntry = builder
                .comment("Show a synchronized companion entry for Zain in the Minecraft TAB player list (uses a safe ClientboundPlayerInfoUpdatePacket entry, not a fake ServerPlayer connection).")
                .define("enableTabListEntry", true);
            showHealthInTab = builder
                .comment("Show Zain's live HP beside his name in the TAB player list (e.g., Zain [30HP]).")
                .define("showHealthInTab", true);
            builder.pop();

            builder.push("tpa");
            enableTpaSystem = builder
                .comment("Enable the two-way safe TPA teleport request system between players and Zain.")
                .define("enableTpaSystem", true);
            autoAcceptSingleplayerTpa = builder
                .comment("In single-player only, automatically accept trusted TPA requests between you and Zain when enabled.")
                .define("autoAcceptSingleplayerTpa", false);
            allowNonOwnerTpa = builder
                .comment("In multiplayer, allow non-owner players to send TPA requests to Zain (false = owner/op only).")
                .define("allowNonOwnerTpa", false);
            tpaRequestTimeoutSeconds = builder
                .comment("Seconds before an unanswered TPA request expires automatically.")
                .defineInRange("tpaRequestTimeoutSeconds", 60, 15, 300);
            tpaCooldownSeconds = builder
                .comment("Minimum seconds between repeated TPA requests in the same direction (prevents spam).")
                .defineInRange("tpaCooldownSeconds", 30, 5, 300);
            autoRequestTpaDistance = builder
                .comment("Distance (blocks) at which Zain may ask permission to TPA when normal pathing/escape fails.")
                .defineInRange("autoRequestTpaDistance", 64, 24, 256);
            criticalDistanceBlocks = builder
                .comment("Critical separation distance (blocks) triggering faster follow/escape and TPA prompt eligibility.")
                .defineInRange("criticalDistanceBlocks", 96, 48, 512);
            builder.pop();

            builder.push("companion_intelligence");
            enableDailyRoutine = builder
                .comment("Enable flexible Morning/Day/Evening/Night daily survival routine, bed sleeping, and campfire rest.")
                .define("enableDailyRoutine", true);
            enableCombatAssistance = builder
                .comment("Allow Zain to pause chores and rush to assist the owner during combat danger.")
                .define("enableCombatAssistance", true);
            enableAutoResourceGathering = builder
                .comment("Allow Zain to autonomously gather missing wood, stone, coal, iron, and diamonds.")
                .define("enableAutoResourceGathering", true);
            explorationRadiusBlocks = builder
                .comment("Target step radius (blocks) used when scouting unvisited terrain.")
                .defineInRange("explorationRadiusBlocks", 22, 8, 48);
            enableMistakeLearning = builder
                .comment("Record bounded structured lessons when tasks, navigation, or fights fail so future decisions adapt.")
                .define("enableMistakeLearning", true);
            builder.pop();

            builder.push("brain_v2");
            defaultPersonality = builder
                .comment("Default Brain 2.0 personality profile: balanced, adventurous, builder, warrior, or explorer.")
                .define("defaultPersonality", "balanced");
            independenceLevel = builder
                .comment("Autonomous initiative level from 0 (passive companion) to 100 (highly independent player).")
                .defineInRange("independenceLevel", 70, 0, 100);
            enablePersonalLife = builder
                .comment("Allow Zain to maintain and gradually improve his personal living area when resources allow.")
                .define("enablePersonalLife", true);
            enableKingdomManagement = builder
                .comment("Allow Zain to monitor base supplies, kingdom tasks, farms, and perimeter defenses.")
                .define("enableKingdomManagement", true);
            enableDailyGoals = builder
                .comment("Allow Zain to generate non-repetitive short- and long-term self-planning objectives.")
                .define("enableDailyGoals", true);
            autonomyPausedDefault = builder
                .comment("If true, pauses all autonomous Brain 2.0 activities until resumed by the owner.")
                .define("autonomyPausedDefault", false);
            builder.pop();

            builder.push("farm_and_defense");
            enableAnimalAndPetCare = builder
                .comment("Automatically breed nearby cows/sheep/chickens/pigs, shear sheep, milk cows, and heal owner pets using real backpack items.")
                .define("enableAnimalAndPetCare", true);
            enableAutoBaseDefense = builder
                .comment("Automatically close open wooden base doors at night or during raids, and steer away from swelling creepers.")
                .define("enableAutoBaseDefense", true);
            enableCreeperRepair = builder
                .comment("Snapshot blocks destroyed by nearby creeper blasts and have Zain physically repair them using real backpack blocks.")
                .define("enableCreeperRepair", true);
            builder.pop();
        }
    }

    public static final class Client {
        public final ForgeConfigSpec.BooleanValue autoConnectVoiceOnOpen;
        public final ForgeConfigSpec.BooleanValue showHudStatusChip;
        public final ForgeConfigSpec.BooleanValue showZainLocatorBar;
        public final ForgeConfigSpec.BooleanValue showWorkstationTimers;
        public final ForgeConfigSpec.DoubleValue outputVolume;
        public final ForgeConfigSpec.IntValue voiceInputThresholdRms;
        public final ForgeConfigSpec.ConfigValue<String> selectedMicDevice;
        public final ForgeConfigSpec.BooleanValue pushToTalkMode;
        public final ForgeConfigSpec.BooleanValue showMoodParticles;

        Client(ForgeConfigSpec.Builder builder) {
            builder.push("voice");
            autoConnectVoiceOnOpen = builder
                .comment("Automatically connect to Gemini Live when pressing the Mic toggle.")
                .define("autoConnectVoiceOnOpen", true);
            outputVolume = builder
                .comment("Playback volume for Zain's voice (0.0 to 1.0).")
                .defineInRange("outputVolume", 0.9, 0.0, 1.0);
            voiceInputThresholdRms = builder
                .comment("Minimum microphone RMS threshold before transmitting voice frames.")
                .defineInRange("voiceInputThresholdRms", 180, 20, 2000);
            selectedMicDevice = builder
                .comment("Saved microphone input device name (\"System Default\" or exact Java mixer name).")
                .define("selectedMicDevice", "System Default");
            pushToTalkMode = builder
                .comment("If true, hold V to talk instead of open-mic toggle (prevents speaker echo).")
                .define("pushToTalkMode", false);
            builder.pop();

            builder.push("hud");
            showHudStatusChip = builder
                .comment("Show compact corner indicator when microphone is live or permission is pending.")
                .define("showHudStatusChip", true);
            showZainLocatorBar = builder
                .comment("Show Minecraft Locator Bar-style directional dot for Zain (and death waypoint) on the XP bar.")
                .define("showZainLocatorBar", true);
            showWorkstationTimers = builder
                .comment("Show compact HUD countdown chip for active furnaces and crafting tables while Zain works away.")
                .define("showWorkstationTimers", true);
            showMoodParticles = builder
                .comment("Show subtle mood-based particles around Zain (sparkles, notes, sweat drops, etc.).")
                .define("showMoodParticles", true);
            builder.pop();
        }
    }
}
