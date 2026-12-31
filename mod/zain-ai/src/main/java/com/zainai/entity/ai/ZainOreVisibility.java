package com.zainai.entity.ai;

import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Strictly legitimate (zero X-ray) block visibility, cave discovery, and safety checks for Zain.
 * - Ores completely encased inside solid stone are NEVER detectable.
 * - Targets must have an exposed face AND clear line-of-sight from Zain's eyes.
 * - Guards against lava, water floods, falling sand/gravel, void drops, and player-protected blocks.
 */
public final class ZainOreVisibility {
    private static final Item[] SEALING_BLOCKS = {
        Items.COBBLESTONE,
        Items.COBBLED_DEEPSLATE,
        Items.NETHERRACK,
        Items.DIRT,
        Items.STONE,
        Items.DEEPSLATE,
        Items.ANDESITE,
        Items.DIORITE,
        Items.GRANITE
    };

    private ZainOreVisibility() {}

    /**
     * Returns true ONLY if at least one adjacent face touches air, cave air, torch, water,
     * or another non-occluding replaceable block. Solidly buried ores always return false.
     */
    public static boolean isExposedToAirOrWater(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.hasChunkAt(pos)) return false;
        for (Direction dir : Direction.values()) {
            BlockPos nPos = pos.relative(dir);
            if (!level.hasChunkAt(nPos)) continue;
            BlockState ns = level.getBlockState(nPos);
            if (ns.isAir()
                || ns.is(Blocks.CAVE_AIR)
                || ns.is(Blocks.TORCH)
                || ns.is(Blocks.WALL_TORCH)
                || ns.is(Blocks.SOUL_TORCH)
                || ns.is(Blocks.LANTERN)
                || ns.getFluidState().is(FluidTags.WATER)
                || !ns.isSolidRender(level, nPos)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Performs a real Minecraft raycast from Zain's eye position to the target block center.
     * Prevents seeing through walls, floors, ceilings, or solid corners.
     */
    public static boolean hasLineOfSight(ServerLevel level, ZainEntity viewer, Vec3 eyePos, BlockPos targetPos) {
        if (level == null || viewer == null || eyePos == null || targetPos == null || !level.hasChunkAt(targetPos)) return false;
        Vec3 targetCenter = new Vec3(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5);
        BlockHitResult hit = level.clip(new ClipContext(
            eyePos,
            targetCenter,
            ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE,
            viewer
        ));
        if (hit.getType() == HitResult.Type.MISS) return true;
        BlockPos hitPos = hit.getBlockPos();
        return hitPos.equals(targetPos);
    }

    /**
     * Combines chunk safety, exposure check, light-based sight range, and real raycast LOS.
     * Dark caves have shorter vision distance unless lit with torches, just like a real player.
     */
    public static boolean isLegitimatelyVisible(ServerLevel level, ZainEntity zain, BlockPos pos) {
        if (level == null || zain == null || pos == null || !level.hasChunkAt(pos)) return false;
        if (!isExposedToAirOrWater(level, pos)) return false;

        double distSq = zain.getEyePosition().distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        int blockLight = Math.max(
            level.getBrightness(LightLayer.BLOCK, pos),
            level.getBrightness(LightLayer.SKY, pos)
        );
        // Check brightness at the exposed neighbor if the ore block itself is opaque (light=0)
        if (blockLight == 0) {
            for (Direction dir : Direction.values()) {
                BlockPos n = pos.relative(dir);
                if (!level.hasChunkAt(n)) continue;
                int nl = Math.max(level.getBrightness(LightLayer.BLOCK, n), level.getBrightness(LightLayer.SKY, n));
                if (nl > blockLight) blockLight = nl;
            }
        }
        double maxSight = blockLight >= 6 ? 14.0 : 8.5;
        if (distSq > maxSight * maxSight) return false;

        return hasLineOfSight(level, zain, zain.getEyePosition(), pos);
    }

    /**
     * Finds the nearest LEGITIMATELY VISIBLE block matching the requested resource within sight range.
     * Never detects hidden/buried ores through solid rock.
     */
    public static BlockPos findBestVisibleTarget(
        ServerLevel level,
        ZainEntity zain,
        String query,
        int maxRadius,
        long gameTime,
        boolean allowBonusValuableOre
    ) {
        if (level == null || zain == null) return null;
        BlockPos origin = zain.blockPosition();
        int r = Math.max(4, Math.min(14, maxRadius));
        int vRange = 6;
        ZainSavedData data = ZainSavedData.get(level);
        Vec3 eye = zain.getEyePosition();

        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -vRange; dy <= vRange; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dz * dz > r * r) continue;
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!level.isInWorldBounds(pos) || !level.hasChunkAt(pos)) continue;
                    if (zain.getCooldowns().isPositionBlocked(pos, gameTime)) continue;
                    if (data.isNearDangerSpot(pos, 3.5) || data.isNearLavaHazard(pos, 2.0)) continue;
                    if (ZainTeamworkCoordinator.isTooCloseToOwnerWork(zain.getOwnerPlayer(), pos)) continue;

                    BlockState st = level.getBlockState(pos);
                    if (st.isAir() || st.getDestroySpeed(level, pos) < 0) continue;
                    if (ZainProgressionHelper.isProtectedPlayerBlock(st)) continue;
                    if (data.isProtectedBlock(level.dimension().location().toString(), pos)) continue;

                    boolean directMatch = matchesTarget(level, st, query);
                    boolean bonusOre = allowBonusValuableOre && isBonusValuableOre(st);
                    if (!directMatch && !bonusOre) continue;

                    // STRICT NO X-RAY: must have exposed face + real line-of-sight!
                    if (!isExposedToAirOrWater(level, pos)) continue;
                    double distSq = eye.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                    if (distSq > r * r) continue;
                    if (!isLegitimatelyVisible(level, zain, pos)) continue;
                    if (isAdjacentToLava(level, pos)) {
                        data.recordLavaHazard(pos);
                        continue;
                    }

                    // Prefer direct matches slightly over bonus veins, and closer blocks first
                    double score = distSq + (directMatch ? 0.0 : 12.0);
                    if (score < bestScore) {
                        bestScore = score;
                        best = pos.immutable();
                    }
                }
            }
        }
        return best;
    }

    public static boolean isBonusValuableOre(BlockState state) {
        if (state == null) return false;
        Block b = state.getBlock();
        return b == Blocks.DIAMOND_ORE
            || b == Blocks.DEEPSLATE_DIAMOND_ORE
            || b == Blocks.ANCIENT_DEBRIS
            || b == Blocks.EMERALD_ORE
            || b == Blocks.DEEPSLATE_EMERALD_ORE
            || b == Blocks.GOLD_ORE
            || b == Blocks.DEEPSLATE_GOLD_ORE
            || b == Blocks.IRON_ORE
            || b == Blocks.DEEPSLATE_IRON_ORE;
    }

    public static boolean matchesTarget(ServerLevel level, BlockState state, String query) {
        if (state == null || state.isAir() || state.getDestroySpeed(level, BlockPos.ZERO) < 0) return false;
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        String q = query == null ? "ore" : query.toLowerCase();
        if (q.equals("oak_log") || q.equals("oak_wood")) return id.equals("oak_log") || id.equals("oak_wood");
        if (q.equals("spruce_log") || q.equals("spruce_wood")) return id.equals("spruce_log") || id.equals("spruce_wood");
        if (q.equals("birch_log") || q.equals("birch_wood")) return id.equals("birch_log") || id.equals("birch_wood");
        if (q.contains("wood") || q.contains("log") || q.contains("tree") || q.contains("لکڑی")) {
            return state.is(BlockTags.LOGS);
        }
        if (q.contains("coal") || q.contains("کوئلہ")) return id.contains("coal_ore");
        if (q.contains("iron") || q.contains("لوہا")) return id.contains("iron_ore");
        if (q.contains("gold") || q.contains("سونا")) return id.contains("gold_ore");
        if (q.contains("diamond") || q.contains("ہیرا")) return id.contains("diamond_ore");
        if (q.contains("copper")) return id.contains("copper_ore");
        if (q.contains("redstone")) return id.contains("redstone_ore");
        if (q.contains("lapis")) return id.contains("lapis_ore");
        if (q.contains("emerald")) return id.contains("emerald_ore");
        if (q.contains("debris") || q.contains("netherite")) return state.is(Blocks.ANCIENT_DEBRIS);
        if (q.contains("quartz")) return state.is(Blocks.NETHER_QUARTZ_ORE);
        if (q.contains("clay")) return state.is(Blocks.CLAY);
        if (q.contains("stone") || q.contains("cobble") || q.contains("پتھر")) {
            return state.is(Blocks.STONE) || state.is(Blocks.COBBLESTONE) || state.is(Blocks.DEEPSLATE) || state.is(Blocks.COBBLED_DEEPSLATE);
        }
        if (q.contains("dirt") || q.contains("grass") || q.contains("mitti")) {
            return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.PODZOL);
        }
        if (q.contains("sand") || q.contains("ret")) {
            return state.is(Blocks.SAND) || state.is(Blocks.RED_SAND);
        }
        if (q.contains("gravel")) {
            return state.is(Blocks.GRAVEL);
        }
        return id.endsWith("_ore") || state.is(Blocks.ANCIENT_DEBRIS) || state.is(BlockTags.LOGS);
    }

    public static boolean isAdjacentToLava(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return false;
        for (Direction dir : Direction.values()) {
            BlockPos n = pos.relative(dir);
            if (!level.hasChunkAt(n)) continue;
            BlockState ns = level.getBlockState(n);
            if (ns.getFluidState().is(FluidTags.LAVA) || ns.is(Blocks.LAVA)) return true;
        }
        return false;
    }

    public static boolean isHazardOverhead(ServerLevel level, BlockPos headPos) {
        if (level == null || headPos == null) return false;
        BlockPos above = headPos.above();
        if (!level.isInWorldBounds(above) || !level.hasChunkAt(above)) return false;
        BlockState st = level.getBlockState(above);
        return st.getFluidState().is(FluidTags.LAVA)
            || st.getFluidState().is(FluidTags.WATER)
            || st.getBlock() instanceof FallingBlock;
    }

    /**
     * Prevents digging straight down into deep cave drops, lava, water floods, or void.
     */
    public static boolean isStepDownUnsafe(ServerLevel level, BlockPos nextFeetPos) {
        if (level == null || nextFeetPos == null) return true;
        if (nextFeetPos.getY() <= level.getMinBuildHeight() + 2) return true;
        BlockPos floor = nextFeetPos.below();
        BlockPos underFloor = floor.below();
        if (!level.hasChunkAt(floor) || !level.hasChunkAt(underFloor)) return true;
        BlockState fs = level.getBlockState(floor);
        BlockState ufs = level.getBlockState(underFloor);
        if (fs.getFluidState().is(FluidTags.LAVA) || ufs.getFluidState().is(FluidTags.LAVA)) return true;
        if (fs.is(Blocks.MAGMA_BLOCK) || fs.is(Blocks.FIRE) || fs.is(Blocks.SOUL_FIRE)) return true;
        if (fs.isAir() && ufs.isAir()) return true; // dangerous drop ahead!
        return false;
    }

    public static boolean isSafeBlockToDig(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.isInWorldBounds(pos) || !level.hasChunkAt(pos)) return false;
        if (pos.getY() <= level.getMinBuildHeight() + 1) return false;
        BlockState st = level.getBlockState(pos);
        if (st.getDestroySpeed(level, pos) < 0) return false;
        if (ZainProgressionHelper.isProtectedPlayerBlock(st)) return false;
        if (ZainSavedData.get(level).isProtectedBlock(level.dimension().location().toString(), pos)) return false;
        if (isAdjacentToLava(level, pos)) return false;
        return true;
    }

    /**
     * Attempts to seal an exposed adjacent lava block using real junk stone/dirt blocks
     * from Zain's backpack — just like a careful Minecraft survival player.
     */
    public static boolean trySealAdjacentLava(ServerLevel level, ZainEntity zain, BlockPos nearPos) {
        if (level == null || zain == null || nearPos == null) return false;
        SimpleContainer bag = zain.getBackpack();
        Block sealBlock = null;
        Item sealItem = null;
        for (Item candidate : SEALING_BLOCKS) {
            if (ZainInventoryManager.countItem(bag, candidate) > 0) {
                Block b = Block.byItem(candidate);
                if (b != Blocks.AIR) {
                    sealBlock = b;
                    sealItem = candidate;
                    break;
                }
            }
        }
        if (sealBlock == null || sealItem == null) return false;

        for (Direction dir : Direction.values()) {
            BlockPos adj = nearPos.relative(dir);
            if (!level.hasChunkAt(adj)) continue;
            BlockState st = level.getBlockState(adj);
            if (st.is(Blocks.LAVA) || st.getFluidState().is(FluidTags.LAVA)) {
                if (ZainInventoryManager.consumeItem(bag, sealItem, 1)) {
                    level.setBlockAndUpdate(adj, sealBlock.defaultBlockState());
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Lightweight, non-X-ray cave entrance / dark opening finder.
     * Samples a coarse ring around Zain looking for real 2-high air/cave_air pockets
     * with lower sky light than surroundings — never peaks inside solid rock!
     */
    public static BlockPos findNearbyCaveOpening(ServerLevel level, ZainEntity zain, ZainSavedData data, int radius) {
        if (level == null || zain == null) return null;
        BlockPos origin = zain.blockPosition();
        int step = 3;
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;

        for (int dx = -radius; dx <= radius; dx += step) {
            for (int dz = -radius; dz <= radius; dz += step) {
                int distSq = dx * dx + dz * dz;
                if (distSq < 16 || distSq > radius * radius) continue;
                for (int dy = -10; dy <= 6; dy += 2) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!level.isInWorldBounds(pos) || !level.hasChunkAt(pos)) continue;
                    if (data.isExploredCaveNear(pos, 16.0) || data.isNearLavaHazard(pos, 6.0)) continue;
                    if (origin.getY() < 56 && data.getMiningHubPos() != null && pos.distSqr(data.getMiningHubPos()) < 64.0) continue;

                    BlockState feet = level.getBlockState(pos);
                    BlockState head = level.getBlockState(pos.above());
                    BlockState floor = level.getBlockState(pos.below());
                    if (!feet.isAir() && !feet.is(Blocks.CAVE_AIR)) continue;
                    if (!head.isAir() && !head.is(Blocks.CAVE_AIR)) continue;
                    if (!floor.isSolidRender(level, pos.below())) continue;
                    if (isAdjacentToLava(level, pos) || isAdjacentToLava(level, pos.below())) continue;

                    int skyLight = level.getBrightness(LightLayer.SKY, pos);
                    boolean isCaveAir = feet.is(Blocks.CAVE_AIR) || head.is(Blocks.CAVE_AIR);
                    boolean darkerOpening = skyLight <= 7;
                    if (!isCaveAir && !darkerOpening) continue;

                    // Prefer real underground openings slightly lower than current Y
                    double depthBonus = (pos.getY() < origin.getY()) ? -24.0 : 0.0;
                    double caveBonus = isCaveAir ? -30.0 : 0.0;
                    double score = distSq + depthBonus + caveBonus;
                    if (score < bestScore) {
                        bestScore = score;
                        best = pos.immutable();
                    }
                }
            }
        }
        return best;
    }

    /**
     * Checks whether Zain is currently standing in a cave or underground tunnel.
     */
    public static boolean isUndergroundOrInCave(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.hasChunkAt(pos)) return false;
        int sky = level.getBrightness(LightLayer.SKY, pos);
        return sky <= 4 || pos.getY() < 56;
    }
}
