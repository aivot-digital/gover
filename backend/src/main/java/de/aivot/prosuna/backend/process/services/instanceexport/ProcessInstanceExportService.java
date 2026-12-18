package de.aivot.prosuna.backend.process.services.instanceexport;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class ProcessInstanceExportService {
    private final ExportDownloadTransactions downloads;
    private final ExportSource source;
    private final HistoryPdf pdf;
    private final ExportArchive archive;

    public ProcessInstanceExportService(@Nonnull ExportDownloadTransactions downloads, @Nonnull ExportSource source,
                                        @Nonnull HistoryPdf pdf, @Nonnull ExportArchive archive) {
        this.downloads = downloads;
        this.source = source;
        this.pdf = pdf;
        this.archive = archive;
    }

    public record TaskOption(long id, @Nonnull String name, @Nonnull Instant started) {}
    public record FileOption(@Nonnull UUID key, @Nonnull String name, @Nullable Long taskId) {}
    public record Options(@Nonnull List<TaskOption> tasks, @Nonnull List<FileOption> attachments) {}
    public record Result(@Nonnull String fileName, @Nonnull byte[] bytes, @Nonnull Instant exportedAt, int taskCount) {}

    @Nonnull
    public Options options(@Nonnull UserEntity actor, long instanceId) throws ResponseException {
        return downloads.options(actor, instanceId);
    }

    @Nonnull
    public Result download(@Nonnull UserEntity actor, long instanceId, @Nonnull ExportRequest request) throws ResponseException {
        var prepared = downloads.prepare(actor, instanceId, request);
        var result = render(prepared, null);
        downloads.recordExport(actor, prepared);
        return result;
    }

    /** The worker holds the instance lock. Derive the target exclusively from its execution context. */
    @Nonnull
    public Result forAction(@Nonnull ProcessNodeExecutionInitContext<?> context, @Nonnull ExportScope scope,
                            @Nullable String firstDataKey, @Nullable String fileName) throws ResponseException {
        var instance = context.getThisProcessInstance();
        var task = context.getThisTask();
        var input = source.load(instance, task.getId(), scope != ExportScope.Pdf);
        Long first = null;
        if (scope == ExportScope.Pdf && firstDataKey != null && !firstDataKey.isBlank()) {
            for (var candidate : input.visible().reversed()) {
                var node = input.nodes().get(candidate.getProcessNodeId());
                if (node != null && firstDataKey.equals(node.getDataKey())) {
                    first = candidate.getId();
                    break;
                }
            }
            if (first == null) throw ResponseException.badRequest("Das gewählte Startelement wurde in diesem Vorgang noch nicht ausgeführt. Prüfen Sie den Prozesspfad.");
        }
        var prepared = source.prepare(instance, input, new ExportRequest(scope, first, null, null), task.getId(), task.getStarted());
        return render(prepared, input.filter().text(fileName));
    }

    @Nonnull
    private Result render(@Nonnull ExportSource.Prepared prepared, @Nullable String fileName) throws ResponseException {
        var snapshot = prepared.snapshot();
        var info = snapshot.instance();
        var document = pdf.render(snapshot);
        var bytes = info.scope() == ExportScope.Pdf ? document : archive.create(prepared, document);
        return new Result(info.scope().fileName(info.caseNumber(), fileName), bytes, info.exportedAt(), snapshot.history().size());
    }
}
