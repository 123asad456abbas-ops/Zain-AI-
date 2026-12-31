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

    /** Clears per-player chat history and in-flight request lock on logout to prevent memory leaks. */
    public static void clearPlayerSession(UUID playerId) {
        if (playerId == null) return;
        RECENT_HISTORY.remove(playerId);
        IN_FLIGHT.remove(playerId);
    }

    /**
     * Shared entry point called by BOTH the optional overlay packet and normal Minecraft ServerChatEvent.
     */
    public static void processPlayerMessage(ServerPlayer player, String rawMessage) {
        if (player == null || rawMessage == null || rawMessage.isBlank()) return;
        String message = rawMessage.trim();
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        ZainEntity zain = resolveZainOrNotifyRespawn(player);
        if (zain == null) return;
        MinecraftServer server = player.serverLevel().getServer();

        // Check honest local world-history queries first (zero hallucination, works online & offline)
        String chronicleReply = com.zainai.data.ZainWorldChronicle.tryAnswerHistoryQuery(
            message, data, player.serverLevel(), zain);
        if (chronicleReply != null && !chronicleReply.isBlank()) {
            recordTurn(player.getUUID(), "Player", message);
            recordTurn(player.getUUID(), "Zain", chronicleReply);
            zain.sendChatToOwner(chronicleReply, zain.getMood(), data.getLanguagePreference());
            return;
        }

        // Direct owner-gated Storage & Trading intelligence commands
        if (C2SZainCommandPacket.hasControlPermission(player, data)) {
            String storageReply = com.zainai.entity.ai.ZainEconomyManager.tryHandleStorageCommand(
                message, zain, player.serverLevel(), player, data);
            if (storageReply != null && !storageReply.isBlank()) {
                recordTurn(player.getUUID(), "Player", message);
                recordTurn(player.getUUID(), "Zain", storageReply);
                zain.sendChatToOwner(storageReply, zain.getMood(), data.getLanguagePreference());
                return;
            }
            String tradeReply = com.zainai.expansion.ZainTradingManager.tryHandleTradingCommand(
                message, zain, player.serverLevel(), player, data);
            if (tradeReply != null && !tradeReply.isBlank()) {
                recordTurn(player.getUUID(), "Player", message);
                recordTurn(player.getUUID(), "Zain", tradeReply);
                zain.sendChatToOwner(tradeReply, zain.getMood(), data.getLanguagePreference());
                return;
            }
        }

        // Check offline fallback immediately if no API key exists
        if (!GeminiApiKeyProvider.hasKey()) {
            if (!C2SZainCommandPacket.hasControlPermission(player, data)) {
                zain.sendChatToOwner("Only the companion owner can issue physical commands.", zain.getMood(), data.getLanguagePreference());
                return;
            }
            applyOfflineIntent(zain, player, message);
            return;
        }

        boolean canControl = C2SZainCommandPacket.hasControlPermission(player, data);
        // Capture casual shared plans or promises mentioned in chat (owner only)
        if (canControl) {
            com.zainai.entity.ai.ZainLifeManager.tryCapturePromiseFromChat(data, message);
        }
        NaturalCommandParser.SocialIntent socialIntent = NaturalCommandParser.classifySocialIntent(
            message, !data.getPendingPermissionKey().isEmpty());

        // Build live context system instruction + recent chat turns (including Intelligence 4.0 brief)
        String pendingBuild = data.getActiveBuildPlan() != null
            ? data.getActiveBuildPlan().toSummaryLine() : "";
        String strategicBrief = com.zainai.brain.ZainCognitiveEngine.buildStrategicBrief(zain.getUUID(), data);
        String brainKnowledge = com.zainai.entity.ai.ZainCampaignManager.buildCampaignStatus(zain, player.serverLevel(), data)
            + " | " + com.zainai.entity.ai.ZainResourcePlanner.buildStatusSummary(zain)
            + " | " + data.toBrainKnowledgeSummary()
            + " | " + data.getChronicle().buildPromptContextBlock()
            + (strategicBrief.isEmpty() ? "" : " | " + strategicBrief)
            + " | SocialIntent=" + socialIntent.name();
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

        // Execute clear physical commands immediately (owner only) — NEVER auto-execute FUTURE_INTENTION sentences!
        NaturalCommandParser.ParsedIntent immediateIntent = (!canControl || socialIntent == NaturalCommandParser.SocialIntent.FUTURE_INTENTION)
            ? null : NaturalCommandParser.parse(message, true);
        if (immediateIntent != null && isDirectImmediateAction(immediateIntent)) {
            recordTurn(player.getUUID(), "Player", message);
            applyIntentAction(zain, player, immediateIntent);
            if (!isSelfReportingParam(immediateIntent.parameter())) {
                zain.sendChatToOwner(immediateIntent.reply(), zain.getMood(), data.getLanguagePreference());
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
        try {
            VISION_CLIENT.chatAsync(systemPrompt, historyPrompt).thenAccept(reply -> server.execute(() -> {
                try {
                    if (player.hasDisconnected() || !activeZain.isAlive() || activeZain.isRemoved()) {
                        return;
                    }
                    if (reply != null && reply.ok() && !reply.text().isBlank()) {
                        String cleanText = extractAndApplyReactions(activeZain, reply.text());
                        if (canControl) {
                            com.zainai.data.ZainWorldChronicle.ParseResult memRes =
                                com.zainai.data.ZainWorldChronicle.parseAndApplyMemUpdates(cleanText, data, "gemini_confirmed");
                            cleanText = memRes.cleanedText();
                        } else {
                            cleanText = cleanText.replaceAll("(?is)\\[MEM_UPDATE\\].*?\\[/MEM_UPDATE\\]", "").trim();
                        }
                        recordTurn(playerId, "Player", message);
                        recordTurn(playerId, "Zain", cleanText);
                        if (canControl) {
                            activeZain.addFriendship(2);
                        }
                        activeZain.sendChatToOwner(cleanText, activeZain.getMood(), data.getLanguagePreference());
                        if (canControl && socialIntent != NaturalCommandParser.SocialIntent.FUTURE_INTENTION) {
                            NaturalCommandParser.ParsedIntent intent = NaturalCommandParser.parse(message, true);
                            if (intent != null) {
                                applyIntentAction(activeZain, player, intent);
                            }
                        }
                        activeZain.syncSnapshotToOwner();
                    } else {
                        String err = (reply == null || reply.error() == null || reply.error().isBlank())
                            ? "Gemini AI service temporarily unavailable"
                            : reply.error();
                        applyApiFailureFallback(activeZain, player, message, err);
                    }
                } finally {
                    IN_FLIGHT.remove(playerId);
                }
            })).exceptionally(ex -> {
                IN_FLIGHT.remove(playerId);
                return null;
            });
        } catch (Exception ex) {
            IN_FLIGHT.remove(playerId);
            applyApiFailureFallback(activeZain, player, message, "Gemini AI request failed");
        }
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
            || p.startsWith("INDEPENDENT:")
            || p.startsWith("CHAT_VERB:")
            || p.startsWith("PROG_MODE:")
            || p.startsWith("GEAR_MODE:")
            || "ORE_GUIDE".equals(p)
            || "ENCHANT_GEAR".equals(p)
            || "TPA_ACCEPT".equals(p)
            || "TPA_DENY".equals(p)
            || "TPA_CANCEL".equals(p)
            || "TPA_HERE".equals(p)
            || "TPA_TO_ZAIN".equals(p)
            || "WHERE_ARE_YOU".equals(p)
            || "WHAT_ARE_YOU_DOING".equals(p)
            || "WHY_DOING".equals(p)
            || "ADVENTURE_PREP".equals(p)
            || "IMPROVE_HOME".equals(p)
            || "KINGDOM_REPORT".equals(p)
            || "JOURNAL_SUMMARY".equals(p)
            || "PAUSE_AUTONOMY".equals(p)
            || "RESUME_AUTONOMY".equals(p)
            || "RESUME_WORK".equals(p)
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

    /** Shared server-side Zain lookup with respawn-countdown notification (reused by packets). */
    public static ZainEntity resolveZainOrNotifyRespawn(ServerPlayer player) {
        if (player == null) return null;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
        if (zain != null) return zain;
        if (data.isPendingRespawn()) {
            MinecraftServer srv = player.serverLevel().getServer();
            long now = srv != null ? srv.overworld().getGameTime() : player.serverLevel().getGameTime();
            long remTicks = Math.max(0L, data.getRespawnReadyGameTime() - now);
            long remSec = (remTicks + 19L) / 20L;
            player.displayClientMessage(
                net.minecraft.network.chat.Component.literal("§e[Zain] §fRespawning in " + remSec + "s..."),
                false
            );
            return null;
        }
        return ZainEntity.findOrSummon(player.serverLevel(), player);
    }

    private static boolean isSelfReportingParam(String rawParam) {
        String p = rawParam == null ? "" : rawParam;
        return p.startsWith("GIVE:") || p.startsWith("DELIVER:") || p.startsWith("FETCH_CHEST:")
            || "DEPOSIT_CHEST".equals(p) || "EQUIP_GEAR".equals(p)
            || p.startsWith("ATTACK:") || "SET_HOME".equals(p) || "GO_HOME".equals(p)
            || "TPA_ACCEPT".equals(p) || "TPA_DENY".equals(p) || "TPA_CANCEL".equals(p)
            || "TPA_HERE".equals(p) || "TPA_TO_ZAIN".equals(p)
            || "WHERE_ARE_YOU".equals(p) || "WHAT_ARE_YOU_DOING".equals(p) || "WHY_DOING".equals(p)
            || "ADVENTURE_PREP".equals(p) || "IMPROVE_HOME".equals(p) || "KINGDOM_REPORT".equals(p)
            || "JOURNAL_SUMMARY".equals(p) || "PAUSE_AUTONOMY".equals(p) || "RESUME_AUTONOMY".equals(p);
    }

    private static boolean tryRunLocalIntent(ZainEntity zain, ServerPlayer player, String message) {
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        NaturalCommandParser.SocialIntent social = NaturalCommandParser.classifySocialIntent(
            message, !data.getPendingPermissionKey().isEmpty());
        if (social == NaturalCommandParser.SocialIntent.FUTURE_INTENTION) {
            com.zainai.entity.ai.ZainLifeManager.tryCapturePromiseFromChat(data, message);
            com.zainai.brain.ZainCognitiveEngine.rememberShortTerm(zain.getUUID(), "Future plan noted: " + message);
            zain.sendLocalizedToOwner(
                "Samajh gaya! Ye future plan yaad rakh liya — jab bolo tab shuru karenge.",
                "Got it! Saved that as a future plan — tell me whenever you're ready to start.",
                "سمجھ گیا! یہ مستقبل کا منصوبہ یاد رکھ لیا — جب کہو گے شروع کریں گے۔",
                ZainMood.CURIOUS
            );
            return true;
        }
        NaturalCommandParser.ParsedIntent intent = NaturalCommandParser.parse(message, false);
        if (intent == null) return false;
        applyIntentAction(zain, player, intent);
        if (!isSelfReportingParam(intent.parameter())) {
            zain.sendChatToOwner(intent.reply(), zain.getMood(), data.getLanguagePreference());
        }
        zain.syncSnapshotToOwner();
        return true;
    }

    private static void applyOfflineIntent(ZainEntity zain, ServerPlayer player, String message) {
        if (tryRunLocalIntent(zain, player, message)) return;
        zain.sendLocalizedToOwner(
            "Commands try karo: follow me, stay here, give me wood, collect 20 oak logs, attack zombie, protect me, open inv, go home — ya Z -> Key tab mein Gemini key daalo.",
            "Try: follow me, stay here, give me wood, collect 20 oak logs, attack zombie, protect me, open inv, go home — or add your Gemini API key in Z -> Key tab.",
            "کمانڈز آزمائیں: follow me, stay here, give me wood, open inv — یا Z دبا کر Key ٹیب میں Gemini کی ڈالیں۔",
            zain.getMood()
        );
    }

    private static void applyApiFailureFallback(ZainEntity zain, ServerPlayer player, String message, String reason) {
        if (tryRunLocalIntent(zain, player, message)) return;
        String safeReason = reason == null ? "AI service temporarily unavailable" : reason.trim();
        if (safeReason.length() > 140) safeReason = safeReason.substring(0, 140) + "...";
        zain.sendLocalizedToOwner(
            "AI abhi respond nahi kar raha (" + safeReason + "). Local commands abhi bhi kaam karte hain (follow me, mine iron, stay here).",
            "AI is temporarily unavailable (" + safeReason + "). Local commands still work (follow me, mine iron, stay here).",
            "AI ابھی جواب نہیں دے رہا (" + safeReason + ")۔ لوکل کمانڈز ابھی بھی کام کرتی ہیں۔",
            zain.getMood()
        );
    }

    /** Shared server-side parsed-intent executor reused by the in-game Dashboard Command Centre. */
    public static boolean executeParsedIntent(ZainEntity zain, ServerPlayer player, NaturalCommandParser.ParsedIntent intent) {
        if (zain == null || player == null || intent == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        if (!C2SZainCommandPacket.hasControlPermission(player, data)) return false;
        applyIntentAction(zain, player, intent);
        return true;
    }

    private static void applyIntentAction(ZainEntity zain, ServerPlayer player, NaturalCommandParser.ParsedIntent intent) {
        String p = intent.parameter() == null ? "" : intent.parameter();
        boolean isSettingToggle = p.startsWith("INDEPENDENT:") || p.startsWith("CHAT_VERB:")
            || p.startsWith("PROG_MODE:") || p.startsWith("GEAR_MODE:") || "ORE_GUIDE".equals(p);
        if (!isSettingToggle) {
            zain.markOwnerCommandActive(1200L);
        }
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        if (p.startsWith("INDEPENDENT:")) {
            boolean turnOn = p.endsWith(":ON");
            if (turnOn) {
                com.zainai.entity.ai.ZainIndependentPlanner.startIndependentMode(zain, player.serverLevel(), data, player);
            } else {
                com.zainai.entity.ai.ZainIndependentPlanner.stopIndependentMode(zain, player.serverLevel(), data, true);
            }
            return;
        }
        if (p.startsWith("CHAT_VERB:")) {
            data.setChatVerbosity(p.substring("CHAT_VERB:".length()).trim());
            return;
        }
        if (p.startsWith("PROG_MODE:")) {
            data.setProgressionMode(p.substring("PROG_MODE:".length()).trim());
            return;
        }
        if (p.startsWith("GEAR_MODE:")) {
            data.setGearShareMode(p.substring("GEAR_MODE:".length()).trim());
            return;
        }
        if ("ORE_GUIDE".equals(p)) {
            String guide = com.zainai.entity.ai.ZainMiningPlanner.getAllOreDepthsGuide();
            player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                "§b[Zain Ores 1.20.1] §f" + guide), false);
            return;
        }
        if ("ENCHANT_GEAR".equals(p)) {
            zain.requestEnchantAndRepair();
            return;
        }
        if ("TPA_ACCEPT".equals(p)) {
            com.zainai.entity.ai.ZainTpaManager.acceptPending(player);
            return;
        }
        if ("TPA_DENY".equals(p)) {
            if (!com.zainai.entity.ai.ZainTpaManager.denyOrCancelPending(player, false)) {
                player.displayClientMessage(net.minecraft.network.chat.Component.literal("§e[Zain] §fNo pending TPA request."), false);
            }
            return;
        }
        if ("TPA_CANCEL".equals(p)) {
            if (!com.zainai.entity.ai.ZainTpaManager.denyOrCancelPending(player, true)) {
                player.displayClientMessage(net.minecraft.network.chat.Component.literal("§e[Zain] §fNo pending TPA request."), false);
            }
            return;
        }
        if ("TPA_HERE".equals(p)) {
            com.zainai.entity.ai.ZainTpaManager.requestZainToPlayer(player, false);
            return;
        }
        if ("TPA_TO_ZAIN".equals(p)) {
            com.zainai.entity.ai.ZainTpaManager.requestPlayerToZain(player);
            return;
        }
        if ("WHERE_ARE_YOU".equals(p)) {
            String zDim = zain.level().dimension().location().toString();
            String pDim = player.level().dimension().location().toString();
            String dimLabel = ZainEntity.formatDimensionName(zDim);
            String posStr = zain.blockPosition().toShortString();
            if (zDim.equals(pDim)) {
                int dist = (int) Math.round(zain.distanceTo(player));
                zain.sendLocalizedToOwner(
                    "Main " + posStr + " [" + dimLabel + "] par hoon — tumse " + dist + "m door!",
                    "I'm at " + posStr + " [" + dimLabel + "] — " + dist + "m away from you!",
                    "میں " + posStr + " [" + dimLabel + "] پر ہوں — آپ سے " + dist + " میٹر دور۔",
                    zain.getMood()
                );
            } else {
                zain.sendLocalizedToOwner(
                    "Main abhi " + dimLabel + " mein hoon (" + posStr + "). Agar chaho to /zain tpa likh kar bula lo!",
                    "I'm in " + dimLabel + " at " + posStr + ". Use /zain tpa if you want me to request a teleport!",
                    "میں ابھی " + dimLabel + " میں ہوں (" + posStr + ")۔",
                    zain.getMood()
                );
            }
            return;
        }
        if ("WHAT_ARE_YOU_DOING".equals(p)) {
            String task = zain.getCurrentTask();
            String state = zain.getZainState().getLabel();
            String safeTask = (task == null || task.isBlank()) ? state : task;
            zain.sendLocalizedToOwner(
                "Abhi (" + state + "): " + safeTask + " | HP: " + Math.round(zain.getHealth()) + "/" + Math.round(zain.getMaxHealth()),
                "Right now (" + state + "): " + safeTask + " | HP: " + Math.round(zain.getHealth()) + "/" + Math.round(zain.getMaxHealth()),
                "ابھی (" + state + "): " + safeTask,
                zain.getMood()
            );
            return;
        }
        if ("WHY_DOING".equals(p)) {
            String explanation = com.zainai.entity.ai.ZainDecisionCycle.buildExplanation(zain, data);
            String brainCtx = com.zainai.brain.ZainBrainCore.buildPromptContext(data);
            zain.sendLocalizedToOwner(
                "Plan: " + explanation + " | " + brainCtx,
                "Plan: " + explanation + " | " + brainCtx,
                "منصوبہ: " + explanation,
                zain.getMood()
            );
            return;
        }
        if ("ADVENTURE_PREP".equals(p)) {
            int food = com.zainai.entity.ai.ZainResourcePlanner.countAllFood(zain.getBackpack());
            int armor = com.zainai.entity.ai.ZainResourcePlanner.getArmorDefenseTotal(zain);
            int torches = com.zainai.entity.ai.ZainResourcePlanner.countTorches(zain.getBackpack());
            data.addJournalEntry(new com.zainai.brain.ZainBrainCore.JournalEntry(
                com.zainai.brain.ZainBrainCore.JournalType.OWNER_ADVENTURE,
                "Preparing for adventure with " + player.getGameProfile().getName(),
                player.serverLevel().dimension().location().toString(),
                zain.blockPosition(),
                com.zainai.entity.ai.ZainCampaignManager.getWorldDay(player.serverLevel())));
            zain.sendLocalizedToOwner(
                "Ready! Food: " + food + ", Armor: " + armor + ", Torches: " + torches + " — check kar ke chaltay hain.",
                "Ready! Food: " + food + ", Armor: " + armor + ", Torches: " + torches + " — gear checked!",
                "تیار ہوں! کھانا: " + food + "، آرمر: " + armor + "، مشعلیں: " + torches,
                com.zainai.entity.ZainMood.CHEERFUL
            );
            return;
        }
        if ("IMPROVE_HOME".equals(p)) {
            String homeInfo = com.zainai.brain.ZainBrainCore.getPersonalHomeStatus(zain, player.serverLevel(), data);
            String shortage = com.zainai.brain.ZainBrainCore.analyzeResourceShortage(zain, player.serverLevel(), data,
                com.zainai.brain.ZainBrainCore.getEffectiveProfile(data));
            com.zainai.brain.ZainBrainCore.createOrReuseTask(
                data, "Improve home storage room and lighting", 58, "wood, cobblestone, torches, chests",
                "BUILDING", player.serverLevel().dimension().location().toString(),
                data.getPersonalHomePos() != null ? data.getPersonalHomePos() : zain.blockPosition(),
                4, "easy", "storage", "home_upgrade", true,
                com.zainai.entity.ai.ZainCampaignManager.getWorldDay(player.serverLevel()));
            zain.sendLocalizedToOwner(
                "Theek hai! Pehle materials check karta hoon (low: " + shortage + "). " + homeInfo,
                "Sure! Checking materials first (low: " + shortage + "). " + homeInfo,
                "ٹھیک ہے! پہلے سامان چیک کرتا ہوں (کمی: " + shortage + ")۔",
                com.zainai.entity.ZainMood.FOCUSED
            );
            return;
        }
        if ("KINGDOM_REPORT".equals(p)) {
            String report = com.zainai.brain.ZainBrainCore.buildKingdomSummary(zain, player.serverLevel(), data);
            zain.sendChatToOwner(report, zain.getMood(), data.getLanguagePreference());
            return;
        }
        if ("JOURNAL_SUMMARY".equals(p)) {
            String summary = com.zainai.brain.ZainBrainCore.buildJournalSummary(data, null, 5);
            zain.sendChatToOwner(summary, zain.getMood(), data.getLanguagePreference());
            return;
        }
        if ("PAUSE_AUTONOMY".equals(p)) {
            com.zainai.brain.ZainUnifiedBrainEngine.handleOwnerPause(zain, player.serverLevel(), data, "Paused by owner command");
            zain.sendLocalizedToOwner(
                "Unified Brain autonomous tasks pause kar diye — jab chaho resume bolo.",
                "Paused all autonomous Unified Brain activities until you resume.",
                "تمام خودکار سرگرمیاں روک دی گئیں۔",
                com.zainai.entity.ZainMood.CAUTIOUS
            );
            return;
        }
        if ("RESUME_AUTONOMY".equals(p)) {
            zain.setAutonomous(true);
            com.zainai.brain.ZainUnifiedBrainEngine.handleOwnerResume(zain, player.serverLevel(), data, player);
            zain.sendLocalizedToOwner(
                "Unified Brain autonomous tasks dubara shuru kar diye!",
                "Resumed Unified Brain autonomous activities!",
                "خودکار سرگرمیاں دوبارہ شروع کر دیں!",
                com.zainai.entity.ZainMood.CHEERFUL
            );
            return;
        }
        if ("RESUME_WORK".equals(p)) {
            zain.setAutonomous(true);
            if (zain.getZainState() == com.zainai.entity.ZainState.STAY) {
                zain.setZainState(com.zainai.entity.ZainState.EXPLORE);
            }
            zain.setCurrentTask("Finishing active work");
            return;
        }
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

