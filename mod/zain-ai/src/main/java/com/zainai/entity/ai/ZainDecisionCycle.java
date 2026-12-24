package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Explicit lightweight 7-phase autonomous decision cycle:
 * OBSERVE -> UNDERSTAND -> PLAN -> PRIORITIZE -> EXECUTE -> VERIFY -> REMEMBER.
 *
 * <p>Reuses {@link ZainSavedData#getRecentMistakes()} for bounded mistake-learning memory
 * and provides transparent explanations for natural chat ("why are you doing that?").
 * Never modifies code, never fakes task completion, and runs with zero heavy allocations.</p>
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

    private static volatile Phase lastPhase = Phase.OBSERVE;
    private static volatile String lastGoalKey = "idle";
    private static volatile String lastReason = "Monitoring surroundings and teammate";
    private static volatile String lastVerification = "Ready";
    private static volatile long lastDecisionMs = 0L;

    // Lightweight snapshot for action verification (single companion)
    private static volatile String trackedGoalKey = "";
    private static volatile BlockPos trackedStartPos = BlockPos.ZERO;
    private static volatile int trackedStartItemCount = -1;
    private static volatile long trackedStartMs = 0L;

    private ZainDecisionCycle() {}

    public static void recordDecision(ZainSavedData data, Phase phase, String goalKey, String reason) {
        if (phase != null) lastPhase = phase;
        if (goalKey != null && !goalKey.isBlank()) lastGoalKey = goalKey;
        if (reason != null && !reason.isBlank()) {
            lastReason = reason;
            if (data != null) {
                data.setLastDecisionReason(reason);
            }
        }
        lastDecisionMs = System.currentTimeMillis();
    }

    public static void beginTrackingAction(String goalKey, BlockPos startPos, int startItemCount) {
        trackedGoalKey = goalKey == null ? "" : goalKey;
        trackedStartPos = startPos == null ? BlockPos.ZERO : startPos.immutable();
        trackedStartItemCount = startItemCount;
        trackedStartMs = System.currentTimeMillis();
    }

    /**
     * Verifies whether a tracked goal genuinely progressed (items gained or distance covered).
     * Never claims completion if the real counter did not improve.
     */
    public static void verifyTrackedAction(ZainSavedData data, String currentGoalKey, BlockPos nowPos, int nowItemCount) {
        if (trackedGoalKey.isEmpty()) return;
        if (currentGoalKey != null && currentGoalKey.equals(trackedGoalKey)) return;

        long elapsedMs = System.currentTimeMillis() - trackedStartMs;
        boolean verified = false;
        String summary;

        if (trackedStartItemCount >= 0 && nowItemCount > trackedStartItemCount) {
            int gained = nowItemCount - trackedStartItemCount;
            verified = true;
            summary = "Verified +" + gained + " items for " + trackedGoalKey;
        } else if (nowPos != null && trackedStartPos.distSqr(nowPos) >= 36.0D) {
            verified = true;
            summary = "Verified travel to new area for " + trackedGoalKey;
        } else if (elapsedMs > 45_000L) {
            summary = "Unverified progress on " + trackedGoalKey + " after " + (elapsedMs / 1000L) + "s";
            if (data != null && ZainConfig.COMMON.enableMistakeLearning.get()) {
                data.recordMistake("No measurable progress on '" + trackedGoalKey + "' — re-plan route or check resources.");
            }
        } else {
            summary = "Switched cleanly from " + trackedGoalKey;
        }

        lastPhase = verified ? Phase.REMEMBER : Phase.VERIFY;
        lastVerification = summary;
        trackedGoalKey = "";
        trackedStartItemCount = -1;
    }

    public static void recordLessonIfEnabled(ZainSavedData data, String causeLesson) {
        if (data == null || causeLesson == null || causeLesson.isBlank()) return;
        if (!ZainConfig.COMMON.enableMistakeLearning.get()) return;
        lastPhase = Phase.REMEMBER;
        lastVerification = "Lesson recorded";
        data.recordMistake(causeLesson);
    }

    public static String buildSnapshotSummary(ZainSavedData data) {
        String reason = !lastReason.isBlank() ? lastReason
            : (data != null && !data.getLastDecisionReason().isBlank() ? data.getLastDecisionReason() : "Observing world");
        return "Cycle[" + lastPhase.name() + "] Goal=" + lastGoalKey
            + " | Why: " + reason
            + " | Verify: " + lastVerification;
    }

    public static String buildExplanation(ZainEntity zain, ZainSavedData data) {
        String task = zain.getCurrentTask();
        String safeTask = (task == null || task.isBlank()) ? zain.getZainState().getLabel() : task;
        String reason = (data != null && !data.getLastDecisionReason().isBlank())
            ? data.getLastDecisionReason()
            : lastReason;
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
