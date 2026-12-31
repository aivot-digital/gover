package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.CodeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.HtmlTemplateInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.HtmlTemplateInputElementResolver;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.services.pdf.PdfHtmlSections;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeoutException;

import static de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity.MAX_FILE_NAME_LENGTH;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.document;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.section;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.text;

/** Renders a process document and makes the saved attachment available to subsequent nodes. */
@Component
public class PdfActionNodeV1 implements ProcessNodeDefinition<PdfActionNodeV1Config> {
    public static final String NODE_KEY = "pdf";

    private static final String PORT_NAME = "output";
    private static final String MIME_TYPE = "application/pdf";
    // For what the timeouts of the client leave out, e.g. resolving the host name.
    private static final Duration CALL_LIMIT_MARGIN = Duration.ofSeconds(10);

    private static final String OUTPUT_NAME_FILE_NAME = "fileName";
    private static final String OUTPUT_NAME_MIME_TYPE = "mimeType";
    private static final String OUTPUT_NAME_SIZE_BYTES = "sizeBytes";
    private static final String OUTPUT_NAME_ATTACHMENT_KEY = "attachmentKey";
    private static final String OUTPUT_NAME_STORAGE_PROVIDER_ID = "storageProviderId";
    private static final String OUTPUT_NAME_STORAGE_PATH_FROM_ROOT = "storagePathFromRoot";
    private static final String OUTPUT_NAME_FILES = "files";
    private static final String OUTPUT_FILES_TYPE_DEFINITION =
            "Array<{ name: string; originalFileName: string; uri: string; size: number; }>";

    private static final String TEMPLATE_SOURCE = "templateSource";
    private static final String TEMPLATE_FILE_NAME = "templateFileName";
    private static final String TEMPLATE_ASSET_KEY = "templateAssetKey";
    private static final String TEMPLATE_SOURCE_SHA256 = "templateSourceSha256";
    private static final String FILE_NAME_TOO_LONG =
            "Der fertige Dateiname darf einschließlich der Endung .pdf höchstens %d Zeichen lang sein."
                    .formatted(MAX_FILE_NAME_LENGTH);

    private final PdfService pdfService;
    private final TemplateRenderService templateRenderService;
    private final ProcessInstanceAttachmentService processInstanceAttachmentService;
    private final ProcessInstanceAttachmentSetService processInstanceAttachmentSetService;
    private final HtmlTemplateInputElementResolver htmlTemplateInputElementResolver;
    private final HttpServiceProperties httpServiceProperties;

    public PdfActionNodeV1(PdfService pdfService,
                           TemplateRenderService templateRenderService,
                           ProcessInstanceAttachmentService processInstanceAttachmentService,
                           ProcessInstanceAttachmentSetService processInstanceAttachmentSetService,
                           HtmlTemplateInputElementResolver htmlTemplateInputElementResolver,
                           HttpServiceProperties httpServiceProperties) {
        this.pdfService = pdfService;
        this.templateRenderService = templateRenderService;
        this.processInstanceAttachmentService = processInstanceAttachmentService;
        this.processInstanceAttachmentSetService = processInstanceAttachmentSetService;
        this.htmlTemplateInputElementResolver = htmlTemplateInputElementResolver;
        this.httpServiceProperties = httpServiceProperties;
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return NODE_KEY;
    }

    @Nonnull
    @Override
    public String getComponentVersion() {
        return "1.0.0";
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
    }

    @Nonnull
    @Override
    public ProcessNodeType getType() {
        return ProcessNodeType.Action;
    }

    @Override
    public boolean runsOutsideTransaction() {
        return true;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionType[] getExecutionTypes() {
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic};
    }

