package de.aivot.prosuna.backend.process.services.instanceexport;

import de.aivot.prosuna.backend.audit.enums.AuditAction;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import jakarta.annotation.Nonnull;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.*;
import static de.aivot.prosuna.backend.process.services.instanceexport.ProcessInstanceExportService.*;

/** Separate Spring bean so the read transaction ends before rendering and the audit commits before delivery. */
@Service
class ExportDownloadTransactions {
    private final ProcessInstanceRepository instances;
    private final PermissionService permissions;
    private final ExportSource source;
    private final ScopedAuditService audit;

    ExportDownloadTransactions(@Nonnull ProcessInstanceRepository instances, @Nonnull PermissionService permissions,
                               @Nonnull ExportSource source, @Nonnull AuditService audit) {
        this.instances = instances;
        this.permissions = permissions;
        this.source = source;
        this.audit = audit.createScopedAuditService(ProcessInstanceExportService.class, "Vorgänge");
    }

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

    // All history and event pages must describe the same state even while the instance advances.
    @Nonnull
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportSource.Prepared prepare(@Nonnull UserEntity actor, long instanceId, @Nonnull ExportRequest request) throws ResponseException {
        var instance = requireAccess(actor, instanceId);
        request.validate();
        var now = Instant.now();
        var input = source.load(instance, null, request.scope() != ExportScope.Pdf);
        return source.prepare(instance, input, request, null, now);
    }

    @Transactional(rollbackFor = ResponseException.class)
    public void recordExport(@Nonnull UserEntity actor, @Nonnull ExportSource.Prepared prepared) throws ResponseException {
        var snapshot = prepared.snapshot();
        var info = snapshot.instance();
        audit.create().withUser(actor).withAuditAction(AuditAction.Export, ProcessInstanceEntity.class, info.id(), "id",
                        Map.of("scope", info.scope(), "excerpt", info.excerpt(), "taskCount", snapshot.history().size(),
                                "attachmentCount", (long) prepared.files().size()))
                .withMessage("Der Export „%s“ für Vorgang %d wurde erstellt.".formatted(info.scope().label, info.id()))
                .logRequired();
    }
}
