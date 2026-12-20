package com.zainai.entity;

/**
 * Dynamic emotional state reflected in Zain's dialogue, head animations, and GUI.
 */
public enum ZainMood {
    CHEERFUL("Cheerful"),
    CURIOUS("Curious"),
    FOCUSED("Focused"),
    CAUTIOUS("Cautious"),
    WORRIED("Worried"),
    PROUD("Proud"),
    TIRED("Tired"),
    PLAYFUL("Playful");

    private final String label;

    ZainMood(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
