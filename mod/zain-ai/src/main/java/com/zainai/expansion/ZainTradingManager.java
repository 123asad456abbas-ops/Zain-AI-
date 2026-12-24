package com.zainai.expansion;

import com.zainai.brain.ZainBrainCore;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ai.ZainCampaignManager;
import com.zainai.entity.ai.ZainInventoryManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;

import java.util.Comparator;
import java.util.List;

/**
 * Expansion 3.0 — Legitimate Trading & Economy Intelligence.
 * Inspects real vanilla villager professions and MerchantOffers, computes emerald/material costs,
 * executes approved real trades by consuming actual backpack items, and NEVER conjures emeralds.
 */
public final class ZainTradingManager {
    private ZainTradingManager() {}

    public static String scanNearbyTrades(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        if (zain == null) return "Trading: Zain is not currently active.";
        List<Villager> villagers = sl.getEntitiesOfClass(Villager.class, zain.getBoundingBox().inflate(18.0), Villager::isAlive);
        if (villagers.isEmpty()) return "No villagers observed within 18 blocks.";
        villagers.sort(Comparator.comparingDouble(zain::distanceToSqr));
        int emeralds = ZainInventoryManager.countItem(zain.getBackpack(), Items.EMERALD);
        StringBuilder sb = new StringBuilder("=== NEARBY TRADES (" + villagers.size() + " villager(s) | Bag Emeralds: " + emeralds + ") ===\n");
        int shown = 0;
        for (Villager v : villagers) {
            if (shown >= 3) break;
            String prof = v.getVillagerData().getProfession().name();
            MerchantOffers offers = v.getOffers();
            if (offers.isEmpty()) continue;
            shown++;
            sb.append(shown).append(". ").append(prof).append(" @ ").append(v.blockPosition().toShortString()).append(": ");
            int oc = 0;
            for (MerchantOffer o : offers) {
                if (oc >= 3) break;
                ItemStack costA = o.getCostA();
                ItemStack res = o.getResult();
                if (costA.isEmpty() || res.isEmpty()) continue;
                sb.append(costA.getCount()).append("x ").append(costA.getHoverName().getString())
                  .append(" -> ").append(res.getCount()).append("x ").append(res.getHoverName().getString())
                  .append(o.isOutOfStock() ? " [OUT]" : "").append("; ");
                oc++;
            }
            sb.append("\n");
            // Remember useful trading hall location (skip unemployed villagers)
            if (!"none".equalsIgnoreCase(prof)) {
                data.addWaypoint(new ZainBrainCore.NamedLocation(
                    "trader_" + prof.toLowerCase(java.util.Locale.ROOT), "TRADER",
                    sl.dimension().location().toString(), v.blockPosition(), true, ZainCampaignManager.getWorldDay(sl)));
            }
        }
        if (shown == 0) sb.append("Nearby villagers have no active trades yet.");
        return sb.toString().trim();
    }

    /**
     * Executes the first affordable trade on the nearest matching villager using real backpack items.
     * Expensive trades (>= 12 emeralds) require owner explicit approval via /zain trade buy.
     */
    public static String executeBestAffordableTrade(ZainEntity zain, ServerLevel sl, ZainSavedData data, String itemQuery) {
        if (zain == null) return "Zain not active.";
        List<Villager> villagers = sl.getEntitiesOfClass(Villager.class, zain.getBoundingBox().inflate(8.0), Villager::isAlive);
        if (villagers.isEmpty()) return "Move within 8 blocks of a villager to execute a trade.";
        villagers.sort(Comparator.comparingDouble(zain::distanceToSqr));
        String q = itemQuery == null ? "" : itemQuery.trim().toLowerCase(java.util.Locale.ROOT);
        SimpleContainer inv = zain.getBackpack();

        for (Villager v : villagers) {
            for (MerchantOffer offer : v.getOffers()) {
                if (offer.isOutOfStock()) continue;
                ItemStack result = offer.getResult();
                if (result.isEmpty()) continue;
                if (!q.isEmpty() && !result.getHoverName().getString().toLowerCase(java.util.Locale.ROOT).contains(q)
                    && !ZainInventoryManager.matchesItemQuery(result, q)) {
                    continue;
                }
                ItemStack costA = offer.getCostA();
                ItemStack costB = offer.getCostB();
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
                        // Refund costA cleanly if costB unexpectedly failed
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
                return "§aCompleted legitimate trade: received §f" + result.getCount() + "x " + result.getHoverName().getString() + "§a!";
            }
        }
        return "No matching affordable in-stock trade found within 8 blocks (check materials/emeralds in Zain's backpack).";
    }

    public static String buildEconomyTradeReport(ZainEntity zain, ZainSavedData data) {
        int emeralds = zain != null ? ZainInventoryManager.countItem(zain.getBackpack(), Items.EMERALD) : 0;
        return String.format(
            "=== TRADING & ECONOMY === BagEmeralds: %d | TradesDone: %d | LastTrade: %s | Economy: +%d / -%d",
            emeralds,
            data.getTotalTradesCompleted(),
            data.getLastTradeSummary().isEmpty() ? "none" : data.getLastTradeSummary(),
            data.getTotalProduced(),
            data.getTotalConsumed()
        );
    }
}
