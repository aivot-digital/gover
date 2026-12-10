package de.aivot.prosuna.backend.process.entities;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.process.enums.ProcessChangeActorType;
import de.aivot.prosuna.backend.process.models.ProcessChangeContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs the restore of V1_5_2 on PostgreSQL. After each restore, the integrity check of the history must find nothing,
 * which also proves that the history and the live rows agree. See {@link PostgresTestDatabase} for the configuration.
 */
class ProcessVersionRestoreTest {
    private static PostgresTestDatabase database;
    private static Connection connection;
    private static ProcessModelSql sql;
    private static int departmentId;

    private int processId;
    private int startNode;
    private int endNode;
    private int edge;
    private UUID connected;
    private UUID configured;

    @BeforeAll
    static void setUpDatabase() throws SQLException {
        database = PostgresTestDatabase.create();
        database.migrate(null);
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
        if (database != null) {
            database.close();
        }
    }

    /**
     * A draft with two connected process elements (change set "connected"), then a configured start element
     * (change set "configured"), then later changes: the end element deleted with its connection, a new element, a new
     * public title and a renamed process.
     */
    @BeforeEach
    void setUp() throws SQLException {
        processId = inChangeSet(UUID.randomUUID(), () -> {
            var id = sql.createProcess(departmentId);
            sql.createDraft(id, 1);
            return id;
        });
        connected = UUID.randomUUID();
        inChangeSet(connected, () -> {
            startNode = sql.createNode(processId, 1, "start");
            endNode = sql.createNode(processId, 1, "end");
            edge = sql.createEdge(processId, 1, startNode, endNode);
            sql.createTestConfig(processId, 1);
            return null;
        });
        configured = UUID.randomUUID();
        inChangeSet(configured, () -> {
            sql.execute("update process_nodes set configuration = '{\"subject\": \"Antrag\"}' where id = " + startNode);
            return null;
        });
        inChangeSet(UUID.randomUUID(), () -> {
            sql.execute("delete from process_nodes where id = " + endNode);
            sql.createNode(processId, 1, "later");
            sql.execute("update process_versions set public_title = 'Neuer Titel' where process_id = " + processId);
            sql.execute("update processes set internal_title = 'Umbenannt' where id = " + processId);
            return null;
        });
    }

    @Test
    void restoresADraftInPlace() throws SQLException {
        var entriesBefore = sql.queryStrings("select id || row_data::text from process_changes where process_id = " + processId + " order by id");
        var lockVersionBefore = sql.queryInt("select lock_version from process_nodes where id = " + startNode);

        var restore = UUID.randomUUID();
        assertEquals(1, restore(restore, 1, connected));

        assertEquals(List.of("end", "start"), dataKeys(1));
        // Deleted objects come back with their original IDs.
        assertEquals(endNode, sql.queryInt("select id from process_nodes where data_key = 'end' and process_id = " + processId));
        assertEquals(1, sql.queryInt("select count(*) from process_edges where id = " + edge));
        assertEquals("{}", sql.queryString("select configuration::text from process_nodes where id = " + startNode));
        assertEquals("Antrag", sql.queryString("select public_title from process_versions where process_id = " + processId));
        assertEquals(1, sql.queryInt("select count(*) from process_test_configs where process_id = " + processId));
        // Editors that still show the later state must reload.
        assertTrue(sql.queryInt("select lock_version from process_nodes where id = " + startNode) > lockVersionBefore);
        // So must editors that still show a deleted element: its lock version continues after the recorded ones.
        assertEquals(1, sql.queryInt("select lock_version from process_nodes where id = " + endNode));
        // Settings of the process itself are never restored.
        assertEquals("Umbenannt", sql.queryString("select internal_title from processes where id = " + processId));

        // The history is only extended, and the restore refers to the restored change set.
        assertEquals(entriesBefore, sql.queryStrings("select id || row_data::text from process_changes where process_id = " +
                processId + " and change_set_id <> '" + restore + "' order by id"));
        assertEquals(List.of(connected.toString()), sql.queryStrings(
                "select distinct restored_from_change_set_id::text from process_changes where change_set_id = '" + restore + "'"));
        assertNoIntegrityProblems();
    }

