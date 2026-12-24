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
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Real-time WebSocket client for Google's Gemini Live API (gemini-4-live, v1beta BidiGenerateContent).
 * Handles both text and binary JSON frames, real hardware mic/speaker fallbacks, clear diagnostics,
 * natural barge-in interruptions, live transcripts, and full gameplay tool calling.
 */
public final class GeminiLiveClient {
    private static final String LIVE_WS_ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=";

    private static final int MAX_RECONNECT_ATTEMPTS = 4;

    private final Object socketLock = new Object();
    private final AudioCaptureService capture = new AudioCaptureService();
    private final AudioPlaybackService playback = new AudioPlaybackService();
    private final AtomicReference<GeminiConnectionStatus> status =
        new AtomicReference<>(GeminiConnectionStatus.DISCONNECTED);

    private volatile WebSocketClient socket;
    private volatile String activeApiKey = "";
    private volatile boolean setupSent = false;
    private volatile boolean setupComplete = false;
    private volatile boolean manualDisconnect = false;
    private volatile int reconnectAttempts = 0;
    private volatile String lastSystemInstruction = "";
    private volatile String lastError = "";
    private BiConsumer<String, String> onTranscript;
    private BiConsumer<String, JsonObject> onToolCall;
    private Consumer<GeminiConnectionStatus> onStatusChange;
    private Consumer<String> onDiagnostic;

    public static final String[] VOICE_PRESETS = { "Puck", "Zephyr", "Fenrir", "Charon", "Kore" };

    public GeminiConnectionStatus getStatus() { return status.get(); }
    public AudioCaptureService getCapture() { return capture; }
    public AudioPlaybackService getPlayback() { return playback; }
    public String getLastError() { return lastError; }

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

    public void setDiagnosticListener(Consumer<String> onDiagnostic) {
        this.onDiagnostic = onDiagnostic;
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
        this.lastError = "";
        return openSocket(this.lastSystemInstruction);
    }

