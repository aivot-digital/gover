package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.process.dtos.ProcessChangeHistoryDTO;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.services.ProcessChangeHistoryService;
import de.aivot.prosuna.backend.process.services.ProcessVersionRestoreService;
import de.aivot.prosuna.backend.user.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The change history (Änderungsverlauf) of processes and restoring earlier states from it. No endpoint writes the
 * history itself: only database triggers record entries, and nobody can change or delete them.
 */
@RestController
@RequestMapping("/api/processes/")
@Tag(
        name = OpenApiConstants.Tags.ProcessesDefinitionsName,
        description = "Operations for reading the change history of process definitions."
)
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class ProcessChangeController {
    private final UserService userService;
    private final ProcessChangeHistoryService processChangeHistoryService;
    private final ProcessVersionRestoreService processVersionRestoreService;

    public ProcessChangeController(UserService userService,
                                   ProcessChangeHistoryService processChangeHistoryService,
                                   ProcessVersionRestoreService processVersionRestoreService) {
        this.userService = userService;
        this.processChangeHistoryService = processChangeHistoryService;
        this.processVersionRestoreService = processVersionRestoreService;
    }

    @GetMapping("{processId}/changes/")
    @Operation(
            summary = "List Process Change Sets",
            description = "List the change sets of a process version and of the process itself, newest first. " +
                    "Requires the permission `" + ProcessPermissionProvider.PROCESS_DEFINITION_READ +
                    "` for the process or at system level."
    )
    public Page<ProcessChangeHistoryDTO.ChangeSet> listChangeSets(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer processId,
            @Nonnull @RequestParam Integer processVersion,
            @Nonnull @ParameterObject @PageableDefault(size = 20) Pageable pageable
    ) throws ResponseException {
        var user = userService.fromJWTOrThrow(jwt);
        return processChangeHistoryService.listChangeSets(user.getId(), processId, processVersion, pageable);
    }

    @GetMapping("{processId}/changes/versions/")
    @Operation(
            summary = "List Process Version Actors",
            description = "List for each version of a process who changed it last, and who published and revoked it. " +
                    "Requires the permission `" + ProcessPermissionProvider.PROCESS_DEFINITION_READ +
                    "` for the process or at system level."
    )
    public List<ProcessChangeHistoryDTO.VersionActors> listVersionActors(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer processId
    ) throws ResponseException {
        var user = userService.fromJWTOrThrow(jwt);
        return processChangeHistoryService.listVersionActors(user.getId(), processId);
    }

    @GetMapping("{processId}/changes/{changeSetId}/")
    @Operation(
            summary = "Retrieve Process Change Set",
            description = "Retrieve the changes of a change set to a process version, each with its changed fields. " +
                    "Requires the permission `" + ProcessPermissionProvider.PROCESS_DEFINITION_READ +
                    "` for the process or at system level."
    )
    public List<ProcessChangeHistoryDTO.ChangeDetail> retrieveChangeSet(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer processId,
            @Nonnull @PathVariable UUID changeSetId,
            @Nonnull @RequestParam Integer processVersion
    ) throws ResponseException {
        var user = userService.fromJWTOrThrow(jwt);
        return processChangeHistoryService.getChangeSet(user.getId(), processId, processVersion, changeSetId);
    }

    @PostMapping("{processId}/changes/{changeSetId}/restore/")
    @Operation(
            summary = "Restore Process Version",
            description = "Restore a process version to its state after a change set. A draft is restored in place; " +
                    "for a published or revoked version, a new draft receives the earlier state. Returns the version " +
                    "that holds the restored state. Requires the permission `" +
                    ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE + "` for the process or at system level."
    )
    public ProcessVersionEntity restore(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer processId,
            @Nonnull @PathVariable UUID changeSetId,
            @Nonnull @RequestParam Integer processVersion
    ) throws ResponseException {
        var user = userService.fromJWTOrThrow(jwt);
        return processVersionRestoreService.restore(user, processId, processVersion, changeSetId);
    }

    @GetMapping("changes/latest/")
    @Operation(
            summary = "Find Latest Process Changes",
            description = "Find who last changed each of the given processes. Processes without the permission `" +
                    ProcessPermissionProvider.PROCESS_DEFINITION_READ + "` are left out."
    )
    public Map<Integer, ProcessChangeHistoryDTO.Actor> findLatestChanges(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @RequestParam List<Integer> processIds
    ) throws ResponseException {
        var user = userService.fromJWTOrThrow(jwt);
        return processChangeHistoryService.findLatestChanges(user.getId(), processIds);
    }
}
