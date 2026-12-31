package com.zainai.expansion;

import com.zainai.brain.ZainBrainCore;
import com.zainai.building.BuildPlan;
import com.zainai.data.ZainSavedData;
import com.zainai.data.ZainWorldChronicle;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ai.ZainCampaignManager;
import com.zainai.entity.ai.ZainEconomyManager;
import com.zainai.entity.ai.ZainInventoryManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Expansion 3.0 — Intelligent Villager Trading & Economy System.
 * Connected with Smart Storage (ZainEconomyManager) and Advanced Building (BuildPlan):
 * - Scans real nearby villagers, records persistent professions/coords/offers into ZainSavedData & Chronicle.
 * - Evaluates real trade costs, rewards, stock status, rare-item protection, and build-material usefulness.
 * - Executes real authorized trades (retrieve cost from storage -> trade -> store non-reserved reward).
 * - Never invents villagers, offers, discounts, emeralds, or trades.
 */
public final class ZainTradingManager {
    public record TradeEvaluation(
        String costSummary,
        String rewardSummary,
        boolean outOfStock,
        boolean affordableNow,
        boolean usesRareItem,
        boolean matchesActiveBuild,
        int valueScore,
        String note
    ) {}

    private ZainTradingManager() {}

    public static TradeEvaluation evaluateOffer(
        MerchantOffer offer,
        SimpleContainer inv,
        ZainSavedData data,
        BuildPlan activeBuild
    ) {
        if (offer == null) {
            return new TradeEvaluation("none", "none", true, false, false, false, -100, "Invalid offer");
        }
        ItemStack costA = offer.getCostA();
        ItemStack costB = offer.getCostB();
        ItemStack res = offer.getResult();
        String costStr = formatStack(costA) + (costB.isEmpty() ? "" : " + " + formatStack(costB));
        String resStr = formatStack(res);
        boolean locked = offer.isOutOfStock();

        boolean rareCost = (!costA.isEmpty() && isProtectedTradeCost(costA))
            || (!costB.isEmpty() && isProtectedTradeCost(costB));
        boolean matchesBuild = false;
        if (activeBuild != null && !activeBuild.isComplete() && !res.isEmpty()) {
            String resPath = BuiltInRegistries.ITEM.getKey(res.getItem()).getPath().toLowerCase(Locale.ROOT);
            for (String k : activeBuild.getMaterialCounts().keySet()) {
                if (k.replace("minecraft:", "").equalsIgnoreCase(resPath)) {
                    matchesBuild = true;
                    break;
                }
            }
        }

        boolean affordable = false;
        if (!locked && inv != null) {
            boolean sameItem = !costA.isEmpty() && !costB.isEmpty() && costA.is(costB.getItem());
            if (sameItem) {
                affordable = ZainInventoryManager.countItem(inv, costA.getItem()) >= (costA.getCount() + costB.getCount());
            } else {
                boolean okA = costA.isEmpty() || ZainInventoryManager.countItem(inv, costA.getItem()) >= costA.getCount();
                boolean okB = costB.isEmpty() || ZainInventoryManager.countItem(inv, costB.getItem()) >= costB.getCount();
                affordable = okA && okB;
            }
        }

        int score = 0;
        String note = "Standard offer";
        if (locked) {
            score -= 100;
            note = "Out of stock";
        } else {
            if (res.is(Items.EMERALD)) {
                int costTotal = Math.max(1, costA.getCount() + costB.getCount());
                score += Math.max(1, 32 - costTotal);
                note = "Emerald income";
            }
            if (res.is(Items.ENCHANTED_BOOK)) {
                score += 45;
                Map<Enchantment, Integer> ench = EnchantmentHelper.getEnchantments(res);
                if (!ench.isEmpty()) {
                    note = "Enchanted book: " + formatEnchantments(ench);
                } else {
                    note = "Enchanted book";
                }
            }
            if (res.getItem().isEdible()) {
                score += 18;
                note = "Food supply";
            }
            if (matchesBuild) {
                score += 40;
                note = "Matches active build!";
            }
            if (rareCost) {
                score -= 25;
                note += " (uses rare/reserved cost)";
            }
            if (costA.is(Items.EMERALD) && costA.getCount() >= 12) {
                score -= 15;
                note += " (expensive)";
            }
            if (data != null && activeBuild == null && ZainEconomyManager.isReservedForBuildPlan(data, costA)) {
                score -= 20;
            }
        }
        return new TradeEvaluation(costStr, resStr, locked, affordable, rareCost, matchesBuild, score, note);
    }

