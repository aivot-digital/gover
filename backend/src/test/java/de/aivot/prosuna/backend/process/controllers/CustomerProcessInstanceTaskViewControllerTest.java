package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.communication.models.CommunicationMessage;
import static de.aivot.prosuna.backend.process.ProcessTaskExecutionTestSupport.passthrough;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.models.*;
import de.aivot.prosuna.backend.elements.enums.ValueFunctionType;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementOverrideFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.LinkButtonContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.ProcessAttachmentDisplayContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RichTextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.input.DynamicTextPolicy;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.identity.dtos.EmailIdentityConfirmationRequestDTO;
import de.aivot.prosuna.backend.identity.dtos.EmailIdentityRequestDTO;
import de.aivot.prosuna.backend.identity.dtos.IdentityProviderOptionResponseDTO;
import de.aivot.prosuna.backend.identity.dtos.IdentitySlotResponseDTO;
import de.aivot.prosuna.backend.identity.enums.IdentityProviderType;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityAuthenticationRedirect;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.identity.services.IdentitySlotService;
import de.aivot.prosuna.backend.identity.utils.IdentityCookieUtils;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.FormRequestActionNodeV1;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.services.PaymentTransactionService;
import de.aivot.prosuna.backend.plugins.form.v1.nodes.FormTriggerConfigV1;
import de.aivot.prosuna.backend.plugins.form.v1.nodes.FormTriggerNodeV1;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskConflict;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskInvalidated;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.models.*;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultInstanceCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskUpdated;
import de.aivot.prosuna.backend.process.models.ProcessNodeCustomerReceipt;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultCommunicationRequest;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssignedCustomer;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUICustomer;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.services.*;
import de.aivot.prosuna.backend.process.workers.ProcessNodeExecutionResultHandler;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.theme.entities.ThemeEntity;
import de.aivot.prosuna.backend.theme.services.ThemeService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.transaction.PlatformTransactionManager;

