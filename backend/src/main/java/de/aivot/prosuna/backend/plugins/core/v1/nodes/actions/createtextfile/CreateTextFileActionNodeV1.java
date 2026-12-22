package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.createtextfile;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.CheckboxInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.CodeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessDataKeyInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.input.InputVariableReference;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.javascript.exceptions.JavascriptException;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.bool.NoCodeAndOperator;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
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
import de.aivot.prosuna.backend.process.services.ProcessDataService;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.createtextfile.CreateTextFileActionNodeV1Config.*;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;

/** Materializes text or process data as a single task-owned attachment. */
@Component
public class CreateTextFileActionNodeV1 implements ProcessNodeDefinition<CreateTextFileActionNodeV1Config> {
    public static final String NODE_KEY = "create_text_file";
    private static final String PORT_OUTPUT = "output";
    private static final String OUTPUT_FILES = "files";
    private static final String JSON_EXTENSION = ".json";
    private static final String DEFAULT_TEXT_ENCODING = "UTF-8";
    private static final List<String> TEXT_ENCODINGS = List.of(DEFAULT_TEXT_ENCODING, "Windows-1252", "ISO-8859-1");
    private static final int MAX_FILE_NAME_LENGTH = 255;
    private static final String DEFAULT_JSON_LOW_CODE = """
            // Ergänzen Sie die Felder, die Sie in der JSON-Datei benötigen.
            ({
                vorgangskennung: $$.caseNumber,
            });
            """;

    // Capture the JSON operations before evaluating the author’s script, which can redefine JavaScript globals.
    private static final JavascriptCode LOW_CODE_JSON_SERIALIZER = JavascriptCode.of("""
            ((stringify, isFinite, Map, Set, Number, unboxNumber) => (data, indentation) =>
                stringify(data, (key, value) => {
                    const number = value instanceof Number ? unboxNumber(value) : value;
                    if (value instanceof Map || value instanceof Set ||
                        (typeof number === "number" && !isFinite(number))) {
                        throw new TypeError("Unsupported JSON value");
                    }
                    return value;
                }, indentation)
            )(JSON.stringify, Number.isFinite, Map, Set, Number, Function.prototype.call.bind(Number.prototype.valueOf))
            """);

    private final ObjectWriter compactJsonWriter;
    private final ObjectWriter indentedJsonWriter;
    private final JavascriptEngineFactoryService javascriptEngineFactory;
    private final TemplateRenderService templateRenderService;
    private final InputVariableResolver inputVariableResolver;
    private final TextFileAttachmentWriter writer;

    public CreateTextFileActionNodeV1(@Nonnull JsonMapper jsonMapper,
                                      @Nonnull JavascriptEngineFactoryService javascriptEngineFactory,
                                      @Nonnull TemplateRenderService templateRenderService,
                                      @Nonnull InputVariableResolver inputVariableResolver,
                                      @Nonnull TextFileAttachmentWriter writer) {
        var indenter = new DefaultIndenter("  ", "\n");
        this.compactJsonWriter = jsonMapper.writer().without(SerializationFeature.INDENT_OUTPUT);
        this.indentedJsonWriter = jsonMapper.writer().with(new DefaultPrettyPrinter()
                .withObjectIndenter(indenter)
                .withArrayIndenter(indenter));
        this.javascriptEngineFactory = javascriptEngineFactory;
        this.templateRenderService = templateRenderService;
        this.inputVariableResolver = inputVariableResolver;
        this.writer = writer;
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

    @Nonnull
    @Override
    public ProcessNodeExecutionType[] getExecutionTypes() {
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic};
    }

