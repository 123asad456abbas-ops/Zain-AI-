package com.zainai.entity.ai;

import com.zainai.building.BuildPlan;
import com.zainai.building.ProceduralHouseBuilder;
import com.zainai.config.ZainConfig;
import com.zainai.data.MemoryEntry;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainBehaviourMode;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.EnumSet;

/**
 * Central autonomous survival decision engine for Zain.
 * Runs server-side on a configurable interval with zero blocking I/O and strict 5-tier priority:
 *  1. Direct owner commands (STAY, active command cooldown, pending chest task, forced combat)
 *  2. Immediate survival & safety (fire/lava, drowning, low HP, live combat threats)
 *  3. Active owner tasks (approved BuildPlan, explicit MINE/CRAFT/FARM)
 *  4. Independent survival goals (food, fuel, torches, tool/armor upkeep, storage, base utility blocks, night shelter, resource targets)
 *  5. Optional exploration & progression (scout unvisited areas, remember resource sites, diamonds/nether prep)
 *
 * Never conjures free items, never duplicates resources, and only asks the owner for help
 * after genuine repeated failures with a strict cooldown.
 */
public class ZainAutonomousBrainGoal extends Goal {
    private final ZainEntity zain;
    private int decisionTicker = 20;
    private int idleExploreTicks = 0;

    public ZainAutonomousBrainGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        return zain.isAutonomous();
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        ZainSavedData data = ZainSavedData.get(sl);
        boolean isIndependent = data.isIndependentMode();
        int interval = isIndependent ? 12 : Math.max(20, ZainConfig.COMMON.brainDecisionIntervalTicks.get());
        if (--decisionTicker > 0) return;
        decisionTicker = interval;

        long gameTime = sl.getGameTime();
        ServerPlayer owner = zain.getOwnerPlayer();

        // Priority 1: Respect direct owner commands, Brain 2.0 pause toggle, behaviour mode & pending chest/delivery requests
        if (com.zainai.brain.ZainBrainCore.isAutonomyPaused(data)) {
            ZainDecisionCycle.recordDecision(data, ZainDecisionCycle.Phase.OBSERVE, "brain:paused",
                "All autonomous activities paused by owner");
            return;
        }
        if (data.getBehaviourMode() == ZainBehaviourMode.COMPANION
            || data.getBehaviourMode() == ZainBehaviourMode.STAY) {
            ZainDecisionCycle.recordDecision(data, ZainDecisionCycle.Phase.OBSERVE, "mode:" + data.getBehaviourMode().name(),
                "Respecting " + data.getBehaviourMode().getLabel());
            return;
        }
        if (zain.hasPendingChestTask() || zain.isDeliverToOwnerAfterMine() || zain.getForcedCombatTarget() != null) return;
        if (zain.isOwnerCommandActive(gameTime)) return;
        if (zain.getZainState() == ZainState.STAY || zain.getZainState() == ZainState.RETURN_TO_PLAYER) return;

        // Central Brain 2.0 cycle: updates task board, daily non-repetitive goals, teamwork XP & shortages
        com.zainai.brain.ZainBrainCore.BrainSnapshot brainSnap = com.zainai.brain.ZainBrainCore.evaluateCycle(zain, sl, data, owner);

        // Respect optional setting for working independently when owner is far away (Independent Mode always continues)
        if (!isIndependent && owner != null && !ZainConfig.COMMON.independentAwayFromOwner.get() && zain.distanceTo(owner) > 28.0f) {
            return;
        }

        // Day-1000 Legacy Report (sent once automatically on Day 1000+)
        long worldDay = ZainCampaignManager.getWorldDay(sl);
        if (ZainConfig.COMMON.enableDay1000Report.get() && worldDay >= 1000L && !data.isDay1000ReportSent() && owner != null) {
            data.setDay1000ReportSent(true);
            String report = ZainCampaignManager.buildDay1000Report(zain, sl, data);
            zain.sendChatToOwner(report, ZainMood.PROUD, data.getLanguagePreference());
        }

        // Priority 2: Immediate survival & safety (let SurviveGoal / CombatGoal handle live danger)
        if (zain.isOnFire() || zain.isInLava() || (zain.isInWater() && zain.getAirSupply() < 80)) return;
        if (zain.getTarget() != null && zain.getTarget().isAlive()) return;
        if (zain.getHealth() < zain.getMaxHealth() * 0.35f) {
            ZainInventoryManager.equipEmergencyTotemOffhand(zain);
            data.setActiveGoal("survive", "recover_health");
            return;
        }
        ZainInventoryManager.equipBestArmor(zain);

