package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.createtextfile;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.input.InputVariableReference;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.LowCodeAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.NoCodeAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.VariableAuthoredInputValue;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.createtextfile.CreateTextFileActionNodeV1.LEGACY_JSON_INDENT_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.createtextfile.CreateTextFileActionNodeV1.LEGACY_USE_TEXT_TEMPLATE_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.createtextfile.CreateTextFileActionNodeV1Config.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CreateTextFileActionNodeV1Test {
    private static final String CSV_CONTENT = "  Name;Betrag\r\nGröße;12,34\r\n";
    private static final String ATTACHMENT_URI = "process-instance-attachment:144e411f-f419-4f4d-b848-c970ba20107c";
    private final TextFileAttachmentWriter writer = mock(TextFileAttachmentWriter.class);
    private final JavascriptEngineFactoryService javascriptEngineFactory = new JavascriptEngineFactoryService(List.of());
    private final TemplateRenderService templateRenderService = new TemplateRenderService(javascriptEngineFactory);
    private final InputVariableResolver inputVariableResolver = new InputVariableResolver();
    private final CreateTextFileActionNodeV1 definition = new CreateTextFileActionNodeV1(
            JsonMapperTestUtils.createMapper(), javascriptEngineFactory, templateRenderService, inputVariableResolver, writer);
    private final ProcessInstanceTaskEntity task = new ProcessInstanceTaskEntity().setId(17L).setProcessInstanceId(8L);
    private final ProcessNodeEntity node = new ProcessNodeEntity().setDataKey("buchungsexport").setName("Buchungsexport");
    private final ProcessExecutionData data = new ProcessExecutionData().addProcessData("csv", CSV_CONTENT)
            .addProcessData("buchungen", List.of(Map.of("betrag", 23, "verwendungszweck", "Gebühr")));

    private JsonMapper previousMapper;

    @BeforeEach
    void setUp() {
        previousMapper = JsonMapperTestUtils.installMapper();
    }

    @AfterEach
    void tearDown() {
        JsonMapperTestUtils.restoreMapper(previousMapper);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Literal", "Variable", "NoCode", "LowCode"})
    void textModesPreserveUtf8ContentAndExposeOnlyTheFileReference(String inputMode) throws Exception {
        data.addProcessData("exportNummer", "4711");
        var authored = definition.getInitialConfiguration().putLiteral(FILE_NAME_FIELD_ID, "buchungen-{{ $.exportNummer }}.csv");
        authored.put(TEXT_TEMPLATE_FIELD_ID, switch (inputMode) {
            case "Literal" -> new LiteralAuthoredInputValue(CSV_CONTENT);
            case "Variable" -> new VariableAuthoredInputValue(new InputVariableReference(InputVariableSource.ProcessData, "csv", null, false));
            case "NoCode" -> new NoCodeAuthoredInputValue(NoCodeStaticValue.of(CSV_CONTENT));
            case "LowCode" -> new LowCodeAuthoredInputValue("$.csv");
            default -> throw new IllegalArgumentException(inputMode);
        });
        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        assertTrue(runtime.getElementStates().get(TEXT_TEMPLATE_FIELD_ID).getVisible());
        assertFalse(runtime.getElementStates().containsKey(LEGACY_USE_TEXT_TEMPLATE_FIELD_ID));
        assertFalse(runtime.getElementStates().containsKey(TEXT_FIELD_ID));
        assertFalse(runtime.getElementStates().get(JSON_SOURCE_FIELD_ID).getVisible());
        assertFalse(runtime.getElementStates().get(JSON_PATH_FIELD_ID).getVisible());
        assertFalse(runtime.getElementStates().get(JSON_LOW_CODE_FIELD_ID).getVisible());
        assertFalse(runtime.getElementStates().get(JSON_MINIFY_FIELD_ID).getVisible());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        assertArrayEquals(CSV_CONTENT.getBytes(StandardCharsets.UTF_8), render(config, "buchungen-4711.csv"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "default", value = {
            "default | Größe € | 20204772c3b6c39f6520e282ac0d0a",
            "UTF-8 | Größe € | 20204772c3b6c39f6520e282ac0d0a",
            "Windows-1252 | Größe € | 20204772f6df6520800d0a",
            "ISO-8859-1 | Größe £ | 20204772f6df6520a30d0a",
    })
    void encodesTheRenderedTemplateWithTheSelectedOrDefaultEncoding(String encoding, String value, String expectedHex) throws Exception {
        data.addProcessData("wert", value);
        var authored = definition.getInitialConfiguration()
                .putLiteral(FILE_NAME_FIELD_ID, "export.txt")
                .putLiteral(TEXT_TEMPLATE_FIELD_ID, "  {{ $.wert }}\r\n");
        assertEquals("UTF-8", authored.getLiteral(TEXT_ENCODING_FIELD_ID));
        if (encoding == null) {
            authored.remove(TEXT_ENCODING_FIELD_ID);
        } else {
            authored.putLiteral(TEXT_ENCODING_FIELD_ID, encoding);
        }

        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        assertTrue(runtime.getElementStates().get(TEXT_ENCODING_FIELD_ID).getVisible());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        assertEquals(encoding == null ? "UTF-8" : encoding, config.textEncoding);
        assertArrayEquals(HexFormat.of().parseHex(expectedHex), render(config, "export.txt"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"Windows-1252 | 😀", "ISO-8859-1 | €"})
    void reportsUnmappableCharactersFromLowCodeBeforeWriting(String encoding, String value) throws Exception {
        data.addProcessData("wert", value);
        var authored = definition.getInitialConfiguration()
                .putLiteral(FILE_NAME_FIELD_ID, "export.txt")
                .putLiteral(TEXT_ENCODING_FIELD_ID, encoding);
        authored.put(TEXT_TEMPLATE_FIELD_ID, new LowCodeAuthoredInputValue("$.wert"));
        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> definition.init(context(config)));
        assertTrue(error.getMessage().contains("Zeichenkodierung „" + encoding + "“"));
        verifyNoInteractions(writer);
    }

    @Test
    void rejectsEncodingsOutsideTheOfferedOptions() throws Exception {
        var authored = definition.getInitialConfiguration()
                .putLiteral(FILE_NAME_FIELD_ID, "export.txt")
                .putLiteral(TEXT_TEMPLATE_FIELD_ID, "Text")
                .putLiteral(TEXT_ENCODING_FIELD_ID, "US-ASCII");
        var runtime = derive(authored);
        assertNotNull(runtime.getElementStates().get(TEXT_ENCODING_FIELD_ID).getError());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> definition.init(context(config)));
        verifyNoInteractions(writer);
    }

    @Test
    void savesCsvFromALowCodeLoopWithoutReinterpretingItsOutputAsATemplate() throws Exception {
        data.addProcessData("zeilen", List.of(Map.of("name", "Größe", "betrag", "12,34"),
                Map.of("name", "{{ $.csv }}", "betrag", "0,00")));
        var authored = definition.getInitialConfiguration().putLiteral(FILE_NAME_FIELD_ID, "buchungen.csv");
        authored.put(TEXT_TEMPLATE_FIELD_ID, new LowCodeAuthoredInputValue("""
                let csv = '  Name;Betrag\\r\\n';
                for (const zeile of $.zeilen) {
                    csv += `${zeile.name};${zeile.betrag}\\r\\n`;
                }
                csv;
                """));

        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        assertEquals("  Name;Betrag\r\nGröße;12,34\r\n{{ $.csv }};0,00\r\n",
                new String(render(config, "buchungen.csv"), StandardCharsets.UTF_8));
    }

    @Test
    void rejectsAScriptThatReturnsAnObjectInTextMode() throws Exception {
        var authored = definition.getInitialConfiguration().putLiteral(FILE_NAME_FIELD_ID, "export.txt");
        authored.put(TEXT_TEMPLATE_FIELD_ID, new LowCodeAuthoredInputValue("({name: 'Eintrag'})"));

        assertNotNull(derive(authored).getElementStates().get(TEXT_TEMPLATE_FIELD_ID).getError());
        verifyNoInteractions(writer);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rendersTheTextTemplateWithItsWhitespaceIntact(boolean previouslyOptedIntoTemplates) throws Exception {
        data.addProcessData("brief", Map.of("nachricht", "Grüße <Team>"));
        var authored = definition.getInitialConfiguration()
                .putLiteral(FILE_NAME_FIELD_ID, "brief.txt")
                .putLiteral(TEXT_TEMPLATE_FIELD_ID, "  Betreff: {{ $.brief.nachricht }}\r\n");
        if (previouslyOptedIntoTemplates) {
            authored.putLiteral(LEGACY_USE_TEXT_TEMPLATE_FIELD_ID, true)
                    .putLiteral(TEXT_FIELD_ID, "Vorbereiteter Text");
        }
        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        assertFalse(runtime.getElementStates().containsKey(TEXT_FIELD_ID));
        assertFalse(runtime.getElementStates().containsKey(LEGACY_USE_TEXT_TEMPLATE_FIELD_ID));
        assertTrue(runtime.getElementStates().get(TEXT_TEMPLATE_FIELD_ID).getVisible());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        assertEquals("  Betreff: Grüße <Team>\r\n", new String(render(config, "brief.txt"), StandardCharsets.UTF_8));
    }

    @Test
    void treatsPreviouslyEnteredLiteralTextAsATemplate() throws Exception {
        var content = "  {{ $.csv }}\r\n";
        var authored = definition.getInitialConfiguration()
                .putLiteral(FILE_NAME_FIELD_ID, "text.txt")
                .putLiteral(LEGACY_USE_TEXT_TEMPLATE_FIELD_ID, false)
                .putLiteral(TEXT_TEMPLATE_FIELD_ID, "Vorlage aus einem früheren Entwurf")
                .putLiteral(TEXT_FIELD_ID, content);
        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        assertTrue(runtime.getElementStates().get(TEXT_FIELD_ID).getVisible());
        assertFalse(runtime.getElementStates().containsKey(TEXT_TEMPLATE_FIELD_ID));
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        assertEquals("  " + CSV_CONTENT + "\r\n", new String(render(config, "text.txt"), StandardCharsets.UTF_8));
    }

    @Test
    void keepsPlaceholderSyntaxInTextFromAnExistingDynamicInput() throws Exception {
        var content = "  {{ $.csv }}\r\n";
        data.addProcessData("text", content);
        var authored = definition.getInitialConfiguration().putLiteral(FILE_NAME_FIELD_ID, "text.txt");
        authored.put(TEXT_FIELD_ID, new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "text", null, false)
        ));
        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        assertEquals(content, new String(render(config, "text.txt"), StandardCharsets.UTF_8));
    }

    @Test
    void reportsInvalidTemplateSyntaxBeforeWriting() {
        var config = new CreateTextFileActionNodeV1Config();
        config.contentMode = MODE_TEXT;
        config.fileName = "text.txt";
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> definition.init(context(config)));
        config.textTemplate = "{{ $.csv";
        var validation = new ProcessNodeConfigurationValidationContext<>(
                node, config, DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring);
        assertTrue(definition.validateConfiguration(validation).containsKey(TEXT_TEMPLATE_FIELD_ID));
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> definition.init(context(config)));
        verifyNoInteractions(writer);
    }

    @ParameterizedTest
    @CsvSource({"buchungen, buchungen.json", "export.csv, export.csv.json"})
    void jsonModeSerializesTheSelectedValueAndAddsTheExtension(String name, String expectedName) throws Exception {
        var authored = definition.getInitialConfiguration()
                .putLiteral(MODE_FIELD_ID, MODE_JSON)
                .putLiteral(TEXT_ENCODING_FIELD_ID, "Windows-1252")
                .putLiteral(JSON_PATH_FIELD_ID, "buchungen")
                .putLiteral(FILE_NAME_FIELD_ID, name);
        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        assertFalse(runtime.getElementStates().containsKey(TEXT_FIELD_ID));
        assertFalse(runtime.getElementStates().containsKey(LEGACY_USE_TEXT_TEMPLATE_FIELD_ID));
        assertFalse(runtime.getElementStates().get(TEXT_TEMPLATE_FIELD_ID).getVisible());
        assertFalse(runtime.getElementStates().get(TEXT_ENCODING_FIELD_ID).getVisible());
        assertTrue(runtime.getElementStates().get(JSON_SOURCE_FIELD_ID).getVisible());
        assertTrue(runtime.getElementStates().get(JSON_PATH_FIELD_ID).getVisible());
        assertFalse(runtime.getElementStates().get(JSON_LOW_CODE_FIELD_ID).getVisible());
        assertTrue(runtime.getElementStates().get(JSON_MINIFY_FIELD_ID).getVisible());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        var json = JsonMapperTestUtils.createMapper().readTree(render(config, expectedName));
        assertTrue(json.isArray());
        assertEquals(1, json.size());
        assertEquals(23, json.get(0).get("betrag").intValue());
        assertEquals("Gebühr", json.get(0).get("verwendungszweck").stringValue());
    }

    @Test
    void exportsOnlyTheProcessDataRootInWholeProcessDataMode() throws Exception {
        data.getProcessMetadata().put("accessKey", "protected-value");
        data.getNodeData().put("otherTask", Map.of("value", "element-data"));
        data.getProcessData().put("optionalerWert", null);
        var authored = definition.getInitialConfiguration()
                .putLiteral(MODE_FIELD_ID, MODE_JSON)
                .putLiteral(JSON_SOURCE_FIELD_ID, JSON_SOURCE_PROCESS_DATA)
                .putLiteral(FILE_NAME_FIELD_ID, "vorgang.JSON");
        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        assertFalse(runtime.getElementStates().get(JSON_PATH_FIELD_ID).getVisible());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        var mapper = JsonMapperTestUtils.createMapper();
        var json = mapper.readTree(render(config, "vorgang.JSON"));
        assertEquals(mapper.valueToTree(data.getProcessData()), json);
        assertTrue(json.get("optionalerWert").isNull());
    }

    @Test
    void prefillsRunnableStarterCodeWhenLowCodeIsSelectedOnANewElement() throws Exception {
        data.getProcessMetadata().put("caseNumber", "AZ-4711");
        var authored = definition.getInitialConfiguration()
                .putLiteral(MODE_FIELD_ID, MODE_JSON)
                .putLiteral(JSON_SOURCE_FIELD_ID, JSON_SOURCE_LOW_CODE)
                .putLiteral(FILE_NAME_FIELD_ID, "export");
        var runtime = derive(authored);
        assertTrue(runtime.getElementStates().get(JSON_LOW_CODE_FIELD_ID).getVisible());
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        var mapper = JsonMapperTestUtils.createMapper();
        assertEquals(mapper.readTree("""
                {"vorgangskennung":"AZ-4711"}
                """), mapper.readTree(render(config, "export.json")));
    }

    @Test
    void lowCodeCombinesProcessDataIntoAnObjectWithoutChangingTheProcessData() throws Exception {
        data.getProcessMetadata().put("caseNumber", "AZ-4711");
        data.getNodeData().put("pruefung", Map.of("geprueft", true));
        var authored = definition.getInitialConfiguration()
                .putLiteral(MODE_FIELD_ID, MODE_JSON)
                .putLiteral(JSON_SOURCE_FIELD_ID, JSON_SOURCE_LOW_CODE)
                .putLiteral(JSON_LOW_CODE_FIELD_ID, """
                        $.waehrung = "EUR";
                        ({
                            vorgangsnummer: $$.caseNumber,
                            waehrung: $.waehrung,
                            positionen: $.buchungen,
                            geprueft: _.pruefung.geprueft
                        })
                        """)
                .putLiteral(FILE_NAME_FIELD_ID, "export");
        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        assertTrue(runtime.getElementStates().get(JSON_LOW_CODE_FIELD_ID).getVisible());
        assertFalse(runtime.getElementStates().get(JSON_PATH_FIELD_ID).getVisible());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        var mapper = JsonMapperTestUtils.createMapper();
        assertEquals(mapper.readTree("""
                {"vorgangsnummer":"AZ-4711","waehrung":"EUR","positionen":[{"betrag":23,"verwendungszweck":"Gebühr"}],"geprueft":true}
                """), mapper.readTree(render(config, "export.json")));
        assertFalse(data.getProcessData().containsKey("waehrung"));
    }

    @ParameterizedTest
    @ValueSource(strings = {JSON_SOURCE_PATH, JSON_SOURCE_PROCESS_DATA, JSON_SOURCE_LOW_CODE})
    void indentsJsonByDefaultAndMinifiesOnRequestForEachSource(String source) throws Exception {
        var config = jsonConfig("buchungen");
        config.jsonSource = source;
        config.jsonLowCode = "$.buchungen.map(buchung => buchung.betrag)";
        var indented = render(config, "export.json");
        clearInvocations(writer);
        config.jsonMinify = true;
        var compact = render(config, "export.json");

        assertFalse(new String(compact, StandardCharsets.UTF_8).contains("\n"));
        assertTrue(new String(indented, StandardCharsets.UTF_8).contains("\n  "));
        var mapper = JsonMapperTestUtils.createMapper();
        assertEquals(mapper.readTree(compact), mapper.readTree(indented));
        if (JSON_SOURCE_LOW_CODE.equals(source)) {
            assertEquals(mapper.readTree("[23]"), mapper.readTree(indented));
        }
    }

    @ParameterizedTest
    @CsvSource(value = {"missing, missing, false", "true, missing, false", "false, missing, true", "false, false, false", "true, true, true"},
            nullValues = "missing")
    void derivesTheJsonCheckboxFromTheNewSettingOrTheExplicitPreviousChoice(Boolean previousIndent, Boolean minify, boolean expectedMinify) throws Exception {
        var authored = definition.getInitialConfiguration()
                .putLiteral(MODE_FIELD_ID, MODE_JSON)
                .putLiteral(JSON_PATH_FIELD_ID, "buchungen")
                .putLiteral(FILE_NAME_FIELD_ID, "export");
        if (previousIndent != null) {
            authored.putLiteral(LEGACY_JSON_INDENT_FIELD_ID, previousIndent);
        }
        if (minify != null) {
            authored.putLiteral(JSON_MINIFY_FIELD_ID, minify);
        }

        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        assertFalse(runtime.getElementStates().containsKey(LEGACY_JSON_INDENT_FIELD_ID));
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);

        assertEquals(expectedMinify, Boolean.TRUE.equals(config.jsonMinify));
        assertEquals(!expectedMinify, new String(render(config, "export.json"), StandardCharsets.UTF_8).contains("\n"));
    }

    @Test
    void minifiesEvenIfTheDefaultJsonMapperIndents() throws Exception {
        var mapper = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        var definitionWithIndentingMapper = new CreateTextFileActionNodeV1(
                mapper, javascriptEngineFactory, templateRenderService, inputVariableResolver, writer);
        data.addProcessData("werte", List.of(23));
        var config = jsonConfig("werte");
        config.jsonMinify = true;
        var fileName = "export.json";
        when(writer.write(eq(task), eq("buchungsexport"), eq("Buchungsexport"), eq(fileName), any(byte[].class)))
                .thenReturn(new FileUploadInputElementItem().setName(fileName).setOriginalFileName(fileName).setUri(ATTACHMENT_URI).setSize(4));

        definitionWithIndentingMapper.init(context(config));

        verify(writer).write(eq(task), eq("buchungsexport"), eq("Buchungsexport"), eq(fileName), eq("[23]".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void checksLowCodeSyntaxInAuthoringWithoutExecutingTheScript() {
        var config = jsonConfig(null);
        config.jsonSource = JSON_SOURCE_LOW_CODE;
        var validation = new ProcessNodeConfigurationValidationContext<>(
                node, config, DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring);
        config.jsonLowCode = "throw new Error('Nur zur Laufzeit');";
        assertNull(definition.validateConfiguration(validation));

        config.jsonLowCode = "({ unvollstaendig: })";
        assertTrue(definition.validateConfiguration(validation).containsKey(JSON_LOW_CODE_FIELD_ID));
        config.jsonSource = JSON_SOURCE_PROCESS_DATA;
        assertNull(definition.validateConfiguration(validation));
        verifyNoInteractions(writer);
    }

    @ParameterizedTest
    @ValueSource(strings = {"42", "'{}'", "null", "new Date()", "Promise.resolve({})", "const a = {}; a.a = a; a;"})
    void rejectsUnsupportedLowCodeResultsBeforeWriting(String script) {
        var config = jsonConfig(null);
        config.jsonSource = JSON_SOURCE_LOW_CODE;
        config.jsonLowCode = script;

        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> definition.init(context(config)));
        verifyNoInteractions(writer);
    }

    @Test
    void explainsHowToReturnAnObjectWhenBracesAndTemplateSyntaxYieldText() throws Exception {
        var message = "Ihre Nachricht „Anfrage“\nVielen Dank";
        data.addProcessData("brief", Map.of("nachricht", message));
        var config = jsonConfig(null);
        config.jsonSource = JSON_SOURCE_LOW_CODE;
        config.jsonLowCode = "{ betreff: {{$.brief.nachricht}} }";

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> definition.init(context(config)));
        assertTrue(error.getMessage().contains("Typ „Text“"));
        assertTrue(error.getMessage().contains("({ betreff: $.brief.nachricht })"));
        verifyNoInteractions(writer);

        config.jsonLowCode = "({ betreff: $.brief.nachricht })";
        var mapper = JsonMapperTestUtils.createMapper();
        assertEquals(mapper.valueToTree(Map.of("betreff", message)), mapper.readTree(render(config, "export.json")));
    }

    @Test
    void reportsMissingAndFailedLowCodeBeforeWriting() {
        var config = jsonConfig(null);
        config.jsonSource = JSON_SOURCE_LOW_CODE;
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> definition.init(context(config)));
        config.jsonLowCode = "throw new Error('Fehler im Skript');";
        assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> definition.init(context(config)));
        verifyNoInteractions(writer);
    }

    @ParameterizedTest
    @ValueSource(strings = {"optional", "werte[0]", "werte[1].optional"})
    void serializesPresentNullValues(String path) throws Exception {
        data.getProcessData().put("optional", null);
        var values = new ArrayList<>();
        values.add(null);
        values.add(Collections.singletonMap("optional", null));
        data.addProcessData("werte", values);
        var config = jsonConfig(path);

        assertEquals("null", new String(render(config, "export.json"), StandardCharsets.UTF_8));
    }

    @Test
    void missingAndInvalidDataFailBeforeWritingAnAttachment() {
        var missing = assertThrows(ProcessNodeExecutionExceptionMissingValue.class,
                () -> definition.init(context(jsonConfig("buchungen[9]"))));
        assertTrue(missing.getMessage().contains("buchungen[9]"));
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> definition.init(context(jsonConfig(null))));
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> definition.init(context(jsonConfig("buchungen[*]"))));

        var text = new CreateTextFileActionNodeV1Config();
        text.fileName = "export.csv";
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> definition.init(context(text)));
        text.contentMode = MODE_TEXT;
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> definition.init(context(text)));
        text.fileName = null;
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> definition.init(context(text)));

        var json = jsonConfig("buchungen");
        json.jsonSource = null;
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> definition.init(context(json)));
        verifyNoInteractions(writer);
    }

    @Test
    void serializationFailureIsReportedBeforeWriting() {
        data.addProcessData("invalid", new Object());
        var strictMapper = JsonMapper.builder().enable(SerializationFeature.FAIL_ON_EMPTY_BEANS).build();
        var strictDefinition = new CreateTextFileActionNodeV1(strictMapper, javascriptEngineFactory, templateRenderService, inputVariableResolver, writer);
        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class,
                () -> strictDefinition.init(context(jsonConfig("invalid"))));
        verifyNoInteractions(writer);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../export.json", "export\\data.json", ".json", "export.", "export\n.json"})
    void rejectsInvalidJsonFileNamesDuringAuthoringAndAtRuntime(String fileName) {
        var config = jsonConfig("buchungen");
        config.fileName = fileName;
        for (var phase : ProcessNodeConfigurationValidationPhase.values()) {
            var validation = new ProcessNodeConfigurationValidationContext<>(node, config, DerivedRuntimeElementData.empty(), phase);
            assertNotNull(definition.validateConfiguration(validation).get(FILE_NAME_FIELD_ID));
        }
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> definition.init(context(config)));
        verifyNoInteractions(writer);
    }

    @ParameterizedTest
    @CsvSource({
            "vorgang-{{ $$.caseNumber }}, vorgang-4711, vorgang-4711.json",
            "Buchungen {{ $.stichtag }}, Buchungen 14.12.2026, Buchungen 14.12.2026.json",
            "Buchungen {{ $.stichtag }}.JSON, Buchungen 14.12.2026.JSON, Buchungen 14.12.2026.JSON"
    })
    void jsonFileNameTemplatePassesAuthoringAndAddsTheExtensionAfterRendering(
            String template, String renderedName, String expectedName) throws Exception {
        data.getProcessMetadata().put("caseNumber", "4711");
        data.addProcessData("stichtag", "14.12.2026");
        var authored = definition.getInitialConfiguration()
                .putLiteral(MODE_FIELD_ID, MODE_JSON)
                .putLiteral(JSON_PATH_FIELD_ID, "buchungen")
                .putLiteral(FILE_NAME_FIELD_ID, template);

        var authoring = derive(authored, InputModeEvaluationContext.Authoring);
        assertFalse(authoring.hasAnyError(), () -> authoring.getElementStates().toString());
        var authoredConfig = ElementPOJOMapper.mapToPOJO(authoring.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);
        assertEquals(template, authoredConfig.fileName);
        assertNull(definition.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                node, authoredConfig, authoring, ProcessNodeConfigurationValidationPhase.Authoring)));

        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);
        assertEquals(renderedName, config.fileName);
        assertNull(definition.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                node, config, runtime, ProcessNodeConfigurationValidationPhase.Runtime)));
        render(config, expectedName);
    }

    @Test
    void textFileNameTemplateWithoutARenderedExtensionFailsBeforeWriting() throws Exception {
        data.addProcessData("nr", "4711");
        var authored = definition.getInitialConfiguration()
                .putLiteral(FILE_NAME_FIELD_ID, "export-{{ $.nr }}")
                .putLiteral(TEXT_TEMPLATE_FIELD_ID, CSV_CONTENT);
        var authoring = derive(authored, InputModeEvaluationContext.Authoring);
        assertFalse(authoring.hasAnyError(), () -> authoring.getElementStates().toString());
        var authoredConfig = ElementPOJOMapper.mapToPOJO(authoring.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);
        assertNull(definition.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                node, authoredConfig, authoring, ProcessNodeConfigurationValidationPhase.Authoring)));

        var runtime = derive(authored);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), CreateTextFileActionNodeV1Config.class);
        assertEquals("export-4711", config.fileName);
        var errors = definition.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                node, config, runtime, ProcessNodeConfigurationValidationPhase.Runtime));
        assertNotNull(errors);
        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> definition.init(context(config)));
        assertEquals(List.of(exception.getMessage()), errors.get(FILE_NAME_FIELD_ID));
        verifyNoInteractions(writer);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ".1"})
    void deferredNamesAreCheckedOnlyAfterDerivationAndLengthsIncludeTheJsonExtension(String suffix) {
        var config = jsonConfig("buchungen");
        config.fileName = "x".repeat(251 - suffix.length()) + suffix;
        var derived = DerivedRuntimeElementData.empty();
        derived.getElementStates().put(FILE_NAME_FIELD_ID, new ComputedElementState().setInputValueDeferred(true));
        assertNull(definition.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                node, config, derived, ProcessNodeConfigurationValidationPhase.Authoring)));
        var lengthError = "Der Dateiname einschließlich Dateiendung darf höchstens 255 Zeichen lang sein.";
        var errors = definition.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                node, config, derived, ProcessNodeConfigurationValidationPhase.Runtime));
        assertEquals(Map.of(FILE_NAME_FIELD_ID, List.of(lengthError)), errors);
        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> definition.init(context(config)));
        assertEquals(lengthError, exception.getMessage());

        config.contentMode = MODE_TEXT;
        config.fileName = "export";
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> definition.init(context(config)));
        verifyNoInteractions(writer);
    }

    @Test
    void forwardsTheSetByTheNodeDataKeyAndAlwaysProvidesTheSamePort() {
        var previous = ProcessNodeDefinitionMetadata.empty();
        var incomplete = new CreateTextFileActionNodeV1Config();
        var set = definition.getMetadata(node, incomplete, previous).forwardedAttachmentSets().getFirst();
        assertEquals("buchungsexport", set.dataKey());
        assertEquals("Buchungsexport", set.label());
        assertFalse(set.isMultifile());
        assertTrue(previous.forwardedAttachmentSets().isEmpty());
        assertEquals(List.of("output"), definition.getPorts(incomplete).stream().map(ProcessNodePort::key).toList());
        assertEquals(definition.getPorts(incomplete), definition.getPorts(jsonConfig("buchungen")));
    }

    @Test
    void summaryUsesSavedMetadataWithoutTheFileContent() {
        task.setNodeData(Map.of("files", List.of(Map.of("name", "Buchungen [neu].csv", "size", 38))));
        node.setDescription("Übergabe vorbereiten");
        var summary = definition.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                new CreateTextFileActionNodeV1Config(), node, new ProcessInstanceEntity().setId(8L), task,
                null, null, null, "output"
        ));
        assertTrue(summary.contains("Buchungen \\[neu\\]\\.csv"));
        assertTrue(summary.contains("38 Bytes"));
        assertTrue(summary.endsWith("\n\nKurzbeschreibung\n:   Übergabe vorbereiten"));
    }

    private DerivedRuntimeElementData derive(AuthoredElementValues authored) throws Exception {
        return derive(authored, InputModeEvaluationContext.Runtime);
    }

    private DerivedRuntimeElementData derive(AuthoredElementValues authored, InputModeEvaluationContext evaluationContext) throws Exception {
        node.setConfiguration(authored);
        var layout = definition.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), node
        ));
        var service = new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of(new CommonOperatorsV1(
                        null, null, new BusinessTime(ZoneId.of("Europe/Berlin"), Clock.systemUTC())
                ))),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new InputVariableResolver(),
                mock(AssetSelectionValidationService.class)
        );
        return service.derive(new ElementDerivationRequest(layout, authored, data), evaluationContext);
    }

    private byte[] render(CreateTextFileActionNodeV1Config config, String expectedName) throws Exception {
        when(writer.write(eq(task), eq("buchungsexport"), eq("Buchungsexport"), eq(expectedName), any(byte[].class)))
                .thenAnswer(call -> new FileUploadInputElementItem()
                        .setName(expectedName).setOriginalFileName(expectedName).setUri(ATTACHMENT_URI)
                        .setSize(call.<byte[]>getArgument(4).length));
        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, definition.init(context(config)));
        var bytes = ArgumentCaptor.forClass(byte[].class);
        verify(writer).write(eq(task), eq("buchungsexport"), eq("Buchungsexport"), eq(expectedName), bytes.capture());
        assertEquals("output", result.getViaPort());
        assertSame(data.getProcessData(), result.getProcessData());
        assertEquals(definition.getOutputs().stream().map(ProcessNodeOutput::key).collect(Collectors.toSet()), result.getNodeData().keySet());
        assertEquals(List.of(Map.of("name", expectedName, "originalFileName", expectedName, "uri", ATTACHMENT_URI,
                "size", bytes.getValue().length)), result.getNodeData().get("files"));
        return bytes.getValue();
    }

    private ProcessNodeExecutionInitContext<CreateTextFileActionNodeV1Config> context(CreateTextFileActionNodeV1Config config) {
        return new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), node,
                new ProcessInstanceEntity().setId(8L), task, null, data, config);
    }

    private static CreateTextFileActionNodeV1Config jsonConfig(String path) {
        var config = new CreateTextFileActionNodeV1Config();
        config.contentMode = MODE_JSON;
        config.jsonSource = JSON_SOURCE_PATH;
        config.fileName = "export";
        config.jsonPath = path;
        return config;
    }
}
