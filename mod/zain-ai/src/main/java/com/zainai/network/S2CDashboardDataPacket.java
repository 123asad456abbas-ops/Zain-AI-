package com.zainai.network;

import com.zainai.brain.ZainBrainCore;
import com.zainai.brain.ZainCognitiveEngine;
import com.zainai.brain.ZainUnifiedBrainEngine;
import com.zainai.building.BuildPlan;
import com.zainai.data.SkillSet;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.data.ZainWorldChronicle;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ai.ZainCampaignManager;
import com.zainai.entity.ai.ZainDecisionCycle;
import com.zainai.entity.ai.ZainEconomyManager;
import com.zainai.entity.ai.ZainInventoryManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Compact, bounded, server-authoritative snapshot for the 9-category Zain AI Control Centre.
 * Pulls exclusively from real live systems — never fabricates progress, coordinates, chests, or history.
 */
public final class S2CDashboardDataPacket {
    public static final int MAX_TASKS = 28;
    public static final int MAX_MATERIALS = 24;
    public static final int MAX_CHESTS = 20;
    public static final int MAX_LOCATIONS = 28;
    public static final int MAX_ACTIVITY = 20;
    public static final int MAX_HISTORY = 45;
    public static final int MAX_BACKPACK_SLOTS = 36;
    public static final int MAX_SKILLS = 16;

    public record TaskRow(
        String id,
        String label,
        String bucket,
        int priority,
        int progress,
        int maxProgress,
        String reason
    ) {
        public void encode(FriendlyByteBuf buf) {
            buf.writeUtf(safe(id, 24), 24);
            buf.writeUtf(safe(label, 96), 96);
            buf.writeUtf(safe(bucket, 16), 16);
            buf.writeVarInt(priority);
            buf.writeVarInt(progress);
            buf.writeVarInt(maxProgress);
            buf.writeUtf(safe(reason, 120), 120);
        }

        public static TaskRow decode(FriendlyByteBuf buf) {
            return new TaskRow(
                buf.readUtf(24),
                buf.readUtf(96),
                buf.readUtf(16),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readUtf(120)
            );
        }
    }

    public record MaterialRow(String itemId, String itemName, int required, int available, int missing) {
        public void encode(FriendlyByteBuf buf) {
            buf.writeUtf(safe(itemId, 64), 64);
            buf.writeUtf(safe(itemName, 48), 48);
            buf.writeVarInt(required);
            buf.writeVarInt(available);
            buf.writeVarInt(missing);
        }

        public static MaterialRow decode(FriendlyByteBuf buf) {
            return new MaterialRow(buf.readUtf(64), buf.readUtf(48), buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
        }
    }

    public record ItemSlotRow(String itemId, int count) {
        public void encode(FriendlyByteBuf buf) {
            buf.writeUtf(safe(itemId, 64), 64);
            buf.writeVarInt(count);
        }

        public static ItemSlotRow decode(FriendlyByteBuf buf) {
            return new ItemSlotRow(buf.readUtf(64), buf.readVarInt());
        }
    }

    public record WorldRow(String name, String category, String dimension, String coords, int x, int y, int z, boolean hasPos, boolean removable) {
        public void encode(FriendlyByteBuf buf) {
            buf.writeUtf(safe(name, 48), 48);
            buf.writeUtf(safe(category, 20), 20);
            buf.writeUtf(safe(dimension, 40), 40);
            buf.writeUtf(safe(coords, 32), 32);
            buf.writeInt(x);
            buf.writeInt(y);
            buf.writeInt(z);
            buf.writeBoolean(hasPos);
            buf.writeBoolean(removable);
        }

        public static WorldRow decode(FriendlyByteBuf buf) {
            return new WorldRow(
                buf.readUtf(48), buf.readUtf(20), buf.readUtf(40), buf.readUtf(32),
                buf.readInt(), buf.readInt(), buf.readInt(), buf.readBoolean(), buf.readBoolean()
            );
        }
    }

    public record ChestRow(String label, String dimension, String coords, String contents) {
        public void encode(FriendlyByteBuf buf) {
            buf.writeUtf(safe(label, 48), 48);
            buf.writeUtf(safe(dimension, 32), 32);
            buf.writeUtf(safe(coords, 32), 32);
            buf.writeUtf(safe(contents, 140), 140);
        }

        public static ChestRow decode(FriendlyByteBuf buf) {
            return new ChestRow(buf.readUtf(48), buf.readUtf(32), buf.readUtf(32), buf.readUtf(140));
        }
    }

    public record SkillRow(
        String key,
        String label,
        int level,
        int xpIntoLevel,
        int xpRequired,
        int totalXp,
        String bonusText
    ) {
        public void encode(FriendlyByteBuf buf) {
            buf.writeUtf(safe(key, 24), 24);
            buf.writeUtf(safe(label, 24), 24);
            buf.writeVarInt(level);
            buf.writeVarInt(xpIntoLevel);
            buf.writeVarInt(xpRequired);
            buf.writeVarInt(totalXp);
            buf.writeUtf(safe(bonusText, 40), 40);
        }

        public static SkillRow decode(FriendlyByteBuf buf) {
            return new SkillRow(
                buf.readUtf(24),
                buf.readUtf(24),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readUtf(40)
            );
        }
    }

    // Core permissions & companion status
    public final boolean canControl;
    public final boolean zainOnline;
    public final String zainState;
    public final String zainMood;
    public final String zainActivity;
    public final String zainCoords;
    public final String zainDim;
    public final long worldDay;
    public final boolean autonomous;
    public final boolean autonomyPaused;
    public final boolean independentMode;
    public final String ownerName;

    // Tasks
    public final List<TaskRow> tasks;
    public final int completedTaskTotal;
    public final int failedTaskTotal;

    // Builds
    public final boolean hasBuildPlan;
    public final String buildName;
    public final String buildStatus;
    public final int buildDone;
    public final int buildTotal;
    public final String buildDim;
    public final String buildOrigin;
    public final boolean buildApproved;
    public final String buildDims;
    public final String buildStage;
    public final int buildPercent;
    public final int buildRemaining;
    public final List<MaterialRow> buildMaterials;