        // If owner is hurt nearby, pause autonomous chores and rush to cover them (when combat assistance is enabled)
        if (ZainConfig.COMMON.enableCombatAssistance.get()
            && owner != null && owner.isAlive() && owner.getHealth() < 8.0f && zain.distanceTo(owner) < 28.0f) {
            if (zain.isAutonomousTaskActive() || zain.getZainState() == ZainState.EXPLORE) {
                com.zainai.brain.ZainBrainCore.pauseActiveTask(data, "Owner low HP — urgent assistance");
                zain.setAutonomousTaskActive(false);
                zain.setZainState(ZainState.FOLLOW);
                zain.setCurrentTask("Covering injured owner");
                ZainDecisionCycle.recordDecision(data, ZainDecisionCycle.Phase.PRIORITIZE, "assist:owner_low_hp",
                    "Owner HP low — pausing chores to protect teammate");
            }
            return;
        }

        // Priority 3: Active owner tasks (approved BuildPlan or non-autonomous MINE/CRAFT/FARM)
        BuildPlan activePlan = data.getActiveBuildPlan();
        if (activePlan != null && activePlan.isApproved() && !activePlan.isComplete()) {
            data.setActiveGoal("build", activePlan.getName());
            return;
        }
        ZainState state = zain.getZainState();
        if ((state == ZainState.MINE || state == ZainState.CRAFT || state == ZainState.FARM || state == ZainState.BUILD)
            && !zain.isAutonomousTaskActive()) {
            return;
        }

        // If already busy executing an autonomous task (not just FOLLOW/EXPLORE), let it run
        if (zain.isAutonomousTaskActive() && (state == ZainState.MINE || state == ZainState.CRAFT || state == ZainState.BUILD || state == ZainState.FARM)) {
            return;
        }

        // INDEPENDENT MODE fast-path: immediately evaluate & execute next batched step of his self-plan!
        if (isIndependent) {
            if (state == ZainState.EXPLORE && zain.isAutonomousTaskActive()) {
                // Let exploration actually walk a bit before re-planning next step
                decisionTicker = 60;
            }
            if (ZainIndependentPlanner.executeNextStep(zain, sl, data, owner, gameTime)) {
                return;
            }
        }

        // Evaluate dynamic daily routine & live owner teamwork signals
        ZainTeamworkCoordinator.TeamworkSignal team = ZainTeamworkCoordinator.evaluateOwnerActivity(zain, sl, owner);
        if (ZainConfig.COMMON.enableCombatAssistance.get()
            && team.activity() == ZainTeamworkCoordinator.OwnerActivity.COMBAT_DANGER) {
            if (zain.isAutonomousTaskActive() || state == ZainState.EXPLORE) {
                zain.setAutonomousTaskActive(false);
                zain.setZainState(ZainState.FOLLOW);
                zain.setCurrentTask("Backing up owner in danger");
                ZainDecisionCycle.recordDecision(data, ZainDecisionCycle.Phase.PRIORITIZE, "assist:combat",
                    "Threat detected near owner — switching to backup");
            }
            return;
        }
        if (team.activity() == ZainTeamworkCoordinator.OwnerActivity.MINING && owner != null) {
            ZainTeamworkCoordinator.tryLightDarkMiningArea(zain, sl, owner);
            ZainTeamworkCoordinator.maybeAnnounceTeamwork(zain, data, owner,
                "Mining run mein saath hoon — alag blocks dekh raha hoon aur andhere mein torch laga dunga!",
                "I've got your back on this mining run — I'll avoid your exact blocks and light up dark spots!",
                "مائننگ میں ساتھ ہوں — اندھیرے میں مشعل لگا دوں گا!",
                ZainMood.FOCUSED);
        } else if (team.activity() == ZainTeamworkCoordinator.OwnerActivity.BUILDING && owner != null) {
            ZainTeamworkCoordinator.maybeAnnounceTeamwork(zain, data, owner,
                "Building project note kar liya — zaroorat ho to resources jama kar ke madad karta hoon!",
                "Noted our building project — let me know if you want me to gather or help build!",
                "تعمیراتی پروجیکٹ نوٹ کر لیا — مدد کے لیے تیار ہوں!",
                ZainMood.CHEERFUL);
        } else if (team.activity() == ZainTeamworkCoordinator.OwnerActivity.FARMING && owner != null
            && ZainResourcePlanner.countAllFood(zain.getBackpack()) < ZainConfig.COMMON.minFoodTarget.get() + 4
            && (data.getRoutineLastDoneTick("FARMING") < 0L || gameTime - data.getRoutineLastDoneTick("FARMING") > 1200L)
            && ZainTeamworkCoordinator.hasMatureCropNear(sl, owner.blockPosition(), 8)) {
            data.setActiveGoal("farm", "team_harvest");
            zain.setAutonomousTaskActive(true);
            zain.setZainState(ZainState.FARM);
            zain.setCurrentTask("Teamwork: helping harvest ripe crops");
            ZainTeamworkCoordinator.maybeAnnounceTeamwork(zain, data, owner,
                "Chalo saath mein fasal kaat kar dubara beej lagate hain!",
                "I'll help harvest the ripe crops and replant alongside you!",
                "چلو ساتھ مل کر فصل کاٹ کر دوبارہ بیج لگاتے ہیں!",
                ZainMood.CHEERFUL);
            zain.syncSnapshotToOwner();
            return;
        }
        ZainRoutineScheduler.ScheduleDecision routine = ZainRoutineScheduler.evaluateBestActivity(zain, sl, data, owner);

