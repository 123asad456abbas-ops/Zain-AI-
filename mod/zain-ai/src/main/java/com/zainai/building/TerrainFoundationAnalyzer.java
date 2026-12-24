package com.zainai.building;

import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Terrain analysis, ground alignment, foundation support generation, bounded terraforming,
 * architectural stage sorting, and post-build verification for Zain's Builder Intelligence.
 *
 * Strictly protects all previously completed ProtectedStructures from clearing or damage.
 */
public final class TerrainFoundationAnalyzer {
    private static final int MAX_PILLAR_DEPTH = 6;

    public record GroundingResult(
        BuildPlan plan,
        int foundationY,
        int terrainStepsAdded,
        int supportPillarsAdded,
        boolean overlapsProtectedStructure,
        String summary
    ) {}

    public record VerificationReport(
        int expectedBlocks,
        int matchedBlocks,
        int missingBlocks,
        int floatingBlocks,
        String summary
    ) {}

    private TerrainFoundationAnalyzer() {}

    /**
     * Scans terrain beneath the build footprint, determines a grounded foundation Y,
     * checks protected structure overlap, generates bounded terrain clearing/filling and
     * slope support pillars, and re-sorts steps in architectural construction order.
     */
    public static GroundingResult analyzeAndGroundPlan(ServerLevel sl, BuildPlan plan, ZainSavedData data) {
        if (sl == null || plan == null || plan.getSteps().isEmpty()) {
            return new GroundingResult(plan, plan != null ? plan.getOrigin().getY() : 64, 0, 0, false, "No steps to ground.");
        }

        String dimId = sl.dimension().location().toString();
        int maxFootprint = ZainConfig.COMMON.maxBuildFootprintSize.get();
        int maxTerrainMods = ZainConfig.COMMON.maxTerrainModifyBlocks.get();

        // Compute horizontal bounds from existing steps
        int minDx = Integer.MAX_VALUE, maxDx = Integer.MIN_VALUE;
        int minDz = Integer.MAX_VALUE, maxDz = Integer.MIN_VALUE;
        int minDy = Integer.MAX_VALUE;
        for (BuildStep step : plan.getSteps()) {
            minDx = Math.min(minDx, step.getDx());
            maxDx = Math.max(maxDx, step.getDx());
            minDz = Math.min(minDz, step.getDz());
            maxDz = Math.max(maxDz, step.getDz());
            minDy = Math.min(minDy, step.getDy());
        }

        // Clamp scan footprint to configured safety limit
        int spanX = Math.min(maxFootprint - 1, Math.max(0, maxDx - minDx));
        int spanZ = Math.min(maxFootprint - 1, Math.max(0, maxDz - minDz));
        int scanMaxDx = minDx + spanX;
        int scanMaxDz = minDz + spanZ;

        BlockPos origin = plan.getOrigin();
        List<Integer> groundHeights = new ArrayList<>();
        Map<Long, Integer> heightMap = new LinkedHashMap<>();
        boolean overlapsProtected = false;

        for (int dx = minDx; dx <= scanMaxDx; dx++) {
            for (int dz = minDz; dz <= scanMaxDz; dz++) {
                int wx = origin.getX() + dx;
                int wz = origin.getZ() + dz;
                BlockPos probe = new BlockPos(wx, origin.getY(), wz);
                if (!sl.hasChunkAt(probe)) continue;

                int groundY = findSolidGroundY(sl, wx, origin.getY(), wz);
                groundHeights.add(groundY);
                heightMap.put(columnKey(dx, dz), groundY);

                if (data != null && data.isProtectedFromBreaking(dimId, new BlockPos(wx, groundY, wz), plan)) {
                    overlapsProtected = true;
                }
            }
        }

        int foundationY = origin.getY();
        if (!groundHeights.isEmpty()) {
            Collections.sort(groundHeights);
            // Median ground height keeps structures grounded on slopes without burying them
            foundationY = groundHeights.get(groundHeights.size() / 2) + 1;
        }
        BlockPos groundedOrigin = new BlockPos(origin.getX(), foundationY, origin.getZ());

        List<BuildStep> combined = new ArrayList<>();
        int terrainAdded = 0;
        int pillarsAdded = 0;

        // 1. Bounded terrain clearing of grass/foliage/small bumps inside footprint (NEVER touching protected builds!)
        for (int dx = minDx; dx <= scanMaxDx && terrainAdded < maxTerrainMods; dx++) {
            for (int dz = minDz; dz <= scanMaxDz && terrainAdded < maxTerrainMods; dz++) {
                BlockPos floorPos = new BlockPos(groundedOrigin.getX() + dx, foundationY - 1, groundedOrigin.getZ() + dz);
                if (!sl.hasChunkAt(floorPos)) continue;
                if (data != null && data.isProtectedFromBreaking(dimId, floorPos, plan)) continue;

                // Clear small replaceable vegetation/debris inside y=0..1 so door/floor aren't blocked
                for (int clearDy = 0; clearDy <= 1 && terrainAdded < maxTerrainMods; clearDy++) {
                    BlockPos clearPos = groundedOrigin.offset(dx, clearDy, dz);
                    if (data != null && data.isProtectedFromBreaking(dimId, clearPos, plan)) continue;
                    BlockState st = sl.getBlockState(clearPos);
                    if (!st.isAir() && isLightVegetationOrDebris(st)) {
                        combined.add(new BuildStep(dx, clearDy, dz, "minecraft:air", "terrain prep", true, "terrain"));
                        terrainAdded++;
                    }
                }

                // Add cobblestone support pillars underneath base blocks on slopes or shallow water (up to 6 blocks down)
                Integer gY = heightMap.get(columnKey(dx, dz));
                if (gY != null && gY < foundationY - 1) {
                    int drop = Math.min(MAX_PILLAR_DEPTH, (foundationY - 1) - gY);
                    for (int k = 1; k <= drop && terrainAdded < maxTerrainMods; k++) {
                        int dy = -k;
                        BlockPos supPos = groundedOrigin.offset(dx, dy, dz);
                        if (!sl.hasChunkAt(supPos)) continue;
                        if (data != null && data.isProtectedFromBreaking(dimId, supPos, plan)) break;
                        BlockState supState = sl.getBlockState(supPos);
                        if (supState.isAir() || supState.canBeReplaced() || supState.is(Blocks.WATER)) {
                            // Only place support pillars under perimeter/corners or shallow gaps directly under floor
                            boolean isEdge = dx == minDx || dx == scanMaxDx || dz == minDz || dz == scanMaxDz;
                            if (isEdge || k == 1) {
                                combined.add(new BuildStep(dx, dy, dz, "minecraft:cobblestone", "foundation support", false, "foundation"));
                                pillarsAdded++;
                                terrainAdded++;
                            }
                        } else {
                            break;
                        }
                    }
                }
            }
        }

        // 2. Append original steps shifted so lowest step rests on grounded foundationY
        int dyShift = minDy > 0 ? -minDy : 0;
        for (BuildStep step : plan.getSteps()) {
            int adjDy = step.getDy() + dyShift;
            combined.add(new BuildStep(
                step.getDx(), adjDy, step.getDz(),
                step.getBlockId(), step.getNote(), step.isRequiresClearing(), step.getLayer()
            ));
        }

        // 3. Enforce strict architectural build order:
        // terrain -> foundation/support -> floor -> walls/structure -> openings -> roof -> interior/decor -> lighting
        combined.sort(Comparator
            .comparingInt((BuildStep s) -> BuildPlan.stageOrder(s.getLayer()))
            .thenComparingInt(BuildStep::getDy)
            .thenComparingInt(BuildStep::getDx)
            .thenComparingInt(BuildStep::getDz));

        BuildPlan groundedPlan = plan.withRebasedOriginAndSteps(groundedOrigin, combined, foundationY);
        String summary = String.format(
            "Grounded '%s' at Y=%d (terrain prep:%d, slope pillars:%d%s)",
            plan.getName(), foundationY, terrainAdded - pillarsAdded, pillarsAdded,
            overlapsProtected ? ", PROTECTED OVERLAP DETECTED — protected blocks skipped" : ""
        );
        return new GroundingResult(groundedPlan, foundationY, terrainAdded, pillarsAdded, overlapsProtected, summary);
    }

