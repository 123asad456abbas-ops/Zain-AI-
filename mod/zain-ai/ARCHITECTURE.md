# Zain AI — Single Unified Brain Engine Architecture

**Target**: Minecraft Forge 1.20.1 · Java 17 · Author: `TracerGaming`

## 1. Authoritative Single-Entry Pipeline

```text
+-------------------------------------------------------------------------+
|                  ENTRY POINTS (NO DIRECT EXECUTION)                     |
|   ZainAutonomousBrainGoal  (thin Goal lifecycle adapter + auth token)   |
|   Owner Commands & Chat    (/zain brain pause|resume, /zain resume,     |
|                             PAUSE_AUTONOMY, RESUME_AUTONOMY, modes)     |
|   ZainIndependentPlanner   (PlanProposal validator & proposer only)     |
+------------------------------------+------------------------------------+
                                     |
                                     v
+=========================================================================+
|                    ZainUnifiedBrainEngine  (ONE BRAIN)                  |
|   Per-Entity BrainContext (UUID-keyed, serverKey+dim, cap <= 32)        |
|   - activeTask : UnifiedTask  (unique seqId, authToken, timeoutTicks)   |
|   - activeAuth : TaskAuthorization (single execution & nav lease owner) |
|   - taskQueue  : Deque<UnifiedTask> (cap <= 12, priority-aware overflow)|
|   - rejectedExecutions, droppedLowPriorityTasks, interruptedTasks       |
|                                                                         |
|   11-STAGE DECISION PIPELINE:                                           |
|     1. WORLD_OBSERVATION   -> pause, mode, owner commands, dimension    |
|     2. PERCEPTION          -> verify pending + live world/self snapshot |
|     3. SITUATION_ANALYSIS  -> routine hint + teamwork + BrainCore sync  |
|     4. MEMORY_RETRIEVAL    -> entity cooldowns, failures, homes, hazards|
|     5. GOAL_EVALUATION     -> unified utility scoring + lease check     |
|     6. PLAN_GENERATION     -> validated PlanProposal -> taskQueue       |
|     7. PRIORITY_SELECTION  -> single arbiter (P100 > P90 > P75 > P65 >  |
|                               P50 > P30, anti-thrashing stability guard)|
|     8. TASK_AUTHORIZATION  -> issues TaskAuthorization token & nav lock |
|     9. TASK_EXECUTION      -> central controller -> specialist module   |
|    10. RESULT_VERIFICATION -> strict task-specific checks + retry cap   |
|    11. MEMORY_UPDATE       -> decision trace, outcomes, ZainSavedData   |
+------+-------------+-------------+-------------+-------------+----------+
       |             |             |             |             |
       v             v             v             v             v
+-------------+ +---------+ +-------------+ +---------+ +----------------+
| ZainCog-    | | Zain    | | ZainIndep-  | | Zain    | | ZainDecision   |
| nitiveEng.  | | Brain   | | endentPlan- | | Routine | | Cycle          |
| (Perception,| | Core    | | ner         | | Sched.  | | (Explain/Audit |
| Scoring,    | | (Memory,| | (Pure Plan  | | (Advi-  | | Trace Service) |
| Internal    | | Journal,| | Proposal +  | | sory    | |                |
| Leases,     | | Task    | | Async       | | Context | |                |
| Verify)     | | Board)  | | Gemini Note)| | Scorer) | |                |
+-------------+ +---------+ +-------------+ +---------+ +----------------+
       |
       v (authorized execution & navigation only — calls back into Engine)
+-------------------------------------------------------------------------+
|         SPECIALIST EXECUTION GOALS (14/14 migrated to Engine)           |
|  Survival (P100) · VerticalEscape (P90) · Combat (P75+) · AreaWork (68) |
|  Build · Mining · Craft · SmeltAndStore · Enchant · Farm · FoodGather   |
|  Explore (discovery-verified) · FollowPlayer (nav-arbitrated) · Daily   |
+-------------------------------------------------------------------------+
```

## 2. Central Task Authorization & Movement Arbitration

Every specialist goal requests, verifies, and releases authorization through `ZainUnifiedBrainEngine` instead of calling `ZainCognitiveEngine` directly:

- `authorizeExecution(entityId, moduleName, priority, taskKey, targetLabel, expectedOutcome, nowTick, timeoutTicks)` — grants or renews a single `TaskAuthorization` token; rejects lower-priority modules (`rejectedExecutions++`) and preempts lower-priority owners cleanly.
- `isAuthorizedFor(entityId, moduleName, priority, nowTick)` — checks active `TaskAuthorization` + underlying lease mirror.
- `isNavigationAuthorized(entityId, moduleName, priority, nowTick)` — central movement arbitration check preventing competing navigation overrides.
- `releaseExecution(entityId, moduleName, nowTick, reason)` — clears `activeAuth` and underlying lease in lockstep.
- `onBrainGoalStopped(entityId, nowTick, reason)` — called when Minecraft's `GoalSelector` stops `ZainAutonomousBrainGoal`.

