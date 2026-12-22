package com.zainai.entity.ai;

import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Locale;

/**
 * Persistent 1000-day Minecraft survival campaign planner.
 * Adapts dynamically to the real Minecraft world day, real backpack/equipment,
 * real structures built, and verified boss kills (never fakes progress or defeats).
 */
public final class ZainCampaignManager {
    public enum CampaignStage {
        DAYS_1_25(1, 25, "Survival Foundation", "Gather wood, stone, food, basic tools, starter shelter, bed & chests."),
        DAYS_26_50(26, 50, "Iron Age Expansion", "Mine iron & coal, forge armor/shield/pickaxe, start starter farm."),
        DAYS_51_100(51, 100, "Base Fortification", "Fortify base, expand crops, light perimeter, organize storage chests."),
        DAYS_101_150(101, 150, "Diamonds & Nether Prep", "Mine diamonds, craft obsidian/portal frame, gather blaze rods & pearls."),
        DAYS_151_200(151, 200, "Stronghold & Ender Dragon", "Prepare bow/arrows/food/golden apples and conquer the Ender Dragon with approval."),
        DAYS_201_300(201, 300, "Post-End Expansion", "Secure End loot, upgrade toward Netherite, expand base utility."),
        DAYS_301_400(301, 400, "Kingdom Founding", "Plan village district, watchtowers, farms, and shared storage hall."),
        DAYS_401_500(401, 500, "Roads & Infrastructure", "Connect outposts with safe bridges, roads, docks, and lit paths."),
        DAYS_501_600(501, 600, "Far Exploration & Outposts", "Scout distant biomes, remember ore/village spots, establish regional homes."),
        DAYS_601_700(601, 700, "Central Castle & Walls", "Construct castle keep and kingdom walls with player approval."),
        DAYS_701_800(701, 800, "Wither & High-Tier Bosses", "Stockpile top gear and potions before asking approval to fight the Wither."),
        DAYS_801_900(801, 900, "Master Kingdom Development", "Refine farms, docks, watchtowers, and surplus reserves."),
        DAYS_901_1000(901, 1000, "Legacy & Day-1000 Report", "Preserve landmarks, review achievements, and celebrate 1000 days of survival!");

        private final int startDay;
        private final int endDay;
        private final String title;
        private final String objective;

        CampaignStage(int startDay, int endDay, String title, String objective) {
            this.startDay = startDay;
            this.endDay = endDay;
            this.title = title;
            this.objective = objective;
        }

        public int getStartDay() { return startDay; }
        public int getEndDay() { return endDay; }
        public String getTitle() { return title; }
        public String getObjective() { return objective; }
    }

    public record BossReadiness(
        String bossId,
        boolean ready,
        int armorDefense,
        int weaponTier,
        int arrows,
        int food,
        int goldenApples,
        boolean hasBow,
        boolean hasShield,
        String summary
    ) {}

    public record CampaignObjective(String goalKey, String label, String mineSuggestion, int targetCount, boolean needsApproval) {}

    private ZainCampaignManager() {}

    public static long getWorldDay(ServerLevel level) {
        if (level == null || level.getServer() == null) return 1L;
        ServerLevel ow = level.getServer().overworld();
        return Math.max(1L, (ow.getDayTime() / 24000L) + 1L);
    }

    public static CampaignStage getStageForDay(long day) {
        for (CampaignStage st : CampaignStage.values()) {
            if (day >= st.startDay && day <= st.endDay) return st;
        }
        return CampaignStage.DAYS_901_1000;
    }

