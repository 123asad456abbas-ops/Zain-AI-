package com.zainai.entity.ai;

import com.zainai.ZainAiMod;
import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import io.netty.buffer.Unpooled;
import net.minecraft.ChatFormatting;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Synchronizes Zain's companion identity in the Minecraft TAB player list safely on Forge 1.20.1.
 *
 * <p><b>Architecture note:</b> {@link ZainEntity} extends {@code PathfinderMob}, NOT {@code ServerPlayer}.
 * Injecting a fake {@code ServerPlayer} with a dummy Netty connection into {@code PlayerList} risks
 * packet/dimension-transfer crashes, mod conflicts, and unintended player-permission side effects on
 * Forge 1.20.1 dedicated servers. This manager instead sends standard
 * {@link ClientboundPlayerInfoUpdatePacket} / {@link ClientboundPlayerInfoRemovePacket} packets using
 * one persistent deterministic UUID stored in {@link ZainSavedData} so Zain appears cleanly in TAB
 * with zero duplicates, live health display, and proper online/offline lifecycle updates.</p>
 *
 * <p><b>Honest limitation:</b> This is a synchronized companion TAB-list entry, NOT an authenticated
 * Mojang account or real networked {@code ServerPlayer}.</p>
 */
public final class ZainTabListManager {
    private static final Set<UUID> VIEWERS_WITH_ENTRY = ConcurrentHashMap.newKeySet();
    private static volatile String lastDisplaySignature = "";
    private static volatile UUID lastRegisteredTabUuid = null;
    private static volatile boolean lastKnownOnline = false;
    private static int refreshTicker = 0;

    private ZainTabListManager() {}

    /**
     * Resolves the single consistent TAB identity UUID stored in world persistence.
     */
    public static UUID getTabUuid(ServerLevel level) {
        return ZainSavedData.get(level).getOrCreateZainTabUuid();
    }

    /**
     * Resolves the configured, sanitized TAB username (1-16 chars, matching Minecraft username rules).
     */
    public static String getConfiguredTabName(ZainSavedData data) {
        String cfg = ZainConfig.COMMON.tabDisplayName.get();
        String safe = ZainSavedData.sanitizeTabName(cfg);
        if (!safe.equals(data.getZainDisplayName())) {
            data.setZainDisplayName(safe);
        }
        return safe;
    }

    /**
     * Ensures a single player receives the current TAB state when logging in, respawning, or changing dimensions.
     */
    public static void syncToPlayer(ServerPlayer player) {
        if (player == null || player.hasDisconnected()) return;
        ServerLevel level = player.serverLevel();
        MinecraftServer server = level.getServer();
        if (server == null) return;

        ZainSavedData data = ZainSavedData.get(level);
        UUID tabUuid = data.getOrCreateZainTabUuid();
        lastRegisteredTabUuid = tabUuid;

        if (!ZainConfig.COMMON.enableTabListEntry.get()) {
            sendRemove(player, tabUuid);
            VIEWERS_WITH_ENTRY.remove(player.getUUID());
            return;
        }

        ZainEntity zain = ZainEntity.findExisting(level);
        if (zain == null || !zain.isAlive() || data.isPendingRespawn()) {
            sendRemove(player, tabUuid);
            VIEWERS_WITH_ENTRY.remove(player.getUUID());
            return;
        }

        // Remove any previous mismatched UUID entry before re-adding to guarantee zero duplicates
        String name = getConfiguredTabName(data);
        Component displayName = buildDisplayName(name, zain);
        sendAddOrRefresh(player, tabUuid, name, displayName);
        VIEWERS_WITH_ENTRY.add(player.getUUID());
        lastKnownOnline = true;
    }

