package com.zainai.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

import java.util.EnumMap;
import java.util.Map;

/**
 * Tracks persistent XP and levels for all 6 skills and computes real gameplay bonuses.
 */
public final class SkillSet {
    public static final int MAX_LEVEL = 50;

    private final EnumMap<SkillType, Integer> xpMap = new EnumMap<>(SkillType.class);

    public SkillSet() {
        for (SkillType type : SkillType.values()) {
            xpMap.put(type, 0);
        }
    }

    public int getXp(SkillType type) {
        return xpMap.getOrDefault(type, 0);
    }

    /**
     * Adds XP and returns true if Zain leveled up in this skill.
     */
    public boolean addXp(SkillType type, int amount) {
        if (amount <= 0) return false;
        int beforeLevel = getLevel(type);
        int updated = Math.max(0, getXp(type) + amount);
        xpMap.put(type, updated);
        return getLevel(type) > beforeLevel;
    }

    public void setXp(SkillType type, int xp) {
        xpMap.put(type, Math.max(0, xp));
    }

    /**
     * Cumulative XP curve: level L requires sum_{i=1..L-1}(60 + i * 35) XP.
     */
    public int getLevel(SkillType type) {
        int xp = getXp(type);
        int level = 1;
        int remaining = xp;
        while (level < MAX_LEVEL) {
            int required = xpForNextLevel(level);
            if (remaining < required) break;
            remaining -= required;
            level++;
        }
        return level;
    }

    public int getXpIntoCurrentLevel(SkillType type) {
        int xp = getXp(type);
        int level = 1;
        int remaining = xp;
        while (level < MAX_LEVEL) {
            int required = xpForNextLevel(level);
            if (remaining < required) return remaining;
            remaining -= required;
            level++;
        }
        return 0;
    }

    public int getXpRequiredForNext(SkillType type) {
        int level = getLevel(type);
        if (level >= MAX_LEVEL) return 0;
        return xpForNextLevel(level);
    }

    public static int xpForNextLevel(int currentLevel) {
        return 60 + currentLevel * 35;
    }

    // ---- Real Gameplay Bonuses ----

    /** Faster mining ticks based on Mining level (1.0x up to 2.2x). */
    public float miningSpeedMultiplier() {
        return 1.0f + Math.min(1.2f, (getLevel(SkillType.MINING) - 1) * 0.04f);
    }

    /** Extra melee damage based on Combat level (+0.0 to +5.0). */
    public float combatDamageBonus() {
        return Math.min(5.0f, (getLevel(SkillType.COMBAT) - 1) * 0.2f);
    }

    /** Shorter pause between block placements based on Building level (ticks). */
    public int buildCooldownTicks() {
        int reduction = Math.min(10, (getLevel(SkillType.BUILDING) - 1) / 3);
        return Math.max(4, 14 - reduction);
    }

    /** Extra exploration scan range in blocks (+0 to +10). */
    public int explorationBonusRadius() {
        return Math.min(10, (getLevel(SkillType.EXPLORATION) - 1) / 3);
    }

    /** Chance (0..0.35) to preserve extra durability/bonus output when crafting. */
    public float craftingEfficiencyBonus() {
        return Math.min(0.35f, (getLevel(SkillType.CRAFTING) - 1) * 0.015f);
    }

    /** Extra health healed per food item eaten based on Survival level. */
    public float survivalHealMultiplier() {
        return 1.0f + Math.min(0.8f, (getLevel(SkillType.SURVIVAL) - 1) * 0.03f);
    }

    /** Chance (0..0.30) to harvest bonus crop produce legitimately when Farming improves. */
    public float farmingBonusYieldChance() {
        return Math.min(0.30f, (getLevel(SkillType.FARMING) - 1) * 0.015f);
    }

    /** Modest pathing/movement efficiency boost (1.0x up to 1.18x) from Navigation mastery. */
    public float navigationSpeedBonus() {
        return 1.0f + Math.min(0.18f, (getLevel(SkillType.NAVIGATION) - 1) * 0.008f);
    }

    /** Better chest/material planning buffer multiplier (0.0 to 0.25) from Resource Management. */
    public float storageEfficiencyBonus() {
        return Math.min(0.25f, (getLevel(SkillType.RESOURCE_MANAGEMENT) - 1) * 0.01f);
    }

    /** Extra teamwork coordination range in blocks (+0 to +8) from Teamwork mastery. */
    public int teamworkSupportRadiusBonus() {
        return Math.min(8, (getLevel(SkillType.TEAMWORK) - 1) / 4);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        for (Map.Entry<SkillType, Integer> entry : xpMap.entrySet()) {
            tag.putInt(entry.getKey().name(), entry.getValue());
        }
        return tag;
    }

    public void fromTag(CompoundTag tag) {
        if (tag == null) return;
        for (SkillType type : SkillType.values()) {
            if (tag.contains(type.name())) {
                xpMap.put(type, Math.max(0, tag.getInt(type.name())));
            }
        }
    }

    public void encode(FriendlyByteBuf buf) {
        for (SkillType type : SkillType.values()) {
            buf.writeVarInt(getXp(type));
        }
    }

    public void decode(FriendlyByteBuf buf) {
        for (SkillType type : SkillType.values()) {
            setXp(type, buf.readVarInt());
        }
    }

    public String toCompactSummary() {
        StringBuilder sb = new StringBuilder();
        for (SkillType type : SkillType.values()) {
            if (!sb.isEmpty()) sb.append(", ");
            sb.append(type.name()).append(" Lv").append(getLevel(type));
        }
        return sb.toString();
    }
}
