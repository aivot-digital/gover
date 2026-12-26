package de.aivot.prosuna.backend.elements.models.elements.layout;

import de.aivot.prosuna.backend.elements.enums.ReviewFrameIcon;
import de.aivot.prosuna.backend.elements.enums.ReviewFrameTone;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.io.Serializable;

/**
 * A status that a review frame displays.
 *
 * @param value the value that selects this status as an option, or null for the status without a selection
 */
public record ReviewFrameStatus(@Nullable String value,
                                @Nonnull String label,
                                @Nonnull ReviewFrameTone tone,
                                @Nonnull ReviewFrameIcon icon) implements Serializable {
}
