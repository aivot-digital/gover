package de.aivot.prosuna.backend.process.entities;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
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
                var sql = new ProcessModelSql(connection);
                var departmentId = sql.createDepartment();
                firstProcessId = createProcessWithContent(sql, departmentId);
                secondProcessId = sql.createProcess(departmentId);
            }

            database.migrate(null);

            try (var connection = database.connect()) {
                var sql = new ProcessModelSql(connection);
                assertEquals(
                        List.of("PROCESS", "VERSION", "NODE", "NODE", "EDGE", "TEST_CONFIG"),
                        sql.queryStrings("select entity_type from process_changes where process_id = " + firstProcessId + " order by id")
                );
                assertEquals(
                        List.of("PROCESS"),
                        sql.queryStrings("select entity_type from process_changes where process_id = " + secondProcessId + " order by id")
                );
                assertEquals(
                        List.of("BASELINE SYSTEM migration"),
                        sql.queryStrings("select distinct operation || ' ' || actor_type || ' ' || actor_id from process_changes")
                );
                // One change set per process.
                assertEquals(
                        List.of("1", "1"),
                        sql.queryStrings("select count(distinct change_set_id) from process_changes group by process_id order by process_id")
                );
                assertNotEquals(
                        sql.queryString("select change_set_id from process_changes where process_id = " + firstProcessId + " limit 1"),
                        sql.queryString("select change_set_id from process_changes where process_id = " + secondProcessId + " limit 1")
                );
                assertEquals("Antrag Musterstadt", sql.queryString(
                        "select row_data ->> 'internal_title' from process_changes where process_id = " + firstProcessId +
                                " and entity_type = 'PROCESS'"));
                // The unused previous table was empty, so it is gone.
                assertEquals(0, sql.queryInt(
                        "select count(*) from information_schema.tables where table_name = 'process_changes_legacy'"));
                // The baseline waits for its seals (V1_5_1).
                assertEquals(7, sql.queryInt("select count(*) from process_change_seal_queue"));
            }
        }
    }

    @Test
    void keepsEntriesOfThePreviousTableUnderALegacyName() throws SQLException {
        try (var database = PostgresTestDatabase.create()) {
            database.migrate("1.3.0");

            try (var connection = database.connect()) {
                var sql = new ProcessModelSql(connection);
                var processId = createProcessWithContent(sql, sql.createDepartment());
                sql.execute("insert into users (id) values ('00000000-0000-0000-0000-000000000001')");
                sql.execute("insert into process_changes (user_id, process_id, process_version, change_type) " +
                        "values ('00000000-0000-0000-0000-000000000001', " + processId + ", 1, 1)");
            }

            database.migrate(null);

            try (var connection = database.connect()) {
                var sql = new ProcessModelSql(connection);
                assertEquals(1, sql.queryInt("select count(*) from process_changes_legacy"));
                assertTrue(sql.queryInt("select count(*) from process_changes") > 0);
            }
        }
    }

    private static int createProcessWithContent(ProcessModelSql sql, int departmentId) throws SQLException {
        var processId = sql.createProcess(departmentId);
        sql.createDraft(processId, 1);
        sql.createEdge(processId, 1, sql.createNode(processId, 1, "start"), sql.createNode(processId, 1, "end"));
        sql.createTestConfig(processId, 1);
        return processId;
    }
}
