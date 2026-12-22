package com.zainai.entity.ai;

import com.zainai.ai.GeminiApiKeyProvider;
import com.zainai.ai.GeminiTextVisionClient;
import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainBehaviourMode;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

/**
 * Self-planning decision engine for **INDEPENDENT MODE** (/zain independent).
 * - Evaluates health, hunger, inventory, tools, armor, base infrastructure, threats, and world day.
 * - Builds an ordered, batched personal survival plan so Zain knows what to do next without waiting.
 * - Executes 100% locally in fast deterministic Java (zero lag, zero tick stalls, zero cheating/X-ray).
 * - Optionally asks Gemini asynchronously (strictly rate-limited) for high-level strategic advice notes.
 */
public final class ZainIndependentPlanner {
    private static final GeminiTextVisionClient PLAN_CLIENT = new GeminiTextVisionClient();
    private static final long AI_PLAN_COOLDOWN_MS = 5L * 60L * 1000L; // max once every 5 minutes

    public enum ActionKind {
        CRAFT,
        MINE,
        FARM,
        EXPLORE,
        STORE,
        SHELTER,
        WAIT
    }

    public record PlanStep(
        String label,
        ActionKind kind,
        String target,
        int batchCount,
        String goalKey
    ) {}

    private ZainIndependentPlanner() {}

