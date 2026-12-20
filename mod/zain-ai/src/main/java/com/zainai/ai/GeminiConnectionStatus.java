package com.zainai.ai;

/**
 * Live status displayed inside Zain's GUI and subtle corner HUD chip.
 */
public enum GeminiConnectionStatus {
    DISCONNECTED("gui.zainai.status.disconnected"),
    CONNECTING("gui.zainai.status.connecting"),
    LIVE_VOICE_ACTIVE("gui.zainai.status.live"),
    TEXT_READY("gui.zainai.status.text"),
    NO_API_KEY("gui.zainai.status.no_key"),
    ERROR("gui.zainai.status.error");

    private final String translationKey;

    GeminiConnectionStatus(String translationKey) {
        this.translationKey = translationKey;
    }

    public String getTranslationKey() {
        return translationKey;
    }
}
