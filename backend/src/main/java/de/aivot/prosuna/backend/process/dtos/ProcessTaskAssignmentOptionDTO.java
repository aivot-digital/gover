package de.aivot.prosuna.backend.process.dtos;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/**
 * @param inAssignmentContext Whether the person belongs to the Personenkreis that the task's process node currently
 *                            configures. It only groups the options; every listed person can receive the task.
 */
public record ProcessTaskAssignmentOptionDTO(
        @Nonnull String id,
        @Nonnull String name,
        @Nullable String email,
        boolean inAssignmentContext
) {
}
