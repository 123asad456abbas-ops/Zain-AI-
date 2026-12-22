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
