package de.aivot.prosuna.backend.process.services.instanceexport;

import de.aivot.prosuna.backend.audit.enums.AuditAction;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.*;

@Service
public class ProcessInstanceExportService {
    private final ProcessInstanceRepository instances;
    private final PermissionService permissions;
    private final ExportSource source;
    private final HistoryPdf pdf;
    private final ExportArchive archive;
    private final ScopedAuditService audit;

    public ProcessInstanceExportService(@Nonnull ProcessInstanceRepository instances, @Nonnull PermissionService permissions,
                                        @Nonnull ExportSource source, @Nonnull HistoryPdf pdf, @Nonnull ExportArchive archive,
                                        @Nonnull AuditService audit) {
        this.instances = instances;
        this.permissions = permissions;
        this.source = source;
        this.pdf = pdf;
        this.archive = archive;
        this.audit = audit.createScopedAuditService(ProcessInstanceExportService.class, "Vorgänge");
    }

    public record TaskOption(long id, @Nonnull String name, @Nonnull Instant started) {}
    public record FileOption(@Nonnull UUID key, @Nonnull String name, @Nullable Long taskId) {}
    public record Options(@Nonnull List<TaskOption> tasks, @Nonnull List<FileOption> attachments) {}
    public record Result(@Nonnull String fileName, @Nonnull byte[] bytes, @Nonnull Instant exportedAt, int taskCount) {}

    @Nonnull
    @Transactional(readOnly = true)
    public Options options(@Nonnull UserEntity actor, long instanceId) throws ResponseException {
        var instance = requireAccess(actor, instanceId);
        var input = source.load(instance, null, true);
        return new Options(input.visible().stream().map(t -> new TaskOption(t.getId(), source.taskName(input, t), t.getStarted())).toList(),
                input.attachments().stream().filter(a -> !input.previousPackages().contains(a.getKey()))
                        .map(a -> new FileOption(a.getKey(), input.filter().text(a.getFileName()), a.getProcessInstanceTaskId())).toList());
    }

    @Nonnull
    private ProcessInstanceEntity requireAccess(@Nonnull UserEntity actor, long instanceId) throws ResponseException {
        permissions.requireProcessInstancePermission(actor.getId(), instanceId, PROCESS_INSTANCE_READ);
        permissions.requireProcessInstancePermission(actor.getId(), instanceId, PROCESS_INSTANCE_EXPORT);
        return instances.findById(instanceId).orElseThrow(ResponseException::notFound);
    }

    // Keep all history and event pages on the same database snapshot while the instance can still advance.
    @Nonnull
    @Transactional(isolation = Isolation.REPEATABLE_READ, rollbackFor = ResponseException.class)
    public Result download(@Nonnull UserEntity actor, long instanceId, @Nonnull ExportRequest request) throws ResponseException {
        var instance = requireAccess(actor, instanceId);
        request.validate();
        var now = Instant.now();
        var input = source.load(instance, null, request.scope() != ExportScope.Pdf);
        var snapshot = source.snapshot(instance, input, request, null, now);
        var result = render(input, snapshot, null);
        audit.create().withUser(actor).withAuditAction(AuditAction.Export, ProcessInstanceEntity.class, instanceId, "id",
                        Map.of("scope", request.scope(), "excerpt", snapshot.instance().excerpt(), "taskCount", result.taskCount(),
                                "attachmentCount", snapshot.attachments().stream().filter(a -> a.path() != null).count()))
                .withMessage("Der Export „%s“ für Vorgang %d wurde erstellt.".formatted(request.scope().label, instanceId))
                .logRequired();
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
        var snapshot = source.snapshot(instance, input, new ExportRequest(scope, first, null, null), task.getId(), task.getStarted());
        return render(input, snapshot, fileName);
    }

    @Nonnull
    private Result render(ExportSource.Source input, ExportSnapshot snapshot, @Nullable String fileName) throws ResponseException {
        var info = snapshot.instance();
        var document = pdf.render(snapshot);
        var bytes = info.scope() == ExportScope.Pdf ? document : archive.create(snapshot, document, input.attachments());
        return new Result(info.scope().fileName(info.caseNumber(), input.filter().text(fileName)), bytes, info.exportedAt(), snapshot.history().size());
    }
}
