package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.MemoryEntry;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEmote;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;
import java.util.UUID;

/**
 * Safe, bidirectional TPA (Teleport Request) system between players and Zain.
 *
 * <p>Supports both directions with owner permission checks, anti-spam cooldowns, expiration timers,
 * strict destination safety validation (solid floor, clear headroom, no lava/fire/cactus/suffocation/protected builds),
 * cross-dimension arrival, and seamless task/navigation resumption.</p>
 */
public final class ZainTpaManager {
    public static final String DIR_PLAYER_TO_ZAIN = "PLAYER_TO_ZAIN";
    public static final String DIR_ZAIN_TO_PLAYER = "ZAIN_TO_PLAYER";

    private ZainTpaManager() {}

    /**
     * Checks whether {@code player} is allowed to send/manage TPA requests with Zain.
     */
    public static boolean isAuthorized(ServerPlayer player, ZainSavedData data) {
        if (player == null) return false;
        MinecraftServer server = player.serverLevel().getServer();
        if (server != null && server.getPlayerCount() <= 1) return true;
        if (data.getOwnerUuid() == null || data.getOwnerUuid().equals(player.getUUID())) return true;
        if (player.hasPermissions(2)) return true;
        return ZainConfig.COMMON.allowNonOwnerTpa.get();
    }

    public static boolean isEnabled(ZainSavedData data) {
        return ZainConfig.COMMON.enableTpaSystem.get() && data.isTpaEnabled();
    }

    public static boolean hasActivePending(ZainSavedData data) {
        if (data.getPendingTpaDirection().isEmpty()) return false;
        return System.currentTimeMillis() < data.getPendingTpaExpiresMs();
    }

    /**
     * Periodic check called once per second from {@code ZainLifecycleEvents.onServerTick}.
     * Expires stale TPA requests cleanly and notifies the requester.
     */
    public static void tick(MinecraftServer server) {
        if (server == null) return;
        ServerLevel overworld = server.overworld();
        ZainSavedData data = ZainSavedData.get(overworld);
        String dir = data.getPendingTpaDirection();
        if (dir.isEmpty()) return;

        long now = System.currentTimeMillis();
        if (now >= data.getPendingTpaExpiresMs()) {
            UUID reqId = data.getPendingTpaRequesterUuid();
            data.clearPendingTpa();
            if (reqId != null) {
                ServerPlayer player = server.getPlayerList().getPlayer(reqId);
                if (player != null) {
                    player.displayClientMessage(
                        Component.literal("§e[Zain] §fTPA request expired."),
                        false
                    );
                }
            }
        }
    }

    /**
     * Clears any pending TPA belonging to a player who disconnected.
     */
    public static void onPlayerLoggedOut(ServerLevel level, UUID playerId) {
        if (level == null || playerId == null) return;
        ZainSavedData data = ZainSavedData.get(level);
        if (playerId.equals(data.getPendingTpaRequesterUuid())) {
            data.clearPendingTpa();
        }
    }

    /**
     * Clears any pending TPA when the player switches dimensions unexpectedly to avoid stale coords.
     */
    public static void onPlayerChangedDimension(ServerLevel level, ServerPlayer player) {
        if (level == null || player == null) return;
        ZainSavedData data = ZainSavedData.get(level);
        data.updateLastKnownOwnerLocation(player.blockPosition(), level.dimension().location().toString());
        if (player.getUUID().equals(data.getPendingTpaRequesterUuid())) {
            data.clearPendingTpa();
        }
    }

