package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceEventLogDTO;
import de.aivot.prosuna.backend.process.enums.ProcessHistoryEventScope;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.filters.ProcessInstanceEventFilter;
import de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider;
import de.aivot.prosuna.backend.process.services.ProcessInstanceEventLogService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceEventService;
import de.aivot.prosuna.backend.user.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/process-instance-events/")
@Tag(
        name = OpenApiConstants.Tags.ProcessesDefinitionsName,
        description = "Operations for managing process instance history events."
)
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class ProcessInstanceEventController {
    // Process-instance events form an append-only history. They are written by backend loggers and therefore expose
    // only read endpoints here; clients cannot create, alter, or delete execution and audit history.
    private final UserService userService;
    private final ProcessInstanceEventService processInstanceHistoryEventService;
    private final ProcessInstanceEventLogService processInstanceEventLogService;
    private final PermissionService permissionService;

    @Autowired
    public ProcessInstanceEventController(UserService userService,
                                          ProcessInstanceEventService processInstanceHistoryEventService,
                                          ProcessInstanceEventLogService processInstanceEventLogService,
                                          PermissionService permissionService) {
        this.userService = userService;
        this.processInstanceHistoryEventService = processInstanceHistoryEventService;
        this.processInstanceEventLogService = processInstanceEventLogService;
        this.permissionService = permissionService;
    }

    @GetMapping("")
    @Operation(
            summary = "List Process Instance History Events",
            description = "List process instance history events with pagination and optional filters, including history relevance, concerned user, and concerned identity."
    )
    public Page<ProcessInstanceEventEntity> list(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @ParameterObject @PageableDefault Pageable pageable,
            @Nonnull @ParameterObject @Valid ProcessInstanceEventFilter filter
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        if (!permissionService.hasSystemPermission(user.getId(), ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ)) {
            if (filter.getProcessInstanceId() != null) {
                permissionService.requireProcessInstancePermission(
                        user.getId(),
                        filter.getProcessInstanceId(),
                        ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ
                );
            } else {
                var accessibleProcessInstanceIds = permissionService
                        .getProcessInstancesWithPermission(user.getId(), ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ);

                if (filter.getProcessInstanceIds() != null) {
                    accessibleProcessInstanceIds = filter.getProcessInstanceIds()
                            .stream()
                            .filter(accessibleProcessInstanceIds::contains)
                            .toList();
                }

                if (accessibleProcessInstanceIds.isEmpty()) {
                    return Page.empty(pageable);
                }

                filter.setProcessInstanceIds(accessibleProcessInstanceIds);
            }
        }

        return processInstanceHistoryEventService
                .list(pageable, filter);
    }

    @GetMapping("history/")
    @Operation(summary = "Retrieve Process Instance History Events",
            description = "Retrieve a scoped page of history events enriched with staff names. Task scope requires a task ID. From previous restart attempts it includes only manual interventions and execution notices, i.e. notices on an unknown outcome or on an outcome that arrived after the task had ended. ManualInterventions, InstanceErrors, PaymentWarnings and ExecutionNotices are paged independently of tasks. PaymentWarnings includes refund notices for replaced attempts. ExecutionNotices includes only execution notices of restarted tasks without a replacement and of their previous attempts. Requires process_instance.read for this instance. Maximum page size: 100.")
    public Page<ProcessInstanceEventLogDTO.Entry> getHistoryEvents(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @RequestParam Long processInstanceId,
            @Nonnull @RequestParam ProcessHistoryEventScope scope,
            @Nullable @RequestParam(required = false) Long processInstanceTaskId,
            @Nonnull @ParameterObject @PageableDefault(size = 20, sort = "timestamp", direction = Sort.Direction.ASC) Pageable pageable
    ) throws ResponseException {
        var user = userService.fromJWT(jwt).orElseThrow(ResponseException::unauthorized);
        permissionService.requireProcessInstancePermission(user.getId(), processInstanceId,
                ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ);
        return processInstanceEventLogService.getHistoryEvents(processInstanceId, scope, processInstanceTaskId, pageable);
    }

    @GetMapping("log/")
    @Operation(
            summary = "Retrieve Process Instance Event Log",
            description = "Retrieve a paginated and enriched event log with optional history relevance and concerned user or identity filters. Search includes concerned user names and IDs, and identity titles and IDs. With a task ID, includeRestartHistory includes its preceding restart attempts in the same instance and node; it defaults to false. Without a task ID, the complete instance log is returned."
    )
    public ProcessInstanceEventLogDTO getEventLog(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @RequestParam Long processInstanceId,
            @Nullable @RequestParam(required = false) Long processInstanceTaskId,
            @RequestParam(defaultValue = "false") boolean includeRestartHistory,
            @Nullable @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "false") boolean notableOnly,
            @Nullable @RequestParam(required = false) Boolean historyRelevant,
            @Nullable @RequestParam(required = false) String concernedUserId,
            @Nullable @RequestParam(required = false) String concernedIdentityId,
            @Nullable @RequestParam(required = false) String concernedIdentityTitle,
            @Nonnull @ParameterObject @PageableDefault(
                    size = 50,
                    sort = "timestamp",
                    direction = Sort.Direction.DESC
            ) Pageable pageable
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        permissionService.requireProcessInstancePermission(
                user.getId(),
                processInstanceId,
                ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ
        );

        return processInstanceEventLogService.getEventLog(
                processInstanceId,
                processInstanceTaskId,
                includeRestartHistory,
                search,
                notableOnly,
                historyRelevant,
                concernedUserId,
                concernedIdentityId,
                concernedIdentityTitle,
                pageable
        );
    }

    @GetMapping("{id}/")
    @Operation(
            summary = "Retrieve Process Instance History Event",
            description = "Retrieve a process instance history event by its ID."
    )
    public ProcessInstanceEventEntity retrieve(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Long id
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var event = processInstanceHistoryEventService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessInstancePermission(
                user.getId(),
                event.getProcessInstanceId(),
                ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ
        );

        return event;
    }

}