        // Evaluate full survival situation (adjusted gently by active playstyle preset AND Brain 2.0 personality)
        String preset = data.getPlaystylePreset();
        com.zainai.data.ZainPersonality.PersonalityProfile profile = brainSnap.profile();
        SimpleContainer inv = zain.getBackpack();
        int food = ZainResourcePlanner.countAllFood(inv);
        int minFood = ZainConfig.COMMON.minFoodTarget.get() + ("fighter".equals(preset) ? 4 : 0) + profile.getFoodReserveBonus();
        int woodVal = ZainResourcePlanner.countAllWoodValue(inv);
        int minWood = ZainConfig.COMMON.minWoodTarget.get() + ("builder".equals(preset) ? 12 : 0) + profile.getBuildingReserveBonus();
        int cobble = ZainResourcePlanner.countCobbleAndStone(inv);
        int minCobble = ZainConfig.COMMON.minCobbleTarget.get() + ("builder".equals(preset) ? 20 : 0) + profile.getBuildingReserveBonus();
        int torches = ZainResourcePlanner.countTorches(inv);
        int minTorches = ZainConfig.COMMON.minTorchTarget.get() + ("builder".equals(preset) ? 4 : 0);
        int fuel = ZainResourcePlanner.countFuel(inv);
        int minCoal = ZainConfig.COMMON.minCoalTarget.get();
        int iron = ZainResourcePlanner.countIron(inv);
        int minIron = ZainConfig.COMMON.minIronTarget.get() + ("fighter".equals(preset) ? 6 : 0) + profile.getCombatGearBonus();
        int lowDur = ZainConfig.COMMON.lowToolDurabilityThreshold.get();
        int filledSlots = ZainInventoryManager.countFilledSlots(inv);
        long dayTime = sl.getDayTime() % 24000L;
        boolean duskOrNight = !sl.isDay() || dayTime >= 11500L;
        boolean inOverworld = sl.dimension().equals(net.minecraft.world.level.Level.OVERWORLD);
        String dimId = sl.dimension().location().toString();
        BlockPos home = data.getHome(dimId);

        // Priority 4A: Autonomous utility block placement near home (never creates free items)
        if (ZainConfig.COMMON.autonomousBasePlacement.get() && home != null && sl.hasChunkAt(home)
            && zain.blockPosition().distSqr(home) <= 22.0 * 22.0) {
            if (ZainResourcePlanner.hasCraftingTableItem(inv) && !hasBlockNearby(sl, home, 8, Blocks.CRAFTING_TABLE)) {
                if (zain.tryPlaceUtilityBlockNearHome(sl, Blocks.CRAFTING_TABLE, Items.CRAFTING_TABLE)) {
                    data.addMemory(MemoryEntry.Category.BUILD, "Placed crafting table at base");
                    maybeNotify(data, owner,
                        "Base par apna crafting table rakh diya!",
                        "Placed a crafting table at our base!",
                        "بیس پر کرافٹنگ ٹیبل رکھ دیا!",
                        ZainMood.PROUD);
                    return;
                }
            }
            if (ZainResourcePlanner.hasFurnaceItem(inv) && !hasFurnaceNearby(sl, home, 8)) {
                if (zain.tryPlaceUtilityBlockNearHome(sl, Blocks.FURNACE, Items.FURNACE)) {
                    data.addMemory(MemoryEntry.Category.BUILD, "Placed furnace at base");
                    maybeNotify(data, owner,
                        "Base par furnace laga diya — ab smelting aasaan hai!",
                        "Set up a furnace at our base!",
                        "بیس پر بھٹی لگا دی!",
                        ZainMood.PROUD);
                    return;
                }
            }
            if (ZainResourcePlanner.hasChestItem(inv) && !hasChestNearby(sl, home, 8)) {
                if (zain.tryPlaceUtilityBlockNearHome(sl, Blocks.CHEST, Items.CHEST)) {
                    data.addMemory(MemoryEntry.Category.BUILD, "Placed storage chest at base");
                    maybeNotify(data, owner,
                        "Base par storage chest rakh diya!",
                        "Placed a storage chest at our base!",
                        "بیس پر چیسٹ رکھ دیا!",
                        ZainMood.PROUD);
                    return;
                }
            }
        }

