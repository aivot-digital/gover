package de.aivot.prosuna.backend.process.services.instanceexport;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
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

import static de.aivot.prosuna.backend.process.services.instanceexport.ExportSnapshot.*;

@Component
class HistoryPdf {
    private static final Pattern DETAIL = Pattern.compile("(?m)^([^\\s>#`~*+\\-][^\\n]*)\\n:   ");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm:ss");
    private final PdfService pdf;
    private final ProsunaConfig config;

    HistoryPdf(@Nonnull PdfService pdf, @Nonnull ProsunaConfig config) {
        this.pdf = pdf;
        this.config = config;
    }

    private record Section(@Nonnull String title, @Nullable Long taskId, @Nullable String details,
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
                    <span>%s%s Uhr</span>
                    <span style="margin-left: 1em; min-width: 0; overflow-wrap: anywhere">Vorgangskennung %s</span>
                    <span style="margin-left: auto; white-space: nowrap">Seite <span class="pageNumber"></span> von <span class="totalPages"></span></span>
                </div>
                """.formatted(flags, date(info.exportedAt()), HtmlUtils.htmlEscape(info.caseNumber()));
        var status = switch (info.status()) {
            case Created -> "Erstellt";
            case Running -> "In Bearbeitung";
            case Paused -> "Pausiert";
            case Completed -> "Abgeschlossen";
            case Aborted -> "Abgebrochen";
            case Failed -> "Fehlgeschlagen";
        };
        var sections = new ArrayList<Section>();
        var instanceEvents = snapshot.events().stream().filter(e -> e.taskId() == null &&
                (e.manual() || e.historyRelevant() || e.level() == ProcessNodeExecutionLogLevel.Error)).toList();
        if (!instanceEvents.isEmpty()) {
            sections.add(new Section("Ereignisse des Vorgangs", null, null, null, instanceEvents));
        }
        var steps = snapshot.history();
        for (var step : steps) {
            var details = status(step.status()) + extra(step.statusOverride()) + " · Prozessversion " + step.processVersion()
                    + " · Beginn " + date(step.started()) + " · Ende " + date(step.finished())
                    + (step.deadline() == null ? "" : " · Frist " + date(step.deadline()));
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
                    "status", status + extra(info.statusOverride()),
                    "started", date(info.started()),
                    "finished", date(info.finished()),
                    "exported", date(info.exportedAt()) + " Uhr · " + ApplicationTimeZone.getZoneId().getId(),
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

    private static String extra(@Nullable String value) {
        return value == null || value.isBlank() ? "" : " · " + value;
    }

    private static String date(@Nullable Instant time) {
        return time == null ? "–" : DATE.format(time.atZone(ApplicationTimeZone.getZoneId()));
    }

    private static String status(ProcessTaskStatus status) {
        return switch (status) {
            case Running -> "Wird ausgeführt";
            case Paused -> "Pausiert";
            case AwaitingPayment -> "Zahlung ausstehend";
            case Completed -> "Abgeschlossen";
            case Aborted -> "Abgebrochen";
            case Failed -> "Fehlgeschlagen";
            case Restarted -> "Erneut ausgeführt";
            case InProgress -> "In Bearbeitung";
            case AwaitingStaff -> "Wartet auf Mitarbeiter:innen";
            case AwaitingCustomer -> "Wartet auf Beteiligte";
            case DeadlineExceeded -> "Frist überschritten";
        };
    }
}
