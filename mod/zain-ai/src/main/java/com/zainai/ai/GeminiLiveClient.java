package com.zainai.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zainai.ZainAiMod;
import com.zainai.config.ZainConfig;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

import java.net.URI;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Real-time WebSocket client for Google's Gemini Live API (gemini-4-live, v1beta BidiGenerateContent).
 * Streams 16kHz PCM mic input, plays 24kHz PCM voice replies, supports natural barge-in interruptions,
 * receives live input/output transcripts, and dispatches companion tool calls back to the game.
 */
public final class GeminiLiveClient {
    private static final String LIVE_WS_ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=";

    private static final int MAX_RECONNECT_ATTEMPTS = 5;

    private final AudioCaptureService capture = new AudioCaptureService();
    private final AudioPlaybackService playback = new AudioPlaybackService();
    private final AtomicReference<GeminiConnectionStatus> status =
        new AtomicReference<>(GeminiConnectionStatus.DISCONNECTED);

    private WebSocketClient socket;
    private volatile boolean setupSent = false;
    private volatile boolean setupComplete = false;
    private volatile boolean manualDisconnect = false;
    private volatile int reconnectAttempts = 0;
    private volatile String lastSystemInstruction = "";
    private BiConsumer<String, String> onTranscript; // (speaker, text)
    private BiConsumer<String, JsonObject> onToolCall; // (toolName, args)
    private Consumer<GeminiConnectionStatus> onStatusChange;

    public static final String[] VOICE_PRESETS = { "Puck", "Zephyr", "Fenrir", "Charon", "Kore" };

    public GeminiConnectionStatus getStatus() { return status.get(); }
    public AudioCaptureService getCapture() { return capture; }
    public AudioPlaybackService getPlayback() { return playback; }

    public static String getVoicePreset() {
        try {
            String v = ZainConfig.COMMON.voiceName.get();
            return (v == null || v.isBlank()) ? "Puck" : v;
        } catch (IllegalStateException ignored) {
            return "Puck";
        }
    }

    public static void setVoicePreset(String voice) {
        String safe = (voice == null || voice.isBlank()) ? "Puck" : voice;
        try {
            ZainConfig.COMMON.voiceName.set(safe);
            ZainConfig.COMMON.voiceName.save();
        } catch (IllegalStateException ignored) {}
    }

    public void setListeners(
        BiConsumer<String, String> onTranscript,
        BiConsumer<String, JsonObject> onToolCall,
        Consumer<GeminiConnectionStatus> onStatusChange
    ) {
        this.onTranscript = onTranscript;
        this.onToolCall = onToolCall;
        this.onStatusChange = onStatusChange;
    }

    public void setOnSpeakingChanged(Consumer<Boolean> listener) {
        playback.setOnSpeakingChanged(listener);
    }

    public boolean isSessionActive() {
        GeminiConnectionStatus s = status.get();
        return s == GeminiConnectionStatus.LIVE_VOICE_ACTIVE || s == GeminiConnectionStatus.CONNECTING;
    }

    public boolean connect(String systemInstruction) {
        this.lastSystemInstruction = systemInstruction == null ? "" : systemInstruction;
        this.manualDisconnect = false;
        this.reconnectAttempts = 0;
        return openSocket(this.lastSystemInstruction);
    }

