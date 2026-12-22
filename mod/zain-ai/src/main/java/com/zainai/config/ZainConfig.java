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
                .defineInRange("maxBlocksPerBuildTick", 1, 1, 4);
            largeBuildPermissionThreshold = builder
                .comment("Structures with more blocks than this require explicit player approval.")
                .defineInRange("largeBuildPermissionThreshold", 12, 4, 200);
            aiScanCooldownTicks = builder
                .comment("Ticks between environment scans for low-end PC performance.")
                .defineInRange("aiScanCooldownTicks", 25, 10, 100);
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
                .comment("Ticks between autonomous survival brain evaluations (100 = 5 seconds).")
                .defineInRange("brainDecisionIntervalTicks", 100, 40, 400);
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
            builder.pop();
        }
    }

    public static final class Client {
        public final ForgeConfigSpec.BooleanValue autoConnectVoiceOnOpen;
        public final ForgeConfigSpec.BooleanValue showHudStatusChip;
        public final ForgeConfigSpec.BooleanValue showZainLocatorBar;
        public final ForgeConfigSpec.DoubleValue outputVolume;
        public final ForgeConfigSpec.IntValue voiceInputThresholdRms;
        public final ForgeConfigSpec.ConfigValue<String> selectedMicDevice;
        public final ForgeConfigSpec.BooleanValue pushToTalkMode;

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
            builder.pop();
        }
    }
}