    // Inventory & Storage
    public final String companionInventory;
    public final List<ItemSlotRow> backpackSlots;
    public final int indexedChestCount;
    public final String storageCategorySummary;
    public final List<ChestRow> chests;

    // World
    public final String mainBaseCoords;
    public final String personalHomeCoords;
    public final List<String> portals;
    public final List<String> farms;
    public final List<String> savedLocations;
    public final List<WorldRow> worldRows;

    // AI Activity
    public final String lastCompletedAction;
    public final String nextPlannedAction;
    public final String currentObjective;
    public final String decisionReason;
    public final String pipelineStage;
    public final String lastStorageAction;
    public final String lastTradingAction;
    public final List<String> activityLog;

    // Command feedback
    public final String lastCommandStatus;
    public final String lastCommandResponse;

    // History
    public final List<String> historyEntries;

    // Live AI debug overlay telemetry
    public final String debugActiveGoal;
    public final String debugGoalMeta;
    public final String debugPathTarget;
    public final String debugPathStats;
    public final String debugMemoryState;
    public final String debugMemoryDetail;
    public final String debugLastDecision;

    // Persistent skill progression (Mining, Farming, Combat, Building + secondary skills)
    public final List<SkillRow> skills;

    public S2CDashboardDataPacket(
        boolean canControl,
        boolean zainOnline,
        String zainState,
        String zainMood,
        String zainActivity,
        String zainCoords,
        String zainDim,
        long worldDay,
        boolean autonomous,
        boolean autonomyPaused,
        boolean independentMode,
        String ownerName,
        List<TaskRow> tasks,
        int completedTaskTotal,
        int failedTaskTotal,
        boolean hasBuildPlan,
        String buildName,
        String buildStatus,
        int buildDone,
        int buildTotal,
        String buildDim,
        String buildOrigin,
        boolean buildApproved,
        String buildDims,
        String buildStage,
        int buildPercent,
        int buildRemaining,
        List<MaterialRow> buildMaterials,
        String companionInventory,
        List<ItemSlotRow> backpackSlots,
        int indexedChestCount,
        String storageCategorySummary,
        List<ChestRow> chests,
        String mainBaseCoords,
        String personalHomeCoords,
        List<String> portals,
        List<String> farms,
        List<String> savedLocations,
        List<WorldRow> worldRows,
        String lastCompletedAction,
        String nextPlannedAction,
        String currentObjective,
        String decisionReason,
        String pipelineStage,
        String lastStorageAction,
        String lastTradingAction,
        List<String> activityLog,
        String lastCommandStatus,
        String lastCommandResponse,
        List<String> historyEntries,
        String debugActiveGoal,
        String debugGoalMeta,
        String debugPathTarget,
        String debugPathStats,
        String debugMemoryState,
        String debugMemoryDetail,
        String debugLastDecision,
        List<SkillRow> skills
    ) {
        this.canControl = canControl;
        this.zainOnline = zainOnline;
        this.zainState = safe(zainState, 32);
        this.zainMood = safe(zainMood, 24);
        this.zainActivity = safe(zainActivity, 128);
        this.zainCoords = safe(zainCoords, 32);
        this.zainDim = safe(zainDim, 48);
        this.worldDay = Math.max(1L, worldDay);
        this.autonomous = autonomous;
        this.autonomyPaused = autonomyPaused;
        this.independentMode = independentMode;
        this.ownerName = safe(ownerName, 32);
        this.tasks = tasks == null ? List.of() : tasks;
        this.completedTaskTotal = completedTaskTotal;
        this.failedTaskTotal = failedTaskTotal;
        this.hasBuildPlan = hasBuildPlan;
        this.buildName = safe(buildName, 64);
        this.buildStatus = safe(buildStatus, 48);
        this.buildDone = Math.max(0, buildDone);
        this.buildTotal = Math.max(0, buildTotal);
        this.buildDim = safe(buildDim, 48);
        this.buildOrigin = safe(buildOrigin, 32);
        this.buildApproved = buildApproved;
        this.buildDims = safe(buildDims, 24);
        this.buildStage = safe(buildStage, 32);
        this.buildPercent = Math.max(0, Math.min(100, buildPercent));
        this.buildRemaining = Math.max(0, buildRemaining);
        this.buildMaterials = buildMaterials == null ? List.of() : buildMaterials;
        this.companionInventory = safe(companionInventory, 256);
        this.backpackSlots = backpackSlots == null ? List.of() : backpackSlots;
        this.indexedChestCount = Math.max(0, indexedChestCount);
        this.storageCategorySummary = safe(storageCategorySummary, 160);
        this.chests = chests == null ? List.of() : chests;
        this.mainBaseCoords = safe(mainBaseCoords, 48);
        this.personalHomeCoords = safe(personalHomeCoords, 48);
        this.portals = portals == null ? List.of() : portals;
        this.farms = farms == null ? List.of() : farms;
        this.savedLocations = savedLocations == null ? List.of() : savedLocations;
        this.worldRows = worldRows == null ? List.of() : worldRows;
        this.lastCompletedAction = safe(lastCompletedAction, 128);
        this.nextPlannedAction = safe(nextPlannedAction, 128);
        this.currentObjective = safe(currentObjective, 128);
        this.decisionReason = safe(decisionReason, 160);
        this.pipelineStage = safe(pipelineStage, 40);
        this.lastStorageAction = safe(lastStorageAction, 160);
        this.lastTradingAction = safe(lastTradingAction, 160);
        this.activityLog = activityLog == null ? List.of() : activityLog;
        this.lastCommandStatus = safe(lastCommandStatus, 32);
        this.lastCommandResponse = safe(lastCommandResponse, 180);
        this.historyEntries = historyEntries == null ? List.of() : historyEntries;
        this.debugActiveGoal = safe(debugActiveGoal, 128);
        this.debugGoalMeta = safe(debugGoalMeta, 128);
        this.debugPathTarget = safe(debugPathTarget, 128);
        this.debugPathStats = safe(debugPathStats, 128);
        this.debugMemoryState = safe(debugMemoryState, 160);
        this.debugMemoryDetail = safe(debugMemoryDetail, 160);
        this.debugLastDecision = safe(debugLastDecision, 160);
        this.skills = skills == null ? List.of() : skills;
    }