    @Nonnull
    @Override
    public String getName() {
        return "Textdatei erstellen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Speichert vorbereiteten Text oder JSON-Daten als Datei in einem neuen Anlagensatz.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Stellen Sie eine Textdatei für einen Folgeschritt bereit, etwa eine CSV-Datei zur Ablage für ein Fachsystem oder einen JSON-Auszug aus den Vorgangsdaten.

                # Was richten Sie ein?

                Wählen Sie unter **„Dateiinhalt erzeugen“**, ob Sie Text übernehmen oder Daten als JSON speichern möchten. Geben Sie unter **„Dateiname“** den Namen der Datei ein. Angaben aus dem Vorgang können in den Namen einfließen. Verwenden Sie für Text eine passende Dateiendung wie `.txt` oder `.csv`. Im JSON-Modus ergänzt Prosuna bei Bedarf `.json`.

                Im Textmodus schreiben Sie unter **„Dateiinhalt“** im Eingabemodus **„Wert“** eine Textvorlage. Über **„Variable referenzieren“** fügen Sie einen Platzhalter wie `{{ $.brief.nachricht }}` an der Cursorposition ein. Beim Erstellen der Datei setzt Prosuna die Werte aus dem Vorgang ein.

                Über den Eingabemodus können Sie den fertigen Text auch aus einer Variablen übernehmen oder mit einem No-Code-Ausdruck oder Low-Code-Skript erzeugen. Das Skript muss den Dateiinhalt als Text liefern.

                Unter **„Zeichenkodierung“** wählen Sie, wie Prosuna die Textdatei speichert. Standardmäßig verwendet Prosuna UTF-8. Wählen Sie Windows-1252 oder ISO-8859-1, wenn das empfangende System diese Kodierung erwartet.

                Im JSON-Modus wählen Sie unter **„Datenquelle“** die gesamten Vorgangsdaten, einen einzelnen Wert oder **„Daten mit Low-Code zusammenstellen“**. Für einen einzelnen Wert geben Sie seinen **„Datenschlüssel“** an. Beim **„Low-Code-Skript (JavaScript)“** muss der letzte Ausdruck ein Objekt oder eine Liste ergeben. Standardmäßig speichert Prosuna die Datei mit Einrückungen und Zeilenumbrüchen. Aktivieren Sie **„JSON minimieren“** für eine kompakte Ausgabe.

                Fügen Sie im Skript über **„Variable referenzieren“** einen JavaScript-Ausdruck wie `$.brief.nachricht` ein. Die Schreibweise `{{ … }}` gehört zu Textvorlagen. Setzen Sie ein Objekt als letzten Ausdruck in runde Klammern, etwa `({ betreff: $.brief.nachricht })`.

                # Was passiert bei der Ausführung?

                Prosuna speichert die Datei als Anlage in einem neuen Anlagensatz, der den Namen des Prozesselements trägt. Textdateien verwenden die gewählte Zeichenkodierung. JSON-Dateien werden in UTF-8 gespeichert. Danach wird der Vorgang am Ausgang **„Datei erstellt“** fortgesetzt.

                # Welches Ergebnis steht danach bereit?

                Folgeschritte können den Anlagensatz über den Datenschlüssel dieses Prozesselements auswählen. Unter **„Dateiverweise“** steht ein Verweis auf die erstellte Anlage in den Elementdaten bereit. Im Verlauf sehen Sie den Dateinamen und die Dateigröße.

                # Wie sieht ein Beispiel aus?

                Für einen CSV-Export können Sie eine Kopfzeile schreiben und mit `{% for buchung in $.buchungen %}…{% endfor %}` eine Zeile pro Buchung erzeugen. Wenn Sie Felder vor der Ausgabe aufbereiten möchten, können Sie den CSV-Text mit einem Low-Code-Skript erzeugen. Das Prozesselement „Anlagen bei Speicheranbieter speichern“ kann den Anlagensatz anschließend im vorgesehenen Übergabeordner ablegen.

                Für einen JSON-Export können Sie die Vorgangskennung und eine Liste von Buchungen zusammenstellen. Das Skript `({ vorgangsnummer: $$.caseNumber, positionen: $.buchungen })` liefert beide Werte in einem Objekt.

                # Was ist zu beachten?

                Prosuna erhält Leerzeichen und Zeilenumbrüche im Text. Richten Sie Spalten, Trennzeichen und Maskierung der CSV-Datei so ein, wie das empfangende Fachsystem sie erwartet. Enthält der Text Zeichen, die sich mit der gewählten Zeichenkodierung nicht darstellen lassen, schlägt die Aufgabe fehl. Die Auswahl „Gesamte Vorgangsdaten“ umfasst den aktuellen fachlichen Datenstand unter `$`. Fehlt die ausgewählte Datenquelle oder kann die Datei nicht gespeichert werden, schlägt die Aufgabe fehl.
                """;
    }

    @Nonnull
    @Override
    public Class<CreateTextFileActionNodeV1Config> getNodeConfigurationClass() {
        return CreateTextFileActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    public AuthoredElementValues getInitialConfiguration() {
        return new AuthoredElementValues()
                .putLiteral(MODE_FIELD_ID, MODE_TEXT)
                .putLiteral(TEXT_ENCODING_FIELD_ID, DEFAULT_TEXT_ENCODING)
                .putLiteral(JSON_SOURCE_FIELD_ID, JSON_SOURCE_PATH)
                .putLiteral(JSON_LOW_CODE_FIELD_ID, DEFAULT_JSON_LOW_CODE);
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper.createFromPOJO(CreateTextFileActionNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für „Textdatei erstellen“ konnten nicht geladen werden.");
        }

        layout.findChild(MODE_FIELD_ID, SelectInputElement.class).ifPresent(field -> field.setOptions(List.of(
                SelectInputElementOption.of(MODE_TEXT, "Text übernehmen"),
                SelectInputElementOption.of(MODE_JSON, "Daten als JSON speichern")
        )));
        layout.findChild(TEXT_TEMPLATE_FIELD_ID, CodeInputElement.class).ifPresent(field -> field.setVisibility(
                ElementVisibilityFunctions.of(isSelected(MODE_FIELD_ID, MODE_TEXT)).recalculateReferencedIds()
        ));
        layout.findChild(TEXT_ENCODING_FIELD_ID, SelectInputElement.class).ifPresent(field -> {
            field.setOptions(TEXT_ENCODINGS.stream().map(encoding -> SelectInputElementOption.of(encoding, encoding)).toList());
            field.setVisibility(ElementVisibilityFunctions.of(isSelected(MODE_FIELD_ID, MODE_TEXT)).recalculateReferencedIds());
            field.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(DEFAULT_TEXT_ENCODING)));
        });
        layout.findChild(JSON_SOURCE_FIELD_ID, SelectInputElement.class).ifPresent(field -> {
            field.setOptions(List.of(
                    SelectInputElementOption.of(JSON_SOURCE_PATH, "Ein Wert aus den Vorgangsdaten"),
                    SelectInputElementOption.of(JSON_SOURCE_PROCESS_DATA, "Gesamte Vorgangsdaten"),
                    SelectInputElementOption.of(JSON_SOURCE_LOW_CODE, "Daten mit Low-Code zusammenstellen")
            ));
            field.setVisibility(ElementVisibilityFunctions.of(isSelected(MODE_FIELD_ID, MODE_JSON)).recalculateReferencedIds());
        });
        layout.findChild(JSON_PATH_FIELD_ID, ProcessDataKeyInputElement.class)
                .ifPresent(field -> field.setVisibility(jsonSourceVisibility(JSON_SOURCE_PATH)));
        layout.findChild(JSON_LOW_CODE_FIELD_ID, CodeInputElement.class)
                .ifPresent(field -> field.setVisibility(jsonSourceVisibility(JSON_SOURCE_LOW_CODE)));
        layout.findChild(JSON_MINIFY_FIELD_ID, CheckboxInputElement.class).ifPresent(field -> field.setVisibility(
                ElementVisibilityFunctions.of(isSelected(MODE_FIELD_ID, MODE_JSON)).recalculateReferencedIds()
        ));
        return layout;
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull CreateTextFileActionNodeV1Config configuration) {
        return List.of(new ProcessNodePort(PORT_OUTPUT, "Datei erstellt", "Die erstellte Datei liegt als Anlage im Vorgang bereit."));
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(new ProcessNodeOutput(
                OUTPUT_FILES, "Dateiverweise", "Eine Liste mit dem Verweis auf die erstellte Anlage.",
                "Array<{ name: string; originalFileName: string; uri: string; size: number; }>"
        ));
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity node,
                                                     @Nonnull CreateTextFileActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        return ProcessNodeDefinitionMetadata.reuse(previousMetadata)
                .addForwardedAttachmentSet(node.getDataKey(), node.resolveName(this), null, false, node);
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<CreateTextFileActionNodeV1Config> context) {
        var configuration = context.configuration();
        var errors = new LinkedHashMap<String, List<String>>();
        var fileName = StringUtils.toNullableTrimmedString(configuration.fileName);
        // Literal templates retain their authored text here, including dots inside expressions.
        if (fileName != null && !context.isDeferred(FILE_NAME_FIELD_ID)
                && (!context.isAuthoring() || fileName.equals(TemplateRenderService.extractLiteralText(fileName)))) {
            var error = invalidFileName(fileName, configuration.contentMode);
            if (error != null) {
                errors.put(FILE_NAME_FIELD_ID, List.of(error));
            }
        }
        if (context.isAuthoring() && MODE_JSON.equals(configuration.contentMode)
                && JSON_SOURCE_LOW_CODE.equals(configuration.jsonSource) && configuration.jsonLowCode != null) {
            try (var engine = javascriptEngineFactory.getEngine()) {
                engine.validateCode(JavascriptCode.of(configuration.jsonLowCode));
            } catch (JavascriptException e) {
                errors.put(JSON_LOW_CODE_FIELD_ID, List.of("Geben Sie ein gültiges JavaScript-Skript ein."));
            } catch (Exception e) {
                errors.put(JSON_LOW_CODE_FIELD_ID, List.of("Das Low-Code-Skript konnte nicht geprüft werden."));
            }
        }
        if (context.isAuthoring() && MODE_TEXT.equals(configuration.contentMode)) {
            var template = rendersTextTemplate(context.thisNode()) ? configuration.textTemplate : null;
            var diagnostics = templateRenderService.validateInterpolationSyntax(template);
            if (!diagnostics.isEmpty()) {
                errors.put(TEXT_TEMPLATE_FIELD_ID, diagnostics.stream()
                        .map(diagnostic -> "Zeile %d: %s".formatted(diagnostic.lineNumber(), diagnostic.message()))
                        .toList());
            }
        }
        return errors.isEmpty() ? null : errors;
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<CreateTextFileActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var processData = context.getCurrentProcessExecutionData();
        var node = context.getThisNode();
        var fileName = resolveFileName(configuration);
        var content = switch (configuration.contentMode == null ? "" : configuration.contentMode) {
            case MODE_TEXT -> encodeText(node, configuration, processData);
            case MODE_JSON -> encodeJson(configuration, processData);
            default -> throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie aus, wie der Dateiinhalt erzeugt werden soll.");
        };

        var file = writer.write(context.getThisTask(), node.getDataKey(), node.resolveName(this), fileName, content);
        return ProcessNodeExecutionResultTaskCompleted.of(PORT_OUTPUT)
                .setProcessData(processData.getProcessData())
                .setNodeData(Map.of(OUTPUT_FILES, List.of(Map.of(
                        "name", file.getName(), "originalFileName", file.getOriginalFileName(),
                        "uri", file.getUri(), "size", file.getSize()
                ))));
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<CreateTextFileActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var files = ExecutionSummaryMarkdown.list(summary.data(OUTPUT_FILES));
        var file = ExecutionSummaryMarkdown.map(files.isEmpty() ? null : files.getFirst());
        var size = file.get("size");
        return "Die Datei wurde" + summary.completedAt() + " erstellt."
                + detail("Dateiname", file.get("name"))
                + detail("Dateigröße", size == null ? null : size + " Bytes")
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    @Nonnull
    private static NoCodeExpression isSelected(@Nonnull String field, @Nonnull Object value) {
        return NoCodeExpression.of(NoCodeEqualsOperator.OPERATOR_ID, NoCodeReference.of(field), NoCodeStaticValue.of(value));
    }

    private static boolean rendersTextTemplate(@Nonnull ProcessNodeEntity node) {
        var authored = node.getConfiguration();
        var value = authored == null ? null : authored.get(TEXT_TEMPLATE_FIELD_ID);
        return value == null || value instanceof LiteralAuthoredInputValue;
    }

    @Nonnull
    private static ElementVisibilityFunctions jsonSourceVisibility(@Nonnull String source) {
        return ElementVisibilityFunctions.of(NoCodeExpression.of(
                new NoCodeAndOperator().getIdentifier(),
                isSelected(MODE_FIELD_ID, MODE_JSON),
                isSelected(JSON_SOURCE_FIELD_ID, source)
        )).recalculateReferencedIds();
    }

    @Nonnull
    private static String resolveFileName(@Nonnull CreateTextFileActionNodeV1Config configuration) throws ProcessNodeExecutionException {
        var fileName = StringUtils.toNullableTrimmedString(configuration.fileName);
        if (fileName == null) {
            throw new ProcessNodeExecutionExceptionMissingValue("Geben Sie einen Dateinamen ein.");
        }
        var error = invalidFileName(fileName, configuration.contentMode);
        if (error != null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(error);
        }
        return withExtension(fileName, configuration.contentMode);
    }

    @Nullable
    private static String invalidFileName(@Nonnull String fileName, @Nullable String mode) {
        if (fileName.contains("/") || fileName.contains("\\") || fileName.codePoints().anyMatch(Character::isISOControl)) {
            return "Der Dateiname darf keine Pfadangaben oder Steuerzeichen enthalten.";
        }
        var finalName = withExtension(fileName, mode);
        var extensionStart = finalName.lastIndexOf('.');
        if (fileName.chars().allMatch(character -> character == '.') || extensionStart == 0
                || finalName.endsWith(".") || (MODE_TEXT.equals(mode) && extensionStart < 0)) {
            return "Geben Sie einen Dateinamen mit einer gültigen Dateiendung ein.";
        }
        if (finalName.length() > MAX_FILE_NAME_LENGTH) {
            return "Der Dateiname einschließlich Dateiendung darf höchstens 255 Zeichen lang sein.";
        }
        return null;
    }

    @Nonnull
    private static String withExtension(@Nonnull String fileName, @Nullable String mode) {
        return MODE_JSON.equals(mode) && !fileName.toLowerCase(Locale.ROOT).endsWith(JSON_EXTENSION)
                ? fileName + JSON_EXTENSION
                : fileName;
    }

    @Nonnull
    private byte[] encodeText(@Nonnull ProcessNodeEntity node,
                              @Nonnull CreateTextFileActionNodeV1Config configuration,
                              @Nonnull ProcessExecutionData processData) throws ProcessNodeExecutionException {
        var encoding = configuration.textEncoding == null ? DEFAULT_TEXT_ENCODING : configuration.textEncoding;
        if (!TEXT_ENCODINGS.contains(encoding)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie eine der angebotenen Zeichenkodierungen für die Textdatei.");
        }
        var text = configuration.textTemplate;
        if (text == null) {
            throw new ProcessNodeExecutionExceptionMissingValue("Geben Sie den Inhalt der Textdatei an.");
        }
        if (rendersTextTemplate(node)) {
            try {
                text = templateRenderService.interpolate(processData, text, TemplateOutputFormat.PlainText);
            } catch (RuntimeException e) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(e, "Die Textvorlage für die Datei konnte nicht verarbeitet werden.");
            }
        }

        var encoder = Charset.forName(encoding).newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            var encoded = encoder.encode(CharBuffer.wrap(text));
            var bytes = new byte[encoded.remaining()];
            encoded.get(bytes);
            return bytes;
        } catch (CharacterCodingException e) {
            throw new ProcessNodeExecutionExceptionInvalidDataType(e,
                    "Der Dateiinhalt enthält Zeichen, die sich mit der Zeichenkodierung %s nicht speichern lassen. Passen Sie den Text an oder wählen Sie eine andere Zeichenkodierung, die das empfangende System unterstützt.",
                    StringUtils.quote(encoding));
        }
    }

    @Nonnull
    private byte[] encodeJson(@Nonnull CreateTextFileActionNodeV1Config configuration,
                              @Nonnull ProcessExecutionData processData) throws ProcessNodeExecutionException {
        var minify = Boolean.TRUE.equals(configuration.jsonMinify);
        if (JSON_SOURCE_LOW_CODE.equals(configuration.jsonSource)) {
            return evaluateJsonScript(configuration.jsonLowCode, processData, minify).getBytes(StandardCharsets.UTF_8);
        }
        var value = switch (configuration.jsonSource == null ? "" : configuration.jsonSource) {
            case JSON_SOURCE_PROCESS_DATA -> processData.getProcessData();
            case JSON_SOURCE_PATH -> resolveJsonValue(configuration.jsonPath, processData);
            default -> throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie eine Datenquelle für die JSON-Datei aus.");
        };
        try {
            var jsonWriter = minify ? compactJsonWriter : indentedJsonWriter;
            return jsonWriter.writeValueAsBytes(value);
        } catch (JacksonException e) {
            throw new ProcessNodeExecutionExceptionInvalidDataType(e, "Der Dateiinhalt konnte nicht als JSON gespeichert werden.");
        }
    }

    @Nonnull
    private String evaluateJsonScript(@Nullable String script, @Nonnull ProcessExecutionData processData,
                                      boolean minify) throws ProcessNodeExecutionException {
        if (StringUtils.isNullOrEmpty(script)) {
            throw new ProcessNodeExecutionExceptionMissingValue("Geben Sie ein Low-Code-Skript für die JSON-Datei ein.");
        }

        try (var engine = javascriptEngineFactory.getEngine()) {
            ProcessDataService.fillJsEngineWithData(processData, engine);
            var serializer = engine.evaluateCode(LOW_CODE_JSON_SERIALIZER);
            var result = engine.evaluateCode(JavascriptCode.of(script));
            if (!result.hasArrayElements() && !result.isPlainObject()) {
                throw new ProcessNodeExecutionExceptionInvalidDataType(
                        "Das Low-Code-Skript für die JSON-Datei muss ein Objekt oder eine Liste ergeben. Das Ergebnis hat den Typ „%s“. Verwenden Sie für ein Objekt einen Ausdruck wie ({ betreff: $.brief.nachricht }).",
                        result.describeType()
                );
            }

            String json;
            try {
                json = serializer.applyAsString(result, minify ? 0 : 2);
            } catch (JavascriptException e) {
                throw new ProcessNodeExecutionExceptionInvalidDataType(e,
                        "Das Ergebnis des Low-Code-Skripts konnte nicht als JSON gespeichert werden. Verwenden Sie nur endliche Zahlen, wandeln Sie Map und Set in Objekte oder Listen um und entfernen Sie zyklische Verweise.");
            }
            // A toJSON method on the result can change the root from an object or array to a scalar.
            if (json == null || (!json.startsWith("{") && !json.startsWith("["))) {
                throw new ProcessNodeExecutionExceptionInvalidDataType("Das Low-Code-Skript muss ein Objekt oder eine Liste ergeben, die Prosuna als JSON speichern kann.");
            }
            return json;
        } catch (ProcessNodeExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new ProcessNodeExecutionExceptionUnknown(e, "Das Low-Code-Skript für die JSON-Datei konnte nicht ausgeführt werden.");
        }
    }

    @Nullable
    private Object resolveJsonValue(@Nullable String configuredPath, @Nonnull ProcessExecutionData processData) throws ProcessNodeExecutionException {
        var path = StringUtils.toNullableTrimmedString(configuredPath);
        if (path == null) {
            throw new ProcessNodeExecutionExceptionMissingValue("Geben Sie einen Datenschlüssel für die JSON-Datei ein.");
        }
        InputVariableResolver.Resolution resolution;
        try {
            resolution = inputVariableResolver.resolve(new InputVariableReference(InputVariableSource.ProcessData, path, null), processData);
        } catch (IllegalArgumentException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(e, "Geben Sie einen gültigen Datenschlüssel ohne Platzhalter für die JSON-Datei ein.");
        }
        if (!resolution.found()) {
            throw new ProcessNodeExecutionExceptionMissingValue("Unter dem Datenschlüssel %s wurde kein Wert gefunden.", StringUtils.quote(path));
        }
        return resolution.value();
    }
}
