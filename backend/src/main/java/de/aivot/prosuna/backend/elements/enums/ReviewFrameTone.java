package de.aivot.prosuna.backend.elements.enums;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * The color of a review frame. It tells the viewer what is left to do, so a frame never relies on it alone and also
 * shows an icon and a label.
 */
public enum ReviewFrameTone {
    Neutral("neutral"),
    Info("info"),
    Success("success"),
    Warning("warning");

    private final String key;

    ReviewFrameTone(String key) {
        this.key = key;
    }

    @JsonValue
    public String getKey() {
        return key;
    }
}
