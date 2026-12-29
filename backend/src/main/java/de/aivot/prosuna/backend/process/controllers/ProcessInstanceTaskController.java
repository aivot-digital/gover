package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.process.services.ProcessInstanceRestartService;
import de.aivot.prosuna.backend.process.services.ProcessTaskExecutionService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.VUserProcessInstanceAccessPermissionsEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.filters.ProcessInstanceTaskFilter;
import de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider;
import de.aivot.prosuna.backend.process.services.ProcessInstanceTaskService;
import de.aivot.prosuna.backend.process.services.ProcessAssignmentService;
import de.aivot.prosuna.backend.process.services.ProcessListService;
import de.aivot.prosuna.backend.process.services.ProcessTaskAssignmentOptionService;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceReassignRequestDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessTaskAssignmentOptionDTO;
import de.aivot.prosuna.backend.user.services.UserService;
import de.aivot.prosuna.backend.utils.specification.SpecificationBuilderArrayContains;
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
import org.springframework.data.web.PageableDefault;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/process-instance-tasks/")
@Tag(
        name = OpenApiConstants.Tags.ProcessesDefinitionsName,
        description = "Operations for managing process instance tasks."
)
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class ProcessInstanceTaskController {
    // Tasks are created and progressed by the process engine. Generic write endpoints are intentionally not exposed;
    // staff interactions use task-view commands, reassignment and the explicit failed-task restart below.
    private final UserService userService;
    private final ProcessInstanceTaskService processInstanceTaskService;
    private final ProcessInstanceRestartService restartService;
    private final PermissionService permissionService;
    private final ProcessAssignmentService assignmentService;
    private final ProcessListService listService;
    private final ProcessTaskExecutionService execution;
    private final ProcessTaskAssignmentOptionService assignmentOptionService;

    @Autowired
    public ProcessInstanceTaskController(UserService userService,
                                         ProcessInstanceTaskService processInstanceTaskService,
                                         ProcessInstanceRestartService restartService,
                                         PermissionService permissionService, ProcessAssignmentService assignmentService,
                                         ProcessListService listService,
                                         ProcessTaskExecutionService execution,
                                         ProcessTaskAssignmentOptionService assignmentOptionService) {
        this.execution = execution;
        this.assignmentOptionService = assignmentOptionService;
        this.userService = userService;
        this.processInstanceTaskService = processInstanceTaskService;
        this.restartService = restartService;
        this.permissionService = permissionService;
        this.assignmentService = assignmentService;
        this.listService = listService;
    }

    @GetMapping("")
    @Operation(
            summary = "List Process Instance Tasks",
            description = "List all process instance tasks with optional filtering and pagination, including stored Markdown execution summaries when available."
    )
    public Page<ProcessInstanceTaskEntity> list(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @ParameterObject @PageableDefault Pageable pageable,
            @Nonnull @ParameterObject @Valid ProcessInstanceTaskFilter filter
    ) throws ResponseException {
        var execUser = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        if (!permissionService.hasSystemPermission(execUser.getId(), ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ)) {
            // Tasks inherit visibility from their owning process instance.
            filter.addAdditionalSpecification((root, query, criteriaBuilder) -> {
                var subquery = query.subquery(VUserProcessInstanceAccessPermissionsEntity.class);
                var processRoot = subquery.from(VUserProcessInstanceAccessPermissionsEntity.class);

                subquery.select(processRoot).where(
                        criteriaBuilder.equal(processRoot.get("targetProcessInstanceId"), root.get("processInstanceId")),
                        criteriaBuilder.equal(processRoot.get("userId"), execUser.getId()),
                        criteriaBuilder.isTrue(SpecificationBuilderArrayContains.getFunc(
                                criteriaBuilder,
                                processRoot,
                                "permissions",
                                ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ
                        ))
                );

                return criteriaBuilder.exists(subquery);
            });
        }

        return processInstanceTaskService
                .list(pageable, filter);
    }

    @GetMapping("assigned-count/")
    @Operation(
            summary = "Count Assigned Process Instance Tasks",
            description = "Returns the number of currently assigned open tasks in readable process instances for the authenticated user."
    )
    public Map<String, Long> countAssignedTasks(
            @Nullable @AuthenticationPrincipal Jwt jwt
    ) throws ResponseException {
        var execUser = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        return Map.of(
                "count",
                listService.countOpenAssignedTasks(execUser.getId())
        );
    }

    @GetMapping("{id}/")
    @Operation(
            summary = "Retrieve Process Instance Task",
            description = "Retrieve a process instance task by its ID, including its stored Markdown execution summary when available."
    )
    public ProcessInstanceTaskEntity retrieve(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Long id
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var task = processInstanceTaskService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessInstancePermission(
                user.getId(),
                task.getProcessInstanceId(),
                ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ
        );

        return task;
    }

    @GetMapping("{id}/assignment-options/")
    @Operation(summary = "List Task Assignees", description = "List active staff with their own read and task-edit access to the owning instance and any further permissions the process element requires of its assignee. Current members of the Personenkreis come first and are marked with inAssignmentContext. Dynamic selections use the references resolved at assignment time. All eligible staff remain available. Requires process_instance.edit_task.")
    public List<ProcessTaskAssignmentOptionDTO> assignmentOptions(
            @Nullable @AuthenticationPrincipal Jwt jwt, @Nonnull @PathVariable Long id
    ) throws ResponseException {
        var user = userService.fromJWT(jwt).orElseThrow(ResponseException::unauthorized);
        return assignmentOptionService.taskOptions(user.getId(), id);
    }

    @PutMapping("{id}/reassign/")
    @Operation(summary = "Reassign Process Instance Task", description = "Assign an open task to an eligible staff member, who needs the same permissions as the listed task assignees. This includes paused tasks and open tasks of instances that are not running, such as failed ones, but not tasks of locked or aborted instances (409). An assignee is required; task assignments cannot be cleared through this endpoint. Requires process_instance.edit_task.")
    public ProcessInstanceTaskEntity reassign(
            @Nullable @AuthenticationPrincipal Jwt jwt, @Nonnull @PathVariable Long id,
            @Nonnull @RequestBody @Valid ProcessInstanceReassignRequestDTO request
    ) throws ResponseException {
        var user = userService.fromJWT(jwt).orElseThrow(ResponseException::unauthorized);
        var task = processInstanceTaskService.retrieve(id).orElseThrow(ResponseException::notFound);
        return execution.executeOnOpenTask(task.getProcessInstanceId(), id,
                () -> processInstanceTaskService.authorizeStaffMutation(user.getId(), task.getProcessInstanceId(), id),
                () -> assignmentService.reassignTask(user, id, request.assignedUserId()));
    }

    @PutMapping("{id}/rerun-failed/")
    @Operation(
            summary = "Rerun Failed Process Instance Task",
            description = "Rerun a failed process instance task. A failed process instance is set back to running. " +
                    "Tasks of completed or aborted process instances cannot be rerun (409). Requires the permission `" +
                    ProcessInstancePermissionProvider.PROCESS_INSTANCE_RESTART_FAILED +
                    "` for the affected process instance or at system level."
    )
    public ProcessInstanceTaskEntity rerunFailedTask(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Long id
    ) throws ResponseException {
        var taskEntity = processInstanceTaskService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        if (taskEntity.getStatus() != ProcessTaskStatus.Failed) {
            throw ResponseException.badRequest("Nur Aufgaben im Status 'Fehlgeschlagen' können erneut ausgeführt werden.");
        }

        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        return restartService.rerunFailedTask(taskEntity.getProcessInstanceId(), taskEntity.getId(), user,
                () -> permissionService.requireProcessInstancePermission(
                        user.getId(),
                        taskEntity.getProcessInstanceId(),
                        ProcessInstancePermissionProvider.PROCESS_INSTANCE_RESTART_FAILED
                ));
    }
}
