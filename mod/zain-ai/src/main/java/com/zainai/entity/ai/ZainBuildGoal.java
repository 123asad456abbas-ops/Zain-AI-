package com.zainai.entity.ai;

import com.zainai.building.BlueprintParser;
import com.zainai.building.BuildPlan;
import com.zainai.building.BuildStep;
import com.zainai.config.ZainConfig;
import com.zainai.data.MemoryEntry;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.util.EnumSet;
import java.util.Map;

/**
 * Executes BuildPlans block-by-block in the real Minecraft world:
 * - Enforces explicit permission gate for large structures or block destruction.
 * - Checks and reports missing materials before starting construction.
 * - Properly orients doors, chests, furnaces, ladders, stairs, and beds.
 * - Consumes real items from Zain's backpack when present and records built blocks for correction learning.
 */
public class ZainBuildGoal extends Goal {
    private final ZainEntity zain;
    private int stepCooldown = 0;
    private BlockPos alertedOrigin = null;

    public ZainBuildGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!(zain.level() instanceof ServerLevel sl)) return false;
        BuildPlan plan = ZainSavedData.get(sl).getActiveBuildPlan();
        return zain.getZainState() == ZainState.BUILD && plan != null && plan.isApproved() && !plan.isComplete();
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        ZainSavedData data = ZainSavedData.get(sl);
        BuildPlan plan = data.getActiveBuildPlan();
        if (plan == null || !plan.isApproved()) return;

        if (plan.isComplete()) {
            finishPlan(data, plan);
            return;
        }

        if (!plan.getOrigin().equals(alertedOrigin)) {
            alertedOrigin = plan.getOrigin();
            reportMissingMaterials(plan);
        }

        if (stepCooldown > 0) {
            stepCooldown--;
            return;
        }

        int maxPerTick = ZainConfig.COMMON.maxBlocksPerBuildTick.get();
        int placedThisCycle = 0;

        while (placedThisCycle < maxPerTick && !plan.isComplete()) {
            BuildStep step = plan.peekNextStep();
            if (step == null) break;

            BlockPos worldPos = plan.getOrigin().offset(step.getDx(), step.getDy(), step.getDz());
            double distSq = zain.distanceToSqr(worldPos.getX() + 0.5, worldPos.getY() + 0.5, worldPos.getZ() + 0.5);
            if (distSq > 36.0) {
                zain.getNavigation().moveTo(worldPos.getX() + 0.5, worldPos.getY(), worldPos.getZ() + 0.5, 1.15D);
                zain.setCurrentTask("Walking to build " + plan.getName());
                return;
            }

            zain.getLookControl().setLookAt(worldPos.getX() + 0.5, worldPos.getY() + 0.5, worldPos.getZ() + 0.5);
            BlockState existing = sl.getBlockState(worldPos);

            if ("minecraft:air".equals(step.getBlockId()) || step.isRequiresClearing()) {
                if (!existing.isAir()) {
                    sl.destroyBlock(worldPos, true, zain);
                }
            } else {
                Block block = BlueprintParser.resolveBlock(step.getBlockId());
                if (existing.getBlock() != block) {
                    Item blockItem = block.asItem();
                    boolean strict = ZainConfig.COMMON.strictSurvivalBuilding.get();
                    if (blockItem != null && !ZainInventoryManager.isRareItem(blockItem)) {
                        boolean consumed = ZainInventoryManager.consumeItem(zain.getBackpack(), blockItem, 1);
                        if (!consumed && strict) {
                            zain.setCurrentTask("Waiting for " + step.getBlockId().replace("minecraft:", ""));
                            stepCooldown = 40;
                            return;
                        }
                    }
                    Direction facing = computeOutwardFacing(plan, step);
                    BlockState placedState = orientBlockState(sl, worldPos, block.defaultBlockState(), facing);
                    sl.setBlockAndUpdate(worldPos, placedState);

                    if (block instanceof DoorBlock && sl.isEmptyBlock(worldPos.above())) {
                        BlockState upperHalf = placedState.setValue(
                            BlockStateProperties.DOUBLE_BLOCK_HALF,
                            DoubleBlockHalf.UPPER
                        );
                        sl.setBlockAndUpdate(worldPos.above(), upperHalf);
                    } else if (block instanceof BedBlock) {
                        BlockPos headPos = worldPos.relative(facing);
                        if (sl.isEmptyBlock(headPos)) {
                            sl.setBlockAndUpdate(worldPos, placedState.setValue(BedBlock.PART, BedPart.FOOT));
                            sl.setBlockAndUpdate(headPos, placedState.setValue(BedBlock.PART, BedPart.HEAD));
                        }
                    }

                    SoundType st = placedState.getSoundType(sl, worldPos, zain);
                    sl.playSound(null, worldPos, st.getPlaceSound(), SoundSource.BLOCKS, 0.7f, 1.0f);
                    zain.swing(InteractionHand.MAIN_HAND);
                    data.recordBuiltBlock(worldPos, step.getBlockId());
                    zain.awardSkillXp(SkillType.BUILDING, 5, "placed block in " + plan.getName());
                }
            }

            plan.advanceStep();
            data.setDirty();
            placedThisCycle++;
            zain.setCurrentTask("Building " + plan.getName() + " (" + plan.getCurrentIndex() + "/" + plan.getSteps().size() + ")");
        }

        if (plan.isComplete()) {
            finishPlan(data, plan);
        } else {
            stepCooldown = zain.getSkills().buildCooldownTicks();
        }
    }

    private void reportMissingMaterials(BuildPlan plan) {
        StringBuilder missing = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, Integer> entry : plan.getMaterialCounts().entrySet()) {
            Block b = BlueprintParser.resolveBlock(entry.getKey());
            Item item = b.asItem();
            if (item == null) continue;
            int have = ZainInventoryManager.countItem(zain.getBackpack(), item);
            int need = entry.getValue();
            if (have < need) {
                if (shown >= 4) {
                    missing.append("...");
                    break;
                }
                if (!missing.isEmpty()) missing.append(", ");
                missing.append(need - have).append("x ").append(entry.getKey().replace("minecraft:", ""));
                shown++;
            }
        }
        if (!missing.isEmpty()) {
            zain.sendChatToOwner(
                "Note: Backpack me thoda saman kam hai (" + missing + "). Main build start kar raha hoon, baad me add kar sakte ho!",
                ZainMood.CURIOUS,
                "roman_urdu"
            );
        }
    }

    private Direction computeOutwardFacing(BuildPlan plan, BuildStep step) {
        int centerX = plan.getWidth() / 2;
        int centerZ = plan.getDepth() / 2;
        int rx = step.getDx() - centerX;
        int rz = step.getDz() - centerZ;
        if (Math.abs(rx) >= Math.abs(rz)) {
            return rx >= 0 ? Direction.EAST : Direction.WEST;
        }
        return rz >= 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private BlockState orientBlockState(ServerLevel sl, BlockPos pos, BlockState state, Direction outward) {
        Block block = state.getBlock();
        if (block instanceof DoorBlock && state.hasProperty(DoorBlock.FACING)) {
            return state.setValue(DoorBlock.FACING, outward);
        }
        if (block instanceof ChestBlock && state.hasProperty(ChestBlock.FACING)) {
            return state.setValue(ChestBlock.FACING, outward.getOpposite());
        }
        if (block instanceof AbstractFurnaceBlock && state.hasProperty(AbstractFurnaceBlock.FACING)) {
            return state.setValue(AbstractFurnaceBlock.FACING, outward.getOpposite());
        }
        if (block instanceof LadderBlock && state.hasProperty(LadderBlock.FACING)) {
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos behind = pos.relative(dir.getOpposite());
                if (sl.getBlockState(behind).isFaceSturdy(sl, behind, dir)) {
                    return state.setValue(LadderBlock.FACING, dir);
                }
            }
            return state.setValue(LadderBlock.FACING, outward.getOpposite());
        }
        if (block instanceof StairBlock && state.hasProperty(StairBlock.FACING)) {
            return state.setValue(StairBlock.FACING, outward.getOpposite());
        }
        if (block instanceof BedBlock && state.hasProperty(BedBlock.FACING)) {
            return state.setValue(BedBlock.FACING, outward);
        }
        return state;
    }

    private void finishPlan(ZainSavedData data, BuildPlan plan) {
        alertedOrigin = null;
        data.addMemory(MemoryEntry.Category.BUILD,
            "Built " + plan.getName() + " (" + plan.getSteps().size() + " blocks) at " + plan.getOrigin().toShortString());
        data.setActiveBuildPlan(null);
        zain.awardSkillXp(SkillType.BUILDING, 40, "completed " + plan.getName());
        zain.addFriendship(15);
        zain.setMood(ZainMood.PROUD);
        zain.setZainState(ZainState.FOLLOW);
        zain.setCurrentTask("Finished " + plan.getName() + "!");
        zain.sendLocalizedToOwner(
            "Done! " + plan.getName() + " tayyar hai! Koi change chahiye to batao.",
            "Done! " + plan.getName() + " is ready! Tell me if you want any changes.",
            "مکمل! " + plan.getName() + " تیار ہے!",
            ZainMood.PROUD
        );
        zain.syncSnapshotToOwner();
    }
}
