package de.aivot.prosuna.backend.process.services.instanceexport;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.services.TemplateLoaderService;
import de.aivot.prosuna.backend.utils.ApplicationTimeZone;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;
import org.thymeleaf.exceptions.TemplateEngineException;
import org.thymeleaf.templatemode.TemplateMode;

import java.io.IOException;
import java.net.URISyntaxException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.process.services.instanceexport.ExportSnapshot.*;

@Component
class HistoryPdf {
    private static final Pattern DETAIL = Pattern.compile("(?m)^([^\\s>#`~*+\\-][^\\n]*)\\n:   ");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm:ss 'Uhr'");
    private final PdfService pdf;
    private final ProsunaConfig config;

    HistoryPdf(@Nonnull PdfService pdf, @Nonnull ProsunaConfig config) {
        this.pdf = pdf;
        this.config = config;
    }

    private record Section(@Nonnull String title, @Nullable Long taskId, @Nonnull List<String> details,
                           @Nullable String summaryHtml, @Nonnull List<Event> events) {}

    @Nonnull
    byte[] render(@Nonnull ExportSnapshot snapshot) throws ResponseException {
        var info = snapshot.instance();
        var flags = (info.test() ? "Testvorgang · " : "") + (info.excerpt() ? "Ausschnitt · " : "");
        var header = """
                <div style="width: 100%%; padding: 0 18px; font-size: 10px; color: #626262; overflow-wrap: anywhere">
                    Vorgangsverlauf · %s
                </div>
                """.formatted(HtmlUtils.htmlEscape(info.process()));
        var footer = """
                <div style="width: 100%%; display: flex; align-items: flex-end; padding: 0 18px; font-size: 10px; color: #626262">
                    <span>%s%s</span>
                    <span style="margin-left: 1em; min-width: 0; overflow-wrap: anywhere">Vorgangskennung: %s</span>
                    <span style="margin-left: auto; white-space: nowrap">Seite <span class="pageNumber"></span> von <span class="totalPages"></span></span>
                </div>
                """.formatted(flags, date(info.exportedAt()), HtmlUtils.htmlEscape(info.caseNumber()));
        var status = switch (info.status()) {
            case Created -> "Erstellt";
            case Running -> "Gestartet";
            case Paused -> "Pausiert";
            case Locked -> "Gesperrt";
            case Completed -> "Abgeschlossen";
            case Aborted -> "Manuell beendet";
            case Failed -> "Fehlgeschlagen";
        };
        var sections = new ArrayList<Section>();
        // A restarted task without a replacement is not listed, but its notices and manual interventions must not get lost.
        var taskEventIds = snapshot.history().stream().flatMap(step -> step.events().stream()).map(Event::id).collect(Collectors.toSet());
        var instanceEvents = snapshot.events().stream().filter(e -> e.taskId() == null
                ? e.manual() || e.historyRelevant() || e.level() == ProcessNodeExecutionLogLevel.Error
                : (e.manual() || e.executionNotice()) && !taskEventIds.contains(e.id())).toList();
        if (!instanceEvents.isEmpty()) {
            sections.add(new Section("Ereignisse des Vorgangs", null, List.of(), null, instanceEvents));
        }
        var steps = snapshot.history();
        for (var step : steps) {
            var details = new ArrayList<String>();
            details.add("Status: " + displayStatus(status(step.status()), step.statusOverride()));
            details.add("Beginn: " + date(step.started()));
            details.add("Ende: " + end(step.finished(), step.status().isTerminal()));
            if (step.deadline() != null) details.add("Frist: " + date(step.deadline()));
            details.add("Prozessversion: " + step.processVersion());
            sections.add(new Section(step.number() + ". " + step.name(), step.taskId(), details,
                    summaryHtml(step.summary()), step.events()));
        }
        var range = "Bisheriger Verlauf mit " + steps.size() + (steps.size() == 1 ? " Aufgabe" : " Aufgaben");
        if (info.excerpt()) {
            range = steps.size() == 1
                    ? "Ausschnitt aus dem Vorgangsverlauf (Aufgabe " + steps.getFirst().number() + ")"
                    : "Ausschnitt aus dem Vorgangsverlauf (Aufgaben " + steps.getFirst().number() + " bis " + steps.getLast().number() + ")";
        }
        try {
            var content = new TemplateLoaderService().processTemplate("process-instance-history.html", Map.of(
                    "base", Map.of("config", config),
                    "info", info,
                    "status", displayStatus(status, info.statusOverride()),
                    "started", date(info.started()),
                    "finished", end(info.finished(), info.status() == ProcessInstanceStatus.Completed
                            || info.status() == ProcessInstanceStatus.Aborted),
                    "exported", date(info.exportedAt()),
                    "timezone", ApplicationTimeZone.getZoneIdValue(),
                    "range", range,
                    "sections", sections
            ), TemplateMode.HTML);
            return pdf.generatePdfFromHtml(content, header, footer);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ResponseException.internalServerError("Die Erstellung des Verlaufsprotokolls wurde unterbrochen.");
        } catch (IOException | URISyntaxException | TemplateEngineException e) {
            throw ResponseException.internalServerErrorWithDetails(e, "Das Verlaufsprotokoll konnte nicht als PDF erstellt werden.", null);
        }
    }

    /** ExecutionSummaryMarkdown encodes labeled values as definition lists, outside CommonMark's syntax. */
    @Nullable
    private static String summaryHtml(@Nullable String summary) {
        if (summary == null || summary.isBlank()) return null;
        var out = new StringBuilder();
        var terms = DETAIL.matcher(summary);
        int start = 0;
        boolean definition = false;
        while (terms.find()) {
            if (terms.start() > 0 && !summary.startsWith("\n\n", terms.start() - 2)) continue;
            var content = summary.substring(start, terms.start());
            if (definition) content = content.replace("\n    ", "\n");
            out.append(MarkdownRenderer.renderHtml(content));
            if (definition) out.append("</dd>");
            else out.append("<dl>");
            out.append("<dt>").append(MarkdownRenderer.renderHtml(terms.group(1))).append("</dt><dd>");
            definition = true;
            start = terms.end();
        }
        var tail = summary.substring(start);
        out.append(MarkdownRenderer.renderHtml(definition ? tail.replace("\n    ", "\n") : tail));
        if (definition) out.append("</dd></dl>");
        return out.toString();
    }

    @Nonnull
    private static String displayStatus(@Nonnull String system, @Nullable String override) {
        if (override == null || override.isBlank() || system.equals(override.strip())) return system;
        return override.strip() + " (Systemstatus: " + system + ")";
    }

    @Nonnull
    private static String end(@Nullable Instant time, boolean finished) {
        if (time != null) return date(time);
        return finished ? "Nicht dokumentiert" : "Noch nicht beendet";
    }

    @Nonnull
    private static String date(@Nonnull Instant time) {
        return DATE.format(time.atZone(ApplicationTimeZone.getZoneId()));
    }

    private static String status(ProcessTaskStatus status) {
        return switch (status) {
            case Running -> "Gestartet";
            case Paused -> "Pausiert";
            case AwaitingPayment -> "Wartet auf Zahlungsbestätigung";
            case Completed -> "Abgeschlossen";
            case Aborted -> "Abgebrochen";
            case Failed -> "Fehlgeschlagen";
            case Restarted -> "Neu gestartet";
            case InProgress -> "In Bearbeitung";
            case AwaitingStaff -> "Wartet auf Bearbeitung";
            case AwaitingCustomer -> "Wartet auf Rückmeldung";
            case DeadlineExceeded -> "Frist überschritten";
            case Executing -> "Wird ausgeführt";
        };
    }
}