    private static boolean isProtectedTradeCost(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        Item i = st.getItem();
        return i == Items.DIAMOND || i == Items.DIAMOND_BLOCK || i == Items.NETHERITE_INGOT
            || i == Items.NETHERITE_SCRAP || i == Items.ANCIENT_DEBRIS
            || i == Items.TOTEM_OF_UNDYING || i == Items.ENCHANTED_GOLDEN_APPLE;
    }

    private static String formatStack(ItemStack st) {
        if (st == null || st.isEmpty()) return "none";
        return st.getCount() + "x " + st.getHoverName().getString();
    }

    private static String formatEnchantments(Map<Enchantment, Integer> ench) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<Enchantment, Integer> e : ench.entrySet()) {
            out.add(e.getKey().getFullname(e.getValue()).getString());
        }
        return String.join(", ", out);
    }

    public static String scanNearbyTrades(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        if (zain == null || sl == null || data == null) return "Trading: Zain is not currently active.";
        List<Villager> villagers = sl.getEntitiesOfClass(Villager.class, zain.getBoundingBox().inflate(24.0), Villager::isAlive);
        if (villagers.isEmpty()) return "No villagers observed within 24 blocks.";
        villagers.sort(Comparator.comparingDouble(zain::distanceToSqr));
        int bagEmeralds = ZainInventoryManager.countItem(zain.getBackpack(), Items.EMERALD);
        int chestEmeralds = ZainEconomyManager.getChestStockCount(data, sl, "emerald");
        long day = ZainCampaignManager.getWorldDay(sl);
        String dimId = sl.dimension().location().toString();
        BuildPlan activePlan = data.getActiveBuildPlan();

        StringBuilder sb = new StringBuilder("=== NEARBY TRADES (" + villagers.size() + " villager(s) | Emeralds Bag:" + bagEmeralds + " Chest:" + chestEmeralds + ") ===\n");
        int shown = 0;
        for (Villager v : villagers) {
            String prof = v.getVillagerData().getProfession().name();
            MerchantOffers offers = v.getOffers();
            StringBuilder offerSum = new StringBuilder();
            int outCount = 0;
            int oc = 0;
            for (MerchantOffer o : offers) {
                if (o.isOutOfStock()) outCount++;
                TradeEvaluation eval = evaluateOffer(o, zain.getBackpack(), data, activePlan);
                if (oc < 4) {
                    if (oc > 0) offerSum.append("; ");
                    offerSum.append(eval.costSummary()).append(" -> ").append(eval.rewardSummary());
                    if (eval.outOfStock()) offerSum.append(" [LOCKED]");
                    else if (eval.matchesActiveBuild()) offerSum.append(" [BUILD]");
                    oc++;
                }
            }
            if (offers.isEmpty()) {
                offerSum.append("no active offers");
            }
            // Persist real villager memory
            data.upsertVillagerMemory(new ZainSavedData.VillagerMemoryRecord(
                v.getStringUUID(),
                prof,
                dimId,
                v.blockPosition().immutable(),
                offerSum.toString(),
                outCount,
                day,
                "Scanned live"
            ));
            if (!"none".equalsIgnoreCase(prof)) {
                data.addWaypoint(new ZainBrainCore.NamedLocation(
                    "trader_" + prof.toLowerCase(Locale.ROOT), "TRADER",
                    dimId, v.blockPosition().immutable(), true, day));
                data.getChronicle().upsertSpatial(new ZainWorldChronicle.SpatialRecord(
                    prof + " Villager", ZainWorldChronicle.LocationCategory.TRADING_HALL,
                    dimId, v.blockPosition().toShortString(), day,
                    "Offers: " + offerSum, "unknown", "unknown", "unknown",
                    "none", "active", "none", ZainWorldChronicle.VerificationStatus.CONFIRMED
                ));
            }
            if (shown < 4 && !offers.isEmpty()) {
                shown++;
                sb.append(shown).append(". ").append(prof).append(" @ ").append(v.blockPosition().toShortString())
                  .append(": ").append(offerSum).append("\n");
            }
        }
        if (shown == 0) sb.append("Nearby villagers have no unlocked offers yet.");
        String result = sb.toString().trim();
        data.setLastTradingAction("Scanned " + villagers.size() + " villager(s); recorded offers.");
        return result;
    }

    /** Cross-system bridge (System 2 Building -> System 3 Trading): checks if live/remembered villagers sell missing build blocks. */
    public static String findTradesForMissingMaterials(
        ZainEntity zain,
        ServerLevel sl,
        ZainSavedData data,
        Map<String, Integer> missingMaterials
    ) {
        if (sl == null || data == null || missingMaterials == null || missingMaterials.isEmpty()) return "";
        List<String> matches = new ArrayList<>();
        if (zain != null) {
            List<Villager> live = sl.getEntitiesOfClass(Villager.class, zain.getBoundingBox().inflate(32.0), Villager::isAlive);
            for (Villager v : live) {
                for (MerchantOffer o : v.getOffers()) {
                    if (o.isOutOfStock() || o.getResult().isEmpty()) continue;
                    String path = BuiltInRegistries.ITEM.getKey(o.getResult().getItem()).getPath().toLowerCase(Locale.ROOT);
                    if (missingMaterials.containsKey(path)) {
                        matches.add(v.getVillagerData().getProfession().name() + " sells " + formatStack(o.getResult())
                            + " for " + formatStack(o.getCostA()) + " @ " + v.blockPosition().toShortString());
                        if (matches.size() >= 4) break;
                    }
                }
                if (matches.size() >= 4) break;
            }
        }
        if (matches.isEmpty()) {
            for (ZainSavedData.VillagerMemoryRecord vm : data.getVillagerMemories()) {
                String lowerOffers = vm.offersSummary().toLowerCase(Locale.ROOT);
                for (String mk : missingMaterials.keySet()) {
                    String readable = mk.replace('_', ' ');
                    if (lowerOffers.contains(readable)) {
                        matches.add("Remembered " + vm.profession() + " @ " + vm.pos().toShortString() + " may sell " + readable);
                        break;
                    }
                }
                if (matches.size() >= 3) break;
            }
        }
        return matches.isEmpty() ? "" : ("Trading options: " + String.join(" | ", matches));
    }

    public static String findBestEmeraldTrade(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        if (zain == null || sl == null) return "Zain must be active to check live emerald trades.";
        scanNearbyTrades(zain, sl, data);
        List<Villager> villagers = sl.getEntitiesOfClass(Villager.class, zain.getBoundingBox().inflate(24.0), Villager::isAlive);
        String bestText = null;
        int bestScore = Integer.MIN_VALUE;
        for (Villager v : villagers) {
            for (MerchantOffer o : v.getOffers()) {
                if (o.isOutOfStock() || !o.getResult().is(Items.EMERALD)) continue;
                TradeEvaluation ev = evaluateOffer(o, zain.getBackpack(), data, data.getActiveBuildPlan());
                if (ev.valueScore() > bestScore) {
                    bestScore = ev.valueScore();
                    bestText = v.getVillagerData().getProfession().name() + " @ " + v.blockPosition().toShortString()
                        + ": " + ev.costSummary() + " -> " + ev.rewardSummary()
                        + (ev.affordableNow() ? " [AFFORDABLE NOW]" : " [NEED ITEMS]");
                }
            }
        }
        String out = bestText != null ? ("Best emerald trade: " + bestText) : "No in-stock emerald-buying villager trade found within 24 blocks.";
        data.setLastTradingAction(out);
        return out;
    }

    public static String findUsefulBookVillager(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        if (sl == null || data == null) return "Unavailable.";
        if (zain != null) scanNearbyTrades(zain, sl, data);
        List<String> found = new ArrayList<>();
        if (zain != null) {
            for (Villager v : sl.getEntitiesOfClass(Villager.class, zain.getBoundingBox().inflate(32.0), Villager::isAlive)) {
                for (MerchantOffer o : v.getOffers()) {
                    if (o.getResult().is(Items.ENCHANTED_BOOK)) {
                        Map<Enchantment, Integer> ench = EnchantmentHelper.getEnchantments(o.getResult());
                        found.add(v.getVillagerData().getProfession().name() + " @ " + v.blockPosition().toShortString()
                            + " -> " + (ench.isEmpty() ? "Enchanted Book" : formatEnchantments(ench))
                            + " (" + formatStack(o.getCostA()) + (o.isOutOfStock() ? ", LOCKED" : "") + ")");
                    }
                }
            }
        }
        if (found.isEmpty()) {
            for (ZainSavedData.VillagerMemoryRecord vm : data.findVillagerMemoryByProfession("librarian")) {
                found.add("Remembered Librarian @ " + vm.pos().toShortString() + " (" + vm.offersSummary() + ")");
            }
        }
        String out = found.isEmpty() ? "No Librarian or enchanted book trades found yet." : String.join(" | ", found);
        data.setLastTradingAction(found.isEmpty() ? "No book villager found" : "Found " + found.size() + " book offer(s)");
        return out;
    }

    /**
     * Executes the first affordable trade on the nearest matching villager using real backpack items.
     */
    public static String executeBestAffordableTrade(ZainEntity zain, ServerLevel sl, ZainSavedData data, String itemQuery) {
        return executeAuthorizedTradeWithStorage(zain, sl, data, itemQuery, false, false);
    }

    /**
     * Cross-system bridge (System 1 Storage <-> System 3 Trading):
     * Optionally retrieves cost items from confirmed loaded storage, protects rare/reserved items
     * unless explicitly approved, executes the real vanilla offer, and optionally stores surplus back.
     */
    public static String executeAuthorizedTradeWithStorage(
        ZainEntity zain,
        ServerLevel sl,
        ZainSavedData data,
        String itemQuery,
        boolean allowStorageRetrieve,
        boolean allowRareSpend
    ) {
        if (zain == null || sl == null || data == null) return "Zain not active.";
        List<Villager> villagers = sl.getEntitiesOfClass(Villager.class, zain.getBoundingBox().inflate(10.0), Villager::isAlive);
        if (villagers.isEmpty()) return "Move within 10 blocks of a villager to execute a trade.";
        villagers.sort(Comparator.comparingDouble(zain::distanceToSqr));
        String q = itemQuery == null ? "" : itemQuery.trim().toLowerCase(Locale.ROOT);
        SimpleContainer inv = zain.getBackpack();

        for (Villager v : villagers) {
            for (MerchantOffer offer : v.getOffers()) {
                if (offer.isOutOfStock()) continue;
                ItemStack result = offer.getResult();
                if (result.isEmpty()) continue;
                if (!q.isEmpty() && !result.getHoverName().getString().toLowerCase(Locale.ROOT).contains(q)
                    && !ZainInventoryManager.matchesItemQuery(result, q)) {
                    continue;
                }
                ItemStack costA = offer.getCostA();
                ItemStack costB = offer.getCostB();
                if (!allowRareSpend && (isProtectedTradeCost(costA) || isProtectedTradeCost(costB))) {
                    continue; // Protect rare/diamond/netherite items without owner authorization
                }

                // Optionally retrieve exact shortage from confirmed loaded chests
                if (allowStorageRetrieve) {
                    if (!costA.isEmpty()) {
                        int missingA = Math.max(0, costA.getCount() - ZainInventoryManager.countItem(inv, costA.getItem()));
                        if (missingA > 0) {
                            String pathA = BuiltInRegistries.ITEM.getKey(costA.getItem()).getPath();
                            ZainEconomyManager.retrieveMaterialFromStorage(zain, sl, data, pathA, missingA);
                        }
                    }
                    if (!costB.isEmpty()) {
                        int missingB = Math.max(0, costB.getCount() - ZainInventoryManager.countItem(inv, costB.getItem()));
                        if (missingB > 0) {
                            String pathB = BuiltInRegistries.ITEM.getKey(costB.getItem()).getPath();
                            ZainEconomyManager.retrieveMaterialFromStorage(zain, sl, data, pathB, missingB);
                        }
                    }
                }

                boolean sameCostItem = !costA.isEmpty() && !costB.isEmpty() && costA.is(costB.getItem());
                if (sameCostItem) {
                    int totalNeed = costA.getCount() + costB.getCount();
                    if (ZainInventoryManager.countItem(inv, costA.getItem()) < totalNeed) continue;
                    if (!ZainInventoryManager.consumeItem(inv, costA.getItem(), totalNeed)) continue;
                } else {
                    boolean hasA = costA.isEmpty() || ZainInventoryManager.countItem(inv, costA.getItem()) >= costA.getCount();
                    boolean hasB = costB.isEmpty() || ZainInventoryManager.countItem(inv, costB.getItem()) >= costB.getCount();
                    if (!hasA || !hasB) continue;
                    boolean paidA = costA.isEmpty() || ZainInventoryManager.consumeItem(inv, costA.getItem(), costA.getCount());
                    if (!paidA) continue;
                    if (!costB.isEmpty() && !ZainInventoryManager.consumeItem(inv, costB.getItem(), costB.getCount())) {
                        if (!costA.isEmpty()) {
                            ItemStack refund = inv.addItem(costA.copy());
                            if (!refund.isEmpty()) zain.spawnAtLocation(refund);
                        }
                        continue;
                    }
                }
                ItemStack bought = result.copy();
                ItemStack leftover = inv.addItem(bought);
                if (!leftover.isEmpty()) {
                    zain.spawnAtLocation(leftover);
                }
                offer.increaseUses();
                zain.syncSnapshotToOwner();
                data.recordTradeCompleted(result.getHoverName().getString(), result.getCount());
                data.addJournalEntry(new ZainBrainCore.JournalEntry(
                    ZainBrainCore.JournalType.RESOURCE,
                    "Traded for " + result.getCount() + "x " + result.getHoverName().getString(),
                    sl.dimension().location().toString(), v.blockPosition(), ZainCampaignManager.getWorldDay(sl)));
                // If storage retrieval was used, deposit non-reserved surplus nicely
                if (allowStorageRetrieve && ZainInventoryManager.countFilledSlots(inv) >= 24) {
                    ZainEconomyManager.organizeBackpackIntoStorage(zain, sl, data);
                }
                String msg = "Completed trade: received " + result.getCount() + "x " + result.getHoverName().getString() + "!";
                data.setLastTradingAction(msg);
                return msg;
            }
        }
        return "No matching affordable in-stock trade found within 10 blocks (protected rare costs skipped).";
    }

    /**
     * Handles real Trading & Economy commands from Dashboard or Chat. Returns null if not a trading command.
     */
    public static String tryHandleTradingCommand(String rawCmd, ZainEntity zain, ServerLevel sl, ServerPlayer player, ZainSavedData data) {
        if (rawCmd == null || rawCmd.isBlank() || sl == null || data == null) return null;
        String lower = rawCmd.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("emerald balance") || (lower.contains("check") && lower.contains("emerald"))) {
            int bag = zain != null ? ZainInventoryManager.countItem(zain.getBackpack(), Items.EMERALD) : 0;
            int chest = ZainEconomyManager.getChestStockCount(data, sl, "emerald");
            int pCount = 0;
            if (player != null) {
                for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                    ItemStack st = player.getInventory().getItem(i);
                    if (!st.isEmpty() && st.is(Items.EMERALD)) pCount += st.getCount();
                }
            }
            return "Emerald Balance: Player=" + pCount + ", ZainBag=" + bag + ", ConfirmedChests=" + chest
                + " (Total=" + (pCount + bag + chest) + ").";
        }
        if (lower.contains("useful book") || (lower.contains("villager") && lower.contains("book"))) {
            return findUsefulBookVillager(zain, sl, data);
        }
        if (lower.contains("find") && lower.contains("librarian")) {
            List<ZainSavedData.VillagerMemoryRecord> libs = data.findVillagerMemoryByProfession("librarian");
            if (zain != null) scanNearbyTrades(zain, sl, data);
            libs = data.findVillagerMemoryByProfession("librarian");
            if (libs.isEmpty()) return "No Librarian found nearby or in villager memory yet.";
            ZainSavedData.VillagerMemoryRecord first = libs.get(0);
            return "Librarian found @ " + first.pos().toShortString() + " (" + first.dimension() + ") — " + first.offersSummary();
        }
        if (lower.contains("nearby villager") || (lower.contains("find") && lower.contains("villager"))) {
            return scanNearbyTrades(zain, sl, data);
        }
        if (lower.contains("best emerald trade")) {
            return findBestEmeraldTrade(zain, sl, data);
        }
        if (lower.contains("available trade") || lower.contains("check trade")) {
            return scanNearbyTrades(zain, sl, data);
        }
        if (lower.startsWith("trade for food") || lower.equals("buy food")) {
            return executeAuthorizedTradeWithStorage(zain, sl, data, "food", true, false);
        }
        return null;
    }

    public static String buildEconomyTradeReport(ZainEntity zain, ZainSavedData data) {
        int emeralds = zain != null ? ZainInventoryManager.countItem(zain.getBackpack(), Items.EMERALD) : 0;
        return String.format(
            "=== TRADING & ECONOMY === BagEmeralds: %d | TradesDone: %d | LastTrade: %s | VillagersKnown: %d | Economy: +%d / -%d",
            emeralds,
            data.getTotalTradesCompleted(),
            data.getLastTradeSummary().isEmpty() ? "none" : data.getLastTradeSummary(),
            data.getVillagerMemories().size(),
            data.getTotalProduced(),
            data.getTotalConsumed()
        );
    }
}