    /**
     * Checks real backpack & equipment state to tell honestly whether Zain is ready for a major boss.
     */
    public static BossReadiness checkBossReadiness(ZainEntity zain, String bossRaw) {
        String boss = bossRaw == null ? "dragon" : bossRaw.trim().toLowerCase(Locale.ROOT);
        if (boss.contains("wither")) boss = "wither";
        else if (boss.contains("warden")) boss = "warden";
        else boss = "dragon";

        SimpleContainer inv = zain.getBackpack();
        int armorDef = 0;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack st = zain.getItemBySlot(slot);
            if (st.getItem() instanceof ArmorItem armor) {
                armorDef += armor.getDefense();
            }
        }
        int weaponTier = ZainResourcePlanner.getBestToolTierLevel(zain, "sword");
        boolean hasBow = ZainInventoryManager.findBowSlot(inv) >= 0 || zain.getMainHandItem().is(Items.BOW);
        int arrows = ZainInventoryManager.countItem(inv, Items.ARROW);
        int food = ZainResourcePlanner.countAllFood(inv);
        int gapples = ZainInventoryManager.countItem(inv, Items.GOLDEN_APPLE)
            + ZainInventoryManager.countItem(inv, Items.ENCHANTED_GOLDEN_APPLE);
        boolean hasShield = zain.getOffhandItem().is(Items.SHIELD) || ZainInventoryManager.findShieldSlot(inv) >= 0;

        int reqArmor = "dragon".equals(boss) ? 14 : 18;
        int reqWeapon = "dragon".equals(boss) ? 3 : 4;
        int reqArrows = "dragon".equals(boss) ? 32 : 48;
        int reqFood = "dragon".equals(boss) ? 12 : 16;
        int reqGapples = "dragon".equals(boss) ? 1 : 2;

        StringBuilder missing = new StringBuilder();
        if (armorDef < reqArmor) appendMissing(missing, "armor " + armorDef + "/" + reqArmor);
        if (weaponTier < reqWeapon) appendMissing(missing, "weapon tier " + weaponTier + "/" + reqWeapon);
        if (!hasBow) appendMissing(missing, "bow");
        if (arrows < reqArrows) appendMissing(missing, "arrows " + arrows + "/" + reqArrows);
        if (food < reqFood) appendMissing(missing, "food " + food + "/" + reqFood);
        if (gapples < reqGapples) appendMissing(missing, "golden apples " + gapples + "/" + reqGapples);
        if (!hasShield) appendMissing(missing, "shield");

