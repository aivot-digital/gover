package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.manual;

import de.aivot.prosuna.backend.audit.enums.AuditAction;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.repositories.ProcessTestClaimRepository;
import de.aivot.prosuna.backend.process.repositories.PublishedTriggerRepository;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceService;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_TRIGGER;

@Service
public class ManualTriggerServiceV1 {
    private final ManualTriggerNodeV1 definition;
    private final PublishedTriggerRepository published;
    private final ProcessTestClaimRepository claims;
    private final PermissionService permissions;
    private final ProcessService processes;
    private final ProcessNodeService nodes;
    private final ElementDerivationService derivation;
    private final ElementDataTransformService transform;
    private final FileUploadMultipartInputService uploads;
    private final ProcessInstanceService instances;
    private final ScopedAuditService audit;

    public ManualTriggerServiceV1(@Nonnull ManualTriggerNodeV1 definition, @Nonnull PublishedTriggerRepository published,
                                  @Nonnull ProcessTestClaimRepository claims, @Nonnull PermissionService permissions,
                                  @Nonnull ProcessService processes, @Nonnull ProcessNodeService nodes,
                                  @Nonnull ElementDerivationService derivation,
                                  @Nonnull ElementDataTransformService transform, @Nonnull FileUploadMultipartInputService uploads,
                                  @Nonnull ProcessInstanceService instances, @Nonnull AuditService audit) {
        this.definition = definition;
        this.published = published;
        this.claims = claims;
        this.permissions = permissions;
        this.processes = processes;
        this.nodes = nodes;
        this.derivation = derivation;
        this.transform = transform;
        this.uploads = uploads;
        this.instances = instances;
        this.audit = audit.createScopedAuditService(ManualTriggerServiceV1.class, "Vorgänge");
    }

    public record StartView(@Nonnull String processName, @Nonnull Integer processVersion, @Nonnull String name,
                            @Nullable String description, @Nullable String icon, @Nullable GroupLayoutElement layout) {
    }

    public record StartResult(@Nullable Long instanceId) {
    }

    @Nonnull
    public Page<PublishedTriggerRepository.Option> available(@Nonnull UserEntity user, @Nonnull Pageable page, @Nonnull String search) {
        return published.findAvailable(definition.getKey(), definition.getMajorVersion(), definition.getName(), user.getId(),
                PROCESS_INSTANCE_TRIGGER, permissions.hasSystemPermission(user.getId(), PROCESS_INSTANCE_TRIGGER),
                search.strip(), PageRequest.of(page.getPageNumber(), page.getPageSize()));
    }

    @Nonnull
    @Transactional(readOnly = true)
    public StartView view(@Nonnull UserEntity user, @Nonnull Integer nodeId, @Nullable Integer testClaimId) throws ResponseException {
        var node = requireTrigger(user, nodeId, testClaimId);
        var process = processes.retrieve(node.getProcessId()).orElseThrow(ResponseException::notFound);
        var config = configuration(user, node);
        return new StartView(process.getInternalTitle(), node.getProcessVersion(), node.resolveName(definition),
                node.getDescription(), config.icon, config.uiDefinition);
    }

    @Nonnull
    public DerivedRuntimeElementData derive(@Nonnull UserEntity user, @Nonnull Integer nodeId, @Nullable Integer testClaimId,
                                             @Nonnull AuthoredElementValues inputs, @Nullable List<String> skipErrorsFor) throws ResponseException {
        var layout = configuration(user, requireTrigger(user, nodeId, testClaimId)).uiDefinition;
        if (layout == null) {
            throw ResponseException.badRequest("Für diesen Start sind keine Eingaben vorgesehen.");
        }
        return derive(layout, inputs, skipErrorsFor);
    }

