package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessChangeEntity;
import de.aivot.prosuna.backend.process.filters.ProcessDefinitionChangeFilter;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.services.ProcessDefinitionChangeService;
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
import org.springframework.data.web.PageableDefault;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/**
 * Read access to the change history of process models. There are no write endpoints: only database triggers record
 * entries, and nobody can change or delete them.
 */
@RestController
@RequestMapping("/api/process-changes/")
@Tag(
        name = OpenApiConstants.Tags.ProcessesDefinitionsName,
        description = "Operations for reading the change history of process definitions."
)
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class ProcessChangeController {
    private final UserService userService;
    private final ProcessDefinitionChangeService processDefinitionChangeService;
    private final PermissionService permissionService;

    @Autowired
    public ProcessChangeController(UserService userService,
                                   ProcessDefinitionChangeService processDefinitionChangeService,
                                   PermissionService permissionService) {
        this.userService = userService;
        this.processDefinitionChangeService = processDefinitionChangeService;
        this.permissionService = permissionService;
    }

    @GetMapping("")
    @Operation(
            summary = "List Process Definition Changes",
            description = "List all process definition changes with optional filtering and pagination."
    )
    public Page<ProcessChangeEntity> list(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @ParameterObject @PageableDefault Pageable pageable,
            @Nonnull @ParameterObject @Valid ProcessDefinitionChangeFilter filter
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        if (!permissionService.hasSystemPermission(user.getId(), ProcessPermissionProvider.PROCESS_DEFINITION_AUDIT)) {
            if (filter.getProcessDefinitionId() != null) {
                permissionService.requireProcessPermission(
                        user.getId(),
                        filter.getProcessDefinitionId(),
                        ProcessPermissionProvider.PROCESS_DEFINITION_AUDIT
                );
            } else {
                var accessibleProcessIds = permissionService
                        .getProcessesWithPermission(user.getId(), ProcessPermissionProvider.PROCESS_DEFINITION_AUDIT);

                if (filter.getProcessDefinitionIds() != null) {
                    accessibleProcessIds = filter.getProcessDefinitionIds()
                            .stream()
                            .filter(accessibleProcessIds::contains)
                            .toList();
                }

                if (accessibleProcessIds.isEmpty()) {
                    return Page.empty(pageable);
                }

                filter.setProcessDefinitionIds(accessibleProcessIds);
            }
        }

        return processDefinitionChangeService
                .list(pageable, filter);
    }

    @GetMapping("{id}/")
    @Operation(
            summary = "Retrieve Process Definition Change",
            description = "Retrieve a process definition change by its ID."
    )
    public ProcessChangeEntity retrieve(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Long id
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var change = processDefinitionChangeService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessPermission(
                user.getId(),
                change.getProcessId(),
                ProcessPermissionProvider.PROCESS_DEFINITION_AUDIT
        );

        return change;
    }
}
