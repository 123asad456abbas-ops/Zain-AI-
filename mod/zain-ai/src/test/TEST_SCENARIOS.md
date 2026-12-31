# Zain AI (Forge 1.20.1) — Repeatable 1000-Day Survival Test Scenarios

> **Honesty Note**: This container does **not** have JDK 17, Gradle, or a live Minecraft 1.20.1 Forge runtime.
> Run `gradle build --no-daemon` (or push to GitHub Actions `.github/workflows/build-mod.yml`) to produce the `.jar`,
> install it in Forge 1.20.1, and execute each scenario below in a Survival world.

## Pre-Check
1. Launch a fresh **Survival** world with the compiled `zain-ai-*.jar`.
2. Confirm no crash in integrated server tick for at least 3–5 minutes.
3. Confirm `/zain config` prints all expected defaults (`StrictBuild:true`, `SmallBridges:true`, `BossPerm:true`, `Day1000Report:true`).

## Scenario 1: Player-Style Auto-Join & No Duplicate Entities
- **Steps**: Enter world, wait 2–3 seconds. Save & quit, rejoin.
- **Expected**:
  - `[Zain] Zain joined the world.` appears once with particle burst, sound, and wave emote.
  - Only **1** `ZainEntity` exists after rejoin or dimension change.

## Scenario 2: Integrated Server Tick Stability (Previous Crash Regression)
- **Steps**: Let the world run with Zain active for 5+ minutes; trigger login/logout in LAN or rejoin.
- **Expected**: Zero `UnsupportedOperationException` at `ZainLifecycleEvents.onServerTick` or `ConcurrentModificationException`.

## Scenario 3: Behaviour Modes & Command Priority
- **Steps**:
  1. Run `/zain mode companion` -> confirm Zain stays close, defends you, does not wander on campaign errands.
  2. Run `/zain mode autonomous` -> confirm autonomous survival & campaign goals resume.
  3. Run `/zain mode team` -> confirm Team Adventure cooperation.
  4. Send `/zain pause` during any mining/gathering task.
- **Expected**: Player command immediately overrides autonomous tasks.

## Scenario 4: End-to-End Gather & Deliver (`bring me 20 oak logs`)
- **Steps**: Stand near oak trees with empty Zain backpack. Type `bring me 20 oak logs` (or `/zain deliver oak_log 20`).
- **Expected**:
  - Zain checks bag first (`0/20`), calculates missing (`20`), physically chops real oak logs, collects drops, returns to player, transfers exact real items, and reports exact transferred count (or explains shortfall if fewer trees exist).

## Scenario 5: Swimming, Resurfacing & Boat Crossing
- **Steps**: Cross a river and a wide ocean (> 8 blocks wide). First without a boat in Zain's bag, then with 1 real oak boat placed in Zain's bag (`Shift+Right-Click`).
- **Expected**:
  - Without boat: Zain swims, resurfaces when air drops below 180, never drowns silently.
  - With boat: Zain consumes 1 real boat from bag to cross wide water (zero free boats).

## Scenario 6: Safe Small Bridge vs. Permission-Gated Large Build
- **Steps**:
  1. Lead Zain across a 3–5 block gap/ravine with cobblestone in his backpack.
  2. Request `/zain build bridge` or `/zain build castle` or `/zain build portal`.
- **Expected**:
  - Small gap uses real backpack blocks without destroying chests/beds/portals/block entities.
  - Large builds (`castle`, `wall`, `portal`) stay unapproved until `/zain approve` or `/zain plan approve`.

## Scenario 7: Death & Inventory Persistence / Recovery (Zero Duplication)
- **Steps**:
  1. Place identifiable items in Zain's bag. Test once with `keepInventoryOnDeath = false`, then once with `true`.
  2. Run `/zain recovery` after Zain dies and respawns.
- **Expected**:
  - With `false`: real items drop ONCE, exact coords + dimension recorded and announced on respawn; cleared when revisited or `/zain recovery clear`.
  - With `true`: zero ground drops; exact items restored once on respawn (zero duplication).

