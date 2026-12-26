package de.aivot.prosuna.backend.elements.enums;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * The icon of a review status. The frontend maps each key to a fixed symbol.
 */
public enum ReviewFrameIcon {
    Pending("pending"),
    Check("check"),
    Edit("edit"),
    Request("request"),
    Attention("attention");

    private final String key;

    ReviewFrameIcon(String key) {
        this.key = key;
    }

    @JsonValue
    public String getKey() {
        return key;
    }
}
