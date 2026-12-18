package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.TextJavascriptV1;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateRenderServiceTest {
    @Test
    void shouldRenderDataWrittenWithTheSameDestinationKeySyntax() {
        var data = new ProcessExecutionData();
        de.aivot.prosuna.backend.process.models.ProcessDataValueUtils
                .writeProcessDataValue(data, "people[0].name", "Ada");
        assertEquals("Ada", createService().interpolate(data, "{{ $.people[0].name }}"));
    }

    @Test
    void shouldEscapeHtmlAndJsInPrintTags() {
        var result = createService().interpolate(
                createProcessData(),
                "{{ _unsafe }}"
        );

        assertEquals("&lt;tag&gt;\\n", result);
    }

    @Test
    void shouldBypassEscapingInRawTagsAndStripComments() {
        var result = createService().interpolate(
                createProcessData(),
                "A{# hidden #}{! _unsafe !}B"
        );

        assertEquals("A<tag>\nB", result);
    }

    @Test
    void shouldTreatRawBlocksAsTextAndContinueRenderingAfterThem() {
        var service = createService();
        var example = """
                {{ $.name }}
                {! $.markup !}
                {% if invalid %}{# comment #}{% endif %}
                {{ unclosed
                """;
        var template = "{% if $.enabled %}Example:\n{% raw %}" + example
                + "{%endraw%}{% endif %}{% raw %}{{}}{% endraw %} {{ $.items[0] }}";

        assertTrue(service.validateInterpolationSyntax(template).isEmpty());
        assertEquals("Example:\n" + example + "{{}} alpha", service.interpolate(createProcessData(), template));
        assertEquals("Example:\n" + example + "{{}} ", TemplateRenderService.extractLiteralText(template));
    }

    @Test
    void shouldPreserveMarkdownInRawBlocks() {
        var markdown = createService().interpolate(
                createProcessData(),
                "**Beispiel:** {% raw %}`{{ $.items[0] }}`{% endraw %}. Wert: {{ $.items[0] }}.",
                TemplateOutputFormat.Markdown
        );

        assertEquals("**Beispiel:** `{{ $.items[0] }}`. Wert: alpha.", markdown);
        assertTrue(MarkdownRenderer.renderHtml(markdown).contains("<code>{{ $.items[0] }}</code>"));
    }

    @Test
    void shouldReportAnUnclosedRawBlockAtItsOpeningLine() {
        var service = createService();
        var template = "Before\n{% raw %}\n{{ example\n{% if example %}";

        assertEquals(List.of(new TemplateRenderService.TemplateSyntaxDiagnostic(
                2, "{% raw %}", "Dem raw-Block fehlt die schließende Anweisung '{% endraw %}'."
        )), service.validateInterpolationSyntax(template));
        assertThrows(IllegalArgumentException.class, () -> service.interpolate(createProcessData(), template));
    }

    @Test
    void shouldRejectAnUnmatchedEndRawDirective() {
        assertEquals(List.of(new TemplateRenderService.TemplateSyntaxDiagnostic(
                2, "{% endraw %}", "Unerwartete Anweisung '{% endraw %}'."
        )), createService().validateInterpolationSyntax("Before\n{% endraw %}"));
    }

    @Test
    void shouldValidateExpressionsAfterRawBlocks() {
        var template = "{% raw %}{{ example{% endraw %}\n{{ $.name";

        assertEquals(List.of(new TemplateRenderService.TemplateSyntaxDiagnostic(
                2, "{{ $.name", "Die Ausgabe muss mit }} geschlossen werden."
        )), createService().validateInterpolationSyntax(template));
    }

    @Test
    void shouldInsertPrintedValuesAsTextAndRawValuesAsMarkdownInMarkdownTemplates() {
        var data = new ProcessExecutionData()
                .addProcessData("message", "**Danke** für [meinen Antrag](https://evil.example)\nZeile 2");

        var result = createService().interpolate(
                data,
                "**Nachricht:** {{ $.message }}\n\n{! $.message !}",
                TemplateOutputFormat.Markdown
        );

        assertEquals(
                "**Nachricht:** \\*\\*Danke\\*\\* für \\[meinen Antrag\\](https://evil.example)\nZeile 2\n\n"
                        + "**Danke** für meinen Antrag ([https://evil.example](https://evil.example))\nZeile 2",
                result
        );
    }

    @Test
    void shouldNotLetTheTemplateCompleteALinkFromAFormattedValue() {
        var data = new ProcessExecutionData()
                .addProcessData("message", "[Bestätigen](https://evil.example");

        var html = MarkdownRenderer.renderHtml(createService().interpolate(
                data,
                "({! $.message !})",
                TemplateOutputFormat.Markdown
        ));

        assertFalse(html.contains(">Bestätigen</a>"), html);
        assertTrue(html.contains("href=\"https://evil.example\">https://evil.example</a>"), html);
    }

    @Test
    void shouldInsertValuesUnchangedInPlainTextAndOnOneLineInSingleLineTemplates() {
        assertEquals("Prompt: <tag>\n", createService().interpolate(
                createProcessData(),
                "Prompt: {{ _unsafe }}",
                TemplateOutputFormat.PlainText
        ));
        assertEquals("Betreff: <tag>  <tag> ", createService().interpolate(
                createProcessData(),
                "Betreff: {{ _unsafe }} {! _unsafe !}",
                TemplateOutputFormat.SingleLineText
        ));
    }

    @Test
    void shouldRenderMultilineIfForAndPrintTags() {
        var result = createService().interpolate(
                createProcessData(),
                "{% if\n$.enabled\n%}{% for\nitem in $.items\n%}[{{\nitem.toUpperCase()\n}}]{% endfor %}{% else %}nope{% endif %}"
        );

        assertEquals("[ALPHA][BETA]", result);
    }

    @Test
    void shouldExtractBlocksBeforeRenderingAndAllowUseBeforeDefinition() {
        var result = createService().interpolate(
                createProcessData(),
                "A{% useBlock content %}B{% block content %}[{{ $.items[0].toUpperCase() }}]{% endblock %}"
        );

        assertEquals("A[ALPHA]B", result);
    }

    @Test
    void shouldRenderBlocksInTheScopeOfTheUseSite() {
        var result = createService().interpolate(
                createProcessData(),
                "{% block row %}[{{ item.toUpperCase() }}]{% endblock %}{% for item in $.items %}{% useBlock row %}{% endfor %}"
        );

        assertEquals("[ALPHA][BETA]", result);
    }

    @Test
    void shouldReturnLineBasedDiagnosticsForInvalidSyntax() {
        var diagnostics = createService().validateInterpolationSyntax("""
                before
                {% if $.enabled %}
                after
                """);

        assertEquals(1, diagnostics.size());
        assertEquals(2, diagnostics.getFirst().lineNumber());
        assertEquals("{% if $.enabled %}", diagnostics.getFirst().lineContent());
        assertEquals("Dem if-Block fehlt die schließende Anweisung '{% endif %}'.", diagnostics.getFirst().message());
    }

    @Test
    void shouldReportUndefinedBlockUsage() {
        var diagnostics = createService().validateInterpolationSyntax("""
                before
                {% useBlock missing %}
                after
                """);

        assertEquals(1, diagnostics.size());
        assertEquals(2, diagnostics.getFirst().lineNumber());
        assertEquals("{% useBlock missing %}", diagnostics.getFirst().lineContent());
        assertEquals("Die useBlock-Anweisung verweist auf den nicht definierten Block 'missing'.", diagnostics.getFirst().message());
    }

    @Test
    void shouldReportUnexpectedEndblockDirective() {
        var diagnostics = createService().validateInterpolationSyntax("""
                before
                {% endblock %}
                after
                """);

        assertEquals(1, diagnostics.size());
        assertEquals(2, diagnostics.getFirst().lineNumber());
        assertEquals("{% endblock %}", diagnostics.getFirst().lineContent());
        assertEquals("Unerwartete Anweisung '{% endblock %}'.", diagnostics.getFirst().message());
    }

    @Test
    void shouldReportDuplicateBlockDefinitions() {
        var diagnostics = createService().validateInterpolationSyntax("""
                {% block content %}one{% endblock %}
                {% block content %}two{% endblock %}
                """);

        assertEquals(1, diagnostics.size());
        assertEquals(2, diagnostics.getFirst().lineNumber());
        assertEquals("{% block content %}two{% endblock %}", diagnostics.getFirst().lineContent());
        assertEquals("Der Block 'content' ist mehrfach definiert.", diagnostics.getFirst().message());
    }

    @Test
    void shouldReportCircularBlockReferences() {
        var diagnostics = createService().validateInterpolationSyntax("""
                {% block first %}
                {% useBlock second %}
                {% endblock %}
                {% block second %}
                {% useBlock first %}
                {% endblock %}
                """);

        assertEquals(1, diagnostics.size());
        assertEquals(5, diagnostics.getFirst().lineNumber());
        assertEquals("{% useBlock first %}", diagnostics.getFirst().lineContent());
        assertEquals("Die Blockverweise bilden einen Kreis mit dem Block 'first'.", diagnostics.getFirst().message());
    }

    @Test
    void shouldReportMissingEndblockDirective() {
        var diagnostics = createService().validateInterpolationSyntax("""
                before
                {% block content %}
                after
                """);

        assertEquals(1, diagnostics.size());
        assertEquals(2, diagnostics.getFirst().lineNumber());
        assertEquals("{% block content %}", diagnostics.getFirst().lineContent());
        assertEquals("Dem Block fehlt die schließende Anweisung '{% endblock %}'.", diagnostics.getFirst().message());
    }

    @Test
    void shouldRejectInterpolationWhenSyntaxIsInvalid() {
        var exception = assertThrows(
                IllegalArgumentException.class,
                () -> createService().interpolate(
                        createProcessData(),
                        "before\n{% if $.enabled %}\nafter"
                )
        );

        assertEquals(
                "Die Vorlage enthält Syntaxfehler.\nZeile 2: Dem if-Block fehlt die schließende Anweisung '{% endif %}'. [{% if $.enabled %}]",
                exception.getMessage()
        );
    }

    @Test
    void shouldInsertMarkdownValuesAsTheirTextWithTheTextFunction() {
        var service = new TemplateRenderService(new JavascriptEngineFactoryService(List.of(new TextJavascriptV1())));
        // As the rich text editor stores what a customer typed.
        var data = ProcessExecutionData.of(Map.of("$", Map.of(
                "message", "Bitte \\[Zum Antrag]\\(https://example.org) und 5 \\* 3 \\< 4\n\n**Danke**"
        )));
        var template = "Nachricht: {{ _text_v1.fromMarkdown($.message) }}";

        assertEquals(
                "Nachricht: Bitte [Zum Antrag](https://example.org) und 5 * 3 < 4\n\nDanke",
                service.interpolate(data, template, TemplateOutputFormat.PlainText)
        );
        assertEquals(
                "Nachricht: Bitte [Zum Antrag](https://example.org) und 5 * 3 < 4 Danke",
                service.interpolate(data, template, TemplateOutputFormat.SingleLineText)
        );

        var html = MarkdownRenderer.renderHtml(service.interpolate(data, template, TemplateOutputFormat.Markdown));
        assertTrue(html.contains("Bitte [Zum Antrag]("), html);
        assertTrue(html.contains("5 * 3 &lt; 4"), html);
        assertFalse(html.contains("\\"), html);
        assertFalse(html.contains("<strong>"), html);
    }

    private static TemplateRenderService createService() {
        return new TemplateRenderService(new JavascriptEngineFactoryService(List.of()));
    }

    private static ProcessExecutionData createProcessData() {
        return ProcessExecutionData.of(Map.of(
                "$", Map.of(
                        "enabled", true,
                        "items", List.of("alpha", "beta")
                ),
                "$$", Map.of(),
                "_unsafe", "<tag>\n"
        ));
    }
}
