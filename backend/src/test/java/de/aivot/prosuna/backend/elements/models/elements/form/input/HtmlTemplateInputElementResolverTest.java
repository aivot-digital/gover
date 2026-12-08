package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.asset.entities.AssetEntity;
import de.aivot.prosuna.backend.asset.services.AssetService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.javascript.enums.JavascriptExecutionContext;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.DateJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.NumberJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.OrgJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.SecretJavascriptV1;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.services.pdf.PdfHtmlSections;
import de.aivot.prosuna.backend.storage.services.StorageService;
import org.graalvm.polyglot.HostAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HtmlTemplateInputElementResolverTest {
    private static final Pattern LETTER_BODY_SLOT = Pattern.compile(
            "<div data-slot=\"nachricht\"[^>]*>(.*?)</div>", Pattern.DOTALL
    );

    private JsonMapper previousMapper;
    private AssetService assetService;
    private StorageService storageService;
    private HtmlTemplateInputElementResolver resolver;

    @BeforeEach
    void setUp() {
        previousMapper = JsonMapperTestUtils.installMapper();
        assetService = mock(AssetService.class);
        storageService = mock(StorageService.class);
        resolver = new HtmlTemplateInputElementResolver(
                assetService,
                storageService,
                new TemplateRenderService(new JavascriptEngineFactoryService(List.of()))
        );
    }

    @AfterEach
    void restoreMapper() {
        JsonMapperTestUtils.restoreMapper(previousMapper);
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void resolvePreviewRendersBundledLetterWithMultilineAddressAndFooter(String form) throws Exception {
        var departments = mock(VDepartmentShadowedService.class);
        when(departments.retrieve(1)).thenReturn(Optional.of(new VDepartmentShadowedEntity()
                .setPostalAddress("Organisation & Service\r\n\r\n  Hauptstraße 1  \n12345 Musterstadt")));
        useBundledLetterFunctions(departments);
        var templateHtml = readBundledLetter(form);
        var value = template(templateHtml).setSlots(Map.of("betreff", "Ihre Anfrage & weitere Schritte", "datum", ""));
        var sample = new ProcessExecutionData()
                .addProcessData("brief", Map.of("kontakt", "Toni Beispiel"))
                .addProcessData("person", Map.of("vorname", "Lina ", "nachname", "Beispiel & <Partner>"))
                .addProcessData("anschrift", Map.of("strasse", "Beispielweg", "hausnummer", 12, "plz", "12345", "ort", "Musterstadt"))
                .addProcessMetadata(Map.of("caseNumber", "BEISPIEL-001"));

        var sections = PdfHtmlSections.parse(resolver.resolvePreview(value, sample));

        assertTrue(sections.header().isEmpty());
        assertTrue(sections.content().contains("Organisation &amp; Service, Hauptstraße 1, 12345 Musterstadt"));
        verify(departments).retrieve(1);
        assertTrue(sections.content().contains("Lina  Beispiel &amp; &lt;Partner&gt;\nBeispielweg 12\n12345 Musterstadt"));
        assertFalse(sections.content().contains("<Partner>"));
        assertTrue(sections.content().contains("BEISPIEL-001"));
        assertTrue(sections.content().contains("data-slot-label=\"Ansprechperson\">Toni Beispiel</dd>"));
        assertEquals("", letterBody(sections.content()));
        assertTrue(sections.content().contains("<p>Mit freundlichen Grüßen</p>"));
        assertTrue(sections.content().contains("Ihre Anfrage &amp; weitere Schritte"));
        assertFalse(sections.content().contains("{{"));
        assertTrue(sections.content().contains("data-slot-label=\"Datum\" data-slot-hint=\"Lassen Sie das Feld leer, um das Datum auszublenden.\"></dd>"));
        assertTrue(sections.footer().contains("class=\"totalPages\">X</span>"));

        var withoutName = resolver.resolvePreview(template(templateHtml), new ProcessExecutionData()
                .addProcessData("anschrift", Map.of("strasse", "Beispielweg", "hausnummer", 12, "plz", "12345", "ort", "Musterstadt")));
        assertTrue(withoutName.contains("<span data-prosuna-letter-default-address> \nBeispielweg 12\n12345 Musterstadt</span>"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void bundledLetterRendersMarkdownWithOrWithoutAnEditedPrefix(String form) throws Exception {
        var departments = mock(VDepartmentShadowedService.class);
        when(departments.retrieve(1)).thenReturn(Optional.empty());
        useBundledLetterFunctions(departments);
        var templateHtml = readBundledLetter(form);
        var defaultSource = letterBody(templateHtml);
        assertEquals("{! $.brief?.nachricht ?? '' !}", defaultSource);
        var value = template(templateHtml);
        var message = "Bitte **heute** antworten.\n\n[Informationen](https://example.org) <em>Beispiel</em> [Anlage](file:///brief.pdf).";
        var data = new ProcessExecutionData().addProcessData("brief", Map.of("nachricht", message));

        for (var prefix : List.of("", "Hinweis: ")) {
            value.setSlots(prefix.isEmpty() ? Map.of() : Map.of("nachricht", prefix + defaultSource));
            var expected = "<p>" + prefix + "Bitte <strong>heute</strong> antworten.</p>\n"
                    + "<p>Informationen (<a rel=\"nofollow\" href=\"https://example.org\">https://example.org</a>) "
                    + "&lt;em&gt;Beispiel&lt;/em&gt; Anlage (file:///brief.pdf).</p>";
            assertEquals(expected, letterBody(resolver.resolvePreview(value, data)));
            assertEquals(expected, letterBody(resolver.resolve(value, data)));
        }

        var missing = new ProcessExecutionData();
        var empty = new ProcessExecutionData().addProcessData("brief", Map.of("nachricht", ""));
        assertEquals("<p>Hinweis:</p>", letterBody(resolver.resolvePreview(value, missing)));
        value.setSlots(Map.of());
        assertEquals("", letterBody(resolver.resolvePreview(value, missing)));
        assertEquals("", letterBody(resolver.resolvePreview(value, empty)));
        assertEquals("", letterBody(resolver.resolve(value, missing)));
        assertEquals("", letterBody(resolver.resolve(value, empty)));
        value.setClearedSlots(Set.of("nachricht"));
        assertEquals("", letterBody(resolver.resolve(value, data)));
    }

    @Test
    void resolveRendersMarkedRichTextDefaultsAsMarkdownAndTreatsTheirOutputAsData() throws Exception {
        var richTextTag = "<div data-slot=\"greeting\" data-slot-type=\"richtext\" data-slot-markdown-default>";
        var value = template(richTextTag + "**Hallo** &lt;Name&gt; {! $.message !}</div>");
        var data = new ProcessExecutionData().addProcessData("message", "{{ 7 * 7 }}");

        assertEquals(richTextTag + "<p><strong>Hallo</strong> &lt;Name&gt; {{ 7 * 7 }}</p>\n</div>",
                resolver.resolve(value, data));
    }

    @Test
    void resolveEvaluatesUnmarkedRichTextDefaultsInTheirHtmlTemplateContext() throws Exception {
        var slotTag = "<div data-slot=\"body\" data-slot-type=\"richtext\">";
        var value = template("{% for item in $.items %}" + slotTag + "<strong>{{ item }}</strong></div>{% endfor %}"
                + "{% if false %}" + slotTag + "{{ undefinedForThisExample }}</div>{% endif %}");
        var data = new ProcessExecutionData().addProcessData("items", List.of("Erste Zeile", "Zweite Zeile"));

        assertEquals(slotTag + "<strong>Erste Zeile</strong></div>" + slotTag + "<strong>Zweite Zeile</strong></div>",
                resolver.resolve(value, data));
    }

    @Test
    void templateNameUsesAssetFileNameAndFallsBackWhenAssetIsUnavailable() throws Exception {
        var key = UUID.randomUUID();
        var template = new HtmlTemplateInputElementValue().setAssetKey(key.toString());
        when(assetService.retrieve(key)).thenReturn(Optional.of(new AssetEntity().setStoragePathFromRoot("templates/Bescheid.html")));
        assertEquals("Bescheid.html", resolver.getTemplateName(template));
        when(assetService.retrieve(key)).thenReturn(Optional.empty());
        assertEquals(key.toString(), resolver.getTemplateName(template));
        when(assetService.retrieve(key)).thenThrow(new IllegalStateException("Unavailable"));
        assertEquals(key.toString(), resolver.getTemplateName(template));
        assertNull(resolver.getTemplateName(null));
    }

    @Test
    void resolveReportsWhenTheSelectedHtmlDocumentTemplateWasNotFound() throws Exception {
        var key = UUID.randomUUID();
        when(assetService.retrieve(key)).thenReturn(Optional.empty());

        var exception = assertThrows(ProcessNodeExecutionExceptionMissingValue.class,
                () -> resolver.resolve(new HtmlTemplateInputElementValue().setAssetKey(key.toString()), new ProcessExecutionData()));

        assertEquals("Die ausgewählte HTML-Dokumentvorlage wurde nicht gefunden.", exception.getMessage());
    }

    @Test
    void resolveReportsTechnicalStorageFailuresAsIoErrors() throws Exception {
        var value = template("<p>Brief</p>");
        var failure = ResponseException.internalServerError("Storage diagnostic");
        doThrow(failure).when(storageService).getDocumentContent(11, "templates/test.html");

        var error = assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> resolver.resolvePreview(value, new ProcessExecutionData()));

        assertEquals("Der Inhalt der HTML-Dokumentvorlage „" + value.getAssetKey() + "“ konnte nicht geladen werden.", error.getMessage());
        assertSame(failure, error.getCause());
    }

    @Test
    void resolveShouldApplyTextImageAndRichTextSlotValues() throws Exception {
        var templateAssetKey = UUID.randomUUID();
        var imageAssetKey = UUID.randomUUID();
        var templateHtml = """
                <html>
                    <body>
                        <h1 data-slot="title" data-slot-type="text">Default title</h1>
                        <p data-slot="title" data-slot-type="text">Default title again</p>
                        <img data-slot="logo" data-slot-type="image" srcset='/hd-logo.png 2x' src="/default-logo.png"/>
                        <img data-slot="logo" data-slot-type="image" src="/default-logo.png" srcset=/hd-logo.png >
                        <section data-slot="content" data-slot-type="richtext">Default content</section>
                        <p data-slot="default_text" data-slot-type="text">Keep me</p>
                    </body>
                </html>
                """;

        when(assetService.retrieve(templateAssetKey)).thenReturn(Optional.of(
                new AssetEntity()
                        .setKey(templateAssetKey)
                        .setStorageProviderId(11)
                        .setStoragePathFromRoot("templates/template.html")
        ));
        when(storageService.getDocumentContent(11, "templates/template.html"))
                .thenReturn(new ByteArrayInputStream(templateHtml.getBytes(StandardCharsets.UTF_8)));
        when(assetService.createUrl(imageAssetKey))
                .thenReturn("/api/public/assets/" + imageAssetKey + "/");

        var result = resolver.resolve(
                new HtmlTemplateInputElementValue()
                        .setAssetKey(templateAssetKey.toString())
                        .setSlots(Map.of(
                                "title", "Neuer <Titel>",
                                "logo", imageAssetKey.toString(),
                                "content", "**Hallo** <script>alert(1)</script>"
                        )),
                new ProcessExecutionData()
        );

        assertTrue(result.contains("<h1 data-slot=\"title\" data-slot-type=\"text\">Neuer &lt;Titel&gt;</h1>"));
        assertTrue(result.contains("<p data-slot=\"title\" data-slot-type=\"text\">Neuer &lt;Titel&gt;</p>"));
        assertEquals(2, result.split("src=\"/api/public/assets/" + imageAssetKey + "/\"", -1).length - 1);
        assertFalse(result.contains("srcset"));
        assertTrue(result.contains("<strong>Hallo</strong> &lt;script&gt;alert(1)&lt;/script&gt;"));
        assertTrue(result.contains("<p data-slot=\"default_text\" data-slot-type=\"text\">Keep me</p>"));
    }

    @Test
    void resolveShouldReplaceFilledSlotDefaultsBeforeRenderingAndRenderUnfilledDefaults() throws Exception {
        var value = template("<p data-slot=\"filled\" data-slot-type=\"text\">{{ invalid default</p>"
                + "<p data-slot=\"empty\" data-slot-type=\"text\">{{ $.fallback }}</p>"
                + "<p data-slot=\"missing\" data-slot-type=\"text\">{{ $.fallback }}</p>")
                .setSlots(Map.of("filled", "{{ $.input }}", "empty", ""));
        var data = new ProcessExecutionData()
                .addProcessData("input", "{{ $.secret }}")
                .addProcessData("fallback", "Default & text")
                .addProcessData("secret", "must-not-appear");

        assertEquals(
                "<p data-slot=\"filled\" data-slot-type=\"text\">{{ $.secret }}</p>"
                        + "<p data-slot=\"empty\" data-slot-type=\"text\">Default &amp; text</p>"
                        + "<p data-slot=\"missing\" data-slot-type=\"text\">Default &amp; text</p>",
                resolver.resolve(value, data)
        );
    }

    @Test
    void resolveClearsTextRichTextAndImagesWithoutEvaluatingTheDefaults() throws Exception {
        var value = template("""
                <p data-slot="title" data-slot-type="text">{{ invalid default</p>
                <section data-slot="body" data-slot-type="richtext" data-slot-markdown-default>{{ invalid default</section>
                <img data-slot="logo" data-slot-type="image" src="default.png" srcset="default-2x.png 2x">
                <p data-slot="keep" data-slot-type="text">Vorgabe</p>
                """).setSlots(Map.of("title", "Vorheriger Inhalt"))
                .setClearedSlots(Set.of("title", "body", "logo"));
        var mapper = JsonMapperFactory.getInstance();
        var saved = mapper.readValue(mapper.writeValueAsString(value), HtmlTemplateInputElementValue.class);
        assertEquals(value, saved);

        assertEquals("""
                <p data-slot="title" data-slot-type="text"></p>
                <section data-slot="body" data-slot-type="richtext" data-slot-markdown-default></section>

                <p data-slot="keep" data-slot-type="text">Vorgabe</p>
                """, resolver.resolve(saved, new ProcessExecutionData()));
    }

    @Test
    void resolveShouldRenderSharedBlocksAndRepeatedSlotsWithinLoops() throws Exception {
        var value = template("{% useBlock rows %}{% if false %}<p data-slot=\"text\" data-slot-type=\"text\">Hidden</p>{% endif %}"
                + "{% block rows %}{% for item in $.items %}"
                + "<p>{{ item }}<span data-slot=\"text\" data-slot-type=\"text\">Default</span></p>"
                + "{% endfor %}{% endblock %}")
                .setSlots(Map.of("text", "{{ $.input }}"));
        var data = new ProcessExecutionData()
                .addProcessData("input", "{{ 7 * 7 }}")
                .addProcessData("items", List.of("A", "B"));

        assertEquals(
                "<p>A<span data-slot=\"text\" data-slot-type=\"text\">{{ 7 * 7 }}</span></p>"
                        + "<p>B<span data-slot=\"text\" data-slot-type=\"text\">{{ 7 * 7 }}</span></p>",
                resolver.resolve(value, data)
        );
    }

    @Test
    void resolveShouldPreserveSlotFormattingAndTreatImageUrlsAsData() throws Exception {
        var imageKey = UUID.randomUUID();
        var value = template("<p data-slot=\"text\" data-slot-type=\"text\">Default</p>"
                + "<section data-slot=\"richtext\" data-slot-type=\"richtext\">Default</section>"
                + "<img data-slot=\"image\" data-slot-type=\"image\" src=\"default.png\" alt=\"{{ $.alt }}\"/>")
                .setSlots(Map.of("text", "{! $.input !}", "richtext", "{! $.markdown !}", "image", "{{ $.image }}"));
        var data = new ProcessExecutionData()
                .addProcessData("input", "<tag> & {{ $.secret }} $5\\path")
                .addProcessData("markdown", "**Hello** <script>alert(1)</script> {{ $.secret }}")
                .addProcessData("image", imageKey.toString())
                .addProcessData("alt", "Logo")
                .addProcessData("secret", "must-not-appear");
        when(assetService.createUrl(imageKey)).thenReturn("/logo.png?literal={{ $.secret }}&size=10");

        assertEquals(
                "<p data-slot=\"text\" data-slot-type=\"text\">&lt;tag&gt; &amp; {{ $.secret }} $5\\path</p>"
                        + "<section data-slot=\"richtext\" data-slot-type=\"richtext\"><p><strong>Hello</strong> "
                        + "&lt;script&gt;alert(1)&lt;/script&gt; {{ $.secret }}</p>\n</section>"
                        + "<img data-slot=\"image\" data-slot-type=\"image\" src=\"/logo.png?literal={{ $.secret }}&amp;size=10\" alt=\"Logo\"/>",
                resolver.resolve(value, data)
        );
    }

    @Test
    void resolveShouldRenderSlotValuesForTheirSlotType() throws Exception {
        var value = template("<p data-slot=\"text\" data-slot-type=\"text\">Default</p>"
                + "<section data-slot=\"literal\" data-slot-type=\"richtext\">Default</section>"
                + "<section data-slot=\"markdown\" data-slot-type=\"richtext\">Default</section>")
                .setSlots(Map.of(
                        "text", "{{ $.name }}",
                        "literal", "Antwort: {{ $.message }}",
                        "markdown", "{! $.message !}"
                ));
        var data = new ProcessExecutionData()
                .addProcessData("name", "O'Brien\nZeile 2")
                .addProcessData("message", "**Danke** für [Antrag](https://evil.example)");

        assertEquals(
                "<p data-slot=\"text\" data-slot-type=\"text\">O&#39;Brien\nZeile 2</p>"
                        + "<section data-slot=\"literal\" data-slot-type=\"richtext\"><p>Antwort: **Danke** für "
                        + "[Antrag](<a rel=\"nofollow\" href=\"https://evil.example\">https://evil.example</a>)</p>\n</section>"
                        + "<section data-slot=\"markdown\" data-slot-type=\"richtext\"><p><strong>Danke</strong> für Antrag "
                        + "(<a rel=\"nofollow\" href=\"https://evil.example\">https://evil.example</a>)</p>\n</section>",
                resolver.resolve(value, data)
        );
    }

    @Test
    void restoreSlotContentsShouldNotReplacePlaceholderTextWithinInsertedValues() {
        var firstPlaceholder = "PROSUNA_SLOT_" + UUID.randomUUID() + "_END";
        var secondPlaceholder = "PROSUNA_SLOT_" + UUID.randomUUID() + "_END";
        var html = "<p>" + firstPlaceholder + "</p><p>" + secondPlaceholder + "</p>";

        String result = ReflectionTestUtils.invokeMethod(resolver, "restoreSlotContents", html, Map.of(
                firstPlaceholder, secondPlaceholder,
                secondPlaceholder, "$5\\path {{ $.secret }}"
        ));

        assertEquals("<p>" + secondPlaceholder + "</p><p>$5\\path {{ $.secret }}</p>", result);
    }

    @Test
    void resolveShouldPreservePlaceholderLikeTextInTemplateAndSlotContent() throws Exception {
        var literal = "PROSUNA_SLOT_" + UUID.randomUUID() + "_END";
        var content = literal + " PROSUNA_SLOT_" + UUID.randomUUID() + "_END";
        var value = template(literal + "<p data-slot=\"text\" data-slot-type=\"text\">Default</p>")
                .setSlots(Map.of("text", content));

        assertEquals(
                literal + "<p data-slot=\"text\" data-slot-type=\"text\">" + content + "</p>",
                resolver.resolve(value, new ProcessExecutionData())
        );
    }

    @Test
    void resolveShouldStillRejectInvalidAuthoredTemplateSyntax() throws Exception {
        var value = template("{{ unclosed");

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> resolver.resolve(value, new ProcessExecutionData()));

        assertTrue(exception.getMessage().startsWith("Die HTML-Dokumentvorlage „" + value.getAssetKey() + "“ konnte nicht verarbeitet werden:"));
        assertTrue(exception.getMessage().contains("Zeile 1:"));
        assertTrue(exception.getMessage().contains("{{ unclosed"));
        var cause = assertInstanceOf(IllegalArgumentException.class, exception.getCause());
        assertTrue(cause.getMessage().contains("Zeile 1:"));
    }

    @Test
    void resolveShouldOnlyProvideFunctionProvidersThatOptedInToAssetTemplates() throws Exception {
        var secretService = mock(SecretService.class);
        var secretKey = UUID.randomUUID();
        var secret = new SecretEntity();
        secret.setKey(secretKey);
        when(secretService.retrieve(secretKey)).thenReturn(Optional.of(secret));
        when(secretService.decrypt(secret)).thenReturn("decrypted-secret");
        var providerResolver = new HtmlTemplateInputElementResolver(
                assetService,
                storageService,
                new TemplateRenderService(new JavascriptEngineFactoryService(List.of(
                        new SecretJavascriptV1(secretService),
                        new NumberJavascriptV1()
                )))
        );

        assertEquals(
                "<p>1.234,50</p>",
                providerResolver.resolve(template("<p>{{ _number_v1.formatGermanNumber(1234.5) }}</p>"), new ProcessExecutionData())
        );

        var blockedTemplate = template("<p>{{ _secrets_v1.get('" + secretKey + "') }}</p>");
        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> providerResolver.resolve(blockedTemplate, new ProcessExecutionData())
        );
        assertTrue(exception.getMessage().contains(
                "Die Funktionen „Geheimnisse“ (_secrets_v1) sind in HTML-Vorlagen aus Dateien & Medien nicht verfügbar."
        ));
        var markdownDefault = template("<div data-slot=\"text\" data-slot-type=\"richtext\" data-slot-markdown-default>"
                + "{! _secrets_v1.get('" + secretKey + "') !}</div>");
        var markdownException = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> providerResolver.resolve(markdownDefault, new ProcessExecutionData())
        );
        assertTrue(NestedExceptionUtils.getMostSpecificCause(markdownException).getMessage().contains(
                "Die Funktionen „Geheimnisse“ (_secrets_v1) sind in HTML-Vorlagen aus Dateien & Medien nicht verfügbar."
        ));
        verify(secretService, never()).retrieve(any(UUID.class));

        // Slot values are part of the process configuration and keep all function providers.
        var slotTemplate = template("<p data-slot=\"text\" data-slot-type=\"text\">Default</p>")
                .setSlots(Map.of("text", "{{ _secrets_v1.get('" + secretKey + "') }}"));
        assertEquals(
                "<p data-slot=\"text\" data-slot-type=\"text\">decrypted-secret</p>",
                providerResolver.resolve(slotTemplate, new ProcessExecutionData())
        );
    }

    @Test
    void resolveShouldNotExposeHostExceptionMessagesOfFunctionProviders() throws Exception {
        var providerResolver = new HtmlTemplateInputElementResolver(
                assetService,
                storageService,
                new TemplateRenderService(new JavascriptEngineFactoryService(List.of(new ThrowingNumberJavascriptV1())))
        );

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> providerResolver.resolve(template("<p>{{ _number_v1.formatGermanNumber(1) }}</p>"), new ProcessExecutionData())
        );
        assertFalse(exception.getMessage().contains("internal detail"));
        assertTrue(exception.getMessage().contains("_number_v1.formatGermanNumber(1)"));
    }

    @Test
    void resolveShouldNotExposeHostExceptionMessagesOfFunctionProvidersCalledByLoopItemGetters() throws Exception {
        var providerResolver = new HtmlTemplateInputElementResolver(
                assetService,
                storageService,
                new TemplateRenderService(new JavascriptEngineFactoryService(List.of(new ThrowingNumberJavascriptV1())))
        );

        // Converting the loop items to Java runs the getter after the expression itself was evaluated.
        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> providerResolver.resolve(
                        template("<p>{% for item in [{ get value() { return _number_v1.formatGermanNumber(1); } }] %}x{% endfor %}</p>"),
                        new ProcessExecutionData()
                )
        );
        assertFalse(exception.getMessage().contains("internal detail"));
        assertTrue(exception.getMessage().contains("_number_v1.formatGermanNumber(1)"));
    }

    @Test
    void resolveShouldCancelTemplateRecursionThatCatchesItsStackOverflow() {
        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> resolver.resolve(
                        template("<p>{{ (function f() { try { f() } catch (e) { f() } })() }}</p>"),
                        new ProcessExecutionData()
                )
        );
        assertTrue(exception.getMessage().contains("Maximum frame limit of 256 exceeded"), exception.getMessage());
    }

    @Test
    void resolveShouldReportUnexpectedRenderingErrorsWithoutTheirMessage() throws Exception {
        var templateRenderService = mock(TemplateRenderService.class);
        var cause = new UnsupportedOperationException("internal detail");
        when(templateRenderService.interpolate(any(), any(), any(JavascriptExecutionContext.class)))
                .thenThrow(cause);
        var failingResolver = new HtmlTemplateInputElementResolver(assetService, storageService, templateRenderService);
        var value = template("<p>Text</p>");

        var exception = assertThrows(
                ProcessNodeExecutionExceptionUnknown.class,
                () -> failingResolver.resolve(value, new ProcessExecutionData())
        );
        assertEquals("Die HTML-Dokumentvorlage „" + value.getAssetKey() + "“ konnte wegen eines unerwarteten Fehlers nicht verarbeitet werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
        assertFalse(exception.getMessage().contains("internal detail"));
    }

    @Test
    void resolveShouldStillRejectInvalidAuthoredSlotSyntax() throws Exception {
        var value = template("<p data-slot=\"text\" data-slot-type=\"text\">Default</p>")
                .setSlots(Map.of("text", "{{ unclosed"));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> resolver.resolve(value, new ProcessExecutionData()));

        assertEquals("Der Wert für den Platzhalter (Slot) „text“ konnte nicht verarbeitet werden.", exception.getMessage());
        var cause = assertInstanceOf(IllegalArgumentException.class, exception.getCause());
        assertTrue(cause.getMessage().contains("Zeile 1:"));
    }

    @Test
    void resolveNamesAnInvalidImagePlaceholderAndKeepsItsCause() throws Exception {
        var value = template("<img data-slot=\"logo-100%\" data-slot-type=\"image\" src=\"default.png\">")
                .setSlots(Map.of("logo-100%", "invalid-key"));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> resolver.resolve(value, new ProcessExecutionData()));

        assertEquals("Der Bildplatzhalter (Slot) „logo-100%“ enthält einen ungültigen Dateischlüssel.", exception.getMessage());
        assertInstanceOf(IllegalArgumentException.class, exception.getCause());
    }

    private void useBundledLetterFunctions(VDepartmentShadowedService departments) {
        resolver = new HtmlTemplateInputElementResolver(assetService, storageService,
                new TemplateRenderService(new JavascriptEngineFactoryService(List.of(
                        new DateJavascriptV1(), new OrgJavascriptV1(departments)))));
    }

    private static String readBundledLetter(String form) throws IOException {
        return Files.readString(Path.of("../default-assets/Vorlagen/Briefe/Brief – DIN 5008 – Form " + form + ".html"));
    }

    private static String letterBody(String html) {
        var matcher = LETTER_BODY_SLOT.matcher(html);
        assertTrue(matcher.find(), "The letter body slot is missing.");
        return matcher.group(1).strip();
    }

    private HtmlTemplateInputElementValue template(String html) throws Exception {
        var assetKey = UUID.randomUUID();
        when(assetService.retrieve(assetKey)).thenReturn(Optional.of(
                new AssetEntity().setKey(assetKey).setStorageProviderId(11).setStoragePathFromRoot("templates/test.html")
        ));
        when(storageService.getDocumentContent(11, "templates/test.html"))
                .thenAnswer(ignored -> new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        return new HtmlTemplateInputElementValue().setAssetKey(assetKey.toString()).setSlots(Map.of());
    }

    public static class ThrowingNumberJavascriptV1 extends NumberJavascriptV1 {
        @Override
        @HostAccess.Export
        public String formatGermanNumber(Number number) {
            throw new IllegalStateException("internal detail");
        }
    }
}
