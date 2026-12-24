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
    private static final long CRAFT_RETRY_COOLDOWN_MS = 30_000L;
    private static final java.util.Map<String, Long> CRAFT_RETRY_AFTER_MS = new java.util.concurrent.ConcurrentHashMap<>();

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

        // Chest-first multi-chest audit (cached via dirty flag + cooldown so main thread stays fast)
        ZainEconomyManager.auditAllBaseStorage(zain, sl, false);
        List<ZainEconomyManager.ResourceNeed> stockNeeds = ZainEconomyManager.buildPrioritizedResourceNeeds(zain, sl);

        // 1. Backpack near full -> store & organize surplus first
        if (filledSlots >= 22) {
            steps.add(new PlanStep("Store surplus items in base chests", ActionKind.STORE, "deposit", 1, "store:surplus"));
        }

        // 2. Replace missing or low-durability tools immediately (guard against failed craft loops)
        int needWoodForTool = hasNearbyCraftingTable(sl, zain.blockPosition(), 16) ? 5 : 9;
        if (ZainResourcePlanner.isMissingOrDamagedTool(zain, "pickaxe", lowDur)) {
            if (woodVal >= needWoodForTool && !isCraftBlocked(data, "craft:pickaxe")) {
                steps.add(new PlanStep("Craft replacement pickaxe", ActionKind.CRAFT, "pickaxe", 1, "craft:pickaxe"));
            } else if (!isBlocked(data, "mine:wood", zain.blockPosition(), gameTime)) {
                steps.add(new PlanStep("Gather 8x wood for tools", ActionKind.MINE, "wood", 8, "mine:wood"));
            }
        }
        if (ZainResourcePlanner.isMissingOrDamagedTool(zain, "sword", lowDur)
            && woodVal >= (needWoodForTool - 1) && !isCraftBlocked(data, "craft:sword")) {
            steps.add(new PlanStep("Craft weapon for defense", ActionKind.CRAFT, "sword", 1, "craft:sword"));
        }
        if (ZainResourcePlanner.isMissingOrDamagedTool(zain, "axe", lowDur)
            && woodVal >= needWoodForTool && !isCraftBlocked(data, "craft:axe")) {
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

        // 5. Batched essential crafting (torches, furnace for smelting raw ores, tools, armor, shield, bread, bed)
        if (torches < minTorches && fuel > 0 && woodVal >= 2 && !isCraftBlocked(data, "craft:torch")) {
            steps.add(new PlanStep("Craft torches for cave/base safety", ActionKind.CRAFT, "torch", 8, "craft:torch"));
        }
        int rawOres = ZainResourcePlanner.countRawOres(inv);
        if (rawOres > 0 && fuel > 0 && cobble >= 8
            && !ZainResourcePlanner.hasFurnaceItem(inv)
            && !hasNearbyFurnace(sl, zain.blockPosition(), 16)
            && !isCraftBlocked(data, "craft:furnace")) {
            steps.add(new PlanStep("Craft furnace to smelt raw ores", ActionKind.CRAFT, "furnace", 1, "craft:furnace"));
        }
        String upgrade = ZainResourcePlanner.pickNextCraftableUpgrade(zain, data.getGearShareMode());
        if (upgrade != null && !upgrade.isBlank() && !isCraftBlocked(data, "craft:" + upgrade)) {
            steps.add(new PlanStep("Craft upgrade: " + upgrade.replace('_', ' '), ActionKind.CRAFT, upgrade, 1, "craft:" + upgrade));
        }

        String progMode = data.getProgressionMode();
        boolean allowEnchantAuto = "auto".equals(progMode) || "ask".equals(progMode);
        boolean allowNetherAuto = "auto".equals(progMode);
        if (allowEnchantAuto && !inNether
            && ZainResourcePlanner.canCraftEnchantingTable(inv)
            && !isCraftBlocked(data, "craft:enchanting_table")) {
            steps.add(new PlanStep("Craft enchanting table", ActionKind.CRAFT, "enchanting_table", 1, "craft:enchanting_table"));
        }
        if (allowEnchantAuto && !inNether
            && ZainInventoryManager.countItem(inv, Items.BOOK) >= 3
            && woodVal >= 6
            && hasNearbyEnchantingTableNeedsShelves(sl, zain.blockPosition())
            && !isCraftBlocked(data, "craft:bookshelf")) {
            steps.add(new PlanStep("Craft bookshelf for enchanting ring", ActionKind.CRAFT, "bookshelf", 1, "craft:bookshelf"));
        }
        if (allowEnchantAuto && !inNether
            && ((ZainInventoryManager.countItem(inv, Items.IRON_BLOCK) >= 3 && iron >= 4) || iron >= 35)
            && ZainInventoryManager.countItem(inv, Items.ANVIL) < 1
            && !hasNearbyAnvil(sl, zain.blockPosition(), 16)
            && !isCraftBlocked(data, "craft:anvil")) {
            steps.add(new PlanStep("Craft anvil for gear repairs", ActionKind.CRAFT, "anvil", 1, "craft:anvil"));
        }

        // 6. Chest-first dynamic priority resource gathering (collect ONLY missing amount toward base target!)
        // Priority order: HIGH (Wood, Iron, Diamond) -> MEDIUM (Food, Stone, Copper/Gold) -> LOW (Coal*, Redstone, Lapis)
        // *Coal dynamically boosts to HIGH when smelting raw ores/food or running active furnace jobs.
        for (ZainEconomyManager.ResourceNeed need : stockNeeds) {
            if (need.missing() <= 0) continue; // Already sufficiently stocked across base chests + bag!
            switch (need.key()) {
                case "wood" -> {
                    if (!isBlocked(data, "mine:wood", zain.blockPosition(), gameTime)) {
                        int batch = Math.min(16, Math.max(4, need.missing()));
                        steps.add(new PlanStep(
                            "Gather " + batch + "x wood (base " + need.total() + "/" + need.target() + ")",
                            ActionKind.MINE, "wood", batch, "mine:wood"));
                    }
                }
                case "iron" -> {
                    if (pickTier >= 2 && !isBlocked(data, "mine:iron", zain.blockPosition(), gameTime)) {
                        int batch = Math.min(16, Math.max(4, need.missing()));
                        steps.add(new PlanStep(
                            "Deep mine " + batch + "x iron at Y=16 (base " + need.total() + "/" + need.target() + ")",
                            ActionKind.MINE, "iron", batch, "mine:iron"));
                    }
                }
                case "diamond" -> {
                    // Do not endlessly search for diamonds without iron+ pickaxe
                    if (!inNether && pickTier >= 3 && !isBlocked(data, "mine:diamond", zain.blockPosition(), gameTime)) {
                        int batch = Math.min(6, Math.max(1, need.missing()));
                        steps.add(new PlanStep(
                            "Branch mine " + batch + "x diamond at Y=-58 (base " + need.total() + "/" + need.target() + ")",
                            ActionKind.MINE, "diamond", batch, "mine:diamond"));
                    }
                }
                case "food" -> {
                    if (food < minFood || need.status() == ZainEconomyManager.StockStatus.CRITICALLY_LOW) {
                        int batch = Math.min(12, Math.max(4, need.missing()));
                        steps.add(new PlanStep(
                            "Gather " + batch + "x food (base " + need.total() + "/" + need.target() + ")",
                            ActionKind.FARM, "food", batch, "farm:food"));
                    }
                }
                case "stone" -> {
                    if (!isBlocked(data, "mine:stone", zain.blockPosition(), gameTime)) {
                        int batch = Math.min(24, Math.max(6, need.missing()));
                        steps.add(new PlanStep(
                            "Mine " + batch + "x cobble (base " + need.total() + "/" + need.target() + ")",
                            ActionKind.MINE, "stone", batch, "mine:stone"));
                    }
                }
                case "coal" -> {
                    if (!isBlocked(data, "mine:coal", zain.blockPosition(), gameTime)) {
                        int batch = Math.min(14, Math.max(4, need.missing()));
                        String tag = need.dynamicallyBoosted() ? " [smelting priority]" : "";
                        steps.add(new PlanStep(
                            "Mine " + batch + "x coal at Y=48" + tag + " (base " + need.total() + "/" + need.target() + ")",
                            ActionKind.MINE, "coal", batch, "mine:coal"));
                    }
                }
                case "redstone" -> {
                    if (!inNether && pickTier >= 3 && !isBlocked(data, "mine:redstone", zain.blockPosition(), gameTime)) {
                        int batch = Math.min(12, Math.max(4, need.missing()));
                        steps.add(new PlanStep(
                            "Branch mine " + batch + "x redstone at Y=-59 (base " + need.total() + "/" + need.target() + ")",
                            ActionKind.MINE, "redstone", batch, "mine:redstone"));
                    }
                }
                case "lapis" -> {
                    if (!inNether && pickTier >= 2 && !isBlocked(data, "mine:lapis", zain.blockPosition(), gameTime)) {
                        int batch = Math.min(10, Math.max(4, need.missing()));
                        steps.add(new PlanStep(
                            "Mine " + batch + "x lapis at Y=0 (base " + need.total() + "/" + need.target() + ")",
                            ActionKind.MINE, "lapis", batch, "mine:lapis"));
                    }
                }
                default -> {}
            }
        }
        if (allowNetherAuto && inNether && pickTier >= 4 && !isBlocked(data, "mine:ancient_debris", zain.blockPosition(), gameTime)) {
            steps.add(new PlanStep("Safe Y=15 Nether mining for ancient debris", ActionKind.MINE, "ancient_debris", 4, "mine:ancient_debris"));
        }

        // 6B. Craft matching spare gear for player/base storage when surplus exists
        String spareCraft = ZainResourcePlanner.pickSparePlayerGearCraft(zain, data.getGearShareMode());
        if (spareCraft != null && !isCraftBlocked(data, "craft:" + spareCraft)) {
            steps.add(new PlanStep("Craft spare gear for player: " + spareCraft.replace('_', ' '), ActionKind.CRAFT, spareCraft, 1, "craft:" + spareCraft));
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
            // Only count previous step as completed if it is no longer queued anywhere in the plan
            boolean stillQueued = false;
            for (PlanStep s : plan) {
                if (prev.equals(s.label())) {
                    stillQueued = true;
                    break;
                }
            }
            String prevGoal = data.getActiveGoalKey();
            if (!stillQueued && (prevGoal.isEmpty() || data.getGoalFailureCount(prevGoal) == 0)) {
                data.recordIndependentStepCompleted(prev);
            }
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
                // Don't reset active exploration every second if already scouting
                if (zain.getZainState() == ZainState.EXPLORE && zain.isAutonomousTaskActive()) {
                    return true;
                }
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
                BlockPos origin = findSafeShelterOrigin(sl, zain.blockPosition());
                if (origin == null) {
                    data.recordGoalFailure("night_shelter");
                    return false;
                }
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
                if (zain.getZainState() == ZainState.EXPLORE && zain.isAutonomousTaskActive()) {
                    return true;
                }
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

    private static boolean isCraftBlocked(ZainSavedData data, String goalKey) {
        if (data.getGoalFailureCount(goalKey) < 2) {
            CRAFT_RETRY_AFTER_MS.remove(goalKey);
            return false;
        }
        long now = System.currentTimeMillis();
        Long retryAt = CRAFT_RETRY_AFTER_MS.get(goalKey);
        if (retryAt == null) {
            CRAFT_RETRY_AFTER_MS.put(goalKey, now + CRAFT_RETRY_COOLDOWN_MS);
            return true;
        }
        if (now >= retryAt) {
            data.clearGoalFailure(goalKey);
            CRAFT_RETRY_AFTER_MS.remove(goalKey);
            return false;
        }
        return true;
    }

    private static boolean hasNearbyFurnace(ServerLevel sl, BlockPos center, int radius) {
        for (int dx = -radius; dx <= radius; dx += 2) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz += 2) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (sl.hasChunkAt(p) && ZainBlockInteractHelper.isFurnace(sl.getBlockEntity(p))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean hasNearbyCraftingTable(ServerLevel sl, BlockPos center, int radius) {
        for (int dx = -radius; dx <= radius; dx += 2) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz += 2) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (sl.hasChunkAt(p) && sl.getBlockState(p).is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean hasNearbyEnchantingTableNeedsShelves(ServerLevel sl, BlockPos center) {
        for (int dx = -16; dx <= 16; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -16; dz <= 16; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (sl.hasChunkAt(p) && sl.getBlockState(p).is(net.minecraft.world.level.block.Blocks.ENCHANTING_TABLE)) {
                        return ZainEnchantGoal.countValidBookshelves(sl, p) < 15;
                    }
                }
            }
        }
        return false;
    }

    private static boolean hasNearbyAnvil(ServerLevel sl, BlockPos center, int radius) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    net.minecraft.world.level.block.state.BlockState st = sl.getBlockState(p);
                    if (st.is(net.minecraft.world.level.block.Blocks.ANVIL)
                        || st.is(net.minecraft.world.level.block.Blocks.CHIPPED_ANVIL)
                        || st.is(net.minecraft.world.level.block.Blocks.DAMAGED_ANVIL)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static BlockPos findSafeShelterOrigin(ServerLevel sl, BlockPos base) {
        int[][] offsets = { {3, 3}, {-7, 3}, {3, -7}, {-7, -7}, {5, 0}, {-9, 0} };
        for (int[] off : offsets) {
            BlockPos cand = base.offset(off[0], 0, off[1]);
            if (!sl.hasChunkAt(cand)) continue;
            net.minecraft.world.level.block.state.BlockState floor = sl.getBlockState(cand.below());
            net.minecraft.world.level.block.state.BlockState body = sl.getBlockState(cand);
            if (floor.isSolidRender(sl, cand.below())
                && !floor.is(net.minecraft.world.level.block.Blocks.WATER)
                && !floor.is(net.minecraft.world.level.block.Blocks.LAVA)
                && (body.isAir() || body.canBeReplaced())) {
                return cand.immutable();
            }
        }
        return null;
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
        zain.clearPendingChestTask();
        if (returnToFollow) {
            zain.setBehaviourMode(ZainBehaviourMode.AUTONOMOUS);
            zain.setAutonomousTaskActive(false);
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
