package com.zainai.expansion;

import com.zainai.brain.ZainBrainCore;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ai.ZainCampaignManager;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Expansion 3.0 — Honest Death Recovery & Item Retrieval Manager.
 * Respects vanilla 5-minute (6000 tick) item despawn rules, loaded-chunk checks,
 * dimension matching, and keep-inventory flags. NEVER conjures or duplicates items.
 */
public final class ZainDeathRecoveryManager {
    private static final long VANILLA_DESPAWN_TICKS = 6000L; // 5 minutes loaded

    public static final class DeathRecord {
        public boolean active = false;
        public BlockPos pos = null;
        public String dimensionId = "minecraft:overworld";
        public String cause = "unknown";
        public boolean itemsDropped = false;
        public long deathGameTime = 0L;
        public long deathDay = 1L;
        public String statusNote = "";

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putBoolean("Active", active);
            if (pos != null) t.putLong("Pos", pos.asLong());
            t.putString("Dim", dimensionId == null ? "minecraft:overworld" : dimensionId);
            t.putString("Cause", cause == null ? "unknown" : cause);
            t.putBoolean("Dropped", itemsDropped);
            t.putLong("GameTime", deathGameTime);
            t.putLong("Day", deathDay);
            t.putString("Note", statusNote == null ? "" : statusNote);
            return t;
        }

        public static DeathRecord fromTag(CompoundTag t) {
            DeathRecord r = new DeathRecord();
            if (t == null) return r;
            r.active = t.getBoolean("Active");
            if (t.contains("Pos")) r.pos = BlockPos.of(t.getLong("Pos"));
            r.dimensionId = t.contains("Dim") ? t.getString("Dim") : "minecraft:overworld";
            r.cause = t.contains("Cause") ? t.getString("Cause") : "unknown";
            r.itemsDropped = t.getBoolean("Dropped");
            r.deathGameTime = t.getLong("GameTime");
            r.deathDay = Math.max(1L, t.getLong("Day"));
            r.statusNote = t.getString("Note");
            return r;
        }
    }

    private ZainDeathRecoveryManager() {}

    public static void recordDetailedDeath(ServerLevel sl, ZainSavedData data, BlockPos pos, String cause, boolean dropped) {
        DeathRecord r = data.getDetailedDeathRecord();
        r.active = true;
        r.pos = pos == null ? null : pos.immutable();
        r.dimensionId = sl.dimension().location().toString();
        r.cause = cause == null || cause.isBlank() ? "unknown" : cause;
        r.itemsDropped = dropped;
        r.deathGameTime = sl.getGameTime();
        r.deathDay = ZainCampaignManager.getWorldDay(sl);
        r.statusNote = dropped ? "Items dropped (check loaded chunk & 5m despawn window)" : "Items retained via config/keep-inventory";
        data.setDirty();
        ZainBrainCore.pauseActiveTask(data, "Died (" + r.cause + ")");
        data.addJournalEntry(new ZainBrainCore.JournalEntry(
            ZainBrainCore.JournalType.SURVIVAL,
            "Died to " + r.cause + " (" + (dropped ? "items dropped" : "items kept") + ")",
            r.dimensionId, r.pos, r.deathDay));
    }

    public static String buildRecoveryReport(ServerLevel sl, ZainSavedData data) {
        DeathRecord r = data.getDetailedDeathRecord();
        if (!r.active || r.pos == null) return "Death Recovery: no active recovery site recorded.";
        String curDim = sl.dimension().location().toString();
        boolean sameDim = curDim.equals(r.dimensionId);
        boolean chunkLoaded = sameDim && sl.hasChunkAt(r.pos);
        long elapsed = sameDim ? Math.max(0L, sl.getGameTime() - r.deathGameTime) : -1L;
        String despawnInfo = !r.itemsDropped ? "Items retained (not dropped)"
            : (elapsed < 0 ? "Different dimension (despawn timer pauses when unloaded)"
            : (elapsed >= VANILLA_DESPAWN_TICKS ? "WARNING: >5 min elapsed if chunk stayed loaded — items may have despawned"
            : "~" + ((VANILLA_DESPAWN_TICKS - elapsed) / 20L) + "s left if chunk stayed loaded"));
        return String.format(
            "=== DEATH RECOVERY === Day %d | Cause: %s | Pos: %s (%s) | ChunkLoaded: %s | %s | Note: %s",
            r.deathDay, r.cause, r.pos.toShortString(), ZainBrainCore.shortDim(r.dimensionId),
            chunkLoaded ? "YES" : "NO", despawnInfo, r.statusNote
        );
    }

    /** Attempts legitimate pickup ONLY of real ItemEntities actually present at the loaded death site. */
    public static String attemptSafeRecovery(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        DeathRecord r = data.getDetailedDeathRecord();
        if (!r.active || r.pos == null) return "No active death recovery site.";
        if (!r.itemsDropped) {
            r.active = false;
            data.setDirty();
            return "Items were retained on death — nothing dropped to recover.";
        }
        String curDim = sl.dimension().location().toString();
        if (!curDim.equals(r.dimensionId)) {
            return "Recovery blocked: death site is in " + ZainBrainCore.shortDim(r.dimensionId) + ". Travel there first.";
        }
        if (zain == null) return "Recovery blocked: Zain is not currently active.";
        if (!sl.hasChunkAt(r.pos)) {
            return "Recovery blocked: chunk at " + r.pos.toShortString() + " is unloaded.";
        }
        double dist = Math.sqrt(zain.blockPosition().distSqr(r.pos));
        if (dist > 6.0) {
            zain.markOwnerCommandActive(1200L);
            zain.getNavigation().moveTo(r.pos.getX() + 0.5, r.pos.getY(), r.pos.getZ() + 0.5, 1.15D);
            zain.setCurrentTask("Recovering dropped items @ " + r.pos.toShortString());
            return "§eNavigating to death site §f" + r.pos.toShortString() + " §7(" + Math.round(dist) + "m away).";
        }
        List<ItemEntity> drops = sl.getEntitiesOfClass(ItemEntity.class, zain.getBoundingBox().inflate(5.0),
            e -> e.isAlive() && !e.getItem().isEmpty());
        if (drops.isEmpty()) {
            r.statusNote = "Visited site; no dropped items remain (despawned, lava, or already collected).";
            r.active = false;
            data.setDirty();
            return "Visited death site, but no dropped items were found (may have despawned, burned, or been picked up).";
        }
        int recoveredCount = 0;
        int remainingStacks = 0;
        for (ItemEntity ie : drops) {
            ItemStack orig = ie.getItem();
            if (orig.isEmpty()) continue;
            int before = orig.getCount();
            ItemStack leftover = zain.getBackpack().addItem(orig.copy());
            int gained = Math.max(0, before - leftover.getCount());
            recoveredCount += gained;
            if (leftover.isEmpty()) {
                ie.discard();
            } else {
                ie.setItem(leftover);
                remainingStacks++;
            }
        }
        if (recoveredCount > 0) {
            zain.syncSnapshotToOwner();
        }
        if (remainingStacks == 0) {
            r.active = false;
            r.statusNote = "Recovered " + recoveredCount + " item(s) legitimately.";
            data.setDirty();
            return "§aVerified recovery: collected §f" + recoveredCount + " §areal dropped item(s)!";
        }
        r.active = true;
        r.statusNote = "Recovered " + recoveredCount + " item(s); " + remainingStacks + " stack(s) still on ground (backpack full).";
        data.setDirty();
        return "§ePartial recovery: collected §f" + recoveredCount + " §eitem(s), §f" + remainingStacks + " §estack(s) left on ground (free backpack space first).";
    }
}