    private boolean openSocket(String systemInstruction) {
        String apiKey = GeminiApiKeyProvider.resolveKey();
        if (apiKey == null || apiKey.isBlank()) {
            reportDiagnostic("No Gemini API key found. Press Z -> Key tab and paste your key first.");
            updateStatus(GeminiConnectionStatus.NO_API_KEY);
            return false;
        }
        synchronized (socketLock) {
            closeCurrentSocket();
            activeApiKey = apiKey;
            updateStatus(GeminiConnectionStatus.CONNECTING);
            setupSent = false;
            setupComplete = false;

            try {
                URI uri = URI.create(LIVE_WS_ENDPOINT + apiKey);
                final WebSocketClient[] holder = new WebSocketClient[1];
                WebSocketClient client = new WebSocketClient(uri) {
                    @Override
                    public void onOpen(ServerHandshake handshake) {
                        if (socket != holder[0]) return;
                        sendSetupMessage(systemInstruction);
                        setupSent = true;
                        // Open hardware speaker line off the WebSocket reader thread
                        Thread t = new Thread(() -> {
                            if (socket != holder[0]) return;
                            boolean spkOk = playback.start();
                            if (!spkOk && !playback.getLastError().isBlank()) {
                                reportDiagnostic(playback.getLastError());
                            }
                        }, "ZainAI-AudioInit");
                        t.setDaemon(true);
                        t.start();
                    }

                    @Override
                    public void onMessage(String message) {
                        if (socket != holder[0]) return;
                        handleServerMessage(message);
                    }

                    @Override
                    public void onMessage(ByteBuffer bytes) {
                        if (socket != holder[0] || bytes == null) return;
                        // Gemini Live API frequently sends JSON payloads as binary UTF-8 WebSocket frames!
                        String text = StandardCharsets.UTF_8.decode(bytes.duplicate()).toString();
                        handleServerMessage(text);
                    }

                    @Override
                    public void onClose(int code, String reason, boolean remote) {
                        // Ignore late close callbacks from a superseded socket during reconnect
                        if (socket != holder[0]) return;
                        capture.stop();
                        playback.interruptAndClear();
                        boolean wasReady = setupComplete;
                        setupComplete = false;
                        String safeReason = redactApiKey(reason, apiKey);
                        ZainAiMod.LOGGER.info("Gemini Live closed (code={}, reason={})", code, safeReason);
                        if (code != 1000 && !manualDisconnect) {
                            String detail = (safeReason == null || safeReason.isBlank()) ? ("WebSocket closed (" + code + ")") : safeReason;
                            reportDiagnostic("Voice disconnected (" + code + "): " + detail);
                            // Do not spin-retry invalid key / bad request errors
                            if (code == 1007 || code == 1008) {
                                updateStatus(GeminiConnectionStatus.ERROR);
                                return;
                            }
                        }
                        if (!manualDisconnect && status.get() != GeminiConnectionStatus.NO_API_KEY && (wasReady || reconnectAttempts < 2)) {
                            scheduleReconnect();
                        } else if (status.get() != GeminiConnectionStatus.NO_API_KEY) {
                            updateStatus(GeminiConnectionStatus.DISCONNECTED);
                        }
                    }

                    @Override
                    public void onError(Exception ex) {
                        if (socket != holder[0]) return;
                        String raw = ex == null ? "Unknown error" : (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
                        String msg = redactApiKey(raw, apiKey);
                        ZainAiMod.LOGGER.warn("Gemini Live error: {}", msg);
                        reportDiagnostic("Voice error: " + msg);
                        updateStatus(GeminiConnectionStatus.ERROR);
                    }
                };
                holder[0] = client;
                socket = client;
                socket.setConnectionLostTimeout(30);
                socket.connect();
                return true;
            } catch (Exception e) {
                String raw = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                String msg = redactApiKey(raw, apiKey);
                ZainAiMod.LOGGER.warn("Failed to open Gemini Live socket: {}", msg);
                reportDiagnostic("Could not connect to Gemini Live: " + msg);
                updateStatus(GeminiConnectionStatus.ERROR);
                return false;
            }
        }
    }

    private void scheduleReconnect() {
        if (manualDisconnect || reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
            updateStatus(GeminiConnectionStatus.DISCONNECTED);
            return;
        }
        int attempt = ++reconnectAttempts;
        long delayMs = Math.min(20000L, 2000L * (1L << (attempt - 1)));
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
        synchronized (socketLock) {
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
    }

    public void disconnect() {
        manualDisconnect = true;
        reconnectAttempts = MAX_RECONNECT_ATTEMPTS;
        closeCurrentSocket();
        activeApiKey = "";
        updateStatus(GeminiApiKeyProvider.hasKey()
            ? GeminiConnectionStatus.DISCONNECTED
            : GeminiConnectionStatus.NO_API_KEY);
    }

    private boolean safeSend(WebSocketClient s, String payload) {
        if (s == null || payload == null) return false;
        try {
            if (!s.isOpen()) return false;
            s.send(payload);
            return true;
        } catch (Exception e) {
            ZainAiMod.LOGGER.debug("Gemini Live send skipped after close: {}", e.getMessage());
            return false;
        }
    }

    public boolean sendTextMessage(String text) {
        WebSocketClient s = socket;
        if (s == null || !setupComplete || text == null || text.isBlank()) return false;
        JsonObject msg = new JsonObject();
        JsonObject realtime = new JsonObject();
        realtime.addProperty("text", text);
        msg.add("realtimeInput", realtime);
        return safeSend(s, msg.toString());
    }

    /** Sends a quiet mid-session world-state context refresh without interrupting voice. */
    public void sendContextUpdate(String contextNote) {
        WebSocketClient s = socket;
        if (s == null || !setupComplete || contextNote == null || contextNote.isBlank()) return;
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
        safeSend(s, root.toString());
    }

    public void sendToolResponse(String callId, String name, String resultSummary) {
        WebSocketClient s = socket;
        if (s == null || !setupComplete) return;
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
        safeSend(s, root.toString());
    }

    private void sendAudioChunk(byte[] pcm16k) {
        WebSocketClient s = socket;
        if (s == null || !setupSent || !setupComplete) return;
        JsonObject root = new JsonObject();
        JsonObject realtime = new JsonObject();
        JsonObject audio = new JsonObject();
        audio.addProperty("mimeType", "audio/pcm;rate=16000");
        audio.addProperty("data", Base64.getEncoder().encodeToString(pcm16k));
        realtime.add("audio", audio);
        root.add("realtimeInput", realtime);
        safeSend(s, root.toString());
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
        safeSend(socket, envelope.toString());
    }

    private JsonArray buildToolDeclarations() {
        JsonArray tools = new JsonArray();
        JsonObject wrapper = new JsonObject();
        JsonArray decls = new JsonArray();

        decls.add(makeDecl("set_mode", "Switch Zain's mode: FOLLOW, STAY, EXPLORE, MINE, FARM, CRAFT, BUILD, RETURN_TO_PLAYER.",
            "mode", "Target operating mode"));
        decls.add(makeDecl("mine_resource", "Ask Zain to mine nearby ore, stone, iron, coal, diamond, or wood logs.",
            "resource", "Resource to mine (e.g., iron, oak_log, coal, stone, diamond, tunnel)"));
        decls.add(makeDecl2("collect_resource", "Mine and collect an exact target quantity of a resource into Zain's backpack.",
            "resource", "STRING", "Resource to collect (e.g., oak_log, iron, coal, stone)",
            "count", "INTEGER", "Target amount (1-64)"));
        decls.add(makeDecl2("give_item", "Check Zain's real backpack and transfer/give items to the player.",
            "item", "STRING", "Item name (e.g., wood, oak_log, iron, bread, torch, cobblestone)",
            "count", "INTEGER", "Quantity requested (1-64)"));
        decls.add(makeDecl("craft_item", "Ask Zain to craft a survival item from backpack ingredients.",
            "item", "Item to craft (torch, planks, stick, bread, table, furnace, chest, pickaxe, sword, shield, bed, boat, bow)"));
        decls.add(makeDecl("start_build", "Ask Zain to prepare a building plan (shelter, cottage, watchtower) with preview.",
            "structure", "Structure type or description"));
        decls.add(makeDecl("attack_mob", "Target and fight a nearby hostile mob.",
            "mob_type", "Mob type (e.g., zombie, skeleton, creeper, spider, nearest)"));
        decls.add(makeDecl("protect_player", "Enter or exit close protective guard stance around the player.",
            "active", "true or false"));
        decls.add(makeDecl("open_inventory", "Open Zain's backpack inventory screen for the player to inspect.",
            "open", "true"));
        decls.add(makeDecl2("fetch_from_chest", "Walk to a nearby chest/barrel or base storage, open it, pull requested items, and deliver them to the player.",
            "item", "STRING", "Item name to fetch (e.g., iron, wood, bread, sword, pickaxe)",
            "count", "INTEGER", "Quantity requested (1-64)"));
        decls.add(makeDecl("store_in_chest", "Walk to a nearby storage container with free space, open it, and deposit surplus backpack items.",
            "confirm", "true"));
        decls.add(makeDecl("equip_gear", "Equip the best armor, shield, weapon, and tools from backpack and check nearby chests for upgrades.",
            "confirm", "true"));
        decls.add(makeDecl("go_home", "Return to saved home landmark or save current position as home first.",
            "action", "go or set"));
        decls.add(makeDecl("remember_fact", "Save an important player preference or shared adventure memory.",
            "fact", "Concise fact to remember"));
        decls.add(makeDecl("set_mood", "Update Zain's visible emotional mood based on the conversation.",
            "mood", "One of: CHEERFUL, CURIOUS, FOCUSED, CAUTIOUS, WORRIED, PROUD, TIRED, PLAYFUL"));
        decls.add(makeDecl("play_emote", "Perform a physical in-world gesture so Zain reacts like a real friend.",
            "emote", "One of: WAVE, CELEBRATE, CROUCH_GREET, NOD, SHAKE_HEAD, SNEAK_GUARD, SHY, EAT"));
        decls.add(makeDecl("set_independent_mode", "Toggle or set Zain's self-planned Independent Mode.",
            "enabled", "true, false, or toggle"));
        decls.add(makeDecl("set_chat_verbosity", "Change how chatty Zain is during gameplay.",
            "level", "One of: quiet, balanced, expressive, minimal"));
        decls.add(makeDecl("set_progression_mode", "Control Zain's autonomous Nether, enchanting, and endgame progression.",
            "mode", "One of: ask, auto, command, overworld"));
        decls.add(makeDecl("set_gear_mode", "Control how Zain upgrades his own gear versus sharing spares/rare materials with the player.",
            "mode", "One of: upgrade_and_share, ask_rare, spare_player, player_first"));
        decls.add(makeDecl("show_ore_levels", "Show Minecraft 1.20.1 optimal Y-levels for every ore.",
            "show", "true"));
        decls.add(makeDecl("enchant_gear", "Check nearby enchanting table, bookshelves, and anvil to enchant or repair gear.",
            "confirm", "true"));
        decls.add(makeDecl("save_area", "Save the player's current Builder Wand selection as a named area preset.",
            "name", "Preset name (e.g., House Foundation, Castle Wall, Mining Area)"));
        decls.add(makeDecl("select_area", "Load a saved Builder Wand area preset by name.",
            "name", "Saved area preset name"));
        decls.add(makeDecl("highlight_area", "Temporarily outline a saved Builder Wand area preset in the world.",
            "name", "Saved area preset name"));
        decls.add(makeDecl("list_saved_areas", "List all saved Builder Wand area presets.",
            "show", "true"));
        decls.add(makeDecl("run_area_task", "Run a Builder Wand area command in plain English (e.g., flatten House Foundation, fill Storage Area with cobblestone, dig 3 blocks deep, build hollow box).",
            "command", "Area command instruction"));
        decls.add(makeDecl("undo_area_task", "Undo/rollback the last completed Builder Wand area task.",
            "confirm", "true"));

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

    private JsonObject makeDecl2(
        String name, String description,
        String p1, String p1Type, String p1Desc,
        String p2, String p2Type, String p2Desc
    ) {
        JsonObject decl = new JsonObject();
        decl.addProperty("name", name);
        decl.addProperty("description", description);
        JsonObject params = new JsonObject();
        params.addProperty("type", "OBJECT");
        JsonObject props = new JsonObject();
        JsonObject o1 = new JsonObject();
        o1.addProperty("type", p1Type);
        o1.addProperty("description", p1Desc);
        props.add(p1, o1);
        JsonObject o2 = new JsonObject();
        o2.addProperty("type", p2Type);
        o2.addProperty("description", p2Desc);
        props.add(p2, o2);
        params.add("properties", props);
        JsonArray required = new JsonArray();
        required.add(p1);
        params.add("required", required);
        decl.add("parameters", params);
        return decl;
    }

    private void handleServerMessage(String json) {
        if (json == null || json.isBlank()) return;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) return;
            JsonObject root = parsed.getAsJsonObject();

            if (root.has("setupComplete")) {
                setupComplete = true;
                reconnectAttempts = 0;
                final WebSocketClient active = socket;
                Thread t = new Thread(() -> {
                    if (socket != active || !setupComplete) return;
                    boolean spkOk = playback.isRunning() || playback.start();
                    boolean micOk = capture.start(
                        this::sendAudioChunk,
                        playback::interruptAndClear,
                        playback::isPlaying
                    );
                    if (!micOk && !capture.getLastError().isBlank()) {
                        reportDiagnostic(capture.getLastError());
                    }
                    if (!spkOk && !playback.getLastError().isBlank()) {
                        reportDiagnostic(playback.getLastError());
                    }
                    updateStatus(micOk ? GeminiConnectionStatus.LIVE_VOICE_ACTIVE : GeminiConnectionStatus.TEXT_READY);
                }, "ZainAI-LiveAudioStart");
                t.setDaemon(true);
                t.start();
                return;
            }

            if (root.has("serverContent") && root.get("serverContent").isJsonObject()) {
                JsonObject sc = root.getAsJsonObject("serverContent");
                if (sc.has("interrupted") && sc.get("interrupted").isJsonPrimitive()
                    && sc.get("interrupted").getAsBoolean()) {
                    playback.interruptAndClear();
                }
                if (sc.has("inputTranscription") && sc.get("inputTranscription").isJsonObject()) {
                    JsonObject it = sc.getAsJsonObject("inputTranscription");
                    if (it.has("text") && it.get("text").isJsonPrimitive()) {
                        String txt = it.get("text").getAsString();
                        if (onTranscript != null && !txt.isBlank()) onTranscript.accept("You", txt);
                    }
                }
                if (sc.has("outputTranscription") && sc.get("outputTranscription").isJsonObject()) {
                    JsonObject ot = sc.getAsJsonObject("outputTranscription");
                    if (ot.has("text") && ot.get("text").isJsonPrimitive()) {
                        String txt = ot.get("text").getAsString();
                        if (onTranscript != null && !txt.isBlank()) onTranscript.accept("Zain", txt);
                    }
                }
                if (sc.has("modelTurn") && sc.get("modelTurn").isJsonObject()) {
                    JsonObject mt = sc.getAsJsonObject("modelTurn");
                    if (mt.has("parts") && mt.get("parts").isJsonArray()) {
                        for (JsonElement el : mt.getAsJsonArray("parts")) {
                            if (!el.isJsonObject()) continue;
                            JsonObject part = el.getAsJsonObject();
                            if (part.has("inlineData") && part.get("inlineData").isJsonObject()) {
                                JsonObject inline = part.getAsJsonObject("inlineData");
                                if (inline.has("data") && inline.get("data").isJsonPrimitive()) {
                                    try {
                                        byte[] pcm = Base64.getDecoder().decode(inline.get("data").getAsString());
                                        playback.enqueue(pcm);
                                    } catch (IllegalArgumentException ignored) {}
                                }
                            }
                        }
                    }
                }
            }

            if (root.has("toolCall") && root.get("toolCall").isJsonObject()) {
                JsonObject tc = root.getAsJsonObject("toolCall");
                if (tc.has("functionCalls") && tc.get("functionCalls").isJsonArray()) {
                    for (JsonElement el : tc.getAsJsonArray("functionCalls")) {
                        if (!el.isJsonObject()) continue;
                        JsonObject call = el.getAsJsonObject();
                        String id = (call.has("id") && call.get("id").isJsonPrimitive()) ? call.get("id").getAsString() : "";
                        String name = (call.has("name") && call.get("name").isJsonPrimitive()) ? call.get("name").getAsString() : "";
                        JsonObject args = (call.has("args") && call.get("args").isJsonObject()) ? call.getAsJsonObject("args") : new JsonObject();
                        if (onToolCall != null && !name.isBlank()) onToolCall.accept(name, args);
                        sendToolResponse(id, name,
                            "Queued " + name + " for Minecraft server check. Do NOT claim the action succeeded or items transferred until Minecraft chat confirms.");
                    }
                }
            }
        } catch (Exception e) {
            ZainAiMod.LOGGER.debug("Failed to parse Gemini Live frame: {}", redactApiKey(e.getMessage(), activeApiKey));
        }
    }

    private static String redactApiKey(String text, String key) {
        if (text == null || text.isBlank()) return "";
        String out = text;
        if (key != null && !key.isBlank()) {
            out = out.replace(key, "[REDACTED]");
        }
        out = out.replaceAll("key=[^&\\s]+", "key=[REDACTED]");
        return out.replaceAll("AIza[0-9A-Za-z_\\-]{20,}", "[REDACTED]");
    }

    private void reportDiagnostic(String message) {
        String safe = redactApiKey(message, activeApiKey);
        this.lastError = safe == null ? "" : safe;
        if (onDiagnostic != null && !this.lastError.isBlank()) {
            onDiagnostic.accept(this.lastError);
        }
    }

    private void updateStatus(GeminiConnectionStatus next) {
        status.set(next);
        if (onStatusChange != null) onStatusChange.accept(next);
    }
}
