package de.aivot.prosuna.backend.plugins.ai.v1.nodes;


import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiExecutionSummaryTest {
    private final AiNodeTestFixture f = new AiNodeTestFixture();

    @Test
    void showsOnlyTheEscapedBoundedExcerptWhenModelAndUsageAreMissing() {
        var prefix = "A".repeat(155);
        f.task.setNodeData(Map.of("finishReason", "stop", "prompt", "private prompt",
                "request", Map.of("contextMode", "selected", "context", Map.of("Alle Vorgangsdaten", "private value")),
                "completion", prefix + "\n   *🚲* tail"));
        assertEquals("Der KI-Text wurde erstellt.\n\nTextauszug\n:   " + prefix + " \\*🚲\\*…", textSummary());
    }

    @Test
    void distinguishesRequestedAndReportedModelsWithoutRepeatingThem() {
        var request = Map.of("model", "Anfrage");
        f.task.setNodeData(Map.of("request", request));
        assertTrue(textSummary().contains("Angefordertes Modell\n:   Anfrage"));
        assertFalse(textSummary().contains("Verwendetes Modell"));
        f.task.setNodeData(Map.of("request", request, "responseModel", " "));
        assertTrue(structuredSummary().contains("Angefordertes Modell\n:   Anfrage"));
        f.task.setNodeData(Map.of("request", request, "responseModel", "Antwort"));
        assertTrue(structuredSummary().contains("Verwendetes Modell\n:   Antwort"));
        assertFalse(structuredSummary().contains("Angefordertes Modell"));
    }

    @Test
    void countsZeroAndFalseWithoutIncludingStructuredKeysOrValues() {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("missing", null);
        fields.put("blank", "  ");
        fields.put("statistik", Map.of("anzahl", 0, "aktiv", false));
        fields.put("anschrift", Map.of("ort", "Kiel", "land", Map.of("region", "Schleswig-Holstein")));
        f.node.setDescription("Angaben prüfen");
        f.task.setNodeData(Map.of("finishReason", "stop", "result", fields,
                "responseModel", "Modell", "usage", Map.of("total_tokens", 42),
                "request", Map.of("contextMode", "all", "contextKeys", fields.keySet())));
        assertEquals("Das strukturierte KI-Ergebnis wurde erstellt."
                + "\n\nAusgefüllte Ergebnisfelder\n:   4 von 6"
                + "\n\nVerwendetes Modell\n:   Modell"
                + "\n\nTokens insgesamt\n:   42"
                + "\n\nZusätzliche Kontextdaten\n:   Alle Vorgangsdaten"
                + "\n\nKurzbeschreibung\n:   Angaben prüfen", structuredSummary());
    }

    @Test
    void doesNotShowAnUnexpectedStructuredResultAsATextExcerpt() {
        f.task.setNodeData(Map.of("finishReason", "stop", "result", "private result"));
        var summary = structuredSummary();
        assertFalse(summary.contains("Textauszug"));
        assertFalse(summary.contains("private result"));
    }

    @Test
    void hidesHistoricalRepliesWithFilteredOrUnrecognizedFinishReasons() {
        f.task.setNodeData(Map.of("finishReason", "content_filter", "completion", "hidden"));
        var summary = textSummary();
        assertTrue(summary.contains("Antwort gefiltert \\(content\\_filter\\)"));
        assertFalse(summary.contains("hidden"));
        f.task.setNodeData(Map.of("finishReason", "other\n[reason]", "completion", "hidden"));
        summary = textSummary();
        assertTrue(summary.contains("Unbekannter Abschlussgrund \\(other \\[reason\\]\\)"));
        assertFalse(summary.contains("hidden"));
    }

    private String structuredSummary() {
        return new AiProcessDataTransformationActionNodeV1(f.chat).generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                new AiProcessDataTransformationActionNodeV1Config(), f.node, f.instance, f.task, null, null, null, "success"));
    }

    private String textSummary() {
        return new AiCompletionActionNodeV1(f.chat).generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                new AiCompletionActionNodeV1Config(), f.node, f.instance, f.task, null, null, null, "success"));
    }
}
