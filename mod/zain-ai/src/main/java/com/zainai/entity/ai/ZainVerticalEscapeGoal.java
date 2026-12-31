package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.MemoryEntry;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.EnumSet;

/**
 * Smart Fall Recovery & Vertical Escape Goal:
 * - Automatically detects when Zain falls into a hole, cave, pit, or walled enclosure,
 *   or stays stuck repeating failed jumps/navigation.
 * - Plans the safest legitimate escape (Natural Path -> Ladder/Vine -> Pillar Up -> Staircase -> Gather Blocks).
 * - Uses ONLY real Minecraft movement, block placement, and block breaking (never free blocks!).
 * - Saves active recovery state across world restarts and resumes Zain's exact interrupted objective.
 * - Never teleports by default (only if allowEmergencyEscapeTeleport is explicitly enabled as last resort).
 */
public class ZainVerticalEscapeGoal extends Goal {
    private final ZainEntity zain;
    private ZainEscapePlanner.EscapePlan activePlan = null;

    private BlockPos lastCheckPos = BlockPos.ZERO;
    private int stuckTicks = 0;
    private int scanCooldown = 0;
    private int stepCooldown = 0;
    private int progressFailTicks = 0;
    private int lastProgressY = Integer.MIN_VALUE;
    private int replanCount = 0;
    private boolean restoredFromSave = false;

