package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.staffEvents.models.StaffEvent;
import de.aivot.prosuna.backend.staffEvents.models.StaffEventAudience;
import jakarta.annotation.Nonnull;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;

/** Live changes only concern the history tab. Use the same audience as for committed instance changes. */
@Component
public class ProcessTaskExecutionStaffEventAudience implements StaffEventAudience {
    public static final String TYPE = "process-task-execution";
    private final ProcessInstanceStaffEventAudience audience;

    public ProcessTaskExecutionStaffEventAudience(@Nonnull ProcessInstanceStaffEventAudience audience) {
        this.audience = audience;
    }

    @Override
    @Nonnull
    public String type() {
        return TYPE;
    }

    @Override
    @Nonnull
    public Collection<String> filter(@Nonnull StaffEvent event, @Nonnull Collection<String> userIds) {
        return event.scope() == null ? List.of() : audience.filter(event, userIds);
    }
}