    public static S2CDashboardDataPacket fromServer(
        ServerPlayer viewer,
        ZainEntity zain,
        ZainSavedData data,
        String cmdStatus,
        String cmdResponse
    ) {
        ServerLevel sl = viewer.serverLevel();
        long day = ZainCampaignManager.getWorldDay(sl);
        boolean canControl = C2SZainCommandPacket.hasControlPermission(viewer, data);
        boolean online = zain != null && zain.isAlive();
        String stateLabel = online ? zain.getZainState().getLabel() : "OFFLINE";
        String moodLabel = online ? zain.getMood().getLabel() : "UNKNOWN";
        String activity = online ? (zain.getCurrentTask() == null || zain.getCurrentTask().isBlank() ? stateLabel : zain.getCurrentTask())
            : (data.isPendingRespawn() ? "Respawning soon" : "Not spawned in current dimension");
        String zCoords = online ? zain.blockPosition().toShortString() : "UNKNOWN";
        String zDim = online ? zain.level().dimension().location().toString() : "UNKNOWN";
        String ownerName = data.getChronicle().getIdentity().ownerName;
        if (ownerName == null || ownerName.isBlank()) ownerName = "UNKNOWN";

        // ---- 2. TASKS (from real ZainUnifiedBrainEngine + ZainBrainCore) ----
        List<TaskRow> taskRows = new ArrayList<>();
        String nextPlanned = "NONE";
        if (online) {
            ZainUnifiedBrainEngine.UnifiedTask active = ZainUnifiedBrainEngine.getActiveTask(zain.getUUID());
            if (active != null && !active.isTerminal()) {
                String bucket = active.state() == ZainUnifiedBrainEngine.TaskState.PAUSED ? "BLOCKED" : "ACTIVE";
                String reason = active.state() == ZainUnifiedBrainEngine.TaskState.PAUSED
                    ? (active.failureReason().isBlank() ? active.progressNote() : active.failureReason())
                    : active.reason();
                if (reason == null || reason.isBlank()) reason = data.isAutonomyPaused() ? "Paused by owner" : "Executing";
                taskRows.add(new TaskRow("U" + active.seqId(), active.label(), bucket, active.priority(),
                    active.retryCount(), Math.max(1, active.maxRetries()), reason));
            }
            List<ZainUnifiedBrainEngine.UnifiedTask> queued = ZainUnifiedBrainEngine.getQueuedTasks(zain.getUUID());
            for (int i = 0; i < queued.size() && taskRows.size() < MAX_TASKS; i++) {
                ZainUnifiedBrainEngine.UnifiedTask qt = queued.get(i);
                if (i == 0) nextPlanned = qt.label();
                taskRows.add(new TaskRow("Q" + qt.seqId(), qt.label(), "PENDING", qt.priority(),
                    qt.retryCount(), Math.max(1, qt.maxRetries()), qt.reason()));
            }
        }
        List<ZainBrainCore.BrainTask> board = data.getBrainTasks();
        for (int i = board.size() - 1; i >= 0 && taskRows.size() < MAX_TASKS; i--) {
            ZainBrainCore.BrainTask bt = board.get(i);
            String bucket = switch (bt.status) {
                case EXECUTING, VERIFYING, APPROVED, RETURNING -> "ACTIVE";
                case COMPLETED -> "COMPLETED";
                case FAILED, CANCELLED -> "FAILED";
                case PAUSED, WAITING_FOR_APPROVAL, WAITING_FOR_RESOURCES, WAITING -> "BLOCKED";
                default -> "PENDING";
            };
            String reason = switch (bt.status) {
                case WAITING_FOR_APPROVAL -> "Waiting for owner approval";
                case WAITING_FOR_RESOURCES -> !bt.missingMaterials.isBlank()
                    ? ("Missing: " + bt.missingMaterials) : "Missing required materials";
                case PAUSED -> !bt.failureReason.isBlank() ? bt.failureReason
                    : (data.isAutonomyPaused() ? "Paused by owner" : "Paused");
                case FAILED -> !bt.failureReason.isBlank() ? bt.failureReason : "Task failed";
                case CANCELLED -> "Cancelled";
                case WAITING -> !bt.reason.isBlank() ? bt.reason : "Waiting for condition";
                default -> bt.reason;
            };
            if ("NONE".equals(nextPlanned) && "PENDING".equals(bucket)) {
                nextPlanned = bt.objective;
            }
            taskRows.add(new TaskRow(bt.id, bt.objective, bucket, bt.priority, bt.progress, bt.maxProgress, reason));
        }
        if (nextPlanned.equals("NONE") && !data.getIndependentCurrentStep().isBlank()) {
            nextPlanned = data.getIndependentCurrentStep();
        }

        // ---- 3. BUILDS (real BuildPlan vs real Zain + player inventory) ----
        BuildPlan plan = data.getActiveBuildPlan();
        boolean hasBuild = plan != null;
        String bName = "", bStatus = "NONE", bDim = "UNKNOWN", bOrigin = "UNKNOWN";
        String bDims = "0x0x0", bStage = "NONE";
        int bDone = 0, bTotal = 0, bPct = 0, bRem = 0;
        boolean bApproved = false;
        List<MaterialRow> matRows = new ArrayList<>();
        if (plan != null) {
            bName = plan.getName();
            bDone = plan.getCurrentIndex();
            bTotal = plan.getSteps().size();
            bDim = plan.getDimensionId();
            bOrigin = plan.getOrigin().toShortString();
            bApproved = plan.isApproved();
            bDims = plan.getWidth() + "x" + plan.getHeight() + "x" + plan.getDepth();
            bStage = plan.getCurrentStageName();
            bPct = plan.getCompletionPercent();
            bRem = plan.getRemainingBlockCount();
            bStatus = plan.isComplete() ? "COMPLETED" : (bApproved ? "IN PROGRESS" : "AWAITING APPROVAL");

            Map<String, Integer> availableCounts = countAvailableItems(zain != null ? zain.getBackpack() : null, viewer);
            Map<String, Integer> req = plan.getMaterialCounts();
            for (Map.Entry<String, Integer> e : req.entrySet()) {
                if (matRows.size() >= MAX_MATERIALS) break;
                String fullKey = e.getKey().contains(":") ? e.getKey().toLowerCase(Locale.ROOT) : ("minecraft:" + e.getKey().toLowerCase(Locale.ROOT));
                String shortKey = e.getKey().replace("minecraft:", "").toLowerCase(Locale.ROOT);
                int need = e.getValue();
                int have = availableCounts.getOrDefault(fullKey, availableCounts.getOrDefault(shortKey, 0));
                int miss = Math.max(0, need - have);
                matRows.add(new MaterialRow(fullKey, shortKey, need, have, miss));
            }
        }

        // ---- 4. INVENTORY & DISCOVERED CHESTS ----
        String compInv = online ? ZainInventoryManager.summarizeInventory(zain.getBackpack()) : "UNKNOWN (Zain offline)";
        List<ItemSlotRow> backpackSlots = new ArrayList<>();
        if (online) {
            SimpleContainer bp = zain.getBackpack();
            for (int i = 0; i < bp.getContainerSize() && backpackSlots.size() < MAX_BACKPACK_SLOTS; i++) {
                ItemStack st = bp.getItem(i);
                if (st == null || st.isEmpty()) continue;
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(st.getItem());
                if (id != null) {
                    backpackSlots.add(new ItemSlotRow(id.toString(), st.getCount()));
                }
            }
        }
        List<ChestRow> chestRows = new ArrayList<>();
        Set<Long> seenChestPos = new java.util.LinkedHashSet<>();
        Set<String> seenChestCoords = new java.util.LinkedHashSet<>();
        for (Map.Entry<String, List<BlockPos>> e : data.getAllStorageLocationsMulti().entrySet()) {
            for (BlockPos pos : e.getValue()) {
                if (chestRows.size() >= MAX_CHESTS) break;
                if (!seenChestPos.add(pos.asLong())) continue;
                String cs = pos.toShortString();
                seenChestCoords.add(cs);
                String sum = data.getStorageSummary(pos);
                if (sum.isBlank()) {
                    Map<String, Integer> counts = data.getStorageItemCounts(pos);
                    sum = counts.isEmpty() ? "Contents NOT RECORDED" : summarizeCountMap(counts);
                }
                chestRows.add(new ChestRow(e.getKey(), "recorded", cs, sum));
            }
        }
        for (ZainWorldChronicle.StorageRecord sr : data.getChronicle().getStorageRecords()) {
            if (chestRows.size() >= MAX_CHESTS) break;
            if (seenChestCoords.contains(sr.coords())) continue;
            seenChestCoords.add(sr.coords());
            String contents = sr.contents() + " [" + sr.quantityStatus().name() + "]";
            chestRows.add(new ChestRow(sr.chestName(), sr.dimension(), sr.coords(), contents));
        }

        // ---- 5. WORLD (real base, homes, portals, farms, saved locations) ----
        List<WorldRow> worldRows = new ArrayList<>();
        Set<String> seenWorldKeys = new java.util.LinkedHashSet<>();
        BlockPos owHome = data.getHome("minecraft:overworld");
        String mainBase = owHome != null ? (owHome.toShortString() + " [overworld]") : "NOT RECORDED";
        if (owHome != null) {
            worldRows.add(new WorldRow("Main Base", "BASE", "minecraft:overworld", owHome.toShortString(),
                owHome.getX(), owHome.getY(), owHome.getZ(), true, false));
            seenWorldKeys.add("minecraft:overworld|" + owHome.toShortString());
        }
        BlockPos ph = data.getPersonalHomePos();
        String phDim = data.getPersonalHomeDim();
        String personalHome = ph != null ? (ph.toShortString() + " [" + shortDim(phDim) + "]") : "NOT RECORDED";
        if (ph != null && seenWorldKeys.add(phDim + "|" + ph.toShortString())) {
            worldRows.add(new WorldRow("Personal Home", "HOME", phDim, ph.toShortString(),
                ph.getX(), ph.getY(), ph.getZ(), true, false));
        }

        List<String> portalList = new ArrayList<>();
        for (String d : new String[] { "minecraft:overworld", "minecraft:the_nether", "minecraft:the_end" }) {
            BlockPos p = data.getPortalPos(d);
            if (p != null) {
                portalList.add(shortDim(d) + " Portal: " + p.toShortString());
                if (worldRows.size() < MAX_LOCATIONS && seenWorldKeys.add(d + "|" + p.toShortString())) {
                    worldRows.add(new WorldRow(shortDim(d) + " Portal", "PORTAL", d, p.toShortString(),
                        p.getX(), p.getY(), p.getZ(), true, false));
                }
            }
        }
        List<String> farmList = new ArrayList<>();
        List<String> locList = new ArrayList<>();
        for (ZainBrainCore.NamedLocation wp : data.getWaypoints()) {
            String line = wp.name() + " [" + wp.category() + "] " + wp.pos().toShortString() + " (" + shortDim(wp.dimensionId()) + ")";
            String cat = wp.category().toUpperCase(Locale.ROOT);
            if (cat.contains("PORTAL") && portalList.size() < MAX_LOCATIONS) portalList.add(line);
            else if (cat.contains("FARM") && farmList.size() < MAX_LOCATIONS) farmList.add(line);
            else if (locList.size() < MAX_LOCATIONS) locList.add(line);
            if (worldRows.size() < MAX_LOCATIONS) {
                seenWorldKeys.add(wp.dimensionId() + "|" + wp.pos().toShortString());
                worldRows.add(new WorldRow(wp.name(), wp.category(), wp.dimensionId(), wp.pos().toShortString(),
                    wp.pos().getX(), wp.pos().getY(), wp.pos().getZ(), true, true));
            }
        }
        for (Map.Entry<String, BlockPos> lm : data.getLandmarks().entrySet()) {
            if (locList.size() >= MAX_LOCATIONS) break;
            BlockPos lPos = lm.getValue();
            String line = lm.getKey() + ": " + lPos.toShortString();
            String lmCat = lm.getKey().toLowerCase(Locale.ROOT).contains("farm") ? "FARM"
                : (lm.getKey().toLowerCase(Locale.ROOT).contains("portal") ? "PORTAL" : "LANDMARK");
            if ("FARM".equals(lmCat)) {
                if (farmList.size() < MAX_LOCATIONS) farmList.add(line);
            } else if ("PORTAL".equals(lmCat)) {
                if (portalList.size() < MAX_LOCATIONS) portalList.add(line);
            } else {
                locList.add(line);
            }
            if (worldRows.size() < MAX_LOCATIONS && seenWorldKeys.add("minecraft:overworld|" + lPos.toShortString())) {
                worldRows.add(new WorldRow(lm.getKey(), lmCat, "minecraft:overworld", lPos.toShortString(),
                    lPos.getX(), lPos.getY(), lPos.getZ(), true, false));
            }
        }
        for (ZainWorldChronicle.SpatialRecord sr : data.getChronicle().getSpatialRecords()) {
            String line = sr.name() + " [" + sr.category().name() + "] " + sr.coords() + " (" + sr.dimension() + ")";
            String lowerName = sr.name() == null ? "" : sr.name().toLowerCase(Locale.ROOT);
            if (sr.category() == ZainWorldChronicle.LocationCategory.NETHER_PORTAL
                || lowerName.contains("end portal")) {
                if (portalList.size() < MAX_LOCATIONS) portalList.add(line);
            } else if (sr.category() == ZainWorldChronicle.LocationCategory.FARM
                || sr.category() == ZainWorldChronicle.LocationCategory.MOB_FARM
                || sr.category() == ZainWorldChronicle.LocationCategory.TRADING_HALL) {
                if (farmList.size() < MAX_LOCATIONS) farmList.add(line);
            } else if (locList.size() < MAX_LOCATIONS) {
                locList.add(line);
            }
            if (worldRows.size() < MAX_LOCATIONS && seenWorldKeys.add(sr.dimension() + "|" + sr.coords())) {
                int[] xyz = tryParseCoords(sr.coords());
                worldRows.add(new WorldRow(sr.name(), sr.category().name(), sr.dimension(), sr.coords(),
                    xyz != null ? xyz[0] : 0, xyz != null ? xyz[1] : 0, xyz != null ? xyz[2] : 0, xyz != null, false));
            }
        }
        // Include remembered villagers in World rows
        for (ZainSavedData.VillagerMemoryRecord vm : data.getVillagerMemories()) {
            if (worldRows.size() >= MAX_LOCATIONS) break;
            String cs = vm.pos().toShortString();
            if (seenWorldKeys.add(vm.dimension() + "|" + cs)) {
                String vName = vm.profession().isBlank() ? "Villager" : vm.profession();
                worldRows.add(new WorldRow(vName, "VILLAGER", vm.dimension(), cs,
                    vm.pos().getX(), vm.pos().getY(), vm.pos().getZ(), true, false));
            }
        }

        // ---- 6. AI ACTIVITY (real brain & decision cycle state) ----
        String stage = online ? ZainUnifiedBrainEngine.getLastStageName(zain.getUUID()) : "OFFLINE";
        String decisionReason = online ? ZainUnifiedBrainEngine.getLastDecisionReason(zain.getUUID()) : "";
        if (decisionReason == null || decisionReason.isBlank() || "idle".equalsIgnoreCase(decisionReason)) {
            decisionReason = !data.getLastDecisionReason().isBlank() ? data.getLastDecisionReason() : "NOT RECORDED";
        }
        String objective = !data.getSharedObjectiveTitle().isBlank() ? data.getSharedObjectiveTitle() : activity;
        String lastDone = !data.getIndependentLastCompleted().isBlank() ? data.getIndependentLastCompleted() : "NOT RECORDED";
        String storageSummary = ZainEconomyManager.buildStorageCategorySummary(data, zain, sl);
        String lastStorage = data.getLastStorageAction();
        String lastTrading = data.getLastTradingAction();
        List<String> actLog = new ArrayList<>();
        if (online) {
            actLog.add(ZainDecisionCycle.buildSnapshotSummary(zain.getUUID(), data));
        }
        if (!lastStorage.isBlank()) actLog.add("Storage: " + lastStorage);
        if (!lastTrading.isBlank()) actLog.add("Trading: " + lastTrading);
        List<ZainBrainCore.JournalEntry> journal = data.getAdventureJournal();
        int jStart = Math.max(0, journal.size() - Math.max(0, MAX_ACTIVITY - actLog.size()));
        for (int i = journal.size() - 1; i >= jStart && actLog.size() < MAX_ACTIVITY; i--) {
            actLog.add(journal.get(i).toShortLine());
        }

        // ---- 9. HISTORY (Day 1 chronological ledger + deaths + projects + journal) ----
        List<String> histLines = new ArrayList<>();
        ZainWorldChronicle ch = data.getChronicle();
        List<ZainWorldChronicle.MilestoneEntry> ms = ch.getMilestones();
        int mStart = Math.max(0, ms.size() - 25);
        for (int i = mStart; i < ms.size() && histLines.size() < MAX_HISTORY; i++) {
            histLines.add(ms.get(i).toShortLine());
        }
        for (ZainWorldChronicle.ProjectRecord pr : ch.getProjects()) {
            if (histLines.size() >= MAX_HISTORY) break;
            if (pr.status() == ZainWorldChronicle.ProjectStatus.COMPLETED) {
                histLines.add("[PROJECT DONE] " + pr.toShortLine());
            }
        }
        for (ZainWorldChronicle.DeathHistoryEntry d : ch.getDeathHistory()) {
            if (histLines.size() >= MAX_HISTORY) break;
            histLines.add("[DEATH] " + d.toShortLine());
        }
        if (histLines.size() < MAX_HISTORY) {
            int jFrom = Math.max(0, journal.size() - (MAX_HISTORY - histLines.size()));
            for (int i = jFrom; i < journal.size() && histLines.size() < MAX_HISTORY; i++) {
                histLines.add(journal.get(i).toShortLine());
            }
        }

        // ---- REAL-TIME DEBUG OVERLAY TELEMETRY ----
        String dbgActiveGoal;
        String dbgGoalMeta;
        String dbgPathTarget;
        String dbgPathStats;
        String dbgMemoryState;
        String dbgMemoryDetail;
        String dbgLastDecision;
        if (online) {
            ZainUnifiedBrainEngine.DebugTelemetry dt = ZainUnifiedBrainEngine.buildDebugTelemetry(zain.getUUID(), zain.blockPosition());
            ZainCognitiveEngine.DebugMemorySummary dm = ZainCognitiveEngine.buildDebugMemorySummary(zain.getUUID(), data);
            dbgActiveGoal = dt.activeGoal();
            dbgGoalMeta = dt.goalMeta();
            dbgPathTarget = dt.pathTarget();
            dbgPathStats = dt.pathStats();
            dbgMemoryState = dm.line1();
            dbgMemoryDetail = dm.line2();
            dbgLastDecision = dt.lastDecision();
        } else {
            dbgActiveGoal = "OFFLINE";
            dbgGoalMeta = "Stage:OFFLINE | Lease:none | Q:0/" + ZainUnifiedBrainEngine.MAX_TASK_QUEUE;
            dbgPathTarget = "NONE (offline)";
            dbgPathStats = "A*:n/a | Hit:0% (0/0) | Cache:0/32";
            dbgMemoryState = "WP:" + data.getWaypoints().size() + " | Haz:" + data.getDangerSpots().size() + " | Board:" + data.getBrainTasks().size();
            dbgMemoryDetail = "Vrf:offline";
            dbgLastDecision = data.getLastDecisionReason().isBlank() ? "offline" : data.getLastDecisionReason();
        }

        // ---- SKILL PROGRESSION (persisted in ZainSavedData; works even offline) ----
        SkillSet skillSet = data.getSkills();
        List<SkillRow> skillRows = new ArrayList<>(SkillType.values().length);
        SkillType[] orderedSkills = {
            SkillType.MINING,
            SkillType.FARMING,
            SkillType.COMBAT,
            SkillType.BUILDING,
            SkillType.EXPLORATION,
            SkillType.CRAFTING,
            SkillType.SURVIVAL,
            SkillType.NAVIGATION,
            SkillType.RESOURCE_MANAGEMENT,
            SkillType.TEAMWORK
        };
        for (SkillType st : orderedSkills) {
            skillRows.add(new SkillRow(
                st.name(),
                formatSkillLabel(st),
                skillSet.getLevel(st),
                skillSet.getXpIntoCurrentLevel(st),
                skillSet.getXpRequiredForNext(st),
                skillSet.getXp(st),
                formatSkillBonus(skillSet, st)
            ));
        }

        return new S2CDashboardDataPacket(
            canControl, online, stateLabel, moodLabel, activity, zCoords, zDim, day,
            online && zain.isAutonomous(),
            data.isAutonomyPaused(),
            data.isIndependentMode(),
            ownerName,
            taskRows,
            data.getCompletedTaskCount(),
            data.getFailedTaskCount(),
            hasBuild, bName, bStatus, bDone, bTotal, bDim, bOrigin, bApproved, bDims, bStage, bPct, bRem, matRows,
            compInv,
            backpackSlots,
            data.getTotalIndexedChests(),
            storageSummary,
            chestRows,
            mainBase,
            personalHome,
            portalList,
            farmList,
            locList,
            worldRows,
            lastDone,
            nextPlanned,
            objective,
            decisionReason,
            stage,
            lastStorage,
            lastTrading,
            actLog,
            cmdStatus == null ? "" : cmdStatus,
            cmdResponse == null ? "" : cmdResponse,
            histLines,
            dbgActiveGoal,
            dbgGoalMeta,
            dbgPathTarget,
            dbgPathStats,
            dbgMemoryState,
            dbgMemoryDetail,
            dbgLastDecision,
            skillRows
        );
    }

