package com.zainai.brain;

import com.zainai.building.BuildPlan;
import com.zainai.config.ZainConfig;
import com.zainai.data.SkillType;
import com.zainai.data.ZainPersonality;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import com.zainai.entity.ai.MinecraftGameKnowledge;
import com.zainai.entity.ai.ZainCampaignManager;
import com.zainai.entity.ai.ZainDecisionCycle;
import com.zainai.entity.ai.ZainInventoryManager;
import com.zainai.entity.ai.ZainResourcePlanner;
import com.zainai.entity.ai.ZainTeamworkCoordinator;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * ZAIN BRAIN 2.0 — Central Intelligence & Task Arbitration Hub.
 *
 * <p>Unifies existing specialized systems (survival, combat, navigation, building, mining,
 * farming, exploration, social, teamwork, inventory, resource economy, decision cycle,
 * personal life, and kingdom management) under ONE persistent task board, goal generator,
 * Adventure Journal, GPS/waypoint registry, and personality-weighted priority engine.</p>
 *
 * <p>Strict design rules:
 * - Zero duplicate AI goals or entities; called by existing ZainAutonomousBrainGoal & commands.
 * - Never conjures free items or claims unobserved discoveries.
 * - Immediate survival threats and direct owner commands ALWAYS preempt autonomous tasks.
 * - Pauses interrupted tasks cleanly with resume info instead of dropping progress.
 * - All persistent lists are bounded for long-term world performance.</p>
 */
public final class ZainBrainCore {
    public enum TaskState {
        IDLE,
        THINKING,
        PLANNING,
        WAITING_FOR_APPROVAL,
        APPROVED,
        EXECUTING,
        VERIFYING,
        PAUSED,
        WAITING,
        WAITING_FOR_RESOURCES,
        RETURNING,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    public enum JournalType {
        DISCOVERY,
        VILLAGE,
        MINE,
        STRUCTURE,
        RESOURCE,
        BUILD,
        DANGER,
        OWNER_ADVENTURE,
        NAV_FAIL,
        SURVIVAL
    }

    public static final class BrainTask {
        public final String id;
        public String objective;
        public int priority; // 0..100 (100 = critical survival, 90 = owner cmd, 60 = kingdom, 40 = personal)
        public TaskState status;
        public String requiredMaterials;
        public String requiredSkill;
        public String dimensionId;
        public BlockPos location;
        public int progress;
        public int maxProgress;
        public String difficulty;
        public String failureReason;
        public String resumeGoalKey;
        public String resumeTarget;
        public boolean kingdomTask;
        public long createdDay;
        public String reason;
        public String currentMaterials;
        public String missingMaterials;
        public String executionSteps;
        public int currentStepIndex;
        public String expectedResult;
        public String completionCondition;
        public boolean approvalRequired;

        public BrainTask(
            String id,
            String objective,
            int priority,
            TaskState status,
            String requiredMaterials,
            String requiredSkill,
            String dimensionId,
            BlockPos location,
            int progress,
            int maxProgress,
            String difficulty,
            String failureReason,
            String resumeGoalKey,
            String resumeTarget,
            boolean kingdomTask,
            long createdDay
        ) {
            this(id, objective, priority, status, requiredMaterials, requiredSkill, dimensionId, location,
                progress, maxProgress, difficulty, failureReason, resumeGoalKey, resumeTarget, kingdomTask, createdDay,
                "", "", "", "", 0, "", "", false);
        }

        public BrainTask(
            String id,
            String objective,
            int priority,
            TaskState status,
            String requiredMaterials,
            String requiredSkill,
            String dimensionId,
            BlockPos location,
            int progress,
            int maxProgress,
            String difficulty,
            String failureReason,
            String resumeGoalKey,
            String resumeTarget,
            boolean kingdomTask,
            long createdDay,
            String reason,
            String currentMaterials,
            String missingMaterials,
            String executionSteps,
            int currentStepIndex,
            String expectedResult,
            String completionCondition,
            boolean approvalRequired
        ) {
            this.id = id == null || id.isBlank() ? "T0" : id;
            this.objective = safe(objective, 140);
            this.priority = Math.max(0, Math.min(100, priority));
            this.status = status == null ? TaskState.PLANNING : status;
            this.requiredMaterials = safe(requiredMaterials, 120);
            this.requiredSkill = safe(requiredSkill, 32);
            this.dimensionId = dimensionId == null || dimensionId.isBlank() ? "minecraft:overworld" : dimensionId;
            this.location = location == null ? null : location.immutable();
            this.progress = Math.max(0, progress);
            this.maxProgress = Math.max(1, maxProgress);
            this.difficulty = safe(difficulty == null || difficulty.isBlank() ? "normal" : difficulty, 24);
            this.failureReason = safe(failureReason, 120);
            this.resumeGoalKey = safe(resumeGoalKey, 48);
            this.resumeTarget = safe(resumeTarget, 64);
            this.kingdomTask = kingdomTask;
            this.createdDay = Math.max(1L, createdDay);
            this.reason = safe(reason, 120);
            this.currentMaterials = safe(currentMaterials, 120);
            this.missingMaterials = safe(missingMaterials, 120);
            this.executionSteps = safe(executionSteps, 200);
            this.currentStepIndex = Math.max(0, currentStepIndex);
            this.expectedResult = safe(expectedResult, 120);
            this.completionCondition = safe(completionCondition, 120);
            this.approvalRequired = approvalRequired;
        }

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putString("Id", id);
            t.putString("Obj", objective);
            t.putInt("Pri", priority);
            t.putString("St", status.name());
            t.putString("Mat", requiredMaterials);
            t.putString("Skill", requiredSkill);
            t.putString("Dim", dimensionId);
            if (location != null) t.putLong("Pos", location.asLong());
            t.putInt("Prog", progress);
            t.putInt("Max", maxProgress);
            t.putString("Diff", difficulty);
            t.putString("Fail", failureReason);
            t.putString("ResKey", resumeGoalKey);
            t.putString("ResTgt", resumeTarget);
            t.putBoolean("King", kingdomTask);
            t.putLong("Day", createdDay);
            if (!reason.isEmpty()) t.putString("Reason", reason);
            if (!currentMaterials.isEmpty()) t.putString("CurMat", currentMaterials);
            if (!missingMaterials.isEmpty()) t.putString("MissMat", missingMaterials);
            if (!executionSteps.isEmpty()) t.putString("Steps", executionSteps);
            if (currentStepIndex > 0) t.putInt("StepIdx", currentStepIndex);
            if (!expectedResult.isEmpty()) t.putString("ExpRes", expectedResult);
            if (!completionCondition.isEmpty()) t.putString("DoneCond", completionCondition);
            if (approvalRequired) t.putBoolean("ApprReq", true);
            return t;
        }

