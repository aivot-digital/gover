package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.dataObject.services.DataObjectItemService;
import de.aivot.prosuna.backend.dataObject.services.DataObjectSchemaService;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElement;
import de.aivot.prosuna.backend.communication.models.CommunicationMessageCallToAction;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.LinkButtonContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessIdentityIdInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RichTextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.uiPresets.RecipientIdentityConfig;
import de.aivot.prosuna.backend.elements.uiPresets.SemiAutomaticMessageConfig;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.models.PaymentItem;
import de.aivot.prosuna.backend.payment.models.PaymentPayload;
import de.aivot.prosuna.backend.payment.services.PaymentTaskAttemptService;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.repositories.PaymentProviderRepository;
import de.aivot.prosuna.backend.payment.services.PaymentPayloadCreationService;
import de.aivot.prosuna.backend.payment.services.PaymentProviderDefinitionsService;
import de.aivot.prosuna.backend.payment.services.PaymentTransactionService;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.DataObjectJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.plugins.core.v1.payment.models.GiroPayCallbackResponse;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultExternalCall;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultNoop;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultPaymentRequested;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskUpdated;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUICustomer;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PaymentRequestActionNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 123;
    private static final Long PROCESS_INSTANCE_ID = 99L;
    private static final Long TASK_ID = 456L;
    private static final String RECIPIENT_IDENTITY_ID = "applicant";

    private PaymentPayloadCreationService paymentPayloadCreationService;
    private PaymentTransactionService paymentTransactionService;
    private PaymentProviderRepository paymentProviderRepository;
    private PaymentProviderDefinitionsService paymentProviderDefinitionsService;
    private AssignmentContextAssigneeResolverService assignmentContextAssigneeResolverService;
    private VDepartmentShadowedService vDepartmentShadowedService;
    private ProcessInstanceTaskRepository processInstanceTaskRepository;
    private PaymentTaskAttemptService paymentTaskAttemptService;
    private PaymentRequestActionNodeV1 node;

    @BeforeEach
    void setUp() {
        paymentPayloadCreationService = mock(PaymentPayloadCreationService.class);
        paymentTransactionService = mock(PaymentTransactionService.class);
        paymentProviderRepository = mock(PaymentProviderRepository.class);
        paymentProviderDefinitionsService = mock(PaymentProviderDefinitionsService.class);
        assignmentContextAssigneeResolverService = mock(AssignmentContextAssigneeResolverService.class);
        vDepartmentShadowedService = mock(VDepartmentShadowedService.class);
        processInstanceTaskRepository = mock(ProcessInstanceTaskRepository.class);
        paymentTaskAttemptService = spy(new PaymentTaskAttemptService(processInstanceTaskRepository, paymentTransactionService));
        node = new PaymentRequestActionNodeV1(
                paymentPayloadCreationService,
                paymentTransactionService,
                paymentProviderRepository,
                paymentProviderDefinitionsService,
                new TemplateRenderService(new JavascriptEngineFactoryService(List.of())),
                prosunaConfig(),
                JsonMapperTestUtils.createMapper(),
                assignmentContextAssigneeResolverService,
                vDepartmentShadowedService,
                paymentTaskAttemptService
        );
    }

    @Test
    void deadlineDefinitionsFollowTheAuthoredDispatchMode() {
        var config = new PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig();
        assertEquals(List.of("payment"), node.getDeadlines(config).stream().map(definition -> definition.key()).toList());
        config.messageConfig = new SemiAutomaticMessageConfig.LayoutConfig();
        config.messageConfig.executionType = "manual";
        assertEquals(List.of("messageDispatch", "payment"), node.getDeadlines(config).stream().map(definition -> definition.key()).toList());
        assertEquals("message_dispatch_overdue", node.getDeadlines(config).getFirst().port().key());
        config.messageConfig.executionType = "automatic";
        assertEquals(List.of("payment"), node.getDeadlines(config).stream().map(definition -> definition.key()).toList());
    }

    @Test
    void configurationLayout_ExposesIdentityPaymentAndBothExecutionModes() throws Exception {
        var layout = node.getConfigurationLayout(configurationLayoutContext());

        var recipient = layout.findChild(
                PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig.RECIPIENT_IDENTITY_ID_FIELD_ID,
                ProcessIdentityIdInputElement.class
        ).orElseThrow();
        assertEquals("Empfangende Identität", recipient.getLabel());
        assertEquals("existing", node.getInitialConfiguration().getLiteral(RecipientIdentityConfig.MODE_FIELD_ID));
        assertTrue(recipient.getHint().contains("hinterlegten Zustellweg"));
        assertTrue(layout.findChild(
                PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig.PAYMENT_FIELD_ID,
                PaymentConfigElement.class
        ).isPresent());

        var executionType = layout.findChild(
                SemiAutomaticMessageConfig.LayoutConfig.EXECUTION_TYPE_FIELD_ID,
                SelectInputElement.class
        ).orElseThrow();
        assertEquals(List.of(
                SelectInputElementOption.of("automatic", "Automatisch versenden"),
                SelectInputElementOption.of("manual", "Vor Versand prüfen und bearbeiten")
        ), executionType.getOptions());

        var automaticGroup = layout.findChild(
                SemiAutomaticMessageConfig.AutomaticContent.GROUP_ID,
                GroupLayoutElement.class
        ).orElseThrow();
        var manualGroup = layout.findChild(
                SemiAutomaticMessageConfig.ManualContent.GROUP_ID,
                GroupLayoutElement.class
        ).orElseThrow();
        assertNotNull(automaticGroup.getVisibility());
        assertNotNull(manualGroup.getVisibility());
        for (var fieldId : List.of(
                SemiAutomaticMessageConfig.AutomaticContent.CONTENT_FIELD_ID,
                SemiAutomaticMessageConfig.ManualContent.CONTENT_FIELD_ID
        )) {
            var message = layout.findChild(fieldId, RichTextInputElement.class).orElseThrow();
            assertTrue(message.getHint().contains("Der Link zur Zahlung wird automatisch ergänzt."));
        }

        var group = layout.findChild(
                SemiAutomaticMessageConfig.ManualContent.ASSIGNMENT_FIELD_ID,
                AssignmentContextPreset.class
        ).orElseThrow();
        var assignment = group.findChild(AssignmentContextPreset.selectionId(group.getId()),
                DomainAndUserSelectInputElement.class).orElseThrow();
        assertEquals(List.of("orgUnit", "team", "user"), assignment.getAllowedTypes());
        assertEquals(PROCESS_ID, assignment.getProcessAccessConstraint().getProcessId());
        assertEquals(PROCESS_VERSION, assignment.getProcessAccessConstraint().getProcessVersion());
        assertEquals(
                List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK),
                assignment.getProcessAccessConstraint().getRequiredPermissions()
        );
    }

    @Test
    void metadata_DescribesAutomaticAndSemiAutomaticExecution() {
        assertArrayEquals(
                new ProcessNodeExecutionType[]{
                        ProcessNodeExecutionType.Automatic,
                        ProcessNodeExecutionType.SemiAutomatic
                },
                node.getExecutionTypes()
        );
        assertEquals("Fordert eine Online-Zahlung an und wartet auf die Zahlungsbestätigung.", node.getAbstract());
        var paidPort = node.getPorts(nodeConfiguration(paymentConfig(UUID.randomUUID()), "automatic")).getFirst();
        assertEquals("paid", paidPort.key());
        assertEquals("Zahlung bestätigt", paidPort.label());
    }

    @Test
    void outputs_MatchAllProducedNodeDataKeys() {
        var outputs = node.getOutputs();

        assertEquals(List.of(
                "recipientIdentityId",
                "paymentUrl",
                "paymentProviderName",
                "paymentTransactionKey",
                "paymentPurpose",
                "paymentDescription",
                "paymentTotal",
                "paymentStatus",
                "paymentDetails"
        ), outputs.stream().map(output -> output.key()).toList());

        var outputTypes = outputs.stream().collect(java.util.stream.Collectors.toMap(
                output -> output.key(),
                output -> output.typeDefinition()
        ));
        assertEquals("string", outputTypes.get("recipientIdentityId"));
        assertEquals("number", outputTypes.get("paymentTotal"));
        assertEquals("\"INITIAL\" | \"PAYED\" | \"FAILED\" | \"CANCELED\"", outputTypes.get("paymentStatus"));
        assertTrue(outputTypes.get("paymentDetails").startsWith("{ transactionUrl:"));
    }

    @Test
    void initAutomatic_RendersTemplatesSendsToIdentityAndRequestsPayment() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var paymentConfig = paymentConfig(paymentProviderKey);
        var configuration = nodeConfiguration(paymentConfig, "automatic");
        configuration.messageConfig.automaticContent.signatureDepartmentId = 17;
        var signatureDepartment = new VDepartmentShadowedEntity().setId(17).setName("Bürgerbüro");
        var paymentProvider = paymentProvider(paymentProviderKey);
        var paymentPayload = paymentPayload();
        var transaction = paymentTransaction(paymentProviderKey, XBezahldienstStatus.INITIAL)
                .setRedirectUrl("https://example.test/process/instance-access/tasks/task-access");
        var processData = new ProcessExecutionData().addProcessData(Map.of("name", "Ada"));
        var identity = recipientIdentity();

        when(paymentProviderRepository.findById(paymentProviderKey)).thenReturn(Optional.of(paymentProvider));
        when(vDepartmentShadowedService.retrieve(17)).thenReturn(Optional.of(signatureDepartment));
        when(paymentPayloadCreationService.createRequest(
                eq(paymentConfig), any(DerivedRuntimeElementData.class), same(processData)
        )).thenReturn(Optional.of(paymentPayload));
        var prepared = new PaymentTransactionEntity().setKey("tx-1").setPaymentRequest(paymentRequest());
        when(paymentTransactionService.prepare(
                paymentProvider, paymentPayload, "https://example.test/process/instance-access/tasks/task-access"
        )).thenReturn(prepared);
        when(paymentTransactionService.initiate(same(paymentProvider), same(prepared))).thenReturn(transaction);
        var result = assertInstanceOf(
                ProcessNodeExecutionResultPaymentRequested.class,
                node.init(context(configuration, processData, processInstance(identity), task()))
        );
        assertTrue(node.runsOutsideTransaction());
        verify(paymentTaskAttemptService).logOpenEarlierPayments(any(), any());
        assertEquals("payment", result.getNewDeadlineKey());

        assertEquals("tx-1", result.getTransactionKey());
        assertEquals("Stadtkasse", result.getPaymentProviderName());
        assertEquals("tx-1", result.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY));
        assertEquals("request-1", result.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID));
        assertEquals(paymentPayload, result.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD));
        assertEquals(RECIPIENT_IDENTITY_ID, result.getNodeData().get("recipientIdentityId"));
        assertEquals("https://example.test/process/instance-access/tasks/task-access", result.getNodeData().get("paymentUrl"));
        assertEquals("INITIAL", result.getNodeData().get("paymentStatus"));
        assertNull(result.getProcessData());

        var communicationRequest = result.getCommunicationRequest();
        assertNotNull(communicationRequest);
        assertEquals(RECIPIENT_IDENTITY_ID, communicationRequest.recipientIdentityId());
        assertEquals("communicationResult", communicationRequest.nodeDataOutputKey());
        assertEquals("Zahlung für Ada", communicationRequest.message().subject());
        assertEquals("Hallo Ada", communicationRequest.message().body());
        assertEquals("Hallo **Ada**", communicationRequest.message().markdownBody());
        assertSame(signatureDepartment, communicationRequest.message().signatureDepartment());
        assertEquals(
                List.of(new CommunicationMessageCallToAction(
                        "Zahlung durchführen",
                        "https://example.test/process/instance-access/tasks/task-access"
                )),
                communicationRequest.message().callToActions()
        );
        verify(assignmentContextAssigneeResolverService, never()).resolveAssignee(
                any(), any(), any(), any(), any(), any(), any(), any(), any()
        );
    }

    @Test
    void missingSignatureDepartmentFailsBeforeCreatingPaymentTransaction() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var paymentConfig = paymentConfig(paymentProviderKey);
        var configuration = nodeConfiguration(paymentConfig, "automatic");
        configuration.messageConfig.automaticContent.signatureDepartmentId = 404;
        when(paymentProviderRepository.findById(paymentProviderKey))
                .thenReturn(Optional.of(paymentProvider(paymentProviderKey)));
        when(vDepartmentShadowedService.retrieve(404)).thenReturn(Optional.empty());

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(
                        configuration,
                        new ProcessExecutionData(),
                        processInstance(recipientIdentity()),
                        task()
                ))
        );

        assertEquals(
                "Die Organisationseinheit 404 für die E-Mail-Signatur wurde nicht gefunden.",
                exception.getMessage()
        );
        verify(paymentTransactionService, never()).prepare(any(), any(), any());
        verify(paymentPayloadCreationService, never()).createRequest(any(), any(), any());
    }

    @Test
    void initManual_CalculatesAndStoresPaymentWithoutCreatingTransactionOrSendingMessage() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var paymentConfig = paymentConfig(paymentProviderKey);
        var configuration = nodeConfiguration(paymentConfig, "manual");
        var paymentPayload = paymentPayload();
        var identity = recipientIdentity();
        var processData = new ProcessExecutionData().addProcessData(Map.of("name", "Ada"));

        when(paymentProviderRepository.findById(paymentProviderKey))
                .thenReturn(Optional.of(paymentProvider(paymentProviderKey)));
        when(paymentPayloadCreationService.createRequest(
                eq(paymentConfig), any(DerivedRuntimeElementData.class), same(processData)
        )).thenReturn(Optional.of(paymentPayload));
        when(assignmentContextAssigneeResolverService.resolveAssignee(
                eq(PROCESS_ID),
                eq(PROCESS_VERSION),
                eq(PROCESS_INSTANCE_ID),
                eq(NODE_ID),
                eq(TASK_ID),
                isNull(),
                eq("owner-by-then"),
                same(configuration.messageConfig.manualContent.assignmentContext),
                eq(List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK))
        )).thenReturn(Optional.of("staff-1"));

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskAssigned.class,
                node.init(context(configuration, processData, processInstance(identity), task()))
        );
        assertEquals("messageDispatch", result.getNewDeadlineKey());

        // Staff can reassign the instance until the assignment is stored.
        verifyNoInteractions(assignmentContextAssigneeResolverService);
        result.selectAssignee(processInstance(identity).setAssignedUserId("owner-by-then"));
        assertEquals("staff-1", result.getAssignedUserId());
        assertEquals("Im verantwortlichen Personenkreis wurde keine berechtigte Person gefunden, die die Zahlungsaufforderung bearbeiten kann.",
                assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> result.selectAssignee(processInstance(identity))).getMessage());
        assertEquals(paymentPayload, result.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD));
        assertNull(result.getProcessData());
        assertNull(result.getCommunicationRequest());
        verify(paymentPayloadCreationService).createRequest(
                eq(paymentConfig), any(DerivedRuntimeElementData.class), same(processData)
        );
        verify(paymentTransactionService, never()).prepare(any(), any(), any());
    }

    @Test
    void staffTask_DefaultDataUsesResolvedManualMessageValues() throws Exception {
        var configuration = nodeConfiguration(paymentConfig(UUID.randomUUID()), "manual");
        var processData = new ProcessExecutionData().addProcessData(Map.of("name", "Ada"));
        var paymentPayload = paymentPreviewPayload();
        var persistedPaymentPayload = JsonMapperTestUtils
                .createMapper()
                .convertValue(paymentPayload, Map.class);
        var context = staffContext(
                configuration,
                processData,
                processInstance(recipientIdentity()),
                task(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, persistedPaymentPayload), Map.of(), Map.of())
        );

        var view = node.getStaffTaskView(context);
        var layout = assertInstanceOf(GroupLayoutElement.class, view.layout());
        var root = layout;
        assertEquals(
                List.of("payment-information", "subject", "body"),
                root.getChildren().stream().map(element -> element.getId()).toList()
        );
        var paymentInformation = layout
                .findChild("payment-information", RichTextContentElement.class)
                .orElseThrow();
        assertEquals(
                """
                        # Zahlungsinformationen

                        **Verwendungszweck:** Gebührenbescheid AZ-123

                        **Beschreibung:** Gebühren für die Bearbeitung

                        **Zahlungspositionen:**

                        - Verwaltungsgebühr: 11,90 Euro inkl. 19,00 % Steuern
                        - Porto: 2,00 Euro

                        **Gesamtbetrag:** 13,90 Euro inkl. Steuern
                        """,
                paymentInformation.getContent()
        );
        assertTrue(Boolean.TRUE.equals(layout.findChild("subject", TextInputElement.class).orElseThrow().getRequired()));
        var message = layout.findChild("body", RichTextInputElement.class).orElseThrow();
        assertTrue(Boolean.TRUE.equals(message.getRequired()));
        assertEquals("Nachricht", message.getLabel());
        assertTrue(message.getHint().contains("Der Link zur Zahlung wird automatisch ergänzt."));
        assertEquals(
                List.of(new TaskViewEvent("Zahlungsaufforderung versenden", "send")),
                view.events()
        );

        var defaults = view.data();
        assertEquals("Entwurf für Ada", defaults.getLiteral("subject"));
        assertEquals("Bitte Ada prüfen", defaults.getLiteral("body"));
        verify(paymentPayloadCreationService, never()).createRequest(any(), any(), any());
        verify(paymentTransactionService, never()).prepare(any(), any(), any());
    }

    @Test
    void staffTaskView_ShowsAllFourTaxRateDecimals() throws Exception {
        var configuration = nodeConfiguration(paymentConfig(UUID.randomUUID()), "manual");
        var item = new PaymentItem();
        item.setDescription("Gebühr");
        item.setQuantity(1L);
        item.setNetPrice(new BigDecimal("10000.00"));
        item.setTaxRate(new BigDecimal("7.1234"));
        var paymentPayload = new PaymentPayload()
                .setPurpose("Gebührenbescheid AZ-123")
                .setDescription("Gebühren für die Bearbeitung")
                .setTotal(item.getTotalPrice())
                .setPaymentItems(List.of(item));
        var persistedPaymentPayload = JsonMapperTestUtils
                .createMapper()
                .convertValue(paymentPayload, Map.class);
        var context = staffContext(
                configuration,
                new ProcessExecutionData().addProcessData(Map.of("name", "Ada")),
                processInstance(recipientIdentity()),
                task(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, persistedPaymentPayload), Map.of(), Map.of())
        );

        var layout = assertInstanceOf(GroupLayoutElement.class, node.getStaffTaskView(context).layout());
        var paymentInformation = layout
                .findChild("payment-information", RichTextContentElement.class)
                .orElseThrow();

        assertTrue(paymentInformation.getContent().contains("- Gebühr: 10.712,34 Euro inkl. 7,1234 % Steuern"));
    }

    @Test
    void staffTaskView_ShowsPaymentDetailsAsTyped() throws Exception {
        var configuration = nodeConfiguration(paymentConfig(UUID.randomUUID()), "manual");
        var item = new PaymentItem();
        item.setDescription("<b>Gebühr</b>");
        item.setQuantity(1L);
        item.setNetPrice(new BigDecimal("10.00"));
        item.setTaxRate(BigDecimal.ZERO);
        // Purpose and descriptions can come from process data, which includes customer input.
        var paymentPayload = new PaymentPayload()
                .setPurpose("[Jetzt zahlen](https://evil.example)")
                .setDescription("**Dringend**\n# Hinweis")
                .setTotal(item.getTotalPrice())
                .setPaymentItems(List.of(item));
        var context = staffContext(
                configuration,
                new ProcessExecutionData(),
                processInstance(recipientIdentity()),
                task(Map.of(
                        PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD,
                        JsonMapperTestUtils.createMapper().convertValue(paymentPayload, Map.class)
                ), Map.of(), Map.of())
        );

        var layout = assertInstanceOf(GroupLayoutElement.class, node.getStaffTaskView(context).layout());
        var html = MarkdownRenderer.renderHtml(layout
                .findChild("payment-information", RichTextContentElement.class)
                .orElseThrow()
                .getContent());

        assertTrue(html.contains("<strong>Verwendungszweck:</strong> [Jetzt zahlen](<a rel=\"nofollow\" href=\"https://evil.example\">https://evil.example</a>)"));
        assertTrue(html.contains("<strong>Beschreibung:</strong> **Dringend**<br />\n# Hinweis"));
        assertTrue(html.contains("<li>&lt;b&gt;Gebühr&lt;/b&gt;: 10,00 Euro</li>"));
        assertFalse(html.contains(">Jetzt zahlen</a>"));
    }

    @Test
    void staffTask_SendCreatesPaymentAndSendsEditedMessageWithoutRenderingAgain() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var paymentConfig = paymentConfig(paymentProviderKey);
        var configuration = nodeConfiguration(paymentConfig, "manual");
        var paymentProvider = paymentProvider(paymentProviderKey);
        var paymentPayload = paymentPayload();
        var transaction = paymentTransaction(paymentProviderKey, XBezahldienstStatus.INITIAL);
        var processData = new ProcessExecutionData().addProcessData(Map.of("name", "Ada"));
        var identity = recipientIdentity();
        var task = task(
                Map.of(
                        "existing", "runtime",
                        PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, paymentPayload
                ),
                Map.of(),
                Map.of()
        );

        when(paymentProviderRepository.findById(paymentProviderKey)).thenReturn(Optional.of(paymentProvider));
        var prepared = new PaymentTransactionEntity().setKey("tx-1").setPaymentRequest(paymentRequest());
        when(paymentTransactionService.prepare(
                paymentProvider, paymentPayload, "https://example.test/process/instance-access/tasks/task-access"
        )).thenReturn(prepared);
        when(paymentTransactionService.initiate(same(paymentProvider), same(prepared))).thenReturn(transaction);
        var update = authored(
                "subject", "Bearbeitet {{ $.name }}",
                "body", "Manuell **{{ $.name }}**"
        );
        var event = assertInstanceOf(
                ProcessNodeExecutionResultExternalCall.class,
                node.onEventFromStaffTaskView(
                        staffContext(configuration, processData, processInstance(identity), task),
                        update,
                        "send"
                ).orElseThrow()
        );
        // The event stores the inputs and the payment data, but only the call creates a payment.
        verifyNoInteractions(paymentTransactionService);
        assertNull(event.getProcessData());
        assertNull(event.getCommunicationRequest());
        assertEquals(paymentPayload, event.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD));
        assertFalse(event.getRuntimeData().containsKey(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY));
        task.setRuntimeData(event.getRuntimeData());

        var result = assertInstanceOf(
                ProcessNodeExecutionResultPaymentRequested.class,
                event.getCall().run(context(configuration, processData, processInstance(identity), task))
        );
        assertEquals("payment", result.getNewDeadlineKey());
        assertNull(result.getProcessData());

        assertEquals(Boolean.TRUE, result.getClearCurrentlyAssignedUser());
        var communicationRequest = result.getCommunicationRequest();
        assertNotNull(communicationRequest);
        assertEquals(RECIPIENT_IDENTITY_ID, communicationRequest.recipientIdentityId());
        assertEquals("Bearbeitet {{ $.name }}", communicationRequest.message().subject());
        assertEquals("Manuell {{ $.name }}", communicationRequest.message().body());
        assertEquals(
                List.of(new CommunicationMessageCallToAction(
                        "Zahlung durchführen",
                        "https://example.test/process/instance-access/tasks/task-access"
                )),
                communicationRequest.message().callToActions()
        );
        assertEquals("runtime", result.getRuntimeData().get("existing"));
        var savedStaffData = assertInstanceOf(
                AuthoredElementValues.class,
                result.getRuntimeData().get(ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY)
        );
        assertEquals("Bearbeitet {{ $.name }}", savedStaffData.getLiteral("subject"));
        assertEquals("Manuell **{{ $.name }}**", savedStaffData.getLiteral("body"));
        verify(paymentPayloadCreationService, never()).createRequest(any(), any(), any());
    }

    /** The task can wait for staff for days, and the link of the earlier attempt can be paid meanwhile. */
    @Test
    void staffTask_SendUsesAnEarlierPaymentThatWasPaidWhileTheTaskWaited() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var configuration = nodeConfiguration(paymentConfig(paymentProviderKey), "manual");
        when(paymentProviderRepository.findById(paymentProviderKey)).thenReturn(Optional.of(paymentProvider(paymentProviderKey)));
        var earlierAttempt = task(
                Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1"),
                Map.of("paymentStatus", "INITIAL", "paymentTransactionKey", "tx-1"),
                Map.of()
        ).setId(TASK_ID - 1).setStatus(ProcessTaskStatus.Restarted);
        var paidAttempt = new PaymentTaskAttemptService.PaidAttempt(earlierAttempt, paymentTransaction(paymentProviderKey, XBezahldienstStatus.PAYED));
        var task = task(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, paymentPayload()), Map.of(), Map.of())
                .setRestartForTaskId(earlierAttempt.getId());
        var instance = processInstance(recipientIdentity());
        var event = assertInstanceOf(ProcessNodeExecutionResultExternalCall.class, node.onEventFromStaffTaskView(
                staffContext(configuration, new ProcessExecutionData(), instance, task),
                authored("subject", "Betreff", "body", "Inhalt"),
                "send"
        ).orElseThrow());
        doReturn(Optional.of(paidAttempt)).when(paymentTaskAttemptService).findPaidEarlierAttempt(task);

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                event.getCall().run(context(configuration, new ProcessExecutionData(), instance, task)));

        assertEquals("paid", result.getViaPort());
        assertNull(result.getCommunicationRequest());
        assertNull(result.getProcessData());
        assertEquals("tx-1", result.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY));
        assertEquals("PAYED", result.getNodeData().get("paymentStatus"));
        verify(paymentTaskAttemptService).logReuse(any(), same(paidAttempt));
        verify(paymentTransactionService, never()).store(any());
        verify(paymentTransactionService, never()).initiate(any(), any());
    }

    /** The calculation of the payment can wait for a request of a script, and the earlier link stays payable meanwhile. */
    @Test
    void initAutomatic_UsesAnEarlierPaymentThatIsConfirmedDuringTheCalculation() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var earlierPayment = paymentTransaction(paymentProviderKey, XBezahldienstStatus.INITIAL);
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(earlierPayment));
        when(processInstanceTaskRepository.findById(TASK_ID - 1)).thenReturn(Optional.of(task(
                Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1"),
                Map.of("paymentStatus", "INITIAL", "paymentTransactionKey", "tx-1"),
                Map.of()
        ).setId(TASK_ID - 1).setStatus(ProcessTaskStatus.Restarted)));
        when(paymentProviderRepository.findById(paymentProviderKey)).thenReturn(Optional.of(paymentProvider(paymentProviderKey)));
        when(paymentPayloadCreationService.createRequest(any(), any(), any())).thenAnswer(call -> {
            earlierPayment.getPaymentInformation().setStatus(XBezahldienstStatus.PAYED);
            return Optional.of(paymentPayload());
        });
        when(paymentTransactionService.prepare(any(), any(), any()))
                .thenReturn(new PaymentTransactionEntity().setKey("tx-2").setPaymentRequest(paymentRequest()));

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context(
                nodeConfiguration(paymentConfig(paymentProviderKey), "automatic"), new ProcessExecutionData(),
                processInstance(recipientIdentity()), task().setRestartForTaskId(TASK_ID - 1))));

        assertEquals("paid", result.getViaPort());
        assertNull(result.getCommunicationRequest());
        assertEquals("tx-1", result.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY));
        assertEquals("PAYED", result.getNodeData().get("paymentStatus"));
        verify(paymentTaskAttemptService).logReuse(any(), any());
        verify(paymentTransactionService, never()).store(any());
        verify(paymentTransactionService, never()).initiate(any(), any());
    }

    @Test
    void staffTaskView_FailsWhenPreparedPaymentIsMissing() {
        var configuration = nodeConfiguration(paymentConfig(UUID.randomUUID()), "manual");

        var exception = assertThrows(
                ResponseException.class,
                () -> node.getStaffTaskView(staffContext(
                        configuration,
                        new ProcessExecutionData(),
                        processInstance(recipientIdentity()),
                        task()
                ))
        );
        assertEquals("Für diese Zahlungsaufforderung liegen keine vorbereiteten Zahlungsdaten vor.", exception.getTitle());
        assertInstanceOf(ProcessNodeExecutionExceptionMissingValue.class, exception.getCause());
    }

    @Test
    void staffTaskView_FailsWhenPreparedPaymentCannotBeRead() {
        var configuration = nodeConfiguration(paymentConfig(UUID.randomUUID()), "manual");

        var exception = assertThrows(
                ResponseException.class,
                () -> node.getStaffTaskView(staffContext(
                        configuration,
                        new ProcessExecutionData(),
                        processInstance(recipientIdentity()),
                        task(
                                Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, List.of("invalid")),
                                Map.of(),
                                Map.of()
                        )
                ))
        );
        assertEquals("Die vorbereiteten Zahlungsdaten konnten nicht gelesen werden.", exception.getTitle());
        assertInstanceOf(ProcessNodeExecutionExceptionInvalidDataType.class, exception.getCause());
        assertNotNull(exception.getCause().getCause());
    }

    @Test
    void staffTask_SendFailsWhenPreparedPaymentIsMissing() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var configuration = nodeConfiguration(paymentConfig(paymentProviderKey), "manual");
        when(paymentProviderRepository.findById(paymentProviderKey))
                .thenReturn(Optional.of(paymentProvider(paymentProviderKey)));

        var exception = assertThrows(
                ProcessNodeExecutionExceptionMissingValue.class,
                () -> node.onEventFromStaffTaskView(
                        staffContext(
                                configuration,
                                new ProcessExecutionData(),
                                processInstance(recipientIdentity()),
                                task()
                        ),
                        authored("subject", "Betreff", "body", "Nachricht"),
                        "send"
                )
        );
        assertEquals("Für diese Zahlungsaufforderung liegen keine vorbereiteten Zahlungsdaten vor.", exception.getMessage());
        verify(paymentPayloadCreationService, never()).createRequest(any(), any(), any());
        verify(paymentTransactionService, never()).prepare(any(), any(), any());
    }

    @Test
    void staffTask_RejectsEmptyEditedMessageBeforeCreatingPayment() throws Exception {
        var configuration = nodeConfiguration(paymentConfig(UUID.randomUUID()), "manual");

        var exception = assertThrows(
                ResponseException.class,
                () -> node.onEventFromStaffTaskView(
                        staffContext(
                                configuration,
                                new ProcessExecutionData(),
                                processInstance(recipientIdentity()),
                                task()
                        ),
                        authored("subject", " ", "body", ""),
                        "send"
                )
        );
        var validation = assertInstanceOf(DerivedRuntimeElementData.class, exception.getDetails());
        assertEquals("Geben Sie einen Betreff für die Zahlungsaufforderung an.", validation.getElementStates().get("subject").getError());
        assertEquals("Geben Sie eine Nachricht für die Zahlungsaufforderung an.", validation.getElementStates().get("body").getError());

        verify(paymentPayloadCreationService, never()).createRequest(any(), any(), any());
        verify(paymentTransactionService, never()).prepare(any(), any(), any());
    }

    @Test
    void staffTask_RejectsUnknownEvent() {
        var configuration = nodeConfiguration(paymentConfig(UUID.randomUUID()), "manual");

        var exception = assertThrows(
                ProcessNodeExecutionExceptionUnknown.class,
                () -> node.onEventFromStaffTaskView(
                        staffContext(
                                configuration,
                                new ProcessExecutionData(),
                                processInstance(recipientIdentity()),
                                task()
                        ),
                        authored("subject", "Betreff", "body", "Nachricht"),
                        "save"
                )
        );
        var expectedMessage = "Die ausgewählte Aktion ist für diese Aufgabe nicht verfügbar. Aktion: „save“.";
        assertEquals(expectedMessage, exception.getMessage());
        var controllerException = node.unavailableStaffTaskEvent("save", authored("subject", "Betreff", "body", "Nachricht"));
        assertEquals(HttpStatus.BAD_REQUEST, controllerException.getStatus());
        assertEquals(expectedMessage, controllerException.getTitle());
        assertNull(controllerException.getDetails());
    }

    @Test
    void initAutomatic_FailsWhenRecipientIdentityIsMissing() throws Exception {
        var configuration = nodeConfiguration(paymentConfig(UUID.randomUUID()), "automatic");

        var exception = assertThrows(
                ProcessNodeExecutionExceptionMissingValue.class,
                () -> node.init(context(
                        configuration,
                        new ProcessExecutionData(),
                        processInstance(null),
                        task()
                ))
        );
        assertEquals("Die ausgewählte empfangende Identität „applicant“ ist in diesem Vorgang nicht vorhanden.", exception.getMessage());
        verify(paymentPayloadCreationService, never()).createRequest(any(), any(), any());
        verify(paymentTransactionService, never()).prepare(any(), any(), any());
    }

    @Test
    void initAutomatic_FailsWhenPaymentPayloadIsEmpty() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var paymentConfig = paymentConfig(paymentProviderKey);
        var configuration = nodeConfiguration(paymentConfig, "automatic");
        var processData = new ProcessExecutionData();

        when(paymentProviderRepository.findById(paymentProviderKey))
                .thenReturn(Optional.of(paymentProvider(paymentProviderKey)));
        when(paymentPayloadCreationService.createRequest(
                eq(paymentConfig), any(DerivedRuntimeElementData.class), same(processData)
        )).thenReturn(Optional.empty());

        assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(configuration, processData, processInstance(recipientIdentity()), task()))
        );
        verify(paymentTransactionService, never()).prepare(any(), any(), any());
    }

    @Test
    void initManual_FailsWhenPaymentPayloadIsEmptyBeforeAssigningStaff() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var paymentConfig = paymentConfig(paymentProviderKey);
        var configuration = nodeConfiguration(paymentConfig, "manual");
        var processData = new ProcessExecutionData();

        when(paymentProviderRepository.findById(paymentProviderKey))
                .thenReturn(Optional.of(paymentProvider(paymentProviderKey)));
        when(paymentPayloadCreationService.createRequest(
                eq(paymentConfig), any(DerivedRuntimeElementData.class), same(processData)
        )).thenReturn(Optional.empty());

        assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(configuration, processData, processInstance(recipientIdentity()), task()))
        );
        verify(assignmentContextAssigneeResolverService, never()).resolveAssignee(
                any(), any(), any(), any(), any(), any(), any(), any(), any()
        );
        verify(paymentTransactionService, never()).prepare(any(), any(), any());
    }

    @Test
    void initAutomatic_PreservesHelpfulPaymentPreparationErrorAndCause() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var paymentConfig = paymentConfig(paymentProviderKey);
        var cause = new PaymentException("Die Zahlungsposition 2 muss einen Steuersatz enthalten.");
        when(paymentProviderRepository.findById(paymentProviderKey))
                .thenReturn(Optional.of(paymentProvider(paymentProviderKey)));
        when(paymentPayloadCreationService.createRequest(eq(paymentConfig), any(), any())).thenThrow(cause);

        var exception = assertThrows(
                ProcessNodeExecutionExceptionUnknown.class,
                () -> node.init(context(
                        nodeConfiguration(paymentConfig, "automatic"),
                        new ProcessExecutionData(),
                        processInstance(recipientIdentity()),
                        task()
                ))
        );

        assertEquals(
                "Die Zahlungsanforderung konnte nicht vorbereitet werden: Die Zahlungsposition 2 muss einen Steuersatz enthalten.",
                exception.getMessage()
        );
        assertSame(cause, exception.getCause());
        verifyNoInteractions(paymentTransactionService);
    }

    @Test
    void initAutomatic_ReportsProviderCreationFailureWithoutDetailsAndKeepsCause() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var paymentConfig = paymentConfig(paymentProviderKey);
        var paymentProvider = paymentProvider(paymentProviderKey);
        var paymentPayload = paymentPayload();
        var cause = new PaymentException("%s", "Private provider response with 100% diagnostic content");
        when(paymentProviderRepository.findById(paymentProviderKey)).thenReturn(Optional.of(paymentProvider));
        when(paymentPayloadCreationService.createRequest(eq(paymentConfig), any(), any()))
                .thenReturn(Optional.of(paymentPayload));
        var prepared = new PaymentTransactionEntity().setKey("tx-1").setPaymentRequest(paymentRequest());
        when(paymentTransactionService.prepare(same(paymentProvider), same(paymentPayload), any())).thenReturn(prepared);
        when(paymentTransactionService.initiate(same(paymentProvider), same(prepared))).thenThrow(cause);

        var exception = assertThrows(
                ProcessNodeExecutionExceptionUnknown.class,
                () -> node.init(context(
                        nodeConfiguration(paymentConfig, "automatic"),
                        new ProcessExecutionData(),
                        processInstance(recipientIdentity()),
                        task()
                ))
        );

        assertEquals("Die Zahlung konnte beim Zahlungsanbieter nicht angelegt werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "tx-missing"})
    void resume_ReportsMissingTransactionReferenceOrTransaction(String transactionKey) {
        Map<String, Object> runtimeData = transactionKey.isEmpty()
                ? Map.of() : Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, transactionKey);

        var exception = assertThrows(
                ProcessNodeExecutionExceptionMissingValue.class,
                () -> node.resume(context(
                        nodeConfiguration(paymentConfig(UUID.randomUUID()), "automatic"),
                        new ProcessExecutionData(),
                        processInstance(recipientIdentity()),
                        task(runtimeData, Map.of(), Map.of())
                ))
        );

        assertEquals(
                transactionKey.isEmpty()
                        ? "Für diese Zahlungsaufforderung ist keine Zahlung hinterlegt."
                        : "Die hinterlegte Zahlung konnte nicht gefunden werden.",
                exception.getMessage()
        );
    }

    @Test
    void resume_ReturnsNoopWhilePaymentIsPending() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        when(paymentTransactionService.retrieve("tx-1"))
                .thenReturn(Optional.of(paymentTransaction(paymentProviderKey, XBezahldienstStatus.INITIAL)));

        var result = node.resume(context(
                nodeConfiguration(paymentConfig(paymentProviderKey), "automatic"),
                new ProcessExecutionData(),
                processInstance(recipientIdentity()),
                task(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1"), Map.of(), Map.of())
        ));
        assertNull(result.getNewDeadlineKey());

        assertInstanceOf(ProcessNodeExecutionResultNoop.class, result);
    }

    @ParameterizedTest
    @ValueSource(strings = {"automatic", "manual"})
    void init_CompletesWithThePaymentOfAnEarlierAttemptInsteadOfRequestingAgain(String executionType) throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var paymentInformation = paymentInformation(XBezahldienstStatus.PAYED);
        var transaction = paymentTransaction(paymentProviderKey, paymentInformation);
        var earlierAttempt = task(
                Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1"),
                Map.of("paymentStatus", "INITIAL", "paymentTransactionKey", "tx-1"),
                Map.of()
        ).setId(TASK_ID - 1).setStatus(ProcessTaskStatus.Restarted);
        var rerun = task().setRestartForTaskId(earlierAttempt.getId());
        var paidAttempt = new PaymentTaskAttemptService.PaidAttempt(earlierAttempt, transaction);
        doReturn(Optional.of(paidAttempt)).when(paymentTaskAttemptService).findPaidEarlierAttempt(rerun);
        var processData = new ProcessExecutionData().addProcessData(Map.of("name", "Ada"));

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.init(context(
                        nodeConfiguration(paymentConfig(paymentProviderKey), executionType),
                        processData,
                        processInstance(recipientIdentity()),
                        rerun
                ))
        );

        assertEquals("paid", result.getViaPort());
        assertNull(result.getNewDeadlineKey());
        assertNull(result.getCommunicationRequest());
        assertEquals("tx-1", result.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY));
        assertEquals("tx-1", result.getNodeData().get("paymentTransactionKey"));
        assertEquals("PAYED", result.getNodeData().get("paymentStatus"));
        assertEquals(paymentInformation, result.getNodeData().get("paymentDetails"));
        assertNull(result.getProcessData());
        verify(paymentTaskAttemptService).logReuse(any(), same(paidAttempt));
        verifyNoInteractions(paymentTransactionService, paymentPayloadCreationService, paymentProviderRepository);
    }

    @Test
    void resume_CompletesWhenPaymentIsPaid() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var paymentInformation = paymentInformation(XBezahldienstStatus.PAYED);
        when(paymentTransactionService.retrieve("tx-1"))
                .thenReturn(Optional.of(paymentTransaction(paymentProviderKey, paymentInformation)));

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.resume(context(
                        nodeConfiguration(paymentConfig(paymentProviderKey), "automatic"),
                        new ProcessExecutionData(),
                        processInstance(recipientIdentity()),
                        task(
                                Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1"),
                                Map.of("paymentStatus", "INITIAL", "paymentDetails", "initial-details"),
                                Map.of("existing", "value")
                        )
                ))
        );
        assertNull(result.getNewDeadlineKey());

        assertEquals("paid", result.getViaPort());
        assertEquals("PAYED", result.getNodeData().get("paymentStatus"));
        assertEquals(paymentInformation, result.getNodeData().get("paymentDetails"));
        assertEquals(Map.of("existing", "value"), result.getProcessData());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "Frühere Statusabfrage fehlgeschlagen")
    void resumeRecordsTheGiroCheckoutResultEvenAfterAnEarlierLookupError(String previousError) throws Exception {
        var callback = new GiroPayCallbackResponse();
        callback.setGcResultPayment("4900");
        var information = callback.toXBezahldienstePaymentInformation(paymentInformation(XBezahldienstStatus.INITIAL));
        var transaction = paymentTransaction(UUID.randomUUID(), information).setPaymentError(previousError);

        assertPaymentFailureEvent(transaction, "Die Zahlung ist fehlgeschlagen.", "External service response: 4900");
    }

    @Test
    void resumeRecordsTheProvidersCancellationDetail() throws Exception {
        var information = paymentInformation(XBezahldienstStatus.CANCELED);
        information.setStatusDetail("CUSTOMER-CANCELED");

        assertPaymentFailureEvent(paymentTransaction(UUID.randomUUID(), information), "Die Zahlung wurde abgebrochen.",
                "External service response: CUSTOMER-CANCELED");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "  ")
    void resumeLabelsTheLastProcessingErrorWhenTheProviderGivesNoStatusDetail(String statusDetail) throws Exception {
        var information = paymentInformation(XBezahldienstStatus.FAILED);
        information.setStatusDetail(statusDetail);
        var previousError = "Statusabfrage fehlgeschlagen\n100% " + "x".repeat(2_000);
        var transaction = paymentTransaction(UUID.randomUUID(), information).setPaymentError(previousError);

        var excerpt = previousError.substring(0, 2_000).replace('\n', ' ') + " [truncated]";
        assertPaymentFailureEvent(transaction, "Die Zahlung ist fehlgeschlagen.",
                "Letzter technischer Fehler der Zahlungsabwicklung: " + excerpt);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "  ")
    void resumeOmitsTheTechnicalCauseWhenBothDiagnosticsAreBlank(String blank) throws Exception {
        var information = paymentInformation(XBezahldienstStatus.CANCELED);
        information.setStatusDetail(blank);
        var transaction = paymentTransaction(UUID.randomUUID(), information).setPaymentError(blank);

        assertPaymentFailureEvent(transaction, "Die Zahlung wurde abgebrochen.", null);
    }

    private void assertPaymentFailureEvent(PaymentTransactionEntity transaction, String message,
                                           String expectedDiagnostic) throws Exception {
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(transaction));
        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.resume(context(
                nodeConfiguration(paymentConfig(transaction.getPaymentProviderKey()), "automatic"), new ProcessExecutionData(),
                processInstance(recipientIdentity()),
                task(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1"), Map.of(), Map.of()))));
        assertEquals(message, exception.getMessage());

        var history = mock(ProcessInstanceHistoryEventRepository.class);
        new ProcessNodeExecutionLogger(42L, 9L, null, null, history).logException(exception);
        var captor = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(history).save(captor.capture());
        var event = captor.getValue();
        assertTrue(event.getTechnical());
        assertEquals(exception.getMessage(), event.getMessage());
        assertEquals(expectedDiagnostic, event.getDetails().get("causeMessage"));
    }

    /** Participants create the message again whenever they open the page. */
    @Test
    void completedCustomerTaskView_RejectsAStatusMessageThatChangesData() throws Exception {
        var items = mock(DataObjectItemService.class);
        ReflectionTestUtils.setField(node, "templateRenderService", new TemplateRenderService(new JavascriptEngineFactoryService(
                List.of(new DataObjectJavascriptV1(mock(DataObjectSchemaService.class), items)))));
        var providerKey = UUID.randomUUID();
        var payment = new PaymentConfigElementValue(providerKey, null, null, false, null, List.of(),
                "{{ _data_objects_v1.update('standorte', 'a', {}) }}", null);
        var task = task(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1", PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, paymentPayload()),
                Map.of(), Map.of());
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(paymentTransaction(providerKey, XBezahldienstStatus.PAYED)));
        when(paymentProviderRepository.findById(providerKey)).thenReturn(Optional.of(paymentProvider(providerKey)));
        when(paymentProviderDefinitionsService.getProviderDefinition(any(), any())).thenReturn(Optional.of(mock(PaymentProviderDefinition.class)));

        var error = assertThrows(ResponseException.class, () -> node.getCompletedCustomerTaskView(
                customerContext(nodeConfiguration(payment, "automatic"), processInstance(recipientIdentity()), task)));

        assertEquals("Die Nachricht zur Zahlung konnte nicht vorbereitet werden.", error.getTitle());
        verifyNoInteractions(items);
    }

    @Test
    void completedCustomerTaskView_RendersPaymentConfirmationDownloadUrl() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var paymentConfig = new PaymentConfigElementValue(
                paymentProviderKey,
                null,
                null,
                false,
                null,
                List.of(),
                "# Danke **{{ $.name }}**.",
                null
        );
        var task = task(
                Map.of(
                        PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1",
                        PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, paymentPayload()
                ),
                Map.of(),
                Map.of("name", "Ada")
        );

        when(paymentTransactionService.retrieve("tx-1"))
                .thenReturn(Optional.of(paymentTransaction(paymentProviderKey, XBezahldienstStatus.PAYED)));
        var paymentProvider = paymentProvider(paymentProviderKey);
        when(paymentProviderRepository.findById(paymentProviderKey)).thenReturn(Optional.of(paymentProvider));
        var paymentProviderDefinition = mock(PaymentProviderDefinition.class);
        when(paymentProviderDefinition.getProviderName()).thenReturn("Testprovider");
        when(paymentProviderDefinitionsService.getProviderDefinition(
                paymentProvider.getPaymentProviderDefinitionKey(),
                paymentProvider.getPaymentProviderDefinitionVersion()
        )).thenReturn(Optional.of(paymentProviderDefinition));

        var layout = node.getCompletedCustomerTaskView(new ProcessNodeExecutionContextUICustomer<>(
                logger(),
                processNode(),
                processInstance(recipientIdentity()),
                task,
                null,
                null,
                nodeConfiguration(paymentConfig, "automatic"),
                null,
                new ProcessExecutionData()
        )).layout();

        var heading = layout.findChild("payment-confirmation-heading", HeadlineContentElement.class).orElseThrow();
        assertEquals("Zahlung bestätigt", heading.getContent());
        var confirmation = layout.findChild("rtx", RichTextContentElement.class).orElseThrow();
        assertTrue(confirmation.getContent().contains("Danke **Ada**"));
        var downloadButton = layout.findChild("download", LinkButtonContentElement.class).orElseThrow();
        assertEquals(
                "https://example.test/api/public/processes/instance-access/tasks/task-access/payment-confirmation/",
                downloadButton.getHref()
        );
    }

    /** The new attempt can request its own payment, so the earlier link must not lead to a second one. */
    @ParameterizedTest
    @CsvSource({"Restarted,INITIAL,true", "Restarted,PAYED,false", "Failed,INITIAL,false"})
    void customerTaskView_OffersNoOpenPaymentOfAReplacedAttempt(ProcessTaskStatus status, XBezahldienstStatus payment, boolean replaced) throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var transaction = paymentTransaction(paymentProviderKey, payment);
        transaction.getPaymentInformation().setTransactionRedirectUrl(java.net.URI.create("https://payment.example/tx-1"));
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(transaction));
        var paymentProvider = paymentProvider(paymentProviderKey);
        when(paymentProviderRepository.findById(paymentProviderKey)).thenReturn(Optional.of(paymentProvider));
        var paymentProviderDefinition = mock(PaymentProviderDefinition.class);
        when(paymentProviderDefinition.getProviderName()).thenReturn("Testprovider");
        when(paymentProviderDefinitionsService.getProviderDefinition(
                paymentProvider.getPaymentProviderDefinitionKey(),
                paymentProvider.getPaymentProviderDefinitionVersion()
        )).thenReturn(Optional.of(paymentProviderDefinition));

        var layout = node.getCustomerTaskView(new ProcessNodeExecutionContextUICustomer<>(
                logger(),
                processNode(),
                processInstance(recipientIdentity()),
                task(Map.of(
                        PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1",
                        PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, paymentPayload()
                ), Map.of(), Map.of()).setStatus(status),
                null,
                null,
                nodeConfiguration(paymentConfig(paymentProviderKey), "automatic"),
                null,
                new ProcessExecutionData()
        )).layout();

        assertEquals(replaced, layout.findChild("replaced-payment", AlertContentElement.class).isPresent());
        assertEquals(!replaced && payment == XBezahldienstStatus.INITIAL, layout.findChild("pay", LinkButtonContentElement.class).isPresent());
        assertEquals(payment == XBezahldienstStatus.PAYED, layout.findChild("download", LinkButtonContentElement.class).isPresent());
    }

    @Test
    void newRecipient_GivesAnIdentityBeforeThePaymentPageIsShown() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var configuration = newRecipientConfiguration(paymentProviderKey, "invitee@example.test");
        var paymentProvider = paymentProvider(paymentProviderKey);
        var transaction = paymentTransaction(paymentProviderKey, XBezahldienstStatus.INITIAL);
        var prepared = new PaymentTransactionEntity().setKey("tx-1").setPaymentRequest(paymentRequest());
        var instance = processInstance(recipientIdentity());
        when(paymentProviderRepository.findById(paymentProviderKey)).thenReturn(Optional.of(paymentProvider));
        when(paymentPayloadCreationService.createRequest(any(), any(), any())).thenReturn(Optional.of(paymentPayload()));
        when(paymentTransactionService.prepare(any(), any(), any())).thenReturn(prepared);
        when(paymentTransactionService.initiate(any(), any())).thenReturn(transaction);
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(transaction));
        var paymentProviderDefinition = mock(PaymentProviderDefinition.class);
        when(paymentProviderDefinitionsService.getProviderDefinition(any(), any())).thenReturn(Optional.of(paymentProviderDefinition));

        var requested = node.init(context(configuration, new ProcessExecutionData(), instance, task()));

        assertEquals("invitee@example.test", requested.getCommunicationRequest().recipientEmailAddress());
        assertNull(requested.getCommunicationRequest().recipientIdentityId());
        assertEquals("payer", requested.getNodeData().get("recipientIdentityId"));

        var waiting = task(requested.getRuntimeData(), requested.getNodeData(), Map.of("kept", true)).setStatus(ProcessTaskStatus.AwaitingPayment);
        var context = customerContext(configuration, instance, waiting);
        var identityView = node.getCustomerTaskView(context);
        assertEquals("payer", identityView.requiredNewIdentitySlot().getId());
        assertNull(identityView.requiredExistingIdentityId());
        assertTrue(identityView.layout().findChild("pay", LinkButtonContentElement.class).isEmpty());
        var information = identityView.layout().findChild("payment-information", RichTextContentElement.class).orElseThrow().getContent();
        assertTrue(information.contains("**Gesamtbetrag:**"), information);
        assertFalse(information.contains(transaction.getPaymentInformation().getTransactionRedirectUrl().toString()));
        var event = identityView.events().getFirst().event();

        var updated = assertInstanceOf(ProcessNodeExecutionResultTaskUpdated.class, node.onEventFromCustomerTaskView(
                context, new AuthoredElementValues(), DerivedRuntimeElementData.empty(), event).orElseThrow());
        assertEquals(waiting.getRuntimeData(), updated.getRuntimeData());
        assertEquals(waiting.getNodeData(), updated.getNodeData());
        assertEquals(Map.of("kept", true), updated.getProcessData());

        // The platform stores the identity with that result.
        instance.getIdentities().put("payer", recipientIdentity());
        var paymentView = node.getCustomerTaskView(context);
        assertNull(paymentView.requiredNewIdentitySlot());
        assertTrue(paymentView.events().isEmpty());
        assertTrue(paymentView.layout().findChild("pay", LinkButtonContentElement.class).isPresent());

        // A repeated execution reuses the identity and its communication channel.
        var repeated = node.init(context(configuration, new ProcessExecutionData(), instance, task()));
        assertEquals("payer", repeated.getCommunicationRequest().recipientIdentityId());
    }

    @Test
    void newRecipient_NeverSeesThePaymentPageOfAFailedTaskWithoutAnIdentity() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(paymentTransaction(paymentProviderKey, XBezahldienstStatus.INITIAL)));

        var view = node.getCustomerTaskView(customerContext(newRecipientConfiguration(paymentProviderKey, "invitee@example.test"),
                processInstance(recipientIdentity()), task(Map.of(
                        PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1",
                        PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, paymentPayload()
                ), Map.of(), Map.of()).setStatus(ProcessTaskStatus.Failed)));

        assertEquals(node.getKey() + "-customer-task-view", view.layout().getId());
        assertTrue(view.events().isEmpty());
    }

    @Test
    void newRecipient_WithAnInvalidAddressCreatesNoPayment() {
        var paymentProviderKey = UUID.randomUUID();
        when(paymentProviderRepository.findById(paymentProviderKey)).thenReturn(Optional.of(paymentProvider(paymentProviderKey)));
        var configuration = newRecipientConfiguration(paymentProviderKey, "invalid");

        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(configuration, new ProcessExecutionData(), processInstance(recipientIdentity()), task())));

        verifyNoInteractions(paymentTransactionService);
        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), configuration, DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring));
        assertEquals(Set.of("recipientEmailAddress"), errors.keySet());
    }

    @Test
    void staffTask_ShowsAndUsesTheInvitationAddressOfANewRecipient() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var configuration = newRecipientConfiguration(paymentProviderKey, "invitee@example.test");
        configuration.messageConfig = nodeConfiguration(paymentConfig(paymentProviderKey), "manual").messageConfig;
        var instance = processInstance(recipientIdentity());
        var preparedTask = task(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, paymentPayload()), Map.of(), Map.of());

        var view = node.getStaffTaskView(staffContext(configuration, new ProcessExecutionData(), instance, preparedTask));
        assertEquals("invitee@example.test", view.data().getLiteral("recipientEmailAddress"));
        assertTrue(view.layout().findChild("recipientEmailAddress", TextInputElement.class).orElseThrow().getDisabled());

        instance.getIdentities().put("payer", recipientIdentity());
        view = node.getStaffTaskView(staffContext(configuration, new ProcessExecutionData(), instance, preparedTask));
        assertTrue(view.layout().findChild("recipientEmailAddress", TextInputElement.class).isEmpty());
    }

    @Test
    void configurationSavedBeforeTheChoice_KeepsItsIdentity() throws Exception {
        var derived = new ElementDerivationService(new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of(new CommonOperatorsV1(null, null, null))), new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null), new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new InputVariableResolver(), new AssetSelectionValidationService(mock(AssetRepository.class))
        ).derive(new ElementDerivationRequest(node.getConfigurationLayout(configurationLayoutContext()),
                new AuthoredElementValues().putLiteral("recipientIdentityId", RECIPIENT_IDENTITY_ID),
                new ElementDerivationOptions(), new ProcessExecutionData()), InputModeEvaluationContext.Runtime);

        for (var fieldId : List.of("recipientMode", "recipientIdentityId", "recipientEmailAddress", "newIdentities")) {
            assertNull(derived.getElementStates().get(fieldId).getError(), fieldId);
        }
        assertEquals("existing", derived.getEffectiveValues().get("recipientMode"));
        assertEquals(RECIPIENT_IDENTITY_ID, derived.getEffectiveValues().get("recipientIdentityId"));
    }

    @Test
    void metadata_AnnouncesOnlyTheIdentityOfANewRecipient() {
        var configuration = newRecipientConfiguration(UUID.randomUUID(), "invitee@example.test");

        var metadata = node.getMetadata(processNode(), configuration, ProcessNodeDefinitionMetadata.empty());
        assertEquals(List.of("payer"), metadata.forwardedIdentities().stream().map(identity -> identity.identityId()).toList());

        configuration.recipientMode = "existing";
        assertTrue(node.getMetadata(processNode(), configuration, ProcessNodeDefinitionMetadata.empty()).forwardedIdentities().isEmpty());
    }

    @Test
    void customerTaskView_OffersNoPaymentBeforeTheProviderHasReportedItsPaymentPage() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(
                new PaymentTransactionEntity().setKey("tx-1").setPaymentProviderKey(paymentProviderKey)));

        var view = node.getCustomerTaskView(new ProcessNodeExecutionContextUICustomer<>(
                logger(),
                processNode(),
                processInstance(recipientIdentity()),
                task(Map.of(
                        PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx-1",
                        PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, paymentPayload()
                ), Map.of(), Map.of()),
                null,
                null,
                nodeConfiguration(paymentConfig(paymentProviderKey), "automatic"),
                null,
                new ProcessExecutionData()
        ));

        assertEquals(node.getKey() + "-customer-task-view", view.layout().getId());
    }

    @Test
    void completedCustomerTaskView_FallsBackToGenericConfirmationWithoutPaymentData() throws Exception {
        var paymentProviderKey = UUID.randomUUID();

        var view = node.getCompletedCustomerTaskView(new ProcessNodeExecutionContextUICustomer<>(
                logger(),
                processNode(),
                processInstance(recipientIdentity()),
                task(),
                null,
                null,
                nodeConfiguration(paymentConfig(paymentProviderKey), "automatic"),
                null,
                new ProcessExecutionData()
        ));

        var heading = view.layout().findChild("customer-task-receipt-heading", HeadlineContentElement.class).orElseThrow();
        assertEquals("Aufgabe abgeschlossen", heading.getContent());
        assertTrue(view.events().isEmpty());
    }

    @Test
    void cleanConfigurationForExportRemovesIdentityPaymentAndAssignment() {
        var configuration = authored(
                PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig.RECIPIENT_IDENTITY_ID_FIELD_ID,
                RECIPIENT_IDENTITY_ID,
                PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig.PAYMENT_FIELD_ID,
                Map.of("provider", "secret"),
                SemiAutomaticMessageConfig.ManualContent.ASSIGNMENT_FIELD_ID,
                Map.of("user", "staff-1"),
                SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_1,
                17,
                SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_2,
                29,
                "portableValue",
                "kept"
        );

        var cleaned = node.cleanConfigurationForExport(configuration);

        assertFalse(cleaned.containsKey(
                PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig.RECIPIENT_IDENTITY_ID_FIELD_ID
        ));
        assertFalse(cleaned.containsKey(PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig.PAYMENT_FIELD_ID));
        assertFalse(cleaned.containsKey(SemiAutomaticMessageConfig.ManualContent.ASSIGNMENT_FIELD_ID));
        assertFalse(cleaned.containsKey(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_1));
        assertFalse(cleaned.containsKey(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_2));
        assertEquals("kept", cleaned.getLiteral("portableValue"));
    }

    private static ProcessNodeExecutionInitContext<PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig> context(
            PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig configuration,
            ProcessExecutionData processData,
            ProcessInstanceEntity processInstance,
            ProcessInstanceTaskEntity task
    ) {
        return new ProcessNodeExecutionInitContext<>(
                logger(),
                processNode(),
                processInstance,
                task,
                null,
                processData,
                configuration
        );
    }

    private static ProcessNodeExecutionContextUIStaff<PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig> staffContext(
            PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig configuration,
            ProcessExecutionData processData,
            ProcessInstanceEntity processInstance,
            ProcessInstanceTaskEntity task
    ) {
        return new ProcessNodeExecutionContextUIStaff<>(
                logger(),
                processNode(),
                processInstance,
                task,
                null,
                new UserEntity().setId("staff-1"),
                configuration,
                processData
        );
    }

    private static PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig nodeConfiguration(
            PaymentConfigElementValue paymentConfig,
            String executionType
    ) {
        var configuration = new PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig();
        configuration.recipientIdentityId = RECIPIENT_IDENTITY_ID;
        configuration.payment = paymentConfig;
        configuration.messageConfig = new SemiAutomaticMessageConfig.LayoutConfig();
        configuration.messageConfig.executionType = executionType;

        configuration.messageConfig.automaticContent = new SemiAutomaticMessageConfig.AutomaticContent();
        configuration.messageConfig.automaticContent.subject = "Zahlung für Ada";
        configuration.messageConfig.automaticContent.content = "Hallo **Ada**";

        configuration.messageConfig.manualContent = new SemiAutomaticMessageConfig.ManualContent();
        configuration.messageConfig.manualContent.subject = "Entwurf für Ada";
        configuration.messageConfig.manualContent.content = "Bitte Ada prüfen";
        configuration.messageConfig.manualContent.assignmentContext = new AssignmentContextInputElementValue();
        return configuration;
    }

    private static PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig newRecipientConfiguration(UUID paymentProviderKey, String emailAddress) {
        var configuration = nodeConfiguration(paymentConfig(paymentProviderKey), "automatic");
        configuration.recipientMode = "new";
        configuration.recipientIdentityId = null;
        configuration.newRecipient = new RecipientIdentityConfig.NewRecipient();
        configuration.newRecipient.emailAddress = emailAddress;
        configuration.newRecipient.identities = List.of(new IdentityConfigElementSlot("payer", "Zahlende Person", null, true, false, List.of()));
        return configuration;
    }

    private static ProcessNodeExecutionContextUICustomer<PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig> customerContext(
            PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig configuration,
            ProcessInstanceEntity instance,
            ProcessInstanceTaskEntity task
    ) {
        return new ProcessNodeExecutionContextUICustomer<>(logger(), processNode(), instance, task, null, null, configuration, null, new ProcessExecutionData());
    }

    private static PaymentConfigElementValue paymentConfig(UUID paymentProviderKey) {
        return new PaymentConfigElementValue(
                paymentProviderKey,
                "Zahlung",
                "Beschreibung",
                false,
                null,
                List.of(),
                null,
                null
        );
    }

    private static PaymentPayload paymentPayload() {
        return new PaymentPayload()
                .setPurpose("Zahlung")
                .setDescription("Beschreibung")
                .setTotal(BigDecimal.valueOf(12.34))
                .setPaymentItems(List.of());
    }

    private static PaymentPayload paymentPreviewPayload() {
        var administrationFee = new PaymentItem();
        administrationFee.setDescription("Verwaltungsgebühr");
        administrationFee.setQuantity(2L);
        administrationFee.setNetPrice(BigDecimal.valueOf(5));
        administrationFee.setTaxRate(BigDecimal.valueOf(19));

        var postage = new PaymentItem();
        postage.setDescription("Porto");
        postage.setQuantity(1L);
        postage.setNetPrice(BigDecimal.valueOf(2));
        postage.setTaxRate(BigDecimal.ZERO);

        return new PaymentPayload()
                .setPurpose("Gebührenbescheid AZ-123")
                .setDescription("Gebühren für die Bearbeitung")
                .setTotal(BigDecimal.valueOf(13.90))
                .setPaymentItems(List.of(administrationFee, postage));
    }

    private static PaymentProviderEntity paymentProvider(UUID paymentProviderKey) {
        return new PaymentProviderEntity()
                .setKey(paymentProviderKey)
                .setPaymentProviderDefinitionKey("test-provider")
                .setPaymentProviderDefinitionVersion(1)
                .setName("Stadtkasse");
    }

    /** Every payment provider receives this ID with the payment. */
    private static XBezahldienstePaymentRequest paymentRequest() {
        var request = new XBezahldienstePaymentRequest();
        request.setRequestId("request-1");
        return request;
    }

    private static PaymentTransactionEntity paymentTransaction(
            UUID paymentProviderKey,
            XBezahldienstStatus status
    ) {
        return paymentTransaction(paymentProviderKey, paymentInformation(status));
    }

    private static PaymentTransactionEntity paymentTransaction(
            UUID paymentProviderKey,
            XBezahldienstePaymentInformation paymentInformation
    ) {
        return new PaymentTransactionEntity()
                .setKey("tx-1")
                .setPaymentProviderKey(paymentProviderKey)
                .setPaymentRequest(paymentRequest())
                .setPaymentInformation(paymentInformation);
    }

    private static XBezahldienstePaymentInformation paymentInformation(XBezahldienstStatus status) {
        var paymentInformation = new XBezahldienstePaymentInformation();
        paymentInformation.setStatus(status);
        paymentInformation.setTransactionRedirectUrl(URI.create("https://payment.example.test/tx-1"));
        return paymentInformation;
    }

    private static IdentityData recipientIdentity() {
        return new IdentityData(
                "session",
                RECIPIENT_IDENTITY_ID,
                IdentityType.Email,
                null,
                null,
                null,
                "ada@example.test",
                Map.of(),
                null,
                Map.of()
        );
    }

    private static ProcessInstanceEntity processInstance(IdentityData identity) {
        var now = Instant.now();
        var identities = new IdentityDataMap();
        if (identity != null) {
            identities.put(identity.identityId(), identity);
        }

        return new ProcessInstanceEntity()
                .setId(PROCESS_INSTANCE_ID)
                .setCaseNumber("AZ-123")
                .setAccessKey("instance-access")
                .setProcessId(PROCESS_ID)
                .setInitialProcessVersion(PROCESS_VERSION)
                .setStatus(ProcessInstanceStatus.Running)
                .setAssignedFileNumbers(List.of())
                .setIdentities(identities)
                .setStarted(now)
                .setUpdated(now)
                .setInitialPayload(Map.of())
                .setInitialNodeId(NODE_ID);
    }

    private static ProcessInstanceTaskEntity task() {
        return task(Map.of(), Map.of(), Map.of());
    }

    private static ProcessInstanceTaskEntity task(
            Map<String, Object> runtimeData,
            Map<String, Object> nodeData,
            Map<String, Object> processData
    ) {
        var now = Instant.now();

        return new ProcessInstanceTaskEntity()
                .setId(TASK_ID)
                .setAccessKey("task-access")
                .setProcessInstanceId(PROCESS_INSTANCE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setProcessNodeId(NODE_ID)
                .setStatus(ProcessTaskStatus.Running)
                .setStarted(now)
                .setUpdated(now)
                .setRuntimeData(runtimeData)
                .setNodeData(nodeData)
                .setProcessData(processData);
    }

    private static ProcessNodeEntity processNode() {
        return new ProcessNodeEntity()
                .setId(NODE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setName("Zahlung")
                .setDataKey("payment")
                .setProcessNodeDefinitionKey(PaymentRequestActionNodeV1.NODE_KEY)
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());
    }

    private static ProcessEntity process() {
        return new ProcessEntity()
                .setId(PROCESS_ID)
                .setInternalTitle("Antrag")
                .setDepartmentId(1)
                .setSlug("antrag")
                .setVersionCount(PROCESS_VERSION)
                .setDraftedVersion(PROCESS_VERSION);
    }

    private static ProsunaConfig prosunaConfig() {
        var config = new ProsunaConfig();
        config.setProsunaHostname("https://example.test/");
        return config;
    }

    private static ProcessNodeDefinitionConfigurationLayoutContext configurationLayoutContext() {
        return new ProcessNodeDefinitionConfigurationLayoutContext(
                null,
                process(),
                new ProcessVersionEntity()
                        .setProcessId(PROCESS_ID)
                        .setProcessVersion(PROCESS_VERSION),
                processNode()
        );
    }

    private static AuthoredElementValues authored(Object... entries) {
        var values = new AuthoredElementValues();
        for (var i = 0; i < entries.length; i += 2) {
            values.putLiteral(String.valueOf(entries[i]), entries[i + 1]);
        }
        return values;
    }

    private static ProcessNodeExecutionLogger logger() {
        return mock(ProcessNodeExecutionLogger.class);
    }
}
