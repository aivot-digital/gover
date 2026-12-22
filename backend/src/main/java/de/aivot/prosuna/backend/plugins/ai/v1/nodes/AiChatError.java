package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTimeout;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

final class AiChatError {
    private AiChatError() {
    }

    @Nonnull
    static ProcessNodeExecutionException rejected(int status, @Nullable byte[] body, @Nonnull AiChatService.TokenBudget budget) {
        if (status == 408 || status == 504) {
            return new ProcessNodeExecutionExceptionTimeout(
                    "Der KI-Dienst meldet eine Zeitüberschreitung (HTTP %d). %s", status, timeoutAdvice(budget));
        }

        var message = switch (status) {
            case 301, 302, 303, 307, 308 -> "Der KI-Dienst hat auf eine andere Adresse verwiesen. Prosuna folgt der Weiterleitung nicht. Prüfen Sie die API-Basis-URL.";
            case 400, 422 -> invalidRequest(diagnostic(body), budget);
            case 401, 403 -> "Der KI-Dienst hat den Zugriff verweigert. Prüfen Sie den API-Schlüssel und den Zugriff auf das gewählte Modell.";
            case 404 -> "Der KI-Dienst hat die Schnittstelle oder das Modell nicht gefunden. Prüfen Sie die API-Basis-URL und die Modellkennung.";
            case 413 -> "Die Anfrage überschreitet die zulässige Datengröße des KI-Dienstes. Übermitteln Sie weniger Daten oder kleinere Anlagen.";
            case 429 -> "Der KI-Dienst hat ein Nutzungslimit gemeldet. Prüfen Sie das verfügbare Kontingent und die Anzahl der Anfragen pro Minute.";
            default -> status >= 500
                    ? "Beim KI-Dienst ist ein Fehler aufgetreten. Prüfen Sie die Verfügbarkeit des Dienstes."
                    : "Der KI-Dienst hat die Anfrage nicht abgeschlossen. Prüfen Sie die Anbindung, das Modell und die Eingaben.";
        };
        return new ProcessNodeExecutionExceptionIO("%s (HTTP %d)", message, status);
    }

    @Nonnull
    static String timeoutAdvice(@Nonnull AiChatService.TokenBudget budget) {
        var advice = reasoningAdvice(budget);
        return (advice.isEmpty() ? "Kürzen Sie die Anfrage oder wählen Sie ein schnelleres Modell." : "Kürzen Sie die Anfrage. " + advice)
                + " Eine Wiederholung kann zusätzliche Kosten verursachen.";
    }

    @Nonnull
    static String reasoningAdvice(@Nonnull AiChatService.TokenBudget budget) {
        if ("none".equals(budget.reasoningEffort())) return "";
        if (budget.model().efforts() == null) {
            return "Prüfen Sie, ob das Modell einen geringeren Denkaufwand unterstützt.";
        }
        var minimum = budget.model().automaticEffort();
        if (minimum == null || minimum.equals(budget.reasoningEffort())) return "";
        return "Wählen Sie unter „Erweiterte Optionen“ für „Denkaufwand“ die Einstellung „Automatisch (empfohlen)“"
                + ("none".equals(minimum) ? " oder „Aus“." : ".");
    }

    @Nonnull
    private static String invalidRequest(@Nonnull String error, @Nonnull AiChatService.TokenBudget budget) {
        if (error.contains("prompt too long") || error.contains("prompt is too long") || error.contains("input too long")
                || error.contains("input is too long") || error.contains("too many input tokens") || error.contains("input length exceed")) {
            return "Die Eingabe ist zu lang für das Kontextfenster des Modells. Kürzen Sie den Text unter „Aufgabe“ oder übermitteln Sie weniger Kontextdaten und Anlagen. Für die Antwort sind bis zu %s angefordert."
                    .formatted(AiChatResponse.tokens(budget.limit()));
        }
        if (error.contains("context length") || error.contains("context window") || error.contains("max model len")
                || error.contains("context size") || error.contains("context limit")) {
            return ("Das Kontextfenster des Modells reicht für die Eingabe und das Antwortlimit von %s nicht aus. "
                    + "Verringern Sie den Umfang der Eingabe oder das Antwortlimit. Alternativ können Sie ein Modell mit größerem Kontextfenster wählen.")
                    .formatted(AiChatResponse.tokens(budget.limit()));
        }
        if (error.contains("max tokens") && (error.contains("unsupported parameter") || error.contains("not supported")
                || error.contains("does not support") || error.contains("unrecognized request argument"))) {
            return "Der KI-Dienst unterstützt den Parameter „max_tokens“ für dieses Modell nicht. Wählen Sie ein Chatmodell, das diesen Parameter für das Antwortlimit unterstützt.";
        }
        if (error.contains("max tokens") || error.contains("max completion tokens") || error.contains("max output tokens")) {
            return "Der KI-Dienst hat das Antwortlimit von %s abgelehnt. Verringern Sie das Antwortlimit und prüfen Sie, wie viel Platz im Kontextfenster bleibt."
                    .formatted(AiChatResponse.tokens(budget.limit()));
        }
        if (budget.reasoningEffort() != null && (error.contains("reasoning effort") || error.contains("reasoning level"))) {
            return "Der KI-Dienst hat den gewählten Denkaufwand abgelehnt. Wählen Sie „Modellstandard“ oder eine vom Modell unterstützte Stufe.";
        }
        if (error.contains("response format") || error.contains("json schema")) {
            return "Der KI-Dienst hat das Ergebnisformat abgelehnt. Prüfen Sie die Ergebnisfelder und ob das Modell strukturierte Antworten mit JSON-Schema unterstützt.";
        }
        if (error.contains("image url") || error.contains("does not support image") || error.contains("multimodal input")) {
            return "Der KI-Dienst hat die Bilddaten abgelehnt. Prüfen Sie die Anlagen und ob das Modell Bilder verarbeiten kann.";
        }
        var message = "Der KI-Dienst hat die Anfrage abgelehnt. Prüfen Sie die Modellkennung und die Eingaben.";
        return budget.reasoningEffort() == null ? message : message + " Prüfen Sie auch den Denkaufwand oder wählen Sie „Modellstandard“.";
    }

    // Providers may echo credentials, the prompt or uploaded content. Use selected fields for classification only.
    @Nonnull
    private static String diagnostic(@Nullable byte[] body) {
        if (body == null || body.length == 0 || body.length > 64 * 1024) return "";
        var text = new String(body, StandardCharsets.UTF_8).strip();
        if (text.startsWith("<")) return "";
        if (text.startsWith("{") || text.startsWith("[")) {
            try {
                var response = JsonMapperFactory.getInstance().readTree(body);
                var fields = new StringBuilder();
                appendDiagnostic(fields, response);
                appendDiagnostic(fields, response.path("error"));
                var detail = response.path("detail");
                if (detail.isArray() && !detail.isEmpty()) appendDiagnostic(fields, detail.get(0));
                if (detail.isObject()) appendDiagnostic(fields, detail);
                text = fields.toString();
            } catch (JacksonException ignored) {
                return "";
            }
        }
        return text.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static void appendDiagnostic(@Nonnull StringBuilder fields, @Nonnull JsonNode error) {
        for (var key : List.of("code", "type", "param", "message", "error", "detail", "msg")) {
            var value = error.path(key);
            if (value.isString()) fields.append(value.stringValue()).append(' ');
        }
        if (error.path("loc").isArray()) {
            for (var part : error.path("loc")) {
                if (part.isString()) fields.append(part.stringValue()).append(' ');
            }
        }
    }
}
