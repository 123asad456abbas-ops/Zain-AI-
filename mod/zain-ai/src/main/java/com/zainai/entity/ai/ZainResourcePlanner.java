package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.entity.ZainEntity;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.ShovelItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tier;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.level.block.Blocks;

import java.util.Locale;

/**
 * Centralized survival resource planner & progression evaluator for Zain.
 * Classifies real inventory items, checks durability & shortages against configurable targets,
 * computes progression tier (WOOD -> STONE -> IRON -> DIAMOND -> NETHER_PREP), and chooses
 * legitimate craftable upgrades without ever conjuring free items.
 */
public final class ZainResourcePlanner {
    public enum PriorityCategory {
        ESSENTIAL,
        USEFUL,
        OPTIONAL,
        UNNECESSARY
    }

    public enum ProgressionTier {
        WOOD,
        STONE,
        IRON,
        DIAMOND,
        NETHER_PREP
    }

    private static final Item[] ALL_LOGS = {
        Items.OAK_LOG, Items.SPRUCE_LOG, Items.BIRCH_LOG, Items.JUNGLE_LOG,
        Items.ACACIA_LOG, Items.DARK_OAK_LOG, Items.MANGROVE_LOG, Items.CHERRY_LOG,
        Items.CRIMSON_STEM, Items.WARPED_STEM
    };

    private static final Item[] ALL_PLANKS = {
        Items.OAK_PLANKS, Items.SPRUCE_PLANKS, Items.BIRCH_PLANKS, Items.JUNGLE_PLANKS,
        Items.ACACIA_PLANKS, Items.DARK_OAK_PLANKS, Items.MANGROVE_PLANKS, Items.CHERRY_PLANKS,
        Items.CRIMSON_PLANKS, Items.WARPED_PLANKS
    };

    private static final Item[] ALL_WOOL = {
        Items.WHITE_WOOL, Items.RED_WOOL, Items.BLUE_WOOL, Items.BLACK_WOOL,
        Items.BROWN_WOOL, Items.GRAY_WOOL, Items.LIGHT_GRAY_WOOL, Items.GREEN_WOOL,
        Items.YELLOW_WOOL, Items.ORANGE_WOOL, Items.PINK_WOOL, Items.PURPLE_WOOL,
        Items.CYAN_WOOL, Items.LIGHT_BLUE_WOOL, Items.LIME_WOOL, Items.MAGENTA_WOOL
    };

    private static final Item[] RAW_FOODS = {
        Items.BEEF, Items.PORKCHOP, Items.CHICKEN, Items.MUTTON,
        Items.RABBIT, Items.COD, Items.SALMON, Items.POTATO
    };

    private static final Item[] RAW_ORES = {
        Items.RAW_IRON, Items.RAW_GOLD, Items.RAW_COPPER
    };

    private ZainResourcePlanner() {}