        // Priority 4B: Full backpack management — deposit surplus into smartest matching chest or craft a chest
        if (filledSlots >= 22) {
            BlockPos chest = ZainEconomyManager.findBestStorageForDeposit(zain, sl, 18);
            if (chest != null) {
                data.setActiveGoal("storage", "deposit_surplus");
                data.recordRoutineCompleted("BUILDING_STORAGE", gameTime);
                zain.awardSkillXp(com.zainai.data.SkillType.RESOURCE_MANAGEMENT, 6, "organized surplus into base storage");
                zain.requestDepositSurplusQuiet(chest);
                return;
            }
            if (ZainResourcePlanner.hasChestItem(inv) && home != null && sl.hasChunkAt(home)
                && zain.blockPosition().distSqr(home) <= 18.0 * 18.0) {
                zain.tryPlaceUtilityBlockNearHome(sl, Blocks.CHEST, Items.CHEST);
                return;
            }
            if (woodVal >= 8 && !ZainResourcePlanner.hasChestItem(inv)) {
                dispatchCraft(data, "chest", "storage_chest", "Crafting chest for full backpack");
                return;
            }
        }

        // Priority 4C: Proactive crafting table / furnace when missing at base and materials exist
        if (home != null && sl.hasChunkAt(home) && zain.blockPosition().distSqr(home) <= 24.0 * 24.0) {
            if (!hasBlockNearby(sl, home, 10, Blocks.CRAFTING_TABLE) && !ZainResourcePlanner.hasCraftingTableItem(inv) && woodVal >= 4) {
                dispatchCraft(data, "crafting_table", "base_table", "Crafting a crafting table for base");
                return;
            }
            if (!hasFurnaceNearby(sl, home, 10) && !ZainResourcePlanner.hasFurnaceItem(inv) && cobble >= 8) {
                dispatchCraft(data, "furnace", "base_furnace", "Crafting a furnace for base");
                return;
            }
        }

        // Priority 4D: Always perform legitimate craftable upgrades/replacements immediately if materials exist (respect gearShareMode)!
        String nextCraft = ZainResourcePlanner.pickNextCraftableUpgrade(zain, data.getGearShareMode());
        if (nextCraft != null && data.getGoalFailureCount("craft:" + nextCraft) < 2) {
            dispatchCraft(data, nextCraft, "craft:" + nextCraft, "Autonomous: crafting " + nextCraft.replace('_', ' '));
            return;
        }
        String progModeNow = data.getProgressionMode();
        if (("auto".equals(progModeNow) || "ask".equals(progModeNow))
            && ZainResourcePlanner.canCraftEnchantingTable(inv)
            && data.getGoalFailureCount("craft:enchanting_table") < 2) {
            dispatchCraft(data, "enchanting_table", "craft:enchanting_table", "Autonomous: crafting enchanting table");
            return;
        }
        String sparePlayerCraft = ZainResourcePlanner.pickSparePlayerGearCraft(zain, data.getGearShareMode());
        if (sparePlayerCraft != null && data.getGoalFailureCount("craft:spare_" + sparePlayerCraft) < 2) {
            dispatchCraft(data, sparePlayerCraft, "craft:spare_" + sparePlayerCraft,
                "Crafting spare " + sparePlayerCraft.replace('_', ' ') + " for player/base");
            return;
        }