## Scenario 8: 1000-Day Campaign & Day-1000 Report
- **Steps**:
  1. Run `/zain campaign` and `/zain report`.
  2. In a test copy world, run `/time add 24000000` (advances to Day 1001) and wait 10 seconds.
- **Expected**:
  - Stage matches actual world day; Boss kills show `0` until genuinely defeated.
  - Day-1000 report fires once automatically on Day 1000+.

## Scenario 9: Boss Readiness Check, Permission Gate & Real Kill Tracking
- **Steps**:
  1. Run `/zain boss dragon` with weak gear -> confirm `NOT ready` list of missing items.
  2. Equip diamond gear, bow, 32+ arrows, 12+ food, 1+ golden apple, shield. Run `/zain boss dragon`.
  3. Confirm permission prompt appears; run `/zain approve` (or `/zain deny`).
  4. Fight Dragon / Wither in the real dimension.
- **Expected**:
  - Zain shoots nearby `EndCrystal` entities with bow during Dragon fight when arrows exist.
  - Verified kill count increments ONLY upon actual `LivingDeathEvent`.

## Scenario 10: Low-End Performance & Offline Fallback
- **Steps**: Run without `GEMINI_API_KEY` set on low-end hardware (or tight render distance).
- **Expected**: Offline command parser still handles `follow`, `stay`, `bring me 20 oak logs`, `companion mode`, `pause`, `approve`, `deny`; zero server tick freezes.

## Scenario 11: Unified Brain Dispatch & Zero Competing Leases
- **Steps**:
  1. Enable Autonomous Mode with low food, a full backpack, and an active Mining task.
  2. Trigger a direct emergency (lava/fire or low air) while mining or building.
- **Expected**:
  - `ZainSurviveGoal` acquires `"survive"` (P100); `ZainCombatGoal`, `ZainFollowPlayerGoal`, `ZainCraftGoal`, `ZainAreaWorkGoal`, and `ZainAutonomousBrainGoal` yield until hazards clear.
  - `RETURN_TO_PLAYER` and direct owner commands always override autonomous leases in `ZainFollowPlayerGoal`.

## Scenario 12: Independent Planner — All 7 ActionKinds & Honest Completion
- **Steps**:
  1. Switch to Independent Mode with a full backpack and **no owner nearby** (or near a base chest).
  2. Block one queued step (e.g., remove crafting table / make crop unreachable) so it enters cooldown.
  3. Trigger dusk with wood/stone available and no home saved.
- **Expected**:
  - `STORE` deposits into a real nearby chest even when `owner == null` (or crafts a chest with `wood >= 8`), verified by freed backpack slots.
  - Cooling-down steps are skipped rather than looped; if all steps cool down, `WAIT` runs cleanly without falsely incrementing completed steps.
  - `SHELTER` acquires a lease and verifies against `BuildPlan.isComplete()` / `structuresBuiltCount`, never faking completion when no safe flat origin exists.

## Scenario 13: Owner Assistance — Reachable Threats Only
- **Steps**:
  1. Place a hostile mob behind a solid thick wall near the owner, then spawn an open-line-of-sight hostile near the owner while owner HP < 10.
  2. Defeat the open hostile and heal the owner above 10 HP.
- **Expected**:
  - Zain does **not** lock onto or endlessly attack the wall-blocked unreachable mob.
  - Zain targets the reachable threat via `ZainCombatGoal` and clears the assist lease once threats are gone and the owner is safe.

## Scenario 14: Strict Task-Specific Verification (Craft Staging vs. Collection & Farm Replanting)
- **Steps**:
  1. Order a 3x3 recipe requiring a Crafting Table (e.g., shield or iron pickaxe). Observe status when Zain stages the craft on the table and walks away.
  2. Wait until ready so Zain returns and collects the output.
  3. Run a Farm harvest on mature wheat with seeds in Zain's bag.
- **Expected**:
  - Staging at a Crafting Table logs a short-term note only — verified `craft:` success is recorded **only** when the finished item is actually added to Zain's backpack in `collectAllReadyJobsAtTable(...)`.
  - Unrelated item pickups or random walking never verify mining/crafting/farming tasks in `ZainDecisionCycle` or `ZainCognitiveEngine`.
  - `ZainFarmGoal` records both harvested and replanted counts.

