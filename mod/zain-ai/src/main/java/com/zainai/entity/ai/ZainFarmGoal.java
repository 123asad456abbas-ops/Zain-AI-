package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.SkillType;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;

import net.minecraft.world.entity.item.ItemEntity;

import java.util.EnumSet;
import java.util.List;

/**
 * Real farming goal: harvests mature crops with authentic world drops,
 * walks to pick them up, and replants matching seeds automatically.
 */
public class ZainFarmGoal extends Goal {
    private final ZainEntity zain;
    private BlockPos targetCrop;
    private BlockPos dropPickupPos;
    private Block pendingReplantBlock;
    private int pickupWaitTicks = 0;
    private int scanCooldown = 0;
    private int harvestedThisRun = 0;
    private int replantedThisRun = 0;
    private int travelTicks = 0;

    public ZainFarmGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (zain.getZainState() != ZainState.FARM) return false;
        if (zain.level() instanceof ServerLevel sl
            && !com.zainai.brain.ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "farm", 48, sl.getGameTime())) {
            return false;
        }
        return true;
    }

    @Override
    public void start() {
        if (zain.level() instanceof ServerLevel sl) {
            com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "farm", 48, "farm:crops", "crops", "harvest & replant ripe crops", sl.getGameTime(), 600);
        }
    }

    @Override
    public void stop() {
        if (zain.level() instanceof ServerLevel sl) {
            com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "farm", sl.getGameTime(), "farming stopped");
        }
        targetCrop = null;
        dropPickupPos = null;
        pendingReplantBlock = null;
        pickupWaitTicks = 0;
        travelTicks = 0;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;

        // Walk over to collect dropped crop/seed entities first, then replant from real backpack
        if (dropPickupPos != null) {
            if (pickupWaitTicks-- > 0) {
                long nowTick = sl.getGameTime();
                List<ItemEntity> drops = ZainInventoryManager.findPickupableDrops(sl, dropPickupPos, 4.5, nowTick);
                if (!drops.isEmpty()) {
                    zain.getNavigation().moveTo(drops.get(0), 1.26D);
                    zain.setCurrentTask("Picking up harvested crops");
                    return;
                }
            }
            if (pendingReplantBlock instanceof CropBlock crop && sl.hasChunkAt(dropPickupPos) && sl.isEmptyBlock(dropPickupPos)) {
                Item seed = getSeedForCrop(pendingReplantBlock);
                if (seed != null && ZainInventoryManager.consumeItem(zain.getBackpack(), seed, 1)) {
                    sl.setBlockAndUpdate(dropPickupPos, crop.getStateForAge(0));
                    replantedThisRun++;
                }
            }
            dropPickupPos = null;
            pendingReplantBlock = null;
            pickupWaitTicks = 0;
        }

        if (targetCrop == null || !sl.hasChunkAt(targetCrop) || !isMatureCrop(sl.getBlockState(targetCrop))) {
            travelTicks = 0;
            if (--scanCooldown > 0) return;
            scanCooldown = Math.max(8, ZainConfig.COMMON.aiScanCooldownTicks.get() / 2);
            targetCrop = findMatureCrop(sl, zain.blockPosition());
            if (targetCrop == null) {
                com.zainai.data.ZainSavedData farmData = com.zainai.data.ZainSavedData.get(sl);
                if (harvestedThisRun > 0) {
                    farmData.recordRoutineCompleted("FARMING", sl.getGameTime());
                    farmData.completeSharedProject("Farm harvest");
                    com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
                        zain.getUUID(), farmData, "farm:crops", true,
                        "harvested " + harvestedThisRun + ", replanted " + replantedThisRun + " crops",
                        sl.getGameTime());
                } else {
                    com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
                        zain.getUUID(), farmData, "farm:crops", false, "no mature crops found nearby", sl.getGameTime());
                }
                com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "farm", sl.getGameTime(), "farming run complete");
                if (zain.isResumeBuildWhenGathered()) {
                    com.zainai.building.BuildPlan plan = farmData.getActiveBuildPlan();
                    int got = harvestedThisRun;
                    harvestedThisRun = 0;
                    replantedThisRun = 0;
                    zain.setResumeBuildWhenGathered(false);
                    zain.setAutonomousTaskActive(false);
                    if (got > 0 && plan != null && plan.isApproved() && !plan.isComplete()) {
                        zain.setZainState(ZainState.BUILD);
                        zain.setCurrentTask("Resuming " + plan.getName());
                        zain.syncSnapshotToOwner();
                        return;
                    }
                }
                harvestedThisRun = 0;
                replantedThisRun = 0;
                zain.setAutonomousTaskActive(false);
                zain.setCurrentTask("All nearby crops checked");
                zain.setZainState(ZainState.FOLLOW);
                return;
            }
            zain.setCurrentTask("Harvesting & replanting crops");
        }

        double distSq = zain.distanceToSqr(targetCrop.getX() + 0.5, targetCrop.getY() + 0.5, targetCrop.getZ() + 0.5);
        if (distSq > 6.25) {
            if (++travelTicks > 140) {
                com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
                    zain.getUUID(), com.zainai.data.ZainSavedData.get(sl), "farm:crops", false,
                    "navigation: unreachable crop at " + targetCrop.toShortString(), sl.getGameTime());
                targetCrop = null;
                travelTicks = 0;
                zain.getNavigation().stop();
                zain.setAutonomousTaskActive(false);
                zain.setZainState(ZainState.FOLLOW);
                return;
            }
            zain.getNavigation().moveTo(targetCrop.getX() + 0.5, targetCrop.getY(), targetCrop.getZ() + 0.5, 1.24D);
            return;
        }
        travelTicks = 0;

        BlockState state = sl.getBlockState(targetCrop);
        if (state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state)) {
            zain.swing(InteractionHand.MAIN_HAND);
            // Authentic Minecraft block break: drops fall in world to be picked up!
            net.minecraft.world.level.block.Block.dropResources(state, sl, targetCrop, sl.getBlockEntity(targetCrop), zain, zain.getMainHandItem().copy());
            sl.destroyBlock(targetCrop, false, zain);
            // Replant immediately if Zain already carries a spare seed for this crop
            Item immediateSeed = getSeedForCrop(state.getBlock());
            if (immediateSeed != null && ZainInventoryManager.consumeItem(zain.getBackpack(), immediateSeed, 1)) {
                sl.setBlockAndUpdate(targetCrop, crop.getStateForAge(0));
                pendingReplantBlock = null;
                replantedThisRun++;
            } else {
                pendingReplantBlock = state.getBlock();
            }
            dropPickupPos = targetCrop.immutable();
            pickupWaitTicks = 22;
            harvestedThisRun++;
            zain.awardSkillXp(SkillType.SURVIVAL, 10, "harvested & replanted crop");
            zain.awardSkillXp(SkillType.FARMING, 12, "harvested & replanted crop");
            zain.setMood(ZainMood.CHEERFUL);
        }
        targetCrop = null;
    }

    private BlockPos findMatureCrop(ServerLevel level, BlockPos center) {
        int r = Math.min(12, ZainConfig.COMMON.scanRadiusBlocks.get());
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    if (!isMatureCrop(level.getBlockState(pos))) continue;
                    double d = center.distSqr(pos);
                    if (d < bestDistSq) {
                        bestDistSq = d;
                        best = pos.immutable();
                    }
                }
            }
        }
        return best;
    }

    private boolean isMatureCrop(BlockState state) {
        return state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state);
    }

    private Item getSeedForCrop(Block block) {
        if (block == Blocks.WHEAT) return Items.WHEAT_SEEDS;
        if (block == Blocks.CARROTS) return Items.CARROT;
        if (block == Blocks.POTATOES) return Items.POTATO;
        if (block == Blocks.BEETROOTS) return Items.BEETROOT_SEEDS;
        return null;
    }
}
