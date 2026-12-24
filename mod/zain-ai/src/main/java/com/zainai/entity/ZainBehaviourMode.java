package com.zainai.entity;

/**
 * High-level collaboration modes governing how Zain balances independence and owner commands.
 * Player commands always take priority over autonomous tasks in every mode.
 */
public enum ZainBehaviourMode {
    COMPANION("Companion Mode", "Follows closely, defends you, and handles urgent self-survival."),
    AUTONOMOUS("Autonomous Survival", "Independently manages survival, economy, base chores, and 1000-day goals."),
    TEAM_ADVENTURE("Team Adventure", "Coordinates shared exploration, building, gathering, and boss campaigns with you."),
    INDEPENDENT("Independent Mode", "Self-plans and executes his entire survival life efficiently without waiting for commands."),
    STAY("Stay Mode", "Remains at assigned location and performs safe nearby tasks without wandering away.");

    private final String label;
    private final String description;

    ZainBehaviourMode(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }

    public boolean allowsIndependentErrands() {
        return this == AUTONOMOUS || this == TEAM_ADVENTURE || this == INDEPENDENT;
    }

    public static ZainBehaviourMode fromString(String raw) {
        if (raw == null || raw.isBlank()) return AUTONOMOUS;
        String lower = raw.trim().toLowerCase().replace('-', '_').replace(' ', '_');
        return switch (lower) {
            case "companion", "follow", "buddy", "partner" -> COMPANION;
            case "team", "team_adventure", "adventure", "coop", "co_op" -> TEAM_ADVENTURE;
            case "independent", "solo", "self", "free", "pro" -> INDEPENDENT;
            case "stay", "stop", "hold", "wait" -> STAY;
            default -> AUTONOMOUS;
        };
    }
}
