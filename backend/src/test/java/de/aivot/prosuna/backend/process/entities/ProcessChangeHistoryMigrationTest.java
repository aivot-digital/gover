package de.aivot.prosuna.backend.process.entities;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs the V1_5_0 migration on a database with existing processes. See {@link PostgresTestDatabase} for the
 * configuration.
 */
class ProcessChangeHistoryMigrationTest {
    @Test
    void recordsTheExistingStateOfEveryProcess() throws SQLException {
        try (var database = PostgresTestDatabase.create()) {
            database.migrate("1.3.0");

            int firstProcessId;
            int secondProcessId;
            try (var connection = database.connect()) {
                var departmentId = createDepartment(connection);
                firstProcessId = createProcessWithContent(connection, departmentId);
                secondProcessId = createProcess(connection, departmentId);
            }

            database.migrate(null);

            try (var connection = database.connect()) {
                assertEquals(
                        List.of("PROCESS", "VERSION", "NODE", "NODE", "EDGE", "TEST_CONFIG"),
                        queryStrings(connection, "select entity_type from process_changes where process_id = " +
                                firstProcessId + " order by id")
                );
                assertEquals(
                        List.of("PROCESS"),
                        queryStrings(connection, "select entity_type from process_changes where process_id = " +
                                secondProcessId + " order by id")
                );
                assertEquals(
                        List.of("BASELINE SYSTEM migration"),
                        queryStrings(connection, "select distinct operation || ' ' || actor_type || ' ' || actor_id from process_changes")
                );
                // One change set per process.
                assertEquals(
                        List.of("1", "1"),
                        queryStrings(connection, "select count(distinct change_set_id) from process_changes " +
                                "group by process_id order by process_id")
                );
                assertNotEquals(
                        queryStrings(connection, "select change_set_id from process_changes where process_id = " + firstProcessId + " limit 1"),
                        queryStrings(connection, "select change_set_id from process_changes where process_id = " + secondProcessId + " limit 1")
                );
                assertEquals(
                        List.of("Antrag Musterstadt"),
                        queryStrings(connection, "select row_data ->> 'internal_title' from process_changes where process_id = " +
                                firstProcessId + " and entity_type = 'PROCESS'")
                );
                // The unused previous table was empty, so it is gone.
                assertEquals(List.of("0"), queryStrings(connection,
                        "select count(*) from information_schema.tables where table_name = 'process_changes_legacy'"));
            }
        }
    }

    @Test
    void keepsEntriesOfThePreviousTableUnderALegacyName() throws SQLException {
        try (var database = PostgresTestDatabase.create()) {
            database.migrate("1.3.0");

            try (var connection = database.connect()) {
                var processId = createProcessWithContent(connection, createDepartment(connection));
                execute(connection, "insert into users (id) values ('00000000-0000-0000-0000-000000000001')");
                execute(connection, "insert into process_changes (user_id, process_id, process_version, change_type) " +
                        "values ('00000000-0000-0000-0000-000000000001', " + processId + ", 1, 1)");
            }

            database.migrate(null);

            try (var connection = database.connect()) {
                assertEquals(List.of("1"), queryStrings(connection, "select count(*) from process_changes_legacy"));
                assertFalse(queryStrings(connection, "select operation from process_changes").isEmpty());
            }
        }
    }

    private static int createDepartment(Connection connection) throws SQLException {
        return queryInt(connection, "insert into departments (name, created, updated) values ('Bauamt Musterstadt', now(), now()) returning id");
    }

    private static int createProcess(Connection connection, int departmentId) throws SQLException {
        return queryInt(connection, "insert into processes (internal_title, department_id, access_key, slug) values " +
                "('Antrag Musterstadt', " + departmentId + ", gen_random_uuid(), 'antrag-' || gen_random_uuid()) returning id");
    }

    private static int createProcessWithContent(Connection connection, int departmentId) throws SQLException {
        var processId = createProcess(connection, departmentId);
        execute(connection, "insert into process_versions (process_id, process_version, status, public_title) values (" +
                processId + ", 1, 0, 'Antrag')");
        var from = queryInt(connection, "insert into process_nodes (process_id, process_version, data_key, " +
                "process_node_definition_key, process_node_definition_version) values (" + processId +
                ", 1, 'start', 'core.test', 1) returning id");
        var to = queryInt(connection, "insert into process_nodes (process_id, process_version, data_key, " +
                "process_node_definition_key, process_node_definition_version) values (" + processId +
                ", 1, 'end', 'core.test', 1) returning id");
        execute(connection, "insert into process_edges (process_id, process_version, from_node_id, to_node_id, via_port) values (" +
                processId + ", 1, " + from + ", " + to + ", 'default')");
        execute(connection, "insert into process_test_configs (name, process_id, process_version, configs) values " +
                "('Standard-Test', " + processId + ", 1, '{}')");
        return processId;
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static int queryInt(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            result.next();
            return result.getInt(1);
        }
    }

    private static List<String> queryStrings(Connection connection, String sql) throws SQLException {
        var values = new ArrayList<String>();
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            while (result.next()) {
                values.add(result.getString(1));
            }
        }
        return values;
    }
}
