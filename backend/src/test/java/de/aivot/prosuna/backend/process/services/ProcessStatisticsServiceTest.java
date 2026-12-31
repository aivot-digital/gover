package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.repositories.VUserSystemPermissionRepository;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider.PROCESS_DEFINITION_STATISTICS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class ProcessStatisticsServiceTest {
    private final ProcessRepository processes = mock(ProcessRepository.class);
    private final VUserSystemPermissionRepository system = mock(VUserSystemPermissionRepository.class);
    private final ProcessInstanceRepository instances = mock(ProcessInstanceRepository.class);
    private final LocalDate today = LocalDate.of(2026, 12, 31);
    private final BusinessTime time = new BusinessTime(ZoneOffset.UTC,
            Clock.fixed(today.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
    private final ProcessStatisticsService service = new ProcessStatisticsService(
            new PermissionService(null, null, system, null, null, processes, instances), instances, time);

    @Test
    void scopedGrantOnlyAllowsItsOwnProcess() throws ResponseException {
        when(processes.hasPermission("user", 7, PROCESS_DEFINITION_STATISTICS)).thenReturn(true);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseException.class,
                () -> service.getStatistics("user", 8, today, today)).getStatus());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseException.class,
                () -> service.getStatistics("user", null, today, today)).getStatus());
        verifyNoInteractions(instances);

        service.getStatistics("user", 7, today, today);
        verify(instances).getProcessActivity(7, today, today, "day", 1, 3, 4);
        verify(instances).countCurrentInstances(7);
    }

    @Test
    void systemGrantCoversEveryProcessAndTheWholeInstallation() throws ResponseException {
        when(system.hasPermission("user", PROCESS_DEFINITION_STATISTICS)).thenReturn(true);

        service.getStatistics("user", 8, today.minusDays(80), today);
        service.getStatistics("user", null, today.withDayOfYear(1), today);
        verify(instances).getProcessActivity(8, today.minusDays(80), today, "week", 1, 3, 4);
        verify(instances).getProcessActivity(null, today.withDayOfYear(1), today, "month", 1, 3, 4);
        verify(instances).countCurrentInstances(8);
        verify(instances).countCurrentInstances(null);
    }

    @Test
    void rejectsReversedOrFutureDatesBeforeCounting() {
        when(system.hasPermission("user", PROCESS_DEFINITION_STATISTICS)).thenReturn(true);
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseException.class,
                () -> service.getStatistics("user", null, today, today.minusDays(1))).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseException.class,
                () -> service.getStatistics("user", null, today, today.plusDays(1))).getStatus());
        verifyNoInteractions(instances);
    }
}
