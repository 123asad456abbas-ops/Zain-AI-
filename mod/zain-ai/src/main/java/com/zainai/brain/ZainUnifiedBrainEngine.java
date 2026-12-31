package com.zainai.brain;

import com.zainai.building.BuildPlan;
import com.zainai.building.ProceduralHouseBuilder;
import com.zainai.config.ZainConfig;
import com.zainai.data.MemoryEntry;
import com.zainai.data.SkillType;
import com.zainai.data.ZainPersonality;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainBehaviourMode;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import com.zainai.entity.ai.ThreatEvaluator;
import com.zainai.entity.ai.ZainBlockInteractHelper;
import com.zainai.entity.ai.ZainCampaignManager;
import com.zainai.entity.ai.ZainDecisionCycle;
import com.zainai.entity.ai.ZainEconomyManager;
import com.zainai.entity.ai.ZainIndependentPlanner;
import com.zainai.entity.ai.ZainInventoryManager;
import com.zainai.entity.ai.ZainLifeManager;
import com.zainai.entity.ai.ZainMiningPlanner;
import com.zainai.entity.ai.ZainProgressionHelper;
import com.zainai.entity.ai.ZainResourcePlanner;
import com.zainai.entity.ai.ZainRoutineScheduler;
import com.zainai.entity.ai.ZainTeamworkCoordinator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * SINGLE UNIFIED BRAIN ENGINE — Sole Authoritative Decision, Authorization & Movement Arbiter.
 *
 * Pipeline:
 *   ZainAutonomousBrainGoal / Owner Command / Planner Proposal
 *     -> ZainUnifiedBrainEngine -> BrainContext -> Situation Analysis -> Goal Evaluation
 *     -> Priority Selection -> Task Authorization -> Central Task Controller
 *     -> Specialist Execution Module -> Result Verification -> Memory Update
 */
public final class ZainUnifiedBrainEngine {
    public enum PipelineStage {
        WORLD_OBSERVATION,
        PERCEPTION,
        SITUATION_ANALYSIS,
        MEMORY_RETRIEVAL,
        GOAL_EVALUATION,
        PLAN_GENERATION,
        PRIORITY_SELECTION,
        TASK_AUTHORIZATION,
        TASK_EXECUTION,
        RESULT_VERIFICATION,
        MEMORY_UPDATE
    }

    public enum TaskState {
        QUEUED,
        AUTHORIZED,
        ACTIVE,
        PAUSED,
        VERIFYING,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    public enum TaskSource {
        EMERGENCY_SURVIVAL,
        OWNER_COMMAND,
        OWNER_ASSIST,
        ACTIVE_OWNER_TASK,
        COGNITIVE_GOAL,
        PLANNER_PROPOSAL,
        SURVIVAL_FALLBACK,
        ROUTINE_EXPLORE
    }

    // Strict central priority hierarchy
    public static final int PRIO_EMERGENCY_SURVIVAL = 100;
    public static final int PRIO_OWNER_COMMAND = 90;
    public static final int PRIO_OWNER_ASSIST = 75;
    public static final int PRIO_ACTIVE_OWNER_TASK = 65;
    public static final int PRIO_AUTONOMOUS_SURVIVAL = 50;
    public static final int PRIO_ROUTINE_EXPLORE = 30;

    public static final int MAX_ENTITY_CONTEXTS = 32;
    public static final int MAX_TASK_QUEUE = 12;
    private static final int DEFAULT_MAX_RETRIES = 2;
    private static final int DEFAULT_TIMEOUT_TICKS = 600;

    // Fuzzy logic anti-jitter tuning for conflicting high-priority survival goals
    private static final int MAX_FUZZY_CANDIDATE_WINDOW = 6;
    private static final double FUZZY_HIGH_SURVIVAL_THRESHOLD = 0.55D;
    private static final double FUZZY_MAX_COMMITMENT_BONUS = 9.0D;
    private static final double FUZZY_BASE_SWITCH_MARGIN = 3.0D;
    private static final double FUZZY_CONFLICT_SWITCH_MARGIN = 7.5D;
    private static final double FUZZY_TIE_BAND = 4.0D;
    private static final double FUZZY_DWELL_PEAK_TICKS = 60.0D;
    private static final double FUZZY_DWELL_DECAY_END_TICKS = 280.0D;

    // Bounded cached 3D A* pathfinding heuristic configuration
    private static final int MAX_PATH_HEURISTIC_CACHE = 32;
    private static final long PATH_CACHE_TTL_TICKS = 160L;
    private static final int PATH_ASTAR_BUCKET_SHIFT = 1;
    private static final int PATH_ASTAR_MAX_NODES = 96;
    private static final double PATH_UNREACHABLE_PENALTY = 1.0E6D;
    private static final double PATH_REPATH_DIST_SQ = 16.0D;
    private static final int[] ASTAR_DX = { 2, -2, 0, 0, 2, 2, -2, -2 };
    private static final int[] ASTAR_DZ = { 0, 0, 2, -2, 2, -2, 2, -2 };
    private static final double[] ASTAR_STEP_COST = {
        2.0D, 2.0D, 2.0D, 2.0D,
        2.8284271247461903D, 2.8284271247461903D, 2.8284271247461903D, 2.8284271247461903D
    };

    private static final AtomicLong UNIFIED_TASK_SEQ = new AtomicLong(1L);
    private static final AtomicLong AUTH_TOKEN_SEQ = new AtomicLong(1L);
    private static final Map<UUID, BrainContext> CONTEXTS = new ConcurrentHashMap<>();

    /**
     * Centrally authorized task record with full ownership, timeout, resources & verification contract.
     */
    public record UnifiedTask(
        long seqId,
        long authToken,
        UUID ownerEntityId,
        String serverKey,
        String dimensionId,
        String goalKey,
        String label,
        TaskSource source,
        ZainCognitiveEngine.ActionKind actionKind,
        String targetParam,
        int targetCount,
        int priority,
        TaskState state,
        String requiredResources,
        String executionOwner,
        String expectedOutcome,
        String verificationRequirement,
        String reason,
        String progressNote,
        String failureReason,
        int retryCount,
        int maxRetries,
        long startTick,
        int timeoutTicks,
        long updatedTick,
        boolean verified
    ) {
        public UnifiedTask withState(TaskState nextState, String note, String failReason, long nowTick, boolean isVerified) {
            return new UnifiedTask(
                seqId, authToken, ownerEntityId, serverKey, dimensionId, goalKey, label, source, actionKind,
                targetParam, targetCount, priority, nextState, requiredResources, executionOwner,
                expectedOutcome, verificationRequirement, reason,
                note == null ? progressNote : note,
                failReason == null ? failureReason : failReason,
                retryCount, maxRetries, startTick, timeoutTicks, nowTick, isVerified
            );
        }

        public UnifiedTask withAuth(String execOwner, long newToken, long nowTick, int newTimeout) {
            return new UnifiedTask(
                seqId, newToken, ownerEntityId, serverKey, dimensionId, goalKey, label, source, actionKind,
                targetParam, targetCount, priority, TaskState.AUTHORIZED, requiredResources, execOwner,
                expectedOutcome, verificationRequirement, reason,
                "authorized for " + execOwner, "",
                retryCount, maxRetries, nowTick, newTimeout, nowTick, false
            );
        }

        public UnifiedTask withRetry(String failReason, long nowTick) {
            return new UnifiedTask(
                seqId, authToken, ownerEntityId, serverKey, dimensionId, goalKey, label, source, actionKind,
                targetParam, targetCount, priority, TaskState.PAUSED, requiredResources, executionOwner,
                expectedOutcome, verificationRequirement, reason,
                progressNote, failReason,
                retryCount + 1, maxRetries, startTick, timeoutTicks, nowTick, false
            );
        }

        public boolean isTerminal() {
            return state == TaskState.COMPLETED || state == TaskState.FAILED || state == TaskState.CANCELLED;
        }

        public boolean isExpired(long nowTick) {
            return timeoutTicks > 0 && (nowTick - startTick) > timeoutTicks;
        }
    }

    /**
     * Central authorization token held by at most ONE execution module per Zain.
     */
    public record TaskAuthorization(
        long authToken,
        long taskId,
        UUID entityId,
        String dimensionId,
        String executionOwner,
        int priority,
        long grantedTick,
        int timeoutTicks,
        String taskKey,
        String expectedOutcome
    ) {
        public boolean isExpired(long nowTick) {
            return timeoutTicks > 0 && (nowTick - grantedTick) > timeoutTicks;
        }
    }

    public record PathHeuristicKey(
        String dimensionId,
        int startBX, int startBY, int startBZ,
        int goalBX, int goalBY, int goalBZ
    ) {}

    public record PathHeuristicResult(
        double estimatedCost,
        BlockPos nextWaypoint,
        boolean reachable,
        long computedTick,
        int expandedNodes
    ) {
        public boolean isExpired(long nowTick) {
            return (nowTick - computedTick) > PATH_CACHE_TTL_TICKS;
        }
    }

    public record DebugTelemetry(
        String activeGoal,
        String goalMeta,
        String pathTarget,
        String pathStats,
        String lastDecision
    ) {}

    private record AStarNode(long key, int x, int y, int z, double g, double f) {}

    private static final class BrainContext {
        final UUID entityId;
        String serverKey = "";
        String dimensionId = "";
        UnifiedTask activeTask = null;
        TaskAuthorization activeAuth = null;
        final List<UnifiedTask> taskQueue = new ArrayList<>(MAX_TASK_QUEUE);
        PipelineStage lastStage = PipelineStage.WORLD_OBSERVATION;
        long lastCycleTick = -1L;
        String lastDecisionReason = "idle";
        String lastRoutineHint = "";
        String lastShortageSummary = "none";
        String lastTeamSummary = "";
        int completedTasks = 0;
        int interruptedTasks = 0;
        int failedTasks = 0;
        int rejectedExecutions = 0;
        int droppedLowPriorityTasks = 0;
        int idleExploreTicks = 0;

        // Cached A* pathfinding heuristic state (bounded LRU per entity)
        final Map<PathHeuristicKey, PathHeuristicResult> pathHeuristicCache =
            new LinkedHashMap<>(MAX_PATH_HEURISTIC_CACHE + 1, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<PathHeuristicKey, PathHeuristicResult> eldest) {
                    return size() > MAX_PATH_HEURISTIC_CACHE;
                }
            };
        long pathCacheHits = 0L;
        long pathCacheMisses = 0L;
        BlockPos lastPathTarget = null;
        String lastPathTargetDim = "";
        BlockPos lastPathWaypoint = null;
        double lastPathCost = -1.0D;
        boolean lastPathReachable = false;
        int lastPathExpandedNodes = 0;
        boolean lastPathCacheHit = false;
        long lastPathEvalTick = -1L;

        BrainContext(UUID entityId) {
            this.entityId = entityId;
        }

        void clearPathTelemetry(boolean clearCache) {
            if (clearCache) {
                pathHeuristicCache.clear();
            }
            lastPathTarget = null;
            lastPathTargetDim = "";
            lastPathWaypoint = null;
            lastPathCost = -1.0D;
            lastPathReachable = false;
            lastPathExpandedNodes = 0;
            lastPathCacheHit = false;
            lastPathEvalTick = -1L;
        }
    }

    public record CycleResult(
        PipelineStage finalStage,
        UnifiedTask activeTask,
        TaskAuthorization authorization,
        int queuedCount,
        String reason,
        boolean dispatched
    ) {}

    private ZainUnifiedBrainEngine() {}

    // ---- Per-Entity Context Lifecycle & Isolation ----

    private static BrainContext context(UUID entityId) {
        UUID key = entityId != null ? entityId : new UUID(0L, 0L);
        BrainContext existing = CONTEXTS.get(key);
        if (existing != null) return existing;
        synchronized (CONTEXTS) {
            existing = CONTEXTS.get(key);
            if (existing != null) return existing;
            if (CONTEXTS.size() >= MAX_ENTITY_CONTEXTS) {
                UUID victim = null;
                long oldest = Long.MAX_VALUE;
                for (Map.Entry<UUID, BrainContext> e : CONTEXTS.entrySet()) {
                    BrainContext c = e.getValue();
                    boolean idle = c.activeTask == null || c.activeTask.isTerminal();
                    if (idle && c.lastCycleTick < oldest) {
                        oldest = c.lastCycleTick;
                        victim = e.getKey();
                    }
                }
                if (victim == null) {
                    // Fallback: evict lowest-priority oldest context without emergency/owner command
                    int lowestPrio = PRIO_OWNER_COMMAND;
                    for (Map.Entry<UUID, BrainContext> e : CONTEXTS.entrySet()) {
                        BrainContext c = e.getValue();
                        int p = c.activeTask == null ? 0 : c.activeTask.priority();
                        if (p < lowestPrio && c.lastCycleTick < oldest) {
                            lowestPrio = p;
                            oldest = c.lastCycleTick;
                            victim = e.getKey();
                        }
                    }
                }
                if (victim != null) CONTEXTS.remove(victim);
            }
            BrainContext created = new BrainContext(key);
            CONTEXTS.put(key, created);
            return created;
        }
    }

    public static void clearEntityState(UUID entityId) {
        if (entityId == null) return;
        BrainContext ctx = CONTEXTS.remove(entityId);
        if (ctx != null) {
            synchronized (ctx) {
                ctx.activeTask = null;
                ctx.activeAuth = null;
                ctx.taskQueue.clear();
            }
        }
    }

    public static void resetSessionState() {
        CONTEXTS.clear();
    }

    public static int getActiveContextCount() {
        return CONTEXTS.size();
    }

    public static void onDimensionChanged(UUID entityId, String newDimId) {
        if (entityId == null || newDimId == null || newDimId.isBlank()) return;
        BrainContext ctx = context(entityId);
        synchronized (ctx) {
            if (!ctx.dimensionId.isEmpty() && !ctx.dimensionId.equals(newDimId)) {
                ctx.taskQueue.clear();
                ctx.clearPathTelemetry(true);
                if (ctx.activeTask != null && !ctx.activeTask.isTerminal()
                    && ctx.activeTask.priority() < PRIO_OWNER_COMMAND) {
                    ctx.activeTask = ctx.activeTask.withState(
                        TaskState.CANCELLED, "dimension changed", "dimension changed to " + newDimId, ctx.lastCycleTick, false);
                    ctx.activeAuth = null;
                    ctx.interruptedTasks++;
                }
            }
            ctx.dimensionId = newDimId;
        }
    }

