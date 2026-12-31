package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.asset.entities.AssetEntity;
import de.aivot.prosuna.backend.asset.services.AssetService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.HtmlTemplateInputElementResolver;
import de.aivot.prosuna.backend.elements.models.elements.form.input.HtmlTemplateInputElementValue;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PdfActionNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 123;
    private static final Long PROCESS_INSTANCE_ID = 99L;
    private static final Long TASK_ID = 456L;
    private static final String FILE_NAME_TOO_LONG =
            "Der fertige Dateiname darf einschließlich der Endung .pdf höchstens 255 Zeichen lang sein.";

    private PdfService pdfService;
    private ProcessInstanceAttachmentService processInstanceAttachmentService;
    private ProcessInstanceAttachmentSetService processInstanceAttachmentSetService;
    private AssetService assetService;
    private StorageService storageService;
    private final HttpServiceProperties httpServiceProperties = new HttpServiceProperties();
    private PdfActionNodeV1 node;

    @BeforeEach
    void setUp() throws Exception {
        pdfService = mock(PdfService.class);
        processInstanceAttachmentService = mock(ProcessInstanceAttachmentService.class);
        processInstanceAttachmentSetService = mock(ProcessInstanceAttachmentSetService.class);
        assetService = mock(AssetService.class);
        storageService = mock(StorageService.class);

        when(pdfService.generatePdfFromHtml(anyString(), anyString(), anyString()))
                .thenReturn("pdf-bytes".getBytes(StandardCharsets.UTF_8));
        when(processInstanceAttachmentService.create(any(ProcessInstanceAttachmentEntity.class)))
                .thenAnswer(invocation -> {
                    var attachment = invocation.getArgument(0, ProcessInstanceAttachmentEntity.class);
                    return attachment
                            .setKey(UUID.randomUUID())
                            .setStorageProviderId(7)
                            .setStoragePathFromRoot("attachments/report.pdf");
                });
        when(processInstanceAttachmentSetService.create(any(ProcessInstanceAttachmentSetEntity.class)))
                .thenAnswer(invocation -> invocation
                        .getArgument(0, ProcessInstanceAttachmentSetEntity.class)
                        .setId(321));

        node = createNode(new TemplateRenderService(new JavascriptEngineFactoryService(List.of())));
    }

    @Test
    void init_SplitsHtmlBlocksIntoContentHeaderAndFooter() throws Exception {
        var html = "<html><body><div>Header</div></body></html>\n"
                + "<!-- KOPFZEILE -->\n"
                + "<html><body><main>Body</main></body></html>\n"
                + "<!-- FUSSZEILE -->\n"
                + "<html><body><div>Footer</div></body></html>";

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context(html)));

        verify(pdfService).generatePdfFromHtml(
                "<html><body><main>Body</main></body></html>",
                "<html><body><div>Header</div></body></html>",
                "<html><body><div>Footer</div></body></html>"
        );
        assertEquals("report.pdf", result.getNodeData().get("fileName"));
        assertEquals("application/pdf", result.getNodeData().get("mimeType"));
        assertEquals("output", result.getViaPort());
        assertEquals(node.getOutputs().stream().map(output -> output.key()).sorted().toList(),
                result.getNodeData().keySet().stream().sorted().toList());

        @SuppressWarnings("unchecked")
        var files = (List<FileUploadInputElementItem>) result.getNodeData().get("files");
        assertEquals(1, files.size());
        assertEquals("report.pdf", files.getFirst().getName());
        assertEquals("report.pdf", files.getFirst().getOriginalFileName());
        assertEquals(9, files.getFirst().getSize());
        assertTrue(files.getFirst().getUri().startsWith("process-instance-attachment:"));
    }

    @ParameterizedTest
    @CsvSource({"251, '', .pdf", "251, .pdf, .pdf", "251, .PDF, .PDF"})
    void acceptsFinalNamesAtTheStorageLimit(int nameLength, String suffix, String savedSuffix) throws Exception {
        var configuration = codeConfiguration("<p>Dokument</p>");
        var baseName = "a".repeat(nameLength);
        configuration.fileName = baseName + suffix;

        assertNull(validateAtAuthoring(configuration, DerivedRuntimeElementData.empty()));
        var result = node.init(context(configuration, new ProcessExecutionData()));

        var savedName = baseName + savedSuffix;
        assertEquals(savedName, result.getNodeData().get("fileName"));
        verify(processInstanceAttachmentSetService).create(argThat(set -> savedName.equals(set.getName())));
        verify(processInstanceAttachmentService).create(argThat(attachment -> savedName.equals(attachment.getFileName())));
    }

    @ParameterizedTest
    @CsvSource({"252, ''", "252, .pdf", "252, .PDF"})
    void rejectsOverlongNamesDuringAuthoringAndBeforeRendering(int nameLength, String suffix) {
        var configuration = codeConfiguration("<p>Dokument</p>");
        configuration.fileName = "a".repeat(nameLength) + suffix;

        assertEquals(Map.of(PdfActionNodeV1Config.FILE_NAME_FIELD_ID, List.of(FILE_NAME_TOO_LONG)),
                validateAtAuthoring(configuration, DerivedRuntimeElementData.empty()));
        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(configuration, new ProcessExecutionData())));

        assertEquals(FILE_NAME_TOO_LONG, exception.getMessage());
        verifyNoInteractions(pdfService, processInstanceAttachmentSetService, processInstanceAttachmentService);
    }

    @Test
    void checksADynamicFileNameAfterTheConfigurationHasBeenResolved() throws Exception {
        var layout = node.getConfigurationLayout(null);
        var fileNameField = PdfActionNodeV1Config.FILE_NAME_FIELD_ID;
        layout.setChildren(layout.getChildren().stream().filter(field -> fileNameField.equals(field.getId())).toList());
        var authored = new AuthoredElementValues();
        var prefix = "a".repeat(249);
        authored.putLiteral(fileNameField, prefix + "{{ $.suffix }}");
        var processData = new ProcessExecutionData().addProcessData("suffix", "123");
        var request = new ElementDerivationRequest(layout, authored, processData);
        var derivation = new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of()),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new InputVariableResolver(),
                mock(AssetSelectionValidationService.class)
        );

        var authoringData = derivation.derive(request, InputModeEvaluationContext.Authoring);
        assertFalse(authoringData.hasAnyError());
        var authoringConfig = ElementPOJOMapper.mapToPOJO(authoringData.getEffectiveValues(), node.getNodeConfigurationClass());
        assertNull(validateAtAuthoring(authoringConfig, authoringData));

        var runtimeData = derivation.derive(request, InputModeEvaluationContext.Runtime);
        assertFalse(runtimeData.hasAnyError());
        var runtimeConfig = ElementPOJOMapper.mapToPOJO(runtimeData.getEffectiveValues(), node.getNodeConfigurationClass());
        runtimeConfig.contentHtml = "<p>Dokument</p>";
        assertEquals(prefix + "123", runtimeConfig.fileName);

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(runtimeConfig, processData)));
        assertEquals(FILE_NAME_TOO_LONG, exception.getMessage());
        verifyNoInteractions(pdfService, processInstanceAttachmentSetService, processInstanceAttachmentService);
    }

    @Test
    void reportsInlineTemplateSyntaxAndFileNameErrorsTogetherDuringAuthoring() {
        var configuration = codeConfiguration("<p>Einleitung</p>\n<p>{{ unclosed</p>");
        configuration.fileName = "a".repeat(252);

        var errors = validateAtAuthoring(configuration, DerivedRuntimeElementData.empty());

        assertEquals(List.of(FILE_NAME_TOO_LONG), errors.get(PdfActionNodeV1Config.FILE_NAME_FIELD_ID));
        var diagnostics = errors.get(PdfActionNodeV1Config.CONTENT_HTML_CODE_FIELD_ID);
        assertEquals(1, diagnostics.size());
        assertTrue(diagnostics.getFirst().startsWith("Zeile 2 – "));
        verifyNoInteractions(pdfService, assetService, storageService);
    }

    @Test
    void validatesSyntaxWithoutEvaluatingTemplateExpressionsDuringAuthoring() {
        var configuration = codeConfiguration("<p>{{ $.person.name }}</p>");

        assertNull(validateAtAuthoring(configuration, DerivedRuntimeElementData.empty()));
        verifyNoInteractions(pdfService, assetService, storageService);
    }

    @Test
    void ignoresHiddenInlineTemplateWhenAnAssetIsSelected() {
        var configuration = assetConfiguration(UUID.randomUUID());
        configuration.contentHtml = "<p>{{ unclosed</p>";

        assertNull(validateAtAuthoring(configuration, DerivedRuntimeElementData.empty()));
        verifyNoInteractions(pdfService, assetService, storageService);
    }

    @Test
    void reportsAnAbsentTemplateSelectionBeforeLoadingAssets() {
        var configuration = assetConfiguration(UUID.randomUUID());
        configuration.contentHtmlTemplate = null;

        var exception = assertThrows(ProcessNodeExecutionExceptionMissingValue.class,
                () -> node.init(context(configuration, new ProcessExecutionData())));

        assertEquals("Wählen Sie eine HTML-Dokumentvorlage aus.", exception.getMessage());
        verifyNoInteractions(pdfService, assetService, storageService);
    }

    @Test
    void reportsInvalidInlineTemplateAsAConfigurationError() {
        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context("<p>{{ unclosed</p>")));

        assertInstanceOf(IllegalArgumentException.class, exception.getCause());
        assertTrue(exception.getMessage().contains("Prüfen Sie die Vorlagenausdrücke."));
        verifyNoInteractions(pdfService, processInstanceAttachmentSetService, processInstanceAttachmentService);
    }

    @Test
    void init_RejectsMultipleContentHtmlBlocksWithoutMarkers() throws Exception {
        var html = "<html><body><main>One</main></body></html>"
                + "<html><body><main>Two</main></body></html>";

        assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(html))
        );

        verify(pdfService, never()).generatePdfFromHtml(anyString(), anyString(), anyString());
    }

    @Test
    void portsAndOutputsDescribeTheCreatedPdf() {
        var ports = node.getPorts(codeConfiguration("<html></html>"));
        assertEquals(1, ports.size());
        assertEquals("output", ports.getFirst().key());
        assertEquals("Dokument erstellt", ports.getFirst().label());
        assertEquals("Der Vorgang wird hier fortgesetzt, nachdem das PDF erstellt und als Anlage gespeichert wurde.",
                ports.getFirst().description());
        assertEquals("Dateityp (MIME)", node.getOutputs().stream()
                .filter(output -> "mimeType".equals(output.key())).findFirst().orElseThrow().label());
        assertEquals("Dateiverweise", node.getOutputs().stream()
                .filter(output -> "files".equals(output.key())).findFirst().orElseThrow().label());
    }

    @ParameterizedTest
    @NullAndEmptySource
    void init_ExplainsMissingFileNameBeforeCallingTheRenderer(String fileName) throws Exception {
        var configuration = codeConfiguration("<html><body>Dokument</body></html>");
        configuration.fileName = fileName;

        var exception = assertThrows(ProcessNodeExecutionExceptionMissingValue.class,
                () -> node.init(context(configuration, new ProcessExecutionData())));

        assertEquals("Geben Sie einen Dateinamen für das PDF-Dokument an.", exception.getMessage());
        verify(pdfService, never()).generatePdfFromHtml(anyString(), anyString(), anyString());
    }

    /** The attachment does not exist yet if the conversion fails or is interrupted. */
    @Test
    void init_RecordsTheFileBeforeTheConversionAndReportsBothSteps() throws Exception {
        var events = new CopyOnWriteArrayList<Object>();
        when(processInstanceAttachmentService.create(any())).thenAnswer(call -> {
            events.add("store");
            return call.<ProcessInstanceAttachmentEntity>getArgument(0).setKey(UUID.randomUUID()).setStorageProviderId(1).setStoragePathFromRoot("/report.pdf");
        });
        events.clear();
        when(pdfService.generatePdfFromHtml(anyString(), anyString(), anyString())).thenAnswer(call -> {
            events.add("convert");
            return new byte[1];
        });

        node.init(new ProcessNodeExecutionInitContext<>(logger(), processNode(), processInstance(), task(), null,
                new ProcessExecutionData(), codeConfiguration("<html><body>Dokument</body></html>"), new EffectiveElementValues(),
                (nodeData, call) -> {
                    events.add(nodeData);
                    call.run();
                },
                (step, current, total) -> events.add(step)));

        assertTrue(node.runsOutsideTransaction());
        assertEquals(Map.of("fileName", "report.pdf", "mimeType", "application/pdf"), events.getFirst());
        // The call runs on a thread of its own, so it can start before or after the report.
        assertEquals(Set.of(ProcessTaskExecutionStep.CreatingDocument, "convert"), Set.copyOf(events.subList(1, 3)));
        assertEquals(List.of(ProcessTaskExecutionStep.StoringAttachments, "store"), events.subList(3, events.size()));
    }

    /** The client also limits its requests, unless the read timeout is 0. The limit must not end them earlier. */
    @ParameterizedTest
    @CsvSource({"2, 60, PT1M12S", "2, 0, P1DT12S"})
    void init_FailsWithoutAnAttachmentIfTheLimitExpires(long connectionTimeout, long readTimeout, Duration limit) throws Exception {
        httpServiceProperties.setConnectionTimeoutSeconds(connectionTimeout);
        httpServiceProperties.setReadTimeoutSeconds(readTimeout);
        var context = spy(context("<html><body>Dokument</body></html>"));
        doThrow(new TimeoutException()).when(context).runExternalCall(any(), any(), any(), any());

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context));

        verify(context).runExternalCall(any(), any(), eq(limit), any());
        assertEquals("Die PDF-Erstellung wurde unterbrochen.", exception.getMessage());
        verify(processInstanceAttachmentService, never()).create(any(ProcessInstanceAttachmentEntity.class));
    }

    @Test
    void init_RendererFailureKeepsItsCauseWithoutExposingInternalDetails() throws Exception {
        var cause = new IOException("Gotenberg internal host rejected 100% of content");
        when(pdfService.generatePdfFromHtml(anyString(), anyString(), anyString())).thenThrow(cause);

        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> node.init(context("<html><body>Dokument</body></html>")));

        assertEquals("Das PDF-Dokument konnte nicht erstellt werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
        verify(processInstanceAttachmentService, never()).create(any(ProcessInstanceAttachmentEntity.class));
    }

    @Test
    void init_AttachmentFailureKeepsItsCauseWithoutExposingStorageDetails() throws Exception {
        var cause = ResponseException.internalServerError("internal storage path 100%", new IOException("storage unavailable"));
        when(processInstanceAttachmentService.create(any(ProcessInstanceAttachmentEntity.class))).thenThrow(cause);

        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> node.init(context("<html><body>Dokument</body></html>")));

        assertEquals("Das erstellte PDF-Dokument konnte nicht als Anlage zum Vorgang gespeichert werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @Test
    void init_InterruptedRendererKeepsItsCauseAndRestoresTheInterruptFlag() throws Exception {
        var cause = new InterruptedException("internal renderer interrupted");
        when(pdfService.generatePdfFromHtml(anyString(), anyString(), anyString())).thenThrow(cause);

        try {
            var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                    () -> node.init(context("<html><body>Dokument</body></html>")));

            assertEquals("Die PDF-Erstellung wurde unterbrochen.", exception.getMessage());
            assertSame(cause, exception.getCause());
            assertTrue(Thread.currentThread().isInterrupted());
            verify(processInstanceAttachmentService, never()).create(any(ProcessInstanceAttachmentEntity.class));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void init_RendersAssetTemplateBeforeSplittingHtmlSections() throws Exception {
        var assetKey = UUID.randomUUID();
        var html = "<html><head>{% useBlock sharedStyles %}</head><body><div>Header</div></body></html>"
                + "<!-- KOPFZEILE -->"
                + "<html><head>{% useBlock sharedStyles %}</head><body><main>Body</main></body></html>"
                + "{% block sharedStyles %}<style>.shared{color:red;}</style>{% endblock %}";

        when(assetService.retrieve(assetKey)).thenReturn(Optional.of(
                new AssetEntity()
                        .setKey(assetKey)
                        .setPrivate(false)
                        .setStorageProviderId(11)
                        .setStoragePathFromRoot("templates/standardbrief.html")
        ));
        when(storageService.getDocumentContent(11, "templates/standardbrief.html"))
                .thenReturn(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(assetContext(assetKey)));

        verify(pdfService).generatePdfFromHtml(
                "<html><head><style>.shared{color:red;}</style></head><body><main>Body</main></body></html>",
                "<html><head><style>.shared{color:red;}</style></head><body><div>Header</div></body></html>",
                ""
        );
        assertEquals("report.pdf", result.getNodeData().get("fileName"));
        assertEquals(ExecutionSummaryMarkdown.withMetadata(null, Map.of(
                "templateSource", PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_ASSET_KEY,
                "templateFileName", "standardbrief.html",
                "templateAssetKey", assetKey.toString(),
                "templateSourceSha256", DigestUtils.sha256Hex(html)
        )), result.getRuntimeData());
        verify(assetService).retrieve(assetKey);
        verify(storageService).getDocumentContent(11, "templates/standardbrief.html");
    }

    @Test
    void leavesProcessDataToThePlatformAndRecordsOnlyTheSourceOfAnInlineTemplate() throws Exception {
        var html = "<p>Grüße {{ $.person }} {{ $$.caseNumber }} {{ _.pruefung.result }}</p>";
        var configuration = codeConfiguration(html);
        configuration.contentHtmlSource = null;
        var data = new ProcessExecutionData()
                .addProcessData("person", "Lina")
                .addProcessMetadata(Map.of("caseNumber", "DAV-42"))
                .addNodeResults(processNode().setDataKey("pruefung"), Map.of("result", "Bestätigt"));

        var result = node.init(context(configuration, data));

        verify(pdfService).generatePdfFromHtml("<p>Grüße Lina DAV-42 Bestätigt</p>", "", "");
        assertNull(result.getProcessData());
        assertEquals(ExecutionSummaryMarkdown.withMetadata(null, Map.of(
                "templateSource", PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_CODE,
                "templateSourceSha256", DigestUtils.sha256Hex(html)
        )), result.getRuntimeData());
    }

    @ParameterizedTest
    @MethodSource("templateLikeInputs")
    void init_PreservesTemplateSyntaxInCodeTemplateDataInAllSections(String input) throws Exception {
        var section = "<html><body>{{ $.input }}|{! $.input !}</body></html>";
        var configuration = codeConfiguration(section + "<!-- KOPFZEILE -->" + section + "<!-- FUSSZEILE -->" + section);
        var data = new ProcessExecutionData()
                .addProcessData("input", input)
                .addProcessData("secret", "must-not-appear");

        node.init(context(configuration, data));

        var expectedSection = "<html><body>" + input + "|" + input + "</body></html>";
        verify(pdfService).generatePdfFromHtml(expectedSection, expectedSection, expectedSection);
    }

    @ParameterizedTest
    @MethodSource("templateLikeInputs")
    void init_PreservesTemplateSyntaxInAssetDataAndSlotsInAllSections(String input) throws Exception {
        var assetKey = UUID.randomUUID();
        var section = "<html><body>{{ $.input }}"
                + "<div data-slot=\"text\" data-slot-type=\"text\">Default text</div>"
                + "<section data-slot=\"richtext\" data-slot-type=\"richtext\">Default content</section>"
                + "</body></html>";
        var html = section + "<!-- KOPFZEILE -->" + section + "<!-- FUSSZEILE -->" + section;
        when(assetService.retrieve(assetKey)).thenReturn(Optional.of(
                new AssetEntity().setKey(assetKey).setStorageProviderId(11).setStoragePathFromRoot("templates/test.html")
        ));
        when(storageService.getDocumentContent(11, "templates/test.html"))
                .thenReturn(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        var configuration = assetConfiguration(assetKey);
        configuration.contentHtmlTemplate.setSlots(Map.of("text", "{{ $.input }}", "richtext", "{{ $.input }}"));
        var data = new ProcessExecutionData()
                .addProcessData("input", input)
                .addProcessData("secret", "must-not-appear");

        node.init(context(configuration, data));

        var expectedSection = "<html><body>" + input
                + "<div data-slot=\"text\" data-slot-type=\"text\">" + input + "</div>"
                + "<section data-slot=\"richtext\" data-slot-type=\"richtext\"><p>" + input + "</p>\n</section>"
                + "</body></html>";
        verify(pdfService).generatePdfFromHtml(expectedSection, expectedSection, expectedSection);
    }

    private static List<String> templateLikeInputs() {
        return List.of(
                "{{ 7 * 7 }}",
                "{{ $.secret }}",
                "{! $.secret !}",
                "{% if true %}visible{% endif %}",
                "{# keep this comment #}",
                "{{ unclosed",
                "{% if true %}unclosed"
        );
    }

    @Test
    void getMetadata_ShouldForwardPdfAttachmentSetAsSingleFile() {
        var metadata = node.getMetadata(processNode(), codeConfiguration("<html></html>"), ProcessNodeDefinitionMetadata.empty());

        assertEquals(1, metadata.forwardedAttachmentSets().size());

        var attachmentSet = metadata.forwardedAttachmentSets().getFirst();
        assertEquals("pdfNode", attachmentSet.dataKey());
        assertEquals("report", attachmentSet.label());
        assertFalse(attachmentSet.isMultifile());
    }

    @Test
    void exportRemovesTheInstallationSpecificTemplateSelection() {
        var authored = new AuthoredElementValues();
        authored.putLiteral(PdfActionNodeV1Config.FILE_NAME_FIELD_ID, "Bescheid");
        authored.putLiteral(PdfActionNodeV1Config.CONTENT_HTML_CODE_FIELD_ID, "<p>Text</p>");
        authored.putLiteral(PdfActionNodeV1Config.CONTENT_HTML_ASSET_KEY_FIELD_ID,
                Map.of("assetKey", UUID.randomUUID().toString(), "slots", Map.of("logo", UUID.randomUUID().toString())));

        var exported = node.cleanConfigurationForExport(authored);

        assertEquals(2, exported.size());
        assertTrue(exported.containsKey(PdfActionNodeV1Config.FILE_NAME_FIELD_ID));
        assertTrue(exported.containsKey(PdfActionNodeV1Config.CONTENT_HTML_CODE_FIELD_ID));
    }

    private Map<String, List<String>> validateAtAuthoring(PdfActionNodeV1Config configuration, DerivedRuntimeElementData data) {
        return node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), configuration, data, ProcessNodeConfigurationValidationPhase.Authoring
        ));
    }

    private static ProcessNodeExecutionInitContext<PdfActionNodeV1Config> context(String html) {
        return context(codeConfiguration(html), new ProcessExecutionData());
    }

    private static ProcessNodeExecutionInitContext<PdfActionNodeV1Config> context(
            PdfActionNodeV1Config configuration, ProcessExecutionData data) {
        return new ProcessNodeExecutionInitContext(
                logger(),
                processNode(),
                processInstance(),
                task(),
                null,
                data,
                configuration
        );
    }

    private static ProcessNodeExecutionInitContext assetContext(UUID assetKey) {
        return new ProcessNodeExecutionInitContext(
                logger(),
                processNode(),
                processInstance(),
                task(),
                null,
                new ProcessExecutionData(),
                assetConfiguration(assetKey)
        );
    }

    private static PdfActionNodeV1Config codeConfiguration(String html) {
        var configuration = new PdfActionNodeV1Config();
        configuration.fileName = "report";
        configuration.contentHtmlSource = PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_CODE;
        configuration.contentHtml = html;
        return configuration;
    }

    private static PdfActionNodeV1Config assetConfiguration(UUID assetKey) {
        var configuration = new PdfActionNodeV1Config();
        configuration.fileName = "report";
        configuration.contentHtmlSource = PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_ASSET_KEY;
        configuration.contentHtmlTemplate = new HtmlTemplateInputElementValue()
                .setAssetKey(assetKey.toString())
                .setSlots(Map.of());
        return configuration;
    }

    private PdfActionNodeV1 createNode(TemplateRenderService templateRenderService) {
        var htmlTemplateInputElementResolver = new HtmlTemplateInputElementResolver(
                assetService,
                storageService,
                templateRenderService
        );

        return new PdfActionNodeV1(
                pdfService,
                templateRenderService,
                processInstanceAttachmentService,
                processInstanceAttachmentSetService,
                htmlTemplateInputElementResolver,
                httpServiceProperties
        );
    }

    private static ProcessNodeEntity processNode() {
        return new ProcessNodeEntity()
                .setId(NODE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setName("PDF")
                .setDataKey("pdfNode")
                .setProcessNodeDefinitionKey("de.aivot.core.pdf")
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());
    }

    private static ProcessInstanceEntity processInstance() {
        var now = Instant.now();

        return new ProcessInstanceEntity()
                .setId(PROCESS_INSTANCE_ID)
                .setAccessKey(UUID.randomUUID().toString())
                .setProcessId(PROCESS_ID)
                .setInitialProcessVersion(PROCESS_VERSION)
                .setStatus(ProcessInstanceStatus.Running)
                .setAssignedFileNumbers(java.util.List.of())
                .setIdentities(new IdentityDataMap())
                .setStarted(now)
                .setUpdated(now)
                .setInitialPayload(Map.of())
                .setInitialNodeId(1);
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
                .setPreviousProcessInstanceTaskId(null)
                .setPreviousProcessNodePortKey(null)
                .setStatus(ProcessTaskStatus.Running)
                .setStarted(now)
                .setUpdated(now)
                .setRuntimeData(Map.of())
                .setNodeData(Map.of())
                .setProcessData(Map.of());
    }

    private static ProcessNodeExecutionLogger logger() {
        return new ProcessNodeExecutionLogger(
                PROCESS_INSTANCE_ID,
                TASK_ID,
                null,
                null,
                proxy(ProcessInstanceHistoryEventRepository.class, (methodName, args) -> switch (methodName) {
                    case "save" -> args[0];
                    default -> unsupported(methodName);
                })
        );
    }

    @FunctionalInterface
    private interface MethodHandler {
        Object invoke(String methodName, Object[] args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, MethodHandler handler) {
        return (T) Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[]{type},
                (proxy, method, args) -> {
                    var methodName = method.getName();
                    return switch (methodName) {
                        case "toString" -> type.getSimpleName() + "TestProxy";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> handler.invoke(methodName, args);
                    };
                }
        );
    }

    private static Object unsupported(String methodName) {
        throw new UnsupportedOperationException("Unexpected repository method call in test: " + methodName);
    }
}
