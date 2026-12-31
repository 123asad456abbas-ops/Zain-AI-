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
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Chicken;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.animal.Rabbit;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;

/**
 * Autonomous self-sufficient food gathering goal:
 * When Zain gets hungry and has NO food in his backpack, he does NOT beg the player.
 * Instead he genuinely:
 *  1. Walks to nearby mature crops or sweet berry bushes, breaks/harvests them for real drops, and picks them up.
 *  2. Or hunts nearby passive food animals (cow, pig, sheep, chicken, rabbit), drops real meat, and walks over to pick it up.
 */
public class ZainFoodGatherGoal extends Goal {
    private final ZainEntity zain;
    private Animal huntTarget;
    private BlockPos cropTarget;
    private BlockPos dropPickupPos;
    private int scanCooldown = 0;
    private int attackCooldown = 0;
    private int pickupWaitTicks = 0;
    private int travelTicks = 0;
    private int startFoodCount = -1;

    public ZainFoodGatherGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!zain.isAutonomous()) return false;
        if (zain.hasPendingChestTask() || zain.getForcedCombatTarget() != null) return false;
        if (zain.getZainState() == ZainState.STAY || zain.getZainState() == ZainState.FIGHT || zain.getZainState() == ZainState.RETURN_TO_PLAYER) return false;
        if (zain.level() instanceof ServerLevel sl && zain.isOwnerCommandActive(sl.getGameTime())) {
            // Only gather food during owner command if truly starving with zero food
            if (ZainInventoryManager.findFoodSlot(zain.getBackpack(), true) >= 0 || zain.getFoodLevel() > 6) return false;
        }
        int foodCount = ZainResourcePlanner.countAllFood(zain.getBackpack());
        int minFood = ZainConfig.COMMON.minFoodTarget.get();
        boolean needsEmergencyFood = foodCount == 0 && (zain.getFoodLevel() <= 14 || zain.getHealth() < zain.getMaxHealth() * 0.65F);
        boolean needsProactiveFood = foodCount < minFood
            && (zain.getZainState() == ZainState.FOLLOW || zain.getZainState() == ZainState.EXPLORE);
        if (!needsEmergencyFood && !needsProactiveFood) return false;
        int leasePrio = needsEmergencyFood ? 62 : 46;
        if (zain.level() instanceof ServerLevel sl
            && !com.zainai.brain.ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "food", leasePrio, sl.getGameTime())) {
            return false;
        }
        if (scanCooldown > 0) {
            scanCooldown--;
            return false;
        }
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (!zain.isAutonomous()) return false;
        if (zain.hasPendingChestTask() || zain.getForcedCombatTarget() != null) return false;
        if (zain.getZainState() == ZainState.STAY || zain.getZainState() == ZainState.FIGHT || zain.getZainState() == ZainState.RETURN_TO_PLAYER) return false;
        if (dropPickupPos != null && pickupWaitTicks > 0) return true;
        if (ZainResourcePlanner.countAllFood(zain.getBackpack()) >= ZainConfig.COMMON.minFoodTarget.get()
            && huntTarget == null && cropTarget == null) {
            return false;
        }
        return huntTarget != null || cropTarget != null;
    }

    @Override
    public void start() {
        startFoodCount = ZainResourcePlanner.countAllFood(zain.getBackpack());
        if (zain.level() instanceof ServerLevel sl) {
            boolean emergency = startFoodCount == 0
                && (zain.getFoodLevel() <= 14 || zain.getHealth() < zain.getMaxHealth() * 0.65F);
            int leasePrio = emergency ? 62 : 46;
            com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "food", leasePrio, "food:gather", "food", "gather edible food", sl.getGameTime(), 500);
        }
    }

    @Override
    public void stop() {
        if (zain.level() instanceof ServerLevel sl) {
            int nowFood = ZainResourcePlanner.countAllFood(zain.getBackpack());
            if (startFoodCount >= 0 && nowFood > startFoodCount) {
                com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
                    zain.getUUID(), com.zainai.data.ZainSavedData.get(sl), "food:gather", true,
                    "+" + (nowFood - startFoodCount) + " food", sl.getGameTime());
            }
            com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "food", sl.getGameTime(), "food gathering stopped");
        }
        startFoodCount = -1;
        huntTarget = null;
        cropTarget = null;
        dropPickupPos = null;
        pickupWaitTicks = 0;
        travelTicks = 0;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        if (attackCooldown > 0) attackCooldown--;

        // Phase 1: walk to real dropped food items so Zain physically picks them up
        if (dropPickupPos != null) {
            if (pickupWaitTicks-- > 0) {
                long nowTick = sl.getGameTime();
                List<ItemEntity> drops = ZainInventoryManager.findPickupableDrops(sl, dropPickupPos, 4.5, nowTick);
                if (!drops.isEmpty()) {
                    ItemEntity nearest = drops.get(0);
                    zain.getNavigation().moveTo(nearest, 1.28D);
                    zain.setCurrentTask("Picking up gathered food");
                    return;
                }
            }
            dropPickupPos = null;
            pickupWaitTicks = 0;
        }

        // Phase 2: acquire a food source if none is selected
        if (cropTarget == null && (huntTarget == null || !huntTarget.isAlive())) {
            scanCooldown = 30;
            cropTarget = findNearbyFoodCrop(sl, zain.blockPosition());
            if (cropTarget != null) {
                zain.setCurrentTask("Foraging crops for food");
                zain.setMood(ZainMood.FOCUSED);
                travelTicks = 0;
            } else {
                huntTarget = findNearbyFoodAnimal(sl);
                if (huntTarget != null) {
                    zain.setCurrentTask("Hunting " + huntTarget.getType().getDescription().getString() + " for food");
                    zain.setMood(ZainMood.FOCUSED);
                    travelTicks = 0;
                    if (ZainResourcePlanner.countAllFood(zain.getBackpack()) == 0) {
                        zain.sendLocalizedToOwner(
                            "Bhook lagi hai — main khud shikaar kar ke khana jama kar raha hoon!",
                            "I'm getting hungry — hunting some food myself!",
                            "بھوک لگی ہے — میں خود کھانا جمع کر رہا ہوں!",
                            ZainMood.FOCUSED
                        );
                    }
                } else {
                    com.zainai.data.ZainSavedData failData = com.zainai.data.ZainSavedData.get(sl);
                    failData.recordGoalFailure("gather_food");
                    com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
                        zain.getUUID(), failData, "food:gather", false, "no crops or food animals nearby", sl.getGameTime());
                    com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(
                        zain.getUUID(), "food", sl.getGameTime(), "no nearby food");
                    return;
                }
            }
        }

        // Phase 3: harvest mature crop or sweet berry bush with real world drops
        if (cropTarget != null) {
            if (!sl.hasChunkAt(cropTarget)) {
                cropTarget = null;
                return;
            }
            BlockState st = sl.getBlockState(cropTarget);
            if (!isFoodPlant(st)) {
                cropTarget = null;
                return;
            }
            double distSq = zain.distanceToSqr(cropTarget.getX() + 0.5, cropTarget.getY() + 0.5, cropTarget.getZ() + 0.5);
            zain.getLookControl().setLookAt(cropTarget.getX() + 0.5, cropTarget.getY() + 0.5, cropTarget.getZ() + 0.5);
            if (distSq > 6.25) {
                zain.getNavigation().moveTo(cropTarget.getX() + 0.5, cropTarget.getY(), cropTarget.getZ() + 0.5, 1.24D);
                if (++travelTicks > 140) {
                    cropTarget = null;
                    travelTicks = 0;
                }
                return;
            }
            if (!st.is(Blocks.SWEET_BERRY_BUSH)) {
                ZainInventoryManager.equipBestToolForMineTarget(zain, "hoe");
            }
            zain.swing(InteractionHand.MAIN_HAND);
            if (st.is(Blocks.SWEET_BERRY_BUSH) && st.hasProperty(SweetBerryBushBlock.AGE)) {
                int age = st.getValue(SweetBerryBushBlock.AGE);
                int amount = (age >= 3 ? 2 : 1) + sl.random.nextInt(2);
                net.minecraft.world.level.block.Block.popResource(
                    sl, cropTarget, new ItemStack(net.minecraft.world.item.Items.SWEET_BERRIES, amount));
                sl.setBlock(cropTarget, st.setValue(SweetBerryBushBlock.AGE, 1), 2);
            } else {
                // Real Minecraft block break with authentic entity drops on ground
                sl.destroyBlock(cropTarget, true, zain);
            }
            zain.awardSkillXp(SkillType.SURVIVAL, 8, "foraged food");
            dropPickupPos = cropTarget.immutable();
            pickupWaitTicks = 45;
            cropTarget = null;
            travelTicks = 0;
            return;
        }

        // Phase 4: hunt passive food animal like a real survival player
        if (huntTarget != null && huntTarget.isAlive()) {
            // Equip best melee weapon for hunting (Sword preferred over Axe)
            ZainInventoryManager.equipBestCombatWeapon(zain, huntTarget);
            zain.getLookControl().setLookAt(huntTarget, 30.0F, 30.0F);
            double dist = zain.distanceTo(huntTarget);
            zain.getNavigation().moveTo(huntTarget, 1.32D);
            zain.setSprinting(dist > 4.0);
            if (dist <= 3.0 && attackCooldown <= 0) {
                zain.swing(InteractionHand.MAIN_HAND);
                zain.doHurtTarget(huntTarget);
                attackCooldown = zain.getMainHandItem().getItem() instanceof net.minecraft.world.item.SwordItem ? 12
                    : zain.getMainHandItem().getItem() instanceof net.minecraft.world.item.AxeItem ? 22 : 14;
                if (!huntTarget.isAlive()) {
                    dropPickupPos = huntTarget.blockPosition().immutable();
                    pickupWaitTicks = 30;
                    huntTarget = null;
                    zain.setSprinting(false);
                    zain.awardSkillXp(SkillType.SURVIVAL, 12, "hunted food");
                }
            } else if (++travelTicks > 260) {
                huntTarget = null;
                zain.setSprinting(false);
                travelTicks = 0;
            }
        }
    }

    private BlockPos findNearbyFoodCrop(ServerLevel level, BlockPos center) {
        int r = Math.min(14, ZainConfig.COMMON.scanRadiusBlocks.get());
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    if (!isFoodPlant(level.getBlockState(pos))) continue;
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

    private boolean isFoodPlant(BlockState st) {
        if (st.getBlock() instanceof CropBlock crop && crop.isMaxAge(st)) return true;
        return st.is(Blocks.SWEET_BERRY_BUSH)
            && st.hasProperty(SweetBerryBushBlock.AGE)
            && st.getValue(SweetBerryBushBlock.AGE) >= 2;
    }

    private Animal findNearbyFoodAnimal(ServerLevel level) {
        int r = Math.min(20, ZainConfig.COMMON.scanRadiusBlocks.get() + 6);
        List<Animal> animals = level.getEntitiesOfClass(
            Animal.class,
            zain.getBoundingBox().inflate(r, 6, r),
            a -> a.isAlive() && !a.isBaby() && !a.isPersistenceRequired()
                && !a.hasCustomName() && !a.isLeashed()
                && (a instanceof Cow || a instanceof Pig || a instanceof Sheep
                    || a instanceof Chicken || a instanceof Rabbit)
        );
        if (animals.isEmpty()) return null;
        animals.sort(Comparator.comparingDouble(zain::distanceToSqr));
        return animals.get(0);
    }
}