## Scenario 15: Unreachable Crop & Combat Cooldown Recovery
- **Steps**:
  1. Fence off a mature crop with no gate and start farming.
  2. Trigger multiple unreachable mobs behind glass/walls in sequence.
- **Expected**:
  - `ZainFarmGoal` abandons the unreachable crop after 140 ticks, logs a `navigation:` failure, stops walking, and returns to `FOLLOW`.
  - `ZainCombatGoal` prunes expired cooldown entries instead of wiping active cooldowns when the map exceeds 64 entries.

## Scenario 16: Per-World Persistence & Dimension Isolation
- **Steps**:
  1. Record repeated failures on a task in World A (Overworld), then switch to the Nether and back.
  2. Exit World A and load a fresh World B.
- **Expected**:
  - `RETURN_HOME_SAFE` and `EXPLORE` verifications enforce matching dimension IDs.
  - Failure lessons carry dimension context, and `ZainCognitiveEngine.resetSessionState()` clears `ZainDecisionCycle` and `RECENT_VERIFIED_SUCCESSES` so World A state never leaks into World B.

## Scenario 17: Multi-Entity Isolation (Two Zain Entities)
- **Steps**:
  1. Spawn two distinct `ZainEntity` instances (A and B) in the same world with different UUIDs.
  2. Start `MINE` (`iron`) on Zain A and `EXPLORE` or `FARM` on Zain B simultaneously.
  3. Trigger a higher-priority `survive` emergency lease on Zain A only.
- **Expected**:
  - `ENTITY_STATES` and `ZainDecisionCycle.STATES` keep separate `ActionLease`, `VerificationTarget`, `taskSeqId`, `lastPerception`, `lastChosenGoal`, and `seenBiomes` per UUID.
  - Zain A's `survive` lease never pauses or overwrites Zain B's goal or verification.
  - Completing Zain A's `mine:iron` never records verified success for Zain B.

## Scenario 18: Discovery-Based Exploration Verification
- **Steps**:
  1. Start an autonomous `EXPLORE` task in a flat, already-visited plains chunk with no caves, villages, or exposed ores. Walk 30+ blocks.
  2. Next, guide or let Zain explore into a new biome, village structure, dark cave opening, or exposed line-of-sight ore vein.
- **Expected**:
  - Merely walking 24+ blocks in empty, already-visited terrain does **not** verify `EXPLORE` as succeeded.
  - Discovering a real new biome (deduplicated per entity via `seenBiomes`), village, cave, or newly visible ore vein calls `recordDiscovery(...)`, logs a `DISCOVERY` journal entry, and verifies `EXPLORE`.

## Scenario 19: Combat Assistance — Real Engagement vs. Neutral Clear
- **Steps**:
  1. Trigger `ASSIST_OWNER` when owner HP < 10 with a reachable hostile mob nearby. In run A, let Zain hit/kill the mob.
  2. In run B, trigger `ASSIST_OWNER` when a nearby hostile despawns or walks away without Zain landing any hit.
  3. Pause an approved `BuildPlan` during `ASSIST_OWNER` and let the owner recover safely.
- **Expected**:
  - Run A increments real `assistHits`/`assistKills` on verified melee contact in `ZainCombatGoal`, verifying `ASSIST_OWNER` as succeeded.
  - Run B closes neutrally (`CLEARED:`) without falsely crediting a combat victory or penalizing failure stats.
  - Once the owner is safe and Zain has no active target, the interrupted approved `BuildPlan` resumes cleanly.

## Scenario 20: Task Lifecycle Phase Transitions, Retries & Abandonment
- **Steps**:
  1. Queue a task whose prerequisite/navigation repeatedly fails (e.g., blocked resource spot).
  2. Observe verification transitions across retry attempts up to `maxRetries` (default `2`).
- **Expected**:
  - `VerificationTarget` tracks `ownerEntityId`, `taskSeqId`, `dimensionId`, `phase` (`OBSERVE` → `DECIDE` → `VALIDATE` → `EXECUTE` → `MONITOR` → `VERIFY` → `COMPLETE` / `RETRY` / `ABANDON`), `retryCount`, `maxRetries`, `progressNote`, and `failureReason`.
  - After exhausting `maxRetries`, the task transitions cleanly to `ABANDON`, records failure cooldown/lesson, and stops repeating indefinitely.

