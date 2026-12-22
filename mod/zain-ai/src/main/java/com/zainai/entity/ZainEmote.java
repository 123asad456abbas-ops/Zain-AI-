package com.zainai.entity;

/**
 * Physical in-game body-language emotes that make Zain react like a real Minecraft player.
 */
public enum ZainEmote {
    NONE(0),
    WAVE(45),
    CELEBRATE(50),
    CROUCH_GREET(44),
    NOD(36),
    SHAKE_HEAD(38),
    SNEAK_GUARD(60),
    SHY(40),
    EAT(34),
    SIT_REST(100),
    THINK(55);

    private final int defaultDurationTicks;

    ZainEmote(int defaultDurationTicks) {
        this.defaultDurationTicks = defaultDurationTicks;
    }

    public int getDefaultDurationTicks() {
        return defaultDurationTicks;
    }

    public static ZainEmote fromName(String raw) {
        if (raw == null || raw.isBlank()) return NONE;
        String norm = raw.trim().toUpperCase().replace('-', '_').replace(' ', '_');
        try {
            return ZainEmote.valueOf(norm);
        } catch (IllegalArgumentException ignored) {
            return switch (norm) {
                case "HI", "HELLO", "SALAM", "SALAAM" -> WAVE;
                case "JUMP", "CHEER", "PARTY", "YAY", "VICTORY" -> CELEBRATE;
                case "CROUCH", "TEABAG", "GREET", "BOW" -> CROUCH_GREET;
                case "YES", "AGREE" -> NOD;
                case "NO", "DISAGREE", "FACEPALM" -> SHAKE_HEAD;
                case "GUARD", "SCARED", "HIDE", "BLOCK" -> SNEAK_GUARD;
                case "BLUSH", "LOVE", "THANKS" -> SHY;
                case "SIT", "REST", "RELAX", "CAMPFIRE", "CHILL" -> SIT_REST;
                case "PONDER", "PLAN", "IDEA", "WONDER" -> THINK;
                default -> NONE;
            };
        }
    }
}
