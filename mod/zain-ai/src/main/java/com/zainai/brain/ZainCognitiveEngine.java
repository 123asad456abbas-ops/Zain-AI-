package com.zainai.brain;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zainai.brain.ZainBrainCore;
import com.zainai.building.BuildPlan;
import com.zainai.config.ZainConfig;
import com.zainai.data.ZainPersonality;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ai.MinecraftGameKnowledge;
import com.zainai.entity.ai.ThreatEvaluator;
import com.zainai.entity.ai.ZainDecisionCycle;
import com.zainai.entity.ai.ZainEconomyManager;
import com.zainai.entity.ai.ZainInventoryManager;
import com.zainai.entity.ai.ZainMiningPlanner;
import com.zainai.entity.ai.ZainResourcePlanner;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ZAIN COGNITIVE ENGINE — Unified, Per-Entity & Per-World Isolated Brain.
 *
 * <p>Architecture & Ownership Guarantees:
 * - **Per-Entity transient working memory** ({@link EntityCognitiveState} keyed by entity UUID):
 *   perception, self-evaluation, chosen goal, situational context, predictions, action lease,
 *   active task verification, observed entities, short-term events, seen biomes, discovery counters,
 *   and combat-assist engagement state. Two Zain entities NEVER overwrite each other's state.
 * - **Per-World persistent learning** ({@link WorldLearningState} keyed weakly by {@link ZainSavedData}):
 *   procedural method success/fail stats, decision quality history, failure counters, cooldowns,
 *   and validated AI strategic proposal. Automatically freed on world unload; never leaks across worlds.
 * - **Explicit task lifecycle**:
 *   OBSERVE -> DECIDE -> VALIDATE -> EXECUTE -> MONITOR -> VERIFY -> COMPLETE / RETRY / ABANDON.
 * - **Honest verification**:
 *   EXPLORE requires real discoveries (new biome, village/structure, cave/exposed resource site).
 *   ASSIST_OWNER requires real combat engagement (hit/kill) or cleanly cancels without fake success.
 *   Gemini advises strictly via rate-limited async JSON proposals validated locally.</p>
 */
public final class ZainCognitiveEngine {

    // ---- Explicit Task Lifecycle ----
    public enum TaskPhase {
        OBSERVE,
        DECIDE,
        VALIDATE,
        EXECUTE,
        MONITOR,
        VERIFY,
        COMPLETE,
        RETRY,
        ABANDON
    }

    // ---- Layer A: Perception Snapshot (visible vs remembered vs inaccessible) ----
    public record PerceptionSnapshot(
        long gameTime,
        MinecraftGameKnowledge.WorldSnapshot world,
        int visibleReachableHostiles,
        int unreachableHostiles,
        int nearbyPassiveAnimals,
        int nearbyMatureCrops,
        boolean hasNearbyChest,
        boolean hasNearbyCraftingTable,
        boolean hasNearbyFurnace,
        boolean nearLavaHazard,
        boolean ownerPresent,
        double ownerDistance,
        float ownerHealth,
        boolean isStuck,
        String sourceNote
    ) {
        public String toCompactSummary() {
            return String.format(
                "Hostiles(reach=%d, unreach=%d) Animals=%d Crops=%d Chest=%s Lava=%s Stuck=%s Light=%d/%d",
                visibleReachableHostiles, unreachableHostiles, nearbyPassiveAnimals, nearbyMatureCrops,
                hasNearbyChest ? "Y" : "N", nearLavaHazard ? "Y" : "N", isStuck ? "Y" : "N",
                world.blockLight(), world.skyLight()
            );
        }
    }

    // ---- Layer A+: Epistemic Observation State ----
    public enum ObservationState {
        CURRENTLY_OBSERVED,
        RECENTLY_OBSERVED,
        REMEMBERED,
        UNVERIFIED,
        UNKNOWN
    }

    public record ObservedEntity(
        UUID id,
        String typeKey,
        BlockPos lastPos,
        String dimensionId,
        long lastSeenTick,
        boolean reachable,
        boolean hostile
    ) {}

    // ---- Layer E: Self-Awareness & Feasibility State ----
    public record SelfState(
        MinecraftGameKnowledge.SurvivalDiagnosis survival,
        MinecraftGameKnowledge.ProgressionStage progression,
        int foodCount,
        int woodValue,
        int cobbleCount,
        int fuelCount,
        int torchCount,
        int ironCount,
        int diamondCount,
        int chestFood,
        int chestWood,
        int chestCobble,
        int chestCoal,
        int chestIron,
        int chestDiamond,
        int rawOres,
        int filledSlots,
        int bestPickTier,
        int armorDefense,
        boolean pickaxeDamaged,
        boolean canMineIron,
        boolean canMineDiamond,
        boolean bagNearlyFull,
        boolean hasHome,
        boolean inOverworld,
        String activeGoalKey,
        String dimensionId
    ) {}

    // ---- Layer F & G: Candidate Goal & Utility Score ----
    public enum ActionKind {
        NONE,
        EMERGENCY_SURVIVAL,
        RETURN_HOME_SAFE,
        DEPOSIT_STORAGE,
        CRAFT,
        MINE,
        GATHER_FOOD,
        FARM,
        EXPLORE,
        PROPOSE_APPROVAL,
        ASSIST_OWNER,
        BUILD_SHELTER
    }

    public record CandidateGoal(
        String goalKey,
        String label,
        ActionKind kind,
        String targetParam,
        int targetCount,
        double importance,      // 0..100
        double urgency,         // 0..100
        double benefit,         // 0..100
        double risk,            // 0..100
        double ownerRelevance,  // 0..100
        double utilityScore,
        boolean feasible,
        boolean requiresApproval,
        String reason,
        String prerequisiteHint
    ) {
        public String toCompactSummary() {
            return String.format("%s [%.1f] %s (%s)", goalKey, utilityScore, label, reason);
        }
    }

    // ---- Layer I: Central Action Arbitration Lease ----
    public record ActionLease(
        UUID ownerEntityId,
        String ownerModule,
        int priority,        // 100=survival, 90=escape/owner, 75=combat, 60=approved task, 40=autonomous, 20=idle
        String taskId,
        String targetLabel,
        String expectedResult,
        long startTick,
        int timeoutTicks,
        String cancelReason
    ) {
        public boolean isExpired(long nowTick) {
            return timeoutTicks > 0 && (nowTick - startTick) >= timeoutTicks;
        }
    }

    // ---- Intelligence 4.0: Strategy, Situational Context, Predictions & Learning ----
    public enum DecisionHorizon {
        IMMEDIATE,
        SHORT_TERM,
        LONG_TERM,
        WORLD_LEVEL
    }

    public enum FailureCategory {
        NONE,
        NAVIGATION,
        RESOURCES,
        TOOL,
        ENVIRONMENT,
        COMBAT,
        PLANNING,
        EXECUTION,
        UNKNOWN
    }

    public record SituationalContext(
        String summary,
        String primaryFocus,
        DecisionHorizon activeHorizon,
        double dangerScore,
        double readinessScore,
        boolean shouldHoldPosition,
        String reasoningNote
    ) {}

    public record Prediction(
        String key,
        String warning,
        double confidence,
        String recommendedPrep,
        long gameTime
    ) {
        public String toCompactLine() {
            return String.format("%s(%.0f%%): %s", key, confidence * 100.0D, warning);
        }
    }

    public record ProceduralMethod(
        String taskKey,
        int successCount,
        int failCount,
        long lastUsedTick,
        String bestNote
    ) {}

    public record DecisionQualityRecord(
        String goalKey,
        double predictedUtility,
        boolean verifiedSuccess,
        FailureCategory failureCategory,
        long gameTime
    ) {}

    public record StrategicGoalSpec(
        String goalKey,
        DecisionHorizon horizon,
        double effortScore,
        String completionCondition,
        String alternativeApproach,
        String dependencies
    ) {}

    public record ValidatedAiPlan(
        String action,
        String target,
        int count,
        String reason,
        long createdMs
    ) {}

    // ---- Advanced Intelligence Expansion: Self-Awareness, Context, Consequences, Plans, Scoring & Self-Correction ----
    public enum StrategicHorizon {
        SHORT_TERM,
        MEDIUM_TERM,
        LONG_TERM
    }

    public enum PlanNodeStatus {
        BLOCKED,
        READY,
        ACTIVE,
        DONE,
        FAILED
    }

    public record SelfAwarenessSnapshot(
        float health,
        float maxHealth,
        int foodLevel,
        double pickaxeDurRatio,
        double swordDurRatio,
        double armorDurRatio,
        int pickaxeTier,
        int armorDefense,
        boolean hasShield,
        boolean hasBow,
        int arrowCount,
        int seedCount,
        int obsidianCount,
        boolean hasFlintAndSteel,
        boolean hasWaterBucket,
        boolean hasBoat,
        String locationText,
        String dimensionId,
        String biomeKey,
        String weather,
        boolean isNight,
        String activeTask,
        String activeProgress,
        int reachableHostiles,
        boolean nearLava,
        List<String> capabilities,
        List<String> limitations,
        long gameTime
    ) {
        public String toCompactSummary() {
            return String.format(
                "HP=%.0f/%.0f Food=%d Pick=T%d(%.0f%%) Armor=%d(%.0f%%) Shield=%s %s[%s,%s,%s] Caps=%d Limits=%s",
                health, maxHealth, foodLevel, pickaxeTier, pickaxeDurRatio * 100.0D,
                armorDefense, armorDurRatio * 100.0D, hasShield ? "Y" : "N",
                biomeKey, isNight ? "night" : "day", weather, dimensionId.replace("minecraft:", ""),
                capabilities.size(),
                limitations.isEmpty() ? "none" : String.join(",", limitations)
            );
        }
    }

    public record ContextualModifiers(
        String timeBand,
        String weather,
        String biomeKey,
        String dimensionId,
        double exploreDelta,
        double riskDelta,
        double homeReturnBoost,
        double combatReadinessBonus,
        String summary
    ) {}

    public record DecisionScoreBreakdown(
        String goalKey,
        double importance,
        double urgency,
        double risk,
        double resourceCost,
        double travelCost,
        double expectedBenefit,
        double alternativeDelta,
        double progressBonus,
        double personalityDelta,
        double contextDelta,
        double learningDelta,
        double finalScore
    ) {
        public String toCompactLine() {
            return String.format(
                "%s=%.1f (imp=%.0f urg=%.0f ben=%.0f risk=%.0f resC=%.0f trvC=%.0f alt=%+.0f prog=%+.0f pers=%+.0f ctx=%+.0f lrn=%+.0f)",
                goalKey, finalScore, importance, urgency, expectedBenefit, risk,
                resourceCost, travelCost, alternativeDelta, progressBonus,
                personalityDelta, contextDelta, learningDelta
            );
        }
    }

    public record ConsequenceEstimate(
        String goalKey,
        boolean foodTripSufficient,
        boolean routeAccessible,
        boolean toolsAvailable,
        boolean baseInterferenceRisk,
        boolean gearSuitable,
        double riskScore,
        double confidence,
        List<String> warnings,
        String mitigationGoalKey
    ) {
        public boolean hasConcern() {
            return !warnings.isEmpty();
        }
        public String toCompactLine() {
            return String.format(
                "%s(conf=%.0f%%,risk=%.0f): %s%s",
                goalKey, confidence * 100.0D, riskScore,
                warnings.isEmpty() ? "ok" : String.join("; ", warnings),
                mitigationGoalKey.isEmpty() ? "" : " -> " + mitigationGoalKey
            );
        }
    }

    public record StrategicPlanNode(
        String nodeId,
        String goalKey,
        String label,
        StrategicHorizon horizon,
        List<String> dependsOn,
        ActionKind kind,
        String targetParam,
        int targetCount,
        PlanNodeStatus status,
        String reason
    ) {
        public String toShortLine() {
            return "[" + horizon.name().charAt(0) + ":" + status.name() + "] " + label;
        }
    }

    public record FailureContext(
        int pickTier,
        int foodBucket,
        int armorBucket,
        int slotBucket,
        String dimensionId,
        boolean isDay,
        long gameTime
    ) {}

    public record SelfCorrectionState(
        String stalledGoalKey,
        FailureCategory cause,
        String alternativeGoalKey,
        String reason,
        long startedTick,
        int startMetric,
        boolean active
    ) {
        public String toCompactLine() {
            return stalledGoalKey + "(" + cause.name() + ") -> " + alternativeGoalKey + ": " + reason;
        }
    }

    /**
     * Full task lifecycle verification contract bound to ONE entity UUID, ONE dimension,
     * and ONE monotonic taskSeqId. Old callbacks or other entities can never satisfy it.
     */
    public record VerificationTarget(
        long taskSeqId,
        UUID ownerEntityId,
        String goalKey,
        ActionKind kind,
        String targetParam,
        String dimensionId,
        TaskPhase phase,
        int retryCount,
        int maxRetries,
        int startTargetCount,
        int startFilledSlots,
        int startStructuresBuilt,
        int startResourceSpots,
        int startLandmarks,
        int startDiscoveries,
        int startAssistHits,
        int startAssistKills,
        BlockPos targetPos,
        BlockPos startPos,
        float startOwnerHp,
        long startTick,
        int timeoutTicks,
        String progressNote,
        String failureReason,
        double predictedUtility
    ) {
        public VerificationTarget withPhase(TaskPhase newPhase, String note, String failReason) {
            return new VerificationTarget(
                taskSeqId, ownerEntityId, goalKey, kind, targetParam, dimensionId,
                newPhase, retryCount, maxRetries, startTargetCount, startFilledSlots,
                startStructuresBuilt, startResourceSpots, startLandmarks, startDiscoveries,
                startAssistHits, startAssistKills, targetPos, startPos, startOwnerHp,
                startTick, timeoutTicks, note == null ? progressNote : note,
                failReason == null ? failureReason : failReason, predictedUtility
            );
        }

        public VerificationTarget nextRetry(long nowTick, int newTimeoutTicks, String failReason) {
            return new VerificationTarget(
                TASK_SEQ.getAndIncrement(), ownerEntityId, goalKey, kind, targetParam, dimensionId,
                TaskPhase.RETRY, retryCount + 1, maxRetries, startTargetCount, startFilledSlots,
                startStructuresBuilt, startResourceSpots, startLandmarks, startDiscoveries,
                startAssistHits, startAssistKills, targetPos, startPos, startOwnerHp,
                nowTick, newTimeoutTicks, "retrying (" + (retryCount + 1) + "/" + maxRetries + ")",
                failReason == null ? "" : failReason, predictedUtility
            );
        }
    }

    // ---- Bounds & Constants ----
    private static final UUID DEFAULT_ENTITY_ID = new UUID(0L, 0L);
    private static final int MAX_ENTITY_STATES = 32;
    private static final int MAX_RECENT_EVENTS = 16;
    private static final int MAX_OBSERVED_ENTITIES = 64;
    private static final int MAX_FAILURE_TRACKERS = 64;
    private static final int MAX_PROCEDURAL_METHODS = 48;
    private static final int MAX_CORE_PROCEDURAL_METHODS = 24;
    private static final int MAX_ENV_PROCEDURAL_METHODS = 24;
    private static final int MAX_QUALITY_HISTORY = 32;
    private static final int MAX_PREDICTIONS = 6;
    private static final int MAX_VERIFIED_SUCCESSES = 64;
    private static final int MAX_SEEN_BIOMES = 48;
    private static final int MAX_STRATEGIC_NODES = 12;
    private static final int MAX_SCORE_BREAKDOWNS = 24;
    private static final int MAX_FAILURE_CONTEXTS = 48;
    private static final long PERCEPTION_CACHE_TICKS = 15L;
    private static final int DEFAULT_MAX_RETRIES = 2;
    private static final long CURRENT_OBS_TICKS = 40L;
    private static final long RECENT_OBS_TICKS = 200L;
    private static final long REMEMBERED_OBS_TICKS = 6000L;
    private static final long CONSOLIDATION_INTERVAL_TICKS = 2400L;
    private static final long AI_PLAN_MAX_AGE_MS = 5L * 60L * 1000L;
    private static final long VERIFIED_SUCCESS_TTL_MS = 10L * 60L * 1000L;
    private static final double ACTIVE_TASK_STABILITY_BONUS = 8.0D;
    private static final double W_IMPORTANCE = 0.28D;
    private static final double W_URGENCY = 0.28D;
    private static final double W_BENEFIT = 0.22D;
    private static final double W_OWNER_REL = 0.16D;
    private static final double W_RISK = 0.22D;
    private static final double W_RESOURCE_COST = 0.10D;
    private static final double W_TRAVEL_COST = 0.08D;
    private static final double MIN_ACTIONABLE_SCORE = 5.0D;

    private static final Comparator<CandidateGoal> CANDIDATE_COMPARATOR = (a, b) -> {
        int tierCmp = Integer.compare(priorityTier(b), priorityTier(a));
        if (tierCmp != 0) return tierCmp;
        int scoreCmp = Double.compare(safeScore(b.utilityScore()), safeScore(a.utilityScore()));
        if (scoreCmp != 0) return scoreCmp;
        int urgCmp = Double.compare(safeScore(b.urgency()), safeScore(a.urgency()));
        if (urgCmp != 0) return urgCmp;
        return a.goalKey().compareTo(b.goalKey());
    };

    private static int priorityTier(CandidateGoal c) {
        if (!c.feasible() || c.kind() == ActionKind.NONE) return 0;
        if (c.kind() == ActionKind.EMERGENCY_SURVIVAL) return 3;
        if (c.kind() == ActionKind.ASSIST_OWNER) return 2;
        return 1;
    }

    private static double safeScore(double value) {
        return Double.isFinite(value) ? value : 0.0D;
    }

    private static boolean isCombatGearKey(String key) {
        return key.contains("iron") || key.contains("diamond") || key.contains("sword")
            || key.contains("armor") || key.contains("shield");
    }

    // ---- Per-Entity Transient Working Memory ----
    private static final class EntityCognitiveState {
        final UUID entityId;
        volatile PerceptionSnapshot lastPerception;
        volatile BlockPos lastPerceptionPos = BlockPos.ZERO;
        volatile long lastPerceptionTick = -1000L;
        volatile float lastPerceptionHp = -1.0f;
        volatile SelfState lastSelfState;
        volatile SelfAwarenessSnapshot lastSelfAwareness;
        volatile ContextualModifiers lastContext;
        volatile CandidateGoal lastChosenGoal;
        volatile List<CandidateGoal> lastCandidates = List.of();
        volatile SituationalContext lastSituation;
        volatile ActionLease activeLease;
        volatile String lastRoutineHint = "";
        volatile String lastRoutineReason = "";
        volatile String lastVerifiedOutcome = "Ready";
        volatile List<Prediction> lastPredictions = List.of();
        volatile List<ConsequenceEstimate> lastConsequences = List.of();
        volatile List<StrategicPlanNode> strategicPlan = List.of();
        volatile SelfCorrectionState activeCorrection = null;
        volatile String lastDimensionId = "";
        volatile long lastConsolidationTick = 0L;

        // Task lifecycle & verification
        volatile VerificationTarget activeVerification = null;
        volatile String verifyingGoalKey = "";
        volatile int verifyStartItems = -1;
        volatile BlockPos verifyStartPos = BlockPos.ZERO;
        volatile long verifyStartTick = 0L;
        volatile double verifyPredictedUtility = 0.0D;

        // Real discovery tracking (no fake 24-block walking completion)
        final Set<String> seenBiomes = Collections.synchronizedSet(new LinkedHashSet<>());
        volatile int taskDiscoveryCount = 0;
        volatile String lastDiscoverySummary = "";
        volatile String lastDiscoveryDim = "";
        volatile BlockPos lastDiscoveryPos = BlockPos.ZERO;

