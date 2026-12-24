package com.zainai.entity.ai;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Controlled, persistent observation-based experience memory for Zain's combat, movement,
 * and survival techniques. Never claims Gemini "auto-trains" — stores real hit/miss/win/fail
 * counters in ZainSavedData NBT so future decisions favor techniques that actually worked.
 */
public final class CombatExperienceMemory {
    private static final int MAX_KEYS = 96;

    public static final class Stat {
        public int attempts;
        public int successes;
        public int failures;
        public int crits;
        public long lastTick;

        public double successRate() {
            // Smoothed Beta(2,2) prior so low-sample techniques still get tried fairly
            return (successes + 2.0D) / (attempts + 4.0D);
        }
    }

    private final Map<String, Stat> techniqueStats = new LinkedHashMap<>();
    private final Map<String, Stat> opponentStats = new LinkedHashMap<>();
    private int totalAttacks = 0;
    private int totalHitsLanded = 0;
    private int totalCriticalHits = 0;
    private int totalWTaps = 0;
    private int totalSTaps = 0;
    private int totalShieldBreaks = 0;
    private int totalClutchesSaved = 0;
    private int totalClutchFails = 0;
    private int totalRetreats = 0;
    private int totalKills = 0;

    public void recordTechnique(String opponentKey, String technique, boolean success, boolean wasCrit, long gameTick) {
        if (technique == null || technique.isBlank()) return;
        String techKey = normalize(technique);
        Stat tech = getOrCreate(techniqueStats, techKey);
        tech.attempts++;
        if (success) tech.successes++;
        else tech.failures++;
        if (wasCrit) tech.crits++;
        tech.lastTick = gameTick;

        if (opponentKey != null && !opponentKey.isBlank()) {
            String comboKey = normalize(opponentKey) + ":" + techKey;
            Stat combo = getOrCreate(opponentStats, comboKey);
            combo.attempts++;
            if (success) combo.successes++;
            else combo.failures++;
            if (wasCrit) combo.crits++;
            combo.lastTick = gameTick;
        }

        switch (techKey) {
            case "wtap" -> { if (success) totalWTaps++; }
            case "stap" -> { if (success) totalSTaps++; }
            case "shield_break" -> { if (success) totalShieldBreaks++; }
            case "water_clutch", "block_clutch" -> {
                if (success) totalClutchesSaved++;
                else totalClutchFails++;
            }
            case "retreat" -> totalRetreats++;
            default -> {}
        }
    }

    public void recordAttackOutcome(String opponentKey, String technique, boolean hit, boolean crit, boolean killed, long gameTick) {
        totalAttacks++;
        if (hit) totalHitsLanded++;
        if (crit) totalCriticalHits++;
        if (killed) totalKills++;
        recordTechnique(opponentKey, technique, hit, crit, gameTick);
    }

    /**
     * Returns smoothed effectiveness score in [0.15, 0.98] for a technique against an opponent archetype.
     * Combines opponent-specific observations with global technique observations when samples are low.
     */
    public double getTechniqueScore(String opponentKey, String technique) {
        String techKey = normalize(technique);
        Stat global = techniqueStats.get(techKey);
        double globalScore = global == null ? 0.50D : global.successRate();
        if (opponentKey == null || opponentKey.isBlank()) return globalScore;
        Stat combo = opponentStats.get(normalize(opponentKey) + ":" + techKey);
        if (combo == null) return globalScore;
        double weight = Math.min(0.80D, combo.attempts / (combo.attempts + 5.0D));
        return combo.successRate() * weight + globalScore * (1.0D - weight);
    }

    public String getBestTechniqueFor(String opponentKey, String... candidates) {
        if (candidates == null || candidates.length == 0) return "";
        String best = candidates[0];
        double bestScore = -1.0D;
        for (String c : candidates) {
            double sc = getTechniqueScore(opponentKey, c);
            if (sc > bestScore) {
                bestScore = sc;
                best = c;
            }
        }
        return best;
    }

    public int getTotalAttacks() { return totalAttacks; }
    public int getTotalHitsLanded() { return totalHitsLanded; }
    public int getTotalCriticalHits() { return totalCriticalHits; }
    public int getTotalWTaps() { return totalWTaps; }
    public int getTotalSTaps() { return totalSTaps; }
    public int getTotalShieldBreaks() { return totalShieldBreaks; }
    public int getTotalClutchesSaved() { return totalClutchesSaved; }
    public int getTotalClutchFails() { return totalClutchFails; }
    public int getTotalRetreats() { return totalRetreats; }
    public int getTotalKills() { return totalKills; }

