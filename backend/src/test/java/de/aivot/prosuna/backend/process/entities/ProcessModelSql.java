package de.aivot.prosuna.backend.process.entities;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Creates process model rows with plain SQL and queries the results, for tests that run the change history logic of
 * the database.
 */
public final class ProcessModelSql {
    private final Connection connection;

    public ProcessModelSql(Connection connection) {
        this.connection = connection;
    }

    public int createDepartment() throws SQLException {
        return queryInt("insert into departments (name, created, updated) values ('Bauamt Musterstadt', now(), now()) returning id");
    }

    public int createTheme() throws SQLException {
        return queryInt("insert into themes (name, primary_color, secondary_color) values ('Musterstadt', '#004b87', '#e30613') returning id");
    }

    public int createProcess(int departmentId) throws SQLException {
        return queryInt("insert into processes (internal_title, department_id, access_key, slug) values ('Antrag Musterstadt', " +
                departmentId + ", gen_random_uuid(), 'antrag-" + UUID.randomUUID() + "') returning id");
    }

    public void createDraft(int processId, int version) throws SQLException {
        execute("insert into process_versions (process_id, process_version, status, public_title) values (" +
                processId + ", " + version + ", 0, 'Antrag')");
    }

    public void publish(int processId, int version) throws SQLException {
        execute("update process_versions set status = 1 where process_id = " + processId + " and process_version = " + version);
    }

    public int createNode(int processId, int version, String dataKey) throws SQLException {
        return queryInt("insert into process_nodes (process_id, process_version, data_key, process_node_definition_key, " +
                "process_node_definition_version) values (" + processId + ", " + version + ", '" + dataKey +
                "', 'core.test', 1) returning id");
    }

    public int createEdge(int processId, int version, int fromNodeId, int toNodeId) throws SQLException {
        return queryInt("insert into process_edges (process_id, process_version, from_node_id, to_node_id, via_port) values (" +
                processId + ", " + version + ", " + fromNodeId + ", " + toNodeId + ", 'default') returning id");
    }

    public void createTestConfig(int processId, int version) throws SQLException {
        execute("insert into process_test_configs (name, process_id, process_version, configs) values ('Standard-Test', " +
                processId + ", " + version + ", '{}')");
    }

    public void execute(String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    public int queryInt(String sql) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            result.next();
            return result.getInt(1);
        }
    }

    public String queryString(String sql) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            result.next();
            return result.getString(1);
        }
    }

    public List<String> queryStrings(String sql) throws SQLException {
        var values = new ArrayList<String>();
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            while (result.next()) {
                values.add(result.getString(1));
            }
        }
        return values;
    }
}
