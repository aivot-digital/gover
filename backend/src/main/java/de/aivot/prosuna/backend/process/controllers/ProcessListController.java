package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.process.dtos.ProcessListDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessListFilter;
import de.aivot.prosuna.backend.process.services.ProcessListService;
import de.aivot.prosuna.backend.user.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/process-lists/")
@Tag(name = "Process lists")
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class ProcessListController {
    private final UserService users;
    private final ProcessListService lists;

    public ProcessListController(@Nonnull UserService users, @Nonnull ProcessListService lists) {
        this.users = users;
        this.lists = lists;
    }

    @GetMapping("instances/")
    @Operation(summary = "List process instance summaries", description = "Returns paged metadata filtered by effective process_instance.read permissions. " +
            "Test and locked instances are included by default. Exclude them independently with includeTests=false or includeLocked=false.")
    @Nonnull
    public Page<ProcessListDTO.Instance> instances(@Nullable @AuthenticationPrincipal Jwt jwt,
                                                   @Nonnull @ParameterObject @PageableDefault(size = 12) Pageable page,
                                                   @Nonnull @ParameterObject @Valid ProcessListFilter filter) throws ResponseException {
        return lists.instances(userId(jwt), page, filter);
    }

    @GetMapping("tasks/")
    @Operation(summary = "List task summaries", description = "Returns paged metadata for tasks in readable instances, including tasks assigned to others. assignedCustomerIdentityLabel contains the stored title of the assigned customer identity, falling back to its ID, or null when no identity is assigned. " +
            "Tasks of test and locked instances are included by default. Exclude them independently with includeTests=false or includeLocked=false.")
    @Nonnull
    public Page<ProcessListDTO.Task> tasks(@Nullable @AuthenticationPrincipal Jwt jwt,
                                           @Nonnull @ParameterObject @PageableDefault(size = 12) Pageable page,
                                           @Nonnull @ParameterObject @Valid ProcessListFilter filter) throws ResponseException {
        return lists.tasks(userId(jwt), page, filter);
    }

    @GetMapping("instances/counts/")
    @Operation(summary = "Count active and failed instances", description = "Counts readable instances with the given assignment filter, independently of the selected tab, search and the other list filters.")
    @Nonnull
    public Map<String, Long> instanceCounts(@Nullable @AuthenticationPrincipal Jwt jwt,
                                            @Nullable @RequestParam(required = false) String assignee) throws ResponseException {
        return lists.counts(userId(jwt), null, assignee, false);
    }

    @GetMapping("tasks/counts/")
    @Operation(summary = "Count open, overdue and failed tasks", description = "Counts tasks in readable instances with the given assignment filter, independently of the selected tab, search and the other list filters. An optional instance ID restricts the list scope.")
    @Nonnull
    public Map<String, Long> taskCounts(@Nullable @AuthenticationPrincipal Jwt jwt,
                                       @Nullable @RequestParam(required = false) Long instanceId,
                                       @Nullable @RequestParam(required = false) String assignee) throws ResponseException {
        return lists.counts(userId(jwt), instanceId, assignee, true);
    }

    @GetMapping("instances/options/")
    @Operation(summary = "List instance filter options", description = "Names only processes and assignees occurring in readable instances.")
    @Nonnull
    public ProcessListDTO.Options instanceOptions(@Nullable @AuthenticationPrincipal Jwt jwt) throws ResponseException {
        return lists.options(userId(jwt), false, null);
    }

    @GetMapping("tasks/options/")
    @Operation(summary = "List task filter options", description = "Names only processes and assignees occurring in tasks of readable instances.")
    @Nonnull
    public ProcessListDTO.Options taskOptions(@Nullable @AuthenticationPrincipal Jwt jwt,
                                              @Nullable @RequestParam(required = false) Long instanceId) throws ResponseException {
        return lists.options(userId(jwt), true, instanceId);
    }

    @Nonnull
    private String userId(@Nullable Jwt jwt) throws ResponseException {
        return users.fromJWT(jwt).orElseThrow(ResponseException::unauthorized).getId();
    }
}
