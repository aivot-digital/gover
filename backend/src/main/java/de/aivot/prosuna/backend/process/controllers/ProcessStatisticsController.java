package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.process.dtos.ProcessStatisticsDTO;
import de.aivot.prosuna.backend.process.services.ProcessStatisticsService;
import de.aivot.prosuna.backend.user.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/process-statistics/")
@Tag(name = "Process statistics")
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class ProcessStatisticsController {
    private final UserService users;
    private final ProcessStatisticsService statistics;

    public ProcessStatisticsController(@Nonnull UserService users, @Nonnull ProcessStatisticsService statistics) {
        this.users = users;
        this.statistics = statistics;
    }

    @GetMapping
    @Operation(summary = "Count retained process instances across versions",
            description = "Returns activity between inclusive application dates and current status counts, excluding tests. " +
                    "Each period's stillRunning count includes only instances started in that period that are running now. " +
                    "Requires process_definition.statistics on the requested process or system-wide when processId is omitted.")
    @Nonnull
    public ProcessStatisticsDTO getStatistics(@Nullable @AuthenticationPrincipal Jwt jwt,
                                              @Nullable @RequestParam(required = false) Integer processId,
                                              @Nonnull @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                              @Nonnull @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) throws ResponseException {
        var user = users.fromJWT(jwt).orElseThrow(ResponseException::unauthorized);
        return statistics.getStatistics(user.getId(), processId, from, to);
    }
}