        // Priority 4E: Maintain essential utility tools from remembered/nearby chest before mining/crafting
        if ((ZainResourcePlanner.isMissingOrDamagedTool(zain, "pickaxe", lowDur)
            || ZainResourcePlanner.isMissingOrDamagedTool(zain, "axe", lowDur)
            || ZainResourcePlanner.isMissingOrDamagedTool(zain, "sword", lowDur))
            && data.getGoalFailureCount("chest_tools") < 2) {
            BlockPos toolChest = ZainEconomyManager.findRememberedChestForTools(sl, zain.blockPosition(), 28);
            if (toolChest == null) {
                toolChest = ZainInventoryManager.findNearestStorageContainer(
                    sl, zain.blockPosition(), 18, ZainInventoryManager::containerHasToolOrArmor);
            }
            if (toolChest != null) {
                data.setActiveGoal("chest_tools", toolChest.toShortString());
                zain.requestRetrieveToolsQuiet(toolChest);
                return;
            }
        }

        // Priority 4F: Prepare small shelter before nightfall if homeless in Overworld & resources ready
        if (inOverworld && ZainConfig.COMMON.autonomousShelterBuilding.get() && duskOrNight && home == null
            && activePlan == null && !hasOverheadCover(sl, zain.blockPosition())
            && woodVal >= 20 && cobble >= 16 && data.getGoalFailureCount("night_shelter") < 1) {
            BlockPos origin = zain.blockPosition().relative(zain.getDirection(), 3);
            BuildPlan shelter = ProceduralHouseBuilder.createQuickNightShelter(origin, data.getBuildMaterialCorrections());
            shelter.setDimensionId(dimId);
            shelter.setApproved(true);
            data.setActiveBuildPlan(shelter);
            data.setHome(dimId, origin);
            data.setActiveGoal("night_shelter", origin.toShortString());
            zain.setAutonomousTaskActive(true);
            zain.setZainState(ZainState.BUILD);
            zain.setCurrentTask("Building night survival shelter");
            maybeNotify(data, owner,
                "Raat ho rahi hai aur home nahi tha — apna chota survival shelter khud bana raha hoon!",
                "Night is falling and we don't have a home yet — building a quick survival shelter myself!",
                "رات ہو رہی ہے اور گھر نہیں ہے — چھوٹا شیلٹر بنا رہا ہوں!",
                ZainMood.FOCUSED);
            return;
        }

        // Priority 4G: Return to base at night/storm when safety routine wins or bag nearly full
        if (home != null && (routine.activity() == ZainRoutineScheduler.Activity.NIGHT_SAFETY_REST
            || (!sl.isDay() && (zain.getHealth() < zain.getMaxHealth() * 0.5f || filledSlots >= 24)))) {
            if (sl.hasChunkAt(home) && zain.blockPosition().distSqr(home) > 12.0 * 12.0) {
                data.setActiveGoal("return_home", home.toShortString());
                zain.getNavigation().moveTo(home.getX() + 0.5, home.getY(), home.getZ() + 0.5, 1.18D);
                zain.setCurrentTask("Heading home (" + routine.reason() + ")");
                return;
            }
        }

        // Priority 4H: Proactive food gathering (let ZainFoodGatherGoal handle hunting/foraging automatically)
        if (food < minFood) {
            data.setActiveGoal("gather_food", food + "/" + minFood);
            // Only keep food goal logged; ZainFoodGatherGoal checks needProactiveFood()
            return;
        }

        // Dynamic Routine: Farm ripe crops near Zain or home when Farming wins the daily schedule
        if (routine.activity() == ZainRoutineScheduler.Activity.FARMING
            && (ZainTeamworkCoordinator.hasMatureCropNear(sl, zain.blockPosition(), 12)
                || (home != null && sl.hasChunkAt(home) && zain.blockPosition().distSqr(home) <= 18.0 * 18.0
                    && ZainTeamworkCoordinator.hasMatureCropNear(sl, home, 10)))) {
            data.setActiveGoal("farm", routine.reason());
            zain.setAutonomousTaskActive(true);
            zain.setZainState(ZainState.FARM);
            zain.setCurrentTask("Daily routine: harvesting crops");
            zain.syncSnapshotToOwner();
            return;
        }

        // Priority 4I: Gather missing wood (needed for sticks, tools, torches, crafting table, chests)
        if (ZainConfig.COMMON.enableAutoResourceGathering.get()
            && woodVal < minWood && !isGoalExhausted(data, sl, "mine:wood", gameTime)) {
            dispatchMine(data, sl, "wood", Math.min(12, Math.max(4, (minWood - woodVal + 3) / 4)),
                "mine:wood", "Autonomous: gathering wood", gameTime);
            return;
        }

        // Priority 4J: Gather cobblestone / stone
        if (ZainConfig.COMMON.enableAutoResourceGathering.get()
            && cobble < minCobble && !isGoalExhausted(data, sl, "mine:stone", gameTime)) {
            dispatchMine(data, sl, "stone", Math.min(16, minCobble - cobble),
                "mine:stone", "Autonomous: mining cobblestone", gameTime);
            return;
        }