    /**
     * Direction 1: Player requests to teleport TO Zain ({@code /tpa Zain}).
     */
    public static boolean requestPlayerToZain(ServerPlayer player) {
        if (player == null) return false;
        ServerLevel sl = player.serverLevel();
        ZainSavedData data = ZainSavedData.get(sl);

        if (!isEnabled(data)) {
            player.displayClientMessage(Component.literal("§e[Zain] §fTPA system is currently OFF. Enable with /zain tpa on"), false);
            return false;
        }
        if (!isAuthorized(player, data)) {
            player.displayClientMessage(Component.literal("§c[Zain] §fOnly Zain's owner (or ops) can use TPA requests."), false);
            return false;
        }
        ZainEntity zain = ZainEntity.findExisting(sl);
        if (zain == null || !zain.isAlive() || data.isPendingRespawn()) {
            player.displayClientMessage(Component.literal("§c[Zain] §fZain is not currently active in a loaded chunk."), false);
            return false;
        }

        long now = System.currentTimeMillis();
        long cooldownMs = ZainConfig.COMMON.tpaCooldownSeconds.get() * 1000L;
        if (hasActivePending(data)) {
            player.displayClientMessage(Component.literal("§e[Zain] §fA TPA request is already pending. Use /zain accept, /zain deny, or /zain tpcancel."), false);
            return false;
        }
        if (now - data.getLastOwnerTpaRequestMs() < cooldownMs) {
            long waitSec = Math.max(1L, (cooldownMs - (now - data.getLastOwnerTpaRequestMs()) + 999L) / 1000L);
            player.displayClientMessage(Component.literal("§e[Zain] §fTPA cooldown active — wait " + waitSec + "s."), false);
            return false;
        }

        long timeoutMs = ZainConfig.COMMON.tpaRequestTimeoutSeconds.get() * 1000L;
        String zDim = zain.level().dimension().location().toString();
        data.setLastOwnerTpaRequestMs(now);
        data.setPendingTpa(DIR_PLAYER_TO_ZAIN, player.getUUID(), player.getGameProfile().getName(),
            zDim, zain.blockPosition(), now + timeoutMs);

        if (shouldAutoAccept(sl, data)) {
            player.displayClientMessage(Component.literal("§a[Zain] §fAuto-accepted your TPA request — teleporting safely to Zain!"), false);
            return acceptPending(player);
        }

        int distInfo = player.level().dimension().equals(zain.level().dimension())
            ? (int) Math.round(zain.distanceTo(player)) : -1;
        String distText = distInfo >= 0 ? distInfo + "m away" : "in " + ZainEntity.formatDimensionName(zDim);
        player.displayClientMessage(
            Component.literal("§b[Zain] §fRequest received: teleport you to Zain (" + distText + "). Type §a/zain accept §for §c/zain deny §f(" + ZainConfig.COMMON.tpaRequestTimeoutSeconds.get() + "s)."),
            false
        );
        return true;
    }

    /**
     * Direction 2: Player requests Zain to teleport TO them ({@code /tpahere Zain}, {@code /zain come}, {@code /zain tpa}, {@code /zain requesttp}).
     */
    public static boolean requestZainToPlayer(ServerPlayer player, boolean fromAutoTrigger) {
        if (player == null) return false;
        ServerLevel sl = player.serverLevel();
        ZainSavedData data = ZainSavedData.get(sl);

        if (!isEnabled(data)) {
            if (!fromAutoTrigger) {
                player.displayClientMessage(Component.literal("§e[Zain] §fTPA system is currently OFF. Enable with /zain tpa on"), false);
            }
            return false;
        }
        if (!isAuthorized(player, data)) {
            if (!fromAutoTrigger) {
                player.displayClientMessage(Component.literal("§c[Zain] §fOnly Zain's owner (or ops) can use TPA requests."), false);
            }
            return false;
        }
        ZainEntity zain = ZainEntity.findExisting(sl);
        if (zain == null || !zain.isAlive() || data.isPendingRespawn()) {
            if (!fromAutoTrigger) {
                player.displayClientMessage(Component.literal("§c[Zain] §fZain is not currently active in a loaded chunk."), false);
            }
            return false;
        }

        long now = System.currentTimeMillis();
        long cooldownMs = ZainConfig.COMMON.tpaCooldownSeconds.get() * 1000L;
        if (hasActivePending(data)) {
            if (!fromAutoTrigger) {
                player.displayClientMessage(Component.literal("§e[Zain] §fA TPA request is already pending. Use /zain accept, /zain deny, or /zain tpcancel."), false);
            }
            return false;
        }
        long lastTs = fromAutoTrigger ? Math.max(data.getLastZainAutoTpaMs(), data.getLastZainTpaRequestMs()) : data.getLastZainTpaRequestMs();
        if (now - lastTs < cooldownMs) {
            if (!fromAutoTrigger) {
                long waitSec = Math.max(1L, (cooldownMs - (now - lastTs) + 999L) / 1000L);
                player.displayClientMessage(Component.literal("§e[Zain] §fTPA cooldown active — wait " + waitSec + "s."), false);
            }
            return false;
        }

        long timeoutMs = ZainConfig.COMMON.tpaRequestTimeoutSeconds.get() * 1000L;
        String pDim = sl.dimension().location().toString();
        data.setLastZainTpaRequestMs(now);
        if (fromAutoTrigger) data.setLastZainAutoTpaMs(now);
        data.setPendingTpa(DIR_ZAIN_TO_PLAYER, player.getUUID(), player.getGameProfile().getName(),
            pDim, player.blockPosition(), now + timeoutMs);

        if (shouldAutoAccept(sl, data)) {
            player.displayClientMessage(Component.literal("§a[Zain] §fAuto-accepted TPA — teleporting safely to you!"), false);
            return acceptPending(player);
        }

        boolean sameDim = player.level().dimension().equals(zain.level().dimension());
        int dist = sameDim ? (int) Math.round(zain.distanceTo(player)) : -1;
        String prompt = fromAutoTrigger
            ? (sameDim
                ? "I am too far away (" + dist + "m). Can I teleport to you? §a/zain accept §for §c/zain deny"
                : "We are in different dimensions! Can I teleport to you? §a/zain accept §for §c/zain deny")
            : "Requesting permission to teleport to you" + (sameDim ? " (" + dist + "m away)" : " (cross-dimension)")
                + ". §a/zain accept §for §c/zain deny §f(" + ZainConfig.COMMON.tpaRequestTimeoutSeconds.get() + "s)";
        player.displayClientMessage(Component.literal("§b[Zain] §f" + prompt), false);
        return true;
    }

