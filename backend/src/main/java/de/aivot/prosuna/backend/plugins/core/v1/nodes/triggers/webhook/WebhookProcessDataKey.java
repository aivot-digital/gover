package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/**
 * A process data key that a webhook schema describes, in the path notation of forwarded process data keys
 * ({@code address.city}, {@code items[*].name}).
 */
record WebhookProcessDataKey(@Nonnull String path,
                             @Nonnull String label,
                             @Nullable String description) {
}