import de.aivot.prosuna.backend.process.services.ProcessTaskExecutionService;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static de.aivot.prosuna.backend.TestData.effective;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CustomerProcessInstanceTaskViewControllerTest {
    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = ProcessInstanceStatus.class, names = {"Locked", "Aborted"})
    void blockedInstanceHidesTheFormButPreservesCompletedReceipts(ProcessInstanceStatus status) throws ResponseException {
        var fixture = createFixture(new NoOpCustomerProcessNodeDefinition(), new AuthoredElementValues());
        fixture.instance().setStatus(status);
        fixture.task().setStatus(ProcessTaskStatus.AwaitingCustomer);
        var failure = assertThrows(ResponseException.class, () ->
                fixture.controller().retrieve(fixture.procAccess(), fixture.taskAccess(), null, null));
        assertEquals(HttpStatus.CONFLICT, failure.getStatus());
        assertTrue(ProcessTaskExecutionService.isInstanceBlocked(failure));
        fixture.task().setStatus(ProcessTaskStatus.Completed);
        var response = fixture.controller().retrieve(fixture.procAccess(), fixture.taskAccess(), null, null);
        assertEquals(List.of(), response.events());
    }

    @Test
    void retrieve_AllowsCompletedCustomerTask() throws ResponseException {
        var fixture = createFixture(
                new NoOpCustomerProcessNodeDefinition(),
                new AuthoredElementValues()
        );
        fixture.task().setStatus(ProcessTaskStatus.Completed);

        var response = fixture.controller().retrieve(
                fixture.procAccess(),
                fixture.taskAccess(),
                null,
                null
        );

        assertEquals("test.citizen-noop-completed-customer-task-view", response.layout().getId());
        var heading = response.layout().findChild("customer-task-receipt-heading", HeadlineContentElement.class).orElseThrow();
        assertEquals("Aufgabe abgeschlossen", heading.getContent());
        var receipt = response.layout().findChild("customer-task-receipt-content", RichTextContentElement.class).orElseThrow();
        assertEquals("Sie haben diese Aufgabe erfolgreich abgeschlossen.", receipt.getContent());
        assertEquals(List.of(), response.events());
        assertEquals(Map.of(), response.data());
        assertNull(response.existingIdentitySlot());
        assertNull(response.newIdentitySlot());
    }

    @Test
    void retrieveCompletedFormRequestUsesItsReceiptWithoutExposingSubmittedData() throws ResponseException {
        var provider = new FormRequestActionNodeV1(null, null, null, null, null, null);
        var fixture = createFixture(provider, new AuthoredElementValues(), new TestElementDerivationService(new EffectiveElementValues()),
                new ApplyingProcessNodeExecutionResultHandler(), passthrough(), new FormRequestActionNodeV1.NodeConfig());
        fixture.task().setStatus(ProcessTaskStatus.Completed);
        fixture.task().setProcessData(Map.of("private", "process data"));
        fixture.task().setRuntimeData(Map.of(ProcessNodeDefinition.CUSTOMER_TASK_VIEW_DATA_RUNTIME_KEY,
                Map.of("private", "submitted data")));

        var response = fixture.controller().retrieve(fixture.procAccess(), fixture.taskAccess(), null, null);

        var heading = response.layout().findChild("customer-task-receipt-heading", HeadlineContentElement.class).orElseThrow();
        assertEquals("Angaben übermittelt", heading.getContent());
        var confirmation = response.layout().findChild("customer-task-receipt-content", RichTextContentElement.class).orElseThrow();
        assertEquals("Die angeforderten Angaben wurden erfolgreich übermittelt.", confirmation.getContent());
        assertEquals(2, response.layout().getChildren().size());
        assertTrue(response.data().isEmpty());
        assertTrue(response.events().isEmpty());
        assertNull(response.existingIdentitySlot());
        assertNull(response.newIdentitySlot());
    }

    @Test
    void retrieve_NamesTheStoredUploadsOfTheTaskThatItsUploadFieldsMayRemove() throws ResponseException {
        var fixture = createFixture(new NoOpCustomerProcessNodeDefinition(), new AuthoredElementValues());
        var upload = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var internalStaffUpload = UUID.fromString("00000000-0000-0000-0000-000000000002");
        fixture.fileUploadMultipartInputService().removableAttachmentKeys = List.of(upload, internalStaffUpload);
        fixture.fileUploadMultipartInputService().ownUploadKeys = Set.of(upload);

        var response = fixture.controller().retrieve(fixture.procAccess(), fixture.taskAccess(), null, null);

        assertEquals(List.of(upload), response.removableAttachmentKeys());
        assertEquals(fixture.task().getId(), fixture.fileUploadMultipartInputService().removableAttachmentsTaskId);
    }

    @Test
    void retrieveShowsExpiredTaskWithoutCompletionMessageOrActions() throws ResponseException {
        var fixture = createFixture(new NoOpCustomerProcessNodeDefinition(), new AuthoredElementValues());
        fixture.task().setStatus(ProcessTaskStatus.DeadlineExceeded);

        var response = fixture.controller().retrieve(fixture.procAccess(), fixture.taskAccess(), null, null);

        var alert = response.layout().findChild("deadline-exceeded", AlertContentElement.class).orElseThrow();
        assertEquals("Frist überschritten", alert.getTitle());
        assertEquals("Die Bearbeitungsfrist ist abgelaufen. Eine Bearbeitung ist nicht mehr möglich.", alert.getText());
        assertEquals(AlertType.Error, alert.getAlertType());
        assertEquals(List.of(), response.events());
        assertNull(response.existingIdentitySlot());
        assertNull(response.newIdentitySlot());
    }

    @Test
    void retrieve_ReadsIdentitySessionFromCookie() throws Exception {
        var fixture = createFixture(
                new NoOpCustomerProcessNodeDefinition(),
                new AuthoredElementValues()
        );
        var mockMvc = MockMvcBuilders
                .standaloneSetup(fixture.controller())
                .build();

        mockMvc.perform(get(
                        "/api/public/processes/{procAccess}/tasks/{taskAccess}/",
                        fixture.procAccess(),
                        fixture.taskAccess()
                )
                .cookie(new Cookie("identity_session", "identity-session")))
                .andExpect(status().isOk());

        verify(fixture.customerTaskIdentityService()).resolveIdentityState(
                any(ProcessInstanceEntity.class),
                any(ProcessNodeEntity.class),
                any(ProcessNodeCustomerView.class),
                eq("identity-session")
        );
    }

    @Test
    void retrieve_ReturnsIdentityRequirementsAndHidesTaskContentUntilTheyAreReady() throws Exception {
        var fixture = createFixture(
                new NoOpCustomerProcessNodeDefinition(),
                new AuthoredElementValues()
        );
        var providerKey = UUID.randomUUID();
        var provider = new IdentityProviderOptionResponseDTO(
                providerKey,
                "BundID",
                null,
                IdentityProviderType.BundId,
                true,
                List.of()
        );
        var newIdentitySlot = identitySlotResponse("representative", false, null, false);
        var identityState = new CustomerTaskIdentityService.CustomerTaskIdentityState(
                new CustomerTaskIdentityService.ExistingIdentityState("applicant", "Antragstellende Person", false, provider),
                newIdentitySlot,
                null,
                false
        );
        when(fixture.customerTaskIdentityService().resolveIdentityState(any(), any(), any(), eq("identity-session")))
                .thenReturn(identityState);

        var response = fixture.controller().retrieve(
                fixture.procAccess(),
                fixture.taskAccess(),
                Map.of(),
                "identity-session"
        );

        assertNull(response.layout());
        assertNull(response.data());
        assertNull(response.events());
        assertNull(response.removableAttachmentKeys());
        assertSame(newIdentitySlot, response.newIdentitySlot());
        assertEquals("applicant", response.existingIdentitySlot().id());
        assertEquals("Antragstellende Person", response.existingIdentitySlot().title());
        assertEquals(providerKey, response.existingIdentitySlot().identityProvider().identityProviderKey());
        assertNull(response.existingIdentitySlot().identityProvider().identityProviderAssetKey());
    }

    @Test
    void setNewIdentityEmail_UsesTaskSlotAndSetsIdentityCookie() throws Exception {
        var slot = new IdentityConfigElementSlot()
                .setId("representative")
                .setAllowsMail(true);
        var fixture = createFixture(
                new NoOpCustomerProcessNodeDefinition(slot),
                new AuthoredElementValues()
        );
        var slotResponse = identitySlotResponse("representative", false, IdentityType.Email, true);
        when(fixture.customerTaskIdentityService().requireNewIdentitySlot(any(), any(), eq("representative")))
                .thenReturn(slot);
        when(fixture.identitySlotService().setEmailIdentity(
                slot,
                "representative",
                null,
                11,
                "person@example.test",
                "203.0.113.7"
        )).thenReturn(new IdentitySlotService.IdentitySlotMutationResult(slotResponse, "new-session"));
        var servletRequest = new MockHttpServletRequest();
        servletRequest.setRemoteAddr("203.0.113.7");
        // Anyone can claim another address in the header.
        servletRequest.addHeader("X-Forwarded-For", "198.51.100.1");
        var servletResponse = new MockHttpServletResponse();

        var result = fixture.controller().setNewIdentityEmail(
                fixture.procAccess(),
                fixture.taskAccess(),
                "representative",
                Map.of(),
                null,
                new EmailIdentityRequestDTO("person@example.test"),
                servletRequest,
                servletResponse
        );

        assertSame(slotResponse, result);
        assertEquals(1, servletResponse.getCookies().length);
        assertEquals("identity_session", servletResponse.getCookies()[0].getName());
        assertEquals("new-session", servletResponse.getCookies()[0].getValue());
    }

    @Test
    void confirmNewIdentityEmail_UsesTaskSlotAndReplacesIdentityCookie() throws Exception {
        var slot = new IdentityConfigElementSlot()
                .setId("representative")
                .setAllowsMail(true)
                .setRequiresMailConfirmation(true);
        var fixture = createFixture(
                new NoOpCustomerProcessNodeDefinition(slot),
                new AuthoredElementValues()
        );
        var slotResponse = identitySlotResponse("representative", false, IdentityType.Email, true);
        when(fixture.customerTaskIdentityService().requireNewIdentitySlot(any(), any(), eq("representative")))
                .thenReturn(slot);
        when(fixture.identitySlotService().confirmEmailIdentity(slot, "representative", "old-session", 11, "123456"))
                .thenReturn(new IdentitySlotService.IdentitySlotMutationResult(slotResponse, "new-session"));
        var servletResponse = new MockHttpServletResponse();

        var result = fixture.controller().confirmNewIdentityEmail(
                fixture.procAccess(),
                fixture.taskAccess(),
                "representative",
                Map.of(),
                "old-session",
                new EmailIdentityConfirmationRequestDTO("123456"),
                servletResponse
        );

        assertSame(slotResponse, result);
        assertEquals("new-session", servletResponse.getCookies()[0].getValue());
    }

    @Test
    void completionForwardsTheConfigurationUsedByTheCustomerEvent() throws Exception {
        var result = new ProcessNodeExecutionResultInstanceCompleted();
        var provider = new InlineCustomerTaskProcessNodeDefinition(null, result);
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var fixture = createFixture(provider, new AuthoredElementValues(), handler);

        fixture.controller().update(fixture.procAccess(), fixture.taskAccess(), "{}", null, null,
                "inline-submit", Map.of(), null, new MockHttpServletResponse());

        org.junit.jupiter.api.Assertions.assertNotNull(provider.configurationUsedForEvent);
        verify(handler).handleResult(any(), isNull(), same(provider), same(provider.configurationUsedForEvent),
                same(fixture.node()), any(), same(fixture.task()), isNull(), same(result));
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL, false", "inline-submit, true"}, nullValues = "NULL")
    void storesANewIdentityWithTheFirstActionButNotWithADraft(String event, boolean stored) throws Exception {
        var provider = new InlineCustomerTaskProcessNodeDefinition(null, new ProcessNodeExecutionResultTaskUpdated());
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var fixture = createFixture(provider, new AuthoredElementValues(), handler);
        var identity = new IdentityData(null, "representative", IdentityType.Email, null, null, null,
                "person@example.test", Map.of(), null, Map.of());
        when(fixture.customerTaskIdentityService().getNewIdentity(any())).thenReturn(identity);

        fixture.controller().update(fixture.procAccess(), fixture.taskAccess(), "{}", null, null,
                event, Map.of(), null, new MockHttpServletResponse());

        verify(handler, times(stored ? 1 : 0)).handleResultWithAdditionalIdentities(any(), any(), any(), any(), any(), any(), any(),
                any(), any(), eq(Map.of("representative", identity)));
        verify(handler, times(stored ? 0 : 1)).handleResult(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void invalidatedCustomerActionReportsTheConflictAndRecordsTheFailedAttempt() {
        var provider = new InlineCustomerTaskProcessNodeDefinition(null);
        var failure = new ProcessNodeExecutionExceptionTaskInvalidated("Ein Dokument wurde geändert.", "Datei geändert");
        provider.eventFailure = failure;
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var execution = passthrough();
        var fixture = createFixture(provider, new AuthoredElementValues(), new EffectiveElementValues(), handler, execution);

        var response = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.procAccess(), fixture.taskAccess(), "{}", null, null, "inline-submit",
                Map.of(), null, new MockHttpServletResponse()));

        assertEquals(HttpStatus.CONFLICT, response.getStatus());
        assertEquals(failure.getMessage(), response.getTitle());
        verify(execution).failInvalidatedTask(same(fixture.task()), any(), same(failure));
        verifyNoInteractions(handler);
    }

    @Test
    void updateReportsWhyTheProviderRejectsAnEvent() {
        var provider = new InlineCustomerTaskProcessNodeDefinition(null);
        provider.eventRejection = ResponseException.badRequest("Prüfen Sie die Angaben.");
        var fixture = createFixture(provider, new AuthoredElementValues());

        assertSame(provider.eventRejection, assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.procAccess(), fixture.taskAccess(), "{}", null, null, "inline-submit",
                Map.of(), null, new MockHttpServletResponse())));
    }

    @Test
    void updateSettlesTheUploadsWhenAnEventCompletesTheTask() throws Exception {
        for (var retiresReplacedFiles : List.of(false, true)) {
            var result = ProcessNodeExecutionResultTaskCompleted.of("done");
            var provider = new InlineCustomerTaskProcessNodeDefinition(null, result);
            provider.retiresReplacedFiles = retiresReplacedFiles;
            var fixture = createFixture(provider, new AuthoredElementValues(), mock(ProcessNodeExecutionResultHandler.class));

            fixture.controller().update(fixture.procAccess(), fixture.taskAccess(), "{}", null, null,
                    "inline-submit", Map.of(), null, new MockHttpServletResponse());

            assertEquals(retiresReplacedFiles ? List.of() : List.of(result), fixture.fileUploadMultipartInputService().settledResults);
        }
    }

    @Test
    void rejectedCustomerActionReportsOnlyThePublicMessageAndRetainsTheAssignment() {
        var provider = new InlineCustomerTaskProcessNodeDefinition(null);
        var failure = new ProcessNodeExecutionExceptionTaskConflict("Die Aktion konnte nicht ausgeführt werden.", "Die Versandkonfiguration ist fehlerhaft.");
        provider.eventFailure = failure;
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var execution = passthrough();
        var fixture = createFixture(provider, new AuthoredElementValues(), new EffectiveElementValues(), handler, execution);

        var response = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.procAccess(), fixture.taskAccess(), "{}", null, null, "inline-submit",
                Map.of(), null, new MockHttpServletResponse()));

        assertEquals(HttpStatus.CONFLICT, response.getStatus());
        assertEquals(failure.getMessage(), response.getTitle());
        assertNull(response.getDetails());
        assertEquals(ProcessTaskStatus.AwaitingCustomer, fixture.task().getStatus());
        verify(execution, never()).failInvalidatedTask(any(), any(), any());
        verifyNoInteractions(handler);
    }

    @Test
    void handoffRespondsWithCompletionForThePreviousRecipient() throws Exception {
        var assignment = ProcessNodeExecutionResultTaskAssignedCustomer.handOffTo(
                new ProcessNodeExecutionResultCommunicationRequest("next", new CommunicationMessage.Builder()
                        .subject("Aufgabe bearbeiten").body("Bitte prüfen").markdownBody("Bitte prüfen").build()), "Aufgabe öffnen",
                new ProcessNodeCustomerReceipt("Prüfung erfasst", "Ihre Prüfung wurde gespeichert."));
        var provider = new InlineCustomerTaskProcessNodeDefinition(null, assignment);
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var fixture = createFixture(provider, new AuthoredElementValues(), handler);

        var response = fixture.controller().update(fixture.procAccess(), fixture.taskAccess(), "{}", null, null,
                "inline-submit", Map.of(), "previous-session", new MockHttpServletResponse());

        assertTrue(response.handoffReceipt());
        var heading = response.layout().findChild("customer-task-receipt-heading", HeadlineContentElement.class).orElseThrow();
        assertEquals("Prüfung erfasst", heading.getContent());
        var notice = response.layout().findChild("customer-task-receipt-content", RichTextContentElement.class).orElseThrow();
        assertEquals("Ihre Prüfung wurde gespeichert.", notice.getContent());
        assertTrue(response.events().isEmpty());
        assertTrue(response.data().isEmpty());
        assertNull(response.existingIdentitySlot());
        verify(fixture.customerTaskIdentityService()).clearTaskIdentitySession("previous-session", fixture.node());
        verify(handler).handleResult(any(), isNull(), same(provider), same(provider.configurationUsedForEvent),
                same(fixture.node()), any(), same(fixture.task()), isNull(), same(assignment));
    }

    @ParameterizedTest
    @CsvSource(value = {
            // A task that invites a new identity has no assigned identity before the first action.
            "NULL, representative",
            "applicant, applicant"
    }, nullValues = "NULL")
    void update_PassesNewIdentityToCompletionHandlerAndClearsTaskIdentitySession(
            String assignedIdentityId,
            String expectedLoggedIdentityId
    ) throws Exception {
        var completionResult = new ProcessNodeExecutionResultInstanceCompleted();
        var provider = new InlineCustomerTaskProcessNodeDefinition(null, completionResult);
        var resultHandler = mock(ProcessNodeExecutionResultHandler.class);
        var fixture = createFixture(provider, new AuthoredElementValues(), resultHandler);
        var identity = new IdentityData(
                "identity-session",
                "representative",
                IdentityType.Email,
                null,
                null,
                null,
                "person@example.test",
                Map.of(),
                null,
                Map.of()
        );
        var identityState = new CustomerTaskIdentityService.CustomerTaskIdentityState(
                null,
                identitySlotResponse(identity.identityId(), false, IdentityType.Email, true),
                identity,
                true
        );
        when(fixture.customerTaskIdentityService().requireAuthenticatedIdentity(any(), any(), any(), eq("identity-session")))
                .thenReturn(identityState);
        when(fixture.customerTaskIdentityService().isCompletingResult(completionResult)).thenReturn(true);
        when(fixture.customerTaskIdentityService().getNewIdentity(identityState)).thenReturn(identity);
        when(fixture.customerTaskIdentityService().clearTaskIdentitySession("identity-session", fixture.node()))
                .thenReturn(false);
        fixture.task().setAssignedCustomerIdentityId(assignedIdentityId);
        var servletResponse = new MockHttpServletResponse();

        var response = fixture.controller().update(
                fixture.procAccess(),
                fixture.taskAccess(),
                "{}",
                null,
                null,
                "inline-submit",
                Map.of(),
                "identity-session",
                servletResponse
        );

        var loggerCaptor = ArgumentCaptor.forClass(ProcessNodeExecutionLogger.class);
        verify(resultHandler).handleResultWithAdditionalIdentities(
                loggerCaptor.capture(),
                eq(null),
                same(provider),
                same(provider.configurationUsedForEvent),
                same(fixture.node()),
                any(ProcessInstanceEntity.class),
                same(fixture.task()),
                eq(null),
                same(completionResult),
                eq(Map.of(identity.identityId(), identity))
        );
        // The history names the identity assigned to the task, otherwise the newly authenticated identity, but never the
        // secret session ID of the browser.
        assertEquals(expectedLoggedIdentityId, ((NoOpProcessNodeExecutionLogger) loggerCaptor.getValue()).identityId);
        verify(fixture.customerTaskIdentityService()).clearTaskIdentitySession(
                "identity-session",
                fixture.node()
        );
        assertEquals(0, servletResponse.getCookies()[0].getMaxAge());
        assertEquals("test.citizen-inline-event-completed-customer-task-view", response.layout().getId());
        assertEquals(List.of(), response.events());
        assertEquals(Map.of(), response.data());
        assertNull(response.existingIdentitySlot());
        assertNull(response.newIdentitySlot());
    }

    @Test
    void update_DoesNotInvokeCustomerEventWhenRequiredIdentityIsMissing() throws ResponseException {
        var provider = new InlineCustomerTaskProcessNodeDefinition("");
        var fixture = createFixture(provider, new AuthoredElementValues());
        doThrow(ResponseException.unauthorized())
                .when(fixture.customerTaskIdentityService())
                .requireAuthenticatedIdentity(any(), any(), any(), any());

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.procAccess(),
                fixture.taskAccess(),
                "{}",
                null,
                null,
                "inline-submit",
                Map.of(),
                "identity-session",
                new MockHttpServletResponse()
        ));

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus());
        assertNull(provider.eventInvokedWith);
    }

    @Test
    void startRequiredIdentityAuthentication_RedirectsToResolvedProviderLogin() throws Exception {
        var fixture = createFixture(
                new NoOpCustomerProcessNodeDefinition(),
                new AuthoredElementValues()
        );
        var providerLogin = URI.create("https://identity.example.test/authorize");
        when(fixture.customerTaskIdentityService().createAuthenticationRedirect(
                any(),
                any(),
                any(),
                eq("identity-session"),
                eq("https://prosuna.example.test/process/instance/tasks/task")
        )).thenReturn(new IdentityAuthenticationRedirect(
                providerLogin,
                "flow-binding-secret",
                "/api/public/identity/provider/callback/entity/"
        ));
        var response = new MockHttpServletResponse();

        fixture.controller().startRequiredIdentityAuthentication(
                fixture.procAccess(),
                fixture.taskAccess(),
                "https://prosuna.example.test/process/instance/tasks/task",
                Map.of(),
                "identity-session",
                response
        );

        assertEquals(302, response.getStatus());
        assertEquals(providerLogin.toString(), response.getRedirectedUrl());
        var flowBindingCookie = response.getCookie(IdentityCookieUtils.IDENTITY_FLOW_COOKIE_NAME);
        assertNotNull(flowBindingCookie);
        assertEquals("flow-binding-secret", flowBindingCookie.getValue());
        assertEquals("/api/public/identity/provider/callback/entity/", flowBindingCookie.getPath());
        assertTrue(flowBindingCookie.isHttpOnly());
        assertTrue(flowBindingCookie.getSecure());
        assertEquals("Lax", flowBindingCookie.getAttribute("SameSite"));
    }

    @Test
    void startRequiredIdentityAuthentication_ReturnsToTaskPageAfterDeadlineExpiry() throws Exception {
        var origin = "https://prosuna.example.test/process/instance/tasks/task";
        var fixture = createFixture(new NoOpCustomerProcessNodeDefinition(), rejectingExecution(deadlineExceeded()));
        when(fixture.customerTaskIdentityService().resolveReturnOrigin(origin)).thenReturn(URI.create(origin));
        var response = new MockHttpServletResponse();

        fixture.controller().startRequiredIdentityAuthentication(
                fixture.procAccess(), fixture.taskAccess(), origin, Map.of(), "identity-session", response);

        assertEquals(302, response.getStatus());
        assertEquals(origin, response.getRedirectedUrl());
        verify(fixture.customerTaskIdentityService(), never()).createAuthenticationRedirect(any(), any(), any(), any(), any());
    }

    @Test
    void startNewIdentityProviderAuthentication_KeepsDeadlineRejectionForForeignOrigin() throws Exception {
        var origin = "https://attacker.example.test/";
        var fixture = createFixture(new NoOpCustomerProcessNodeDefinition(), rejectingExecution(deadlineExceeded()));
        when(fixture.customerTaskIdentityService().resolveReturnOrigin(origin))
                .thenThrow(ResponseException.badRequest("Der Referer-Header ist ungültig oder nicht erlaubt."));
        var response = new MockHttpServletResponse();

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().startNewIdentityProviderAuthentication(
                fixture.procAccess(), fixture.taskAccess(), "representative", UUID.randomUUID(), origin, Map.of(),
                "identity-session", response));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertTrue(ProcessTaskExecutionService.isTaskDeadlineExceeded(exception));
        assertNull(response.getRedirectedUrl());
    }

    @Test
    void startRequiredIdentityAuthentication_KeepsOtherRejections() throws Exception {
        var origin = "https://prosuna.example.test/process/instance/tasks/task";
        var rejection = ResponseException.conflict("Diese Aufgabe kann derzeit nicht bearbeitet werden.");
        var fixture = createFixture(new NoOpCustomerProcessNodeDefinition(), rejectingExecution(rejection));
        var response = new MockHttpServletResponse();

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().startRequiredIdentityAuthentication(
                fixture.procAccess(), fixture.taskAccess(), origin, Map.of(), "identity-session", response));

        assertSame(rejection, exception);
        assertNull(response.getRedirectedUrl());
        verify(fixture.customerTaskIdentityService(), never()).resolveReturnOrigin(any());
    }

    private static ResponseException deadlineExceeded() {
        return ResponseException.conflictWithDetails(
                "Die Bearbeitungsfrist dieser Aufgabe ist abgelaufen. Eine Bearbeitung ist nicht mehr möglich.",
                Map.of("reason", ProcessTaskExecutionService.TASK_DEADLINE_EXCEEDED_REASON));
    }

    private static ProcessTaskExecutionService rejectingExecution(ResponseException rejection) throws ResponseException {
        var execution = mock(ProcessTaskExecutionService.class);
        when(execution.execute(any(), any(), any(), any())).thenThrow(rejection);
        return execution;
    }

    @Test
    void derive_ValidatesRequiredIdentityBeforeDerivingElements() throws ResponseException {
        var fixture = createFixture(
                new NoOpCustomerProcessNodeDefinition(),
                new AuthoredElementValues()
        );

        fixture.controller().derive(
                null,
                fixture.procAccess(),
                fixture.taskAccess(),
                new AuthoredElementValues(),
                List.of(),
                Map.of(),
                "identity-session"
        );

        verify(fixture.customerTaskIdentityService()).requireAuthenticatedIdentity(
                any(ProcessInstanceEntity.class),
                any(ProcessNodeEntity.class),
                any(ProcessNodeCustomerView.class),
                eq("identity-session")
        );
    }

    @Test
    void derive_TakesNonEditableInputValuesFromTheTaskViewData() throws ResponseException {
        var fixture = createFixture(
                new NoOpCustomerProcessNodeDefinition(),
                new AuthoredElementValues()
        );

        fixture.controller().derive(
                null,
                fixture.procAccess(),
                fixture.taskAccess(),
                new AuthoredElementValues().putLiteral("field", "forged"),
                List.of(),
                Map.of(),
                null
        );

        var options = fixture.elementDerivationService().requests.getFirst().derivationOptions();
        assertTrue(options.isIgnoreAuthoredValuesOfNonEditableInputs());
        assertEquals("persisted", options.getTrustedAuthoredValues().getLiteral("field"));
    }

    @Test
    void update_TakesNonEditableInputValuesFromTheTaskViewData() throws ResponseException {
        var fixture = createFixture(
                new NoOpCustomerProcessNodeDefinition(),
                new AuthoredElementValues().putLiteral("field", "forged")
        );

        fixture.controller().update(fixture.procAccess(), fixture.taskAccess(), "{}", null, null,
                null, Map.of(), null, new MockHttpServletResponse());

        var options = fixture.elementDerivationService().requests.getFirst().derivationOptions();
        assertTrue(options.isIgnoreAuthoredValuesOfNonEditableInputs());
        assertEquals("persisted", options.getTrustedAuthoredValues().getLiteral("field"));
    }

    @Test
    void derive_UsesCompletedCustomerTaskView() throws ResponseException {
        var fixture = createFixture(
                new NoOpCustomerProcessNodeDefinition(),
                new AuthoredElementValues()
        );
        fixture.task().setStatus(ProcessTaskStatus.Completed);

        fixture.controller().derive(
                null,
                fixture.procAccess(),
                fixture.taskAccess(),
                new AuthoredElementValues(),
                List.of(),
                Map.of(),
                null
        );

        var customerViewCaptor = ArgumentCaptor.forClass(ProcessNodeCustomerView.class);
        verify(fixture.customerTaskIdentityService()).requireAuthenticatedIdentity(
                any(ProcessInstanceEntity.class),
                any(ProcessNodeEntity.class),
                customerViewCaptor.capture(),
                eq(null)
        );
        assertEquals(
                "test.citizen-noop-completed-customer-task-view",
                customerViewCaptor.getValue().layout().getId()
        );
    }

    @Test
    void update_DerivesInputsWithTheProcessExecutionDataOfThePreview() throws ResponseException {
        var normalizedInputs = new AuthoredElementValues();
        normalizedInputs.putLiteral("field", "submitted");
        var provider = new InlineCustomerTaskProcessNodeDefinition(null);
        var fixture = createFixture(provider, normalizedInputs);
        fixture.processExecutionData().addProcessData("approvedAmount", "100");

        fixture.controller().derive(
                null,
                fixture.procAccess(),
                fixture.taskAccess(),
                new AuthoredElementValues(),
                List.of(),
                Map.of(),
                null
        );
        fixture.controller().update(
                fixture.procAccess(),
                fixture.taskAccess(),
                "{}",
                null,
                null,
                "inline-submit",
                Map.of(),
                null,
                new MockHttpServletResponse()
        );

        var requests = fixture.elementDerivationService().requests;
        assertEquals(3, requests.size());
        assertTrue(requests.stream().allMatch(request -> request.processExecutionData() == fixture.processExecutionData()));
    }

    @Test
    void update_PassesTemplateTagsTypedByTheCustomerAsText() throws ResponseException {
        var field = new RichTextInputElement();
        field.setId("field");
        // Element definitions can carry a dynamic text policy. The customer's answer must still never be evaluated as
        // a template, because the derivation sees the process data and the answer could copy it.
        field.setDynamicTextPolicy(new DynamicTextPolicy());
        var typed = "Mein Zugang: {{ $.secret }} {! $.secret !}";
        var provider = new InlineCustomerTaskProcessNodeDefinition(null, null, List.of(field));
        var fixture = createFixture(
                provider,
                new AuthoredElementValues().putLiteral("field", typed),
                new TestElementDerivationService()
        );
        fixture.processExecutionData().addProcessData("secret", "geheim");

        fixture.controller().update(
                fixture.procAccess(),
                fixture.taskAccess(),
                "{\"field\":{\"type\":\"Literal\",\"value\":\"" + typed + "\"}}",
                null,
                null,
                "inline-submit",
                Map.of(),
                null,
                new MockHttpServletResponse()
        );

        // Providers such as the form request store the derived values of the answer.
        assertEquals(typed, provider.derivedDataUsedForEvent.getEffectiveValues().get("field"));
    }

    @Test
    void update_GroupsUploadsByTheTrustedRowsIfReplacedFilesAreRetired() throws ResponseException {
        var provider = new InlineCustomerTaskProcessNodeDefinition(null);
        provider.retiresReplacedFiles = true;
        var fixture = createFixture(provider, new AuthoredElementValues().putLiteral("field", "normalized"));

        fixture.controller().update(fixture.procAccess(), fixture.taskAccess(), "{}", null, null, "inline-submit", Map.of(), null, new MockHttpServletResponse());

        assertTrue(fixture.fileUploadMultipartInputService().receivedTrustedData.containsKey("field"));
    }

    @Test
    void update_StoresUploadsWithTheElementStatesOfTheSubmittedInputs() throws ResponseException {
        var normalizedInputs = new AuthoredElementValues();
        normalizedInputs.putLiteral("field", "normalized");
        var provider = new InlineCustomerTaskProcessNodeDefinition(null);
        var fixture = createFixture(provider, normalizedInputs);

        fixture.controller().update(
                fixture.procAccess(),
                fixture.taskAccess(),
                "{\"field\":{\"type\":\"Literal\",\"value\":\"submitted\"}}",
                null,
                null,
                "inline-submit",
                Map.of(),
                null,
                new MockHttpServletResponse()
        );

        var requests = fixture.elementDerivationService().requests;
        assertEquals(2, requests.size());
        // The submitted inputs are derived first, so only upload fields whose value the derivation takes store files.
        assertEquals("submitted", requests.get(0).authoredElementValues().getLiteral("field"));
        assertEquals("submitted", fixture.fileUploadMultipartInputService().receivedInputs.getLiteral("field"));
        assertSame(fixture.elementDerivationService().elementStates, fixture.fileUploadMultipartInputService().receivedElementStates);
        assertNull(fixture.fileUploadMultipartInputService().receivedTrustedData);
        // Uploaded files pass the file type, virus and size checks before they are stored.
        assertTrue(fixture.fileUploadMultipartInputService().storedValidatedFiles);
        // The provider receives the derivation of the inputs that reference the stored attachments.
        assertSame(normalizedInputs, requests.get(1).authoredElementValues());
        assertTrue(requests.stream().allMatch(request -> request.derivationOptions().isIgnoreAuthoredValuesOfNonEditableInputs()));
    }

    @Test
    void update_AutoSavePersistsNormalizedInputsAndReturnsMergedCustomerTaskViewData() throws ResponseException {
        var procAccess = UUID.randomUUID().toString();
        var taskAccess = UUID.randomUUID().toString();
        var now = Instant.now();

        var instance = new ProcessInstanceEntity(
                42L,
                null,
                procAccess,
                7,
                1,
                ProcessInstanceStatus.Running,
                null,
                null,
                List.of(),
                new IdentityDataMap(),
                now,
                now,
                null,
                null,
                Map.of(),
                11,
                null,
                null
        );

        var task = new ProcessInstanceTaskEntity(
                9L,
                taskAccess,
                instance.getId(),
                instance.getProcessId(),
                1,
                11,
                null,
                null,
                null,
                ProcessTaskStatus.AwaitingCustomer,
                null,
                now,
                now,
                null,
                null,
                Map.of("keep", "value"),
                Map.of("existing", "node-data"),
                Map.of("processField", "process-value"),
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                null
        );

        var provider = new AutoSaveCustomerProcessNodeDefinition();
        var node = new ProcessNodeEntity()
                .setId(11)
                .setProcessId(instance.getProcessId())
                .setProcessVersion(1)
                .setName("Citizen node")
                .setDataKey("citizenNode")
                .setProcessNodeDefinitionKey(provider.getKey())
                .setProcessNodeDefinitionVersion(provider.getMajorVersion())
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());

        var normalizedInputs = new AuthoredElementValues();
        normalizedInputs.putLiteral("field", "normalized");
        normalizedInputs.putLiteral("extra", "saved");

        var customerTaskIdentityService = mockCustomerTaskIdentityService();
        var controller = new CustomerProcessInstanceTaskViewController(
                new TestProcessInstanceService(instance),
                new TestProcessInstanceTaskService(task),
                new ProcessNodeDefinitionService(List.of(provider)),
                new TestProcessNodeService(node),
                new ApplyingProcessNodeExecutionResultHandler(),
                new TestProcessNodeExecutionLoggerFactory(),
                new TestElementDerivationService(effective("field", "normalized", "extra", "saved")),
                new TestTaskViewMultipartInputService(normalizedInputs),
                mock(ProcessDataService.class),
                mock(ProcessService.class),
                mock(VDepartmentShadowedService.class),
                mock(PaymentTransactionService.class),
                mock(PdfService.class),
                mock(ProsunaConfig.class),
                mock(ThemeService.class),
                customerTaskIdentityService,
                mock(IdentitySlotService.class),
                passthrough(),
                mock(ProcessInstanceAttachmentService.class),
                mock(StorageService.class)
        );

        var response = controller.update(
                procAccess,
                taskAccess,
                "{\"field\":{\"type\":\"Literal\",\"value\":\"submitted\"}}",
                null,
                null,
                null,
                null,
                null,
                new MockHttpServletResponse()
        );

        assertEquals("initial", response.data().getLiteral("defaultField"));
        assertEquals("normalized", response.data().getLiteral("field"));
        assertEquals("saved", response.data().getLiteral("extra"));
        assertEquals(List.of(new TaskViewEvent("Submit", "submit")), response.events());
        assertEquals("value", task.getRuntimeData().get("keep"));
        assertEquals(3, provider.taskViewInvocationCount);
    }

    @Test
    void update_ReturnsNormalizedInputs_WhenCustomerUpdateIsNoOp() throws ResponseException {
        var procAccess = UUID.randomUUID().toString();
        var taskAccess = UUID.randomUUID().toString();

        var instance = new ProcessInstanceEntity(
                42L,
                null,
                procAccess,
                7,
                1,
                ProcessInstanceStatus.Running,
                null,
                null,
                List.of(),
                new IdentityDataMap(),
                Instant.now(),
                Instant.now(),
                null,
                null,
                Map.of(),
                11,
                null,
                null
        );

        var task = new ProcessInstanceTaskEntity(
                9L,
                taskAccess,
                instance.getId(),
                instance.getProcessId(),
                1,
                11,
                null,
                null,
                null,
                ProcessTaskStatus.AwaitingCustomer,
                null,
                Instant.now(),
                Instant.now(),
                null,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                null
        );

        var provider = new NoOpCustomerProcessNodeDefinition();
        var node = new ProcessNodeEntity()
                .setId(11)
                .setProcessId(instance.getProcessId())
                .setProcessVersion(1)
                .setName("Citizen node")
                .setDataKey("citizenNode")
                .setProcessNodeDefinitionKey(provider.getKey())
                .setProcessNodeDefinitionVersion(provider.getMajorVersion())
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());

        var normalizedInputs = new AuthoredElementValues();
        normalizedInputs.putLiteral("field", "normalized");
        normalizedInputs.putLiteral("attachment", "process-instance-attachment:abc");

        var controller = new CustomerProcessInstanceTaskViewController(
                new TestProcessInstanceService(instance),
                new TestProcessInstanceTaskService(task),
                new ProcessNodeDefinitionService(List.of(provider)),
                new TestProcessNodeService(node),
                new FailingProcessNodeExecutionResultHandler(),
                new TestProcessNodeExecutionLoggerFactory(),
                new TestElementDerivationService(effective("field", "normalized", "attachment", "process-instance-attachment:abc")),
                new TestTaskViewMultipartInputService(normalizedInputs),
                mock(ProcessDataService.class),
                mock(ProcessService.class),
                mock(VDepartmentShadowedService.class),
                mock(PaymentTransactionService.class),
                mock(PdfService.class),
                mock(ProsunaConfig.class),
                mock(ThemeService.class),
                mockCustomerTaskIdentityService(),
                mock(IdentitySlotService.class),
                passthrough(),
                mock(ProcessInstanceAttachmentService.class),
                mock(StorageService.class)
        );

        var response = controller.update(
                procAccess,
                taskAccess,
                "{\"field\":{\"type\":\"Literal\",\"value\":\"submitted\"}}",
                null,
                null,
                "submit",
                null,
                null,
                new MockHttpServletResponse()
        );

        assertNotNull(response.data());
        assertEquals(normalizedInputs, response.data());
        assertEquals("customer-root", response.layout().getId());
        assertEquals(List.of(new TaskViewEvent("Submit", "submit")), response.events());
        assertEquals(2, provider.taskViewInvocationCount);
    }

    @Test
    void calculationFailureInCustomerTaskIsSafeDuringEditingAndSubmission() throws ResponseException {
        var field = new RichTextInputElement();
        field.setId("amount");
        field.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode));
        var provider = new InlineCustomerTaskProcessNodeDefinition(null, null, List.of(field));
        var fixture = createFixture(provider, new AuthoredElementValues(), new TestElementDerivationService());

        var preview = fixture.controller().derive(null, fixture.procAccess(), fixture.taskAccess(),
                new AuthoredElementValues(), List.of(), Map.of(), null);
        var failure = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.procAccess(), fixture.taskAccess(), "{}", null, null, "inline-submit",
                Map.of(), null, new MockHttpServletResponse()));

        var error = "Bei der Berechnung dieses Feldes ist ein Fehler aufgetreten.";
        assertEquals(error, preview.getElementStates().get("amount").getError());
        assertEquals(HttpStatus.BAD_REQUEST, failure.getStatus());
        assertTrue(failure.getMessage().contains("verantwortliche Stelle"));
        assertEquals(error, ((DerivedRuntimeElementData) failure.getDetails()).getElementStates().get("amount").getError());
        assertNull(provider.eventInvokedWith);
    }

    @Test
    void deriveAndUpdate_LetTheProviderLockElementsDependingOnTheInputs() throws Exception {
        var provider = new InlineCustomerTaskProcessNodeDefinition(null);
        provider.locksInputs = true;
        var fixture = createFixture(provider, new AuthoredElementValues().putLiteral("field", ""));

        fixture.controller().derive(null, fixture.procAccess(), fixture.taskAccess(),
                new AuthoredElementValues().putLiteral("field", ""), List.of(), Map.of(), null);
        fixture.controller().update(fixture.procAccess(), fixture.taskAccess(), "{\"field\":{\"type\":\"Literal\",\"value\":\"\"}}",
                null, null, "inline-submit", null, null, new MockHttpServletResponse());

        assertEquals(List.of(Set.of("field"), Set.of("field"), Set.of("field")), fixture.elementDerivationService().requests.stream()
                .map(request -> request.derivationOptions().getLockedElementIds()).toList());
    }

    @Test
    void update_LetsTheProviderAcceptInvalidInputs() throws Exception {
        var provider = new InlineCustomerTaskProcessNodeDefinition(null);
        provider.acceptsInvalidInputs = true;
        var fixture = createFixture(provider, new AuthoredElementValues().putLiteral("field", ""), effective("field", ""),
                mock(ProcessNodeExecutionResultHandler.class));
        fixture.elementDerivationService().elementStates.put("field", new ComputedElementState().setError("Dieses Feld ist erforderlich."));

        fixture.controller().update(
                fixture.procAccess(),
                fixture.taskAccess(),
                "{}",
                null,
                null,
                "inline-submit",
                null,
                null,
                new MockHttpServletResponse()
        );

        assertEquals("inline-submit", provider.eventInvokedWith);
    }

    @Test
    void update_RejectsInvalidInputsWithHelpfulMessageAndFieldErrors() {
        var normalizedInputs = new AuthoredElementValues().putLiteral("field", "");
        var effectiveValues = effective("field", "");
        var provider = new InlineCustomerTaskProcessNodeDefinition(null);
        var resultHandler = mock(ProcessNodeExecutionResultHandler.class);
        var fixture = createFixture(provider, normalizedInputs, effectiveValues, resultHandler);
        var elementStates = fixture.elementDerivationService().elementStates;
        elementStates.put("field", new ComputedElementState().setError("Dieses Feld ist erforderlich."));

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.procAccess(),
                fixture.taskAccess(),
                "{}",
                null,
                null,
                "inline-submit",
                null,
                null,
                new MockHttpServletResponse()
        ));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("Bitte prüfen Sie Ihre Angaben und korrigieren Sie die angezeigten Fehler.", exception.getMessage());
        assertEquals(new DerivedRuntimeElementData(effectiveValues, elementStates), exception.getDetails());
        assertNull(provider.eventInvokedWith);
        verifyNoInteractions(resultHandler);
        assertNull(fixture.fileUploadMultipartInputService().receivedElementStates);
    }

    @Test
    void update_WithInlineCustomerTaskEventIsAccepted() throws ResponseException {
        var normalizedInputs = new AuthoredElementValues();
        normalizedInputs.putLiteral("field", "normalized");

        var provider = new InlineCustomerTaskProcessNodeDefinition(null);
        var fixture = createFixture(provider, normalizedInputs, effective("field", "normalized"));

        var response = fixture.controller().update(
                fixture.procAccess(),
                fixture.taskAccess(),
                "{\"field\":{\"type\":\"Literal\",\"value\":\"submitted\"}}",
                null,
                null,
                "inline-submit",
                null,
                null,
                new MockHttpServletResponse()
        );

        assertEquals("inline-submit", provider.eventInvokedWith);
        assertEquals("inline-submit", fixture.task().getRuntimeData().get("event"));
        assertEquals("normalized", response.data().getLiteral("field"));
    }

    @Test
    void update_RejectsCompletedCustomerTask() {
        var provider = new InlineCustomerTaskProcessNodeDefinition(null);
        var fixture = createFixture(provider, new AuthoredElementValues());
        fixture.task().setStatus(ProcessTaskStatus.Completed);

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.procAccess(),
                fixture.taskAccess(),
                "{}",
                null,
                null,
                "inline-submit",
                null,
                null,
                new MockHttpServletResponse()
        ));

        assertEquals(HttpStatus.FORBIDDEN, exception.getStatus());
        assertNull(provider.eventInvokedWith);
    }

    @Test
    void update_WithHrefLinkButtonCustomerTaskEventIsRejected() {
        var normalizedInputs = new AuthoredElementValues();
        normalizedInputs.putLiteral("field", "normalized");

        var provider = new InlineCustomerTaskProcessNodeDefinition("https://example.org");
        var fixture = createFixture(provider, normalizedInputs, effective("field", "normalized"));

        var ex = assertThrows(
                ResponseException.class,
                () -> fixture.controller().update(
                        fixture.procAccess(),
                        fixture.taskAccess(),
                        "{\"field\":{\"type\":\"Literal\",\"value\":\"submitted\"}}",
                        null,
                        null,
                        "inline-submit",
                        null,
                        null,
                        new MockHttpServletResponse()
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertNull(provider.eventInvokedWith);
    }

    @ParameterizedTest
    @CsvSource({"Running,AwaitingPayment", "Locked,AwaitingPayment", "Aborted,Aborted", "Running,DeadlineExceeded",
            "Completed,DeadlineExceeded", "Locked,Restarted", "Aborted,Restarted"})
    void getPaymentConfirmation_ReturnsPdfForPaidTask(ProcessInstanceStatus status, ProcessTaskStatus taskStatus) throws Exception {
        var logoKey = UUID.randomUUID();
        var fixture = createPaymentConfirmationFixture(Map.of(
                PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1"
        ));
        fixture.instance().setStatus(status);
        fixture.task().setStatus(taskStatus);
        var transaction = paymentTransaction(XBezahldienstStatus.PAYED, expectedPaymentRedirectUrl(fixture));
        var process = processEntity();
        var department = new VDepartmentShadowedEntity()
                .setId(process.getDepartmentId())
                .setThemeId(5);
        var theme = new ThemeEntity()
                .setId(5)
                .setLogoKey(logoKey);
        var pdfBytes = "pdf".getBytes();

        when(fixture.paymentTransactionService().retrieve("tx-1"))
                .thenReturn(Optional.of(transaction));
        when(fixture.processService().retrieve(process.getId()))
                .thenReturn(Optional.of(process));
        when(fixture.vDepartmentShadowedService().retrieve(process.getDepartmentId()))
                .thenReturn(Optional.of(department));
        when(fixture.themeService().resolveDepartmentTheme(process.getDepartmentId()))
                .thenReturn(theme);
        when(fixture.pdfService().generatePaymentConfirmation(
                same(transaction),
                eq("AZ-123"),
                eq(logoKey),
                same(department)
        )).thenReturn(pdfBytes);

        var response = new MockHttpServletResponse();
        fixture.controller().getPaymentConfirmation(fixture.procAccess(), fixture.taskAccess(), null, null, response);

        assertEquals("application/pdf", response.getContentType());
        assertArrayEquals(pdfBytes, response.getContentAsByteArray());
        assertNotNull(response.getHeader("Content-Disposition"));
        verify(fixture.customerTaskIdentityService()).requireAuthenticatedIdentity(
                any(ProcessInstanceEntity.class),
                any(ProcessNodeEntity.class),
                any(ProcessNodeCustomerView.class),
                eq(null)
        );
        verify(fixture.pdfService()).generatePaymentConfirmation(
                same(transaction),
                eq("AZ-123"),
                eq(logoKey),
                same(department)
        );
    }

    @ParameterizedTest
    @CsvSource({"Locked,AwaitingPayment", "Running,DeadlineExceeded", "Aborted,Restarted"})
    void formPaymentsUseTheOriginalFormReceiptAfterCheckingOwnership(ProcessInstanceStatus status,
                                                                    ProcessTaskStatus taskStatus) throws Exception {
        var provider = mock(FormTriggerNodeV1.class);
        when(provider.getKey()).thenReturn("form.form");
        when(provider.getMajorVersion()).thenReturn(1);
        when(provider.getNodeConfigurationClass()).thenReturn(FormTriggerConfigV1.class);
        when(provider.getCustomerTaskView(any())).thenReturn(new ProcessNodeCustomerView(
                new GroupLayoutElement(), List.of(), new AuthoredElementValues(), null));
        var config = new FormTriggerConfigV1();
        config.formSlug = "anmeldung";
        var fixture = createPaymentConfirmationFixture(
                Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1"), provider, config);
        fixture.instance().setStatus(status);
        fixture.task().setStatus(taskStatus);
        when(fixture.processService().retrieve(7)).thenReturn(Optional.of(processEntity()));
        when(fixture.paymentTransactionService().retrieve("tx-1")).thenReturn(
                Optional.of(paymentTransaction(XBezahldienstStatus.PAYED, "other")),
                Optional.of(paymentTransaction(XBezahldienstStatus.PAYED, expectedPaymentRedirectUrl(fixture))));

        var response = new MockHttpServletResponse();
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseException.class, () -> fixture.controller()
                .getPaymentConfirmation(fixture.procAccess(), fixture.taskAccess(), null, null, response)).getStatus());
        assertNull(response.getRedirectedUrl());
        fixture.controller().getPaymentConfirmation(fixture.procAccess(), fixture.taskAccess(), null, null, response);
        assertEquals("/api/public/form/antrag/anmeldung/submit/instance-access/task-access/payment-confirmation/",
                response.getRedirectedUrl());
        verifyNoInteractions(fixture.themeService(), fixture.vDepartmentShadowedService(), fixture.pdfService());
    }

    @Test
    void getPaymentConfirmation_OmitsLogoWhenDepartmentThemeHasNoLogo() throws Exception {
        var fixture = createPaymentConfirmationFixture(Map.of(
                PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1"
        ));
        var transaction = paymentTransaction(XBezahldienstStatus.PAYED, expectedPaymentRedirectUrl(fixture));
        var process = processEntity();
        var department = new VDepartmentShadowedEntity()
                .setId(process.getDepartmentId())
                .setThemeId(5);
        var pdfBytes = "pdf".getBytes();

        when(fixture.paymentTransactionService().retrieve("tx-1"))
                .thenReturn(Optional.of(transaction));
        when(fixture.processService().retrieve(process.getId()))
                .thenReturn(Optional.of(process));
        when(fixture.vDepartmentShadowedService().retrieve(process.getDepartmentId()))
                .thenReturn(Optional.of(department));
        when(fixture.themeService().resolveDepartmentTheme(process.getDepartmentId()))
                .thenReturn(new ThemeEntity().setId(5));
        when(fixture.pdfService().generatePaymentConfirmation(
                same(transaction),
                eq("AZ-123"),
                isNull(),
                same(department)
        )).thenReturn(pdfBytes);

        var response = new MockHttpServletResponse();
        fixture.controller().getPaymentConfirmation(fixture.procAccess(), fixture.taskAccess(), null, null, response);

        assertArrayEquals(pdfBytes, response.getContentAsByteArray());
        verify(fixture.pdfService()).generatePaymentConfirmation(
                same(transaction),
                eq("AZ-123"),
                isNull(),
                same(department)
        );
    }

    @Test
    void getPaymentConfirmation_ReturnsNotFoundWithoutTransactionRuntimeData() {
        var fixture = createPaymentConfirmationFixture(Map.of());
        var response = new MockHttpServletResponse();

        var ex = assertThrows(
                ResponseException.class,
                () -> fixture.controller().getPaymentConfirmation(fixture.procAccess(), fixture.taskAccess(), null, null, response)
        );

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
    }

    @Test
    void getPaymentConfirmation_ReturnsNotFoundBeforePaymentIsPaid() {
        var fixture = createPaymentConfirmationFixture(Map.of(
                PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1"
        ));
        when(fixture.paymentTransactionService().retrieve("tx-1"))
                .thenReturn(Optional.of(paymentTransaction(XBezahldienstStatus.INITIAL, expectedPaymentRedirectUrl(fixture))));

        var response = new MockHttpServletResponse();
        var ex = assertThrows(
                ResponseException.class,
                () -> fixture.controller().getPaymentConfirmation(fixture.procAccess(), fixture.taskAccess(), null, null, response)
        );

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
    }

    @Test
    void getPaymentConfirmation_ReturnsNotFoundWhenTransactionRedirectDoesNotMatchTask() {
        var fixture = createPaymentConfirmationFixture(Map.of(
                PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1"
        ));
        when(fixture.paymentTransactionService().retrieve("tx-1"))
                .thenReturn(Optional.of(paymentTransaction(XBezahldienstStatus.PAYED, "https://example.test/process/other/tasks/task")));

        var response = new MockHttpServletResponse();
        var ex = assertThrows(
                ResponseException.class,
                () -> fixture.controller().getPaymentConfirmation(fixture.procAccess(), fixture.taskAccess(), null, null, response)
        );

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
    }

    @Test
    void downloadAttachment_StreamsAnAttachmentThatAnUploadFieldOfTheTaskViewReferences() throws Exception {
        var fixture = createAttachmentDownloadFixture();
        var content = new ByteArrayInputStream("content".getBytes(StandardCharsets.UTF_8));
        when(fixture.storageService().getDocumentContent(3, "attachments/antrag.pdf")).thenReturn(content);

        var response = fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), REFERENCED_ATTACHMENT_KEY, true, null, "identity-session"
        );

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(MediaType.APPLICATION_PDF, response.getHeaders().getContentType());
        assertTrue(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION).startsWith("attachment"));
        assertSame(content, response.getBody().getInputStream());
        verify(fixture.customerTaskIdentityService()).requireAuthenticatedIdentity(
                any(), any(), any(), eq("identity-session")
        );
    }

    @Test
    void attachmentDisplayAllowsOnlyTheTaskProvidersSelectedAttachments() throws Exception {
        var display = new ProcessAttachmentDisplayContentElement().setTaskAttachments(List.of(
                new ProcessAttachmentDisplayContentElement.Attachment(REFERENCED_ATTACHMENT_KEY, "antrag.pdf")));
        display.setId("files");
        var layout = new GroupLayoutElement();
        layout.setId("customer-root");
        layout.addChild(display);
        var provider = new NoOpCustomerProcessNodeDefinition();
        provider.customerView = new ProcessNodeCustomerView(layout, List.of(), new AuthoredElementValues(), "signer");
        var fixture = createFixture(provider, new AuthoredElementValues());

        var otherKey = UUID.randomUUID();
        when(fixture.processInstanceAttachmentService().retrieve(REFERENCED_ATTACHMENT_KEY))
                .thenReturn(Optional.of(storedAttachment(REFERENCED_ATTACHMENT_KEY, 42L)));
        when(fixture.storageService().getDocumentContent(3, "attachments/antrag.pdf"))
                .thenReturn(new ByteArrayInputStream("content".getBytes(StandardCharsets.UTF_8)));

        var response = fixture.controller().downloadAttachment(fixture.procAccess(), fixture.taskAccess(),
                REFERENCED_ATTACHMENT_KEY, false, null, "identity-session");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION).startsWith("inline"));
        verify(fixture.customerTaskIdentityService()).requireAuthenticatedIdentity(any(), any(), same(provider.customerView), eq("identity-session"));

        var unavailable = assertThrows(ResponseException.class, () -> fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), otherKey, true, null, "identity-session"));
        assertEquals(HttpStatus.NOT_FOUND, unavailable.getStatus());
        verify(fixture.processInstanceAttachmentService(), never()).retrieve(otherKey);

        when(fixture.processInstanceAttachmentService().retrieve(REFERENCED_ATTACHMENT_KEY))
                .thenReturn(Optional.of(storedAttachment(REFERENCED_ATTACHMENT_KEY, 43L)));
        var crossCase = assertThrows(ResponseException.class, () -> fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), REFERENCED_ATTACHMENT_KEY, true, null, "identity-session"));
        assertEquals(HttpStatus.NOT_FOUND, crossCase.getStatus());
    }

    @Test
    void attachmentDisplayDoesNotAcceptTaskAttachmentReferencesFromAuthoredLayouts() throws Exception {
        var mapper = JsonMapperTestUtils.createMapper();
        var provided = new ProcessAttachmentDisplayContentElement().setAttachmentSetKey("case-files").setTaskAttachments(List.of(
                new ProcessAttachmentDisplayContentElement.Attachment(REFERENCED_ATTACHMENT_KEY, "antrag.pdf")));
        var json = mapper.writeValueAsString(provided);
        assertTrue(json.contains(REFERENCED_ATTACHMENT_KEY.toString()));
        var authored = mapper.readValue(json, ProcessAttachmentDisplayContentElement.class);
        assertEquals("case-files", authored.getAttachmentSetKey());
        assertNull(authored.getTaskAttachments());
    }

    @Test
    void downloadAttachment_RejectsAnAttachmentThatTheTaskViewDoesNotReference() throws Exception {
        var fixture = createAttachmentDownloadFixture();
        // E.g. an attachment of another task or a document of the instance that this task view does not show.
        var otherAttachmentKey = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
        when(fixture.processInstanceAttachmentService().retrieve(otherAttachmentKey))
                .thenReturn(Optional.of(storedAttachment(otherAttachmentKey, 42L)));

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), otherAttachmentKey, true, null, null
        ));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
        verifyNoInteractions(fixture.storageService());
    }

    @Test
    void downloadAttachment_RejectsAReferencedAttachmentOfAnotherInstance() throws ResponseException {
        var fixture = createAttachmentDownloadFixture();
        when(fixture.processInstanceAttachmentService().retrieve(REFERENCED_ATTACHMENT_KEY))
                .thenReturn(Optional.of(storedAttachment(REFERENCED_ATTACHMENT_KEY, 43L)));

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), REFERENCED_ATTACHMENT_KEY, true, null, null
        ));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
        verifyNoInteractions(fixture.storageService());
    }

    @Test
    void downloadAttachment_RejectsAnAttachmentFlaggedAsRemoved() throws ResponseException {
        var fixture = createAttachmentDownloadFixture();
        when(fixture.processInstanceAttachmentService().retrieve(REFERENCED_ATTACHMENT_KEY))
                .thenReturn(Optional.of(storedAttachment(REFERENCED_ATTACHMENT_KEY, 42L).setRemovedAt(Instant.now())));

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), REFERENCED_ATTACHMENT_KEY, true, null, null
        ));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
        verifyNoInteractions(fixture.storageService());
    }

    @Test
    void downloadAttachment_RequiresTheIdentitiesOfTheTaskView() throws ResponseException {
        var fixture = createAttachmentDownloadFixture();
        doThrow(ResponseException.unauthorized())
                .when(fixture.customerTaskIdentityService())
                .requireAuthenticatedIdentity(any(), any(), any(), any());

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), REFERENCED_ATTACHMENT_KEY, true, null, null
        ));

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus());
        verifyNoInteractions(fixture.processInstanceAttachmentService(), fixture.storageService());
    }

    @Test
    void attachmentDownloadRequiresTheAssignedIdentityWhenTheProviderOmitsIt() throws ResponseException {
        var fixture = createAttachmentDownloadFixture();
        fixture.task().setAssignedCustomerIdentityId("current-recipient");
        doThrow(ResponseException.unauthorized()).when(fixture.customerTaskIdentityService())
                .requireAuthenticatedIdentity(any(), any(), argThat(view -> "current-recipient".equals(view.requiredExistingIdentityId())), any());

        var response = assertThrows(ResponseException.class, () -> fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), REFERENCED_ATTACHMENT_KEY, false, null, "previous-session"));

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatus());
        verifyNoInteractions(fixture.processInstanceAttachmentService(), fixture.storageService());
    }

    @Test
    void attachmentDownloadFailsWhenTheProviderRequiresAnIdentityOtherThanTheAssignee() throws ResponseException {
        var fixture = createAttachmentDownloadFixture(null, "other-recipient");
        fixture.task().setAssignedCustomerIdentityId("current-recipient");

        var response = assertThrows(ResponseException.class, () -> fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), REFERENCED_ATTACHMENT_KEY, false, null, "previous-session"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatus());
        verifyNoInteractions(fixture.processInstanceAttachmentService(), fixture.storageService());
    }

    @Test
    void downloadAttachment_RejectsAReferenceThatOnlyTheSavedValuesOfTheCustomerContain() throws Exception {
        // E.g. a reference to another attachment of the instance that a manipulated autosave stored before this check.
        var fixture = createAttachmentDownloadFixture(new AuthoredElementValues());

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), REFERENCED_ATTACHMENT_KEY, true, null, null
        ));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
        verifyNoInteractions(fixture.storageService());
    }

    @Test
    void downloadAttachment_StreamsAnOwnUploadOfTheTaskThatTheSavedValuesReference() throws Exception {
        var fixture = createAttachmentDownloadFixture(new AuthoredElementValues());
        fixture.fileUploadMultipartInputService().ownUploadKeys = Set.of(REFERENCED_ATTACHMENT_KEY);
        when(fixture.storageService().getDocumentContent(3, "attachments/antrag.pdf"))
                .thenReturn(new ByteArrayInputStream("content".getBytes(StandardCharsets.UTF_8)));

        var response = fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), REFERENCED_ATTACHMENT_KEY, true, null, null
        );

        assertEquals(HttpStatus.OK, response.getStatusCode());
    }

    @Test
    void update_RejectsAReferenceToAnAttachmentThatTheTaskViewDoesNotGrant() {
        var fixture = createAttachmentDownloadFixture(new AuthoredElementValues());
        var otherAttachmentKey = UUID.fromString("00000000-0000-0000-0000-0000000000a2");

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.procAccess(),
                fixture.taskAccess(),
                uploadInputs(otherAttachmentKey),
                null,
                null,
                null,
                Map.of(),
                null,
                new MockHttpServletResponse()
        ));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        // Nothing is stored, so the reference cannot grant the download later.
        assertNull(fixture.fileUploadMultipartInputService().receivedInputs);
    }

    @Test
    void update_KeepsReferencesToTrustedAttachmentsAndOwnUploads() throws ResponseException {
        var fixture = createAttachmentDownloadFixture();
        var ownUploadKey = UUID.fromString("00000000-0000-0000-0000-0000000000a3");
        // The own upload may be flagged as removed, the upload field may reference it again.
        fixture.fileUploadMultipartInputService().ownUploadKeys = Set.of(ownUploadKey);

        fixture.controller().update(
                fixture.procAccess(),
                fixture.taskAccess(),
                uploadInputs(REFERENCED_ATTACHMENT_KEY, ownUploadKey),
                null,
                null,
                null,
                Map.of(),
                null,
                new MockHttpServletResponse()
        );

        assertNotNull(fixture.fileUploadMultipartInputService().receivedInputs);
    }

    @Test
    void uploadFieldsOfADynamicStructureGrantOnlyTheirTrustedAttachments() throws Exception {
        var placeholder = new FileUploadInputElement();
        placeholder.setId("placeholder");
        var group = new GroupLayoutElement();
        group.setId("group");
        group.setChildren(List.of(placeholder));
        group.setOverride(new ElementOverrideFunctions().setJavascriptCode(
                JavascriptCode.of("({...element, children: [{...element.children[0], id: 'upload'}]})")));
        var layout = new GroupLayoutElement();
        layout.setId("customer-root");
        layout.setChildren(List.of(group));
        var provider = new NoOpCustomerProcessNodeDefinition();
        provider.customerView = new ProcessNodeCustomerView(layout, List.of(),
                JsonMapperTestUtils.createMapper().readValue(uploadInputs(REFERENCED_ATTACHMENT_KEY), AuthoredElementValues.class), null);
        var fixture = createFixture(provider, new AuthoredElementValues(), new TestElementDerivationService());
        when(fixture.processInstanceAttachmentService().retrieve(REFERENCED_ATTACHMENT_KEY))
                .thenReturn(Optional.of(storedAttachment(REFERENCED_ATTACHMENT_KEY, 42L)));
        when(fixture.storageService().getDocumentContent(3, "attachments/antrag.pdf"))
                .thenReturn(new ByteArrayInputStream("content".getBytes(StandardCharsets.UTF_8)));

        assertEquals(HttpStatus.OK, fixture.controller().downloadAttachment(
                fixture.procAccess(), fixture.taskAccess(), REFERENCED_ATTACHMENT_KEY, true, null, null).getStatusCode());
        var error = assertThrows(ResponseException.class, () -> fixture.controller().update(
                fixture.procAccess(), fixture.taskAccess(), uploadInputs(UUID.fromString("00000000-0000-0000-0000-0000000000a2")),
                null, null, null, Map.of(), null, new MockHttpServletResponse()));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertNull(fixture.fileUploadMultipartInputService().receivedInputs);
    }

    @Test
    void downloadAttachmentOfInputs_StreamsAFileThatOnlyAnUnsavedEditDisplays() throws Exception {
        var placeholder = new FileUploadInputElement();
        placeholder.setId("placeholder");
        var group = new GroupLayoutElement();
        group.setId("group");
        group.setChildren(List.of(placeholder));
        group.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of(
                "({...element, children: ctx.effectiveValues.kind === 'new' ? [{...element.children[0], id: 'upload'}] : []})")));
        var kind = new TextInputElement();
        kind.setId("kind");
        var layout = new GroupLayoutElement();
        layout.setId("customer-root");
        layout.setChildren(List.of(kind, group));
        var trusted = JsonMapperTestUtils.createMapper().readValue(uploadInputs(REFERENCED_ATTACHMENT_KEY), AuthoredElementValues.class);
        var provider = new NoOpCustomerProcessNodeDefinition();
        provider.customerView = new ProcessNodeCustomerView(layout, List.of(), new AuthoredElementValues().putLiteral("kind", "old"), null, null, trusted);
        var fixture = createFixture(provider, new AuthoredElementValues(), new TestElementDerivationService());
        var otherKey = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
        for (var key : List.of(REFERENCED_ATTACHMENT_KEY, otherKey)) {
            when(fixture.processInstanceAttachmentService().retrieve(key)).thenReturn(Optional.of(storedAttachment(key, 42L)));
        }
        when(fixture.storageService().getDocumentContent(3, "attachments/antrag.pdf"))
                .thenReturn(new ByteArrayInputStream("content".getBytes(StandardCharsets.UTF_8)));

        assertEquals(HttpStatus.OK, fixture.controller().downloadAttachmentOfInputs(fixture.procAccess(), fixture.taskAccess(),
                REFERENCED_ATTACHMENT_KEY, trusted.clone().putLiteral("kind", "new"), true, null, "identity-session").getStatusCode());
        verify(fixture.customerTaskIdentityService()).requireAuthenticatedIdentity(any(), any(), any(), eq("identity-session"));

        // Neither a field that the form does not display nor a reference in the inputs grants a file.
        var forged = JsonMapperTestUtils.createMapper().readValue(uploadInputs(otherKey), AuthoredElementValues.class).putLiteral("kind", "new");
        for (var rejected : List.of(Map.entry(REFERENCED_ATTACHMENT_KEY, trusted.clone().putLiteral("kind", "old")), Map.entry(otherKey, forged))) {
            var error = assertThrows(ResponseException.class, () -> fixture.controller().downloadAttachmentOfInputs(fixture.procAccess(),
                    fixture.taskAccess(), rejected.getKey(), rejected.getValue(), true, null, null));
            assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        }
    }

    private static String uploadInputs(UUID... attachmentKeys) {
        var items = new LinkedList<String>();
        for (var attachmentKey : attachmentKeys) {
            items.add("{\"name\":\"antrag.pdf\",\"uri\":\"process-instance-attachment:" + attachmentKey + "\",\"size\":7}");
        }
        return "{\"upload\":{\"type\":\"Literal\",\"value\":[" + String.join(",", items) + "]}}";
    }

    private static final UUID REFERENCED_ATTACHMENT_KEY = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    private static CustomerTaskControllerFixture createAttachmentDownloadFixture() {
        return createAttachmentDownloadFixture(null);
    }

    /**
     * @param trustedData the data of the view without the values the customer saved, {@code null} for the same data
     */
    private static CustomerTaskControllerFixture createAttachmentDownloadFixture(AuthoredElementValues trustedData) {
        return createAttachmentDownloadFixture(trustedData, null);
    }

    private static CustomerTaskControllerFixture createAttachmentDownloadFixture(AuthoredElementValues trustedData, String requiredIdentity) {
        var upload = new FileUploadInputElement();
        upload.setId("upload");
        var layout = new GroupLayoutElement();
        layout.setId("customer-root");
        layout.setChildren(List.of(upload));
        var data = new AuthoredElementValues();
        data.putLiteral("upload", List.of(Map.of(
                "name", "antrag.pdf",
                "uri", "process-instance-attachment:" + REFERENCED_ATTACHMENT_KEY,
                "size", 7
        )));

        var provider = new NoOpCustomerProcessNodeDefinition();
        provider.customerView = new ProcessNodeCustomerView(layout, List.of(), data, requiredIdentity, null, trustedData == null ? data : trustedData);
        var fixture = createFixture(provider, new AuthoredElementValues());
        try {
            when(fixture.processInstanceAttachmentService().retrieve(REFERENCED_ATTACHMENT_KEY))
                    .thenReturn(Optional.of(storedAttachment(REFERENCED_ATTACHMENT_KEY, 42L)));
        } catch (ResponseException e) {
            throw new IllegalStateException(e);
        }
        return fixture;
    }

    private static ProcessInstanceAttachmentEntity storedAttachment(UUID key, Long processInstanceId) {
        return new ProcessInstanceAttachmentEntity()
                .setKey(key)
                .setFileName("antrag.pdf")
                .setProcessInstanceId(processInstanceId)
                .setStorageProviderId(3)
                .setStoragePathFromRoot("attachments/antrag.pdf");
    }

    private static CustomerTaskControllerFixture createFixture(ProcessNodeDefinition<?> provider,
                                                               AuthoredElementValues normalizedInputs) {
        return createFixture(
                provider,
                normalizedInputs,
                new ApplyingProcessNodeExecutionResultHandler()
        );
    }

    private static CustomerTaskControllerFixture createFixture(ProcessNodeDefinition<?> provider,
                                                               AuthoredElementValues normalizedInputs,
                                                               ProcessNodeExecutionResultHandler resultHandler) {
        return createFixture(provider, normalizedInputs, new EffectiveElementValues(), resultHandler);
    }

    private static CustomerTaskControllerFixture createFixture(ProcessNodeDefinition<?> provider,
                                                               AuthoredElementValues normalizedInputs,
                                                               EffectiveElementValues effectiveValues) {
        return createFixture(provider, normalizedInputs, effectiveValues, new ApplyingProcessNodeExecutionResultHandler());
    }

    private static CustomerTaskControllerFixture createFixture(ProcessNodeDefinition<?> provider,
                                                               AuthoredElementValues normalizedInputs,
                                                               EffectiveElementValues effectiveValues,
                                                               ProcessNodeExecutionResultHandler resultHandler) {
        return createFixture(provider, normalizedInputs, effectiveValues, resultHandler, passthrough());
    }

    private static CustomerTaskControllerFixture createFixture(ProcessNodeDefinition<?> provider,
                                                               ProcessTaskExecutionService execution) {
        return createFixture(provider, new AuthoredElementValues(), new EffectiveElementValues(),
                new ApplyingProcessNodeExecutionResultHandler(), execution);
    }

    private static CustomerTaskControllerFixture createFixture(ProcessNodeDefinition<?> provider,
                                                               AuthoredElementValues normalizedInputs,
                                                               EffectiveElementValues effectiveValues,
                                                               ProcessNodeExecutionResultHandler resultHandler,
                                                               ProcessTaskExecutionService execution) {
        return createFixture(provider, normalizedInputs, new TestElementDerivationService(effectiveValues), resultHandler,
                execution, new AuthoredElementValues());
    }

    private static CustomerTaskControllerFixture createFixture(ProcessNodeDefinition<?> provider,
                                                               AuthoredElementValues normalizedInputs,
                                                               TestElementDerivationService elementDerivationService) {
        return createFixture(provider, normalizedInputs, elementDerivationService,
                new ApplyingProcessNodeExecutionResultHandler(), passthrough(), new AuthoredElementValues());
    }

    private static CustomerTaskControllerFixture createFixture(ProcessNodeDefinition<?> provider,
                                                               AuthoredElementValues normalizedInputs,
                                                               TestElementDerivationService elementDerivationService,
                                                               ProcessNodeExecutionResultHandler resultHandler,
                                                               ProcessTaskExecutionService execution,
                                                               Object runtimeConfiguration) {
        var procAccess = UUID.randomUUID().toString();
        var taskAccess = UUID.randomUUID().toString();
        var now = Instant.now();

        var instance = new ProcessInstanceEntity(
                42L,
                null,
                procAccess,
                7,
                1,
                ProcessInstanceStatus.Running,
                null,
                null,
                List.of(),
                new IdentityDataMap(),
                now,
                now,
                null,
                null,
                Map.of(),
                11,
                null,
                null
        );

        var task = new ProcessInstanceTaskEntity(
                9L,
                taskAccess,
                instance.getId(),
                instance.getProcessId(),
                1,
                11,
                null,
                null,
                null,
                ProcessTaskStatus.AwaitingCustomer,
                null,
                now,
                now,
                null,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                null
        );

        var node = new ProcessNodeEntity()
                .setId(11)
                .setProcessId(instance.getProcessId())
                .setProcessVersion(1)
                .setName("Citizen node")
                .setDataKey("citizenNode")
                .setProcessNodeDefinitionKey(provider.getKey())
                .setProcessNodeDefinitionVersion(provider.getMajorVersion())
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());

        var processExecutionData = new ProcessExecutionData();
        var processDataService = mock(ProcessDataService.class);
        when(processDataService.foldProcessInstanceData(any(), any(), any())).thenReturn(processExecutionData);

        var customerTaskIdentityService = mockCustomerTaskIdentityService();
        var identitySlotService = mock(IdentitySlotService.class);
        var fileUploadMultipartInputService = new TestTaskViewMultipartInputService(normalizedInputs);
        var processInstanceAttachmentService = mock(ProcessInstanceAttachmentService.class);
        var storageService = mock(StorageService.class);
        var controller = new CustomerProcessInstanceTaskViewController(
                new TestProcessInstanceService(instance),
                new TestProcessInstanceTaskService(task),
                new ProcessNodeDefinitionService(List.of(provider)),
                new TestProcessNodeService(node, runtimeConfiguration),
                resultHandler,
                new TestProcessNodeExecutionLoggerFactory(),
                elementDerivationService,
                fileUploadMultipartInputService,
                processDataService,
                mock(ProcessService.class),
                mock(VDepartmentShadowedService.class),
                mock(PaymentTransactionService.class),
                mock(PdfService.class),
                mock(ProsunaConfig.class),
                mock(ThemeService.class),
                customerTaskIdentityService,
                identitySlotService,
                execution,
                processInstanceAttachmentService,
                storageService
        );

        return new CustomerTaskControllerFixture(
                instance,
                procAccess,
                taskAccess,
                task,
                node,
                controller,
                customerTaskIdentityService,
                identitySlotService,
                elementDerivationService,
                fileUploadMultipartInputService,
                processExecutionData,
                processInstanceAttachmentService,
                storageService
        );
    }

    private static PaymentConfirmationControllerFixture createPaymentConfirmationFixture(Map<String, Object> runtimeData) {
        return createPaymentConfirmationFixture(runtimeData, new NoOpCustomerProcessNodeDefinition(), new AuthoredElementValues());
    }

    private static PaymentConfirmationControllerFixture createPaymentConfirmationFixture(Map<String, Object> runtimeData,
                                                                                          ProcessNodeDefinition<?> provider,
                                                                                          Object config) {
        var procAccess = "instance-access";
        var taskAccess = "task-access";
        var now = Instant.now();

        var instance = new ProcessInstanceEntity(
                42L,
                "AZ-123",
                procAccess,
                7,
                1,
                ProcessInstanceStatus.Running,
                null,
                null,
                List.of(),
                new IdentityDataMap(),
                now,
                now,
                null,
                null,
                Map.of(),
                11,
                null,
                null
        );

        var task = new ProcessInstanceTaskEntity(
                9L,
                taskAccess,
                instance.getId(),
                instance.getProcessId(),
                1,
                11,
                null,
                null,
                null,
                ProcessTaskStatus.AwaitingPayment,
                null,
                now,
                now,
                null,
                null,
                runtimeData,
                Map.of(),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                null
        );

        var node = new ProcessNodeEntity()
                .setId(11)
                .setProcessId(instance.getProcessId())
                .setProcessVersion(1)
                .setName("Citizen node")
                .setDataKey("citizenNode")
                .setProcessNodeDefinitionKey(provider.getKey())
                .setProcessNodeDefinitionVersion(provider.getMajorVersion())
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());

        var processService = mock(ProcessService.class);
        var vDepartmentShadowedService = mock(VDepartmentShadowedService.class);
        var paymentTransactionService = mock(PaymentTransactionService.class);
        var pdfService = mock(PdfService.class);
        var prosunaConfig = new ProsunaConfig();
        prosunaConfig.setProsunaHostname("https://example.test/");
        var themeService = mock(ThemeService.class);
        var customerTaskIdentityService = mockCustomerTaskIdentityService();

        var controller = new CustomerProcessInstanceTaskViewController(
                new TestProcessInstanceService(instance),
                new TestProcessInstanceTaskService(task),
                new ProcessNodeDefinitionService(List.of(provider)),
                new TestProcessNodeService(node, config),
                new ApplyingProcessNodeExecutionResultHandler(),
                new TestProcessNodeExecutionLoggerFactory(),
                new TestElementDerivationService(new EffectiveElementValues()),
                new TestTaskViewMultipartInputService(new AuthoredElementValues()),
                mock(ProcessDataService.class),
                processService,
                vDepartmentShadowedService,
                paymentTransactionService,
                pdfService,
                prosunaConfig,
                themeService,
                customerTaskIdentityService,
                mock(IdentitySlotService.class),
                passthrough(),
                mock(ProcessInstanceAttachmentService.class),
                mock(StorageService.class)
        );

        return new PaymentConfirmationControllerFixture(
                instance, task, procAccess,
                taskAccess,
                controller,
                paymentTransactionService,
                processService,
                vDepartmentShadowedService,
                pdfService,
                themeService,
                customerTaskIdentityService
        );
    }

    private static String expectedPaymentRedirectUrl(PaymentConfirmationControllerFixture fixture) {
        return "https://example.test/process/" + fixture.procAccess() + "/tasks/" + fixture.taskAccess();
    }

    private static CustomerTaskIdentityService mockCustomerTaskIdentityService() {
        var readyState = CustomerTaskIdentityService.CustomerTaskIdentityState.readyWithoutRequirements();
        return mock(CustomerTaskIdentityService.class, invocation -> switch (invocation.getMethod().getName()) {
            case "resolveIdentityState", "requireAuthenticatedIdentity" -> readyState;
            default -> org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
        });
    }

    private static IdentitySlotResponseDTO identitySlotResponse(String identityId,
                                                                boolean optional,
                                                                IdentityType identityType,
                                                                boolean ready) {
        return new IdentitySlotResponseDTO(
                identityId,
                null,
                null,
                optional,
                true,
                false,
                identityType,
                identityType == IdentityType.Email ? "person@example.test" : null,
                ready,
                List.of(),
                null
        );
    }

    private static PaymentTransactionEntity paymentTransaction(XBezahldienstStatus status, String redirectUrl) {
        var paymentInformation = new XBezahldienstePaymentInformation();
        paymentInformation.setStatus(status);
        paymentInformation.setTransactionRedirectUrl(URI.create("https://payment.example.test/tx-1"));

        return new PaymentTransactionEntity()
                .setKey("tx-1")
                .setPaymentProviderKey(UUID.randomUUID())
                .setRedirectUrl(redirectUrl)
                .setPaymentInformation(paymentInformation);
    }

    private static ProcessEntity processEntity() {
        return new ProcessEntity()
                .setId(7)
                .setInternalTitle("Antrag")
                .setDepartmentId(1)
                .setSlug("antrag")
                .setVersionCount(1)
                .setDraftedVersion(1);
    }

    private record CustomerTaskControllerFixture(
            ProcessInstanceEntity instance,
            String procAccess,
            String taskAccess,
            ProcessInstanceTaskEntity task,
            ProcessNodeEntity node,
            CustomerProcessInstanceTaskViewController controller,
            CustomerTaskIdentityService customerTaskIdentityService,
            IdentitySlotService identitySlotService,
            TestElementDerivationService elementDerivationService,
            TestTaskViewMultipartInputService fileUploadMultipartInputService,
            ProcessExecutionData processExecutionData,
            ProcessInstanceAttachmentService processInstanceAttachmentService,
            StorageService storageService
    ) {
    }

    private record PaymentConfirmationControllerFixture(
            ProcessInstanceEntity instance, ProcessInstanceTaskEntity task,
            String procAccess,
            String taskAccess,
            CustomerProcessInstanceTaskViewController controller,
            PaymentTransactionService paymentTransactionService,
            ProcessService processService,
            VDepartmentShadowedService vDepartmentShadowedService,
            PdfService pdfService,
            ThemeService themeService,
            CustomerTaskIdentityService customerTaskIdentityService
    ) {
    }

    private static final class TestProcessInstanceService extends ProcessInstanceService {
        private final ProcessInstanceEntity instance;

        private TestProcessInstanceService(ProcessInstanceEntity instance) {
            super(null, null, mock(ProcessInstanceAttachmentSetRepository.class), null, null, mock(CaseNumberGeneratorService.class), mock(PlatformTransactionManager.class));
            this.instance = instance;
        }

        @Override
        public Optional<ProcessInstanceEntity> retrieve(Specification<ProcessInstanceEntity> specification) {
            return Optional.of(instance);
        }
    }

    private static final class TestProcessInstanceTaskService extends ProcessInstanceTaskService {
        private final ProcessInstanceTaskEntity task;

        private TestProcessInstanceTaskService(ProcessInstanceTaskEntity task) {
            super(null, null);
            this.task = task;
        }

        @Override
        public Optional<ProcessInstanceTaskEntity> retrieve(Specification<ProcessInstanceTaskEntity> specification) {
            return Optional.of(task);
        }
    }

    private static final class TestProcessNodeService extends ProcessNodeService {
        private final ProcessNodeEntity node;
        private final Object runtimeConfiguration;

        private TestProcessNodeService(ProcessNodeEntity node) {
            this(node, node.getConfiguration());
        }

        private TestProcessNodeService(ProcessNodeEntity node, Object runtimeConfiguration) {
            super(null, null, null, null, null, null, null, new ProsunaConfig(), null, null, null, null, null);
            this.node = node;
            this.runtimeConfiguration = runtimeConfiguration;
        }

        @Nonnull
        @Override
        public Optional<ProcessNodeEntity> retrieve(@Nonnull Integer id) {
            return Optional.of(node);
        }

        @Nonnull
        @Override
        public <NodeConfig> ProcessConfigurationDetails<NodeConfig> deriveConfiguration(
                @Nonnull ProcessNodeEntity entity, @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                UserEntity user, @Nonnull Boolean skipErrors) {
            assertTrue(skipErrors);
            return new ProcessConfigurationDetails<>(provider.getNodeConfigurationClass().cast(runtimeConfiguration),
                    new DerivedRuntimeElementData());
        }

        @Nonnull
        @Override
        public <NodeConfig> ProcessConfigurationDetails<NodeConfig> deriveRuntimeConfiguration(
                @Nonnull ProcessNodeEntity entity,
                @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                UserEntity user,
                @Nonnull Boolean skipErrors,
                @Nonnull ProcessExecutionData processExecutionData,
                ProcessInstanceTaskEntity task
        ) {
            assertFalse(skipErrors, "Task views must validate their resolved runtime configuration.");
            return new ProcessConfigurationDetails<>(
                    provider.getNodeConfigurationClass().cast(runtimeConfiguration),
                    new DerivedRuntimeElementData()
            );
        }
    }

    private static final class TestTaskViewMultipartInputService extends FileUploadMultipartInputService {
        private boolean validatedFiles;
        private boolean storedValidatedFiles;
        private final AuthoredElementValues normalizedInputs;
        private AuthoredElementValues receivedInputs;
        private AuthoredElementValues receivedTrustedData;
        private ComputedElementStates receivedElementStates;
        private List<UUID> removableAttachmentKeys = List.of();
        private Set<UUID> ownUploadKeys = Set.of();
        private final List<ProcessNodeExecutionResultTaskCompleted> settledResults = new LinkedList<>();
        private Long removableAttachmentsTaskId;

        private TestTaskViewMultipartInputService(AuthoredElementValues normalizedInputs) {
            super(null, null, null);
            this.normalizedInputs = normalizedInputs;
        }

        @Override
        public void validateFiles(MultipartFile[] files) {
            validatedFiles = true;
        }

        @Override
        public NormalizationResult normalizeInputs(BaseElement layout,
                                                   AuthoredElementValues inputs,
                                                   ComputedElementStates elementStates,
                                                   MultipartFile[] files,
                                                   List<String> fileUris,
                                                   Long processInstanceId,
                                                   Long processInstanceTaskId,
                                                   String uploadedByUserId,
                                                   AuthoredElementValues trustedData) {
            storedValidatedFiles = validatedFiles;
            receivedInputs = inputs;
            receivedTrustedData = trustedData;
            receivedElementStates = elementStates;
            return new NormalizationResult(normalizedInputs, List.of());
        }

        @Override
        public void settleUploads(BaseElement layout,
                                  AuthoredElementValues inputs,
                                  DerivedRuntimeElementData derived,
                                  ProcessNodeExecutionResultTaskCompleted result,
                                  Long processInstanceId,
                                  Long processInstanceTaskId) {
            assertEquals(List.of(42L, 9L), List.of(processInstanceId, processInstanceTaskId));
            settledResults.add(result);
        }

        @Override
        public List<UUID> findRemovableAttachmentKeys(BaseElement layout,
                                                      Long processInstanceId,
                                                      Long processInstanceTaskId) {
            removableAttachmentsTaskId = processInstanceTaskId;
            return removableAttachmentKeys;
        }

        @Override
        public Set<UUID> findAuthorizedAttachmentKeys(BaseElement layout,
                                                      AuthoredElementValues trustedData,
                                                      Long processInstanceId,
                                                      Long processInstanceTaskId) {
            var attachmentKeys = findReferencedAttachmentKeys(layout, trustedData);
            attachmentKeys.addAll(ownUploadKeys);
            return attachmentKeys;
        }
    }

    private static final class TestElementDerivationService extends ElementDerivationService {
        private final EffectiveElementValues effectiveValues;
        private final ComputedElementStates elementStates = new ComputedElementStates();
        private final List<ElementDerivationRequest> requests = new LinkedList<>();

        private TestElementDerivationService(EffectiveElementValues effectiveValues) {
            super(null, null, null, null, null, null, null);
            this.effectiveValues = effectiveValues;
        }

        /** Derives the inputs for real, for tests about what the derivation makes of them. */
        private TestElementDerivationService() {
            super(
                    new JavascriptEngineFactoryService(List.of()),
                    new NoCodeEvaluationService(List.of()),
                    new ElementDataTransformService(),
                    new CodeListElementOptionsService(null, null),
                    new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                    new InputVariableResolver(),
                    mock(AssetSelectionValidationService.class)
            );
            this.effectiveValues = null;
        }

        @Override
        public DerivedRuntimeElementData derive(ElementDerivationRequest request) {
            requests.add(request);
            if (effectiveValues == null) {
                return super.derive(request);
            }
            return new DerivedRuntimeElementData(effectiveValues, elementStates);
        }
    }

    private static final class TestProcessNodeExecutionLoggerFactory extends ProcessNodeExecutionLoggerFactory {
        private TestProcessNodeExecutionLoggerFactory() {
            super(null, null);
        }

        @Override
        public ProcessNodeExecutionLogger create(Long processInstanceId,
                                                 Long processInstanceTaskId,
                                                 String userId,
                                                 String identityId) {
            return new NoOpProcessNodeExecutionLogger(processInstanceId, processInstanceTaskId, userId, identityId);
        }
    }

    private static final class NoOpProcessNodeExecutionLogger extends ProcessNodeExecutionLogger {
        private final Long processInstanceId;
        private final String userId;
        private final String identityId;

        private NoOpProcessNodeExecutionLogger(Long processInstanceId,
                                               Long processInstanceTaskId,
                                               String userId,
                                               String identityId) {
            super(processInstanceId, processInstanceTaskId, userId, identityId, null);
            this.processInstanceId = processInstanceId;
            this.userId = userId;
            this.identityId = identityId;
        }

        @Override
        public ProcessNodeExecutionLogger withTaskId(Long taskId) {
            return new NoOpProcessNodeExecutionLogger(processInstanceId, taskId, userId, identityId);
        }

        @Override
        public void logf(ProcessNodeExecutionLogLevel level,
                         Boolean isTechnical,
                         Boolean isAuditable,
                         String title,
                         String format,
                         Object... args) {
        }

        @Override
        public void logException(ProcessNodeExecutionException exception) {
        }

        @Override
        public void logException(Exception exception) {
        }
    }

    private static final class FailingProcessNodeExecutionResultHandler extends ProcessNodeExecutionResultHandler {
        private FailingProcessNodeExecutionResultHandler() {
            super(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        }

        @Override
        public <NodeConfig> void handleResult(ProcessNodeExecutionLogger logger,
                                 UserEntity triggeringUser,
                                 ProcessNodeDefinition<NodeConfig> provider,
                                 NodeConfig configurationOfExecutingNode,
                                 ProcessNodeEntity currentNode,
                                 ProcessInstanceEntity processInstance,
                                 ProcessInstanceTaskEntity processInstanceTask,
                                 ProcessInstanceTaskEntity previousTask,
                                 ProcessNodeExecutionResult executionResult) {
            throw new AssertionError("handleResult should not be called for no-op customer updates");
        }
    }

    private static final class ApplyingProcessNodeExecutionResultHandler extends ProcessNodeExecutionResultHandler {
        private ApplyingProcessNodeExecutionResultHandler() {
            super(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        }

        @Override
        public <NodeConfig> void handleResult(ProcessNodeExecutionLogger logger,
                                 UserEntity triggeringUser,
                                 ProcessNodeDefinition<NodeConfig> provider,
                                 NodeConfig configurationOfExecutingNode,
                                 ProcessNodeEntity currentNode,
                                 ProcessInstanceEntity processInstance,
                                 ProcessInstanceTaskEntity processInstanceTask,
                                 ProcessInstanceTaskEntity previousTask,
                                 ProcessNodeExecutionResult executionResult) {
            var updatedTask = (ProcessNodeExecutionResultTaskUpdated) executionResult;
            processInstanceTask.setRuntimeData(updatedTask.getRuntimeData());
            processInstanceTask.setNodeData(updatedTask.getNodeData());
            processInstanceTask.setProcessData(updatedTask.getProcessData());
        }
    }

    private static final class NoOpCustomerProcessNodeDefinition implements ProcessNodeDefinition<AuthoredElementValues> {
        private int taskViewInvocationCount;
        private final IdentityConfigElementSlot newIdentitySlot;
        private ProcessNodeCustomerView customerView;

        private NoOpCustomerProcessNodeDefinition() {
            this(null);
        }

        private NoOpCustomerProcessNodeDefinition(IdentityConfigElementSlot newIdentitySlot) {
            this.newIdentitySlot = newIdentitySlot;
        }

        @Override
        public String getParentPluginKey() {
            return "test";
        }

        @Override
        public String getComponentKey() {
            return "citizen-noop";
        }

        @Override
        public String getComponentVersion() {
            return "1.0.0";
        }

        @Override
        public String getName() {
            return "Citizen no-op";
        }

        @Override
        public String getAbstract() {
            return "Customer task test provider";
        }

        @Override
        public String getDescription() {
            return "Customer task test provider";
        }

        @Nonnull
        @Override
        public ProcessNodeType getType() {
            return ProcessNodeType.Action;
        }

        @Nonnull
        @Override
        public ProcessNodeExecutionType[] getExecutionTypes() {
            return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Manual};
        }

        @Nonnull
        @Override
        public List<ProcessNodePort> getPorts(@Nonnull AuthoredElementValues configuration) {
            return List.of();
        }

        @Override
        public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<AuthoredElementValues> context) {
            throw new UnsupportedOperationException("Not used in this test");
        }

        @Nonnull
        @Override
        public ProcessNodeCustomerView getCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<AuthoredElementValues> context) {
            taskViewInvocationCount++;
            if (customerView != null) {
                return customerView;
            }
            var layout = new GroupLayoutElement();
            layout.setId("customer-root");
            var persistedData = new AuthoredElementValues();
            persistedData.putLiteral("field", "persisted");
            return new ProcessNodeCustomerView(
                    layout,
                    List.of(new TaskViewEvent("Submit", "submit")),
                    persistedData,
                    null,
                    newIdentitySlot
            );
        }

        @Nonnull
        @Override
        public Class<AuthoredElementValues> getNodeConfigurationClass() {
            return AuthoredElementValues.class;
        }
    }

    private static final class InlineCustomerTaskProcessNodeDefinition implements ProcessNodeDefinition<AuthoredElementValues> {
        private final String href;
        private final ProcessNodeExecutionResult eventResult;
        private final List<BaseFormElement> fields;
        private ProcessNodeExecutionException eventFailure;
        private ResponseException eventRejection;
        private String eventInvokedWith;
        private boolean acceptsInvalidInputs;
        private boolean locksInputs;
        private boolean retiresReplacedFiles;
        private AuthoredElementValues configurationUsedForEvent;
        private DerivedRuntimeElementData derivedDataUsedForEvent;

        private InlineCustomerTaskProcessNodeDefinition(String href) {
            this(href, null);
        }

        private InlineCustomerTaskProcessNodeDefinition(String href, ProcessNodeExecutionResult eventResult) {
            this(href, eventResult, List.of());
        }

        private InlineCustomerTaskProcessNodeDefinition(String href,
                                                        ProcessNodeExecutionResult eventResult,
                                                        List<BaseFormElement> fields) {
            this.href = href;
            this.eventResult = eventResult;
            this.fields = fields;
        }

        @Override
        public void prepareCustomerTaskViewDerivation(@Nonnull ProcessNodeExecutionContextUICustomer<AuthoredElementValues> context,
                                                      @Nonnull AuthoredElementValues inputs,
                                                      @Nonnull ElementDerivationOptions options) {
            if (locksInputs) {
                options.setLockedElementIds(inputs.keySet());
            }
        }

        @Override
        public boolean retiresReplacedFiles() {
            return retiresReplacedFiles;
        }

        @Override
        public void validateCustomerTaskViewInputs(@Nonnull ProcessNodeExecutionContextUICustomer<AuthoredElementValues> context,
                                                   @Nonnull AuthoredElementValues inputs,
                                                   @Nonnull DerivedRuntimeElementData derived,
                                                   @Nullable String event) throws ResponseException {
            if (!acceptsInvalidInputs) {
                ProcessNodeDefinition.super.validateCustomerTaskViewInputs(context, inputs, derived, event);
            }
        }

        @Override
        public String getParentPluginKey() {
            return "test";
        }

        @Override
        public String getComponentKey() {
            return "citizen-inline-event";
        }

        @Override
        public String getComponentVersion() {
            return "1.0.0";
        }

        @Override
        public String getName() {
            return "Citizen inline event";
        }

        @Nonnull
        @Override
        public String getAbstract() {
            return "Customer inline task event test provider";
        }

        @Override
        public String getDescription() {
            return "Customer inline task event test provider";
        }

        @Nonnull
        @Override
        public ProcessNodeType getType() {
            return ProcessNodeType.Action;
        }

        @Nonnull
        @Override
        public ProcessNodeExecutionType[] getExecutionTypes() {
            return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Manual};
        }

        @Nonnull
        @Override
        public List<ProcessNodePort> getPorts(@Nonnull AuthoredElementValues configuration) {
            return List.of();
        }

        @Override
        public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<AuthoredElementValues> context) {
            throw new UnsupportedOperationException("Not used in this test");
        }

        @Nonnull
        @Override
        public ProcessNodeCustomerView getCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<AuthoredElementValues> context) {
            var linkButton = new LinkButtonContentElement()
                    .setLabel("Submit inline")
                    .setHref(href)
                    .setCustomerTaskEvent("inline-submit");
            linkButton.setId("inline-button");

            var children = new LinkedList<>(fields);
            children.add(linkButton);
            var layout = new GroupLayoutElement();
            layout.setId("customer-root");
            layout.setChildren(children);
            var data = new AuthoredElementValues();
            data.putLiteral("field", context.getThisTask().getRuntimeData().get("field"));
            return new ProcessNodeCustomerView(layout, List.of(), data, null);
        }

        @Nonnull
        @Override
        public Optional<ProcessNodeExecutionResult> onEventFromCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<AuthoredElementValues> context,
                                                                                @Nonnull AuthoredElementValues update,
                                                                                @Nonnull DerivedRuntimeElementData derivedData,
                                                                                @Nonnull String event) throws ProcessNodeExecutionException, ResponseException {
            eventInvokedWith = event;
            configurationUsedForEvent = context.getConfigurationOfExecutingNode();
            derivedDataUsedForEvent = derivedData;
            if (eventRejection != null) {
                throw eventRejection;
            }
            if (eventFailure != null) {
                throw eventFailure;
            }
            if (eventResult != null) {
                return eventResult.asOptional();
            }
            return new ProcessNodeExecutionResultTaskUpdated()
                    .setRuntimeData(Map.of(
                            "event", event,
                            "field", update.getLiteral("field")
                    ))
                    .setNodeData(Map.of())
                    .setProcessData(context.getThisTask().getProcessData())
                    .asOptional();
        }

        @Nonnull
        @Override
        public Class<AuthoredElementValues> getNodeConfigurationClass() {
            return AuthoredElementValues.class;
        }
    }

    private static final class AutoSaveCustomerProcessNodeDefinition implements ProcessNodeDefinition<AuthoredElementValues> {
        private int taskViewInvocationCount;

        @Override
        public String getParentPluginKey() {
            return "test";
        }

        @Override
        public String getComponentKey() {
            return "citizen-autosave";
        }

        @Override
        public String getComponentVersion() {
            return "1.0.0";
        }

        @Override
        public String getName() {
            return "Citizen autosave";
        }

        @Override
        public String getAbstract() {
            return "Customer autosave test provider";
        }

        @Override
        public String getDescription() {
            return "Customer autosave test provider";
        }

        @Nonnull
        @Override
        public ProcessNodeType getType() {
            return ProcessNodeType.Action;
        }

        @Nonnull
        @Override
        public ProcessNodeExecutionType[] getExecutionTypes() {
            return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Manual};
        }

        @Nonnull
        @Override
        public List<ProcessNodePort> getPorts(@Nonnull AuthoredElementValues configuration) {
            return List.of();
        }

        @Override
        public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<AuthoredElementValues> context) {
            throw new UnsupportedOperationException("Not used in this test");
        }

        @Nonnull
        @Override
        public ProcessNodeCustomerView getCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<AuthoredElementValues> context) {
            taskViewInvocationCount++;
            var layout = new GroupLayoutElement();
            layout.setId("customer-root");
            var initialData = new AuthoredElementValues();
            initialData.putLiteral("defaultField", "initial");
            return ProcessNodeCustomerView.of(
                    context,
                    layout,
                    List.of(new TaskViewEvent("Submit", "submit")),
                    initialData
            );
        }

        @Nonnull
        @Override
        public Class<AuthoredElementValues> getNodeConfigurationClass() {
            return AuthoredElementValues.class;
        }
    }
}
