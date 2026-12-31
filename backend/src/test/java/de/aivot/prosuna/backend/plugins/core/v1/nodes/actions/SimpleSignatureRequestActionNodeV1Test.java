package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.ProcessAttachmentDisplayContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessIdentityIdInputElement;
import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.uiPresets.RecipientIdentityConfig;
import de.aivot.prosuna.backend.elements.uiPresets.SemiAutomaticMessageConfig;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskConflict;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskInvalidated;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssignedCustomer;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUICustomer;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SimpleSignatureRequestActionNodeV1Test {
    private static final Map<String, Object> PROCESS_DATA = Map.of("case", "open");
    private static final Map<String, Object> PREPARED = Map.of("documents", List.of(Map.of(
            "attachmentKey", UUID.randomUUID().toString(), "fileName", "Vertrag.pdf", "sha256", "hash"
    )), "signatures", List.of(), "signingDeclaration", "Ich unterzeichne den Vertrag in der angezeigten Fassung.");

    private final SimpleSignatureSupport signatures = mock(SimpleSignatureSupport.class);
    private final AssignmentContextAssigneeResolverService assigneeResolver = mock(AssignmentContextAssigneeResolverService.class);
    private final VDepartmentShadowedService departments = mock(VDepartmentShadowedService.class);
    private final SimpleSignatureRequestActionNodeV1 node = new SimpleSignatureRequestActionNodeV1(departments, assigneeResolver, signatures);
    private final ProcessInstanceEntity instance = new ProcessInstanceEntity().setId(3L).setAccessKey("case-access")
            .setAssignedUserId("owner").setIdentities(new IdentityDataMap());
    private final ProcessNodeEntity processNode = new ProcessNodeEntity().setId(4).setProcessId(1).setProcessVersion(2);
    private final ProcessInstanceTaskEntity task = new ProcessInstanceTaskEntity().setId(5L).setAccessKey("original-access")
            .setPreviousProcessNodeId(8).setPreviousProcessInstanceTaskId(80L).setProcessData(PROCESS_DATA);
    private final ProcessExecutionData executionData = new ProcessExecutionData().addProcessData(PROCESS_DATA);
    private final SimpleSignatureRequestActionNodeV1Config configuration = new SimpleSignatureRequestActionNodeV1Config();
    private final ProcessNodeExecutionLogger logger = mock(ProcessNodeExecutionLogger.class);

    @BeforeEach
    void configure() throws Exception {
        instance.getIdentities().put("first", new IdentityData(null, "first", IdentityType.Email, null, null, null,
                "first@example.test", Map.of(), null, Map.of()).withTitle("Erste Identität"));
        instance.getIdentities().put("second", new IdentityData(null, "second", IdentityType.IdentityProvider, UUID.randomUUID(),
                "provider", "account-2", null, Map.of("given_name", "Ida", "family_name", "Beispiel"), 1, Map.of())
                .withTitle("Zweite Identität"));
        configuration.attachmentSetDataKeys = List.of("contract");
        configuration.recipients = List.of(recipient("first"), recipient("second"));
        configuration.messageConfig = new SemiAutomaticMessageConfig.LayoutConfig();
        configuration.messageConfig.executionType = SemiAutomaticMessageConfig.LayoutConfig.EXECUTION_TYPE_AUTOMATIC;
        configuration.messageConfig.automaticContent = new SemiAutomaticMessageConfig.AutomaticContent();
        configuration.messageConfig.automaticContent.subject = "Vertrag unterzeichnen";
        configuration.messageConfig.automaticContent.content = "Bitte prüfen Sie den Vertrag.";
        when(signatures.prepare(3L, List.of("contract"))).thenReturn(PREPARED);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " \n "})
    void handsOffAfterEachSignatureAndCompletesAfterBothIdentitiesSign(String emptyHint) throws Exception {
        configuration.successHint = emptyHint;
        var first = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, node.init(initContext()));
        assertEquals("first", first.getIdentityId());
        assertEquals("signing", first.getNewDeadlineKey());
        assertEquals(PROCESS_DATA, first.getProcessData());
        assertEquals("Dokumente zur Unterzeichnung öffnen", first.getTaskLinkLabel());
        assertFalse(first.isHandoff());
        applyAssignment(first);

        var firstView = node.getCustomerTaskView(customerContext());
        assertEquals("first", firstView.requiredExistingIdentityId());
        assertEquals("Dokumente elektronisch signieren", firstView.events().getFirst().label());
        var display = firstView.layout().findChild("signature-files", ProcessAttachmentDisplayContentElement.class).orElseThrow();
        var attachmentKey = UUID.fromString((String) SimpleSignatureSupport.entries(PREPARED, "documents").getFirst().get("attachmentKey"));
        assertEquals(List.of(new ProcessAttachmentDisplayContentElement.Attachment(attachmentKey, "Vertrag.pdf")), display.getTaskAttachments());
        assertTrue(firstView.layout().findChild(FileUploadInputElement.class::isInstance).isEmpty());
        assertTrue(firstView.data().isEmpty());

        var second = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, sign("Ada Beispiel"));
        assertEquals("second", second.getIdentityId());
        assertEquals("second", second.getCommunicationRequest().recipientIdentityId());
        assertTrue(second.isHandoff());
        assertEquals(first.getTaskLinkLabel(), second.getTaskLinkLabel());
        assertTrue(second.getCommunicationRequest().message().callToActions().isEmpty());
        assertNull(second.getNewDeadlineKey());
        var handoffReceipt = second.getHandoffReceipt();
        assertNotNull(handoffReceipt);

        applyAssignment(second);
        assertEquals("second", node.getCustomerTaskView(customerContext()).requiredExistingIdentityId());
        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, sign("Ida Beispiel"));
        assertEquals(node.getPorts(configuration).getFirst().key(), completed.getViaPort());
        assertNull(completed.getCommunicationRequest());
        assertEquals(PROCESS_DATA, completed.getProcessData());
        assertEquals(PREPARED.get("documents"), completed.getNodeData().get("documents"));
        var signatureData = SimpleSignatureSupport.entries(completed.getNodeData(), "signatures");
        assertEquals(List.of("first", "second"), signatureData.stream().map(entry -> entry.get("identityId")).toList());
        assertEquals(List.of("Ada Beispiel", "Ida Beispiel"), signatureData.stream().map(entry -> entry.get("name")).toList());
        assertTrue(signatureData.stream().allMatch(entry -> PREPARED.get("signingDeclaration").equals(entry.get("declaration"))));
        var completedView = node.getCompletedCustomerTaskView(customerContext());
        var heading = completedView.layout().findChild("customer-task-receipt-heading", HeadlineContentElement.class).orElseThrow();
        assertEquals(handoffReceipt.title(), heading.getContent());
        var notice = completedView.layout().findChild("customer-task-receipt-content", RichTextContentElement.class).orElseThrow();
        assertEquals("Ihre elektronische Signatur ist für die angezeigten Dokumente im Vorgang gespeichert.", notice.getContent());
        assertEquals(notice.getContent()
                        + " Weitere Beteiligte werden noch um ihre Signatur gebeten. Für diese Unterzeichnung müssen Sie nichts weiter tun.",
                handoffReceipt.text());
        var signatureEvents = inOrder(logger);
        signatureEvents.verify(logger).logf(ProcessNodeExecutionLogLevel.Info, false, true, true, null,
                "first", "Erste Identität", "Einfache elektronische Signatur erfasst", Map.of(),
                "Die Identität %s hat die Dokumente einfach elektronisch unterzeichnet.", "„Erste Identität“");
        signatureEvents.verify(logger).logf(ProcessNodeExecutionLogLevel.Info, false, true, true, null,
                "second", "Zweite Identität", "Einfache elektronische Signatur erfasst", Map.of(),
                "Die Identität %s hat die Dokumente einfach elektronisch unterzeichnet.", "„Zweite Identität“");
        assertTrue(completedView.layout().findChild("customer-task-receipt-hint").isEmpty());
        assertTrue(completedView.data().isEmpty());
        assertTrue(completedView.events().isEmpty());
    }

    @Test
    void addsTheConfiguredHintBelowTheConfirmationForEverySigner() throws Exception {
        configuration.successHint = "Bitte bewahren Sie Ihre **Vorgangskennung** auf.";
        var first = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, node.init(initContext()));
        applyAssignment(first);
        assertTrue(node.getCustomerTaskView(customerContext()).layout().findChild("customer-task-receipt-hint").isEmpty());

        var second = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, sign("Ada Beispiel"));
        var firstReceipt = second.getHandoffReceipt().createLayout();
        var heading = assertInstanceOf(HeadlineContentElement.class, firstReceipt.getChildren().getFirst());
        assertEquals("Ihre Signatur wurde erfasst", heading.getContent());
        var hint = assertInstanceOf(RichTextContentElement.class, firstReceipt.getChildren().getLast());
        assertEquals(configuration.successHint, hint.getContent());

        applyAssignment(second);
        assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, sign("Ida Beispiel"));
        var completedReceipt = node.getCompletedCustomerTaskView(customerContext()).layout();
        assertEquals(heading, completedReceipt.getChildren().getFirst());
        assertEquals(hint, completedReceipt.getChildren().getLast());
    }

    @Test
    void waitsForStaffReviewAndUsesEditedMessageForEveryRecipient() throws Exception {
        var values = new EffectiveElementValues();
        values.put("execution_type", SemiAutomaticMessageConfig.LayoutConfig.EXECUTION_TYPE_MANUAL);
        values.put("manual_assignment_selection", List.of(Map.of("type", "team", "id", "17")));
        configuration.messageConfig = ElementPOJOMapper.mapToPOJO(values, node.getNodeConfigurationClass()).messageConfig;
        var assignment = node.getTaskAssignmentContext(configuration).orElseThrow();
        assertEquals("manual_assignment_selection", assignment.getSelectionFieldId());
        configuration.messageConfig.manualContent.subject = "Vorlage";
        configuration.messageConfig.manualContent.content = "Bitte unterzeichnen.";
        when(assigneeResolver.resolveAssignee(1, 2, 3L, 4, 5L, 80L, "owner",
                assignment, List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK))).thenReturn(Optional.of("staff"));

        var assigned = assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class, node.init(initContext()));
        assertNull(assigned.getCommunicationRequest());
        assertEquals(MessageDispatchDeadline.DEFINITION.key(), assigned.getNewDeadlineKey());

        task.setNodeData(assigned.getNodeData()).setRuntimeData(assigned.getRuntimeData());
        var staff = new ProcessNodeExecutionContextUIStaff<>(logger, processNode, instance, task, null,
                new UserEntity().setId("staff"), configuration, executionData);
        var view = node.getStaffTaskView(staff);
        var recipientList = view.layout().findChild("signature-recipients", RichTextContentElement.class).orElseThrow().getContent();
        assertTrue(recipientList.contains("1. Erste Identität (first@example\\.test)\n2. Zweite Identität (Ida Beispiel)"));
        assertEquals("Vorlage", view.data().getLiteral("invitation-subject"));
        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(staff, view.data(), "other"));

        var edited = view.data();
        edited.putLiteral("invitation-subject", "Geänderter Betreff");
        var first = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class,
                node.onEventFromStaffTaskView(staff, edited, "send").orElseThrow());
        assertTrue(first.getClearCurrentlyAssignedUser());
        assertEquals("Geänderter Betreff", first.getCommunicationRequest().message().subject());

        applyAssignment(first);
        var second = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, sign("Ada Beispiel"));
        assertEquals("Geänderter Betreff", second.getCommunicationRequest().message().subject());
    }

    @Test
    void missingSignatureDepartmentBlocksTheNextHandoffWithAUserFacingMessage() throws Exception {
        var department = new VDepartmentShadowedEntity().setId(42);
        configuration.messageConfig.automaticContent.signatureDepartmentId = department.getId();
        when(departments.retrieve(department.getId())).thenReturn(Optional.of(department)).thenReturn(Optional.empty());
        var first = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, node.init(initContext()));
        assertSame(department, first.getCommunicationRequest().message().signatureDepartment());
        applyAssignment(first);

        var failure = assertThrows(ProcessNodeExecutionExceptionTaskConflict.class, () -> sign("Ada Beispiel"));

        assertEquals("Ihre Signatur konnte wegen fehlerhafter Einstellungen nicht gespeichert werden. Bitte wenden Sie sich an die zuständige Stelle.",
                failure.getMessage());
        assertEquals("Die Organisationseinheit 42 für die E-Mail-Signatur wurde nicht gefunden.", failure.getHistoryMessage());
        assertEquals(PREPARED, task.getNodeData());
        assertEquals("first", task.getAssignedCustomerIdentityId());
        verifyNoInteractions(logger);
    }

    @Test
    void invalidatedDocumentsDoNotAddAnotherSignatureToTheCurrentAttempt() throws Exception {
        var first = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, node.init(initContext()));
        applyAssignment(first);
        var next = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, sign("Ada Beispiel"));
        applyAssignment(next);
        var submittedData = task.getNodeData();
        var failure = new ProcessNodeExecutionExceptionTaskInvalidated("Ein Dokument wurde geändert.", "Datei geändert");
        doThrow(failure).when(signatures).verifyDocuments(3L, submittedData);

        assertSame(failure, assertThrows(ProcessNodeExecutionExceptionTaskInvalidated.class, () -> sign("Ida Beispiel")));
        assertEquals(submittedData, task.getNodeData());
        assertEquals(List.of("first"), SimpleSignatureSupport.entries(task.getNodeData(), "signatures")
                .stream().map(entry -> entry.get("identityId")).toList());
    }

    @Test
    void refusesInvalidRecipientsAndInvalidSignActions() throws Exception {
        assertThrows(ResponseException.class, () -> node.getCustomerTaskView(customerContext()));

        var first = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, node.init(initContext()));
        applyAssignment(first);
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> sign(" "));
        assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                () -> node.onEventFromCustomerTaskView(customerContext(), new AuthoredElementValues(), new DerivedRuntimeElementData(), "other"));
        task.setAssignedCustomerIdentityId("second");
        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> sign("Ida Beispiel"));
        assertThrows(ResponseException.class, () -> node.getCustomerTaskView(customerContext()));

        configuration.recipients = List.of(recipient("missing"));
        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> node.init(initContext()));
        configuration.recipients = List.of();
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(initContext()));
        assertEquals(node.getPorts(configuration), node.getPorts(new SimpleSignatureRequestActionNodeV1Config()));
    }

    @Test
    void newSignersGiveTheirIdentityBeforeSigningAndAreInvitedByEmail() throws Exception {
        configuration.recipients = List.of(newRecipient("signer_1", "eins@example.test"), newRecipient("signer_2", "zwei@example.test"));
        var first = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, node.init(initContext()));
        assertNull(first.getIdentityId());
        assertEquals("eins@example.test", first.getCommunicationRequest().recipientEmailAddress());
        applyAssignment(first);

        var firstView = node.getCustomerTaskView(customerContext());
        assertNull(firstView.requiredExistingIdentityId());
        assertEquals("signer_1", firstView.requiredNewIdentitySlot().getId());
        // Without an authenticated identity there is nobody the signature could belong to.
        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> sign("Ada Beispiel"));

        var second = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, signAs("signer_1", "Ada Beispiel"));
        assertTrue(second.isHandoff());
        assertNull(second.getIdentityId());
        assertEquals("zwei@example.test", second.getCommunicationRequest().recipientEmailAddress());
        applyAssignment(second);
        assertEquals("signer_2", node.getCustomerTaskView(customerContext()).requiredNewIdentitySlot().getId());

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, signAs("signer_2", "Ida Beispiel"));
        var signatureData = SimpleSignatureSupport.entries(completed.getNodeData(), "signatures");
        assertEquals(List.of("signer_1", "signer_2"), signatureData.stream().map(entry -> entry.get("identityId")).toList());
        assertEquals(List.of("Email", "Email"), signatureData.stream().map(entry -> entry.get("identityType")).toList());
    }

    @Test
    void repeatedExecutionReusesTheIdentityOfAnEarlierNewSigner() throws Exception {
        configuration.recipients = List.of(newRecipient("first", "eins@example.test"), recipient("second"));

        var first = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, node.init(initContext()));

        assertEquals("first", first.getIdentityId());
        assertEquals("first", first.getCommunicationRequest().recipientIdentityId());
        applyAssignment(first);
        var view = node.getCustomerTaskView(customerContext());
        assertEquals("first", view.requiredExistingIdentityId());
        assertNull(view.requiredNewIdentitySlot());
        assertEquals("second", assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, sign("Ada Beispiel")).getIdentityId());
    }

    @Test
    void newSignerCannotOpenTheTaskBeforeStaffHaveSentTheInvitation() throws Exception {
        configuration.recipients = List.of(newRecipient("signer_1", "eins@example.test"));
        configuration.messageConfig.executionType = SemiAutomaticMessageConfig.LayoutConfig.EXECUTION_TYPE_MANUAL;
        configuration.messageConfig.manualContent = new SemiAutomaticMessageConfig.ManualContent();
        task.setNodeData(PREPARED).setRuntimeData(Map.of());
        var staff = new ProcessNodeExecutionContextUIStaff<>(logger, processNode, instance, task, null,
                new UserEntity().setId("staff"), configuration, executionData);

        assertThrows(ResponseException.class, () -> node.getCustomerTaskView(customerContext()));
        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> signAs("signer_1", "Ada Beispiel"));
        var recipientList = node.getStaffTaskView(staff).layout()
                .findChild("signature-recipients", RichTextContentElement.class).orElseThrow().getContent();
        assertTrue(recipientList.contains("1. Titel signer\\_1 (Einladung an eins@example\\.test)"), recipientList);

        var message = new AuthoredElementValues().putLiteral("invitation-subject", "Betreff").putLiteral("invitation-body", "Text");
        applyAssignment(assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class,
                node.onEventFromStaffTaskView(staff, message, "send").orElseThrow()));

        assertEquals("signer_1", node.getCustomerTaskView(customerContext()).requiredNewIdentitySlot().getId());
        // The new signer has no assigned identity, but staff must not be able to send the request a second time.
        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(staff, message, "send"));
    }

    @Test
    void newSignersNeedAConfirmedAddressAValidInvitationAndTheirOwnKey() {
        var unconfirmed = newRecipient("signer_1", "eins@example.test");
        unconfirmed.newRecipient.identities.getFirst().setRequiresMailConfirmation(false);
        assertInvalid("Eintrag 2: Aktivieren Sie „E-Mail-Adresse bestätigen lassen“.", recipient("first"), unconfirmed);

        var allowedDomain = newRecipient("signer_1", "eins@example.test");
        allowedDomain.newRecipient.identities.getFirst().setRequiresMailConfirmation(false).setAllowedMailAddresses(List.of("*@example.test"));
        configuration.recipients = List.of(allowedDomain);
        assertNull(node.validateConfiguration(validationContext()));

        assertInvalid("Eintrag 1: Geben Sie eine gültige E-Mail-Adresse", newRecipient("signer_1", "ungültig"));
        assertInvalid("Eintrag 1: Vergeben Sie einen Schlüssel", newRecipient("signer 1", "eins@example.test"));
        assertInvalid("Verwenden Sie jede unterzeichnende Identität", recipient("first"), newRecipient("first", "eins@example.test"));
    }

    @Test
    void announcesOnlyTheIdentitiesOfNewSigners() {
        configuration.recipients = List.of(recipient("first"), newRecipient("signer_1", "eins@example.test"));

        var identities = node.getMetadata(processNode, configuration, ProcessNodeDefinitionMetadata.empty()).forwardedIdentities();

        assertEquals(List.of("signer_1"), identities.stream().map(identity -> identity.identityId()).toList());
    }

    private void assertInvalid(String message, SimpleSignatureRequestActionNodeV1Config.Recipient... recipients) {
        configuration.recipients = List.of(recipients);
        var errors = node.validateConfiguration(validationContext()).get("recipients");
        assertTrue(errors.getFirst().startsWith(message), errors.getFirst());
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(initContext()));
    }

    private ProcessNodeConfigurationValidationContext<SimpleSignatureRequestActionNodeV1Config> validationContext() {
        return new ProcessNodeConfigurationValidationContext<>(processNode, configuration, new DerivedRuntimeElementData(),
                ProcessNodeConfigurationValidationPhase.Authoring);
    }

    @ParameterizedTest
    @EnumSource(ProcessNodeConfigurationValidationPhase.class)
    void rejectsDuplicateIdentitiesDuringAuthoringAndExecution(ProcessNodeConfigurationValidationPhase phase) {
        configuration.recipients = List.of(recipient("first"), recipient("first"));
        var context = new ProcessNodeConfigurationValidationContext<>(processNode, configuration,
                new DerivedRuntimeElementData(), phase);
        assertTrue(node.validateConfiguration(context).containsKey("recipients"));
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(initContext()));
    }

    @Test
    void keepsRecipientSelectionUniqueAndRestrictsReviewSuggestionsToTaskEditors() throws Exception {
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(1), new ProcessVersionEntity().setProcessVersion(2), processNode));
        var recipient = layout.findChild("identityId", ProcessIdentityIdInputElement.class).orElseThrow();
        var selection = layout.findChild("manual_assignment_selection", DomainAndUserSelectInputElement.class).orElseThrow();

        assertEquals(Boolean.TRUE, recipient.getUniqueAcrossRows());
        assertEquals(List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK),
                selection.getProcessAccessConstraint().getRequiredPermissions());
    }

    @Test
    void removesRecipientAndAssignmentReferencesOnExport() {
        var authored = new AuthoredElementValues();
        authored.putLiteral("recipients", List.of());
        var id = SemiAutomaticMessageConfig.ManualContent.ASSIGNMENT_FIELD_ID;
        authored.putLiteral(id, Map.of());
        authored.putLiteral(AssignmentContextPreset.selectionId(id), List.of(Map.of("type", "team", "id", "17")));
        authored.putLiteral(AssignmentContextPreset.generalId(id), "uninvolvedUser");
        authored.putLiteral(AssignmentContextPreset.repeatId(id), "previousIterationAssignee");
        authored.putLiteral(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_1, 1);
        authored.putLiteral(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_2, 2);
        authored.putLiteral("attachmentSetDataKeys", List.of("contract"));
        authored.putLiteral("successHint", "Bitte bewahren Sie Ihre Vorgangskennung auf.");
        assertEquals(Map.of("attachmentSetDataKeys", authored.get("attachmentSetDataKeys"),
                        "successHint", authored.get("successHint")),
                node.cleanConfigurationForExport(authored));
    }

    private static SimpleSignatureRequestActionNodeV1Config.Recipient recipient(String identityId) {
        var recipient = new SimpleSignatureRequestActionNodeV1Config.Recipient();
        recipient.identityId = identityId;
        return recipient;
    }

    private static SimpleSignatureRequestActionNodeV1Config.Recipient newRecipient(String key, String emailAddress) {
        var recipient = new SimpleSignatureRequestActionNodeV1Config.Recipient();
        recipient.recipientMode = RecipientIdentityConfig.MODE_NEW;
        recipient.newRecipient = new RecipientIdentityConfig.NewRecipient();
        recipient.newRecipient.emailAddress = emailAddress;
        recipient.newRecipient.identities = List.of(new IdentityConfigElementSlot(key, "Titel " + key, null, true, false, List.of())
                .setRequiresMailConfirmation(true));
        return recipient;
    }

    private ProcessNodeExecutionInitContext<SimpleSignatureRequestActionNodeV1Config> initContext() {
        return new ProcessNodeExecutionInitContext<>(logger, processNode, instance, task, null, executionData, configuration);
    }

    private ProcessNodeExecutionContextUICustomer<SimpleSignatureRequestActionNodeV1Config> customerContext() {
        return new ProcessNodeExecutionContextUICustomer<>(logger, processNode, instance, task, null, null, configuration, null, new ProcessExecutionData());
    }

    private Object sign(String name) throws Exception {
        return sign(name, customerContext());
    }

    /** Signs with an identity that was just given and stores it afterwards, as the platform does. */
    private Object signAs(String key, String name) throws Exception {
        var identity = new IdentityData(null, key, IdentityType.Email, null, null, null, key + "@example.test", Map.of(), null, Map.of())
                .withTitle("Titel " + key);
        var result = sign(name, new ProcessNodeExecutionContextUICustomer<>(logger, processNode, instance, task, null, null,
                configuration, null, new ProcessExecutionData(), identity));
        instance.getIdentities().put(key, identity);
        return result;
    }

    private Object sign(String name, ProcessNodeExecutionContextUICustomer<SimpleSignatureRequestActionNodeV1Config> context) throws Exception {
        var values = new EffectiveElementValues();
        values.put("signer-name", name);
        return node.onEventFromCustomerTaskView(context, new AuthoredElementValues(),
                new DerivedRuntimeElementData().setEffectiveValues(values), "sign").orElseThrow();
    }

    private void applyAssignment(ProcessNodeExecutionResultTaskAssignedCustomer result) {
        task.setAssignedCustomerIdentityId(result.getIdentityId()).setNodeData(result.getNodeData())
                .setRuntimeData(result.getRuntimeData());
    }
}