## 3. Priority Hierarchy & Queue Overflow Policy

| Band | Constant | Examples |
| ---: | --- | --- |
| **100** | `PRIO_EMERGENCY_SURVIVAL` | Fire, lava, drowning, critical HP (`< 35%`), pit escape |
| **90** | `PRIO_OWNER_COMMAND` | Pause/resume, `STAY`, `COMPANION`, `RETURN_TO_PLAYER`, `submitOwnerCommand(...)` |
| **75** | `PRIO_OWNER_ASSIST` | Owner low HP (`< 8–10`) or live reachable combat danger |
| **65** | `PRIO_ACTIVE_OWNER_TASK` | Approved `BuildPlan`, explicit owner `MINE` / `CRAFT` / `FARM` / `BUILD` |
| **50** | `PRIO_AUTONOMOUS_SURVIVAL` | Food, tools, storage, night shelter, fuel, upgrades, progression mining |
| **30** | `PRIO_ROUTINE_EXPLORE` | Routine crop care, scouting, discovery exploration |

Queue overflow policy (`MAX_TASK_QUEUE = 12`):
- Deduplicates matching `goalKey` entries before inserting.
- When full, evicts the lowest-priority queued task if the incoming task has higher priority **or** is `EMERGENCY_SURVIVAL` / `OWNER_COMMAND` — high-priority owner commands and survival tasks are never silently dropped.

## 4. Old vs. New Architecture Comparison

| Area | Before | After |
| --- | --- | --- |
| Goal adapter (`ZainAutonomousBrainGoal`) | Held imperative selection logic and bypassed lifecycle cleanup | Thin adapter: runs `runCycle(...)`, tracks `lastAuthToken`, reports `onBrainGoalStopped(...)` |
| Planner (`ZainIndependentPlanner`) | Executed tasks via `executeNextStep` and directly mutated `ZainState` | Produces validated `PlanProposal` objects submitted to `submitPlannerProposal(...)`; mode changes route through `handleOwnerModeChange(...)` |
| Authorization & movement | 14 goals directly called `ZainCognitiveEngine.*ActionLease*` | All 14 specialist goals call `ZainUnifiedBrainEngine.authorizeExecution / isAuthorizedFor / isNavigationAuthorized / releaseExecution` |
| Pause / Resume | Commands and chat packets directly toggled `data.setAutonomyPaused(...)` | Route through `ZainUnifiedBrainEngine.handleOwnerPause(...)` / `handleOwnerResume(...)` to interrupt active task & navigation |
| Respawn recovery | Only cleared `pendingRespawn` flag and set `FOLLOW` | Calls `ZainUnifiedBrainEngine.onEntityRespawn(...)` to hydrate memory and revalidate paused `BuildPlan` |

## 5. Gemini Integration Safety Rules
- Calls remain **strictly asynchronous** inside `ZainIndependentPlanner.maybeRefreshAiStrategicNote(...)` (5-minute cooldown, never blocks server tick).
- All proposals pass through `ZainCognitiveEngine.validateAiPlanProposal(...)` and `ZainIndependentPlanner.proposeNextStep(...)` before entering `submitPlannerProposal(...)`.
- Local deterministic logic always handles emergencies and works cleanly with no API key.

## 6. Direct Execution Paths Removed / Migrated
- Removed `ZainUnifiedBrainEngine.executeIndependentStepThroughBrain(...)` (replaced by `submitPlannerProposal(...)`).
- Migrated all 14 specialist goals (`ZainAreaWorkGoal`, `ZainBuildGoal`, `ZainCombatGoal`, `ZainCraftGoal`, `ZainDailyRoutineGoal`, `ZainEnchantGoal`, `ZainExploreGoal`, `ZainFarmGoal`, `ZainFollowPlayerGoal`, `ZainFoodGatherGoal`, `ZainMiningGoal`, `ZainSmeltAndStoreGoal`, `ZainSurviveGoal`, `ZainVerticalEscapeGoal`) from direct `ZainCognitiveEngine` lease calls to `ZainUnifiedBrainEngine`.
- Migrated `ZainCommands` (`/zain brain pause`, `/zain brain resume`, `/zain resume`) and `C2SZainChatPacket` (`PAUSE_AUTONOMY`, `RESUME_AUTONOMY`) to `ZainUnifiedBrainEngine.handleOwnerPause` / `handleOwnerResume`.
- Migrated `ZainIndependentPlanner.stopIndependentMode(...)` to `ZainUnifiedBrainEngine.handleOwnerModeChange(...)`.
- Wired `ZainLifecycleEvents` respawn handler to `ZainUnifiedBrainEngine.onEntityRespawn(...)`.