        public static BrainTask fromTag(CompoundTag t) {
            TaskState st = TaskState.PLANNING;
            try { st = TaskState.valueOf(t.getString("St")); } catch (IllegalArgumentException ignored) {}
            BlockPos pos = t.contains("Pos") ? BlockPos.of(t.getLong("Pos")) : null;
            return new BrainTask(
                t.getString("Id"),
                t.getString("Obj"),
                t.getInt("Pri"),
                st,
                t.getString("Mat"),
                t.getString("Skill"),
                t.getString("Dim"),
                pos,
                t.getInt("Prog"),
                t.getInt("Max"),
                t.getString("Diff"),
                t.getString("Fail"),
                t.getString("ResKey"),
                t.getString("ResTgt"),
                t.getBoolean("King"),
                Math.max(1L, t.getLong("Day")),
                t.getString("Reason"),
                t.getString("CurMat"),
                t.getString("MissMat"),
                t.getString("Steps"),
                t.getInt("StepIdx"),
                t.getString("ExpRes"),
                t.getString("DoneCond"),
                t.getBoolean("ApprReq")
            );
        }

        public String toShortLine() {
            String loc = location != null ? " @ " + location.toShortString() : "";
            String fail = !failureReason.isEmpty() ? " [fail: " + failureReason + "]" : "";
            return "[" + id + " " + status.name() + " P" + priority + "] "
                + objective + " (" + progress + "/" + maxProgress + ")" + loc + fail;
        }
    }

    public record JournalEntry(JournalType type, String text, String dimensionId, BlockPos pos, long worldDay) {
        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putString("Type", type.name());
            t.putString("Text", safe(text, 160));
            t.putString("Dim", dimensionId == null ? "minecraft:overworld" : dimensionId);
            if (pos != null) t.putLong("Pos", pos.asLong());
            t.putLong("Day", worldDay);
            return t;
        }

        public static JournalEntry fromTag(CompoundTag t) {
            JournalType jt = JournalType.DISCOVERY;
            try { jt = JournalType.valueOf(t.getString("Type")); } catch (IllegalArgumentException ignored) {}
            BlockPos p = t.contains("Pos") ? BlockPos.of(t.getLong("Pos")) : null;
            return new JournalEntry(jt, t.getString("Text"), t.getString("Dim"), p, Math.max(1L, t.getLong("Day")));
        }

