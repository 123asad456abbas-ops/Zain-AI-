package com.zainai.event;

import com.zainai.ZainAiMod;
import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEmote;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import com.zainai.entity.ai.ZainProgressionHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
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
        com.zainai.area.AreaTaskController.syncToPlayer(player);
        com.zainai.entity.ai.ZainTabListManager.syncToPlayer(player);
        ZainSavedData loginData = ZainSavedData.get(player.serverLevel());
        loginData.updateLastKnownOwnerLocation(
            player.blockPosition(), player.level().dimension().location().toString());
        com.zainai.data.ZainWorldChronicle chronicle = loginData.getChronicle();
        com.zainai.data.ZainWorldChronicle.WorldIdentity id = chronicle.getIdentity();
        boolean isOwnerLogin = loginData.getOwnerUuid() == null || loginData.getOwnerUuid().equals(player.getUUID());
        boolean identityChanged = false;
        if (isOwnerLogin) {
            if ("unknown".equals(id.ownerName)) {
                id.ownerName = player.getGameProfile().getName();
                identityChanged = true;
            }
            if ("unknown".equals(id.preferredLanguage) && loginData.getLanguagePreference() != null && !loginData.getLanguagePreference().isBlank()) {
                id.preferredLanguage = loginData.getLanguagePreference();
                identityChanged = true;
            }
            if ("unknown".equals(id.gameMode)) {
                id.gameMode = player.gameMode.getGameModeForPlayer().getName();
                identityChanged = true;
            }
            if ("unknown".equals(id.difficulty)) {
                id.difficulty = player.serverLevel().getDifficulty().getKey();
                identityChanged = true;
            }
            if ("unknown".equals(id.worldName) && player.serverLevel().getServer() != null) {
                id.worldName = player.serverLevel().getServer().getWorldData().getLevelName();
                identityChanged = true;
            }
            if ("unknown".equals(id.worldSeed)) {
                id.worldSeed = String.valueOf(player.serverLevel().getSeed());
                identityChanged = true;
            }
        }
        if (identityChanged) {
            loginData.setDirty();
        }
        if (!chronicle.getMilestones().isEmpty() || !chronicle.getSessions().isEmpty()) {
            long worldDay = com.zainai.entity.ai.ZainCampaignManager.getWorldDay(player.serverLevel());
            String dimId = player.level().dimension().location().toString();
            String recap = chronicle.buildSessionStartRecap(worldDay, dimId);
            player.displayClientMessage(net.minecraft.network.chat.Component.literal("§b[Zain] §f" + recap), false);
        }
    }

    @SubscribeEvent
    public static void onLeftClickBlock(net.minecraftforge.event.entity.player.PlayerInteractEvent.LeftClickBlock event) {
        if (event.getEntity() == null) return;
        if (event.getItemStack().getItem() != com.zainai.registry.ModItems.BUILDER_WAND.get()) return;
        event.setCanceled(true);
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof ServerPlayer sp) {
            BlockPos clicked = event.getPos().immutable();
            String dim = event.getLevel().dimension().location().toString();
            com.zainai.area.AreaSelection sel = com.zainai.area.AreaTaskController.setPos1(sp, dim, clicked);
            if (sel != null) {
                com.zainai.area.AreaTaskController.sendSelectionFeedback(sp, sel, "Position 1", clicked);
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() != null) {
            UUID id = event.getEntity().getUUID();
            PENDING_JOIN_TICKS.remove(id);
            com.zainai.area.AreaTaskController.clearPlayerTransientState(id);
            com.zainai.entity.ai.ZainTabListManager.onPlayerLoggedOut(id);
            if (event.getEntity() instanceof ServerPlayer sp) {
                com.zainai.entity.ai.ZainTpaManager.onPlayerLoggedOut(sp.serverLevel(), id);
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopping(net.minecraftforge.event.server.ServerStoppingEvent event) {
        if (event.getServer() != null) {
            com.zainai.entity.ai.ZainTabListManager.removeFromAll(event.getServer());
        }
        com.zainai.entity.ai.ZainTabListManager.resetSessionState();
        com.zainai.brain.ZainCognitiveEngine.resetSessionState();
        com.zainai.brain.ZainUnifiedBrainEngine.resetSessionState();
        com.zainai.expansion.ZainBaseDefenseManager.resetSessionState();
    }

    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ZainEntity existing = ZainEntity.findExisting(player.serverLevel());
        if (existing != null && existing.isAlive()) {
            existing.setOwner(player);
            existing.syncSnapshotToOwner();
        }
        com.zainai.entity.ai.ZainTabListManager.syncToPlayer(player);
    }

    /**
     * Tracks REAL verified boss defeats (Ender Dragon / Wither) — never faked or simulated via chat.
     */
    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity() == null || event.getEntity().level().isClientSide()) return;
        if (!(event.getEntity().level() instanceof ServerLevel sl)) return;

        // Track owner player's death coordinates so the XP-bar locator dot guides recovery
        if (event.getEntity() instanceof ServerPlayer deadPlayer) {
            ZainSavedData data = ZainSavedData.get(sl);
            if (data.getOwnerUuid() == null || data.getOwnerUuid().equals(deadPlayer.getUUID())) {
                BlockPos dPos = deadPlayer.blockPosition();
                String dimId = sl.dimension().location().toString();
                data.recordOwnerDeath(dPos, dimId);
                long dDay = com.zainai.entity.ai.ZainCampaignManager.getWorldDay(sl);
                String dCause = event.getSource() != null ? event.getSource().getMsgId() : "unknown";
                data.getChronicle().appendDeathRecord(
                    deadPlayer.getGameProfile().getName(),
                    dDay,
                    dimId,
                    dPos.toShortString(),
                    dCause,
                    "unknown",
                    com.zainai.data.ZainWorldChronicle.RecoveryStatus.UNRESOLVED,
                    "Check waypoint before attempting recovery"
                );
                data.addMemory(com.zainai.data.MemoryEntry.Category.ADVENTURE,
                    "Owner fell at " + dPos.toShortString() + " [" + ZainEntity.formatDimensionName(dimId) + "]");
                deadPlayer.displayClientMessage(
                    net.minecraft.network.chat.Component.literal(
                        "§c[Zain] §fDeath waypoint saved at " + dPos.toShortString()
                            + " [" + ZainEntity.formatDimensionName(dimId) + "] — red dot on XP bar! (/zain death clear)"
                    ),
                    false
                );
                ZainEntity zain = ZainEntity.findExisting(sl);
                if (zain != null && zain.isAlive()) {
                    zain.syncSnapshotToOwner();
                }
            }
            return;
        }

        if (event.getEntity() instanceof ZainEntity deadZain) {
            ZainSavedData zData = ZainSavedData.get(sl);
            long zDay = com.zainai.entity.ai.ZainCampaignManager.getWorldDay(sl);
            String zDim = sl.dimension().location().toString();
            String zCause = event.getSource() != null ? event.getSource().getMsgId() : "unknown";
            boolean kept = ZainConfig.COMMON.keepInventoryOnDeath.get();
            zData.getChronicle().appendDeathRecord(
                "Zain",
                zDay,
                zDim,
                deadZain.blockPosition().toShortString(),
                zCause,
                kept ? "none (keepInventoryOnDeath=true)" : "unknown",
                kept
                    ? com.zainai.data.ZainWorldChronicle.RecoveryStatus.RECOVERED
                    : com.zainai.data.ZainWorldChronicle.RecoveryStatus.UNRESOLVED,
                kept ? "Gear preserved by backup" : "Recover dropped items at death coordinates"
            );
            zData.setDirty();
            com.zainai.brain.ZainCognitiveEngine.releaseActionLease(deadZain.getUUID(), null, sl.getGameTime(), "companion defeated");
            com.zainai.brain.ZainCognitiveEngine.flushToSavedData(zData);
            com.zainai.brain.ZainCognitiveEngine.clearEntityState(deadZain.getUUID());
            com.zainai.brain.ZainUnifiedBrainEngine.clearEntityState(deadZain.getUUID());
            return;
        }

        if (!(event.getEntity() instanceof EnderDragon) && !(event.getEntity() instanceof WitherBoss)) return;
        ZainSavedData data = ZainSavedData.get(sl);
        ZainEntity zain = ZainEntity.findExisting(sl);
        ServerPlayer owner = findOnlineOwner(sl.getServer(), data);
        ZainProgressionHelper.recordVerifiedBossDefeat(sl, data, event.getEntity(), zain, owner);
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
            com.zainai.brain.ZainCognitiveEngine.onDimensionChanged(incoming.getUUID(), sl.dimension().location().toString());
            com.zainai.brain.ZainUnifiedBrainEngine.onDimensionChanged(incoming.getUUID(), sl.dimension().location().toString());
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
        com.zainai.entity.ai.ZainTabListManager.tick(server);
        com.zainai.entity.ai.ZainTpaManager.tick(server);

        // Auto-clear owner death waypoint when player returns near it & grant milestone advancements
        ServerPlayer onlineOwner = findOnlineOwner(server, data);
        if (onlineOwner != null) {
            if (data.isOwnerDeathPending() && data.getOwnerDeathPos() != null) {
                String playerDim = onlineOwner.level().dimension().location().toString();
                if (playerDim.equals(data.getOwnerDeathDimension())
                    && onlineOwner.blockPosition().distSqr(data.getOwnerDeathPos()) <= 5.0 * 5.0) {
                    data.clearOwnerDeathWaypoint();
                    onlineOwner.displayClientMessage(
                        net.minecraft.network.chat.Component.literal("§a[Zain] §fReached your death point — red waypoint cleared!"),
                        false
                    );
                    ZainEntity active = ZainEntity.findExisting(onlineOwner.serverLevel());
                    if (active != null && active.isAlive()) {
                        active.syncSnapshotToOwner();
                    }
                }
            }
            if (data.hasJoinedWorldOnce()) {
                ZainProgressionHelper.grantAdvancement(onlineOwner, "root");
            }
            if (data.getFriendship() >= 95) {
                ZainProgressionHelper.grantAdvancement(onlineOwner, "best_friends");
            }
            if (data.getStructuresBuiltCount() >= 1) {
                ZainProgressionHelper.grantAdvancement(onlineOwner, "first_build");
            }
            if (com.zainai.entity.ai.ZainCampaignManager.getWorldDay(overworld) >= 100L) {
                ZainProgressionHelper.grantAdvancement(onlineOwner, "day_100");
            }
        }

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
            com.zainai.brain.ZainUnifiedBrainEngine.onEntityRespawn(respawned, targetLevel, data);
            respawned.setZainState(ZainState.FOLLOW);
            respawned.setMood(ZainMood.CHEERFUL);
            respawned.triggerEmote(ZainEmote.WAVE);
            respawned.setCurrentTask("Respawned & ready");
            boolean keptItems = ZainConfig.COMMON.keepInventoryOnDeath.get();
            boolean hasRecovery = !keptItems && ZainConfig.COMMON.deathRecoveryReminder.get()
                && data.isRecoveryPending() && data.getLastDeathPos() != null;
            String recSuffix = hasRecovery
                ? " Recovery: " + data.getLastDeathPos().toShortString() + " [" + ZainEntity.formatDimensionName(data.getLastDeathDimension()) + "]"
                : "";
            respawned.sendLocalizedToOwner(
                keptItems
                    ? "Main respawn ho gaya dost! Mera saman aur yaadein safe hain."
                    : "Main respawn ho gaya dost! Yaadein safe hain — agar koi gear gira ho to wapas utha lein." + recSuffix,
                keptItems
                    ? "I'm back! My memories and backed-up gear are safe."
                    : "I'm back! All my memories are intact — let's recover any dropped gear!" + recSuffix,
                "میں واپس آ گیا دوست! میری یادیں محفوظ ہیں۔" + recSuffix,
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
            com.zainai.area.AreaTaskController.syncToPlayer(player);
            com.zainai.entity.ai.ZainTabListManager.syncToPlayer(player);
            return;
        }

        // Respect ongoing death recovery period
        if (data.isPendingRespawn()) {
            long nowTicks = level.getServer() != null ? level.getServer().overworld().getGameTime() : level.getGameTime();
            long secsLeft = Math.max(1L, (data.getRespawnReadyGameTime() - nowTicks) / 20L);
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
            spawned.announcePlayerStyleJoin(level, player, firstEver);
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