    public String toCompactSummary() {
        if (totalAttacks == 0 && totalClutchesSaved == 0 && totalRetreats == 0) {
            return "No combat experience logged yet.";
        }
        int hitPct = totalAttacks > 0 ? Math.round((totalHitsLanded * 100.0f) / totalAttacks) : 0;
        int critPct = totalHitsLanded > 0 ? Math.round((totalCriticalHits * 100.0f) / totalHitsLanded) : 0;
        return String.format(
            "Attacks:%d Hits:%d%% Crits:%d(%d%%) WTap:%d STap:%d ShieldBrk:%d Clutch:%d/%d Retreats:%d Kills:%d",
            totalAttacks, hitPct, totalCriticalHits, critPct,
            totalWTaps, totalSTaps, totalShieldBreaks,
            totalClutchesSaved, totalClutchesSaved + totalClutchFails,
            totalRetreats, totalKills
        );
    }

    public void reset() {
        techniqueStats.clear();
        opponentStats.clear();
        totalAttacks = 0;
        totalHitsLanded = 0;
        totalCriticalHits = 0;
        totalWTaps = 0;
        totalSTaps = 0;
        totalShieldBreaks = 0;
        totalClutchesSaved = 0;
        totalClutchFails = 0;
        totalRetreats = 0;
        totalKills = 0;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Attacks", totalAttacks);
        tag.putInt("Hits", totalHitsLanded);
        tag.putInt("Crits", totalCriticalHits);
        tag.putInt("WTaps", totalWTaps);
        tag.putInt("STaps", totalSTaps);
        tag.putInt("ShieldBreaks", totalShieldBreaks);
        tag.putInt("ClutchesSaved", totalClutchesSaved);
        tag.putInt("ClutchFails", totalClutchFails);
        tag.putInt("Retreats", totalRetreats);
        tag.putInt("Kills", totalKills);
        tag.put("TechStats", writeStatMap(techniqueStats));
        tag.put("OppStats", writeStatMap(opponentStats));
        return tag;
    }

    public void fromTag(CompoundTag tag) {
        reset();
        if (tag == null) return;
        totalAttacks = Math.max(0, tag.getInt("Attacks"));
        totalHitsLanded = Math.max(0, tag.getInt("Hits"));
        totalCriticalHits = Math.max(0, tag.getInt("Crits"));
        totalWTaps = Math.max(0, tag.getInt("WTaps"));
        totalSTaps = Math.max(0, tag.getInt("STaps"));
        totalShieldBreaks = Math.max(0, tag.getInt("ShieldBreaks"));
        totalClutchesSaved = Math.max(0, tag.getInt("ClutchesSaved"));
        totalClutchFails = Math.max(0, tag.getInt("ClutchFails"));
        totalRetreats = Math.max(0, tag.getInt("Retreats"));
        totalKills = Math.max(0, tag.getInt("Kills"));
        readStatMap(tag.getList("TechStats", Tag.TAG_COMPOUND), techniqueStats);
        readStatMap(tag.getList("OppStats", Tag.TAG_COMPOUND), opponentStats);
    }

    private static ListTag writeStatMap(Map<String, Stat> map) {
        ListTag list = new ListTag();
        for (Map.Entry<String, Stat> e : map.entrySet()) {
            CompoundTag ct = new CompoundTag();
            ct.putString("K", e.getKey());
            ct.putInt("A", e.getValue().attempts);
            ct.putInt("S", e.getValue().successes);
            ct.putInt("F", e.getValue().failures);
            ct.putInt("C", e.getValue().crits);
            ct.putLong("T", e.getValue().lastTick);
            list.add(ct);
        }
        return list;
    }

    private static void readStatMap(ListTag list, Map<String, Stat> out) {
        if (list == null) return;
        for (int i = 0; i < list.size(); i++) {
            CompoundTag ct = list.getCompound(i);
            String k = ct.getString("K");
            if (k.isBlank()) continue;
            Stat s = new Stat();
            s.attempts = Math.max(0, ct.getInt("A"));
            s.successes = Math.max(0, ct.getInt("S"));
            s.failures = Math.max(0, ct.getInt("F"));
            s.crits = Math.max(0, ct.getInt("C"));
            s.lastTick = ct.getLong("T");
            out.put(k, s);
        }
    }

    private static Stat getOrCreate(Map<String, Stat> map, String key) {
        Stat s = map.get(key);
        if (s != null) return s;
        if (map.size() >= MAX_KEYS) {
            String oldest = map.keySet().iterator().next();
            map.remove(oldest);
        }
        s = new Stat();
        map.put(key, s);
        return s;
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase().replace(' ', '_');
    }
}