## Scenario 21: Entity Removal, Death, World Unload & Memory Bounds
- **Steps**:
  1. Kill or remove a `ZainEntity`, then respawn or reload the world.
  2. Leave a world running across multiple biome visits, observations, and action outcomes.
- **Expected**:
  - `ZainEntity.remove(...)`, `ZainEntity.die(...)`, and `ZainLifecycleEvents.onLivingDeath(...)` release the entity's lease, flush `ZainSavedData`, and call `clearEntityState(uuid)`.
  - `WORLD_STATES` uses `WeakHashMap<ZainSavedData, WorldLearningState>` so unloaded worlds are eligible for garbage collection.
  - All transient and persistent maps/queues remain strictly bounded (`MAX_ENTITY_STATES=32`, `seenBiomes=48`, bounded failure/procedure/history caps).

## Scenario 22: Single Unified Brain Engine Arbitration & Zero Duplicate Execution
- **Steps**:
  1. Enable Independent Mode and run `/zain brain status` and `/zain independent status`.
  2. While a queued `MINE` or `CRAFT` task is active, issue `/zain pause`, then `/zain resume`, then trigger a fire/lava survival emergency.
  3. Trigger two distinct `ZainEntity` instances in the same world and run `/zain decision`.
- **Expected**:
  - Status shows `UnifiedBrain[stage=..., active=..., queue=..., done=..., int=..., fail=...]` owned solely by `ZainUnifiedBrainEngine`.
  - `ZainIndependentPlanner.executeNextStep(...)` and `ZainAutonomousBrainGoal.tick()` both route through `ZainUnifiedBrainEngine.runCycle(...)` with zero competing state writes or duplicate dispatches.
  - Higher-priority bands (`P100` emergency survival, `P90` owner commands, `P75` owner assist) interrupt lower-priority tasks cleanly and increment `interruptedTasks`.
  - Per-entity `BrainContext` keeps `activeTask` and `taskQueue` strictly isolated between Zain A and Zain B.

## Scenario 23: Central Task Authorization & Unauthorized Execution Rejection
- **Steps**:
  1. Trigger a `P100` emergency survival or `P90` escape task so `ZainUnifiedBrainEngine` holds `activeAuth` for `"survive"` or `"escape"`.
  2. While active, allow lower-priority specialist goals (`farm`, `explore`, `smelt`, `follow`, `craft`) to evaluate `canUse()` / `tick()`.
  3. Stop the higher-priority goal externally (or let it finish) and observe recovery.
- **Expected**:
  - All lower-priority goals query `ZainUnifiedBrainEngine.isAuthorizedFor(...)` / `isNavigationAuthorized(...)` and yield cleanly without hijacking navigation.
  - Direct lower-priority `authorizeExecution(...)` requests return `false` and increment `rejectedExecutions`.
  - When `stop()` fires on `ZainVerticalEscapeGoal`, `ZainSurviveGoal`, or `ZainAutonomousBrainGoal`, `releaseExecution` / `onBrainGoalStopped` frees `activeAuth` immediately without wiping persistent `escapeActive` recovery data.

## Scenario 24: Priority-Aware Queue Overflow Policy
- **Steps**:
  1. Fill `BrainContext.taskQueue` to `MAX_TASK_QUEUE` (`12`) with routine/autonomous planner proposals (`P30`–`P50`).
  2. Submit an `OWNER_COMMAND` (`P90`) or `EMERGENCY_SURVIVAL` (`P100`) task through `ZainUnifiedBrainEngine`.
  3. Also issue `/zain brain pause` and `PAUSE_AUTONOMY` chat command while a task is actively navigating.
- **Expected**:
  - The lowest-priority queued task is evicted to admit the `P90`/`P100` task; emergency and owner commands are **never** silently dropped.
  - `/zain brain pause` and `PAUSE_AUTONOMY` call `handleOwnerPause(...)`, interrupting `activeTask`, releasing `activeAuth`, and stopping pathfinding immediately.
  - `/zain brain resume` / `/zain resume` / `RESUME_AUTONOMY` call `handleOwnerResume(...)` and re-run `ZainUnifiedBrainEngine.runCycle(...)`.

