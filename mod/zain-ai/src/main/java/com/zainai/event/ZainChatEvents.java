package com.zainai.event;

import com.zainai.ZainAiMod;
import com.zainai.ai.NaturalCommandParser;
import com.zainai.entity.ZainEntity;
import com.zainai.network.C2SZainChatPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Connects normal Minecraft chat directly to Zain so players NEVER need to open
 * a separate overlay to talk, ask questions, or give commands.
 * Includes duplicate-message debounce, infinite-loop protection, and smart reply filtering.
 */
@Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID)
public final class ZainChatEvents {
    private static final Map<UUID, LastChat> RECENT = new ConcurrentHashMap<>();
    private static final long DUPLICATE_DEBOUNCE_MS = 1200L;

    private record LastChat(String text, long timeMs) {}

    private ZainChatEvents() {}

    @SubscribeEvent
    public static void onPlayerLoggedOut(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() != null) {
            UUID id = event.getEntity().getUUID();
            RECENT.remove(id);
            C2SZainChatPacket.clearPlayerSession(id);
        }
    }

    @SubscribeEvent
    public static void onServerChat(ServerChatEvent event) {
        ServerPlayer player = event.getPlayer();
        if (player == null) return;
        String raw = event.getRawText();
        if (raw == null) return;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return;

        // Prevent command interception & infinite chat feedback loops
        if (trimmed.startsWith("/") || trimmed.startsWith("[Zain]") || trimmed.startsWith("§a[Zain]")) {
            return;
        }

        // Ignore duplicate spam bursts
        long now = System.currentTimeMillis();
        LastChat prev = RECENT.get(player.getUUID());
        if (prev != null && prev.text().equalsIgnoreCase(trimmed) && (now - prev.timeMs()) < DUPLICATE_DEBOUNCE_MS) {
            return;
        }
        RECENT.put(player.getUUID(), new LastChat(trimmed, now));

        // Only auto-reply if Zain is present in this world (or tell player respawn countdown)
        ZainEntity existing = ZainEntity.findExisting(player.serverLevel());
        if (existing == null) {
            com.zainai.data.ZainSavedData data = com.zainai.data.ZainSavedData.get(player.serverLevel());
            if (data.isPendingRespawn()) {
                long remTicks = Math.max(0L, data.getRespawnReadyGameTime() - player.serverLevel().getServer().overworld().getGameTime());
                long remSec = (remTicks + 19L) / 20L;
                player.displayClientMessage(
                    net.minecraft.network.chat.Component.literal("§e[Zain] §fRespawning in " + remSec + "s..."),
                    false
                );
            }
            return;
        }

        // Handle Builder Wand area commands & task controls instantly (offline-safe, zero AI delay)
        if (com.zainai.area.AreaTaskController.handleChatOrCommand(player, trimmed)) {
            return;
        }

        // Instant local handling of pending approval/rejection & future-intention detection (offline-safe!)
        com.zainai.data.ZainSavedData chatData = com.zainai.data.ZainSavedData.get(player.serverLevel());
        boolean hasPending = !chatData.getPendingPermissionKey().isEmpty();
        NaturalCommandParser.SocialIntent social = NaturalCommandParser.classifySocialIntent(trimmed, hasPending);
        if (hasPending) {
            if (social == NaturalCommandParser.SocialIntent.APPROVAL) {
                com.zainai.entity.ai.ZainProgressionHelper.approvePending(existing, player, chatData);
                return;
            }
            if (social == NaturalCommandParser.SocialIntent.REJECTION) {
                com.zainai.entity.ai.ZainProgressionHelper.denyPending(existing, chatData);
                return;
            }
        }
        if (social == NaturalCommandParser.SocialIntent.FUTURE_INTENTION) {
            com.zainai.entity.ai.ZainLifeManager.tryCapturePromiseFromChat(chatData, trimmed);
            com.zainai.brain.ZainCognitiveEngine.rememberShortTerm(existing.getUUID(), "Future plan noted: " + trimmed);
        }

        if (!shouldZainRespond(player, existing, trimmed)) {
            return;
        }

        // Forward asynchronously through the shared chat/brain pipeline (never blocks server tick)
        C2SZainChatPacket.processPlayerMessage(player, trimmed);
    }

    private static final java.util.Set<String> NOISE_TOKENS = java.util.Set.of(
        "k", "ok", "okay", "lol", "gg", "brb", "afk", "thx", "ty", "haha", "hehe", "hmm", "hm"
    );

    private static boolean shouldZainRespond(ServerPlayer player, ZainEntity zain, String message) {
        String lower = message.toLowerCase();

        // Always respond when directly named
        if (lower.contains("zain") || lower.contains("زین")) {
            return true;
        }

        // Always respond to clear gameplay commands
        if (NaturalCommandParser.parse(message, true) != null) {
            return true;
        }

        // Always respond to questions near Zain or in single-player
        boolean isSinglePlayer = player.serverLevel().getServer().getPlayerCount() <= 1;
        if (isSinglePlayer) {
            if (message.length() < 2) return false;
            if (NOISE_TOKENS.contains(lower.replaceAll("[!.?,]+$", ""))) return false;
            return true;
        }

        // In multiplayer/LAN, reply only when asking a question near Zain
        return message.contains("?") && zain.distanceTo(player) <= 24.0F;
    }
}
