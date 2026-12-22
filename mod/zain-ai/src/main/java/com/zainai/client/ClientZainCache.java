package com.zainai.client;

import com.google.gson.JsonObject;
import com.zainai.ai.AudioCaptureService;
import com.zainai.ai.GeminiApiKeyProvider;
import com.zainai.ai.GeminiConnectionStatus;
import com.zainai.ai.GeminiLiveClient;
import com.zainai.ai.GeminiTextVisionClient;
import com.zainai.building.BuildPlan;
import com.zainai.building.VideoFrameExtractor;
import com.zainai.data.MemoryEntry;
import com.zainai.data.SkillSet;
import com.zainai.data.ZainPersonality;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import com.zainai.network.C2SZainChatPacket;
import com.zainai.network.C2SZainCommandPacket;
import com.zainai.network.C2SZainSettingsPacket;
import com.zainai.network.C2SZainSpeakingPacket;
import com.zainai.network.C2SZainSubmitPlanPacket;
import com.zainai.network.ModNetwork;
import com.zainai.network.S2CZainSyncPacket;
import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Client-side state cache, Gemini Live voice manager, and async reference image/video-frame analyzer.
 */
public final class ClientZainCache {
    public record ChatLine(String speaker, String text) {}

    public static ZainState state = ZainState.FOLLOW;
    public static ZainMood mood = ZainMood.CHEERFUL;
    public static boolean autonomous = true;
    public static String currentTask = "Ready for adventure";
    public static float health = 30.0f;
    public static float maxHealth = 30.0f;
    public static int foodLevel = 20;
    public static int friendship = 80;
    public static SkillSet skills = new SkillSet();
    public static List<MemoryEntry> recentMemories = new CopyOnWriteArrayList<>();
    public static List<String> personalGoals = new CopyOnWriteArrayList<>();
    public static List<String> landmarks = new CopyOnWriteArrayList<>();
    public static String inventorySummary = "empty";
    public static BuildPlan activeBuildPlan = null;
    public static String languagePreference = "roman_urdu";
    public static boolean hasZainLocation = false;
    public static double zainX = 0.0;
    public static double zainY = 0.0;
    public static double zainZ = 0.0;
    public static String zainDimension = "minecraft:overworld";
    public static int zainEntityId = -1;
    public static boolean hasOwnerDeathPos = false;
    public static int ownerDeathX = 0;
    public static int ownerDeathY = 0;
    public static int ownerDeathZ = 0;
    public static String ownerDeathDimension = "minecraft:overworld";
    public static String playstylePreset = "balanced";

    public static final List<ChatLine> chatLog = new CopyOnWriteArrayList<>();
    public static final List<Path> selectedMediaFiles = new CopyOnWriteArrayList<>();
    public static String analyzeStatus = "";
    public static String lastVoiceError = "";

    private static final GeminiLiveClient LIVE_CLIENT = new GeminiLiveClient();
    private static final GeminiTextVisionClient VISION_CLIENT = new GeminiTextVisionClient();
    private static long lastContextPushMs = 0L;
    private static GeminiConnectionStatus lastNotifiedStatus = GeminiConnectionStatus.DISCONNECTED;