## 7. Advanced Intelligence Expansion (Inside Single Unified Brain)
All additions live inside `ZainCognitiveEngine`, `ZainUnifiedBrainEngine`, and `ZainPersonality` — zero additional independent brains:
- **Self-Awareness (`SelfAwarenessSnapshot`)**: tracks HP, hunger, pickaxe/sword/armor durability ratios, shield/bow/arrows/seeds/obsidian/flint&steel/water bucket/boat, location/biome/dimension/weather/day-night, active task progress, explicit capabilities, and limitations.
- **Autonomous Goal Generation**: need-driven goals including `farm:establish_food`, `storage:organize`, `base:improve_shelter`, `build:night_shelter`, `prep:nether_ready` (prepares items only — never enters Nether unapproved), durability-aware tool upgrades, and contextual exploration.
- **Multi-Step Strategic Planning (`StrategicPlanNode`)**: bounded (`<= 12`) `SHORT_TERM`, `MEDIUM_TERM`, and `LONG_TERM` dependency graph re-evaluated every cycle (`BLOCKED` / `READY` / `ACTIVE` / `DONE`).
- **8-Factor Decision Scoring (`DecisionScoreBreakdown`)**: scores importance, urgency, risk, resource cost, travel cost, expected benefit, alternative availability, and current task progress — plus bounded personality weights, contextual modifiers, and environment-keyed learning (disabled for emergencies and owner commands).
- **Predictive Reasoning (`ConsequenceEstimate`)**: uncertainty-aware pre-action checks (`confidence` 0.35–0.92) for trip food reserve, route accessibility, tool durability/tier, base footprint interference, and equipment suitability; can pivot risky ordinary goals to feasible mitigation goals.
- **Experience-Based Learning**: persists environment-keyed strategy records (`env:<dim>|<biome>|<goalKey>`) inside existing `ZainSavedData` `cognitiveMethods`, plus `FailureContext` checks so failed approaches aren't repeated without meaningful condition change.
- **Self-Correction (`SelfCorrectionState`)**: detects stalled retries in `verifyPendingAction`, classifies cause, selects an alternative goal, pivots inside `ZainUnifiedBrainEngine.runCycle`, and verifies recovery outcome.
- **Contextual Behaviour & Personality (`ContextualModifiers`, `BehaviourWeights`)**: adapts to time of day, weather, biome, dimension, nearby mobs, owner status, gear, and base state; `/zain personality` displays profile weights and `/zain brain report` prints the full live intelligence summary.
- **Performance**: cached perception (`PERCEPTION_CACHE_TICKS = 15` when stationary and safe, invalidated immediately on hazard/damage/dimension change), bounded maps/lists throughout, async-only Gemini calls.

## 8. Persistent World Historian & Continuity System (`ZainWorldChronicle`)
Stored inside `ZainSavedData` under the backward-compatible `"WorldChronicle"` NBT sub-tag — purely a persistent historian/verification/query service (never a second decision-making brain):
- **Layer 1 (`WorldIdentity`)**: owner name, preferred language, edition/version (`Forge 1.20.1`), game mode, difficulty, world name, seed, building style, strategy notes, and restrictions (auto-initialized once on first join where `"unknown"`).
- **Layer 2 (`MilestoneEntry`, cap 400)**: append-only chronological ledger from Day 1 with verification tags (`CONFIRMED`, `UNCONFIRMED`, `ESTIMATED`, `UNKNOWN`, `OUTDATED`, `COMPLETED`). Compression archives only oldest non-Day-1 `NOTE`/`INVENTORY` rows so Day 1, combat/death milestones, and major builds are never dropped.
- **Layer 3 (`SpatialRecord`, cap 128)**: 16 location categories with exact `X, Y, Z` or `"unknown"` and strict dimension isolation (`overworld`/`nether`/`end`).
- **Layer 4 (`StorageRecord`, cap 64)**: 12 storage categories tracking chest coordinates and explicit quantity verification status.
- **Layer 5 (`ProjectRecord`, `DeathHistoryEntry`, `SessionSnapshot`)**: tracks active/completed/paused projects (cap 64), permanent append-only owner and companion death/recovery history (cap 100), and session-start/end continuity snapshots (cap 32).
- **`[MEM_UPDATE]` Protocol & Anti-Hallucination**:
  - `ZainPersonality.buildSystemInstruction(...)` enforces truth-first historian rules (never invent history, coordinates, chest contents, or completed builds) and defines the structured `[MEM_UPDATE]...[/MEM_UPDATE]` block format.
  - `C2SZainChatPacket` checks `ZainWorldChronicle.tryAnswerHistoryQuery(...)` locally first (online & offline), returning `MISSING_MEMORY_REPLY` when unrecorded; injects `buildPromptContextBlock()` into `brainKnowledge`; and parses/strips `[MEM_UPDATE]` blocks from Gemini replies via `parseAndApplyMemUpdates(...)` while rejecting hypothetical/suggested summaries.
  - Commands: `/zain chronicle [ledger|spatial|storage|projects|deaths|identity|session start|session end|log <type> <summary>]` and enriched `/zain history`.


