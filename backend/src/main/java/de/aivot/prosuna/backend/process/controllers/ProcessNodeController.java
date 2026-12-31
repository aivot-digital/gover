package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.audit.enums.AuditAction;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.identity.controllers.IdentityController;
import de.aivot.prosuna.backend.identity.services.IdentityService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.dtos.ProcessNodeResponseDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessNodePortRequestDTO;
import de.aivot.prosuna.backend.process.models.ProcessNodePortResolution;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.filters.ProcessNodeFilter;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeConfigurationDerivationRequest;
import de.aivot.prosuna.backend.process.models.ProcessNodeUiDefinitionDerivationRequest;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionTestingLayoutContext;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessTestClaimRepository;
import de.aivot.prosuna.backend.process.services.*;
import de.aivot.prosuna.backend.user.services.UserService;
import de.aivot.prosuna.backend.utils.StringUtils;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@RestController
@RequestMapping("/api/process-nodes/")
@Tag(
        name = OpenApiConstants.Tags.ProcessesDefinitionsName,
        description = OpenApiConstants.Tags.ProcessesDefinitionsDescription
)
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class ProcessNodeController {
    private final ScopedAuditService auditService;
    private final UserService userService;
    private final ProcessNodeService processDefinitionNodeService;
    private final ProcessService processDefinitionService;
    private final PermissionService permissionService;
    private final ProcessNodeDefinitionService processNodeProviderService;
    private final ProcessNodeExportService processNodeExportService;
    private final ProcessVersionService processDefinitionVersionService;
    private final ProcessTestClaimRepository processTestClaimRepository;
    private final JsonMapper objectMapper;
    private final ProcessNodeRepository processNodeRepository;
    private final IdentityService identityService;

    @Nonnull
    private static String createAvailableDataKey(@Nonnull String requestedDataKey,
                                                 @Nonnull Set<String> occupiedDataKeys) {
        if (!occupiedDataKeys.contains(requestedDataKey)) {
            return requestedDataKey;
        }

        var normalizedBase = requestedDataKey.length() > 27
                ? requestedDataKey.substring(0, 27)
                : requestedDataKey;

        for (var copyIndex = 2; copyIndex < 10_000; copyIndex++) {
            var suffix = "_%d".formatted(copyIndex);
            var truncatedBase = normalizedBase.length() > 32 - suffix.length()
                    ? normalizedBase.substring(0, 32 - suffix.length())
                    : normalizedBase;
            var candidate = truncatedBase + suffix;

            if (!occupiedDataKeys.contains(candidate)) {
                return candidate;
            }
        }

        throw new IllegalStateException("Kein freier Datenschlüssel verfügbar.");
    }

    @Autowired
    public ProcessNodeController(AuditService auditService,
                                 UserService userService,
                                 ProcessNodeService processDefinitionNodeService,
                                 ProcessService processDefinitionService,
                                 PermissionService permissionService,
                                 ProcessNodeDefinitionService processNodeProviderService,
                                 ProcessNodeExportService processNodeExportService,
                                 ProcessVersionService processDefinitionVersionService,
                                 ProcessTestClaimRepository processTestClaimRepository,
                                 JsonMapper objectMapper, ProcessNodeRepository processNodeRepository,
                                 IdentityService identityService) {
        this.auditService = auditService.createScopedAuditService(ProcessNodeController.class, "Prozesse");
        this.userService = userService;
        this.processDefinitionNodeService = processDefinitionNodeService;
        this.processDefinitionService = processDefinitionService;
        this.permissionService = permissionService;
        this.processNodeProviderService = processNodeProviderService;
        this.processNodeExportService = processNodeExportService;
        this.processDefinitionVersionService = processDefinitionVersionService;
        this.processTestClaimRepository = processTestClaimRepository;
        this.objectMapper = objectMapper;
        this.processNodeRepository = processNodeRepository;
        this.identityService = identityService;
    }

    @GetMapping("")
    @Operation(
            summary = "List Process Definition Nodes",
            description = "List all process definition nodes with optional filtering and pagination."
    )
    public Page<ProcessNodeResponseDTO> list(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @ParameterObject @PageableDefault Pageable pageable,
            @Nonnull @ParameterObject @Valid ProcessNodeFilter filter
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        if (!permissionService.hasSystemPermission(user.getId(), ProcessPermissionProvider.PROCESS_DEFINITION_READ)) {
            if (filter.getProcessId() != null) {
                permissionService.requireProcessPermission(
                        user.getId(),
                        filter.getProcessId(),
                        ProcessPermissionProvider.PROCESS_DEFINITION_READ
                );
            } else {
                var accessibleProcessIds = permissionService
                        .getProcessesWithPermission(user.getId(), ProcessPermissionProvider.PROCESS_DEFINITION_READ);

                if (filter.getProcessIds() != null) {
                    accessibleProcessIds = filter.getProcessIds()
                            .stream()
                            .filter(accessibleProcessIds::contains)
                            .toList();
                }

                if (accessibleProcessIds.isEmpty()) {
                    return Page.empty(pageable);
                }

                filter.setProcessIds(accessibleProcessIds);
            }
        }

        return processDefinitionNodeService
                .list(pageable, filter).map(this::toResponse);
    }

    @PostMapping("")
    @Operation(
            summary = "Create Process Definition Node",
            description = "Create a new process definition node. Requires the permission `" +
                    ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE +
                    "` for the affected process or at system level."
    )
    public ProcessNodeResponseDTO create(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @RequestBody @Valid ProcessNodeEntity newNode
    ) throws ResponseException {
        var execUser = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        permissionService.requireProcessPermission(
                execUser.getId(),
                newNode.getProcessId(),
                ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE
        );

        processDefinitionNodeService.requireWritableConfiguration(execUser, newNode);

        var result = processDefinitionNodeService
                .create(newNode);

        auditService.create()
                .withUser(execUser)
                .withAuditAction(AuditAction.Create, ProcessNodeEntity.class,
                        result.getId(),
                        "id"
                ).withMessage(
                        "Das Prozesselement mit der ID %s wurde von der Mitarbeiter:in %s erstellt.",
                        StringUtils.quote(String.valueOf(result.getId())),
                        StringUtils.quote(execUser.getFullName())
                ).log();

        return toResponse(result);
    }

    @GetMapping("{id}/")
    @Operation(
            summary = "Retrieve Process Definition Node",
            description = "Retrieve a process definition node by its ID."
    )
    public ProcessNodeResponseDTO retrieve(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer id
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var node = processDefinitionNodeService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessPermission(
                user.getId(),
                node.getProcessId(),
                ProcessPermissionProvider.PROCESS_DEFINITION_READ
        );

        return toResponse(node);
    }

    @PutMapping("{id}/")
    @Operation(
            summary = "Update Process Definition Node",
            description = "Update an existing process definition node. Requires the permission `" +
                    ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE +
                    "` for the affected process or at system level."
    )
    public ProcessNodeResponseDTO update(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer id,
            @Nonnull @RequestBody @Valid ProcessNodeEntity updateDTO,
            @Nullable @RequestParam(required = false) List<String> onlyConfigSave,
            @Nullable @RequestParam(required = false) List<String> omitConfigSave
    ) throws ResponseException {
        var execUser = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var existing = processDefinitionNodeService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessPermission(
                execUser.getId(),
                existing.getProcessId(),
                ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE
        );

        updateDTO
                .setId(existing.getId())
                .setProcessId(existing.getProcessId())
                .setProcessVersion(existing.getProcessVersion());

        if (processNodeRepository.existsByDataKeyAndIdIsNotAndProcessIdAndProcessVersion(
                updateDTO.getDataKey(),
                existing.getId(),
                existing.getProcessId(),
                existing.getProcessVersion()
        )) {
            throw ResponseException.badRequest(
                    String.format(
                            "Der Datenschlüssel %s wird innerhalb dieses Prozesses bereits verwendet. Bitte vergeben Sie einen eindeutigen Datenschlüssel.",
                            StringUtils.quote(updateDTO.getDataKey())
                    ));
        }

        var existingMap = objectMapper
                .convertValue(existing, Map.class);
        // Partial saves can replace the loaded node's configuration before permission checks.
        var storedConfiguration = existing.getConfiguration();
        var storedProviderKey = existing.getProcessNodeDefinitionKey();
        var storedProviderVersion = existing.getProcessNodeDefinitionVersion();

        if (onlyConfigSave != null) {
            // The request is replaced by the loaded node below, so its lock version is checked here.
            LockVersioned.requireCurrent(updateDTO, existing);

            var conf = new AuthoredElementValues();
            conf.putAll(existing.getConfiguration());
            for (String key : onlyConfigSave) {
                if (updateDTO.getConfiguration().containsKey(key)) {
                    conf.put(key, updateDTO.getConfiguration().get(key));
                } else {
                    conf.remove(key);
                }
            }
            updateDTO = existing;
            updateDTO.setConfiguration(conf);
        }

        if (omitConfigSave != null) {
            for (var key : omitConfigSave) {
                if (existing.getConfiguration().containsKey(key)) {
                    updateDTO.getConfiguration().put(key, existing.getConfiguration().get(key));
                } else {
                    updateDTO.getConfiguration().remove(key);
                }
            }
        }

        var sameProvider = Objects.equals(storedProviderKey, updateDTO.getProcessNodeDefinitionKey())
                && Objects.equals(storedProviderVersion, updateDTO.getProcessNodeDefinitionVersion());
        processDefinitionNodeService.requireWritableConfiguration(execUser, updateDTO, sameProvider ? storedConfiguration : null);

        // The authorized configuration is based on this version even if the request omitted its lock version.
        if (updateDTO.getLockVersion() == null) {
            updateDTO.setLockVersion(existing.getLockVersion());
        }
        var result = processDefinitionNodeService
                .update(id, updateDTO);

        var updatedMap = objectMapper
                .convertValue(result, Map.class);

        auditService.create()
                .withUser(execUser)
                .withAuditAction(AuditAction.Update, ProcessNodeEntity.class,
                        result.getId(),
                        "id"
                )
                .withDiff(existingMap, updatedMap).withMessage(
                        "Das Prozesselement mit der ID %s wurde von der Mitarbeiter:in %s aktualisiert.",
                        StringUtils.quote(String.valueOf(result.getId())),
                        StringUtils.quote(execUser.getFullName())
                ).log();

        return toResponse(result);
    }

    @DeleteMapping("{id}/")
    @Operation(
            summary = "Delete Process Definition Node",
            description = "Delete a process definition node by its ID. Requires the permission `" +
                    ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE +
                    "` for the affected process or at system level."
    )
    public void delete(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer id
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var existing = processDefinitionNodeService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessPermission(
                user.getId(),
                existing.getProcessId(),
                ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE
        );

        var deleted = processDefinitionNodeService
                .delete(id);

        auditService.create()
                .withUser(user)
                .withAuditAction(AuditAction.Delete, ProcessNodeEntity.class,
                        deleted.getId(),
                        "id"
                ).withMessage(
                        "Das Prozesselement mit der ID %s wurde von der Mitarbeiter:in %s gelöscht.",
                        StringUtils.quote(String.valueOf(deleted.getId())),
                        StringUtils.quote(user.getFullName())
                ).log();
    }

    @GetMapping("{id}/export/")
    @Operation(
            summary = "Export Process Definition Node",
            description = "Export a process definition node including its cleaned configuration. " +
                    "Requires the permission `" + ProcessPermissionProvider.PROCESS_DEFINITION_READ +
                    "` for the affected process or at system level."
    )
    public ProcessNodeExportService.ProcessNodeExport export(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer id
    ) throws ResponseException {
        var execUser = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var existingNode = processDefinitionNodeService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessPermission(
                execUser.getId(),
                existingNode.getProcessId(),
                ProcessPermissionProvider.PROCESS_DEFINITION_READ
        );

        var result = processNodeExportService
                .export(id);

        auditService.create()
                .withUser(execUser)
                .withAuditAction(AuditAction.Export, ProcessNodeEntity.class,
                        existingNode.getId(),
                        "id"
                )
                .withMessage("Das Prozesselement %s (%d) wurde von der Mitarbeiter:in %s exportiert."
                        .formatted(
                                StringUtils.quote(existingNode.getDataKey()),
                                existingNode.getId(),
                                StringUtils.quote(execUser.getFullName())
                        )
                )
                .log();

        return result;
    }

    @PostMapping("import/{processId}/{processVersion}/")
    @Operation(
            summary = "Import Process Definition Node",
            description = "Import a process definition node into a specific process version. " +
                    "Requires the permission `" + ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE +
                    "` for the target process or at system level."
    )
    public ProcessNodeResponseDTO importNode(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer processId,
            @Nonnull @PathVariable Integer processVersion,
            @Nonnull @RequestBody @Valid ProcessNodeExportService.ProcessNodeExport exportData
    ) throws ResponseException {
        var execUser = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        permissionService.requireProcessPermission(
                execUser.getId(),
                processId,
                ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE
        );

        processDefinitionVersionService
                .retrieve(ProcessVersionEntityId.of(processId, processVersion))
                .orElseThrow(ResponseException::badRequest);

        var sourceNode = exportData.node();
        var occupiedDataKeys = processDefinitionNodeService
                .getAllUsedDataKeys(processId, processVersion);

        var provider = processNodeProviderService
                .getProcessNodeDefinition(
                        sourceNode.getProcessNodeDefinitionKey(),
                        sourceNode.getProcessNodeDefinitionVersion()
                )
                .orElseThrow(() -> ResponseException.badRequest(
                        "Eine Prozesselementdefinition mit dem Schlüssel „%s“ und der Version „%d“ ist nicht verfügbar."
                                .formatted(sourceNode.getProcessNodeDefinitionKey(), sourceNode.getProcessNodeDefinitionVersion())
                ));

        var importedNodeCandidate = new ProcessNodeEntity()
                .setProcessId(processId)
                .setProcessVersion(processVersion)
                .setName(sourceNode.getName())
                .setDescription(sourceNode.getDescription())
                .setDataKey(createAvailableDataKey(sourceNode.getDataKey(), occupiedDataKeys))
                .setProcessNodeDefinitionKey(sourceNode.getProcessNodeDefinitionKey())
                .setProcessNodeDefinitionVersion(sourceNode.getProcessNodeDefinitionVersion())
                .setConfiguration(provider.prefillConfigurationOnImport(sourceNode.getConfiguration()))
                .setOutputMappings(sourceNode.getOutputMappings())
                .setDeadlines(sourceNode.getDeadlines())
                .setRequirements(sourceNode.getRequirements())
                .setNotes(sourceNode.getNotes());

        processDefinitionNodeService.requireWritableConfiguration(execUser, importedNodeCandidate);

        var importedNode = processDefinitionNodeService.create(importedNodeCandidate);

        auditService.create()
                .withUser(execUser)
                .withAuditAction(AuditAction.Create, ProcessNodeEntity.class,
                        importedNode.getId(),
                        "id",
                        Map.of(
                                "imported", true
                        )
                )
                .withMessage(
                        "Das Prozesselement mit der ID %s wurde von der Mitarbeiter:in %s aus einem Import in den Prozess %s (Version %s) erstellt.",
                        StringUtils.quote(String.valueOf(importedNode.getId())),
                        StringUtils.quote(execUser.getFullName()),
                        StringUtils.quote(String.valueOf(processId)),
                        StringUtils.quote(String.valueOf(processVersion))
                ).log();

        return toResponse(importedNode);
    }


    @Nonnull
    private ProcessNodeResponseDTO toResponse(@Nonnull ProcessNodeEntity node) {
        return ProcessNodeResponseDTO.of(node, processDefinitionNodeService.resolvePorts(node));
    }

    @PostMapping("resolve-ports/")
    @Operation(summary = "Resolve prospective process node ports", description = "Compute authoring ports and available phase deadlines without saving a node. Requires read permission for the target process.")
    public ProcessNodePortResolution resolvePorts(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @RequestBody @Valid ProcessNodePortRequestDTO request
    ) throws ResponseException {
        var user = userService.fromJWT(jwt).orElseThrow(ResponseException::unauthorized);
        return processDefinitionNodeService.resolveCandidatePorts(user, request.node(), request.forImport(), request.useInitialConfiguration());
    }

    @GetMapping("{id}/configuration/")
    @Operation(
            summary = "Retrieve Process Definition Node Configuration",
            description = "Retrieve the configuration of a process definition node by its ID."
    )
    public ConfigLayoutElement configuration(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer id
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var node = processDefinitionNodeService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessPermission(
                user.getId(),
                node.getProcessId(),
                ProcessPermissionProvider.PROCESS_DEFINITION_READ
        );

        var provider = processNodeProviderService
                .getProcessNodeDefinition(node.getProcessNodeDefinitionKey(), node.getProcessNodeDefinitionVersion())
                .orElseThrow(ResponseException::badRequest);

        var processDefinition = processDefinitionService
                .retrieve(node.getProcessId())
                .orElseThrow(ResponseException::badRequest);

        var processVersion = processDefinitionVersionService
                .retrieve(ProcessVersionEntityId.of(processDefinition.getId(), node.getProcessVersion()))
                .orElseThrow(ResponseException::badRequest);

        var context = new ProcessNodeDefinitionConfigurationLayoutContext(
                user,
                processDefinition,
                processVersion,
                node
        );

        return provider
                .getConfigurationLayout(context);
    }

    @PostMapping("{id}/derive-configuration/")
    @Operation(
            summary = "Derive Process Definition Node Configuration",
            description = "Derives unsaved configuration values against the trusted backend-defined node layout."
    )
    public DerivedRuntimeElementData deriveConfiguration(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer id,
            @Nonnull @RequestBody @Valid ProcessNodeConfigurationDerivationRequest request
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);
        var node = processDefinitionNodeService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessPermission(
                user.getId(),
                node.getProcessId(),
                ProcessPermissionProvider.PROCESS_DEFINITION_READ
        );

        var provider = processNodeProviderService
                .getProcessNodeDefinition(node)
                .orElseThrow(ResponseException::badRequest);

        return processDefinitionNodeService.deriveConfigurationForAuthoring(
                node,
                provider,
                user,
                request.authoredElementValues(),
                request.derivationOptions()
        );
    }

    @PostMapping("{id}/derive-ui-definition/")
    @Operation(
            summary = "Derive Process Definition Node UI Definition",
            description = "Derives values entered into a UI definition that is configured in a UI definition field of the node. " +
                    "For calculation failures, the affected element's errorDetails.derivation contains the step and diagnostic message. " +
                    "Without a UI definition in the request, the stored UI definition is derived, which requires the permission `" +
                    ProcessPermissionProvider.PROCESS_DEFINITION_READ + "` for the node's process. " +
                    "Deriving an unsaved UI definition requires the permission `" +
                    ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE + "` for the node's process."
    )
    public DerivedRuntimeElementData deriveUiDefinition(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer id,
            @Nonnull @RequestBody @Valid ProcessNodeUiDefinitionDerivationRequest request,
            @Nullable @CookieValue(value = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);
        var node = processDefinitionNodeService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        // Deriving executes the element functions of the UI definition on the server. An unsaved UI definition is
        // therefore only accepted from users who could also store it in the node.
        var requiredPermission = request.uiDefinition() != null
                ? ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE
                : ProcessPermissionProvider.PROCESS_DEFINITION_READ;
        permissionService.requireProcessPermission(
                user.getId(),
                node.getProcessId(),
                requiredPermission
        );

        var provider = processNodeProviderService
                .getProcessNodeDefinition(node)
                .orElseThrow(ResponseException::badRequest);

        var identities = identityService
                .getIdentityDataMap(identitySessionId, node.getId());

        return processDefinitionNodeService.deriveUiDefinitionForAuthoring(
                node,
                provider,
                user,
                request.fieldId(),
                request.uiDefinition(),
                request.authoredElementValues(),
                request.derivationOptions(),
                identities
        );
    }

    @GetMapping("{id}/incoming-metadata/")
    @Operation(
            summary = "Retrieve Incoming Process Definition Node Metadata",
            description = "Retrieve the aggregated process node metadata available before a process definition node is executed."
    )
    public ProcessNodeDefinitionMetadata incomingMetadata(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer id
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var node = processDefinitionNodeService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessPermission(
                user.getId(),
                node.getProcessId(),
                ProcessPermissionProvider.PROCESS_DEFINITION_READ
        );

        return processDefinitionNodeService
                .getIncomingProcessNodeDefinitionMetadata(node);
    }

    @GetMapping("{id}/testing/")
    @Operation(
            summary = "Retrieve Process Definition Node Testing Layout",
            description = "Retrieve the testing layout of a process definition node by its ID."
    )
    public <NodeConfig> GroupLayoutElement testing(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer id
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var node = processDefinitionNodeService
                .retrieve(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessPermission(
                user.getId(),
                node.getProcessId(),
                ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE
        );

        ProcessNodeDefinition<NodeConfig> provider = (ProcessNodeDefinition<NodeConfig>) processNodeProviderService
                .getProcessNodeDefinition(node.getProcessNodeDefinitionKey(), node.getProcessNodeDefinitionVersion())
                .orElseThrow(ResponseException::badRequest);

        var processDefinition = processDefinitionService
                .retrieve(node.getProcessId())
                .orElseThrow(ResponseException::badRequest);

        var processVersion = processDefinitionVersionService
                .retrieve(ProcessVersionEntityId.of(processDefinition.getId(), node.getProcessVersion()))
                .orElseThrow(ResponseException::badRequest);

        var testClaim = processTestClaimRepository
                .findByProcessIdAndProcessVersion(node.getProcessId(), node.getProcessVersion())
                .orElseThrow(ResponseException::badRequest);

        var configuration = processDefinitionNodeService
                .deriveConfiguration(node, provider, user, false);

        var context = new ProcessNodeDefinitionTestingLayoutContext<NodeConfig>(
                user,
                processDefinition,
                processVersion,
                node,
                testClaim,
                configuration.configuration()
        );

        return provider
                .getTestingLayout(context);
    }

    @GetMapping("{id}/problems/")
    @Operation(
            summary = "Retrieve Process Definition Node Testing Layout",
            description = "Retrieve the testing layout of a process definition node by its ID."
    )
    public Object problems(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer id
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var node = processNodeRepository
                .findById(id)
                .orElseThrow(ResponseException::notFound);

        permissionService.requireProcessPermission(
                user.getId(),
                node.getProcessId(),
                ProcessPermissionProvider.PROCESS_DEFINITION_READ
        );

        var provider = processNodeProviderService
                .getProcessNodeDefinition(node)
                .orElseThrow(ResponseException::badRequest);

        var res = processDefinitionNodeService
                .validate(node, provider, false);

        if (res.isPresent()) {
            return res.get();
        }

        return new ResponseEntity<Void>(HttpStatus.NO_CONTENT);
    }
}
