package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessChangeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessModelSql;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.ProcessChangeActorType;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.models.ProcessChangeContext;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

import static de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Restores process versions through the service on PostgreSQL, with the surrounding services mocked. See
 * {@link PostgresTestDatabase} for the configuration.
 */
class ProcessVersionRestoreServiceTest {
    private static PostgresTestDatabase database;
    private static LocalContainerEntityManagerFactoryBean factoryBean;
    private static TransactionTemplate transaction;
    private static Connection connection;
    private static ProcessModelSql sql;
    private static int departmentId;

    private final PermissionService permissions = mock(PermissionService.class);
    private final ProcessVersionService versions = mock(ProcessVersionService.class);
    private final ProcessVersionDraftGuard draftGuard = mock(ProcessVersionDraftGuard.class);
    private final ProcessNodeService nodes = mock(ProcessNodeService.class);
    private final ScopedAuditService audit = mock(ScopedAuditService.class);
    private final UserEntity staffMember = mock(UserEntity.class);
    private ProcessVersionRestoreService service;
    private int processId;
    private UUID drafted;
    private UUID nodeAdded;

    @BeforeAll
    static void setUpDatabase() throws SQLException {
        database = PostgresTestDatabase.create();
        database.migrate(null);
        factoryBean = database.entityManagerFactoryBean(ProcessChangeEntity.class);
        factoryBean.afterPropertiesSet();
        transaction = new TransactionTemplate(new JpaTransactionManager(factoryBean.getObject()));
        connection = database.connect();
        connection.setAutoCommit(false);
        sql = new ProcessModelSql(connection);
        departmentId = sql.createDepartment();
        connection.commit();
    }

    @AfterAll
    static void tearDownDatabase() throws SQLException {
        if (connection != null) {
            connection.close();
        }
        if (factoryBean != null) {
            factoryBean.destroy();
        }
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void setUp() throws SQLException, ResponseException {
        when(staffMember.getId()).thenReturn("user-1");
        when(staffMember.getFullName()).thenReturn("Erika Muster");
        var auditService = mock(AuditService.class);
        when(auditService.createScopedAuditService(ProcessVersionRestoreService.class, "Prozesse")).thenReturn(audit);
        when(audit.create()).thenAnswer(invocation -> AuditLogPayload.create(audit));
        var processes = mock(ProcessService.class);
        when(processes.retrieve(any(Integer.class))).thenAnswer(invocation -> Optional.of(new ProcessEntity().setId(invocation.getArgument(0))));
        service = new ProcessVersionRestoreService(
                SharedEntityManagerCreator.createSharedEntityManager(factoryBean.getObject()), permissions, processes,
                versions, draftGuard, nodes, auditService);

        drafted = UUID.randomUUID();
        processId = inChangeSet(drafted, () -> {
            var id = sql.createProcess(departmentId);
            sql.createDraft(id, 1);
            return id;
        });
        nodeAdded = UUID.randomUUID();
        inChangeSet(nodeAdded, () -> sql.createNode(processId, 1, "later"));
    }

    @Test
    void restoresADraftAndRecordsIt() throws ResponseException, SQLException {
        var draft = version(1, ProcessVersionStatus.Drafted);

        var restored = restore(1);

        assertSame(draft, restored);
        assertEquals(0, sql.queryInt("select count(*) from process_nodes where process_id = " + processId));
        verify(draftGuard).requireStructureEditable(processId, 1);
        verify(nodes).refreshSavedWithErrors(any(ProcessEntity.class), eq(draft));
        var payload = ArgumentCaptor.forClass(AuditLogPayload.class);
        verify(audit).addRequiredAuditEntry(payload.capture());
        assertEquals("Die Prozessversion „1“ für den Prozess „" + processId +
                "“ wurde von der Mitarbeiter:in „Erika Muster“ auf einen früheren Stand zurückgesetzt.", payload.getValue().getMessage());
    }

    @Test
    void createsANewDraftForAPublishedVersion() throws ResponseException, SQLException {
        inChangeSet(UUID.randomUUID(), () -> {
            sql.publish(processId, 1);
            return null;
        });
        version(1, ProcessVersionStatus.Published);
        var newDraft = version(2, ProcessVersionStatus.Drafted);

        assertSame(newDraft, restore(1));

        verifyNoInteractions(draftGuard);
        var payload = ArgumentCaptor.forClass(AuditLogPayload.class);
        verify(audit).addRequiredAuditEntry(payload.capture());
        assertTrue(payload.getValue().getMessage().contains("als Entwurf aus einem früheren Stand der Prozessversion „1“ angelegt"));
    }

    @Test
    void requiresThePermissionToUpdateTheProcess() throws ResponseException, SQLException {
        doThrow(new ResponseException(HttpStatus.FORBIDDEN, "Keine Berechtigung"))
                .when(permissions).requireProcessPermission("user-1", processId, PROCESS_DEFINITION_UPDATE);

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseException.class, () -> restore(1)).getStatus());
        assertEquals(1, sql.queryInt("select count(*) from process_nodes where process_id = " + processId));
        verifyNoInteractions(audit);
    }

    @Test
    void keepsDraftsInTestModeUnchanged() throws ResponseException, SQLException {
        version(1, ProcessVersionStatus.Drafted);
        doThrow(ResponseException.conflict("Im Testmodus …")).when(draftGuard).requireStructureEditable(processId, 1);

        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> restore(1)).getStatus());
        assertEquals(1, sql.queryInt("select count(*) from process_nodes where process_id = " + processId));
    }

    @Test
    void reportsExpectedFailuresAsApiErrors() throws ResponseException, SQLException {
        inChangeSet(UUID.randomUUID(), () -> {
            sql.publish(processId, 1);
            sql.createDraft(processId, 2);
            return null;
        });
        version(1, ProcessVersionStatus.Published);
        version(2, ProcessVersionStatus.Drafted);

        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> restore(1)).getStatus());
        // Version 2 did not exist yet when the process was created.
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> restore(2, drafted)).getStatus());
        // The change set belongs to version 1 only.
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseException.class, () -> restore(2, nodeAdded)).getStatus());
        verifyNoInteractions(audit);
    }

    // region Helpers

    private static final class WrappedResponseException extends RuntimeException {
        private WrappedResponseException(ResponseException cause) {
            super(cause);
        }
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run() throws SQLException;
    }

    private ProcessVersionEntity version(int processVersion, ProcessVersionStatus status) throws ResponseException {
        var version = new ProcessVersionEntity().setProcessId(processId).setProcessVersion(processVersion).setStatus(status);
        when(versions.retrieve(ProcessVersionEntityId.of(processId, processVersion))).thenReturn(Optional.of(version));
        return version;
    }

    private ProcessVersionEntity restore(int processVersion) throws ResponseException {
        return restore(processVersion, drafted);
    }

    private ProcessVersionEntity restore(int processVersion, UUID changeSetId) throws ResponseException {
        try {
            return transaction.execute(status -> {
                try {
                    return service.restore(staffMember, processId, processVersion, changeSetId);
                } catch (ResponseException e) {
                    throw new WrappedResponseException(e);
                }
            });
        } catch (WrappedResponseException e) {
            throw (ResponseException) e.getCause();
        }
    }

    private static <T> T inChangeSet(UUID changeSetId, SqlWork<T> work) throws SQLException {
        new ProcessChangeContext(changeSetId, ProcessChangeActorType.USER, "user-1", null).applyTo(connection);
        var result = work.run();
        connection.commit();
        return result;
    }

    // endregion
}
