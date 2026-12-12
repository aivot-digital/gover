package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.manual;

import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.models.*;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessTestClaimEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessTestClaimRepository;
import de.aivot.prosuna.backend.process.repositories.PublishedTriggerRepository;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceService;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.*;
import static de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider.PROCESS_DEFINITION_PUBLISH_TEST;
import static de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ManualTriggerServiceV1Test {
    private final JsonMapper previous = JsonMapperTestUtils.installMapper();
    private final PublishedTriggerRepository published = mock(PublishedTriggerRepository.class);
    private final ProcessTestClaimRepository claims = mock(ProcessTestClaimRepository.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final ProcessService processes = mock(ProcessService.class);
    private final ProcessNodeService nodes = mock(ProcessNodeService.class);
    private final ElementDerivationService derivation = mock(ElementDerivationService.class);
    private final FileUploadMultipartInputService uploads = mock(FileUploadMultipartInputService.class);
    private final ProcessInstanceService instances = mock(ProcessInstanceService.class);
    private final ScopedAuditService audit = mock(ScopedAuditService.class);
    private final ManualTriggerNodeV1 definition = new ManualTriggerNodeV1();
    private final UserEntity user = new UserEntity().setId("staff").setFullName("Kim");
    private final ProcessNodeEntity node = new ProcessNodeEntity().setId(3).setProcessId(12).setProcessVersion(2)
            .setProcessNodeDefinitionKey(definition.getKey()).setProcessNodeDefinitionVersion(1);
    private final ManualTriggerConfigV1 config = new ManualTriggerConfigV1();
    private final AuthoredElementValues inputs = new AuthoredElementValues();
    private ManualTriggerServiceV1 service;

    @BeforeEach
    void setUp() throws Exception {
        var audits = mock(AuditService.class);
        when(audits.createScopedAuditService(ManualTriggerServiceV1.class, "Vorgänge")).thenReturn(audit);
        when(audit.create()).thenAnswer(invocation -> AuditLogPayload.create(audit));
        service = new ManualTriggerServiceV1(definition, published, claims, permissions, processes, nodes, derivation,
                new ElementDataTransformService(), uploads, instances, audits);
        when(processes.retrieve(12)).thenReturn(Optional.of(new ProcessEntity().setInternalTitle("Auskunft").setPublishedVersion(2)));
        when(nodes.retrieve(3)).thenReturn(Optional.of(node));
        when(nodes.deriveConfiguration(node, definition, user, false))
                .thenReturn(new ProcessNodeService.ProcessConfigurationDetails<>(config, DerivedRuntimeElementData.empty()));
        when(instances.create(any())).thenAnswer(invocation -> {
            ProcessInstanceEntity instance = invocation.getArgument(0);
            assertEquals(ProcessInstanceStatus.Paused, instance.getStatus());
            assertTrue(instance.getInitialPayload().isEmpty());
            return instance.setId(42L);
        });
    }

    @AfterEach
    void restoreMapper() {
        JsonMapperTestUtils.restoreMapper(previous);
    }

    @Test
    void searchesWithinTheEffectiveScopeAndKeepsTheRepositoryOrder() {
        var page = PageRequest.of(1, 12, Sort.by("name"));
        service.available(user, page, "  Post ");
        verify(published).findAvailable(definition.getKey(), 1, definition.getName(), "staff", PROCESS_INSTANCE_TRIGGER,
                false, "Post", PageRequest.of(1, 12));
        when(permissions.hasSystemPermission("staff", PROCESS_INSTANCE_TRIGGER)).thenReturn(true);
        service.available(user, page, "   ");
        verify(published).findAvailable(definition.getKey(), 1, definition.getName(), "staff", PROCESS_INSTANCE_TRIGGER,
                true, "", PageRequest.of(1, 12));
    }

    @Test
    void startsWithoutInputsAndOnlyReturnsAnIdWithReadPermission() throws Exception {
        allowPublished(false);
        config.icon = "call";
        var view = service.view(user, 3, null);
        assertEquals("Auskunft", view.processName());
        assertEquals(2, view.processVersion());
        assertEquals("call", view.icon());
        when(permissions.hasProcessInstancePermission("staff", 42L, PROCESS_INSTANCE_READ)).thenReturn(true);
        assertEquals(42L, service.start(user, 3, null, inputs, null, null).instanceId());
        var instance = saved();
        assertNull(instance.getCreatedForTestClaimId());
        assertNull(instance.getAssignedUserId());
        assertEquals(Map.of("data", Map.of(), "unmapped", Map.of(), "startedByUserId", "staff", "startedByName", "Kim"),
                instance.getInitialPayload());
        verifyNoInteractions(uploads, derivation, claims);
        var entry = ArgumentCaptor.forClass(AuditLogPayload.class);
        verify(audit).addAuditEntry(entry.capture());
        assertEquals("staff", entry.getValue().getActorId());
        assertEquals("42", entry.getValue().getEntityRef());
    }

    @Test
    void globalStartPermissionDoesNotGrantInstanceRead() throws Exception {
        allowPublished(true);
        assertNull(service.start(user, 3, null, inputs, null, null).instanceId());
        saved();
        verify(permissions).hasProcessInstancePermission("staff", 42L, PROCESS_INSTANCE_READ);
    }

    @Test
    void rechecksAccessOnViewDeriveAndStart() throws Exception {
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseException.class, () -> service.view(user, 3, null)).getStatus());
        assertThrows(ResponseException.class, () -> service.derive(user, 3, null, inputs, null));
        assertThrows(ResponseException.class, () -> service.start(user, 3, null, inputs, null, null));
        verify(published, times(3)).isAvailable(definition.getKey(), 1, 3, "staff", PROCESS_INSTANCE_TRIGGER, false);
        verifyNoInteractions(processes, nodes, instances, audit, derivation);
    }

    @Test
    void testViewIdentifiesTheTestedVersionEvenWhenAnotherVersionIsPublished() throws Exception {
        node.setProcessVersion(5);
        when(claims.findByProcessIdAndProcessVersion(12, 5)).thenReturn(Optional.of(new ProcessTestClaimEntity().setId(7)));
        var view = service.view(user, 3, 7);
        assertEquals("Auskunft", view.processName());
        assertEquals(5, view.processVersion());
        verifyNoInteractions(published);
    }

    @Test
    void testUsesExactSessionAndProcessPermissionsIndependentlyOfProductionAccess() throws Exception {
        when(claims.findByProcessIdAndProcessVersion(12, 2)).thenReturn(Optional.of(new ProcessTestClaimEntity().setId(7)));
        service.start(user, 3, 7, inputs, null, null);
        assertEquals(7, saved().getCreatedForTestClaimId());
        verify(permissions).requireProcessPermission("staff", 12, PROCESS_DEFINITION_UPDATE);
        verify(permissions).requireProcessPermission("staff", 12, PROCESS_DEFINITION_PUBLISH_TEST);
        verifyNoInteractions(published);
    }

    @Test
    void expiredTestAndMissingTestPermissionNeverFallBackToPublished() throws Exception {
        when(claims.findByProcessIdAndProcessVersion(12, 2)).thenReturn(Optional.of(new ProcessTestClaimEntity().setId(8)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> service.start(user, 3, 7, inputs, null, null)).getStatus());
        doThrow(ResponseException.forbidden()).when(permissions).requireProcessPermission("staff", 12, PROCESS_DEFINITION_PUBLISH_TEST);
        assertThrows(ResponseException.class, () -> service.start(user, 3, 8, inputs, null, null));
        node.setProcessNodeDefinitionKey("different");
        assertThrows(ResponseException.class, () -> service.view(user, 3, 8));
        verifyNoInteractions(published, instances, audit);
    }

    @Test
    void validatesUsingStoredLayoutBeforeCreatingAndNeverAcceptsForeignAttachments() throws Exception {
        allowPublished(false);
        inputs.putLiteral("name", "Ada");
        assertThrows(ResponseException.class, () -> service.start(user, 3, null, inputs, null, null));
        config.uiDefinition = new GroupLayoutElement();
        assertSame(config.uiDefinition, service.view(user, 3, null).layout());
        var invalid = DerivedRuntimeElementData.empty();
        invalid.getElementStates().put("name", new ComputedElementState().setError("Pflichtangabe"));
        when(derivation.derive(any(ElementDerivationRequest.class))).thenReturn(invalid);
        assertSame(invalid, service.derive(user, 3, null, inputs, List.of("ALL")));
        assertThrows(ResponseException.class, () -> service.start(user, 3, null, inputs, null, null));
        var request = ArgumentCaptor.forClass(ElementDerivationRequest.class);
        verify(derivation, times(2)).derive(request.capture());
        assertSame(config.uiDefinition, request.getValue().element());
        assertFalse(request.getValue().derivationOptions().containsSkipErrors("name"));
        when(uploads.findReferencedAttachmentKeys(config.uiDefinition, inputs)).thenReturn(Set.of(UUID.randomUUID()));
        assertThrows(ResponseException.class, () -> service.start(user, 3, null, inputs, null, null));
        verifyNoInteractions(instances, audit);
    }

    @Test
    void rejectsMissingOrUnusableUploadsInRepeatedRowsBeforeCreatingAnInstance() throws Exception {
        allowPublished(false);
        config.uiDefinition = new GroupLayoutElement();
        var file = new FileUploadInputElementItem().setName("Anlage.pdf").setSize(1).setUri("blob:proof");
        var row = new EffectiveElementValues();
        row.put("proof", List.of(file));
        var values = DerivedRuntimeElementData.empty();
        values.getEffectiveValues().put("rows", List.of(new EffectiveReplicatingContainerLayoutElementValue().setValues(row)));
        when(derivation.derive(any(ElementDerivationRequest.class))).thenReturn(values);

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseException.class,
                () -> service.start(user, 3, null, inputs, null, null)).getStatus());
        file.setUri("unavailable");
        var files = new MultipartFile[]{new MockMultipartFile("files", new byte[]{1})};
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseException.class,
                () -> service.start(user, 3, null, inputs, files, List.of("unavailable"))).getStatus());
        verifyNoInteractions(instances, audit);
    }

    @Test
    void savesOnlyMappedDataAlongsideNormalizedEffectiveInputsAndServerActor() throws Exception {
        allowPublished(false);
        config.uiDefinition = new GroupLayoutElement();
        config.uiDefinition.setId("layout");
        var field = new TextInputElement();
        field.setId("subject");
        field.setDestinationKey("case.subject");
        config.uiDefinition.addChild(field);
        inputs.putLiteral("subject", "Anruf").putLiteral("startedByUserId", "other").putLiteral("proof", "blob:proof");
        var values = DerivedRuntimeElementData.empty();
        values.getEffectiveValues().put("proof", List.of(new FileUploadInputElementItem().setUri("blob:proof")));
        var normalized = inputs.clone().putLiteral("proof", "stored");
        var after = DerivedRuntimeElementData.empty();
        after.getEffectiveValues().put("subject", "Anruf");
        after.getEffectiveValues().put("proof", "stored");
        var files = new MultipartFile[]{new MockMultipartFile("files", new byte[]{1})};
        var uris = List.of("blob:proof");
        when(derivation.derive(any(ElementDerivationRequest.class))).thenReturn(values, after);
        when(uploads.normalizeInputs(config.uiDefinition, inputs, values.getElementStates(), files, uris, 42L, null, "staff"))
                .thenReturn(new FileUploadMultipartInputService.NormalizationResult(normalized, List.of()));

        service.start(user, 3, null, inputs, files, uris);
        var order = inOrder(uploads, instances);
        order.verify(uploads).validateFiles(files);
        order.verify(instances).create(any());
        order.verify(uploads).normalizeInputs(config.uiDefinition, inputs, values.getElementStates(), files, uris, 42L, null, "staff");
        var payload = saved().getInitialPayload();
        assertEquals(Map.of("case", Map.of("subject", "Anruf")), payload.get("data"));
        assertEquals(Map.of("subject", "Anruf", "proof", "stored"), payload.get("unmapped"));
        assertEquals("staff", payload.get("startedByUserId"));
    }

    @Test
    void persistenceFailureMarksTheInstanceFailedWithoutSuccessAudit() throws Exception {
        allowPublished(false);
        var cause = new IllegalArgumentException("internal");
        when(instances.save(any())).thenThrow(cause);
        var error = assertThrows(ResponseException.class, () -> service.start(user, 3, null, inputs, null, null));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, error.getStatus());
        assertSame(cause, error.getCause());
        assertNull(error.getDetails());
        verify(instances).update(eq(42L), argThat(instance -> instance.getStatus() == ProcessInstanceStatus.Failed));
        verifyNoInteractions(audit);
    }

    private void allowPublished(boolean system) {
        when(permissions.hasSystemPermission("staff", PROCESS_INSTANCE_TRIGGER)).thenReturn(system);
        when(published.isAvailable(definition.getKey(), 1, 3, "staff", PROCESS_INSTANCE_TRIGGER, system)).thenReturn(true);
    }

    private ProcessInstanceEntity saved() {
        var captured = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
        verify(instances).save(captured.capture());
        var instance = captured.getValue();
        assertEquals(ProcessInstanceStatus.Created, instance.getStatus());
        assertEquals(12, instance.getProcessId());
        assertEquals(2, instance.getInitialProcessVersion());
        assertEquals(3, instance.getInitialNodeId());
        return instance;
    }
}