    static {
        LIVE_CLIENT.setListeners(
            (speaker, text) -> Minecraft.getInstance().execute(() -> appendStreamingTranscript(speaker, text)),
            (toolName, args) -> Minecraft.getInstance().execute(() -> dispatchLiveToolCall(toolName, args)),
            status -> Minecraft.getInstance().execute(() -> notifyVoiceStatusChange(status))
        );
        LIVE_CLIENT.setDiagnosticListener(msg -> Minecraft.getInstance().execute(() -> {
            lastVoiceError = msg;
            showLocalChat("§e[Zain Voice] §f" + msg);
        }));
        LIVE_CLIENT.setOnSpeakingChanged(speaking -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && mc.getConnection() != null) {
                mc.execute(() -> ModNetwork.CHANNEL.sendToServer(new C2SZainSpeakingPacket(speaking)));
            }
        });
    }

    private static void notifyVoiceStatusChange(GeminiConnectionStatus status) {
        if (status == lastNotifiedStatus) return;
        lastNotifiedStatus = status;
        switch (status) {
            case LIVE_VOICE_ACTIVE -> {
                lastVoiceError = "";
                showLocalChat("§a[Zain Voice] §fLive voice connected! "
                    + (isPushToTalkMode() ? "Hold V to speak." : "Speak normally (press V to mute)."));
            }
            case TEXT_READY -> showLocalChat("§e[Zain Voice] §fConnected in text-only mode (mic unavailable — chat still works!).");
            case NO_API_KEY -> showLocalChat("§c[Zain Voice] §fNo API key saved! Press Z -> Key tab to enter your Gemini key.");
            case ERROR -> showLocalChat("§c[Zain Voice] §fVoice connection failed. " + (lastVoiceError.isEmpty() ? "Check key/internet." : lastVoiceError));
            default -> {}
        }
    }

    private static void showLocalChat(String formattedLine) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(net.minecraft.network.chat.Component.literal(formattedLine), false);
        }
    }

    private ClientZainCache() {}

    public static GeminiLiveClient getLiveClient() { return LIVE_CLIENT; }

    public static GeminiConnectionStatus getConnectionStatus() {
        GeminiConnectionStatus live = LIVE_CLIENT.getStatus();
        if (live == GeminiConnectionStatus.LIVE_VOICE_ACTIVE
            || live == GeminiConnectionStatus.CONNECTING
            || live == GeminiConnectionStatus.ERROR) {
            return live;
        }
        return GeminiApiKeyProvider.hasKey()
            ? GeminiConnectionStatus.TEXT_READY
            : GeminiConnectionStatus.NO_API_KEY;
    }

    public static void applySync(S2CZainSyncPacket pkt) {
        state = pkt.state;
        mood = pkt.mood;
        autonomous = pkt.autonomous;
        currentTask = pkt.currentTask;
        health = pkt.health;
        maxHealth = pkt.maxHealth;
        foodLevel = pkt.foodLevel;
        friendship = pkt.friendship;
        skills = pkt.skills;
        recentMemories = new CopyOnWriteArrayList<>(pkt.recentMemories == null ? List.of() : pkt.recentMemories);
        inventorySummary = pkt.inventorySummary;
        activeBuildPlan = pkt.activeBuildPlan;
        personalGoals = new CopyOnWriteArrayList<>(pkt.personalGoals == null ? List.of() : pkt.personalGoals);
        landmarks = new CopyOnWriteArrayList<>(pkt.landmarks == null ? List.of() : pkt.landmarks);
        if (pkt.languagePreference != null && !pkt.languagePreference.isBlank()) {
            languagePreference = pkt.languagePreference;
        }
        hasZainLocation = pkt.hasZainLocation;
        zainX = pkt.zainX;
        zainY = pkt.zainY;
        zainZ = pkt.zainZ;
        zainDimension = pkt.zainDimension == null ? "minecraft:overworld" : pkt.zainDimension;
        zainEntityId = pkt.zainEntityId;
        hasOwnerDeathPos = pkt.hasOwnerDeathPos;
        ownerDeathX = pkt.ownerDeathX;
        ownerDeathY = pkt.ownerDeathY;
        ownerDeathZ = pkt.ownerDeathZ;
        ownerDeathDimension = pkt.ownerDeathDimension == null ? "minecraft:overworld" : pkt.ownerDeathDimension;
        playstylePreset = pkt.playstylePreset == null ? "balanced" : pkt.playstylePreset;
        maybePushLiveContextUpdate();
    }

    private static void maybePushLiveContextUpdate() {
        if (LIVE_CLIENT.getStatus() != GeminiConnectionStatus.LIVE_VOICE_ACTIVE) return;
        long now = System.currentTimeMillis();
        if (now - lastContextPushMs < 15000L) return;
        lastContextPushMs = now;
        LIVE_CLIENT.sendContextUpdate(
            "mode=" + state.getLabel()
                + ", mood=" + mood.name()
                + ", task=" + currentTask
                + ", hp=" + Math.round(health) + "/" + Math.round(maxHealth)
                + ", food=" + foodLevel
                + ", friendship=" + friendship
                + ", lang=" + languagePreference
                + ", bag=" + inventorySummary
        );
    }

    public static void cycleLanguagePreference() {
        String next = switch (languagePreference) {
            case "roman_urdu" -> "en";
            case "en" -> "ur";
            default -> "roman_urdu";
        };
        languagePreference = next;
        ModNetwork.CHANNEL.sendToServer(new C2SZainSettingsPacket(next));
    }

    public static String getLanguageLabel() {
        return switch (languagePreference) {
            case "en" -> "English";
            case "ur" -> "Urdu (Script)";
            default -> "Roman Urdu";
        };
    }

    public static void cycleMicDevice() {
        List<String> devices = AudioCaptureService.listInputDevices();
        if (devices.isEmpty()) return;
        String current = LIVE_CLIENT.getCapture().getSelectedMixerName();
        int idx = devices.indexOf(current);
        String next = devices.get((idx + 1) % devices.size());
        LIVE_CLIENT.getCapture().setSelectedMixerName(next);
    }

    public static String getSelectedMicLabel() {
        String name = LIVE_CLIENT.getCapture().getSelectedMixerName();
        return name.length() > 18 ? name.substring(0, 15) + "..." : name;
    }

    public static int getVolumePercent() {
        return (int) Math.round(LIVE_CLIENT.getPlayback().getLiveVolume() * 100.0);
    }

    public static void adjustVolume(int deltaPercent) {
        double next = (getVolumePercent() + deltaPercent) / 100.0;
        LIVE_CLIENT.getPlayback().setLiveVolume(next);
    }

    public static void cycleVoicePreset() {
        String[] presets = GeminiLiveClient.VOICE_PRESETS;
        String current = GeminiLiveClient.getVoicePreset();
        int idx = 0;
        for (int i = 0; i < presets.length; i++) {
            if (presets[i].equalsIgnoreCase(current)) {
                idx = i;
                break;
            }
        }
        GeminiLiveClient.setVoicePreset(presets[(idx + 1) % presets.length]);
        // Reconnect immediately if a live session is active so the new voice takes effect right away
        if (LIVE_CLIENT.isSessionActive()) {
            connectVoiceSession();
        }
    }

    public static String getVoicePresetLabel() {
        return GeminiLiveClient.getVoicePreset();
    }

    public static boolean isPushToTalkMode() {
        return LIVE_CLIENT.getCapture().isPushToTalkMode();
    }

    public static void togglePushToTalkMode() {
        LIVE_CLIENT.getCapture().setPushToTalkMode(!isPushToTalkMode());
    }

    public static void setPushToTalkHeld(boolean held) {
        LIVE_CLIENT.getCapture().setPushToTalkHeld(held);
    }

    /** Estimates missing materials from Zain's synced inventory summary BEFORE approving a plan. */
    public static String getPreApprovalShortageSummary(BuildPlan plan) {
        if (plan == null) return "";
        java.util.Map<String, Integer> bag = new java.util.HashMap<>();
        if (inventorySummary != null && !inventorySummary.isBlank() && !"empty".equals(inventorySummary)) {
            for (String token : inventorySummary.split(",")) {
                String clean = token.trim();
                int xIdx = clean.indexOf("x ");
                if (xIdx > 0) {
                    try {
                        int count = Integer.parseInt(clean.substring(0, xIdx).trim());
                        String id = clean.substring(xIdx + 2).trim().toLowerCase();
                        bag.put(id, count);
                    } catch (NumberFormatException ignored) {}
                }
            }
        }
        StringBuilder shortage = new StringBuilder();
        int shown = 0;
        for (java.util.Map.Entry<String, Integer> e : plan.getMaterialCounts().entrySet()) {
            String key = e.getKey().replace("minecraft:", "").toLowerCase();
            int have = bag.getOrDefault(key, 0);
            if (have < e.getValue()) {
                if (shown >= 3) {
                    shortage.append("...");
                    break;
                }
                if (!shortage.isEmpty()) shortage.append(", ");
                shortage.append(e.getValue() - have).append("x ").append(key);
                shown++;
            }
        }
        return shortage.toString();
    }

    public static void appendChat(String speaker, String text) {
        if (text == null || text.isBlank()) return;
        chatLog.add(new ChatLine(speaker, text.trim()));
        while (chatLog.size() > 60) {
            chatLog.remove(0);
        }
    }

    /** Merges consecutive live voice transcript chunks from the same speaker into clean sentences. */
    public static void appendStreamingTranscript(String speaker, String chunk) {
        if (chunk == null || chunk.isBlank()) return;
        String piece = chunk.trim();
        if (!chatLog.isEmpty()) {
            int lastIdx = chatLog.size() - 1;
            ChatLine last = chatLog.get(lastIdx);
            boolean sameSpeaker = last.speaker().equals(speaker);
            boolean stillShort = last.text().length() < 180;
            boolean prevFinished = last.text().endsWith(".") || last.text().endsWith("!") || last.text().endsWith("?");
            if (sameSpeaker && stillShort && !prevFinished) {
                String sep = (last.text().endsWith(" ") || piece.startsWith(",") || piece.startsWith(".")
                    || piece.startsWith("!") || piece.startsWith("?")) ? "" : " ";
                chatLog.set(lastIdx, new ChatLine(speaker, last.text() + sep + piece));
                return;
            }
        }
        appendChat(speaker, piece);
    }

    public static void connectVoiceSession() {
        Minecraft mc = Minecraft.getInstance();
        String playerName = mc.player != null ? mc.player.getGameProfile().getName() : "Player";
        String lifeContext = buildClientLifeContext(mc);
        String sysPrompt = ZainPersonality.buildSystemInstruction(
            playerName,
            languagePreference,
            mood,
            friendship,
            state.getLabel(),
            currentTask,
            health,
            maxHealth,
            foodLevel,
            skills,
            recentMemories,
            inventorySummary,
            activeBuildPlan != null ? activeBuildPlan.toSummaryLine() : "",
            "",
            lifeContext
        );
        new Thread(() -> LIVE_CLIENT.connect(sysPrompt), "ZainAI-LiveConnect").start();
    }

    private static String buildClientLifeContext(Minecraft mc) {
        if (mc == null || mc.level == null || mc.player == null) return "living day-to-day";
        long day = Math.max(1L, (mc.level.getDayTime() / 24000L) + 1L);
        long t = mc.level.getDayTime() % 24000L;
        String phase = t < 6000L ? "Morning" : t < 11000L ? "Afternoon" : t < 13000L ? "Evening" : "Night";
        String weather = mc.level.isThundering() ? "thunderstorm" : mc.level.isRaining() ? "rain" : "clear";
        String dim = mc.level.dimension().location().getPath();
        String biome = "wilderness";
        try {
            biome = mc.level.getBiome(mc.player.blockPosition())
                .unwrapKey()
                .map(k -> k.location().getPath().replace('_', ' '))
                .orElse("wilderness");
        } catch (Throwable ignored) {}
        StringBuilder sb = new StringBuilder();
        sb.append("World: Day ").append(day)
            .append(", ").append(phase)
            .append(", Weather: ").append(weather)
            .append(", Biome: ").append(biome)
            .append(" (").append(dim).append(")");
        if (!personalGoals.isEmpty()) {
            sb.append(" | Personal goals: ").append(String.join("; ", personalGoals));
        }
        if (!landmarks.isEmpty()) {
            sb.append(" | Landmarks: ").append(String.join(", ", landmarks));
        }
        return sb.toString();
    }

    public static void toggleMuteOrStartVoice() {
        if (!LIVE_CLIENT.getCapture().isRunning()) {
            if (!LIVE_CLIENT.isSessionActive()) {
                connectVoiceSession();
            }
        } else {
            LIVE_CLIENT.getCapture().setMuted(!LIVE_CLIENT.getCapture().isMuted());
        }
    }

    public static void disconnectVoice() {
        LIVE_CLIENT.disconnect();
    }

    public static void sendPlayerChat(String message) {
        if (message == null || message.isBlank()) return;
        appendChat("You", message);
        boolean sentLive = LIVE_CLIENT.getStatus() == GeminiConnectionStatus.LIVE_VOICE_ACTIVE
            && LIVE_CLIENT.sendTextMessage(message);
        if (!sentLive) {
            ModNetwork.CHANNEL.sendToServer(new C2SZainChatPacket(message));
        }
    }

    public static void analyzeSelectedMediaAsync(String userPrompt) {
        if (selectedMediaFiles.isEmpty()) {
            analyzeStatus = "Select a reference image or video frames first.";
            return;
        }
        if (!GeminiApiKeyProvider.hasKey()) {
            analyzeStatus = "No API key — using local cottage template instead.";
            ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.REQUEST_BUILD, userPrompt));
            return;
        }

        analyzeStatus = "Analyzing " + selectedMediaFiles.size() + " frame(s) with Gemini...";
        List<Path> snapshot = new ArrayList<>(selectedMediaFiles);
        new Thread(() -> {
            try {
                List<GeminiTextVisionClient.MediaFrame> frames = new ArrayList<>();
                for (Path p : snapshot) {
                    if (!Files.isRegularFile(p)) continue;
                    if (VideoFrameExtractor.isVideoFile(p)) {
                        String fileName = p.getFileName().toString();
                        Minecraft.getInstance().execute(() ->
                            analyzeStatus = "Extracting frames from " + fileName + "...");
                        VideoFrameExtractor.ExtractionResult ex = VideoFrameExtractor.extractKeyFrames(p, 6);
                        try {
                            if (!ex.ok()) {
                                String errMsg = ex.message();
                                Minecraft.getInstance().execute(() -> analyzeStatus = errMsg);
                                continue;
                            }
                            for (Path fp : ex.frames()) {
                                byte[] fBytes = Files.readAllBytes(fp);
                                if (fBytes.length <= 4_000_000) {
                                    frames.add(new GeminiTextVisionClient.MediaFrame("image/jpeg", Base64.getEncoder().encodeToString(fBytes)));
                                }
                            }
                        } finally {
                            ex.cleanup();
                        }
                        continue;
                    }
                    byte[] bytes = Files.readAllBytes(p);
                    if (bytes.length > 4_000_000) continue; // Keep lightweight for low-end PCs
                    String lower = p.getFileName().toString().toLowerCase();
                    String mime = lower.endsWith(".png") ? "image/png"
                        : lower.endsWith(".webp") ? "image/webp" : "image/jpeg";
                    frames.add(new GeminiTextVisionClient.MediaFrame(mime, Base64.getEncoder().encodeToString(bytes)));
                }
                if (frames.isEmpty()) {
                    Minecraft.getInstance().execute(() -> {
                        if (analyzeStatus.isBlank() || analyzeStatus.startsWith("Analyzing")) {
                            analyzeStatus = "No readable PNG/JPG or video frames found.";
                        }
                    });
                    return;
                }
                VISION_CLIENT.analyzeBuildMediaAsync(userPrompt, frames).thenAccept(reply ->
                    Minecraft.getInstance().execute(() -> {
                        if (reply.ok() && !reply.text().isBlank()) {
                            analyzeStatus = "Plan ready! Preview shown in-world.";
                            ModNetwork.CHANNEL.sendToServer(new C2SZainSubmitPlanPacket(reply.text()));
                        } else {
                            analyzeStatus = "Analysis failed: " + reply.error();
                        }
                    })
                );
            } catch (Exception e) {
                String msg = "Error reading file: " + e.getMessage();
                Minecraft.getInstance().execute(() -> analyzeStatus = msg);
            }
        }, "ZainAI-MediaAnalyze").start();
    }

    private static void dispatchLiveToolCall(String name, JsonObject args) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && !mc.isSameThread()) {
            mc.execute(() -> dispatchLiveToolCall(name, args));
            return;
        }
        switch (name) {
            case "set_mode" -> {
                String mode = args.has("mode") ? args.get("mode").getAsString().toUpperCase() : "FOLLOW";
                if ("BUILD".equals(mode)) {
                    ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(C2SZainCommandPacket.Action.REQUEST_BUILD, "cottage"));
                    return;
                }
                C2SZainCommandPacket.Action act = switch (mode) {
                    case "STAY" -> C2SZainCommandPacket.Action.STAY;
                    case "EXPLORE" -> C2SZainCommandPacket.Action.EXPLORE;
                    case "FARM" -> C2SZainCommandPacket.Action.FARM;
                    case "MINE" -> C2SZainCommandPacket.Action.MINE;
                    case "CRAFT" -> C2SZainCommandPacket.Action.CRAFT;
                    case "RETURN_TO_PLAYER", "RETURN" -> C2SZainCommandPacket.Action.RETURN;
                    default -> C2SZainCommandPacket.Action.FOLLOW;
                };
                ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(act, ""));
            }
            case "mine_resource" -> ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.MINE,
                args.has("resource") ? args.get("resource").getAsString() : "ore"));
            case "collect_resource" -> {
                String res = args.has("resource") ? args.get("resource").getAsString() : "oak_log";
                int cnt = args.has("count") ? Math.max(1, Math.min(64, args.get("count").getAsInt())) : 10;
                ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                    C2SZainCommandPacket.Action.MINE, res + ":" + cnt));
            }
            case "give_item" -> {
                String item = args.has("item") ? args.get("item").getAsString() : "wood";
                int cnt = args.has("count") ? Math.max(1, Math.min(64, args.get("count").getAsInt())) : 4;
                ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                    C2SZainCommandPacket.Action.GIVE_ITEM, item + ":" + cnt));
            }
            case "craft_item" -> ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.CRAFT,
                args.has("item") ? args.get("item").getAsString() : "torch"));
            case "start_build" -> ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.REQUEST_BUILD,
                args.has("structure") ? args.get("structure").getAsString() : "cottage"));
            case "attack_mob" -> ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.ATTACK_MOB,
                args.has("mob_type") ? args.get("mob_type").getAsString() : "nearest"));
            case "protect_player" -> ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.PROTECT,
                args.has("active") ? args.get("active").getAsString() : "true"));
            case "open_inventory" -> ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.OPEN_BACKPACK, ""));
            case "fetch_from_chest" -> {
                String item = args.has("item") ? args.get("item").getAsString() : "wood";
                int cnt = args.has("count") ? Math.max(1, Math.min(64, args.get("count").getAsInt())) : 8;
                ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                    C2SZainCommandPacket.Action.FETCH_FROM_CHEST, item + ":" + cnt));
            }
            case "store_in_chest" -> ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.DEPOSIT_TO_CHEST, ""));
            case "equip_gear" -> ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.EQUIP_GEAR, ""));
            case "go_home" -> {
                String act = args.has("action") ? args.get("action").getAsString().toLowerCase() : "go";
                ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                    "set".equals(act) ? C2SZainCommandPacket.Action.SET_HOME : C2SZainCommandPacket.Action.GO_HOME, ""));
            }
            case "remember_fact" -> ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.REMEMBER_FACT,
                args.has("fact") ? args.get("fact").getAsString() : ""));
            case "set_mood" -> ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.SET_MOOD,
                args.has("mood") ? args.get("mood").getAsString() : "CHEERFUL"));
            case "play_emote" -> ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(
                C2SZainCommandPacket.Action.PLAY_EMOTE,
                args.has("emote") ? args.get("emote").getAsString() : "WAVE"));
            default -> {}
        }
    }

    public static List<ChatLine> getChatSnapshot() {
        return Collections.unmodifiableList(chatLog);
    }
}
