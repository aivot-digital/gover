package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.process.models.ProcessTaskDeadlineExceededData;
import de.aivot.prosuna.backend.process.dtos.ProcessDataStructureResponseDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessDataStructureResponseDTO.Category;
import de.aivot.prosuna.backend.process.models.ProcessSystemDataFields;
import de.aivot.prosuna.backend.process.utils.ProcessNodeDataKeyUtils;
import de.aivot.prosuna.backend.process.utils.UiStructureReferenceResolver;
import de.aivot.prosuna.backend.communication.services.IdentityCommunicationAvailabilityService;
import de.aivot.prosuna.backend.department.permissions.DepartmentPermissionProvider;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DepartmentSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessIdentityIdInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.UiDefinitionInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.services.ElementDerivationLogger;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.models.TaskAssignmentSelection;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.lib.services.EntityService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.plugins.form.FormPlugin;
import de.aivot.prosuna.backend.process.entities.ProcessEdgeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.filters.ProcessNodeFilter;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeProblems;
import de.aivot.prosuna.backend.process.models.ProcessNodePortResolution;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.InputVariableSuggestion;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.repositories.ProcessEdgeRepository;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class ProcessNodeService implements EntityService<ProcessNodeEntity, Integer> {
    private static final Logger logger = LoggerFactory.getLogger(ProcessNodeService.class);
    private static final String UNRESOLVABLE_PROCESS_IDENTITIES_MESSAGE = "Die verfügbaren Identitäten konnten nicht ermittelt werden.";

    private final ProcessNodeRepository processNodeRepository;
    private final ProcessNodeDefinitionService processNodeProviderService;
    private final ElementDerivationService elementDerivationService;
    private final UserService userService;
    private final ProcessRepository processDefinitionRepository;
    private final ProcessVersionRepository processDefinitionVersionRepository;
    private final ProcessEdgeRepository processEdgeRepository;
    private final ProsunaConfig prosunaConfig;
    private final IdentityCommunicationAvailabilityService identityCommunicationAvailabilityService;
    private final PermissionService permissionService;
    private final ProcessNodePortResolver portResolver;
    private final ProcessNodePortResolutionCache portResolutionCache;
    private final ProcessVersionDraftGuard processVersionDraftGuard;

    @Autowired
    public ProcessNodeService(ProcessNodeRepository processNodeRepository,
                              ProcessNodeDefinitionService processNodeProviderService,
                              ElementDerivationService elementDerivationService,
                              UserService userService,
                              ProcessRepository processDefinitionRepository,
                              ProcessVersionRepository processDefinitionVersionRepository,
                              ProcessEdgeRepository processEdgeRepository,
                              ProsunaConfig prosunaConfig,
                              IdentityCommunicationAvailabilityService identityCommunicationAvailabilityService,
                              PermissionService permissionService,
                              ProcessNodePortResolver portResolver,
                              ProcessNodePortResolutionCache portResolutionCache,
                              ProcessVersionDraftGuard processVersionDraftGuard) {
        this.processNodeRepository = processNodeRepository;
        this.processNodeProviderService = processNodeProviderService;
        this.elementDerivationService = elementDerivationService;
        this.userService = userService;
        this.processDefinitionRepository = processDefinitionRepository;
        this.processDefinitionVersionRepository = processDefinitionVersionRepository;
        this.processEdgeRepository = processEdgeRepository;
        this.prosunaConfig = prosunaConfig;
        this.identityCommunicationAvailabilityService = identityCommunicationAvailabilityService;
        this.permissionService = permissionService;
        this.portResolver = portResolver;
        this.portResolutionCache = portResolutionCache;
        this.processVersionDraftGuard = processVersionDraftGuard;
    }

    @Nonnull
    public ProcessNodePortResolution resolvePorts(@Nonnull ProcessNodeEntity node) {
        return processNodeProviderService.getProcessNodeDefinition(node)
                .map(provider -> resolvePorts(node, provider))
                .orElseGet(() -> ProcessNodePortResolver.failed());
    }

    @Nonnull
    public <C> ProcessNodePortResolution resolvePorts(@Nonnull ProcessNodeEntity node,
                                                      @Nonnull ProcessNodeDefinition<C> provider) {
        return portResolutionCache.resolve(node, () -> {
            try {
                var derived = deriveConfiguration(node, provider, null, false);
                return portResolver.resolve(node, provider, derived.configuration());
            } catch (ResponseException exception) {
                return ProcessNodePortResolver.failed();
            }
        });
    }

    /**
     * Resolves ports from an already derived configuration, e.g. the runtime configuration of an executing node. Ports only depend on literal values, so this matches the authoring
     * resolution without deriving it again.
     */
    @Nonnull
    public <C> ProcessNodePortResolution resolvePorts(@Nonnull ProcessNodeEntity node,
                                                      @Nonnull ProcessNodeDefinition<C> provider,
                                                      @Nonnull C configuration) {
        return portResolver.resolve(node, provider, configuration);
    }

    @Nonnull
    public ProcessNodePortResolution resolveCandidatePorts(@Nonnull UserEntity user,
                                                           @Nonnull ProcessNodeEntity node,
                                                           boolean forImport,
                                                           boolean useInitialConfiguration) throws ResponseException {
        permissionService.requireProcessPermission(user.getId(), node.getProcessId(), ProcessPermissionProvider.PROCESS_DEFINITION_READ);
        if (!processDefinitionVersionRepository.existsById(ProcessVersionEntityId.of(node.getProcessId(), node.getProcessVersion()))) {
            throw ResponseException.notFound();
        }
        var provider = processNodeProviderService.getProcessNodeDefinition(node).orElseThrow(ResponseException::badRequest);
        var configuration = node.getConfiguration().clone();
        if (forImport) {
            configuration = provider.prefillConfigurationOnImport(configuration);
        }
        if (useInitialConfiguration || forImport) {
            var defaults = new AuthoredElementValues();
            defaults.putAll(provider.getInitialConfiguration());
            defaults.putAll(configuration);
            configuration = defaults;
        }
        node.setConfiguration(configuration);
        return resolvePorts(node, provider);
    }

    @Nonnull
    @Override
    public ProcessNodeEntity create(@Nonnull ProcessNodeEntity entity) throws ResponseException {
        return create(entity, false);
    }

    /** Copies a node loaded by the backend while creating a draft from an existing process version. */
    @Nonnull
    public ProcessNodeEntity copyToProcessVersion(@Nonnull ProcessNodeEntity source,
                                                  @Nonnull Integer targetVersion) throws ResponseException {
        return create(new ProcessNodeEntity(
                null,
                source.getProcessId(),
                targetVersion,
                source.getName(),
                source.getDescription(),
                source.getDataKey(),
                source.getProcessNodeDefinitionKey(),
                source.getProcessNodeDefinitionVersion(),
                source.getConfiguration().clone(),
                new HashMap<>(source.getOutputMappings()),
                source.getDeadlines(),
                source.getRequirements(),
                source.getNotes(),
                source.getSavedWithErrors()
        ), true);
    }

    @Nonnull
    private ProcessNodeEntity create(@Nonnull ProcessNodeEntity entity, boolean fromExistingVersion) throws ResponseException {
        // Full configuration validation happens before publication, so incomplete drafts can be created.

        processVersionDraftGuard.requireStructureEditable(entity.getProcessId(), entity.getProcessVersion());

        requireValidDataKey(entity);

        // Set the ID to null, to force the database to assign a new, valid ID.
        entity.setId(null);

        // Check if the referenced process node provider exists.
        var provider = processNodeProviderService
                .getProcessNodeDefinition(entity.getProcessNodeDefinitionKey(), entity.getProcessNodeDefinitionVersion())
                .orElseThrow(() -> ResponseException.badRequest(
                        "Der Prozesselement-Funktionsanbieter %s (Version %s) existiert nicht.",
                        StringUtils.quote(entity.getProcessNodeDefinitionKey()),
                        entity.getProcessNodeDefinitionVersion()
                ));

        validateProcessNodeDefinitionUsable(provider);
        validateProcessNodeTypeCapacity(entity, provider, null);

        if (entity.getName() == null || StringUtils.isNullOrEmpty(entity.getName())) {
            entity.setName(provider.getName());
        }

        // Provider defaults only fill missing entries. Configuration supplied for copies, imports or explicit
        // user input must remain authoritative even when the supplied value is an explicit null literal.
        var initialConfiguration = new AuthoredElementValues();
        initialConfiguration.putAll(provider.getInitialConfiguration());
        initialConfiguration.putAll(entity.getConfiguration());
        entity.setConfiguration(initialConfiguration);
        if (!fromExistingVersion) {
            provider.requireConfigurationForSave(entity, null);
        }

        try {
            return processNodeRepository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException exception) {
            // A failed flush can leave the surrounding transaction unusable. Inspect the constraint instead
            // of issuing another query; only this specific violation permits retrying with a new data key.
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof org.hibernate.exception.ConstraintViolationException constraint
                        && "process_nodes_process_id_process_version_data_key_key".equals(constraint.getConstraintName())) {
                    throw ResponseException.conflictWithDetails(
                            "Dieser Datenschlüssel wird in der Prozessversion bereits verwendet.",
                            Map.of("reason", "process_node_data_key_conflict"));
                }
            }
            throw exception;
        }
    }

    @Nullable
    @Override
    public Page<ProcessNodeEntity> performList(@Nonnull Pageable pageable,
                                               @Nullable Specification<ProcessNodeEntity> specification,
                                               @Nullable Filter<ProcessNodeEntity> filter) throws ResponseException {
        return processNodeRepository.findAll(specification, pageable);
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeEntity> retrieve(@Nonnull Integer id) throws ResponseException {
        return processNodeRepository.findById(id);
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeEntity> retrieve(@Nonnull Specification<ProcessNodeEntity> specification) throws ResponseException {
        return processNodeRepository.findOne(specification);
    }

    @Override
    public boolean exists(@Nonnull Integer id) {
        return processNodeRepository.existsById(id);
    }

    @Override
    public boolean exists(@Nonnull Specification<ProcessNodeEntity> specification) {
        return processNodeRepository.exists(specification);
    }

    @Nonnull
    @Override
    public ProcessNodeEntity performUpdate(@Nonnull Integer id,
                                           @Nonnull ProcessNodeEntity entity,
                                           @Nonnull ProcessNodeEntity existingEntity) throws ResponseException {
        // Both the current and the requested process version must be drafts, so a node can neither be changed in nor
        // moved into a version that is executed by the workflow engine. Replacing the node type or moving the node
        // changes the structure of the flow like removing and adding a node, which a test claim does not permit.
        var structureChanged = changesStructure(existingEntity, entity);
        if (structureChanged) {
            processVersionDraftGuard.requireStructureEditable(existingEntity.getProcessId(), existingEntity.getProcessVersion());
            processVersionDraftGuard.requireStructureEditable(entity.getProcessId(), entity.getProcessVersion());
        } else {
            processVersionDraftGuard.requireDrafted(existingEntity.getProcessId(), existingEntity.getProcessVersion());
        }

        requireValidDataKey(entity);

        var provider = processNodeProviderService
                .getProcessNodeDefinition(entity)
                .orElseThrow(ResponseException::badRequest);
        provider.requireConfigurationForSave(entity,
                structureChanged ? null : existingEntity.getConfiguration());

        // Update fields
        existingEntity.setProcessId(entity.getProcessId());
        existingEntity.setProcessVersion(entity.getProcessVersion());
        existingEntity.setName(entity.getName());
        existingEntity.setDescription(entity.getDescription());
        existingEntity.setDataKey(entity.getDataKey());
        existingEntity.setProcessNodeDefinitionKey(entity.getProcessNodeDefinitionKey());
        existingEntity.setProcessNodeDefinitionVersion(entity.getProcessNodeDefinitionVersion());
        existingEntity.setOutputMappings(entity.getOutputMappings());
        existingEntity.setDeadlines(entity.getDeadlines());
        existingEntity.setNotes(entity.getNotes());
        existingEntity.setRequirements(entity.getRequirements());
        existingEntity.setConfiguration(entity.getConfiguration());

        validateProcessNodeDefinitionUsable(provider);
        validateProcessNodeTypeCapacity(existingEntity, provider, existingEntity.getId());

        if (existingEntity.getName() == null || StringUtils.isNullOrEmpty(existingEntity.getName())) {
            existingEntity.setName(provider.getName());
        }

        // Validate the node configuration
        validate(existingEntity, provider, false).ifPresentOrElse(
                (ignored) -> {
                    existingEntity.setSavedWithErrors(true);
                },
                () -> {
                    existingEntity.setSavedWithErrors(false);
                }
        );

        // An explicit save may confirm the current value while an earlier PUT is still in flight.
        // Mark even an unchanged node dirty so its JPA version rejects that older request.
        var now = Instant.now();
        existingEntity.setUpdated(now.equals(existingEntity.getUpdated()) ? now.plusNanos(1_000) : now);
        return processNodeRepository.save(existingEntity);
    }

    @Override
    public void performDelete(@Nonnull ProcessNodeEntity entity) throws ResponseException {
        processVersionDraftGuard.requireStructureEditable(entity.getProcessId(), entity.getProcessVersion());
        processNodeRepository.delete(entity);
    }

    private static boolean changesStructure(@Nonnull ProcessNodeEntity existingEntity, @Nonnull ProcessNodeEntity entity) {
        return !Objects.equals(existingEntity.getProcessId(), entity.getProcessId())
                || !Objects.equals(existingEntity.getProcessVersion(), entity.getProcessVersion())
                || !Objects.equals(existingEntity.getProcessNodeDefinitionKey(), entity.getProcessNodeDefinitionKey())
                || !Objects.equals(existingEntity.getProcessNodeDefinitionVersion(), entity.getProcessNodeDefinitionVersion());
    }

    @Nonnull
    public <NodeConfig> ProcessConfigurationDetails<NodeConfig> deriveConfiguration(@Nonnull ProcessNodeEntity entity,
                                                                                    @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                                                                                    @Nullable UserEntity user,
                                                                                    @Nonnull Boolean skipErrors) throws ResponseException {
        return deriveConfiguration(
                entity,
                provider,
                getConfigLayoutElement(entity, provider, user),
                skipErrors,
                new ProcessExecutionData(),
                InputModeEvaluationContext.Authoring, null
        );
    }

    @Nonnull
    public <NodeConfig> ProcessConfigurationDetails<NodeConfig> deriveRuntimeConfiguration(
            @Nonnull ProcessNodeEntity entity,
            @Nonnull ProcessNodeDefinition<NodeConfig> provider,
            @Nullable UserEntity user,
            @Nonnull Boolean skipErrors,
            @Nonnull ProcessExecutionData processExecutionData,
            @Nullable ProcessInstanceTaskEntity task
    ) throws ResponseException {
        // Task views and resumed tasks evaluate the configuration again, so its scripts must not change data there, either.
        try (var ignored = provider.runsOutsideTransaction() ? ScriptChangeGuard.readOnly() : null) {
            return deriveConfiguration(
                    entity,
                    provider,
                    getConfigLayoutElement(entity, provider, user),
                    skipErrors,
                    processExecutionData,
                    InputModeEvaluationContext.Runtime, task
            );
        }
    }

    @Nonnull
    public <NodeConfig> DerivedRuntimeElementData deriveConfigurationForAuthoring(
            @Nonnull ProcessNodeEntity entity,
            @Nonnull ProcessNodeDefinition<NodeConfig> provider,
            @Nullable UserEntity user,
            @Nonnull AuthoredElementValues authoredElementValues,
            @Nonnull ElementDerivationOptions derivationOptions
    ) throws ResponseException {
        var layout = getConfigLayoutElement(entity, provider, user);
        var request = new ElementDerivationRequest(layout, authoredElementValues, derivationOptions);
        return elementDerivationService.derive(request, InputModeEvaluationContext.Authoring);
    }

    /**
     * Derives a UI definition that is configured in a UI definition field of the node.
     * <p>
     * The field must exist in the trusted node configuration layout. Callers must only pass an unsaved UI definition for users who may update the node, because its element
     * functions are executed on the server.
     *
     * @param draftUiDefinition the unsaved UI definition, or {@code null} to derive the stored UI definition
     * @param identities        the identities of the caller that are related to this node
     */
    @Nonnull
    public <NodeConfig> DerivedRuntimeElementData deriveUiDefinitionForAuthoring(
            @Nonnull ProcessNodeEntity entity,
            @Nonnull ProcessNodeDefinition<NodeConfig> provider,
            @Nullable UserEntity user,
            @Nonnull String fieldId,
            @Nullable BaseElement draftUiDefinition,
            @Nonnull AuthoredElementValues authoredElementValues,
            @Nonnull ElementDerivationOptions derivationOptions,
            @Nonnull IdentityDataMap identities
    ) throws ResponseException {
        var layout = getConfigLayoutElement(entity, provider, user);
        var field = findUiDefinitionField(layout, fieldId);

        BaseElement uiDefinition;
        if (draftUiDefinition != null) {
            uiDefinition = draftUiDefinition;
            ElementStreamUtils.applyAction(uiDefinition, BaseElement::recalculateReferencedIds);
        } else {
            uiDefinition = getStoredUiDefinition(entity, field);
        }

        if (uiDefinition == null) {
            return DerivedRuntimeElementData.empty();
        }

        if (field.getElementType() != null && uiDefinition.getType() != field.getElementType()) {
            throw ResponseException.badRequest(
                    "Die UI-Definition muss vom Typ %s sein.",
                    field.getElementType().name()
            );
        }

        // The preview shows everything that can be resolved. Validating the node reports the remaining problems.
        uiDefinition = resolveUiStructureReferences(entity, field, uiDefinition).uiDefinition();

        var request = new ElementDerivationRequest(uiDefinition, authoredElementValues,
                derivationOptions.setErrorContext(ElementDerivationOptions.ErrorContext.Editor));
        return elementDerivationService.derive(request, identities, new ElementDerivationLogger());
    }

    @Nonnull
    private UiDefinitionInputElement findUiDefinitionField(@Nonnull ConfigLayoutElement layout,
                                                           @Nonnull String fieldId) throws ResponseException {
        return getUiDefinitionFields(layout)
                .stream()
                .filter(field -> fieldId.equals(field.getId()))
                .findFirst()
                .orElseThrow(() -> ResponseException.badRequest(
                        "Das Feld %s ist kein Feld für eine UI-Definition dieses Prozesselements.",
                        StringUtils.quote(fieldId)
                ));
    }

    @Nonnull
    private static List<UiDefinitionInputElement> getUiDefinitionFields(@Nonnull ConfigLayoutElement layout) {
        var fields = new LinkedList<UiDefinitionInputElement>();
        ElementStreamUtils.applyAction(layout, element -> {
            if (element instanceof UiDefinitionInputElement uiDefinitionInput) {
                fields.add(uiDefinitionInput);
            }
        });
        return fields;
    }

    /**
     * Replaces the UI structure references in the derived UI definitions, so nodes, tasks and metadata only see the
     * structures themselves.
     *
     * @return the problems of references that could not be resolved, keyed by the ID of the UI definition field
     */
    @Nonnull
    private Map<String, List<String>> resolveUiStructureReferences(@Nonnull ProcessNodeEntity entity,
                                                                   @Nonnull ConfigLayoutElement layout,
                                                                   @Nonnull DerivedRuntimeElementData derivedData) {
        var problemsByFieldId = new LinkedHashMap<String, List<String>>();
        for (var field : getUiDefinitionFields(layout)) {
            if (!(derivedData.getEffectiveValues().get(field.getId()) instanceof BaseElement uiDefinition)) {
                continue;
            }
            var result = resolveUiStructureReferences(entity, field, uiDefinition);
            derivedData.getEffectiveValues().put(field.getId(), result.uiDefinition());
            if (!result.problems().isEmpty()) {
                problemsByFieldId.put(field.getId(), result.problems());
            }
        }
        return problemsByFieldId;
    }

    @Nonnull
    private UiStructureReferenceResolver.Result resolveUiStructureReferences(@Nonnull ProcessNodeEntity entity,
                                                                            @Nonnull UiDefinitionInputElement field,
                                                                            @Nonnull BaseElement uiDefinition) {
        // Most UI definitions have no references and need no further queries.
        if (!UiStructureReferenceResolver.containsReference(uiDefinition)) {
            return new UiStructureReferenceResolver.Result(uiDefinition, List.of());
        }

        var nodesById = new LinkedHashMap<Integer, ProcessNodeEntity>();
        processNodeRepository
                .findAllByProcessIdAndProcessVersion(entity.getProcessId(), entity.getProcessVersion())
                .forEach(node -> nodesById.put(node.getId(), node));
        var previousNodes = new ArrayList<ProcessNodeEntity>();
        collectPreviousNodes(
                entity.getId(),
                entity.getId(),
                buildIncomingEdgesByNodeId(processEdgeRepository
                        .findAllByProcessIdAndProcessVersion(entity.getProcessId(), entity.getProcessVersion())),
                nodesById,
                new HashSet<>(),
                new HashSet<>(),
                previousNodes
        );

        return new UiStructureReferenceResolver(field.getDisplayContext(), (nodeDataKey, fieldId) -> nodesById
                .values()
                .stream()
                .filter(node -> nodeDataKey.equals(node.getDataKey()))
                .findFirst()
                .map(node -> findUiStructureSource(node, fieldId, previousNodes.contains(node)))
                .orElse(null))
                .resolve(uiDefinition, entity.getDataKey(), field.getId());
    }

    @Nullable
    private UiStructureReferenceResolver.Source findUiStructureSource(@Nonnull ProcessNodeEntity node,
                                                                      @Nonnull String fieldId,
                                                                      boolean precedesNode) {
        try {
            var provider = processNodeProviderService
                    .getProcessNodeDefinition(node)
                    .orElseThrow(ResponseException::badRequest);
            var layout = getConfigLayoutElement(node, provider, null);
            var field = findUiDefinitionField(layout, fieldId);
            var uiDefinition = getStoredUiDefinition(node, field);
            return uiDefinition == null || !exposesUiDefinition(node, provider, layout, fieldId)
                    ? null
                    : new UiStructureReferenceResolver.Source(uiDefinition, field.getDisplayContext(), precedesNode);
        } catch (ResponseException | ElementDataConversionException | RuntimeException exception) {
            logger.warn("Could not load the UI definition {} of process node {}.", fieldId, node.getId(), exception);
            return null;
        }
    }

    /**
     * Nodes keep stored UI definitions that their current configuration no longer uses, so only their metadata tells
     * which ones can be referenced. References in the node are not resolved here, because nodes can refer to each other.
     */
    private <NodeConfig> boolean exposesUiDefinition(@Nonnull ProcessNodeEntity node,
                                                     @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                                                     @Nonnull ConfigLayoutElement layout,
                                                     @Nonnull String fieldId) throws ResponseException, ElementDataConversionException {
        var options = new ElementDerivationOptions()
                .setSkipErrorsForElementIds(List.of(ElementDerivationOptions.ALL_ELEMENTS));
        var derivedData = elementDerivationService.derive(
                new ElementDerivationRequest(layout, node.getConfiguration(), options, new ProcessExecutionData()),
                InputModeEvaluationContext.Authoring
        );
        var configuration = ElementPOJOMapper.mapToPOJO(derivedData.getEffectiveValues(), provider.getNodeConfigurationClass());
        // Copied, because plugin providers may leave lists unset.
        return ProcessNodeDefinitionMetadata
                .reuse(provider.getMetadata(node, configuration, ProcessNodeDefinitionMetadata.empty()))
                .reusableUiDefinitions()
                .stream()
                .anyMatch(definition -> fieldId.equals(definition.fieldId()));
    }

    @Nullable
    private BaseElement getStoredUiDefinition(@Nonnull ProcessNodeEntity entity,
                                              @Nonnull UiDefinitionInputElement field) throws ResponseException {
        try {
            return field.formatValue(entity.getConfiguration().getLiteral(field.getId()));
        } catch (IllegalArgumentException | JacksonException e) {
            throw ResponseException.badRequest("Die gespeicherte UI-Definition dieses Prozesselements ist ungültig.");
        }
    }

    @Nonnull
    private <NodeConfig> ProcessConfigurationDetails<NodeConfig> deriveConfiguration(
            @Nonnull ProcessNodeEntity entity,
            @Nonnull ProcessNodeDefinition<NodeConfig> provider,
            @Nonnull ConfigLayoutElement layout,
            @Nonnull Boolean skipErrors,
            @Nonnull ProcessExecutionData processExecutionData,
            @Nonnull InputModeEvaluationContext inputModeContext,
            @Nullable ProcessInstanceTaskEntity task
    ) throws ResponseException {
        var edo = new ElementDerivationOptions();

        if (skipErrors) {
            edo.setSkipErrorsForElementIds(List.of(ElementDerivationOptions.ALL_ELEMENTS));
        }

        var values = new AuthoredElementValues();
        values.putAll(entity.getConfiguration());
        if (task != null) {
            ElementStreamUtils.applyAction(layout, element -> {
                if (element instanceof AssignmentContextPreset group) {
                    TaskAssignmentSelection.apply(task, group, values);
                }
            });
        }
        var edr = new ElementDerivationRequest(
                layout,
                values,
                edo,
                processExecutionData
        );
        var derivedData = elementDerivationService.derive(edr, inputModeContext);

        var referenceProblems = resolveUiStructureReferences(entity, layout, derivedData);
        if (!skipErrors) {
            applyProviderValidationErrors(layout, derivedData, referenceProblems, null);
        }

        NodeConfig config;
        try {
            config = ElementPOJOMapper.mapToPOJO(derivedData.getEffectiveValues(), provider.getNodeConfigurationClass());
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Konfiguration des Prozesselements konnte nicht verarbeitet werden.");
        }

        var details = new ProcessConfigurationDetails<NodeConfig>(
                config,
                derivedData
        );

        // Validate concrete results only after successful derivation. Each provider explicitly guards any checks
        // that belong exclusively to authoring, such as uniqueness within the process definition.
        if (inputModeContext == InputModeEvaluationContext.Runtime && !skipErrors && !derivedData.hasAnyError()) {
            var deadlineResolution = portResolver.resolve(entity, provider, config);
            if (!deadlineResolution.problems().isEmpty()) {
                throw ResponseException.badRequest(String.join(" ", deadlineResolution.problems()));
            }
            var validationErrors = provider.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                    entity,
                    config,
                    derivedData,
                    ProcessNodeConfigurationValidationPhase.Runtime
            ));
            applyProviderValidationErrors(layout, derivedData, validationErrors, null);
        }

        return details;
    }

    @Nonnull
    private <NodeConfig> ConfigLayoutElement getConfigLayoutElement(@Nonnull ProcessNodeEntity entity, @Nonnull ProcessNodeDefinition<NodeConfig> provider, @Nullable UserEntity user) throws ResponseException {
        var processDefinition = processDefinitionRepository
                .findById(entity.getProcessId())
                .orElseThrow(ResponseException::badRequest);

        var processVersion = processDefinitionVersionRepository
                .findById(ProcessVersionEntityId.of(processDefinition.getId(), entity.getProcessVersion()))
                .orElseThrow(ResponseException::badRequest);

        return getConfigLayoutElement(entity, provider, user, processDefinition, processVersion);
    }

    @Nonnull
    private <NodeConfig> ConfigLayoutElement getConfigLayoutElement(@Nonnull ProcessNodeEntity entity,
                                                                    @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                                                                    @Nullable UserEntity user,
                                                                    @Nonnull ProcessEntity processDefinition,
                                                                    @Nonnull ProcessVersionEntity processVersion) throws ResponseException {
        if (user == null &&
                SecurityContextHolder.getContext().getAuthentication() != null &&
                SecurityContextHolder.getContext().getAuthentication().getPrincipal() instanceof Jwt jwt) {
            user = userService
                    .fromJWT(jwt)
                    .orElseThrow(ResponseException::unauthorized);
        }

        var context = new ProcessNodeDefinitionConfigurationLayoutContext(
                user,
                processDefinition,
                processVersion,
                entity
        );

        return provider
                .getConfigurationLayout(context);
    }

    public void requireWritableConfiguration(@Nonnull UserEntity user,
                                             @Nonnull ProcessNodeEntity node) throws ResponseException {
        requireWritableConfiguration(user, node, null);
    }

    public void requireWritableConfiguration(@Nonnull UserEntity user,
                                             @Nonnull ProcessNodeEntity node,
                                             @Nullable AuthoredElementValues existingConfiguration) throws ResponseException {
        var provider = processNodeProviderService
                .getProcessNodeDefinition(node)
                .orElseThrow(ResponseException::badRequest);
        var layout = getConfigLayoutElement(node, provider, user);
        requireWritableConfiguration(user, node, provider, layout, existingConfiguration);
    }

    public <NodeConfig> void requireWritableConfiguration(
            @Nonnull UserEntity user,
            @Nonnull ProcessNodeEntity node,
            @Nonnull ProcessNodeDefinition<NodeConfig> provider,
            @Nonnull ProcessEntity process,
            @Nonnull ProcessVersionEntity processVersion
    ) throws ResponseException {
        var layout = provider.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                user,
                process,
                processVersion,
                node
        ));
        requireWritableConfiguration(user, node, provider, layout, null);
    }

    private <NodeConfig> void requireWritableConfiguration(
            @Nonnull UserEntity user,
            @Nonnull ProcessNodeEntity node,
            @Nonnull ProcessNodeDefinition<NodeConfig> provider,
            @Nonnull ConfigLayoutElement layout,
            @Nullable AuthoredElementValues existingConfiguration
    ) throws ResponseException {
        // Migrate old single-field configurations on write, including restored drafts and imports.
        ElementStreamUtils.applyAction(layout, element -> {
            if (element instanceof AssignmentContextPreset group) {
                group.expandLegacyValue(node.getConfiguration());
            }
        });
        var configuration = new AuthoredElementValues();
        configuration.putAll(provider.getInitialConfiguration());
        configuration.putAll(node.getConfiguration());
        provider.requireConfigurationWritePermission(user, configuration, existingConfiguration);

        var departmentInputs = new LinkedList<DepartmentSelectInputElement>();
        ElementStreamUtils.applyAction(layout, element -> {
            if (element instanceof DepartmentSelectInputElement departmentInput) {
                departmentInputs.add(departmentInput);
            }
        });

        var departmentIds = new LinkedHashSet<Integer>();
        for (var departmentInput : departmentInputs) {
            var authoredValue = configuration.get(departmentInput.getId());
            if (authoredValue == null) {
                continue;
            }
            if (!(authoredValue instanceof LiteralAuthoredInputValue literalValue)) {
                throw ResponseException.badRequest(
                        "Die Organisationseinheits-Auswahl %s muss einen festen Wert verwenden.",
                        StringUtils.quote(departmentInput.getId())
                );
            }

            var departmentId = departmentInput.formatValue(literalValue.value());
            if (literalValue.value() != null && departmentId != null && departmentId <= 0) {
                throw ResponseException.badRequest("Bitte wählen Sie eine gültige Organisationseinheit aus.");
            }
            if (departmentId != null) {
                departmentIds.add(departmentId);
            }
        }

        for (var departmentId : departmentIds) {
            permissionService.requireDepartmentPermission(
                    user.getId(),
                    departmentId,
                    DepartmentPermissionProvider.DEPARTMENT_READ
            );
        }
    }

    public Set<String> getAllUsedDataKeys(@Nonnull Integer processId, @Nonnull Integer processVersion) {
        return processNodeRepository.findAllDataKeysByProcessIdAndVersion(processId, processVersion);
    }

    public List<ProcessNodeEntity> findAllByProcessIdAndProcessVersion(Integer processId, Integer processVersion) {
        return processNodeRepository
                .findAllByProcessIdAndProcessVersion(processId, processVersion);
    }

    /**
     * Updates the error flag of every process element of a version after its configurations changed in the database,
     * e.g. by a restore from the change history. References may have disappeared since, so elements that no longer
     * validate, including ones whose type is unavailable, are flagged.
     */
    public void refreshSavedWithErrors(@Nonnull ProcessEntity process,
                                       @Nonnull ProcessVersionEntity processVersion) {
        for (var node : findAllByProcessIdAndProcessVersion(process.getId(), processVersion.getProcessVersion())) {
            boolean hasErrors;
            try {
                var provider = processNodeProviderService.getProcessNodeDefinition(node);
                hasErrors = provider.isEmpty() || validate(node, provider.get(), false, process, processVersion).isPresent();
            } catch (ResponseException | RuntimeException e) {
                // A configuration from an earlier state may no longer fit its element type.
                hasErrors = true;
            }

            if (hasErrors != Boolean.TRUE.equals(node.getSavedWithErrors())) {
                node.setSavedWithErrors(hasErrors);
                processNodeRepository.save(node);
            }
        }
    }

    /**
     * Validates nodes before a whole process version is copied into an empty target version. This preflight keeps imports and draft creation from leaving behind a process shell
     * when the module or limit policy rejects a later node in the batch.
     */
    public void validateNewProcessNodeBatch(@Nonnull List<ProcessNodeEntity> nodes) throws ResponseException {
        var countsByType = new EnumMap<ProcessNodeType, Integer>(ProcessNodeType.class);

        for (var node : nodes) {
            requireValidDataKey(node);
            var provider = processNodeProviderService
                    .getProcessNodeDefinition(node)
                    .orElseThrow(() -> ResponseException.badRequest(
                            "Eine Prozesselementdefinition mit dem Schlüssel „%s“ und der Version „%d“ ist nicht verfügbar."
                                    .formatted(node.getProcessNodeDefinitionKey(), node.getProcessNodeDefinitionVersion())
                    ));

            validateProcessNodeDefinitionUsable(provider);
            countsByType.merge(provider.getType(), 1, Integer::sum);
        }

        for (var entry : countsByType.entrySet()) {
            validateProcessNodeTypeBatchCapacity(entry.getKey(), entry.getValue());
        }
    }

    @Nonnull
    public ProcessDataStructureResponseDTO getDataStructure(@Nonnull String userId,
                                                            @Nonnull Integer processId,
                                                            @Nonnull Integer processVersion) throws ResponseException {
        permissionService.requireProcessPermission(userId, processId, ProcessPermissionProvider.PROCESS_DEFINITION_READ);
        processDefinitionVersionRepository.findById(ProcessVersionEntityId.of(processId, processVersion))
                .orElseThrow(ResponseException::notFound);

        var nodesById = new LinkedHashMap<Integer, ProcessNodeEntity>();
        processNodeRepository.findAllByProcessIdAndProcessVersion(processId, processVersion).stream()
                .sorted(Comparator.comparing(ProcessNodeEntity::getId))
                .forEach(node -> nodesById.put(node.getId(), node));
        var incomingEdges = buildIncomingEdgesByNodeId(
                processEdgeRepository.findAllByProcessIdAndProcessVersion(processId, processVersion));
        var entries = new LinkedHashSet<ProcessDataStructureResponseDTO.Entry>();
        var issues = new LinkedHashSet<ProcessDataStructureResponseDTO.Issue>();
        for (var field : ProcessSystemDataFields.PROTECTED) {
            entries.add(new ProcessDataStructureResponseDTO.Entry(Category.ProtectedProcessData,
                    field.path(), field.label(), field.description(), null, field.unexpandedStructure()));
        }
        for (var node : nodesById.values()) {
            for (var field : ProcessSystemDataFields.ELEMENT_METADATA) {
                addDataStructureEntry(entries, issues, Category.ProtectedProcessData,
                        "taskMetadata." + node.getDataKey() + "." + field.path(), field.label(),
                        field.description(), node, field.unexpandedStructure());
            }
            // Declared outputs and their saved mappings do not depend on configuration derivation.
            // Keep both visible even if the provider cannot derive its metadata.
            try {
                var provider = processNodeProviderService.getProcessNodeDefinition(node)
                        .orElseThrow(ResponseException::badRequest);
                for (var output : provider.getOutputs()) {
                    // Only recognize explicit primitive unions. Do not guess fields from TypeScript expressions.
                    var primitive = java.util.Arrays.stream(output.typeDefinition().split("\\|"))
                            .map(String::trim).allMatch(Set.of("string", "number", "boolean", "null", "undefined", "void", "never")::contains);
                    addDataStructureEntry(entries, issues, Category.ElementData,
                            node.getDataKey() + "." + output.key(), output.label(), output.description(), node, !primitive);
                    var mappedPath = StringUtils.toNullableTrimmedString(node.getOutputMappings().get(output.key()));
                    if (mappedPath != null) {
                        addDataStructureEntry(entries, issues, Category.ProcessData,
                                mappedPath, output.label(), output.description(), node, !primitive);
                    }
                }
            } catch (ResponseException | RuntimeException exception) {
                issues.add(new ProcessDataStructureResponseDTO.Issue(
                        ProcessDataStructureResponseDTO.IssueKind.MetadataUnavailable, dataStructureOrigin(node), null, Category.ElementData));
                logger.warn("Could not read declared outputs for process node {}.", node.getId(), exception);
            }
        }
        var knownElementPaths = new HashMap<Integer, Set<String>>();
        for (var entry : entries) {
            if (entry.category() == Category.ElementData && entry.origin() != null) {
                knownElementPaths.computeIfAbsent(entry.origin().nodeId(), ignored -> new HashSet<>()).add(entry.path());
            }
        }
        // Cache complete traversal prefixes within this request. Shared chains are derived once,
        // while a different upstream context still produces its own provider evaluation.
        var contexts = new HashMap<List<Integer>, ProcessNodeDefinitionMetadata>();

        // Each target uses its upstream context. A single fold over all nodes would leak
        // unrelated branches into provider metadata. Include every node, even disconnected and terminal ones.
        for (var target : nodesById.values()) {
            var contextNodes = new ArrayList<ProcessNodeEntity>();
            collectPreviousNodes(target.getId(), target.getId(), incomingEdges, nodesById,
                    new HashSet<>(), new HashSet<>(), contextNodes);
            contextNodes.add(target);
            var metadata = ProcessNodeDefinitionMetadata.empty();
            var prefix = new ArrayList<Integer>();
            for (var node : contextNodes) {
                prefix.add(node.getId());
                var contextKey = List.copyOf(prefix);
                var cached = contexts.get(contextKey);
                if (cached != null) {
                    metadata = cached;
                    continue;
                }
                try {
                    // Isolate failed providers that mutate their input before throwing.
                    metadata = calculateProcessDataKeyHintsForNode(node, ProcessNodeDefinitionMetadata.reuse(metadata));
                } catch (ResponseException | RuntimeException exception) {
                    for (var category : List.of(Category.ProcessData, Category.ElementData)) {
                        issues.add(new ProcessDataStructureResponseDTO.Issue(
                                ProcessDataStructureResponseDTO.IssueKind.MetadataUnavailable, dataStructureOrigin(node), null, category));
                    }
                    logger.warn("Could not calculate data structure metadata for process node {}.", node.getId(), exception);
                    contexts.put(contextKey, metadata);
                    continue;
                }
                contexts.put(contextKey, metadata);
                // Collect before finalization so invalid paths remain visible as diagnostics. Preserve
                // definitions seen earlier even if a later provider removes them from forwarded metadata.
                for (var hint : metadata.forwardedProcessDataKeys()) {
                    addDataStructureEntry(entries, issues, Category.ProcessData, hint.processDataKey(),
                            hint.label(), hint.subLabel(), hint.origin(), false);
                }
                // Include additional provider suggestions, such as conditional deadline results.
                for (var suggestion : metadata.inputVariables()) {
                    if (suggestion.source() != InputVariableSource.ElementData || suggestion.origin() == null) continue;
                    var path = suggestion.nodeDataKey() + "." + suggestion.path();
                    var segments = parseForwardedProcessDataKey(path);
                    if (segments != null && !knownElementPaths
                            .computeIfAbsent(suggestion.origin().getId(), ignored -> new HashSet<>())
                            .add(ProcessDataValueUtils.formatDestinationKeySegments(segments))) continue;
                    addDataStructureEntry(entries, issues, Category.ElementData, path, suggestion.label(),
                            suggestion.description(), suggestion.origin(),
                            !suggestion.path().startsWith(ProcessTaskDeadlineExceededData.NODE_DATA_KEY + "."));
                }
            }
        }
        // Forwarded hints do not retain output types. Restore the flag after path canonicalization
        // and merge duplicate hints so their collection order cannot hide an open mapped output.
        var unexpandedProcessPaths = new HashMap<Integer, Set<String>>();
        for (var entry : entries) {
            if (entry.category() == Category.ProcessData && entry.unexpandedStructure() && entry.origin() != null) {
                unexpandedProcessPaths.computeIfAbsent(entry.origin().nodeId(), ignored -> new HashSet<>()).add(entry.path());
            }
        }
        var normalizedEntries = entries.stream().map(entry -> {
            if (entry.category() == Category.ProcessData && entry.origin() != null &&
                    unexpandedProcessPaths.getOrDefault(entry.origin().nodeId(), Set.of()).contains(entry.path())) {
                return new ProcessDataStructureResponseDTO.Entry(entry.category(), entry.path(), entry.label(),
                        entry.description(), entry.origin(), true);
            }
            return entry;
        }).distinct().toList();
        return new ProcessDataStructureResponseDTO(normalizedEntries, List.copyOf(issues));
    }

    private static void addDataStructureEntry(@Nonnull Set<ProcessDataStructureResponseDTO.Entry> entries,
                                              @Nonnull Set<ProcessDataStructureResponseDTO.Issue> issues,
                                              @Nonnull Category category, @Nullable String path,
                                              @Nonnull String label, @Nullable String description,
                                              @Nonnull ProcessNodeEntity node, boolean unexpandedStructure) {
        var segments = parseForwardedProcessDataKey(path);
        if (segments == null) {
            issues.add(new ProcessDataStructureResponseDTO.Issue(
                    ProcessDataStructureResponseDTO.IssueKind.InvalidPath, dataStructureOrigin(node), path, category));
        } else {
            entries.add(new ProcessDataStructureResponseDTO.Entry(category,
                    ProcessDataValueUtils.formatDestinationKeySegments(segments), label, description,
                    dataStructureOrigin(node), unexpandedStructure));
        }
    }

    @Nonnull
    private static ProcessDataStructureResponseDTO.Origin dataStructureOrigin(@Nonnull ProcessNodeEntity node) {
        return new ProcessDataStructureResponseDTO.Origin(node.getId(), node.getDataKey(), node.getName());
    }

    @Nonnull
    public ProcessNodeDefinitionMetadata getIncomingProcessNodeDefinitionMetadata(@Nonnull ProcessNodeEntity node) throws ResponseException {
        return calculateIncomingProcessNodeDefinitionMetadata(node).metadata();
    }

    @Nonnull
    private IncomingProcessNodeDefinitionMetadata calculateIncomingProcessNodeDefinitionMetadata(@Nonnull ProcessNodeEntity node) throws ResponseException {
        var processNodesById = new LinkedHashMap<Integer, ProcessNodeEntity>();

        processNodeRepository
                .findAllByProcessIdAndProcessVersion(node.getProcessId(), node.getProcessVersion())
                .stream()
                .sorted(Comparator.comparing(ProcessNodeEntity::getId))
                .forEach(processNode -> processNodesById.put(processNode.getId(), processNode));

        var incomingEdgesByNodeId = buildIncomingEdgesByNodeId(
                processEdgeRepository
                        .findAllByProcessIdAndProcessVersion(node.getProcessId(), node.getProcessVersion())
        );

        var previousNodes = new ArrayList<ProcessNodeEntity>();
        collectPreviousNodes(
                node.getId(),
                node.getId(),
                incomingEdgesByNodeId,
                processNodesById,
                new HashSet<>(),
                new HashSet<>(),
                previousNodes
        );

        var previousMetadata = ProcessNodeDefinitionMetadata
                .empty();

        if (incomingEdgesByNodeId.getOrDefault(node.getId(), List.of()).isEmpty()) {
            var provider = processNodeProviderService
                    .getProcessNodeDefinition(node)
                    .orElseThrow(ResponseException::badRequest);
            if (provider.getType() == ProcessNodeType.Trigger) {
                return new IncomingProcessNodeDefinitionMetadata(
                        finalizeInputVariableSuggestions(calculateProcessDataKeyHintsForNode(node, provider, previousMetadata)),
                        true
                );
            }
        }

        var complete = true;
        for (var previousNode : previousNodes) {
            try {
                previousMetadata = calculateProcessDataKeyHintsForNode(previousNode, previousMetadata);
            } catch (ResponseException | RuntimeException exception) {
                // Draft nodes may be incomplete or use an unavailable provider. Skipping only the broken node keeps
                // the metadata of all other upstream nodes available to the editor and to validation.
                logger.warn(
                        "Skipping the metadata of process node {} because it could not be calculated.",
                        previousNode.getId(),
                        exception
                );
                complete = false;
            }
        }

        return new IncomingProcessNodeDefinitionMetadata(finalizeInputVariableSuggestions(previousMetadata), complete);
    }

    @Nonnull
    private Map<Integer, List<ProcessEdgeEntity>> buildIncomingEdgesByNodeId(@Nonnull List<ProcessEdgeEntity> edges) {
        var incomingEdgesByNodeId = new HashMap<Integer, List<ProcessEdgeEntity>>();

        edges.stream()
                .sorted(Comparator.comparing(ProcessEdgeEntity::getId))
                .forEach(edge -> incomingEdgesByNodeId
                        .computeIfAbsent(edge.getToNodeId(), ignored -> new ArrayList<>())
                        .add(edge));

        return incomingEdgesByNodeId;
    }

    private void collectPreviousNodes(@Nonnull Integer currentNodeId,
                                      @Nonnull Integer targetNodeId,
                                      @Nonnull Map<Integer, List<ProcessEdgeEntity>> incomingEdgesByNodeId,
                                      @Nonnull Map<Integer, ProcessNodeEntity> processNodesById,
                                      @Nonnull Set<Integer> visitedNodeIds,
                                      @Nonnull Set<Integer> traversalStackNodeIds,
                                      @Nonnull List<ProcessNodeEntity> previousNodes) {
        var incomingEdges = incomingEdgesByNodeId.getOrDefault(currentNodeId, List.of());

        for (var incomingEdge : incomingEdges) {
            var previousNodeId = incomingEdge.getFromNodeId();

            if (previousNodeId.equals(targetNodeId)) {
                continue;
            }

            collectPreviousNode(
                    previousNodeId,
                    targetNodeId,
                    incomingEdgesByNodeId,
                    processNodesById,
                    visitedNodeIds,
                    traversalStackNodeIds,
                    previousNodes
            );
        }
    }

    private void collectPreviousNode(@Nonnull Integer currentNodeId,
                                     @Nonnull Integer targetNodeId,
                                     @Nonnull Map<Integer, List<ProcessEdgeEntity>> incomingEdgesByNodeId,
                                     @Nonnull Map<Integer, ProcessNodeEntity> processNodesById,
                                     @Nonnull Set<Integer> visitedNodeIds,
                                     @Nonnull Set<Integer> traversalStackNodeIds,
                                     @Nonnull List<ProcessNodeEntity> previousNodes) {
        if (currentNodeId.equals(targetNodeId) ||
                visitedNodeIds.contains(currentNodeId) ||
                !traversalStackNodeIds.add(currentNodeId)) {
            return;
        }

        collectPreviousNodes(
                currentNodeId,
                targetNodeId,
                incomingEdgesByNodeId,
                processNodesById,
                visitedNodeIds,
                traversalStackNodeIds,
                previousNodes
        );

        traversalStackNodeIds.remove(currentNodeId);
        visitedNodeIds.add(currentNodeId);

        var currentNode = processNodesById.get(currentNodeId);
        if (currentNode != null) {
            previousNodes.add(currentNode);
        }
    }

    @Nonnull
    private ProcessNodeDefinitionMetadata calculateProcessDataKeyHintsForNode(@Nonnull ProcessNodeEntity node,
                                                                              @Nonnull ProcessNodeDefinitionMetadata previousMetadata) throws ResponseException {

        var provider = processNodeProviderService
                .getProcessNodeDefinition(node)
                .orElseThrow(ResponseException::badRequest);

        return calculateProcessDataKeyHintsForNode(node, provider, previousMetadata);
    }

    @Nonnull
    private <NodeConfig> ProcessNodeDefinitionMetadata calculateProcessDataKeyHintsForNode(@Nonnull ProcessNodeEntity node,
                                                                                           @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                                                                                           @Nonnull ProcessNodeDefinitionMetadata previousMetadata) throws ResponseException {
        var layout = getConfigLayoutElement(node, provider, null);
        var configuration = deriveConfiguration(
                node,
                provider,
                layout,
                true,
                new ProcessExecutionData(),
                InputModeEvaluationContext.Authoring, null
        );
        // The returned metadata belongs to the provider. Add the service hints to a copy that is always mutable.
        var currentMetadata = ProcessNodeDefinitionMetadata.reuse(provider.getMetadata(
                node,
                configuration.configuration(),
                previousMetadata
        ));

        for (var field : getUiDefinitionFields(layout)) {
            currentMetadata.reusableUiDefinitions().replaceAll(definition ->
                    field.getId().equals(definition.fieldId()) && node.getId().equals(definition.origin().getId())
                            ? definition.withDisplayContext(field.getDisplayContext())
                            : definition);
        }

        for (var output : provider.getOutputs()) {
            currentMetadata.addInputVariable(new InputVariableSuggestion(
                    InputVariableSource.ElementData,
                    output.key(),
                    node.getDataKey(),
                    output.label(),
                    output.description(),
                    node,
                    output.markdown(),
                    output.typeDefinition()
            ));

            var mappedProcessDataKey = StringUtils.toNullableTrimmedString(node.getOutputMappings().get(output.key()));
            if (mappedProcessDataKey == null) {
                continue;
            }

            currentMetadata.addForwardedProcessDataKey(new ProcessNodeDefinitionMetadata.ForwardedProcessDataKey(
                    mappedProcessDataKey,
                    output.label(),
                    output.description(),
                    node,
                    null,
                    null,
                    null,
                    null,
                    null,
                    output.markdown(),
                    output.typeDefinition()
            ));
        }

        if (!provider.getDeadlines(configuration.configuration()).isEmpty()) {
            var prefix = ProcessTaskDeadlineExceededData.NODE_DATA_KEY;
            // All fields of ProcessTaskDeadlineExceededData.toMap() are strings; timestamps are ISO-8601.
            for (var field : List.of(Map.entry("deadlineKey", "Schlüssel der überschrittenen Frist"),
                    Map.entry("label", "Bezeichnung der überschrittenen Frist"),
                    Map.entry("deadline", "Zeitpunkt der überschrittenen Frist"),
                    Map.entry("processedAt", "Zeitpunkt der Fristverarbeitung"))) {
                currentMetadata.addInputVariable(new InputVariableSuggestion(InputVariableSource.ElementData,
                        prefix + "." + field.getKey(), node.getDataKey(), field.getValue(),
                        "Steht zur Verfügung, wenn die Aufgabe wegen Fristüberschreitung beendet wurde.", node,
                        false, "string"));
            }
        }
        addElementMetadataSuggestions(currentMetadata, node);

        return currentMetadata;
    }

    @Nonnull
    private ProcessNodeDefinitionMetadata finalizeInputVariableSuggestions(@Nonnull ProcessNodeDefinitionMetadata metadata) {
        // Draft configurations may contain invalid paths. Forward only valid keys, in the canonical form that the
        // editor compares with saved paths. The metadata is the service's own copy, so it can be changed in place.
        var forwardedKeys = new ArrayList<>(metadata.forwardedProcessDataKeys());
        metadata.forwardedProcessDataKeys().clear();

        for (var forwardedKey : forwardedKeys) {
            var segments = parseForwardedProcessDataKey(forwardedKey.processDataKey());
            if (segments == null) {
                continue;
            }

            var processDataKey = ProcessDataValueUtils.formatDestinationKeySegments(segments);
            metadata.addForwardedProcessDataKey(new ProcessNodeDefinitionMetadata.ForwardedProcessDataKey(
                    processDataKey,
                    forwardedKey.label(),
                    forwardedKey.subLabel(),
                    forwardedKey.origin(),
                    forwardedKey.valueOptions(),
                    forwardedKey.codeListKey(),
                    forwardedKey.codeListValueColumnKey(),
                    forwardedKey.codeListLabelColumnKey(),
                    forwardedKey.codeListValueMode(),
                    forwardedKey.markdown(),
                    forwardedKey.typeDefinition()
            ));

            // Wildcard paths need a concrete row binding or an explicit collection result. Neither is part of the
            // scalar Variable mode in V1, so exposing them as selectable suggestions would create invalid mappings.
            if (segments.contains("*")) {
                continue;
            }
            metadata.addInputVariable(new InputVariableSuggestion(
                    InputVariableSource.ProcessData,
                    processDataKey,
                    null,
                    forwardedKey.label(),
                    forwardedKey.subLabel(),
                    forwardedKey.origin(),
                    forwardedKey.markdown(),
                    forwardedKey.typeDefinition()
            ));
        }

        for (var field : ProcessSystemDataFields.PROTECTED) {
            // Individual element metadata are already suggested with their node context.
            if (field.path().equals("taskMetadata")) continue;
            metadata.addInputVariable(new InputVariableSuggestion(InputVariableSource.ProtectedProcessData,
                    field.path(), null, field.label(), field.description(), null, false, field.typeDefinition()));
        }
        return metadata;
    }

    @Nullable
    private static List<String> parseForwardedProcessDataKey(@Nullable String processDataKey) {
        try {
            var segments = ProcessDataValueUtils.parseDestinationKeySegments(processDataKey, false);
            return segments.isEmpty() ? null : segments;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private void addElementMetadataSuggestions(@Nonnull ProcessNodeDefinitionMetadata metadata,
                                               @Nonnull ProcessNodeEntity node) {
        for (var field : ProcessSystemDataFields.ELEMENT_METADATA) {
            metadata.addInputVariable(new InputVariableSuggestion(InputVariableSource.ElementMetadata,
                    field.path(), node.getDataKey(), field.label(), field.description(), node, false,
                    field.typeDefinition()));
        }
    }

    @Nonnull
    public <NodeConfig> Optional<ProcessNodeProblems> validate(@Nonnull ProcessNodeEntity node,
                                                               @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                                                               @Nonnull Boolean checkPorts) throws ResponseException {
        return validate(node, provider, checkPorts, getConfigLayoutElement(node, provider, null));
    }

    /**
     * Validates a node of an already loaded process version, so validating all nodes of a version loads the process and the version once instead of once per node.
     */
    @Nonnull
    public <NodeConfig> Optional<ProcessNodeProblems> validate(@Nonnull ProcessNodeEntity node,
                                                               @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                                                               @Nonnull Boolean checkPorts,
                                                               @Nonnull ProcessEntity process,
                                                               @Nonnull ProcessVersionEntity processVersion) throws ResponseException {
        return validate(node, provider, checkPorts, getConfigLayoutElement(node, provider, null, process, processVersion));
    }

    @Nonnull
    private <NodeConfig> Optional<ProcessNodeProblems> validate(@Nonnull ProcessNodeEntity node,
                                                                @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                                                                @Nonnull Boolean checkPorts,
                                                                @Nonnull ConfigLayoutElement layout) throws ResponseException {
        var commonErrors = new LinkedHashMap<String, List<String>>();
        var elementProblems = new LinkedList<String>();

        collectProcessNodePolicyProblems(node, provider, elementProblems);

        var dataKeyError = ProcessNodeDataKeyUtils.getValidationError(node.getDataKey());
        if (dataKeyError != null) {
            addCommonError(
                    commonErrors,
                    elementProblems,
                    ProcessNodeProblems.COMMON_ERROR_KEY_DATA_KEY,
                    "Datenschlüssel",
                    dataKeyError
            );
        } else {
            var duplicateDataKeyFilter = ProcessNodeFilter
                    .create()
                    .setNotId(node.getId())
                    .setDataKey(node.getDataKey())
                    .setProcessId(node.getProcessId())
                    .setProcessVersion(node.getProcessVersion());

            if (this.exists(duplicateDataKeyFilter)) {
                var commonErrorMessage = "Mindestens ein weiteres Prozesselement verwendet denselben Datenschlüssel. Datenschlüssel müssen eindeutig sein.";
                addCommonError(
                        commonErrors,
                        elementProblems,
                        ProcessNodeProblems.COMMON_ERROR_KEY_DATA_KEY,
                        "Datenschlüssel",
                        commonErrorMessage
                );
            }
        }

        ProcessConfigurationDetails<NodeConfig> derivedConfiguration;
        try {
            derivedConfiguration = this
                    .deriveConfiguration(node, provider, layout, false, new ProcessExecutionData(), InputModeEvaluationContext.Authoring, null);
        } catch (ResponseException e) {
            elementProblems.add(e.getMessage());
            derivedConfiguration = null;
        }

        if (derivedConfiguration != null) {
            validateProcessIdentityIdInputs(
                    node,
                    layout,
                    derivedConfiguration.derivedRuntimeElementData
            );

            ElementStreamUtils.applyAction(
                    layout,
                    derivedConfiguration.derivedRuntimeElementData.getElementStates(),
                    (e, state) -> {
                        if (e instanceof BaseInputElement<?> input) {
                            if (StringUtils.isNotNullOrEmpty(state.getError())) {
                                getConfigurationValidationMessages(state).forEach(message -> elementProblems.add(input.getLabel() + ": " + message));
                            }
                        }
                    }
            );

            var validationErrors = provider.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                    node,
                    derivedConfiguration.configuration,
                    derivedConfiguration.derivedRuntimeElementData,
                    ProcessNodeConfigurationValidationPhase.Authoring
            ));
            applyProviderValidationErrors(layout, derivedConfiguration.derivedRuntimeElementData, validationErrors, elementProblems);
        }

        var resolvedPorts = derivedConfiguration == null
                ? ProcessNodePortResolver.failed()
                : portResolver.resolve(node, provider, derivedConfiguration.configuration());
        // A failed derivation has already reported its cause; the generic port message would only repeat it.
        if (derivedConfiguration != null) {
            elementProblems.addAll(resolvedPorts.problems());
        }
        if (checkPorts && resolvedPorts.problems().isEmpty()) {
            var portKeys = resolvedPorts.ports().stream().map(port -> port.key()).collect(Collectors.toSet());
            for (var edge : processEdgeRepository.findAllByProcessIdAndProcessVersion(node.getProcessId(), node.getProcessVersion())) {
                if (Objects.equals(edge.getFromNodeId(), node.getId()) && !portKeys.contains(edge.getViaPort())) {
                    elementProblems.add("Die Verbindung über den Ausgangsport „%s“ verweist auf einen nicht mehr verfügbaren Ausgangsport.".formatted(edge.getViaPort()));
                }
            }
        }

        // The version check also reports open output ports, which the editor already shows in the graph.
        var problems = new ArrayList<>(elementProblems);
        if (checkPorts) {
            for (var port : resolvedPorts.ports()) {
                var edgeExists = processEdgeRepository
                        .existsByFromNodeIdAndViaPort(node.getId(), port.key());

                if (!edgeExists) {
                    problems.add(
                            "Es gibt keine Verbindung von diesem Prozesselement über den Ausgangsport " +
                                    StringUtils.quote(port.label()) +
                                    ". Verbinden Sie diesen Ausgangsport mit einem Prozesselement."
                    );
                }
            }
        }

        if (problems.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new ProcessNodeProblems(node, problems, elementProblems, commonErrors,
                derivedConfiguration != null ? derivedConfiguration.derivedRuntimeElementData : new DerivedRuntimeElementData()));
    }

    private void validateProcessIdentityIdInputs(@Nonnull ProcessNodeEntity node,
                                                 @Nonnull ConfigLayoutElement layout,
                                                 @Nonnull DerivedRuntimeElementData derivedRuntimeElementData) {
        var selections = new ArrayList<ProcessIdentitySelection>();
        collectProcessIdentitySelections(layout, derivedRuntimeElementData.getEffectiveValues(),
                derivedRuntimeElementData.getElementStates(), selections);

        if (selections.isEmpty()) {
            return;
        }

        IncomingProcessNodeDefinitionMetadata incomingMetadata;
        try {
            incomingMetadata = calculateIncomingProcessNodeDefinitionMetadata(node);
        } catch (ResponseException | RuntimeException exception) {
            logger.warn("Could not determine the incoming metadata of process node {}.", node.getId(), exception);
            for (var selection : selections) {
                selection.addError(UNRESOLVABLE_PROCESS_IDENTITIES_MESSAGE);
            }
            return;
        }

        var forwardedIdentitiesById = incomingMetadata
                .metadata()
                .forwardedIdentities()
                .stream()
                .filter(identity -> StringUtils.isNotNullOrEmpty(identity.identityId()))
                .collect(Collectors.groupingBy(
                        identity -> identity.identityId().trim(),
                        LinkedHashMap::new,
                        Collectors.toList()
                ));

        for (var selection : selections) {
            var forwardedIdentities = forwardedIdentitiesById.get(selection.identityId());
            if (forwardedIdentities == null) {
                // A skipped upstream node may be the source of the selected identity, so its absence proves nothing.
                selection.addError(incomingMetadata.complete()
                                ? "Die ausgewählte Identität " + StringUtils.quote(selection.identityId()) + " ist nicht mehr verfügbar."
                                : UNRESOLVABLE_PROCESS_IDENTITIES_MESSAGE
                );
                continue;
            }

            if (!selection.requiresCommunication()) {
                continue;
            }

            var providerUsages = forwardedIdentities
                    .stream()
                    .flatMap(identity -> identity.identityProviderKeys()
                            .stream()
                            .map(providerKey -> new IdentityCommunicationAvailabilityService.IdentityProviderUsage(
                                    providerKey,
                                    resolveForwardedIdentityName(identity)
                            )))
                    .toList();
            var communicationValidation = identityCommunicationAvailabilityService.validate(providerUsages);
            if (!communicationValidation.successful()) {
                selection.addError("Die Kommunikationsanbindungen konnten nicht überprüft werden.");
                continue;
            }

            communicationValidation.errors().forEach(selection::addError);
        }
    }

    private static void collectProcessIdentitySelections(@Nonnull BaseElement element, @Nonnull EffectiveElementValues values,
                                                         @Nonnull ComputedElementStates states, @Nonnull List<ProcessIdentitySelection> selections) {
        if (element instanceof ProcessIdentityIdInputElement input) {
            var identityId = input.formatValue(values.get(input.getId()));
            if (identityId != null) {
                var state = states.computeIfAbsent(input.getId(), ignored -> new ComputedElementState());
                selections.add(new ProcessIdentitySelection(identityId, Boolean.TRUE.equals(input.getRequiresCommunication()), state));
            }
        } else if (element instanceof ReplicatingContainerLayoutElement container) {
            var state = states.get(container.getId());
            if (state == null || state.getSubStates() == null || !(values.get(container.getId()) instanceof List<?> rows)) {
                return;
            }
            // The derivation produces a value and a state for every row in the same order.
            for (var index = 0; index < Math.min(rows.size(), state.getSubStates().size()); index++) {
                if (rows.get(index) instanceof EffectiveReplicatingContainerLayoutElementValue row && row.getValues() != null) {
                    var rowStates = state.getSubStates().get(index).getStates();
                    container.getChildren().forEach(child -> collectProcessIdentitySelections(child, row.getValues(), rowStates, selections));
                }
            }
        } else if (element instanceof LayoutElement<?> layout) {
            layout.getChildren().forEach(child -> collectProcessIdentitySelections(child, values, states, selections));
        }
    }

    @Nonnull
    private static String resolveForwardedIdentityName(
            @Nonnull ProcessNodeDefinitionMetadata.ForwardedIdentity identity
    ) {
        var label = StringUtils.toNullableTrimmedString(identity.label());
        return label == null ? identity.identityId().trim() : label;
    }

    private record ProcessIdentitySelection(@Nonnull String identityId, boolean requiresCommunication, @Nonnull ComputedElementState state) {
        private void addError(@Nonnull String error) {
            state.setError(combineValidationErrors(Arrays.asList(state.getError(), error)));
        }
    }

    @Nonnull
    private static String combineValidationErrors(@Nonnull List<String> validationErrors) {
        var cleanedErrors = validationErrors
                .stream()
                .filter(StringUtils::isNotNullOrEmpty)
                .distinct()
                .toList();

        return String.join(" ", cleanedErrors);
    }

    @Nonnull
    private static List<String> getConfigurationValidationMessages(@Nonnull ComputedElementState state) {
        if (state.getErrorDetails() instanceof Map<?, ?> details && details.get("messages") instanceof List<?> messages) {
            var summaries = messages.stream()
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .filter(StringUtils::isNotNullOrEmpty)
                    .toList();
            if (!summaries.isEmpty()) {
                return summaries;
            }
        }
        return StringUtils.isNotNullOrEmpty(state.getError()) ? List.of(state.getError()) : List.of();
    }

    private static void applyProviderValidationErrors(
            @Nonnull ConfigLayoutElement layout,
            @Nonnull DerivedRuntimeElementData derivedRuntimeElementData,
            @Nullable Map<String, List<String>> validationErrors,
            @Nullable List<String> problems
    ) {
        if (validationErrors == null) {
            return;
        }

        for (var error : validationErrors.entrySet()) {
            // Keep errors from identity availability and element derivation alongside provider-specific checks.
            var state = derivedRuntimeElementData.getElementStates().get(error.getKey());
            var messages = new ArrayList<String>();
            if (state != null) {
                messages.addAll(getConfigurationValidationMessages(state));
            }
            messages.addAll(error.getValue());
            var combinedValidationError = combineValidationErrors(messages);
            if (StringUtils.isNotNullOrEmpty(combinedValidationError)) {
                derivedRuntimeElementData.putError(error.getKey(), combinedValidationError);
                // Configuration fields opt into detailed summaries. Keep that list authoritative when
                // provider checks add errors, while preserving the field paths used by their dialogs.
                if (state != null && state.getErrorDetails() instanceof Map<?, ?> details
                        && details.get("messages") instanceof List<?>) {
                    Map<Object, Object> updatedDetails = new LinkedHashMap<>(details);
                    updatedDetails.put("messages", messages.stream().filter(StringUtils::isNotNullOrEmpty).distinct().toList());
                    state.setErrorDetails(updatedDetails);
                }
            }

            if (problems == null) {
                continue;
            }
            for (var validationError : error.getValue()) {
                layout.findChild(error.getKey(), BaseInputElement.class).ifPresentOrElse(
                        element -> problems.add(element.getLabel() + ": " + validationError),
                        () -> problems.add("Element mit ID " + error.getKey() + ": " + validationError)
                );
            }
        }
    }

    private void collectProcessNodePolicyProblems(@Nonnull ProcessNodeEntity node,
                                                  @Nonnull ProcessNodeDefinition<?> provider,
                                                  @Nonnull List<String> problems) throws ResponseException {
        if (isProcessNodeDefinitionDisabled(provider)) {
            problems.add(createDisabledFormModuleMessage());
        }

        var type = provider.getType();
        if (prosunaConfig.isProcessNodeTypeUnlimited(type)) {
            return;
        }

        var limit = prosunaConfig.getProcessNodeLimit(type);
        var count = countProcessNodesOfType(
                node.getProcessId(),
                node.getProcessVersion(),
                type,
                null
        );

        if (count > limit) {
            problems.add(createProcessNodeLimitExceededMessage(type, limit));
        }
    }

    private void validateProcessNodeDefinitionUsable(@Nonnull ProcessNodeDefinition<?> provider) throws ResponseException {
        if (isProcessNodeDefinitionDisabled(provider)) {
            throw ResponseException.badRequest(createDisabledFormModuleMessage());
        }
    }

    private boolean isProcessNodeDefinitionDisabled(@Nonnull ProcessNodeDefinition<?> provider) {
        return FormPlugin.PLUGIN_KEY.equals(provider.getParentPluginKey()) && !prosunaConfig.isFormModuleEnabled();
    }

    private void validateProcessNodeTypeCapacity(@Nonnull ProcessNodeEntity node,
                                                 @Nonnull ProcessNodeDefinition<?> provider,
                                                 @Nullable Integer excludedNodeId) throws ResponseException {
        var type = provider.getType();
        if (prosunaConfig.isProcessNodeTypeUnlimited(type)) {
            return;
        }

        var limit = prosunaConfig.getProcessNodeLimit(type);
        var count = countProcessNodesOfType(
                node.getProcessId(),
                node.getProcessVersion(),
                type,
                excludedNodeId
        );

        if (count >= limit) {
            throw ResponseException.badRequest(createProcessNodeLimitExceededMessage(type, limit));
        }
    }

    private void validateProcessNodeTypeBatchCapacity(@Nonnull ProcessNodeType type,
                                                      int count) throws ResponseException {
        if (prosunaConfig.isProcessNodeTypeUnlimited(type)) {
            return;
        }

        var limit = prosunaConfig.getProcessNodeLimit(type);
        if (count > limit) {
            throw ResponseException.badRequest(createProcessNodeLimitExceededMessage(type, limit));
        }
    }

    private long countProcessNodesOfType(@Nonnull Integer processId,
                                         @Nonnull Integer processVersion,
                                         @Nonnull ProcessNodeType type,
                                         @Nullable Integer excludedNodeId) throws ResponseException {
        var nodes = processNodeRepository.findAllByProcessIdAndProcessVersion(processId, processVersion);
        long count = 0;

        for (var node : nodes) {
            if (Objects.equals(node.getId(), excludedNodeId)) {
                continue;
            }

            var provider = processNodeProviderService
                    .getProcessNodeDefinition(node)
                    .orElseThrow(() -> ResponseException.internalServerError("Für das Prozesselement wurde kein Anbieter gefunden. ID: " + node.getId()));

            if (provider.getType() == type) {
                count++;
            }
        }

        return count;
    }

    private static String createDisabledFormModuleMessage() {
        return "Das Formularmodul ist in dieser Instanz nicht aktiviert. Prozesselemente dieses Moduls können nicht verwendet werden.";
    }

    private static String createProcessNodeLimitExceededMessage(@Nonnull ProcessNodeType type,
                                                                int limit) {
        return "In dieser Prozessversion sind maximal %d Prozesselemente der Kategorie %s erlaubt."
                .formatted(limit, StringUtils.quote(getProcessNodeTypeLabel(type)));
    }

    private static String getProcessNodeTypeLabel(@Nonnull ProcessNodeType type) {
        return switch (type) {
            case Trigger -> "Auslöser";
            case Action -> "Aktion";
            case FlowControl -> "Ablaufsteuerung";
            case Termination -> "Abschluss";
        };
    }

    private static void addCommonError(@Nonnull Map<String, List<String>> commonErrors,
                                       @Nonnull List<String> problems,
                                       @Nonnull String commonErrorKey,
                                       @Nonnull String problemLabel,
                                       @Nonnull String errorMessage) {
        commonErrors
                .computeIfAbsent(commonErrorKey, ignored -> new LinkedList<>())
                .add(errorMessage);
        problems.add(problemLabel + ": " + errorMessage);
    }

    private static void requireValidDataKey(@Nonnull ProcessNodeEntity node) throws ResponseException {
        // Imports and internal copies can bypass request bean validation; enforce the same rule before mutation.
        var error = ProcessNodeDataKeyUtils.getValidationError(node.getDataKey());
        if (error != null) {
            throw ResponseException.badRequest(error);
        }
    }

    public record ProcessConfigurationDetails<NodeConfig>(
            @Nonnull NodeConfig configuration,
            @Nonnull DerivedRuntimeElementData derivedRuntimeElementData
    ) {
    }

    /**
     * @param complete Whether every upstream node contributed its metadata. Skipped nodes make missing entries inconclusive.
     */
    private record IncomingProcessNodeDefinitionMetadata(
            @Nonnull ProcessNodeDefinitionMetadata metadata,
            boolean complete
    ) {
    }
}