        // Real combat-assistance engagement tracking
        volatile boolean assistActive = false;
        volatile long assistStartTick = 0L;
        volatile int assistHitsLanded = 0;
        volatile int assistKills = 0;
        volatile UUID assistLastTargetId = null;

        final Deque<String> recentEvents = new ArrayDeque<>();
        final Map<UUID, ObservedEntity> observedEntities = new ConcurrentHashMap<>();
        final Map<String, Long> recentVerifiedSuccesses = new ConcurrentHashMap<>();
        final Map<String, DecisionScoreBreakdown> lastScoreBreakdowns = new ConcurrentHashMap<>();

        EntityCognitiveState(UUID entityId) {
            this.entityId = entityId;
        }

        void clearAll() {
            lastPerception = null;
            lastPerceptionPos = BlockPos.ZERO;
            lastPerceptionTick = -1000L;
            lastPerceptionHp = -1.0f;
            lastSelfState = null;
            lastSelfAwareness = null;
            lastContext = null;
            lastChosenGoal = null;
            lastCandidates = List.of();
            lastSituation = null;
            activeLease = null;
            lastRoutineHint = "";
            lastRoutineReason = "";
            lastVerifiedOutcome = "Ready";
            lastPredictions = List.of();
            lastConsequences = List.of();
            strategicPlan = List.of();
            activeCorrection = null;
            lastDimensionId = "";
            lastConsolidationTick = 0L;
            activeVerification = null;
            verifyingGoalKey = "";
            verifyStartItems = -1;
            verifyStartPos = BlockPos.ZERO;
            verifyStartTick = 0L;
            verifyPredictedUtility = 0.0D;
            synchronized (seenBiomes) {
                seenBiomes.clear();
            }
            taskDiscoveryCount = 0;
            lastDiscoverySummary = "";
            lastDiscoveryDim = "";
            lastDiscoveryPos = BlockPos.ZERO;
            assistActive = false;
            assistStartTick = 0L;
            assistHitsLanded = 0;
            assistKills = 0;
            assistLastTargetId = null;
            synchronized (recentEvents) {
                recentEvents.clear();
            }
            observedEntities.clear();
            recentVerifiedSuccesses.clear();
            lastScoreBreakdowns.clear();
        }
    }

    // ---- Per-World Persistent Learning State (freed automatically when ZainSavedData unloads) ----
    private static final class WorldLearningState {
        volatile ValidatedAiPlan activeAiPlan;
        final Map<String, Integer> shortTermFailures = new ConcurrentHashMap<>();
        final Map<String, Long> failureCooldownUntil = new ConcurrentHashMap<>();
        final Map<String, FailureContext> failureContexts = new ConcurrentHashMap<>();
        final Map<String, ProceduralMethod> proceduralMethods = new ConcurrentHashMap<>();
        final Deque<DecisionQualityRecord> qualityHistory = new ArrayDeque<>();
    }

    private static final AtomicLong TASK_SEQ = new AtomicLong(1L);
    private static final Map<UUID, EntityCognitiveState> ENTITY_STATES = new ConcurrentHashMap<>();
    private static final Object WORLD_LOCK = new Object();
    private static final WeakHashMap<ZainSavedData, WorldLearningState> WORLD_STATES = new WeakHashMap<>();
    private static volatile UUID lastEntityId = DEFAULT_ENTITY_ID;
    private static volatile ZainSavedData lastSavedData = null;

    private ZainCognitiveEngine() {}

    // ---- State Accessors ----

    private static EntityCognitiveState entityState(UUID entityId) {
        UUID key = entityId == null ? lastEntityId : entityId;
        if (entityId != null && !DEFAULT_ENTITY_ID.equals(entityId)) {
            lastEntityId = entityId;
        }
        EntityCognitiveState existing = ENTITY_STATES.get(key);
        if (existing != null) return existing;
        if (ENTITY_STATES.size() >= MAX_ENTITY_STATES) {
            var it = ENTITY_STATES.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        return ENTITY_STATES.computeIfAbsent(key, EntityCognitiveState::new);
    }

    private static EntityCognitiveState entityState(ZainEntity zain) {
        return entityState(zain != null ? zain.getUUID() : null);
    }

    private static WorldLearningState worldState(ZainSavedData data) {
        ZainSavedData target = data != null ? data : lastSavedData;
        if (data != null) {
            lastSavedData = data;
        }
        if (target == null) {
            return new WorldLearningState();
        }
        synchronized (WORLD_LOCK) {
            WorldLearningState ws = WORLD_STATES.get(target);
            if (ws == null) {
                ws = new WorldLearningState();
                hydrateWorldState(ws, target);
                WORLD_STATES.put(target, ws);
            }
            return ws;
        }
    }

    private static void hydrateWorldState(WorldLearningState ws, ZainSavedData data) {
        for (CompoundTag t : data.getCognitiveMethods()) {
            String key = t.getString("Key");
            if (key.isBlank()) continue;
            ws.proceduralMethods.put(key, new ProceduralMethod(
                key,
                Math.max(0, t.getInt("Ok")),
                Math.max(0, t.getInt("Fail")),
                t.getLong("Tick"),
                t.getString("Note")
            ));
        }
        synchronized (ws.qualityHistory) {
            for (CompoundTag t : data.getCognitiveQuality()) {
                String key = t.getString("Key");
                if (key.isBlank()) continue;
                FailureCategory cat = FailureCategory.UNKNOWN;
                try {
                    cat = FailureCategory.valueOf(t.getString("Cat"));
                } catch (IllegalArgumentException ignored) {}
                if (ws.qualityHistory.size() >= MAX_QUALITY_HISTORY) ws.qualityHistory.pollFirst();
                ws.qualityHistory.addLast(new DecisionQualityRecord(
                    key, t.getDouble("Util"), t.getBoolean("Ok"), cat, t.getLong("Tick")
                ));
            }
        }
        ws.shortTermFailures.putAll(data.getCognitiveFailures());
        ws.failureCooldownUntil.putAll(data.getCognitiveCooldowns());

        String planJson = data.getValidatedAiPlanJson();
        long planMs = data.getValidatedAiPlanMs();
        if (planJson != null && !planJson.isBlank() && (System.currentTimeMillis() - planMs) <= AI_PLAN_MAX_AGE_MS) {
            ws.activeAiPlan = parseValidatedPlanJsonOnly(planJson, planMs);
        }
    }

    // ---- Per-World Persistence Hydration, Flush & Lifecycle Reset ----

    public static void ensureHydrated(ZainSavedData data) {
        if (data == null) return;
        worldState(data);
    }

    public static void flushToSavedData(ZainSavedData data) {
        if (data == null) return;
        WorldLearningState ws;
        synchronized (WORLD_LOCK) {
            ws = WORLD_STATES.get(data);
        }
        if (ws == null) return;

        List<CompoundTag> methodTags = new ArrayList<>();
        int mc = 0;
        for (ProceduralMethod pm : ws.proceduralMethods.values()) {
            if (mc++ >= MAX_PROCEDURAL_METHODS) break;
            CompoundTag t = new CompoundTag();
            t.putString("Key", pm.taskKey());
            t.putInt("Ok", pm.successCount());
            t.putInt("Fail", pm.failCount());
            t.putLong("Tick", pm.lastUsedTick());
            t.putString("Note", pm.bestNote() == null ? "" : pm.bestNote());
            methodTags.add(t);
        }
        data.setCognitiveMethods(methodTags);

        List<CompoundTag> qTags = new ArrayList<>();
        synchronized (ws.qualityHistory) {
            for (DecisionQualityRecord r : ws.qualityHistory) {
                CompoundTag t = new CompoundTag();
                t.putString("Key", r.goalKey());
                t.putDouble("Util", r.predictedUtility());
                t.putBoolean("Ok", r.verifiedSuccess());
                t.putString("Cat", r.failureCategory().name());
                t.putLong("Tick", r.gameTime());
                qTags.add(t);
            }
        }
        data.setCognitiveQuality(qTags);
        data.setCognitiveFailures(ws.shortTermFailures);
        data.setCognitiveCooldowns(ws.failureCooldownUntil);
    }

    public static void clearEntityState(UUID entityId) {
        if (entityId == null) return;
        EntityCognitiveState removed = ENTITY_STATES.remove(entityId);
        if (removed != null) {
            removed.clearAll();
        }
        if (entityId.equals(lastEntityId)) {
            lastEntityId = DEFAULT_ENTITY_ID;
        }
        ZainDecisionCycle.resetEntityState(entityId);
    }

    public static void resetSessionState() {
        for (EntityCognitiveState es : ENTITY_STATES.values()) {
            es.clearAll();
        }
        ENTITY_STATES.clear();
        synchronized (WORLD_LOCK) {
            WORLD_STATES.clear();
        }
        lastEntityId = DEFAULT_ENTITY_ID;
        lastSavedData = null;
        ZainDecisionCycle.resetSessionState();
    }

    public static void onDimensionChanged(UUID entityId, String newDimId) {
        EntityCognitiveState es = entityState(entityId);
        String prev = es.lastDimensionId;
        es.lastDimensionId = newDimId == null ? "" : newDimId;
        if (newDimId != null && !newDimId.isBlank()) {
            es.observedEntities.entrySet().removeIf(e -> !newDimId.equals(e.getValue().dimensionId()));
        } else {
            es.observedEntities.clear();
        }
        if (prev != null && !prev.isBlank() && !prev.equals(es.lastDimensionId)) {
            es.activeVerification = null;
            es.verifyingGoalKey = "";
            es.assistActive = false;
            ActionLease cur = es.activeLease;
            if (cur != null && ("autonomous".equals(cur.ownerModule()) || "explore".equals(cur.ownerModule()) || "mine".equals(cur.ownerModule()))) {
                es.activeLease = null;
            }
        }
    }

    public static void onDimensionChanged(String newDimId) {
        onDimensionChanged(null, newDimId);
    }

    public static void setRoutineContextHint(UUID entityId, String activity, String reason) {
        EntityCognitiveState es = entityState(entityId);
        es.lastRoutineHint = activity == null ? "" : activity;
        es.lastRoutineReason = reason == null ? "" : reason;
    }

    public static void setRoutineContextHint(String activity, String reason) {
        setRoutineContextHint(null, activity, reason);
    }

    public static ValidatedAiPlan getActiveAiPlan(ZainSavedData data) {
        return data == null ? getActiveAiPlan() : worldState(data).activeAiPlan;
    }

    public static ValidatedAiPlan getActiveAiPlan() {
        return lastSavedData != null ? worldState(lastSavedData).activeAiPlan : null;
    }

    // ---- Gemini Proposal Validation ----

    public static ValidatedAiPlan validateAiPlanProposal(String rawText, ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        if (rawText == null || rawText.isBlank() || zain == null || sl == null || data == null) return null;
        WorldLearningState ws = worldState(data);

        String trimmed = rawText.trim();
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start < 0 || end <= start) return null;
        String jsonSlice = trimmed.substring(start, end + 1);

        try {
            JsonElement parsed = JsonParser.parseString(jsonSlice);
            if (!parsed.isJsonObject()) return null;
            JsonObject obj = parsed.getAsJsonObject();

            String action = obj.has("action") && obj.get("action").isJsonPrimitive()
                ? obj.get("action").getAsString().trim().toLowerCase()
                : "";
            String target = obj.has("target") && obj.get("target").isJsonPrimitive()
                ? obj.get("target").getAsString().trim().toLowerCase().replaceAll("[^a-z0-9_]", "")
                : "";
            int count = obj.has("count") && obj.get("count").isJsonPrimitive()
                ? Math.max(1, Math.min(16, obj.get("count").getAsInt()))
                : 4;
            String reason = obj.has("reason") && obj.get("reason").isJsonPrimitive()
                ? obj.get("reason").getAsString().replace('\n', ' ').trim()
                : "AI strategic suggestion";
            if (reason.length() > 100) reason = reason.substring(0, 100);

            long nowTick = sl.getGameTime();
            int pickTier = ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe");
            String dimId = sl.dimension().location().toString();

            switch (action) {
                case "mine" -> {
                    if (target.isEmpty() || !isAllowedMineTarget(target)) return null;
                    if (("iron".equals(target) || "lapis".equals(target)) && pickTier < 2) return null;
                    if (("diamond".equals(target) || "redstone".equals(target) || "gold".equals(target)) && pickTier < 3) return null;
                    if ("ancient_debris".equals(target) && (pickTier < 4 || !sl.dimension().equals(Level.NETHER))) return null;
                    if (isCoolingDown(data, "mine:" + target, nowTick)) return null;
                }
                case "craft" -> {
                    if (target.isEmpty() || isCoolingDown(data, "craft:" + target, nowTick)) return null;
                }
                case "farm" -> {
                    target = "crops";
                    if (isCoolingDown(data, "farm:crops", nowTick)) return null;
                }
                case "explore" -> {
                    target = "scout";
                    if (zain.getHealth() < zain.getMaxHealth() * 0.5f) return null;
                }
                case "store" -> {
                    target = "surplus";
                    if (ZainInventoryManager.countFilledSlots(zain.getBackpack()) < 10) return null;
                }
                case "return_home" -> {
                    target = "home";
                    if (data.getHome(dimId) == null) return null;
                }
                default -> {
                    return null;
                }
            }

            ValidatedAiPlan plan = new ValidatedAiPlan(action, target, count, reason, System.currentTimeMillis());
            ws.activeAiPlan = plan;
            data.setValidatedAiPlan(toJsonString(plan), plan.createdMs());
            rememberShortTerm(zain.getUUID(), "Accepted AI proposal: " + action + ":" + target + " x" + count);
            return plan;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean isAllowedMineTarget(String t) {
        return "wood".equals(t) || "stone".equals(t) || "coal".equals(t) || "iron".equals(t)
            || "copper".equals(t) || "gold".equals(t) || "lapis".equals(t) || "redstone".equals(t)
            || "diamond".equals(t) || "emerald".equals(t) || "ancient_debris".equals(t) || "ore".equals(t);
    }

    public static String toJsonString(ValidatedAiPlan plan) {
        if (plan == null) return "";
        JsonObject o = new JsonObject();
        o.addProperty("action", plan.action());
        o.addProperty("target", plan.target());
        o.addProperty("count", plan.count());
        o.addProperty("reason", plan.reason());
        return o.toString();
    }

    private static ValidatedAiPlan parseValidatedPlanJsonOnly(String json, long createdMs) {
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) return null;
            JsonObject obj = parsed.getAsJsonObject();
            String action = obj.has("action") ? obj.get("action").getAsString() : "";
            String target = obj.has("target") ? obj.get("target").getAsString() : "";
            int count = obj.has("count") ? Math.max(1, Math.min(16, obj.get("count").getAsInt())) : 4;
            String reason = obj.has("reason") ? obj.get("reason").getAsString() : "";
            if (action.isBlank()) return null;
            return new ValidatedAiPlan(action, target, count, reason, createdMs);
        } catch (Exception ignored) {
            return null;
        }
    }

    // ---- Layer I: Per-Entity Action Arbitration API ----

    public static boolean requestActionLease(
        UUID entityId,
        String ownerModule,
        int priority,
        String taskId,
        String targetLabel,
        String expectedResult,
        long nowTick,
        int timeoutTicks
    ) {
        EntityCognitiveState es = entityState(entityId);
        synchronized (es) {
            ActionLease cur = es.activeLease;
            if (cur != null && !cur.isExpired(nowTick)) {
                if (cur.ownerModule().equals(ownerModule)) {
                    es.activeLease = new ActionLease(es.entityId, ownerModule, priority, taskId, targetLabel, expectedResult, nowTick, timeoutTicks, "");
                    return true;
                }
                if (priority < cur.priority()) {
                    return false;
                }
            }
            es.activeLease = new ActionLease(es.entityId, ownerModule, priority, taskId, targetLabel, expectedResult, nowTick, timeoutTicks, "");
            return true;
        }
    }

    public static boolean requestActionLease(
        String ownerModule, int priority, String taskId, String targetLabel,
        String expectedResult, long nowTick, int timeoutTicks
    ) {
        return requestActionLease(null, ownerModule, priority, taskId, targetLabel, expectedResult, nowTick, timeoutTicks);
    }

    public static void releaseActionLease(UUID entityId, String ownerModule, long nowTick, String reason) {
        EntityCognitiveState es = entityState(entityId);
        synchronized (es) {
            ActionLease cur = es.activeLease;
            if (cur != null && (ownerModule == null || cur.ownerModule().equals(ownerModule) || cur.isExpired(nowTick))) {
                if (reason != null && !reason.isBlank()) {
                    rememberShortTerm(es.entityId, "Lease ended [" + cur.ownerModule() + "]: " + reason);
                }
                es.activeLease = null;
            }
        }
    }

    public static void releaseActionLease(String ownerModule, long nowTick, String reason) {
        releaseActionLease(null, ownerModule, nowTick, reason);
    }

    public static boolean isLeaseHeldByOther(UUID entityId, String moduleName, long nowTick) {
        ActionLease cur = entityState(entityId).activeLease;
        if (cur == null || cur.isExpired(nowTick)) return false;
        return !cur.ownerModule().equals(moduleName);
    }

    public static boolean isLeaseHeldByOther(String moduleName, long nowTick) {
        return isLeaseHeldByOther(null, moduleName, nowTick);
    }

    public static boolean isLeaseHeldByHigherPriority(UUID entityId, String moduleName, int myPriority, long nowTick) {
        ActionLease cur = entityState(entityId).activeLease;
        if (cur == null || cur.isExpired(nowTick)) return false;
        return !cur.ownerModule().equals(moduleName) && cur.priority() > myPriority;
    }

    public static boolean isLeaseHeldByHigherPriority(String moduleName, int myPriority, long nowTick) {
        return isLeaseHeldByHigherPriority(null, moduleName, myPriority, nowTick);
    }

    public static ActionLease getActiveLease(UUID entityId, long nowTick) {
        ActionLease cur = entityState(entityId).activeLease;
        if (cur == null || cur.isExpired(nowTick)) return null;
        return cur;
    }

    public static ActionLease getActiveLease(long nowTick) {
        return getActiveLease(null, nowTick);
    }

    public static ActionLease getActiveLease(UUID entityId) { return entityState(entityId).activeLease; }
    public static ActionLease getActiveLease() { return entityState((UUID) null).activeLease; }
    public static PerceptionSnapshot getLastPerception(UUID entityId) { return entityState(entityId).lastPerception; }
    public static PerceptionSnapshot getLastPerception() { return entityState((UUID) null).lastPerception; }
    public static SelfState getLastSelfState(UUID entityId) { return entityState(entityId).lastSelfState; }
    public static SelfState getLastSelfState() { return entityState((UUID) null).lastSelfState; }
    public static CandidateGoal getLastChosenGoal(UUID entityId) { return entityState(entityId).lastChosenGoal; }
    public static CandidateGoal getLastChosenGoal() { return entityState((UUID) null).lastChosenGoal; }
    public static List<CandidateGoal> getLastCandidates(UUID entityId) { return entityState(entityId).lastCandidates; }
    public static String getLastVerifiedOutcome(UUID entityId) { return entityState(entityId).lastVerifiedOutcome; }
    public static String getLastVerifiedOutcome() { return entityState((UUID) null).lastVerifiedOutcome; }
    public static SituationalContext getLastSituation(UUID entityId) { return entityState(entityId).lastSituation; }
    public static SituationalContext getLastSituation() { return entityState((UUID) null).lastSituation; }
    public static List<Prediction> getLastPredictions(UUID entityId) { return entityState(entityId).lastPredictions; }
    public static List<Prediction> getLastPredictions() { return entityState((UUID) null).lastPredictions; }
    public static VerificationTarget getActiveVerification(UUID entityId) { return entityState(entityId).activeVerification; }
    public static SelfAwarenessSnapshot getLastSelfAwareness(UUID entityId) { return entityState(entityId).lastSelfAwareness; }
    public static ContextualModifiers getLastContext(UUID entityId) { return entityState(entityId).lastContext; }
    public static List<ConsequenceEstimate> getLastConsequences(UUID entityId) { return entityState(entityId).lastConsequences; }
    public static List<StrategicPlanNode> getStrategicPlan(UUID entityId) { return entityState(entityId).strategicPlan; }
    public static SelfCorrectionState getActiveCorrection(UUID entityId) { return entityState(entityId).activeCorrection; }
    public static DecisionScoreBreakdown getLastScoreBreakdown(UUID entityId, String goalKey) {
        return goalKey == null ? null : entityState(entityId).lastScoreBreakdowns.get(goalKey);
    }

