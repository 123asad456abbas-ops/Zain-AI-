package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.monster.Enemy;

/**
 * Advisory Daily Routine Context Service controlled by {@link com.zainai.brain.ZainUnifiedBrainEngine}.
 * NOT an independent decision engine and NOT a rigid clock script: computes live suitability
 * scores (time, weather, health, hunger, inventory fullness, threats, reserves, recency)
 * strictly as contextual input for the Unified Brain Engine's SITUATION_ANALYSIS stage.
 */
public final class ZainRoutineScheduler {
    public enum Activity {
        SURVIVAL_FOOD,
        FARMING,
        MINING_GATHER,
        CRAFT_UPGRADE,
        BUILDING_STORAGE,
        EXPLORATION,
        NIGHT_SAFETY_REST,
        OWNER_ASSIST
    }

    public record ScheduleDecision(Activity activity, int score, String reason) {}

    private ZainRoutineScheduler() {}

    public static ScheduleDecision evaluateBestActivity(ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner) {
        long gameTime = sl.getGameTime();
        long dayTime = sl.getDayTime() % 24000L;
        boolean isDay = sl.isDay();
        boolean isDusk = dayTime >= 11500L && dayTime <= 13500L;
        boolean isMorning = dayTime >= 0L && dayTime <= 5000L;
        boolean isStorm = sl.isThundering();
        boolean isRaining = sl.isRaining();

        SimpleContainer inv = zain.getBackpack();
        int food = ZainResourcePlanner.countAllFood(inv);
        int minFood = ZainConfig.COMMON.minFoodTarget.get();
        int wood = ZainResourcePlanner.countAllWoodValue(inv);
        int minWood = ZainConfig.COMMON.minWoodTarget.get();
        int cobble = ZainResourcePlanner.countCobbleAndStone(inv);
        int minCobble = ZainConfig.COMMON.minCobbleTarget.get();
        int fuel = ZainResourcePlanner.countFuel(inv);
        int minCoal = ZainConfig.COMMON.minCoalTarget.get();
        int torches = ZainResourcePlanner.countTorches(inv);
        int minTorches = ZainConfig.COMMON.minTorchTarget.get();
        int filledSlots = ZainInventoryManager.countFilledSlots(inv);
        int lowDur = ZainConfig.COMMON.lowToolDurabilityThreshold.get();

        float hpRatio = zain.getHealth() / Math.max(1.0f, zain.getMaxHealth());
        int nearbyThreats = sl.getEntitiesOfClass(
            net.minecraft.world.entity.LivingEntity.class,
            zain.getBoundingBox().inflate(14.0),
            e -> e.isAlive() && e instanceof Enemy
        ).size();

        int foodScore = 10;
        if (food < minFood) foodScore += 48 + (minFood - food) * 5;
        if (zain.getFoodLevel() <= 10) foodScore += 30;
        if (hpRatio < 0.6f && food < 3) foodScore += 25;
        foodScore -= recencyPenalty(data, Activity.SURVIVAL_FOOD, gameTime, 1200L, 12);

        int farmScore = isDay ? 18 : 6;
        if (isMorning) farmScore += 14;
        if (isRaining && !isStorm) farmScore += 8; // good time for crop care while staying close
        if (food < minFood + 2) farmScore += 18;
        farmScore -= recencyPenalty(data, Activity.FARMING, gameTime, 4800L, 26);

        int mineScore = 16;
        if (wood < minWood) mineScore += 32;
        if (cobble < minCobble) mineScore += 26;
        if (fuel < minCoal) mineScore += 24;
        if (isDay) mineScore += 10;
        boolean hasHomeHere = data.hasHome(sl.dimension().location().toString());
        if (!isDay && !hasHomeHere) mineScore -= 18;
        if (isStorm) mineScore -= 10;
        if (filledSlots >= 22) mineScore -= 30;
        mineScore -= recencyPenalty(data, Activity.MINING_GATHER, gameTime, 2400L, 14);

        int craftScore = 12;
        if (ZainResourcePlanner.pickNextCraftableUpgrade(zain) != null) craftScore += 55;
        if (torches < minTorches && fuel > 0) craftScore += 22;
        if (ZainResourcePlanner.isMissingOrDamagedTool(zain, "pickaxe", lowDur)
            || ZainResourcePlanner.isMissingOrDamagedTool(zain, "sword", lowDur)) craftScore += 20;
        if (isStorm || !isDay) craftScore += 14; // great indoor task during bad weather or night
        craftScore -= recencyPenalty(data, Activity.CRAFT_UPGRADE, gameTime, 1200L, 10);

        int buildStoreScore = 10;
        if (filledSlots >= 22) buildStoreScore += 62;
        if (data.getActiveBuildPlan() != null && !data.getActiveBuildPlan().isComplete()) buildStoreScore += 40;
        if (isStorm || isRaining) buildStoreScore += 10;
        buildStoreScore -= recencyPenalty(data, Activity.BUILDING_STORAGE, gameTime, 2400L, 16);

        int energy = data.getEnergy();
        int exploreScore = isDay && !isStorm ? 22 : 4;
        if (food >= minFood && wood >= minWood && cobble >= minCobble && hpRatio >= 0.75f && filledSlots < 19 && energy >= 45) {
            exploreScore += 24;
        }
        if (energy < 35) exploreScore -= 22;
        if (nearbyThreats >= 2) exploreScore -= 25;
        exploreScore -= recencyPenalty(data, Activity.EXPLORATION, gameTime, 6000L, 24);

        int nightSafetyScore = 0;
        if (!isDay) nightSafetyScore += 32;
        if (isDusk && !hasHomeHere) nightSafetyScore += 34;
        if (isStorm) nightSafetyScore += 28;
        if (hpRatio < 0.5f) nightSafetyScore += 36;
        if (energy < 30) nightSafetyScore += 28;
        if (nearbyThreats >= 2 && !isDay) nightSafetyScore += 22;

        int ownerAssistScore = 8;
        if (owner != null && owner.isAlive()) {
            float dist = zain.distanceTo(owner);
            if (owner.getHealth() < 10.0f && dist < 32.0f) ownerAssistScore += 90;
            if (dist < 18.0f && (isDusk || nearbyThreats > 0)) ownerAssistScore += 20;
        }

        ScheduleDecision best = new ScheduleDecision(Activity.MINING_GATHER, mineScore, "resource balance");
        best = pick(best, Activity.SURVIVAL_FOOD, foodScore, food < minFood ? "food reserve low" : "staying fed");
        best = pick(best, Activity.FARMING, farmScore, isRaining ? "rainy-day crop care" : "crop upkeep");
        best = pick(best, Activity.CRAFT_UPGRADE, craftScore, isStorm || !isDay ? "safe indoor crafting" : "gear & torch upgrades");
        best = pick(best, Activity.BUILDING_STORAGE, buildStoreScore, filledSlots >= 22 ? "organizing full bag" : "base upkeep");
        best = pick(best, Activity.EXPLORATION, exploreScore, "scouting unvisited areas");
        best = pick(best, Activity.NIGHT_SAFETY_REST, nightSafetyScore, isStorm ? "storm shelter safety" : "night safety");
        best = pick(best, Activity.OWNER_ASSIST, ownerAssistScore, "owner needs backup");

        data.setCurrentRoutinePhase(best.activity().name());
        return best;
    }

    private static ScheduleDecision pick(ScheduleDecision cur, Activity next, int score, String reason) {
        return score > cur.score() ? new ScheduleDecision(next, score, reason) : cur;
    }

    private static int recencyPenalty(ZainSavedData data, Activity act, long now, long cooldownTicks, int maxPenalty) {
        long last = data.getRoutineLastDoneTick(act.name());
        if (last < 0L || now <= last) return 0;
        long elapsed = now - last;
        if (elapsed >= cooldownTicks) return 0;
        return (int) Math.round(maxPenalty * (1.0 - (double) elapsed / (double) cooldownTicks));
    }
}
