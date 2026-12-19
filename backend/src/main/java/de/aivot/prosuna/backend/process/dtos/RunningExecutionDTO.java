package de.aivot.prosuna.backend.process.dtos;

import com.fasterxml.jackson.annotation.JsonFormat;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.time.Instant;

/** Read-only history entry for an automatic task whose creation has not yet committed. */
public record RunningExecutionDTO(long taskId, int processNodeId, int processVersion, @Nonnull Instant started,
                                  // A newer worker can report an unknown step during a rolling upgrade.
                                  @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
                                  @Nullable ProcessTaskExecutionStep step) {
}
