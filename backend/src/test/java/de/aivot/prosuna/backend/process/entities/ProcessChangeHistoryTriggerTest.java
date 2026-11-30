package de.aivot.prosuna.backend.process.entities;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.process.enums.ProcessChangeActorType;
import de.aivot.prosuna.backend.process.models.ProcessChangeContext;
import jakarta.annotation.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs the change history triggers of V1_5_0 on PostgreSQL. See {@link PostgresTestDatabase} for the configuration.
 */
class ProcessChangeHistoryTriggerTest {
    private static PostgresTestDatabase database;
    private static Connection connection;

    private int departmentId;

    @BeforeAll
    static void setUpDatabase() throws SQLException {
        database = PostgresTestDatabase.create();
        database.migrate(null);
        connection = database.connect();
        connection.setAutoCommit(false);
    }

    @AfterAll
    static void tearDownDatabase() throws SQLException {
        if (connection != null) {
            connection.close();
        }
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void setUp() throws SQLException {
        departmentId = inTransaction(null, () ->
                queryInt("insert into departments (name, created, updated) values ('Bauamt Musterstadt', now(), now()) returning id"));
    }

    @Test
    void recordsInsertsWithTheContextOfTheTransaction() throws SQLException {
        var context = userContext();

        var processId = inTransaction(context, () -> {
            var id = createProcess();
            createDraft(id, 1);
            createNode(id, 1, "start");
            return id;
        });

        var changes = changesOf(processId);
        assertEquals(List.of("PROCESS INSERT", "VERSION INSERT", "NODE INSERT"), summaries(changes));
        for (var change : changes) {
            assertEquals(context.changeSetId().toString(), change.changeSetId());
            assertEquals("USER", change.actorType());
            assertEquals("user-1", change.actorId());
            assertEquals("POST /api/processes/", change.requestRoute());
        }
        assertEquals("Antrag Musterstadt", queryString(
                "select row_data ->> 'internal_title' from process_changes where process_id = " + processId +
                        " and entity_type = 'PROCESS'"));
    }

    @Test
    void recordsOnlyChangesToTheModel() throws SQLException {
        var processId = inTransaction(userContext(), () -> {
            var id = createProcess();
            createDraft(id, 1);
            return id;
        });
        var nodeId = inTransaction(userContext(), () -> createNode(processId, 1, "start"));
        var before = changesOf(processId).size();

        // The timestamp trigger also updates the version; neither is a change to the model.
        inTransaction(userContext(), () -> execute("update process_nodes set updated = now() + interval '1 minute' where id = " + nodeId));
        assertEquals(before, changesOf(processId).size());

        var context = userContext();
        inTransaction(context, () -> execute("update process_nodes set configuration = '{\"subject\": \"Antrag\"}' where id = " + nodeId));

        var changes = changesOf(processId);
        assertEquals(before + 1, changes.size());
        var update = changes.getLast();
        assertEquals("NODE UPDATE", update.summary());
        assertEquals("[\"configuration\"]", update.changedColumns());
        assertEquals(context.changeSetId().toString(), update.changeSetId());
        assertEquals("Antrag", queryString(
                "select row_data -> 'configuration' ->> 'subject' from process_changes where id = " + update.id()));
    }

    @Test
    void recordsConnectionsDeletedWithTheirProcessElement() throws SQLException {
        var processId = inTransaction(userContext(), () -> {
            var id = createProcess();
            createDraft(id, 1);
            return id;
        });
        var nodeId = inTransaction(userContext(), () -> {
            var from = createNode(processId, 1, "start");
            var to = createNode(processId, 1, "end");
            execute("insert into process_edges (process_id, process_version, from_node_id, to_node_id, via_port) values (" +
                    processId + ", 1, " + from + ", " + to + ", 'default')");
            return from;
        });

        var context = userContext();
        inTransaction(context, () -> execute("delete from process_nodes where id = " + nodeId));

        var deletions = changesOf(processId).stream()
                .filter(change -> change.changeSetId().equals(context.changeSetId().toString()))
                .map(ProcessChange::summary)
                .sorted()
                .toList();
        assertEquals(List.of("EDGE DELETE", "NODE DELETE"), deletions);
    }

    @Test
    void recordsVersionsRevokedByPublishing() throws SQLException {
        var processId = inTransaction(userContext(), () -> {
            var id = createProcess();
            createDraft(id, 1);
            return id;
        });
        inTransaction(userContext(), () -> execute(publish(processId, 1)));
        inTransaction(userContext(), () -> createDraft(processId, 2));

        var context = userContext();
        inTransaction(context, () -> execute(publish(processId, 2)));

        var published = changesOf(processId).stream()
                .filter(change -> change.changeSetId().equals(context.changeSetId().toString()))
                .toList();
        assertEquals(2, published.size());
        assertTrue(published.stream().anyMatch(change -> change.entityKey().equals("2") &&
                change.changedColumns().equals("[\"published\", \"status\"]")));
        assertTrue(published.stream().anyMatch(change -> change.entityKey().equals("1") &&
                change.changedColumns().equals("[\"revoked\", \"status\"]")));
    }

    @Test
    void recordsTheContentOfADeletedDraft() throws SQLException {
        var processId = inTransaction(userContext(), () -> {
            var id = createProcess();
            createDraft(id, 1);
            var from = createNode(id, 1, "start");
            var to = createNode(id, 1, "end");
            execute("insert into process_edges (process_id, process_version, from_node_id, to_node_id, via_port) values (" +
                    id + ", 1, " + from + ", " + to + ", 'default')");
            execute("insert into process_test_configs (name, process_id, process_version, configs) values ('Standard-Test', " +
                    id + ", 1, '{}')");
            return id;
        });

        var context = userContext();
        inTransaction(context, () -> execute("delete from process_versions where process_id = " + processId));

        var deletions = changesOf(processId).stream()
                .filter(change -> change.changeSetId().equals(context.changeSetId().toString()))
                .map(ProcessChange::summary)
                .sorted()
                .toList();
        assertEquals(List.of("EDGE DELETE", "NODE DELETE", "NODE DELETE", "TEST_CONFIG DELETE", "VERSION DELETE"), deletions);
        assertEquals(1, queryInt("select count(*) from processes where id = " + processId));
    }

    @Test
    void groupsUnattributedWritesPerTransaction() throws SQLException {
        var processId = inTransaction(null, () -> {
            var id = createProcess();
            createDraft(id, 1);
            return id;
        });
        inTransaction(null, () -> createNode(processId, 1, "start"));

        var changes = changesOf(processId);
        assertEquals(3, changes.size());
        assertTrue(changes.stream().allMatch(change -> change.actorType().equals("UNATTRIBUTED") && change.actorId() == null));
        assertEquals(changes.get(0).changeSetId(), changes.get(1).changeSetId());
        assertNotEquals(changes.get(1).changeSetId(), changes.get(2).changeSetId());
    }

    @Test
    void rejectsChangesToTheHistory() throws SQLException {
        var processId = inTransaction(userContext(), this::createProcess);

        assertRejected("update process_changes set actor_id = 'someone-else' where process_id = " + processId);
        assertRejected("delete from process_changes where process_id = " + processId);
        assertRejected("truncate process_changes");
        assertEquals(1, changesOf(processId).size());
    }

    @Test
    void deletingAProcessDeletesOnlyItsHistory() throws SQLException {
        var deletedProcessId = inTransaction(userContext(), () -> {
            var id = createProcess();
            createDraft(id, 1);
            createNode(id, 1, "start");
            return id;
        });
        var keptProcessId = inTransaction(userContext(), () -> {
            var id = createProcess();
            createDraft(id, 1);
            return id;
        });

        inTransaction(userContext(), () -> execute("delete from processes where id = " + deletedProcessId));

        assertEquals(0, changesOf(deletedProcessId).size());
        assertEquals(2, changesOf(keptProcessId).size());
    }

    // region Helpers

    private record ProcessChange(long id, String changeSetId, String entityType, String entityKey, String operation,
                                 String changedColumns, String actorType, String actorId, String requestRoute) {
        String summary() {
            return entityType + " " + operation;
        }
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run() throws SQLException;
    }

    @FunctionalInterface
    private interface SqlStatement {
        void run() throws SQLException;
    }

    private static ProcessChangeContext userContext() {
        return new ProcessChangeContext(UUID.randomUUID(), ProcessChangeActorType.USER, "user-1", "POST /api/processes/");
    }

    private static <T> T inTransaction(@Nullable ProcessChangeContext context, SqlWork<T> work) throws SQLException {
        try {
            if (context != null) {
                context.applyTo(connection);
            }
            var result = work.run();
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException e) {
            connection.rollback();
            throw e;
        }
    }

    private static void inTransaction(@Nullable ProcessChangeContext context, SqlStatement statement) throws SQLException {
        inTransaction(context, () -> {
            statement.run();
            return null;
        });
    }

    private int createProcess() throws SQLException {
        return queryInt("insert into processes (internal_title, department_id, access_key, slug) values ('Antrag Musterstadt', " +
                departmentId + ", gen_random_uuid(), 'antrag-" + UUID.randomUUID() + "') returning id");
    }

    private static void createDraft(int processId, int version) throws SQLException {
        execute("insert into process_versions (process_id, process_version, status, public_title) values (" +
                processId + ", " + version + ", 0, 'Antrag')");
    }

    private static int createNode(int processId, int version, String dataKey) throws SQLException {
        return queryInt("insert into process_nodes (process_id, process_version, data_key, process_node_definition_key, " +
                "process_node_definition_version) values (" + processId + ", " + version + ", '" + dataKey +
                "', 'core.test', 1) returning id");
    }

    private static String publish(int processId, int version) {
        return "update process_versions set status = 1 where process_id = " + processId + " and process_version = " + version;
    }

    private static void assertRejected(String sql) throws SQLException {
        var exception = assertThrows(SQLException.class, () -> execute(sql));
        assertTrue(exception.getMessage().contains("cannot be modified"), exception.getMessage());
        connection.rollback();
    }

    private static List<ProcessChange> changesOf(int processId) throws SQLException {
        var changes = new ArrayList<ProcessChange>();
        try (var statement = connection.prepareStatement("""
                select id, change_set_id, entity_type, entity_key, operation, changed_columns::text, actor_type, actor_id,
                       request_route
                from process_changes
                where process_id = ?
                order by id
                """)) {
            statement.setInt(1, processId);
            try (var result = statement.executeQuery()) {
                while (result.next()) {
                    changes.add(new ProcessChange(result.getLong(1), result.getString(2), result.getString(3),
                            result.getString(4), result.getString(5), result.getString(6), result.getString(7),
                            result.getString(8), result.getString(9)));
                }
            }
        }
        connection.commit();
        return changes;
    }

    private static List<String> summaries(List<ProcessChange> changes) {
        return changes.stream().map(ProcessChange::summary).toList();
    }

    private static void execute(String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static int queryInt(String sql) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            result.next();
            return result.getInt(1);
        }
    }

    private static String queryString(String sql) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            result.next();
            return result.getString(1);
        }
    }

    // endregion
}