    public ZainVerticalEscapeGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!ZainConfig.COMMON.enableSmartFallRecovery.get()) return false;
        if (!(zain.level() instanceof ServerLevel sl)) return false;

        // Yield immediately to live emergencies (fire/lava/drowning/active combat)
        if (zain.isInLava() || zain.isOnFire() || (zain.isInWater() && zain.getAirSupply() < 80)) return false;
        if (zain.getTarget() != null && zain.getTarget().isAlive()) return false;

        ZainSavedData data = ZainSavedData.get(sl);

        // 1. Resume active persisted recovery task after a world restart!
        if (data.isEscapeActive() && !restoredFromSave) {
            restoredFromSave = true;
            restorePlanFromSave(sl, data);
            return activePlan != null && activePlan.isValid();
        }
        if (data.isEscapeActive()) {
            return true;
        }

        // Respect explicit STAY mode when no recovery is active
        if (zain.getZainState() == ZainState.STAY) {
            stuckTicks = 0;
            return false;
        }

        // Throttled stuck/pit detection (avoid heavy scans every tick)
        if (scanCooldown > 0) {
            scanCooldown--;
            return false;
        }

        BlockPos cur = zain.blockPosition();
        if (!cur.equals(lastCheckPos)) {
            lastCheckPos = cur;
            stuckTicks = Math.max(0, stuckTicks - 2);
            return false;
        }

        // Check whether Zain is actively trying to reach somewhere higher or is walled in
        BlockPos desiredTarget = resolveDesiredTarget();
        boolean tryingToMove = desiredTarget != null && zain.distanceToSqr(
            desiredTarget.getX() + 0.5D, desiredTarget.getY(), desiredTarget.getZ() + 0.5D) > 9.0D;
        boolean belowTarget = desiredTarget != null && cur.getY() <= desiredTarget.getY() - 2;
        int blockedSides = ZainEscapePlanner.countBlockedHorizontalSides(sl, cur);
        boolean walledIn = blockedSides >= 3;
        boolean stuckMoving = tryingToMove || zain.horizontalCollision || walledIn;

        if (!stuckMoving && !belowTarget) {
            stuckTicks = 0;
            return false;
        }

        stuckTicks += walledIn ? 2 : 1;
        int threshold = ZainConfig.COMMON.stuckDetectionTicks.get();
        if (stuckTicks < threshold) {
            return false;
        }

        // Avoid re-scanning repeatedly if already on flat open surface and path is fine
        if (!walledIn && !belowTarget && !zain.getNavigation().isStuck()) {
            stuckTicks = 0;
            scanCooldown = 30;
            return false;
        }

        // Plan the safest exit right now
        ZainEscapePlanner.EscapePlan plan = ZainEscapePlanner.planExit(zain, sl, data, desiredTarget);
        if (!plan.isValid()) {
            scanCooldown = 40;
            stuckTicks = 0;
            return false;
        }

        this.activePlan = plan;
        this.progressFailTicks = 0;
        this.lastProgressY = cur.getY();
        this.replanCount = 0;
        this.stuckTicks = 0;
        data.beginEscape(
            plan.strategy().name(),
            cur,
            plan.goalY(),
            plan.direction().name(),
            zain.getZainState().name(),
            zain.getCurrentTask()
        );
        com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
            zain.getUUID(), "escape", 90, "escape", plan.strategy().name(), "exit pit safely", sl.getGameTime(), 300
        );
        zain.setMood(ZainMood.FOCUSED);
        zain.setCurrentTask("Escaping pit (" + plan.strategy().name() + ")");
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (!ZainConfig.COMMON.enableSmartFallRecovery.get()) return false;
        if (!(zain.level() instanceof ServerLevel sl)) return false;
        if (zain.isInLava() || zain.isOnFire() || (zain.isInWater() && zain.getAirSupply() < 80)) return false;
        if (zain.getTarget() != null && zain.getTarget().isAlive()) return false;
        return ZainSavedData.get(sl).isEscapeActive() && activePlan != null;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        ZainSavedData data = ZainSavedData.get(sl);
        if (!data.isEscapeActive()) return;

        if (activePlan == null || !activePlan.isValid()) {
            restorePlanFromSave(sl, data);
            if (activePlan == null || !activePlan.isValid()) {
                handleFailedEscape(sl, data);
                return;
            }
        }

        BlockPos cur = zain.blockPosition();
        if (stepCooldown > 0) stepCooldown--;

        // Success check: safely out of the pit at or above goal Y with safe ground & headroom!
        boolean reachedHeight = cur.getY() >= activePlan.goalY();
        boolean safeNow = ZainBlockNavigator.isStandingOnSafeGround(sl, cur);
        int sidesNow = ZainEscapePlanner.countBlockedHorizontalSides(sl, cur);
        if (reachedHeight && safeNow && sidesNow <= 2 && activePlan.strategy() != ZainEscapePlanner.Strategy.GATHER_BLOCKS) {
            completeEscapeAndResume(sl, data, cur);
            return;
        }

        // Track vertical progress so Zain never loops uselessly
        if (cur.getY() > lastProgressY) {
            lastProgressY = cur.getY();
            progressFailTicks = 0;
        } else {
            progressFailTicks++;
        }
        if (progressFailTicks >= 90) {
            replanOrFail(sl, data, cur);
            return;
        }

        switch (activePlan.strategy()) {
            case NATURAL_PATH -> tickNaturalPath(sl, data, cur);
            case CLIMB_LADDER -> tickClimbLadder(sl, data, cur);
            case PILLAR_UP -> tickPillarUp(sl, data, cur);
            case STAIRCASE_BUILD -> tickStaircaseBuild(sl, data, cur);
            case GATHER_BLOCKS -> tickGatherBlocks(sl, data, cur);
            default -> replanOrFail(sl, data, cur);
        }
    }

    private void tickNaturalPath(ServerLevel sl, ZainSavedData data, BlockPos cur) {
        BlockPos dest = activePlan.targetPos();
        if (dest == null || !sl.hasChunkAt(dest)) {
            replanOrFail(sl, data, cur);
            return;
        }
        zain.getNavigation().moveTo(dest.getX() + 0.5D, dest.getY(), dest.getZ() + 0.5D, 1.22D);
        if (zain.horizontalCollision && zain.onGround()) {
            zain.getJumpControl().jump();
        }
        zain.setCurrentTask("Walking out via safe slope (Y=" + dest.getY() + ")");
        if (cur.distSqr(dest) <= 4.0D && ZainBlockNavigator.isStandingOnSafeGround(sl, cur)) {
            completeEscapeAndResume(sl, data, cur);
        }
    }

    private void tickClimbLadder(ServerLevel sl, ZainSavedData data, BlockPos cur) {
        BlockPos lad = activePlan.targetPos();
        if (lad == null || !sl.hasChunkAt(lad)) {
            replanOrFail(sl, data, cur);
            return;
        }
        if (zain.onClimbable()) {
            zain.setDeltaMovement(zain.getDeltaMovement().x * 0.45D, 0.24D, zain.getDeltaMovement().z * 0.45D);
            zain.setCurrentTask("Climbing ladder/vine out of pit");
            if (ZainEscapePlanner.hasSafeAdjacentRim(sl, cur)) {
                BlockPos rim = ZainEscapePlanner.findSafeRimAtHeight(sl, cur, cur.getY());
                if (rim != null) {
                    zain.getNavigation().moveTo(rim.getX() + 0.5D, rim.getY(), rim.getZ() + 0.5D, 1.15D);
                }
            }
            return;
        }
        zain.getNavigation().moveTo(lad.getX() + 0.5D, lad.getY(), lad.getZ() + 0.5D, 1.18D);
        if (cur.distSqr(lad) <= 2.25D && zain.onGround()) {
            zain.getJumpControl().jump();
        }
    }

    private void tickPillarUp(ServerLevel sl, ZainSavedData data, BlockPos cur) {
        // Check right beside us each step — if we reached a safe rim early, step off immediately!
        BlockPos rim = ZainEscapePlanner.findSafeRimAtHeight(sl, cur, cur.getY());
        if (rim != null && cur.getY() >= (data.getEscapeOriginPos() != null ? data.getEscapeOriginPos().getY() + 2 : cur.getY())) {
            zain.getNavigation().moveTo(rim.getX() + 0.5D, rim.getY(), rim.getZ() + 0.5D, 1.22D);
            if (cur.distSqr(rim) <= 2.25D && ZainBlockNavigator.isStandingOnSafeGround(sl, cur)) {
                completeEscapeAndResume(sl, data, cur);
                return;
            }
            zain.setCurrentTask("Stepping onto safe ledge");
            return;
        }

        if (stepCooldown > 0) return;

        // Check if we still have blocks & headroom above
        if (ZainBlockNavigator.findBuildableBlockSlot(zain.getBackpack()) < 0
            || ZainEscapePlanner.measureClearVerticalShaft(sl, cur, 2) < 1) {
            replanOrFail(sl, data, cur);
            return;
        }
        if (!zain.onGround()) return;

        // Genuine jump + place 1 real block underneath feet!
        zain.getLookControl().setLookAt(cur.getX() + 0.5D, cur.getY() - 0.5D, cur.getZ() + 0.5D);
        zain.getJumpControl().jump();
        zain.setDeltaMovement(0.0D, 0.42D, 0.0D);
        zain.setPos(cur.getX() + 0.5D, cur.getY() + 1.02D, cur.getZ() + 0.5D);
        if (ZainBlockNavigator.placeRealBlockAt(zain, sl, cur)) {
            data.updateEscapeProgress("PILLAR_UP", activePlan.direction().name(), activePlan.goalY(), 1, replanCount);
            stepCooldown = 10;
            progressFailTicks = 0;
            zain.setCurrentTask("Pillar climbing out (Y=" + (cur.getY() + 1) + "/" + activePlan.goalY() + ")");
        } else {
            replanOrFail(sl, data, cur);
        }
    }

    private void tickStaircaseBuild(ServerLevel sl, ZainSavedData data, BlockPos cur) {
        if (stepCooldown > 0) return;
        Direction dir = activePlan.direction();
        BlockPos nextFeet = cur.relative(dir).above();
        BlockPos nextSupport = cur.relative(dir);
        BlockPos curHead = cur.above(2);
        BlockPos nextHead = nextFeet.above();

        // 1. Ensure headroom directly above current feet before jumping up
        if (!sl.isEmptyBlock(curHead) && !sl.getBlockState(curHead).getCollisionShape(sl, curHead).isEmpty()) {
            if (ZainBlockNavigator.tryMineSafeEscapeBlock(zain, sl, curHead)) {
                stepCooldown = 8;
                progressFailTicks = 0;
                zain.setCurrentTask("Clearing headroom for escape stairs");
                return;
            }
            replanOrFail(sl, data, cur);
            return;
        }

        // 2. Clear blocking waist/head blocks of the next stair step
        for (BlockPos toClear : new BlockPos[]{nextFeet, nextHead}) {
            if (sl.hasChunkAt(toClear) && !sl.getBlockState(toClear).getCollisionShape(sl, toClear).isEmpty()) {
                if (ZainBlockNavigator.tryMineSafeEscapeBlock(zain, sl, toClear)) {
                    stepCooldown = 8;
                    progressFailTicks = 0;
                    zain.setCurrentTask("Digging escape staircase (" + dir.getName() + ")");
                    return;
                }
                replanOrFail(sl, data, cur);
                return;
            }
        }

        // 3. Place real solid step block if missing underneath nextFeet
        if (sl.hasChunkAt(nextSupport) && sl.getBlockState(nextSupport).getCollisionShape(sl, nextSupport).isEmpty()) {
            if (ZainBlockNavigator.placeRealBlockAt(zain, sl, nextSupport)) {
                data.updateEscapeProgress("STAIRCASE_BUILD", dir.name(), activePlan.goalY(), 1, replanCount);
                stepCooldown = 7;
                progressFailTicks = 0;
                zain.setCurrentTask("Placing escape stair block");
                return;
            }
            replanOrFail(sl, data, cur);
            return;
        }

        // 4. Jump & step onto the prepared staircase step!
        zain.getLookControl().setLookAt(nextFeet.getX() + 0.5D, nextFeet.getY() + 0.5D, nextFeet.getZ() + 0.5D);
        if (zain.onGround()) {
            zain.getJumpControl().jump();
            zain.setDeltaMovement(dir.getStepX() * 0.22D, 0.42D, dir.getStepZ() * 0.22D);
        }
        zain.getNavigation().moveTo(nextFeet.getX() + 0.5D, nextFeet.getY(), nextFeet.getZ() + 0.5D, 1.2D);
        stepCooldown = 10;
        zain.setCurrentTask("Climbing escape staircase (Y=" + nextFeet.getY() + "/" + activePlan.goalY() + ")");
    }

    private void tickGatherBlocks(ServerLevel sl, ZainSavedData data, BlockPos cur) {
        if (ZainBlockNavigator.countBuildableBlocks(zain.getBackpack()) >= 4) {
            replanOrFail(sl, data, cur); // Immediately re-plan climb with newly gathered blocks!
            return;
        }
        if (stepCooldown > 0) return;
        BlockPos mineTarget = activePlan.targetPos();
        if (mineTarget == null || cur.distSqr(mineTarget) > 36.0D || sl.getBlockState(mineTarget).isAir()) {
            mineTarget = ZainEscapePlanner.findSafeGatherableBlock(sl, data, cur, 5);
            if (mineTarget == null) {
                replanOrFail(sl, data, cur);
                return;
            }
            activePlan = new ZainEscapePlanner.EscapePlan(
                ZainEscapePlanner.Strategy.GATHER_BLOCKS, mineTarget, activePlan.direction(),
                activePlan.goalY(), activePlan.estimatedBlocksNeeded(), "Gathering blocks to escape"
            );
        }
        if (cur.distSqr(mineTarget) > 12.25D) {
            zain.getNavigation().moveTo(mineTarget.getX() + 0.5D, mineTarget.getY(), mineTarget.getZ() + 0.5D, 1.15D);
            return;
        }
        if (ZainBlockNavigator.tryMineSafeEscapeBlock(zain, sl, mineTarget)) {
            stepCooldown = 10;
            progressFailTicks = 0;
            zain.setCurrentTask("Gathering blocks for escape (" + ZainBlockNavigator.countBuildableBlocks(zain.getBackpack()) + ")");
        } else {
            replanOrFail(sl, data, cur);
        }
    }

    private void replanOrFail(ServerLevel sl, ZainSavedData data, BlockPos cur) {
        replanCount++;
        progressFailTicks = 0;
        if (replanCount > 5) {
            handleFailedEscape(sl, data);
            return;
        }
        ZainEscapePlanner.EscapePlan next = ZainEscapePlanner.planExit(zain, sl, data, resolveDesiredTarget());
        if (next.isValid()) {
            this.activePlan = next;
            data.updateEscapeProgress(next.strategy().name(), next.direction().name(), next.goalY(), 0, replanCount);
            zain.setCurrentTask("Re-planning escape: " + next.strategy().name());
        } else {
            handleFailedEscape(sl, data);
        }
    }

    private void handleFailedEscape(ServerLevel sl, ZainSavedData data) {
        BlockPos origin = data.getEscapeOriginPos() != null ? data.getEscapeOriginPos() : zain.blockPosition();
        data.recordTrapAvoidSpot(origin);

        // Emergency teleport ONLY if explicitly enabled in config as absolute last resort!
        if (ZainConfig.COMMON.allowEmergencyEscapeTeleport.get()) {
            BlockPos surface = sl.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, zain.blockPosition());
            if (ZainBlockNavigator.isStandingOnSafeGround(sl, surface)) {
                zain.teleportTo(surface.getX() + 0.5D, surface.getY(), surface.getZ() + 0.5D);
                completeEscapeAndResume(sl, data, surface);
                return;
            }
        }

        // Otherwise stop cleanly, preserve memory, and inform owner once without looping
        data.finishEscape("Escape paused after repeated attempts at " + origin.toShortString());
        com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(zain.getUUID(), data, "escape:pit", false, "no exit at " + origin.toShortString(), sl.getGameTime());
        com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "escape", sl.getGameTime(), "escape paused");
        activePlan = null;
        replanCount = 0;
        scanCooldown = 100;
        zain.sendLocalizedToOwner(
            "Dost main yahan " + origin.toShortString() + " par phas gaya hoon — thode blocks ya rasta bana doge?",
            "Hey, I'm trapped at " + origin.toShortString() + " with no safe exit — could you toss some blocks or dig a step?",
            "دوست میں یہاں " + origin.toShortString() + " پر پھنس گیا ہوں — تھوڑے بلاکس یا راستہ بنا دو گے؟",
            ZainMood.WORRIED
        );
    }

    private void completeEscapeAndResume(ServerLevel sl, ZainSavedData data, BlockPos safePos) {
        BlockPos origin = data.getEscapeOriginPos();
        if (origin != null) {
            data.recordTrapAvoidSpot(origin);
        }
        String summary = "Escaped via " + data.getEscapeStrategy()
            + " using " + data.getEscapeBlocksUsed() + " blocks -> Y=" + safePos.getY();
        data.finishEscape(summary);
        data.addMemory(MemoryEntry.Category.ADVENTURE, summary);
        String dimId = sl.dimension().location().toString();
        long day = ZainCampaignManager.getWorldDay(sl);
        if (origin != null) {
            data.recordDangerLocation("pit_hazard", dimId, origin, day);
        }
        data.addJournalEntry(new com.zainai.brain.ZainBrainCore.JournalEntry(
            com.zainai.brain.ZainBrainCore.JournalType.NAV_FAIL, summary, dimId, origin != null ? origin : safePos, day));
        zain.awardSkillXp(com.zainai.data.SkillType.NAVIGATION, 10, "recovered from pit/fall");

        // Restore exact interrupted task & state so Zain never forgets his previous objective
        String resumeStateName = data.getEscapeResumeState();
        String resumeTask = data.getEscapeResumeTask();
        try {
            ZainState resume = ZainState.valueOf(resumeStateName);
            if (resume != ZainState.STAY) {
                zain.setZainState(resume);
            }
        } catch (IllegalArgumentException ignored) {}
        if (resumeTask != null && !resumeTask.isBlank()) {
            zain.setCurrentTask(resumeTask);
        } else {
            zain.setCurrentTask("Back on safe ground");
        }

        com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(zain.getUUID(), data, "escape:pit", true, "reached Y=" + safePos.getY(), sl.getGameTime());
        com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "escape", sl.getGameTime(), "escape complete");
        activePlan = null;
        replanCount = 0;
        progressFailTicks = 0;
        stuckTicks = 0;
        scanCooldown = 40;
        zain.setMood(ZainMood.PROUD);
    }

    private void restorePlanFromSave(ServerLevel sl, ZainSavedData data) {
        if (!data.isEscapeActive()) return;
        ZainEscapePlanner.Strategy strat;
        try {
            strat = ZainEscapePlanner.Strategy.valueOf(data.getEscapeStrategy());
        } catch (IllegalArgumentException e) {
            strat = ZainEscapePlanner.Strategy.NONE;
        }
        Direction dir;
        try {
            dir = Direction.valueOf(data.getEscapeDirection());
        } catch (IllegalArgumentException e) {
            dir = Direction.NORTH;
        }
        if (strat == ZainEscapePlanner.Strategy.NONE) {
            this.activePlan = ZainEscapePlanner.planExit(zain, sl, data, resolveDesiredTarget());
            return;
        }
        BlockPos cur = zain.blockPosition();
        BlockPos target = strat == ZainEscapePlanner.Strategy.GATHER_BLOCKS
            ? ZainEscapePlanner.findSafeGatherableBlock(sl, data, cur, 5)
            : cur.relative(dir, 4).above(Math.max(1, data.getEscapeGoalY() - cur.getY()));
        this.activePlan = new ZainEscapePlanner.EscapePlan(
            strat, target, dir, data.getEscapeGoalY(), 4, "Resumed after restart"
        );
        this.lastProgressY = cur.getY();
    }

    private BlockPos resolveDesiredTarget() {
        Player owner = zain.getOwnerPlayer();
        ZainState st = zain.getZainState();
        if ((st == ZainState.FOLLOW || st == ZainState.RETURN_TO_PLAYER) && owner != null && owner.isAlive()) {
            return owner.blockPosition();
        }
        if (zain.level() instanceof ServerLevel sl) {
            BlockPos home = ZainSavedData.get(sl).getHome(sl.dimension().location().toString());
            if (home != null && (st == ZainState.BUILD || st == ZainState.CRAFT || st == ZainState.EXPLORE)) {
                return home;
            }
        }
        return owner != null && owner.isAlive() ? owner.blockPosition() : null;
    }

    @Override
    public void stop() {
        // Note: do NOT wipe ZainSavedData.escapeActive here so world restarts or brief combat interruptions resume cleanly!
        if (zain.level() instanceof ServerLevel sl) {
            com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "escape", sl.getGameTime(), "escape goal stopped");
        }
        zain.getNavigation().stop();
    }
}
