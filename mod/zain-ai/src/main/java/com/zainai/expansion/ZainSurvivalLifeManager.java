package com.zainai.expansion;

import com.zainai.config.ZainConfig;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ai.ZainInventoryManager;
import com.zainai.entity.ai.ZainResourcePlanner;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Chicken;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * Expansion 3.0 — Complete Survival Life System.
 * Coordinates legitimate crop checks, farm animal feeding/breeding (consuming real backpack food),
 * fishing rod/water readiness, and cooking fuel/raw-food status without duplicating ZainFarmGoal.
 */
public final class ZainSurvivalLifeManager {
    private ZainSurvivalLifeManager() {}

    public static String buildSurvivalSummary(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        if (zain == null) return "Survival Life: Zain is not currently active.";
        SimpleContainer inv = zain.getBackpack();
        int food = ZainResourcePlanner.countAllFood(inv);
        int targetFood = ZainConfig.COMMON.minFoodTarget.get();
        int fuel = ZainResourcePlanner.countFuel(inv);
        boolean hasRod = ZainInventoryManager.countItem(inv, Items.FISHING_ROD) > 0
            || zain.getMainHandItem().is(Items.FISHING_ROD);
        int rawFood = countRawFood(inv);
        int ripeCrops = countNearbyRipeCrops(sl, zain.blockPosition(), 10);
        int animals = sl.getEntitiesOfClass(Animal.class, zain.getBoundingBox().inflate(12.0), Animal::isAlive).size();
        boolean nearWater = hasWaterNearby(sl, zain.blockPosition(), 8);
        return String.format(
            "=== SURVIVAL LIFE === Food: %d/%d (raw=%d) | Fuel: %d | RipeCrops(10m): %d | Animals(12m): %d | FishingRod: %s (water=%s) | Sleeping: %s",
            food, targetFood, rawFood, fuel, ripeCrops, animals,
            hasRod ? "YES" : "NO", nearWater ? "nearby" : "none",
            zain.isSleeping() ? "YES" : "NO"
        );
    }

    /**
     * Legitimately feeds up to 2 nearby eligible farm animals using real items in Zain's backpack.
     * Avoids over-breeding (caps when > 10 animals already crowd the area).
     */
    public static String tryTendAnimals(ZainEntity zain, ServerLevel sl) {
        if (zain == null) return "Zain not active.";
        List<Animal> animals = sl.getEntitiesOfClass(Animal.class, zain.getBoundingBox().inflate(10.0),
            a -> a.isAlive() && !a.isBaby() && a.canFallInLove() && a.getAge() == 0);
        if (animals.isEmpty()) return "No hungry/ready farm animals nearby.";
        int totalNearby = sl.getEntitiesOfClass(Animal.class, zain.getBoundingBox().inflate(12.0), Animal::isAlive).size();
        if (totalNearby > 12) return "Animal pen is already well-stocked (" + totalNearby + ") — avoiding overcrowding.";

        SimpleContainer inv = zain.getBackpack();
        int fed = 0;
        for (Animal animal : animals) {
            if (fed >= 2) break;
            Item food = getBreedingFoodFor(animal);
            if (food != null && ZainInventoryManager.consumeItem(inv, food, 1)) {
                animal.setInLove(null);
                fed++;
            }
        }
        if (fed > 0) {
            zain.syncSnapshotToOwner();
            zain.awardSkillXp(SkillType.FARMING, 8 * fed, "fed & cared for farm animals");
            return "§aFed " + fed + " farm animal(s) using real backpack food!";
        }
        return "Need wheat (cows/sheep), carrots/potatoes (pigs), or seeds (chickens) in Zain's backpack.";
    }

    public static String checkFishingReadiness(ZainEntity zain, ServerLevel sl) {
        if (zain == null) return "Zain not active.";
        boolean hasRod = ZainInventoryManager.countItem(zain.getBackpack(), Items.FISHING_ROD) > 0
            || zain.getMainHandItem().is(Items.FISHING_ROD);
        boolean nearWater = hasWaterNearby(sl, zain.blockPosition(), 10);
        if (!hasRod) return "Fishing unavailable: craft or give Zain a Fishing Rod (sticks + string).";
        if (!nearWater) return "Fishing rod ready, but no water source observed within 10 blocks.";
        return "§bFishing ready: rod in bag and water within 10 blocks (cast manually or keep rod equipped — full bobber simulation pending).";
    }

    public static String checkCookingStatus(ZainEntity zain, ServerLevel sl) {
        if (zain == null) return "Zain not active.";
        SimpleContainer inv = zain.getBackpack();
        int raw = countRawFood(inv);
        int fuel = ZainResourcePlanner.countFuel(inv);
        boolean hasCooker = hasNearbyCooker(sl, zain.blockPosition(), 10);
        return String.format("Cooking status — Raw food: %d | Fuel: %d | Furnace/Smoker/Campfire nearby: %s",
            raw, fuel, hasCooker ? "YES" : "NO");
    }

    private static Item getBreedingFoodFor(Animal a) {
        if (a instanceof Cow || a instanceof Sheep) return Items.WHEAT;
        if (a instanceof Pig) return Items.CARROT;
        if (a instanceof Chicken) return Items.WHEAT_SEEDS;
        return null;
    }

    private static int countRawFood(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.BEEF)
            + ZainInventoryManager.countItem(inv, Items.PORKCHOP)
            + ZainInventoryManager.countItem(inv, Items.CHICKEN)
            + ZainInventoryManager.countItem(inv, Items.MUTTON)
            + ZainInventoryManager.countItem(inv, Items.RABBIT)
            + ZainInventoryManager.countItem(inv, Items.POTATO)
            + ZainInventoryManager.countItem(inv, Items.COD)
            + ZainInventoryManager.countItem(inv, Items.SALMON);
    }

    private static int countNearbyRipeCrops(ServerLevel sl, BlockPos center, int r) {
        int count = 0;
        for (int dx = -r; dx <= r; dx += 2) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -r; dz <= r; dz += 2) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    BlockState st = sl.getBlockState(p);
                    if (st.getBlock() instanceof CropBlock c && c.isMaxAge(st)) count++;
                }
            }
        }
        return count;
    }

    private static boolean hasWaterNearby(ServerLevel sl, BlockPos center, int r) {
        for (int dx = -r; dx <= r; dx += 2) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -r; dz <= r; dz += 2) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    if (sl.getBlockState(p).is(Blocks.WATER)) return true;
                }
            }
        }
        return false;
    }

    private static boolean hasNearbyCooker(ServerLevel sl, BlockPos center, int r) {
        for (int dx = -r; dx <= r; dx += 2) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -r; dz <= r; dz += 2) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    BlockState st = sl.getBlockState(p);
                    if (st.is(Blocks.FURNACE) || st.is(Blocks.SMOKER) || st.is(Blocks.CAMPFIRE)) return true;
                }
            }
        }
        return false;
    }
}