    private static String formatSkillLabel(SkillType st) {
        return switch (st) {
            case MINING -> "Mining";
            case FARMING -> "Farming";
            case COMBAT -> "Combat";
            case BUILDING -> "Building";
            case EXPLORATION -> "Exploration";
            case CRAFTING -> "Crafting";
            case SURVIVAL -> "Survival";
            case NAVIGATION -> "Navigation";
            case RESOURCE_MANAGEMENT -> "Resources";
            case TEAMWORK -> "Teamwork";
        };
    }

    private static String formatSkillBonus(SkillSet ss, SkillType st) {
        return switch (st) {
            case MINING -> String.format(Locale.ROOT, "%.2fx speed", ss.miningSpeedMultiplier());
            case FARMING -> String.format(Locale.ROOT, "+%.1f%% yield", ss.farmingBonusYieldChance() * 100f);
            case COMBAT -> String.format(Locale.ROOT, "+%.1f dmg", ss.combatDamageBonus());
            case BUILDING -> ss.buildCooldownTicks() + "t delay";
            case EXPLORATION -> "+" + ss.explorationBonusRadius() + " scan";
            case CRAFTING -> String.format(Locale.ROOT, "+%.1f%% eff", ss.craftingEfficiencyBonus() * 100f);
            case SURVIVAL -> String.format(Locale.ROOT, "%.2fx heal", ss.survivalHealMultiplier());
            case NAVIGATION -> String.format(Locale.ROOT, "%.2fx pace", ss.navigationSpeedBonus());
            case RESOURCE_MANAGEMENT -> String.format(Locale.ROOT, "+%.0f%% buf", ss.storageEfficiencyBonus() * 100f);
            case TEAMWORK -> "+" + ss.teamworkSupportRadiusBonus() + " range";
        };
    }

