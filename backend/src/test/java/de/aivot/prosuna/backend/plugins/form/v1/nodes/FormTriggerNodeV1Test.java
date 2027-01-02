package de.aivot.prosuna.backend.plugins.form.v1.nodes;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.dataObject.services.DataObjectItemService;
import de.aivot.prosuna.backend.dataObject.services.DataObjectSchemaService;
import de.aivot.prosuna.backend.elements.enums.ValidationFunctionType;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.LinkButtonContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.uiPresets.PaymentGroupPreset;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.pdf.enums.FormPdfScope;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.models.PaymentPayload;
import de.aivot.prosuna.backend.payment.services.PaymentTaskAttemptService;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.DataObjectJavascriptV1;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.payment.repositories.PaymentProviderRepository;
import de.aivot.prosuna.backend.payment.services.PaymentPayloadCreationService;
import de.aivot.prosuna.backend.payment.services.PaymentProviderDefinitionsService;
import de.aivot.prosuna.backend.payment.services.PaymentTransactionService;
import de.aivot.prosuna.backend.plugins.core.v1.operators.text.NoCodeRegexMatchOperator;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessTestClaimEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultNoop;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionTestingLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUICustomer;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.process.services.PublicUrlService;
import de.aivot.prosuna.backend.services.pdf.PdfHtmlSections;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.services.PdfService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultPaymentRequested;
import de.aivot.prosuna.backend.utils.MultipartUtils;
import org.mockito.ArgumentCaptor;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FormTriggerNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 123;
    private static final Long PROCESS_INSTANCE_ID = 99L;
    private static final Long TASK_ID = 456L;
    private static final PdfHtmlSections SUMMARY_HTML = new PdfHtmlSections("", "", "");

    private ProcessNodeRepository processNodeRepository;
    private PdfService pdfService;
    private ProcessInstanceAttachmentService processInstanceAttachmentService;
    private HttpServiceProperties httpServiceProperties;
    private PaymentPayloadCreationService paymentPayloadCreationService;
    private PaymentTransactionService paymentTransactionService;
    private PaymentTaskAttemptService paymentTaskAttemptService;
    private PaymentProviderRepository paymentProviderRepository;
    private PaymentProviderDefinitionsService paymentProviderDefinitionsService;
    private ProcessService processService;
    private TemplateRenderService templateRenderService;
    private FormTriggerNodeV1 node;

    @BeforeEach
    void setUp() throws Exception {
        processNodeRepository = mock(ProcessNodeRepository.class);
        pdfService = mock(PdfService.class);
        when(pdfService.renderCustomerSummary(any(), any(), any(), any(), any(), any())).thenReturn(SUMMARY_HTML);
        processInstanceAttachmentService = mock(ProcessInstanceAttachmentService.class);
        httpServiceProperties = spy(new HttpServiceProperties());
        paymentTransactionService = mock(PaymentTransactionService.class);
        paymentTaskAttemptService = spy(new PaymentTaskAttemptService(mock(ProcessInstanceTaskRepository.class), paymentTransactionService));
        paymentPayloadCreationService = mock(PaymentPayloadCreationService.class);
        paymentProviderRepository = mock(PaymentProviderRepository.class);
        paymentProviderDefinitionsService = mock(PaymentProviderDefinitionsService.class);
        processService = mock(ProcessService.class);
        templateRenderService = new TemplateRenderService(new JavascriptEngineFactoryService(List.of()));
        node = createNode(mock(PublicUrlService.class));
    }

    @Test
    void offersPaymentDeadlineOnlyWhenPaymentIsConfigured() {
        var configuration = new FormTriggerConfigV1();
        assertTrue(node.getDeadlines(configuration).isEmpty());
        configuration.payment = new PaymentConfigElementValue(null, null, null, null, null, null, null, null);
        assertTrue(node.getDeadlines(configuration).isEmpty());
        configuration.payment = new PaymentConfigElementValue(UUID.randomUUID(), null, null, null, null, null, null, null);
        assertEquals(List.of("payment"), node.getDeadlines(configuration).stream().map(definition -> definition.key()).toList());
        assertEquals("payment_overdue", node.getDeadlines(configuration).getFirst().port().key());
    }

    @Test
    void validateConfiguration_ShouldAllowValidLayoutAndUniqueSlug() throws Exception {
        when(processNodeRepository.exists(anySpecification())).thenReturn(false);

        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(),
                configuration("antrag-online", validFormLayout()),
                DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring
        ));

        assertNull(errors);
    }

    @Test
    void validateConfiguration_ShouldSkipDefinitionChecksAtRuntime() throws Exception {
        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), configuration("Invalid Slug", new FormLayoutElement()),
                DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Runtime
        ));

        assertNull(errors);
        verifyNoInteractions(processNodeRepository);
    }

    @Test
    void getOutputs_ShouldExposeStartedTimestamp() {
        var output = node
                .getOutputs()
                .stream()
                .filter(candidate -> FormTriggerNodeV1.DATA_KEY_STARTED.equals(candidate.key()))
                .findFirst()
                .orElse(null);

        assertNotNull(output);
        assertEquals("Übermittelt am", output.label());
        assertEquals("Der beim Beginn der Übernahme festgehaltene Übermittlungszeitpunkt im ISO-Format.", output.description());
        assertEquals("string", output.typeDefinition());
    }

    @Test
    void getOutputs_ShouldExposeCustomerSummaryFiles() {
        var output = node
                .getOutputs()
                .stream()
                .filter(candidate -> FormTriggerNodeV1.DATA_KEY_CUSTOMER_SUMMARY_FILES.equals(candidate.key()))
                .findFirst()
                .orElse(null);

        assertNotNull(output);
        assertEquals("Kopie der Angaben", output.label());
        assertEquals(
                "Array<{ name: string; originalFileName: string; uri: string; size: number; }>",
                output.typeDefinition()
        );
    }

    @Test
    void getOutputs_ShouldExposePaymentDetailsType() {
        var output = node
                .getOutputs()
                .stream()
                .filter(candidate -> FormTriggerNodeV1.DATA_KEY_PAYMENT_DETAILS.equals(candidate.key()))
                .findFirst()
                .orElse(null);

        assertNotNull(output);
        assertEquals(
                "{ transactionUrl: string | null; transactionRedirectUrl: string | null; " +
                        "transactionId: string | null; transactionReference: string | null; " +
                        "transactionTimestamp: string | null; " +
                        "paymentMethod: \"GIROPAY\" | \"PAYDIRECT\" | \"CREDITCARD\" | \"PAYPAL\" | \"OTHER\" | null; " +
                        "paymentMethodDetail: string | null; " +
                        "status: \"INITIAL\" | \"PAYED\" | \"FAILED\" | \"CANCELED\" | null; " +
                        "statusDetail: string | null; }",
                output.typeDefinition()
        );
    }

    @Test
    void getMetadata_ShouldForwardCustomerSummaryAttachmentSet() {
        var metadata = node.getMetadata(
                processNode(),
                configuration("antrag-online", validFormLayout()),
                ProcessNodeDefinitionMetadata.empty()
        );

        assertEquals(1, metadata.forwardedAttachmentSets().size());

        var attachmentSet = metadata.forwardedAttachmentSets().getFirst();
        assertEquals("formNode", attachmentSet.dataKey());
        assertEquals("Kopie der Angaben", attachmentSet.label());
        assertFalse(attachmentSet.isMultifile());
    }

    @Test
    void getMetadata_ShouldForwardIdentityProviderKeys() {
        var firstProviderKey = UUID.randomUUID();
        var secondProviderKey = UUID.randomUUID();
        var configuration = configuration("antrag-online", validFormLayout());
        configuration.identities = List.of(new IdentityConfigElementSlot(
                "applicant",
                "Antragsteller:in",
                null,
                true,
                false,
                List.of(
                        new IdentityConfigElementOption(firstProviderKey, List.of()),
                        new IdentityConfigElementOption(firstProviderKey, List.of()),
                        new IdentityConfigElementOption(secondProviderKey, List.of())
                )
        ));

        var metadata = node.getMetadata(
                processNode(),
                configuration,
                ProcessNodeDefinitionMetadata.empty()
        );

        assertEquals(1, metadata.forwardedIdentities().size());
        assertEquals(
                List.of(firstProviderKey, secondProviderKey),
                metadata.forwardedIdentities().getFirst().identityProviderKeys()
        );
    }

    @Test
    void getConfigurationLayout_ShouldExposeCopyableSlugUrlTemplate() throws Exception {
        var publicUrlService = new PublicUrlService(prosunaConfig());
        var node = createNode(publicUrlService);

        var layout = node.getConfigurationLayout(configurationLayoutContext());
        var slugField = layout
                .findChild(FormTriggerConfigV1.FORM_SLUG, TextInputElement.class)
                .orElseThrow();

        assertEquals(true, slugField.getCopyable());
        assertEquals("https://example.test/form/antrag-prozess/{value}/", slugField.getCopyValueTemplate());
        var slugValidation = slugField.getValidation();
        assertNotNull(slugValidation);
        assertEquals(ValidationFunctionType.NoCode, slugValidation.getType());
        assertEquals(List.of(FormTriggerConfigV1.FORM_SLUG), List.copyOf(slugValidation.getReferencedIds()));
        assertEquals("Das URL-Segment darf nur Kleinbuchstaben von a bis z, Zahlen und Bindestriche enthalten.",
                slugValidation.getNoCodeList().getFirst().getMessage());
        var slugExpression = assertInstanceOf(
                NoCodeExpression.class,
                slugValidation.getNoCodeList().getFirst().getNoCode()
        );
        assertEquals(NoCodeRegexMatchOperator.OPERATOR_ID, slugExpression.getOperatorIdentifier());
        assertEquals(
                List.of(
                        NoCodeReference.of(FormTriggerConfigV1.FORM_SLUG),
                        NoCodeStaticValue.of("^[a-z0-9-]+$")
                ),
                List.copyOf(slugExpression.getOperands())
        );
    }

    @Test
    void getTestingLayout_OpensAndDisplaysTheSameTestAddress() throws Exception {
        var node = createNode(new PublicUrlService(prosunaConfig()));
        var configuration = new FormTriggerConfigV1();
        configuration.formSlug = "formular";
        var context = new ProcessNodeDefinitionTestingLayoutContext<>(
                new UserEntity(),
                new ProcessEntity().setSlug("testprozess"),
                new ProcessVersionEntity(),
                new ProcessNodeEntity(),
                new ProcessTestClaimEntity().setAccessKey("test-session"),
                configuration
        );

        var layout = node.getTestingLayout(context);
        var introduction = assertInstanceOf(RichTextContentElement.class, layout.getChildren().getFirst());
        var button = assertInstanceOf(LinkButtonContentElement.class, layout.getChildren().get(1));
        var address = assertInstanceOf(RichTextContentElement.class, layout.getChildren().get(2));
        assertTrue(introduction.getContent().startsWith("Erproben Sie mit dem Testformular"));
        assertEquals("Testformular öffnen", button.getLabel());
        assertEquals("https://example.test/form/testprozess/formular/?test-claim=test-session", button.getHref());
        assertEquals(true, button.getOpenInNewTab());
        assertTrue(address.getContent().contains("```text\n" + button.getHref() + "\n```"));
    }

    @Test
    void getConfigurationLayout_ShouldExposePaymentConfigBelowIdentityConfig() throws Exception {
        var publicUrlService = new PublicUrlService(prosunaConfig());
        var node = createNode(publicUrlService);

        var layout = node.getConfigurationLayout(configurationLayoutContext());
        var children = layout.getChildren();

        assertEquals(FormTriggerConfigV1.IDENTITIES, children.get(2).getId());
        assertEquals(FormTriggerConfigV1.PAYMENT, children.get(3).getId());
        assertTrue(layout.findChild(FormTriggerConfigV1.PAYMENT, PaymentConfigElement.class).isPresent());
    }

    @Test
    void validateConfiguration_ShouldLeaveFormLayoutChecksToTheElements() throws Exception {
        when(processNodeRepository.exists(anySpecification())).thenReturn(false);

        // The form layout field reports a missing public title through the element configuration validation.
        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(),
                configuration("antrag-online", new FormLayoutElement()),
                DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring
        ));

        assertNull(errors);
    }

    @Test
    void validateConfiguration_ShouldRejectDuplicateSlug() throws Exception {
        when(processNodeRepository.exists(anySpecification())).thenReturn(true);

        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(),
                configuration("antrag-online", validFormLayout()),
                DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring
        ));

        assertNotNull(errors);
        assertEquals(
                List.of("Das URL-Segment wird in dieser Prozessversion bereits von einem anderen Formulareingang verwendet. Wählen Sie ein anderes Segment."),
                errors.get(FormTriggerConfigV1.FORM_SLUG)
        );
    }

    @Test
    void validateConfiguration_ShouldReturnMultipleSlugErrors() throws Exception {
        when(processNodeRepository.exists(anySpecification())).thenReturn(true);

        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(),
                configuration("Antrag Online", validFormLayout()),
                DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring
        ));

        assertNotNull(errors);
        assertEquals(
                List.of(
                        "Das URL-Segment wird in dieser Prozessversion bereits von einem anderen Formulareingang verwendet. Wählen Sie ein anderes Segment."
                ),
                errors.get(FormTriggerConfigV1.FORM_SLUG)
        );
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void missingFormHasTheSameReadableErrorOnInitAndResume(boolean resume) {
        var context = context(new FormTriggerConfigV1(), Map.of());

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> {
                    if (resume) node.resume(context);
                    else node.init(context);
                });

        assertEquals("Hinterlegen Sie ein Formular für den Formulareingang.", error.getMessage());
        verifyNoInteractions(pdfService, paymentPayloadCreationService, paymentTransactionService);
    }

    @Test
    void missingSubmissionExplainsWhyThePdfCopyCannotBeCreated() {
        var error = assertThrows(ProcessNodeExecutionExceptionMissingValue.class,
                () -> node.init(context(configuration("antrag-online", validFormLayout()), Map.of())));

        assertEquals("Die übermittelten Formulardaten für die Kopie der Angaben fehlen.", error.getMessage());
        verifyNoInteractions(pdfService, processInstanceAttachmentService);
    }

    @Test
    void pdfCreationFailureKeepsItsCauseOutOfTheVisibleMessage() throws Exception {
        var cause = new IOException("Interner PDF-Dienstfehler mit vertraulichen Details");
        when(pdfService.generatePdfFromHtml(any(), any(), any())).thenThrow(cause);

        var error = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context(
                configuration("antrag-online", validFormLayout()),
                Map.of(FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of()))));

        assertEquals("Die Kopie der Angaben konnte nicht als PDF erstellt werden.", error.getMessage());
        assertSame(cause, error.getCause());
        verifyNoInteractions(processInstanceAttachmentService);
    }

    @Test
    void interruptedPdfCreationKeepsItsCauseAndRestoresTheInterruptFlag() throws Exception {
        var cause = new InterruptedException("PDF-Erstellung unterbrochen");
        when(pdfService.generatePdfFromHtml(any(), any(), any())).thenThrow(cause);

        try {
            var error = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context(
                    configuration("antrag-online", validFormLayout()),
                    Map.of(FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of()))));

            assertEquals("Die Erstellung der Kopie der Angaben als PDF wurde unterbrochen.", error.getMessage());
            assertSame(cause, error.getCause());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    /** The client also limits its requests, unless the read timeout is 0. The limit must not end them earlier. */
    @ParameterizedTest
    @CsvSource({"2, 60, PT1M12S", "2, 0, P1DT12S"})
    void waitsNoLongerForThePdfThanThePdfElement(long connectionTimeout, long readTimeout, Duration limit) throws Exception {
        httpServiceProperties.setConnectionTimeoutSeconds(connectionTimeout);
        httpServiceProperties.setReadTimeoutSeconds(readTimeout);
        var context = spy(context(configuration("antrag-online", validFormLayout()), Map.of(FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of())));
        doThrow(new TimeoutException()).when(context).runExternalCall(any(), any(), any(), any());

        var error = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context));

        verify(context).runExternalCall(eq(Map.of()), eq(ProcessTaskExecutionStep.CreatingDocument), eq(limit), any());
        assertEquals("Die Erstellung der Kopie der Angaben als PDF wurde unterbrochen.", error.getMessage());
        verifyNoInteractions(processInstanceAttachmentService);
    }

    /** Without the limit, the thread would wait here forever and keep its place for other executions. */
    @Test
    void stalledConverterWithoutAReadTimeoutReleasesTheThread() throws Exception {
        when(httpServiceProperties.callLimit()).thenReturn(Duration.ofSeconds(1));
        try (var converter = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            convertWith(converter);

            var error = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                    () -> node.init(context(configuration("antrag-online", validFormLayout()), Map.of(FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of())))));

            assertEquals("Die Erstellung der Kopie der Angaben als PDF wurde unterbrochen.", error.getMessage());
            verifyNoInteractions(processInstanceAttachmentService);
            // The converter received the request, and the interrupted client has closed the connection.
            converter.setSoTimeout(5000);
            try (var connection = converter.accept()) {
                connection.setSoTimeout(5000);
                assertTrue(new String(connection.getInputStream().readAllBytes(), StandardCharsets.UTF_8).startsWith("POST / "));
            }
        }
    }

    @Test
    void sendsNothingToTheConverterOnceTheTaskHasEnded() throws Exception {
        try (var converter = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
             var ignored = ExternalRequestGuard.startWith(request -> false)) {
            convertWith(converter);

            var error = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                    () -> node.init(context(configuration("antrag-online", validFormLayout()), Map.of(FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of()))));

            assertInstanceOf(ExternalRequestGuard.RefusedException.class, error.getCause());
            converter.setSoTimeout(200);
            assertThrows(SocketTimeoutException.class, converter::accept);
        }
    }

    /** The client has no read timeout, like with PROSUNA_HTTP_READ_TIMEOUT_SECONDS=0. */
    private void convertWith(ServerSocket converter) throws Exception {
        httpServiceProperties.setConnectionTimeoutSeconds(5);
        httpServiceProperties.setReadTimeoutSeconds(0);
        var http = new HttpService(httpServiceProperties);
        when(pdfService.generatePdfFromHtml(any(), any(), any())).thenAnswer(call -> http
                .postMultipart(URI.create("http://127.0.0.1:" + converter.getLocalPort() + "/"), new MultipartUtils.MultipartBodyPublisher().addPart("a", "b"))
                .body());
    }

    @Test
    void pdfStorageFailureKeepsTheCauseWithoutExposingServiceDetails() throws Exception {
        prepareSummaryStorage();
        var cause = ResponseException.internalServerError("Interner Speicherfehler mit vertraulichen Details");
        doThrow(cause).when(processInstanceAttachmentService).create(any(), any());

        var error = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context(
                configuration("antrag-online", validFormLayout()),
                Map.of(FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of()))));

        assertEquals("Die Kopie der Angaben konnte nicht als Anlage zum Vorgang gespeichert werden.", error.getMessage());
        assertSame(cause, error.getCause());
    }

    @Test
    void missingPaymentProviderIdentifiesTheConfiguredProvider() throws Exception {
        prepareSummaryStorage();
        var configuration = configuration("antrag-online", validFormLayout());
        var providerKey = UUID.randomUUID();
        configuration.payment = new PaymentConfigElementValue(providerKey, null, null, null, null, null, null, null);
        when(paymentProviderRepository.findById(providerKey)).thenReturn(Optional.empty());

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(context(
                configuration, Map.of(FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of()))));

        assertEquals("Der ausgewählte Zahlungsanbieter wurde nicht gefunden. Zahlungsanbieter: „" + providerKey + "“.",
                error.getMessage());
        verifyNoInteractions(paymentPayloadCreationService, paymentTransactionService);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void paymentServiceFailureRetainsItsCauseWithoutExposingServiceDetails(boolean creatingAtProvider) throws Exception {
        prepareSummaryStorage();
        var configuration = configuration("antrag-online", validFormLayout());
        var providerKey = UUID.randomUUID();
        configuration.payment = new PaymentConfigElementValue(providerKey, null, null, null, null, null, null, null);
        when(paymentProviderRepository.findById(providerKey)).thenReturn(Optional.of(paymentProvider(providerKey)));
        var cause = new PaymentException("%s", "Interner Anbieterfehler: 50% mit vertraulichen Details");
        if (creatingAtProvider) {
            when(paymentPayloadCreationService.createRequest(any(), any(), any())).thenReturn(Optional.of(new PaymentPayload()));
            var prepared = new PaymentTransactionEntity().setKey("tx-1").setPaymentRequest(paymentRequest());
            when(paymentTransactionService.prepare(any(), any(), any())).thenReturn(prepared);
            when(paymentTransactionService.initiate(any(), same(prepared))).thenThrow(cause);
        } else {
            when(paymentPayloadCreationService.createRequest(any(), any(), any())).thenThrow(cause);
        }

        var error = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context(
                configuration, Map.of(FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of()))));

        assertEquals(creatingAtProvider
                        ? "Die Zahlungsanforderung konnte beim Zahlungsanbieter nicht angelegt werden."
                        : "Die Zahlungsanforderung für das Formular konnte nicht erstellt werden.",
                error.getMessage());
        assertSame(cause, error.getCause());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void resumeWaitsForPaymentOrRecordsItsConfirmation(boolean confirmed) throws Exception {
        var context = context(configuration("antrag-online", validFormLayout()),
                Map.of(FormTriggerNodeV1.DATA_KEY_PAYLOAD, Map.of("name", "Ada")));
        context.getThisTask().setRuntimeData(Map.of(FormTriggerNodeV1.DATA_KEY_PAYMENT_TRANSACTION_KEY, "tx-1"));
        var transaction = paymentTransaction(UUID.randomUUID(), confirmed ? XBezahldienstStatus.PAYED : XBezahldienstStatus.INITIAL);
        transaction.getPaymentInformation().setTransactionReference("K-42");
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(transaction));

        var result = node.resume(context);

        if (confirmed) {
            var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result);
            assertEquals(Map.of("name", "Ada"), completed.getProcessData());
            assertSame(transaction.getPaymentInformation(), completed.getNodeData().get(FormTriggerNodeV1.DATA_KEY_PAYMENT_DETAILS));
            verify(context.getLogger()).logf(ProcessNodeExecutionLogLevel.Info, false, true,
                    "Zahlung bestätigt", "%s", "Die Zahlung mit der Referenz „K-42“ wurde bestätigt.");
        } else {
            assertInstanceOf(ProcessNodeExecutionResultNoop.class, result);
            verifyNoInteractions(context.getLogger());
        }
        verifyNoInteractions(pdfService, processInstanceAttachmentService);
    }

    @ParameterizedTest
    @CsvSource({"FAILED, Die Zahlung ist fehlgeschlagen., true", "CANCELED, Die Zahlung wurde abgebrochen., false"})
    void failedPaymentUsesGermanStatusAndKeepsProviderDetailsInItsCause(
            XBezahldienstStatus status, String label, boolean hasProviderDetails) {
        var context = context(configuration("antrag-online", validFormLayout()), Map.of());
        context.getThisTask().setRuntimeData(Map.of(FormTriggerNodeV1.DATA_KEY_PAYMENT_TRANSACTION_KEY, "tx-1"));
        var transaction = paymentTransaction(UUID.randomUUID(), status);
        var providerDetails = "Interner Anbieterhinweis: 50% mit vertraulichen Details";
        if (hasProviderDetails) transaction.setPaymentError(providerDetails);
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(transaction));

        var error = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.resume(context));

        assertEquals(label, error.getMessage());
        if (hasProviderDetails) {
            assertInstanceOf(PaymentException.class, error.getCause());
            assertEquals(providerDetails, error.getCause().getMessage());
        } else {
            assertNull(error.getCause());
        }
    }

    @Test
    void missingPaymentTransactionOmitsTheInternalKey() {
        var context = context(configuration("antrag-online", validFormLayout()), Map.of());
        context.getThisTask().setRuntimeData(Map.of(FormTriggerNodeV1.DATA_KEY_PAYMENT_TRANSACTION_KEY, "tx-1"));
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.empty());

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.resume(context));

        assertEquals("Die zum Formulareingang gehörende Zahlungsanforderung wurde nicht gefunden.",
                error.getMessage());
    }

    @Test
    void init_ShouldGenerateCustomerSummaryAndKeepMappedPayloadAsProcessData() throws Exception {
        var pdfBytes = "pdf-bytes".getBytes(StandardCharsets.UTF_8);
        var formLayout = validFormLayout();
        var configuration = configuration("antrag-online", formLayout);
        when(pdfService.renderCustomerSummary(
                same(formLayout),
                any(AuthoredElementValues.class),
                eq(FormPdfScope.Customer),
                any(ProcessInstanceEntity.class),
                same(configuration),
                any(ProcessNodeEntity.class)
        )).thenReturn(new PdfHtmlSections("Angaben", "Kopfzeile", "Fußzeile"));
        when(pdfService.generatePdfFromHtml("Angaben", "Kopfzeile", "Fußzeile")).thenReturn(pdfBytes);
        when(processInstanceAttachmentService.create(any(), any()))
                .thenAnswer(invocation -> invocation
                        .getArgument(1, ProcessInstanceAttachmentEntity.class)
                        .setKey(UUID.randomUUID())
                        .setStorageProviderId(7)
                        .setStoragePathFromRoot("attachments/Formularzusammenfassung.pdf"));

        var started = Instant.now();
        var mappedPayload = Map.<String, Object>of("person", Map.of("name", "Ada"));
        var initialPayload = Map.<String, Object>of(
                FormTriggerNodeV1.DATA_KEY_PAYLOAD, mappedPayload,
                FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of("nameField", "Ada"),
                FormTriggerNodeV1.DATA_KEY_ATTACHMENTS, List.of(),
                FormTriggerNodeV1.DATA_KEY_STARTED, started
        );

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.init(context(configuration, initialPayload))
        );

        assertEquals(mappedPayload, result.getProcessData());
        assertEquals(mappedPayload, result.getNodeData().get(FormTriggerNodeV1.DATA_KEY_PAYLOAD));
        assertEquals(started, result.getNodeData().get(FormTriggerNodeV1.DATA_KEY_STARTED));

        var submissionCaptor = ArgumentCaptor.forClass(AuthoredElementValues.class);
        var processInstanceCaptor = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
        var processNodeCaptor = ArgumentCaptor.forClass(ProcessNodeEntity.class);
        verify(pdfService).renderCustomerSummary(
                same(formLayout),
                submissionCaptor.capture(),
                eq(FormPdfScope.Customer),
                processInstanceCaptor.capture(),
                same(configuration),
                processNodeCaptor.capture()
        );
        assertEquals("Ada", submissionCaptor.getValue().getLiteral("nameField"));
        assertEquals(PROCESS_INSTANCE_ID, processInstanceCaptor.getValue().getId());
        assertEquals(PROCESS_ID, processInstanceCaptor.getValue().getProcessId());
        assertEquals("formNode", processNodeCaptor.getValue().getDataKey());

        var attachmentSetCaptor = ArgumentCaptor.forClass(ProcessInstanceAttachmentSetEntity.class);
        var attachmentCaptor = ArgumentCaptor.forClass(ProcessInstanceAttachmentEntity.class);
        verify(processInstanceAttachmentService).create(attachmentSetCaptor.capture(), attachmentCaptor.capture());
        assertEquals("Kopie der Angaben.pdf", attachmentSetCaptor.getValue().getName());
        assertEquals("formNode", attachmentSetCaptor.getValue().getDataKey());
        assertEquals(PROCESS_INSTANCE_ID, attachmentSetCaptor.getValue().getProcessInstanceId());
        assertEquals(TASK_ID, attachmentSetCaptor.getValue().getProcessInstanceTaskId());

        assertEquals("Kopie der Angaben.pdf", attachmentCaptor.getValue().getFileName());
        Assertions.assertArrayEquals(pdfBytes, attachmentCaptor.getValue().getFileBytes());

        @SuppressWarnings("unchecked")
        var files = (List<FileUploadInputElementItem>) result.getNodeData().get(FormTriggerNodeV1.DATA_KEY_CUSTOMER_SUMMARY_FILES);
        assertEquals(1, files.size());
        assertEquals("Kopie der Angaben.pdf", files.getFirst().getName());
        assertEquals("Kopie der Angaben.pdf", files.getFirst().getOriginalFileName());
        assertEquals(pdfBytes.length, files.getFirst().getSize());
        assertTrue(files.getFirst().getUri().startsWith(FileUploadMultipartInputService.PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX));
    }

    /** The derivation hides rejected scripts, so the copy would silently lack the values that they calculate. */
    @Test
    void copyRunsTheScriptsOfTheFormWithoutTheRestrictionOfTheElement() throws Exception {
        prepareSummaryStorage();
        when(pdfService.renderCustomerSummary(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            ScriptChangeGuard.requireChangesAllowed();
            return SUMMARY_HTML;
        });

        try (var ignored = ScriptChangeGuard.readOnly()) {
            node.init(context(configuration("antrag-online", validFormLayout()), Map.of(FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of())));

            assertThrows(ScriptChangeRejectedException.class, ScriptChangeGuard::requireChangesAllowed);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void activatesPaymentDeadlineOnlyForAnActualPaymentRequest(boolean requestsPayment) throws Exception {
        var configuration = configuration("antrag-online", validFormLayout());
        var providerKey = UUID.randomUUID();
        configuration.payment = new PaymentConfigElementValue(providerKey, null, null, null, null, null, null, null);
        when(pdfService.generatePdfFromHtml(any(), any(), any())).thenReturn(new byte[]{1, 2, 3});
        when(processInstanceAttachmentService.create(any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(1, ProcessInstanceAttachmentEntity.class)
                        .setKey(UUID.randomUUID()).setStorageProviderId(7).setStoragePathFromRoot("summary.pdf"));
        when(paymentProviderRepository.findById(providerKey)).thenReturn(Optional.of(paymentProvider(providerKey)));
        when(paymentPayloadCreationService.createRequest(any(), any(), any()))
                .thenReturn(requestsPayment ? Optional.of(new PaymentPayload()) : Optional.empty());
        var prepared = new PaymentTransactionEntity().setKey("tx-1").setPaymentRequest(paymentRequest());
        when(paymentTransactionService.prepare(any(), any(), any())).thenReturn(prepared);
        when(paymentTransactionService.initiate(any(), same(prepared)))
                .thenReturn(paymentTransaction(providerKey, XBezahldienstStatus.INITIAL));

        var context = context(configuration, Map.of(FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of()));
        var result = node.init(context);

        assertTrue(node.runsOutsideTransaction());
        // An earlier payment can still be paid, also if this attempt needs none.
        verify(paymentTaskAttemptService).logOpenEarlierPayments(any(), any());
        if (requestsPayment) {
            assertInstanceOf(ProcessNodeExecutionResultPaymentRequested.class, result);
            assertEquals("payment", result.getNewDeadlineKey());
            assertEquals("request-1", result.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID));
        } else {
            assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result);
            assertEquals(null, result.getNewDeadlineKey());
            verifyNoInteractions(paymentTransactionService);
            verify(context.getLogger()).logf(ProcessNodeExecutionLogLevel.Info, false, true,
                    "Keine Zahlung erforderlich",
                    "Es wurde keine Zahlungsanforderung erstellt, weil der Gesamtbetrag 0,00 Euro beträgt.");
        }
    }

    @Test
    void keepsTheFormDataAsProcessDataWhilePaymentIsPendingAndAfterPayment() throws Exception {
        var configuration = configuration("antrag-online", validFormLayout());
        var providerKey = UUID.randomUUID();
        configuration.payment = new PaymentConfigElementValue(providerKey, null, null, false, null, List.of(),
                "Danke {{ $.person.name }}.", "Hallo {{ $.person.name }}.");
        when(pdfService.generatePdfFromHtml(any(), any(), any())).thenReturn(new byte[]{1, 2, 3});
        when(processInstanceAttachmentService.create(any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(1, ProcessInstanceAttachmentEntity.class)
                        .setKey(UUID.randomUUID()).setStorageProviderId(7).setStoragePathFromRoot("summary.pdf"));
        var paymentProvider = paymentProvider(providerKey);
        when(paymentProviderRepository.findById(providerKey)).thenReturn(Optional.of(paymentProvider));
        var paymentPayload = new PaymentPayload();
        paymentPayload.setPaymentItems(List.of());
        paymentPayload.setTotal(new java.math.BigDecimal("12.50"));
        when(paymentPayloadCreationService.createRequest(any(), any(), any())).thenReturn(Optional.of(paymentPayload));
        var pendingTransaction = paymentTransaction(providerKey, XBezahldienstStatus.INITIAL);
        pendingTransaction.getPaymentInformation().setTransactionRedirectUrl(java.net.URI.create("https://payment.example/tx-1"));
        var prepared = new PaymentTransactionEntity().setKey("tx-1").setPaymentRequest(paymentRequest()).setPaymentProviderKey(providerKey);
        when(paymentTransactionService.prepare(any(), any(), any())).thenReturn(prepared);
        when(paymentTransactionService.initiate(same(paymentProvider), same(prepared))).thenReturn(pendingTransaction);
        var paymentProviderDefinition = paymentProviderDefinition();
        when(paymentProviderDefinitionsService.getProviderDefinition(
                paymentProvider.getPaymentProviderDefinitionKey(),
                paymentProvider.getPaymentProviderDefinitionVersion()
        )).thenReturn(Optional.of(paymentProviderDefinition));
        when(processService.retrieve(PROCESS_ID)).thenReturn(Optional.of(process()));
        var formData = Map.<String, Object>of("person", Map.of("name", "Ada"));
        var initialPayload = Map.<String, Object>of(
                FormTriggerNodeV1.DATA_KEY_PAYLOAD, formData,
                FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of()
        );

        var requested = assertInstanceOf(
                ProcessNodeExecutionResultPaymentRequested.class,
                node.init(context(configuration, initialPayload))
        );
        // The payment deadline completes the task with this process data unchanged.
        assertEquals(formData, requested.getProcessData());

        var pendingTask = task().setRuntimeData(requested.getRuntimeData()).setProcessData(requested.getProcessData());
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(prepared));
        var preparingView = node.getCustomerTaskView(new ProcessNodeExecutionContextUICustomer<>(
                mock(ProcessNodeExecutionLogger.class), processNode(), processInstance(initialPayload), pendingTask,
                null, null, configuration, null
        ));
        // The provider has not reported the address of its payment page yet.
        assertEquals(node.getKey() + "-customer-task-view", preparingView.layout().getId());
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(pendingTransaction));
        var pendingView = node.getCustomerTaskView(new ProcessNodeExecutionContextUICustomer<>(
                mock(ProcessNodeExecutionLogger.class), processNode(), processInstance(initialPayload), pendingTask,
                null, null, configuration, null
        ));
        assertInstanceOf(PaymentGroupPreset.class, pendingView.layout());
        pendingTask.setStatus(ProcessTaskStatus.Restarted);
        assertEquals("replaced-payment-view", node.getCustomerTaskView(new ProcessNodeExecutionContextUICustomer<>(
                mock(ProcessNodeExecutionLogger.class), processNode(), processInstance(initialPayload), pendingTask,
                null, null, configuration, null
        )).layout().getId());
        pendingTask.setStatus(ProcessTaskStatus.AwaitingPayment);

        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(paymentTransaction(providerKey, XBezahldienstStatus.PAYED)));
        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.resume(new ProcessNodeExecutionInitContext<>(
                mock(ProcessNodeExecutionLogger.class), processNode(), processInstance(initialPayload), pendingTask,
                null, new ProcessExecutionData(), configuration
        )));
        assertEquals(formData, completed.getProcessData());
    }

    /** The earlier payment is confirmed before the first check or while the new payment is calculated. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void init_CompletesWithThePaymentOfAnEarlierAttemptInsteadOfRequestingAgain(boolean duringTheCalculation) throws Exception {
        var configuration = configuration("antrag-online", validFormLayout());
        var providerKey = UUID.randomUUID();
        configuration.payment = new PaymentConfigElementValue(providerKey, null, null, null, null, null, null, null);
        when(pdfService.generatePdfFromHtml(any(), any(), any())).thenReturn(new byte[]{1, 2, 3});
        when(processInstanceAttachmentService.create(any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(1, ProcessInstanceAttachmentEntity.class)
                        .setKey(UUID.randomUUID()).setStorageProviderId(7).setStoragePathFromRoot("summary.pdf"));
        var transaction = paymentTransaction(providerKey, XBezahldienstStatus.PAYED);
        Map<String, Object> earlierRuntimeData = Map.of(
                FormTriggerNodeV1.DATA_KEY_PAYMENT_PAYLOAD, new PaymentPayload(),
                FormTriggerNodeV1.DATA_KEY_PAYMENT_TRANSACTION_KEY, "tx-1"
        );
        var paidAttempt = new PaymentTaskAttemptService.PaidAttempt(
                task().setId(41L).setRuntimeData(earlierRuntimeData), transaction);
        doReturn(duringTheCalculation ? Optional.empty() : Optional.of(paidAttempt)).when(paymentTaskAttemptService).findPaidEarlierAttempt(any());
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(transaction));
        if (duringTheCalculation) {
            when(paymentProviderRepository.findById(providerKey)).thenReturn(Optional.of(paymentProvider(providerKey)));
            when(paymentPayloadCreationService.createRequest(any(), any(), any())).thenAnswer(call -> {
                doReturn(Optional.of(paidAttempt)).when(paymentTaskAttemptService).findPaidEarlierAttempt(any());
                return Optional.of(new PaymentPayload());
            });
            when(paymentTransactionService.prepare(any(), any(), any()))
                    .thenReturn(new PaymentTransactionEntity().setKey("tx-2").setPaymentRequest(paymentRequest()));
        }

        var context = context(configuration, Map.of(FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of()));
        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.init(context)
        );

        assertNull(result.getNewDeadlineKey());
        assertEquals(earlierRuntimeData, result.getRuntimeData());
        assertEquals(transaction.getPaymentInformation(), result.getNodeData().get(FormTriggerNodeV1.DATA_KEY_PAYMENT_DETAILS));
        verify(paymentTaskAttemptService).logReuse(any(), same(paidAttempt));
        verify(paymentTransactionService, never()).store(any());
        verify(paymentTransactionService, never()).initiate(any(), any());
        if (!duringTheCalculation) verifyNoInteractions(paymentPayloadCreationService, paymentProviderRepository);
        verify(context.getLogger()).logf(ProcessNodeExecutionLogLevel.Info, false, true,
                "Zahlung bestätigt", "%s", "Die Zahlung wurde bestätigt.");
    }

    @Test
    void cleanConfigurationForExport_ShouldRemoveSystemLocalIdentityAndPaymentConfiguration() {
        var configuration = new AuthoredElementValues();
        configuration.putLiteral(FormTriggerConfigV1.FORM_LAYOUT, validFormLayout());
        configuration.putLiteral(FormTriggerConfigV1.IDENTITIES, List.of(Map.of("id", "identity")));
        configuration.putLiteral(FormTriggerConfigV1.PAYMENT, Map.of("paymentProviderKey", UUID.randomUUID()));

        var cleaned = node.cleanConfigurationForExport(configuration);

        assertFalse(cleaned.containsKey(FormTriggerConfigV1.IDENTITIES));
        assertFalse(cleaned.containsKey(FormTriggerConfigV1.PAYMENT));
    }

    @Test
    void getCompletedCustomerTaskView_ShouldRenderConfiguredPaymentSuccessMessage() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var transactionKey = "tx-1";
        var paymentConfig = new PaymentConfigElementValue(
                paymentProviderKey,
                null,
                null,
                false,
                null,
                List.of(),
                "# Zahlung erhalten\nDanke **{{ $.name }}**.",
                "# Zahlung offen\nHallo **{{ $.name }}**."
        );
        var nodeConfiguration = new FormTriggerConfigV1();
        nodeConfiguration.formSlug = "antrag-online";
        nodeConfiguration.payment = paymentConfig;
        var task = task()
                .setRuntimeData(Map.of(
                        FormTriggerNodeV1.DATA_KEY_PAYMENT_TRANSACTION_KEY, transactionKey,
                        FormTriggerNodeV1.DATA_KEY_PAYMENT_PAYLOAD, new PaymentPayload()
                ))
                .setProcessData(Map.of("name", "Ada"));

        when(paymentTransactionService.retrieve(transactionKey))
                .thenReturn(Optional.of(paymentTransaction(paymentProviderKey, XBezahldienstStatus.PAYED)));
        var paymentProvider = paymentProvider(paymentProviderKey);
        when(paymentProviderRepository.findById(paymentProviderKey))
                .thenReturn(Optional.of(paymentProvider));
        var paymentProviderDefinition = paymentProviderDefinition();
        when(paymentProviderDefinitionsService.getProviderDefinition(
                paymentProvider.getPaymentProviderDefinitionKey(),
                paymentProvider.getPaymentProviderDefinitionVersion()
        )).thenReturn(Optional.of(paymentProviderDefinition));
        when(processService.retrieve(PROCESS_ID))
                .thenReturn(Optional.of(process()));

        var layout = node.getCompletedCustomerTaskView(new ProcessNodeExecutionContextUICustomer<>(
                mock(ProcessNodeExecutionLogger.class),
                processNode(),
                processInstance(Map.of()),
                task,
                null,
                null,
                nodeConfiguration,
                null
        )).layout();

        var richText = layout.findChild("rtx", RichTextContentElement.class).orElseThrow();
        var heading = layout.findChild("payment-confirmation-heading", HeadlineContentElement.class).orElseThrow();
        assertEquals("Zahlung bestätigt", heading.getContent());
        assertTrue(richText.getContent().contains("# Zahlung erhalten\nDanke **Ada**."));
    }

    @Test
    void getCompletedCustomerTaskView_ShouldRenderPaymentConfirmationDownloadUrl() throws Exception {
        var paymentProviderKey = UUID.randomUUID();
        var transactionKey = "tx-1";
        var paymentConfig = new PaymentConfigElementValue(
                paymentProviderKey,
                null,
                null,
                false,
                null,
                List.of(),
                null,
                null
        );
        var nodeConfiguration = new FormTriggerConfigV1();
        nodeConfiguration.formSlug = "antrag-online";
        nodeConfiguration.payment = paymentConfig;
        var task = task()
                .setAccessKey("task-access")
                .setRuntimeData(Map.of(
                        FormTriggerNodeV1.DATA_KEY_PAYMENT_TRANSACTION_KEY, transactionKey,
                        FormTriggerNodeV1.DATA_KEY_PAYMENT_PAYLOAD, new PaymentPayload()
                ));
        var instance = processInstance(Map.of()).setAccessKey("instance-access");

        when(paymentTransactionService.retrieve(transactionKey))
                .thenReturn(Optional.of(paymentTransaction(paymentProviderKey, XBezahldienstStatus.PAYED)));
        var paymentProvider = paymentProvider(paymentProviderKey);
        when(paymentProviderRepository.findById(paymentProviderKey))
                .thenReturn(Optional.of(paymentProvider));
        var paymentProviderDefinition = paymentProviderDefinition();
        when(paymentProviderDefinitionsService.getProviderDefinition(
                paymentProvider.getPaymentProviderDefinitionKey(),
                paymentProvider.getPaymentProviderDefinitionVersion()
        )).thenReturn(Optional.of(paymentProviderDefinition));
        when(processService.retrieve(PROCESS_ID))
                .thenReturn(Optional.of(process()));

        var layout = node.getCompletedCustomerTaskView(new ProcessNodeExecutionContextUICustomer<>(
                mock(ProcessNodeExecutionLogger.class),
                processNode(),
                instance,
                task,
                null,
                null,
                nodeConfiguration,
                null
        )).layout();

        var downloadButton = layout.findChild("download", LinkButtonContentElement.class).orElseThrow();
        assertEquals(
                "https://example.test/api/public/form/antrag-prozess/antrag-online/submit/instance-access/task-access/payment-confirmation/",
                downloadButton.getHref()
        );
    }

    @Test
    void getCompletedCustomerTaskView_ShouldFallBackToGenericConfirmationWithoutPaymentData() throws Exception {
        var configuration = new FormTriggerConfigV1();

        var view = node.getCompletedCustomerTaskView(new ProcessNodeExecutionContextUICustomer<>(
                mock(ProcessNodeExecutionLogger.class),
                processNode(),
                processInstance(Map.of()),
                task(),
                null,
                null,
                configuration,
                null
        ));

        var heading = view.layout().findChild("customer-task-receipt-heading", HeadlineContentElement.class).orElseThrow();
        assertEquals("Aufgabe abgeschlossen", heading.getContent());
        assertTrue(view.events().isEmpty());
    }

    /** Participants create the message again whenever they open the page, so it must not change data. */
    @ParameterizedTest
    @ValueSource(strings = {"{{ privateTemplateFunction() }}", "{{ _data_objects_v1.update('standorte', 'a', {}) }}"})
    void paymentMessageFailureDoesNotExposeTheTemplateOrParserDetails(String message) throws Exception {
        var items = mock(DataObjectItemService.class);
        templateRenderService = new TemplateRenderService(new JavascriptEngineFactoryService(List.of(new DataObjectJavascriptV1(mock(DataObjectSchemaService.class), items))));
        node = createNode(mock(PublicUrlService.class));
        var providerKey = UUID.randomUUID();
        var configuration = configuration("antrag-online", validFormLayout());
        configuration.payment = new PaymentConfigElementValue(providerKey, null, null, false, null, List.of(),
                message, null);
        var task = task().setRuntimeData(Map.of(
                FormTriggerNodeV1.DATA_KEY_PAYMENT_TRANSACTION_KEY, "tx-1",
                FormTriggerNodeV1.DATA_KEY_PAYMENT_PAYLOAD, new PaymentPayload()));
        when(paymentTransactionService.retrieve("tx-1"))
                .thenReturn(Optional.of(paymentTransaction(providerKey, XBezahldienstStatus.PAYED)));
        when(paymentProviderRepository.findById(providerKey)).thenReturn(Optional.of(paymentProvider(providerKey)));
        var providerDefinition = paymentProviderDefinition();
        when(paymentProviderDefinitionsService.getProviderDefinition("test-provider", 1))
                .thenReturn(Optional.of(providerDefinition));
        when(processService.retrieve(PROCESS_ID)).thenReturn(Optional.of(process()));

        var error = assertThrows(ResponseException.class, () -> node.getCompletedCustomerTaskView(
                new ProcessNodeExecutionContextUICustomer<>(mock(ProcessNodeExecutionLogger.class), processNode(),
                        processInstance(Map.of()), task, null, null, configuration, null)));

        assertEquals("Die hinterlegte Nachricht zum Zahlungsstatus konnte nicht erstellt werden.", error.getMessage());
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, error.getStatus());
        assertNull(error.getDetails());
        assertNotNull(error.getCause());
        verifyNoInteractions(items);
    }

    /** Checking and uploading the file can take long, and the history shows the current step meanwhile. */
    @Test
    void reportsThatTheCopyIsStoredBeforeItsAttachmentIsCreated() throws Exception {
        var steps = new ArrayList<ProcessTaskExecutionStep>();
        when(pdfService.renderCustomerSummary(any(), any(), any(), any(), any(), any())).thenReturn(new PdfHtmlSections("Angaben", "", ""));
        when(pdfService.generatePdfFromHtml(any(), any(), any())).thenReturn(new byte[]{1});
        when(processInstanceAttachmentService.create(any(), any())).thenAnswer(call -> {
            assertEquals(List.of(ProcessTaskExecutionStep.CreatingDocument, ProcessTaskExecutionStep.StoringAttachments), steps);
            return call.getArgument(1, ProcessInstanceAttachmentEntity.class).setKey(UUID.randomUUID()).setStorageProviderId(7).setStoragePathFromRoot("summary.pdf");
        });

        node.init(new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), processNode(),
                processInstance(Map.of(FormTriggerNodeV1.DATA_KEY_PAYLOAD, Map.of(), FormTriggerNodeV1.DATA_KEY_UNMAPPED, Map.of())),
                task(), null, new ProcessExecutionData(), configuration("antrag-online", validFormLayout()), new EffectiveElementValues(),
                (nodeData, call) -> call.run(), (step, current, total) -> steps.add(step), Supplier::get));

        verify(processInstanceAttachmentService).create(any(), any());
    }

    private void prepareSummaryStorage() throws Exception {
        when(pdfService.generatePdfFromHtml(any(), any(), any())).thenReturn(new byte[]{1, 2, 3});
        when(processInstanceAttachmentService.create(any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(1, ProcessInstanceAttachmentEntity.class)
                        .setKey(UUID.randomUUID()).setStorageProviderId(7).setStoragePathFromRoot("summary.pdf"));
    }

    private static FormTriggerConfigV1 configuration(String formSlug, FormLayoutElement formLayout) {
        var configuration = new FormTriggerConfigV1();
        configuration.formSlug = formSlug;
        configuration.formLayout = formLayout;
        return configuration;
    }

    private static FormLayoutElement validFormLayout() {
        return new FormLayoutElement()
                .setPublicTitle("Antrag auf Leistung");
    }

    private static ProcessNodeEntity processNode() {
        return new ProcessNodeEntity()
                .setId(NODE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setName("Formular")
                .setDataKey("formNode")
                .setProcessNodeDefinitionKey(FormTriggerNodeV1.NODE_KEY)
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());
    }

    private static ProcessNodeExecutionInitContext<FormTriggerConfigV1> context(FormTriggerConfigV1 configuration,
                                                                                Map<String, Object> initialPayload) {
        return new ProcessNodeExecutionInitContext<>(
                mock(ProcessNodeExecutionLogger.class),
                processNode(),
                processInstance(initialPayload),
                task(),
                null,
                new ProcessExecutionData(),
                configuration
        );
    }

    private static ProcessInstanceEntity processInstance(Map<String, Object> initialPayload) {
        var now = Instant.now();

        return new ProcessInstanceEntity()
                .setId(PROCESS_INSTANCE_ID)
                .setAccessKey(UUID.randomUUID().toString())
                .setProcessId(PROCESS_ID)
                .setInitialProcessVersion(PROCESS_VERSION)
                .setStatus(ProcessInstanceStatus.Running)
                .setAssignedFileNumbers(List.of())
                .setIdentities(new IdentityDataMap())
                .setStarted(now)
                .setUpdated(now)
                .setInitialPayload(initialPayload)
                .setInitialNodeId(NODE_ID);
    }

    private static ProcessInstanceTaskEntity task() {
        var now = Instant.now();

        return new ProcessInstanceTaskEntity()
                .setId(TASK_ID)
                .setAccessKey(UUID.randomUUID().toString())
                .setProcessInstanceId(PROCESS_INSTANCE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setProcessNodeId(NODE_ID)
                .setStatus(ProcessTaskStatus.Running)
                .setStarted(now)
                .setUpdated(now)
                .setRuntimeData(Map.of())
                .setNodeData(Map.of())
                .setProcessData(Map.of());
    }

    private static PaymentProviderEntity paymentProvider(UUID paymentProviderKey) {
        return new PaymentProviderEntity()
                .setKey(paymentProviderKey)
                .setPaymentProviderDefinitionKey("test-provider")
                .setPaymentProviderDefinitionVersion(1)
                .setName("Stadtkasse");
    }

    private static PaymentProviderDefinition paymentProviderDefinition() {
        var definition = mock(PaymentProviderDefinition.class);
        when(definition.getProviderName()).thenReturn("Testprovider");
        return definition;
    }

    /** Every payment provider receives this ID with the payment. */
    private static XBezahldienstePaymentRequest paymentRequest() {
        var request = new XBezahldienstePaymentRequest();
        request.setRequestId("request-1");
        return request;
    }

    private static PaymentTransactionEntity paymentTransaction(UUID paymentProviderKey, XBezahldienstStatus status) {
        var paymentInformation = new XBezahldienstePaymentInformation();
        paymentInformation.setStatus(status);

        return new PaymentTransactionEntity()
                .setKey("tx-1")
                .setPaymentProviderKey(paymentProviderKey)
                .setPaymentRequest(paymentRequest())
                .setPaymentInformation(paymentInformation);
    }

    private static ProcessNodeDefinitionConfigurationLayoutContext configurationLayoutContext() {
        return new ProcessNodeDefinitionConfigurationLayoutContext(
                null,
                process(),
                processVersion(),
                processNode()
        );
    }

    private static ProcessEntity process() {
        return new ProcessEntity()
                .setId(PROCESS_ID)
                .setInternalTitle("Antrag")
                .setDepartmentId(1)
                .setAccessKey(UUID.randomUUID())
                .setSlug("antrag-prozess")
                .setVersionCount(PROCESS_VERSION)
                .setDraftedVersion(PROCESS_VERSION);
    }

    private static ProcessVersionEntity processVersion() {
        return new ProcessVersionEntity()
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setStatus(ProcessVersionStatus.Drafted)
                .setPublicTitle("Antrag");
    }

    private FormTriggerNodeV1 createNode(PublicUrlService publicUrlService) {
        return new FormTriggerNodeV1(
                publicUrlService,
                processNodeRepository,
                paymentPayloadCreationService,
                templateRenderService,
                paymentTransactionService,
                paymentProviderRepository,
                paymentProviderDefinitionsService,
                processService,
                prosunaConfig(),
                pdfService,
                processInstanceAttachmentService,
                httpServiceProperties,
                JsonMapperTestUtils.createMapper(),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                paymentTaskAttemptService
        );
    }

    private static ProsunaConfig prosunaConfig() {
        var config = new ProsunaConfig();
        config.setProsunaHostname("https://example.test/");
        return config;
    }

    private static Specification<ProcessNodeEntity> anySpecification() {
        return any();
    }
}