        boolean ready = missing.isEmpty();
        String summary = ready
            ? "READY for " + boss + " (armor " + armorDef + ", tier " + weaponTier + ", arrows " + arrows + ", food " + food + ", gapples " + gapples + ")"
            : "NOT ready for " + boss + " — missing: " + missing;
        return new BossReadiness(boss, ready, armorDef, weaponTier, arrows, food, gapples, hasBow, hasShield, summary);
    }

    private static void appendMissing(StringBuilder sb, String part) {
        if (!sb.isEmpty()) sb.append(", ");
        sb.append(part);
    }

    /**
     * Evaluates adaptive milestone progress and returns the single most sensible next campaign goal
     * based on real world day, inventory, and verified achievements.
     */
    public static CampaignObjective evaluateNextCampaignObjective(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        long day = getWorldDay(sl);
        CampaignStage stage = getStageForDay(day);
        SimpleContainer inv = zain.getBackpack();
        String dimId = sl.dimension().location().toString();
        boolean hasHome = data.hasHome(dimId);
        int wood = ZainResourcePlanner.countAllWoodValue(inv);
        int cobble = ZainResourcePlanner.countCobbleAndStone(inv);
        int iron = ZainResourcePlanner.countIron(inv);
        int diamond = ZainResourcePlanner.countDiamond(inv);
        int dragonKills = data.getBossDefeatCount("ender_dragon");
        int witherKills = data.getBossDefeatCount("wither");

        // Auto-record genuinely earned foundation milestones (strictly verified against real state)
        if (hasHome) data.completeMission("establish_home");
        if (data.getTotalIndexedChests() >= 1) data.completeMission("setup_storage");
        if (ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe") >= 3) data.completeMission("iron_pickaxe");
        if (ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe") >= 4) data.completeMission("diamond_pickaxe");

        return switch (stage) {
            case DAYS_1_25 -> {
                if (wood < 24) yield new CampaignObjective("camp:wood", "Foundation wood reserve", "wood", 8, false);
                if (cobble < 32) yield new CampaignObjective("camp:stone", "Foundation cobblestone", "stone", 12, false);
                yield new CampaignObjective("camp:home", hasHome ? "Maintain starter base" : "Find safe starter home", "wood", 4, false);
            }
            case DAYS_26_50, DAYS_51_100 -> {
                if (iron < 16) yield new CampaignObjective("camp:iron", "Iron Age gear & shield", "iron", 8, false);
                yield new CampaignObjective("camp:stone", "Fortification cobblestone", "stone", 16, false);
            }
            case DAYS_101_150 -> {
                if (diamond < 5) yield new CampaignObjective("camp:diamond", "Mine diamonds for tools/armor", "diamond", 3, false);
                if (ZainInventoryManager.countItem(inv, Items.OBSIDIAN) < 10) {
                    yield new CampaignObjective("camp:obsidian", "Gather obsidian for Nether portal", "diamond", 3, false);
                }
                yield new CampaignObjective("camp:nether_prep", "Nether portal ready (ask owner)", "", 0, true);
            }
            case DAYS_151_200 -> {
                if (dragonKills == 0) {
                    BossReadiness br = checkBossReadiness(zain, "dragon");
                    yield new CampaignObjective("boss:dragon",
                        br.ready() ? "Ready for Ender Dragon (approval required)" : br.summary(),
                        br.ready() ? "" : "iron", br.ready() ? 0 : 6, br.ready());
                }
                yield new CampaignObjective("camp:post_end", "Celebrate Dragon win & expand", "ore", 6, false);
            }
            case DAYS_701_800 -> {
                if (witherKills == 0) {
                    BossReadiness br = checkBossReadiness(zain, "wither");
                    yield new CampaignObjective("boss:wither",
                        br.ready() ? "Ready for Wither (approval required)" : br.summary(),
                        br.ready() ? "" : "diamond", br.ready() ? 0 : 3, br.ready());
                }
                yield new CampaignObjective("camp:legacy", "Expand kingdom legacy", "stone", 16, false);
            }
            default -> {
                if (cobble < 48) yield new CampaignObjective("camp:kingdom_stone", "Stockpile stone for kingdom builds", "stone", 16, false);
                if (wood < 32) yield new CampaignObjective("camp:kingdom_wood", "Stockpile timber for kingdom builds", "wood", 12, false);
                yield new CampaignObjective("camp:scout", "Scout kingdom frontier & resources", "ore", 6, false);
            }
        };
    }

    public static String buildCampaignStatus(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        long day = getWorldDay(sl);
        CampaignStage stage = getStageForDay(day);
        int missions = data.getCompletedMissions().size();
        int dragon = data.getBossDefeatCount("ender_dragon");
        int wither = data.getBossDefeatCount("wither");
        CampaignObjective next = zain != null ? evaluateNextCampaignObjective(zain, sl, data) : null;
        return String.format(
            "Day %d/1000 | Stage: %s (%d-%d) | Mode: %s | Missions: %d | Bosses: Dragon=%d, Wither=%d | Next: %s",
            day,
            stage.getTitle(),
            stage.getStartDay(),
            stage.getEndDay(),
            data.getBehaviourMode().getLabel(),
            missions,
            dragon,
            wither,
            next != null ? next.label() : stage.getObjective()
        );
    }

    public static String buildDay1000Report(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        long day = getWorldDay(sl);
        CampaignStage stage = getStageForDay(day);
        List<String> missions = data.getCompletedMissions();
        return String.format(
            "=== ZAIN SURVIVAL REPORT (Day %d/1000) === Stage: %s | Mode: %s | Missions Done: %d | Structures Built: %d | Boss Kills: Dragon=%d, Wither=%d | Economy: +%d / -%d | Chests Indexed: %d | Homes: %d | Deaths: %d | Friendship: %d",
            day,
            stage.getTitle(),
            data.getBehaviourMode().getLabel(),
            missions.size(),
            data.getStructuresBuiltCount(),
            data.getBossDefeatCount("ender_dragon"),
            data.getBossDefeatCount("wither"),
            data.getTotalProduced(),
            data.getTotalConsumed(),
            data.getTotalIndexedChests(),
            data.getDimensionHomes().size(),
            data.getDeathCount(),
            data.getFriendship()
        );
    }
}