    private boolean openSocket(String systemInstruction) {
        String apiKey = GeminiApiKeyProvider.resolveKey();
        if (apiKey == null || apiKey.isBlank()) {
            updateStatus(GeminiConnectionStatus.NO_API_KEY);
            return false;
        }
        closeCurrentSocket();
        updateStatus(GeminiConnectionStatus.CONNECTING);
        setupSent = false;
        setupComplete = false;

        try {
            URI uri = URI.create(LIVE_WS_ENDPOINT + apiKey);
            socket = new WebSocketClient(uri) {
                @Override
                public void onOpen(ServerHandshake handshake) {
                    sendSetupMessage(systemInstruction);
                    setupSent = true;
                    playback.start();
                }

                @Override
                public void onMessage(String message) {
                    handleServerMessage(message);
                }

                @Override
                public void onClose(int code, String reason, boolean remote) {
                    capture.stop();
                    playback.interruptAndClear();
                    setupComplete = false;
                    ZainAiMod.LOGGER.info("Gemini Live closed (code={}, reason={})", code, reason);
                    if (!manualDisconnect && status.get() != GeminiConnectionStatus.NO_API_KEY) {
                        scheduleReconnect();
                    } else if (status.get() != GeminiConnectionStatus.NO_API_KEY) {
                        updateStatus(GeminiConnectionStatus.DISCONNECTED);
                    }
                }

                @Override
                public void onError(Exception ex) {
                    ZainAiMod.LOGGER.warn("Gemini Live error: {}", ex.getMessage());
                    updateStatus(GeminiConnectionStatus.ERROR);
                }
            };
            socket.connect();
            return true;
        } catch (Exception e) {
            ZainAiMod.LOGGER.warn("Failed to open Gemini Live socket: {}", e.getMessage());
            updateStatus(GeminiConnectionStatus.ERROR);
            return false;
        }
    }