    /**
     * Builds Zain's prioritized, batched multi-step survival plan from his real current state.
     * Never repeats already satisfied needs.
     */
    public static List<PlanStep> buildPlan(ZainEntity zain, ServerLevel sl, ZainSavedData data, long gameTime) {
        List<PlanStep> steps = new ArrayList<>();
        SimpleContainer inv = zain.getBackpack();
        String preset = data.getPlaystylePreset();
        int food = ZainResourcePlanner.countAllFood(inv);
        int minFood = ZainConfig.COMMON.minFoodTarget.get() + ("fighter".equals(preset) ? 4 : 2);
        int woodVal = ZainResourcePlanner.countAllWoodValue(inv);
        int minWood = ZainConfig.COMMON.minWoodTarget.get() + ("builder".equals(preset) ? 16 : 8);
        int cobble = ZainResourcePlanner.countCobbleAndStone(inv);
        int minCobble = ZainConfig.COMMON.minCobbleTarget.get() + ("builder".equals(preset) ? 24 : 8);
        int torches = ZainResourcePlanner.countTorches(inv);
        int minTorches = ZainConfig.COMMON.minTorchTarget.get() + 4;
        int fuel = ZainResourcePlanner.countFuel(inv);
        int iron = ZainResourcePlanner.countIron(inv);
        int diamonds = ZainResourcePlanner.countDiamond(inv);
        int lowDur = ZainConfig.COMMON.lowToolDurabilityThreshold.get();
        int filledSlots = ZainInventoryManager.countFilledSlots(inv);
        int pickTier = ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe");
        int armorDef = ZainResourcePlanner.getArmorDefenseTotal(zain);
        long dayTime = sl.getDayTime() % 24000L;
        boolean duskOrNight = !sl.isDay() || dayTime >= 11500L;
        String dimId = sl.dimension().location().toString();
        boolean hasHome = data.hasHome(dimId);
        boolean inNether = sl.dimension().equals(Level.NETHER);

        // 1. Backpack near full -> store & organize surplus first
        if (filledSlots >= 22) {
            steps.add(new PlanStep("Store surplus items in base chests", ActionKind.STORE, "deposit", 1, "store:surplus"));
        }

        // 2. Replace missing or low-durability tools immediately
        if (ZainResourcePlanner.isMissingOrDamagedTool(zain, "pickaxe", lowDur)) {
            if (woodVal >= 6) {
                steps.add(new PlanStep("Craft replacement pickaxe", ActionKind.CRAFT, "pickaxe", 1, "craft:pickaxe"));
            } else {
                steps.add(new PlanStep("Gather 8x wood for tools", ActionKind.MINE, "wood", 8, "mine:wood"));
            }
        }
        if (ZainResourcePlanner.isMissingOrDamagedTool(zain, "sword", lowDur) && woodVal >= 4) {
            steps.add(new PlanStep("Craft weapon for defense", ActionKind.CRAFT, "sword", 1, "craft:sword"));
        }
        if (ZainResourcePlanner.isMissingOrDamagedTool(zain, "axe", lowDur) && woodVal >= 6) {
            steps.add(new PlanStep("Craft axe for faster woodcutting", ActionKind.CRAFT, "axe", 1, "craft:axe"));
        }

        // 3. Urgent food safety (batched so he doesn't forage every minute)
        if (food < minFood) {
            steps.add(new PlanStep("Harvest crops & gather food", ActionKind.FARM, "food", 6, "farm:food"));
        }

        // 4. Night shelter security if homeless at dusk/night in Overworld
        if (duskOrNight && !hasHome && sl.dimension().equals(Level.OVERWORLD)
            && ZainConfig.COMMON.autonomousShelterBuilding.get()
            && woodVal >= 20 && cobble >= 16
            && data.getGoalFailureCount("night_shelter") < 1) {
            steps.add(new PlanStep("Build quick survival night shelter", ActionKind.SHELTER, "night_shelter", 1, "build:night_shelter"));
        }

        // 5. Batched essential crafting (torches, crafting table, furnace, chests, bed)
        if (torches < minTorches && fuel > 0 && woodVal >= 4) {
            steps.add(new PlanStep("Craft torches for cave/base safety", ActionKind.CRAFT, "torch", 8, "craft:torch"));
        }
        String upgrade = ZainResourcePlanner.pickNextCraftableUpgrade(zain);
        if (upgrade != null && !upgrade.isBlank()) {
            steps.add(new PlanStep("Craft upgrade: " + upgrade.replace('_', ' '), ActionKind.CRAFT, upgrade, 1, "craft:" + upgrade));
        }

        // 6. Batched legitimate resource gathering & progression mining
        if (woodVal < minWood && !isBlocked(data, "mine:wood", zain.blockPosition(), gameTime)) {
            int batch = Math.min(16, Math.max(6, (minWood - woodVal + 3) / 4));
            steps.add(new PlanStep("Gather " + batch + "x wood", ActionKind.MINE, "wood", batch, "mine:wood"));
        }
        if (cobble < minCobble && !isBlocked(data, "mine:stone", zain.blockPosition(), gameTime)) {
            int batch = Math.min(20, Math.max(8, minCobble - cobble));
            steps.add(new PlanStep("Mine " + batch + "x cobblestone", ActionKind.MINE, "stone", batch, "mine:stone"));
        }
        if ((fuel < 10 || (torches < minTorches && fuel < 2)) && !isBlocked(data, "mine:coal", zain.blockPosition(), gameTime)) {
            steps.add(new PlanStep("Explore caves for 10x coal", ActionKind.MINE, "coal", 10, "mine:coal"));
        }
        if (pickTier >= 2 && (iron < 16 || armorDef < 12) && !isBlocked(data, "mine:iron", zain.blockPosition(), gameTime)) {
            steps.add(new PlanStep("Mine 12x iron for gear upgrades", ActionKind.MINE, "iron", 12, "mine:iron"));
        }
        if (inNether && pickTier >= 4 && !isBlocked(data, "mine:ancient_debris", zain.blockPosition(), gameTime)) {
            steps.add(new PlanStep("Safe Y=15 Nether mining for ancient debris", ActionKind.MINE, "ancient_debris", 4, "mine:ancient_debris"));
        }
        if (!inNether && pickTier >= 3 && diamonds < 12 && !isBlocked(data, "mine:diamond", zain.blockPosition(), gameTime)) {
            steps.add(new PlanStep("Branch mine at Y=-58 for diamonds", ActionKind.MINE, "diamond", 4, "mine:diamond"));
        }
        if (!inNether && pickTier >= 3 && ZainResourcePlanner.countRedstone(inv) < 16
            && !isBlocked(data, "mine:redstone", zain.blockPosition(), gameTime)) {
            steps.add(new PlanStep("Deep mine 12x redstone", ActionKind.MINE, "redstone", 12, "mine:redstone"));
        }
        if (!inNether && pickTier >= 2 && ZainResourcePlanner.countLapis(inv) < 12
            && !isBlocked(data, "mine:lapis", zain.blockPosition(), gameTime)) {
            steps.add(new PlanStep("Mine 8x lapis for enchanting", ActionKind.MINE, "lapis", 8, "mine:lapis"));
        }

        // 7. Always have a productive next step so he NEVER stands idle
        if (steps.isEmpty()) {
            steps.add(new PlanStep("Scout new biomes, caves & villages", ActionKind.EXPLORE, "scout", 1, "explore:independent"));
        }
        return steps;
    }