        public String toShortLine() {
            String p = pos != null ? " (" + pos.toShortString() + ")" : "";
            return "Day " + worldDay + " [" + type.name() + "] " + text + p;
        }
    }

    public record NamedLocation(String name, String category, String dimensionId, BlockPos pos, boolean observed, long worldDay) {
        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putString("Name", safe(name, 48));
            t.putString("Cat", safe(category, 24));
            t.putString("Dim", dimensionId == null ? "minecraft:overworld" : dimensionId);
            if (pos != null) t.putLong("Pos", pos.asLong());
            t.putBoolean("Obs", observed);
            t.putLong("Day", worldDay);
            return t;
        }

        public static NamedLocation fromTag(CompoundTag t) {
            BlockPos p = t.contains("Pos") ? BlockPos.of(t.getLong("Pos")) : BlockPos.ZERO;
            return new NamedLocation(
                t.getString("Name"),
                t.getString("Cat"),
                t.getString("Dim"),
                p,
                t.getBoolean("Obs"),
                Math.max(1L, t.getLong("Day"))
            );
        }

        public String toShortLine() {
            return name + " [" + category + "] " + pos.toShortString() + " (" + shortDim(dimensionId) + ")";
        }
    }

    public record BrainSnapshot(
        long worldDay,
        ZainPersonality.PersonalityProfile profile,
        boolean paused,
        int independenceLevel,
        String activeFocus,
        String shortageSummary,
        String teamSummary,
        String nextTaskSummary
    ) {}

    private ZainBrainCore() {}

    // ---- Central Autonomy Pause / Control ----

    public static boolean isAutonomyPaused(ZainSavedData data) {
        return data.isAutonomyPaused() || ZainConfig.COMMON.autonomyPausedDefault.get();
    }

    public static ZainPersonality.PersonalityProfile getEffectiveProfile(ZainSavedData data) {
        String stored = data.getPersonalityProfile();
        if (stored == null || stored.isBlank()) {
            return ZainPersonality.PersonalityProfile.fromString(ZainConfig.COMMON.defaultPersonality.get());
        }
        return ZainPersonality.PersonalityProfile.fromString(stored);
    }

    // ---- Central Observation & Cross-System Arbitration ----

    public static BrainSnapshot evaluateCycle(ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner) {
        long day = ZainCampaignManager.getWorldDay(sl);
        ZainPersonality.PersonalityProfile profile = getEffectiveProfile(data);
        boolean paused = isAutonomyPaused(data);
        int independence = ZainConfig.COMMON.independenceLevel.get();

        // 1. Update kingdom & base storage awareness without expensive world scans every tick
        String shortage = analyzeResourceShortage(zain, sl, data, profile);

        // 2. Refresh non-repetitive daily long-term objectives once per MC day
        if (!paused && ZainConfig.COMMON.enableDailyGoals.get() && data.getLastAutonomousGoalDay() < day) {
            generateLongTermGoals(zain, sl, data, profile, shortage, day);
            data.setLastAutonomousGoalDay(day);
        }

        // 3. Evaluate owner teamwork & award small legitimate Teamwork XP when actually cooperating
        ZainTeamworkCoordinator.TeamworkSignal team = ZainTeamworkCoordinator.evaluateOwnerActivity(zain, sl, owner);
        if (owner != null && (team.activity() == ZainTeamworkCoordinator.OwnerActivity.MINING
            || team.activity() == ZainTeamworkCoordinator.OwnerActivity.BUILDING
            || team.activity() == ZainTeamworkCoordinator.OwnerActivity.FARMING
            || team.activity() == ZainTeamworkCoordinator.OwnerActivity.COMBAT_DANGER)) {
            if (sl.getGameTime() % 600L == 0L) {
                zain.awardSkillXp(SkillType.TEAMWORK, 4, "cooperating with owner (" + team.activity().name().toLowerCase(Locale.ROOT) + ")");
            }
        }

        // 4. Sync active BuildPlan progress into central Task Board
        BuildPlan plan = data.getActiveBuildPlan();
        if (plan != null && !plan.isComplete()) {
            ensureBuildPlanTask(data, plan, sl.dimension().location().toString(), day);
        }

        BrainTask next = getHighestPriorityRunnableTask(data);
        String nextSummary = next != null ? next.toShortLine() : "No queued Brain 2.0 tasks";
        String focus = paused ? "PAUSED by owner" : (shortage.equals("none") ? "Stable / Advancing goals" : "Shortage: " + shortage);

        return new BrainSnapshot(day, profile, paused, independence, focus, shortage, team.summary(), nextSummary);
    }

    public static String analyzeResourceShortage(ZainEntity zain, ServerLevel sl, ZainSavedData data, ZainPersonality.PersonalityProfile profile) {
        SimpleContainer inv = zain.getBackpack();
        int wood = ZainResourcePlanner.countAllWoodValue(inv);
        int cobble = ZainResourcePlanner.countCobbleAndStone(inv);
        int iron = ZainResourcePlanner.countIron(inv);
        int food = ZainResourcePlanner.countAllFood(inv);
        int fuel = ZainResourcePlanner.countFuel(inv);

        int bBonus = profile.getBuildingReserveBonus();
        int cBonus = profile.getCombatGearBonus();
        int fBonus = profile.getFoodReserveBonus();

        List<String> lows = new ArrayList<>();
        if (food < ZainConfig.COMMON.minFoodTarget.get() + fBonus) lows.add("food");
        if (wood < ZainConfig.COMMON.minWoodTarget.get() + bBonus) lows.add("wood");
        if (cobble < ZainConfig.COMMON.minCobbleTarget.get() + bBonus) lows.add("cobblestone");
        if (fuel < ZainConfig.COMMON.minCoalTarget.get()) lows.add("coal/fuel");
        if (iron < ZainConfig.COMMON.minIronTarget.get() + cBonus) lows.add("iron");
        return lows.isEmpty() ? "none" : String.join(", ", lows);
    }

    // ---- Task Lifecycle: Create, Pause, Resume, Complete, Fail ----

    public static BrainTask createOrReuseTask(
        ZainSavedData data,
        String objective,
        int priority,
        String requiredMaterials,
        String requiredSkill,
        String dimId,
        BlockPos pos,
        int maxProgress,
        String difficulty,
        String resumeKey,
        String resumeTarget,
        boolean kingdomTask,
        long worldDay
    ) {
        String normObj = safe(objective, 140);
        // Prevent duplicate/endless repetitive tasks!
        for (BrainTask existing : data.getBrainTasks()) {
            if (existing.objective.equalsIgnoreCase(normObj)
                && (existing.status == TaskState.PLANNING
                    || existing.status == TaskState.EXECUTING
                    || existing.status == TaskState.PAUSED
                    || existing.status == TaskState.WAITING)) {
                return existing;
            }
        }
        String id = data.allocateNextTaskId();
        BrainTask task = new BrainTask(
            id, normObj, priority, TaskState.PLANNING, requiredMaterials, requiredSkill,
            dimId, pos, 0, Math.max(1, maxProgress), difficulty, "", resumeKey, resumeTarget, kingdomTask, worldDay
        );
        data.upsertBrainTask(task);
        return task;
    }

    /** Safely pauses the currently executing task so urgent survival/owner commands can run first. */
    public static BrainTask pauseActiveTask(ZainSavedData data, String reason) {
        for (BrainTask t : data.getBrainTasks()) {
            if (t.status == TaskState.EXECUTING) {
                t.status = TaskState.PAUSED;
                t.failureReason = safe(reason, 120);
                data.setDirty();
                ZainDecisionCycle.recordDecision(data, ZainDecisionCycle.Phase.PRIORITIZE, "task:pause:" + t.id,
                    "Paused '" + t.objective + "' — " + t.failureReason);
                return t;
            }
        }
        return null;
    }

    /** Resumes the highest-priority paused task when safe and still relevant. */
    public static BrainTask getResumableTask(ZainSavedData data) {
        return data.getBrainTasks().stream()
            .filter(t -> t.status == TaskState.PAUSED && !t.resumeGoalKey.isEmpty())
            .max(Comparator.comparingInt(t -> t.priority))
            .orElse(null);
    }

    public static BrainTask getHighestPriorityRunnableTask(ZainSavedData data) {
        return data.getBrainTasks().stream()
            .filter(t -> t.status == TaskState.EXECUTING || t.status == TaskState.APPROVED || t.status == TaskState.PAUSED || t.status == TaskState.PLANNING)
            .max(Comparator.comparingInt(t -> (t.status == TaskState.EXECUTING ? 200 : t.status == TaskState.APPROVED ? 160 : t.status == TaskState.PAUSED ? 120 : 0) + t.priority))
            .orElse(null);
    }

    /** Returns true if a proposal with the same objective was recently declined so Zain does not re-ask endlessly. */
    public static boolean isTaskDeclined(ZainSavedData data, String objectiveHint) {
        if (data == null || objectiveHint == null || objectiveHint.isBlank()) return false;
        String key = objectiveHint.trim().toLowerCase(Locale.ROOT);
        for (BrainTask t : data.getBrainTasks()) {
            if (t.status == TaskState.CANCELLED && t.objective.toLowerCase(Locale.ROOT).contains(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Proposes a structured major task for owner approval (OBSERVE -> PLAN -> WAIT_FOR_APPROVAL -> EXECUTE -> VERIFY).
     * Does NOT start execution until approved, and avoids repeating already-pending or declined tasks.
     */
    public static BrainTask proposeTaskForApproval(
        ZainEntity zain,
        ServerLevel sl,
        ZainSavedData data,
        String objective,
        String reason,
        String requiredMaterials,
        String currentMaterials,
        String missingMaterials,
        String executionSteps,
        String expectedResult,
        String completionCondition,
        int priority,
        String resumeKey,
        String resumeTarget,
        int maxProgress,
        BlockPos destination
    ) {
        if (isTaskDeclined(data, objective)) return null;
        for (BrainTask existing : data.getBrainTasks()) {
            if (existing.objective.equalsIgnoreCase(safe(objective, 140))
                && (existing.status == TaskState.WAITING_FOR_APPROVAL
                    || existing.status == TaskState.APPROVED
                    || existing.status == TaskState.EXECUTING)) {
                return existing;
            }
        }
        String dimId = sl != null ? sl.dimension().location().toString() : "minecraft:overworld";
        long day = sl != null ? ZainCampaignManager.getWorldDay(sl) : 1L;
        String id = data.allocateNextTaskId();
        BrainTask task = new BrainTask(
            id, objective, priority, TaskState.WAITING_FOR_APPROVAL, requiredMaterials, "SURVIVAL",
            dimId, destination, 0, Math.max(1, maxProgress), "medium", "", resumeKey, resumeTarget, false, day,
            reason, currentMaterials, missingMaterials, executionSteps, 0, expectedResult, completionCondition, true
        );
        data.upsertBrainTask(task);
        data.setPendingPermission("task:" + id, task.objective);
        if (zain != null) {
            String prompt = buildApprovalPrompt(task);
            zain.setCurrentTask("Awaiting approval: " + task.objective);
            zain.sendChatToOwner(prompt, ZainMood.CURIOUS, data.getLanguagePreference());
            zain.syncSnapshotToOwner();
        }
        return task;
    }

    public static String buildApprovalPrompt(BrainTask t) {
        StringBuilder sb = new StringBuilder();
        sb.append("[Plan ").append(t.id).append("] ").append(t.objective);
        if (!t.reason.isEmpty()) sb.append(" — ").append(t.reason);
        sb.append("\nRequired: ").append(t.requiredMaterials.isEmpty() ? "standard gear" : t.requiredMaterials);
        if (!t.currentMaterials.isEmpty()) sb.append(" | Have: ").append(t.currentMaterials);
        if (!t.missingMaterials.isEmpty()) sb.append(" | Missing: ").append(t.missingMaterials);
        if (!t.expectedResult.isEmpty()) sb.append("\nGoal: ").append(t.expectedResult);
        sb.append("\nApprove? Say 'yes' / 'ok' or /zain approve (Decline: 'no' / /zain deny)");
        return sb.toString();
    }

    /**
     * Approves a waiting task and physically dispatches execution inside Minecraft.
     */
    public static boolean approveTask(ZainEntity zain, ServerPlayer player, ServerLevel sl, ZainSavedData data, String taskIdOrNull) {
        BrainTask target = null;
        for (BrainTask t : data.getBrainTasks()) {
            if (t.status == TaskState.WAITING_FOR_APPROVAL
                && (taskIdOrNull == null || taskIdOrNull.isBlank() || t.id.equalsIgnoreCase(taskIdOrNull))) {
                target = t;
                break;
            }
        }
        if (target == null) return false;
        target.status = TaskState.APPROVED;
        target.failureReason = "";
        data.setDirty();
        if (zain != null && sl != null) {
            ZainDecisionCycle.recordDecision(zain.getUUID(), data, ZainDecisionCycle.Phase.EXECUTE, "task:" + target.id,
                "Approved by owner: " + target.objective);
            target.status = TaskState.EXECUTING;
            data.setDirty();
            String rk = target.resumeGoalKey == null ? "" : target.resumeGoalKey.toLowerCase(Locale.ROOT);
            if (rk.startsWith("mine:")) {
                String ore = target.resumeTarget.isEmpty() ? rk.substring("mine:".length()) : target.resumeTarget;
                int count = Math.max(4, target.maxProgress);
                ZainDecisionCycle.beginTrackingAction(zain.getUUID(), rk, zain.blockPosition(), ZainInventoryManager.countAllItems(zain.getBackpack()));
                ZainInventoryManager.equipBestToolForMineTarget(zain, ore);
                zain.setAutonomousTaskActive(false);
                zain.setRequestedMineTarget(ore);
                zain.setRequestedMineCount(count);
                zain.setZainState(ZainState.MINE);
                zain.setCurrentTask("Task " + target.id + ": mining " + ore + " x" + count);
            } else if ("build".equals(rk)) {
                BuildPlan plan = data.getActiveBuildPlan();
                if (plan != null) {
                    plan.setApproved(true);
                    data.setActiveBuildPlan(plan);
                }
                zain.setZainState(ZainState.BUILD);
                zain.setCurrentTask("Task " + target.id + ": building");
            } else if ("farm".equals(rk)) {
                zain.setZainState(ZainState.FARM);
                zain.setCurrentTask("Task " + target.id + ": farming");
            } else if ("explore".equals(rk)) {
                zain.setZainState(ZainState.EXPLORE);
                zain.setCurrentTask("Task " + target.id + ": exploring");
            } else {
                zain.setCurrentTask("Executing task " + target.id + ": " + target.objective);
            }
            zain.syncSnapshotToOwner();
        }
        return true;
    }

    /**
     * Cancels a waiting task without deleting history so Zain remembers the owner's refusal.
     */
    public static boolean declineTask(ZainEntity zain, ZainSavedData data, String taskIdOrNull) {
        for (BrainTask t : data.getBrainTasks()) {
            if (t.status == TaskState.WAITING_FOR_APPROVAL
                && (taskIdOrNull == null || taskIdOrNull.isBlank() || t.id.equalsIgnoreCase(taskIdOrNull))) {
                t.status = TaskState.CANCELLED;
                t.failureReason = "Declined by owner";
                data.setDirty();
                if (zain != null) {
                    zain.setZainState(ZainState.FOLLOW);
                    zain.setCurrentTask("Declined task " + t.id);
                    zain.syncSnapshotToOwner();
                }
                return true;
            }
        }
        return false;
    }

    public static boolean completeTaskByObjectiveHint(ZainSavedData data, String keyword, ServerLevel sl) {
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        for (BrainTask t : data.getBrainTasks()) {
            if ((t.status == TaskState.EXECUTING || t.status == TaskState.PLANNING || t.status == TaskState.PAUSED)
                && (kw.isEmpty() || t.objective.toLowerCase(Locale.ROOT).contains(kw) || t.id.equalsIgnoreCase(kw))) {
                t.status = TaskState.COMPLETED;
                t.progress = t.maxProgress;
                t.failureReason = "";
                data.incrementCompletedTaskCount();
                data.setDirty();
                long day = sl != null ? ZainCampaignManager.getWorldDay(sl) : t.createdDay;
                data.addJournalEntry(new JournalEntry(
                    t.kingdomTask ? JournalType.BUILD : JournalType.SURVIVAL,
                    "Completed task " + t.id + ": " + t.objective,
                    t.dimensionId,
                    t.location,
                    day
                ));
                return true;
            }
        }
        return false;
    }

    public static void failTask(ZainSavedData data, String taskId, String reason, ServerLevel sl) {
        for (BrainTask t : data.getBrainTasks()) {
            if (t.id.equalsIgnoreCase(taskId)) {
                t.status = TaskState.FAILED;
                t.failureReason = safe(reason, 120);
                data.incrementFailedTaskCount();
                data.setDirty();
                ZainDecisionCycle.recordLessonIfEnabled(data, "Task " + t.id + " ('" + t.objective + "') failed: " + t.failureReason);
                if (sl != null) {
                    data.addJournalEntry(new JournalEntry(
                        JournalType.NAV_FAIL,
                        "Failed task " + t.id + ": " + t.objective + " (" + t.failureReason + ")",
                        t.dimensionId,
                        t.location,
                        ZainCampaignManager.getWorldDay(sl)
                    ));
                }
                return;
            }
        }
    }

    private static void ensureBuildPlanTask(ZainSavedData data, BuildPlan plan, String dimId, long day) {
        String obj = "Complete construction: " + plan.getName();
        BrainTask task = createOrReuseTask(
            data, obj, plan.isApproved() ? 72 : 52, "blocks per blueprint", "BUILDING",
            dimId, plan.getOrigin(), Math.max(1, plan.getSteps().size()), "medium", "build", plan.getName(), true, day
        );
        task.progress = Math.min(task.maxProgress, Math.max(0, plan.getCurrentIndex()));
        if (task.status != TaskState.PAUSED && task.status != TaskState.CANCELLED && task.status != TaskState.COMPLETED) {
            task.status = plan.isApproved() ? TaskState.EXECUTING : TaskState.WAITING;
        }
        data.setDirty();
    }

    // ---- Non-Repetitive Long-Term Goal Generator ----

    public static void generateLongTermGoals(
        ZainEntity zain,
        ServerLevel sl,
        ZainSavedData data,
        ZainPersonality.PersonalityProfile profile,
        String shortage,
        long day
    ) {
        String dimId = sl.dimension().location().toString();
        BlockPos sharedHome = data.getHome(dimId);
        BlockPos personalHome = data.getPersonalHomePos();
        BlockPos baseAnchor = sharedHome != null ? sharedHome : (personalHome != null ? personalHome : zain.blockPosition());

        // Count active non-finished tasks to prevent clutter/endless loops
        long openCount = data.getBrainTasks().stream()
            .filter(t -> t.status == TaskState.PLANNING || t.status == TaskState.EXECUTING || t.status == TaskState.PAUSED || t.status == TaskState.WAITING)
            .count();
        if (openCount >= 6) return;

        // 1. Resource shortage goal (always practical)
        if (shortage.contains("iron")) {
            createOrReuseTask(data, "Collect iron stock for upgraded gear",
                65 + (profile == ZainPersonality.PersonalityProfile.WARRIOR ? 12 : 0),
                "pickaxe, torches, food", "MINING", dimId, baseAnchor, 16, "medium", "mine:iron", "iron", true, day);
        } else if (shortage.contains("wood") || shortage.contains("cobblestone")) {
            createOrReuseTask(data, "Stockpile base building materials (" + shortage + ")",
                58 + (profile == ZainPersonality.PersonalityProfile.BUILDER ? 14 : 0),
                "axe/pickaxe", "RESOURCE_MANAGEMENT", dimId, baseAnchor, 24, "easy", "mine:wood", "wood", true, day);
        }

        // 2. Equipment improvement goal
        if (ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe") < 3 || ZainResourcePlanner.getArmorDefenseTotal(zain) < 12) {
            createOrReuseTask(data, "Improve equipment to Iron tier",
                62 + (profile == ZainPersonality.PersonalityProfile.WARRIOR ? 10 : 0),
                "iron ingots, sticks, coal", "CRAFTING", dimId, baseAnchor, 4, "medium", "mine:iron", "iron", false, day);
        }

        // 3. Personal Home / Base expansion (NEVER duplicate a shared home into an unwanted second base)
        if (ZainConfig.COMMON.enablePersonalLife.get() && openCount < 5) {
            if (sharedHome == null && personalHome == null) {
                createOrReuseTask(data, "Establish a safe personal living area & bed",
                    56, "wood, cobblestone, bed, chest", "BUILDING", dimId, zain.blockPosition(), 4, "medium", "home", "shelter", false, day);
            } else if (profile == ZainPersonality.PersonalityProfile.BUILDER) {
                createOrReuseTask(data, "Improve home storage room and lighting",
                    48, "planks, chests, torches", "BUILDING", dimId, baseAnchor, 4, "easy", "storage", "upgrade", true, day);
            }
        }

        // 4. Discovery & Exploration goals (weighted by personality)
        if (!data.getLandmarks().containsKey("village")
            && (profile == ZainPersonality.PersonalityProfile.EXPLORER || profile == ZainPersonality.PersonalityProfile.ADVENTUROUS || openCount < 3)) {
            createOrReuseTask(data, "Discover a nearby village and record GPS",
                45 + (profile == ZainPersonality.PersonalityProfile.EXPLORER ? 18 : 0),
                "food, shield, torches", "EXPLORATION", dimId, zain.blockPosition(), 1, "medium", "explore", "village", false, day);
        }

        // 5. Farming & Kingdom Defense
        if (ZainConfig.COMMON.enableKingdomManagement.get() && openCount < 5) {
            if (ZainResourcePlanner.countAllFood(zain.getBackpack()) < 10) {
                createOrReuseTask(data, "Improve farms & maintain food supply",
                    54, "seeds, hoe, water", "FARMING", dimId, baseAnchor, 8, "easy", "farm", "crops", true, day);
            } else if (profile == ZainPersonality.PersonalityProfile.WARRIOR) {
                createOrReuseTask(data, "Improve base defenses & perimeter lighting",
                    55, "torches, cobblestone, fences", "COMBAT", dimId, baseAnchor, 8, "medium", "explore", "perimeter", true, day);
            }
        }

        // 6. Nether Prep (asks approval before entering!)
        if (day >= 15 && ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe") >= 3
            && !"overworld".equals(data.getProgressionMode()) && openCount < 5) {
            createOrReuseTask(data, "Prepare supplies for Nether exploration (approval needed)",
                44, "obsidian, flint & steel, food, gold armor", "SURVIVAL", dimId, baseAnchor, 4, "hard", "nether", "prep", false, day);
        }
    }

    // ---- Personal Home Helpers (never overwrites owner protected areas or creates unnecessary 2nd base) ----

    public static String getPersonalHomeStatus(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        String dimId = sl.dimension().location().toString();
        BlockPos shared = data.getHome(dimId);
        BlockPos personal = data.getPersonalHomePos();
        if (personal != null) {
            return "Personal Home: " + personal.toShortString() + " (" + shortDim(data.getPersonalHomeDim()) + ")"
                + (shared != null ? " | Shared Base: " + shared.toShortString() : "");
        }
        if (shared != null) {
            return "Using shared base as home: " + shared.toShortString() + " (" + shortDim(dimId) + ") — avoiding unnecessary second base.";
        }
        return "No personal home or shared base assigned yet. Use /zain sethome or /zain personalhome set.";
    }

    public static String setPersonalHomeSafely(ServerPlayer player, ServerLevel sl, ZainSavedData data) {
        BlockPos pos = player.blockPosition();
        String dimId = sl.dimension().location().toString();
        if (data.isPositionInProtectedArea(dimId, pos) != null) {
            return "§cCannot set personal home inside a protected area! Move outside protected builds first.";
        }
        data.setPersonalHome(pos, dimId);
        data.addWaypoint(new NamedLocation("personal_home", "HOME", dimId, pos, true, ZainCampaignManager.getWorldDay(sl)));
        data.addJournalEntry(new JournalEntry(JournalType.BUILD, "Set personal living area at " + pos.toShortString(), dimId, pos, ZainCampaignManager.getWorldDay(sl)));
        return "§aPersonal home saved at §f" + pos.toShortString() + "§a (" + shortDim(dimId) + "). I'll protect and maintain it without overwriting your builds!";
    }

    // ---- Smart Learning & Safe Route Helpers ----

    public static boolean isDangerZoneNearby(ZainSavedData data, String dimId, BlockPos pos, double radius) {
        double rSq = radius * radius;
        for (NamedLocation loc : data.getDangerLocations()) {
            if (loc.dimensionId().equals(dimId) && loc.pos().distSqr(pos) <= rSq) {
                return true;
            }
        }
        return false;
    }

    public static String suggestSafeRouteHint(ZainSavedData data, String dimId, BlockPos from, BlockPos to) {
        if (from == null || to == null) return "unknown";
        int dx = to.getX() - from.getX();
        int dz = to.getZ() - from.getZ();
        int dist = (int) Math.round(Math.sqrt(dx * dx + dz * dz));
        long hazardsNearPath = data.getDangerLocations().stream()
            .filter(d -> d.dimensionId().equals(dimId))
            .filter(d -> d.pos().distSqr(from) <= (dist + 16) * (dist + 16))
            .count();
        return hazardsNearPath > 0
            ? dist + "m (CAUTION: " + hazardsNearPath + " remembered hazard(s) nearby — keep high ground/blocks ready)"
            : dist + "m (route clear of remembered hazards)";
    }

    // ---- Formatted Summaries for Commands & Gemini Context ----

    public static String buildBrainStatus(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        long day = ZainCampaignManager.getWorldDay(sl);
        ZainPersonality.PersonalityProfile profile = getEffectiveProfile(data);
        boolean paused = isAutonomyPaused(data);
        BrainTask top = getHighestPriorityRunnableTask(data);
        String diagPart = "";
        if (zain != null && sl != null) {
            MinecraftGameKnowledge.SurvivalDiagnosis diag = MinecraftGameKnowledge.diagnoseSurvival(zain, sl);
            MinecraftGameKnowledge.ProgressionStage prog = MinecraftGameKnowledge.evaluateProgression(zain, sl, data);
            diagPart = " | Survival: " + diag.primaryRisk() + " | Stage " + prog.stageNumber() + ": " + prog.stageName()
                + " | " + ZainUnifiedBrainEngine.buildStatusLine(zain.getUUID())
                + " | " + ZainCognitiveEngine.buildCognitiveSummary(zain.getUUID(), data);
        }
        return String.format(
            "Brain 2.0 | Day %d | Profile: %s | Independence: %d%% | Autonomy: %s | ActiveTask: %s | Tasks(done=%d, fail=%d) | Journal: %d | Waypoints: %d | Hazards: %d%s",
            day,
            profile.getLabel(),
            ZainConfig.COMMON.independenceLevel.get(),
            paused ? "PAUSED" : "ACTIVE",
            top != null ? top.id + ":" + top.status.name() + " " + top.objective : "idle",
            data.getCompletedTaskCount(),
            data.getFailedTaskCount(),
            data.getAdventureJournal().size(),
            data.getWaypoints().size(),
            data.getDangerLocations().size(),
            diagPart
        );
    }

    public static String buildTaskBoardSummary(ZainSavedData data) {
        List<BrainTask> tasks = data.getBrainTasks();
        if (tasks.isEmpty()) return "Task Board: empty — Brain 2.0 will plan goals automatically or use /zain objective set <goal>.";
        StringBuilder sb = new StringBuilder("=== ZAIN TASK BOARD (" + tasks.size() + ") ===\n");
        for (BrainTask t : tasks) {
            sb.append("- ").append(t.toShortLine()).append("\n");
        }
        return sb.toString().trim();
    }

    public static String buildKingdomSummary(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        long pending = data.getBrainTasks().stream().filter(t -> t.kingdomTask && t.status == TaskState.PLANNING).count();
        long active = data.getBrainTasks().stream().filter(t -> t.kingdomTask && t.status == TaskState.EXECUTING).count();
        long blocked = data.getBrainTasks().stream().filter(t -> t.kingdomTask && (t.status == TaskState.WAITING || t.status == TaskState.PAUSED)).count();
        String shortage = zain != null ? analyzeResourceShortage(zain, sl, data, getEffectiveProfile(data)) : "n/a (Zain offline)";
        BuildPlan bp = data.getActiveBuildPlan();
        int areas = data.getAreaPresets().size();
        int chests = data.getTotalIndexedChests();
        return String.format(
            "=== KINGDOM REPORT === Chests: %d | Saved Areas: %d | Active Build: %s | Kingdom Tasks: pending=%d, active=%d, blocked=%d | Shortages: %s | Structures Built: %d",
            chests,
            areas,
            bp != null && !bp.isComplete() ? bp.getName() + " (" + bp.getCurrentIndex() + "/" + bp.getSteps().size() + ")" : "none",
            pending, active, blocked,
            shortage,
            data.getStructuresBuiltCount()
        );
    }

    public static String buildJournalSummary(ZainSavedData data, JournalType filterType, int maxLines) {
        List<JournalEntry> entries = data.getAdventureJournal();
        List<String> lines = new ArrayList<>();
        for (int i = entries.size() - 1; i >= 0 && lines.size() < maxLines; i--) {
            JournalEntry e = entries.get(i);
            if (filterType == null || e.type() == filterType) {
                lines.add("- " + e.toShortLine());
            }
        }
        if (lines.isEmpty()) return "Adventure Journal: no matching observed events recorded yet.";
        return "=== ADVENTURE JOURNAL (" + lines.size() + ") ===\n" + String.join("\n", lines);
    }

    public static String buildLocationsAndMapSummary(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        String dimId = sl.dimension().location().toString();
        StringBuilder sb = new StringBuilder("=== SMART GPS & MAP (" + shortDim(dimId) + ") ===\n");
        if (zain != null) {
            sb.append("Zain: ").append(zain.blockPosition().toShortString()).append("\n");
        }
        if (data.getLastKnownOwnerPos() != null) {
            sb.append("Owner (last seen): ").append(data.getLastKnownOwnerPos().toShortString())
                .append(" (").append(shortDim(data.getLastKnownOwnerDim())).append(")\n");
        }
        BlockPos shared = data.getHome(dimId);
        if (shared != null) sb.append("Shared Base: ").append(shared.toShortString()).append("\n");
        if (data.getPersonalHomePos() != null) {
            sb.append("Personal Home: ").append(data.getPersonalHomePos().toShortString())
                .append(" (").append(shortDim(data.getPersonalHomeDim())).append(")\n");
        }
        for (Map.Entry<String, BlockPos> e : data.getLandmarks().entrySet()) {
            sb.append("Landmark [").append(e.getKey()).append("]: ").append(e.getValue().toShortString()).append("\n");
        }
        for (NamedLocation wp : data.getWaypoints()) {
            sb.append("Waypoint: ").append(wp.toShortLine()).append("\n");
        }
        if (!data.getDangerLocations().isEmpty()) {
            sb.append("Remembered Hazards: ").append(data.getDangerLocations().size()).append(" zone(s)\n");
        }
        return sb.toString().trim();
    }

    /** Compact context string injected into Gemini system instructions so replies reflect real Brain 2.0 state. */
    public static String buildPromptContext(ZainSavedData data) {
        ZainPersonality.PersonalityProfile profile = getEffectiveProfile(data);
        BrainTask top = getHighestPriorityRunnableTask(data);
        StringBuilder sb = new StringBuilder();
        sb.append("Profile=").append(profile.getLabel());
        sb.append(" | Autonomy=").append(isAutonomyPaused(data) ? "PAUSED" : "ACTIVE");
        if (top != null) {
            sb.append(" | TopTask=[").append(top.id).append(" ").append(top.status.name()).append("] ").append(top.objective);
        }
        for (BrainTask wt : data.getBrainTasks()) {
            if (wt.status == TaskState.WAITING_FOR_APPROVAL) {
                sb.append(" | AwaitingApproval=[").append(wt.id).append("] ").append(wt.objective);
                break;
            }
        }
        ZainCognitiveEngine.ActionLease lease = ZainCognitiveEngine.getActiveLease();
        if (lease != null) {
            sb.append(" | Lease=").append(lease.ownerModule()).append(":").append(lease.targetLabel());
        }
        ZainCognitiveEngine.CandidateGoal cog = ZainCognitiveEngine.getLastChosenGoal();
        if (cog != null) {
            sb.append(" | CogTop=").append(cog.goalKey()).append("(").append(String.format("%.0f", cog.utilityScore())).append(")");
        }
        String strat = ZainCognitiveEngine.buildStrategicBrief();
        if (!strat.isEmpty()) {
            sb.append(" | ").append(strat);
        }
        if (data.getPersonalHomePos() != null) {
            sb.append(" | PersonalHome=").append(data.getPersonalHomePos().toShortString());
        }
        if (!data.getAdventureJournal().isEmpty()) {
            JournalEntry last = data.getAdventureJournal().get(data.getAdventureJournal().size() - 1);
            sb.append(" | LastJournal=Day").append(last.worldDay()).append(":").append(last.text());
        }
        sb.append(" | Waypoints=").append(data.getWaypoints().size());
        sb.append(" | Hazards=").append(data.getDangerLocations().size());
        var exp = data.getExpeditionState();
        if (exp.status != com.zainai.expansion.ZainExpeditionManager.ExpeditionStatus.NONE) {
            sb.append(" | Expedition=").append(exp.type.id).append(":").append(exp.status.name());
        }
        if (data.getTotalTradesCompleted() > 0) {
            sb.append(" | Trades=").append(data.getTotalTradesCompleted());
        }
        if (!data.getTreasureSites().isEmpty()) {
            sb.append(" | Treasures=").append(data.getTreasureSites().size());
        }
        if (!data.getTeamMembers().isEmpty()) {
            sb.append(" | Team=").append(data.getTeamMembers().size());
        }
        return sb.toString();
    }

    public static String shortDim(String dimId) {
        if (dimId == null || dimId.isBlank()) return "overworld";
        if (dimId.equals(Level.OVERWORLD.location().toString())) return "overworld";
        if (dimId.equals(Level.NETHER.location().toString())) return "nether";
        if (dimId.equals(Level.END.location().toString())) return "end";
        int idx = dimId.indexOf(':');
        return idx >= 0 ? dimId.substring(idx + 1) : dimId;
    }

    private static String safe(String s, int maxLen) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }
}