    // ---- Real Exploration Discovery Tracking ----

    /**
     * Records a genuine world observation discovery (new biome, village/structure, cave, exposed ore vein).
     * Never invents discoveries; deduplicates biomes per entity and stores useful locations in ZainSavedData.
     */
    public static boolean recordDiscovery(
        ZainEntity zain,
        String dimId,
        String kind,
        String label,
        BlockPos pos,
        long gameTime
    ) {
        if (zain == null || label == null || label.isBlank()) return false;
        EntityCognitiveState es = entityState(zain);
        String safeDim = dimId == null ? "" : dimId;
        if ("biome".equalsIgnoreCase(kind)) {
            String key = safeDim + "|" + label;
            synchronized (es.seenBiomes) {
                if (es.seenBiomes.contains(key)) return false;
                if (es.seenBiomes.size() >= MAX_SEEN_BIOMES) {
                    var it = es.seenBiomes.iterator();
                    if (it.hasNext()) { it.next(); it.remove(); }
                }
                es.seenBiomes.add(key);
            }
        }
        es.taskDiscoveryCount++;
        es.lastDiscoverySummary = kind + ":" + label;
        es.lastDiscoveryDim = safeDim;
        es.lastDiscoveryPos = pos == null ? BlockPos.ZERO : pos.immutable();
        rememberShortTerm(zain.getUUID(), "Discovery [" + kind + "]: " + label
            + (pos != null ? " @ " + pos.toShortString() : ""));
        VerificationTarget vt = es.activeVerification;
        if (vt != null && vt.kind() == ActionKind.EXPLORE && vt.ownerEntityId().equals(zain.getUUID())) {
            es.activeVerification = vt.withPhase(TaskPhase.MONITOR, "discovered " + es.lastDiscoverySummary, null);
        }
        return true;
    }

    // ---- Real Combat Assistance Engagement Tracking ----

    public static void beginAssistTracking(ZainEntity zain, long nowTick) {
        if (zain == null) return;
        EntityCognitiveState es = entityState(zain);
        es.assistActive = true;
        es.assistStartTick = nowTick;
        es.assistHitsLanded = 0;
        es.assistKills = 0;
        es.assistLastTargetId = null;
    }

    public static void recordCombatAssistEngagement(ZainEntity zain, LivingEntity target, boolean hit, boolean killed, long nowTick) {
        if (zain == null || !hit) return;
        EntityCognitiveState es = entityState(zain);
        es.assistHitsLanded++;
        if (killed) es.assistKills++;
        if (target != null) es.assistLastTargetId = target.getUUID();
        VerificationTarget vt = es.activeVerification;
        if (vt != null && vt.kind() == ActionKind.ASSIST_OWNER && vt.ownerEntityId().equals(zain.getUUID())) {
            es.activeVerification = vt.withPhase(
                TaskPhase.MONITOR,
                "assist engaged (hits=" + (es.assistHitsLanded - vt.startAssistHits())
                    + ", kills=" + (es.assistKills - vt.startAssistKills()) + ")",
                null
            );
        }
    }

    // ---- Observed Entity Memory ----

    public static ObservationState getObservationState(UUID observerId, UUID targetId, String dimensionId, long nowTick) {
        if (targetId == null) return ObservationState.UNKNOWN;
        ObservedEntity obs = entityState(observerId).observedEntities.get(targetId);
        if (obs == null) return ObservationState.UNKNOWN;
        if (dimensionId != null && !dimensionId.equals(obs.dimensionId())) return ObservationState.UNVERIFIED;
        long age = Math.max(0L, nowTick - obs.lastSeenTick());
        if (age <= CURRENT_OBS_TICKS) return ObservationState.CURRENTLY_OBSERVED;
        if (age <= RECENT_OBS_TICKS) return ObservationState.RECENTLY_OBSERVED;
        if (age <= REMEMBERED_OBS_TICKS) return ObservationState.REMEMBERED;
        return ObservationState.UNVERIFIED;
    }

    public static ObservationState getObservationState(UUID id, String dimensionId, long nowTick) {
        return getObservationState(null, id, dimensionId, nowTick);
    }

    public static ObservedEntity getObservedEntity(UUID observerId, UUID targetId) {
        return targetId == null ? null : entityState(observerId).observedEntities.get(targetId);
    }

    public static ObservedEntity getObservedEntity(UUID id) {
        return getObservedEntity(null, id);
    }

    public static int getRememberedEntityCount(UUID observerId, String dimensionId, long nowTick) {
        int count = 0;
        for (ObservedEntity obs : entityState(observerId).observedEntities.values()) {
            if (dimensionId != null && !dimensionId.equals(obs.dimensionId())) continue;
            if ((nowTick - obs.lastSeenTick()) <= REMEMBERED_OBS_TICKS) count++;
        }
        return count;
    }

    public static int getRememberedEntityCount(String dimensionId, long nowTick) {
        return getRememberedEntityCount(null, dimensionId, nowTick);
    }

    private static void recordObservedEntity(
        EntityCognitiveState es, UUID id, String typeKey, BlockPos pos, String dimId, long nowTick, boolean reachable, boolean hostile
    ) {
        if (id == null) return;
        Map<UUID, ObservedEntity> map = es.observedEntities;
        if (!map.containsKey(id) && map.size() >= MAX_OBSERVED_ENTITIES) {
            UUID oldestId = null;
            long oldestTick = Long.MAX_VALUE;
            for (ObservedEntity e : map.values()) {
                if (e.lastSeenTick() < oldestTick) {
                    oldestTick = e.lastSeenTick();
                    oldestId = e.id();
                }
            }
            if (oldestId != null) map.remove(oldestId);
        }
        map.put(id, new ObservedEntity(id, typeKey, pos.immutable(), dimId, nowTick, reachable, hostile));
    }

    // ---- Layer A: Perception Engine (lightweight, bounded radius) ----

    public static PerceptionSnapshot perceive(ZainEntity zain, ServerLevel sl, ServerPlayer owner) {
        EntityCognitiveState es = entityState(zain);
        BlockPos pos = zain.blockPosition();
        long nowTick = sl.getGameTime();
        String dimId = sl.dimension().location().toString();
        boolean urgentChange = zain.isOnFire() || zain.isInLava()
            || (zain.isInWater() && zain.getAirSupply() < 120)
            || zain.getHealth() < es.lastPerceptionHp - 0.5f
            || !dimId.equals(es.lastDimensionId);
        // Cached perception: reuse recent snapshot when stationary and safe to cut server-tick overhead
        PerceptionSnapshot cached = es.lastPerception;
        if (!urgentChange && cached != null
            && (nowTick - es.lastPerceptionTick) < PERCEPTION_CACHE_TICKS
            && pos.distSqr(es.lastPerceptionPos) <= 16.0D) {
            return cached;
        }
        MinecraftGameKnowledge.WorldSnapshot world = MinecraftGameKnowledge.inspectWorld(sl, pos);

        es.lastDimensionId = dimId;
        if (!es.observedEntities.isEmpty()) {
            es.observedEntities.entrySet().removeIf(entry -> {
                ObservedEntity oe = entry.getValue();
                return !dimId.equals(oe.dimensionId()) || (nowTick - oe.lastSeenTick()) > REMEMBERED_OBS_TICKS;
            });
        }

        int reachableHostiles = 0;
        int unreachableHostiles = 0;
        int passiveAnimals = 0;
        AABB scan = zain.getBoundingBox().inflate(14.0D, 8.0D, 14.0D);
        List<LivingEntity> nearby = sl.getEntitiesOfClass(LivingEntity.class, scan, e -> e.isAlive() && e != zain);
        for (LivingEntity e : nearby) {
            if (e instanceof Enemy) {
                ThreatEvaluator.CombatAccess acc = ThreatEvaluator.evaluateAccess(zain, e, false);
                boolean reach = acc.canEngage();
                if (reach) reachableHostiles++;
                else unreachableHostiles++;
                String typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
                recordObservedEntity(es, e.getUUID(), typeKey, e.blockPosition(), dimId, nowTick, reach, true);
            } else if (e instanceof Animal) {
                passiveAnimals++;
                String typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
                recordObservedEntity(es, e.getUUID(), typeKey, e.blockPosition(), dimId, nowTick, true, false);
            }
        }

        // Lightweight local block scan (radius 6, step 2, vertical +-2)
        int matureCrops = 0;
        boolean hasChest = false;
        boolean hasTable = false;
        boolean hasFurnace = false;
        boolean nearLava = false;
        for (int dx = -6; dx <= 6; dx += 2) {
            for (int dz = -6; dz <= 6; dz += 2) {
                for (int dy = -2; dy <= 2; dy++) {
                    BlockPos p = pos.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    BlockState st = sl.getBlockState(p);
                    if (st.isAir()) continue;
                    if (st.getBlock() instanceof CropBlock crop && crop.isMaxAge(st)) {
                        matureCrops++;
                    } else if (st.is(Blocks.CHEST) || st.is(Blocks.BARREL) || st.is(Blocks.TRAPPED_CHEST)) {
                        hasChest = true;
                    } else if (st.is(Blocks.CRAFTING_TABLE)) {
                        hasTable = true;
                    } else if (st.is(Blocks.FURNACE) || st.is(Blocks.BLAST_FURNACE) || st.is(Blocks.SMOKER)) {
                        hasFurnace = true;
                    } else if (st.is(Blocks.LAVA) && Math.abs(dx) <= 4 && Math.abs(dz) <= 4) {
                        nearLava = true;
                    }
                }
            }
        }

        boolean ownerPresent = owner != null && owner.isAlive();
        double ownerDist = ownerPresent ? zain.distanceTo(owner) : 999.0D;
        float ownerHp = ownerPresent ? owner.getHealth() : 20.0f;
        boolean isStuck = zain.getNavigation().isStuck()
            || (zain.horizontalCollision && zain.onGround() && !zain.getNavigation().isDone());

        PerceptionSnapshot snap = new PerceptionSnapshot(
            nowTick, world, reachableHostiles, unreachableHostiles, passiveAnimals,
            matureCrops, hasChest, hasTable, hasFurnace, nearLava,
            ownerPresent, ownerDist, ownerHp, isStuck,
            "live_local_scan"
        );
        es.lastPerception = snap;
        es.lastPerceptionPos = pos.immutable();
        es.lastPerceptionTick = nowTick;
        es.lastPerceptionHp = zain.getHealth();
        return snap;
    }

    // ---- Layer E: Self-Awareness Engine ----

    public static SelfState evaluateSelf(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        EntityCognitiveState es = entityState(zain);
        SimpleContainer inv = zain.getBackpack();
        String dimId = sl.dimension().location().toString();
        int lowDur = ZainConfig.COMMON.lowToolDurabilityThreshold.get();
        int pickTier = ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe");
        int filledSlots = ZainInventoryManager.countFilledSlots(inv);
        SelfState self = new SelfState(
            MinecraftGameKnowledge.diagnoseSurvival(zain, sl),
            MinecraftGameKnowledge.evaluateProgression(zain, sl, data),
            ZainResourcePlanner.countAllFood(inv),
            ZainResourcePlanner.countAllWoodValue(inv),
            ZainResourcePlanner.countCobbleAndStone(inv),
            ZainResourcePlanner.countFuel(inv),
            ZainResourcePlanner.countTorches(inv),
            ZainResourcePlanner.countIron(inv),
            ZainResourcePlanner.countDiamond(inv),
            ZainEconomyManager.getChestStockCount(data, sl, "food"),
            ZainEconomyManager.getChestStockCount(data, sl, "wood"),
            ZainEconomyManager.getChestStockCount(data, sl, "stone"),
            ZainEconomyManager.getChestStockCount(data, sl, "coal"),
            ZainEconomyManager.getChestStockCount(data, sl, "iron"),
            ZainEconomyManager.getChestStockCount(data, sl, "diamond"),
            ZainResourcePlanner.countRawOres(inv),
            filledSlots,
            pickTier,
            ZainResourcePlanner.getArmorDefenseTotal(zain),
            ZainResourcePlanner.isMissingOrDamagedTool(zain, "pickaxe", lowDur),
            pickTier >= 2,
            pickTier >= 3,
            filledSlots >= 22,
            data.getHome(dimId) != null || data.getPersonalHomePos() != null,
            sl.dimension().equals(Level.OVERWORLD),
            data.getActiveGoalKey(),
            dimId
        );
        es.lastSelfState = self;
        return self;
    }

    // ---- Layer F, G & H: Unified Utility Decision Pool (with task-stability hysteresis) ----