    private static int[] tryParseCoords(String coords) {
        if (coords == null || coords.isBlank()) return null;
        String[] parts = coords.split(",");
        if (parts.length != 3) return null;
        try {
            return new int[] {
                Integer.parseInt(parts[0].trim()),
                Integer.parseInt(parts[1].trim()),
                Integer.parseInt(parts[2].trim())
            };
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Map<String, Integer> countAvailableItems(SimpleContainer backpack, ServerPlayer viewer) {
        Map<String, Integer> map = new LinkedHashMap<>();
        if (backpack != null) {
            for (int i = 0; i < backpack.getContainerSize(); i++) {
                addStackCount(map, backpack.getItem(i));
            }
        }
        if (viewer != null) {
            for (int i = 0; i < viewer.getInventory().getContainerSize(); i++) {
                addStackCount(map, viewer.getInventory().getItem(i));
            }
        }
        return map;
    }

    private static void addStackCount(Map<String, Integer> map, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) return;
        map.merge(id.toString().toLowerCase(Locale.ROOT), stack.getCount(), Integer::sum);
        map.merge(id.getPath().toLowerCase(Locale.ROOT), stack.getCount(), Integer::sum);
    }

    private static String summarizeCountMap(Map<String, Integer> counts) {
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (shown >= 5) {
                sb.append("...");
                break;
            }
            if (!sb.isEmpty()) sb.append(", ");
            sb.append(e.getValue()).append("x ").append(e.getKey().replace("minecraft:", ""));
            shown++;
        }
        return sb.toString();
    }