    public static PriorityCategory classifyItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return PriorityCategory.UNNECESSARY;
        Item item = stack.getItem();
        if (ZainInventoryManager.isRareItem(item)
            || item.isEdible()
            || item == Items.TORCH
            || item == Items.COAL || item == Items.CHARCOAL
            || item == Items.WATER_BUCKET || item == Items.BUCKET
            || item == Items.SHIELD || item == Items.ARROW
            || item == Items.CRAFTING_TABLE || item == Items.FURNACE || item == Items.CHEST
            || ZainInventoryManager.isToolOrWeapon(stack)
            || item instanceof ArmorItem) {
            return PriorityCategory.ESSENTIAL;
        }
        String path = BuiltInRegistries.ITEM.getKey(item).getPath().toLowerCase(Locale.ROOT);
        if (stack.is(ItemTags.LOGS) || stack.is(ItemTags.PLANKS) || stack.is(ItemTags.WOOL)
            || stack.is(ItemTags.BEDS)
            || item == Items.STICK || item == Items.COBBLESTONE || item == Items.COBBLED_DEEPSLATE
            || item == Items.STONE || item == Items.IRON_INGOT || item == Items.RAW_IRON
            || item == Items.GOLD_INGOT || item == Items.RAW_GOLD || item == Items.COPPER_INGOT
            || item == Items.RAW_COPPER || item == Items.REDSTONE || item == Items.LAPIS_LAZULI
            || item == Items.FLINT || item == Items.STRING || item == Items.FEATHER
            || item == Items.LEATHER || item == Items.WHEAT || item == Items.WHEAT_SEEDS
            || item == Items.OBSIDIAN || item == Items.BLAZE_ROD || item == Items.ENDER_PEARL) {
            return PriorityCategory.USEFUL;
        }
        if (item instanceof BlockItem) {
            if (path.contains("dirt") || path.contains("gravel") || path.contains("andesite")
                || path.contains("diorite") || path.contains("granite") || path.contains("tuff")
                || path.contains("netherrack")) {
                return PriorityCategory.UNNECESSARY;
            }
            return PriorityCategory.OPTIONAL;
        }
        if (path.contains("rotten_flesh") || path.contains("poisonous_potato")
            || path.contains("flower") || path.contains("poppy") || path.contains("dandelion")
            || path.contains("sapling") || path.contains("bone")) {
            return PriorityCategory.OPTIONAL;
        }
        return PriorityCategory.OPTIONAL;
    }

    public static int countAllLogs(SimpleContainer inv) {
        int total = 0;
        for (Item item : ALL_LOGS) total += ZainInventoryManager.countItem(inv, item);
        return total;
    }

    public static int countAllPlanks(SimpleContainer inv) {
        int total = 0;
        for (Item item : ALL_PLANKS) total += ZainInventoryManager.countItem(inv, item);
        return total;
    }

    /** Returns plank-equivalent wood count (1 log = 4 planks). */
    public static int countAllWoodValue(SimpleContainer inv) {
        return countAllPlanks(inv) + countAllLogs(inv) * 4;
    }

    public static int countWool(SimpleContainer inv) {
        int total = 0;
        for (Item item : ALL_WOOL) total += ZainInventoryManager.countItem(inv, item);
        return total;
    }

    public static int countAllFood(SimpleContainer inv) {
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.isEdible() && !st.is(Items.ROTTEN_FLESH)
                && !st.is(Items.POISONOUS_POTATO) && !st.is(Items.SPIDER_EYE)) {
                total += st.getCount();
            }
        }
        return total;
    }

    public static int countRawFood(SimpleContainer inv) {
        int total = 0;
        for (Item item : RAW_FOODS) total += ZainInventoryManager.countItem(inv, item);
        return total;
    }

    public static int countCookedFood(SimpleContainer inv) {
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || !st.isEdible()) continue;
            Item item = st.getItem();
            if (item == Items.ROTTEN_FLESH || item == Items.POISONOUS_POTATO || item == Items.SPIDER_EYE) continue;
            boolean isRaw = false;
            for (Item r : RAW_FOODS) {
                if (item == r) {
                    isRaw = true;
                    break;
                }
            }
            if (!isRaw) total += st.getCount();
        }
        return total;
    }

    public static int countRawOres(SimpleContainer inv) {
        int total = 0;
        for (Item item : RAW_ORES) total += ZainInventoryManager.countItem(inv, item);
        return total;
    }

    public static int countFuel(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.COAL)
            + ZainInventoryManager.countItem(inv, Items.CHARCOAL);
    }

    public static int countTorches(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.TORCH);
    }

    public static int countCobbleAndStone(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.COBBLESTONE)
            + ZainInventoryManager.countItem(inv, Items.COBBLED_DEEPSLATE)
            + ZainInventoryManager.countItem(inv, Items.STONE);
    }

    public static int countIron(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.IRON_INGOT);
    }

    public static int countGold(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.GOLD_INGOT);
    }

    public static int countDiamond(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.DIAMOND);
    }

    public static int countRedstone(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.REDSTONE);
    }

    public static int countLapis(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.LAPIS_LAZULI);
    }

    public static int countSticks(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.STICK);
    }

    public static boolean hasCraftingTableItem(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.CRAFTING_TABLE) > 0;
    }

    public static boolean hasFurnaceItem(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.FURNACE) > 0;
    }

    public static boolean hasChestItem(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.CHEST) > 0;
    }

    public static boolean hasBedItem(SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.is(ItemTags.BEDS)) return true;
        }
        return false;
    }

    public static boolean isToolDamaged(ItemStack stack, int threshold) {
        if (stack == null || stack.isEmpty() || !stack.isDamageableItem()) return false;
        int remaining = stack.getMaxDamage() - stack.getDamageValue();
        return remaining <= Math.max(1, threshold);
    }

    public static ItemStack findBestUsableToolStack(ZainEntity zain, String kind, int lowThreshold) {
        ItemStack best = ItemStack.EMPTY;
        float bestScore = 0f;
        ItemStack main = zain.getMainHandItem();
        if (isKindMatch(main, kind) && !isToolDamaged(main, lowThreshold)) {
            best = main;
            bestScore = getKindScore(main, kind);
        }
        SimpleContainer inv = zain.getBackpack();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!isKindMatch(st, kind) || isToolDamaged(st, lowThreshold)) continue;
            float sc = getKindScore(st, kind);
            if (sc > bestScore) {
                bestScore = sc;
                best = st;
            }
        }
        return best;
    }

    public static boolean isMissingOrDamagedTool(ZainEntity zain, String kind, int lowThreshold) {
        return findBestUsableToolStack(zain, kind, lowThreshold).isEmpty();
    }

    public static boolean hasAnyToolOfKind(ZainEntity zain, String kind) {
        if (isKindMatch(zain.getMainHandItem(), kind)) return true;
        SimpleContainer inv = zain.getBackpack();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (isKindMatch(inv.getItem(i), kind)) return true;
        }
        return false;
    }

    private static boolean isKindMatch(ItemStack st, String kind) {
        if (st == null || st.isEmpty()) return false;
        Item item = st.getItem();
        return switch (kind) {
            case "pickaxe" -> item instanceof PickaxeItem;
            case "axe" -> item instanceof AxeItem;
            case "shovel" -> item instanceof ShovelItem;
            case "hoe" -> item instanceof HoeItem;
            case "sword" -> item instanceof SwordItem;
            default -> false;
        };
    }

    private static float getKindScore(ItemStack st, String kind) {
        if ("sword".equals(kind)) {
            return ZainInventoryManager.getMeleeWeaponScore(st);
        }
        return ZainInventoryManager.getToolSpeedScore(st, kind);
    }

    /** Returns 0=none, 1=wood/gold, 2=stone, 3=iron, 4=diamond, 5=netherite. */
    public static int getTierLevel(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        Item item = stack.getItem();
        Tier tier = null;
        if (item instanceof PickaxeItem p) tier = p.getTier();
        else if (item instanceof AxeItem a) tier = a.getTier();
        else if (item instanceof ShovelItem s) tier = s.getTier();
        else if (item instanceof HoeItem h) tier = h.getTier();
        else if (item instanceof SwordItem sw) tier = sw.getTier();
        if (tier != null) {
            if (tier == Tiers.NETHERITE) return 5;
            if (tier == Tiers.DIAMOND) return 4;
            if (tier == Tiers.IRON) return 3;
            if (tier == Tiers.STONE) return 2;
            return 1;
        }
        if (item instanceof ArmorItem armor) {
            ArmorMaterial mat = armor.getMaterial();
            if (mat == ArmorMaterials.NETHERITE) return 5;
            if (mat == ArmorMaterials.DIAMOND) return 4;
            if (mat == ArmorMaterials.IRON) return 3;
            if (mat == ArmorMaterials.CHAIN) return 2;
            return 1;
        }
        return 0;
    }

    public static int getBestToolTierLevel(ZainEntity zain, String kind) {
        int best = isKindMatch(zain.getMainHandItem(), kind) ? getTierLevel(zain.getMainHandItem()) : 0;
        SimpleContainer inv = zain.getBackpack();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (isKindMatch(st, kind)) {
                best = Math.max(best, getTierLevel(st));
            }
        }
        return best;
    }

    public static int getArmorDefenseTotal(ZainEntity zain) {
        int total = 0;
        for (EquipmentSlot slot : new EquipmentSlot[]{ EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET }) {
            ItemStack st = zain.getItemBySlot(slot);
            if (st.getItem() instanceof ArmorItem armor) total += armor.getDefense();
        }
        return total;
    }

    public static boolean hasShield(ZainEntity zain) {
        return zain.getOffhandItem().getItem() instanceof ShieldItem
            || ZainInventoryManager.findShieldSlot(zain.getBackpack()) >= 0;
    }

    public static boolean hasWeapon(ZainEntity zain) {
        return ZainInventoryManager.getMeleeWeaponScore(zain.getMainHandItem()) > 0f
            || ZainInventoryManager.findBestWeaponSlot(zain.getBackpack()) >= 0;
    }

    public static ProgressionTier getProgressionTier(ZainEntity zain) {
        int pickTier = getBestToolTierLevel(zain, "pickaxe");
        int armorDef = getArmorDefenseTotal(zain);
        if (pickTier >= 4 && armorDef >= 16) return ProgressionTier.NETHER_PREP;
        if (pickTier >= 4 || countDiamond(zain.getBackpack()) >= 3) return ProgressionTier.DIAMOND;
        if (pickTier >= 3 || armorDef >= 10) return ProgressionTier.IRON;
        if (pickTier >= 2) return ProgressionTier.STONE;
        return ProgressionTier.WOOD;
    }

    /**
     * Picks the single highest-value legitimate craftable upgrade whose ingredients
     * are ALREADY present inside Zain's backpack. Returns null if nothing useful can be crafted right now.
     */
    public static String pickNextCraftableUpgrade(ZainEntity zain) {
        return pickNextCraftableUpgrade(zain, "upgrade_and_share");
    }

    public static String pickNextCraftableUpgrade(ZainEntity zain, String gearShareMode) {
        SimpleContainer inv = zain.getBackpack();
        String mode = gearShareMode == null ? "upgrade_and_share" : gearShareMode.trim().toLowerCase(Locale.ROOT);
        boolean allowRareSelfUpgrade = !"ask_rare".equals(mode)
            && (!"player_first".equals(mode) || countDiamond(inv) >= 16);
        int lowDur = ZainConfig.COMMON.lowToolDurabilityThreshold.get();
        int woodVal = countAllWoodValue(inv);
        int planks = countAllPlanks(inv);
        int sticks = countSticks(inv);
        int cobble = countCobbleAndStone(inv);
        int iron = countIron(inv);
        int diamond = countDiamond(inv);
        int fuel = countFuel(inv);
        int torches = countTorches(inv);

        // 1. Torches if low and materials ready (logs/planks auto-convert to sticks inside ZainCraftGoal!)
        if (torches < ZainConfig.COMMON.minTorchTarget.get() && (sticks >= 1 || woodVal >= 2) && fuel >= 1) {
            return "torch";
        }

        // 2. Replace missing or nearly-broken essential tools (sticks auto-craft from woodVal)
        if (isMissingOrDamagedTool(zain, "pickaxe", lowDur)
            && (diamond >= 3 && (sticks >= 2 || woodVal >= 2)
                || iron >= 3 && (sticks >= 2 || woodVal >= 2)
                || cobble >= 3 && (sticks >= 2 || woodVal >= 2)
                || woodVal >= (sticks >= 2 ? 3 : 5))) {
            return "pickaxe";
        }
        if (isMissingOrDamagedTool(zain, "sword", lowDur)
            && (diamond >= 2 && (sticks >= 1 || woodVal >= 2)
                || iron >= 2 && (sticks >= 1 || woodVal >= 2)
                || cobble >= 2 && (sticks >= 1 || woodVal >= 2)
                || woodVal >= (sticks >= 1 ? 2 : 4))) {
            return "sword";
        }
        if (isMissingOrDamagedTool(zain, "axe", lowDur)
            && (diamond >= 3 && (sticks >= 2 || woodVal >= 2)
                || iron >= 3 && (sticks >= 2 || woodVal >= 2)
                || cobble >= 3 && (sticks >= 2 || woodVal >= 2)
                || woodVal >= (sticks >= 2 ? 3 : 5))) {
            return "axe";
        }
        if (isMissingOrDamagedTool(zain, "shovel", lowDur)
            && (iron >= 1 || cobble >= 1) && (sticks >= 2 || woodVal >= 2)) {
            return "shovel";
        }

        // 3. Shield for survival safety
        if (!hasShield(zain) && iron >= 1 && woodVal >= 6) {
            return "shield";
        }

        // 4. Legitimate Netherite upgrades if template + ingot + diamond piece exist (respect gearShareMode)
        if (allowRareSelfUpgrade
            && ZainInventoryManager.countItem(inv, Items.NETHERITE_INGOT) >= 1
            && ZainInventoryManager.countItem(inv, Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE) >= 1) {
            if (getBestToolTierLevel(zain, "pickaxe") == 4) return "netherite_pickaxe";
            if (getBestToolTierLevel(zain, "sword") == 4) return "netherite_sword";
            if (getBestToolTierLevel(zain, "axe") == 4) return "netherite_axe";
            if (getBestToolTierLevel(zain, "shovel") == 4) return "netherite_shovel";
            if (getTierLevel(zain.getItemBySlot(EquipmentSlot.CHEST)) == 4) return "netherite_chestplate";
            if (getTierLevel(zain.getItemBySlot(EquipmentSlot.LEGS)) == 4) return "netherite_leggings";
            if (getTierLevel(zain.getItemBySlot(EquipmentSlot.HEAD)) == 4) return "netherite_helmet";
            if (getTierLevel(zain.getItemBySlot(EquipmentSlot.FEET)) == 4) return "netherite_boots";
        }

        // 5. Diamond tier tool & armor upgrades (respect gearShareMode)
        boolean canMakeTwoSticks = sticks >= 2 || woodVal >= 2;
        boolean canMakeOneStick = sticks >= 1 || woodVal >= 2;
        if (allowRareSelfUpgrade) {
            if (diamond >= 3 && canMakeTwoSticks && getBestToolTierLevel(zain, "pickaxe") < 4) return "diamond_pickaxe";
            if (diamond >= 2 && canMakeOneStick && getBestToolTierLevel(zain, "sword") < 4) return "diamond_sword";
            if (diamond >= 3 && canMakeTwoSticks && getBestToolTierLevel(zain, "axe") < 4) return "diamond_axe";
            if (diamond >= 1 && canMakeTwoSticks && getBestToolTierLevel(zain, "shovel") < 4) return "diamond_shovel";
            if (diamond >= 8 && getTierLevel(zain.getItemBySlot(EquipmentSlot.CHEST)) < 4) return "diamond_chestplate";
            if (diamond >= 7 && getTierLevel(zain.getItemBySlot(EquipmentSlot.LEGS)) < 4) return "diamond_leggings";
            if (diamond >= 5 && getTierLevel(zain.getItemBySlot(EquipmentSlot.HEAD)) < 4) return "diamond_helmet";
            if (diamond >= 4 && getTierLevel(zain.getItemBySlot(EquipmentSlot.FEET)) < 4) return "diamond_boots";
        }

        // 6. Iron tier tool & armor upgrades (explicitly request iron so diamonds are never accidentally spent)
        if (iron >= 3 && canMakeTwoSticks && getBestToolTierLevel(zain, "pickaxe") < 3) return "iron_pickaxe";
        if (iron >= 2 && canMakeOneStick && getBestToolTierLevel(zain, "sword") < 3) return "iron_sword";
        if (iron >= 3 && canMakeTwoSticks && getBestToolTierLevel(zain, "axe") < 3) return "iron_axe";
        if (iron >= 1 && canMakeTwoSticks && getBestToolTierLevel(zain, "shovel") < 3) return "iron_shovel";
        if (iron >= 8 && getTierLevel(zain.getItemBySlot(EquipmentSlot.CHEST)) < 3) return "iron_chestplate";
        if (iron >= 7 && getTierLevel(zain.getItemBySlot(EquipmentSlot.LEGS)) < 3) return "iron_leggings";
        if (iron >= 5 && getTierLevel(zain.getItemBySlot(EquipmentSlot.HEAD)) < 3) return "iron_helmet";
        if (iron >= 4 && getTierLevel(zain.getItemBySlot(EquipmentSlot.FEET)) < 3) return "iron_boots";

        // 7. Stone tier upgrades over wood
        if (cobble >= 3 && canMakeTwoSticks && getBestToolTierLevel(zain, "pickaxe") < 2) return "stone_pickaxe";
        if (cobble >= 2 && canMakeOneStick && getBestToolTierLevel(zain, "sword") < 2) return "stone_sword";
        if (cobble >= 3 && canMakeTwoSticks && getBestToolTierLevel(zain, "axe") < 2) return "stone_axe";
        if (cobble >= 1 && canMakeTwoSticks && getBestToolTierLevel(zain, "shovel") < 2) return "stone_shovel";

        // 8. Bread if wheat ready
        if (ZainInventoryManager.countItem(inv, Items.WHEAT) >= 3 && countAllFood(inv) < ZainConfig.COMMON.minFoodTarget.get()) {
            return "bread";
        }

        // 9. Bed only if at least 3 wool of the SAME color exist
        if (hasMatchingWoolSet(inv, 3) && woodVal >= 3 && !hasBedItem(inv)) {
            return "bed";
        }

        return null;
    }

    /**
     * Suggests crafting spare matching iron/diamond gear to store in base chests for the player
     * once Zain already has solid gear and genuine surplus materials exist.
     */
    public static String pickSparePlayerGearCraft(ZainEntity zain, String gearShareMode) {
        String mode = gearShareMode == null ? "upgrade_and_share" : gearShareMode.trim().toLowerCase(Locale.ROOT);
        if (!"upgrade_and_share".equals(mode) && !"spare_player".equals(mode)) return null;
        SimpleContainer inv = zain.getBackpack();
        int sticks = countSticks(inv);
        int woodVal = countAllWoodValue(inv);
        boolean canMakeSticks = sticks >= 2 || woodVal >= 2;
        int iron = countIron(inv);
        int diamond = countDiamond(inv);
        int armorDef = getArmorDefenseTotal(zain);
        int pickTier = getBestToolTierLevel(zain, "pickaxe");

        // Spare diamond pickaxe/sword only when Zain is already full diamond & has extra diamonds
        if (pickTier >= 4 && armorDef >= 20 && diamond >= 14 && canMakeSticks) {
            if (ZainInventoryManager.countItem(inv, Items.DIAMOND_PICKAXE) < 2) return "diamond_pickaxe";
            if (ZainInventoryManager.countItem(inv, Items.DIAMOND_SWORD) < 2) return "diamond_sword";
        }
        // Spare iron gear once Zain has iron+ tools/armor & plenty of surplus ingots
        if (pickTier >= 3 && armorDef >= 15 && iron >= 18 && canMakeSticks) {
            if (ZainInventoryManager.countItem(inv, Items.IRON_PICKAXE) < 2) return "iron_pickaxe";
            if (ZainInventoryManager.countItem(inv, Items.IRON_CHESTPLATE) < 1 && getTierLevel(zain.getItemBySlot(EquipmentSlot.CHEST)) >= 3) {
                return "iron_chestplate";
            }
        }
        return null;
    }

    public static boolean canCraftEnchantingTable(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.OBSIDIAN) >= 4
            && countDiamond(inv) >= 2
            && ZainInventoryManager.countItem(inv, Items.BOOK) >= 1
            && ZainInventoryManager.countItem(inv, Items.ENCHANTING_TABLE) == 0;
    }

    private static boolean hasMatchingWoolSet(SimpleContainer inv, int amount) {
        for (Item w : ALL_WOOL) {
            if (ZainInventoryManager.countItem(inv, w) >= amount) return true;
        }
        return false;
    }

    public static boolean isSurplusForStorage(ItemStack stack) {
        PriorityCategory cat = classifyItem(stack);
        return cat == PriorityCategory.UNNECESSARY || cat == PriorityCategory.OPTIONAL;
    }

    public static String buildStatusSummary(ZainEntity zain) {
        SimpleContainer inv = zain.getBackpack();
        ProgressionTier tier = getProgressionTier(zain);
        return String.format("Tier: %s | Food:%d Wood:%d Cobble:%d Fuel:%d Torch:%d Iron:%d Dia:%d Armor:%d Bag:%d/27",
            tier.name(),
            countAllFood(inv),
            countAllWoodValue(inv),
            countCobbleAndStone(inv),
            countFuel(inv),
            countTorches(inv),
            countIron(inv),
            countDiamond(inv),
            getArmorDefenseTotal(zain),
            ZainInventoryManager.countFilledSlots(inv));
    }

    public static boolean isUtilityBlock(net.minecraft.world.level.block.Block block) {
        return block == Blocks.CRAFTING_TABLE || block == Blocks.FURNACE || block == Blocks.CHEST;
    }
}
