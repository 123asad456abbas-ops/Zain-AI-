package com.zainai.entity;

/**
 * High-level operating mode for Zain.
 */
public enum ZainState {
    FOLLOW("Follow"),
    STAY("Stay"),
    EXPLORE("Explore"),
    MINE("Mine"),
    BUILD("Build"),
    FIGHT("Fight"),
    FARM("Farm"),
    CRAFT("Craft"),
    RETURN_TO_PLAYER("Returning");

    private final String label;

    ZainState(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