    @Nonnull
    @Override
    public String getName() {
        return "Dokument erstellen (PDF)";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Erstellt ein PDF aus einer HTML-Dokumentvorlage und legt es als Anlage im Vorgang ab.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Erstellen Sie standardisierte Schreiben, Bestätigungen oder Nachweise mit Angaben aus dem Vorgang. Prosuna erzeugt daraus automatisch ein PDF und speichert es als Anlage. Für einen anschließenden Versand verbinden Sie zum Beispiel „E-Mail versenden“ oder „Nachricht an Identität senden“.

                # Was richten Sie ein?

                Geben Sie unter **„Dateiname“** den Namen der PDF-Datei an. Sie können Variablen einfügen. Prosuna ergänzt die Endung `.pdf` bei Bedarf. Der fertige Dateiname darf einschließlich Endung höchstens %d Zeichen lang sein.

                Wählen Sie unter **„Quelle der Dokumentvorlage“** zwischen einer HTML-Datei aus „Dateien und Medien“ und direkt hinterlegtem HTML-Code. Über „Inhalte anpassen“ können Sie die dafür vorbereiteten Bereiche einer HTML-Datei für dieses Prozesselement befüllen. Text und formatierter Text können Angaben aus dem Vorgang enthalten. Für Bildbereiche wählen Sie ein Bild aus.

                Vorlagenausdrücke können auf Vorgangsdaten (`$`), geschützte Vorgangsdaten (`$$`) und verfügbare Elementdaten (`_`) zugreifen. Für das Erstellen oder Bearbeiten eigener HTML-Dokumentvorlagen sind HTML-Kenntnisse erforderlich.

                # Was passiert bei der Ausführung?

                Prosuna setzt die verfügbaren Werte in die Dokumentvorlage ein und bereitet gegebenenfalls Kopf- und Fußzeile vor. Anschließend wird das PDF erstellt und in einem neuen Anlagensatz des Vorgangs gespeichert. Der Anlagensatz trägt den fertigen Dateinamen und verwendet den Datenschlüssel des Prozesselements. Der Vorgangsverlauf zeigt währenddessen den aktuellen Schritt. Sie können den Vorgang in dieser Zeit sperren oder beenden.

                Der Vorgang wird nach dem Speichern der Anlage über „Dokument erstellt“ fortgesetzt. Bei einem Fehler in der Vorlage, der PDF-Erstellung oder der Speicherung schlägt die Aufgabe fehl. Eine bereits gespeicherte Anlage löscht Prosuna, wenn die Aufgabe fehlschlägt oder ihr Ergebnis nicht übernommen wird. Sie können die Aufgabe deshalb erneut ausführen, auch wenn der Vorgangsverlauf „Ergebnis unbekannt“ zeigt.

                # Welches Ergebnis steht danach bereit?

                Das PDF steht als Anlage im Vorgang bereit. In den Elementdaten finden Sie den Dateinamen, den Dateityp, die Größe, den Anlagenschlüssel, die Speicherangaben und eine Liste mit dem Dateiverweis auf die erzeugte Anlage.

                Über die allgemeinen Ausgangsdatenzuweisungen können Sie „Dateiverweise“ zusätzlich in die Vorgangsdaten übernehmen, zum Beispiel nach `$.dokumente`. Ohne eine solche Zuordnung bleibt der Dateiverweis in den Elementdaten verfügbar.

                Im Vorgangsverlauf finden Sie den Zeitpunkt der Erstellung, einen Link zur Anlage und die Quelle der Dokumentvorlage. Bei HTML-Dateien hält Prosuna auch Dateiname und Dateischlüssel fest. Der SHA-256-Fingerabdruck identifiziert den HTML-Quelltext vor dem Einsetzen der Werte und Anpassungen.

                # Wie sieht ein Beispiel aus?

                Sie wählen eine vorbereitete Briefvorlage mit dem Bereich „Name“ und fügen dort die Variable `$.kontakt.name` ein. Als Dateinamen hinterlegen Sie „Bestätigung“. Prosuna erstellt „Bestätigung.pdf“ und speichert die Datei als Anlage. Im nächsten Schritt kann der zugehörige Anlagensatz mit einer Nachricht versendet werden.

                # Was ist zu beachten?

                Im Anpassungsdialog sehen Sie eine HTML-Vorschau. Für ausgewählte HTML-Dateien können Sie dort auch eine Druckvorschau mit Testdaten öffnen. Sie verwendet die für Dateivorlagen freigegebenen Vorlagenfunktionen. Prüfen Sie das PDF in einem Testvorgang, wenn es auf Seitenumbrüche und das genaue Erscheinungsbild ankommt.

                Für Kopf- und Fußzeilen verwenden Sie die technischen Trennzeichen `<!-- KOPFZEILE -->` und `<!-- FUSSZEILE -->`. Die Kopfzeile steht vor `<!-- KOPFZEILE -->`, danach folgt der Dokumentinhalt. `<!-- FUSSZEILE -->` steht zwischen Dokumentinhalt und Fußzeile. Beide Trennzeichen sind optional und dürfen jeweils höchstens einmal vorkommen. Wenn Sie beide verwenden, muss der Kopfzeilentrenner zuerst stehen. Ohne Trennzeichen wird die gesamte HTML-Dokumentvorlage als Dokumentinhalt verwendet.

                Low-Code-Skripte in der Konfiguration dieses Prozesselements können Daten nur lesen. Führen Sie Änderungen an Anlagensätzen und Datenobjekten sowie HTTP-POST-Anfragen aus Skripten in einem vorherigen Prozesselement aus.
                """.formatted(MAX_FILE_NAME_LENGTH);
    }

    @Nonnull
    @Override
    public Class<PdfActionNodeV1Config> getNodeConfigurationClass() {
        return PdfActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper
                    .createFromPOJO(PdfActionNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerErrorWithDetails(
                    e,
                    "Die Einstellungen für „Dokument erstellen (PDF)“ konnten nicht geladen werden.",
                    null
            );
        }

        layout
                .findChild(PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_ID, SelectInputElement.class)
                .ifPresent(element -> element.setOptions(List.of(
                        SelectInputElementOption.of(PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_ASSET_KEY, "Aus „Dateien und Medien“ auswählen"),
                        SelectInputElementOption.of(PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_CODE, "HTML direkt hinterlegen")
                )));

        layout
                .findChild(PdfActionNodeV1Config.CONTENT_HTML_CODE_FIELD_ID, CodeInputElement.class)
                .ifPresent(element -> {
                    element.setVisibility(ElementVisibilityFunctions.of(
                                    NoCodeExpression.of(
                                            NoCodeEqualsOperator.OPERATOR_ID,
                                            NoCodeReference.of(PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_ID),
                                            NoCodeStaticValue.of(PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_CODE)
                                    )
                            )
                            .recalculateReferencedIds());
                });

        layout
                .findChild(PdfActionNodeV1Config.CONTENT_HTML_ASSET_KEY_FIELD_ID, HtmlTemplateInputElement.class)
                .ifPresent(element -> {
                    element.setVisibility(ElementVisibilityFunctions.of(
                                    NoCodeExpression.of(
                                            NoCodeEqualsOperator.OPERATOR_ID,
                                            NoCodeReference.of(PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_ID),
                                            NoCodeStaticValue.of(PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_ASSET_KEY)
                                    )
                            )
                            .recalculateReferencedIds());
                });

        return layout;
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull PdfActionNodeV1Config configuration) {
        return List.of(
                new ProcessNodePort(
                        PORT_NAME,
                        "Dokument erstellt",
                        "Der Vorgang wird hier fortgesetzt, nachdem das PDF erstellt und als Anlage gespeichert wurde."
                )
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(
                        OUTPUT_NAME_FILE_NAME,
                        "Dateiname",
                        "Der Dateiname des erzeugten PDF-Dokuments.",
                        "string"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_MIME_TYPE,
                        "Dateityp (MIME)",
                        "Der technische Dateityp der erzeugten PDF-Datei: application/pdf.",
                        "string"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_ATTACHMENT_KEY,
                        "Anlagenschlüssel",
                        "Der Schlüssel der erzeugten PDF-Anlage im Vorgang.",
                        "string"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_STORAGE_PROVIDER_ID,
                        "Speicheranbieter-ID",
                        "Die ID des Speicheranbieters der erzeugten Anlage.",
                        "number"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_STORAGE_PATH_FROM_ROOT,
                        "Speicherpfad",
                        "Der Pfad zur erzeugten Anlage im Speicheranbieter.",
                        "string"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_SIZE_BYTES,
                        "Dateigröße in Bytes",
                        "Die Größe des erzeugten PDF-Dokuments in Bytes.",
                        "number"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_FILES,
                        "Dateiverweise",
                        "Eine Liste mit dem Dateiverweis auf die erzeugte PDF-Anlage zur Weiterverwendung in Feldern für Datei-Anlagen.",
                        OUTPUT_FILES_TYPE_DEFINITION
                )
        );
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                     @Nonnull PdfActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        if (StringUtils.isNullOrEmpty(configuration.fileName)) {
            return previousMetadata;
        }

        return ProcessNodeDefinitionMetadata
                .reuse(previousMetadata)
                .addForwardedAttachmentSet(
                        processNodeEntity.getDataKey(),
                        configuration.fileName,
                        null,
                        false,
                        processNodeEntity
                );
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<PdfActionNodeV1Config> context) {
        if (!context.isAuthoring()) {
            return null;
        }

        var configuration = context.configuration();
        var errors = new LinkedHashMap<String, List<String>>();
        var fileName = configuration.fileName;
        // Authored text can still contain template expressions even when its input mode is literal.
        if (!context.isDeferred(PdfActionNodeV1Config.FILE_NAME_FIELD_ID)
                && StringUtils.isNotNullOrEmpty(fileName)
                && fileName.equals(TemplateRenderService.extractLiteralText(fileName))
                && withPdfExtension(fileName).length() > MAX_FILE_NAME_LENGTH) {
            errors.put(PdfActionNodeV1Config.FILE_NAME_FIELD_ID, List.of(FILE_NAME_TOO_LONG));
        }

        if (PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_CODE.equals(configuration.contentHtmlSource)) {
            var diagnostics = templateRenderService.validateInterpolationSyntax(configuration.contentHtml);
            if (!diagnostics.isEmpty()) {
                errors.put(PdfActionNodeV1Config.CONTENT_HTML_CODE_FIELD_ID, diagnostics.stream()
                        .map(diagnostic -> "Zeile %d – %s".formatted(diagnostic.lineNumber(), diagnostic.message()))
                        .toList());
            }
        }
        return errors.isEmpty() ? null : errors;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<PdfActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var executionData = context.getCurrentProcessExecutionData();

        var fileName = configuration.fileName;
        if (StringUtils.isNullOrEmpty(fileName)) {
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Geben Sie einen Dateinamen für das PDF-Dokument an."
            );
        }
        fileName = withPdfExtension(fileName);
        if (fileName.length() > MAX_FILE_NAME_LENGTH) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(FILE_NAME_TOO_LONG);
        }

        var template = renderTemplate(configuration, executionData);
        if (StringUtils.isNullOrEmpty(template.html())) {
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Der HTML-Inhalt für das PDF-Dokument ist leer."
            );
        }

        // Resolve the whole template before splitting so shared blocks remain available across sections.
        // Never interpolate the rendered sections again: they contain untrusted process and slot values.
        var pdfHtmlSections = PdfHtmlSections.parse(template.html());

        var readTimeoutSeconds = httpServiceProperties.getReadTimeoutSeconds();
        byte[] pdfBytes;
        try {
            pdfBytes = context.runExternalCall(
                    Map.of(OUTPUT_NAME_FILE_NAME, fileName, OUTPUT_NAME_MIME_TYPE, MIME_TYPE),
                    ProcessTaskExecutionStep.CreatingDocument,
                    CALL_LIMIT_MARGIN
                            .plusSeconds(httpServiceProperties.getConnectionTimeoutSeconds())
                            // The client waits without a limit for 0, so a day only ends requests that hang.
                            .plus(readTimeoutSeconds == 0 ? Duration.ofDays(1) : Duration.ofSeconds(readTimeoutSeconds)),
                    () -> pdfService.generatePdfFromHtml(
                            pdfHtmlSections.content(),
                            pdfHtmlSections.header(),
                            pdfHtmlSections.footer()
                    )
            );
        } catch (PdfService.InvalidLetterLayoutException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(e, e.getMessage());
        } catch (InterruptedException | TimeoutException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Die PDF-Erstellung wurde unterbrochen."
            );
        } catch (ProcessNodeExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new ProcessNodeExecutionExceptionIO(
                    e, "%s",
                    "Das PDF-Dokument konnte nicht erstellt werden."
            );
        }

        context.reportStep(ProcessTaskExecutionStep.StoringAttachments);
        ProcessInstanceAttachmentEntity attachment;
        try {
            var attachmentSet = processInstanceAttachmentSetService.create(
                    new ProcessInstanceAttachmentSetEntity()
                            .setName(fileName)
                            .setDataKey(context.getThisNode().getDataKey())
                            .setProcessInstanceId(context.getThisProcessInstance().getId())
                            .setProcessInstanceTaskId(context.getThisTask().getId())
            );

            attachment = processInstanceAttachmentService.create(
                    ProcessInstanceAttachmentEntity.of(
                            fileName,
                            1,
                            context.getThisProcessInstance().getId(),
                            context.getThisTask().getId(),
                            pdfBytes
                    ).setAttachmentSetId(attachmentSet.getId())
            );
        } catch (ResponseException e) {
            throw new ProcessNodeExecutionExceptionIO(
                    e, "%s",
                    "Das erstellte PDF-Dokument konnte nicht als Anlage zum Vorgang gespeichert werden."
            );
        }

        var nodeData = new LinkedHashMap<String, Object>();
        nodeData.put(OUTPUT_NAME_FILE_NAME, fileName);
        nodeData.put(OUTPUT_NAME_MIME_TYPE, MIME_TYPE);
        nodeData.put(OUTPUT_NAME_SIZE_BYTES, pdfBytes.length);
        nodeData.put(OUTPUT_NAME_ATTACHMENT_KEY, attachment.getKey());
        nodeData.put(OUTPUT_NAME_STORAGE_PROVIDER_ID, attachment.getStorageProviderId());
        nodeData.put(OUTPUT_NAME_STORAGE_PATH_FROM_ROOT, attachment.getStoragePathFromRoot());
        try {
            nodeData.put(OUTPUT_NAME_FILES, List.of(FileUploadMultipartInputService.buildAttachmentItem(attachment, pdfBytes.length)));
        } catch (ResponseException e) {
            throw new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Der Dateiverweis für das erstellte PDF-Dokument konnte nicht bereitgestellt werden."
            );
        }

        return new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(PORT_NAME)
                .setNodeData(nodeData)
                .setRuntimeData(ExecutionSummaryMarkdown.withMetadata(null, template.sourceMetadata()));
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<PdfActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var source = StringUtils.toNullableTrimmedString(summary.metadata(TEMPLATE_SOURCE));
        var fileName = StringUtils.toNullableTrimmedString(summary.data(OUTPUT_NAME_FILE_NAME));
        var attachmentKey = StringUtils.toNullableTrimmedString(summary.data(OUTPUT_NAME_ATTACHMENT_KEY));
        var templateAssetKey = summary.metadata(TEMPLATE_ASSET_KEY);
        var templateName = StringUtils.toNullableTrimmedString(summary.metadata(TEMPLATE_FILE_NAME));
        if (source == null) {
            source = templateSource(context.configurationOfExecutingNode());
        }
        if (PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_CODE.equals(source)) {
            templateName = "Direkt hinterlegte HTML-Dokumentvorlage";
        }

        return "Das PDF-Dokument" + (fileName == null ? "" : " „" + text(fileName) + "“")
                + " wurde" + summary.completedAt() + " erstellt."
                + detail("Dokumentvorlage", templateName)
                + (templateAssetKey == null ? "" : detail("Vorlagenquelle", "Dateien und Medien"))
                + detail("Dateischlüssel der Vorlage", templateAssetKey)
                + detail("SHA-256-Fingerabdruck der Vorlage", summary.metadata(TEMPLATE_SOURCE_SHA256))
                + (attachmentKey == null ? "" : section("Dokument", document(attachmentKey, fileName)))
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(PdfActionNodeV1Config.CONTENT_HTML_ASSET_KEY_FIELD_ID);
        return configuration;
    }

    @Nonnull
    private static String withPdfExtension(@Nonnull String fileName) {
        return fileName.toLowerCase(Locale.ROOT).endsWith(".pdf") ? fileName : fileName + ".pdf";
    }

    @Nonnull
    private static String templateSource(@Nonnull PdfActionNodeV1Config configuration) {
        return StringUtils.isNullOrEmpty(configuration.contentHtmlSource)
                ? PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_CODE
                : configuration.contentHtmlSource;
    }

    @Nonnull
    private RenderedTemplate renderTemplate(@Nonnull PdfActionNodeV1Config configuration,
                                            @Nonnull ProcessExecutionData executionData) throws ProcessNodeExecutionException {
        var contentSource = templateSource(configuration);

        if (PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_CODE.equals(contentSource)) {
            var sourceHtml = configuration.contentHtml;
            if (StringUtils.isNullOrEmpty(sourceHtml)) {
                throw new ProcessNodeExecutionExceptionMissingValue("Hinterlegen Sie den HTML-Code der Dokumentvorlage.");
            }
            String html;
            try {
                html = templateRenderService.interpolate(executionData, sourceHtml);
            } catch (IllegalArgumentException e) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        e, "Der HTML-Code der Dokumentvorlage konnte nicht verarbeitet werden. Prüfen Sie die Vorlagenausdrücke."
                );
            }
            if (StringUtils.isNullOrEmpty(html)) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Der HTML-Inhalt für das PDF-Dokument ist leer."
                );
            }
            return new RenderedTemplate(html, Map.of(
                    TEMPLATE_SOURCE, contentSource,
                    TEMPLATE_SOURCE_SHA256, DigestUtils.sha256Hex(sourceHtml)
            ));
        }

        if (PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_ASSET_KEY.equals(contentSource)) {
            var asset = htmlTemplateInputElementResolver.resolve(configuration.contentHtmlTemplate, executionData);
            return new RenderedTemplate(asset.html(), Map.of(
                    TEMPLATE_SOURCE, contentSource,
                    TEMPLATE_FILE_NAME, asset.fileName(),
                    TEMPLATE_ASSET_KEY, asset.assetKey().toString(),
                    TEMPLATE_SOURCE_SHA256, asset.sourceSha256()
            ));
        }

        throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                "Die ausgewählte Quelle für die Dokumentvorlage ist nicht verfügbar. Quelle: %s.",
                StringUtils.quote(contentSource)
        );
    }

    private record RenderedTemplate(@Nonnull String html, @Nonnull Map<String, String> sourceMetadata) {}
}