    /**
     * Inspects a completed build against its blueprint without damaging any protected blocks.
     * Reports missing blocks and unsupported/floating non-roof, non-hanging blocks.
     */
    public static VerificationReport inspectCompletedBuild(ServerLevel sl, BuildPlan plan, ZainSavedData data) {
        if (sl == null || plan == null) {
            return new VerificationReport(0, 0, 0, 0, "Inspection skipped.");
        }
        int expected = 0;
        int matched = 0;
        int missing = 0;
        int floating = 0;
        BlockPos origin = plan.getOrigin();

        for (BuildStep step : plan.getSteps()) {
            String baseId = BlueprintParser.stripProperties(step.getBlockId());
            if ("minecraft:air".equals(baseId)) continue;
            BlockPos pos = origin.offset(step.getDx(), step.getDy(), step.getDz());
            if (!sl.hasChunkAt(pos)) continue;
            expected++;

            Block target = BlueprintParser.resolveBlock(baseId);
            BlockState actual = sl.getBlockState(pos);
            if (actual.is(target)) {
                matched++;
                String layer = step.getLayer() == null ? "" : step.getLayer().toLowerCase();
                boolean mayHangOrSpan = layer.contains("roof") || layer.contains("light") || layer.contains("window")
                    || layer.contains("decor") || step.getDy() > 0;
                if (!mayHangOrSpan && sl.hasChunkAt(pos.below()) && sl.getBlockState(pos.below()).isAir()) {
                    floating++;
                }
            } else {
                missing++;
            }
        }
        String summary = String.format(
            "Build check '%s': %d/%d blocks verified (missing:%d, unsupported base:%d)",
            plan.getName(), matched, expected, missing, floating
        );
        return new VerificationReport(expected, matched, missing, floating, summary);
    }

    private static int findSolidGroundY(ServerLevel sl, int wx, int refY, int wz) {
        int startY = Math.min(sl.getMaxBuildHeight() - 2, refY + 8);
        int endY = Math.max(sl.getMinBuildHeight() + 1, refY - 12);
        for (int y = startY; y >= endY; y--) {
            BlockPos p = new BlockPos(wx, y, wz);
            BlockState st = sl.getBlockState(p);
            if (st.isAir() || st.canBeReplaced() || isLightVegetationOrDebris(st)) continue;
            if (st.is(BlockTags.LEAVES) || st.is(Blocks.WATER) || st.is(Blocks.LAVA)) continue;
            if (st.isSolidRender(sl, p) || st.isFaceSturdy(sl, p, net.minecraft.core.Direction.UP)) {
                return y;
            }
        }
        return refY - 1;
    }

    private static boolean isLightVegetationOrDebris(BlockState st) {
        return st.is(Blocks.GRASS) || st.is(Blocks.TALL_GRASS) || st.is(Blocks.FERN)
            || st.is(Blocks.LARGE_FERN) || st.is(Blocks.SNOW) || st.is(Blocks.DEAD_BUSH)
            || st.is(BlockTags.FLOWERS) || st.is(BlockTags.SAPLINGS);
    }

    private static long columnKey(int dx, int dz) {
        return ((long) dx << 32) ^ (dz & 0xFFFFFFFFL);
    }
}