    @Test
    void undoesARestoreByRestoringTheStateBeforeIt() throws SQLException {
        var latest = UUID.fromString(sql.queryString("select change_set_id::text from process_changes where process_id = " +
                processId + " order by id desc limit 1"));
        restore(UUID.randomUUID(), 1, connected);

        restore(UUID.randomUUID(), 1, latest);

        assertEquals(List.of("later", "start"), dataKeys(1));
        assertEquals("Antrag", sql.queryString("select configuration ->> 'subject' from process_nodes where id = " + startNode));
        assertEquals("Neuer Titel", sql.queryString("select public_title from process_versions where process_id = " + processId));
        assertNoIntegrityProblems();
    }

    @Test
    void createsANewDraftForAPublishedVersion() throws SQLException {
        inChangeSet(UUID.randomUUID(), () -> {
            sql.publish(processId, 1);
            return null;
        });

        assertEquals(2, restore(UUID.randomUUID(), 1, configured));

        assertEquals(0, sql.queryInt("select status from process_versions where process_id = " + processId + " and process_version = 2"));
        assertEquals("Antrag", sql.queryString("select public_title from process_versions where process_id = " + processId + " and process_version = 2"));
        assertEquals(List.of("end", "start"), dataKeys(2));
        assertEquals("Antrag", sql.queryString("select configuration ->> 'subject' from process_nodes where data_key = 'start' and process_version = 2 and process_id = " + processId));
        // The connection joins the copies, which have new IDs.
        assertEquals(1, sql.queryInt("select count(*) from process_edges edge join process_nodes start on start.id = edge.from_node_id " +
                "where edge.process_id = " + processId + " and edge.process_version = 2 and start.process_version = 2 and start.data_key = 'start'"));
        // The published version stays as it is.
        assertEquals(1, sql.queryInt("select status from process_versions where process_id = " + processId + " and process_version = 1"));
        assertEquals(List.of("later", "start"), dataKeys(1));
        assertNoIntegrityProblems();
    }

    @Test
    void clearsReferencesToRowsDeletedSinceTheRestoredState() throws SQLException {
        var deletedTheme = sql.createTheme();
        var keptTheme = sql.createTheme();
        var deletedDepartment = sql.createDepartment();
        var themed = UUID.randomUUID();
        inChangeSet(themed, () -> {
            sql.execute("update process_versions set theme_id = " + deletedTheme + ", privacy_department_id = " +
                    deletedDepartment + " where process_id = " + processId);
            return null;
        });
        // The version switches to another theme before the earlier theme and department are deleted.
        inChangeSet(UUID.randomUUID(), () -> {
            sql.execute("update process_versions set theme_id = " + keptTheme + ", privacy_department_id = null " +
                    "where process_id = " + processId);
            sql.execute("delete from themes where id = " + deletedTheme);
            sql.execute("delete from departments where id = " + deletedDepartment);
            return null;
        });

        assertEquals(1, restore(UUID.randomUUID(), 1, themed));
        assertNull(sql.queryString("select theme_id from process_versions where process_id = " + processId + " and process_version = 1"));
        assertNull(sql.queryString("select privacy_department_id from process_versions where process_id = " + processId + " and process_version = 1"));

        inChangeSet(UUID.randomUUID(), () -> {
            sql.publish(processId, 1);
            return null;
        });
        assertEquals(2, restore(UUID.randomUUID(), 1, themed));
        assertNull(sql.queryString("select theme_id from process_versions where process_id = " + processId + " and process_version = 2"));
        assertNull(sql.queryString("select privacy_department_id from process_versions where process_id = " + processId + " and process_version = 2"));
        assertNoIntegrityProblems();
    }

