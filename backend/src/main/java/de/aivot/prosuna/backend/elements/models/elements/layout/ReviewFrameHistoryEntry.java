package de.aivot.prosuna.backend.elements.models.elements.layout;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.util.List;

/** Only display text for the current audience. Raw field values stay in the review state. */
public record ReviewFrameHistoryEntry(int round, @Nonnull String actor, @Nonnull String timestamp,
                                      @Nonnull String action, @Nullable String comment,
                                      @Nonnull List<Change> changes) implements Serializable {

    /** A single side describes a row that was added or removed. */
    public record Change(@Nullable String label, @Nullable String before, @Nullable String after) implements Serializable {
    }
}
