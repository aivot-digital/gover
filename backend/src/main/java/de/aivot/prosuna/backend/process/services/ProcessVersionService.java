package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.audit.enums.AuditAction;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.lib.services.EntityService;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeProblems;
import de.aivot.prosuna.backend.process.models.ProcessRetentionTime;
import de.aivot.prosuna.backend.process.models.ProcessVersionProblems;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class ProcessVersionService implements EntityService<ProcessVersionEntity, ProcessVersionEntityId> {

    private final ProcessVersionRepository processDefinitionVersionRepository;
    private final ProcessRepository processDefinitionRepository;
    private final ProcessNodeService processNodeService;
    private final ProcessNodeDefinitionService processNodeDefinitionService;
    private final CaseNumberGeneratorService caseNumberGeneratorService;
    private final LegacyNoCodePublicationPolicy legacyNoCodePublicationPolicy;
    private final ScopedAuditService auditService;

    @Autowired
    public ProcessVersionService(ProcessVersionRepository processDefinitionVersionRepository,
                                 ProcessRepository processDefinitionRepository,
                                 ProcessNodeService processNodeService,
                                 ProcessNodeDefinitionService processNodeDefinitionService,
                                 CaseNumberGeneratorService caseNumberGeneratorService,
                                 LegacyNoCodePublicationPolicy legacyNoCodePublicationPolicy,
                                 AuditService auditService) {
        this.processDefinitionVersionRepository = processDefinitionVersionRepository;
        this.processDefinitionRepository = processDefinitionRepository;
        this.processNodeService = processNodeService;
        this.processNodeDefinitionService = processNodeDefinitionService;
        this.caseNumberGeneratorService = caseNumberGeneratorService;
        this.legacyNoCodePublicationPolicy = legacyNoCodePublicationPolicy;
        this.auditService = auditService.createScopedAuditService(ProcessVersionService.class, "Prozesse");
    }

    @Nonnull
    @Override
    public ProcessVersionEntity create(@Nonnull ProcessVersionEntity entity) throws ResponseException {
        validateConfiguration(entity);

        entity.setProcessVersion(processDefinitionVersionRepository.nextVersionForProcess(entity.getProcessId()));
        // Imported and copied versions carry the lock version of their source, which would make Spring Data
        // look for a row that does not exist yet.
        entity.setLockVersion(null);

        return processDefinitionVersionRepository
                .save(entity);
    }

    public void validateConfiguration(@Nonnull ProcessVersionEntity entity) throws ResponseException {
        validateCaseNumberConfiguration(entity);
        validateRetentionConfiguration(entity);
        validateInstanceDeadlineConfiguration(entity);
    }

    private void validateCaseNumberConfiguration(@Nonnull ProcessVersionEntity entity) throws ResponseException {
        caseNumberGeneratorService.validateConfiguration(entity.getCaseNumberType(), entity.getCaseNumberTemplate());
    }

    @Nullable
    @Override
    public Page<ProcessVersionEntity> performList(@Nonnull Pageable pageable,
                                                  @Nullable Specification<ProcessVersionEntity> specification,
                                                  @Nullable Filter<ProcessVersionEntity> filter) throws ResponseException {
        return processDefinitionVersionRepository.findAll(specification, pageable);
    }

    @Nonnull
    @Override
    public Optional<ProcessVersionEntity> retrieve(@Nonnull ProcessVersionEntityId id) throws ResponseException {
        return processDefinitionVersionRepository.findById(id);
    }

    @Nonnull
    @Override
    public Optional<ProcessVersionEntity> retrieve(@Nonnull Specification<ProcessVersionEntity> specification) throws ResponseException {
        return processDefinitionVersionRepository.findOne(specification);
    }

    @Override
    public boolean exists(@Nonnull ProcessVersionEntityId id) {
        return processDefinitionVersionRepository.existsById(id);
    }

    @Override
    public boolean exists(@Nonnull Specification<ProcessVersionEntity> specification) {
        return processDefinitionVersionRepository.exists(specification);
    }

    @Nonnull
    @Override
    public ProcessVersionEntity performUpdate(@Nonnull ProcessVersionEntityId id,
                                              @Nonnull ProcessVersionEntity entity,
                                              @Nonnull ProcessVersionEntity existingEntity) throws ResponseException {
        // The status is not changed here. Publishing and revoking require their own permission and use updateStatus.
        ProcessVersionDraftGuard.requireDrafted(existingEntity);
        validateConfiguration(entity);
        existingEntity.setPublicTitle(entity.getPublicTitle());
        existingEntity.setCaseNumberTemplate(entity.getCaseNumberTemplate());
        existingEntity.setCaseNumberType(entity.getCaseNumberType());
        existingEntity.setNotes(entity.getNotes());
        existingEntity.setThemeId(entity.getThemeId());
        existingEntity.setLegalSupportDepartmentId(entity.getLegalSupportDepartmentId());
        existingEntity.setTechnicalSupportDepartmentId(entity.getTechnicalSupportDepartmentId());
        existingEntity.setImprintDepartmentId(entity.getImprintDepartmentId());
        existingEntity.setPrivacyDepartmentId(entity.getPrivacyDepartmentId());
        existingEntity.setAccessibilityDepartmentId(entity.getAccessibilityDepartmentId());
        existingEntity.setProcessSpecificPrivacyStatement(entity.getProcessSpecificPrivacyStatement());
        existingEntity.setProcessSpecificAccessibilityStatement(entity.getProcessSpecificAccessibilityStatement());
        existingEntity.setRetentionTimeValue(entity.getRetentionTimeValue());
        existingEntity.setRetentionTimeUnit(entity.getRetentionTimeUnit());
        existingEntity.setInstanceDeadlineDays(entity.getInstanceDeadlineDays());
        return processDefinitionVersionRepository.save(existingEntity);
    }

    /**
     * Changes the status of a process version without changing its definition. This is the only change permitted after a version stopped being a draft. Callers must check the
     * publish permission and the permitted status transition.
     */
    @Nonnull
    public ProcessVersionEntity updateStatus(@Nonnull ProcessVersionEntity version,
                                             @Nonnull ProcessVersionStatus status) throws ResponseException {
        if (status == ProcessVersionStatus.Published) {
            validateCaseNumberConfiguration(version);
            if (legacyNoCodePublicationPolicy.isEnforced()) {
                legacyNoCodePublicationPolicy.requirePublishable(version, processNodeService.findAllByProcessIdAndProcessVersion(version.getProcessId(), version.getProcessVersion()));
            }
        }
        version.setStatus(status);
        validateRetentionConfiguration(version);
        return processDefinitionVersionRepository.save(version);
    }

    /**
     * Publishes a version on behalf of a staff member and records it in the audit log. A database trigger revokes the
     * previously published version; the change history records that as well.
     */
    @Nonnull
    public ProcessVersionEntity publish(@Nonnull ProcessVersionEntity version,
                                        @Nonnull UserEntity execUser) throws ResponseException {
        return changeStatus(version, ProcessVersionStatus.Published, execUser, "veröffentlicht");
    }

    /**
     * Revokes a version on behalf of a staff member and records it in the audit log.
     */
    @Nonnull
    public ProcessVersionEntity revoke(@Nonnull ProcessVersionEntity version,
                                       @Nonnull UserEntity execUser) throws ResponseException {
        return changeStatus(version, ProcessVersionStatus.Revoked, execUser, "zurückgezogen");
    }

    @Nonnull
    private ProcessVersionEntity changeStatus(@Nonnull ProcessVersionEntity version,
                                              @Nonnull ProcessVersionStatus status,
                                              @Nonnull UserEntity execUser,
                                              @Nonnull String participle) throws ResponseException {
        var previousStatus = version.getStatus();
        var result = updateStatus(version, status);

        auditService.create()
                .withUser(execUser)
                .withAuditAction(AuditAction.Update, ProcessVersionEntity.class,
                        result.getProcessVersion(),
                        "processVersion",
                        Map.of(
                                "processId", result.getProcessId(),
                                "processVersion", result.getProcessVersion()
                        ))
                .withDiff(Map.of("status", previousStatus.name()), Map.of("status", result.getStatus().name()))
                .withMessage(
                        "Die Prozessversion %s für den Prozess %s wurde von der Mitarbeiter:in %s %s.",
                        StringUtils.quote(String.valueOf(result.getProcessVersion())),
                        StringUtils.quote(String.valueOf(result.getProcessId())),
                        StringUtils.quote(execUser.getFullName()),
                        participle
                ).log();

        return result;
    }

    @Override
    public void performDelete(@Nonnull ProcessVersionEntity entity) throws ResponseException {
        // Deleting the published version would take the process offline, which requires revoking it first.
        if (entity.getStatus() == ProcessVersionStatus.Published) {
            throw ResponseException.conflict("Die veröffentlichte Prozessversion kann nicht gelöscht werden.");
        }
        processDefinitionVersionRepository.delete(entity);
    }

    // Deliberately not one transaction: node validation reports failed derivation queries as node problems, and a
    // failed query would abort a shared transaction for all following nodes. The process loads once and is passed on.
    public ProcessVersionProblems validate(@Nonnull ProcessVersionEntity entity) throws ResponseException {
        var process = processDefinitionRepository
                .findById(entity.getProcessId())
                .orElseThrow(ResponseException::badRequest);
        var nodes = processNodeService
                .findAllByProcessIdAndProcessVersion(entity.getProcessId(), entity.getProcessVersion());

        var nodeProblems = new LinkedList<ProcessNodeProblems>();

        for (var node : nodes) {
            var provider = processNodeDefinitionService
                    .getProcessNodeDefinition(node)
                    .orElseThrow(() -> ResponseException.internalServerError("Für das Prozesselement ist kein Funktionsanbieter verfügbar. Prozesselement-ID: " + node.getId()));

            val(node, provider, process, entity)
                    .ifPresent(nodeProblems::add);
        }

        var versionProblems = validateProcessVersionFields(entity);
        if (legacyNoCodePublicationPolicy.isEnforced()) {
            nodes.forEach(node -> versionProblems.addAll(legacyNoCodePublicationPolicy.findProblems(node)));
        }
        return new ProcessVersionProblems(versionProblems, nodeProblems);
    }

    @Nonnull
    private List<String> validateProcessVersionFields(@Nonnull ProcessVersionEntity entity) {
        var problems = new LinkedList<String>();

        try {
            validateCaseNumberConfiguration(entity);
        } catch (ResponseException e) {
            problems.add(e.getTitle());
        }

        if (entity.getRetentionTimeValue() == null || entity.getRetentionTimeUnit() == null) {
            problems.add("Legen Sie eine Aufbewahrungsfrist für Vorgänge fest.");
        } else if (entity.getRetentionTimeValue() > ProcessRetentionTime.maximumValue(entity.getRetentionTimeUnit())) {
            problems.add("Die Aufbewahrungsfrist überschreitet die zulässige Höchstdauer von 100 Jahren.");
        }

        if (entity.getLegalSupportDepartmentId() == null) {
            problems.add("Der fachliche Support muss eingerichtet sein.");
        }
        if (entity.getTechnicalSupportDepartmentId() == null) {
            problems.add("Der technische Support muss eingerichtet sein.");
        }
        if (entity.getImprintDepartmentId() == null) {
            problems.add("Das Impressum muss eingerichtet sein.");
        }
        if (entity.getPrivacyDepartmentId() == null) {
            problems.add("Die Datenschutzerklärung muss eingerichtet sein.");
        }
        if (entity.getAccessibilityDepartmentId() == null) {
            problems.add("Die Barrierefreiheitserklärung muss eingerichtet sein.");
        }

        return problems;
    }

    private void validateRetentionConfiguration(@Nonnull ProcessVersionEntity entity) throws ResponseException {
        var value = entity.getRetentionTimeValue();
        var unit = entity.getRetentionTimeUnit();
        if (value == null && unit == null) {
            if (entity.getStatus() == ProcessVersionStatus.Published) {
                throw ResponseException.badRequest("Legen Sie vor der Veröffentlichung eine Aufbewahrungsfrist für Vorgänge fest.");
            }
            return;
        }
        if (value == null || unit == null || value <= 0) {
            throw ResponseException.badRequest("Geben Sie für die Aufbewahrungsfrist eine positive ganze Zahl und eine Zeiteinheit an.");
        }
        if (value > ProcessRetentionTime.maximumValue(unit)) {
            throw ResponseException.badRequest("Die Aufbewahrungsfrist überschreitet die zulässige Höchstdauer von 100 Jahren.");
        }

        try {
            ProcessRetentionTime.calculate(Instant.now(), value, unit);
        } catch (DateTimeException | ArithmeticException e) {
            throw ResponseException.badRequest("Die angegebene Aufbewahrungsfrist ist zu groß.");
        }
    }

    private void validateInstanceDeadlineConfiguration(@Nonnull ProcessVersionEntity entity) throws ResponseException {
        var days = entity.getInstanceDeadlineDays();
        if (days != null && (days < 1 || days > ProcessVersionEntity.MAX_INSTANCE_DEADLINE_DAYS)) {
            throw ResponseException.badRequest("Die Bearbeitungsfrist muss zwischen 1 und 3.652 Tagen liegen.");
        }
    }

    private <NodeConfig> Optional<ProcessNodeProblems> val(ProcessNodeEntity node, ProcessNodeDefinition<NodeConfig> provider, ProcessEntity process, ProcessVersionEntity processVersion) throws ResponseException {
        return processNodeService
                .validate(node, provider, true, process, processVersion);
    }

    public Optional<ProcessVersionEntity> getLatestVersion(Integer processDefinitionId) {
        var maxVersion = processDefinitionVersionRepository
                .maxVersionForProcessDefinition(processDefinitionId)
                .orElse(0);

        if (maxVersion == 0) {
            return Optional.empty();
        }

        var id = new ProcessVersionEntityId(processDefinitionId, maxVersion);
        return processDefinitionVersionRepository.findById(id);
    }
}
