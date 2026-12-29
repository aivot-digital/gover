package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.dtos.ProcessStatisticsDTO;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;

import static de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider.PROCESS_DEFINITION_STATISTICS;

@Service
public class ProcessStatisticsService {
    private final PermissionService permissions;
    private final ProcessInstanceRepository instances;
    private final BusinessTime time;

    public ProcessStatisticsService(@Nonnull PermissionService permissions, @Nonnull ProcessInstanceRepository instances,
                                    @Nonnull BusinessTime time) {
        this.permissions = permissions;
        this.instances = instances;
        this.time = time;
    }

    @Nonnull
    @Transactional(readOnly = true)
    public ProcessStatisticsDTO getStatistics(@Nonnull String userId, @Nullable Integer processId,
                                              @Nonnull LocalDate from, @Nonnull LocalDate to) throws ResponseException {
        // Unlike the personal dashboard, this permission covers the entire selected scope.
        if (processId == null) {
            permissions.requireSystemPermission(userId, PROCESS_DEFINITION_STATISTICS);
        } else {
            permissions.requireProcessPermission(userId, processId, PROCESS_DEFINITION_STATISTICS);
        }
        if (from.getYear() < 1 || from.isAfter(to) || to.isAfter(time.today())) {
            throw ResponseException.badRequest("Wählen Sie einen gültigen Zeitraum, der spätestens heute endet.");
        }

        // Keep the chart readable as the range grows. The query clips partial calendar periods to the selection.
        var days = ChronoUnit.DAYS.between(from, to) + 1;
        var unit = days <= 62 ? "day" : days <= 182 ? "week" : days <= 1096 ? "month" : "year";
        var periods = instances.getProcessActivity(processId, from, to, unit,
                        ProcessInstanceStatus.Running.ordinal(), ProcessInstanceStatus.Completed.ordinal(),
                        ProcessInstanceStatus.Aborted.ordinal()).stream()
                .map(row -> new ProcessStatisticsDTO.Period(row.getPeriodStart(), row.getPeriodEnd(),
                        row.getStarted(), row.getStillRunning(), row.getCompleted(), row.getAborted()))
                .toList();
        var current = new EnumMap<ProcessInstanceStatus, Long>(ProcessInstanceStatus.class);
        instances.countCurrentInstances(processId).forEach(row -> current.put(row.getStatus(), row.getTotal()));
        return new ProcessStatisticsDTO(periods, current);
    }
}
