package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;

/**
 * Deterministic terrain analyzer & vertical exit planner for Zain's fall recovery system.
 * Scans bounded loaded chunks only when Zain is actually trapped/stuck, never every tick.
 * Prefers natural exits and ladders before pillar climbing or staircase digging.
 */
public final class ZainEscapePlanner {
    public enum Strategy {
        NONE,
        NATURAL_PATH,
        CLIMB_LADDER,
        PILLAR_UP,
        STAIRCASE_BUILD,
        GATHER_BLOCKS
    }

    public record EscapePlan(
        Strategy strategy,
        BlockPos targetPos,
        Direction direction,
        int goalY,
        int estimatedBlocksNeeded,
        String reason
    ) {
        public boolean isValid() {
            return strategy != Strategy.NONE;
        }
    }

    private ZainEscapePlanner() {}

    /**
     * Checks whether Zain is genuinely surrounded by walls (3+ blocked horizontal sides at waist/head).
     */
    public static int countBlockedHorizontalSides(ServerLevel sl, BlockPos feetPos) {
        int blocked = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos side = feetPos.relative(d);
            if (!sl.hasChunkAt(side)) {
                blocked++;
                continue;
            }
            boolean waistSolid = !sl.getBlockState(side).getCollisionShape(sl, side).isEmpty();
            boolean headSolid = !sl.getBlockState(side.above()).getCollisionShape(sl, side.above()).isEmpty();
            if (waistSolid || headSolid) {
                blocked++;
            }
        }
        return blocked;
    }

    /**
     * Estimates the nearest safe surface / escape target Y above Zain within {@code maxHeight}.
     */
    public static int estimateSurfaceGoalY(ServerLevel sl, BlockPos feet, int desiredY, int maxHeight) {
        int capY = Math.min(sl.getMaxBuildHeight() - 3, feet.getY() + Math.max(4, maxHeight));
        if (desiredY > feet.getY() + 1 && desiredY <= capY) {
            return desiredY;
        }
        // Check if sky is visible straight above -> simple pit depth estimate
        int topRim = feet.getY() + 4;
        for (int dy = 2; dy <= Math.min(maxHeight, 16); dy++) {
            BlockPos up = feet.above(dy);
            if (!sl.hasChunkAt(up)) break;
            if (hasSafeAdjacentRim(sl, up)) {
                topRim = up.getY();
                break;
            }
        }
        return Math.min(capY, Math.max(feet.getY() + 3, topRim));
    }

    /**
     * Plans the safest legitimate escape route out of a hole, pit, cave, or walled trap.
     */
    public static EscapePlan planExit(ZainEntity zain, ServerLevel sl, ZainSavedData data, BlockPos desiredTarget) {
        BlockPos feet = zain.blockPosition();
        int radius = ZainConfig.COMMON.escapeScanRadius.get();
        int maxH = ZainConfig.COMMON.maxEscapeHeight.get();
        int desiredY = desiredTarget != null ? desiredTarget.getY() : feet.getY() + 4;
        int goalY = estimateSurfaceGoalY(sl, feet, desiredY, maxH);
        int neededHeight = Math.max(2, goalY - feet.getY());
        int blocksInBag = ZainBlockNavigator.countBuildableBlocks(zain.getBackpack());

        // 1. Prefer an existing reachable natural slope / exit staircase
        BlockPos naturalExit = findNaturalExit(zain, sl, feet, radius, Math.min(goalY, feet.getY() + 12));
        if (naturalExit != null) {
            return new EscapePlan(
                Strategy.NATURAL_PATH,
                naturalExit,
                ZainBlockNavigator.horizontalDirToward(feet, naturalExit),
                naturalExit.getY(),
                0,
                "Found walkable exit path at Y=" + naturalExit.getY()
            );
        }

        // 2. Prefer nearby ladders, vines, or scaffolding leading upward
        BlockPos ladderBase = findNearbyClimbableExit(sl, feet, radius);
        if (ladderBase != null) {
            return new EscapePlan(
                Strategy.CLIMB_LADDER,
                ladderBase,
                ZainBlockNavigator.horizontalDirToward(feet, ladderBase),
                Math.max(feet.getY() + 2, goalY),
                0,
                "Found climbable ladder/vine nearby"
            );
        }

        // 3. Smart Pillar Climbing (only if clear vertical shaft above, safe rim, and real blocks available)
        int shaftClear = measureClearVerticalShaft(sl, feet, neededHeight + 2);
        if (shaftClear >= neededHeight && blocksInBag >= neededHeight) {
            BlockPos rimPos = findSafeRimAtHeight(sl, feet, feet.getY() + neededHeight);
            if (rimPos != null) {
                return new EscapePlan(
                    Strategy.PILLAR_UP,
                    rimPos,
                    ZainBlockNavigator.horizontalDirToward(feet, rimPos),
                    rimPos.getY(),
                    neededHeight,
                    "Clear vertical shaft (" + neededHeight + " blocks to rim, " + blocksInBag + " blocks ready)"
                );
            }
        }

        // 4. Staircase / Ramp construction in safest horizontal direction toward exit/target
        Direction bestDir = chooseBestStaircaseDirection(sl, data, feet, desiredTarget, Math.min(neededHeight, 12));
        if (bestDir != null) {
            int estBlocks = Math.max(2, neededHeight / 2);
            if (blocksInBag > 0 || canDigOwnBlocksForStairs(sl, data, feet, bestDir)) {
                return new EscapePlan(
                    Strategy.STAIRCASE_BUILD,
                    feet.relative(bestDir, Math.min(neededHeight, 10)).above(neededHeight),
                    bestDir,
                    goalY,
                    estBlocks,
                    "Building safe staircase " + bestDir.getName() + " toward Y=" + goalY
                );
            }
        }

        // 5. Out of building blocks — search nearby safe non-protected dirt/stone/wood to gather first
        if (blocksInBag <= 0) {
            BlockPos gatherBlock = findSafeGatherableBlock(sl, data, feet, 5);
            if (gatherBlock != null) {
                return new EscapePlan(
                    Strategy.GATHER_BLOCKS,
                    gatherBlock,
                    ZainBlockNavigator.horizontalDirToward(feet, gatherBlock),
                    goalY,
                    neededHeight,
                    "Gathering real blocks nearby before climbing"
                );
            }
        }

        // Fallback staircase attempt if blocks exist (even if shaft is capped)
        if (blocksInBag > 0 && bestDir != null) {
            return new EscapePlan(
                Strategy.STAIRCASE_BUILD,
                feet.relative(bestDir, 4).above(Math.min(neededHeight, 6)),
                bestDir,
                goalY,
                neededHeight,
                "Attempting fallback staircase exit"
            );
        }

        return new EscapePlan(Strategy.NONE, null, Direction.NORTH, goalY, neededHeight, "No safe escape route found yet");
    }

    /**
     * Searches loaded terrain for a reachable elevated spot with solid safe ground.
     */
    private static BlockPos findNaturalExit(ZainEntity zain, ServerLevel sl, BlockPos feet, int radius, int minGoalY) {
        BlockPos best = null;
        double bestScore = -Double.MAX_VALUE;
        int minGain = Math.max(feet.getY() + 2, minGoalY - 2);
        for (int r = 2; r <= radius; r += 2) {
            for (int dx = -r; dx <= r; dx += 2) {
                for (int dz = -r; dz <= r; dz += 2) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    for (int dy = 2; dy <= 6; dy++) {
                        BlockPos p = feet.offset(dx, dy, dz);
                        if (p.getY() < minGain) continue;
                        if (!sl.hasChunkAt(p)) continue;
                        if (!ZainBlockNavigator.isStandingOnSafeGround(sl, p)) continue;
                        // Verify real walkability via Minecraft pathfinder (bounded, only during planning!)
                        Path path = zain.getNavigation().createPath(p, 1);
                        if (path != null && path.canReach()) {
                            double score = (p.getY() - feet.getY()) * 3.0D - Math.sqrt(dx * dx + dz * dz) * 0.4D;
                            if (sl.canSeeSky(p)) score += 6.0D;
                            if (score > bestScore) {
                                bestScore = score;
                                best = p.immutable();
                            }
                        }
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos findNearbyClimbableExit(ServerLevel sl, BlockPos feet, int radius) {
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -1; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = feet.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    BlockState st = sl.getBlockState(p);
                    if (st.is(Blocks.LADDER) || st.is(Blocks.VINE) || st.is(Blocks.SCAFFOLDING)) {
                        // Ensure it actually climbs at least 2 blocks up
                        BlockState above = sl.getBlockState(p.above());
                        if (above.is(Blocks.LADDER) || above.is(Blocks.VINE) || above.is(Blocks.SCAFFOLDING)
                            || ZainBlockNavigator.isStandingOnSafeGround(sl, p.above(2))) {
                            double d = feet.distSqr(p);
                            if (d < bestDistSq) {
                                bestDistSq = d;
                                best = p.immutable();
                            }
                        }
                    }
                }
            }
        }
        return best;
    }

    public static int measureClearVerticalShaft(ServerLevel sl, BlockPos feet, int maxCheck) {
        int clear = 0;
        for (int dy = 2; dy <= maxCheck + 2; dy++) {
            BlockPos p = feet.above(dy);
            if (!sl.isInWorldBounds(p) || !sl.hasChunkAt(p)) break;
            BlockState st = sl.getBlockState(p);
            if (MinecraftGameKnowledge.isHazardBlock(st) || st.is(Blocks.LAVA) || st.is(Blocks.GRAVEL) || st.is(Blocks.SAND)) {
                break;
            }
            if (!st.getCollisionShape(sl, p).isEmpty()) {
                break;
            }
            clear++;
        }
        return clear;
    }

    public static boolean hasSafeAdjacentRim(ServerLevel sl, BlockPos pos) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos side = pos.relative(d);
            if (ZainBlockNavigator.isStandingOnSafeGround(sl, side)) {
                return true;
            }
        }
        return false;
    }

    public static BlockPos findSafeRimAtHeight(ServerLevel sl, BlockPos feet, int targetY) {
        for (int y = targetY; y <= targetY + 2; y++) {
            BlockPos center = new BlockPos(feet.getX(), y, feet.getZ());
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos side = center.relative(d);
                if (ZainBlockNavigator.isStandingOnSafeGround(sl, side)) {
                    return side.immutable();
                }
            }
        }
        return null;
    }

    private static Direction chooseBestStaircaseDirection(
        ServerLevel sl, ZainSavedData data, BlockPos feet, BlockPos desiredTarget, int depthCheck
    ) {
        String dimId = sl.dimension().location().toString();
        Direction preferred = desiredTarget != null
            ? ZainBlockNavigator.horizontalDirToward(feet, desiredTarget)
            : Direction.NORTH;

        Direction best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            int score = (d == preferred) ? 6 : 0;
            boolean fatal = false;
            for (int step = 1; step <= Math.max(3, Math.min(8, depthCheck)); step++) {
                BlockPos stepFeet = feet.relative(d, step).above(step);
                if (!sl.hasChunkAt(stepFeet) || !sl.isInWorldBounds(stepFeet)) {
                    score -= 10;
                    continue;
                }
                for (int h = 0; h <= 2; h++) {
                    BlockPos p = stepFeet.above(h);
                    BlockState st = sl.getBlockState(p);
                    if (st.is(Blocks.LAVA) || MinecraftGameKnowledge.isHazardBlock(st)) {
                        fatal = true;
                        break;
                    }
                    if (st.getDestroySpeed(sl, p) < 0.0f || st.hasBlockEntity()
                        || ZainProgressionHelper.isProtectedPlayerBlock(st)
                        || data.isProtectedFromBreaking(dimId, p, data.getActiveBuildPlan())) {
                        score -= 40;
                        break;
                    }
                    if (st.isAir() || st.getCollisionShape(sl, p).isEmpty()) {
                        score += 2; // Natural open space = less digging needed!
                    }
                }
                if (fatal) break;
                if (sl.canSeeSky(stepFeet)) score += 10;
            }
            if (!fatal && score > bestScore) {
                bestScore = score;
                best = d;
            }
        }
        return best;
    }

    private static boolean canDigOwnBlocksForStairs(ServerLevel sl, ZainSavedData data, BlockPos feet, Direction dir) {
        BlockPos front = feet.relative(dir);
        if (!sl.hasChunkAt(front)) return false;
        BlockState st = sl.getBlockState(front);
        String dimId = sl.dimension().location().toString();
        return !st.isAir() && st.getDestroySpeed(sl, front) >= 0.0f
            && !st.hasBlockEntity()
            && !ZainProgressionHelper.isProtectedPlayerBlock(st)
            && !data.isProtectedFromBreaking(dimId, front, data.getActiveBuildPlan());
    }

    public static BlockPos findSafeGatherableBlock(ServerLevel sl, ZainSavedData data, BlockPos feet, int radius) {
        String dimId = sl.dimension().location().toString();
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = 0; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx == 0 && dy <= 0 && dz == 0) continue; // never dig directly under own feet
                    BlockPos p = feet.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p) || !sl.isInWorldBounds(p)) continue;
                    BlockState st = sl.getBlockState(p);
                    if (st.isAir() || st.getCollisionShape(sl, p).isEmpty()) continue;
                    if (st.getDestroySpeed(sl, p) < 0.0f || st.hasBlockEntity()) continue;
                    if (st.is(Blocks.SAND) || st.is(Blocks.GRAVEL) || st.is(Blocks.TNT)) continue;
                    if (MinecraftGameKnowledge.isHazardBlock(st) || ZainProgressionHelper.isProtectedPlayerBlock(st)) continue;
                    if (data.isProtectedFromBreaking(dimId, p, data.getActiveBuildPlan())) continue;
                    double d = feet.distSqr(p);
                    if (d < bestDistSq) {
                        bestDistSq = d;
                        best = p.immutable();
                    }
                }
            }
        }
        return best;
    }
}
