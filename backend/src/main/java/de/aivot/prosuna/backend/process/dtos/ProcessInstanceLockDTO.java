package de.aivot.prosuna.backend.process.dtos;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.time.Instant;

public record ProcessInstanceLockDTO(
        @Nonnull Long id,
        @Nonnull Instant timestamp,
        @Nullable String actor,
        @Nonnull String message,
        boolean executionFailed
) {
}
