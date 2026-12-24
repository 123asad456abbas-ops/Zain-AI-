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
import java.util.Comparator;
import java.util.LinkedHashMap;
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
    public enum StockStatus {
        WELL_STOCKED("Well stocked"),
        SUFFICIENT("Sufficient"),
        RUNNING_LOW("Running low"),
        CRITICALLY_LOW("Critically low");

        private final String displayName;
        StockStatus(String displayName) { this.displayName = displayName; }
        public String getDisplayName() { return displayName; }
    }

    public record ResourceNeed(
        String key,
        String label,
        int priority,
        int chestCount,
        int bagCount,
        int total,
        int target,
        int missing,
        StockStatus status,
        boolean dynamicallyBoosted
    ) {}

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
     * Records what categories AND exact item counts actually exist inside a physically opened
     * container into ZainSavedData. Called automatically whenever Zain inspects, deposits into,
     * or retrieves from a chest/barrel.
     */
    public static void indexContainer(ServerLevel sl, BlockPos pos, Container container) {
        if (sl == null || pos == null || container == null) return;
        ZainSavedData data = ZainSavedData.get(sl);
        Set<String> cats = new LinkedHashSet<>();
        Map<String, Integer> itemCounts = new LinkedHashMap<>();
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack st = container.getItem(i);
            if (st.isEmpty()) continue;
            cats.add(categorizeItem(st));
            String path = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath().toLowerCase(Locale.ROOT);
            itemCounts.merge(path, st.getCount(), Integer::sum);
        }
        if (cats.isEmpty()) {
            data.removeStorageAt(pos);
            return;
        }
        for (String cat : cats) {
            data.recordStorageLocation(cat, pos);
        }
        data.recordStorageItemCounts(pos, itemCounts);
        String dimId = sl.dimension().location().toString();
        data.recordStorageSummary(pos, dimId + "|" + String.join(",", cats));
    }

    /**
     * Chest-first multi-chest audit across ALL known accessible base chests (plus nearby radius 16).
     * Respects dirty flag and cooldown so the server main thread is never spammed with redundant scans.
     */
    public static int auditAllBaseStorage(ZainEntity zain, ServerLevel sl, boolean force) {
        if (zain == null || sl == null) return 0;
        ZainSavedData data = ZainSavedData.get(sl);
        long nowMs = System.currentTimeMillis();
        long cooldownMs = ZainConfig.COMMON.storageAuditCooldownSeconds.get() * 1000L;
        if (!force && !data.isStorageDirty() && (nowMs - data.getLastStorageAuditMs()) < cooldownMs) {
            return data.getAllUniqueIndexedChests().size();
        }

        Set<BlockPos> targets = new LinkedHashSet<>();
        for (BlockPos p : data.getAllUniqueIndexedChests()) {
            if (p != null) targets.add(p.immutable());
        }
        // Also discover newly placed chests near Zain and near base home
        scanChestsAround(sl, zain.blockPosition(), 16, targets);
        String dimId = sl.dimension().location().toString();
        if (data.hasHome(dimId)) {
            BlockPos home = data.getHome(dimId);
            if (home != null && sl.hasChunkAt(home)) {
                scanChestsAround(sl, home, 16, targets);
            }
        }

        List<BlockPos> broken = new ArrayList<>();
        int scanned = 0;
        for (BlockPos pos : targets) {
            if (!matchesDimension(data, sl, pos)) continue;
            if (!sl.hasChunkAt(pos)) continue; // safely skip unloaded chunks
            BlockEntity be = sl.getBlockEntity(pos);
            if (!ZainBlockInteractHelper.isStorageContainer(be)) {
                broken.add(pos);
                continue;
            }
            Container c = ZainBlockInteractHelper.resolveContainer(sl, pos);
            if (c != null) {
                indexContainer(sl, pos, c);
                scanned++;
            }
        }
        for (BlockPos bad : broken) {
            data.removeStorageAt(bad);
        }
        data.markStorageAudited(nowMs);
        return scanned;
    }

    private static void scanChestsAround(ServerLevel sl, BlockPos center, int radius, Set<BlockPos> out) {
        for (int dx = -radius; dx <= radius; dx += 2) {
            for (int dy = -4; dy <= 4; dy++) {
                for (int dz = -radius; dz <= radius; dz += 2) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    BlockEntity be = sl.getBlockEntity(p);
                    if (ZainBlockInteractHelper.isStorageContainer(be)) {
                        out.add(p.immutable());
                    }
                }
            }
        }
    }

    public static int getBaseStockTarget(String resourceKey) {
        if (resourceKey == null) return 0;
        return switch (resourceKey.toLowerCase(Locale.ROOT)) {
            case "wood" -> ZainConfig.COMMON.baseWoodTarget.get();
            case "iron" -> ZainConfig.COMMON.baseIronTarget.get();
            case "diamond" -> ZainConfig.COMMON.baseDiamondTarget.get();
            case "food" -> ZainConfig.COMMON.baseFoodTarget.get();
            case "stone", "cobblestone" -> ZainConfig.COMMON.baseCobbleTarget.get();
            case "copper_gold", "copper", "gold" -> Math.max(16, ZainConfig.COMMON.baseIronTarget.get() / 2);
            case "coal" -> ZainConfig.COMMON.baseCoalTarget.get();
            case "redstone" -> ZainConfig.COMMON.baseRedstoneTarget.get();
            case "lapis" -> ZainConfig.COMMON.baseLapisTarget.get();
            default -> 0;
        };
    }

    public static StockStatus getStockStatus(int total, int target) {
        if (target <= 0) return StockStatus.SUFFICIENT;
        double ratio = (double) total / target;
        if (ratio >= 1.25) return StockStatus.WELL_STOCKED;
        if (ratio >= 1.0) return StockStatus.SUFFICIENT;
        if (ratio >= 0.35) return StockStatus.RUNNING_LOW;
        return StockStatus.CRITICALLY_LOW;
    }

    public static int getChestStockCount(ZainSavedData data, ServerLevel sl, String resourceKey) {
        if (data == null || sl == null || resourceKey == null) return 0;
        String rk = resourceKey.toLowerCase(Locale.ROOT);
        int total = 0;
        for (Map.Entry<Long, Map<String, Integer>> entry : data.getAllStorageItemCounts().entrySet()) {
            BlockPos pos = BlockPos.of(entry.getKey());
            if (!matchesDimension(data, sl, pos)) continue;
            for (Map.Entry<String, Integer> itemEntry : entry.getValue().entrySet()) {
                if (itemPathMatchesResource(itemEntry.getKey(), rk)) {
                    total += itemEntry.getValue();
                }
            }
        }
        return total;
    }

    public static int getBackpackStockCount(SimpleContainer inv, String resourceKey) {
        if (inv == null || resourceKey == null) return 0;
        return switch (resourceKey.toLowerCase(Locale.ROOT)) {
            case "wood" -> ZainResourcePlanner.countAllLogs(inv);
            case "iron" -> ZainResourcePlanner.countIron(inv) + ZainInventoryManager.countItem(inv, Items.RAW_IRON);
            case "diamond" -> ZainResourcePlanner.countDiamond(inv);
            case "food" -> ZainResourcePlanner.countAllFood(inv);
            case "stone", "cobblestone" -> ZainResourcePlanner.countCobbleAndStone(inv);
            case "copper_gold" -> ZainResourcePlanner.countGold(inv)
                + ZainInventoryManager.countItem(inv, Items.RAW_GOLD)
                + ZainInventoryManager.countItem(inv, Items.COPPER_INGOT)
                + ZainInventoryManager.countItem(inv, Items.RAW_COPPER);
            case "coal" -> ZainResourcePlanner.countFuel(inv);
            case "redstone" -> ZainResourcePlanner.countRedstone(inv);
            case "lapis" -> ZainResourcePlanner.countLapis(inv);
            default -> 0;
        };
    }

    public static int getCombinedStock(ServerLevel sl, ZainEntity zain, String resourceKey) {
        if (sl == null || zain == null) return 0;
        return getChestStockCount(ZainSavedData.get(sl), sl, resourceKey)
            + getBackpackStockCount(zain.getBackpack(), resourceKey);
    }

    public static int getMissingAmount(ServerLevel sl, ZainEntity zain, String resourceKey) {
        int target = getBaseStockTarget(resourceKey);
        return Math.max(0, target - getCombinedStock(sl, zain, resourceKey));
    }

    private static boolean itemPathMatchesResource(String path, String resourceKey) {
        if (path == null || path.isEmpty()) return false;
        return switch (resourceKey) {
            case "wood" -> path.endsWith("_log") || path.endsWith("_stem");
            case "iron" -> path.equals("iron_ingot") || path.equals("raw_iron") || path.equals("iron_ore") || path.equals("deepslate_iron_ore");
            case "diamond" -> path.equals("diamond") || path.equals("diamond_ore") || path.equals("deepslate_diamond_ore");
            case "food" -> isLikelyEdiblePath(path);
            case "stone", "cobblestone" -> path.equals("cobblestone") || path.equals("cobbled_deepslate") || path.equals("stone");
            case "copper_gold" -> path.equals("gold_ingot") || path.equals("raw_gold") || path.equals("copper_ingot") || path.equals("raw_copper");
            case "coal" -> path.equals("coal") || path.equals("charcoal");
            case "redstone" -> path.equals("redstone");
            case "lapis" -> path.equals("lapis_lazuli");
            default -> path.equals(resourceKey) || path.contains(resourceKey);
        };
    }

    private static boolean isLikelyEdiblePath(String path) {
        return path.equals("bread") || path.startsWith("cooked_") || path.equals("apple")
            || path.equals("golden_apple") || path.equals("golden_carrot") || path.equals("carrot")
            || path.equals("baked_potato") || path.equals("pumpkin_pie") || path.equals("steak")
            || path.equals("beetroot_soup") || path.equals("mushroom_stew") || path.equals("sweet_berries");
    }

    /**
     * Builds the ordered, dynamic resource priority queue:
     * HIGH: Wood (1), Iron (2), Diamonds (3)
     * MEDIUM: Food (4), Stone/Cobble (5), Copper/Gold (6)
     * LOW: Coal (7), Redstone (8), Lapis (9)
     * Dynamic rule: if smelting raw ores/food or running active furnace jobs and Coal is below target,
     * Coal is dynamically boosted to Priority 2 ahead of Medium tasks.
     */
    public static List<ResourceNeed> buildPrioritizedResourceNeeds(ZainEntity zain, ServerLevel sl) {
        ZainSavedData data = ZainSavedData.get(sl);
        SimpleContainer inv = zain.getBackpack();
        boolean needsSmeltingFuel = ZainResourcePlanner.countRawOres(inv) > 0
            || ZainResourcePlanner.countRawFood(inv) > 0
            || !zain.getActiveSmeltJobs().isEmpty();

        List<ResourceNeed> list = new ArrayList<>();
        list.add(buildNeed(data, sl, inv, "wood", "Wood Logs", 1, false));
        list.add(buildNeed(data, sl, inv, "iron", "Iron", 2, false));
        list.add(buildNeed(data, sl, inv, "diamond", "Diamonds", 3, false));
        list.add(buildNeed(data, sl, inv, "food", "Food", 4, false));
        list.add(buildNeed(data, sl, inv, "stone", "Cobble/Stone", 5, false));
        list.add(buildNeed(data, sl, inv, "copper_gold", "Copper/Gold", 6, false));

        int coalMissing = getMissingAmount(sl, zain, "coal");
        boolean boostCoal = needsSmeltingFuel && (coalMissing > 0 || ZainResourcePlanner.countFuel(inv) < 6);
        list.add(buildNeed(data, sl, inv, "coal", "Coal/Fuel", boostCoal ? 2 : 7, boostCoal));
        list.add(buildNeed(data, sl, inv, "redstone", "Redstone", 8, false));
        list.add(buildNeed(data, sl, inv, "lapis", "Lapis Lazuli", 9, false));

        list.sort(Comparator.comparingInt(ResourceNeed::priority)
            .thenComparingInt(n -> n.status() == StockStatus.CRITICALLY_LOW ? 0 : 1));
        return list;
    }

    private static ResourceNeed buildNeed(
        ZainSavedData data, ServerLevel sl, SimpleContainer inv,
        String key, String label, int priority, boolean boosted
    ) {
        int chestCount = getChestStockCount(data, sl, key);
        int bagCount = getBackpackStockCount(inv, key);
        int total = chestCount + bagCount;
        int target = getBaseStockTarget(key);
        int missing = Math.max(0, target - total);
        return new ResourceNeed(key, label, priority, chestCount, bagCount, total, target, missing,
            getStockStatus(total, target), boosted);
    }

    public static String buildFullStorageAuditReport(ZainEntity zain, ServerLevel sl) {
        if (zain == null || sl == null) return "Storage audit unavailable.";
        ZainSavedData data = ZainSavedData.get(sl);
        int uniqueChests = data.getAllUniqueIndexedChests().size();
        List<ResourceNeed> needs = buildPrioritizedResourceNeeds(zain, sl);
        StringBuilder sb = new StringBuilder();
        sb.append("Base Storage Audit (").append(uniqueChests).append(" chest(s)): ");
        for (int i = 0; i < needs.size(); i++) {
            ResourceNeed n = needs.get(i);
            if (i > 0) sb.append(" | ");
            sb.append(n.label()).append(": ")
              .append(n.total()).append("/").append(n.target())
              .append(" (C:").append(n.chestCount()).append("+B:").append(n.bagCount()).append(")")
              .append(" [").append(n.status().getDisplayName());
            if (n.missing() > 0) sb.append(", need ").append(n.missing());
            if (n.dynamicallyBoosted()) sb.append(", BOOSTED");
            sb.append("]");
        }
        return sb.toString();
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
     * 1) Prefers a chest that ALREADY holds the exact same dominant item (prevents scattering).
     * 2) Falls back to chests matching the dominant category with free space.
     * 3) Prunes broken chests automatically, then falls back to nearest free container in radius.
     */
    public static BlockPos findBestStorageForDeposit(ZainEntity zain, ServerLevel sl, int radius) {
        ZainSavedData data = ZainSavedData.get(sl);
        String dominantItem = findDominantSurplusItemPath(zain, data);
        String dominantCat = findDominantSurplusCategory(zain, data);
        double maxDistSq = (radius + 10.0) * (radius + 10.0);
        BlockPos origin = zain.blockPosition();
        if (dominantItem != null) {
            List<BlockPos> matchingItemChests = new ArrayList<>();
            for (Map.Entry<Long, Map<String, Integer>> entry : data.getAllStorageItemCounts().entrySet()) {
                if (entry.getValue().containsKey(dominantItem)) {
                    matchingItemChests.add(BlockPos.of(entry.getKey()));
                }
            }
            BlockPos exactMatch = pickNearestValidChest(data, sl, origin, maxDistSq,
                matchingItemChests, ZainInventoryManager::containerHasFreeSpace);
            if (exactMatch != null) return exactMatch;
        }
        if (dominantCat != null) {
            BlockPos best = pickNearestValidChest(data, sl, origin, maxDistSq,
                data.getStorageLocationList(dominantCat),
                ZainInventoryManager::containerHasFreeSpace);
            if (best != null) return best;
        }
        return ZainInventoryManager.findNearestStorageContainer(
            sl, origin, radius, ZainInventoryManager::containerHasFreeSpace);
    }

    private static String findDominantSurplusItemPath(ZainEntity zain, ZainSavedData data) {
        SimpleContainer inv = zain.getBackpack();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || isProtectedReserve(zain, data, st)) continue;
            String path = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath().toLowerCase(Locale.ROOT);
            counts.merge(path, st.getCount(), Integer::sum);
        }
        String bestKey = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue() > bestCount) {
                bestCount = e.getValue();
                bestKey = e.getKey();
            }
        }
        return bestKey;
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