        // Priority 4K: Gather coal/fuel for torches & smelting
        if (ZainConfig.COMMON.enableAutoResourceGathering.get()
            && (fuel < minCoal || (torches < minTorches && fuel == 0))
            && !isGoalExhausted(data, sl, "mine:coal", gameTime)) {
            dispatchMine(data, sl, "coal", Math.min(10, Math.max(4, minCoal - fuel)),
                "mine:coal", "Autonomous: mining coal", gameTime);
            return;
        }

        // Priority 4L: Progression mining (Iron -> Diamonds) + auto-furnace for raw ores so tools & armor actually upgrade!
        ZainResourcePlanner.ProgressionTier tier = ZainResourcePlanner.getProgressionTier(zain);
        int pickTier = ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe");
        int armorDef = ZainResourcePlanner.getArmorDefenseTotal(zain);
        int rawOres = ZainResourcePlanner.countRawOres(inv);

        if (rawOres > 0 && fuel > 0 && cobble >= 8
            && !ZainResourcePlanner.hasFurnaceItem(inv)
            && !hasFurnaceNearby(sl, zain.blockPosition(), 14)
            && data.getGoalFailureCount("craft:furnace") < 2) {
            dispatchCraft(data, "furnace", "craft:furnace", "Crafting furnace to smelt ores for gear upgrades");
            return;
        }

        if (ZainConfig.COMMON.enableAutoResourceGathering.get()
            && (tier == ZainResourcePlanner.ProgressionTier.STONE || iron < minIron || armorDef < 15 || pickTier < 3)
            && pickTier >= 2 && ZainInventoryManager.countItem(inv, Items.RAW_IRON) < 12
            && !isGoalExhausted(data, sl, "mine:iron", gameTime)) {
            dispatchMine(data, sl, "iron", Math.min(12, Math.max(6, Math.max(minIron, 16) - iron)),
                "mine:iron", "Autonomous: mining iron at Y=16 for tools & armor", gameTime);
            return;
        }

        if (ZainConfig.COMMON.enableAutoResourceGathering.get()
            && pickTier >= 3 && (ZainResourcePlanner.countDiamond(inv) < 12 || armorDef < 20 || pickTier < 4)
            && !isGoalExhausted(data, sl, "mine:diamond", gameTime)) {
            dispatchMine(data, sl, "diamond", 4, "mine:diamond", "Autonomous: mining diamonds at Y=-58", gameTime);
            return;
        }

        if (ZainConfig.COMMON.enableAutoResourceGathering.get()
            && pickTier >= 2 && ZainResourcePlanner.countRawOres(inv) < 4
            && !isGoalExhausted(data, sl, "mine:ore", gameTime)) {
            dispatchMine(data, sl, "ore", 6, "mine:ore", "Autonomous: mining nearby ores", gameTime);
            return;
        }

        // Priority 4M: Adaptive 1000-day campaign objective (respects progressionMode: ask | auto | command | overworld)
        String progMode = data.getProgressionMode();
        ZainCampaignManager.CampaignObjective campObj = "overworld".equals(progMode) || "command".equals(progMode)
            ? null
            : ZainCampaignManager.evaluateNextCampaignObjective(zain, sl, data);
        if (campObj != null && campObj.needsApproval() && data.getPendingPermissionKey().isEmpty()
            && owner != null && (campObj.goalKey().startsWith("boss:") || campObj.goalKey().contains("nether"))
            && (ZainConfig.COMMON.requirePermissionForBosses.get() || "ask".equals(progMode))) {
            long nowMs = System.currentTimeMillis();
            if (nowMs - data.getLastProactiveNoteMs() >= ZainConfig.COMMON.proactiveChatCooldownSeconds.get() * 1000L) {
                data.setLastProactiveNoteMs(nowMs);
                ZainProgressionHelper.requestPermission(
                    zain, data, campObj.goalKey(), campObj.label(),
                    "Dost, hamari tayyari achi hai — kya hum " + campObj.label() + " start karein?",
                    "Friend, our gear looks ready — should we start: " + campObj.label() + "?",
                    "دوست، کیا ہم " + campObj.label() + " شروع کریں؟"
                );
                return;
            }
        }
        if (campObj != null && !campObj.needsApproval() && !campObj.mineSuggestion().isEmpty()
            && campObj.targetCount() > 0
            && !isGoalExhausted(data, sl, "mine:" + campObj.mineSuggestion(), gameTime)
            && (data.getBehaviourMode() == ZainBehaviourMode.AUTONOMOUS || data.getBehaviourMode() == ZainBehaviourMode.INDEPENDENT)) {
            dispatchMine(data, sl, campObj.mineSuggestion(), Math.min(12, campObj.targetCount()),
                campObj.goalKey(), "Campaign (Day " + worldDay + "): " + campObj.label(), gameTime);
            return;
        }

