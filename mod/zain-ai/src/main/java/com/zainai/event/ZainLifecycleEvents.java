package com.zainai.event;

import com.zainai.ZainAiMod;
import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEmote;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Automatic world join, single-instance companion identity guard, and survival death respawn scheduler.
 * Ensures Zain automatically joins on world load without summoning, never duplicates on reconnect
 * or dimension change, and safely respawns after the configured recovery period.
 */
@Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID)
public final class ZainLifecycleEvents {
    private static final Map<UUID, Integer> PENDING_JOIN_TICKS = new ConcurrentHashMap<>();
    private static int respawnCheckTicker = 0;

    private ZainLifecycleEvents() {}

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        // Wait 20 ticks so world chunks and player position are fully loaded before auto-join check
        PENDING_JOIN_TICKS.put(player.getUUID(), 20);
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() != null) {
            PENDING_JOIN_TICKS.remove(event.getEntity().getUUID());
        }
    }

    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ZainEntity existing = ZainEntity.findExisting(player.serverLevel());
        if (existing != null && existing.isAlive()) {
            existing.setOwner(player);
            existing.syncSnapshotToOwner();
        }
    }

    /**
     * Hard anti-duplicate guard: if a second ZainEntity ever enters any dimension while
     * the canonical living companion already exists, discard the duplicate immediately.
     */
    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getLevel() instanceof ServerLevel sl)) return;
        if (!(event.getEntity() instanceof ZainEntity incoming)) return;

        ZainSavedData data = ZainSavedData.get(sl);
        UUID canonical = data.getCompanionUuid();
        if (canonical == null) {
            data.setCompanionUuid(incoming.getUUID());
            return;
        }
        if (canonical.equals(incoming.getUUID())) {
            return;
        }

        // Check if the canonical companion is currently alive anywhere in the server
        ZainEntity existing = ZainEntity.findByUuidAcrossLevels(sl.getServer(), canonical);
        if (existing != null && existing.isAlive() && existing != incoming) {
            ZainAiMod.LOGGER.warn("Prevented duplicate Zain entity {} (canonical {} is active)",
                incoming.getUUID(), canonical);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;

        // 1. Process delayed auto-join checks after player login (thread-safe; never mutates immutable Entry via setValue)
        if (!PENDING_JOIN_TICKS.isEmpty()) {
            List<UUID> readyPlayers = new ArrayList<>();
            for (UUID playerId : new ArrayList<>(PENDING_JOIN_TICKS.keySet())) {
                boolean[] expired = { false };
                PENDING_JOIN_TICKS.computeIfPresent(playerId, (id, currentTicks) -> {
                    int remaining = currentTicks - 1;
                    if (remaining > 0) {
                        return remaining;
                    }
                    expired[0] = true;
                    return null; // atomically removes the completed entry
                });
                if (expired[0]) {
                    readyPlayers.add(playerId);
                }
            }
            // Execute auto-join outside the ConcurrentHashMap update phase
            for (UUID playerId : readyPlayers) {
                ServerPlayer player = server.getPlayerList().getPlayer(playerId);
                if (player != null) {
                    handleAutoJoinForPlayer(player);
                }
            }
        }

        // 2. Check pending survival respawn once per second (20 ticks)
        if (++respawnCheckTicker < 20) return;
        respawnCheckTicker = 0;

        ServerLevel overworld = server.overworld();
        ZainSavedData data = ZainSavedData.get(overworld);
        if (!data.isPendingRespawn()) return;
        if (!ZainConfig.COMMON.autoRespawnOnDeath.get()) return;

        // Guard: never double-spawn if Zain somehow already returned or loaded
        ZainEntity already = ZainEntity.findExisting(overworld);
        if (already != null && already.isAlive()) {
            data.clearPendingRespawn();
            return;
        }

        long nowGameTime = overworld.getGameTime();
        if (nowGameTime < data.getRespawnReadyGameTime()) return;

        ServerPlayer owner = findOnlineOwner(server, data);
        if (owner == null) return; // Wait until owner is online so spawn chunk is loaded

        ServerLevel ownerLevel = owner.serverLevel();
        BlockPos dimHome = data.getHome(ownerLevel.dimension().location().toString());
        BlockPos owHome = data.getHome("minecraft:overworld");
        ServerLevel targetLevel;
        BlockPos anchor;
        if (dimHome != null && ownerLevel.hasChunkAt(dimHome)) {
            targetLevel = ownerLevel;
            anchor = dimHome;
        } else if (owHome != null && overworld.hasChunkAt(owHome)) {
            targetLevel = overworld;
            anchor = owHome;
        } else {
            targetLevel = ownerLevel;
            anchor = owner.blockPosition();
        }

        ZainEntity respawned = ZainEntity.spawnAtSafeLocation(targetLevel, owner, anchor, true);
        if (respawned != null) {
            data.clearPendingRespawn();
            respawned.setZainState(ZainState.FOLLOW);
            respawned.setMood(ZainMood.CHEERFUL);
            respawned.triggerEmote(ZainEmote.WAVE);
            respawned.setCurrentTask("Respawned & ready");
            boolean keptItems = ZainConfig.COMMON.keepInventoryOnDeath.get();
            respawned.sendLocalizedToOwner(
                keptItems
                    ? "Main respawn ho gaya dost! Mera saman aur yaadein safe hain."
                    : "Main respawn ho gaya dost! Yaadein safe hain — agar koi gear gira ho to wapas utha lein.",
                keptItems
                    ? "I'm back! My memories and backed-up gear are safe."
                    : "I'm back! All my memories are intact — let's recover any dropped gear!",
                "میں واپس آ گیا دوست! میری یادیں محفوظ ہیں۔",
                ZainMood.CHEERFUL
            );
            respawned.syncSnapshotToOwner();
        }
    }

    private static void handleAutoJoinForPlayer(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        ZainSavedData data = ZainSavedData.get(level);

        // If owner hasn't been claimed yet, link first player as owner
        if (data.getOwnerUuid() == null) {
            data.setOwnerUuid(player.getUUID());
        } else if (!data.getOwnerUuid().equals(player.getUUID())) {
            // Do not hijack companion ownership in multiplayer
            return;
        }

        // Reuse existing living companion — never duplicate!
        ZainEntity existing = ZainEntity.findExisting(level);
        if (existing != null && existing.isAlive()) {
            existing.setOwner(player);
            data.setHasJoinedWorldOnce(true);
            existing.syncSnapshotToOwner();
            return;
        }

        // Respect ongoing death recovery period
        if (data.isPendingRespawn()) {
            long secsLeft = Math.max(1L, (data.getRespawnReadyGameTime() - level.getServer().overworld().getGameTime()) / 20L);
            player.displayClientMessage(
                net.minecraft.network.chat.Component.literal("§e[Zain] §fRecovering from defeat... respawning in " + secsLeft + "s."),
                false
            );
            return;
        }

        if (!ZainConfig.COMMON.autoJoinOnWorldLoad.get()) return;

        ZainEntity spawned = ZainEntity.spawnAtSafeLocation(level, player, player.blockPosition(), data.hasJoinedWorldOnce());
        if (spawned != null) {
            boolean firstEver = !data.hasJoinedWorldOnce();
            data.setHasJoinedWorldOnce(true);
            spawned.setZainState(ZainState.FOLLOW);
            spawned.triggerEmote(ZainEmote.WAVE);
            if (firstEver) {
                spawned.sendLocalizedToOwner(
                    "Assalam-o-Alaikum dost! Main Zain hoon — ab se tumhara survival partner! Normal chat ya V se baat karo, Shift+Right-Click se mera bag dekho.",
                    "Hey friend! I'm Zain, your survival partner! Talk in normal chat or hold V for voice, and Shift+Right-Click me to inspect my inventory.",
                    "السلام علیکم دوست! میں زین ہوں، تمہارا سروائیول پارٹنر!",
                    ZainMood.CHEERFUL
                );
            } else {
                spawned.sendLocalizedToOwner(
                    "Wapas aa gaya dost! Chalo adventure continue karte hain.",
                    "Back in the world with you! Ready to continue our adventure.",
                    "واپس آ گیا دوست! چلو ایڈونچر جاری رکھیں۔",
                    ZainMood.CHEERFUL
                );
            }
            spawned.syncSnapshotToOwner();
        }
    }

    private static ServerPlayer findOnlineOwner(MinecraftServer server, ZainSavedData data) {
        UUID ownerId = data.getOwnerUuid();
        if (ownerId != null) {
            ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
            if (owner != null) return owner;
        }
        return server.getPlayerList().getPlayers().isEmpty() ? null : server.getPlayerList().getPlayers().get(0);
    }
}
