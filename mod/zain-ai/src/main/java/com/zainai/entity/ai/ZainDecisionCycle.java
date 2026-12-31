package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Explicit lightweight 7-phase autonomous decision cycle:
 * OBSERVE -> UNDERSTAND -> PLAN -> PRIORITIZE -> EXECUTE -> VERIFY -> REMEMBER.
 *
 * <p>Per-entity transient cycle state is isolated by {@link UUID} so multiple companions
 * never overwrite each other's active phase, goal, or transition snapshot.
 * Authoritative task-specific verification lives in {@link com.zainai.brain.ZainCognitiveEngine}.</p>
 */
public final class ZainDecisionCycle {
    public enum Phase {
        OBSERVE,
        UNDERSTAND,
        PLAN,
        PRIORITIZE,
        EXECUTE,
        VERIFY,
        REMEMBER
    }

    private static final UUID DEFAULT_ENTITY_ID = new UUID(0L, 0L);
    private static final int MAX_ENTITY_STATES = 32;

    private static final class CycleState {
        volatile Phase lastPhase = Phase.OBSERVE;
        volatile String lastGoalKey = "idle";
        volatile String lastReason = "Monitoring surroundings and teammate";
        volatile String lastVerification = "Ready";
        volatile long lastDecisionMs = 0L;
        volatile String trackedGoalKey = "";
        volatile BlockPos trackedStartPos = BlockPos.ZERO;
        volatile int trackedStartItemCount = -1;
        volatile long trackedStartMs = 0L;

        void reset() {
            lastPhase = Phase.OBSERVE;
            lastGoalKey = "idle";
            lastReason = "Monitoring surroundings and teammate";
            lastVerification = "Ready";
            lastDecisionMs = 0L;
            trackedGoalKey = "";
            trackedStartPos = BlockPos.ZERO;
            trackedStartItemCount = -1;
            trackedStartMs = 0L;
        }
    }

    private static final Map<UUID, CycleState> STATES = new ConcurrentHashMap<>();
    private static volatile UUID lastEntityId = DEFAULT_ENTITY_ID;

    private ZainDecisionCycle() {}