    @Test
    void restoresDataKeysThatElementsHaveExchanged() throws SQLException {
        var laterNode = sql.queryInt("select id from process_nodes where data_key = 'later' and process_id = " + processId);
        var beforeExchange = UUID.fromString(sql.queryString("select change_set_id::text from process_changes where process_id = " +
                processId + " order by id desc limit 1"));
        inChangeSet(UUID.randomUUID(), () -> {
            sql.execute("update process_nodes set data_key = 'swap' where id = " + startNode);
            sql.execute("update process_nodes set data_key = 'start' where id = " + laterNode);
            sql.execute("update process_nodes set data_key = 'later' where id = " + startNode);
            return null;
        });

        restore(UUID.randomUUID(), 1, beforeExchange);

        assertEquals("start", sql.queryString("select data_key from process_nodes where id = " + startNode));
        assertEquals("later", sql.queryString("select data_key from process_nodes where id = " + laterNode));
        assertNoIntegrityProblems();
    }

    @Test
    void neverReusesTheNumberOfADeletedDraft() throws SQLException {
        var discarded = UUID.randomUUID();
        inChangeSet(UUID.randomUUID(), () -> {
            sql.publish(processId, 1);
            return null;
        });
        inChangeSet(discarded, () -> {
            sql.createDraft(processId, sql.queryInt("select fun_next_process_version(" + processId + ")"));
            sql.createNode(processId, 2, "verworfen");
            return null;
        });
        inChangeSet(UUID.randomUUID(), () -> {
            sql.execute("delete from process_versions where process_id = " + processId + " and process_version = 2");
            return null;
        });

        assertEquals(3, sql.queryInt("select fun_next_process_version(" + processId + ")"));
        assertEquals(3, restore(UUID.randomUUID(), 1, configured));
        // The history of the deleted draft does not pass to the new one.
        assertEquals("PC001", restoreFailure(3, discarded));
        assertNoIntegrityProblems();
    }

    @Test
    void rejectsANewDraftWhileAnotherDraftExists() throws SQLException {
        inChangeSet(UUID.randomUUID(), () -> {
            sql.publish(processId, 1);
            sql.createDraft(processId, 2);
            return null;
        });

        assertEquals("PC003", restoreFailure(1, configured));
    }

    @Test
    void rejectsChangeSetsOutsideTheVersion() throws SQLException {
        var renamed = UUID.randomUUID();
        inChangeSet(renamed, () -> {
            sql.execute("update processes set internal_title = 'Noch einmal umbenannt' where id = " + processId);
            sql.publish(processId, 1);
            return null;
        });
        inChangeSet(UUID.randomUUID(), () -> {
            sql.createDraft(processId, 2);
            return null;
        });

        // The rename belongs to every version, but version 2 did not exist yet.
        assertEquals("PC002", restoreFailure(2, renamed));
        // A change set of version 1 only.
        assertEquals("PC001", restoreFailure(2, configured));
    }

    // region Helpers

    @FunctionalInterface
    private interface SqlWork<T> {
        T run() throws SQLException;
    }

    private static <T> T inChangeSet(UUID changeSetId, SqlWork<T> work) throws SQLException {
        new ProcessChangeContext(changeSetId, ProcessChangeActorType.USER, "user-1", "POST /api/processes/{processId}/changes/{changeSetId}/restore/")
                .applyTo(connection);
        var result = work.run();
        connection.commit();
        return result;
    }

    private int restore(UUID restoreChangeSet, int processVersion, UUID changeSet) throws SQLException {
        return inChangeSet(restoreChangeSet, () -> sql.queryInt("select fun_restore_process_version(" + processId + ", " +
                processVersion + ", '" + changeSet + "')"));
    }

    private String restoreFailure(int processVersion, UUID changeSet) throws SQLException {
        var exception = assertThrows(SQLException.class, () -> restore(UUID.randomUUID(), processVersion, changeSet));
        connection.rollback();
        return exception.getSQLState();
    }

    private List<String> dataKeys(int processVersion) throws SQLException {
        return sql.queryStrings("select data_key from process_nodes where process_id = " + processId +
                " and process_version = " + processVersion + " order by data_key");
    }

    private void assertNoIntegrityProblems() throws SQLException {
        assertEquals(List.of(), sql.queryStrings("select problem || ' ' || coalesce(entity_type || ' ' || entity_key, '') " +
                "from fun_find_process_change_problems(" + processId + ", interval '1 hour')"));
    }

    // endregion
}
