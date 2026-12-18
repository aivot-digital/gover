package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import org.mockito.ArgumentCaptor;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.CaseNumberType;
import de.aivot.prosuna.backend.process.enums.ProcessRetentionTimeUnit;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessRetentionTime;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.process.services.CaseNumberGeneratorService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessVersionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProcessVersionServiceTest {
    @Test
    void defaultsToCompactAndPreservesExplicitGenerationSettingsAcrossSerialization() {
        var mapper = de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils.createMapper();
        assertEquals(de.aivot.prosuna.backend.process.enums.CaseNumberType.CROCKFORD_BASE32,
                mapper.readValue("{}", ProcessVersionEntity.class).getCaseNumberType());
        for (var type : de.aivot.prosuna.backend.process.enums.CaseNumberType.values()) {
            var version = new ProcessVersionEntity().setCaseNumberType(type);
            var restored = mapper.readValue(mapper.writeValueAsString(version), ProcessVersionEntity.class);
            assertEquals(type, restored.getCaseNumberType());
        }
        var retainedVersion = new ProcessVersionEntity()
                .setRetentionTimeValue(6)
                .setRetentionTimeUnit(ProcessRetentionTimeUnit.Months)
                .setInstanceDeadlineDays(30);
        var restored = mapper.readValue(mapper.writeValueAsString(retainedVersion), ProcessVersionEntity.class);
        assertEquals(6, restored.getRetentionTimeValue());
        assertEquals(ProcessRetentionTimeUnit.Months, restored.getRetentionTimeUnit());
        assertEquals(30, restored.getInstanceDeadlineDays());
    }

    @Test
    void create_ValidatesCaseNumberTemplateBeforeSaving() throws ResponseException {
        var repository = mock(ProcessVersionRepository.class);
        when(repository.nextVersionForProcess(12)).thenReturn(5);
        when(repository.save(any(ProcessVersionEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var caseNumberGeneratorService = mock(CaseNumberGeneratorService.class);
        var service = new ProcessVersionService(
                repository,
                mock(ProcessRepository.class),
                mock(ProcessNodeService.class),
                mock(ProcessNodeDefinitionService.class),
                caseNumberGeneratorService,
                mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));

        var entity = new ProcessVersionEntity()
                .setProcessId(12)
                .setStatus(ProcessVersionStatus.Drafted)
                .setPublicTitle("Bauantrag")
                .setCaseNumberType(de.aivot.prosuna.backend.process.enums.CaseNumberType.TEMPLATE)
                .setCaseNumberTemplate("AZ-%YYYY-%I(4)");

        var result = service.create(entity);

        verify(caseNumberGeneratorService).validateConfiguration(de.aivot.prosuna.backend.process.enums.CaseNumberType.TEMPLATE, "AZ-%YYYY-%I(4)");
        verify(repository).save(entity);
        assertEquals(5, result.getProcessVersion());
    }

    @Test
    void performUpdate_ValidatesAndPersistsCaseNumberTemplate() throws ResponseException {
        var repository = mock(ProcessVersionRepository.class);
        when(repository.save(any(ProcessVersionEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var caseNumberGeneratorService = mock(CaseNumberGeneratorService.class);
        var service = new ProcessVersionService(
                repository,
                mock(ProcessRepository.class),
                mock(ProcessNodeService.class),
                mock(ProcessNodeDefinitionService.class),
                caseNumberGeneratorService,
                mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));

        var existingEntity = new ProcessVersionEntity()
                .setProcessId(12)
                .setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Drafted)
                .setPublicTitle("Alt")
                .setCaseNumberTemplate(null)
                .setNotes("Alte Notizen")
                .setThemeId(6)
                .setLegalSupportDepartmentId(1)
                .setTechnicalSupportDepartmentId(2)
                .setImprintDepartmentId(3)
                .setPrivacyDepartmentId(4)
                .setAccessibilityDepartmentId(5)
                .setProcessSpecificPrivacyStatement("Alter Datenschutz")
                .setProcessSpecificAccessibilityStatement("Alte Barrierefreiheit");
        var updatedEntity = new ProcessVersionEntity()
                .setProcessId(12)
                .setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Published)
                .setPublicTitle("Neu")
                .setCaseNumberType(de.aivot.prosuna.backend.process.enums.CaseNumberType.TEMPLATE)
                .setCaseNumberTemplate("AZ-%YYYY-%M-%I(4)")
                .setRetentionTimeValue(6)
                .setRetentionTimeUnit(ProcessRetentionTimeUnit.Months)
                .setInstanceDeadlineDays(30)
                .setNotes("Neue Notizen")
                .setThemeId(16)
                .setLegalSupportDepartmentId(11)
                .setTechnicalSupportDepartmentId(12)
                .setImprintDepartmentId(13)
                .setPrivacyDepartmentId(14)
                .setAccessibilityDepartmentId(15)
                .setProcessSpecificPrivacyStatement("Neuer Datenschutz")
                .setProcessSpecificAccessibilityStatement("Neue Barrierefreiheit");

        var result = service.performUpdate(ProcessVersionEntityId.of(12, 5), updatedEntity, existingEntity);

        verify(caseNumberGeneratorService).validateConfiguration(de.aivot.prosuna.backend.process.enums.CaseNumberType.TEMPLATE, "AZ-%YYYY-%M-%I(4)");
        verify(repository).save(existingEntity);
        assertEquals(ProcessVersionStatus.Drafted, result.getStatus());
        assertEquals("Neu", result.getPublicTitle());
        assertEquals("AZ-%YYYY-%M-%I(4)", result.getCaseNumberTemplate());
        assertEquals("Neue Notizen", result.getNotes());
        assertEquals(16, result.getThemeId());
        assertEquals(11, result.getLegalSupportDepartmentId());
        assertEquals(12, result.getTechnicalSupportDepartmentId());
        assertEquals(13, result.getImprintDepartmentId());
        assertEquals(14, result.getPrivacyDepartmentId());
        assertEquals(15, result.getAccessibilityDepartmentId());
        assertEquals("Neuer Datenschutz", result.getProcessSpecificPrivacyStatement());
        assertEquals("Neue Barrierefreiheit", result.getProcessSpecificAccessibilityStatement());
        assertEquals(6, result.getRetentionTimeValue());
        assertEquals(ProcessRetentionTimeUnit.Months, result.getRetentionTimeUnit());
        assertEquals(30, result.getInstanceDeadlineDays());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void validate_ShouldLoadTheProcessOnceForAllNodes() throws ResponseException {
        // Without a shared transaction, the loaded process and version are passed on instead of loaded per node.
        var process = new ProcessEntity().setId(12);
        var processRepository = processRepository(process);
        var firstNode = new ProcessNodeEntity().setId(1);
        var secondNode = new ProcessNodeEntity().setId(2);
        var processNodeService = mock(ProcessNodeService.class);
        when(processNodeService.findAllByProcessIdAndProcessVersion(12, 5)).thenReturn(List.of(firstNode, secondNode));
        var provider = mock(ProcessNodeDefinition.class);
        var processNodeDefinitionService = mock(ProcessNodeDefinitionService.class);
        when(processNodeDefinitionService.getProcessNodeDefinition(any(ProcessNodeEntity.class))).thenReturn(Optional.of(provider));
        var service = new ProcessVersionService(
                mock(ProcessVersionRepository.class),
                processRepository,
                processNodeService,
                processNodeDefinitionService,
                mock(CaseNumberGeneratorService.class),
                mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));
        var version = new ProcessVersionEntity()
                .setProcessId(12)
                .setProcessVersion(5);

        service.validate(version);

        verify(processRepository).findById(12);
        verify(processNodeService).validate(firstNode, provider, true, process, version);
        verify(processNodeService).validate(secondNode, provider, true, process, version);
    }

    @Test
    void validate_ShouldReportMissingVersionLegalSettings() throws ResponseException {
        var processNodeService = mock(ProcessNodeService.class);
        when(processNodeService.findAllByProcessIdAndProcessVersion(12, 5)).thenReturn(List.of());

        var service = new ProcessVersionService(
                mock(ProcessVersionRepository.class),
                processRepository(new ProcessEntity().setId(12)),
                processNodeService,
                mock(ProcessNodeDefinitionService.class),
                mock(CaseNumberGeneratorService.class),
                mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));

        var result = service.validate(new ProcessVersionEntity()
                .setProcessId(12)
                .setProcessVersion(5));

        assertEquals(List.of(
                "Legen Sie eine Aufbewahrungsfrist für Vorgänge fest.",
                "Der fachliche Support muss eingerichtet sein.",
                "Der technische Support muss eingerichtet sein.",
                "Das Impressum muss eingerichtet sein.",
                "Die Datenschutzerklärung muss eingerichtet sein.",
                "Die Barrierefreiheitserklärung muss eingerichtet sein."
        ), result.versionProblems());
        assertEquals(List.of(), result.nodeProblems());
    }

    @Test
    void validate_ShouldAcceptCompleteVersionLegalSettingsWithoutNodes() throws ResponseException {
        var processNodeService = mock(ProcessNodeService.class);
        when(processNodeService.findAllByProcessIdAndProcessVersion(12, 5)).thenReturn(List.of());

        var service = new ProcessVersionService(
                mock(ProcessVersionRepository.class),
                processRepository(new ProcessEntity().setId(12)),
                processNodeService,
                mock(ProcessNodeDefinitionService.class),
                mock(CaseNumberGeneratorService.class),
                mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));

        var result = service.validate(new ProcessVersionEntity()
                .setProcessId(12)
                .setProcessVersion(5)
                .setRetentionTimeValue(30)
                .setRetentionTimeUnit(ProcessRetentionTimeUnit.Days)
                .setLegalSupportDepartmentId(1)
                .setTechnicalSupportDepartmentId(2)
                .setImprintDepartmentId(3)
                .setPrivacyDepartmentId(4)
                .setAccessibilityDepartmentId(5));

        assertEquals(List.of(), result.versionProblems());
        assertEquals(List.of(), result.nodeProblems());
        assertFalse(result.hasAnyProblems());
    }

    @Test
    void create_RejectsIncompleteAndNonPositiveRetention() {
        var repository = mock(ProcessVersionRepository.class);
        var service = new ProcessVersionService(repository, mock(ProcessRepository.class), mock(ProcessNodeService.class),
                mock(ProcessNodeDefinitionService.class), mock(CaseNumberGeneratorService.class), mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));
        var version = new ProcessVersionEntity().setProcessId(12).setStatus(ProcessVersionStatus.Drafted);

        assertThrows(ResponseException.class, () -> service.create(version.setRetentionTimeValue(1)));
        assertThrows(ResponseException.class, () -> service.create(version
                .setRetentionTimeValue(0)
                .setRetentionTimeUnit(ProcessRetentionTimeUnit.Days)));
    }

    @ParameterizedTest
    @EnumSource(ProcessRetentionTimeUnit.class)
    void createAndUpdate_EnforceRetentionMaximumForEveryUnit(ProcessRetentionTimeUnit unit) throws ResponseException {
        var repository = mock(ProcessVersionRepository.class);
        when(repository.save(any(ProcessVersionEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var service = new ProcessVersionService(repository, mock(ProcessRepository.class), mock(ProcessNodeService.class),
                mock(ProcessNodeDefinitionService.class), mock(CaseNumberGeneratorService.class), mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));
        var maximum = (int) ProcessRetentionTime.maximumValue(unit);
        var version = new ProcessVersionEntity().setProcessId(12).setStatus(ProcessVersionStatus.Drafted)
                .setRetentionTimeUnit(unit).setRetentionTimeValue(maximum);

        service.create(version);
        assertThrows(ResponseException.class, () -> service.create(version.setRetentionTimeValue(maximum + 1)));

        var id = ProcessVersionEntityId.of(12, 5);
        var existing = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Drafted);
        version.setRetentionTimeValue(maximum);
        service.performUpdate(id, version, existing);
        assertEquals(maximum, existing.getRetentionTimeValue());
        assertThrows(ResponseException.class,
                () -> service.performUpdate(id, version.setRetentionTimeValue(maximum + 1), existing));
        assertEquals(maximum, existing.getRetentionTimeValue());
    }

    @Test
    void validate_ReportsRetentionAboveMaximumBeforePublication() throws ResponseException {
        var service = new ProcessVersionService(mock(ProcessVersionRepository.class),
                processRepository(new ProcessEntity().setId(12)), mock(ProcessNodeService.class),
                mock(ProcessNodeDefinitionService.class), mock(CaseNumberGeneratorService.class), mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));
        var version = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setRetentionTimeValue(101).setRetentionTimeUnit(ProcessRetentionTimeUnit.Years);

        var result = service.validate(version);

        assertTrue(result.versionProblems().contains(
                "Die Aufbewahrungsfrist überschreitet die zulässige Höchstdauer von 100 Jahren."));
    }

    @Test
    void reportsInvalidCaseNumberTemplatesAndRejectsPublication() throws ResponseException {
        var repository = mock(ProcessVersionRepository.class);
        var service = new ProcessVersionService(repository,
                processRepository(new ProcessEntity().setId(12)), mock(ProcessNodeService.class),
                mock(ProcessNodeDefinitionService.class), new CaseNumberGeneratorService(mock(ProcessInstanceRepository.class)),
                mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));
        var draft = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Drafted)
                .setRetentionTimeValue(30).setRetentionTimeUnit(ProcessRetentionTimeUnit.Days)
                .setCaseNumberType(CaseNumberType.TEMPLATE).setCaseNumberTemplate("VG-%YYY-%I(4)");

        var versionProblems = service.validate(draft).versionProblems();
        var error = assertThrows(ResponseException.class, () -> service.updateStatus(draft, ProcessVersionStatus.Published));

        assertTrue(error.getTitle().contains("Unbekannter Platzhalter"));
        assertTrue(versionProblems.contains(error.getTitle()));
        assertEquals(ProcessVersionStatus.Drafted, draft.getStatus());
        verify(repository, never()).save(any(ProcessVersionEntity.class));
    }

    @Test
    void updateStatus_RequiresRetentionForPublication() throws ResponseException {
        var repository = mock(ProcessVersionRepository.class);
        when(repository.save(any(ProcessVersionEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var service = createService(repository);
        var draft = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Drafted);

        assertThrows(ResponseException.class, () -> service.updateStatus(draft, ProcessVersionStatus.Published));
        verify(repository, never()).save(any(ProcessVersionEntity.class));

        draft.setStatus(ProcessVersionStatus.Drafted)
                .setRetentionTimeValue(30)
                .setRetentionTimeUnit(ProcessRetentionTimeUnit.Days);
        var result = service.updateStatus(draft, ProcessVersionStatus.Published);

        assertEquals(ProcessVersionStatus.Published, result.getStatus());
        verify(repository).save(draft);
    }

    @Test
    void updateStatus_ChangesStatusOfVersionsThatAreNoLongerDrafts() throws ResponseException {
        var repository = mock(ProcessVersionRepository.class);
        when(repository.save(any(ProcessVersionEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var service = createService(repository);
        var version = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Published)
                .setRetentionTimeValue(30)
                .setRetentionTimeUnit(ProcessRetentionTimeUnit.Days);

        assertEquals(ProcessVersionStatus.Revoked, service.updateStatus(version, ProcessVersionStatus.Revoked).getStatus());
        assertEquals(ProcessVersionStatus.Published, service.updateStatus(version, ProcessVersionStatus.Published).getStatus());
    }

    @Test
    void publish_RecordsTheStatusChangeInTheAuditLog() throws ResponseException {
        var audit = mock(ScopedAuditService.class);
        var service = createService(savingRepository(), audit);
        var draft = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Drafted)
                .setRetentionTimeValue(30)
                .setRetentionTimeUnit(ProcessRetentionTimeUnit.Days);

        service.publish(draft, staffMember());

        var payload = ArgumentCaptor.forClass(AuditLogPayload.class);
        verify(audit).addAuditEntry(payload.capture());
        assertEquals("user-1", payload.getValue().getActorId());
        assertEquals("5", payload.getValue().getEntityRef());
        assertEquals(Map.of("status", Map.of("old", "Drafted", "new", "Published")), payload.getValue().getDiff());
        assertEquals("Die Prozessversion „5“ für den Prozess „12“ wurde von der Mitarbeiter:in „Erika Muster“ veröffentlicht.",
                payload.getValue().getMessage());
    }

    @Test
    void revoke_RecordsTheStatusChangeInTheAuditLog() throws ResponseException {
        var audit = mock(ScopedAuditService.class);
        var service = createService(savingRepository(), audit);
        var published = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Published)
                .setRetentionTimeValue(30)
                .setRetentionTimeUnit(ProcessRetentionTimeUnit.Days);

        service.revoke(published, staffMember());

        var payload = ArgumentCaptor.forClass(AuditLogPayload.class);
        verify(audit).addAuditEntry(payload.capture());
        assertEquals(Map.of("status", Map.of("old", "Published", "new", "Revoked")), payload.getValue().getDiff());
        assertEquals("Die Prozessversion „5“ für den Prozess „12“ wurde von der Mitarbeiter:in „Erika Muster“ zurückgezogen.",
                payload.getValue().getMessage());
    }

    @Test
    void publish_RecordsNothingWhenThePublicationFails() {
        var audit = mock(ScopedAuditService.class);
        var service = createService(savingRepository(), audit);
        var draftWithoutRetention = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Drafted);

        assertThrows(ResponseException.class, () -> service.publish(draftWithoutRetention, staffMember()));
        verify(audit, never()).addAuditEntry(any());
    }

    @ParameterizedTest
    @EnumSource(value = ProcessVersionStatus.class, names = {"Published", "Revoked"})
    void update_RejectsVersionsThatAreNoLongerDrafts(ProcessVersionStatus status) {
        var repository = mock(ProcessVersionRepository.class);
        var service = createService(repository);
        var existing = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(status)
                .setPublicTitle("Freigegeben")
                .setRetentionTimeValue(30)
                .setRetentionTimeUnit(ProcessRetentionTimeUnit.Days);
        var changed = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(status)
                .setPublicTitle("Geändert")
                .setRetentionTimeValue(2)
                .setRetentionTimeUnit(ProcessRetentionTimeUnit.Weeks);

        var exception = assertThrows(ResponseException.class,
                () -> service.performUpdate(ProcessVersionEntityId.of(12, 5), changed, existing));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals("Freigegeben", existing.getPublicTitle());
        assertEquals(30, existing.getRetentionTimeValue());
        verify(repository, never()).save(any(ProcessVersionEntity.class));
    }

    @Test
    void delete_RejectsPublishedVersion() {
        var repository = mock(ProcessVersionRepository.class);
        var service = createService(repository);
        var published = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Published);

        var exception = assertThrows(ResponseException.class, () -> service.performDelete(published));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        verify(repository, never()).delete(any(ProcessVersionEntity.class));
    }

    @ParameterizedTest
    @EnumSource(value = ProcessVersionStatus.class, names = {"Drafted", "Revoked"})
    void delete_AllowsVersionsThatAreNotPublished(ProcessVersionStatus status) throws ResponseException {
        var repository = mock(ProcessVersionRepository.class);
        var service = createService(repository);
        var version = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5).setStatus(status);

        service.performDelete(version);

        verify(repository).delete(version);
    }

    private static ProcessRepository processRepository(ProcessEntity process) {
        var repository = mock(ProcessRepository.class);
        when(repository.findById(process.getId())).thenReturn(Optional.of(process));
        return repository;
    }

    private static ProcessVersionService createService(ProcessVersionRepository repository) {
        return new ProcessVersionService(repository, mock(ProcessRepository.class), mock(ProcessNodeService.class),
                mock(ProcessNodeDefinitionService.class), mock(CaseNumberGeneratorService.class), mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));
    }

    private static ProcessVersionService createService(ProcessVersionRepository repository, ScopedAuditService audit) {
        var auditService = mock(AuditService.class);
        when(auditService.createScopedAuditService(ProcessVersionService.class, "Prozesse")).thenReturn(audit);
        when(audit.create()).thenAnswer(invocation -> AuditLogPayload.create(audit));
        return new ProcessVersionService(repository, mock(ProcessRepository.class), mock(ProcessNodeService.class),
                mock(ProcessNodeDefinitionService.class), mock(CaseNumberGeneratorService.class), mock(LegacyNoCodePublicationPolicy.class), auditService);
    }

    private static ProcessVersionRepository savingRepository() {
        var repository = mock(ProcessVersionRepository.class);
        when(repository.save(any(ProcessVersionEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        return repository;
    }

    private static UserEntity staffMember() {
        var user = mock(UserEntity.class);
        when(user.getId()).thenReturn("user-1");
        when(user.getFullName()).thenReturn("Erika Muster");
        return user;
    }

    @Test
    void createAndUpdate_AcceptInstanceDeadlinesWithinTheTaskDeadlineBounds() throws ResponseException {
        var repository = mock(ProcessVersionRepository.class);
        when(repository.save(any(ProcessVersionEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var service = new ProcessVersionService(repository, mock(ProcessRepository.class), mock(ProcessNodeService.class),
                mock(ProcessNodeDefinitionService.class), mock(CaseNumberGeneratorService.class), mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));
        var version = new ProcessVersionEntity().setProcessId(12).setStatus(ProcessVersionStatus.Drafted);

        assertEquals(1, service.create(version.setInstanceDeadlineDays(1)).getInstanceDeadlineDays());
        assertEquals(3652, service.create(version.setInstanceDeadlineDays(3652)).getInstanceDeadlineDays());
        assertThrows(ResponseException.class, () -> service.create(version.setInstanceDeadlineDays(0)));
        assertThrows(ResponseException.class, () -> service.create(version.setInstanceDeadlineDays(3653)));

        var id = ProcessVersionEntityId.of(12, 5);
        var existing = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Drafted).setInstanceDeadlineDays(14);
        assertThrows(ResponseException.class,
                () -> service.performUpdate(id, version.setInstanceDeadlineDays(-1), existing));
        assertEquals(14, existing.getInstanceDeadlineDays());
        service.performUpdate(id, version.setInstanceDeadlineDays(null), existing);
        assertNull(existing.getInstanceDeadlineDays());
    }

    @Test
    void update_FreezesTheInstanceDeadlineAfterPublication() throws ResponseException {
        var repository = mock(ProcessVersionRepository.class);
        when(repository.save(any(ProcessVersionEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var service = new ProcessVersionService(repository, mock(ProcessRepository.class), mock(ProcessNodeService.class),
                mock(ProcessNodeDefinitionService.class), mock(CaseNumberGeneratorService.class), mock(LegacyNoCodePublicationPolicy.class), mock(AuditService.class));
        var id = ProcessVersionEntityId.of(12, 5);
        var published = new ProcessVersionEntity().setProcessId(12).setProcessVersion(5)
                .setStatus(ProcessVersionStatus.Published)
                .setRetentionTimeValue(30).setRetentionTimeUnit(ProcessRetentionTimeUnit.Days)
                .setInstanceDeadlineDays(30);

        for (var days : new Integer[]{14, null}) {
            var changed = new ProcessVersionEntity().setStatus(ProcessVersionStatus.Revoked)
                    .setRetentionTimeValue(30).setRetentionTimeUnit(ProcessRetentionTimeUnit.Days)
                    .setInstanceDeadlineDays(days);
            var failure = assertThrows(ResponseException.class, () -> service.performUpdate(id, changed, published));
            assertEquals(HttpStatus.CONFLICT, failure.getStatus());
            assertEquals(30, published.getInstanceDeadlineDays());
        }
    }
}
