package com.zainai.entity.ai;

import com.zainai.data.SkillType;
import com.zainai.entity.ZainEmote;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.EnumSet;

/**
 * Survival Intelligence goal:
 * - Escapes lava, fire, and deep drowning immediately.
 * - Eats real food items from inventory when hungry or injured (saving golden apples for emergencies).
 * - Seeks overhead shelter at night or during thunderstorms when low HP.
 */
public class ZainSurviveGoal extends Goal {
    private final ZainEntity zain;
    private int eatCooldown = 0;

    public ZainSurviveGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE));
    }

    @Override
    public boolean canUse() {
        if (eatCooldown > 0) eatCooldown--;
        if (zain.isOnFire() || zain.isInLava()) return true;
        if (zain.isInWater() && zain.getAirSupply() < 80) return true;
        boolean needsFood = (zain.getFoodLevel() <= 14 || zain.getHealth() < zain.getMaxHealth() * 0.72f)
            && eatCooldown == 0
            && ZainInventoryManager.findFoodSlot(zain.getBackpack(), zain.getHealth() < 8.0f) >= 0;
        if (needsFood) return true;

        // Seek nearby roof cover at night or thunderstorm when hurt
        boolean stormyOrNight = !zain.level().isDay() || zain.level().isThundering();
        return stormyOrNight && zain.getHealth() < 12.0f && !hasOverheadShelter(zain.blockPosition());
    }

    @Override
    public void tick() {
        Level level = zain.level();

        // 1. Escape lava / fire
        if (zain.isInLava() || zain.isOnFire()) {
            BlockPos safe = findNearbyWaterOrSolid(zain.blockPosition());
            if (safe != null) {
                zain.getNavigation().moveTo(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5, 1.35D);
            }
            zain.setMood(ZainMood.WORRIED);
            zain.setCurrentTask("Escaping fire/lava!");
            if (zain.isInLava() && ZainInventoryManager.consumeItem(zain.getBackpack(), Items.WATER_BUCKET, 1)) {
                level.setBlockAndUpdate(zain.blockPosition(), Blocks.WATER.defaultBlockState());
                ItemStack emptyBucket = new ItemStack(Items.BUCKET);
                if (!zain.tryAddToBackpack(emptyBucket)) {
                    zain.spawnAtLocation(emptyBucket);
                }
            }
            return;
        }

        // 2. Eat real food from backpack
        boolean emergency = zain.getHealth() < 8.0f;
        int foodSlot = ZainInventoryManager.findFoodSlot(zain.getBackpack(), emergency);
        if (foodSlot >= 0 && eatCooldown == 0 && (zain.getFoodLevel() <= 14 || zain.getHealth() < zain.getMaxHealth() * 0.72f)) {
            ItemStack food = zain.getBackpack().getItem(foodSlot);
            FoodProperties props = food.getFoodProperties(zain);
            if (props != null) {
                float healMult = zain.getSkills().survivalHealMultiplier();
                zain.setFoodLevel(zain.getFoodLevel() + props.getNutrition());
                zain.heal(Math.max(2.0f, props.getNutrition() * 0.65f * healMult));
                food.shrink(1);
                if (food.isEmpty()) zain.getBackpack().setItem(foodSlot, ItemStack.EMPTY);
                zain.playSound(SoundEvents.GENERIC_EAT, 0.8f, 1.0f);
                zain.triggerEmote(ZainEmote.EAT);
                zain.awardSkillXp(SkillType.SURVIVAL, 8, "ate food to stay healthy");
                eatCooldown = 50;
                zain.setCurrentTask("Eating food to recover");
                return;
            }
        }

        // 3. Surface if running out of air
        if (zain.isInWater() && zain.getAirSupply() < 80) {
            zain.getJumpControl().jump();
            zain.setCurrentTask("Swimming up for air");
            return;
        }

        // 4. Seek shelter block overhead during storm/night when low HP
        BlockPos shelter = findNearbyShelter(zain.blockPosition());
        if (shelter != null) {
            zain.getNavigation().moveTo(shelter.getX() + 0.5, shelter.getY(), shelter.getZ() + 0.5, 1.15D);
            zain.setCurrentTask("Seeking shelter from danger");
        }
    }

    private boolean hasOverheadShelter(BlockPos pos) {
        for (int dy = 2; dy <= 5; dy++) {
            BlockState above = zain.level().getBlockState(pos.above(dy));
            if (above.isSolidRender(zain.level(), pos.above(dy))) return true;
        }
        return false;
    }

    private BlockPos findNearbyShelter(BlockPos center) {
        for (int r = 1; r <= 8; r++) {
            for (int dx = -r; dx <= r; dx += 2) {
                for (int dz = -r; dz <= r; dz += 2) {
                    BlockPos p = center.offset(dx, 0, dz);
                    if (hasOverheadShelter(p) && zain.level().isEmptyBlock(p) && zain.level().isEmptyBlock(p.above())) {
                        return p;
                    }
                }
            }
        }
        return null;
    }

    private BlockPos findNearbyWaterOrSolid(BlockPos center) {
        for (int r = 1; r <= 5; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos p = center.offset(dx, 0, dz);
                    BlockState s = zain.level().getBlockState(p);
                    if (s.is(Blocks.WATER) || (zain.level().isEmptyBlock(p) && !zain.level().getBlockState(p.below()).is(Blocks.LAVA))) {
                        return p;
                    }
                }
            }
        }
        return null;
    }
}
