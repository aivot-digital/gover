package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.process.dtos.ProcessStatisticsDTO;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.services.ProcessStatisticsService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProcessStatisticsControllerTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(ints = 7)
    void bindsIsoDatesAndOptionalScopeAndReturnsStatusCounts(Integer processId) throws Exception {
        var users = mock(UserService.class);
        when(users.fromJWT(null)).thenReturn(Optional.of(new UserEntity().setId("user")));
        var statistics = mock(ProcessStatisticsService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new ProcessStatisticsController(users, statistics))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();

        var date = LocalDate.of(2026, 12, 1);
        when(statistics.getStatistics("user", processId, date, date)).thenReturn(new ProcessStatisticsDTO(
                List.of(new ProcessStatisticsDTO.Period(date, date, 4, 3, 2, 1)), Map.of(ProcessInstanceStatus.Running, 12L)));

        var request = get("/api/process-statistics/").param("from", "2026-12-01").param("to", "2026-12-01");
        if (processId != null) request.param("processId", processId.toString());
        mvc.perform(request).andExpect(status().isOk()).andExpect(content().json("""
                {"periods":[{"from":"2026-12-01","to":"2026-12-01","started":4,"stillRunning":3,"completed":2,"aborted":1}],
                 "current":{"Running":12}}
                """));
    }
}