        // Rate-limited natural proactive survival commentary (non-spammy)
        maybeSendProactiveNote(data, owner, duskOrNight, woodVal, food, worldDay);

        // If we are genuinely stuck on an essential need (wood/food/iron) after repeated failures, ask owner once with strict cooldown
        maybeAskOwnerIfStuck(data, owner, food < 2 ? "food" : woodVal < 4 ? "wood" : null);

        // Priority 5: Optional independent exploration when survival needs are satisfied
        idleExploreTicks++;
        if (idleExploreTicks >= 4 && state == ZainState.FOLLOW
            && (owner == null || zain.distanceTo(owner) < 18.0f)) {
            idleExploreTicks = 0;
            data.recordRoutineCompleted("EXPLORATION", gameTime);
            data.setActiveGoal("explore", "scout_resources");
            zain.setAutonomousTaskActive(true);
            zain.setZainState(ZainState.EXPLORE);
            zain.setCurrentTask("Autonomous: scouting resources & caves");
        }
    }

    private void maybeSendProactiveNote(ZainSavedData data, ServerPlayer owner, boolean duskOrNight, int woodVal, int food, long worldDay) {
        if (owner == null) return;
        String verb = data.getChatVerbosity();
        if ("minimal".equals(verb) || "quiet".equals(verb)) return;
        long now = System.currentTimeMillis();
        long baseCdMs = ZainConfig.COMMON.proactiveChatCooldownSeconds.get() * 1000L;
        long cdMs = "expressive".equals(verb) ? Math.max(30_000L, baseCdMs / 2L) : baseCdMs;
        if (now - data.getLastProactiveNoteMs() < cdMs) return;
        if (duskOrNight && !data.hasHome("minecraft:overworld")) {
            data.setLastProactiveNoteMs(now);
            zain.sendWithVerbosity("normal",
                "Day " + worldDay + ": Raat kareeb hai aur abhi home set nahi — safe shelter banana chahiye!",
                "Day " + worldDay + ": Night is close and we don't have a home saved — let's secure shelter!",
                "رات قریب ہے، محفوظ شیلٹر بنانا چاہیے!",
                ZainMood.CAUTIOUS
            );
        } else if (woodVal < 8) {
            data.setLastProactiveNoteMs(now);
            zain.sendWithVerbosity("normal",
                "Wood kam ho rahi hai — main khud trees chop karne ka plan kar raha hoon.",
                "Running low on wood — planning to chop some trees myself.",
                "لکڑی کم ہو رہی ہے — میں خود جمع کروں گا۔",
                ZainMood.CURIOUS
            );
        } else if (food < 4) {
            data.setLastProactiveNoteMs(now);
            zain.sendWithVerbosity("normal",
                "Food supply kam hai dost — chalo crops ya hunting dekhte hain.",
                "Food is getting low — I'll look for crops or food sources.",
                "کھانا کم ہے دوست — خوراک جمع کرتے ہیں۔",
                ZainMood.CURIOUS
            );
        }
    }

    private void dispatchCraft(ZainSavedData data, String item, String goalKey, String taskLabel) {
        ZainDecisionCycle.verifyTrackedAction(data, goalKey, zain.blockPosition(), ZainInventoryManager.countAllItems(zain.getBackpack()));
        ZainDecisionCycle.recordDecision(data, ZainDecisionCycle.Phase.EXECUTE, goalKey, taskLabel);
        ZainDecisionCycle.beginTrackingAction(goalKey, zain.blockPosition(), ZainInventoryManager.countAllItems(zain.getBackpack()));
        data.setActiveGoal(goalKey, item);
        zain.setAutonomousTaskActive(true);
        zain.setResumeBuildWhenGathered(false);
        zain.setRequestedCraftItem(item);
        zain.setZainState(ZainState.CRAFT);
        zain.setCurrentTask(taskLabel);
        zain.syncSnapshotToOwner();
    }

    private void dispatchMine(ZainSavedData data, ServerLevel sl, String target, int count, String goalKey, String taskLabel, long gameTime) {
        int startItems = ZainInventoryManager.countAllItems(zain.getBackpack());
        ZainDecisionCycle.verifyTrackedAction(data, goalKey, zain.blockPosition(), startItems);
        ZainDecisionCycle.recordDecision(data, ZainDecisionCycle.Phase.EXECUTE, goalKey, taskLabel + " (" + target + " x" + count + ")");
        ZainDecisionCycle.beginTrackingAction(goalKey, zain.blockPosition(), startItems);
        data.setActiveGoal(goalKey, target + " x" + count);
        zain.setAutonomousTaskActive(true);
        zain.setResumeBuildWhenGathered(false);
        zain.setRequestedMineTarget(target);
        zain.setRequestedMineCount(count);
        zain.setZainState(ZainState.MINE);
        zain.setCurrentTask(taskLabel);

        // Navigate toward remembered resource site if one is saved and nearby
        BlockPos remembered = data.findNearestResourceSpot(target, zain.blockPosition(), 96.0);
        if (remembered != null && !data.isUnproductiveSpot(target, remembered, gameTime, 10.0)
            && zain.blockPosition().distSqr(remembered) > 12.0 * 12.0) {
            zain.getNavigation().moveTo(remembered.getX() + 0.5, remembered.getY(), remembered.getZ() + 0.5, 1.15D);
        }
        zain.syncSnapshotToOwner();
    }

    private boolean isGoalExhausted(ZainSavedData data, ServerLevel sl, String goalKey, long gameTime) {
        if (data.getGoalFailureCount(goalKey) >= 3) {
            // Re-enable once unproductive spot timer expires
            if (data.isUnproductiveSpot(goalKey.replace("mine:", ""), zain.blockPosition(), gameTime, 18.0)) {
                return true;
            }
            data.clearGoalFailure(goalKey);
        }
        return data.isUnproductiveSpot(goalKey.replace("mine:", ""), zain.blockPosition(), gameTime, 14.0);
    }

    private void maybeAskOwnerIfStuck(ZainSavedData data, ServerPlayer owner, String missing) {
        if (owner == null || missing == null) return;
        String failKey = "food".equals(missing) ? "gather_food" : "mine:" + missing;
        if (data.getGoalFailureCount(failKey) < 2) return;
        long now = System.currentTimeMillis();
        long cdMs = ZainConfig.COMMON.askOwnerHelpCooldownSeconds.get() * 1000L;
        if (now - data.getLastHelpAskMs() < cdMs) return;
        data.setLastHelpAskMs(now);
        data.recordMistake("Struggled to find " + missing + " nearby — explore a new biome or ask teammate.");
        ZainLifeManager.speakFailureLesson(zain, data, missing);
        zain.sendLocalizedToOwner(
            "Dost maine khud " + missing + " dhoondne ki koshish ki lekin aas paas nahi mila — agar ho to thora share kar do?",
            "Hey, I tried gathering " + missing + " myself but couldn't find any around here — any chance you have a little to spare?",
            "دوست میں نے خود " + missing + " ڈھونڈا مگر آس پاس نہیں ملا — اگر ہو تو تھوڑا دے دو؟",
            ZainMood.CAUTIOUS
        );
    }

    private void maybeNotify(ZainSavedData data, ServerPlayer owner, String romanUrdu, String en, String ur, ZainMood mood) {
        if (owner == null) return;
        long now = System.currentTimeMillis();
        if (now - data.getLastSpontaneousChatMs() < 60_000L) return;
        data.setLastSpontaneousChatMs(now);
        zain.sendWithVerbosity("normal", romanUrdu, en, ur, mood);
    }

    private boolean hasBlockNearby(ServerLevel sl, BlockPos center, int radius, net.minecraft.world.level.block.Block block) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (sl.hasChunkAt(p) && sl.getBlockState(p).is(block)) return true;
                }
            }
        }
        return false;
    }

    private boolean hasFurnaceNearby(ServerLevel sl, BlockPos center, int radius) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    BlockEntity be = sl.getBlockEntity(p);
                    if (ZainBlockInteractHelper.isFurnace(be)) return true;
                }
            }
        }
        return false;
    }

    private boolean hasChestNearby(ServerLevel sl, BlockPos center, int radius) {
        return ZainInventoryManager.findNearestStorageContainer(sl, center, radius, null) != null;
    }

    private boolean hasOverheadCover(ServerLevel sl, BlockPos pos) {
        for (int dy = 2; dy <= 5; dy++) {
            BlockState above = sl.getBlockState(pos.above(dy));
            if (above.isSolidRender(sl, pos.above(dy))) return true;
        }
        return false;
    }
}
