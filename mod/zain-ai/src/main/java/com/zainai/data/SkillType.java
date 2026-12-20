package com.zainai.data;

/**
 * Persistent progression skills for Zain.
 * Every skill provides real gameplay benefits when leveled through actual actions.
 */
public enum SkillType {
    MINING("gui.zainai.skill.mining"),
    COMBAT("gui.zainai.skill.combat"),
    BUILDING("gui.zainai.skill.building"),
    EXPLORATION("gui.zainai.skill.exploration"),
    CRAFTING("gui.zainai.skill.crafting"),
    SURVIVAL("gui.zainai.skill.survival");

    private final String translationKey;

    SkillType(String translationKey) {
        this.translationKey = translationKey;
    }

    public String getTranslationKey() {
        return translationKey;
    }
}
