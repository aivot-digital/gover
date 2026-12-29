package de.aivot.prosuna.backend.process.dtos;

import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import jakarta.annotation.Nonnull;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record ProcessStatisticsDTO(
        @Nonnull List<Period> periods,
        @Nonnull Map<ProcessInstanceStatus, Long> current
) {
    public record Period(@Nonnull LocalDate from, @Nonnull LocalDate to, long started, long stillRunning,
                         long completed, long aborted) {}
}