    /**
     * Called by {@link ZainFollowPlayerGoal} only when Zain is genuinely too far away or blocked after
     * legitimate navigation/escape attempts. Never spams and never teleports silently.
     */
    public static void maybeRequestAutoTpa(ZainEntity zain, ServerLevel ownerLevel, ServerPlayer owner, double dist, boolean navBlocked) {
        if (zain == null || ownerLevel == null || owner == null) return;
        ZainSavedData data = ZainSavedData.get(ownerLevel);
        if (!isEnabled(data) || hasActivePending(data)) return;

        int autoDist = ZainConfig.COMMON.autoRequestTpaDistance.get();
        int critDist = ZainConfig.COMMON.criticalDistanceBlocks.get();
        boolean diffDim = !zain.level().dimension().equals(ownerLevel.dimension());
        boolean farOrBlocked = diffDim || dist >= critDist || (navBlocked && dist >= Math.max(24, autoDist));
        if (!farOrBlocked) return;

        long now = System.currentTimeMillis();
        long minInterval = Math.max(ZainConfig.COMMON.tpaCooldownSeconds.get() * 1000L, 45_000L);
        if (now - data.getLastZainAutoTpaMs() < minInterval) return;

        requestZainToPlayer(owner, true);
    }

    /**
     * Accepts the currently pending TPA request and performs a strict safety-validated teleport.
     */
    public static boolean acceptPending(ServerPlayer player) {
        if (player == null) return false;
        ServerLevel sl = player.serverLevel();
        MinecraftServer server = sl.getServer();
        ZainSavedData data = ZainSavedData.get(sl);

        if (!hasActivePending(data)) {
            data.clearPendingTpa();
            player.displayClientMessage(Component.literal("§e[Zain] §fNo pending TPA request to accept."), false);
            return false;
        }
        if (!isAuthorized(player, data)) {
            player.displayClientMessage(Component.literal("§c[Zain] §fYou are not authorized to accept this TPA request."), false);
            return false;
        }

        String dir = data.getPendingTpaDirection();
        ZainEntity zain = ZainEntity.findExisting(sl);
        if (zain == null || !zain.isAlive() || data.isPendingRespawn()) {
            data.clearPendingTpa();
            player.displayClientMessage(Component.literal("§c[Zain] §fZain is no longer active — TPA cancelled."), false);
            return false;
        }

        if (DIR_PLAYER_TO_ZAIN.equals(dir)) {
            ServerLevel targetLevel = resolveLevel(server, zain.level().dimension().location().toString(), sl);
            BlockPos safe = findSafeTeleportPos(targetLevel, zain.blockPosition(), 6, data, player.blockPosition());
            if (safe == null) {
                data.clearPendingTpa();
                player.displayClientMessage(Component.literal("§c[Zain] §fUnsafe destination near Zain (hazards/no headroom/protected block). TPA cancelled for safety."), false);
                return false;
            }
            player.teleportTo(targetLevel, safe.getX() + 0.5D, safe.getY(), safe.getZ() + 0.5D, player.getYRot(), player.getXRot());
            targetLevel.playSound(null, safe, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.6F, 1.1F);
            data.clearPendingTpa();
            data.updateLastKnownOwnerLocation(safe, targetLevel.dimension().location().toString());
            player.displayClientMessage(Component.literal("§a[Zain] §fSafely teleported you to Zain at " + safe.toShortString() + "!"), false);
            zain.syncSnapshotToOwner();
            return true;
        }

        if (DIR_ZAIN_TO_PLAYER.equals(dir)) {
            ServerLevel targetLevel = player.serverLevel();
            BlockPos safe = findSafeTeleportPos(targetLevel, player.blockPosition(), 6, data, player.blockPosition());
            if (safe == null) {
                data.clearPendingTpa();
                player.displayClientMessage(Component.literal("§c[Zain] §fCould not find a safe landing spot beside you (lava/no headroom/void). Move to solid ground and retry."), false);
                return false;
            }
            // Save previous state/task so we can resume gracefully after arrival
            ZainState prevState = zain.getZainState();
            String prevTask = zain.getCurrentTask();
            data.saveTpaPreTask(prevState.name(), prevTask);

            zain.getNavigation().stop();
            zain.teleportTo(targetLevel, safe.getX() + 0.5D, safe.getY(), safe.getZ() + 0.5D,
                Set.of(), player.getYRot(), 0.0F);
            zain.setOwner(player);
            zain.setFallDistance(0.0F);
            zain.clearPendingTpaAfterArrival(targetLevel, data, prevState, prevTask);
            targetLevel.playSound(null, safe, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.6F, 1.0F);
            data.clearPendingTpa();
            data.updateLastKnownOwnerLocation(player.blockPosition(), targetLevel.dimension().location().toString());
            data.addMemory(MemoryEntry.Category.ADVENTURE,
                "Teleported safely via TPA to " + player.getGameProfile().getName() + " at " + safe.toShortString());
            zain.triggerEmote(ZainEmote.WAVE);
            zain.setMood(ZainMood.CHEERFUL);
            player.displayClientMessage(
                Component.literal("§a[Zain] §fArrived safely at " + safe.toShortString() + " — ready!"),
                false
            );
            zain.syncSnapshotToOwner();
            ZainTabListManager.syncAll(server, true);
            return true;
        }

        data.clearPendingTpa();
        return false;
    }