    /**
     * Picks the best immediate next step, persists the plan preview in ZainSavedData,
     * and dispatches it cleanly through existing Zain goals (zero duplication of logic!).
     */
    public static boolean executeNextStep(ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner, long gameTime) {
        List<PlanStep> plan = buildPlan(zain, sl, data, gameTime);
        List<String> stepLabels = new ArrayList<>();
        for (PlanStep s : plan) {
            stepLabels.add(s.label());
            if (stepLabels.size() >= 6) break;
        }
        data.setIndependentPlanSteps(stepLabels);

        PlanStep next = plan.get(0);
        String prev = data.getIndependentCurrentStep();
        if (!prev.isEmpty() && !prev.equals(next.label())) {
            data.recordIndependentStepCompleted(prev);
        }
        data.setIndependentCurrentStep(next.label());
        data.setActiveGoal(next.goalKey(), next.label());

        // Occasionally refresh a non-blocking high-level Gemini strategic note (never delays execution!)
        maybeRefreshAiStrategicNote(zain, sl, data, stepLabels);

        switch (next.kind()) {
            case STORE -> {
                if (owner != null && zain.requestDepositSurplus(owner)) {
                    zain.setCurrentTask("[Independent] Storing surplus items");
                    return true;
                }
                // No chest nearby -> craft/explore instead of stalling
                zain.setAutonomousTaskActive(true);
                zain.setZainState(ZainState.EXPLORE);
                zain.setCurrentTask("[Independent] Scouting safe spot for storage");
                return true;
            }
            case CRAFT -> {
                zain.setAutonomousTaskActive(true);
                zain.setResumeBuildWhenGathered(false);
                zain.setRequestedCraftItem(next.target());
                zain.setZainState(ZainState.CRAFT);
                zain.setCurrentTask("[Independent] " + next.label());
                zain.syncSnapshotToOwner();
                return true;
            }
            case MINE -> {
                zain.setAutonomousTaskActive(true);
                zain.setResumeBuildWhenGathered(false);
                zain.setRequestedMineTarget(next.target());
                zain.setRequestedMineCount(next.batchCount());
                zain.setZainState(ZainState.MINE);
                zain.setCurrentTask("[Independent] " + next.label());
                zain.syncSnapshotToOwner();
                return true;
            }
            case FARM -> {
                zain.setAutonomousTaskActive(true);
                zain.setZainState(ZainState.FARM);
                zain.setCurrentTask("[Independent] " + next.label());
                zain.syncSnapshotToOwner();
                return true;
            }
            case SHELTER -> {
                BlockPos origin = zain.blockPosition().offset(2, 0, 2);
                com.zainai.building.BuildPlan shelter =
                    com.zainai.building.ProceduralHouseBuilder.createQuickNightShelter(origin, data.getBuildMaterialCorrections());
                shelter.setDimensionId(sl.dimension().location().toString());
                shelter.setApproved(true);
                data.setActiveBuildPlan(shelter);
                zain.setAutonomousTaskActive(true);
                zain.setZainState(ZainState.BUILD);
                zain.setCurrentTask("[Independent] " + next.label());
                zain.syncSnapshotToOwner();
                return true;
            }
            case EXPLORE -> {
                zain.setAutonomousTaskActive(true);
                zain.setZainState(ZainState.EXPLORE);
                zain.setCurrentTask("[Independent] " + next.label());
                zain.syncSnapshotToOwner();
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /**
     * Strictly rate-limited, non-blocking Gemini strategic planning note.
     * Local Java executes every action instantly regardless of API availability.
     */
    private static void maybeRefreshAiStrategicNote(ZainEntity zain, ServerLevel sl, ZainSavedData data, List<String> upcoming) {
        if (!GeminiApiKeyProvider.hasKey()) return;
        long now = System.currentTimeMillis();
        if (now - data.getLastIndependentAiPlanMs() < AI_PLAN_COOLDOWN_MS) return;
        data.setLastIndependentAiPlanMs(now);

        long day = ZainCampaignManager.getWorldDay(sl);
        String prompt = "Day " + day
            + ", HP=" + Math.round(zain.getHealth()) + "/" + Math.round(zain.getMaxHealth())
            + ", Food=" + ZainResourcePlanner.countAllFood(zain.getBackpack())
            + ", Iron=" + ZainResourcePlanner.countIron(zain.getBackpack())
            + ", Diamonds=" + ZainResourcePlanner.countDiamond(zain.getBackpack())
            + ", Next steps=" + String.join("; ", upcoming)
            + ". Reply with ONE short practical 1-sentence survival plan note (max 18 words) in "
            + data.getLanguagePreference() + ".";
        String sys = "You are Zain, an experienced Minecraft survival player planning your next moves efficiently. Be concise.";
        PLAN_CLIENT.chatAsync(sys, prompt).thenAccept(reply -> {
            if (reply != null && reply.ok() && reply.text() != null && !reply.text().isBlank() && sl.getServer() != null) {
                String clean = reply.text().replace('\n', ' ').trim();
                if (clean.length() > 140) clean = clean.substring(0, 140);
                String finalNote = clean;
                sl.getServer().execute(() -> data.setIndependentAiNote(finalNote));
            }
        });
    }

    private static boolean isBlocked(ZainSavedData data, String goalKey, BlockPos pos, long gameTime) {
        String key = goalKey.replace("mine:", "");
        if (data.getGoalFailureCount(goalKey) >= 3) {
            if (data.isUnproductiveSpot(key, pos, gameTime, 18.0)) {
                return true;
            }
            data.clearGoalFailure(goalKey);
        }
        return data.isUnproductiveSpot(key, pos, gameTime, 14.0);
    }

    public static void startIndependentMode(ZainEntity zain, ServerLevel sl, ZainSavedData data, ServerPlayer owner) {
        data.setIndependentMode(true);
        zain.setBehaviourMode(ZainBehaviourMode.INDEPENDENT);
        zain.markOwnerCommandActive(0L); // clear previous temporary follow/command hold
        zain.setAutonomousTaskActive(false);
        zain.setMood(ZainMood.FOCUSED);
        executeNextStep(zain, sl, data, owner, sl.getGameTime());
        zain.sendLocalizedToOwner(
            "Independent Mode ON! Main apna survival plan khud bana kar kaam start kar raha hoon — /zain follow ya /zain independent stop se kabhi bhi rok sakte ho.",
            "Independent Mode ON! I'm planning and running my own survival tasks efficiently. Use /zain follow or /zain independent stop anytime.",
            "انڈیپینڈنٹ موڈ آن! میں اپنا پلان خود بنا کر کام شروع کر رہا ہوں۔",
            ZainMood.PROUD
        );
        zain.syncSnapshotToOwner();
    }

    public static void stopIndependentMode(ZainEntity zain, ServerLevel sl, ZainSavedData data, boolean returnToFollow) {
        data.setIndependentMode(false);
        if (returnToFollow) {
            zain.setBehaviourMode(ZainBehaviourMode.AUTONOMOUS);
            zain.setZainState(ZainState.FOLLOW);
            zain.markOwnerCommandActive(600L);
            zain.setCurrentTask("Following you");
        } else {
            zain.setBehaviourMode(ZainBehaviourMode.AUTONOMOUS);
            zain.setAutonomousTaskActive(false);
            zain.setZainState(ZainState.FOLLOW);
            zain.setCurrentTask("Independent Mode stopped");
        }
        zain.syncSnapshotToOwner();
    }

    public static String buildStatusSummary(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        boolean active = data.isIndependentMode();
        String cur = data.getIndependentCurrentStep().isEmpty() ? (zain != null ? zain.getCurrentTask() : "idle") : data.getIndependentCurrentStep();
        List<String> steps = data.getIndependentPlanSteps();
        String nextList = steps.isEmpty() ? "evaluating..." : String.join(" -> ", steps);
        String aiNote = data.getIndependentAiNote().isEmpty() ? "" : " | Plan Note: " + data.getIndependentAiNote();
        String lastDone = data.getIndependentLastCompleted().isEmpty() ? "none" : data.getIndependentLastCompleted();
        String stats = zain == null ? "entity not loaded"
            : String.format("HP %.0f/%.0f | Food %d | Bag %d/27 | PickTier %d",
                zain.getHealth(), zain.getMaxHealth(),
                ZainResourcePlanner.countAllFood(zain.getBackpack()),
                ZainInventoryManager.countFilledSlots(zain.getBackpack()),
                ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe"));
        return String.format(
            "Independent Mode: %s | Now: %s | Completed steps: %d (Last: %s) | %s | Next: %s%s",
            active ? "ON" : "OFF",
            cur,
            data.getIndependentCompletedCount(),
            lastDone,
            stats,
            nextList,
            aiNote
        );
    }
}
