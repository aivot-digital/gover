package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.lib.DiffItem;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.dtos.ProcessChangeHistoryDTO;
import de.aivot.prosuna.backend.process.entities.ProcessChangeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessModelSql;
import de.aivot.prosuna.backend.process.enums.ProcessChangeActorType;
import de.aivot.prosuna.backend.process.enums.ProcessChangeOperation;
import de.aivot.prosuna.backend.process.models.ProcessChangeContext;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider.PROCESS_DEFINITION_READ;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Runs the queries of the change history view on PostgreSQL. See {@link PostgresTestDatabase} for the configuration.
 */
class ProcessChangeHistoryServiceTest {
    private static PostgresTestDatabase database;
    private static LocalContainerEntityManagerFactoryBean factoryBean;
    private static TransactionTemplate readOnly;
    private static Connection connection;
    private static ProcessModelSql sql;

    private final PermissionService permissions = mock(PermissionService.class);
    private ProcessChangeHistoryService service;
    private int processId;
    private UUID created;
    private UUID nodeAdded;
    private UUID published;
    private UUID renamed;

    @BeforeAll
    static void setUpDatabase() throws SQLException {
        database = PostgresTestDatabase.create();
        database.migrate(null);
        factoryBean = database.entityManagerFactoryBean(ProcessChangeEntity.class);
        factoryBean.afterPropertiesSet();
        readOnly = new TransactionTemplate(new JpaTransactionManager(factoryBean.getObject()));
        readOnly.setReadOnly(true);
        connection = database.connect();
        connection.setAutoCommit(false);
        sql = new ProcessModelSql(connection);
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
    void setUp() throws SQLException {
        var staffMembers = List.of(user("user-1", "Erika Muster"), user("user-2", "Max Muster"));
        var users = mock(UserRepository.class);
        when(users.findAllById(any())).thenReturn(staffMembers);
        service = new ProcessChangeHistoryService(
                SharedEntityManagerCreator.createSharedEntityManager(factoryBean.getObject()), permissions, users);

        var departmentId = sql.createDepartment();
        connection.commit();

        created = UUID.randomUUID();
        processId = inChangeSet(created, "user-1", () -> {
            var id = sql.createProcess(departmentId);
            sql.createDraft(id, 1);
            return id;
        });
        nodeAdded = UUID.randomUUID();
        inChangeSet(nodeAdded, "user-2", () -> sql.createNode(processId, 1, "start"));
        // Publishing version 1 and drafting version 2 in one action touches both versions.
        published = UUID.randomUUID();
        inChangeSet(published, "user-1", () -> {
            sql.publish(processId, 1);
            sql.createDraft(processId, 2);
            return null;
        });
        // Settings of the process itself apply to every version.
        renamed = UUID.randomUUID();
        inChangeSet(renamed, "user-2", () -> {
            sql.execute("update processes set internal_title = 'Antrag Musterstadt (neu)' where id = " + processId);
            return null;
        });
    }

    @Test
    void listsTheChangeSetsOfAVersionNewestFirst() throws ResponseException {
        var page = read(() -> service.listChangeSets("user-1", processId, 1, PageRequest.of(0, 10)));

        assertEquals(List.of(renamed, published, nodeAdded, created),
                page.getContent().stream().map(ProcessChangeHistoryDTO.ChangeSet::changeSetId).toList());

        var publication = page.getContent().get(1);
        assertEquals(ProcessChangeActorType.USER, publication.actor().type());
        assertEquals("Erika Muster", publication.actor().name());
        assertEquals("PUT /api/process-versions/{id}/", publication.requestRoute());
        // The draft of version 2 from the same action belongs to the history of version 2.
        assertEquals(1, publication.changes().size());
        assertEquals("1", publication.changes().getFirst().entityKey());
        assertEquals(List.of("published", "status"), publication.changes().getFirst().changedColumns());

        var node = page.getContent().get(2).changes().getFirst();
        assertEquals("core.test", node.nodeDefinitionKey());
        assertEquals(1, node.nodeDefinitionVersion());
    }

    @Test
    void pagesTheChangeSets() throws ResponseException {
        var page = read(() -> service.listChangeSets("user-1", processId, 1, PageRequest.of(1, 3)));

        assertEquals(4, page.getTotalElements());
        assertEquals(List.of(created), page.getContent().stream().map(ProcessChangeHistoryDTO.ChangeSet::changeSetId).toList());
    }

    @Test
    void showsTheChangedFieldsOfAChangeSet() throws ResponseException, SQLException {
        var configured = UUID.randomUUID();
        inChangeSet(configured, "user-2", () -> {
            sql.execute("update process_nodes set configuration = '{\"subject\": \"Antrag\"}' where process_id = " + processId);
            return null;
        });

        var details = read(() -> service.getChangeSet("user-1", processId, 1, configured));

        assertEquals(1, details.size());
        assertEquals(ProcessChangeOperation.UPDATE, details.getFirst().change().operation());
        assertEquals(List.of(new DiffItem("configuration.subject", null, "Antrag")), details.getFirst().diff());

        var insertion = read(() -> service.getChangeSet("user-1", processId, 1, nodeAdded)).getFirst().diff();
        assertTrue(insertion.contains(new DiffItem("data_key", null, "start")), insertion.toString());
        // Bookkeeping and identifying columns are not shown.
        assertTrue(insertion.stream().noneMatch(item -> List.of("id", "lock_version", "updated").contains(item.field())));
    }

    @Test
    void rejectsAChangeSetOfAnotherVersion() {
        var error = assertThrows(ResponseException.class, () -> read(() -> service.getChangeSet("user-1", processId, 2, nodeAdded)));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
    }

    @Test
    void namesWhoChangedPublishedAndRevokedEachVersion() throws ResponseException, SQLException {
        inChangeSet(UUID.randomUUID(), "user-2", () -> {
            sql.publish(processId, 2);
            return null;
        });

        var actors = read(() -> service.listVersionActors("user-1", processId));

        assertEquals(List.of(1, 2), actors.stream().map(ProcessChangeHistoryDTO.VersionActors::processVersion).toList());
        var first = actors.getFirst();
        assertEquals("Erika Muster", first.published().name());
        // Publishing version 2 revoked version 1.
        assertEquals("Max Muster", first.revoked().name());
        assertEquals("Max Muster", first.lastChange().name());
        assertNull(actors.get(1).revoked());
    }

    @Test
    void findsWhoLastChangedTheReadableProcesses() throws ResponseException {
        when(permissions.hasSystemPermission("user-1", PROCESS_DEFINITION_READ)).thenReturn(false);
        when(permissions.getProcessesWithPermission("user-1", PROCESS_DEFINITION_READ)).thenReturn(List.of(processId));

        var latest = read(() -> service.findLatestChanges("user-1", List.of(processId, processId + 1000)));

        assertEquals(Map.of(processId, "Max Muster"), Map.of(processId, latest.get(processId).name()));
        assertEquals(1, latest.size());
    }

    @Test
    void findsTheLatestChangesOfAllProcessesWithTheSystemPermission() throws ResponseException {
        when(permissions.hasSystemPermission("user-1", PROCESS_DEFINITION_READ)).thenReturn(true);

        var latest = read(() -> service.findLatestChanges("user-1", List.of(processId)));

        assertEquals("Max Muster", latest.get(processId).name());
        verify(permissions, never()).getProcessesWithPermission(any(), any());
    }

    @Test
    void requiresThePermissionToReadTheProcess() throws ResponseException {
        doThrow(new ResponseException(HttpStatus.FORBIDDEN, "Keine Berechtigung"))
                .when(permissions).requireProcessPermission(eq("user-3"), anyInt(), eq(PROCESS_DEFINITION_READ));

        for (var call : List.<ServiceCall<?>>of(
                () -> service.listChangeSets("user-3", processId, 1, PageRequest.of(0, 10)),
                () -> service.getChangeSet("user-3", processId, 1, created),
                () -> service.listVersionActors("user-3", processId))) {
            var error = assertThrows(ResponseException.class, () -> read(call));
            assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        }
        verify(permissions, times(3)).requireProcessPermission("user-3", processId, PROCESS_DEFINITION_READ);
    }

    // region Helpers

    @FunctionalInterface
    private interface ServiceCall<T> {
        T run() throws ResponseException;
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run() throws SQLException;
    }

    private static <T> T read(ServiceCall<T> call) throws ResponseException {
        try {
            return readOnly.execute(status -> {
                try {
                    return call.run();
                } catch (ResponseException e) {
                    throw new IllegalStateException(e);
                }
            });
        } catch (IllegalStateException e) {
            if (e.getCause() instanceof ResponseException responseException) {
                throw responseException;
            }
            throw e;
        }
    }

    private static <T> T inChangeSet(UUID changeSetId, String userId, SqlWork<T> work) throws SQLException {
        new ProcessChangeContext(changeSetId, ProcessChangeActorType.USER, userId, "PUT /api/process-versions/{id}/")
                .applyTo(connection);
        var result = work.run();
        connection.commit();
        return result;
    }

    private static UserEntity user(String id, String fullName) {
        var user = mock(UserEntity.class);
        when(user.getId()).thenReturn(id);
        when(user.getFullName()).thenReturn(fullName);
        return user;
    }

    // endregion
}
