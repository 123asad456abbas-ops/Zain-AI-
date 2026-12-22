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
    private static final java.util.Set<UUID> IN_FLIGHT = ConcurrentHashMap.newKeySet();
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
            processPlayerMessage(player, msg.message);
        });
        ctx.setPacketHandled(true);
    }

    /**
     * Shared entry point called by BOTH the optional overlay packet and normal Minecraft ServerChatEvent.
     */
    public static void processPlayerMessage(ServerPlayer player, String rawMessage) {
        if (player == null || rawMessage == null || rawMessage.isBlank()) return;
        String message = rawMessage.trim();
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
        if (zain == null) {
            if (data.isPendingRespawn()) {
                long remTicks = Math.max(0L, data.getRespawnReadyGameTime() - player.serverLevel().getServer().overworld().getGameTime());
                long remSec = (remTicks + 19L) / 20L;
                player.displayClientMessage(
                    net.minecraft.network.chat.Component.literal("§e[Zain] §fRespawning in " + remSec + "s..."),
                    false
                );
                return;
            }
            zain = ZainEntity.findOrSummon(player.serverLevel(), player);
            if (zain == null) return;
        }
        MinecraftServer server = player.serverLevel().getServer();

        // Check offline fallback immediately if no API key exists
        if (!GeminiApiKeyProvider.hasKey()) {
            applyOfflineIntent(zain, player, message);
            return;
        }

        // Capture casual shared plans or promises mentioned in chat
        com.zainai.entity.ai.ZainLifeManager.tryCapturePromiseFromChat(data, message);

        // Build live context system instruction + recent chat turns
        String pendingBuild = data.getActiveBuildPlan() != null
            ? data.getActiveBuildPlan().toSummaryLine() : "";
        String brainKnowledge = com.zainai.entity.ai.ZainCampaignManager.buildCampaignStatus(zain, player.serverLevel(), data)
            + " | " + com.zainai.entity.ai.ZainResourcePlanner.buildStatusSummary(zain)
            + " | " + data.toBrainKnowledgeSummary();
        String lifeContext = com.zainai.entity.ai.ZainLifeManager.buildAiLifeContext(zain, player.serverLevel(), data);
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
            pendingBuild,
            brainKnowledge,
            lifeContext
        );
        String historyPrompt = buildPromptWithHistory(player.getUUID(), message);

        // Execute clear physical commands immediately (e.g. "give me wood", "collect 20 oak logs", "follow me")
        NaturalCommandParser.ParsedIntent immediateIntent = NaturalCommandParser.parse(message, true);
        if (immediateIntent != null && isDirectImmediateAction(immediateIntent)) {
            recordTurn(player.getUUID(), "Player", message);
            applyIntentAction(zain, player, immediateIntent);
            String lang = data.getLanguagePreference();
            // For GIVE/ATTACK/HOME/PROTECT ZainEntity already sends exact factual feedback!
            if (immediateIntent.parameter() == null
                || (!immediateIntent.parameter().startsWith("GIVE:")
                    && !immediateIntent.parameter().startsWith("DELIVER:")
                    && !immediateIntent.parameter().startsWith("FETCH_CHEST:")
                    && !"DEPOSIT_CHEST".equals(immediateIntent.parameter())
                    && !"EQUIP_GEAR".equals(immediateIntent.parameter())
                    && !immediateIntent.parameter().startsWith("ATTACK:")
                    && !"SET_HOME".equals(immediateIntent.parameter())
                    && !"GO_HOME".equals(immediateIntent.parameter()))) {
                zain.sendChatToOwner(immediateIntent.reply(), zain.getMood(), lang);
                recordTurn(player.getUUID(), "Zain", immediateIntent.reply());
            }
            zain.syncSnapshotToOwner();
            return;
        }

        // Prevent overlapping async HTTP requests per player from racing history/replies
        final UUID playerId = player.getUUID();
        if (!IN_FLIGHT.add(playerId)) {
            return;
        }
        final ZainEntity activeZain = zain;
        // Async Gemini call — never stalls server tick thread
        VISION_CLIENT.chatAsync(systemPrompt, historyPrompt).thenAccept(reply -> server.execute(() -> {
            try {
                if (reply.ok() && !reply.text().isBlank()) {
                    String cleanText = extractAndApplyReactions(activeZain, reply.text());
                    recordTurn(playerId, "Player", message);
                    recordTurn(playerId, "Zain", cleanText);
                    activeZain.addFriendship(2);
                    activeZain.sendChatToOwner(cleanText, activeZain.getMood(), data.getLanguagePreference());
                    NaturalCommandParser.ParsedIntent intent = NaturalCommandParser.parse(message, true);
                    if (intent != null) {
                        applyIntentAction(activeZain, player, intent);
                    }
                    activeZain.syncSnapshotToOwner();
                } else {
                    applyOfflineIntent(activeZain, player, message);
                }
            } finally {
                IN_FLIGHT.remove(playerId);
            }
        })).exceptionally(ex -> {
            IN_FLIGHT.remove(playerId);
            return null;
        });
    }

    private static boolean isDirectImmediateAction(NaturalCommandParser.ParsedIntent intent) {
        String p = intent.parameter() == null ? "" : intent.parameter();
        return "OPEN_BACKPACK".equals(p)
            || "DEPOSIT_CHEST".equals(p)
            || "EQUIP_GEAR".equals(p)
            || "PAUSE".equals(p)
            || "APPROVE".equals(p)
            || "DENY".equals(p)
            || p.startsWith("MODE:")
            || p.startsWith("DELIVER:")
            || p.startsWith("FETCH_CHEST:")
            || p.startsWith("GIVE:")
            || p.startsWith("ATTACK:")
            || "PROTECT".equals(p)
            || "SET_HOME".equals(p)
            || "GO_HOME".equals(p)
            || p.startsWith("REMEMBER:")
            || intent.mode() != null;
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
                "Commands try karo: follow me, stay here, give me wood, collect 20 oak logs, attack zombie, protect me, open inv, go home — ya Z -> Key tab mein Gemini key daalo.",
                "Try: follow me, stay here, give me wood, collect 20 oak logs, attack zombie, protect me, open inv, go home — or add your Gemini API key in Z -> Key tab.",
                "کمانڈز آزمائیں: follow me, stay here, give me wood, open inv — یا Z دبا کر Key ٹیب میں Gemini کی ڈالیں۔",
                zain.getMood()
            );
            return;
        }
        applyIntentAction(zain, player, intent);
        String p = intent.parameter() == null ? "" : intent.parameter();
        boolean alreadySpoke = p.startsWith("GIVE:") || p.startsWith("DELIVER:") || p.startsWith("FETCH_CHEST:")
            || "DEPOSIT_CHEST".equals(p) || "EQUIP_GEAR".equals(p)
            || p.startsWith("ATTACK:") || "SET_HOME".equals(p) || "GO_HOME".equals(p);
        if (!alreadySpoke) {
            String lang = ZainSavedData.get(player.serverLevel()).getLanguagePreference();
            zain.sendChatToOwner(intent.reply(), zain.getMood(), lang);
        }
        zain.syncSnapshotToOwner();
    }

    private static void applyIntentAction(ZainEntity zain, ServerPlayer player, NaturalCommandParser.ParsedIntent intent) {
        zain.markOwnerCommandActive(1200L);
        String p = intent.parameter() == null ? "" : intent.parameter();
        if ("OPEN_BACKPACK".equals(p)) {
            zain.openBackpack(player);
            return;
        }
        if ("EQUIP_GEAR".equals(p)) {
            zain.requestEquipAndRetrieveTools(player);
            return;
        }
        if ("DEPOSIT_CHEST".equals(p)) {
            zain.requestDepositSurplus(player);
            return;
        }
        if (p.startsWith("FETCH_CHEST:")) {
            String item = p.substring("FETCH_CHEST:".length()).trim();
            int cnt = intent.count() > 0 ? intent.count() : 8;
            if (!zain.requestFetchFromChest(player, item, cnt)) {
                zain.giveItemToOwner(player, item, cnt);
            }
            return;
        }
        if (p.startsWith("DELIVER:")) {
            String item = p.substring("DELIVER:".length()).trim();
            zain.requestCollectAndDeliver(player, item, intent.count() > 0 ? intent.count() : 16);
            return;
        }
        if (p.startsWith("MODE:")) {
            String modeRaw = p.substring("MODE:".length()).trim();
            zain.setBehaviourMode(com.zainai.entity.ZainBehaviourMode.fromString(modeRaw));
            return;
        }
        if ("PAUSE".equals(p)) {
            zain.pauseActiveTask();
            return;
        }
        if ("APPROVE".equals(p)) {
            com.zainai.entity.ai.ZainProgressionHelper.approvePending(zain, player, ZainSavedData.get(player.serverLevel()));
            return;
        }
        if ("DENY".equals(p)) {
            com.zainai.entity.ai.ZainProgressionHelper.denyPending(zain, ZainSavedData.get(player.serverLevel()));
            return;
        }
        if (p.startsWith("GIVE:")) {
            String item = p.substring("GIVE:".length()).trim();
            zain.giveItemToOwner(player, item, intent.count() > 0 ? intent.count() : 4);
            return;
        }
        if (p.startsWith("ATTACK:")) {
            String mob = p.substring("ATTACK:".length()).trim();
            zain.clearPendingChestTask();
            zain.setForcedCombatTargetByName(player, mob);
            return;
        }
        if ("PROTECT".equals(p)) {
            zain.setResumeBuildWhenGathered(false);
            zain.clearPendingChestTask();
            zain.setProtectMode(true);
            zain.setZainState(com.zainai.entity.ZainState.FOLLOW);
            return;
        }
        if ("SET_HOME".equals(p)) {
            zain.setHomeHere(player);
            return;
        }
        if ("GO_HOME".equals(p)) {
            zain.returnHome(player);
            return;
        }
        if (p.startsWith("EMOTE:")) {
            ZainEmote emote = ZainEmote.fromName(p.substring("EMOTE:".length()));
            if (emote != ZainEmote.NONE) zain.triggerEmote(emote);
            return;
        }
        if (p.startsWith("REMEMBER:")) {
            String fact = p.substring("REMEMBER:".length()).trim();
            if (!fact.isEmpty()) {
                ZainSavedData.get(player.serverLevel()).addMemory(
                    com.zainai.data.MemoryEntry.Category.PREFERENCE, fact);
                zain.triggerEmote(ZainEmote.NOD);
                zain.addFriendship(5);
            }
            return;
        }
        if (intent.mode() == null) return;
        zain.clearPendingChestTask();
        switch (intent.mode()) {
            case MINE -> {
                zain.setResumeBuildWhenGathered(false);
                zain.setRequestedMineTarget(p);
                zain.setRequestedMineCount(intent.count());
                zain.setZainState(intent.mode());
                zain.setCurrentTask(intent.count() > 0
                    ? "Collecting " + intent.count() + "x " + zain.getRequestedMineTarget()
                    : "Mining " + zain.getRequestedMineTarget());
            }
            case CRAFT -> {
                zain.setResumeBuildWhenGathered(false);
                zain.setRequestedCraftItem(p);
                zain.setZainState(intent.mode());
                zain.setCurrentTask("Crafting " + zain.getRequestedCraftItem());
            }
            case BUILD -> {
                zain.setResumeBuildWhenGathered(false);
                zain.requestQuickBuild(p, player);
            }
            case RETURN_TO_PLAYER -> {
                zain.setResumeBuildWhenGathered(false);
                zain.recallToOwner(player);
                zain.setZainState(intent.mode());
            }
            default -> {
                zain.setResumeBuildWhenGathered(false);
                zain.setZainState(intent.mode());
                if (intent.mode() == com.zainai.entity.ZainState.STAY) {
                    zain.getNavigation().stop();
                    zain.setCurrentTask("Holding position");
                } else if (intent.mode() == com.zainai.entity.ZainState.FOLLOW) {
                    zain.setCurrentTask("Following " + player.getGameProfile().getName());
                } else if (intent.mode() == com.zainai.entity.ZainState.EXPLORE) {
                    zain.setCurrentTask("Exploring nearby area");
                }
            }
        }
    }
}

