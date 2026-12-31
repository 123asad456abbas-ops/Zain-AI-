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
        boolean needsPotion = zain.getHealth() < zain.getMaxHealth() * 0.48f
            && eatCooldown == 0
            && ZainInventoryManager.findHealingPotionSlot(zain.getBackpack()) >= 0;
        if (needsPotion) return true;
        int foodLevel = zain.getFoodLevel();
        boolean needsFood = (foodLevel <= 14
                || (zain.getHealth() < zain.getMaxHealth() * 0.72f && foodLevel <= 18)
                || (zain.getHealth() < 8.0f && foodLevel < 20))
            && eatCooldown == 0
            && ZainInventoryManager.findFoodSlot(zain.getBackpack(), zain.getHealth() < 8.0f) >= 0;
        if (needsFood) return true;

        // Seek nearby roof cover at night or thunderstorm when hurt
        boolean stormyOrNight = !zain.level().isDay() || zain.level().isThundering();
        return stormyOrNight && zain.getHealth() < 12.0f && !hasOverheadShelter(zain.blockPosition());
    }

    @Override
    public void start() {
        if (zain.level() instanceof net.minecraft.server.level.ServerLevel sl) {
            com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "survive", 100, "survive:emergency", "self", "stabilize health/hazards", sl.getGameTime(), 200);
        }
    }

    @Override
    public void stop() {
        if (zain.level() instanceof net.minecraft.server.level.ServerLevel sl) {
            com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "survive", sl.getGameTime(), "survival goal ended");
        }
    }

    @Override
    public void tick() {
        Level level = zain.level();
        if (level instanceof net.minecraft.server.level.ServerLevel sl) {
            com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "survive", 100, "survive:emergency", "self", "stabilize health/hazards", sl.getGameTime(), 200);
        }

        // 1. Escape lava / fire
        if (zain.isInLava() || zain.isOnFire()) {
            BlockPos safe = findNearbyWaterOrSolid(zain.blockPosition());
            if (safe != null) {
                zain.getNavigation().moveTo(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5, 1.35D);
            }
            zain.setMood(ZainMood.WORRIED);
            zain.setCurrentTask("Escaping fire/lava!");
            if (zain.isInLava()
                && !level.dimension().equals(Level.NETHER)
                && !level.getBlockState(zain.blockPosition()).is(Blocks.WATER)
                && ZainInventoryManager.consumeItem(zain.getBackpack(), Items.WATER_BUCKET, 1)) {
                level.setBlockAndUpdate(zain.blockPosition(), Blocks.WATER.defaultBlockState());
                ItemStack emptyBucket = new ItemStack(Items.BUCKET);
                if (!zain.tryAddToBackpack(emptyBucket)) {
                    zain.spawnAtLocation(emptyBucket);
                }
            }
            return;
        }

        // 2. Drink real healing/regeneration potion when critically injured
        if (zain.getHealth() < zain.getMaxHealth() * 0.48f && eatCooldown == 0) {
            int potSlot = ZainInventoryManager.findHealingPotionSlot(zain.getBackpack());
            if (potSlot >= 0) {
                ItemStack pot = zain.getBackpack().getItem(potSlot);
                for (var eff : net.minecraft.world.item.alchemy.PotionUtils.getMobEffects(pot)) {
                    zain.addEffect(new net.minecraft.world.effect.MobEffectInstance(eff));
                }
                pot.shrink(1);
                if (pot.isEmpty()) zain.getBackpack().setItem(potSlot, new ItemStack(Items.GLASS_BOTTLE));
                zain.getBackpack().setChanged();
                zain.playSound(SoundEvents.GENERIC_DRINK, 0.85f, 1.0f);
                eatCooldown = 50;
                zain.setCurrentTask("Drinking healing potion");
                return;
            }
        }

        // 3. Eat real food from backpack (avoid wasting food when hunger bar is full)
        boolean emergency = zain.getHealth() < 8.0f;
        int foodLevel = zain.getFoodLevel();
        boolean shouldEat = foodLevel <= 15 || (zain.getHealth() < zain.getMaxHealth() * 0.72f && foodLevel <= 18) || (emergency && foodLevel < 20);
        int foodSlot = ZainInventoryManager.findFoodSlot(zain.getBackpack(), emergency);
        if (foodSlot >= 0 && eatCooldown == 0 && shouldEat) {
            ItemStack food = zain.getBackpack().getItem(foodSlot);
            FoodProperties props = food.getFoodProperties(zain);
            if (props != null) {
                float healMult = zain.getSkills().survivalHealMultiplier();
                zain.setFoodLevel(Math.min(20, foodLevel + props.getNutrition()));
                zain.heal(Math.max(2.0f, props.getNutrition() * 0.65f * healMult));
                food.shrink(1);
                if (food.isEmpty()) zain.getBackpack().setItem(foodSlot, ItemStack.EMPTY);
                zain.playSound(SoundEvents.GENERIC_EAT, 0.8f, 1.0f);
                zain.triggerEmote(ZainEmote.EAT);
                zain.awardSkillXp(SkillType.SURVIVAL, 8, "ate food to stay healthy");
                eatCooldown = 40;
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

        // 4. Seek real enclosed shelter during storm/night when low HP
        BlockPos shelter = findNearbyShelter(zain.blockPosition());
        if (shelter != null) {
            zain.getNavigation().moveTo(shelter.getX() + 0.5, shelter.getY(), shelter.getZ() + 0.5, 1.24D);
            zain.setCurrentTask("Seeking shelter from danger");
        }
    }

    private boolean hasOverheadShelter(BlockPos pos) {
        Level lvl = zain.level();
        boolean hasRoof = false;
        for (int dy = 2; dy <= 5; dy++) {
            BlockPos up = pos.above(dy);
            if (lvl.hasChunkAt(up) && lvl.getBlockState(up).isSolidRender(lvl, up)) {
                hasRoof = true;
                break;
            }
        }
        if (!hasRoof) return false;
        int solidWalls = 0;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            BlockPos side = pos.relative(d);
            if (lvl.hasChunkAt(side) && lvl.getBlockState(side).isSolidRender(lvl, side)) {
                solidWalls++;
            } else if (lvl.hasChunkAt(side.above()) && lvl.getBlockState(side.above()).isSolidRender(lvl, side.above())) {
                solidWalls++;
            }
        }
        return solidWalls >= 2;
    }

    private BlockPos findNearbyShelter(BlockPos center) {
        Level lvl = zain.level();
        for (int r = 1; r <= 8; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    BlockPos p = center.offset(dx, 0, dz);
                    if (!lvl.hasChunkAt(p)) continue;
                    if (hasOverheadShelter(p) && lvl.isEmptyBlock(p) && lvl.isEmptyBlock(p.above())) {
                        return p;
                    }
                }
            }
        }
        return null;
    }

    private BlockPos findNearbyWaterOrSolid(BlockPos center) {
        Level lvl = zain.level();
        for (int r = 1; r <= 6; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos p = center.offset(dx, 0, dz);
                    if (!lvl.hasChunkAt(p)) continue;
                    BlockState s = lvl.getBlockState(p);
                    if (s.is(Blocks.WATER)) return p;
                    BlockState below = lvl.getBlockState(p.below());
                    boolean safeFloor = below.isSolidRender(lvl, p.below())
                        && !below.is(Blocks.LAVA)
                        && !below.is(Blocks.MAGMA_BLOCK)
                        && !below.is(Blocks.CACTUS)
                        && !below.is(Blocks.CAMPFIRE)
                        && !below.is(Blocks.SOUL_CAMPFIRE);
                    boolean safeBody = lvl.isEmptyBlock(p) && !s.is(Blocks.FIRE) && !s.is(Blocks.SOUL_FIRE) && !s.is(Blocks.CACTUS);
                    if (safeFloor && safeBody) {
                        return p;
                    }
                }
            }
        }
        return null;
    }
}