    public static List<CandidateGoal> generateCandidates(
        ZainEntity zain,
        ServerLevel sl,
        ZainSavedData data,
        PerceptionSnapshot p,
        SelfState s,
        ServerPlayer owner
    ) {
        EntityCognitiveState es = entityState(zain);
        WorldLearningState ws = worldState(data);
        SelfAwarenessSnapshot aw = es.lastSelfAwareness != null
            ? es.lastSelfAwareness : buildSelfAwareness(zain, sl, data, p, s);
        ContextualModifiers ctxMod = es.lastContext != null
            ? es.lastContext : evaluateContext(zain, sl, data, p, s, aw, owner);
        ZainPersonality.PersonalityProfile profile = ZainBrainCore.getEffectiveProfile(data);
        ZainPersonality.BehaviourWeights weights = profile.getWeights();

        List<CandidateGoal> out = new ArrayList<>(20);
        long now = sl.getGameTime();
        ActionLease curLease = getActiveLease(zain.getUUID(), now);
        String activeTaskId = curLease != null && curLease.taskId() != null ? curLease.taskId() : "";
        int minFood = ZainConfig.COMMON.minFoodTarget.get();
        int minWood = ZainConfig.COMMON.minWoodTarget.get() + profile.getBuildingReserveBonus();
        int minCobble = ZainConfig.COMMON.minCobbleTarget.get() + (profile.getBuildingReserveBonus() / 2);
        int minCoal = ZainConfig.COMMON.minCoalTarget.get();
        int minIron = ZainConfig.COMMON.minIronTarget.get() + profile.getCombatGearBonus();
        boolean darkNight = !p.world().isDay() && s.inOverworld();
        boolean pendingApproval = !data.getPendingPermissionKey().isEmpty();
        BlockPos home = data.getHome(s.dimensionId());
        double distHome = home != null ? Math.sqrt(zain.blockPosition().distSqr(home)) : 0.0D;
        double travelToHome = home != null ? Math.min(80.0D, distHome * 0.6D) : 0.0D;
        String envPrefix = ws.proceduralMethods.isEmpty() ? "" : ("env:" + s.dimensionId() + "|" + aw.biomeKey() + "|");

        // 1. Emergency / Safety check (NEVER influenced by personality)
        if (!s.survival().safeToFight()) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "survive:safety", "Stabilize survival (" + s.survival().primaryRisk() + ")",
                ActionKind.EMERGENCY_SURVIVAL, s.survival().primaryRisk(), 1,
                100, 100, 100, 10, 50, 0, 0, 0,
                true, false, s.survival().riskReason(), ""));
        }

        // 2. Owner low HP assist
        if (p.ownerPresent() && p.ownerHealth() < 8.0f && p.ownerDistance() < 28.0D) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "assist:owner_hp", "Cover injured owner",
                ActionKind.ASSIST_OWNER, "protect", 1,
                95, 95, 90, 25, 100, 5, Math.min(40.0D, p.ownerDistance()), 0,
                true, false, "Owner health critically low", ""));
        }

        // 3. Full inventory storage organization
        if (s.bagNearlyFull()) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "storage:deposit", "Store surplus items in chest",
                ActionKind.DEPOSIT_STORAGE, "surplus", 1,
                82, 84, 80, 5, 40, 10, travelToHome * 0.4D, 0,
                p.hasNearbyChest() || s.woodValue() >= 8, false,
                "Backpack nearly full (" + s.filledSlots() + " slots used)",
                p.hasNearbyChest() ? "" : "craft:chest"));
        } else if (s.filledSlots() >= 18 && p.hasNearbyChest() && !isCoolingDownOrUnchanged(ws, data, "storage:organize", s, p, now)) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "storage:organize", "Organize surplus inventory into base storage",
                ActionKind.DEPOSIT_STORAGE, "surplus", 1,
                56, 46, 62, 5, 35, 6, 8.0D, 0,
                true, false,
                "Base chest nearby with " + s.filledSlots() + " backpack slots used", ""));
        }

        // 4. Food security & establishing food production
        int totalFood = s.foodCount() + s.chestFood();
        if (s.foodCount() < minFood) {
            boolean chestsCoverFood = s.chestFood() >= minFood;
            double urgency = s.foodCount() == 0
                ? (chestsCoverFood ? 72 : 92)
                : Math.max(25.0, (minFood - s.foodCount()) * 6.0 + 35.0 - (chestsCoverFood ? 18.0 : 0.0));
            urgency += weights.foodCaution();
            boolean hasCrops = p.nearbyMatureCrops() > 0;
            String label = hasCrops ? "Harvest ripe crops for food" : "Gather food stock";
            String foodReason = chestsCoverFood
                ? "Bag food low (" + s.foodCount() + "/" + minFood + "), base chests hold " + s.chestFood()
                : "Food stock low (bag=" + s.foodCount() + ", chest=" + s.chestFood() + "/" + minFood + ")";
            double altDelta = chestsCoverFood ? -6.0D : 0.0D;
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "food:gather", label,
                hasCrops ? ActionKind.FARM : ActionKind.GATHER_FOOD,
                hasCrops ? "crops" : "food", Math.max(4, minFood - s.foodCount()),
                chestsCoverFood ? 62 : 78, Math.min(96, urgency), 85, p.visibleReachableHostiles() > 0 ? 45 : 10, 50,
                12, hasCrops ? 10.0D : 24.0D, altDelta,
                true, false, foodReason, ""));
        } else if (totalFood < minFood + 16 && (p.nearbyMatureCrops() > 0 || aw.seedCount() >= 4)
            && !isCoolingDownOrUnchanged(ws, data, "farm:establish_food", s, p, now)) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "farm:establish_food", "Maintain sustainable food farm",
                ActionKind.FARM, "crops", Math.max(2, p.nearbyMatureCrops()),
                54, 40, 68, 8, 42, 10, 12.0D, 0,
                p.nearbyMatureCrops() > 0, false,
                "Building steady food supply (total=" + totalFood + ", seeds=" + aw.seedCount() + ")",
                p.nearbyMatureCrops() > 0 ? "" : "explore:scout"));
        }

        // 5. Night safety return to base
        if ((darkNight || "thunder".equals(ctxMod.weather())) && s.hasHome()
            && (s.survival().needsShelter() || s.armorDefense() < 10 || ctxMod.homeReturnBoost() > 0)) {
            if (home != null && zain.blockPosition().distSqr(home) > 196.0D) {
                out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                    "home:night_return", "Return to safe base for " + ("thunder".equals(ctxMod.weather()) ? "storm" : "night"),
                    ActionKind.RETURN_HOME_SAFE, "home", 1,
                    70, 72 + ctxMod.homeReturnBoost(), 75, 15, 50, 5, travelToHome * 0.35D, 0,
                    true, false,
                    "Hazardous time/weather (" + ctxMod.timeBand() + "/" + ctxMod.weather() + ") away from base", ""));
            }
        }

        // 6. Craftable tool/armor upgrades (durability-aware)
        String nextCraft = ZainResourcePlanner.pickNextCraftableUpgrade(zain, data.getGearShareMode());
        if (nextCraft != null && !isCoolingDownOrUnchanged(ws, data, "craft:" + nextCraft, s, p, now)) {
            boolean criticalWear = aw.pickaxeDurRatio() > 0.0D && aw.pickaxeDurRatio() <= 0.25D;
            boolean criticalSword = aw.swordDurRatio() > 0.0D && aw.swordDurRatio() <= 0.25D;
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "craft:" + nextCraft, "Craft " + nextCraft.replace('_', ' '),
                ActionKind.CRAFT, nextCraft, 1,
                74, (s.pickaxeDamaged() || criticalWear || criticalSword) ? 88 : 58, 86, 5, 45,
                16, p.hasNearbyCraftingTable() ? 4.0D : 12.0D, 0,
                true, false,
                criticalWear ? "Current pickaxe near breaking (" + Math.round(aw.pickaxeDurRatio() * 100) + "%)"
                    : (criticalSword ? "Current sword near breaking (" + Math.round(aw.swordDurRatio() * 100) + "%)"
                    : "Real materials available for immediate gear upgrade"), ""));
        }

        // 6b. Torch crafting readiness (high urgency when underground or dusk/night)
        boolean undergroundDark = s.inOverworld() && zain.blockPosition().getY() < 52;
        if (s.torchCount() < 8 && s.fuelCount() >= 1 && s.woodValue() >= 2
            && !isCoolingDownOrUnchanged(ws, data, "craft:torch_survival", s, p, now)) {
            double torchUrg = (undergroundDark || darkNight || s.torchCount() == 0) ? 76.0D : 52.0D;
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "craft:torch_survival", "Craft torches for lighting safety",
                ActionKind.CRAFT, "torch", 1,
                68, torchUrg, 78, undergroundDark ? 12 : 4, 42,
                8, 2.0D, 0, true, false,
                "Low torches (" + s.torchCount() + ") with coal & wood ready" + (undergroundDark ? " underground" : ""), ""));
        }

        // 6c. Raw ore smelting backlog (prevents iron/gold/copper progression from stalling at rawOres >= 12)
        if (s.rawOres() >= 3 && s.fuelCount() >= 1
            && !zain.hasTrackedBusySmeltJob(s.dimensionId(), now)
            && !isCoolingDownOrUnchanged(ws, data, "smelt:raw_ores", s, p, now)) {
            boolean hasFurnace = p.hasNearbyFurnace();
            boolean canMakeFurnace = !hasFurnace && s.cobbleCount() >= 8;
            boolean feasible = hasFurnace || canMakeFurnace;
            String target = hasFurnace ? "smelt" : (canMakeFurnace ? "furnace" : "");
            String prereq = hasFurnace ? "" : (canMakeFurnace ? "craft:furnace" : "mine:stone");
            double smeltUrg = s.rawOres() >= 10 ? 78.0D : 58.0D;
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "smelt:raw_ores",
                hasFurnace ? "Smelt " + s.rawOres() + " raw ores into ingots" : "Craft furnace for raw ore smelting",
                feasible ? ActionKind.CRAFT : ActionKind.NONE, target, 1,
                73, smeltUrg, 84, 6, 48,
                14, hasFurnace ? 6.0D : 12.0D, 0, feasible, false,
                s.rawOres() + " raw ores waiting with " + s.fuelCount() + " fuel available", prereq));
        }

        // 6d. Raw food cooking when cooked food stock is low
        int rawFood = ZainResourcePlanner.countRawFood(zain.getBackpack());
        int cookedFood = ZainResourcePlanner.countCookedFood(zain.getBackpack());
        if (rawFood >= 2 && s.fuelCount() >= 1 && cookedFood < minFood
            && !zain.hasTrackedBusySmeltJob(s.dimensionId(), now)
            && !isCoolingDownOrUnchanged(ws, data, "smelt:cook_food", s, p, now)) {
            boolean hasFurnace = p.hasNearbyFurnace();
            boolean canMakeFurnace = !hasFurnace && s.cobbleCount() >= 8;
            boolean feasible = hasFurnace || canMakeFurnace;
            String target = hasFurnace ? "smelt" : (canMakeFurnace ? "furnace" : "");
            String prereq = hasFurnace ? "" : (canMakeFurnace ? "craft:furnace" : "mine:stone");
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "smelt:cook_food",
                hasFurnace ? "Cook " + rawFood + " raw food items" : "Craft furnace to cook food",
                feasible ? ActionKind.CRAFT : ActionKind.NONE, target, 1,
                70, cookedFood == 0 ? 84.0D : 64.0D, 80, 6, 46,
                12, hasFurnace ? 6.0D : 12.0D, 0, feasible, false,
                "Cooked food low (" + cookedFood + "/" + minFood + "), " + rawFood + " raw food + fuel ready", prereq));
        }

        // 6e. Emergency bed crafting before nightfall when no home is set
        int woolCount = ZainResourcePlanner.countWool(zain.getBackpack());
        if (!s.hasHome() && s.inOverworld() && woolCount >= 3 && s.woodValue() >= 3
            && ("dusk".equals(ctxMod.timeBand()) || "night".equals(ctxMod.timeBand()))
            && !isCoolingDownOrUnchanged(ws, data, "craft:bed_survival", s, p, now)) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "craft:bed_survival", "Craft bed for night respawn safety",
                ActionKind.CRAFT, "bed", 1,
                72, 74.0D, 82, 8, 50,
                10, p.hasNearbyCraftingTable() ? 4.0D : 10.0D, 0, true, false,
                "Dusk/night with no home base — wool & wood ready for bed", ""));
        }

        // 6f. Active approved BuildPlan missing material gather (feeds real construction inside Unified Brain)
        BuildPlan activePlan = data.getActiveBuildPlan();
        if (activePlan != null && activePlan.isApproved() && !activePlan.isComplete()
            && !darkNight && !isCoolingDownOrUnchanged(ws, data, "build:gather_missing", s, p, now)) {
            String[] shortage = findPrimaryBuildGatherShortage(zain, data, activePlan);
            if (shortage != null) {
                String gatherKind = shortage[0];
                int needAmt = Integer.parseInt(shortage[1]);
                String itemLabel = shortage[2];
                boolean feasible = !"iron".equals(gatherKind) || (s.canMineIron() && !s.pickaxeDamaged());
                out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                    "build:gather_missing", "Gather " + needAmt + "x " + itemLabel + " for build",
                    feasible ? ActionKind.MINE : ActionKind.NONE, gatherKind, Math.min(16, Math.max(4, needAmt)),
                    66, 56.0D, 76, 12, 52,
                    16, 22.0D, 0, feasible, false,
                    "Active build '" + activePlan.getName() + "' needs " + needAmt + "x " + itemLabel,
                    feasible ? "" : "craft:stone_pickaxe"));
            }
        }

        // 7. Base improvement / night shelter when missing home or dusk approaching
        int totalWood = s.woodValue() + (s.chestWood() * 4);
        int totalCobble = s.cobbleCount() + s.chestCobble();
        int totalCoal = s.fuelCount() + s.chestCoal();
        int totalIron = s.ironCount() + s.chestIron();
        int totalDiamond = s.diamondCount() + s.chestDiamond();
        boolean duskOrNightNoHome = s.inOverworld() && !s.hasHome()
            && ("dusk".equals(ctxMod.timeBand()) || "night".equals(ctxMod.timeBand()));
        boolean hasShelterMats = s.woodValue() >= 16 || s.cobbleCount() >= 16;
        if (duskOrNightNoHome && !isCoolingDownOrUnchanged(ws, data, "build:night_shelter", s, p, now)) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "build:night_shelter", "Build protective night shelter",
                hasShelterMats ? ActionKind.BUILD_SHELTER : ActionKind.NONE, "shelter", 1,
                76, 82, 84, 14, 48, hasShelterMats ? 28.0D : 55.0D, 8.0D, 0,
                hasShelterMats, false,
                hasShelterMats ? "Night approaching with no home base — real materials ready"
                    : "Need 16 wood or cobble to construct shelter",
                hasShelterMats ? "" : "mine:wood"));
        } else if (s.hasHome() && !p.hasNearbyChest() && totalWood >= 12 && !darkNight
            && !isCoolingDownOrUnchanged(ws, data, "base:improve_shelter", s, p, now)) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "base:improve_shelter", "Improve base with storage chest & lighting",
                ActionKind.CRAFT, "chest", 1,
                52, 34, 66, 6, 42, 18.0D, travelToHome * 0.25D, 0,
                true, false, "Base lacks nearby storage chest despite wood reserve", ""));
        }

        // 8. Wood & cobblestone upkeep
        if (totalWood < minWood && !isCoolingDownOrUnchanged(ws, data, "mine:wood", s, p, now)) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "mine:wood", "Gather wood logs",
                ActionKind.MINE, "wood", Math.min(12, Math.max(4, (minWood - totalWood + 3) / 4)),
                60, totalWood < 4 ? 70 : 42, 72, 8, 35, 10, 18.0D, 0,
                true, false,
                "Wood below reserve (bag=" + s.woodValue() + ", chest=" + (s.chestWood() * 4) + "/" + minWood + ")", ""));
        }
        if (totalCobble < minCobble && !isCoolingDownOrUnchanged(ws, data, "mine:stone", s, p, now)) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "mine:stone", "Mine cobblestone",
                ActionKind.MINE, "stone", Math.min(16, Math.max(4, minCobble - totalCobble)),
                52, 38, 65, 8, 30, 8, 16.0D, 0,
                true, false,
                "Cobblestone below reserve (bag=" + s.cobbleCount() + ", chest=" + s.chestCobble() + "/" + minCobble + ")", ""));
        }

        // 9. Coal / fuel
        if ((totalCoal < minCoal || (s.torchCount() < 8 && totalCoal == 0))
            && !isCoolingDownOrUnchanged(ws, data, "mine:coal", s, p, now)) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "mine:coal", "Mine coal for fuel & torches",
                ActionKind.MINE, "coal", Math.min(10, Math.max(4, minCoal - totalCoal)),
                58, s.torchCount() == 0 ? 64 : 44, 70, 15, 30, 12, 26.0D, 0,
                s.bestPickTier() >= 1, false,
                "Low fuel/torches (coal=" + s.fuelCount() + "+" + s.chestCoal() + " chest, torches=" + s.torchCount() + ")",
                s.bestPickTier() >= 1 ? "" : "craft:wooden_pickaxe"));
        }

        // 10. Biome-aware Iron progression
        boolean needIronSupply = totalIron < minIron
            || (s.chestIron() == 0 && (s.bestPickTier() < 3 || s.armorDefense() < 14));
        if (needIronSupply && s.rawOres() < 12 && !isCoolingDownOrUnchanged(ws, data, "mine:iron", s, p, now)) {
            ZainMiningPlanner.MiningSpec ironSpec = ZainMiningPlanner.resolveSpec(sl, zain.blockPosition(), "iron");
            String route = ironSpec.minY() >= 180 ? "mountain Y=200-232" : "underground caves/Y=16";
            boolean feasible = s.canMineIron() && !s.pickaxeDamaged();
            String prereq = !s.canMineIron() ? "craft:stone_pickaxe" : (s.pickaxeDamaged() ? "craft:pickaxe" : "");
            double travel = ironSpec.minY() >= 180 ? 22.0D : 34.0D;
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "mine:iron", "Mine iron (" + route + ")",
                feasible ? ActionKind.MINE : ActionKind.NONE, "iron",
                Math.min(12, Math.max(6, Math.max(minIron, 16) - totalIron)),
                72, s.bestPickTier() < 3 ? 66 : 48, 88, p.nearLavaHazard() ? 45 : 22, 55,
                16, travel, 0, feasible, false,
                "Need iron for tools/armor (bag=" + s.ironCount() + ", chest=" + s.chestIron() + "/" + minIron + ")", prereq));
        }

        // 11. Diamond progression
        if (totalDiamond < 12 && !isCoolingDownOrUnchanged(ws, data, "mine:diamond", s, p, now)) {
            boolean feasible = s.canMineDiamond() && !s.pickaxeDamaged();
            String prereq = !s.canMineDiamond() ? "mine:iron" : "";
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "mine:diamond", "Branch mine diamonds at Y=-58",
                feasible ? ActionKind.MINE : ActionKind.NONE, "diamond", 4,
                64, 34, 92, p.nearLavaHazard() ? 55 : 30, 50,
                22, 48.0D, 0, feasible, false,
                "Advancing to diamond tier (bag=" + s.diamondCount() + ", chest=" + s.chestDiamond() + ")", prereq));
        }

        // 12. Nether preparation (never enters Nether automatically — prepares required gear/items only)
        if (s.inOverworld() && s.bestPickTier() >= 3 && s.armorDefense() >= 14 && s.foodCount() >= minFood
            && (aw.obsidianCount() < 10 || !aw.hasFlintAndSteel())
            && !isCoolingDownOrUnchanged(ws, data, "prep:nether_ready", s, p, now)) {
            boolean canCraftFlint = !aw.hasFlintAndSteel() && totalIron >= 1
                && ZainInventoryManager.countItem(zain.getBackpack(), Items.FLINT) >= 1;
            ActionKind kind = canCraftFlint ? ActionKind.CRAFT : ActionKind.MINE;
            boolean feasible = canCraftFlint || (s.bestPickTier() >= 4 && !s.pickaxeDamaged());
            String prereq = !feasible ? "mine:diamond" : "";
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "prep:nether_ready",
                canCraftFlint ? "Prepare flint & steel for Nether" : "Gather obsidian for Nether prep (" + aw.obsidianCount() + "/10)",
                feasible ? kind : ActionKind.NONE,
                canCraftFlint ? "flint_and_steel" : "obsidian",
                canCraftFlint ? 1 : Math.min(10, 10 - aw.obsidianCount()),
                58, 30, 82, 26, 52, 20, 32.0D, 0,
                feasible, false,
                "Overworld gear ready — preparing Nether supplies (obs=" + aw.obsidianCount() + "/10, f&s=" + aw.hasFlintAndSteel() + ")",
                prereq));
        }

        // 13. Mature crop farming
        if (p.nearbyMatureCrops() >= 2 && totalFood < minFood + 24
            && !isCoolingDownOrUnchanged(ws, data, "farm:crops", s, p, now)) {
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "farm:crops", "Harvest & replant ripe farm crops",
                ActionKind.FARM, "crops", p.nearbyMatureCrops(),
                48, 30, 62, 5, 45, 6, 10.0D, 0, true, false,
                p.nearbyMatureCrops() + " ripe crops visible nearby", ""));
        }

        // 14. Exploration scouting (influenced by weather, time, biome, personality)
        if (!pendingApproval && !s.survival().needsEmergencyHeal() && s.foodCount() >= minFood
            && s.bestPickTier() >= 3 && s.armorDefense() >= 12
            && !isCoolingDownOrUnchanged(ws, data, "explore:scout", s, p, now)
            && !ZainBrainCore.isTaskDeclined(data, "Expedition: explore caves & landmarks")) {
            double exploreUrg = "EXPLORATION".equals(es.lastRoutineHint) ? 32.0D : 18.0D;
            out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                "explore:scout", "Scout new biomes, caves & landmarks",
                ActionKind.EXPLORE, "scout", 1,
                40, exploreUrg, 55, p.visibleReachableHostiles() > 1 ? 50 : 20, 35,
                14, 38.0D, 0, true, false,
                "Well-equipped and supplies healthy" + (es.lastRoutineReason.isEmpty() ? "" : " (" + es.lastRoutineReason + ")"), ""));
        }

        // 15. Routine context hint (gentle boost only — never overrides Cognitive Engine)
        if ("NIGHT_SAFETY_REST".equals(es.lastRoutineHint) && s.hasHome()) {
            if (home != null && zain.blockPosition().distSqr(home) > 196.0D && !isCoolingDown(data, "home:routine_return", now)) {
                out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                    "home:routine_return", "Return home for night safety",
                    ActionKind.RETURN_HOME_SAFE, "home", 1,
                    68, 70, 72, 12, 45, 5, travelToHome * 0.35D, 0, true, false,
                    es.lastRoutineReason.isEmpty() ? "Night safety routine active" : es.lastRoutineReason, ""));
            }
        }

        // 16. Validated Gemini proposal inside the single utility pool
        ValidatedAiPlan aiPlan = ws.activeAiPlan;
        if (aiPlan != null) {
            if ((System.currentTimeMillis() - aiPlan.createdMs()) > AI_PLAN_MAX_AGE_MS) {
                ws.activeAiPlan = null;
                data.clearValidatedAiPlan();
            } else {
                ActionKind aiKind = switch (aiPlan.action()) {
                    case "mine" -> ActionKind.MINE;
                    case "craft" -> ActionKind.CRAFT;
                    case "farm" -> ActionKind.FARM;
                    case "store" -> ActionKind.DEPOSIT_STORAGE;
                    case "return_home" -> ActionKind.RETURN_HOME_SAFE;
                    case "explore" -> ActionKind.EXPLORE;
                    default -> ActionKind.NONE;
                };
                String aiKey = aiPlan.action() + ":" + aiPlan.target();
                if (aiKind != ActionKind.NONE && !isCoolingDownOrUnchanged(ws, data, aiKey, s, p, now)) {
                    out.add(scoreGoal(es, ws, activeTaskId, envPrefix, weights, ctxMod, s, aw,
                        aiKey, "AI plan: " + aiPlan.action() + " " + aiPlan.target(),
                        aiKind, aiPlan.target(), aiPlan.count(),
                        66, 62, 74, 18, 55, 14, 24.0D, 0, true, false,
                        aiPlan.reason().isEmpty() ? "Validated AI strategic suggestion" : aiPlan.reason(), ""));
                }
            }
        }

        out.sort(CANDIDATE_COMPARATOR);
        return out;
    }

    private static String[] findPrimaryBuildGatherShortage(ZainEntity zain, ZainSavedData data, BuildPlan plan) {
        Map<String, Integer> required = plan.getMaterialCounts();
        if (required == null || required.isEmpty()) return null;
        SimpleContainer inv = zain.getBackpack();
        Map<String, Integer> chestTotals = null;
        int chestWoodTotal = 0;
        int bestMissing = 0;
        String bestGather = null;
        String bestLabel = null;
        for (Map.Entry<String, Integer> e : required.entrySet()) {
            String key = e.getKey() == null ? "" : e.getKey().replace("minecraft:", "").toLowerCase(Locale.ROOT);
            int need = e.getValue() == null ? 0 : e.getValue();
            if (need <= 0) continue;
            String gatherKind = null;
            int have = 0;
            if (key.contains("planks") || key.contains("log") || key.contains("fence") || key.contains("door") || (key.contains("slab") && key.contains("oak"))) {
                gatherKind = "wood";
                have = ZainResourcePlanner.countAllWoodValue(inv);
            } else if (key.equals("cobblestone") || key.equals("stone") || key.equals("stone_bricks") || key.equals("cobbled_deepslate")) {
                gatherKind = "stone";
                have = ZainResourcePlanner.countCobbleAndStone(inv);
            } else if (key.contains("iron")) {
                gatherKind = "iron";
                have = ZainResourcePlanner.countIron(inv);
            } else if (key.contains("coal")) {
                gatherKind = "coal";
                have = ZainResourcePlanner.countFuel(inv);
            }
            if (gatherKind == null || have >= need) continue;
            // Lazily aggregate confirmed chest reserves once instead of rescanning all chests per material
            if (chestTotals == null) {
                chestTotals = new java.util.HashMap<>();
                for (Map<String, Integer> chestMap : data.getAllStorageItemCounts().values()) {
                    for (Map.Entry<String, Integer> ce : chestMap.entrySet()) {
                        String ck = ce.getKey().replace("minecraft:", "").toLowerCase(Locale.ROOT);
                        int qty = ce.getValue();
                        chestTotals.merge(ck, qty, Integer::sum);
                        if (ck.endsWith("_log") || ck.endsWith("_planks")) {
                            chestWoodTotal += qty;
                        }
                    }
                }
            }
            int chestAdd = "wood".equals(gatherKind) ? chestWoodTotal : chestTotals.getOrDefault(key, 0);
            if ("wood".equals(gatherKind) && !key.endsWith("_log") && !key.endsWith("_planks")) {
                chestAdd += chestTotals.getOrDefault(key, 0);
            }
            have += chestAdd;
            int missing = need - have;
            if (missing > bestMissing) {
                bestMissing = missing;
                bestGather = gatherKind;
                bestLabel = key.replace('_', ' ');
            }
        }
        return bestGather == null ? null : new String[] { bestGather, String.valueOf(bestMissing), bestLabel };
    }

    /**
     * 8-factor decision scoring + bounded personality weights + contextual modifiers + environment-keyed learning.
     * Personality & context NEVER override EMERGENCY_SURVIVAL, owner commands, or feasibility.
     */
    private static CandidateGoal scoreGoal(
        EntityCognitiveState es,
        WorldLearningState ws,
        String activeTaskId,
        String envPrefix,
        ZainPersonality.BehaviourWeights weights,
        ContextualModifiers ctxMod,
        SelfState s,
        SelfAwarenessSnapshot aw,
        String key, String label, ActionKind kind, String targetParam, int count,
        double importance, double urgency, double benefit, double risk, double ownerRel,
        double resourceCost, double travelCost, double alternativeDelta,
        boolean feasible, boolean requiresApproval, String reason, String prereq
    ) {
        int recentFails = ws.shortTermFailures.getOrDefault(key, 0);
        double failPenalty = Math.min(45.0D, recentFails * 18.0D);
        double feasPenalty = feasible ? 0.0D : 65.0D;

        // Current task progress & stability hysteresis
        double progressBonus = 0.0D;
        if (feasible && !activeTaskId.isEmpty() && activeTaskId.equals(key)) {
            progressBonus = ACTIVE_TASK_STABILITY_BONUS;
            VerificationTarget vt = es.activeVerification;
            if (vt != null && key.equals(vt.goalKey()) && vt.phase() == TaskPhase.MONITOR) {
                progressBonus += 4.0D;
            }
        }

        // Personality & contextual modifiers (explicitly disabled for EMERGENCY_SURVIVAL)
        double personalityDelta = 0.0D;
        double contextDelta = 0.0D;
        double effectiveRisk = risk;
        if (kind != ActionKind.EMERGENCY_SURVIVAL && kind != ActionKind.ASSIST_OWNER) {
            effectiveRisk = Math.max(0.0D, risk * (2.0D - weights.riskTolerance()));
            if (kind == ActionKind.EXPLORE) {
                personalityDelta += weights.exploreWeight();
                contextDelta += ctxMod.exploreDelta();
            } else if (kind == ActionKind.BUILD_SHELTER || kind == ActionKind.DEPOSIT_STORAGE || key.startsWith("base:")) {
                personalityDelta += weights.buildPriority();
            } else if (kind == ActionKind.MINE || kind == ActionKind.CRAFT) {
                personalityDelta += weights.resourcePriority();
                if (isCombatGearKey(key)) {
                    personalityDelta += weights.combatWeight() * 0.5D;
                }
            } else if (kind == ActionKind.RETURN_HOME_SAFE) {
                contextDelta += ctxMod.homeReturnBoost() * 0.35D;
            }
            if (ownerRel >= 50.0D) {
                personalityDelta += weights.socialWeight() * 0.5D;
            }
            contextDelta += (kind == ActionKind.MINE && aw.isNight() && aw.armorDefense() < 10) ? -8.0D : 0.0D;
            effectiveRisk = Math.min(100.0D, effectiveRisk + ctxMod.riskDelta());
        } else if (kind == ActionKind.ASSIST_OWNER) {
            personalityDelta += weights.combatWeight() * 0.4D + weights.socialWeight() * 0.5D;
        }

        // Environment-keyed + global strategy learning blend (skip allocations when no methods recorded yet)
        double learningDelta = 0.0D;
        if (!ws.proceduralMethods.isEmpty()) {
            ProceduralMethod envPm = envPrefix.isEmpty() ? null : ws.proceduralMethods.get(envPrefix + key);
            ProceduralMethod basePm = ws.proceduralMethods.get(key);
            double envDelta = 0.0D;
            double envWeight = 0.0D;
            if (envPm != null) {
                int eTotal = envPm.successCount() + envPm.failCount();
                if (eTotal >= 2) {
                    double eRate = (double) envPm.successCount() / eTotal;
                    double eConf = Math.min(1.0D, eTotal / 5.0D);
                    envDelta = (eRate - 0.5D) * 14.0D * eConf;
                    envWeight = 0.70D;
                }
            }
            double baseDelta = 0.0D;
            double baseWeight = 0.0D;
            if (basePm != null) {
                int bTotal = basePm.successCount() + basePm.failCount();
                if (bTotal >= 2) {
                    double bRate = (double) basePm.successCount() / bTotal;
                    double bConf = Math.min(1.0D, bTotal / 6.0D);
                    baseDelta = (bRate - 0.5D) * 10.0D * bConf;
                    baseWeight = envWeight > 0.0D ? 0.30D : 1.0D;
                }
            }
            if (envWeight + baseWeight > 0.0D) {
                learningDelta = (envDelta * envWeight) + (baseDelta * baseWeight);
            }
        }

        double score = safeScore(
            (importance * W_IMPORTANCE)
                + (urgency * W_URGENCY)
                + (benefit * W_BENEFIT)
                + (ownerRel * W_OWNER_REL)
                - (effectiveRisk * W_RISK)
                - (resourceCost * W_RESOURCE_COST)
                - (travelCost * W_TRAVEL_COST)
                + alternativeDelta
                + progressBonus
                + personalityDelta
                + contextDelta
                + learningDelta
                - failPenalty
                - feasPenalty
        );

        if (!es.lastScoreBreakdowns.containsKey(key) && es.lastScoreBreakdowns.size() >= MAX_SCORE_BREAKDOWNS) {
            trimBoundedMap(es.lastScoreBreakdowns, MAX_SCORE_BREAKDOWNS - 1);
        }
        es.lastScoreBreakdowns.put(key, new DecisionScoreBreakdown(
            key, importance, urgency, effectiveRisk, resourceCost, travelCost, benefit,
            alternativeDelta, progressBonus, personalityDelta, contextDelta, learningDelta, score
        ));

        return new CandidateGoal(
            key, label, kind, targetParam, count, importance, urgency, benefit, effectiveRisk, ownerRel,
            score, feasible, requiresApproval, reason, prereq
        );
    }

    // ---- Situational Reasoning & Predictive Forecasting ----

    public static SituationalContext evaluateSituationalContext(
        ZainEntity zain,
        ServerLevel sl,
        ZainSavedData data,
        PerceptionSnapshot p,
        SelfState s
    ) {
        EntityCognitiveState es = entityState(zain);
        double danger = 0.0D;
        danger += p.visibleReachableHostiles() * 22.0D;
        if (p.nearLavaHazard()) danger += 30.0D;
        if (!s.survival().safeToFight()) danger += 45.0D;
        if (p.world().skyLight() == 0 && p.world().blockLight() <= 4) danger += 15.0D;
        if (s.foodCount() == 0) danger += 25.0D;
        danger = Math.min(100.0D, danger);

        double readiness = 100.0D;
        if (s.foodCount() < 4) readiness -= 28.0D;
        if (s.pickaxeDamaged()) readiness -= 25.0D;
        if (s.armorDefense() < 8) readiness -= 18.0D;
        if (s.bagNearlyFull()) readiness -= 15.0D;
        readiness = Math.max(0.0D, readiness);

        boolean underground = p.world().skyLight() == 0 && s.inOverworld();
        boolean darkNight = !p.world().isDay() && s.inOverworld();
        BlockPos home = data.getHome(s.dimensionId());
        boolean atHome = home != null && zain.blockPosition().distSqr(home) <= 196.0D;
        boolean hasActivePlan = data.getActiveBuildPlan() != null && !data.getActiveBuildPlan().isComplete();

        DecisionHorizon horizon;
        String primaryFocus;
        String note;
        boolean holdPosition = false;

        if (!s.survival().safeToFight() || (p.nearLavaHazard() && s.foodCount() <= 1)) {
            horizon = DecisionHorizon.IMMEDIATE;
            primaryFocus = "stabilize_survival";
            note = "Combined risk high (danger=" + Math.round(danger) + ", ready=" + Math.round(readiness) + ")";
        } else if (underground && (s.foodCount() < 3 || s.pickaxeDamaged()) && p.visibleReachableHostiles() > 0) {
            horizon = DecisionHorizon.IMMEDIATE;
            primaryFocus = "tactical_retreat_resupply";
            note = "Underground with low food/tool wear and live threats — exit or defend first";
        } else if (s.bagNearlyFull()) {
            horizon = DecisionHorizon.SHORT_TERM;
            primaryFocus = "store_surplus";
            note = "Backpack nearly full (" + s.filledSlots() + " slots) — deposit before mining more";
        } else if (darkNight && atHome && readiness >= 70.0D && !hasActivePlan && s.armorDefense() >= 10) {
            horizon = DecisionHorizon.SHORT_TERM;
            primaryFocus = "hold_safe_at_base";
            holdPosition = true;
            note = "Safe at base during night with healthy gear & supplies — holding avoids pointless risk";
        } else if (hasActivePlan || s.bestPickTier() < 3 || s.diamondCount() + s.chestDiamond() < 8) {
            horizon = DecisionHorizon.LONG_TERM;
            primaryFocus = hasActivePlan ? "execute_build_plan" : "gear_and_resource_progression";
            note = "Advancing survival tier & active base project";
        } else {
            horizon = DecisionHorizon.WORLD_LEVEL;
            primaryFocus = "settlement_and_exploration";
            note = "Supplies healthy (ready=" + Math.round(readiness) + ") — ready for settlement/expedition plans";
        }

        String summary = String.format("%s [%s] danger=%.0f ready=%.0f (%s)",
            primaryFocus, horizon.name(), danger, readiness, note);
        SituationalContext ctx = new SituationalContext(summary, primaryFocus, horizon, danger, readiness, holdPosition, note);
        es.lastSituation = ctx;
        return ctx;
    }

    public static List<Prediction> predictRisks(
        ZainEntity zain,
        ServerLevel sl,
        ZainSavedData data,
        PerceptionSnapshot p,
        SelfState s
    ) {
        EntityCognitiveState es = entityState(zain);
        List<Prediction> out = new ArrayList<>();
        long now = sl.getGameTime();
        BlockPos home = data.getHome(s.dimensionId());
        double distHome = home != null ? Math.sqrt(zain.blockPosition().distSqr(home)) : 0.0D;

        if (s.foodCount() <= 4 && distHome > 32.0D) {
            double conf = s.foodCount() == 0 ? 0.95D : 0.72D;
            out.add(new Prediction("food_depletion", "Food may run out before returning home", conf, "gather_food_or_return", now));
        }
        if (s.pickaxeDamaged()) {
            out.add(new Prediction("tool_break", "Pickaxe durability is low — may break mid-task", 0.85D, "craft_or_repair_pickaxe", now));
        }
        if (s.filledSlots() >= 20) {
            double conf = s.filledSlots() >= 24 ? 0.92D : 0.68D;
            out.add(new Prediction("storage_full", "Backpack nearing capacity (" + s.filledSlots() + " slots)", conf, "deposit_to_chest", now));
        }
        long dayTime = sl.getDayTime() % 24000L;
        if (s.inOverworld() && dayTime >= 11000L && dayTime <= 13500L && home != null && distHome > 40.0D) {
            out.add(new Prediction("nightfall_far", "Dusk approaching while " + Math.round(distHome) + "m from base", 0.80D, "return_home_soon", now));
        }
        if (p.nearLavaHazard()) {
            out.add(new Prediction("lava_exposure", "Lava detected nearby — move cautiously", 0.90D, "avoid_lava_edge", now));
        }
        if (p.visibleReachableHostiles() >= 2 && zain.getHealth() < zain.getMaxHealth() * 0.65f) {
            out.add(new Prediction("multi_mob_risk", "Multiple hostiles nearby while below full HP", 0.82D, "shield_and_retreat", now));
        }
        if (out.size() > MAX_PREDICTIONS) {
            out = new ArrayList<>(out.subList(0, MAX_PREDICTIONS));
        }
        es.lastPredictions = List.copyOf(out);
        return es.lastPredictions;
    }

    public static StrategicGoalSpec describeGoal(CandidateGoal g) {
        if (g == null) return null;
        DecisionHorizon h = switch (g.kind()) {
            case EMERGENCY_SURVIVAL, ASSIST_OWNER -> DecisionHorizon.IMMEDIATE;
            case DEPOSIT_STORAGE, GATHER_FOOD, FARM, CRAFT, RETURN_HOME_SAFE, BUILD_SHELTER -> DecisionHorizon.SHORT_TERM;
            case MINE -> DecisionHorizon.LONG_TERM;
            case EXPLORE, PROPOSE_APPROVAL -> DecisionHorizon.WORLD_LEVEL;
            case NONE -> DecisionHorizon.SHORT_TERM;
        };
        double effort = Math.min(100.0D, Math.max(10.0D, g.targetCount() * 6.0D + g.risk() * 0.4D));
        String doneCond = switch (g.kind()) {
            case MINE -> "collect " + g.targetCount() + "x " + g.targetParam();
            case CRAFT -> "craft " + g.targetParam();
            case FARM -> "harvest mature crops";
            case GATHER_FOOD -> "increase edible food stock";
            case DEPOSIT_STORAGE -> "free backpack slots";
            case RETURN_HOME_SAFE -> "reach home safely";
            case BUILD_SHELTER -> "complete real shelter BuildPlan";
            case EXPLORE -> "discover new biome, structure, cave, or exposed ore site";
            case ASSIST_OWNER -> "engage threat protecting owner and confirm safe";
            default -> "verified state improvement";
        };
        String alt = switch (g.kind()) {
            case MINE -> "check base chests or alternate depth/cave";
            case GATHER_FOOD -> "harvest crops/berries or return to food chest";
            case CRAFT -> "retrieve missing materials from chests";
            case BUILD_SHELTER -> "gather missing blocks or seek existing overhead cover";
            case EXPLORE -> "choose unvisited direction or different elevation";
            default -> "re-evaluate after safety check";
        };
        return new StrategicGoalSpec(g.goalKey(), h, effort, doneCond, alt, g.prerequisiteHint());
    }

    public static FailureCategory classifyFailure(String detail) {
        if (detail == null || detail.isBlank()) return FailureCategory.UNKNOWN;
        String d = detail.toLowerCase();
        if (d.contains("unreachable") || d.contains("stuck") || d.contains("no exit") || d.contains("path") || d.contains("route")) {
            return FailureCategory.NAVIGATION;
        }
        if (d.contains("missing") || d.contains("material") || d.contains("no mature") || d.contains("no crops") || d.contains("empty")) {
            return FailureCategory.RESOURCES;
        }
        if (d.contains("pickaxe") || d.contains("tool") || d.contains("durability") || d.contains("table")) {
            return FailureCategory.TOOL;
        }
        if (d.contains("lava") || d.contains("danger") || d.contains("hazard") || d.contains("dark")) {
            return FailureCategory.ENVIRONMENT;
        }
        if (d.contains("combat") || d.contains("damage") || d.contains("mob")) {
            return FailureCategory.COMBAT;
        }
        if (d.contains("no new") || d.contains("no measurable progress")) {
            return FailureCategory.EXECUTION;
        }
        return FailureCategory.UNKNOWN;
    }

    public static void consolidateMemory(UUID entityId, ZainSavedData data, long nowTick) {
        EntityCognitiveState es = entityState(entityId);
        if ((nowTick - es.lastConsolidationTick) < CONSOLIDATION_INTERVAL_TICKS) return;
        es.lastConsolidationTick = nowTick;

        WorldLearningState ws = worldState(data);
        ws.failureCooldownUntil.entrySet().removeIf(e -> nowTick >= e.getValue());
        ws.failureContexts.entrySet().removeIf(e -> !ws.failureCooldownUntil.containsKey(e.getKey()));
        es.observedEntities.entrySet().removeIf(e -> (nowTick - e.getValue().lastSeenTick()) > REMEMBERED_OBS_TICKS);
        es.recentVerifiedSuccesses.entrySet().removeIf(e -> (System.currentTimeMillis() - e.getValue()) > VERIFIED_SUCCESS_TTL_MS);
        trimByMetric(ws.shortTermFailures, MAX_FAILURE_TRACKERS, Comparator.comparingInt(Map.Entry::getValue));
        trimByMetric(ws.failureCooldownUntil, MAX_FAILURE_TRACKERS, Comparator.comparingLong(Map.Entry::getValue));
        trimByMetric(ws.failureContexts, MAX_FAILURE_CONTEXTS, Comparator.comparingLong(e -> e.getValue().gameTime()));
        trimProceduralMethods(ws.proceduralMethods);
        trimBoundedMap(es.lastScoreBreakdowns, MAX_SCORE_BREAKDOWNS);

        if (data != null && !ws.proceduralMethods.isEmpty()) {
            for (ProceduralMethod pm : ws.proceduralMethods.values()) {
                if (pm.failCount() >= 3 && pm.failCount() > pm.successCount()) {
                    ZainDecisionCycle.recordLessonIfEnabled(es.entityId, data,
                        "Strategy '" + pm.taskKey() + "' struggled (" + pm.failCount() + " fails vs "
                            + pm.successCount() + " ok) — prefer alternative approach.");
                }
            }
        }
        flushToSavedData(data);
    }

    public static void consolidateMemory(ZainSavedData data, long nowTick) {
        consolidateMemory(null, data, nowTick);
    }

    private static <V> void trimBoundedMap(Map<String, V> map, int maxSize) {
        if (map.size() <= maxSize) return;
        int toRemove = map.size() - maxSize;
        var it = map.keySet().iterator();
        while (toRemove > 0 && it.hasNext()) {
            it.next();
            it.remove();
            toRemove--;
        }
    }

    private static <V> void trimByMetric(Map<String, V> map, int maxSize, Comparator<Map.Entry<String, V>> evictFirstOrder) {
        if (map.size() <= maxSize) return;
        List<Map.Entry<String, V>> entries = new ArrayList<>(map.entrySet());
        entries.sort(evictFirstOrder);
        int toRemove = entries.size() - maxSize;
        for (int i = 0; i < toRemove; i++) {
            map.remove(entries.get(i).getKey());
        }
    }

    /**
     * Bounds core goalKey entries and biome-specific "env:" entries separately so local biome history
     * never evicts core learned strategy stats, evicting the oldest-used entries first.
     */
    private static void trimProceduralMethods(Map<String, ProceduralMethod> map) {
        if (map.size() <= MAX_PROCEDURAL_METHODS) return;
        List<Map.Entry<String, ProceduralMethod>> coreEntries = new ArrayList<>();
        List<Map.Entry<String, ProceduralMethod>> envEntries = new ArrayList<>();
        for (Map.Entry<String, ProceduralMethod> e : map.entrySet()) {
            if (e.getKey().startsWith("env:")) envEntries.add(e);
            else coreEntries.add(e);
        }
        if (envEntries.size() > MAX_ENV_PROCEDURAL_METHODS) {
            envEntries.sort(Comparator.comparingLong(e -> e.getValue().lastUsedTick()));
            int toRemove = envEntries.size() - MAX_ENV_PROCEDURAL_METHODS;
            for (int i = 0; i < toRemove; i++) map.remove(envEntries.get(i).getKey());
        }
        if (coreEntries.size() > MAX_CORE_PROCEDURAL_METHODS) {
            coreEntries.sort(Comparator.comparingLong(e -> e.getValue().lastUsedTick()));
            int toRemove = coreEntries.size() - MAX_CORE_PROCEDURAL_METHODS;
            for (int i = 0; i < toRemove; i++) map.remove(coreEntries.get(i).getKey());
        }
        trimByMetric(map, MAX_PROCEDURAL_METHODS, Comparator.comparingLong(e -> e.getValue().lastUsedTick()));
    }

    /**
     * Runs one complete per-entity Cognitive Brain think cycle:
     * OBSERVE (cached) -> SELF-AWARENESS -> CONTEXT -> SITUATION -> PREDICT -> STRATEGIC PLAN -> DECIDE -> CONSEQUENCE CHECK -> CONSOLIDATE.
     */
    public static CandidateGoal think(ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner) {
        EntityCognitiveState es = entityState(zain);
        ensureHydrated(data);
        PerceptionSnapshot p = perceive(zain, sl, owner);
        SelfState s = evaluateSelf(zain, sl, data);
        SelfAwarenessSnapshot aw = buildSelfAwareness(zain, sl, data, p, s);
        ContextualModifiers ctxMod = evaluateContext(zain, sl, data, p, s, aw, owner);
        SituationalContext sit = evaluateSituationalContext(zain, sl, data, p, s);
        predictRisks(zain, sl, data, p, s);
        buildStrategicPlan(zain, sl, data, p, s, aw);
        consolidateMemory(zain.getUUID(), data, sl.getGameTime());

        if (sit.shouldHoldPosition()) {
            es.lastChosenGoal = null;
            es.lastCandidates = List.of();
            return null;
        }

        List<CandidateGoal> candidates = generateCandidates(zain, sl, data, p, s, owner);
        es.lastCandidates = List.copyOf(candidates);

        // Predictive consequence evaluation for top candidates (bounded to top 4 to stay fast)
        List<ConsequenceEstimate> estimates = new ArrayList<>();
        int evalCap = Math.min(4, candidates.size());
        for (int i = 0; i < evalCap; i++) {
            estimates.add(evaluateConsequences(zain, sl, data, p, s, aw, candidates.get(i)));
        }
        es.lastConsequences = List.copyOf(estimates);

        // Candidates are pre-sorted by priorityTier desc -> utilityScore desc -> urgency desc -> goalKey asc
        CandidateGoal chosen = null;
        if (!candidates.isEmpty()) {
            CandidateGoal top = candidates.get(0);
            int topTier = priorityTier(top);
            if (topTier >= 2 || (topTier == 1 && top.utilityScore() > MIN_ACTIONABLE_SCORE)) {
                chosen = top;
            }
        }
        // If predictive check flags a critical preparation gap on an ordinary goal, pivot to its mitigation goal when feasible
        if (chosen != null && chosen.kind() != ActionKind.EMERGENCY_SURVIVAL && chosen.kind() != ActionKind.ASSIST_OWNER) {
            ConsequenceEstimate est = null;
            for (ConsequenceEstimate existing : estimates) {
                if (existing.goalKey().equals(chosen.goalKey())) {
                    est = existing;
                    break;
                }
            }
            if (est == null) {
                est = evaluateConsequences(zain, sl, data, p, s, aw, chosen);
            }
            if (!est.mitigationGoalKey().isEmpty() && est.riskScore() >= 55.0D) {
                for (CandidateGoal alt : candidates) {
                    if (alt.goalKey().equals(est.mitigationGoalKey()) && alt.feasible() && alt.kind() != ActionKind.NONE) {
                        rememberShortTerm(zain.getUUID(),
                            "Predictive pivot: " + chosen.goalKey() + " -> " + alt.goalKey()
                                + " (" + String.join(", ", est.warnings()) + ")");
                        chosen = alt;
                        break;
                    }
                }
            }
        }

        es.lastChosenGoal = chosen;
        if (chosen != null) {
            DecisionScoreBreakdown bd = es.lastScoreBreakdowns.get(chosen.goalKey());
            String detail = chosen.label()
                + " [score=" + String.format("%.1f", chosen.utilityScore())
                + ", ctx=" + ctxMod.timeBand() + "/" + ctxMod.weather() + "] — " + chosen.reason()
                + (bd != null ? " | " + bd.toCompactLine() : "");
            ZainDecisionCycle.recordDecision(zain.getUUID(), data, ZainDecisionCycle.Phase.PRIORITIZE, chosen.goalKey(), detail);
        }
        return chosen;
    }

    // ---- A. Self-Awareness Snapshot ----

    public static SelfAwarenessSnapshot buildSelfAwareness(
        ZainEntity zain, ServerLevel sl, ZainSavedData data, PerceptionSnapshot p, SelfState s
    ) {
        EntityCognitiveState es = entityState(zain);
        SimpleContainer inv = zain.getBackpack();
        double pickDur = bestToolDurabilityRatio(zain, "pickaxe");
        double swordDur = bestToolDurabilityRatio(zain, "sword");
        double armorDur = averageArmorDurabilityRatio(zain);
        boolean hasShield = ZainResourcePlanner.hasShield(zain);
        boolean hasBow = ZainInventoryManager.countItem(inv, Items.BOW) > 0
            || zain.getMainHandItem().is(Items.BOW) || zain.getOffhandItem().is(Items.BOW);
        int arrows = ZainInventoryManager.countItem(inv, Items.ARROW);
        int seeds = ZainInventoryManager.countItem(inv, Items.WHEAT_SEEDS)
            + ZainInventoryManager.countItem(inv, Items.CARROT)
            + ZainInventoryManager.countItem(inv, Items.POTATO)
            + ZainInventoryManager.countItem(inv, Items.BEETROOT_SEEDS);
        int obsidian = ZainInventoryManager.countItem(inv, Items.OBSIDIAN);
        boolean hasFlintSteel = ZainInventoryManager.countItem(inv, Items.FLINT_AND_STEEL) > 0;
        boolean hasWaterBucket = ZainInventoryManager.countItem(inv, Items.WATER_BUCKET) > 0;
        boolean hasBoat = ZainInventoryManager.countItem(inv, Items.OAK_BOAT) > 0
            || ZainInventoryManager.countItem(inv, Items.SPRUCE_BOAT) > 0
            || ZainInventoryManager.countItem(inv, Items.BIRCH_BOAT) > 0
            || ZainInventoryManager.countItem(inv, Items.JUNGLE_BOAT) > 0
            || ZainInventoryManager.countItem(inv, Items.ACACIA_BOAT) > 0
            || ZainInventoryManager.countItem(inv, Items.DARK_OAK_BOAT) > 0
            || ZainInventoryManager.countItem(inv, Items.MANGROVE_BOAT) > 0
            || ZainInventoryManager.countItem(inv, Items.CHERRY_BOAT) > 0
            || ZainInventoryManager.countItem(inv, Items.BAMBOO_RAFT) > 0;
        String weather = p.world().isThundering() ? "thunder" : (p.world().isRaining() ? "rain" : "clear");
        boolean isNight = !p.world().isDay() && s.inOverworld();

        List<String> caps = new ArrayList<>();
        if (s.bestPickTier() >= 1) caps.add("mine_stone");
        if (s.canMineIron()) caps.add("mine_iron");
        if (s.canMineDiamond()) caps.add("mine_diamond");
        if (s.bestPickTier() >= 4) caps.add("mine_obsidian");
        if (p.hasNearbyCraftingTable() || ZainResourcePlanner.hasCraftingTableItem(inv)) caps.add("craft_3x3");
        if (p.hasNearbyFurnace() || ZainResourcePlanner.hasFurnaceItem(inv)) caps.add("smelt");
        if (hasShield) caps.add("block_shield");
        if (hasBow && arrows > 0) caps.add("ranged_bow");
        if (obsidian >= 10 && hasFlintSteel) caps.add("nether_portal_ready");
        if (hasWaterBucket) caps.add("water_safety");
        if (hasBoat) caps.add("boat_cross");

        List<String> limits = new ArrayList<>();
        if (zain.getHealth() < zain.getMaxHealth() * 0.5f) limits.add("low_hp");
        if (s.foodCount() < 4) limits.add("low_food");
        if (s.pickaxeDamaged() || (pickDur > 0.0D && pickDur <= 0.20D)) limits.add("low_pick_dur");
        if (!hasShield) limits.add("no_shield");
        if (s.armorDefense() < 10) limits.add("weak_armor");
        if (s.bagNearlyFull()) limits.add("bag_full");
        if (!s.hasHome()) limits.add("no_home");
        if (p.visibleReachableHostiles() > 0) limits.add("hostiles_" + p.visibleReachableHostiles());

        VerificationTarget vt = es.activeVerification;
        String activeProgress = vt != null ? (vt.phase().name() + ": " + vt.progressNote()) : "idle";
        SelfAwarenessSnapshot aw = new SelfAwarenessSnapshot(
            zain.getHealth(), zain.getMaxHealth(), zain.getFoodLevel(),
            pickDur, swordDur, armorDur, s.bestPickTier(), s.armorDefense(),
            hasShield, hasBow, arrows, seeds, obsidian, hasFlintSteel, hasWaterBucket, hasBoat,
            zain.blockPosition().toShortString(), s.dimensionId(), p.world().biomePath(), weather, isNight,
            zain.getCurrentTask() == null ? "idle" : zain.getCurrentTask(),
            activeProgress, p.visibleReachableHostiles(), p.nearLavaHazard(),
            List.copyOf(caps), List.copyOf(limits), sl.getGameTime()
        );
        es.lastSelfAwareness = aw;
        return aw;
    }

    private static double bestToolDurabilityRatio(ZainEntity zain, String kind) {
        double best = 0.0D;
        best = Math.max(best, toolRatioIfMatches(zain.getMainHandItem(), kind));
        best = Math.max(best, toolRatioIfMatches(zain.getOffhandItem(), kind));
        SimpleContainer inv = zain.getBackpack();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            best = Math.max(best, toolRatioIfMatches(inv.getItem(i), kind));
        }
        return best;
    }

    private static double toolRatioIfMatches(ItemStack st, String kind) {
        if (st.isEmpty() || !st.isDamageableItem()) return 0.0D;
        String path = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
        if (!path.contains(kind)) return 0.0D;
        return Math.max(0.0D, (double) (st.getMaxDamage() - st.getDamageValue()) / Math.max(1, st.getMaxDamage()));
    }

    private static double averageArmorDurabilityRatio(ZainEntity zain) {
        double sum = 0.0D;
        int count = 0;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack st = zain.getItemBySlot(slot);
            if (!st.isEmpty() && st.isDamageableItem()) {
                sum += Math.max(0.0D, (double) (st.getMaxDamage() - st.getDamageValue()) / Math.max(1, st.getMaxDamage()));
                count++;
            }
        }
        return count == 0 ? 0.0D : sum / count;
    }

    // ---- H. Contextual Behaviour ----

    public static ContextualModifiers evaluateContext(
        ZainEntity zain, ServerLevel sl, ZainSavedData data,
        PerceptionSnapshot p, SelfState s, SelfAwarenessSnapshot aw, ServerPlayer owner
    ) {
        EntityCognitiveState es = entityState(zain);
        long dayTime = sl.getDayTime() % 24000L;
        String timeBand = !s.inOverworld() ? "dimension"
            : (dayTime < 1500L ? "dawn" : (dayTime < 11000L ? "day" : (dayTime < 13500L ? "dusk" : "night")));
        double exploreDelta = 0.0D;
        double riskDelta = 0.0D;
        double homeReturnBoost = 0.0D;
        double combatBonus = 0.0D;

        if ("night".equals(timeBand)) {
            exploreDelta -= 14.0D;
            riskDelta += 14.0D;
            if (aw.armorDefense() < 12) homeReturnBoost += 16.0D;
        } else if ("dusk".equals(timeBand)) {
            exploreDelta -= 6.0D;
            riskDelta += 6.0D;
            if (!s.hasHome()) homeReturnBoost += 10.0D;
        } else if ("day".equals(timeBand)) {
            exploreDelta += 4.0D;
        }
        if ("thunder".equals(aw.weather())) {
            exploreDelta -= 16.0D;
            riskDelta += 16.0D;
            homeReturnBoost += 14.0D;
        } else if ("rain".equals(aw.weather())) {
            exploreDelta -= 4.0D;
            riskDelta += 4.0D;
        }
        if (s.dimensionId().contains("nether") || s.dimensionId().contains("end")) {
            exploreDelta -= 8.0D;
            riskDelta += 18.0D;
            combatBonus += 10.0D;
        }
        String b = aw.biomeKey();
        if (b.contains("desert") || b.contains("snow") || b.contains("frozen") || b.contains("ocean")) {
            riskDelta += 5.0D;
        } else if (b.contains("plains") || b.contains("forest") || b.contains("meadow")) {
            exploreDelta += 3.0D;
        }
        if (p.visibleReachableHostiles() > 0) {
            riskDelta += p.visibleReachableHostiles() * 8.0D;
            combatBonus += 8.0D;
        }
        if (owner != null && owner.isAlive() && owner.getHealth() < 12.0f) {
            homeReturnBoost += 6.0D;
            combatBonus += 10.0D;
        }
        if (p.hasNearbyChest() && p.hasNearbyFurnace() && s.hasHome()) {
            riskDelta = Math.max(-6.0D, riskDelta - 4.0D);
        }

        String summary = String.format("%s/%s/%s exp=%+.0f risk=%+.0f home=%+.0f",
            timeBand, aw.weather(), b, exploreDelta, riskDelta, homeReturnBoost);
        ContextualModifiers mod = new ContextualModifiers(
            timeBand, aw.weather(), b, s.dimensionId(),
            exploreDelta, riskDelta, homeReturnBoost, combatBonus, summary
        );
        es.lastContext = mod;
        return mod;
    }

    // ---- E. Predictive Reasoning (Uncertainty-Aware Consequence Evaluation) ----

    public static ConsequenceEstimate evaluateConsequences(
        ZainEntity zain, ServerLevel sl, ZainSavedData data,
        PerceptionSnapshot p, SelfState s, SelfAwarenessSnapshot aw, CandidateGoal goal
    ) {
        if (goal == null) {
            return new ConsequenceEstimate("", true, true, true, false, true, 0, 0.5, List.of(), "");
        }
        List<String> warnings = new ArrayList<>();
        String mitigation = "";
        boolean foodOk = true;
        boolean routeOk = true;
        boolean toolsOk = true;
        boolean baseRisk = false;
        boolean gearOk = true;
        double risk = goal.risk();
        double confidence = 0.72D; // Uncertainty-aware — never claims 100% certainty

        if (goal.kind() == ActionKind.MINE) {
            int reqFood = ("diamond".equals(goal.targetParam()) || "obsidian".equals(goal.targetParam())) ? 6
                : ("iron".equals(goal.targetParam()) || "coal".equals(goal.targetParam()) ? 4 : 2);
            if (s.foodCount() < reqFood) {
                foodOk = false;
                risk += 24.0D;
                warnings.add("food reserve " + s.foodCount() + "/" + reqFood + " may run short on mining trip");
                if (mitigation.isEmpty()) mitigation = "food:gather";
            }
            if (aw.pickaxeTier() < 1 || ("iron".equals(goal.targetParam()) && !s.canMineIron())
                || ("diamond".equals(goal.targetParam()) && !s.canMineDiamond())
                || ("obsidian".equals(goal.targetParam()) && aw.pickaxeTier() < 4)) {
                toolsOk = false;
                risk += 35.0D;
                warnings.add("pickaxe tier T" + aw.pickaxeTier() + " unsuitable for " + goal.targetParam());
                if (mitigation.isEmpty() && !goal.prerequisiteHint().isEmpty()) mitigation = goal.prerequisiteHint();
            } else if (aw.pickaxeDurRatio() > 0.0D && aw.pickaxeDurRatio() <= 0.18D) {
                toolsOk = false;
                risk += 25.0D;
                warnings.add("pickaxe near breaking (" + Math.round(aw.pickaxeDurRatio() * 100) + "%)");
                String nextCraft = ZainResourcePlanner.pickNextCraftableUpgrade(zain, data.getGearShareMode());
                if (mitigation.isEmpty() && nextCraft != null) mitigation = "craft:" + nextCraft;
            }
            if (p.nearLavaHazard() || "diamond".equals(goal.targetParam())) {
                risk += p.nearLavaHazard() ? 22.0D : 10.0D;
                confidence = 0.62D;
                if (p.nearLavaHazard()) warnings.add("lava nearby — higher hazard uncertainty");
            }
        }
        if (goal.kind() == ActionKind.BUILD_SHELTER) {
            BlockPos home = data.getHome(s.dimensionId());
            if (home != null && zain.blockPosition().distSqr(home) <= 36.0D && p.hasNearbyChest()) {
                baseRisk = true;
                risk += 18.0D;
                warnings.add("close to existing home/storage — verify clear footprint");
            }
        }
        if (p.isStuck() || (goal.kind() == ActionKind.EXPLORE && p.unreachableHostiles() >= 2)) {
            routeOk = false;
            risk += 18.0D;
            confidence -= 0.12D;
            warnings.add("route may be obstructed or stuck");
        }
        if ((goal.kind() == ActionKind.EXPLORE || "diamond".equals(goal.targetParam()) || !s.inOverworld())
            && (aw.armorDefense() < 10 || zain.getHealth() < zain.getMaxHealth() * 0.65f)) {
            gearOk = false;
            risk += 22.0D;
            warnings.add("equipment/HP weak for risky outing");
            if (mitigation.isEmpty() && s.foodCount() < 4) mitigation = "food:gather";
        }
        if (p.visibleReachableHostiles() >= 2 && !aw.hasShield()) {
            gearOk = false;
            risk += 16.0D;
            warnings.add("no shield against " + p.visibleReachableHostiles() + " nearby hostiles");
        }
        confidence = Math.max(0.35D, Math.min(0.92D, confidence));
        return new ConsequenceEstimate(
            goal.goalKey(), foodOk, routeOk, toolsOk, baseRisk, gearOk,
            Math.min(100.0D, risk), confidence, List.copyOf(warnings), mitigation
        );
    }

    // ---- C. Multi-Step Strategic Planning (Short / Medium / Long-Term Dependencies) ----

    public static List<StrategicPlanNode> buildStrategicPlan(
        ZainEntity zain, ServerLevel sl, ZainSavedData data,
        PerceptionSnapshot p, SelfState s, SelfAwarenessSnapshot aw
    ) {
        EntityCognitiveState es = entityState(zain);
        int minFood = ZainConfig.COMMON.minFoodTarget.get();
        int totalWood = s.woodValue() + (s.chestWood() * 4);
        int totalIron = s.ironCount() + s.chestIron();
        int totalDiamond = s.diamondCount() + s.chestDiamond();
        String activeKey = es.activeVerification != null ? es.activeVerification.goalKey() : "";

        List<StrategicPlanNode> nodes = new ArrayList<>();
        // Short-term nodes
        nodes.add(planNode("st_survive", "survive:safety", "Stabilize HP & hazards",
            StrategicHorizon.SHORT_TERM, List.of(), ActionKind.EMERGENCY_SURVIVAL, "safety", 1,
            s.survival().safeToFight() && zain.getHealth() >= zain.getMaxHealth() * 0.55f, true, activeKey, "survival safe"));
        nodes.add(planNode("st_food", "food:gather", "Maintain food reserve (" + s.foodCount() + "/" + minFood + ")",
            StrategicHorizon.SHORT_TERM, List.of("st_survive"), ActionKind.GATHER_FOOD, "food", Math.max(4, minFood - s.foodCount()),
            s.foodCount() >= minFood, s.survival().safeToFight(), activeKey, "food buffer"));
        nodes.add(planNode("st_storage", "storage:deposit", "Free backpack space (" + s.filledSlots() + "/27)",
            StrategicHorizon.SHORT_TERM, List.of(), ActionKind.DEPOSIT_STORAGE, "surplus", 1,
            !s.bagNearlyFull(), p.hasNearbyChest() || s.woodValue() >= 8, activeKey, "storage capacity"));

        // Medium-term nodes
        nodes.add(planNode("mt_wood", "mine:wood", "Stock wood reserve (" + totalWood + "/16)",
            StrategicHorizon.MEDIUM_TERM, List.of("st_survive"), ActionKind.MINE, "wood", 8,
            totalWood >= 16, true, activeKey, "base & tools wood"));
        nodes.add(planNode("mt_home", "build:night_shelter", "Secure home base & storage",
            StrategicHorizon.MEDIUM_TERM, List.of("mt_wood"), ActionKind.BUILD_SHELTER, "shelter", 1,
            s.hasHome(), totalWood >= 16 || s.cobbleCount() >= 16, activeKey, "night shelter"));
        nodes.add(planNode("mt_iron", "mine:iron", "Reach iron gear tier (iron=" + totalIron + ", T" + aw.pickaxeTier() + ")",
            StrategicHorizon.MEDIUM_TERM, List.of("st_food", "mt_wood"), ActionKind.MINE, "iron", 8,
            aw.pickaxeTier() >= 3 && aw.armorDefense() >= 12, s.canMineIron() && !s.pickaxeDamaged(), activeKey, "iron progression"));
        nodes.add(planNode("mt_farm", "farm:establish_food", "Establish sustainable crops/food",
            StrategicHorizon.MEDIUM_TERM, List.of("st_food"), ActionKind.FARM, "crops", 4,
            s.foodCount() + s.chestFood() >= minFood + 16, p.nearbyMatureCrops() > 0 || aw.seedCount() >= 4, activeKey, "food sustainability"));

        // Long-term nodes
        nodes.add(planNode("lt_diamond", "mine:diamond", "Diamond progression (diamond=" + totalDiamond + ")",
            StrategicHorizon.LONG_TERM, List.of("mt_iron"), ActionKind.MINE, "diamond", 4,
            aw.pickaxeTier() >= 4 && totalDiamond >= 3, s.canMineDiamond() && !s.pickaxeDamaged(), activeKey, "diamond pickaxe"));
        nodes.add(planNode("lt_nether_prep", "prep:nether_ready", "Prepare Nether supplies (obs=" + aw.obsidianCount() + "/10)",
            StrategicHorizon.LONG_TERM, List.of("lt_diamond"), ActionKind.MINE, "obsidian", Math.max(1, 10 - aw.obsidianCount()),
            aw.obsidianCount() >= 10 && aw.hasFlintAndSteel(), aw.pickaxeTier() >= 4 && s.armorDefense() >= 14, activeKey, "Nether readiness"));
        nodes.add(planNode("lt_explore", "explore:scout", "Explore new biomes & landmarks",
            StrategicHorizon.LONG_TERM, List.of("mt_iron", "st_food"), ActionKind.EXPLORE, "scout", 1,
            es.taskDiscoveryCount >= 3, aw.pickaxeTier() >= 3 && aw.armorDefense() >= 12 && !aw.isNight(), activeKey, "world discovery"));

        // Enforce prerequisite dependencies: a node is READY only when every node in dependsOn is DONE
        Set<String> doneNodeIds = new HashSet<>();
        for (StrategicPlanNode n : nodes) {
            if (n.status() == PlanNodeStatus.DONE) {
                doneNodeIds.add(n.nodeId());
            }
        }
        List<StrategicPlanNode> resolved = new ArrayList<>(nodes.size());
        for (StrategicPlanNode n : nodes) {
            if (n.status() == PlanNodeStatus.READY && !n.dependsOn().isEmpty()) {
                boolean depsDone = true;
                for (String depId : n.dependsOn()) {
                    if (!doneNodeIds.contains(depId)) {
                        depsDone = false;
                        break;
                    }
                }
                if (!depsDone) {
                    resolved.add(new StrategicPlanNode(
                        n.nodeId(), n.goalKey(), n.label(), n.horizon(), n.dependsOn(),
                        n.kind(), n.targetParam(), n.targetCount(), PlanNodeStatus.BLOCKED, n.reason()
                    ));
                    continue;
                }
            }
            resolved.add(n);
        }

        if (resolved.size() > MAX_STRATEGIC_NODES) {
            resolved = new ArrayList<>(resolved.subList(0, MAX_STRATEGIC_NODES));
        }
        es.strategicPlan = List.copyOf(resolved);
        return es.strategicPlan;
    }

    private static StrategicPlanNode planNode(
        String id, String goalKey, String label, StrategicHorizon horizon,
        List<String> dependsOn, ActionKind kind, String targetParam, int count,
        boolean done, boolean readyNow, String activeGoalKey, String reason
    ) {
        PlanNodeStatus status;
        if (done) status = PlanNodeStatus.DONE;
        else if (goalKey.equals(activeGoalKey)) status = PlanNodeStatus.ACTIVE;
        else if (readyNow) status = PlanNodeStatus.READY;
        else status = PlanNodeStatus.BLOCKED;
        return new StrategicPlanNode(id, goalKey, label, horizon, dependsOn, kind, targetParam, count, status, reason);
    }

    // ---- F. Experience-Based Learning: Meaningful-Change Check ----

    private static FailureContext captureFailureContext(SelfState s, PerceptionSnapshot p, long nowTick) {
        int pick = s != null ? s.bestPickTier() : 0;
        int foodB = s != null ? s.foodCount() / 4 : 0;
        int armorB = s != null ? s.armorDefense() / 4 : 0;
        int slotB = s != null ? s.filledSlots() / 5 : 0;
        String dim = s != null && s.dimensionId() != null ? s.dimensionId() : "";
        boolean isDay = p == null || p.world().isDay();
        return new FailureContext(pick, foodB, armorB, slotB, dim, isDay, nowTick);
    }

    private static boolean isCoolingDownOrUnchanged(
        WorldLearningState ws, ZainSavedData data, String goalKey, SelfState s, PerceptionSnapshot p, long nowTick
    ) {
        if (!isCoolingDown(data, goalKey, nowTick)) return false;
        FailureContext fc = ws.failureContexts.get(goalKey);
        if (fc == null) return true;
        // Allow retry early ONLY if a meaningful condition genuinely changed
        boolean betterTool = s.bestPickTier() > fc.pickTier();
        boolean moreFood = (s.foodCount() / 4) > fc.foodBucket();
        boolean betterArmor = (s.armorDefense() / 4) > fc.armorBucket();
        boolean freedSpace = (s.filledSlots() / 5) < fc.slotBucket();
        boolean newDim = !s.dimensionId().equals(fc.dimensionId());
        boolean dayReturned = !fc.isDay() && p.world().isDay();
        if (betterTool || moreFood || betterArmor || freedSpace || newDim || dayReturned) {
            ws.failureCooldownUntil.remove(goalKey);
            return false;
        }
        return true;
    }

    // ---- G. Self-Correction Loop ----

    public static SelfCorrectionState diagnoseStallAndCorrect(
        ZainEntity zain, ServerLevel sl, ZainSavedData data,
        String stalledGoalKey, ActionKind stalledKind, String detail, long nowTick
    ) {
        if (zain == null || stalledGoalKey == null || stalledGoalKey.isBlank()) return null;
        EntityCognitiveState es = entityState(zain);
        FailureCategory cause = classifyFailure(detail);
        SelfState s = es.lastSelfState != null ? es.lastSelfState : evaluateSelf(zain, sl, data);
        PerceptionSnapshot p = es.lastPerception;

        String nextCraft = s.pickaxeDamaged()
            ? ZainResourcePlanner.pickNextCraftableUpgrade(zain, data.getGearShareMode())
            : null;
        List<String> altOptions = new ArrayList<>();
        switch (stalledKind) {
            case MINE -> {
                if (nextCraft != null) altOptions.add("craft:" + nextCraft);
                if (s.bagNearlyFull() && p != null && p.hasNearbyChest()) altOptions.add("storage:deposit");
                altOptions.add("explore:scout");
                if (s.hasHome()) altOptions.add("home:night_return");
            }
            case GATHER_FOOD -> {
                if (p != null && p.nearbyMatureCrops() > 0) altOptions.add("farm:crops");
                altOptions.add("explore:scout");
            }
            case FARM -> {
                altOptions.add("food:gather");
                altOptions.add("explore:scout");
            }
            case CRAFT -> {
                altOptions.add("mine:wood");
                altOptions.add("mine:stone");
            }
            case DEPOSIT_STORAGE -> {
                if (s.woodValue() >= 8) altOptions.add("craft:chest");
                altOptions.add("mine:wood");
            }
            case EXPLORE -> {
                if (s.hasHome()) altOptions.add("home:night_return");
                if (s.canMineIron()) altOptions.add("mine:iron");
                altOptions.add("mine:wood");
            }
            default -> {
                altOptions.add("explore:scout");
                if (s.hasHome()) altOptions.add("home:night_return");
            }
        }
        String altKey = null;
        for (String candidate : altOptions) {
            if (!candidate.equals(stalledGoalKey) && !isCoolingDown(data, candidate, nowTick)) {
                altKey = candidate;
                break;
            }
        }
        if (altKey == null) {
            altKey = !altOptions.isEmpty() && !altOptions.get(0).equals(stalledGoalKey)
                ? altOptions.get(0) : "explore:scout";
        }
        if (cause == FailureCategory.NAVIGATION) {
            zain.getNavigation().stop();
        }
        int colonIdx = stalledGoalKey.indexOf(':');
        String targetParam = (colonIdx >= 0 && colonIdx + 1 < stalledGoalKey.length())
            ? stalledGoalKey.substring(colonIdx + 1) : "";
        int metric = countSpecificTarget(zain, stalledKind, targetParam);
        SelfCorrectionState sc = new SelfCorrectionState(
            stalledGoalKey, cause, altKey,
            "stalled (" + (detail == null ? cause.name() : detail) + ") — trying " + altKey,
            nowTick, metric, true
        );
        es.activeCorrection = sc;
        rememberShortTerm(zain.getUUID(), "Self-correct: " + sc.toCompactLine());
        ZainDecisionCycle.recordDecision(zain.getUUID(), data, ZainDecisionCycle.Phase.VERIFY,
            "correct:" + altKey, sc.toCompactLine());
        return sc;
    }

    public static void recordCorrectionOutcome(UUID entityId, ZainSavedData data, String completedGoalKey, boolean succeeded, long nowTick) {
        EntityCognitiveState es = entityState(entityId);
        SelfCorrectionState sc = es.activeCorrection;
        if (sc == null || !sc.active()) return;
        if (sc.alternativeGoalKey().equals(completedGoalKey)) {
            rememberShortTerm(entityId,
                "Self-correction " + (succeeded ? "VERIFIED" : "FAILED") + ": " + sc.stalledGoalKey() + " -> " + completedGoalKey);
            if (data != null && succeeded) {
                ZainDecisionCycle.recordLessonIfEnabled(entityId, data,
                    "Alternative '" + completedGoalKey + "' recovered stalled '" + sc.stalledGoalKey() + "' (" + sc.cause().name() + ").");
            }
            es.activeCorrection = null;
        }
    }

    // ---- Layer J & K: Closed-Loop Per-Entity Task Verification & Persistent Learning ----

    public static int countSpecificTarget(ZainEntity zain, ActionKind kind, String targetParam) {
        SimpleContainer inv = zain.getBackpack();
        String t = targetParam == null ? "" : targetParam.trim().toLowerCase();
        if (kind == ActionKind.FARM || kind == ActionKind.GATHER_FOOD || "food".equals(t) || "crops".equals(t)) {
            return ZainResourcePlanner.countAllFood(inv);
        }
        return switch (t) {
            case "wood", "log", "logs" -> ZainResourcePlanner.countAllWoodValue(inv);
            case "stone", "cobble", "cobblestone" -> ZainResourcePlanner.countCobbleAndStone(inv);
            case "coal", "fuel", "charcoal" -> ZainResourcePlanner.countFuel(inv);
            case "iron" -> ZainResourcePlanner.countIron(inv) + ZainInventoryManager.countItem(inv, Items.RAW_IRON);
            case "gold" -> ZainResourcePlanner.countGold(inv) + ZainInventoryManager.countItem(inv, Items.RAW_GOLD);
            case "diamond" -> ZainResourcePlanner.countDiamond(inv);
            case "redstone" -> ZainResourcePlanner.countRedstone(inv);
            case "lapis" -> ZainResourcePlanner.countLapis(inv);
            case "torch", "torches" -> ZainResourcePlanner.countTorches(inv);
            case "ore" -> ZainResourcePlanner.countRawOres(inv) + ZainResourcePlanner.countIron(inv)
                + ZainResourcePlanner.countGold(inv) + ZainResourcePlanner.countDiamond(inv);
            default -> {
                if (t.isEmpty()) yield ZainInventoryManager.countAllItems(inv);
                int total = 0;
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack st = inv.getItem(i);
                    if (st.isEmpty()) continue;
                    String path = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
                    if (path.equals(t) || path.contains(t)) {
                        total += st.getCount();
                    }
                }
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    ItemStack eq = zain.getItemBySlot(slot);
                    if (eq.isEmpty()) continue;
                    String path = BuiltInRegistries.ITEM.getKey(eq.getItem()).getPath();
                    if (path.equals(t) || path.contains(t)) {
                        total += eq.getCount();
                    }
                }
                yield total;
            }
        };
    }

    public static void beginTaskVerification(
        ZainEntity zain,
        ServerLevel sl,
        ZainSavedData data,
        CandidateGoal goal
    ) {
        if (zain == null || sl == null || goal == null) return;
        ensureHydrated(data);
        EntityCognitiveState es = entityState(zain);
        String dimId = sl.dimension().location().toString();
        BlockPos goalPos = goal.kind() == ActionKind.RETURN_HOME_SAFE ? data.getHome(dimId) : null;
        ServerPlayer owner = zain.getOwnerPlayer();
        float ownerHp = (owner != null && owner.isAlive()) ? owner.getHealth() : 20.0f;
        int startCount = countSpecificTarget(zain, goal.kind(), goal.targetParam());
        int startFilled = ZainInventoryManager.countFilledSlots(zain.getBackpack());
        int startBuilt = data != null ? data.getStructuresBuiltCount() : 0;
        int startResSpots = data != null ? data.getResourceSpots().size() : 0;
        int startLandmarks = data != null ? data.getLandmarks().size() : 0;
        int timeout = switch (goal.kind()) {
            case CRAFT -> 500;
            case DEPOSIT_STORAGE -> 600;
            case RETURN_HOME_SAFE -> 900;
            case EXPLORE -> 1000;
            case ASSIST_OWNER -> 400;
            case BUILD_SHELTER -> 1800;
            default -> 1000;
        };
        if (goal.kind() == ActionKind.ASSIST_OWNER) {
            beginAssistTracking(zain, sl.getGameTime());
        }
        es.activeVerification = new VerificationTarget(
            TASK_SEQ.getAndIncrement(),
            zain.getUUID(),
            goal.goalKey(),
            goal.kind(),
            goal.targetParam(),
            dimId,
            TaskPhase.EXECUTE,
            0,
            DEFAULT_MAX_RETRIES,
            startCount,
            startFilled,
            startBuilt,
            startResSpots,
            startLandmarks,
            es.taskDiscoveryCount,
            es.assistHitsLanded,
            es.assistKills,
            goalPos,
            zain.blockPosition().immutable(),
            ownerHp,
            sl.getGameTime(),
            timeout,
            "started " + goal.goalKey(),
            "",
            goal.utilityScore()
        );
        es.verifyingGoalKey = goal.goalKey();
        es.verifyStartPos = zain.blockPosition().immutable();
        es.verifyStartItems = startCount;
        es.verifyStartTick = sl.getGameTime();
        es.verifyPredictedUtility = goal.utilityScore();
    }

    public static void beginVerification(UUID entityId, String goalKey, BlockPos startPos, int startItems, long gameTime) {
        EntityCognitiveState es = entityState(entityId);
        es.verifyingGoalKey = goalKey == null ? "" : goalKey;
        es.verifyStartPos = startPos == null ? BlockPos.ZERO : startPos.immutable();
        es.verifyStartItems = startItems;
        es.verifyStartTick = gameTime;
        es.activeVerification = null;
        CandidateGoal g = es.lastChosenGoal;
        es.verifyPredictedUtility = (g != null && g.goalKey().equals(es.verifyingGoalKey)) ? g.utilityScore() : 0.0D;
    }

    public static void beginVerification(String goalKey, BlockPos startPos, int startItems, long gameTime) {
        beginVerification(null, goalKey, startPos, startItems, gameTime);
    }

    public static void recordActionOutcome(
        UUID entityId,
        ZainSavedData data,
        String goalKey,
        boolean succeeded,
        String detail,
        long gameTime
    ) {
        if (goalKey == null || goalKey.isBlank()) return;
        EntityCognitiveState es = entityState(entityId);
        WorldLearningState ws = worldState(data);
        FailureCategory cat = succeeded ? FailureCategory.NONE : classifyFailure(detail);
        ProceduralMethod prev = ws.proceduralMethods.get(goalKey);
        int okCount = (prev != null ? prev.successCount() : 0) + (succeeded ? 1 : 0);
        int failCount = (prev != null ? prev.failCount() : 0) + (succeeded ? 0 : 1);
        ws.proceduralMethods.put(goalKey, new ProceduralMethod(goalKey, okCount, failCount, gameTime, detail == null ? "" : detail));

        // Environment-keyed strategy learning (persists in cognitiveMethods without NBT schema changes)
        SelfState curSelf = es.lastSelfState;
        SelfAwarenessSnapshot curAw = es.lastSelfAwareness;
        if (curSelf != null && curAw != null && !curSelf.dimensionId().isEmpty() && !curAw.biomeKey().isEmpty()) {
            String envKey = "env:" + curSelf.dimensionId() + "|" + curAw.biomeKey() + "|" + goalKey;
            ProceduralMethod envPrev = ws.proceduralMethods.get(envKey);
            int eOk = (envPrev != null ? envPrev.successCount() : 0) + (succeeded ? 1 : 0);
            int eFail = (envPrev != null ? envPrev.failCount() : 0) + (succeeded ? 0 : 1);
            ws.proceduralMethods.put(envKey, new ProceduralMethod(envKey, eOk, eFail, gameTime, detail == null ? "" : detail));
        }
        trimProceduralMethods(ws.proceduralMethods);

        synchronized (ws.qualityHistory) {
            if (ws.qualityHistory.size() >= MAX_QUALITY_HISTORY) ws.qualityHistory.pollFirst();
            ws.qualityHistory.addLast(new DecisionQualityRecord(goalKey, es.verifyPredictedUtility, succeeded, cat, gameTime));
        }

        if (succeeded) {
            ws.shortTermFailures.remove(goalKey);
            ws.failureCooldownUntil.remove(goalKey);
            ws.failureContexts.remove(goalKey);
            es.recentVerifiedSuccesses.put(goalKey, System.currentTimeMillis());
            if (es.recentVerifiedSuccesses.size() > MAX_VERIFIED_SUCCESSES) {
                trimByMetric(es.recentVerifiedSuccesses, MAX_VERIFIED_SUCCESSES, Comparator.comparingLong(Map.Entry::getValue));
            }
            es.lastVerifiedOutcome = "OK: " + goalKey + (detail == null || detail.isEmpty() ? "" : " (" + detail + ")");
            rememberShortTerm(es.entityId, "Verified success: " + goalKey + (detail == null || detail.isEmpty() ? "" : " — " + detail));
            ValidatedAiPlan ap = ws.activeAiPlan;
            if (ap != null && goalKey.equals(ap.action() + ":" + ap.target())) {
                ws.activeAiPlan = null;
                if (data != null) data.clearValidatedAiPlan();
            }
        } else {
            es.recentVerifiedSuccesses.remove(goalKey);
            int fails = ws.shortTermFailures.merge(goalKey, 1, Integer::sum);
            long cd = Math.min(6000L, 400L * fails);
            ws.failureCooldownUntil.put(goalKey, gameTime + cd);
            ws.failureContexts.put(goalKey, captureFailureContext(es.lastSelfState, es.lastPerception, gameTime));
            trimByMetric(ws.shortTermFailures, MAX_FAILURE_TRACKERS, Comparator.comparingInt(Map.Entry::getValue));
            trimByMetric(ws.failureCooldownUntil, MAX_FAILURE_TRACKERS, Comparator.comparingLong(Map.Entry::getValue));
            trimByMetric(ws.failureContexts, MAX_FAILURE_CONTEXTS, Comparator.comparingLong(e -> e.getValue().gameTime()));
            es.lastVerifiedOutcome = "FAIL(" + fails + "/" + cat.name() + "): " + goalKey + " (" + detail + ")";
            rememberShortTerm(es.entityId, "Recorded failure [" + cat.name() + "]: " + goalKey + " — " + detail);
            if (data != null && fails >= 2) {
                SelfState s = es.lastSelfState;
                String dimTag = (s != null && s.dimensionId() != null && !s.dimensionId().isBlank())
                    ? "[" + s.dimensionId() + "] "
                    : "";
                ZainDecisionCycle.recordLessonIfEnabled(es.entityId, data,
                    dimTag + "Repeated " + cat.name() + " failure on '" + goalKey + "' (" + detail + ") — switching strategy/route.");
            }
        }
        recordCorrectionOutcome(es.entityId, data, goalKey, succeeded, gameTime);
        flushToSavedData(data);
    }

    public static void recordActionOutcome(
        ZainSavedData data,
        String goalKey,
        boolean succeeded,
        String detail,
        long gameTime
    ) {
        recordActionOutcome(null, data, goalKey, succeeded, detail, gameTime);
    }

    public static boolean wasRecentlyVerifiedSuccess(UUID entityId, String goalKey) {
        if (goalKey == null || goalKey.isBlank()) return false;
        EntityCognitiveState es = entityState(entityId);
        Long ts = es.recentVerifiedSuccesses.get(goalKey);
        if (ts == null) return false;
        if ((System.currentTimeMillis() - ts) > VERIFIED_SUCCESS_TTL_MS) {
            es.recentVerifiedSuccesses.remove(goalKey);
            return false;
        }
        return true;
    }

    public static boolean wasRecentlyVerifiedSuccess(String goalKey) {
        return wasRecentlyVerifiedSuccess(null, goalKey);
    }

    /**
     * Task-specific per-entity verification with real discovery & assist-engagement checks.
     * NEVER credits unrelated inventory pickups, 24-block walking, or unrelated mob disappearance.
     */
    public static void verifyPendingAction(ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner) {
        if (zain == null || sl == null) return;
        EntityCognitiveState es = entityState(zain);
        VerificationTarget vt = es.activeVerification;
        if (vt == null) return;
        if (!zain.getUUID().equals(vt.ownerEntityId())) {
            // Hard isolation guard: never evaluate another entity's task
            return;
        }

        long gameTime = sl.getGameTime();
        long elapsed = gameTime - vt.startTick();
        if (elapsed < 40L) return;

        boolean completed = false;
        boolean cancelledNeutral = false;
        String okDetail = "";
        String unmet = "task condition not met";

        switch (vt.kind()) {
            case MINE, CRAFT, GATHER_FOOD, FARM -> {
                int nowTarget = countSpecificTarget(zain, vt.kind(), vt.targetParam());
                if (nowTarget > vt.startTargetCount()) {
                    completed = true;
                    okDetail = "+" + (nowTarget - vt.startTargetCount()) + "x " + vt.targetParam();
                } else {
                    unmet = "target '" + vt.targetParam() + "' unchanged (" + nowTarget + ")";
                }
            }
            case DEPOSIT_STORAGE -> {
                int nowFilled = ZainInventoryManager.countFilledSlots(zain.getBackpack());
                if (nowFilled < vt.startFilledSlots()) {
                    completed = true;
                    okDetail = "freed " + (vt.startFilledSlots() - nowFilled) + " bag slots";
                } else {
                    unmet = "backpack slots still " + nowFilled + "/" + vt.startFilledSlots();
                }
            }
            case RETURN_HOME_SAFE -> {
                String currentDim = sl.dimension().location().toString();
                if (!currentDim.equals(vt.dimensionId())) {
                    unmet = "still in " + currentDim + " instead of " + vt.dimensionId();
                } else if (vt.targetPos() != null && zain.blockPosition().distSqr(vt.targetPos()) <= 196.0D) {
                    completed = true;
                    okDetail = "reached home base in " + currentDim;
                } else {
                    unmet = "not within 14 blocks of home";
                }
            }
            case BUILD_SHELTER -> {
                boolean countIncreased = data != null && data.getStructuresBuiltCount() > vt.startStructuresBuilt();
                boolean planComplete = data != null && data.getActiveBuildPlan() != null && data.getActiveBuildPlan().isComplete();
                if (countIncreased || planComplete) {
                    completed = true;
                    okDetail = "shelter plan completed with placed blocks";
                } else {
                    unmet = "shelter BuildPlan not yet completed";
                }
            }
            case EXPLORE -> {
                String currentDim = sl.dimension().location().toString();
                if (!currentDim.equals(vt.dimensionId())) {
                    unmet = "changed dimension during explore";
                } else {
                    boolean newDisc = es.taskDiscoveryCount > vt.startDiscoveries();
                    boolean newRes = data != null && data.getResourceSpots().size() > vt.startResourceSpots();
                    boolean newLm = data != null && data.getLandmarks().size() > vt.startLandmarks();
                    if (newDisc || newRes || newLm) {
                        completed = true;
                        okDetail = newDisc
                            ? "discovered " + es.lastDiscoverySummary
                            : (newLm ? "discovered new landmark" : "discovered new exposed resource/cave site");
                    } else {
                        unmet = "no new biome, structure, cave, or exposed ore site discovered";
                    }
                }
            }
            case ASSIST_OWNER -> {
                int hits = es.assistHitsLanded - vt.startAssistHits();
                int kills = es.assistKills - vt.startAssistKills();
                PerceptionSnapshot p = es.lastPerception;
                boolean freshPerception = p != null && (gameTime - p.gameTime()) <= CURRENT_OBS_TICKS;
                if (!freshPerception) {
                    p = perceive(zain, sl, owner);
                }
                boolean threatCleared = p != null && p.visibleReachableHostiles() == 0;
                boolean ownerSafe = owner == null || !owner.isAlive() || owner.getHealth() >= 10.0f;
                if ((hits > 0 || kills > 0) && (threatCleared || kills > 0)) {
                    completed = true;
                    okDetail = "assisted owner (hits=" + hits + ", kills=" + kills + ")";
                } else if (threatCleared && ownerSafe && elapsed >= 100L) {
                    // Threat vanished or owner recovered without Zain landing a hit — close honestly as neutral, never fake success
                    cancelledNeutral = true;
                    okDetail = "owner safe (no combat engagement needed)";
                } else {
                    unmet = "owner still threatened/injured (assist hits=" + hits + ")";
                }
            }
            case EMERGENCY_SURVIVAL -> {
                if (zain.getHealth() > zain.getMaxHealth() * 0.45f && !zain.isOnFire() && !zain.isInLava()) {
                    completed = true;
                    okDetail = "stabilized survival state";
                } else {
                    unmet = "survival hazard still active";
                }
            }
            default -> {
                es.activeVerification = null;
                es.verifyingGoalKey = "";
                return;
            }
        }

        // Guard against stale async callbacks if another verification target superseded this one
        VerificationTarget latest = es.activeVerification;
        if (latest == null || latest.taskSeqId() != vt.taskSeqId()) {
            return;
        }

        if (completed) {
            recordActionOutcome(zain.getUUID(), data, vt.goalKey(), true, okDetail, gameTime);
            es.activeVerification = null;
            es.verifyingGoalKey = "";
            if (vt.kind() == ActionKind.ASSIST_OWNER) {
                es.assistActive = false;
            }
        } else if (cancelledNeutral) {
            es.lastVerifiedOutcome = "CLEARED: " + vt.goalKey() + " (" + okDetail + ")";
            rememberShortTerm(zain.getUUID(), "Task cleared without fake success: " + vt.goalKey() + " — " + okDetail);
            es.activeVerification = null;
            es.verifyingGoalKey = "";
            es.assistActive = false;
        } else if (elapsed >= vt.timeoutTicks()) {
            if (vt.retryCount() < vt.maxRetries() && vt.kind() != ActionKind.EMERGENCY_SURVIVAL && vt.kind() != ActionKind.ASSIST_OWNER) {
                es.activeVerification = vt.nextRetry(gameTime, vt.timeoutTicks(), unmet);
                diagnoseStallAndCorrect(zain, sl, data, vt.goalKey(), vt.kind(), unmet, gameTime);
                rememberShortTerm(zain.getUUID(), "Task retry " + (vt.retryCount() + 1) + "/" + vt.maxRetries() + ": " + vt.goalKey() + " (" + unmet + ")");
            } else {
                recordActionOutcome(zain.getUUID(), data, vt.goalKey(), false, unmet + " after " + (elapsed / 20L) + "s (abandoned)", gameTime);
                es.activeVerification = null;
                es.verifyingGoalKey = "";
                if (vt.kind() == ActionKind.ASSIST_OWNER) {
                    es.assistActive = false;
                }
            }
        } else if (vt.phase() == TaskPhase.EXECUTE && elapsed >= 120L) {
            es.activeVerification = vt.withPhase(TaskPhase.MONITOR, "monitoring (" + (elapsed / 20L) + "s)", null);
        }
    }

    /** Backwards-compatible legacy overload — never credits generic movement or random item growth as task completion. */
    public static void verifyPendingAction(ZainSavedData data, BlockPos nowPos, int nowItems, long gameTime) {
        EntityCognitiveState es = entityState((UUID) null);
        if (es.activeVerification != null || es.verifyingGoalKey.isEmpty()) return;
        long elapsed = gameTime - es.verifyStartTick;
        if (elapsed >= 900L) {
            recordActionOutcome(es.entityId, data, es.verifyingGoalKey, false, "unverified legacy timeout after " + (elapsed / 20L) + "s", gameTime);
            es.verifyingGoalKey = "";
        }
    }

    public static boolean isCoolingDown(ZainSavedData data, String goalKey, long gameTime) {
        if (goalKey == null || goalKey.isBlank()) return false;
        WorldLearningState ws = worldState(data);
        Long until = ws.failureCooldownUntil.get(goalKey);
        if (until == null) return false;
        if (gameTime >= until) {
            ws.failureCooldownUntil.remove(goalKey);
            return false;
        }
        return true;
    }

    public static boolean isCoolingDown(String goalKey, long gameTime) {
        return isCoolingDown(lastSavedData, goalKey, gameTime);
    }

    public static void rememberShortTerm(UUID entityId, String note) {
        if (note == null || note.isBlank()) return;
        EntityCognitiveState es = entityState(entityId);
        synchronized (es.recentEvents) {
            if (es.recentEvents.size() >= MAX_RECENT_EVENTS) es.recentEvents.pollFirst();
            es.recentEvents.addLast(note.length() > 120 ? note.substring(0, 120) : note);
        }
    }

    public static void rememberShortTerm(String note) {
        rememberShortTerm(null, note);
    }

    public static String buildStrategicBrief(UUID entityId, ZainSavedData data) {
        EntityCognitiveState es = entityState(entityId);
        WorldLearningState ws = worldState(data);
        StringBuilder sb = new StringBuilder();
        SituationalContext sit = es.lastSituation;
        if (sit != null) {
            sb.append("Horizon=").append(sit.activeHorizon().name())
                .append(" Focus=").append(sit.primaryFocus())
                .append(" Danger=").append(Math.round(sit.dangerScore()))
                .append(" Ready=").append(Math.round(sit.readinessScore()));
        }
        List<Prediction> preds = es.lastPredictions;
        if (!preds.isEmpty()) {
            sb.append(" | Risk=").append(preds.get(0).toCompactLine());
        }
        int totalQ;
        int okQ = 0;
        synchronized (ws.qualityHistory) {
            totalQ = ws.qualityHistory.size();
            for (DecisionQualityRecord r : ws.qualityHistory) {
                if (r.verifiedSuccess()) okQ++;
            }
        }
        if (totalQ > 0) {
            sb.append(" | Quality=").append(okQ).append("/").append(totalQ);
        }
        return sb.toString();
    }

    public static String buildStrategicBrief() {
        return buildStrategicBrief(null, lastSavedData);
    }

    public static String buildFullIntelligenceReport(UUID entityId, ZainSavedData data) {
        EntityCognitiveState es = entityState(entityId);
        WorldLearningState ws = worldState(data);
        StringBuilder sb = new StringBuilder("=== ZAIN INTELLIGENCE REPORT ===\n");
        if (es.lastSelfAwareness != null) {
            sb.append("Self: ").append(es.lastSelfAwareness.toCompactSummary()).append("\n");
        }
        if (es.lastContext != null) {
            sb.append("Context: ").append(es.lastContext.summary()).append("\n");
        }
        if (data != null) {
            sb.append("Personality: ").append(ZainBrainCore.getEffectiveProfile(data).formatWeightsSummary()).append("\n");
        }
        if (es.lastChosenGoal != null) {
            DecisionScoreBreakdown bd = es.lastScoreBreakdowns.get(es.lastChosenGoal.goalKey());
            sb.append("Decision: ").append(bd != null ? bd.toCompactLine() : es.lastChosenGoal.toCompactSummary()).append("\n");
        }
        if (!es.lastConsequences.isEmpty()) {
            sb.append("Consequence: ").append(es.lastConsequences.get(0).toCompactLine()).append("\n");
        }
        if (!es.strategicPlan.isEmpty()) {
            sb.append("Strategic Plan:");
            int c = 0;
            for (StrategicPlanNode n : es.strategicPlan) {
                if (n.status() == PlanNodeStatus.DONE) continue;
                sb.append(" ").append(n.toShortLine());
                if (++c >= 4) break;
            }
            sb.append("\n");
        }
        if (es.activeCorrection != null && es.activeCorrection.active()) {
            sb.append("SelfCorrect: ").append(es.activeCorrection.toCompactLine()).append("\n");
        }
        sb.append("Learning: methods=").append(ws.proceduralMethods.size())
            .append(" activeCooldowns=").append(ws.failureCooldownUntil.size())
            .append(" lastVerify=").append(es.lastVerifiedOutcome);
        return sb.toString();
    }

    public static String buildCognitiveSummary(UUID entityId, ZainSavedData data) {
        EntityCognitiveState es = entityState(entityId);
        WorldLearningState ws = worldState(data);
        StringBuilder sb = new StringBuilder();
        PerceptionSnapshot p = es.lastPerception;
        CandidateGoal g = es.lastChosenGoal;
        ActionLease l = es.activeLease;
        SituationalContext sit = es.lastSituation;
        VerificationTarget vt = es.activeVerification;
        sb.append("Cognitive 5.0");
        if (es.lastSelfAwareness != null) sb.append(" | Self: ").append(es.lastSelfAwareness.toCompactSummary());
        if (es.lastContext != null) sb.append(" | Ctx: ").append(es.lastContext.summary());
        if (sit != null) sb.append(" | Sit: ").append(sit.primaryFocus()).append("[").append(sit.activeHorizon().name()).append("]");
        if (p != null) sb.append(" | Percept: ").append(p.toCompactSummary());
        if (!es.observedEntities.isEmpty()) sb.append(" | ObsMem: ").append(es.observedEntities.size());
        if (!ws.proceduralMethods.isEmpty()) sb.append(" | Methods: ").append(ws.proceduralMethods.size());
        if (!es.lastPredictions.isEmpty()) sb.append(" | Pred: ").append(es.lastPredictions.get(0).toCompactLine());
        if (!es.lastConsequences.isEmpty() && es.lastConsequences.get(0).hasConcern()) {
            sb.append(" | Conseq: ").append(es.lastConsequences.get(0).toCompactLine());
        }
        if (g != null) sb.append(" | TopDecision: ").append(g.toCompactSummary());
        if (es.activeCorrection != null && es.activeCorrection.active()) {
            sb.append(" | SelfCorrect: ").append(es.activeCorrection.toCompactLine());
        }
        if (l != null) sb.append(" | Lease: ").append(l.ownerModule()).append("(P").append(l.priority()).append(")");
        if (vt != null) sb.append(" | Task[").append(vt.phase().name()).append("]: ").append(vt.goalKey());
        sb.append(" | Verify: ").append(es.lastVerifiedOutcome);
        return sb.toString();
    }

    public record DebugMemorySummary(String line1, String line2) {}

    /**
     * Compact, thread-safe snapshot of Zain's live cognitive & procedural memory state for the debug overlay.
     */
    public static DebugMemorySummary buildDebugMemorySummary(UUID entityId, ZainSavedData data) {
        EntityCognitiveState es = entityState(entityId);
        WorldLearningState ws = worldState(data);
        int totalMethods = ws.proceduralMethods.size();
        int envMethods = 0;
        for (String k : ws.proceduralMethods.keySet()) {
            if (k != null && k.startsWith("env:")) envMethods++;
        }
        int coreMethods = Math.max(0, totalMethods - envMethods);
        int failTrackers = ws.shortTermFailures.size();
        int cooldowns = ws.failureCooldownUntil.size();
        int obsEntities = es.observedEntities.size();
        int seenBiomes;
        synchronized (es.seenBiomes) {
            seenBiomes = es.seenBiomes.size();
        }
        int verifiedCount = es.recentVerifiedSuccesses.size();
        int waypoints = data != null ? data.getWaypoints().size() : 0;
        int hazards = data != null ? data.getDangerSpots().size() : 0;
        int boardTasks = data != null ? data.getBrainTasks().size() : 0;
        VerificationTarget vt = es.activeVerification;
        String verifyStr = vt != null ? (vt.phase().name() + ":" + vt.goalKey()) : "idle";
        String outcome = (es.lastVerifiedOutcome == null || es.lastVerifiedOutcome.isBlank())
            ? "Ready" : es.lastVerifiedOutcome;

        String line1 = "Methods:" + coreMethods + "+" + envMethods + "env"
            + " | Fails:" + failTrackers
            + " | CD:" + cooldowns
            + " | Obs:" + obsEntities
            + " | Biomes:" + seenBiomes;
        String line2 = "Verified:" + verifiedCount
            + " | WP:" + waypoints
            + " | Haz:" + hazards
            + " | Board:" + boardTasks
            + " | Vrf:" + verifyStr
            + " (" + outcome + ")";
        return new DebugMemorySummary(line1, line2);
    }

    public static String buildCognitiveSummary() {
        return buildCognitiveSummary(null, lastSavedData);
    }
}