    /**
     * Restores entity context after death/respawn, preserving persistent memory in ZainSavedData
     * and revalidating any paused BuildPlan or owner task.
     */
    public static void onEntityRespawn(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        if (zain == null || sl == null || data == null) return;
        UUID entityId = zain.getUUID();
        String dimId = sl.dimension().location().toString();
        String srvKey = sl.getServer() != null ? Integer.toHexString(System.identityHashCode(sl.getServer())) : "local";
        BrainContext ctx = context(entityId);
        synchronized (ctx) {
            ctx.serverKey = srvKey;
            ctx.dimensionId = dimId;
            ctx.activeAuth = null;
            ctx.activeTask = null;
            ctx.taskQueue.clear();
            ctx.clearPathTelemetry(true);
            ctx.lastStage = PipelineStage.WORLD_OBSERVATION;
            ctx.lastDecisionReason = "respawned & revalidated";
        }
        ZainCognitiveEngine.ensureHydrated(data);
        ZainCognitiveEngine.onDimensionChanged(entityId, dimId);
        // Revalidate active BuildPlan before allowing resumption
        BuildPlan plan = data.getActiveBuildPlan();
        if (plan != null && plan.isApproved() && !plan.isComplete()) {
            if (dimId.equals(plan.getDimensionId()) && sl.hasChunkAt(plan.getOrigin())) {
                enqueueTaskWithPolicy(ctx, newTask(
                    entityId, srvKey, dimId,
                    "build:" + plan.getName().toLowerCase().replace(' ', '_'),
                    "Resume build: " + plan.getName(),
                    TaskSource.ACTIVE_OWNER_TASK,
                    ZainCognitiveEngine.ActionKind.BUILD_SHELTER,
                    plan.getName(), 1, PRIO_ACTIVE_OWNER_TASK,
                    "plan materials", "build", "resume approved build after respawn",
                    "BuildPlan.isComplete()", "revalidated after respawn", sl.getGameTime(), 1200
                ));
            } else {
                ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.OBSERVE,
                    "build:replan", "Paused build in different/unloaded dimension after respawn");
            }
        }
    }

    public static UnifiedTask getActiveTask(UUID entityId) {
        BrainContext ctx = CONTEXTS.get(entityId);
        return ctx != null ? ctx.activeTask : null;
    }

    public static TaskAuthorization getActiveAuthorization(UUID entityId, long nowTick) {
        BrainContext ctx = CONTEXTS.get(entityId);
        if (ctx == null) return null;
        synchronized (ctx) {
            if (ctx.activeAuth != null && ctx.activeAuth.isExpired(nowTick)) {
                ctx.activeAuth = null;
            }
            return ctx.activeAuth;
        }
    }

    public static List<UnifiedTask> getQueuedTasks(UUID entityId) {
        BrainContext ctx = CONTEXTS.get(entityId);
        if (ctx == null) return List.of();
        synchronized (ctx) {
            return new ArrayList<>(ctx.taskQueue);
        }
    }

    public static String getLastStageName(UUID entityId) {
        BrainContext ctx = CONTEXTS.get(entityId);
        if (ctx == null) return "IDLE";
        synchronized (ctx) {
            return ctx.lastStage != null ? ctx.lastStage.name() : "IDLE";
        }
    }

    public static String getLastDecisionReason(UUID entityId) {
        BrainContext ctx = CONTEXTS.get(entityId);
        if (ctx == null) return "";
        synchronized (ctx) {
            return ctx.lastDecisionReason == null ? "" : ctx.lastDecisionReason;
        }
    }

    public static String buildStatusLine(UUID entityId) {
        BrainContext ctx = CONTEXTS.get(entityId);
        if (ctx == null) return "UnifiedBrain[idle]";
        synchronized (ctx) {
            String act = ctx.activeTask == null
                ? "none"
                : (ctx.activeTask.goalKey() + ":" + ctx.activeTask.state().name() + "(P" + ctx.activeTask.priority() + ")");
            String auth = ctx.activeAuth == null ? "none" : (ctx.activeAuth.executionOwner() + "#" + ctx.activeAuth.authToken());
            List<ZainCognitiveEngine.StrategicPlanNode> plan = ZainCognitiveEngine.getStrategicPlan(entityId);
            long doneNodes = plan.stream().filter(n -> n.status() == ZainCognitiveEngine.PlanNodeStatus.DONE).count();
            ZainCognitiveEngine.SelfCorrectionState sc = ZainCognitiveEngine.getActiveCorrection(entityId);
            String corrPart = (sc != null && sc.active()) ? (", corr=" + sc.alternativeGoalKey()) : "";
            return String.format(
                "UnifiedBrain[stage=%s, active=%s, auth=%s, queue=%d/%d, plan=%d/%d, done=%d, int=%d, fail=%d, rej=%d%s]",
                ctx.lastStage.name(), act, auth, ctx.taskQueue.size(), MAX_TASK_QUEUE,
                doneNodes, plan.size(),
                ctx.completedTasks, ctx.interruptedTasks, ctx.failedTasks, ctx.rejectedExecutions, corrPart
            );
        }
    }

    /**
     * Compact, thread-safe real-time debug telemetry snapshot for the in-game dashboard overlay.
     */
    public static DebugTelemetry buildDebugTelemetry(UUID entityId, BlockPos currentPos) {
        BrainContext ctx = entityId == null ? null : CONTEXTS.get(entityId);
        if (ctx == null) {
            return new DebugTelemetry(
                "IDLE (no brain context)",
                "Stage: OFFLINE | Queue: 0/" + MAX_TASK_QUEUE,
                "Target: NONE",
                "A* Cache: 0 hits / 0 misses",
                "idle"
            );
        }
        synchronized (ctx) {
            String activeGoal;
            String leaseOwner = ctx.activeAuth != null ? ctx.activeAuth.executionOwner() : "none";
            if (ctx.activeTask != null && !ctx.activeTask.isTerminal()) {
                activeGoal = ctx.activeTask.goalKey() + " [" + ctx.activeTask.state().name() + "] P" + ctx.activeTask.priority();
            } else {
                ZainCognitiveEngine.CandidateGoal chosen = ZainCognitiveEngine.getLastChosenGoal(entityId);
                activeGoal = chosen != null
                    ? (chosen.goalKey() + " [COG] " + chosen.label())
                    : "IDLE";
            }
            String goalMeta = "Stage:" + (ctx.lastStage != null ? ctx.lastStage.name() : "IDLE")
                + " | Lease:" + leaseOwner
                + " | Q:" + ctx.taskQueue.size() + "/" + MAX_TASK_QUEUE;

            String pathTarget;
            if (ctx.lastPathTarget != null) {
                double dist = currentPos != null ? Math.sqrt(currentPos.distSqr(ctx.lastPathTarget)) : -1.0D;
                String shortDim = ctx.lastPathTargetDim.isEmpty() ? "?"
                    : (ctx.lastPathTargetDim.contains(":")
                        ? ctx.lastPathTargetDim.substring(ctx.lastPathTargetDim.indexOf(':') + 1)
                        : ctx.lastPathTargetDim);
                String wpStr = ctx.lastPathWaypoint != null
                    ? (" -> wp " + ctx.lastPathWaypoint.getX() + "," + ctx.lastPathWaypoint.getY() + "," + ctx.lastPathWaypoint.getZ())
                    : "";
                pathTarget = dist >= 0.0D
                    ? String.format(Locale.ROOT, "%d,%d,%d [%s] (%.1fm)%s",
                        ctx.lastPathTarget.getX(), ctx.lastPathTarget.getY(), ctx.lastPathTarget.getZ(), shortDim, dist, wpStr)
                    : String.format(Locale.ROOT, "%d,%d,%d [%s]%s",
                        ctx.lastPathTarget.getX(), ctx.lastPathTarget.getY(), ctx.lastPathTarget.getZ(), shortDim, wpStr);
            } else {
                pathTarget = "NONE (idle)";
            }

            long totalLookups = ctx.pathCacheHits + ctx.pathCacheMisses;
            int hitPct = totalLookups > 0 ? (int) Math.round((ctx.pathCacheHits * 100.0D) / totalLookups) : 0;
            String costStr = ctx.lastPathCost < 0.0D
                ? "n/a"
                : (ctx.lastPathReachable ? String.format(Locale.ROOT, "%.1f", ctx.lastPathCost) : "blocked");
            String pathStats = String.format(Locale.ROOT,
                "A*:%s (%s) | Hit:%d%% (%d/%d) | Cache:%d/%d | Exp:%d",
                costStr,
                ctx.lastPathEvalTick < 0L ? "-" : (ctx.lastPathCacheHit ? "HIT" : "NEW"),
                hitPct, ctx.pathCacheHits, ctx.pathCacheMisses,
                ctx.pathHeuristicCache.size(), MAX_PATH_HEURISTIC_CACHE,
                ctx.lastPathExpandedNodes);

            String decision = (ctx.lastDecisionReason == null || ctx.lastDecisionReason.isBlank())
                ? "idle" : ctx.lastDecisionReason;
            return new DebugTelemetry(activeGoal, goalMeta, pathTarget, pathStats, decision);
        }
    }

    // ---- Central Task Authorization & Movement Arbitration API (used by ALL specialists) ----

    /**
     * Requests centralized authorization to execute AND/OR control navigation for a specialist module.
     * Enforces ONE active incompatible execution owner per Zain.
     */
    public static boolean authorizeExecution(
        UUID entityId,
        String moduleName,
        int modulePriority,
        String taskKey,
        String targetLabel,
        String expectedOutcome,
        long nowTick,
        int timeoutTicks
    ) {
        if (entityId == null || moduleName == null || moduleName.isBlank()) return false;
        BrainContext ctx = context(entityId);
        synchronized (ctx) {
            TaskAuthorization cur = ctx.activeAuth;
            if (cur != null && !cur.isExpired(nowTick)) {
                if (cur.executionOwner().equals(moduleName)) {
                    // Renew existing authorization for the same owner
                    ctx.activeAuth = new TaskAuthorization(
                        cur.authToken(), cur.taskId(), entityId, ctx.dimensionId, moduleName,
                        Math.max(modulePriority, cur.priority()), nowTick, timeoutTicks,
                        taskKey == null ? cur.taskKey() : taskKey,
                        expectedOutcome == null ? cur.expectedOutcome() : expectedOutcome
                    );
                    ZainCognitiveEngine.requestActionLease(entityId, moduleName, modulePriority, taskKey, targetLabel, expectedOutcome, nowTick, timeoutTicks);
                    return true;
                }
                if (modulePriority < cur.priority()) {
                    ctx.rejectedExecutions++;
                    return false;
                }
                // Higher priority interrupts previous execution owner
                ctx.interruptedTasks++;
                ZainCognitiveEngine.releaseActionLease(entityId, cur.executionOwner(), nowTick, "preempted by " + moduleName);
            }
            long taskId = (ctx.activeTask != null && !ctx.activeTask.isTerminal())
                ? ctx.activeTask.seqId() : UNIFIED_TASK_SEQ.getAndIncrement();
            long token = AUTH_TOKEN_SEQ.getAndIncrement();
            ctx.activeAuth = new TaskAuthorization(
                token, taskId, entityId, ctx.dimensionId, moduleName,
                modulePriority, nowTick, timeoutTicks,
                taskKey == null ? moduleName : taskKey,
                expectedOutcome == null ? "" : expectedOutcome
            );
            ZainCognitiveEngine.requestActionLease(entityId, moduleName, modulePriority, taskKey, targetLabel, expectedOutcome, nowTick, timeoutTicks);
            return true;
        }
    }

    /**
     * Checks whether the specialist module is allowed to execute right now (not blocked by a higher-priority owner).
     */
    public static boolean isAuthorizedFor(UUID entityId, String moduleName, int modulePriority, long nowTick) {
        if (entityId == null || moduleName == null) return false;
        BrainContext ctx = context(entityId);
        synchronized (ctx) {
            TaskAuthorization cur = ctx.activeAuth;
            if (cur != null && !cur.isExpired(nowTick)) {
                if (cur.executionOwner().equals(moduleName)) return true;
                if (cur.priority() > modulePriority) return false;
            }
        }
        return !ZainCognitiveEngine.isLeaseHeldByHigherPriority(entityId, moduleName, modulePriority, nowTick);
    }

    /**
     * Central movement arbitration check — prevents conflicting navigation between goals.
     */
    public static boolean isNavigationAuthorized(UUID entityId, String moduleName, int modulePriority, long nowTick) {
        return isAuthorizedFor(entityId, moduleName, modulePriority, nowTick);
    }

    /**
     * Releases execution and navigation authorization for a module.
     */
    public static void releaseExecution(UUID entityId, String moduleName, long nowTick, String reason) {
        if (entityId == null) return;
        BrainContext ctx = CONTEXTS.get(entityId);
        if (ctx != null) {
            synchronized (ctx) {
                TaskAuthorization cur = ctx.activeAuth;
                if (cur != null && (moduleName == null || cur.executionOwner().equals(moduleName) || cur.isExpired(nowTick))) {
                    ctx.activeAuth = null;
                }
            }
        }
        ZainCognitiveEngine.releaseActionLease(entityId, moduleName, nowTick, reason);
    }

    /**
     * Explicit report when the thin Goal adapter is stopped by Minecraft's GoalSelector.
     */
    public static void onBrainGoalStopped(UUID entityId, long nowTick, String reason) {
        if (entityId == null) return;
        BrainContext ctx = CONTEXTS.get(entityId);
        if (ctx == null) return;
        synchronized (ctx) {
            if (ctx.activeAuth != null && "autonomous".equals(ctx.activeAuth.executionOwner())) {
                ctx.activeAuth = null;
            }
            if (ctx.activeTask != null && !ctx.activeTask.isTerminal()
                && ctx.activeTask.priority() < PRIO_OWNER_COMMAND) {
                ctx.activeTask = ctx.activeTask.withState(TaskState.PAUSED, reason, reason, nowTick, false);
            }
        }
        ZainCognitiveEngine.releaseActionLease(entityId, "autonomous", nowTick, reason);
    }

    // ---- Entry Points: Owner Commands, Mode Changes & Planner Proposals ----

    /**
     * Authoritative entry point for explicit owner commands (P90).
     * Never silently dropped by queue overflow.
     */
    public static UnifiedTask submitOwnerCommand(
        ZainEntity zain,
        ServerLevel sl,
        ZainSavedData data,
        String commandKey,
        String label,
        ZainCognitiveEngine.ActionKind kind,
        String targetParam,
        int count,
        String reason
    ) {
        UUID entityId = zain.getUUID();
        long nowTick = sl.getGameTime();
        String dimId = sl.dimension().location().toString();
        String srvKey = serverKeyOf(sl);
        BrainContext ctx = context(entityId);

        UnifiedTask cmdTask = newTask(
            entityId, srvKey, dimId, commandKey, label,
            TaskSource.OWNER_COMMAND, kind, targetParam, count, PRIO_OWNER_COMMAND,
            "", "owner", label, "owner command verified", reason, nowTick, 1200
        );
        synchronized (ctx) {
            if (ctx.activeTask != null && !ctx.activeTask.isTerminal()
                && ctx.activeTask.priority() < PRIO_OWNER_COMMAND) {
                interruptActiveTask(ctx, zain, "Preempted by owner command: " + label, nowTick, false);
            }
            enqueueTaskWithPolicy(ctx, cmdTask);
            ctx.activeTask = cmdTask.withAuth("owner", AUTH_TOKEN_SEQ.getAndIncrement(), nowTick, 1200);
            ctx.activeAuth = new TaskAuthorization(
                ctx.activeTask.authToken(), ctx.activeTask.seqId(), entityId, dimId,
                "owner", PRIO_OWNER_COMMAND, nowTick, 1200, commandKey, label
            );
            ctx.lastStage = PipelineStage.TASK_AUTHORIZATION;
            ctx.lastDecisionReason = "owner command: " + label;
        }
        ZainCognitiveEngine.requestActionLease(entityId, "owner", PRIO_OWNER_COMMAND, commandKey, targetParam, label, nowTick, 1200);
        ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.PRIORITIZE, commandKey, "Owner command: " + label);
        return cmdTask;
    }

    public static void handleOwnerPause(ZainEntity zain, ServerLevel sl, ZainSavedData data, String reason) {
        if (data != null) {
            ZainBrainCore.pauseActiveTask(data, reason);
            data.setAutonomyPaused(true);
        }
        if (zain != null && sl != null) {
            UUID entityId = zain.getUUID();
            long nowTick = sl.getGameTime();
            BrainContext ctx = context(entityId);
            synchronized (ctx) {
                interruptActiveTask(ctx, zain, reason, nowTick, false);
                ctx.lastDecisionReason = "paused by owner";
            }
            zain.setAutonomousTaskActive(false);
            zain.getNavigation().stop();
            ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.OBSERVE, "brain:paused", reason);
        }
    }

    public static void handleOwnerResume(ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner) {
        if (data != null) {
            data.setAutonomyPaused(false);
        }
        if (zain != null && sl != null) {
            BrainContext ctx = context(zain.getUUID());
            synchronized (ctx) {
                ctx.lastDecisionReason = "resumed by owner";
            }
            ZainDecisionCycle.recordDecision(zain.getUUID(), data, ZainDecisionCycle.Phase.OBSERVE, "brain:resume", "Autonomy resumed by owner");
            runCycle(zain, sl, data, owner);
        }
    }

    public static void handleOwnerModeChange(ZainEntity zain, ServerLevel sl, ZainSavedData data, boolean returnToFollow, String reason) {
        if (zain == null || sl == null) return;
        UUID entityId = zain.getUUID();
        long nowTick = sl.getGameTime();
        BrainContext ctx = context(entityId);
        synchronized (ctx) {
            interruptActiveTask(ctx, zain, reason, nowTick, true);
            ctx.taskQueue.clear();
            ctx.lastDecisionReason = reason;
        }
        zain.setAutonomousTaskActive(false);
        zain.getNavigation().stop();
        if (returnToFollow) {
            zain.setZainState(ZainState.FOLLOW);
            zain.markOwnerCommandActive(600L);
        } else {
            zain.setZainState(ZainState.FOLLOW);
        }
    }

    /**
     * Authoritative entry point for ZainIndependentPlanner proposals.
     * The planner NEVER directly executes gameplay actions — it only submits validated proposals here.
     */
    public static boolean submitPlannerProposal(
        ZainEntity zain,
        ServerLevel sl,
        ZainSavedData data,
        ServerPlayer owner,
        ZainIndependentPlanner.PlanProposal proposal
    ) {
        if (zain == null || sl == null || data == null || proposal == null) return false;
        UUID entityId = zain.getUUID();
        long nowTick = sl.getGameTime();
        if (proposal.needsRevision()) {
            ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.OBSERVE,
                "planner:revise", proposal.revisionReason());
        }
        if (proposal.step() != null && proposal.dependenciesMet()) {
            BrainContext ctx = context(entityId);
            String dimId = sl.dimension().location().toString();
            String srvKey = serverKeyOf(sl);
            UnifiedTask candidate = toUnifiedTask(entityId, srvKey, dimId, proposal, nowTick);
            synchronized (ctx) {
                enqueueTaskWithPolicy(ctx, candidate);
            }
        }
        CycleResult res = runCycle(zain, sl, data, owner);
        return res.dispatched() || getActiveTask(entityId) != null;
    }

    // ---- Priority-Aware Bounded Queue Policy (MAX_TASK_QUEUE = 12) ----

    private static boolean enqueueTaskWithPolicy(BrainContext ctx, UnifiedTask incoming) {
        // Avoid duplicating an identical queued goalKey; upgrade in-place if incoming has higher priority
        for (int i = 0; i < ctx.taskQueue.size(); i++) {
            UnifiedTask t = ctx.taskQueue.get(i);
            if (t.goalKey().equals(incoming.goalKey()) && !t.isTerminal()) {
                if (incoming.priority() <= t.priority()) {
                    return true;
                }
                ctx.taskQueue.remove(i);
                break;
            }
        }
        // Queue maintained in descending priority order (FIFO tie-break), so tail is always lowest priority
        if (ctx.taskQueue.size() >= MAX_TASK_QUEUE) {
            int lastIdx = ctx.taskQueue.size() - 1;
            UnifiedTask lowest = ctx.taskQueue.get(lastIdx);
            boolean mustAdmit = incoming.source() == TaskSource.EMERGENCY_SURVIVAL
                || incoming.source() == TaskSource.OWNER_COMMAND;
            if (!mustAdmit && incoming.priority() <= lowest.priority()) {
                ctx.droppedLowPriorityTasks++;
                return false;
            }
            ctx.taskQueue.remove(lastIdx);
            ctx.droppedLowPriorityTasks++;
        }
        int insertAt = ctx.taskQueue.size();
        for (int i = 0; i < insertAt; i++) {
            if (ctx.taskQueue.get(i).priority() < incoming.priority()) {
                insertAt = i;
                break;
            }
        }
        ctx.taskQueue.add(insertAt, incoming);
        return true;
    }

    // ---- Authoritative 11-Stage Decision & Execution Pipeline ----

    public static CycleResult runCycle(ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner) {
        UUID entityId = zain.getUUID();
        long gameTime = sl.getGameTime();
        String dimId = sl.dimension().location().toString();
        String srvKey = serverKeyOf(sl);
        boolean isIndependent = data.isIndependentMode();
        BrainContext ctx = context(entityId);

        synchronized (ctx) {
            ctx.lastCycleTick = gameTime;
            if (!ctx.serverKey.isEmpty() && !ctx.serverKey.equals(srvKey)) {
                ctx.taskQueue.clear();
                ctx.activeTask = null;
                ctx.activeAuth = null;
            }
            ctx.serverKey = srvKey;
            if (ctx.dimensionId.isEmpty() || !ctx.dimensionId.equals(dimId)) {
                onDimensionChanged(entityId, dimId);
            }
            // Expire timed-out active task cleanly
            if (ctx.activeTask != null && !ctx.activeTask.isTerminal() && ctx.activeTask.isExpired(gameTime)) {
                interruptActiveTask(ctx, zain, "task timed out (" + ctx.activeTask.goalKey() + ")", gameTime, false);
            }
        }

        // STAGE 1: WORLD_OBSERVATION
        setStage(ctx, PipelineStage.WORLD_OBSERVATION);
        if (ZainBrainCore.isAutonomyPaused(data)) {
            interruptActiveTask(ctx, zain, "All autonomous activities paused by owner", gameTime, true);
            ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.OBSERVE, "brain:paused",
                "All autonomous activities paused by owner");
            return finish(ctx, PipelineStage.WORLD_OBSERVATION, "paused by owner", false);
        }
        if (data.getBehaviourMode() == ZainBehaviourMode.COMPANION
            || data.getBehaviourMode() == ZainBehaviourMode.STAY) {
            interruptActiveTask(ctx, zain, "Respecting " + data.getBehaviourMode().getLabel(), gameTime, true);
            ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.OBSERVE,
                "mode:" + data.getBehaviourMode().name(), "Respecting " + data.getBehaviourMode().getLabel());
            return finish(ctx, PipelineStage.WORLD_OBSERVATION, "mode=" + data.getBehaviourMode().name(), false);
        }
        if (zain.hasPendingChestTask() || zain.isDeliverToOwnerAfterMine() || zain.getForcedCombatTarget() != null) {
            setActiveExternalTask(ctx, entityId, srvKey, dimId, "owner:command_task", "Owner-requested action",
                TaskSource.OWNER_COMMAND, PRIO_OWNER_COMMAND, "owner", gameTime, 600);
            return finish(ctx, PipelineStage.WORLD_OBSERVATION, "owner task active", false);
        }
        if (zain.isOwnerCommandActive(gameTime)) {
            setActiveExternalTask(ctx, entityId, srvKey, dimId, "owner:command_hold", "Following owner command",
                TaskSource.OWNER_COMMAND, PRIO_OWNER_COMMAND, "owner", gameTime, 600);
            return finish(ctx, PipelineStage.WORLD_OBSERVATION, "owner command cooldown active", false);
        }
        if (zain.getZainState() == ZainState.STAY || zain.getZainState() == ZainState.RETURN_TO_PLAYER) {
            setActiveExternalTask(ctx, entityId, srvKey, dimId,
                "owner:" + zain.getZainState().name().toLowerCase(),
                zain.getZainState().name(), TaskSource.OWNER_COMMAND, PRIO_OWNER_COMMAND, "owner", gameTime, 600);
            return finish(ctx, PipelineStage.WORLD_OBSERVATION, "state=" + zain.getZainState().name(), false);
        }

        long worldDay = ZainCampaignManager.getWorldDay(sl);
        if (ZainConfig.COMMON.enableDay1000Report.get() && worldDay >= 1000L && !data.isDay1000ReportSent() && owner != null) {
            data.setDay1000ReportSent(true);
            String report = ZainCampaignManager.buildDay1000Report(zain, sl, data);
            zain.sendChatToOwner(report, ZainMood.PROUD, data.getLanguagePreference());
        }

        // STAGE 2: PERCEPTION (verify active task first)
        setStage(ctx, PipelineStage.PERCEPTION);
        ZainCognitiveEngine.verifyPendingAction(zain, sl, data, owner);
        syncVerificationToActiveTask(ctx, entityId, gameTime);

        // STAGE 5 (FAST-PATH PRIORITY GUARDS): Handle emergencies, combat, owner assist,
        // specialist leases, and already-active tasks BEFORE running heavy Stage 3/4 scans.
        setStage(ctx, PipelineStage.GOAL_EVALUATION);
        if (zain.isOnFire() || zain.isInLava() || (zain.isInWater() && zain.getAirSupply() < 80)) {
            ZainInventoryManager.equipEmergencyTotemOffhand(zain);
            if (!isActiveGoalKey(ctx, "survive:hazard")) {
                interruptActiveTask(ctx, zain, "emergency hazard detected", gameTime, false);
            }
            setActiveExternalTask(ctx, entityId, srvKey, dimId, "survive:hazard", "Immediate hazard escape",
                TaskSource.EMERGENCY_SURVIVAL, PRIO_EMERGENCY_SURVIVAL, "survive", gameTime, 200);
            return finish(ctx, PipelineStage.GOAL_EVALUATION, "emergency hazard", false);
        }
        if (zain.getHealth() < zain.getMaxHealth() * 0.35f) {
            ZainInventoryManager.equipEmergencyTotemOffhand(zain);
            boolean hasPotion = ZainInventoryManager.findHealingPotionSlot(zain.getBackpack()) >= 0;
            boolean hasFood = zain.getFoodLevel() < 20
                && ZainInventoryManager.findFoodSlot(zain.getBackpack(), true) >= 0;
            boolean needsShelter = (!sl.isDay() || sl.isThundering()) && !hasOverheadCover(sl, zain.blockPosition());
            if (hasPotion || hasFood || needsShelter) {
                if (!isActiveGoalKey(ctx, "survive:low_hp")) {
                    interruptActiveTask(ctx, zain, "low HP recovery", gameTime, false);
                }
                setActiveExternalTask(ctx, entityId, srvKey, dimId, "survive:low_hp", "Recover health",
                    TaskSource.EMERGENCY_SURVIVAL, PRIO_EMERGENCY_SURVIVAL, "survive", gameTime, 200);
                data.setActiveGoal("survive", "recover_health");
                return finish(ctx, PipelineStage.GOAL_EVALUATION, "low health recovery", false);
            }
            // No food, no healing potion, and no urgent shelter needed:
            // Do NOT freeze Zain with navigation.stop() or a blocking P100 "survive" lease!
            if (isActiveGoalKey(ctx, "survive:low_hp")) {
                synchronized (ctx) {
                    ctx.activeTask = ctx.activeTask.withState(
                        TaskState.CANCELLED, "no food/potion — switching to forage/work", "", gameTime, false);
                    if (ctx.activeAuth != null && "survive".equals(ctx.activeAuth.executionOwner())) {
                        ctx.activeAuth = null;
                    }
                }
                ZainCognitiveEngine.releaseActionLease(entityId, "survive", gameTime, "no food/potion available");
            }
            if (ZainResourcePlanner.countAllFood(zain.getBackpack()) == 0
                && !ZainCognitiveEngine.isCoolingDown(data, "food:gather", gameTime)) {
                authorizeExecution(entityId, "food", 62, "food:gather", "food", "gather edible food", gameTime, 400);
                data.setActiveGoal("gather_food", "low_hp_no_food");
                zain.setCurrentTask("Low HP — finding food to heal");
                return finish(ctx, PipelineStage.GOAL_EVALUATION, "low HP seeking food", true);
            }
        }
        if (zain.getTarget() != null && zain.getTarget().isAlive()) {
            return finish(ctx, PipelineStage.GOAL_EVALUATION, "live combat target", false);
        }
        ZainInventoryManager.equipBestArmor(zain);

        if (ZainConfig.COMMON.enableCombatAssistance.get()
            && owner != null && owner.isAlive() && owner.getHealth() < 8.0f && zain.distanceTo(owner) < 28.0f) {
            if (zain.isAutonomousTaskActive() || zain.getZainState() == ZainState.EXPLORE) {
                interruptActiveTask(ctx, zain, "Owner low HP — urgent assistance", gameTime, false);
                ZainBrainCore.pauseActiveTask(data, "Owner low HP — urgent assistance");
                zain.setAutonomousTaskActive(false);
                zain.setZainState(ZainState.FOLLOW);
                zain.setCurrentTask("Covering injured owner");
                ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.PRIORITIZE,
                    "assist:owner_low_hp", "Owner HP low — pausing chores to protect teammate");
            }
            setActiveExternalTask(ctx, entityId, srvKey, dimId, "assist:owner_low_hp", "Covering injured owner",
                TaskSource.OWNER_ASSIST, PRIO_OWNER_ASSIST, "combat", gameTime, 240);
            return finish(ctx, PipelineStage.GOAL_EVALUATION, "owner low HP assist", false);
        }

        if (ZainCognitiveEngine.isLeaseHeldByOther(entityId, "autonomous", gameTime)) {
            return finish(ctx, PipelineStage.GOAL_EVALUATION, "yielded to authorized specialist", false);
        }

        if (!isIndependent && owner != null && !ZainConfig.COMMON.independentAwayFromOwner.get()
            && zain.distanceTo(owner) > 28.0f) {
            return finish(ctx, PipelineStage.GOAL_EVALUATION, "owner out of autonomous range", false);
        }

        BuildPlan activePlan = data.getActiveBuildPlan();
        if (activePlan != null && activePlan.isApproved() && !activePlan.isComplete()) {
            setActiveExternalTask(ctx, entityId, srvKey, dimId,
                "build:" + activePlan.getName().toLowerCase().replace(' ', '_'),
                activePlan.getName(), TaskSource.ACTIVE_OWNER_TASK, PRIO_ACTIVE_OWNER_TASK, "build", gameTime, 1200);
            data.setActiveGoal("build", activePlan.getName());
            return finish(ctx, PipelineStage.GOAL_EVALUATION, "active approved BuildPlan", false);
        }
        ZainState curState = zain.getZainState();
        if ((curState == ZainState.MINE || curState == ZainState.CRAFT || curState == ZainState.FARM || curState == ZainState.BUILD)
            && !zain.isAutonomousTaskActive()) {
            setActiveExternalTask(ctx, entityId, srvKey, dimId,
                "owner:" + curState.name().toLowerCase(), "Owner " + curState.name(),
                TaskSource.ACTIVE_OWNER_TASK, PRIO_ACTIVE_OWNER_TASK, curState.name().toLowerCase(), gameTime, 800);
            return finish(ctx, PipelineStage.GOAL_EVALUATION, "owner explicit task running", false);
        }
        if (zain.isAutonomousTaskActive()
            && (curState == ZainState.MINE || curState == ZainState.CRAFT || curState == ZainState.BUILD || curState == ZainState.FARM)) {
            return finish(ctx, PipelineStage.GOAL_EVALUATION, "autonomous specialist executing", false);
        }

        // STAGE 3: SITUATION_ANALYSIS (only runs when Zain actually needs a new decision)
        setStage(ctx, PipelineStage.SITUATION_ANALYSIS);
        ZainRoutineScheduler.ScheduleDecision routine = ZainRoutineScheduler.evaluateBestActivity(zain, sl, data, owner);
        ZainCognitiveEngine.setRoutineContextHint(entityId, routine.activity().name(), routine.reason());
        ZainBrainCore.BrainSnapshot brainSnap = ZainBrainCore.evaluateCycle(zain, sl, data, owner);
        synchronized (ctx) {
            ctx.lastRoutineHint = routine.activity().name() + ": " + routine.reason();
            ctx.lastShortageSummary = brainSnap.shortageSummary();
            ctx.lastTeamSummary = brainSnap.teamSummary();
        }

        // STAGE 4: MEMORY_RETRIEVAL
        setStage(ctx, PipelineStage.MEMORY_RETRIEVAL);
        ZainCognitiveEngine.CandidateGoal cogTop = ZainCognitiveEngine.think(zain, sl, data, owner);

        ZainCognitiveEngine.SituationalContext sit = ZainCognitiveEngine.getLastSituation(entityId);
        if (sit != null && sit.shouldHoldPosition() && !isIndependent && data.getActiveBuildPlan() == null) {
            return finish(ctx, PipelineStage.GOAL_EVALUATION, "holding position safely", false);
        }

        // STAGE 6: PLAN_GENERATION (pure proposals from ZainIndependentPlanner)
        setStage(ctx, PipelineStage.PLAN_GENERATION);
        if (isIndependent) {
            List<ZainIndependentPlanner.PlanStep> planSteps = ZainIndependentPlanner.buildPlan(zain, sl, data, gameTime);
            List<String> stepLabels = new ArrayList<>();
            synchronized (ctx) {
                // Keep emergency & owner commands in queue when refreshing planner proposals
                ctx.taskQueue.removeIf(t -> t.source() == TaskSource.PLANNER_PROPOSAL);
                for (ZainIndependentPlanner.PlanStep s : planSteps) {
                    if (stepLabels.size() < 6) stepLabels.add(s.label());
                    ZainIndependentPlanner.PlanProposal prop = ZainIndependentPlanner.wrapStepAsProposal(s, zain, sl, data, gameTime);
                    if (prop.dependenciesMet()) {
                        enqueueTaskWithPolicy(ctx, toUnifiedTask(entityId, srvKey, dimId, prop, gameTime));
                    }
                }
            }
            data.setIndependentPlanSteps(stepLabels);
            ZainIndependentPlanner.maybeRefreshAiStrategicNote(zain, sl, data, stepLabels);
        } else if (cogTop != null) {
            ZainIndependentPlanner.maybeRefreshAiStrategicNote(zain, sl, data, List.of(cogTop.label()));
        }

        // STAGE 7 & 8: PRIORITY_SELECTION -> TASK_AUTHORIZATION -> TASK_EXECUTION
        setStage(ctx, PipelineStage.PRIORITY_SELECTION);
        // Self-correction: if the active/top ordinary goal recently stalled, pivot cleanly to the diagnosed alternative
        ZainCognitiveEngine.SelfCorrectionState activeCorr = ZainCognitiveEngine.getActiveCorrection(entityId);
        if (activeCorr != null && activeCorr.active()
            && cogTop != null && cogTop.goalKey().equals(activeCorr.stalledGoalKey())
            && cogTop.kind() != ZainCognitiveEngine.ActionKind.EMERGENCY_SURVIVAL
            && cogTop.kind() != ZainCognitiveEngine.ActionKind.ASSIST_OWNER) {
            for (ZainCognitiveEngine.CandidateGoal cand : ZainCognitiveEngine.getLastCandidates(entityId)) {
                if (cand.goalKey().equals(activeCorr.alternativeGoalKey()) && cand.feasible()
                    && cand.kind() != ZainCognitiveEngine.ActionKind.NONE) {
                    cogTop = cand;
                    break;
                }
            }
        }
        // Fuzzy logic anti-jitter arbitration when multiple high-priority survival goals conflict
        boolean fuzzyApprovedSwitch = false;
        ZainCognitiveEngine.CandidateGoal fuzzyWinner = arbitrateGoalsFuzzy(
            ctx, ZainCognitiveEngine.getLastCandidates(entityId), cogTop, gameTime
        );
        if (fuzzyWinner != cogTop) {
            cogTop = fuzzyWinner;
        }
        double cogThreshold = isIndependent ? 45.0D : 55.0D;
        boolean urgentCog = cogTop != null
            && (cogTop.kind() == ZainCognitiveEngine.ActionKind.EMERGENCY_SURVIVAL
                || cogTop.kind() == ZainCognitiveEngine.ActionKind.ASSIST_OWNER);
        if (cogTop != null && cogTop.feasible() && (urgentCog || cogTop.utilityScore() >= cogThreshold)) {
            int prio = priorityForCognitiveKind(cogTop.kind());
            fuzzyApprovedSwitch = isDecisiveFuzzySurvivalSwitch(ctx, cogTop, gameTime);
            if (canStartTask(ctx, cogTop.goalKey(), prio, gameTime, fuzzyApprovedSwitch)) {
                setStage(ctx, PipelineStage.TASK_AUTHORIZATION);
                if (executeCognitiveGoal(ctx, zain, sl, data, owner, cogTop, prio, srvKey, dimId, gameTime)) {
                    setStage(ctx, PipelineStage.MEMORY_UPDATE);
                    ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.EXECUTE, cogTop.goalKey(), cogTop.label());
                    return finish(ctx, PipelineStage.MEMORY_UPDATE, "authorized cognitive goal " + cogTop.goalKey(), true);
                }
            }
        }

        if (isIndependent) {
            UnifiedTask nextStep = pollNextRunnableQueuedStep(ctx, data, gameTime);
            if (nextStep != null && canStartTask(ctx, nextStep.goalKey(), nextStep.priority(), gameTime)) {
                if (curState == ZainState.EXPLORE && zain.isAutonomousTaskActive()
                    && nextStep.actionKind() == ZainCognitiveEngine.ActionKind.EXPLORE) {
                    return finish(ctx, PipelineStage.PRIORITY_SELECTION, "already exploring", false);
                }
                setStage(ctx, PipelineStage.TASK_AUTHORIZATION);
                if (executeQueuedTask(ctx, zain, sl, data, owner, nextStep, gameTime)) {
                    recordIndependentStepCompletionIfVerified(entityId, data, nextStep.label());
                    data.setIndependentCurrentStep(nextStep.label());
                    data.setActiveGoal(nextStep.goalKey(), nextStep.label());
                    setStage(ctx, PipelineStage.MEMORY_UPDATE);
                    ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.EXECUTE,
                        nextStep.goalKey(), "[Plan] " + nextStep.label());
                    return finish(ctx, PipelineStage.MEMORY_UPDATE, "authorized queued plan " + nextStep.goalKey(), true);
                }
            }
        }

        ZainTeamworkCoordinator.TeamworkSignal team = ZainTeamworkCoordinator.evaluateOwnerActivity(zain, sl, owner);
        if (ZainConfig.COMMON.enableCombatAssistance.get()
            && team.activity() == ZainTeamworkCoordinator.OwnerActivity.COMBAT_DANGER) {
            if (zain.isAutonomousTaskActive() || curState == ZainState.EXPLORE) {
                interruptActiveTask(ctx, zain, "Threat detected near owner", gameTime, false);
                zain.setAutonomousTaskActive(false);
                zain.setZainState(ZainState.FOLLOW);
                zain.setCurrentTask("Backing up owner in danger");
                ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.PRIORITIZE,
                    "assist:combat", "Threat detected near owner — switching to backup");
            }
            return finish(ctx, PipelineStage.PRIORITY_SELECTION, "team combat backup", false);
        }
        handleTeamworkCooperation(zain, sl, data, owner, team, gameTime);

        setStage(ctx, PipelineStage.TASK_EXECUTION);
        if (runSurvivalAndProgressionFallback(ctx, zain, sl, data, owner, brainSnap, routine, worldDay, srvKey, dimId, gameTime)) {
            setStage(ctx, PipelineStage.MEMORY_UPDATE);
            return finish(ctx, PipelineStage.MEMORY_UPDATE, "authorized survival fallback", true);
        }

        synchronized (ctx) {
            ctx.idleExploreTicks++;
            if (ctx.idleExploreTicks >= 4 && curState == ZainState.FOLLOW
                && (owner == null || zain.distanceTo(owner) < 18.0f)
                && !ZainCognitiveEngine.isCoolingDown(data, "explore:scout", gameTime)) {
                ctx.idleExploreTicks = 0;
                data.recordRoutineCompleted("EXPLORATION", gameTime);
                data.setActiveGoal("explore", "scout_resources");
                UnifiedTask exploreTask = newTask(
                    entityId, srvKey, dimId, "explore:scout", "Scout resources & caves",
                    TaskSource.ROUTINE_EXPLORE, ZainCognitiveEngine.ActionKind.EXPLORE, "scout", 1,
                    PRIO_ROUTINE_EXPLORE, "", "explore", "discover new biome/cave/structure/ore",
                    "recordDiscovery()", "idle exploration", gameTime, 600
                );
                authorizeAndActivate(ctx, exploreTask, "explore", 40, gameTime, 600);
                ZainCognitiveEngine.CandidateGoal synthetic = new ZainCognitiveEngine.CandidateGoal(
                    "explore:scout", "Scout resources & caves", ZainCognitiveEngine.ActionKind.EXPLORE, "scout", 1,
                    0, 0, 0, 0, 0, 40.0D, true, false, "idle exploration", ""
                );
                ZainCognitiveEngine.beginTaskVerification(zain, sl, data, synthetic);
                zain.setAutonomousTaskActive(true);
                zain.setZainState(ZainState.EXPLORE);
                zain.setCurrentTask("Autonomous: scouting resources & caves");
                setStage(ctx, PipelineStage.MEMORY_UPDATE);
                return finish(ctx, PipelineStage.MEMORY_UPDATE, "authorized idle exploration", true);
            }
        }
        return finish(ctx, PipelineStage.RESULT_VERIFICATION, "no action needed", false);
    }

    // ---- Internal Authorization, Interruption & Task Helpers ----

    private static UnifiedTask newTask(
        UUID entityId, String srvKey, String dimId, String goalKey, String label,
        TaskSource source, ZainCognitiveEngine.ActionKind kind, String targetParam, int count,
        int priority, String reqResources, String execOwner, String expectedOutcome,
        String verificationReq, String reason, long nowTick, int timeoutTicks
    ) {
        return new UnifiedTask(
            UNIFIED_TASK_SEQ.getAndIncrement(), 0L, entityId, srvKey, dimId, goalKey, label,
            source, kind, targetParam, count, priority, TaskState.QUEUED,
            reqResources == null ? "" : reqResources,
            execOwner == null ? "autonomous" : execOwner,
            expectedOutcome == null ? label : expectedOutcome,
            verificationReq == null ? "task-specific verification" : verificationReq,
            reason == null ? label : reason,
            "queued", "", 0, DEFAULT_MAX_RETRIES, nowTick, timeoutTicks, nowTick, false
        );
    }

    private static void authorizeAndActivate(
        BrainContext ctx, UnifiedTask task, String execOwner, int leasePriority, long nowTick, int timeoutTicks
    ) {
        long token = AUTH_TOKEN_SEQ.getAndIncrement();
        UnifiedTask authTask = task.withAuth(execOwner, token, nowTick, timeoutTicks);
        ctx.activeTask = authTask;
        ctx.activeAuth = new TaskAuthorization(
            token, authTask.seqId(), task.ownerEntityId(), task.dimensionId(),
            execOwner, leasePriority, nowTick, timeoutTicks,
            task.goalKey(), task.expectedOutcome()
        );
        ZainCognitiveEngine.requestActionLease(
            task.ownerEntityId(), execOwner, leasePriority,
            task.goalKey(), task.targetParam(), task.expectedOutcome(), nowTick, timeoutTicks
        );
    }

    private static boolean isActiveGoalKey(BrainContext ctx, String goalKey) {
        synchronized (ctx) {
            return ctx.activeTask != null && !ctx.activeTask.isTerminal() && goalKey.equals(ctx.activeTask.goalKey());
        }
    }

    // ---- Fuzzy Logic Survival Goal Sorting & Anti-Jitter Arbitration ----

    private static double fuzzyClamp01(double value) {
        if (!Double.isFinite(value) || value <= 0.0D) return 0.0D;
        return Math.min(1.0D, value);
    }

    private static double fuzzyRampUp(double x, double lowEnd, double highStart) {
        if (highStart <= lowEnd) return x >= highStart ? 1.0D : 0.0D;
        return fuzzyClamp01((x - lowEnd) / (highStart - lowEnd));
    }

    private static double fuzzyRampDown(double x, double lowEnd, double highStart) {
        return 1.0D - fuzzyRampUp(x, lowEnd, highStart);
    }

    /**
     * Computes a normalized [0..1] fuzzy membership representing how critical and stable
     * a goal is as a survival action (urgency + importance + safety margin).
     */
    private static double fuzzySurvivalMembership(ZainCognitiveEngine.CandidateGoal goal) {
        double urg = fuzzyRampUp(goal.urgency(), 40.0D, 95.0D);
        double imp = fuzzyRampUp(goal.importance(), 45.0D, 95.0D);
        double safety = fuzzyRampDown(goal.risk(), 15.0D, 90.0D);
        return fuzzyClamp01((urg * 0.50D) + (imp * 0.35D) + (safety * 0.15D));
    }

    private static double fuzzyCommitmentBonus(long dwellTicks) {
        if (dwellTicks < 0L) return 0.0D;
        double decay = dwellTicks <= FUZZY_DWELL_PEAK_TICKS
            ? 1.0D
            : fuzzyRampDown(dwellTicks, FUZZY_DWELL_PEAK_TICKS, FUZZY_DWELL_DECAY_END_TICKS);
        return FUZZY_MAX_COMMITMENT_BONUS * decay;
    }

    private static double fuzzySwitchMargin(
        ZainCognitiveEngine.CandidateGoal active,
        ZainCognitiveEngine.CandidateGoal challenger,
        long dwellTicks
    ) {
        // Immediate physical crisis always preempts non-emergency tasks with zero deadband
        if (challenger.kind() == ZainCognitiveEngine.ActionKind.EMERGENCY_SURVIVAL
            && active.kind() != ZainCognitiveEngine.ActionKind.EMERGENCY_SURVIVAL
            && challenger.urgency() >= 95.0D) {
            return 0.0D;
        }
        double activeSurv = fuzzySurvivalMembership(active);
        double challSurv = fuzzySurvivalMembership(challenger);
        double conflictStrength = (activeSurv >= FUZZY_HIGH_SURVIVAL_THRESHOLD
            && challSurv >= FUZZY_HIGH_SURVIVAL_THRESHOLD)
            ? Math.min(activeSurv, challSurv)
            : 0.0D;
        double dwellDecay = fuzzyRampDown(dwellTicks, FUZZY_DWELL_PEAK_TICKS, FUZZY_DWELL_DECAY_END_TICKS);
        return (FUZZY_BASE_SWITCH_MARGIN + (conflictStrength * FUZZY_CONFLICT_SWITCH_MARGIN)) * dwellDecay;
    }

    private static double defuzzifiedGoalScore(
        ZainCognitiveEngine.CandidateGoal goal,
        String activeGoalKey,
        long dwellTicks
    ) {
        double base = Double.isFinite(goal.utilityScore()) ? goal.utilityScore() : 0.0D;
        double stability = fuzzySurvivalMembership(goal) * 6.0D;
        double commitment = (!activeGoalKey.isEmpty() && activeGoalKey.equals(goal.goalKey()))
            ? fuzzyCommitmentBonus(dwellTicks)
            : 0.0D;
        return base + stability + commitment;
    }

    /**
     * Evaluates the top pre-sorted candidates using fuzzy membership, decaying commitment,
     * and conflict deadbands so close survival goals do not oscillate across ticks.
     */
    private static ZainCognitiveEngine.CandidateGoal arbitrateGoalsFuzzy(
        BrainContext ctx,
        List<ZainCognitiveEngine.CandidateGoal> candidates,
        ZainCognitiveEngine.CandidateGoal fallbackTop,
        long gameTime
    ) {
        if (candidates == null || candidates.isEmpty()) return fallbackTop;
        // Preserve explicit self-correction pivots cleanly
        if (fallbackTop != null && candidates.get(0) != fallbackTop) return fallbackTop;

        String activeGoalKey;
        long dwellTicks;
        synchronized (ctx) {
            if (ctx.activeTask != null && !ctx.activeTask.isTerminal()) {
                activeGoalKey = ctx.activeTask.goalKey();
                dwellTicks = Math.max(0L, gameTime - ctx.activeTask.updatedTick());
            } else {
                activeGoalKey = "";
                dwellTicks = 0L;
            }
        }

        int cap = Math.min(candidates.size(), MAX_FUZZY_CANDIDATE_WINDOW);
        ZainCognitiveEngine.CandidateGoal best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        double bestSurv = -1.0D;
        ZainCognitiveEngine.CandidateGoal activeCandidate = null;
        double activeScore = Double.NEGATIVE_INFINITY;

        for (int i = 0; i < cap; i++) {
            ZainCognitiveEngine.CandidateGoal g = candidates.get(i);
            if (!g.feasible() || g.kind() == ZainCognitiveEngine.ActionKind.NONE) continue;

            // Keep EMERGENCY_SURVIVAL strictly above lower tiers
            if (best != null && best.kind() == ZainCognitiveEngine.ActionKind.EMERGENCY_SURVIVAL
                && g.kind() != ZainCognitiveEngine.ActionKind.EMERGENCY_SURVIVAL) {
                break;
            }
            if (best != null && best.kind() == ZainCognitiveEngine.ActionKind.ASSIST_OWNER
                && g.kind() != ZainCognitiveEngine.ActionKind.EMERGENCY_SURVIVAL
                && g.kind() != ZainCognitiveEngine.ActionKind.ASSIST_OWNER) {
                break;
            }

            double score = defuzzifiedGoalScore(g, activeGoalKey, dwellTicks);
            double surv = fuzzySurvivalMembership(g);
            if (!activeGoalKey.isEmpty() && activeGoalKey.equals(g.goalKey())) {
                activeCandidate = g;
                activeScore = score;
            }

            boolean wins;
            if (best == null) {
                wins = true;
            } else if (g.kind() == ZainCognitiveEngine.ActionKind.EMERGENCY_SURVIVAL
                && best.kind() != ZainCognitiveEngine.ActionKind.EMERGENCY_SURVIVAL) {
                wins = true;
            } else if (Math.abs(score - bestScore) <= FUZZY_TIE_BAND
                && fuzzySurvivalMembership(best) >= FUZZY_HIGH_SURVIVAL_THRESHOLD
                && surv >= FUZZY_HIGH_SURVIVAL_THRESHOLD) {
                // Fuzzy tie-break: favor higher urgency/importance/safety stability over jitter
                wins = surv > bestSurv;
            } else {
                wins = score > bestScore;
            }

            if (wins) {
                best = g;
                bestScore = score;
                bestSurv = surv;
            }
        }

        if (best == null) return fallbackTop;
        if (activeCandidate != null && best != activeCandidate) {
            double margin = fuzzySwitchMargin(activeCandidate, best, dwellTicks);
            if ((bestScore - activeScore) < margin) {
                return activeCandidate;
            }
        }
        return best;
    }

    private static boolean isDecisiveFuzzySurvivalSwitch(
        BrainContext ctx,
        ZainCognitiveEngine.CandidateGoal challenger,
        long gameTime
    ) {
        if (challenger == null) return false;
        synchronized (ctx) {
            UnifiedTask cur = ctx.activeTask;
            if (cur == null || cur.isTerminal() || cur.goalKey().equals(challenger.goalKey())) return false;
            int chalPrio = priorityForCognitiveKind(challenger.kind());
            if (chalPrio < PRIO_AUTONOMOUS_SURVIVAL || cur.priority() != chalPrio) return false;
            long dwell = Math.max(0L, gameTime - cur.updatedTick());
            return dwell >= (long) FUZZY_DWELL_PEAK_TICKS
                && fuzzySurvivalMembership(challenger) >= FUZZY_HIGH_SURVIVAL_THRESHOLD;
        }
    }

    private static boolean canStartTask(BrainContext ctx, String goalKey, int prio, long gameTime) {
        return canStartTask(ctx, goalKey, prio, gameTime, false);
    }

    private static boolean canStartTask(
        BrainContext ctx,
        String goalKey,
        int prio,
        long gameTime,
        boolean fuzzyApprovedSwitch
    ) {
        synchronized (ctx) {
            UnifiedTask cur = ctx.activeTask;
            if (cur == null || cur.isTerminal()) return true;
            if (cur.goalKey().equals(goalKey) && (gameTime - cur.updatedTick()) < 120L) return false;
            if (prio > cur.priority()) {
                ctx.interruptedTasks++;
                return true;
            }
            if (fuzzyApprovedSwitch && prio == cur.priority()) {
                ctx.interruptedTasks++;
                return true;
            }
            return (gameTime - cur.updatedTick()) > 240L;
        }
    }

    private static void setActiveExternalTask(
        BrainContext ctx, UUID entityId, String srvKey, String dimId,
        String goalKey, String label, TaskSource source, int prio,
        String execOwner, long gameTime, int timeoutTicks
    ) {
        synchronized (ctx) {
            if (ctx.activeTask != null && !ctx.activeTask.isTerminal() && ctx.activeTask.goalKey().equals(goalKey)) {
                ctx.activeTask = ctx.activeTask.withState(TaskState.ACTIVE, label, null, gameTime, false);
                ctx.activeAuth = new TaskAuthorization(
                    ctx.activeTask.authToken(), ctx.activeTask.seqId(), entityId, dimId,
                    execOwner, prio, gameTime, timeoutTicks, goalKey, label
                );
                return;
            }
            if (ctx.activeTask != null && !ctx.activeTask.isTerminal() && prio > ctx.activeTask.priority()) {
                ctx.interruptedTasks++;
            }
            UnifiedTask ext = newTask(
                entityId, srvKey, dimId, goalKey, label, source,
                ZainCognitiveEngine.ActionKind.NONE, "", 0, prio, "",
                execOwner, label, "external goal completion", label, gameTime, timeoutTicks
            );
            long token = AUTH_TOKEN_SEQ.getAndIncrement();
            ctx.activeTask = ext.withAuth(execOwner, token, gameTime, timeoutTicks).withState(TaskState.ACTIVE, label, "", gameTime, false);
            ctx.activeAuth = new TaskAuthorization(
                token, ctx.activeTask.seqId(), entityId, dimId,
                execOwner, prio, gameTime, timeoutTicks, goalKey, label
            );
        }
    }

    private static void interruptActiveTask(BrainContext ctx, ZainEntity zain, String reason, long gameTime, boolean cancel) {
        String prevOwner = null;
        synchronized (ctx) {
            if (ctx.activeAuth != null) {
                prevOwner = ctx.activeAuth.executionOwner();
                ctx.activeAuth = null;
            }
            if (ctx.activeTask != null && !ctx.activeTask.isTerminal()) {
                ctx.activeTask = ctx.activeTask.withState(
                    cancel ? TaskState.CANCELLED : TaskState.PAUSED, reason, reason, gameTime, false);
                ctx.interruptedTasks++;
            }
            ctx.clearPathTelemetry(false);
        }
        ZainCognitiveEngine.releaseActionLease(ctx.entityId, prevOwner, gameTime, reason);
        if (zain != null) {
            zain.getNavigation().stop();
        }
    }

    private static void syncVerificationToActiveTask(BrainContext ctx, UUID entityId, long gameTime) {
        ZainCognitiveEngine.VerificationTarget vt = ZainCognitiveEngine.getActiveVerification(entityId);
        synchronized (ctx) {
            if (ctx.activeTask == null || ctx.activeTask.isTerminal()) return;
            if (vt != null && vt.goalKey().equals(ctx.activeTask.goalKey())) {
                TaskState st = switch (vt.phase()) {
                    case COMPLETE -> TaskState.COMPLETED;
                    case ABANDON -> TaskState.FAILED;
                    case RETRY -> TaskState.PAUSED;
                    case VERIFY, MONITOR -> TaskState.VERIFYING;
                    default -> TaskState.ACTIVE;
                };
                ctx.activeTask = ctx.activeTask.withState(st, vt.progressNote(), vt.failureReason(), gameTime, st == TaskState.COMPLETED);
                if (st == TaskState.COMPLETED) {
                    ctx.completedTasks++;
                    ctx.activeAuth = null;
                } else if (st == TaskState.FAILED) {
                    ctx.failedTasks++;
                    ctx.activeAuth = null;
                }
            } else if (ZainCognitiveEngine.wasRecentlyVerifiedSuccess(entityId, ctx.activeTask.goalKey())) {
                ctx.activeTask = ctx.activeTask.withState(TaskState.COMPLETED, "verified success", "", gameTime, true);
                ctx.completedTasks++;
                ctx.activeAuth = null;
            }
        }
    }

    private static UnifiedTask pollNextRunnableQueuedStep(BrainContext ctx, ZainSavedData data, long gameTime) {
        synchronized (ctx) {
            // Queue is maintained in descending priority order: first runnable entry is optimal (O(1) common case)
            for (int i = 0; i < ctx.taskQueue.size(); i++) {
                UnifiedTask t = ctx.taskQueue.get(i);
                if (!ZainCognitiveEngine.isCoolingDown(data, t.goalKey(), gameTime)) {
                    return t;
                }
            }
            return null;
        }
    }

    private static UnifiedTask toUnifiedTask(
        UUID entityId, String srvKey, String dimId, ZainIndependentPlanner.PlanProposal prop, long gameTime
    ) {
        ZainIndependentPlanner.PlanStep s = prop.step();
        ZainCognitiveEngine.ActionKind ak = switch (s.kind()) {
            case STORE -> ZainCognitiveEngine.ActionKind.DEPOSIT_STORAGE;
            case CRAFT -> ZainCognitiveEngine.ActionKind.CRAFT;
            case MINE -> ZainCognitiveEngine.ActionKind.MINE;
            case FARM -> ZainCognitiveEngine.ActionKind.FARM;
            case SHELTER -> ZainCognitiveEngine.ActionKind.BUILD_SHELTER;
            case EXPLORE -> ZainCognitiveEngine.ActionKind.EXPLORE;
            case WAIT -> ZainCognitiveEngine.ActionKind.NONE;
        };
        int prio = switch (s.kind()) {
            case SHELTER -> PRIO_AUTONOMOUS_SURVIVAL + 8;
            case STORE -> PRIO_AUTONOMOUS_SURVIVAL + 5;
            case CRAFT, MINE, FARM -> PRIO_AUTONOMOUS_SURVIVAL;
            case EXPLORE -> PRIO_ROUTINE_EXPLORE + 5;
            case WAIT -> 10;
        };
        return newTask(
            entityId, srvKey, dimId, s.goalKey(), s.label(),
            TaskSource.PLANNER_PROPOSAL, ak, s.target(), s.batchCount(), prio,
            prop.requiredResources(), execOwnerFor(ak), prop.expectedOutcome(),
            "verify:" + s.goalKey(), prop.reason(), gameTime, DEFAULT_TIMEOUT_TICKS
        );
    }

    private static String execOwnerFor(ZainCognitiveEngine.ActionKind kind) {
        return switch (kind) {
            case EMERGENCY_SURVIVAL -> "survive";
            case ASSIST_OWNER -> "combat";
            case DEPOSIT_STORAGE -> "smelt";
            case GATHER_FOOD -> "food";
            case FARM -> "farm";
            case CRAFT -> "craft";
            case MINE -> "mine";
            case BUILD_SHELTER -> "build";
            case EXPLORE -> "explore";
            case RETURN_HOME_SAFE -> "autonomous";
            case PROPOSE_APPROVAL, NONE -> "autonomous";
        };
    }

    private static void recordIndependentStepCompletionIfVerified(UUID entityId, ZainSavedData data, String nextLabel) {
        String prev = data.getIndependentCurrentStep();
        if (prev.isEmpty() || prev.equals(nextLabel)) return;
        String prevGoal = data.getActiveGoalKey();
        if (!prevGoal.isEmpty() && ZainCognitiveEngine.wasRecentlyVerifiedSuccess(entityId, prevGoal)) {
            data.recordIndependentStepCompleted(prev);
        }
    }

    private static int priorityForCognitiveKind(ZainCognitiveEngine.ActionKind kind) {
        return switch (kind) {
            case EMERGENCY_SURVIVAL -> PRIO_EMERGENCY_SURVIVAL;
            case ASSIST_OWNER -> PRIO_OWNER_ASSIST;
            case BUILD_SHELTER -> PRIO_AUTONOMOUS_SURVIVAL + 8;
            case DEPOSIT_STORAGE, GATHER_FOOD, FARM, RETURN_HOME_SAFE, CRAFT, MINE -> PRIO_AUTONOMOUS_SURVIVAL;
            case EXPLORE, PROPOSE_APPROVAL, NONE -> PRIO_ROUTINE_EXPLORE;
        };
    }

    private static String serverKeyOf(ServerLevel sl) {
        return sl.getServer() != null ? Integer.toHexString(System.identityHashCode(sl.getServer())) : "local";
    }

    private static void setStage(BrainContext ctx, PipelineStage stage) {
        synchronized (ctx) { ctx.lastStage = stage; }
    }

    private static CycleResult finish(BrainContext ctx, PipelineStage stage, String reason, boolean dispatched) {
        synchronized (ctx) {
            ctx.lastStage = stage;
            ctx.lastDecisionReason = reason;
            return new CycleResult(stage, ctx.activeTask, ctx.activeAuth, ctx.taskQueue.size(), reason, dispatched);
        }
    }

    // ---- Stage 8: Single Authorized Task Dispatcher ----

    private static boolean executeCognitiveGoal(
        BrainContext ctx, ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner,
        ZainCognitiveEngine.CandidateGoal goal, int prio, String srvKey, String dimId, long gameTime
    ) {
        UUID entityId = zain.getUUID();
        boolean started = false;
        switch (goal.kind()) {
            case EMERGENCY_SURVIVAL -> {
                ZainInventoryManager.equipEmergencyTotemOffhand(zain);
                ZainCognitiveEngine.releaseActionLease(entityId, "autonomous", gameTime, "yielding to survival/escape");
                ZainCognitiveEngine.beginTaskVerification(zain, sl, data, goal);
                data.setActiveGoal("survive", goal.reason());
                zain.setCurrentTask("Cognitive: " + goal.label());
                started = true;
            }
            case ASSIST_OWNER -> {
                if (owner != null && owner.isAlive() && ZainConfig.COMMON.enableCombatAssistance.get()) {
                    LivingEntity threat = ThreatEvaluator.findHighestPriorityThreat(zain, owner, 24.0);
                    if (threat != null && threat.isAlive()) {
                        ThreatEvaluator.CombatAccess acc = ThreatEvaluator.evaluateAccess(zain, threat, true);
                        if (!acc.canEngage()) threat = null;
                    }
                    boolean ownerInjured = owner.getHealth() < 10.0f;
                    if (threat == null && !ownerInjured) {
                        releaseExecution(entityId, "autonomous", gameTime, "owner safe, no reachable threats");
                        BuildPlan pausedPlan = data.getActiveBuildPlan();
                        if (pausedPlan != null && pausedPlan.isApproved() && !pausedPlan.isComplete()
                            && zain.getZainState() != ZainState.BUILD
                            && (zain.getTarget() == null || !zain.getTarget().isAlive())) {
                            zain.setZainState(ZainState.BUILD);
                            zain.setCurrentTask("Resuming build: " + pausedPlan.getName());
                        }
                        return false;
                    }
                    authorizeExecution(entityId, "autonomous", 65, goal.goalKey(), "owner", "protect injured owner", gameTime, 160);
                    ZainCognitiveEngine.beginTaskVerification(zain, sl, data, goal);
                    ZainCognitiveEngine.beginAssistTracking(zain, gameTime);
                    ZainBrainCore.pauseActiveTask(data, "Owner danger — urgent assistance");
                    zain.setAutonomousTaskActive(false);
                    zain.setZainState(ZainState.FOLLOW);
                    if (threat != null) {
                        zain.setTarget(threat);
                        zain.setCurrentTask("Cognitive: defending owner from " + threat.getType().getDescription().getString());
                    } else {
                        zain.setCurrentTask("Cognitive: " + goal.label());
                    }
                    started = true;
                }
            }
            case DEPOSIT_STORAGE -> {
                BlockPos chest = ZainEconomyManager.findBestStorageForDeposit(zain, sl, 18);
                if (chest != null) {
                    authorizeExecution(entityId, "autonomous", 50, goal.goalKey(), chest.toShortString(), "deposit surplus", gameTime, 450);
                    ZainCognitiveEngine.beginTaskVerification(zain, sl, data, goal);
                    data.setActiveGoal("storage", "deposit_surplus");
                    zain.requestDepositSurplusQuiet(chest);
                    zain.setCurrentTask("Cognitive: " + goal.label());
                    started = true;
                } else if (ZainResourcePlanner.countAllWoodValue(zain.getBackpack()) >= 8
                    && !ZainResourcePlanner.hasChestItem(zain.getBackpack())) {
                    dispatchCraft(zain, sl, data, "chest", "craft:chest", "Cognitive: crafting chest for full backpack");
                    return true;
                }
            }
            case GATHER_FOOD -> {
                boolean urgentFood = ZainResourcePlanner.countAllFood(zain.getBackpack()) == 0
                    && (zain.getFoodLevel() <= 14 || zain.getHealth() < zain.getMaxHealth() * 0.65f);
                authorizeExecution(entityId, "food", urgentFood ? 62 : 46, goal.goalKey(), "food", "gather edible food", gameTime, 500);
                ZainCognitiveEngine.beginTaskVerification(zain, sl, data, goal);
                data.setActiveGoal("gather_food", goal.reason());
                if (zain.getZainState() != ZainState.FOLLOW && zain.getZainState() != ZainState.EXPLORE) {
                    zain.setZainState(ZainState.FOLLOW);
                }
                zain.setCurrentTask("Cognitive: " + goal.label());
                started = true;
            }
            case FARM -> {
                if (ZainTeamworkCoordinator.hasMatureCropNear(sl, zain.blockPosition(), 12)) {
                    authorizeExecution(entityId, "farm", 48, goal.goalKey(), "crops", "harvest food", gameTime, 450);
                    ZainCognitiveEngine.beginTaskVerification(zain, sl, data, goal);
                    data.setActiveGoal("farm", goal.reason());
                    zain.setAutonomousTaskActive(true);
                    zain.setZainState(ZainState.FARM);
                    zain.setCurrentTask("Cognitive: " + goal.label());
                    zain.syncSnapshotToOwner();
                    started = true;
                }
            }
            case RETURN_HOME_SAFE -> {
                BlockPos home = data.getHome(dimId);
                if (home != null && sl.hasChunkAt(home) && zain.blockPosition().distSqr(home) > 196.0D
                    && isNavigationAuthorized(entityId, "autonomous", 48, gameTime)) {
                    authorizeExecution(entityId, "autonomous", 48, goal.goalKey(), home.toShortString(), "reach home base", gameTime, 600);
                    ZainCognitiveEngine.beginTaskVerification(zain, sl, data, goal);
                    data.setActiveGoal("return_home", home.toShortString());
                    navigateWithCachedHeuristic(ctx, zain, sl, home, 1.18D, gameTime);
                    zain.setCurrentTask("Cognitive: " + goal.label());
                    started = true;
                }
            }
            case CRAFT -> {
                if (!goal.targetParam().isEmpty()) {
                    dispatchCraft(zain, sl, data, goal.targetParam(), goal.goalKey(), "Cognitive: " + goal.label());
                    started = true;
                }
            }
            case MINE -> {
                if (!goal.targetParam().isEmpty() && !isGoalExhausted(zain, data, goal.goalKey(), gameTime)) {
                    dispatchMine(zain, data, sl, goal.targetParam(), goal.targetCount(), goal.goalKey(), "Cognitive: " + goal.label(), gameTime);
                    started = true;
                }
            }
            case EXPLORE -> {
                if (zain.getZainState() == ZainState.EXPLORE && zain.isAutonomousTaskActive()) return true;
                authorizeExecution(entityId, "explore", 40, goal.goalKey(), "scout", "discover new biome/cave/structure/ore", gameTime, 600);
                ZainCognitiveEngine.beginTaskVerification(zain, sl, data, goal);
                data.setActiveGoal("explore", goal.reason());
                zain.setAutonomousTaskActive(true);
                zain.setZainState(ZainState.EXPLORE);
                zain.setCurrentTask("Cognitive: " + goal.label());
                zain.syncSnapshotToOwner();
                started = true;
            }
            case BUILD_SHELTER -> {
                BlockPos existing = data.getActiveBuildPlan() != null && !data.getActiveBuildPlan().isComplete()
                    ? data.getActiveBuildPlan().getOrigin() : null;
                if (existing != null && data.getActiveBuildPlan().isApproved()) {
                    authorizeExecution(entityId, "build", 68, goal.goalKey(), existing.toShortString(), "complete shelter", gameTime, 1200);
                    ZainCognitiveEngine.beginTaskVerification(zain, sl, data, goal);
                    zain.setAutonomousTaskActive(true);
                    zain.setZainState(ZainState.BUILD);
                    zain.setCurrentTask("Cognitive: " + goal.label());
                    zain.syncSnapshotToOwner();
                    started = true;
                }
            }
            case PROPOSE_APPROVAL -> {
                if (owner != null && data.getPendingPermissionKey().isEmpty()) {
                    ZainProgressionHelper.requestPermission(
                        zain, data, goal.goalKey(), goal.label(),
                        "Dost, kya main " + goal.label() + " start karoon?",
                        "Friend, should I start: " + goal.label() + "?",
                        "دوست، کیا میں " + goal.label() + " شروع کروں؟"
                    );
                    return true;
                }
            }
            default -> {}
        }
        if (started) {
            String leaseOwner = leaseOwnerFor(goal.kind(), goal.targetParam());
            int leasePrio = leasePriorityFor(goal.kind(), goal.targetParam(), zain, prio);
            synchronized (ctx) {
                UnifiedTask task = newTask(
                    entityId, srvKey, dimId, goal.goalKey(), goal.label(),
                    TaskSource.COGNITIVE_GOAL, goal.kind(), goal.targetParam(), goal.targetCount(),
                    prio, goal.prerequisiteHint(), leaseOwner, goal.label(),
                    "verify:" + goal.goalKey(), goal.reason(), gameTime, DEFAULT_TIMEOUT_TICKS
                );
                authorizeAndActivate(ctx, task, leaseOwner, leasePrio, gameTime, DEFAULT_TIMEOUT_TICKS);
            }
        }
        return started;
    }

    private static String leaseOwnerFor(ZainCognitiveEngine.ActionKind kind, String targetParam) {
        return switch (kind) {
            case EMERGENCY_SURVIVAL -> "survive";
            case ASSIST_OWNER -> "combat";
            case CRAFT -> "smelt".equalsIgnoreCase(targetParam) ? "smelt" : "craft";
            case MINE -> "mine";
            case FARM -> "farm";
            case EXPLORE -> "explore";
            case GATHER_FOOD -> "food";
            case BUILD_SHELTER -> "build";
            default -> "autonomous";
        };
    }

    private static int leasePriorityFor(ZainCognitiveEngine.ActionKind kind, String targetParam, ZainEntity zain, int fallbackPrio) {
        return switch (kind) {
            case EMERGENCY_SURVIVAL -> 100;
            case ASSIST_OWNER -> 75;
            case BUILD_SHELTER -> 68;
            case GATHER_FOOD -> (zain != null && ZainResourcePlanner.countAllFood(zain.getBackpack()) == 0
                && (zain.getFoodLevel() <= 14 || zain.getHealth() < zain.getMaxHealth() * 0.65f)) ? 62 : 46;
            case CRAFT -> "smelt".equalsIgnoreCase(targetParam) ? 52 : 58;
            case MINE -> 50;
            case FARM -> 48;
            case EXPLORE -> 40;
            default -> fallbackPrio;
        };
    }

    private static boolean executeQueuedTask(
        BrainContext ctx, ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner,
        UnifiedTask step, long gameTime
    ) {
        UUID entityId = zain.getUUID();
        boolean started = false;
        switch (step.actionKind()) {
            case DEPOSIT_STORAGE -> {
                BlockPos chest = ZainEconomyManager.findBestStorageForDeposit(zain, sl, 20);
                if (chest != null) {
                    authorizeExecution(entityId, "autonomous", 50, step.goalKey(), chest.toShortString(), "deposit surplus", gameTime, 450);
                    ZainCognitiveEngine.beginTaskVerification(zain, sl, data, syntheticGoal(step, 55.0D));
                    zain.requestDepositSurplusQuiet(chest);
                    zain.setCurrentTask("[Independent] Storing surplus items");
                    started = true;
                } else if (ZainResourcePlanner.countAllWoodValue(zain.getBackpack()) >= 8
                    && !ZainResourcePlanner.hasChestItem(zain.getBackpack())) {
                    dispatchCraft(zain, sl, data, "chest", "craft:chest", "[Independent] Crafting chest for surplus storage");
                    synchronized (ctx) {
                        ctx.activeTask = step.withAuth("autonomous", AUTH_TOKEN_SEQ.getAndIncrement(), gameTime, 400);
                    }
                    return true;
                } else if (owner != null && zain.requestDepositSurplus(owner)) {
                    authorizeExecution(entityId, "autonomous", 50, step.goalKey(), "owner_storage", "deposit surplus", gameTime, 450);
                    ZainCognitiveEngine.beginTaskVerification(zain, sl, data, syntheticGoal(step, 52.0D));
                    zain.setCurrentTask("[Independent] Storing surplus items");
                    started = true;
                } else {
                    authorizeExecution(entityId, "autonomous", 40, "explore:storage_spot", "scout",
                        "discover new biome/cave/structure/ore", gameTime, 600);
                    zain.setAutonomousTaskActive(true);
                    zain.setZainState(ZainState.EXPLORE);
                    zain.setCurrentTask("[Independent] Scouting safe spot for storage");
                    synchronized (ctx) {
                        ctx.activeTask = step.withAuth("autonomous", AUTH_TOKEN_SEQ.getAndIncrement(), gameTime, 600);
                    }
                    return true;
                }
            }
            case CRAFT -> {
                dispatchCraft(zain, sl, data, step.targetParam(), step.goalKey(), "[Independent] " + step.label());
                started = true;
            }
            case MINE -> {
                dispatchMine(zain, data, sl, step.targetParam(), step.targetCount(), step.goalKey(), "[Independent] " + step.label(), gameTime);
                started = true;
            }
            case FARM -> {
                authorizeExecution(entityId, "farm", 48, step.goalKey(), "crops", "harvest & replant crops", gameTime, 450);
                ZainCognitiveEngine.beginTaskVerification(zain, sl, data, syntheticGoal(step, 50.0D));
                zain.setAutonomousTaskActive(true);
                zain.setZainState(ZainState.FARM);
                zain.setCurrentTask("[Independent] " + step.label());
                zain.syncSnapshotToOwner();
                started = true;
            }
            case BUILD_SHELTER -> {
                BlockPos origin = ZainIndependentPlanner.findSafeShelterOrigin(sl, zain.blockPosition());
                if (origin == null) {
                    data.recordGoalFailure("build:night_shelter");
                    ZainCognitiveEngine.recordActionOutcome(entityId, data, "build:night_shelter", false,
                        "no safe flat shelter origin nearby", gameTime);
                    return false;
                }
                BuildPlan shelter = ProceduralHouseBuilder.createQuickNightShelter(origin, data.getBuildMaterialCorrections());
                shelter.setDimensionId(sl.dimension().location().toString());
                shelter.setApproved(true);
                data.setActiveBuildPlan(shelter);
                authorizeExecution(entityId, "build", 68, "build:night_shelter", origin.toShortString(), "complete night shelter", gameTime, 1200);
                ZainCognitiveEngine.beginTaskVerification(zain, sl, data, syntheticGoal(step, 70.0D));
                zain.setAutonomousTaskActive(true);
                zain.setZainState(ZainState.BUILD);
                zain.setCurrentTask("[Independent] " + step.label());
                zain.syncSnapshotToOwner();
                started = true;
            }
            case EXPLORE -> {
                authorizeExecution(entityId, "explore", 40, step.goalKey(), "scout",
                    "discover new biome/cave/structure/ore", gameTime, 600);
                ZainCognitiveEngine.beginTaskVerification(zain, sl, data, syntheticGoal(step, 42.0D));
                zain.setAutonomousTaskActive(true);
                zain.setZainState(ZainState.EXPLORE);
                zain.setCurrentTask("[Independent] " + step.label());
                zain.syncSnapshotToOwner();
                started = true;
            }
            default -> {
                zain.setAutonomousTaskActive(false);
                zain.setCurrentTask("[Independent] " + step.label());
                return false;
            }
        }
        if (started) {
            String leaseOwner = leaseOwnerFor(step.actionKind(), step.targetParam());
            int leasePrio = leasePriorityFor(step.actionKind(), step.targetParam(), zain, step.priority());
            synchronized (ctx) {
                authorizeAndActivate(ctx, step, leaseOwner, leasePrio, gameTime, step.timeoutTicks());
            }
        }
        return started;
    }

    private static ZainCognitiveEngine.CandidateGoal syntheticGoal(UnifiedTask t, double score) {
        return new ZainCognitiveEngine.CandidateGoal(
            t.goalKey(), t.label(), t.actionKind(), t.targetParam(), t.targetCount(),
            0, 0, 0, 0, 0, score, true, false, t.reason(), t.requiredResources()
        );
    }

    private static void handleTeamworkCooperation(
        ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner,
        ZainTeamworkCoordinator.TeamworkSignal team, long gameTime
    ) {
        if (team.activity() == ZainTeamworkCoordinator.OwnerActivity.MINING && owner != null) {
            ZainTeamworkCoordinator.tryLightDarkMiningArea(zain, sl, owner);
            ZainTeamworkCoordinator.maybeAnnounceTeamwork(zain, data, owner,
                "Mining run mein saath hoon — alag blocks dekh raha hoon aur andhere mein torch laga dunga!",
                "I've got your back on this mining run — I'll avoid your exact blocks and light up dark spots!",
                "مائننگ میں ساتھ ہوں — اندھیرے میں مشعل لگا دوں گا!", ZainMood.FOCUSED);
        } else if (team.activity() == ZainTeamworkCoordinator.OwnerActivity.BUILDING && owner != null) {
            ZainTeamworkCoordinator.maybeAnnounceTeamwork(zain, data, owner,
                "Building project note kar liya — zaroorat ho to resources jama kar ke madad karta hoon!",
                "Noted our building project — let me know if you want me to gather or help build!",
                "تعمیراتی پروجیکٹ نوٹ کر لیا — مدد کے لیے تیار ہوں!", ZainMood.CHEERFUL);
        } else if (team.activity() == ZainTeamworkCoordinator.OwnerActivity.FARMING && owner != null
            && ZainResourcePlanner.countAllFood(zain.getBackpack()) < ZainConfig.COMMON.minFoodTarget.get() + 4
            && !ZainCognitiveEngine.isCoolingDown(data, "farm:team_harvest", gameTime)
            && (data.getRoutineLastDoneTick("FARMING") < 0L || gameTime - data.getRoutineLastDoneTick("FARMING") > 1200L)
            && ZainTeamworkCoordinator.hasMatureCropNear(sl, owner.blockPosition(), 8)) {
            authorizeExecution(zain.getUUID(), "autonomous", 45, "farm:team_harvest", "crops", "team harvest", gameTime, 450);
            ZainCognitiveEngine.beginTaskVerification(zain, sl, data, new ZainCognitiveEngine.CandidateGoal(
                "farm:team_harvest", "Teamwork harvest", ZainCognitiveEngine.ActionKind.FARM, "crops", 4,
                0, 0, 0, 0, 0, 50.0D, true, false, "team_harvest", ""
            ));
            data.setActiveGoal("farm", "team_harvest");
            zain.setAutonomousTaskActive(true);
            zain.setZainState(ZainState.FARM);
            zain.setCurrentTask("Teamwork: helping harvest ripe crops");
            ZainTeamworkCoordinator.maybeAnnounceTeamwork(zain, data, owner,
                "Chalo saath mein fasal kaat kar dubara beej lagate hain!",
                "I'll help harvest the ripe crops and replant alongside you!",
                "چلو ساتھ مل کر فصل کاٹ کر دوبارہ بیج لگاتے ہیں!", ZainMood.CHEERFUL);
            zain.syncSnapshotToOwner();
        }
    }

    private static boolean runSurvivalAndProgressionFallback(
        BrainContext ctx, ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner,
        ZainBrainCore.BrainSnapshot brainSnap, ZainRoutineScheduler.ScheduleDecision routine,
        long worldDay, String srvKey, String dimId, long gameTime
    ) {
        UUID entityId = zain.getUUID();
        String preset = data.getPlaystylePreset();
        ZainPersonality.PersonalityProfile profile = brainSnap.profile();
        SimpleContainer inv = zain.getBackpack();
        int food = ZainResourcePlanner.countAllFood(inv);
        int minFood = ZainConfig.COMMON.minFoodTarget.get() + ("fighter".equals(preset) ? 4 : 0) + profile.getFoodReserveBonus();
        int woodVal = ZainResourcePlanner.countAllWoodValue(inv);
        int minWood = ZainConfig.COMMON.minWoodTarget.get() + ("builder".equals(preset) ? 12 : 0) + profile.getBuildingReserveBonus();
        int cobble = ZainResourcePlanner.countCobbleAndStone(inv);
        int minCobble = ZainConfig.COMMON.minCobbleTarget.get() + ("builder".equals(preset) ? 20 : 0) + profile.getBuildingReserveBonus();
        int torches = ZainResourcePlanner.countTorches(inv);
        int minTorches = ZainConfig.COMMON.minTorchTarget.get() + ("builder".equals(preset) ? 4 : 0);
        int fuel = ZainResourcePlanner.countFuel(inv);
        int minCoal = ZainConfig.COMMON.minCoalTarget.get();
        int iron = ZainResourcePlanner.countIron(inv);
        int minIron = ZainConfig.COMMON.minIronTarget.get() + ("fighter".equals(preset) ? 6 : 0) + profile.getCombatGearBonus();
        int lowDur = ZainConfig.COMMON.lowToolDurabilityThreshold.get();
        int filledSlots = ZainInventoryManager.countFilledSlots(inv);
        long dayTime = sl.getDayTime() % 24000L;
        boolean duskOrNight = !sl.isDay() || dayTime >= 11500L;
        boolean inOverworld = sl.dimension().equals(Level.OVERWORLD);
        BlockPos home = data.getHome(dimId);
        BuildPlan activePlan = data.getActiveBuildPlan();

        if (ZainConfig.COMMON.autonomousBasePlacement.get() && home != null && sl.hasChunkAt(home)
            && zain.blockPosition().distSqr(home) <= 22.0 * 22.0) {
            if (ZainResourcePlanner.hasCraftingTableItem(inv) && !hasBlockNearby(sl, home, 8, Blocks.CRAFTING_TABLE)
                && zain.tryPlaceUtilityBlockNearHome(sl, Blocks.CRAFTING_TABLE, Items.CRAFTING_TABLE)) {
                data.addMemory(MemoryEntry.Category.BUILD, "Placed crafting table at base");
                maybeNotify(zain, data, owner, "Base par apna crafting table rakh diya!",
                    "Placed a crafting table at our base!", "بیس پر کرافٹنگ ٹیبل رکھ دیا!", ZainMood.PROUD);
                return true;
            }
            if (ZainResourcePlanner.hasFurnaceItem(inv) && !hasFurnaceNearby(sl, home, 8)
                && zain.tryPlaceUtilityBlockNearHome(sl, Blocks.FURNACE, Items.FURNACE)) {
                data.addMemory(MemoryEntry.Category.BUILD, "Placed furnace at base");
                maybeNotify(zain, data, owner, "Base par furnace laga diya — ab smelting aasaan hai!",
                    "Set up a furnace at our base!", "بیس پر بھٹی لگا دی!", ZainMood.PROUD);
                return true;
            }
            if (ZainResourcePlanner.hasChestItem(inv) && !hasChestNearby(sl, home, 8)
                && zain.tryPlaceUtilityBlockNearHome(sl, Blocks.CHEST, Items.CHEST)) {
                data.addMemory(MemoryEntry.Category.BUILD, "Placed storage chest at base");
                maybeNotify(zain, data, owner, "Base par storage chest rakh diya!",
                    "Placed a storage chest at our base!", "بیس پر چیسٹ رکھ دیا!", ZainMood.PROUD);
                return true;
            }
        }

        if (filledSlots >= 22) {
            BlockPos chest = ZainEconomyManager.findBestStorageForDeposit(zain, sl, 18);
            if (chest != null && !ZainCognitiveEngine.isCoolingDown(data, "storage:deposit", gameTime)) {
                authorizeExecution(entityId, "autonomous", 50, "storage:deposit", chest.toShortString(), "deposit surplus", gameTime, 450);
                ZainCognitiveEngine.beginTaskVerification(zain, sl, data, new ZainCognitiveEngine.CandidateGoal(
                    "storage:deposit", "Deposit surplus", ZainCognitiveEngine.ActionKind.DEPOSIT_STORAGE, "surplus", 1,
                    0, 0, 0, 0, 0, 55.0D, true, false, "backpack nearly full", ""
                ));
                data.setActiveGoal("storage", "deposit_surplus");
                data.recordRoutineCompleted("BUILDING_STORAGE", gameTime);
                zain.awardSkillXp(SkillType.RESOURCE_MANAGEMENT, 6, "organized surplus into base storage");
                zain.requestDepositSurplusQuiet(chest);
                return true;
            }
            if (ZainResourcePlanner.hasChestItem(inv) && home != null && sl.hasChunkAt(home)
                && zain.blockPosition().distSqr(home) <= 18.0 * 18.0) {
                zain.tryPlaceUtilityBlockNearHome(sl, Blocks.CHEST, Items.CHEST);
                return true;
            }
            if (woodVal >= 8 && !ZainResourcePlanner.hasChestItem(inv)
                && !ZainCognitiveEngine.isCoolingDown(data, "storage_chest", gameTime)) {
                dispatchCraft(zain, sl, data, "chest", "storage_chest", "Crafting chest for full backpack");
                return true;
            }
        }

        if (home != null && sl.hasChunkAt(home) && zain.blockPosition().distSqr(home) <= 24.0 * 24.0) {
            if (!hasBlockNearby(sl, home, 10, Blocks.CRAFTING_TABLE) && !ZainResourcePlanner.hasCraftingTableItem(inv)
                && woodVal >= 4 && !ZainCognitiveEngine.isCoolingDown(data, "base_table", gameTime)) {
                dispatchCraft(zain, sl, data, "crafting_table", "base_table", "Crafting a crafting table for base");
                return true;
            }
            if (!hasFurnaceNearby(sl, home, 10) && !ZainResourcePlanner.hasFurnaceItem(inv)
                && cobble >= 8 && !ZainCognitiveEngine.isCoolingDown(data, "base_furnace", gameTime)) {
                dispatchCraft(zain, sl, data, "furnace", "base_furnace", "Crafting a furnace for base");
                return true;
            }
        }

        String nextCraft = ZainResourcePlanner.pickNextCraftableUpgrade(zain, data.getGearShareMode());
        if (nextCraft != null && data.getGoalFailureCount("craft:" + nextCraft) < 2
            && !ZainCognitiveEngine.isCoolingDown(data, "craft:" + nextCraft, gameTime)) {
            dispatchCraft(zain, sl, data, nextCraft, "craft:" + nextCraft, "Autonomous: crafting " + nextCraft.replace('_', ' '));
            return true;
        }
        String progModeNow = data.getProgressionMode();
        if (("auto".equals(progModeNow) || "ask".equals(progModeNow))
            && ZainResourcePlanner.canCraftEnchantingTable(inv)
            && data.getGoalFailureCount("craft:enchanting_table") < 2
            && !ZainCognitiveEngine.isCoolingDown(data, "craft:enchanting_table", gameTime)) {
            dispatchCraft(zain, sl, data, "enchanting_table", "craft:enchanting_table", "Autonomous: crafting enchanting table");
            return true;
        }
        String sparePlayerCraft = ZainResourcePlanner.pickSparePlayerGearCraft(zain, data.getGearShareMode());
        if (sparePlayerCraft != null && data.getGoalFailureCount("craft:spare_" + sparePlayerCraft) < 2
            && !ZainCognitiveEngine.isCoolingDown(data, "craft:spare_" + sparePlayerCraft, gameTime)) {
            dispatchCraft(zain, sl, data, sparePlayerCraft, "craft:spare_" + sparePlayerCraft,
                "Crafting spare " + sparePlayerCraft.replace('_', ' ') + " for player/base");
            return true;
        }

        if ((ZainResourcePlanner.isMissingOrDamagedTool(zain, "pickaxe", lowDur)
            || ZainResourcePlanner.isMissingOrDamagedTool(zain, "axe", lowDur)
            || ZainResourcePlanner.isMissingOrDamagedTool(zain, "sword", lowDur))
            && data.getGoalFailureCount("chest_tools") < 2
            && !ZainCognitiveEngine.isCoolingDown(data, "chest_tools", gameTime)) {
            BlockPos toolChest = ZainEconomyManager.findRememberedChestForTools(sl, zain.blockPosition(), 28);
            if (toolChest == null) {
                toolChest = ZainInventoryManager.findNearestStorageContainer(
                    sl, zain.blockPosition(), 18, ZainInventoryManager::containerHasToolOrArmor);
            }
            if (toolChest != null) {
                authorizeExecution(entityId, "autonomous", 48, "chest_tools", toolChest.toShortString(), "retrieve tools", gameTime, 350);
                data.setActiveGoal("chest_tools", toolChest.toShortString());
                zain.requestRetrieveToolsQuiet(toolChest);
                return true;
            }
        }

        if (inOverworld && ZainConfig.COMMON.autonomousShelterBuilding.get() && duskOrNight && home == null
            && activePlan == null && !hasOverheadCover(sl, zain.blockPosition())
            && woodVal >= 20 && cobble >= 16 && data.getGoalFailureCount("build:night_shelter") < 1
            && !ZainCognitiveEngine.isCoolingDown(data, "build:night_shelter", gameTime)) {
            BlockPos origin = zain.blockPosition().relative(zain.getDirection(), 3);
            BuildPlan shelter = ProceduralHouseBuilder.createQuickNightShelter(origin, data.getBuildMaterialCorrections());
            shelter.setDimensionId(dimId);
            shelter.setApproved(true);
            data.setActiveBuildPlan(shelter);
            data.setHome(dimId, origin);
            authorizeExecution(entityId, "autonomous", 55, "build:night_shelter", origin.toShortString(), "complete night shelter", gameTime, 1200);
            ZainCognitiveEngine.beginTaskVerification(zain, sl, data, new ZainCognitiveEngine.CandidateGoal(
                "build:night_shelter", "Night survival shelter", ZainCognitiveEngine.ActionKind.BUILD_SHELTER, "shelter", 1,
                0, 0, 0, 0, 0, 70.0D, true, false, "night falling without home", ""
            ));
            data.setActiveGoal("build:night_shelter", origin.toShortString());
            zain.setAutonomousTaskActive(true);
            zain.setZainState(ZainState.BUILD);
            zain.setCurrentTask("Building night survival shelter");
            maybeNotify(zain, data, owner,
                "Raat ho rahi hai aur home nahi tha — apna chota survival shelter khud bana raha hoon!",
                "Night is falling and we don't have a home yet — building a quick survival shelter myself!",
                "رات ہو رہی ہے اور گھر نہیں ہے — چھوٹا شیلٹر بنا رہا ہوں!", ZainMood.FOCUSED);
            return true;
        }

        if (home != null && (routine.activity() == ZainRoutineScheduler.Activity.NIGHT_SAFETY_REST
            || (!sl.isDay() && (zain.getHealth() < zain.getMaxHealth() * 0.5f || filledSlots >= 24)))
            && sl.hasChunkAt(home) && zain.blockPosition().distSqr(home) > 12.0 * 12.0
            && isNavigationAuthorized(entityId, "autonomous", 48, gameTime)) {
            authorizeExecution(entityId, "autonomous", 48, "return_home", home.toShortString(), "reach base safely", gameTime, 500);
            data.setActiveGoal("return_home", home.toShortString());
            navigateWithCachedHeuristic(context(entityId), zain, sl, home, 1.18D, gameTime);
            zain.setCurrentTask("Heading home (" + routine.reason() + ")");
            return true;
        }

        if (food < minFood && !ZainCognitiveEngine.isCoolingDown(data, "food:gather", gameTime)) {
            boolean urgentFood = food == 0 && (zain.getFoodLevel() <= 14 || zain.getHealth() < zain.getMaxHealth() * 0.65f);
            authorizeExecution(entityId, "food", urgentFood ? 62 : 46, "food:gather", "food", "gather edible food", gameTime, 500);
            ZainCognitiveEngine.beginTaskVerification(zain, sl, data, new ZainCognitiveEngine.CandidateGoal(
                "food:gather", "Gather food", ZainCognitiveEngine.ActionKind.GATHER_FOOD, "food", Math.max(4, minFood - food),
                0, 0, 0, 0, 0, 60.0D, true, false, food + "/" + minFood, ""
            ));
            data.setActiveGoal("gather_food", food + "/" + minFood);
            if (zain.getZainState() != ZainState.FOLLOW && zain.getZainState() != ZainState.EXPLORE) {
                zain.setZainState(ZainState.FOLLOW);
            }
            zain.setCurrentTask("Autonomous: gathering food (" + food + "/" + minFood + ")");
            return true;
        }

        if (routine.activity() == ZainRoutineScheduler.Activity.FARMING
            && !ZainCognitiveEngine.isCoolingDown(data, "farm:crops", gameTime)
            && (ZainTeamworkCoordinator.hasMatureCropNear(sl, zain.blockPosition(), 12)
                || (home != null && sl.hasChunkAt(home) && zain.blockPosition().distSqr(home) <= 18.0 * 18.0
                    && ZainTeamworkCoordinator.hasMatureCropNear(sl, home, 10)))) {
            authorizeExecution(entityId, "farm", 48, "farm:crops", "crops", "harvest food", gameTime, 450);
            ZainCognitiveEngine.beginTaskVerification(zain, sl, data, new ZainCognitiveEngine.CandidateGoal(
                "farm:crops", "Harvest ripe crops", ZainCognitiveEngine.ActionKind.FARM, "crops", 4,
                0, 0, 0, 0, 0, 52.0D, true, false, routine.reason(), ""
            ));
            data.setActiveGoal("farm", routine.reason());
            zain.setAutonomousTaskActive(true);
            zain.setZainState(ZainState.FARM);
            zain.setCurrentTask("Daily routine: harvesting crops");
            zain.syncSnapshotToOwner();
            return true;
        }

        if (ZainConfig.COMMON.enableAutoResourceGathering.get()) {
            if (woodVal < minWood && !isGoalExhausted(zain, data, "mine:wood", gameTime)) {
                dispatchMine(zain, data, sl, "wood", Math.min(12, Math.max(4, (minWood - woodVal + 3) / 4)),
                    "mine:wood", "Autonomous: gathering wood", gameTime);
                return true;
            }
            if (cobble < minCobble && !isGoalExhausted(zain, data, "mine:stone", gameTime)) {
                dispatchMine(zain, data, sl, "stone", Math.min(16, minCobble - cobble),
                    "mine:stone", "Autonomous: mining cobblestone", gameTime);
                return true;
            }
            if ((fuel < minCoal || (torches < minTorches && fuel == 0))
                && !isGoalExhausted(zain, data, "mine:coal", gameTime)) {
                dispatchMine(zain, data, sl, "coal", Math.min(10, Math.max(4, minCoal - fuel)),
                    "mine:coal", "Autonomous: mining coal", gameTime);
                return true;
            }
        }

        ZainResourcePlanner.ProgressionTier tier = ZainResourcePlanner.getProgressionTier(zain);
        int pickTier = ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe");
        int armorDef = ZainResourcePlanner.getArmorDefenseTotal(zain);
        int rawOres = ZainResourcePlanner.countRawOres(inv);

        if (rawOres > 0 && fuel > 0 && cobble >= 8
            && !ZainResourcePlanner.hasFurnaceItem(inv)
            && !hasFurnaceNearby(sl, zain.blockPosition(), 14)
            && data.getGoalFailureCount("craft:furnace") < 2) {
            dispatchCraft(zain, sl, data, "furnace", "craft:furnace", "Crafting furnace to smelt ores for gear upgrades");
            return true;
        }
        if (ZainConfig.COMMON.enableAutoResourceGathering.get()) {
            if ((tier == ZainResourcePlanner.ProgressionTier.STONE || iron < minIron || armorDef < 15 || pickTier < 3)
                && pickTier >= 2 && ZainInventoryManager.countItem(inv, Items.RAW_IRON) < 12
                && !isGoalExhausted(zain, data, "mine:iron", gameTime)) {
                ZainMiningPlanner.MiningSpec ironSpec = ZainMiningPlanner.resolveSpec(sl, zain.blockPosition(), "iron");
                String ironLabel = ironSpec.minY() >= 180
                    ? "Autonomous: mining mountain iron (Y=200-232)"
                    : "Autonomous: mining iron (caves/Y=16)";
                dispatchMine(zain, data, sl, "iron", Math.min(12, Math.max(6, Math.max(minIron, 16) - iron)),
                    "mine:iron", ironLabel, gameTime);
                return true;
            }
            if (pickTier >= 3 && (ZainResourcePlanner.countDiamond(inv) < 12 || armorDef < 20 || pickTier < 4)
                && !isGoalExhausted(zain, data, "mine:diamond", gameTime)) {
                dispatchMine(zain, data, sl, "diamond", 4, "mine:diamond", "Autonomous: mining diamonds at Y=-58", gameTime);
                return true;
            }
            if (pickTier >= 2 && rawOres < 4 && !isGoalExhausted(zain, data, "mine:ore", gameTime)) {
                dispatchMine(zain, data, sl, "ore", 6, "mine:ore", "Autonomous: mining nearby ores", gameTime);
                return true;
            }
        }

        String progMode = data.getProgressionMode();
        ZainCampaignManager.CampaignObjective campObj = "overworld".equals(progMode) || "command".equals(progMode)
            ? null : ZainCampaignManager.evaluateNextCampaignObjective(zain, sl, data);
        if (campObj != null && campObj.needsApproval() && data.getPendingPermissionKey().isEmpty()
            && owner != null && (campObj.goalKey().startsWith("boss:") || campObj.goalKey().contains("nether"))
            && (ZainConfig.COMMON.requirePermissionForBosses.get() || "ask".equals(progMode))) {
            long nowMs = System.currentTimeMillis();
            if (nowMs - data.getLastProactiveNoteMs() >= ZainConfig.COMMON.proactiveChatCooldownSeconds.get() * 1000L) {
                data.setLastProactiveNoteMs(nowMs);
                ZainProgressionHelper.requestPermission(
                    zain, data, campObj.goalKey(), campObj.label(),
                    "Dost, hamari tayyari achi hai — kya hum " + campObj.label() + " start karein?",
                    "Friend, our gear looks ready — should we start: " + campObj.label() + "?",
                    "دوست، کیا ہم " + campObj.label() + " شروع کریں؟"
                );
                return true;
            }
        }
        if (campObj != null && !campObj.needsApproval() && !campObj.mineSuggestion().isEmpty()
            && campObj.targetCount() > 0
            && !isGoalExhausted(zain, data, "mine:" + campObj.mineSuggestion(), gameTime)
            && (data.getBehaviourMode() == ZainBehaviourMode.AUTONOMOUS || data.getBehaviourMode() == ZainBehaviourMode.INDEPENDENT)) {
            dispatchMine(zain, data, sl, campObj.mineSuggestion(), Math.min(12, campObj.targetCount()),
                campObj.goalKey(), "Campaign (Day " + worldDay + "): " + campObj.label(), gameTime);
            return true;
        }

        maybeSendProactiveNote(zain, data, owner, duskOrNight, woodVal, food, worldDay);
        maybeAskOwnerIfStuck(zain, data, owner, food < 2 ? "food" : woodVal < 4 ? "wood" : null);
        return false;
    }

    private static void dispatchCraft(ZainEntity zain, ServerLevel sl, ZainSavedData data, String item, String goalKey, String taskLabel) {
        UUID entityId = zain.getUUID();
        long nowTick = sl.getGameTime();
        int startItems = ZainCognitiveEngine.countSpecificTarget(zain, ZainCognitiveEngine.ActionKind.CRAFT, item);
        String execOwner = "smelt".equalsIgnoreCase(item) ? "smelt" : "craft";
        int execPrio = "smelt".equalsIgnoreCase(item) ? 52 : 58;
        authorizeExecution(entityId, execOwner, execPrio, goalKey, item, "crafted " + item, nowTick, 400);
        ZainCognitiveEngine.CandidateGoal synthetic = new ZainCognitiveEngine.CandidateGoal(
            goalKey, taskLabel, ZainCognitiveEngine.ActionKind.CRAFT, item, 1,
            0, 0, 0, 0, 0, 50.0D, true, false, taskLabel, ""
        );
        ZainCognitiveEngine.beginTaskVerification(zain, sl, data, synthetic);
        ZainDecisionCycle.verifyTrackedAction(entityId, data, goalKey, zain.blockPosition(), startItems);
        ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.EXECUTE, goalKey, taskLabel);
        ZainDecisionCycle.beginTrackingAction(entityId, goalKey, zain.blockPosition(), startItems);
        data.setActiveGoal(goalKey, item);
        zain.setAutonomousTaskActive(true);
        zain.setResumeBuildWhenGathered(false);
        zain.setRequestedCraftItem(item);
        zain.setZainState(ZainState.CRAFT);
        zain.setCurrentTask(taskLabel);
        zain.syncSnapshotToOwner();
    }

    private static void dispatchMine(ZainEntity zain, ZainSavedData data, ServerLevel sl, String target, int count, String goalKey, String taskLabel, long gameTime) {
        UUID entityId = zain.getUUID();
        int startItems = ZainCognitiveEngine.countSpecificTarget(zain, ZainCognitiveEngine.ActionKind.MINE, target);
        authorizeExecution(entityId, "mine", 50, goalKey, target, "mined " + target + " x" + count, gameTime, 600);
        ZainCognitiveEngine.CandidateGoal synthetic = new ZainCognitiveEngine.CandidateGoal(
            goalKey, taskLabel, ZainCognitiveEngine.ActionKind.MINE, target, count,
            0, 0, 0, 0, 0, 50.0D, true, false, taskLabel, ""
        );
        ZainCognitiveEngine.beginTaskVerification(zain, sl, data, synthetic);
        ZainDecisionCycle.verifyTrackedAction(entityId, data, goalKey, zain.blockPosition(), startItems);
        ZainDecisionCycle.recordDecision(entityId, data, ZainDecisionCycle.Phase.EXECUTE, goalKey, taskLabel + " (" + target + " x" + count + ")");
        ZainDecisionCycle.beginTrackingAction(entityId, goalKey, zain.blockPosition(), startItems);
        data.setActiveGoal(goalKey, target + " x" + count);
        zain.setAutonomousTaskActive(true);
        zain.setResumeBuildWhenGathered(false);
        zain.setRequestedMineTarget(target);
        zain.setRequestedMineCount(count);
        zain.setZainState(ZainState.MINE);
        zain.setCurrentTask(taskLabel);

        BlockPos remembered = data.findNearestResourceSpot(target, zain.blockPosition(), 96.0);
        if (remembered != null && !data.isUnproductiveSpot(target, remembered, gameTime, 10.0)
            && zain.blockPosition().distSqr(remembered) > 12.0 * 12.0
            && isNavigationAuthorized(entityId, "mine", 50, gameTime)) {
            navigateWithCachedHeuristic(context(entityId), zain, sl, remembered, 1.15D, gameTime);
        }
        zain.syncSnapshotToOwner();
    }

    private static boolean isGoalExhausted(ZainEntity zain, ZainSavedData data, String goalKey, long gameTime) {
        if (ZainCognitiveEngine.isCoolingDown(data, goalKey, gameTime)) {
            return true;
        }
        if (data.getGoalFailureCount(goalKey) >= 3) {
            if (data.isUnproductiveSpot(goalKey.replace("mine:", ""), zain.blockPosition(), gameTime, 18.0)) return true;
            data.clearGoalFailure(goalKey);
        }
        return data.isUnproductiveSpot(goalKey.replace("mine:", ""), zain.blockPosition(), gameTime, 14.0);
    }

    private static void maybeSendProactiveNote(ZainEntity zain, ZainSavedData data, ServerPlayer owner, boolean duskOrNight, int woodVal, int food, long worldDay) {
        if (owner == null) return;
        String verb = data.getChatVerbosity();
        if ("minimal".equals(verb) || "quiet".equals(verb)) return;
        long now = System.currentTimeMillis();
        long baseCdMs = ZainConfig.COMMON.proactiveChatCooldownSeconds.get() * 1000L;
        long cdMs = "expressive".equals(verb) ? Math.max(30_000L, baseCdMs / 2L) : baseCdMs;
        if (now - data.getLastProactiveNoteMs() < cdMs) return;
        if (duskOrNight && !data.hasHome("minecraft:overworld")) {
            data.setLastProactiveNoteMs(now);
            zain.sendWithVerbosity("normal",
                "Day " + worldDay + ": Raat kareeb hai aur abhi home set nahi — safe shelter banana chahiye!",
                "Day " + worldDay + ": Night is close and we don't have a home saved — let's secure shelter!",
                "رات قریب ہے، محفوظ شیلٹر بنانا چاہیے!", ZainMood.CAUTIOUS);
        } else if (woodVal < 8) {
            data.setLastProactiveNoteMs(now);
            zain.sendWithVerbosity("normal",
                "Wood kam ho rahi hai — main khud trees chop karne ka plan kar raha hoon.",
                "Running low on wood — planning to chop some trees myself.",
                "لکڑی کم ہو رہی ہے — میں خود جمع کروں گا۔", ZainMood.CURIOUS);
        } else if (food < 4) {
            data.setLastProactiveNoteMs(now);
            zain.sendWithVerbosity("normal",
                "Food supply kam hai dost — chalo crops ya hunting dekhte hain.",
                "Food is getting low — I'll look for crops or food sources.",
                "کھانا کم ہے دوست — خوراک جمع کرتے ہیں۔", ZainMood.CURIOUS);
        }
    }

    private static void maybeAskOwnerIfStuck(ZainEntity zain, ZainSavedData data, ServerPlayer owner, String missing) {
        if (owner == null || missing == null) return;
        String failKey = "food".equals(missing) ? "gather_food" : "mine:" + missing;
        if (data.getGoalFailureCount(failKey) < 2) return;
        long now = System.currentTimeMillis();
        long cdMs = ZainConfig.COMMON.askOwnerHelpCooldownSeconds.get() * 1000L;
        if (now - data.getLastHelpAskMs() < cdMs) return;
        data.setLastHelpAskMs(now);
        data.recordMistake("Struggled to find " + missing + " nearby — explore a new biome or ask teammate.");
        ZainLifeManager.speakFailureLesson(zain, data, missing);
        zain.sendLocalizedToOwner(
            "Dost maine khud " + missing + " dhoondne ki koshish ki lekin aas paas nahi mila — agar ho to thora share kar do?",
            "Hey, I tried gathering " + missing + " myself but couldn't find any around here — any chance you have a little to spare?",
            "دوست میں نے خود " + missing + " ڈھونڈا مگر آس پاس نہیں ملا — اگر ہو تو تھوڑا دے دو؟", ZainMood.CAUTIOUS);
    }

    private static void maybeNotify(ZainEntity zain, ZainSavedData data, ServerPlayer owner, String romanUrdu, String en, String ur, ZainMood mood) {
        if (owner == null) return;
        long now = System.currentTimeMillis();
        if (now - data.getLastSpontaneousChatMs() < 60_000L) return;
        data.setLastSpontaneousChatMs(now);
        zain.sendWithVerbosity("normal", romanUrdu, en, ur, mood);
    }

    private static boolean hasBlockNearby(ServerLevel sl, BlockPos center, int radius, Block block) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int cx = center.getX();
        int cy = center.getY();
        int cz = center.getZ();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int x = cx + dx;
                int z = cz + dz;
                if (!sl.hasChunk(x >> 4, z >> 4)) continue;
                for (int dy = -3; dy <= 3; dy++) {
                    cursor.set(x, cy + dy, z);
                    if (sl.getBlockState(cursor).is(block)) return true;
                }
            }
        }
        return false;
    }

    private static boolean hasFurnaceNearby(ServerLevel sl, BlockPos center, int radius) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int cx = center.getX();
        int cy = center.getY();
        int cz = center.getZ();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int x = cx + dx;
                int z = cz + dz;
                if (!sl.hasChunk(x >> 4, z >> 4)) continue;
                for (int dy = -3; dy <= 3; dy++) {
                    cursor.set(x, cy + dy, z);
                    BlockState st = sl.getBlockState(cursor);
                    if (!st.is(Blocks.FURNACE) && !st.is(Blocks.BLAST_FURNACE) && !st.is(Blocks.SMOKER)) continue;
                    BlockEntity be = sl.getBlockEntity(cursor);
                    if (ZainBlockInteractHelper.isFurnace(be)) return true;
                }
            }
        }
        return false;
    }

    private static boolean hasChestNearby(ServerLevel sl, BlockPos center, int radius) {
        return ZainInventoryManager.findNearestStorageContainer(sl, center, radius, null) != null;
    }

    private static boolean hasOverheadCover(ServerLevel sl, BlockPos pos) {
        for (int dy = 2; dy <= 5; dy++) {
            BlockState above = sl.getBlockState(pos.above(dy));
            if (above.isSolidRender(sl, pos.above(dy))) return true;
        }
        return false;
    }

    // ---- Cached 3D A* Pathfinding Heuristic Solver ----

    /**
     * Navigates toward a target using a bounded, TTL/LRU-cached coarse 3D A* heuristic.
     * Reuses cached costs and next-waypoints to cut CPU overhead across repeated ticks over complex terrain.
     */
    private static void navigateWithCachedHeuristic(
        BrainContext ctx, ZainEntity zain, ServerLevel sl, BlockPos dest, double speed, long gameTime
    ) {
        if (ctx == null || zain == null || sl == null || dest == null) return;
        BlockPos start = zain.blockPosition();
        String dimId = sl.dimension().location().toString();
        BlockPos prevTarget;
        String prevDim;
        long prevEvalTick;
        synchronized (ctx) {
            prevTarget = ctx.lastPathTarget;
            prevDim = ctx.lastPathTargetDim;
            prevEvalTick = ctx.lastPathEvalTick;
        }
        PathHeuristicResult res = computeCachedPathHeuristic(ctx, sl, dimId, start, dest, gameTime);
        BlockPos moveGoal = (!res.reachable() && res.nextWaypoint() != null) ? res.nextWaypoint() : dest;

        // Avoid restarting Minecraft's internal pathfinder if already actively steering to the same target
        if (!zain.getNavigation().isDone() && prevTarget != null && dimId.equals(prevDim)
            && prevTarget.distSqr(dest) <= PATH_REPATH_DIST_SQ
            && (gameTime - prevEvalTick) < 20L) {
            return;
        }
        zain.getNavigation().moveTo(moveGoal.getX() + 0.5, moveGoal.getY(), moveGoal.getZ() + 0.5, speed);
    }

    /**
     * Computes or returns a cached admissible 3D octile A* heuristic over a 2-block coarse terrain grid.
     * Uses mutable BlockPos and chunk-loaded guards to avoid loading chunks or allocating hot-path objects.
     */
    public static PathHeuristicResult computeCachedPathHeuristic(
        BrainContext ctx, ServerLevel sl, String dimId, BlockPos start, BlockPos goal, long gameTime
    ) {
        int sBX = start.getX() >> PATH_ASTAR_BUCKET_SHIFT;
        int sBY = start.getY() >> PATH_ASTAR_BUCKET_SHIFT;
        int sBZ = start.getZ() >> PATH_ASTAR_BUCKET_SHIFT;
        int gBX = goal.getX() >> PATH_ASTAR_BUCKET_SHIFT;
        int gBY = goal.getY() >> PATH_ASTAR_BUCKET_SHIFT;
        int gBZ = goal.getZ() >> PATH_ASTAR_BUCKET_SHIFT;
        PathHeuristicKey cacheKey = new PathHeuristicKey(dimId, sBX, sBY, sBZ, gBX, gBY, gBZ);

        synchronized (ctx) {
            PathHeuristicResult cached = ctx.pathHeuristicCache.get(cacheKey);
            if (cached != null && !cached.isExpired(gameTime)) {
                ctx.pathCacheHits++;
                ctx.lastPathTarget = goal.immutable();
                ctx.lastPathTargetDim = dimId;
                ctx.lastPathWaypoint = cached.nextWaypoint();
                ctx.lastPathCost = cached.estimatedCost();
                ctx.lastPathReachable = cached.reachable();
                ctx.lastPathExpandedNodes = cached.expandedNodes();
                ctx.lastPathCacheHit = true;
                ctx.lastPathEvalTick = gameTime;
                return cached;
            }
            ctx.pathCacheMisses++;
        }

        // Trivial close-range fast path
        if (sBX == gBX && Math.abs(sBY - gBY) <= 1 && sBZ == gBZ) {
            double direct = octileHeuristic3D(start.getX(), start.getY(), start.getZ(), goal.getX(), goal.getY(), goal.getZ());
            PathHeuristicResult trivial = new PathHeuristicResult(direct, goal.immutable(), true, gameTime, 0);
            storePathHeuristic(ctx, cacheKey, dimId, goal, trivial, gameTime);
            return trivial;
        }

        int sx = (sBX << PATH_ASTAR_BUCKET_SHIFT);
        int sy = start.getY();
        int sz = (sBZ << PATH_ASTAR_BUCKET_SHIFT);
        int gx = (gBX << PATH_ASTAR_BUCKET_SHIFT);
        int gy = goal.getY();
        int gz = (gBZ << PATH_ASTAR_BUCKET_SHIFT);

        long startKey = BlockPos.asLong(sx, sy, sz);
        PriorityQueue<AStarNode> open = new PriorityQueue<>(32, Comparator.comparingDouble(AStarNode::f));
        Map<Long, Double> bestG = new HashMap<>(64);
        Map<Long, Long> cameFrom = new HashMap<>(64);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        double startH = octileHeuristic3D(sx, sy, sz, gx, gy, gz);
        bestG.put(startKey, 0.0D);
        open.add(new AStarNode(startKey, sx, sy, sz, 0.0D, startH));

        long bestFallbackKey = startKey;
        double bestFallbackH = startH;
        long foundGoalKey = -1L;
        int expanded = 0;

        while (!open.isEmpty() && expanded < PATH_ASTAR_MAX_NODES) {
            AStarNode cur = open.poll();
            Double recorded = bestG.get(cur.key());
            if (recorded != null && cur.g() > recorded + 1.0E-4D) continue;
            expanded++;

            double curH = octileHeuristic3D(cur.x(), cur.y(), cur.z(), gx, gy, gz);
            if (curH < bestFallbackH) {
                bestFallbackH = curH;
                bestFallbackKey = cur.key();
            }
            if (Math.abs(cur.x() - gx) <= 2 && Math.abs(cur.z() - gz) <= 2 && Math.abs(cur.y() - gy) <= 3) {
                foundGoalKey = cur.key();
                break;
            }

            for (int i = 0; i < ASTAR_DX.length; i++) {
                int nx = cur.x() + ASTAR_DX[i];
                int nz = cur.z() + ASTAR_DZ[i];
                if (!sl.hasChunk(nx >> 4, nz >> 4)) continue;

                // Evaluate level step first, then 1-block climb or drop
                int ny = resolveStepY(sl, cursor, nx, cur.y(), nz);
                if (ny == Integer.MIN_VALUE) continue;

                double terrainPenalty = evaluateTerrainPenalty(sl, cursor, nx, ny, nz, ny - cur.y());
                if (terrainPenalty >= PATH_UNREACHABLE_PENALTY) continue;

                double ng = cur.g() + ASTAR_STEP_COST[i] + terrainPenalty;
                long nKey = BlockPos.asLong(nx, ny, nz);
                Double prevG = bestG.get(nKey);
                if (prevG != null && ng >= prevG - 1.0E-4D) continue;

                bestG.put(nKey, ng);
                cameFrom.put(nKey, cur.key());
                double nh = octileHeuristic3D(nx, ny, nz, gx, gy, gz);
                open.add(new AStarNode(nKey, nx, ny, nz, ng, ng + nh));
            }
        }

        boolean reachable = foundGoalKey != -1L;
        long targetKey = reachable ? foundGoalKey : bestFallbackKey;
        BlockPos nextWp = reconstructFirstStepWaypoint(cameFrom, startKey, targetKey, goal);
        double estCost = reachable
            ? (bestG.getOrDefault(foundGoalKey, startH) + octileHeuristic3D(
                BlockPos.getX(foundGoalKey), BlockPos.getY(foundGoalKey), BlockPos.getZ(foundGoalKey), gx, gy, gz))
            : (bestG.getOrDefault(bestFallbackKey, 0.0D) + bestFallbackH + 24.0D);

        PathHeuristicResult result = new PathHeuristicResult(estCost, nextWp, reachable, gameTime, expanded);
        storePathHeuristic(ctx, cacheKey, dimId, goal, result, gameTime);
        return result;
    }

    private static void storePathHeuristic(
        BrainContext ctx, PathHeuristicKey key, String dimId, BlockPos goal, PathHeuristicResult res, long gameTime
    ) {
        synchronized (ctx) {
            ctx.pathHeuristicCache.put(key, res);
            ctx.lastPathTarget = goal.immutable();
            ctx.lastPathTargetDim = dimId;
            ctx.lastPathWaypoint = res.nextWaypoint();
            ctx.lastPathCost = res.estimatedCost();
            ctx.lastPathReachable = res.reachable();
            ctx.lastPathExpandedNodes = res.expandedNodes();
            ctx.lastPathCacheHit = false;
            ctx.lastPathEvalTick = gameTime;
        }
    }

    private static int resolveStepY(ServerLevel sl, BlockPos.MutableBlockPos cursor, int x, int baseY, int z) {
        if (isCoarseStandable(sl, cursor, x, baseY, z)) return baseY;
        if (isCoarseStandable(sl, cursor, x, baseY + 1, z)) return baseY + 1;
        if (isCoarseStandable(sl, cursor, x, baseY - 1, z)) return baseY - 1;
        if (isCoarseStandable(sl, cursor, x, baseY + 2, z)) return baseY + 2;
        if (isCoarseStandable(sl, cursor, x, baseY - 2, z)) return baseY - 2;
        return Integer.MIN_VALUE;
    }

    private static boolean isCoarseStandable(ServerLevel sl, BlockPos.MutableBlockPos cursor, int x, int y, int z) {
        if (y <= sl.getMinBuildHeight() + 1 || y >= sl.getMaxBuildHeight() - 2) return false;
        cursor.set(x, y - 1, z);
        BlockState floor = sl.getBlockState(cursor);
        if (floor.is(Blocks.LAVA) || floor.is(Blocks.FIRE) || floor.is(Blocks.SOUL_FIRE) || floor.is(Blocks.MAGMA_BLOCK)) {
            return false;
        }
        boolean solidFloor = !floor.isAir() && !floor.getCollisionShape(sl, cursor).isEmpty();
        boolean swimmableFloor = floor.is(Blocks.WATER);
        if (!solidFloor && !swimmableFloor) return false;

        cursor.set(x, y, z);
        BlockState feet = sl.getBlockState(cursor);
        if (feet.is(Blocks.LAVA) || feet.is(Blocks.FIRE) || feet.is(Blocks.SOUL_FIRE) || feet.is(Blocks.CACTUS)) {
            return false;
        }
        if (!feet.isAir() && !feet.getCollisionShape(sl, cursor).isEmpty()) return false;

        cursor.set(x, y + 1, z);
        BlockState head = sl.getBlockState(cursor);
        return head.isAir() || head.getCollisionShape(sl, cursor).isEmpty();
    }

    private static double evaluateTerrainPenalty(
        ServerLevel sl, BlockPos.MutableBlockPos cursor, int x, int y, int z, int deltaY
    ) {
        double penalty = Math.abs(deltaY) * 1.1D;
        cursor.set(x, y, z);
        BlockState feet = sl.getBlockState(cursor);
        if (feet.is(Blocks.LAVA) || feet.is(Blocks.FIRE) || feet.is(Blocks.SOUL_FIRE)) {
            return PATH_UNREACHABLE_PENALTY;
        }
        if (feet.is(Blocks.SWEET_BERRY_BUSH) || feet.is(Blocks.CACTUS)) {
            penalty += 18.0D;
        } else if (feet.is(Blocks.WATER)) {
            penalty += 3.5D;
        }
        cursor.set(x, y - 1, z);
        BlockState below = sl.getBlockState(cursor);
        if (below.is(Blocks.WATER)) penalty += 2.5D;
        return penalty;
    }

    private static BlockPos reconstructFirstStepWaypoint(
        Map<Long, Long> cameFrom, long startKey, long targetKey, BlockPos fallbackGoal
    ) {
        if (targetKey == startKey) return fallbackGoal.immutable();
        long cur = targetKey;
        long prev = cameFrom.getOrDefault(cur, startKey);
        int guard = 0;
        while (prev != startKey && guard++ < PATH_ASTAR_MAX_NODES + 4) {
            cur = prev;
            Long next = cameFrom.get(cur);
            if (next == null) break;
            prev = next;
        }
        // Return the first reachable coarse step away from start for immediate detour steering
        return new BlockPos(BlockPos.getX(cur), BlockPos.getY(cur), BlockPos.getZ(cur));
    }

    private static double octileHeuristic3D(int x1, int y1, int z1, int x2, int y2, int z2) {
        double dx = Math.abs(x1 - x2);
        double dy = Math.abs(y1 - y2);
        double dz = Math.abs(z1 - z2);
        double dMax = Math.max(dx, dz);
        double dMin = Math.min(dx, dz);
        return (dMax - dMin) + 1.4142135623730951D * dMin + dy * 1.15D;
    }
}
