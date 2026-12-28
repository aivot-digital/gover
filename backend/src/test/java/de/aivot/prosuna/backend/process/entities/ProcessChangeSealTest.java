package de.aivot.prosuna.backend.process.entities;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs the hash chain and the integrity check of V1_5_1 on PostgreSQL. The tests tamper with the database the way only
 * a database administrator could. See {@link PostgresTestDatabase} for the configuration.
 */
class ProcessChangeSealTest {
    private static PostgresTestDatabase database;
    private static Connection connection;
    private static ProcessModelSql sql;
    private static int departmentId;

    @BeforeAll
    static void setUpDatabase() throws SQLException {
        database = PostgresTestDatabase.create();
        database.migrate(null);
        connection = database.connect();
        sql = new ProcessModelSql(connection);
        departmentId = sql.createDepartment();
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

    @Test
    void sealsEveryEntryIntoAChainOfItsProcess() throws SQLException {
        var first = createProcessWithChanges();
        var second = createProcessWithChanges();

        seal();

        for (var processId : List.of(first, second)) {
            assertEquals(5, sql.queryInt("select count(*) from process_change_seals where process_id = " + processId));
            assertEquals(List.of("1", "2", "3", "4", "5"), sql.queryStrings(
                    "select chain_seq from process_change_seals where process_id = " + processId + " order by chain_seq"));
            assertEquals(1, sql.queryInt("select count(*) from process_change_seals where prev_hash is null and process_id = " + processId));
            assertEquals(List.of(), problemsOf(processId));
        }
        assertEquals(0, sql.queryInt("select count(*) from process_change_seal_queue"));
    }

    @Test
    void reportsEntriesThatWaitForTheirSealTooLong() throws SQLException {
        var processId = createProcessWithChanges();

        assertEquals(List.of(), problemsOf(processId, "1 hour"));
        assertEquals(5, problemsOf(processId, "0 seconds").stream().filter("ENTRY_NOT_SEALED"::equals).count());

        seal();
        assertEquals(List.of(), problemsOf(processId, "0 seconds"));
    }

    @Test
    void detectsAChangedEntry() throws SQLException {
        var processId = createProcessWithChanges();
        seal();

        withTriggerDisabled("process_changes", "trg_protect_process_changes", () -> sql.execute(
                "update process_changes set actor_id = 'someone-else' where id = " + firstChangeOf(processId)));

        assertEquals(List.of("ENTRY_CHANGED"), problemsOf(processId));
    }

    @Test
    void detectsADeletedLatestEntry() throws SQLException {
        var processId = createProcessWithChanges();
        seal();

        withTriggerDisabled("process_changes", "trg_protect_process_changes", () -> sql.execute(
                "delete from process_changes where id = (select max(id) from process_changes where process_id = " + processId + ")"));

        assertTrue(problemsOf(processId).contains("ENTRY_MISSING"));
    }

    @Test
    void detectsAChangedSeal() throws SQLException {
        var processId = createProcessWithChanges();
        seal();

        withTriggerDisabled("process_change_seals", "trg_protect_process_change_seals", () -> sql.execute(
                "update process_change_seals set hash = sha256('forged') where change_id = " + firstChangeOf(processId)));

        var problems = problemsOf(processId);
        assertTrue(problems.contains("SEAL_HASH_INVALID"), problems.toString());
        assertTrue(problems.contains("SEAL_LINK_BROKEN"), problems.toString());
    }

    @Test
    void detectsChangesThatBypassedTheHistory() throws SQLException {
        var processId = createProcessWithChanges();
        seal();

        withTriggerDisabled("process_nodes", "trg_record_process_change", () -> {
            sql.execute("update process_nodes set configuration = '{\"subject\": \"Unbemerkt\"}' where data_key = 'start' and process_id = " + processId);
            sql.createNode(processId, 1, "hidden");
        });
        withTriggerDisabled("process_edges", "trg_record_process_change", () ->
                sql.execute("delete from process_edges where process_id = " + processId));

        assertEquals(
                List.of("CHANGE_NOT_RECORDED", "DELETION_NOT_RECORDED", "STATE_NOT_RECORDED"),
                problemsOf(processId).stream().sorted().toList()
        );
    }

    @Test
    void ignoresTheSessionTimeZoneAndColumnsAddedLater() throws SQLException {
        sql.execute("set time zone 'Europe/Berlin'");
        var processId = createProcessWithChanges();
        sql.publish(processId, 1);
        seal();

        try {
            sql.execute("set time zone 'UTC'");
            sql.execute("alter table process_nodes add column added_later integer default 5");

            assertEquals(List.of(), problemsOf(processId));
        } finally {
            sql.execute("alter table process_nodes drop column added_later");
            sql.execute("reset time zone");
        }
    }

    @Test
    void sealsWithOneSealerAtATime() throws SQLException {
        var processId = createProcessWithChanges();

        try (var otherSealer = database.connect()) {
            var otherSql = new ProcessModelSql(otherSealer);
            otherSql.execute("select pg_advisory_lock(hashtext('prosuna.process_change_seals'))");
            assertEquals(0, seal());
            // PostgreSQL may still hold the lock of a closed connection for a moment after close() returns.
            otherSql.execute("select pg_advisory_unlock(hashtext('prosuna.process_change_seals'))");
        }

        assertTrue(seal() >= 5);
        assertEquals(List.of(), problemsOf(processId));
    }

    @Test
    void rejectsChangesToTheSeals() throws SQLException {
        var processId = createProcessWithChanges();
        seal();

        for (var statement : List.of(
                "update process_change_seals set chain_seq = chain_seq + 100 where process_id = " + processId,
                "delete from process_change_seals where process_id = " + processId,
                "truncate process_change_seals cascade")) {
            var exception = assertThrows(SQLException.class, () -> sql.execute(statement));
            assertTrue(exception.getMessage().contains("cannot be modified"), exception.getMessage());
        }
    }

    @Test
    void deletingAProcessDeletesItsSeals() throws SQLException {
        var processId = createProcessWithChanges();
        seal();

        sql.execute("delete from processes where id = " + processId);

        assertEquals(0, sql.queryInt("select count(*) from process_change_seals where process_id = " + processId));
    }

    // region Helpers

    @FunctionalInterface
    private interface SqlStatement {
        void run() throws SQLException;
    }

    /** Process with five entries: the process, its draft, two process elements and their connection. */
    private static int createProcessWithChanges() throws SQLException {
        var processId = sql.createProcess(departmentId);
        sql.createDraft(processId, 1);
        sql.createEdge(processId, 1, sql.createNode(processId, 1, "start"), sql.createNode(processId, 1, "end"));
        return processId;
    }

    private static int seal() throws SQLException {
        return sql.queryInt("select fun_seal_process_changes(1000)");
    }

    private static long firstChangeOf(int processId) throws SQLException {
        return sql.queryInt("select min(id) from process_changes where process_id = " + processId);
    }

    private static List<String> problemsOf(int processId) throws SQLException {
        return problemsOf(processId, "1 hour");
    }

    private static List<String> problemsOf(int processId, String unsealedGrace) throws SQLException {
        return sql.queryStrings("select problem from fun_find_process_change_problems(" + processId + ", interval '" +
                unsealedGrace + "') order by problem");
    }

    private static void withTriggerDisabled(String table, String trigger, SqlStatement statement) throws SQLException {
        sql.execute("alter table " + table + " disable trigger " + trigger);
        try {
            statement.run();
        } finally {
            sql.execute("alter table " + table + " enable trigger " + trigger);
        }
    }

    // endregion
}