    private static CycleState stateFor(UUID entityId) {
        UUID key = entityId == null ? lastEntityId : entityId;
        if (entityId != null && !DEFAULT_ENTITY_ID.equals(entityId)) {
            lastEntityId = entityId;
        }
        CycleState existing = STATES.get(key);
        if (existing != null) return existing;
        if (STATES.size() >= MAX_ENTITY_STATES) {
            var it = STATES.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        return STATES.computeIfAbsent(key, k -> new CycleState());
    }

    public static void recordDecision(UUID entityId, ZainSavedData data, Phase phase, String goalKey, String reason) {
        CycleState st = stateFor(entityId);
        if (phase != null) st.lastPhase = phase;
        if (goalKey != null && !goalKey.isBlank()) st.lastGoalKey = goalKey;
        if (reason != null && !reason.isBlank()) {
            st.lastReason = reason;
            if (data != null) {
                data.setLastDecisionReason(reason);
            }
        }
        st.lastDecisionMs = System.currentTimeMillis();
    }

    public static void recordDecision(ZainSavedData data, Phase phase, String goalKey, String reason) {
        recordDecision(null, data, phase, goalKey, reason);
    }

    public static void beginTrackingAction(UUID entityId, String goalKey, BlockPos startPos, int startItemCount) {
        CycleState st = stateFor(entityId);
        st.trackedGoalKey = goalKey == null ? "" : goalKey;
        st.trackedStartPos = startPos == null ? BlockPos.ZERO : startPos.immutable();
        st.trackedStartItemCount = startItemCount;
        st.trackedStartMs = System.currentTimeMillis();
    }

    public static void beginTrackingAction(String goalKey, BlockPos startPos, int startItemCount) {
        beginTrackingAction(null, goalKey, startPos, startItemCount);
    }

    public static void resetEntityState(UUID entityId) {
        if (entityId == null) return;
        CycleState removed = STATES.remove(entityId);
        if (removed != null) removed.reset();
        if (entityId.equals(lastEntityId)) {
            lastEntityId = DEFAULT_ENTITY_ID;
        }
    }

    public static void resetSessionState() {
        STATES.clear();
        lastEntityId = DEFAULT_ENTITY_ID;
    }

    /**
     * Lightweight transition recorder. Never claims task success from generic
     * inventory growth or unrelated movement — authoritative task-specific verification
     * lives exclusively in {@link com.zainai.brain.ZainCognitiveEngine#verifyPendingAction}.
     */
    public static void verifyTrackedAction(UUID entityId, ZainSavedData data, String currentGoalKey, BlockPos nowPos, int nowItemCount) {
        CycleState st = stateFor(entityId);
        if (st.trackedGoalKey.isEmpty()) return;
        if (currentGoalKey != null && currentGoalKey.equals(st.trackedGoalKey)) return;

        long elapsedMs = System.currentTimeMillis() - st.trackedStartMs;
        String summary;

        if (elapsedMs > 45_000L) {
            summary = "Unverified transition off '" + st.trackedGoalKey + "' after " + (elapsedMs / 1000L) + "s";
            if (data != null && ZainConfig.COMMON.enableMistakeLearning.get()) {
                data.recordMistake("Transitioned off '" + st.trackedGoalKey + "' without task-specific completion — check route or prerequisites.");
            }
        } else {
            summary = "Switched cleanly from " + st.trackedGoalKey;
        }

        st.lastPhase = Phase.VERIFY;
        st.lastVerification = summary;
        st.trackedGoalKey = "";
        st.trackedStartPos = BlockPos.ZERO;
        st.trackedStartItemCount = -1;
        st.trackedStartMs = 0L;
    }

    public static void verifyTrackedAction(ZainSavedData data, String currentGoalKey, BlockPos nowPos, int nowItemCount) {
        verifyTrackedAction(null, data, currentGoalKey, nowPos, nowItemCount);
    }

    public static void recordLessonIfEnabled(UUID entityId, ZainSavedData data, String causeLesson) {
        if (data == null || causeLesson == null || causeLesson.isBlank()) return;
        if (!ZainConfig.COMMON.enableMistakeLearning.get()) return;
        CycleState st = stateFor(entityId);
        st.lastPhase = Phase.REMEMBER;
        st.lastVerification = "Lesson recorded";
        data.recordMistake(causeLesson);
    }

    public static void recordLessonIfEnabled(ZainSavedData data, String causeLesson) {
        recordLessonIfEnabled(null, data, causeLesson);
    }

    public static String buildSnapshotSummary(UUID entityId, ZainSavedData data) {
        CycleState st = stateFor(entityId);
        String reason = !st.lastReason.isBlank() ? st.lastReason
            : (data != null && !data.getLastDecisionReason().isBlank() ? data.getLastDecisionReason() : "Observing world");
        return "Cycle[" + st.lastPhase.name() + "] Goal=" + st.lastGoalKey
            + " | Why: " + reason
            + " | Verify: " + st.lastVerification;
    }

    public static String buildSnapshotSummary(ZainSavedData data) {
        return buildSnapshotSummary(null, data);
    }

    public static String buildExplanation(ZainEntity zain, ZainSavedData data) {
        CycleState st = stateFor(zain != null ? zain.getUUID() : null);
        String task = zain != null ? zain.getCurrentTask() : "";
        String safeTask = (task == null || task.isBlank())
            ? (zain != null ? zain.getZainState().getLabel() : "Idle")
            : task;
        String reason = (data != null && !data.getLastDecisionReason().isBlank())
            ? data.getLastDecisionReason()
            : st.lastReason;
        String objPart = (data != null && !data.getSharedObjectiveTitle().isBlank())
            ? " | Shared goal: " + data.getSharedObjectiveTitle()
            : "";
        return safeTask + " — " + reason + objPart;
    }

    /**
     * Breaks a high-level shared objective into concrete, practical survival sub-steps.
     */
    public static List<String> breakdownSharedObjective(String rawGoal) {
        String g = rawGoal == null ? "" : rawGoal.trim().toLowerCase(Locale.ROOT);
        List<String> steps = new ArrayList<>();
        if (g.contains("house") || g.contains("cottage") || g.contains("ghar") || g.contains("shelter")) {
            steps.add("Select or mark flat building area with Builder Wand");
            steps.add("Audit chest stock and gather missing wood & cobblestone");
            steps.add("Prepare foundation and flatten terrain");
            steps.add("Build walls, roof, door, and light interior");
        } else if (g.contains("castle") || g.contains("fort") || g.contains("qila")) {
            steps.add("Survey high ground & save Castle Area preset");
            steps.add("Stockpile stone/cobblestone & iron tools");
            steps.add("Build outer perimeter walls and corner towers");
            steps.add("Light perimeter and secure protected region");
        } else if (g.contains("nether")) {
            steps.add("Upgrade armor & tools to Iron/Diamond");
            steps.add("Gather obsidian, flint & steel, food, and gold piece");
            steps.add("Build & protect Nether portal hub");
            steps.add("Request owner approval before entering Nether");
        } else if (g.contains("cave") || g.contains("mine") || g.contains("mining")) {
            steps.add("Pack torches, food, pickaxes, and spare blocks");
            steps.add("Scout safe cave entrance & avoid remembered lava spots");
            steps.add("Mine target ores and light dark branches");
            steps.add("Return home and deposit collected ores into chests");
        } else if (g.contains("village")) {
            steps.add("Pack food & travel gear for daytime scouting");
            steps.add("Explore unvisited chunks avoiding danger/trap memory");
            steps.add("Save village coordinates to landmarks & notify owner");
            steps.add("Check trades & protect villagers from raids/mobs");
        } else if (g.contains("farm") || g.contains("kheti")) {
            steps.add("Choose flat area near water source");
            steps.add("Collect seeds, hoe, and fence materials");
            steps.add("Plant crops, light farm area, and store surplus food");
        } else if (g.contains("gear") || g.contains("armor") || g.contains("diamond") || g.contains("equipment")) {
            steps.add("Audit backpack & chests for iron/diamonds/fuel");
            steps.add("Mine missing iron at Y=16 or diamonds at Y=-58");
            steps.add("Smelt raw ores and craft upgraded armor/weapons");
            steps.add("Enchant & repair best gear when enchanting setup ready");
        } else {
            steps.add("Assess available resources in backpack & chests");
            steps.add("Gather missing materials safely");
            steps.add("Coordinate with teammate to complete: " + (rawGoal == null ? "objective" : rawGoal.trim()));
        }
        return steps;
    }
}
