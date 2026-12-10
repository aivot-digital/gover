package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.audit.enums.AuditAction;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

/**
 * Restores a process version to the state after a change set of its change history (Änderungsverlauf). The database
 * function {@code fun_restore_process_version} (V1_5_2) does the restore; the history records it as a new change set.
 */
@Service
public class ProcessVersionRestoreService {
    private final EntityManager entityManager;
    private final PermissionService permissionService;
    private final ProcessService processService;
    private final ProcessVersionService processVersionService;
    private final ProcessVersionDraftGuard processVersionDraftGuard;
    private final ProcessNodeService processNodeService;
    private final ScopedAuditService auditService;

    public ProcessVersionRestoreService(EntityManager entityManager,
                                        PermissionService permissionService,
                                        ProcessService processService,
                                        ProcessVersionService processVersionService,
                                        ProcessVersionDraftGuard processVersionDraftGuard,
                                        ProcessNodeService processNodeService,
                                        AuditService auditService) {
        this.entityManager = entityManager;
        this.permissionService = permissionService;
        this.processService = processService;
        this.processVersionService = processVersionService;
        this.processVersionDraftGuard = processVersionDraftGuard;
        this.processNodeService = processNodeService;
        this.auditService = auditService.createScopedAuditService(ProcessVersionRestoreService.class, "Prozesse");
    }

    /**
     * Restores a draft in place. For a published or revoked version, a new draft receives the earlier state and the
     * version itself stays unchanged. Returns the version that holds the restored state.
     */
    @Nonnull
    @Transactional(rollbackFor = ResponseException.class)
    public ProcessVersionEntity restore(@Nonnull UserEntity execUser,
                                        @Nonnull Integer processId,
                                        @Nonnull Integer processVersion,
                                        @Nonnull UUID changeSetId) throws ResponseException {
        permissionService.requireProcessPermission(execUser.getId(), processId, ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE);

        var version = processVersionService
                .retrieve(ProcessVersionEntityId.of(processId, processVersion))
                .orElseThrow(ResponseException::notFound);
        if (version.getStatus() == ProcessVersionStatus.Drafted) {
            // Like adding or removing process elements, which a test session does not allow either.
            processVersionDraftGuard.requireStructureEditable(processId, processVersion);
        }

        int restoredVersion;
        try {
            restoredVersion = ((Number) entityManager
                    .createNativeQuery("select fun_restore_process_version(:processId, :processVersion, cast(:changeSetId as uuid))")
                    .setParameter("processId", processId)
                    .setParameter("processVersion", processVersion)
                    .setParameter("changeSetId", changeSetId.toString())
                    .getSingleResult()).intValue();
        } catch (RuntimeException e) {
            var expected = translate(e);
            if (expected != null) {
                throw expected;
            }
            throw e;
        }

        // The restore changed rows behind the persistence context.
        entityManager.clear();

        var process = processService
                .retrieve(processId)
                .orElseThrow(ResponseException::notFound);
        var restored = processVersionService
                .retrieve(ProcessVersionEntityId.of(processId, restoredVersion))
                .orElseThrow(ResponseException::notFound);
        processNodeService.refreshSavedWithErrors(process, restored);

        var inPlace = restoredVersion == processVersion;
        auditService.create()
                .withUser(execUser)
                .withAuditAction(inPlace ? AuditAction.Update : AuditAction.Create, ProcessVersionEntity.class,
                        restored.getProcessVersion(),
                        "processVersion",
                        Map.of(
                                "processId", processId,
                                "processVersion", restored.getProcessVersion(),
                                "restoredFromProcessVersion", processVersion,
                                "restoredFromChangeSetId", changeSetId.toString()
                        ))
                .withMessage(inPlace ?
                                "Die Prozessversion %s für den Prozess %s wurde von der Mitarbeiter:in %s auf einen früheren Stand zurückgesetzt." :
                                "Die Prozessversion %s für den Prozess %s wurde von der Mitarbeiter:in %s als Entwurf aus einem früheren Stand der Prozessversion %s angelegt.",
                        StringUtils.quote(String.valueOf(restored.getProcessVersion())),
                        StringUtils.quote(String.valueOf(processId)),
                        StringUtils.quote(execUser.getFullName()),
                        StringUtils.quote(String.valueOf(processVersion))
                )
                .logRequired();

        return restored;
    }

    /**
     * Turns the expected failures of the restore into API errors; other failures stay unexpected.
     */
    @Nullable
    private static ResponseException translate(@Nonnull RuntimeException exception) {
        var sqlState = sqlState(exception);
        if (sqlState == null) {
            return null;
        }
        return switch (sqlState) {
            case "PC001" -> ResponseException.notFound("Die Änderung gehört nicht zu dieser Prozessversion.");
            case "PC002" -> ResponseException.conflict("Zu diesem Zeitpunkt gab es diese Prozessversion noch nicht. Wählen Sie eine spätere Änderung.");
            case "PC003" -> ResponseException.conflict("Es existiert bereits ein Entwurf für diesen Prozess. Bitte veröffentlichen oder löschen Sie den bestehenden Entwurf, bevor Sie einen neuen erstellen.");
            // A unique key of the earlier state is taken by another process element or connection meanwhile.
            case "23505" -> ResponseException.conflict("Der frühere Stand kann nicht wiederhergestellt werden, weil Datenschlüssel oder Ausgänge von Prozesselementen inzwischen anders vergeben sind.");
            default -> null;
        };
    }

    @Nullable
    private static String sqlState(@Nonnull Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException && sqlException.getSQLState() != null) {
                return sqlException.getSQLState();
            }
        }
        return null;
    }
}