    /**
     * Broadcasts Zain's current online presence and optional HP tag to all online players.
     * Throttled by signature comparison so no unnecessary network traffic is emitted.
     */
    public static void syncAll(MinecraftServer server, boolean forceAdd) {
        if (server == null) return;
        ServerLevel overworld = server.overworld();
        ZainSavedData data = ZainSavedData.get(overworld);
        UUID tabUuid = data.getOrCreateZainTabUuid();

        if (!ZainConfig.COMMON.enableTabListEntry.get()) {
            if (lastKnownOnline || !VIEWERS_WITH_ENTRY.isEmpty()) {
                removeFromAll(server, tabUuid);
            }
            return;
        }

        ZainEntity zain = ZainEntity.findExisting(overworld);
        if (zain == null || !zain.isAlive() || data.isPendingRespawn()) {
            if (lastKnownOnline || !VIEWERS_WITH_ENTRY.isEmpty()) {
                removeFromAll(server, tabUuid);
            }
            return;
        }

        // If UUID ever changed (unlikely), cleanly clear old entry first
        if (lastRegisteredTabUuid != null && !lastRegisteredTabUuid.equals(tabUuid)) {
            removeFromAll(server, lastRegisteredTabUuid);
        }
        lastRegisteredTabUuid = tabUuid;

        String name = getConfiguredTabName(data);
        Component displayName = buildDisplayName(name, zain);
        String sig = name + "|" + displayName.getString();
        boolean needsDisplayUpdate = forceAdd || !lastKnownOnline || !sig.equals(lastDisplaySignature);

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player == null || player.hasDisconnected()) continue;
            boolean alreadyAdded = VIEWERS_WITH_ENTRY.contains(player.getUUID());
            if (!alreadyAdded || forceAdd || !lastKnownOnline) {
                sendAddOrRefresh(player, tabUuid, name, displayName);
                VIEWERS_WITH_ENTRY.add(player.getUUID());
            } else if (needsDisplayUpdate) {
                sendDisplayNameUpdate(player, tabUuid, displayName);
            }
        }

        lastDisplaySignature = sig;
        lastKnownOnline = true;
    }

    /**
     * Periodic once-per-second tick called from {@code ZainLifecycleEvents.onServerTick}.
     */
    public static void tick(MinecraftServer server) {
        if (server == null) return;
        // Refresh at most every 2 seconds (caller already runs once per second)
        if (++refreshTicker < 2) return;
        refreshTicker = 0;
        syncAll(server, false);
    }

    /**
     * Removes Zain's TAB entry from all online players (death, unload, shutdown, or config disable).
     */
    public static void removeFromAll(MinecraftServer server) {
        if (server == null) return;
        UUID tabUuid = lastRegisteredTabUuid;
        if (tabUuid == null) {
            tabUuid = ZainSavedData.get(server.overworld()).getOrCreateZainTabUuid();
        }
        removeFromAll(server, tabUuid);
    }

    public static void removeFromAll(MinecraftServer server, UUID tabUuid) {
        if (server != null && tabUuid != null) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player != null && !player.hasDisconnected()) {
                    sendRemove(player, tabUuid);
                }
            }
        }
        VIEWERS_WITH_ENTRY.clear();
        lastDisplaySignature = "";
        lastKnownOnline = false;
    }

    /**
     * Clears per-player viewer cache when a player disconnects to prevent memory leaks.
     */
    public static void onPlayerLoggedOut(UUID playerId) {
        if (playerId != null) {
            VIEWERS_WITH_ENTRY.remove(playerId);
        }
    }

    /**
     * Clears all static tracking state on server shutdown.
     */
    public static void resetSessionState() {
        VIEWERS_WITH_ENTRY.clear();
        lastDisplaySignature = "";
        lastRegisteredTabUuid = null;
        lastKnownOnline = false;
        refreshTicker = 0;
    }

    public static String buildStatusSummary(ServerLevel level) {
        ZainSavedData data = ZainSavedData.get(level);
        boolean enabled = ZainConfig.COMMON.enableTabListEntry.get();
        String name = getConfiguredTabName(data);
        UUID uuid = data.getOrCreateZainTabUuid();
        ZainEntity zain = ZainEntity.findExisting(level);
        String status = (zain != null && zain.isAlive() && !data.isPendingRespawn()) ? "ONLINE" : "OFFLINE";
        return "TAB Identity: " + name + " | Status: " + status
            + " | Listed: " + (enabled ? "YES" : "NO")
            + " | UUID: " + uuid.toString().substring(0, 8) + "...";
    }

    private static Component buildDisplayName(String baseName, ZainEntity zain) {
        if (ZainConfig.COMMON.showHealthInTab.get()) {
            int hp = Math.max(0, Math.round(zain.getHealth()));
            int maxHp = Math.max(1, Math.round(zain.getMaxHealth()));
            ChatFormatting hpColor = hp <= maxHp / 3 ? ChatFormatting.RED
                : hp <= (maxHp * 2) / 3 ? ChatFormatting.YELLOW : ChatFormatting.GREEN;
            return Component.literal(baseName)
                .withStyle(ChatFormatting.AQUA)
                .append(Component.literal(" [" + hp + "HP]").withStyle(hpColor));
        }
        return Component.literal(baseName).withStyle(ChatFormatting.AQUA);
    }

    /**
     * Constructs a vanilla MC 1.20.1 {@link ClientboundPlayerInfoUpdatePacket} cleanly via
     * {@link FriendlyByteBuf} with zero fake {@code ServerPlayer} objects or reflection.
     *
     * <p>Omits {@code INITIALIZE_CHAT} and sends an empty property count (0) for {@code ADD_PLAYER},
     * matching Minecraft 1.20.1 (protocol 763) wire decoding exactly.</p>
     */
    private static void sendAddOrRefresh(ServerPlayer player, UUID tabUuid, String name, Component displayName) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            EnumSet<ClientboundPlayerInfoUpdatePacket.Action> actions = EnumSet.of(
                ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LATENCY,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME
            );
            buf.writeEnumSet(actions, ClientboundPlayerInfoUpdatePacket.Action.class);
            buf.writeVarInt(1); // single companion entry
            buf.writeUUID(tabUuid);
            // EnumSet iterates strictly in Action declaration order:
            // ADD_PLAYER -> (INITIALIZE_CHAT skipped) -> UPDATE_GAME_MODE -> UPDATE_LISTED -> UPDATE_LATENCY -> UPDATE_DISPLAY_NAME
            buf.writeUtf(name, 16);
            buf.writeVarInt(0); // empty GameProfile PropertyMap
            buf.writeVarInt(GameType.SURVIVAL.getId());
            buf.writeBoolean(true); // listed in TAB
            buf.writeVarInt(0); // local companion latency (0ms)
            buf.writeNullable(displayName, FriendlyByteBuf::writeComponent);

            ClientboundPlayerInfoUpdatePacket packet = new ClientboundPlayerInfoUpdatePacket(buf);
            player.connection.send(packet);
        } catch (Exception ex) {
            ZainAiMod.LOGGER.warn("Failed to send Zain TAB add/refresh packet to {}: {}",
                player.getGameProfile().getName(), ex.getMessage());
        } finally {
            buf.release();
        }
    }

    private static void sendDisplayNameUpdate(ServerPlayer player, UUID tabUuid, Component displayName) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            EnumSet<ClientboundPlayerInfoUpdatePacket.Action> actions = EnumSet.of(
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME
            );
            buf.writeEnumSet(actions, ClientboundPlayerInfoUpdatePacket.Action.class);
            buf.writeVarInt(1);
            buf.writeUUID(tabUuid);
            buf.writeNullable(displayName, FriendlyByteBuf::writeComponent);

            ClientboundPlayerInfoUpdatePacket packet = new ClientboundPlayerInfoUpdatePacket(buf);
            player.connection.send(packet);
        } catch (Exception ex) {
            ZainAiMod.LOGGER.debug("Failed to send Zain TAB display name update to {}: {}",
                player.getGameProfile().getName(), ex.getMessage());
        } finally {
            buf.release();
        }
    }

    private static void sendRemove(ServerPlayer player, UUID tabUuid) {
        try {
            player.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(tabUuid)));
        } catch (Exception ex) {
            ZainAiMod.LOGGER.debug("Failed to send Zain TAB remove packet to {}: {}",
                player.getGameProfile().getName(), ex.getMessage());
        }
    }
}
