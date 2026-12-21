package com.zainai.entity.ai;

import com.zainai.building.BlueprintParser;
import com.zainai.building.BuildPlan;
import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Independent Economy & Resource Management layer for Zain.
 * Reuses ZainResourcePlanner, ZainInventoryManager, and ZainSavedData:
 * - Protects survival reserves and active BuildPlan materials from accidental storage dumps or waste.
 * - Categorizes items (wood, stone, ores, food, fuel, tools, rare, building) and indexes real
 *   storage containers whenever Zain physically opens them.
 * - Chooses matching storage containers when organizing surplus items.
 * - Tracks legitimate production/consumption totals with zero free item generation or duplication.
 */
public final class ZainEconomyManager {
    private ZainEconomyManager() {}

    public static String categorizeItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "misc";
        Item item = stack.getItem();
        if (ZainInventoryManager.isRareItem(item)) return "rare";
        if (ZainInventoryManager.isToolOrWeapon(stack) || item instanceof ArmorItem) return "tools";
        if (item.isEdible()) return "food";
        if (item == Items.COAL || item == Items.CHARCOAL || item == Items.TORCH) return "fuel";
        if (stack.is(ItemTags.LOGS) || stack.is(ItemTags.PLANKS) || item == Items.STICK) return "wood";
        String path = BuiltInRegistries.ITEM.getKey(item).getPath().toLowerCase(Locale.ROOT);
        if (path.contains("raw_iron") || path.contains("iron_ingot") || path.contains("raw_gold")
            || path.contains("gold_ingot") || path.contains("raw_copper") || path.contains("copper_ingot")
            || path.contains("redstone") || path.contains("lapis") || path.contains("emerald")
            || path.contains("quartz") || path.contains("amethyst")) {
            return "ores";
        }
        if (path.contains("cobblestone") || path.equals("stone") || path.contains("deepslate")
            || path.contains("stone_brick") || path.contains("sand") || path.contains("gravel")
            || path.contains("dirt") || path.contains("glass") || path.contains("brick")) {
            return "stone";
        }
        return "misc";
    }

    /**
     * Checks whether a stack belongs to an active BuildPlan's required materials so Zain
     * keeps project supplies accessible instead of dumping them as surplus.
     */
    public static boolean isReservedForBuildPlan(ZainSavedData data, ItemStack stack) {
        if (data == null || stack == null || stack.isEmpty()) return false;
        BuildPlan plan = data.getActiveBuildPlan();
        if (plan == null || plan.isComplete()) return false;
        Item target = stack.getItem();
        for (Map.Entry<String, Integer> entry : plan.getMaterialCounts().entrySet()) {
            Block b = BlueprintParser.resolveBlock(entry.getKey());
            if (b.asItem() == target) return true;
        }
        return false;
    }

    /**
     * Computes whether Zain still needs to hold onto at least some of this stack to preserve
     * survival minimums (food, wood, cobble, coal/fuel, torches, active BuildPlan).
     */
    public static boolean isProtectedReserve(ZainEntity zain, ZainSavedData data, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (ZainInventoryManager.isRareItem(stack.getItem())) return true;
        if (isReservedForBuildPlan(data, stack)) return true;
        SimpleContainer inv = zain.getBackpack();
        String cat = categorizeItem(stack);
        return switch (cat) {
            case "food" -> ZainResourcePlanner.countAllFood(inv) <= ZainConfig.COMMON.minFoodTarget.get();
            case "tools" -> true;
            case "fuel" -> ZainResourcePlanner.countFuel(inv) <= ZainConfig.COMMON.minCoalTarget.get()
                || stack.is(Items.TORCH);
            case "wood" -> ZainResourcePlanner.countAllWoodValue(inv) <= ZainConfig.COMMON.minWoodTarget.get();
            case "stone" -> ZainResourcePlanner.countCobbleAndStone(inv) <= ZainConfig.COMMON.minCobbleTarget.get();
            default -> stack.is(Items.ARROW) || stack.is(Items.WATER_BUCKET) || stack.is(Items.BUCKET)
                || stack.is(Items.CRAFTING_TABLE) || stack.is(Items.FURNACE) || stack.is(Items.CHEST);
        };
    }

    /** Returns the minimum survival reserve count to keep in backpack for the given category. */
    public static int getMinReserveForCategory(String category) {
        if (category == null) return 0;
        return switch (category) {
            case "food" -> ZainConfig.COMMON.minFoodTarget.get();
            case "fuel" -> ZainConfig.COMMON.minCoalTarget.get();
            case "wood" -> ZainConfig.COMMON.minWoodTarget.get();
            case "stone" -> ZainConfig.COMMON.minCobbleTarget.get();
            default -> 0;
        };
    }

    /**
     * Records what categories actually exist inside a physically opened container into ZainSavedData.
     * Called automatically whenever Zain inspects, deposits into, or retrieves from a chest/barrel.
     */
    public static void indexContainer(ServerLevel sl, BlockPos pos, Container container) {
        if (sl == null || pos == null || container == null) return;
        ZainSavedData data = ZainSavedData.get(sl);
        Set<String> cats = new LinkedHashSet<>();
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack st = container.getItem(i);
            if (st.isEmpty()) continue;
            cats.add(categorizeItem(st));
        }
        if (cats.isEmpty()) {
            data.removeStorageAt(pos);
            return;
        }
        for (String cat : cats) {
            data.recordStorageLocation(cat, pos);
        }
        String dimId = sl.dimension().location().toString();
        data.recordStorageSummary(pos, dimId + "|" + String.join(",", cats));
    }

    /** Returns true if a remembered storage summary matches the given level's dimension (or has no dim tag yet). */
    private static boolean matchesDimension(ZainSavedData data, ServerLevel sl, BlockPos pos) {
        String raw = data.getStorageSummary(pos);
        if (raw == null || raw.isEmpty() || !raw.contains("|")) return true;
        String storedDim = raw.substring(0, raw.indexOf('|'));
        return storedDim.equals(sl.dimension().location().toString());
    }

    /**
     * Picks the smartest storage container to deposit Zain's current surplus items:
     * checks ALL remembered chests matching the dominant surplus category (nearest with free space),
     * prunes broken chests automatically, and falls back to the nearest free container in radius.
     */
    public static BlockPos findBestStorageForDeposit(ZainEntity zain, ServerLevel sl, int radius) {
        ZainSavedData data = ZainSavedData.get(sl);
        String dominantCat = findDominantSurplusCategory(zain, data);
        double maxDistSq = (radius + 10.0) * (radius + 10.0);
        BlockPos origin = zain.blockPosition();
        if (dominantCat != null) {
            BlockPos best = pickNearestValidChest(data, sl, origin, maxDistSq,
                data.getStorageLocationList(dominantCat),
                ZainInventoryManager::containerHasFreeSpace);
            if (best != null) return best;
        }
        return ZainInventoryManager.findNearestStorageContainer(
            sl, origin, radius, ZainInventoryManager::containerHasFreeSpace);
    }

    /**
     * Looks up the nearest loaded remembered storage chest for a requested item query
     * across ALL indexed chests for that category (pruning broken/missing containers).
     */
    public static BlockPos findRememberedChestForQuery(ServerLevel sl, String query) {
        return findRememberedChestForQuery(sl, null, query, 0);
    }

    public static BlockPos findRememberedChestForQuery(ServerLevel sl, BlockPos from, String query, int maxDist) {
        if (sl == null || query == null || query.isBlank()) return null;
        ZainSavedData data = ZainSavedData.get(sl);
        String cat = mapQueryToCategory(query);
        if (cat == null) return null;
        double maxDistSq = maxDist > 0 ? (double) maxDist * maxDist : Double.MAX_VALUE;
        return pickNearestValidChest(data, sl, from, maxDistSq,
            data.getStorageLocationList(cat),
            c -> ZainInventoryManager.containerHasMatching(c, query));
    }

    /**
     * Finds the nearest loaded remembered chest that still contains tools, weapons, shields, or armor.
     */
    public static BlockPos findRememberedChestForTools(ServerLevel sl, BlockPos from, int maxDist) {
        if (sl == null) return null;
        ZainSavedData data = ZainSavedData.get(sl);
        double maxDistSq = maxDist > 0 ? (double) maxDist * maxDist : Double.MAX_VALUE;
        return pickNearestValidChest(data, sl, from, maxDistSq,
            data.getStorageLocationList("tools"),
            ZainInventoryManager::containerHasToolOrArmor);
    }

    private static BlockPos pickNearestValidChest(
        ZainSavedData data,
        ServerLevel sl,
        BlockPos from,
        double maxDistSq,
        List<BlockPos> candidates,
        java.util.function.Predicate<Container> filter
    ) {
        if (candidates == null || candidates.isEmpty()) return null;
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        List<BlockPos> broken = new ArrayList<>();
        for (BlockPos pos : candidates) {
            if (pos == null || !matchesDimension(data, sl, pos)) continue;
            if (!sl.hasChunkAt(pos)) continue;
            double d = from != null ? pos.distSqr(from) : 0.0;
            if (d > maxDistSq) continue;
            BlockEntity be = sl.getBlockEntity(pos);
            if (!ZainBlockInteractHelper.isStorageContainer(be)) {
                broken.add(pos);
                continue;
            }
            Container c = ZainBlockInteractHelper.resolveContainer(sl, pos);
            if (c != null && (filter == null || filter.test(c))) {
                if (from == null) return pos;
                if (d < bestDistSq) {
                    bestDistSq = d;
                    best = pos;
                }
            }
        }
        for (BlockPos bad : broken) {
            data.removeStorageAt(bad);
        }
        return best;
    }

    public static String mapQueryToCategory(String query) {
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.contains("wood") || q.contains("log") || q.contains("plank") || q.contains("lakri")) return "wood";
        if (q.contains("stone") || q.contains("cobble") || q.contains("sand") || q.contains("dirt") || q.contains("pathar")) return "stone";
        if (q.contains("iron") || q.contains("gold") || q.contains("copper") || q.contains("redstone") || q.contains("lapis") || q.contains("loha")) return "ores";
        if (q.contains("diamond") || q.contains("emerald") || q.contains("netherite") || q.contains("heera")) return "rare";
        if (q.contains("food") || q.contains("bread") || q.contains("beef") || q.contains("khana") || q.contains("roti")) return "food";
        if (q.contains("coal") || q.contains("charcoal") || q.contains("torch") || q.contains("fuel")) return "fuel";
        if (q.contains("pick") || q.contains("axe") || q.contains("sword") || q.contains("armor") || q.contains("tool") || q.contains("shield")) return "tools";
        return null;
    }

    private static String findDominantSurplusCategory(ZainEntity zain, ZainSavedData data) {
        SimpleContainer inv = zain.getBackpack();
        int stoneCount = 0;
        int woodCount = 0;
        int oreCount = 0;
        int miscCount = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || isProtectedReserve(zain, data, st)) continue;
            switch (categorizeItem(st)) {
                case "stone" -> stoneCount += st.getCount();
                case "wood" -> woodCount += st.getCount();
                case "ores" -> oreCount += st.getCount();
                default -> miscCount += st.getCount();
            }
        }
        int best = Math.max(Math.max(stoneCount, woodCount), Math.max(oreCount, miscCount));
        if (best <= 0) return null;
        if (best == stoneCount) return "stone";
        if (best == woodCount) return "wood";
        if (best == oreCount) return "ores";
        return "misc";
    }

    public static void recordProducedStack(ServerLevel sl, ItemStack stack) {
        if (sl == null || stack == null || stack.isEmpty()) return;
        ZainSavedData.get(sl).recordEconomyProduced(categorizeItem(stack), stack.getCount());
    }

    public static void recordConsumedCategory(ServerLevel sl, String category, int count) {
        if (sl == null || count <= 0) return;
        ZainSavedData.get(sl).recordEconomyConsumed(category, count);
    }

    public static String buildEconomySummary(ZainEntity zain, ZainSavedData data) {
        SimpleContainer inv = zain.getBackpack();
        StringBuilder storage = new StringBuilder();
        for (Map.Entry<String, List<BlockPos>> e : data.getAllStorageLocationsMulti().entrySet()) {
            if (!storage.isEmpty()) storage.append(", ");
            List<BlockPos> list = e.getValue();
            storage.append(e.getKey()).append("(").append(list.size()).append(")@").append(list.get(0).toShortString());
        }
        boolean reservesOk = ZainResourcePlanner.countAllFood(inv) >= ZainConfig.COMMON.minFoodTarget.get()
            && ZainResourcePlanner.countAllWoodValue(inv) >= ZainConfig.COMMON.minWoodTarget.get()
            && ZainResourcePlanner.countTorches(inv) >= ZainConfig.COMMON.minTorchTarget.get();
        return String.format(
            "Reserves:%s | Produced:%d Consumed:%d | ActiveBuildReserve:%s | Chests:%d [%s]",
            reservesOk ? "OK" : "LOW",
            data.getTotalProduced(),
            data.getTotalConsumed(),
            data.getActiveBuildPlan() != null && !data.getActiveBuildPlan().isComplete() ? data.getActiveBuildPlan().getName() : "none",
            data.getTotalIndexedChests(),
            storage.isEmpty() ? "none indexed" : storage
        );
    }

    public static String buildChestIndexSummary(ZainSavedData data) {
        Map<String, List<BlockPos>> all = data.getAllStorageLocationsMulti();
        if (all.isEmpty()) return "No chests indexed yet (Zain indexes chests whenever he opens them).";
        StringBuilder sb = new StringBuilder("Indexed chests (" + data.getTotalIndexedChests() + " unique): ");
        boolean firstCat = true;
        for (Map.Entry<String, List<BlockPos>> e : all.entrySet()) {
            if (!firstCat) sb.append(" | ");
            firstCat = false;
            sb.append(e.getKey()).append("=[");
            for (int i = 0; i < e.getValue().size(); i++) {
                if (i > 0) sb.append("; ");
                sb.append(e.getValue().get(i).toShortString());
            }
            sb.append("]");
        }
        return sb.toString();
    }
}
