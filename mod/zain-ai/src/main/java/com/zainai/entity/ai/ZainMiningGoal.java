package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.MemoryEntry;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEmote;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.EnumSet;
import java.util.List;

/**
 * Realistic, non-X-ray Pro Miner AI goal for Minecraft Forge 1.20.1:
 * - Zero X-ray: only detects ores with an exposed face AND clear line-of-sight from Zain's eyes.
 * - Strategy selection using real MC 1.20.1 ore depths:
 *   SURFACE_GATHER, CAVE_EXPLORE, STAIRCASE_DOWN, BRANCH_MINE, NETHER_MINE.
 * - Safe 1x3 staircase descent (never digs straight down into drops/lava or into overhead gravel/fluids).
 * - Organized parallel 1x2 branch tunnels spaced 3 blocks apart, persisted across restarts.
 * - Authentic block-breaking durations, exact tool switching, durability wear, torch lighting,
 *   lava sealing with real backpack blocks, and physical ItemEntity drop collection.
 */
public class ZainMiningGoal extends Goal {
    private static final int BRANCH_SPACING = 3;
    private static final int BRANCH_MAX_DEPTH = 28;
    private static final int MAX_STAIR_STEPS_PER_TRIP = 220;
    private static final int MAX_CAVE_ROAM_ATTEMPTS = 2;

    private final ZainEntity zain;
    private ZainMiningPlanner.Strategy strategy = ZainMiningPlanner.Strategy.SURFACE_GATHER;
    private ZainMiningPlanner.MiningSpec spec;

    private BlockPos targetPos;
    private boolean targetIsOreOrResource = false;
    private BlockPos dropPickupPos;
    private int pickupWaitTicks = 0;
    private boolean pendingFinishAfterPickup = false;

    private BlockPos caveWaypoint;
    private int caveRoamTicks = 0;
    private int caveEmptyChecks = 0;

    private Direction tunnelDirection;
    private int tunnelSteps = 0;
    private int stairSteps = 0;
    private int stairWaitTicks = 0;
    private int stairTurnAttempts = 0;
    private int triedDirMask = 0;
    private BlockPos lastTurnAnchorPos = null;
    private long lastDirectionChangeTick = -9999L;
    private int lastTorchStep = -99;
    private BlockPos lastTorchPos = null;
    private BlockPos lastRareDiscoveryPos = null;
    private BlockPos pendingStairStepPos = null;
    private BlockPos pendingBranchFeetPos = null;

    private int scanCooldown = 0;
    private int breakTicks = 0;
    private int totalBreakTicks = 24;
    private int travelTicks = 0;
    private long lastChatMs = 0L;

