package de.aivot.prosuna.backend.process.entities;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs the recorded removal of secrets from the change history (V1_5_3) on PostgreSQL. See
 * {@link PostgresTestDatabase} for the configuration.
 */
class ProcessChangeRedactionTest {
    private static final String KEY = "geheim-0123456789";

    private static PostgresTestDatabase database;
    private static Connection connection;
    private static ProcessModelSql sql;
    private static int departmentId;

    private int processId;
    private int nodeId;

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

    /**
     * A process element whose key was pasted, kept through a rename and then removed from the live configuration.
     */
    @BeforeEach
    void setUp() throws SQLException {
        // Earlier tests may have left the key in entries of their own processes.
        sql.queryInt("select fun_seal_process_changes(10000)");
        sql.queryInt("select count(*) from (select fun_redact_process_change_text('" + KEY + "', 'Aufräumen vor dem Test')) cleanup");

        processId = sql.createProcess(departmentId);
        sql.createDraft(processId, 1);
        nodeId = sql.createNode(processId, 1, "request");
        sql.execute("update process_nodes set configuration = '{\"apiKey\": \"" + KEY + "\"}' where id = " + nodeId);
        sql.execute("update process_nodes set name = 'Abfrage' where id = " + nodeId);
        sql.execute("update process_nodes set configuration = '{}' where id = " + nodeId);
    }

    @Test
    void removesTheTextFromEveryEntryAndRecordsIt() throws SQLException {
        seal();

        assertEquals(2, redact(KEY, "Schlüssel versehentlich eingefügt"));

        assertEquals(0, entriesContaining(KEY));
        assertEquals(2, sql.queryInt("select count(*) from process_change_redactions where process_id = " + processId));
        assertEquals(List.of("Schlüssel versehentlich eingefügt prosuna"), sql.queryStrings(
                "select distinct reason || ' ' || redacted_by from process_change_redactions where process_id = " + processId));
        assertEquals("[entfernt]", sql.queryString("select row_data -> 'configuration' ->> 'apiKey' from process_changes " +
                "where process_id = " + processId + " and entity_type = 'NODE' and row_data -> 'configuration' ? 'apiKey' limit 1"));
        assertEquals(List.of(), problems());
    }

    @Test
    void acceptsRepeatedRemovalsFromTheSameEntry() throws SQLException {
        var otherKey = "zweites-geheimnis-42";
        sql.execute("update process_nodes set notes = '" + otherKey + "' where id = " + nodeId);
        sql.execute("update process_nodes set notes = null where id = " + nodeId);
        seal();

        redact(KEY, "Erster Schlüssel");
        redact(otherKey, "Zweiter Schlüssel");

        assertEquals(0, entriesContaining(KEY) + entriesContaining(otherKey));
        assertEquals(List.of(), problems());
    }

    @Test
    void rejectsShortTextsMissingReasonsAndUnsealedEntries() throws SQLException {
        assertRejected("select fun_redact_process_change_text('kurz', 'Grund')", "at least 8 characters");
        assertRejected("select fun_redact_process_change_text('" + KEY + "', ' ')", "reason");
        // The seal must cover the original content, so unsealed entries wait for the sealer.
        assertRejected("select fun_redact_process_change_text('" + KEY + "', 'Grund')", "not sealed yet");
        assertEquals(2, entriesContaining(KEY));
    }

    @Test
    void detectsChangesBesidesTheRecordedRemovals() throws SQLException {
        seal();
        redact(KEY, "Schlüssel versehentlich eingefügt");

        withTriggerDisabled("process_changes", "trg_protect_process_changes",
                "update process_changes set row_data = row_data || '{\"notes\": \"untergeschoben\"}' " +
                        "where process_id = " + processId + " and entity_type = 'NODE' and row_data -> 'configuration' ? 'apiKey'" +
                        " and id = (select max(change_id) from process_change_redactions where process_id = " + processId + ")");
        withTriggerDisabled("process_change_redactions", "trg_protect_process_change_redactions",
                "update process_change_redactions set previous_content_hash = sha256('gefälscht') " +
                        "where id = (select min(id) from process_change_redactions where process_id = " + processId + ")");

        var problems = problems();
        assertTrue(problems.contains("ENTRY_CHANGED"), problems.toString());
        assertTrue(problems.contains("REDACTION_LINK_BROKEN"), problems.toString());
    }

    @Test
    void pointsToAKeyThatIsStillInTheLiveConfiguration() throws SQLException {
        sql.execute("update process_nodes set configuration = '{\"apiKey\": \"" + KEY + "\"}' where id = " + nodeId);
        seal();

        redact(KEY, "Schlüssel versehentlich eingefügt");

        // The history no longer matches the live process element, which still holds the key.
        assertEquals(List.of("CHANGE_NOT_RECORDED"), problems());
    }

    @Test
    void allowsNoOtherChangeThroughTheRemoval() throws SQLException {
        seal();
        connection.setAutoCommit(false);
        try {
            sql.execute("select set_config('prosuna.process_change_redaction', 'true', true)");
            var exception = assertThrows(SQLException.class, () -> sql.execute(
                    "update process_changes set actor_id = 'someone-else' where process_id = " + processId));
            assertTrue(exception.getMessage().contains("cannot be modified"), exception.getMessage());
        } finally {
            connection.rollback();
            connection.setAutoCommit(true);
        }
    }

    // region Helpers

    private static void seal() throws SQLException {
        sql.queryInt("select fun_seal_process_changes(10000)");
    }

    private static int redact(String text, String reason) throws SQLException {
        return sql.queryInt("select fun_redact_process_change_text('" + text + "', '" + reason + "')");
    }

    private int entriesContaining(String text) throws SQLException {
        return sql.queryInt("select count(*) from process_changes where process_id = " + processId +
                " and strpos(row_data::text, '" + text + "') > 0");
    }

    private List<String> problems() throws SQLException {
        return sql.queryStrings("select problem from fun_find_process_change_problems(" + processId +
                ", interval '1 hour') order by problem");
    }

    private static void assertRejected(String statement, String message) {
        var exception = assertThrows(SQLException.class, () -> sql.execute(statement));
        assertTrue(exception.getMessage().contains(message), exception.getMessage());
    }

    private static void withTriggerDisabled(String table, String trigger, String statement) throws SQLException {
        sql.execute("alter table " + table + " disable trigger " + trigger);
        try {
            sql.execute(statement);
        } finally {
            sql.execute("alter table " + table + " enable trigger " + trigger);
        }
    }

    // endregion
}
