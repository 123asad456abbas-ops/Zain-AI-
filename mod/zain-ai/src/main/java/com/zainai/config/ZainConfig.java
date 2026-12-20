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
                .comment("If true, Zain only places structure blocks that actually exist in his backpack.")
                .define("strictSurvivalBuilding", false);
            builder.pop();
        }
    }

    public static final class Client {
        public final ForgeConfigSpec.BooleanValue autoConnectVoiceOnOpen;
        public final ForgeConfigSpec.BooleanValue showHudStatusChip;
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
            builder.pop();
        }
    }
}
