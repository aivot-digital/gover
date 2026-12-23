package de.aivot.prosuna.backend.process.dtos;

import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import jakarta.annotation.Nonnull;

public record ProcessInstanceInterventionResult(@Nonnull Long eventId, @Nonnull ProcessInstanceStatus status) {
}
