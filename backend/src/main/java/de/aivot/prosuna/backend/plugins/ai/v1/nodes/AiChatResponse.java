package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;

/** One complete answer. A regular finish does not establish factual accuracy. */
record AiChatResponse(@Nonnull String content, @Nonnull String finishReason, @Nullable String model,
                      @Nullable Map<String, Number> usage) {
    private static final String OUTPUT_PROMPT = "prompt";
    private static final String OUTPUT_REQUEST = "request";
    private static final String OUTPUT_FINISH_REASON = "finishReason";
    private static final String OUTPUT_RESPONSE_MODEL = "responseModel";
    private static final String OUTPUT_USAGE = "usage";

    @Nonnull
    static AiChatResponse parse(@Nonnull JsonMapper mapper, @Nullable byte[] bytes, @Nonnull AiChatService.TokenBudget budget)
            throws ProcessNodeExecutionExceptionInvalidDataType {
        if (bytes == null || bytes.length == 0) throw malformed();
        JsonNode response;
        try {
            response = mapper.readerFor(JsonNode.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .readValue(bytes);
        } catch (JacksonException e) {
            throw malformed();
        }
        if (response == null || !response.path("choices").isArray() || response.path("choices").isEmpty()) throw malformed();
        var choices = response.path("choices");
        // Preserve the first non-empty answer and its own finish reason, even if an earlier choice was empty.
        JsonNode choice = null;
        for (var candidate : choices) {
            if (!candidate.isObject()) throw malformed();
            if (choice != null) continue;
            var text = candidate.path("message").path("content");
            if (text.isString() && !text.stringValue().isBlank()) {
                choice = candidate;
            }
        }
        // Even a completely empty answer can carry a useful reason such as a token limit.
        if (choice == null) choice = choices.get(0);
        var message = choice.path("message");
        var reason = choice.path("finish_reason").asString("");
        var reported = response.path("usage");
        var output = count(reported.path("completion_tokens"));
        var reasoning = count(reported.path("completion_tokens_details").path("reasoning_tokens"));
        if ("length".equals(reason)) {
            throw lengthExceeded(budget, count(reported.path("prompt_tokens")), output, reasoning);
        }
        if ("content_filter".equals(reason) || !message.path("refusal").asString("").isBlank()) {
            throw new ProcessNodeExecutionExceptionInvalidDataType("Der KI-Dienst hat die Antwort abgelehnt oder gefiltert. Prüfen Sie den Text unter „Aufgabe“ und die übermittelten Daten.");
        }
        var toolCalls = message.path("tool_calls");
        if (!"stop".equals(reason) || message.hasNonNull("function_call")
                || (message.hasNonNull("tool_calls") && (!toolCalls.isArray() || !toolCalls.isEmpty()))) {
            throw new ProcessNodeExecutionExceptionInvalidDataType("Der KI-Dienst hat keinen regulären Abschluss gemeldet. Prüfen Sie, ob das Modell direkte Antworten unterstützt.");
        }
        var content = message.path("content");
        if (!content.isString() || content.stringValue().isBlank()) {
            var detail = reasoningExhaustion(budget, output, reasoning);
            throw new ProcessNodeExecutionExceptionInvalidDataType("Der KI-Dienst hat keinen Antworttext geliefert." + detail);
        }
        if (!isStorableText(content.stringValue())) {
            throw new ProcessNodeExecutionExceptionInvalidDataType("Die KI-Antwort enthält ungültige Textzeichen. Prüfen Sie die Eingaben und das gewählte Modell.");
        }
        var usage = new LinkedHashMap<String, Number>();
        if (reported.isObject()) {
            for (var key : List.of("prompt_tokens", "completion_tokens", "total_tokens")) {
                usage.put(key, count(reported.path(key)));
            }
            if (reasoning != null) usage.put("reasoning_tokens", reasoning);
        }
        var model = response.path("model");
        var modelId = model.isString() && isStorableText(model.stringValue()) ? model.stringValue() : null;
        return new AiChatResponse(content.stringValue(), reason, modelId, usage.isEmpty() ? null : usage);
    }

    // JSON escapes can resolve to NUL or a lone surrogate. Neither can be saved in the task's jsonb data.
    static boolean isStorableText(@Nonnull String value) {
        return value.codePoints().noneMatch(c -> c == 0 || (c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE));
    }

    @Nullable
    private static Number count(@Nonnull JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= 0 ? value.numberValue() : null;
    }

    @Nonnull
    private static String reasoningExhaustion(@Nonnull AiChatService.TokenBudget budget, @Nullable Number output, @Nullable Number reasoning) {
        if (reasoning == null) return "";
        var total = output == null ? budget.limit() : output.longValue();
        var used = reasoning.longValue();
        // Providers can count a few control tokens even when no answer is visible. Treat at least 95% as nearly all.
        if (total <= 0 || used > total || used < total - total / 20) return "";
        var detail = output == null || total == 1
                ? " Das Modell hat %s für interne Denkschritte verwendet.".formatted(tokens(used))
                : " Das Modell hat %d von %s für interne Denkschritte verwendet.".formatted(used, tokens(total));
        var advice = AiChatError.reasoningAdvice(budget);
        if (!advice.isEmpty()) return detail + " " + advice;
        if (budget.model().automaticEffort() != null) {
            detail += " Prosuna hat bereits die niedrigste verfügbare Stufe angefordert.";
        }
        return detail + " Vereinfachen Sie die Aufgabe oder wählen Sie ein anderes Modell.";
    }

    @Nonnull
    private static ProcessNodeExecutionExceptionInvalidDataType lengthExceeded(
            @Nonnull AiChatService.TokenBudget budget, @Nullable Number input, @Nullable Number output, @Nullable Number reasoning) {
        var message = "Der KI-Dienst hat die Antwort wegen eines Tokenlimits abgebrochen.";
        var detail = reasoningExhaustion(budget, output, reasoning);
        if (detail.isEmpty() || output == null || output.longValue() != budget.limit()) {
            message += " Prosuna hat bis zu %s für die Antwort angefordert.".formatted(tokens(budget.limit()));
        }
        if (input != null) message += " Die Eingabe umfasste %s.".formatted(tokens(input.longValue()));
        // A length finish can also mean the model ran out of context or applied its own, lower limit.
        boolean early = output != null && output.longValue() < budget.limit();
        var contextAdvice = " Der Abbruch erfolgte vor dem Antwortlimit. Prüfen Sie das Kontextfenster und die Antwortgrenze des Modells.";
        if (!detail.isEmpty()) {
            return new ProcessNodeExecutionExceptionInvalidDataType(message + detail + (early ? contextAdvice : ""));
        }
        if (output != null) message += " Die Antwort umfasste %s.".formatted(tokens(output.longValue()));
        if (reasoning != null && reasoning.longValue() > 0 && (output == null || reasoning.longValue() <= output.longValue())) {
            message += " Für interne Denkschritte hat das Modell %s verwendet.".formatted(tokens(reasoning.longValue()));
        }
        if (reasoning == null || reasoning.longValue() > 0) {
            var advice = AiChatError.reasoningAdvice(budget);
            if (!advice.isEmpty()) message += " " + advice;
        }
        if (early) {
            message += contextAdvice + " Kürzen Sie bei Bedarf die Eingabe.";
        } else if (budget.limit() >= budget.ceiling()) {
            message += " Das Antwortlimit entspricht bereits der Obergrenze der Instanz. Kürzen Sie die Eingabe oder bitten Sie um eine kürzere Antwort.";
        } else {
            message += " Bitten Sie um eine kürzere Antwort. Wenn das Modell und das Kontextfenster es zulassen, können Sie das Antwortlimit auf bis zu %s erhöhen."
                    .formatted(tokens(budget.ceiling()));
        }
        return new ProcessNodeExecutionExceptionInvalidDataType(message);
    }

    @Nonnull
    static String tokens(long count) {
        return count == 1 ? "1 Token" : count + " Tokens";
    }

    @Nonnull
    private static ProcessNodeExecutionExceptionInvalidDataType malformed() {
        return new ProcessNodeExecutionExceptionInvalidDataType("Die Antwort des KI-Dienstes enthält keine gültigen Antwortoptionen. Prüfen Sie die Chat-Completions-Schnittstelle.");
    }

    @Nonnull
    static List<ProcessNodeOutput> outputs(@Nonnull ProcessNodeOutput... results) {
        var outputs = new ArrayList<ProcessNodeOutput>();
        outputs.add(new ProcessNodeOutput(OUTPUT_PROMPT, "Aufgabe", "Der Text der Aufgabe mit den eingesetzten Werten. Separat übermittelte Kontextdaten und Anlagen sind darin nicht enthalten.", "string"));
        outputs.addAll(List.of(results));
        outputs.add(new ProcessNodeOutput(OUTPUT_REQUEST, "Angaben zur KI-Anfrage",
                "Dokumentiert unter anderem das angeforderte Modell, die Einstellungen und die verarbeiteten Anlagen. Bei „Ausgewählte Daten“ sind die Werte enthalten, bei „Alle Vorgangsdaten“ nur die obersten Datenschlüssel.",
                AiRequestSnapshot.TYPE));
        outputs.add(new ProcessNodeOutput(OUTPUT_FINISH_REASON, "Abschlussgrund", "Der vom KI-Dienst gemeldete Abschlussgrund der verwendeten Antwort.", "string"));
        outputs.add(new ProcessNodeOutput(OUTPUT_RESPONSE_MODEL, "Verwendetes Modell", "Die vom KI-Dienst gemeldete Modellkennung.", "string | null"));
        outputs.add(new ProcessNodeOutput(OUTPUT_USAGE, "Token-Verbrauch", "Verbrauch für Eingabe und Antwort sowie die Gesamtsumme, sofern der KI-Dienst diese Angaben meldet. Tokens für interne Denkschritte zählen zur Antwort. Ihre Anzahl kann zusätzlich separat ausgewiesen sein.",
                "{ prompt_tokens: number | null; completion_tokens: number | null; total_tokens: number | null; reasoning_tokens?: number; } | null"));
        return outputs;
    }

    @Nonnull
    Map<String, Object> nodeData(@Nonnull String prompt, @Nonnull Map<String, Object> request) {
        var data = requestData(prompt, request);
        data.put(OUTPUT_FINISH_REASON, finishReason);
        data.put(OUTPUT_RESPONSE_MODEL, model);
        data.put(OUTPUT_USAGE, usage);
        return data;
    }

    /** The part of the element data that is known before the request is sent. */
    @Nonnull
    static Map<String, Object> requestData(@Nonnull String prompt, @Nonnull Map<String, Object> request) {
        var data = new LinkedHashMap<String, Object>();
        data.put(OUTPUT_PROMPT, prompt);
        data.put(OUTPUT_REQUEST, request);
        return data;
    }

    @Nullable
    private static String finishLabel(@Nullable Object value) {
        if (!(value instanceof String reason) || reason.isBlank()) return null;
        var label = switch (reason) {
            case "length" -> "Tokenlimit erreicht";
            case "content_filter" -> "Antwort gefiltert";
            case "tool_calls", "function_call" -> "Werkzeugaufruf angefordert";
            default -> "Unbekannter Abschlussgrund";
        };
        return label + " (" + excerpt(reason, 60) + ")";
    }

    @Nonnull
    private static String excerpt(@Nonnull String value, int limit) {
        var line = value.strip().replaceAll("(?U)\\s+", " ");
        if (line.codePointCount(0, line.length()) <= limit) return line;
        return line.substring(0, line.offsetByCodePoints(0, limit - 1)).stripTrailing() + "…";
    }

    @Nonnull
    private static String resultSummary(@Nonnull ExecutionSummaryMarkdown summary, @Nonnull String resultKey) {
        var result = summary.data(resultKey);
        if (AiCompletionActionNodeV1.OUTPUT_COMPLETION.equals(resultKey)) {
            return result instanceof String text ? detail("Textauszug", excerpt(text, 160)) : "";
        }
        if (!(result instanceof Map<?, ?> fields) || fields.isEmpty()) return "";

        var values = fieldValues(fields).toList();
        var populated = values.stream()
                .filter(value -> value != null && !(value instanceof String text && text.isBlank()))
                .count();
        var count = populated + " von " + values.size();
        if (populated == 0) count += ". Die KI hat keine Werte ermittelt.";
        return detail("Ausgefüllte Ergebnisfelder", count);
    }

    @Nonnull
    private static Stream<Object> fieldValues(@Nonnull Map<?, ?> fields) {
        return fields.values().stream().flatMap(value ->
                value instanceof Map<?, ?> group ? fieldValues(group) : Stream.of(value));
    }

    @Nonnull
    static String summary(@Nonnull ProcessNodeExecutionSummaryContext<?> context, @Nonnull String subject, @Nonnull String resultKey) {
        var summary = new ExecutionSummaryMarkdown(context);
        var usage = summary.data(OUTPUT_USAGE) instanceof Map<?, ?> reported ? reported : Map.of();
        var request = summary.data(OUTPUT_REQUEST) instanceof Map<?, ?> snapshot ? snapshot : Map.of();
        var reason = summary.data(OUTPUT_FINISH_REASON);
        var model = summary.data(OUTPUT_RESPONSE_MODEL);
        // Historical tasks may also have stored incomplete or filtered replies.
        var regular = "stop".equals(reason) || reason == null;
        var text = subject + " wurde" + summary.completedAt() + " erstellt."
                + (regular ? resultSummary(summary, resultKey) : "")
                + (model instanceof String id && !id.isBlank()
                        ? detail("Verwendetes Modell", id)
                        : detail("Angefordertes Modell", request.get("model")))
                + (regular ? "" : detail("Abschlussgrund", finishLabel(reason)))
                + detail("Tokens insgesamt", usage.get("total_tokens"));
        if (AiRequestConfig.ALL.equals(request.get("contextMode"))) {
            text += detail("Zusätzliche Kontextdaten", "Alle Vorgangsdaten");
        }
        if (request.get("attachments") instanceof List<?> documents) {
            var links = new ArrayList<String>();
            for (var item : documents) {
                if (item instanceof Map<?, ?> file) links.add(ExecutionSummaryMarkdown.document(file.get("key"), file.get("name")));
            }
            text += ExecutionSummaryMarkdown.section("Verarbeitete Anlagen", String.join(", ", links));
        }
        return text + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }
}