    /**
     * Denies or cancels the active pending TPA request.
     */
    public static boolean denyOrCancelPending(ServerPlayer player, boolean isCancel) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        if (!hasActivePending(data)) {
            data.clearPendingTpa();
            return false;
        }
        if (!isAuthorized(player, data)) {
            player.displayClientMessage(Component.literal("§c[Zain] §fYou are not authorized to cancel this TPA request."), false);
            return true;
        }
        data.clearPendingTpa();
        player.displayClientMessage(
            Component.literal(isCancel ? "§e[Zain] §fTPA request cancelled." : "§e[Zain] §fTPA request denied."),
            false
        );
        return true;
    }

    /**
     * Finds a strictly safe landing coordinate near {@code center} within {@code radius}:
     * loaded chunk, in world bounds, solid non-hazard floor, 2 blocks clear headroom,
     * no lava/fire/cactus/suffocation/powder snow, and avoids protected builds unless player stands right there.
     */
    public static BlockPos findSafeTeleportPos(ServerLevel level, BlockPos center, int radius, ZainSavedData data, BlockPos allowInsideNearPos) {
        if (level == null || center == null) return null;
        String dimId = level.dimension().location().toString();
        int r = Math.max(2, Math.min(10, radius));

        // Prefer spots 2-3 blocks away first so entity does not spawn directly inside the player
        for (int ring = 1; ring <= r; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    for (int dy = 2; dy >= -4; dy--) {
                        BlockPos cand = center.offset(dx, dy, dz);
                        if (isSafeLandingSpot(level, cand, dimId, data, allowInsideNearPos)) {
                            return cand.immutable();
                        }
                    }
                }
            }
        }
        // Last fallback: exact center if standing on valid solid ground
        if (isSafeLandingSpot(level, center, dimId, data, allowInsideNearPos)) {
            return center.immutable();
        }
        return null;
    }

    public static boolean isSafeLandingSpot(ServerLevel level, BlockPos feet, String dimId, ZainSavedData data, BlockPos allowInsideNearPos) {
        if (!level.isInWorldBounds(feet) || !level.isInWorldBounds(feet.above()) || !level.isInWorldBounds(feet.below())) {
            return false;
        }
        if (!level.hasChunkAt(feet)) return false;

        BlockPos below = feet.below();
        BlockState floor = level.getBlockState(below);
        BlockState body = level.getBlockState(feet);
        BlockState head = level.getBlockState(feet.above());

        // Floor must be solid & non-hazardous
        if (floor.getCollisionShape(level, below).isEmpty()) return false;
        if (isHazardBlock(floor)) return false;
        if (!floor.getFluidState().isEmpty()) return false;

        // Body & headroom must be open and non-hazardous
        if (!body.getCollisionShape(level, feet).isEmpty()) return false;
        if (!head.getCollisionShape(level, feet.above()).isEmpty()) return false;
        if (isHazardBlock(body) || isHazardBlock(head)) return false;
        if (!body.getFluidState().isEmpty() || !head.getFluidState().isEmpty()) return false;

        // Avoid placing directly inside a protected structure unless the owner is literally standing there
        if (data != null && data.isProtectedBlock(dimId, feet)) {
            if (allowInsideNearPos == null || feet.distSqr(allowInsideNearPos) > 9.0D) {
                return false;
            }
        }

        // Prevent spawning on a tiny 1-block overhang directly over deep lava/void
        int lavaBelow = 0;
        for (int i = 1; i <= 3; i++) {
            BlockState chk = level.getBlockState(below.below(i));
            if (chk.is(Blocks.LAVA) || chk.is(Blocks.FIRE) || chk.is(Blocks.SOUL_FIRE)) {
                lavaBelow++;
            }
        }
        return lavaBelow == 0 || floor.isSolidRender(level, below);
    }

    private static boolean isHazardBlock(BlockState state) {
        return state.is(Blocks.LAVA)
            || state.is(Blocks.FIRE)
            || state.is(Blocks.SOUL_FIRE)
            || state.is(Blocks.MAGMA_BLOCK)
            || state.is(Blocks.CACTUS)
            || state.is(Blocks.CAMPFIRE)
            || state.is(Blocks.SOUL_CAMPFIRE)
            || state.is(Blocks.WITHER_ROSE)
            || state.is(Blocks.SWEET_BERRY_BUSH)
            || state.is(Blocks.POWDER_SNOW);
    }

    private static boolean shouldAutoAccept(ServerLevel level, ZainSavedData data) {
        MinecraftServer server = level.getServer();
        if (server == null || server.getPlayerCount() > 1) return false;
        return ZainConfig.COMMON.autoAcceptSingleplayerTpa.get() || data.isAutoAcceptTpa();
    }

    private static ServerLevel resolveLevel(MinecraftServer server, String dimId, ServerLevel fallback) {
        if (server == null || dimId == null || dimId.isBlank()) return fallback;
        try {
            ResourceLocation rl = new ResourceLocation(dimId);
            ResourceKey<Level> key = ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, rl);
            ServerLevel found = server.getLevel(key);
            return found != null ? found : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    public static String buildStatusSummary(ServerLevel level) {
        ZainSavedData data = ZainSavedData.get(level);
        boolean active = hasActivePending(data);
        String pendingText = active
            ? data.getPendingTpaDirection() + " (" + Math.max(1L, (data.getPendingTpaExpiresMs() - System.currentTimeMillis() + 999L) / 1000L) + "s left)"
            : "none";
        return "TPA: " + (isEnabled(data) ? "ON" : "OFF")
            + " | AutoAccept(SP): " + ((ZainConfig.COMMON.autoAcceptSingleplayerTpa.get() || data.isAutoAcceptTpa()) ? "ON" : "OFF")
            + " | Pending: " + pendingText
            + " | Cooldown: " + ZainConfig.COMMON.tpaCooldownSeconds.get() + "s"
            + " | AutoDist: " + ZainConfig.COMMON.autoRequestTpaDistance.get() + "m"
            + " | " + ZainTabListManager.buildStatusSummary(level);
    }
}