## Scenario 25: Respawn Recovery & BuildPlan Revalidation
- **Steps**:
  1. Start and approve a `BuildPlan` in the Overworld.
  2. Defeat Zain so `onLivingDeath` clears transient `BrainContext`, then wait for automatic respawn.
  3. Repeat with the `BuildPlan` located in a different or unloaded dimension.
- **Expected**:
  - `ZainLifecycleEvents` calls `ZainUnifiedBrainEngine.onEntityRespawn(respawned, targetLevel, data)` after clearing `pendingRespawn`.
  - Transient `activeAuth`, `activeTask`, and `taskQueue` start clean; persistent `ZainSavedData` memory is rehydrated.
  - If the approved `BuildPlan` is in the same loaded dimension, it is re-queued as a validated `ACTIVE_OWNER_TASK`; otherwise it logs a dimension/unloaded-chunk pause note instead of blindly resuming.

## Scenario 26: Self-Awareness & `/zain brain report` Accuracy
- **Steps**:
  1. Give Zain a nearly broken pickaxe (`< 18%` durability), remove his shield, keep food low (`< 4`), and stand in rain at dusk.
  2. Run `/zain brain report` and `/zain brain status`.
- **Expected**:
  - Report shows live `HP`, `Food`, exact `Pick=T*(%)`, `Shield=N`, biome, weather, time band, explicit `Caps`, and `Limits` containing `low_food`, `low_pick_dur`, `no_shield`.
  - Status line includes `plan=<done>/<total>` and live `UnifiedBrain[...]` counters.

## Scenario 27: Predictive Consequence Check & Mitigation Pivot
- **Steps**:
  1. Request autonomous progression with iron/diamond pickaxe tier ready, `food = 1`, and no nearby food chest.
  2. Observe `Conseq:` warning in `/zain brain report` and next chosen action.
- **Expected**:
  - `evaluateConsequences(...)` flags insufficient trip food (`foodTripSufficient=false`) with uncertainty-aware confidence (`< 100%`) and recommends mitigation `food:gather`.
  - Zain pivots to gathering food before departing on the risky mining trip.
  - Repeat with a pickaxe at `<= 18%` durability and wood/stone available — Zain prioritizes crafting a replacement pickaxe before deep mining.

## Scenario 28: Multi-Step Strategic Plan Dependencies & Live Re-Sequencing
- **Steps**:
  1. Start fresh with no home, no wood, and low food; run `/zain brain report`.
  2. Supply wood (`>= 16`) and food (`>= 8`), wait 2 cycles, and re-run `/zain brain report`.
  3. Break Zain's iron pickaxe (drop below tier 3) and re-check.
- **Expected**:
  - `mt_home` and `mt_iron` start `BLOCKED` until dependencies (`st_food`, `mt_wood`) finish, then automatically become `READY`.
  - Dropping below iron tier re-blocks `lt_diamond` and `lt_nether_prep` immediately.

## Scenario 29: Environment-Keyed Learning & Self-Correction Loop
- **Steps**:
  1. Cause a mining or farming goal to stall and exhaust timeout into `RETRY` (e.g., unreachable target).
  2. Verify `/zain brain report` shows `SelfCorrect:` pointing to the chosen alternative (e.g., `farm:crops`, `storage:deposit`, or `explore:scout`).
  3. Allow the alternative to succeed, then test cooldown reset by improving a meaningful condition (higher pickaxe tier, more food, daylight, or dimension change).
- **Expected**:
  - `diagnoseStallAndCorrect(...)` pivots cleanly inside `ZainUnifiedBrainEngine.runCycle(...)` without freezing or repeating the identical failed attempt.
  - Verified recovery records a lesson and clears `activeCorrection`.
  - Failed tasks stay cooled down until conditions meaningfully change or cooldown expires.

