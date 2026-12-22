package de.aivot.prosuna.backend.process.dtos;

import de.aivot.prosuna.backend.process.enums.ProcessInstanceIntervention;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.time.Instant;
import java.util.List;

public record ProcessInstanceInterventionRequest(
        @Nonnull ProcessInstanceIntervention intervention,
        @Nonnull ProcessInstanceStatus expectedStatus,
        @Nullable Long lastLockEventId,
        @Nonnull List<Long> paidTaskIds,
        @Nonnull List<Long> pendingPaymentTaskIds,
        @Nonnull String note,
        @Nonnull List<DeadlineChange> deadlines
) {
    public enum Strategy { Keep, Extend, Recalculate, Set }

    /** A null task ID identifies the instance's soft deadline. */
    public record DeadlineChange(@Nullable Long taskId, @Nonnull Strategy strategy, @Nullable Instant date,
                                 boolean confirmExpiry) {
    }
}