    private void scheduleReconnect() {
        if (manualDisconnect || reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
            updateStatus(GeminiConnectionStatus.DISCONNECTED);
            return;
        }
        int attempt = ++reconnectAttempts;
        long delayMs = Math.min(24000L, 1500L * (1L << (attempt - 1)));
        ZainAiMod.LOGGER.info("Scheduling Gemini Live reconnect attempt {}/{} in {}ms", attempt, MAX_RECONNECT_ATTEMPTS, delayMs);
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
            if (!manualDisconnect && GeminiApiKeyProvider.hasKey()) {
                openSocket(lastSystemInstruction);
            }
        }, "ZainAI-LiveReconnect");
        t.setDaemon(true);
        t.start();
    }

    private void closeCurrentSocket() {
        capture.stop();
        playback.stop();
        setupSent = false;
        setupComplete = false;
        if (socket != null) {
            try {
                socket.close();
            } catch (Exception ignored) {}
            socket = null;
        }
    }

    public void disconnect() {
        manualDisconnect = true;
        reconnectAttempts = MAX_RECONNECT_ATTEMPTS;
        closeCurrentSocket();
        updateStatus(GeminiApiKeyProvider.hasKey()
            ? GeminiConnectionStatus.DISCONNECTED
            : GeminiConnectionStatus.NO_API_KEY);
    }

    public void sendTextMessage(String text) {
        if (socket == null || !socket.isOpen() || !setupComplete || text == null || text.isBlank()) return;
        JsonObject msg = new JsonObject();
        JsonObject realtime = new JsonObject();
        realtime.addProperty("text", text);
        msg.add("realtimeInput", realtime);
        socket.send(msg.toString());
    }

    /** Sends a quiet mid-session world-state context refresh without interrupting voice. */
    public void sendContextUpdate(String contextNote) {
        if (socket == null || !socket.isOpen() || !setupComplete || contextNote == null || contextNote.isBlank()) return;
        JsonObject clientContent = new JsonObject();
        JsonArray turns = new JsonArray();
        JsonObject turn = new JsonObject();
        turn.addProperty("role", "user");
        JsonArray parts = new JsonArray();
        JsonObject part = new JsonObject();
        part.addProperty("text", "[SYSTEM CONTEXT UPDATE - keep in mind silently, do not read aloud unless asked]: " + contextNote);
        parts.add(part);
        turn.add("parts", parts);
        turns.add(turn);
        clientContent.add("turns", turns);
        clientContent.addProperty("turnComplete", false);

        JsonObject root = new JsonObject();
        root.add("clientContent", clientContent);
        socket.send(root.toString());
    }

    public void sendToolResponse(String callId, String name, String resultSummary) {
        if (socket == null || !socket.isOpen()) return;
        JsonObject root = new JsonObject();
        JsonObject toolResponse = new JsonObject();
        JsonArray responses = new JsonArray();
        JsonObject item = new JsonObject();
        item.addProperty("id", callId);
        item.addProperty("name", name);
        JsonObject res = new JsonObject();
        res.addProperty("result", resultSummary);
        item.add("response", res);
        responses.add(item);
        toolResponse.add("functionResponses", responses);
        root.add("toolResponse", toolResponse);
        socket.send(root.toString());
    }

    private void sendAudioChunk(byte[] pcm16k) {
        if (socket == null || !socket.isOpen() || !setupSent || !setupComplete) return;
        JsonObject root = new JsonObject();
        JsonObject realtime = new JsonObject();
        JsonObject audio = new JsonObject();
        audio.addProperty("mimeType", "audio/pcm;rate=16000");
        audio.addProperty("data", Base64.getEncoder().encodeToString(pcm16k));
        realtime.add("audio", audio);
        root.add("realtimeInput", realtime);
        socket.send(root.toString());
    }

    private void sendSetupMessage(String systemInstruction) {
        String model = "gemini-4-live";
        String voice = "Puck";
        try {
            model = ZainConfig.COMMON.liveModel.get();
            voice = ZainConfig.COMMON.voiceName.get();
        } catch (IllegalStateException ignored) {}

        JsonObject setup = new JsonObject();
        setup.addProperty("model", "models/" + model);

        JsonObject genCfg = new JsonObject();
        JsonArray modalities = new JsonArray();
        modalities.add("AUDIO");
        genCfg.add("responseModalities", modalities);

        JsonObject speechCfg = new JsonObject();
        JsonObject voiceCfg = new JsonObject();
        JsonObject prebuilt = new JsonObject();
        prebuilt.addProperty("voiceName", voice);
        voiceCfg.add("prebuiltVoiceConfig", prebuilt);
        speechCfg.add("voiceConfig", voiceCfg);
        genCfg.add("speechConfig", speechCfg);
        setup.add("generationConfig", genCfg);

        setup.add("inputAudioTranscription", new JsonObject());
        setup.add("outputAudioTranscription", new JsonObject());

        JsonObject sysInst = new JsonObject();
        JsonArray sysParts = new JsonArray();
        JsonObject textPart = new JsonObject();
        textPart.addProperty("text", systemInstruction == null ? "You are Zain, a friendly Minecraft companion." : systemInstruction);
        sysParts.add(textPart);
        sysInst.add("parts", sysParts);
        setup.add("systemInstruction", sysInst);

        setup.add("tools", buildToolDeclarations());

        JsonObject envelope = new JsonObject();
        envelope.add("setup", setup);
        socket.send(envelope.toString());
    }

    private JsonArray buildToolDeclarations() {
        JsonArray tools = new JsonArray();
        JsonObject wrapper = new JsonObject();
        JsonArray decls = new JsonArray();

        decls.add(makeDecl("set_mode", "Switch Zain's mode: FOLLOW, STAY, EXPLORE, MINE, FARM, CRAFT, BUILD, RETURN_TO_PLAYER.",
            "mode", "Target operating mode"));
        decls.add(makeDecl("mine_resource", "Ask Zain to mine nearby ore, stone, iron, coal, diamond, or wood logs.",
            "resource", "Resource to mine (e.g., iron, oak_log, coal, stone, diamond)"));
        decls.add(makeDecl("craft_item", "Ask Zain to craft a survival item from backpack ingredients.",
            "item", "Item to craft (torch, planks, stick, bread, table, furnace, chest, pickaxe, sword, shield)"));
        decls.add(makeDecl("start_build", "Ask Zain to prepare a building plan (shelter, cottage, watchtower) with preview.",
            "structure", "Structure type or description"));
        decls.add(makeDecl("remember_fact", "Save an important player preference or shared adventure memory.",
            "fact", "Concise fact to remember"));
        decls.add(makeDecl("set_mood", "Update Zain's visible emotional mood based on the conversation.",
            "mood", "One of: CHEERFUL, CURIOUS, FOCUSED, CAUTIOUS, WORRIED, PROUD, TIRED, PLAYFUL"));
        decls.add(makeDecl("play_emote", "Perform a physical in-world gesture so Zain reacts like a real friend.",
            "emote", "One of: WAVE, CELEBRATE, CROUCH_GREET, NOD, SHAKE_HEAD, SNEAK_GUARD, SHY"));

        wrapper.add("functionDeclarations", decls);
        tools.add(wrapper);
        return tools;
    }

    private JsonObject makeDecl(String name, String description, String paramName, String paramDesc) {
        JsonObject decl = new JsonObject();
        decl.addProperty("name", name);
        decl.addProperty("description", description);
        JsonObject params = new JsonObject();
        params.addProperty("type", "OBJECT");
        JsonObject props = new JsonObject();
        JsonObject p = new JsonObject();
        p.addProperty("type", "STRING");
        p.addProperty("description", paramDesc);
        props.add(paramName, p);
        params.add("properties", props);
        JsonArray required = new JsonArray();
        required.add(paramName);
        params.add("required", required);
        decl.add("parameters", params);
        return decl;
    }

    private void handleServerMessage(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();

            if (root.has("setupComplete")) {
                setupComplete = true;
                reconnectAttempts = 0;
                boolean micOk = capture.start(
                    this::sendAudioChunk,
                    playback::interruptAndClear,
                    playback::isPlaying
                );
                updateStatus(micOk ? GeminiConnectionStatus.LIVE_VOICE_ACTIVE : GeminiConnectionStatus.TEXT_READY);
                return;
            }

            if (root.has("serverContent")) {
                JsonObject sc = root.getAsJsonObject("serverContent");
                if (sc.has("interrupted") && sc.get("interrupted").getAsBoolean()) {
                    playback.interruptAndClear();
                }
                if (sc.has("inputTranscription") && sc.getAsJsonObject("inputTranscription").has("text")) {
                    String txt = sc.getAsJsonObject("inputTranscription").get("text").getAsString();
                    if (onTranscript != null && !txt.isBlank()) onTranscript.accept("You", txt);
                }
                if (sc.has("outputTranscription") && sc.getAsJsonObject("outputTranscription").has("text")) {
                    String txt = sc.getAsJsonObject("outputTranscription").get("text").getAsString();
                    if (onTranscript != null && !txt.isBlank()) onTranscript.accept("Zain", txt);
                }
                if (sc.has("modelTurn")) {
                    JsonObject mt = sc.getAsJsonObject("modelTurn");
                    if (mt.has("parts")) {
                        for (JsonElement el : mt.getAsJsonArray("parts")) {
                            JsonObject part = el.getAsJsonObject();
                            if (part.has("inlineData")) {
                                JsonObject inline = part.getAsJsonObject("inlineData");
                                if (inline.has("data")) {
                                    byte[] pcm = Base64.getDecoder().decode(inline.get("data").getAsString());
                                    playback.enqueue(pcm);
                                }
                            }
                        }
                    }
                }
            }

            if (root.has("toolCall")) {
                JsonObject tc = root.getAsJsonObject("toolCall");
                if (tc.has("functionCalls")) {
                    for (JsonElement el : tc.getAsJsonArray("functionCalls")) {
                        JsonObject call = el.getAsJsonObject();
                        String id = call.has("id") ? call.get("id").getAsString() : "";
                        String name = call.has("name") ? call.get("name").getAsString() : "";
                        JsonObject args = call.has("args") ? call.getAsJsonObject("args") : new JsonObject();
                        if (onToolCall != null) onToolCall.accept(name, args);
                        sendToolResponse(id, name, "Dispatched " + name + " to Zain.");
                    }
                }
            }
        } catch (Exception e) {
            ZainAiMod.LOGGER.debug("Failed to parse Gemini Live frame: {}", e.getMessage());
        }
    }

    private void updateStatus(GeminiConnectionStatus next) {
        status.set(next);
        if (onStatusChange != null) onStatusChange.accept(next);
    }
}