## Scenario 30: Personality Weights & Contextual Behaviour Safety Bounds
- **Steps**:
  1. Run `/zain personality builder`, then `/zain personality explorer`, inspecting `/zain personality` each time.
  2. During a thunderstorm at night with weak armor, trigger an `explorer` profile and then a fire/lava emergency or explicit `/zain stay` command.
- **Expected**:
  - `/zain personality` prints exact `BehaviourWeights` (`explore`, `riskTol`, `build`, `res`, `combat`, `social`).
  - `builder` boosts base/storage/material reserves; `explorer` boosts daytime clear-weather scouting.
  - Thunderstorm/night reduces exploration score and boosts return-home urgency even for `explorer`.
  - Emergency survival (`P100`) and owner commands (`P90`) are completely unaffected by personality weights.

## Scenario 31: Day 1 World Identity & Milestone Persistence Across Restarts
- **Steps**:
  1. Join a fresh survival world and run `/zain chronicle identity`.
  2. Log a confirmed milestone with `/zain chronicle log MILESTONE Built starter oak shelter`.
  3. Save, quit, reload the world, and run `/zain chronicle ledger` and `/zain history`.
- **Expected**:
  - `WorldIdentity` retains owner name, game mode, difficulty, world name, seed, and `Forge 1.20.1`.
  - Reloading preserves the `"WorldChronicle"` NBT sub-tag with Day 1 milestone intact (`CONFIRMED`), never overwritten or dropped.
  - Existing pre-Chronicle saves load cleanly with empty Chronicle defaults.

## Scenario 32: `[MEM_UPDATE]` Parsing, Tag Stripping & Hypothetical Rejection
- **Steps**:
  1. With Gemini chat enabled, confirm a factual event (e.g., "We finished our iron farm at 120, 64, -40 in the overworld") so the reply includes a `[MEM_UPDATE]` block.
  2. Next, ask for an optional suggestion (e.g., "Maybe we should build a lighthouse someday").
- **Expected**:
  - Raw `[MEM_UPDATE]...[/MEM_UPDATE]` tags are stripped from player-facing chat output.
  - Confirmed factual updates persist in `/zain chronicle ledger` (and confirmed `SPATIAL` entries with known coordinates auto-cross-index into `/zain chronicle spatial`).
  - Hypothetical suggestions are rejected by `isHypotheticalSummary(...)` and never recorded as completed history.

## Scenario 33: Missing-Memory Anti-Hallucination Query Reply
- **Steps**:
  1. On a world with no recorded ender dragon fight or unrecorded chest count, ask in chat: "When did we beat the ender dragon?" or "What happened on Day 47?"
  2. Repeat with `GEMINI_API_KEY` unset (offline mode).
- **Expected**:
  - Both online and offline, `ZainWorldChronicle.tryAnswerHistoryQuery(...)` answers locally with `MISSING_MEMORY_REPLY` stating no confirmed record exists and asking the owner to confirm.
  - Zero fabricated coordinates, dates, chest quantities, or boss victories appear.

## Scenario 34: Permanent Death & Recovery History Ledger
- **Steps**:
  1. Die as the owner in the Overworld, then trigger a `ZainEntity` death (test both `keepInventoryOnDeath = false` and `true`).
  2. Run `/zain chronicle deaths` and `/zain chronicle ledger`.
- **Expected**:
  - Both owner and companion deaths append permanent entries with day, dimension, exact coordinates, damage cause, and `RecoveryStatus` (`UNRESOLVED` when items may have dropped, `RECOVERED` when kept by backup).
  - Matching `COMBAT` milestones appear in the chronological ledger.

## Scenario 35: Session Start/End Recap & Dimension-Isolated Spatial Registry
- **Steps**:
  1. Run `/zain chronicle session end`, save & quit, then rejoin the world.
  2. Run `/zain chronicle session start` and `/zain chronicle spatial` after recording landmarks in both Overworld and Nether.
- **Expected**:
  - Rejoining automatically displays a compact session-start continuity recap from saved Chronicle entries.
  - `/zain chronicle session end` stores a bounded `SessionSnapshot` capturing open/completed projects, unresolved deaths, and next objective.
  - Spatial entries with the same name in different dimensions remain strictly isolated.