    public ZainMiningGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return zain.getZainState() == ZainState.MINE;
    }

    @Override
    public void start() {
        zain.setMood(ZainMood.FOCUSED);
        String rawTarget = zain.getRequestedMineTarget();
        this.spec = ZainMiningPlanner.getSpec(rawTarget);
        this.tunnelDirection = horizontalDirectionOf(zain.getDirection());
        this.tunnelSteps = 0;
        this.stairSteps = 0;
        this.stairWaitTicks = 0;
        this.stairTurnAttempts = 0;
        this.triedDirMask = 0;
        this.lastTurnAnchorPos = null;
        this.lastDirectionChangeTick = -9999L;
        this.lastTorchStep = -99;
        this.lastTorchPos = null;
        this.pendingStairStepPos = null;
        this.pendingBranchFeetPos = null;
        this.caveWaypoint = null;
        this.caveRoamTicks = 0;
        this.caveEmptyChecks = 0;
        this.targetPos = null;
        this.targetIsOreOrResource = false;
        this.breakTicks = 0;
        this.travelTicks = 0;
        this.scanCooldown = 0;

        ZainInventoryManager.equipBestToolForMineTarget(zain, rawTarget);
        if (!(zain.level() instanceof ServerLevel sl)) return;
        this.spec = ZainMiningPlanner.resolveSpec(sl, zain.blockPosition(), rawTarget);

        ZainSavedData data = ZainSavedData.get(sl);
        if (isLegacyTunnelMode()) {
            this.strategy = ZainMiningPlanner.Strategy.BRANCH_MINE;
            data.setMiningStrategy("TUNNEL");
            return;
        }

        // Check readiness before starting expedition
        ZainMiningPlanner.Readiness ready = ZainMiningPlanner.checkReadiness(zain, spec);
        if (!ready.ready()) {
            handleNotReady(sl, ready);
            return;
        }

        // Honesty check: Nether-only ores require being in the Nether
        if (spec.netherOnly() && !sl.dimension().equals(Level.NETHER)) {
            sayThrottled(
                spec.resourceKey().replace('_', ' ') + " sirf Nether mein milta hai dost — chalo Nether portal se chalte hain!",
                spec.resourceKey().replace('_', ' ') + " only spawns in the Nether — let's head through a Nether portal first!",
                spec.resourceKey().replace('_', ' ') + " صرف نیدر میں ملتا ہے دوست — چلو نیدر چلتے ہیں!",
                ZainMood.CURIOUS, 4000L
            );
            zain.setCurrentTask("Waiting to enter Nether for " + spec.resourceKey().replace('_', ' '));
            zain.setRequestedMineCount(0);
            zain.setAutonomousTaskActive(false);
            zain.setZainState(ZainState.FOLLOW);
            return;
        }

        data.setMiningExpeditionTarget(spec.resourceKey());
        this.strategy = ZainMiningPlanner.chooseStrategy(sl, zain, spec, data);
        data.setMiningStrategy(this.strategy.name());
        com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
            zain.getUUID(), "mine", zain.isAutonomousTaskActive() ? 50 : 65,
            "mine:" + spec.resourceKey(), spec.resourceKey(), "collect " + spec.resourceKey(),
            sl.getGameTime(), 600
        );

        announceStrategyStart(sl, data);
    }

    @Override
    public void stop() {
        if (targetPos != null && zain.level() instanceof ServerLevel sl) {
            sl.destroyBlockProgress(zain.getId(), targetPos, -1);
        }
        com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "mine", zain.level().getGameTime(), "mining stopped");
        targetPos = null;
        targetIsOreOrResource = false;
        dropPickupPos = null;
        pickupWaitTicks = 0;
        pendingFinishAfterPickup = false;
        caveWaypoint = null;
        breakTicks = 0;
        travelTicks = 0;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        long gameTime = sl.getGameTime();
        ZainSavedData data = ZainSavedData.get(sl);
        if (spec == null) {
            spec = ZainMiningPlanner.resolveSpec(sl, zain.blockPosition(), zain.getRequestedMineTarget());
        }

        // Phase 0: Walk over to physically pick up real ItemEntity drops — zero teleporting into bag!
        if (dropPickupPos != null) {
            if (pickupWaitTicks-- > 0) {
                List<ItemEntity> drops = sl.getEntitiesOfClass(
                    ItemEntity.class,
                    new AABB(dropPickupPos).inflate(4.5),
                    it -> it.isAlive() && it.getPersistentData().getLong("ZainDroppedUntilTick") <= gameTime
                );
                if (!drops.isEmpty()) {
                    zain.getNavigation().moveTo(drops.get(0), 1.30D);
                    zain.setCurrentTask("Collecting dropped loot");
                    return;
                }
            }
            dropPickupPos = null;
            pickupWaitTicks = 0;
            if (pendingFinishAfterPickup) {
                pendingFinishAfterPickup = false;
                finishMiningTarget(sl);
                return;
            }
        }

        // Inventory-full safety: keep expedition state saved and return to store real items
        if (!isLegacyTunnelMode() && ZainInventoryManager.countFilledSlots(zain.getBackpack()) >= 24) {
            pauseAndReport(sl, data,
                "Backpack full ho gaya — ab tak " + data.getMiningExpeditionCollected() + " real items collect kiye hain! Base par store karne chal raha hoon.",
                "Backpack is full — collected " + data.getMiningExpeditionCollected() + " items! Returning to store safely.",
                "بیگ بھر گیا — " + data.getMiningExpeditionCollected() + " آئٹمز جمع کر کے واپس اسٹور کرنے جا رہا ہوں!"
            );
            return;
        }

        // Tool durability / tier safety: stop before breaking last pickaxe/axe/shovel
        if (!isLegacyTunnelMode()) {
            String neededKind = requiredToolKindForTarget(zain.getRequestedMineTarget());
            int lowDur = ZainConfig.COMMON.lowToolDurabilityThreshold.get();
            if (ZainResourcePlanner.isToolDamaged(zain.getMainHandItem(), lowDur)
                && ZainResourcePlanner.isMissingOrDamagedTool(zain, neededKind, lowDur)) {
                zain.setRequestedMineCount(0);
                zain.setAutonomousTaskActive(true);
                zain.setRequestedCraftItem(neededKind);
                zain.setZainState(ZainState.CRAFT);
                zain.setCurrentTask("Low durability — crafting replacement " + neededKind);
                sayThrottled(
                    "Mera " + neededKind + " tootne wala hai — naya craft karne wapas ja raha hoon!",
                    "My " + neededKind + " is nearly broken — stopping to craft a replacement!",
                    "میرا " + neededKind + " ٹوٹنے والا ہے — نیا بنانے جا رہا ہوں!",
                    ZainMood.CAUTIOUS, 6000L
                );
                return;
            }
        }

        // Proactively light dark areas with proper spacing in BOTH caves and tunnels
        if (strategy != ZainMiningPlanner.Strategy.SURFACE_GATHER
            && ZainMiningPlanner.needsTorch(sl, zain.blockPosition(), zain.getBackpack())) {
            BlockPos hereTorch = zain.blockPosition();
            boolean farFromLastTorch = lastTorchPos == null || lastTorchPos.distSqr(hereTorch) >= 36.0;
            if ((strategy == ZainMiningPlanner.Strategy.CAVE_EXPLORE && farFromLastTorch)
                || (strategy != ZainMiningPlanner.Strategy.CAVE_EXPLORE && (tunnelSteps - lastTorchStep >= 5 || farFromLastTorch))) {
                placeRealTorch(sl, hereTorch);
                lastTorchStep = tunnelSteps;
                lastTorchPos = hereTorch.immutable();
            }
        }

        // Validate current target block still exists (never swing at empty air!)
        if (targetPos != null) {
            if (!sl.hasChunkAt(targetPos)) {
                targetPos = null;
                breakTicks = 0;
            } else {
                BlockState cur = sl.getBlockState(targetPos);
                if (cur.isAir() || cur.getDestroySpeed(sl, targetPos) < 0) {
                    sl.destroyBlockProgress(zain.getId(), targetPos, -1);
                    targetPos = null;
                    breakTicks = 0;
                } else if (targetIsOreOrResource
                    && !ZainOreVisibility.matchesTarget(sl, cur, zain.getRequestedMineTarget())
                    && !ZainOreVisibility.isBonusValuableOre(cur)) {
                    sl.destroyBlockProgress(zain.getId(), targetPos, -1);
                    targetPos = null;
                    breakTicks = 0;
                }
            }
        }

        // Acquire next legitimate target
        if (targetPos == null) {
            if (--scanCooldown > 0) return;
            scanCooldown = (strategy == ZainMiningPlanner.Strategy.SURFACE_GATHER || strategy == ZainMiningPlanner.Strategy.CAVE_EXPLORE)
                ? Math.max(5, ZainConfig.COMMON.aiScanCooldownTicks.get() / 2)
                : 3;

            // Step 1: Look for LEGITIMATELY VISIBLE (exposed + LOS) target/bonus ores first!
            // While digging STAIRCASE_DOWN, stay focused on descending — only grab directly adjacent ores so Zain reaches deep Y!
            if (!isLegacyTunnelMode()) {
                boolean descending = strategy == ZainMiningPlanner.Strategy.STAIRCASE_DOWN;
                boolean allowBonus = strategy != ZainMiningPlanner.Strategy.SURFACE_GATHER && !descending;
                int sightRadius = descending ? 4 : Math.min(14, ZainConfig.COMMON.scanRadiusBlocks.get());
                BlockPos visibleOre = ZainOreVisibility.findBestVisibleTarget(
                    sl, zain, zain.getRequestedMineTarget(), sightRadius, gameTime, allowBonus
                );
                if (visibleOre != null && descending
                    && zain.distanceToSqr(visibleOre.getX() + 0.5, visibleOre.getY() + 0.5, visibleOre.getZ() + 0.5) > 12.25) {
                    visibleOre = null;
                }
                if (visibleOre != null) {
                    targetPos = visibleOre;
                    targetIsOreOrResource = true;
                    caveEmptyChecks = 0;
                    travelTicks = 0;
                    breakTicks = 0;
                    String foundPath = BuiltInRegistries.BLOCK.getKey(sl.getBlockState(visibleOre).getBlock()).getPath();
                    if (foundPath.endsWith("_ore") || sl.getBlockState(visibleOre).is(Blocks.ANCIENT_DEBRIS)
                        || sl.getBlockState(visibleOre).is(BlockTags.LOGS)) {
                        data.recordResourceSpot(zain.getRequestedMineTarget(), visibleOre, gameTime);
                    }
                    updateMiningTaskLabel(foundPath);
                }
            }

            // Step 2: Execute active mining strategy if no exposed ore is currently in sight
            if (targetPos == null) {
                boolean handled = executeStrategyStep(sl, data, gameTime);
                if (!handled) return;
            }
        }

        if (targetPos == null) return;

        // Walk close to the block and look directly at it
        double distSq = zain.distanceToSqr(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5);
        zain.getLookControl().setLookAt(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5);

        if (distSq > 9.5) {
            zain.getNavigation().moveTo(targetPos.getX() + 0.5, targetPos.getY(), targetPos.getZ() + 0.5, 1.24D);
            if (++travelTicks > 140) {
                zain.getCooldowns().recordPositionFailure(targetPos, gameTime);
                com.zainai.brain.ZainCognitiveEngine.rememberShortTerm(
                    zain.getUUID(),
                    "Inaccessible block skipped during " + spec.resourceKey() + " mining: " + targetPos.toShortString()
                );
                targetPos = null;
                travelTicks = 0;
            }
            return;
        }

        zain.getNavigation().stop();
        if (!sl.hasChunkAt(targetPos)) {
            targetPos = null;
            return;
        }
        BlockState state = sl.getBlockState(targetPos);
        if (state.isAir() || state.getDestroySpeed(sl, targetPos) < 0) {
            targetPos = null;
            breakTicks = 0;
            return;
        }

        // Real hazard protection: lava or falling/fluid overhead
        if (ZainOreVisibility.isAdjacentToLava(sl, targetPos)) {
            handleLavaHazard(sl, data, targetPos, gameTime);
            return;
        }
        if (ZainProgressionHelper.isProtectedPlayerBlock(state)
            || data.isProtectedBlock(sl.dimension().location().toString(), targetPos)) {
            zain.getCooldowns().recordPositionFailure(targetPos, gameTime);
            targetPos = null;
            breakTicks = 0;
            return;
        }

        // Always hold the exact matching tool for the block being broken
        if (breakTicks == 0 || breakTicks % 10 == 0) {
            ZainInventoryManager.equipBestToolForMineTarget(zain, toolKindForBlock(state));
            totalBreakTicks = ZainMiningPlanner.estimateBreakTicks(
                sl, state, targetPos, zain.getMainHandItem(), zain.getSkills().miningSpeedMultiplier()
            );
        }

        breakTicks++;
        if (breakTicks % 5 == 0) {
            zain.swing(InteractionHand.MAIN_HAND);
        }
        int stage = Math.min(9, (breakTicks * 10) / Math.max(1, totalBreakTicks));
        sl.destroyBlockProgress(zain.getId(), targetPos, stage);

        if (breakTicks >= totalBreakTicks) {
            completeBlockBreak(sl, data, state);
        }
    }

    private boolean executeStrategyStep(ServerLevel sl, ZainSavedData data, long gameTime) {
        if (isLegacyTunnelMode()) {
            targetPos = findNextLegacyTunnelBlock(sl, data);
            targetIsOreOrResource = false;
            if (targetPos == null) {
                advanceLegacyTunnel(sl);
                return false;
            }
            zain.setCurrentTask("Tunnel mining (" + tunnelSteps + "/48)");
            return true;
        }

        return switch (strategy) {
            case SURFACE_GATHER -> stepSurfaceGatherFailed(sl, data, gameTime);
            case CAVE_EXPLORE -> stepCaveExplore(sl, data, gameTime);
            case STAIRCASE_DOWN -> stepStaircaseDown(sl, data);
            case BRANCH_MINE -> stepBranchMine(sl, data);
            case NETHER_MINE -> stepNetherMine(sl, data);
        };
    }

    private boolean stepSurfaceGatherFailed(ServerLevel sl, ZainSavedData data, long gameTime) {
        int got = zain.getMinedCountProgress();
        int want = zain.getRequestedMineCount();
        String targetKey = zain.getRequestedMineTarget().toLowerCase();
        String targetName = targetKey.replace('_', ' ');
        long unpTicks = ZainConfig.COMMON.unproductiveCooldownMinutes.get() * 1200L;
        data.recordUnproductiveSpot(targetKey, zain.blockPosition(), gameTime, unpTicks);
        data.recordGoalFailure("mine:" + targetKey);
        data.setLastMiningReport("Gathered " + got + "x " + targetName + " (no more visible nearby)");
        zain.setCurrentTask("No visible " + targetName + " nearby");
        if (!zain.isAutonomousTaskActive()) {
            if (want > 0 && got > 0) {
                zain.sendLocalizedToOwner(
                    "Aas paas aur visible " + targetName + " nahi mila — " + got + "/" + want + " collect kar liye hain!",
                    "No more visible " + targetName + " nearby — collected " + got + "/" + want + "!",
                    "آس پاس مزید " + targetName + " نہیں ملا — " + got + "/" + want + " جمع کر لیے!",
                    ZainMood.CURIOUS
                );
            } else {
                zain.sendLocalizedToOwner(
                    "Abhi nazar aane wala safe " + targetName + " nahi mila! Follow mode mein wapas aa raha hoon.",
                    "No safe visible " + targetName + " in sight right now! Returning to follow.",
                    "ابھی آس پاس کوئی محفوظ " + targetName + " نہیں ملا!",
                    ZainMood.CURIOUS
                );
            }
        }
        endExpeditionGracefully(sl, got, targetName);
        return false;
    }

    private boolean stepCaveExplore(ServerLevel sl, ZainSavedData data, long gameTime) {
        if (caveWaypoint != null) {
            double dSq = zain.blockPosition().distSqr(caveWaypoint);
            if (dSq <= 9.0 || ++caveRoamTicks > 200) {
                data.recordExploredCave(caveWaypoint);
                caveWaypoint = null;
                caveRoamTicks = 0;
                caveEmptyChecks++;
            } else {
                zain.getNavigation().moveTo(caveWaypoint.getX() + 0.5, caveWaypoint.getY(), caveWaypoint.getZ() + 0.5, 1.12D);
                zain.setCurrentTask("Exploring cave (" + spec.resourceKey() + ")");
                return false;
            }
        }

        // Try to discover a fresh unvisited exposed cave opening / deeper passage
        BlockPos opening = ZainOreVisibility.findNearbyCaveOpening(sl, zain, data, 24);
        if (opening != null && caveEmptyChecks < MAX_CAVE_ROAM_ATTEMPTS) {
            caveWaypoint = opening;
            caveRoamTicks = 0;
            zain.getNavigation().moveTo(opening.getX() + 0.5, opening.getY(), opening.getZ() + 0.5, 1.15D);
            zain.setCurrentTask("Heading into cave opening");
            if (caveEmptyChecks == 0) {
                sayThrottled(
                    "Ek natural cave opening dikhi hai — torch laga kar check karta hoon!",
                    "Spotted a natural cave opening — lighting it up and checking inside!",
                    "ایک قدرتی غار ملا ہے — ٹارچ لگا کر دیکھتا ہوں!",
                    ZainMood.CURIOUS, 15000L
                );
            }
            return false;
        }

        // Adaptive AI: cave lacked enough target ores -> switch to staircase down only when genuinely above the target zone.
        // Never staircase down out of the high-yield mountain iron band (Y=180-256) or upward from underground.
        data.incrementMiningCaveFailCount();
        data.recordExploredCave(zain.blockPosition());
        BlockPos here = zain.blockPosition();
        boolean inMountainIronBand = "iron".equals(spec.resourceKey())
            && ZainMiningPlanner.isMountainBiome(sl, here)
            && here.getY() >= 180;
        if (!inMountainIronBand && here.getY() > spec.targetY() + 4) {
            strategy = ZainMiningPlanner.Strategy.STAIRCASE_DOWN;
            stairSteps = 0;
            stairWaitTicks = 0;
            stairTurnAttempts = 0;
            triedDirMask = 0;
            lastTurnAnchorPos = null;
            pendingStairStepPos = null;
            data.setMiningStrategy(strategy.name());
            sayThrottled(
                "Is cave mein kaafi " + spec.resourceKey() + " nahi mila — ab safe staircase bana kar Y=" + spec.targetY() + " (" + ZainMiningPlanner.getOreDepthSummary(spec) + ") tak jaunga!",
                "Not enough " + spec.resourceKey() + " in this cave — carving a safe staircase down to Y=" + spec.targetY() + "!",
                "اس غار میں کافی نہیں ملا — اب Y=" + spec.targetY() + " تک سیڑھیاں بنا کر برانچ مائننگ کروں گا!",
                ZainMood.FOCUSED, 8000L
            );
        } else {
            ensureBranchHubInitialized(sl, data);
            strategy = ZainMiningPlanner.Strategy.BRANCH_MINE;
            data.setMiningStrategy(strategy.name());
            sayThrottled(
                inMountainIronBand
                    ? "Mountain iron band (Y=" + here.getY() + ") mein exposed ores kam hain — yahin horizontal branch mining kar raha hoon!"
                    : "Yahan exposed ores kam hain — organized branch mining shuru kar raha hoon!",
                inMountainIronBand
                    ? "Few exposed ores left in this mountain iron band (Y=" + here.getY() + ") — branch mining horizontally here!"
                    : "Exposed ores are scarce here — switching to organized branch mining!",
                inMountainIronBand
                    ? "پہاڑی آئرن زون میں یہیں برانچ مائننگ کر رہا ہوں!"
                    : "یہاں اورز کم ہیں — برانچ مائننگ شروع کر رہا ہوں!",
                ZainMood.FOCUSED, 8000L
            );
        }
        return false;
    }

    private boolean stepStaircaseDown(ServerLevel sl, ZainSavedData data) {
        BlockPos curPos = zain.blockPosition();
        boolean inMountainIronBand = "iron".equals(spec.resourceKey())
            && ZainMiningPlanner.isMountainBiome(sl, curPos)
            && curPos.getY() >= 180;
        if (inMountainIronBand
            || curPos.getY() <= spec.targetY() + 1
            || curPos.getY() <= sl.getMinBuildHeight() + 5
            || stairSteps >= MAX_STAIR_STEPS_PER_TRIP) {
            pendingStairStepPos = null;
            stairWaitTicks = 0;
            stairTurnAttempts = 0;
            triedDirMask = 0;
            lastTurnAnchorPos = null;
            ensureBranchHubInitialized(sl, data);
            strategy = ZainMiningPlanner.Strategy.BRANCH_MINE;
            data.setMiningStrategy(strategy.name());
            sayThrottled(
                "Y=" + curPos.getY() + " (" + spec.resourceKey() + " zone) par pahunch gaya! Ab parallel branch tunnels shuru kar raha hoon.",
                "Reached Y=" + curPos.getY() + " (" + spec.resourceKey() + " depth)! Starting organized parallel branch tunnels.",
                "Y=" + curPos.getY() + " پر پہنچ گیا! اب برانچ ٹنل شروع کر رہا ہوں۔",
                ZainMood.PROUD, 6000L
            );
            return false;
        }

        Direction dir = activeTunnelDir();
        BlockPos here = curPos;
        BlockPos aheadFeet = here.relative(dir);
        BlockPos stepDownFeet = aheadFeet.below();

        // Check real hazard BEFORE digging — only record lava hazard when LAVA is actually present!
        boolean lavaAhead = ZainOreVisibility.isAdjacentToLava(sl, stepDownFeet)
            || ZainOreVisibility.isAdjacentToLava(sl, aheadFeet);
        boolean unsafeDrop = ZainOreVisibility.isStepDownUnsafe(sl, stepDownFeet);
        boolean hazardOverhead = ZainOreVisibility.isHazardOverhead(sl, aheadFeet.above());
        if (lavaAhead || unsafeDrop || hazardOverhead) {
            if (lavaAhead) {
                data.recordLavaHazard(stepDownFeet);
            }
            pendingStairStepPos = null;
            stairWaitTicks = 0;
            boolean turned = tryRotateTunnelDirection(sl, here, lavaAhead);
            if (!turned || stairTurnAttempts >= 4) {
                // Boxed in on all 4 sides by drops/hazards — safely branch mine from current level instead of spinning forever
                stairTurnAttempts = 0;
                triedDirMask = 0;
                lastTurnAnchorPos = null;
                ensureBranchHubInitialized(sl, data);
                strategy = ZainMiningPlanner.Strategy.BRANCH_MINE;
                data.setMiningStrategy(strategy.name());
                sayThrottled(
                    "Charon taraf drop/lava hai — safety ke liye Y=" + here.getY() + " par horizontal branch mining kar raha hoon!",
                    "Hazards on all sides — switching safely to horizontal branch mining at Y=" + here.getY() + "!",
                    "چاروں طرف خطرہ ہے — Y=" + here.getY() + " پر محفوظ برانچ مائننگ کر رہا ہوں!",
                    ZainMood.CAUTIOUS, 6000L
                );
                return false;
            }
            sayThrottled(
                lavaAhead
                    ? "Aage lava hai — safe direction mein staircase mod raha hoon!"
                    : "Aage unsafe drop/gravel hai — safe direction mein staircase mod raha hoon!",
                lavaAhead
                    ? "Lava ahead — turning the staircase to a safe direction!"
                    : "Unsafe drop or gravel ahead — turning the staircase safely!",
                "آگے خطرہ ہے — محفوظ سمت میں مڑ رہا ہوں!",
                ZainMood.CAUTIOUS, 6000L
            );
            return false;
        }

        // Carve generous headroom (here+2, ahead+2, ahead+1, ahead, stepDownFeet) so MC pathfinding descends smoothly!
        BlockPos[] stairOrder = new BlockPos[] {
            here.above(2), aheadFeet.above(2), aheadFeet.above(), aheadFeet, stepDownFeet
        };
        for (BlockPos p : stairOrder) {
            if (!sl.hasChunkAt(p)) continue;
            BlockState st = sl.getBlockState(p);
            if (!st.isAir() && !st.is(Blocks.CAVE_AIR) && !st.is(Blocks.TORCH) && !st.is(Blocks.WALL_TORCH)) {
                if (ZainOreVisibility.isAdjacentToLava(sl, p)) {
                    handleLavaHazard(sl, data, p, sl.getGameTime());
                    if (!tryRotateTunnelDirection(sl, here, true) || stairTurnAttempts >= 4) {
                        stairTurnAttempts = 0;
                        triedDirMask = 0;
                        lastTurnAnchorPos = null;
                        ensureBranchHubInitialized(sl, data);
                        strategy = ZainMiningPlanner.Strategy.BRANCH_MINE;
                        data.setMiningStrategy(strategy.name());
                    }
                    return false;
                }
                if (ZainOreVisibility.isSafeBlockToDig(sl, p)) {
                    targetPos = p.immutable();
                    targetIsOreOrResource = false;
                    zain.setCurrentTask("Staircase to Y=" + spec.targetY() + " (now Y=" + here.getY() + ")");
                    return true;
                }
            }
        }

        // All 5 blocks of the step are clear — physically descend to stepDownFeet!
        if (pendingStairStepPos != null && pendingStairStepPos.equals(stepDownFeet)) {
            if (here.getY() <= stepDownFeet.getY() || here.distSqr(stepDownFeet) <= 1.9) {
                pendingStairStepPos = null;
                stairWaitTicks = 0;
                stairTurnAttempts = 0;
                triedDirMask = 0;
                lastTurnAnchorPos = null;
                stairSteps++;
                tunnelSteps++;
                if (stairSteps % 6 == 0) {
                    placeRealTorch(sl, here);
                    lastTorchPos = here.immutable();
                }
                return false;
            }
            stairWaitTicks++;
            zain.getNavigation().moveTo(stepDownFeet.getX() + 0.5, stepDownFeet.getY(), stepDownFeet.getZ() + 0.5, 1.25D);
            zain.setCurrentTask("Descending staircase (Y=" + here.getY() + " -> " + spec.targetY() + ")");
            // Gentle physical nudge if MC pathfinder hesitates at the newly carved edge
            if (stairWaitTicks >= 16 && stairWaitTicks <= 40) {
                double dx = (stepDownFeet.getX() + 0.5) - zain.getX();
                double dz = (stepDownFeet.getZ() + 0.5) - zain.getZ();
                double len = Math.max(0.01, Math.hypot(dx, dz));
                zain.setDeltaMovement(dx / len * 0.22, Math.max(-0.25, zain.getDeltaMovement().y), dz / len * 0.22);
            } else if (stairWaitTicks > 60) {
                // Truly stuck on this face — try an untried direction cleanly instead of oscillating or freezing
                pendingStairStepPos = null;
                stairWaitTicks = 0;
                if (!tryRotateTunnelDirection(sl, here, false) || stairTurnAttempts >= 4) {
                    stairTurnAttempts = 0;
                    triedDirMask = 0;
                    lastTurnAnchorPos = null;
                    ensureBranchHubInitialized(sl, data);
                    strategy = ZainMiningPlanner.Strategy.BRANCH_MINE;
                    data.setMiningStrategy(strategy.name());
                    sayThrottled(
                        "Is spot par staircase block ho raha hai — Y=" + here.getY() + " par horizontal branch mining shuru kar raha hoon!",
                        "Staircase blocked here — switching to horizontal branch mining at Y=" + here.getY() + "!",
                        "یہاں سیڑھیاں رکی ہیں — Y=" + here.getY() + " پر برانچ مائننگ شروع کر رہا ہوں!",
                        ZainMood.CAUTIOUS, 6000L
                    );
                }
            }
            return false;
        }

        pendingStairStepPos = stepDownFeet.immutable();
        stairWaitTicks = 0;
        zain.getNavigation().moveTo(stepDownFeet.getX() + 0.5, stepDownFeet.getY(), stepDownFeet.getZ() + 0.5, 1.25D);
        zain.setCurrentTask("Descending staircase (Y=" + here.getY() + " -> " + spec.targetY() + ")");
        return false;
    }

    private boolean stepBranchMine(ServerLevel sl, ZainSavedData data) {
        BlockPos hub = ensureBranchHubInitialized(sl, data);
        Direction mainAxis = parseDirection(data.getMiningAxis());
        Direction branchDir = mainAxis.getClockWise();
        int branchIdx = data.getMiningBranchIndex();
        int depth = data.getMiningBranchDepth();
        String dimId = sl.dimension().location().toString();
        String branchKey = dimId + ":" + hub.getX() + "," + hub.getY() + "," + hub.getZ() + ":b" + branchIdx;

        // Skip any branch already completed in a previous session/restart!
        while (data.isBranchCompleted(branchKey)) {
            branchIdx++;
            depth = 0;
            data.setMiningBranchIndex(branchIdx);
            data.setMiningBranchDepth(0);
            branchKey = dimId + ":" + hub.getX() + "," + hub.getY() + "," + hub.getZ() + ":b" + branchIdx;
        }

        if (depth >= BRANCH_MAX_DEPTH) {
            data.markBranchCompleted(branchKey);
            data.setMiningBranchIndex(branchIdx + 1);
            data.setMiningBranchDepth(0);
            sayThrottled(
                "Branch #" + (branchIdx + 1) + " complete! Ab 3 blocks ke gap se agla branch start kar raha hoon.",
                "Finished branch #" + (branchIdx + 1) + "! Starting the next parallel branch (3-block spacing).",
                "برانچ #" + (branchIdx + 1) + " مکمل! اگلا برانچ شروع کر رہا ہوں۔",
                ZainMood.FOCUSED, 7000L
            );
            return false;
        }

        // Branch mouth along the main corridor (every 3 blocks!)
        BlockPos branchOrigin = hub.relative(mainAxis, branchIdx * BRANCH_SPACING);
        BlockPos targetFeet = branchOrigin.relative(branchDir, depth + 1);

        // Ensure main 1x2 connecting corridor is carved from hub -> branchOrigin for every branchIdx > 0
        int corridorLen = branchIdx * BRANCH_SPACING;
        for (int c = 1; c <= corridorLen; c++) {
            BlockPos cFeet = hub.relative(mainAxis, c);
            BlockPos cHead = cFeet.above();
            for (BlockPos p : new BlockPos[] { cHead, cFeet }) {
                if (!sl.hasChunkAt(p)) continue;
                BlockState cs = sl.getBlockState(p);
                if (!cs.isAir() && !cs.is(Blocks.CAVE_AIR) && !cs.is(Blocks.TORCH) && !cs.is(Blocks.WALL_TORCH)) {
                    if (ZainOreVisibility.isAdjacentToLava(sl, p)) {
                        handleLavaHazard(sl, data, p, sl.getGameTime());
                        return false;
                    }
                    if (ZainOreVisibility.isSafeBlockToDig(sl, p)) {
                        if (zain.distanceToSqr(p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5) > 9.5) {
                            zain.getNavigation().moveTo(p.getX() + 0.5, cFeet.getY(), p.getZ() + 0.5, 1.18D);
                            zain.setCurrentTask("Walking to main corridor");
                            return false;
                        }
                        targetPos = p.immutable();
                        targetIsOreOrResource = false;
                        zain.setCurrentTask("Carving main corridor to branch #" + (branchIdx + 1));
                        return true;
                    }
                }
            }
        }

        // If far from the current dig face, walk along the cleared corridor/branch to reach it
        if (zain.blockPosition().distSqr(targetFeet) > 16.0) {
            BlockPos walkTarget = depth == 0 ? branchOrigin : branchOrigin.relative(branchDir, Math.max(0, depth - 1));
            zain.getNavigation().moveTo(walkTarget.getX() + 0.5, walkTarget.getY(), walkTarget.getZ() + 0.5, 1.22D);
            zain.setCurrentTask("Walking to branch #" + (branchIdx + 1));
            return false;
        }

        // Hazard check before extending branch
        if (ZainOreVisibility.isHazardOverhead(sl, targetFeet.above())) {
            data.markBranchCompleted(branchKey);
            data.setMiningBranchIndex(branchIdx + 1);
            data.setMiningBranchDepth(0);
            pendingBranchFeetPos = null;
            sayThrottled(
                "Branch #" + (branchIdx + 1) + " mein oopar lava/water/gravel hai — close kar ke agla branch start kar raha hoon!",
                "Overhead hazard in branch #" + (branchIdx + 1) + " — capping it safely and moving to the next branch!",
                "اوپر خطرہ ہے — محفوظ کر کے اگلی برانچ شروع کر رہا ہوں!",
                ZainMood.CAUTIOUS, 6000L
            );
            return false;
        }

        // Dig 1x2 clean branch tunnel (head then feet)
        BlockPos head = targetFeet.above();
        for (BlockPos p : new BlockPos[] { head, targetFeet }) {
            if (!sl.hasChunkAt(p)) continue;
            BlockState st = sl.getBlockState(p);
            if (!st.isAir() && !st.is(Blocks.CAVE_AIR) && !st.is(Blocks.TORCH) && !st.is(Blocks.WALL_TORCH)) {
                if (ZainOreVisibility.isAdjacentToLava(sl, p)) {
                    handleLavaHazard(sl, data, p, sl.getGameTime());
                    data.markBranchCompleted(branchKey);
                    data.setMiningBranchIndex(branchIdx + 1);
                    data.setMiningBranchDepth(0);
                    pendingBranchFeetPos = null;
                    return false;
                }
                if (ZainOreVisibility.isSafeBlockToDig(sl, p)) {
                    targetPos = p.immutable();
                    targetIsOreOrResource = false;
                    zain.setCurrentTask("Branch #" + (branchIdx + 1) + " (" + depth + "/" + BRANCH_MAX_DEPTH + ") Y=" + targetFeet.getY());
                    return true;
                }
            }
        }

        // Only advance branch depth once Zain physically steps into targetFeet
        if (pendingBranchFeetPos != null && pendingBranchFeetPos.equals(targetFeet)) {
            if (zain.blockPosition().distSqr(targetFeet) <= 2.25) {
                pendingBranchFeetPos = null;
                data.setMiningBranchDepth(depth + 1);
                tunnelSteps++;
                if ((depth + 1) % 7 == 0) {
                    placeRealTorch(sl, targetFeet);
                    lastTorchPos = targetFeet.immutable();
                }
            } else {
                zain.getNavigation().moveTo(targetFeet.getX() + 0.5, targetFeet.getY(), targetFeet.getZ() + 0.5, 1.18D);
            }
            return false;
        }

        zain.getNavigation().moveTo(targetFeet.getX() + 0.5, targetFeet.getY(), targetFeet.getZ() + 0.5, 1.18D);
        pendingBranchFeetPos = targetFeet.immutable();
        return false;
    }

    private boolean stepNetherMine(ServerLevel sl, ZainSavedData data) {
        if (!sl.dimension().equals(Level.NETHER)) {
            pauseAndReport(sl, data,
                "Ancient debris/Nether mining ke liye pehle Nether mein hona zaroori hai!",
                "Need to be in the Nether for Nether mining!",
                "نیدر مائننگ کے لیے پہلے نیدر میں جانا ضروری ہے!"
            );
            return false;
        }
        // Safe Nether Y=15 peek tunnel with strict lava sealing
        if (zain.blockPosition().getY() > 18) {
            return stepStaircaseDown(sl, data);
        }
        return stepBranchMine(sl, data);
    }

    private void completeBlockBreak(ServerLevel sl, ZainSavedData data, BlockState state) {
        sl.destroyBlockProgress(zain.getId(), targetPos, -1);
        if (data.isProtectedBlock(sl.dimension().location().toString(), targetPos)) {
            targetPos = null;
            targetIsOreOrResource = false;
            breakTicks = 0;
            return;
        }
        ItemStack held = zain.getMainHandItem();
        // CRITICAL MC 1.20.1 FIX: pass Zain's actual held tool so stone/iron/diamond/ancient debris
        // properly drop real ItemEntities and respect Silk Touch / Fortune!
        BlockEntity be = sl.getBlockEntity(targetPos);
        Block.dropResources(state, sl, targetPos, be, zain, held.copy());
        sl.destroyBlock(targetPos, false, zain);
        if (!held.isEmpty() && held.isDamageableItem()) {
            held.hurtAndBreak(1, zain, e -> e.broadcastBreakEvent(InteractionHand.MAIN_HAND));
        }
        dropPickupPos = targetPos.immutable();
        pickupWaitTicks = 24;

        boolean isRareDiscovery = state.is(Blocks.DIAMOND_ORE)
            || state.is(Blocks.DEEPSLATE_DIAMOND_ORE)
            || state.is(Blocks.ANCIENT_DEBRIS);
        boolean newVein = lastRareDiscoveryPos == null || lastRareDiscoveryPos.distSqr(targetPos) > 16.0;
        if (isRareDiscovery && newVein) {
            lastRareDiscoveryPos = targetPos.immutable();
            String label = state.is(Blocks.ANCIENT_DEBRIS) ? "Ancient Debris" : "diamond ore";
            data.addMemory(MemoryEntry.Category.ADVENTURE,
                "Discovered " + label + " legitimately at " + targetPos.toShortString() + "!");
            zain.addFriendship(state.is(Blocks.ANCIENT_DEBRIS) ? 16 : 12);
            zain.sendLocalizedToOwner(
                state.is(Blocks.ANCIENT_DEBRIS)
                    ? "ANCIENT DEBRIS mil gaya!! Legit mining kamyab!"
                    : "DIAMONDS! Tunnel mein sach me heera mil gaya!",
                state.is(Blocks.ANCIENT_DEBRIS)
                    ? "Found ANCIENT DEBRIS in the Nether!!"
                    : "DIAMONDS! Actually spotted diamonds while mining!",
                state.is(Blocks.ANCIENT_DEBRIS)
                    ? "اینشینٹ ڈیبریس مل گیا!!"
                    : "ہیرا مل گیا!",
                ZainMood.PROUD
            );
        }

        zain.awardSkillXp(SkillType.MINING, isRareDiscovery ? 20 : 12, "mined " + state.getBlock().getName().getString());
        zain.addFriendship(1);
        zain.getCooldowns().clearPosition(targetPos);

        // Only count REAL matching target blocks toward requested count (never random stone during branch tunnels!)
        boolean countsTowardGoal = targetIsOreOrResource
            && ZainOreVisibility.matchesTarget(sl, state, zain.getRequestedMineTarget());
        if (countsTowardGoal) {
            data.addMiningExpeditionCollected(1);
            data.resetMiningCaveFailCount();
        }

        int targetCount = zain.getRequestedMineCount();
        if (targetCount > 0 && !isLegacyTunnelMode() && countsTowardGoal) {
            int done = zain.incrementMinedCountProgress();
            String targetName = zain.getRequestedMineTarget().replace('_', ' ');
            if (done >= targetCount) {
                zain.setRequestedMineCount(0);
                zain.triggerEmote(ZainEmote.CELEBRATE);
                zain.setMood(ZainMood.PROUD);
                data.setLastMiningReport("Completed " + done + "x " + targetName + " via " + strategy.name());
                zain.setCurrentTask("Picking up final " + targetName);
                zain.sendLocalizedToOwner(
                    "Done dost! Maine " + done + "x " + targetName + " legitimately mine kar liye — aakhri drop utha raha hoon!",
                    "Done! Mined " + done + "x " + targetName + " legitimately — picking up the final drop!",
                    "ہو گیا دوست! " + done + "x " + targetName + " جمع کر لیے، آخری ڈراپ اٹھا رہا ہوں!",
                    ZainMood.PROUD
                );
                pendingFinishAfterPickup = true;
                targetPos = null;
                targetIsOreOrResource = false;
                breakTicks = 0;
                return;
            } else if (done % 5 == 0) {
                zain.sendLocalizedToOwner(
                    "Progress: " + done + "/" + targetCount + " " + targetName + " collect ho gaye!",
                    "Progress: " + done + "/" + targetCount + " " + targetName + " collected!",
                    "پیش رفت: " + done + "/" + targetCount + " " + targetName + " جمع ہو گئے!",
                    ZainMood.FOCUSED
                );
            }
        }
        targetPos = null;
        targetIsOreOrResource = false;
        breakTicks = 0;
    }

    private void handleLavaHazard(ServerLevel sl, ZainSavedData data, BlockPos pos, long gameTime) {
        data.recordLavaHazard(pos);
        zain.getCooldowns().recordPositionFailure(pos, gameTime);
        boolean sealed = ZainOreVisibility.trySealAdjacentLava(sl, zain, pos);
        sayThrottled(
            sealed
                ? "Whoa, lava mila — real block se safely seal kar diya!"
                : "Whoa, us block ke peeche lava hai! Safe side se ja raha hoon.",
            sealed
                ? "Whoa, hit lava — safely sealed it off with a block!"
                : "Whoa, lava behind that block! Avoiding it safely.",
            sealed
                ? "اوہ، لاوا ملا — بلاک سے محفوظ کر دیا!"
                : "اوہ، اس بلاک کے پیچھے لاوا ہے! محفوظ راستہ لے رہا ہوں۔",
            ZainMood.CAUTIOUS, 7000L
        );
        targetPos = null;
        targetIsOreOrResource = false;
        breakTicks = 0;
    }

    private void handleNotReady(ServerLevel sl, ZainMiningPlanner.Readiness ready) {
        sayThrottled(ready.messageRomanUrdu(), ready.messageEn(), ready.messageUr(), ZainMood.CAUTIOUS, 5000L);
        zain.setRequestedMineCount(0);
        if ("pickaxe".equals(ready.missingKind())) {
            zain.setAutonomousTaskActive(true);
            zain.setRequestedCraftItem("pickaxe");
            zain.setZainState(ZainState.CRAFT);
            zain.setCurrentTask("Crafting pickaxe before mining");
        } else {
            zain.setAutonomousTaskActive(false);
            zain.setZainState(ZainState.FOLLOW);
            zain.setCurrentTask("Needs prep: " + ready.missingKind());
        }
        zain.syncSnapshotToOwner();
    }

    private void pauseAndReport(ServerLevel sl, ZainSavedData data, String romanUrdu, String en, String ur) {
        data.setLastMiningReport("Paused (" + strategy.name() + "): collected " + data.getMiningExpeditionCollected());
        sayThrottled(romanUrdu, en, ur, ZainMood.CAUTIOUS, 5000L);
        zain.setRequestedMineCount(0);
        zain.setAutonomousTaskActive(false);
        zain.setZainState(ZainState.FOLLOW);
        zain.setCurrentTask("Paused mining — heading home");
        zain.syncSnapshotToOwner();
    }

    private void endExpeditionGracefully(ServerLevel sl, int got, String targetName) {
        zain.setRequestedMineCount(0);
        zain.setAutonomousTaskActive(false);
        if (zain.isDeliverToOwnerAfterMine()) {
            zain.setZainState(ZainState.RETURN_TO_PLAYER);
            zain.setCurrentTask("Returning with " + got + "x " + targetName);
            zain.syncSnapshotToOwner();
            return;
        }
        if (zain.isResumeBuildWhenGathered()) {
            com.zainai.building.BuildPlan plan = ZainSavedData.get(sl).getActiveBuildPlan();
            if (got > 0 && plan != null && plan.isApproved() && !plan.isComplete()) {
                zain.setResumeBuildWhenGathered(false);
                zain.setZainState(ZainState.BUILD);
                zain.setCurrentTask("Resuming " + plan.getName());
                zain.syncSnapshotToOwner();
                return;
            }
            zain.setResumeBuildWhenGathered(false);
        }
        zain.setZainState(ZainState.FOLLOW);
        zain.syncSnapshotToOwner();
    }

    private void finishMiningTarget(ServerLevel sl) {
        ZainSavedData data = ZainSavedData.get(sl);
        data.clearGoalFailure("mine:" + zain.getRequestedMineTarget().toLowerCase());
        data.recordRoutineCompleted("MINING_GATHER", sl.getGameTime());
        com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
            zain.getUUID(), data, "mine:" + zain.getRequestedMineTarget().toLowerCase(),
            true, "completed via " + strategy.name(), sl.getGameTime()
        );
        com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "mine", sl.getGameTime(), "mining target finished");
        zain.setAutonomousTaskActive(false);
        if (zain.isResumeBuildWhenGathered()) {
            com.zainai.building.BuildPlan plan = data.getActiveBuildPlan();
            zain.setResumeBuildWhenGathered(false);
            if (plan != null && plan.isApproved() && !plan.isComplete()) {
                zain.setZainState(ZainState.BUILD);
                zain.setCurrentTask("Resuming " + plan.getName());
                zain.syncSnapshotToOwner();
                return;
            }
        }
        if (zain.isDeliverToOwnerAfterMine()) {
            zain.setZainState(ZainState.RETURN_TO_PLAYER);
            zain.setCurrentTask("Returning to deliver " + zain.getDeliverQuery().replace('_', ' '));
            zain.syncSnapshotToOwner();
            return;
        }
        zain.setZainState(ZainState.FOLLOW);
        zain.syncSnapshotToOwner();
    }

    private BlockPos ensureBranchHubInitialized(ServerLevel sl, ZainSavedData data) {
        BlockPos hub = data.getMiningHubPos();
        if (hub == null
            || Math.abs(hub.getY() - zain.blockPosition().getY()) > 12
            || !ZainMiningPlanner.isHubValidForSpec(sl, spec, hub)
            || !spec.resourceKey().equalsIgnoreCase(data.getMiningExpeditionTarget())) {
            hub = zain.blockPosition().immutable();
            data.setMiningHubPos(hub);
            data.setMiningExpeditionTarget(spec.resourceKey());
            data.setMiningAxis(activeTunnelDir().getName().toUpperCase());
            data.setMiningBranchIndex(0);
            data.setMiningBranchDepth(0);
            data.addMemory(MemoryEntry.Category.ADVENTURE,
                "Established organized branch mine hub at " + hub.toShortString() + " for " + spec.resourceKey() + " (" + ZainMiningPlanner.getOreDepthSummary(spec) + ")");
        }
        return hub;
    }

    private void announceStrategyStart(ServerLevel sl, ZainSavedData data) {
        if (zain.isAutonomousTaskActive()) return;
        String res = spec.resourceKey().replace('_', ' ');
        String depthNote = ZainMiningPlanner.getOreDepthSummary(spec);
        switch (strategy) {
            case CAVE_EXPLORE -> sayThrottled(
                res + " ke liye natural caves explore kar raha hoon (" + depthNote + ") — torch aur pickaxe ready hain!",
                "Exploring natural caves for " + res + " (" + depthNote + ") — torches and pickaxe ready!",
                res + " کے لیے غار تلاش کر رہا ہوں (" + depthNote + ")!",
                ZainMood.FOCUSED, 6000L
            );
            case STAIRCASE_DOWN -> sayThrottled(
                res + " " + depthNote + " par sabse zyada milta hai — safe staircase bana kar Y=" + spec.targetY() + " tak ja raha hoon!",
                res + " spawns " + depthNote + " — carving a safe staircase down to Y=" + spec.targetY() + "!",
                res + " کے لیے Y=" + spec.targetY() + " تک سیڑھیاں بنا کر نیچے جا رہا ہوں!",
                ZainMood.FOCUSED, 6000L
            );
            case BRANCH_MINE -> sayThrottled(
                "Organized branch mining shuru (Y=" + zain.blockPosition().getY() + ", 3-block spacing) for " + res + " (" + depthNote + ")!",
                "Starting organized branch mining (Y=" + zain.blockPosition().getY() + ", 3-block spacing) for " + res + " (" + depthNote + ")!",
                res + " کے لیے برانچ مائننگ شروع کر رہا ہوں!",
                ZainMood.FOCUSED, 6000L
            );
            case NETHER_MINE -> sayThrottled(
                "Nether mining shuru Y=15 ke qareeb — lava ke liye alert hoon!",
                "Starting careful Nether mining near Y=15 — watching closely for lava!",
                "نیدر مائننگ شروع کر رہا ہوں — لاوا سے ہوشیار ہوں!",
                ZainMood.CAUTIOUS, 6000L
            );
            default -> {}
        }
    }

    private void updateMiningTaskLabel(String blockPath) {
        int targetCount = zain.getRequestedMineCount();
        zain.setCurrentTask(targetCount > 0
            ? "Mining " + blockPath + " (" + zain.getMinedCountProgress() + "/" + targetCount + ")"
            : "Mining " + blockPath + " [" + strategy.name() + "]");
    }

    private boolean isLegacyTunnelMode() {
        return "tunnel".equalsIgnoreCase(zain.getRequestedMineTarget());
    }

    private Direction activeTunnelDir() {
        if (tunnelDirection == null || tunnelDirection.getAxis().isVertical()) {
            tunnelDirection = horizontalDirectionOf(zain.getDirection());
        }
        return tunnelDirection;
    }

    /**
     * Rotates tunnelDirection only to an untried horizontal direction at the current anchor position,
     * with a short cooldown unless an immediate lava hazard forces a turn. Prevents repeated jitter
     * and back-and-forth direction flipping without a reason.
     */
    private boolean tryRotateTunnelDirection(ServerLevel sl, BlockPos anchor, boolean immediateHazard) {
        long now = sl.getGameTime();
        if (lastTurnAnchorPos == null || lastTurnAnchorPos.distSqr(anchor) >= 9.0) {
            lastTurnAnchorPos = anchor.immutable();
            triedDirMask = 0;
            stairTurnAttempts = 0;
        }
        if (!immediateHazard && (now - lastDirectionChangeTick) < 20L) {
            return true;
        }
        Direction cur = activeTunnelDir();
        triedDirMask |= directionBit(cur);
        Direction candidate = cur.getClockWise();
        for (int i = 0; i < 3; i++) {
            if ((triedDirMask & directionBit(candidate)) == 0) {
                tunnelDirection = candidate;
                lastDirectionChangeTick = now;
                stairTurnAttempts++;
                return true;
            }
            candidate = candidate.getClockWise();
        }
        stairTurnAttempts = 4;
        return false;
    }

    private static int directionBit(Direction dir) {
        return switch (dir) {
            case NORTH -> 1;
            case EAST -> 2;
            case SOUTH -> 4;
            case WEST -> 8;
            default -> 1;
        };
    }

    private Direction horizontalDirectionOf(Direction d) {
        return (d == null || d.getAxis().isVertical()) ? Direction.NORTH : d;
    }

    private Direction parseDirection(String name) {
        if (name == null) return Direction.NORTH;
        return switch (name.trim().toUpperCase()) {
            case "SOUTH" -> Direction.SOUTH;
            case "EAST" -> Direction.EAST;
            case "WEST" -> Direction.WEST;
            default -> Direction.NORTH;
        };
    }

    private BlockPos findNextLegacyTunnelBlock(ServerLevel level, ZainSavedData data) {
        Direction dir = activeTunnelDir();
        BlockPos base = zain.blockPosition().relative(dir);
        BlockPos head = base.above();
        String dimId = level.dimension().location().toString();
        if (level.hasChunkAt(head) && !level.isEmptyBlock(head) && level.getBlockState(head).getDestroySpeed(level, head) >= 0) {
            if (data.isProtectedBlock(dimId, head)) return null;
            if (ZainOreVisibility.isAdjacentToLava(level, head)) {
                handleLavaHazard(level, data, head, level.getGameTime());
                return null;
            }
            return head;
        }
        if (level.hasChunkAt(base) && !level.isEmptyBlock(base) && level.getBlockState(base).getDestroySpeed(level, base) >= 0) {
            if (data.isProtectedBlock(dimId, base)) return null;
            if (ZainOreVisibility.isAdjacentToLava(level, base)) {
                handleLavaHazard(level, data, base, level.getGameTime());
                return null;
            }
            return base;
        }
        return null;
    }

    private void advanceLegacyTunnel(ServerLevel sl) {
        zain.getNavigation().moveTo(
            zain.getX() + activeTunnelDir().getStepX() * 1.2,
            zain.getY(),
            zain.getZ() + activeTunnelDir().getStepZ() * 1.2,
            1.05D
        );
        tunnelSteps++;
        if (tunnelSteps % 6 == 0) placeRealTorch(sl, zain.blockPosition());
        if (tunnelSteps >= 48) {
            zain.sendLocalizedToOwner(
                "Tunnel complete! Safe rasta bana diya.",
                "Tunnel complete! I carved a safe path.",
                "سرنگ مکمل ہو گئی! محفوظ راستہ بنا دیا۔",
                ZainMood.PROUD
            );
            zain.triggerEmote(ZainEmote.CELEBRATE);
            zain.setAutonomousTaskActive(false);
            zain.setZainState(ZainState.FOLLOW);
        }
    }

    private void placeRealTorch(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos) || !level.hasChunkAt(pos.below())) return;
        if (ZainInventoryManager.countItem(zain.getBackpack(), Items.TORCH) <= 0) return;
        if ((level.isEmptyBlock(pos) || level.getBlockState(pos).is(Blocks.CAVE_AIR))
            && level.getBlockState(pos.below()).isSolidRender(level, pos.below())) {
            if (ZainInventoryManager.consumeItem(zain.getBackpack(), Items.TORCH, 1)) {
                level.setBlockAndUpdate(pos, Blocks.TORCH.defaultBlockState());
            }
        }
    }

    private String requiredToolKindForTarget(String reqTarget) {
        String q = reqTarget == null ? "" : reqTarget.toLowerCase();
        if (q.contains("wood") || q.contains("log") || q.contains("tree")) return "axe";
        if (q.contains("dirt") || q.contains("sand") || q.contains("gravel") || q.contains("clay")) return "shovel";
        return "pickaxe";
    }

    private String toolKindForBlock(BlockState state) {
        if (state.is(BlockTags.LOGS) || state.is(BlockTags.MINEABLE_WITH_AXE)) return "axe";
        if (state.is(BlockTags.MINEABLE_WITH_SHOVEL)) return "shovel";
        if (state.is(BlockTags.MINEABLE_WITH_HOE)) return "hoe";
        return "pickaxe";
    }

    private void sayThrottled(String romanUrdu, String en, String ur, ZainMood mood, long cooldownMs) {
        long now = System.currentTimeMillis();
        if (now - lastChatMs < cooldownMs) return;
        lastChatMs = now;
        zain.sendWithVerbosity("normal", romanUrdu, en, ur, mood);
    }
}
