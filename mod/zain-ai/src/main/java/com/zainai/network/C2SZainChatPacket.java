package com.zainai.network;

import com.zainai.ai.GeminiApiKeyProvider;
import com.zainai.ai.GeminiTextVisionClient;
import com.zainai.ai.NaturalCommandParser;
import com.zainai.data.ZainPersonality;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEmote;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ai.ZainInventoryManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Handles player text messages (English & Urdu) sent to Zain.
 * Keeps short-term multi-turn conversation history, parses [MOOD:...]/[EMOTE:...] tags
 * into real in-world reactions, and uses strict command matching alongside Gemini replies.
 */
public final class C2SZainChatPacket {
    private static final GeminiTextVisionClient VISION_CLIENT = new GeminiTextVisionClient();
    private static final Map<UUID, Deque<String>> RECENT_HISTORY = new ConcurrentHashMap<>();
    private static final int MAX_HISTORY_LINES = 8;
    private static final Pattern MOOD_TAG = Pattern.compile("\\[MOOD:([A-Z_]+)\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern EMOTE_TAG = Pattern.compile("\\[EMOTE:([A-Z_]+)\\]", Pattern.CASE_INSENSITIVE);

    private final String message;

    public C2SZainChatPacket(String message) {
        this.message = message == null ? "" : message;
    }

    public static void encode(C2SZainChatPacket msg, FriendlyByteBuf buf) {
        buf.writeUtf(msg.message, 512);
    }

    public static C2SZainChatPacket decode(FriendlyByteBuf buf) {
        return new C2SZainChatPacket(buf.readUtf(512));
    }

    public static void handle(C2SZainChatPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || msg.message.isBlank()) return;
            ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
            if (zain == null) return;
            ZainSavedData data = ZainSavedData.get(player.serverLevel());
            MinecraftServer server = player.serverLevel().getServer();

            // Check offline fallback immediately if no API key exists
            if (!GeminiApiKeyProvider.hasKey()) {
                applyOfflineIntent(zain, player, msg.message);
                return;
            }

            // Build live context system instruction + recent chat turns
            String pendingBuild = data.getActiveBuildPlan() != null
                ? data.getActiveBuildPlan().toSummaryLine() : "";
            String systemPrompt = ZainPersonality.buildSystemInstruction(
                player.getGameProfile().getName(),
                data.getLanguagePreference(),
                zain.getMood(),
                data.getFriendship(),
                zain.getZainState().getLabel(),
                zain.getCurrentTask(),
                zain.getHealth(),
                zain.getMaxHealth(),
                zain.getFoodLevel(),
                data.getSkills(),
                data.getMemories(),
                ZainInventoryManager.summarizeInventory(zain.getBackpack()),
                pendingBuild
            );
            String historyPrompt = buildPromptWithHistory(player.getUUID(), msg.message);

            // Async Gemini call — never stalls server tick thread
            VISION_CLIENT.chatAsync(systemPrompt, historyPrompt).thenAccept(reply -> server.execute(() -> {
                if (reply.ok() && !reply.text().isBlank()) {
                    String cleanText = extractAndApplyReactions(zain, reply.text());
                    recordTurn(player.getUUID(), "Player", msg.message);
                    recordTurn(player.getUUID(), "Zain", cleanText);
                    zain.addFriendship(2);
                    zain.sendChatToOwner(cleanText, zain.getMood(), data.getLanguagePreference());
                    // Strict imperative check prevents casual talk from triggering actions
                    NaturalCommandParser.ParsedIntent intent = NaturalCommandParser.parse(msg.message, true);
                    if (intent != null) {
                        applyIntentAction(zain, player, intent);
                    }
                    zain.syncSnapshotToOwner();
                } else {
                    applyOfflineIntent(zain, player, msg.message);
                }
            }));
        });
        ctx.setPacketHandled(true);
    }

    private static String buildPromptWithHistory(UUID playerId, String currentMessage) {
        Deque<String> history = RECENT_HISTORY.get(playerId);
        if (history == null || history.isEmpty()) return currentMessage;
        StringBuilder sb = new StringBuilder("Recent conversation:\n");
        synchronized (history) {
            for (String line : history) {
                sb.append(line).append("\n");
            }
        }
        sb.append("Player: ").append(currentMessage);
        return sb.toString();
    }

    private static void recordTurn(UUID playerId, String speaker, String text) {
        if (text == null || text.isBlank()) return;
        Deque<String> history = RECENT_HISTORY.computeIfAbsent(playerId, k -> new ArrayDeque<>());
        synchronized (history) {
            String compact = text.length() > 140 ? text.substring(0, 140) + "..." : text;
            history.addLast(speaker + ": " + compact);
            while (history.size() > MAX_HISTORY_LINES) {
                history.removeFirst();
            }
        }
    }

    private static String extractAndApplyReactions(ZainEntity zain, String rawReply) {
        String cleaned = rawReply;
        Matcher mm = MOOD_TAG.matcher(cleaned);
        while (mm.find()) {
            try {
                zain.setMood(ZainMood.valueOf(mm.group(1).toUpperCase()));
            } catch (IllegalArgumentException ignored) {}
        }
        cleaned = mm.replaceAll("");

        Matcher em = EMOTE_TAG.matcher(cleaned);
        while (em.find()) {
            ZainEmote emote = ZainEmote.fromName(em.group(1));
            if (emote != ZainEmote.NONE) zain.triggerEmote(emote);
        }
        cleaned = em.replaceAll("").trim();
        return cleaned.isEmpty() ? rawReply.trim() : cleaned;
    }

    private static void applyOfflineIntent(ZainEntity zain, ServerPlayer player, String message) {
        NaturalCommandParser.ParsedIntent intent = NaturalCommandParser.parse(message, false);
        if (intent == null) {
            zain.sendLocalizedToOwner(
                "[Offline] Follow, stay, return, mine iron/tunnel, smelt, craft bed/armor, open backpack, ya Key tab mein Gemini key daalo.",
                "[Offline] Try follow, stay, return, mine iron/tunnel, smelt, craft bed/armor, open backpack, or add your Gemini API key in the Key tab.",
                "[Offline] follow, stay, return, mine, craft, یا Key ٹیب میں Gemini کی ڈالیں۔",
                zain.getMood()
            );
            return;
        }
        applyIntentAction(zain, player, intent);
        String lang = ZainSavedData.get(player.serverLevel()).getLanguagePreference();
        zain.sendChatToOwner("[Offline] " + intent.reply(), zain.getMood(), lang);
        zain.syncSnapshotToOwner();
    }

    private static void applyIntentAction(ZainEntity zain, ServerPlayer player, NaturalCommandParser.ParsedIntent intent) {
        if ("OPEN_BACKPACK".equals(intent.parameter())) {
            zain.openBackpack(player);
            return;
        }
        if (intent.parameter() != null && intent.parameter().startsWith("EMOTE:")) {
            ZainEmote emote = ZainEmote.fromName(intent.parameter().substring("EMOTE:".length()));
            if (emote != ZainEmote.NONE) zain.triggerEmote(emote);
            return;
        }
        if (intent.parameter() != null && intent.parameter().startsWith("REMEMBER:")) {
            String fact = intent.parameter().substring("REMEMBER:".length()).trim();
            if (!fact.isEmpty()) {
                ZainSavedData.get(player.serverLevel()).addMemory(
                    com.zainai.data.MemoryEntry.Category.PREFERENCE, fact);
                zain.triggerEmote(ZainEmote.NOD);
                zain.addFriendship(5);
            }
            return;
        }
        if (intent.mode() == null) return;
        switch (intent.mode()) {
            case MINE -> {
                zain.setRequestedMineTarget(intent.parameter());
                zain.setZainState(intent.mode());
            }
            case CRAFT -> {
                zain.setRequestedCraftItem(intent.parameter());
                zain.setZainState(intent.mode());
            }
            case BUILD -> zain.requestQuickBuild(intent.parameter(), player);
            case RETURN_TO_PLAYER -> {
                zain.recallToOwner(player);
                zain.setZainState(intent.mode());
            }
            default -> zain.setZainState(intent.mode());
        }
    }
}

