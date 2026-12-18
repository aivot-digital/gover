package de.aivot.prosuna.backend.process.models;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/**
 * A problem that the integrity check of the change history found, as listed by the database function
 * {@code fun_find_process_change_problems}. {@code problem} is a code such as {@code ENTRY_CHANGED} or
 * {@code CHANGE_NOT_RECORDED}.
 */
public record ProcessChangeIntegrityProblem(
        @Nonnull Integer processId,
        @Nullable Long changeId,
        @Nullable String entityType,
        @Nullable String entityKey,
        @Nonnull String problem
) {
}
