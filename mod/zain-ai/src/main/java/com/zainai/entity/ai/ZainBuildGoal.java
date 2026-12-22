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
    private String lastMissingNotice = "";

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

            if (!sl.hasChunkAt(worldPos)) {
                zain.getNavigation().moveTo(worldPos.getX() + 0.5, worldPos.getY(), worldPos.getZ() + 0.5, 1.1D);
                zain.setCurrentTask("Approaching build site");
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
                    if (blockItem != null && blockItem != net.minecraft.world.item.Items.AIR) {
                        boolean consumed = ZainInventoryManager.consumeItem(zain.getBackpack(), blockItem, 1);
                        if (!consumed && tryConvertMatchingLogForPlank(blockItem)) {
                            consumed = ZainInventoryManager.consumeItem(zain.getBackpack(), blockItem, 1);
                        }
                        if (!consumed && strict) {
                            String missingId = BlueprintParser.stripProperties(step.getBlockId());
                            String missingName = missingId.replace("minecraft:", "");
                            int remainingNeed = countRemainingNeeded(plan, missingId, blockItem);
                            if (tryDispatchPhysicalGather(missingName, remainingNeed)) {
                                stepCooldown = 40;
                                return;
                            }
                            zain.setCurrentTask("Need " + missingName + " in backpack");
                            if (!missingName.equals(lastMissingNotice)) {
                                lastMissingNotice = missingName;
                                zain.sendLocalizedToOwner(
                                    "Build rok kar wait kar raha hoon — mujhe " + remainingNeed + "x " + missingName + " chahiye! (Ye block auto-mine nahi ho sakta, craft karo ya backpack mein daal do)",
                                    "Paused build — I need " + remainingNeed + "x " + missingName + " in my backpack! (Not directly gatherable nearby — craft it or place it in my bag)",
                                    "تعمیر رکی ہے — بیگ میں " + remainingNeed + "x " + missingName + " چاہیے!",
                                    ZainMood.CAUTIOUS
                                );
                            }
                            stepCooldown = 60;
                            return;
                        }
                    }
                    lastMissingNotice = "";
                    Direction facing = computeOutwardFacing(plan, step);
                    boolean hasExplicitProps = step.getBlockId().indexOf('[') >= 0;
                    BlockState placedState = hasExplicitProps
                        ? BlueprintParser.resolveState(step.getBlockId())
                        : orientBlockState(sl, worldPos, block.defaultBlockState(), facing);
                    sl.setBlockAndUpdate(worldPos, placedState);

                    if (block instanceof DoorBlock && sl.isEmptyBlock(worldPos.above())) {
                        BlockState upperHalf = placedState.setValue(
                            BlockStateProperties.DOUBLE_BLOCK_HALF,
                            DoubleBlockHalf.UPPER
                        );
                        sl.setBlockAndUpdate(worldPos.above(), upperHalf);
                    } else if (block instanceof BedBlock) {
                        Direction bedFacing = placedState.hasProperty(BedBlock.FACING)
                            ? placedState.getValue(BedBlock.FACING)
                            : facing;
                        BlockPos headPos = worldPos.relative(bedFacing);
                        if (sl.isEmptyBlock(headPos)) {
                            sl.setBlockAndUpdate(worldPos, placedState.setValue(BedBlock.PART, BedPart.FOOT));
                            sl.setBlockAndUpdate(headPos, placedState.setValue(BedBlock.PART, BedPart.HEAD));
                        }
                    }

                    SoundType st = placedState.getSoundType(sl, worldPos, zain);
                    sl.playSound(null, worldPos, st.getPlaceSound(), SoundSource.BLOCKS, 0.7f, 1.0f);
                    zain.swing(InteractionHand.MAIN_HAND);
                    data.recordBuiltBlock(worldPos, step.getBlockId());
                    ZainEconomyManager.recordConsumedCategory(sl, "build_blocks", 1);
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
            zain.sendLocalizedToOwner(
                "Build ke liye ye saman pehle jama karna hoga: " + missing + ". Collect karo ya mere bag mein rakh do!",
                "Need these materials before finishing: " + missing + ". Gather them or put them in my backpack!",
                "تعمیر کے لیے یہ سامان درکار ہے: " + missing,
                ZainMood.CURIOUS
            );
        }
    }

    private int countRemainingNeeded(BuildPlan plan, String blockId, Item item) {
        String targetBase = BlueprintParser.stripProperties(blockId);
        int total = 0;
        for (int i = plan.getCurrentIndex(); i < plan.getSteps().size(); i++) {
            BuildStep st = plan.getSteps().get(i);
            if (targetBase.equals(BlueprintParser.stripProperties(st.getBlockId()))) total++;
        }
        int have = ZainInventoryManager.countItem(zain.getBackpack(), item);
        return Math.max(1, Math.min(64, total - have));
    }

    private boolean tryDispatchPhysicalGather(String missingName, int needCount) {
        if (!zain.isAutonomous()) return false;
        String m = missingName.toLowerCase(java.util.Locale.ROOT);

        // Farming-gathered materials (crops, wheat, hay)
        if (m.contains("wheat") || m.contains("hay") || m.contains("carrot") || m.contains("potato") || m.contains("beetroot")) {
            zain.setResumeBuildWhenGathered(true);
            zain.setZainState(ZainState.FARM);
            zain.setCurrentTask("Farming " + missingName + " for build");
            zain.sendLocalizedToOwner(
                "Build ke liye " + needCount + "x " + missingName + " kam hai — khud farming karne ja raha hoon!",
                "Need " + needCount + "x " + missingName + " for the build — going to farm it myself!",
                "تعمیر کے لیے " + missingName + " کم ہے، فارمنگ کرنے جا رہا ہوں!",
                ZainMood.FOCUSED
            );
            return true;
        }

        // Mining/chopping-gathered materials
        String mineTarget = null;
        int mineCount = needCount;
        if (m.endsWith("_planks")) {
            String woodType = m.replace("_planks", "");
            mineTarget = woodType + "_log";
            mineCount = Math.max(1, (needCount + 3) / 4); // 1 log crafts 4 planks
        } else if (m.endsWith("_log") || m.endsWith("_wood") || m.contains("stripped_") || m.endsWith("_door") || m.endsWith("_fence") || m.endsWith("_stairs") || m.endsWith("_slab")) {
            if (m.contains("cobble") || m.contains("stone") || m.contains("deepslate")) {
                mineTarget = "stone";
            } else if (m.contains("oak") && !m.contains("dark_oak")) {
                mineTarget = "oak_log";
            } else if (m.contains("spruce")) {
                mineTarget = "spruce_log";
            } else if (m.contains("birch")) {
                mineTarget = "birch_log";
            } else {
                mineTarget = "wood";
            }
        } else if (m.contains("cobblestone") || m.equals("stone") || m.contains("deepslate") || m.contains("stone_brick")) {
            mineTarget = "stone";
        } else if (m.contains("dirt") || m.contains("grass_block")) {
            mineTarget = "dirt";
        } else if (m.contains("sand")) {
            mineTarget = "sand";
        } else if (m.contains("gravel")) {
            mineTarget = "gravel";
        } else if (m.contains("iron")) {
            mineTarget = "iron";
        } else if (m.contains("coal")) {
            mineTarget = "coal";
        } else if (m.contains("gold")) {
            mineTarget = "gold";
        }

        if (mineTarget == null) return false;
        zain.setResumeBuildWhenGathered(true);
        zain.setRequestedMineTarget(mineTarget);
        zain.setRequestedMineCount(mineCount);
        zain.setZainState(ZainState.MINE);
        zain.setCurrentTask("Gathering " + mineCount + "x " + mineTarget + " for build");
        zain.sendLocalizedToOwner(
            "Build ke liye " + missingName + " khatam hai — main khud " + mineCount + "x " + mineTarget.replace('_', ' ') + " mine/collect kar ke wapas build continue karunga!",
            "Out of " + missingName + " — going to physically gather " + mineCount + "x " + mineTarget.replace('_', ' ') + " and then resume building!",
            "تعمیر کے لیے " + missingName + " کم ہے — خود جمع کر کے واپس بناؤں گا!",
            ZainMood.FOCUSED
        );
        return true;
    }

    private boolean tryConvertMatchingLogForPlank(Item target) {
        Item[][] pairs = {
            { net.minecraft.world.item.Items.OAK_PLANKS, net.minecraft.world.item.Items.OAK_LOG },
            { net.minecraft.world.item.Items.SPRUCE_PLANKS, net.minecraft.world.item.Items.SPRUCE_LOG },
            { net.minecraft.world.item.Items.BIRCH_PLANKS, net.minecraft.world.item.Items.BIRCH_LOG },
            { net.minecraft.world.item.Items.JUNGLE_PLANKS, net.minecraft.world.item.Items.JUNGLE_LOG },
            { net.minecraft.world.item.Items.ACACIA_PLANKS, net.minecraft.world.item.Items.ACACIA_LOG },
            { net.minecraft.world.item.Items.DARK_OAK_PLANKS, net.minecraft.world.item.Items.DARK_OAK_LOG },
            { net.minecraft.world.item.Items.MANGROVE_PLANKS, net.minecraft.world.item.Items.MANGROVE_LOG },
            { net.minecraft.world.item.Items.CHERRY_PLANKS, net.minecraft.world.item.Items.CHERRY_LOG }
        };
        for (Item[] p : pairs) {
            if (target == p[0] && ZainInventoryManager.consumeItem(zain.getBackpack(), p[1], 1)) {
                net.minecraft.world.item.ItemStack crafted = new net.minecraft.world.item.ItemStack(p[0], 4);
                if (!zain.tryAddToBackpack(crafted)) {
                    zain.spawnAtLocation(crafted);
                }
                return true;
            }
        }
        return false;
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
                if (sl.hasChunkAt(behind) && sl.getBlockState(behind).isFaceSturdy(sl, behind, dir)) {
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
        if (zain.level() instanceof ServerLevel sl) {
            data.recordRoutineCompleted("BUILDING_STORAGE", sl.getGameTime());
        }
        data.completeSharedProject(plan.getName());
        data.completePromise(plan.getName());
        data.incrementSharedWinsCount();
        data.incrementStructuresBuilt();
        data.completeMission("build_structure");
        data.setActiveBuildPlan(null);
        zain.awardSkillXp(SkillType.BUILDING, 40, "completed " + plan.getName());
        zain.addFriendship(15);
        zain.setMood(ZainMood.PROUD);
        zain.triggerEmote(com.zainai.entity.ZainEmote.CELEBRATE);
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