    @Nonnull
    public StartResult start(@Nonnull UserEntity user, @Nonnull Integer nodeId, @Nullable Integer testClaimId,
                             @Nonnull AuthoredElementValues inputs, @Nullable MultipartFile[] files,
                             @Nullable List<String> fileUris) throws ResponseException {
        var node = requireTrigger(user, nodeId, testClaimId);
        var layout = configuration(user, node).uiDefinition;
        var values = DerivedRuntimeElementData.empty();
        if (layout == null) {
            if (!inputs.isEmpty() || (files != null && files.length > 0) || (fileUris != null && !fileUris.isEmpty())) {
                throw ResponseException.badRequest("Für diesen Start sind keine Eingaben vorgesehen.");
            }
        } else {
            // A new instance cannot already own an attachment.
            if (!uploads.findReferencedAttachmentKeys(layout, inputs).isEmpty()) {
                throw ResponseException.badRequest("Laden Sie die Anlagen für den neuen Vorgang erneut hoch.");
            }
            values = validate(layout, inputs);
            // Hidden fields may still send files. Only the effective uploads must be present before creating an instance.
            if (countNewUploads(values.getEffectiveValues()) > (files == null ? 0 : files.length)) {
                throw ResponseException.badRequest("Es fehlen Dateien für den Start. Wählen Sie die Dateien erneut aus.");
            }
            uploads.validateFiles(files);
        }

        // ProcessStarter must not pick up an instance before its attachments and final values are available.
        var now = Instant.now();
        var instance = instances.create(new ProcessInstanceEntity()
                .setProcessId(node.getProcessId())
                .setInitialProcessVersion(node.getProcessVersion())
                .setInitialNodeId(nodeId)
                .setCreatedForTestClaimId(testClaimId)
                .setAssignedFileNumbers(List.of())
                .setIdentities(new IdentityDataMap())
                .setStarted(now)
                .setUpdated(now)
                .setInitialPayload(Map.of())
                .setStatus(ProcessInstanceStatus.Paused));
        try {
            if (layout != null) {
                var normalized = uploads.normalizeInputs(layout, inputs, values.getElementStates(), files, fileUris,
                        instance.getId(), null, user.getId());
                if (!inputs.equals(normalized.inputs())) {
                    values = validate(layout, normalized.inputs());
                }
                FileUploadMultipartInputService.requireStoredFiles(values.getEffectiveValues());
            }

            var payload = new LinkedHashMap<String, Object>();
            payload.put(ManualTriggerNodeV1.DATA, transform.buildPayload(layout, values.getEffectiveValues(), values.getElementStates()));
            payload.put(ManualTriggerNodeV1.UNMAPPED, values.getEffectiveValues());
            payload.put(ManualTriggerNodeV1.STARTED_BY, user.getId());
            payload.put(ManualTriggerNodeV1.STARTED_BY_NAME, user.getFullName());
            instances.save(instance.setInitialPayload(payload).setStatus(ProcessInstanceStatus.Created));
        } catch (ResponseException | RuntimeException e) {
            // update deliberately skips a payload that may itself have caused the save to fail.
            instances.update(instance.getId(), instance.setStatus(ProcessInstanceStatus.Failed));
            if (e instanceof ResponseException response) {
                throw response;
            }
            throw ResponseException.internalServerErrorWithDetails(e, "Die Angaben zum manuellen Start konnten nicht gespeichert werden.", null);
        }

        audit.create().withUser(user)
                .withAuditAction(AuditAction.Create, ProcessInstanceEntity.class, instance.getId(), "id",
                        Map.of("id", instance.getId(), "processId", node.getProcessId(), "nodeId", nodeId))
                .withMessage(testClaimId == null ? "Der Vorgang wurde manuell gestartet." : "Der Testvorgang wurde manuell gestartet.")
                .log();
        var readable = permissions.hasProcessInstancePermission(user.getId(), instance.getId(), ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ);
        return new StartResult(readable ? instance.getId() : null);
    }

    private static int countNewUploads(@Nonnull EffectiveElementValues values) throws ResponseException {
        int count = 0;
        for (var value : values.values()) {
            if (!(value instanceof List<?> items)) continue;
            for (var item : items) {
                if (item instanceof EffectiveReplicatingContainerLayoutElementValue row) {
                    count += countNewUploads(row.getValues());
                } else if (item instanceof FileUploadInputElementItem file) {
                    if (file.getUri() == null || !file.getUri().startsWith("blob:")) {
                        throw ResponseException.badRequest("Laden Sie die Anlagen für den neuen Vorgang erneut hoch.");
                    }
                    count++;
                }
            }
        }
        return count;
    }

    @Nonnull
    private ProcessNodeEntity requireTrigger(@Nonnull UserEntity user, @Nonnull Integer nodeId, @Nullable Integer testClaimId)
            throws ResponseException {
        if (testClaimId == null && !published.isAvailable(definition.getKey(), definition.getMajorVersion(), nodeId, user.getId(),
                PROCESS_INSTANCE_TRIGGER, permissions.hasSystemPermission(user.getId(), PROCESS_INSTANCE_TRIGGER))) {
            throw ResponseException.forbidden("Dieser Auslöser steht Ihnen nicht mehr zur Verfügung. Öffnen Sie die Auswahl erneut.");
        }
        var node = nodes.retrieve(nodeId)
                .filter(n -> definition.getKey().equals(n.getProcessNodeDefinitionKey())
                        && definition.getMajorVersion().equals(n.getProcessNodeDefinitionVersion()))
                .orElseThrow(ResponseException::notFound);
        if (testClaimId != null) {
            permissions.requireProcessPermission(user.getId(), node.getProcessId(), ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE);
            permissions.requireProcessPermission(user.getId(), node.getProcessId(), ProcessPermissionProvider.PROCESS_DEFINITION_PUBLISH_TEST);
            claims.findByProcessIdAndProcessVersion(node.getProcessId(), node.getProcessVersion())
                    .filter(claim -> testClaimId.equals(claim.getId()))
                    .orElseThrow(() -> ResponseException.conflict("Die Testsitzung für diese Prozessversion ist nicht mehr aktiv."));
        }
        return node;
    }

    @Nonnull
    private ManualTriggerConfigV1 configuration(@Nonnull UserEntity user, @Nonnull ProcessNodeEntity node) throws ResponseException {
        var config = nodes.deriveConfiguration(node, definition, user, false);
        if (config.derivedRuntimeElementData().hasAnyError()) {
            throw ResponseException.badRequest("Die Einstellungen für den manuellen Start sind ungültig. Prüfen Sie die UI-Definition.");
        }
        return config.configuration();
    }

    @Nonnull
    private DerivedRuntimeElementData validate(@Nonnull GroupLayoutElement layout, @Nonnull AuthoredElementValues inputs) throws ResponseException {
        var result = derive(layout, inputs, null);
        if (result.hasAnyError()) {
            throw ResponseException.badRequest(result);
        }
        return result;
    }

    @Nonnull
    private DerivedRuntimeElementData derive(@Nonnull GroupLayoutElement layout, @Nonnull AuthoredElementValues inputs,
                                             @Nullable List<String> skipErrorsFor) {
        return derivation.derive(new ElementDerivationRequest(layout, inputs, new ElementDerivationOptions()
                .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                .setSkipErrorsForElementIds(skipErrorsFor)));
    }
}
