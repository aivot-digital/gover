package de.aivot.prosuna.backend.process.dtos;

import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessRetentionTimeUnit;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;
import java.time.Instant;

public record ProcessInstanceDetailsDTO(
        @Nonnull ProcessInstanceEntity instance,
        @Nonnull String processName,
        @Nonnull Integer departmentId,
        @Nullable String departmentName,
        @Nonnull String triggerName,
        @Nullable String triggerType,
        @Nullable ProcessInstanceLockDTO currentLock,
        @Nullable Long lastLockEventId,
        @Nonnull List<Long> paidTaskIds,
        @Nonnull List<Long> pendingPaymentTaskIds,
        @Nullable Integer instanceDeadlineDays,
        @Nullable Integer retentionTimeValue,
        @Nullable ProcessRetentionTimeUnit retentionTimeUnit,
        @Nonnull List<ActiveTask> activeTasks
) {
    public record ActiveTask(
            @Nonnull Long id,
            @Nonnull String name,
            @Nonnull ProcessTaskStatus status,
            @Nullable String statusOverride,
            @Nullable String assignedUserId,
            @Nonnull List<ProcessDeputyDTO> assignedUserDeputies,
            @Nullable String assignedCustomerIdentityId,
            @Nullable Instant deadline,
            @Nullable Integer deadlineDays,
            boolean deadlineStrict
    ) {
    }
}