    private static String shortDim(String dimId) {
        if (dimId == null || dimId.isBlank()) return "overworld";
        int idx = dimId.indexOf(':');
        return idx >= 0 && idx + 1 < dimId.length() ? dimId.substring(idx + 1) : dimId;
    }

    private static String safe(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    public static void encode(S2CDashboardDataPacket msg, FriendlyByteBuf buf) {
        buf.writeBoolean(msg.canControl);
        buf.writeBoolean(msg.zainOnline);
        buf.writeUtf(msg.zainState, 32);
        buf.writeUtf(msg.zainMood, 24);
        buf.writeUtf(msg.zainActivity, 128);
        buf.writeUtf(msg.zainCoords, 32);
        buf.writeUtf(msg.zainDim, 48);
        buf.writeVarLong(msg.worldDay);
        buf.writeBoolean(msg.autonomous);
        buf.writeBoolean(msg.autonomyPaused);
        buf.writeBoolean(msg.independentMode);
        buf.writeUtf(msg.ownerName, 32);

        buf.writeVarInt(msg.tasks.size());
        for (TaskRow r : msg.tasks) r.encode(buf);
        buf.writeVarInt(msg.completedTaskTotal);
        buf.writeVarInt(msg.failedTaskTotal);

        buf.writeBoolean(msg.hasBuildPlan);
        buf.writeUtf(msg.buildName, 64);
        buf.writeUtf(msg.buildStatus, 48);
        buf.writeVarInt(msg.buildDone);
        buf.writeVarInt(msg.buildTotal);
        buf.writeUtf(msg.buildDim, 48);
        buf.writeUtf(msg.buildOrigin, 32);
        buf.writeBoolean(msg.buildApproved);
        buf.writeUtf(msg.buildDims, 24);
        buf.writeUtf(msg.buildStage, 32);
        buf.writeVarInt(msg.buildPercent);
        buf.writeVarInt(msg.buildRemaining);
        buf.writeVarInt(msg.buildMaterials.size());
        for (MaterialRow m : msg.buildMaterials) m.encode(buf);

        buf.writeUtf(msg.companionInventory, 256);
        buf.writeVarInt(msg.backpackSlots.size());
        for (ItemSlotRow slot : msg.backpackSlots) slot.encode(buf);
        buf.writeVarInt(msg.indexedChestCount);
        buf.writeUtf(msg.storageCategorySummary, 160);
        buf.writeVarInt(msg.chests.size());
        for (ChestRow c : msg.chests) c.encode(buf);

        buf.writeUtf(msg.mainBaseCoords, 48);
        buf.writeUtf(msg.personalHomeCoords, 48);
        writeStringList(buf, msg.portals, 96);
        writeStringList(buf, msg.farms, 96);
        writeStringList(buf, msg.savedLocations, 96);
        buf.writeVarInt(msg.worldRows.size());
        for (WorldRow wr : msg.worldRows) wr.encode(buf);

        buf.writeUtf(msg.lastCompletedAction, 128);
        buf.writeUtf(msg.nextPlannedAction, 128);
        buf.writeUtf(msg.currentObjective, 128);
        buf.writeUtf(msg.decisionReason, 160);
        buf.writeUtf(msg.pipelineStage, 40);
        buf.writeUtf(msg.lastStorageAction, 160);
        buf.writeUtf(msg.lastTradingAction, 160);
        writeStringList(buf, msg.activityLog, 160);

        buf.writeUtf(msg.lastCommandStatus, 32);
        buf.writeUtf(msg.lastCommandResponse, 180);

        writeStringList(buf, msg.historyEntries, 180);

        buf.writeUtf(msg.debugActiveGoal, 128);
        buf.writeUtf(msg.debugGoalMeta, 128);
        buf.writeUtf(msg.debugPathTarget, 128);
        buf.writeUtf(msg.debugPathStats, 128);
        buf.writeUtf(msg.debugMemoryState, 160);
        buf.writeUtf(msg.debugMemoryDetail, 160);
        buf.writeUtf(msg.debugLastDecision, 160);

        buf.writeVarInt(Math.min(MAX_SKILLS, msg.skills.size()));
        for (int i = 0; i < Math.min(MAX_SKILLS, msg.skills.size()); i++) {
            msg.skills.get(i).encode(buf);
        }
    }

    public static S2CDashboardDataPacket decode(FriendlyByteBuf buf) {
        boolean canControl = buf.readBoolean();
        boolean online = buf.readBoolean();
        String state = buf.readUtf(32);
        String mood = buf.readUtf(24);
        String act = buf.readUtf(128);
        String zCoords = buf.readUtf(32);
        String zDim = buf.readUtf(48);
        long day = buf.readVarLong();
        boolean auto = buf.readBoolean();
        boolean paused = buf.readBoolean();
        boolean ind = buf.readBoolean();
        String owner = buf.readUtf(32);

        int tCount = Math.max(0, Math.min(MAX_TASKS, buf.readVarInt()));
        List<TaskRow> tasks = new ArrayList<>(tCount);
        for (int i = 0; i < tCount; i++) tasks.add(TaskRow.decode(buf));
        int compTot = buf.readVarInt();
        int failTot = buf.readVarInt();

        boolean hasBuild = buf.readBoolean();
        String bName = buf.readUtf(64);
        String bStatus = buf.readUtf(48);
        int bDone = buf.readVarInt();
        int bTotal = buf.readVarInt();
        String bDim = buf.readUtf(48);
        String bOrigin = buf.readUtf(32);
        boolean bAppr = buf.readBoolean();
        String bDims = buf.readUtf(24);
        String bStage = buf.readUtf(32);
        int bPct = buf.readVarInt();
        int bRem = buf.readVarInt();
        int mCount = Math.max(0, Math.min(MAX_MATERIALS, buf.readVarInt()));
        List<MaterialRow> mats = new ArrayList<>(mCount);
        for (int i = 0; i < mCount; i++) mats.add(MaterialRow.decode(buf));

        String compInv = buf.readUtf(256);
        int bpCount = Math.max(0, Math.min(MAX_BACKPACK_SLOTS, buf.readVarInt()));
        List<ItemSlotRow> bpSlots = new ArrayList<>(bpCount);
        for (int i = 0; i < bpCount; i++) bpSlots.add(ItemSlotRow.decode(buf));
        int chestTot = buf.readVarInt();
        String storageSummary = buf.readUtf(160);
        int cCount = Math.max(0, Math.min(MAX_CHESTS, buf.readVarInt()));
        List<ChestRow> chests = new ArrayList<>(cCount);
        for (int i = 0; i < cCount; i++) chests.add(ChestRow.decode(buf));

        String mainBase = buf.readUtf(48);
        String personalHome = buf.readUtf(48);
        List<String> portals = readStringList(buf, MAX_LOCATIONS, 96);
        List<String> farms = readStringList(buf, MAX_LOCATIONS, 96);
        List<String> locs = readStringList(buf, MAX_LOCATIONS, 96);
        int wrCount = Math.max(0, Math.min(MAX_LOCATIONS, buf.readVarInt()));
        List<WorldRow> wRows = new ArrayList<>(wrCount);
        for (int i = 0; i < wrCount; i++) wRows.add(WorldRow.decode(buf));

        String lastDone = buf.readUtf(128);
        String nextPlan = buf.readUtf(128);
        String obj = buf.readUtf(128);
        String reason = buf.readUtf(160);
        String stage = buf.readUtf(40);
        String lastStorage = buf.readUtf(160);
        String lastTrading = buf.readUtf(160);
        List<String> actLog = readStringList(buf, MAX_ACTIVITY, 160);

        String cmdSt = buf.readUtf(32);
        String cmdResp = buf.readUtf(180);
        List<String> hist = readStringList(buf, MAX_HISTORY, 180);

        String dbgActiveGoal = buf.readUtf(128);
        String dbgGoalMeta = buf.readUtf(128);
        String dbgPathTarget = buf.readUtf(128);
        String dbgPathStats = buf.readUtf(128);
        String dbgMemoryState = buf.readUtf(160);
        String dbgMemoryDetail = buf.readUtf(160);
        String dbgLastDecision = buf.readUtf(160);

        int skCount = Math.max(0, Math.min(MAX_SKILLS, buf.readVarInt()));
        List<SkillRow> skills = new ArrayList<>(skCount);
        for (int i = 0; i < skCount; i++) skills.add(SkillRow.decode(buf));

        return new S2CDashboardDataPacket(
            canControl, online, state, mood, act, zCoords, zDim, day, auto, paused, ind, owner,
            tasks, compTot, failTot,
            hasBuild, bName, bStatus, bDone, bTotal, bDim, bOrigin, bAppr, bDims, bStage, bPct, bRem, mats,
            compInv, bpSlots, chestTot, storageSummary, chests,
            mainBase, personalHome, portals, farms, locs, wRows,
            lastDone, nextPlan, obj, reason, stage, lastStorage, lastTrading, actLog,
            cmdSt, cmdResp, hist,
            dbgActiveGoal, dbgGoalMeta, dbgPathTarget, dbgPathStats, dbgMemoryState, dbgMemoryDetail, dbgLastDecision,
            skills
        );
    }

    private static void writeStringList(FriendlyByteBuf buf, List<String> list, int maxLen) {
        buf.writeVarInt(list.size());
        for (String s : list) buf.writeUtf(safe(s, maxLen), maxLen);
    }

    private static List<String> readStringList(FriendlyByteBuf buf, int maxItems, int maxLen) {
        int n = Math.max(0, Math.min(maxItems, buf.readVarInt()));
        List<String> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(buf.readUtf(maxLen));
        return out;
    }

    public static void handle(S2CDashboardDataPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
            com.zainai.client.ClientPacketHandler.handleDashboard(msg)
        ));
        ctx.setPacketHandled(true);
    }
}
