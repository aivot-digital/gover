package de.aivot.prosuna.backend.process.entities;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProcessInstanceInterventionMigrationTest {
    @Test
    void onlyAddsTerminationToTheConfiguredFullAccessRole() throws SQLException {
        try (var database = PostgresTestDatabase.create()) {
            database.migrate("1.8.0");
            try (var connection = database.connect()) {
                var sql = new ProcessModelSql(connection);
                sql.execute("""
                        insert into system_roles (id, name, permissions) values
                            (10, 'Configured', array['process_instance.pause_resume', 'process_instance.delete']),
                            (11, 'Custom', array['process_instance.pause_resume', 'process_instance.delete']),
                            (12, 'Limited', array['process_instance.pause_resume'])
                        """);
                sql.execute("insert into system_configs (key, value) values ('system_roles.most_privileged_role', '10')");
            }
            database.migrate(null);
            try (var connection = database.connect()) {
                var sql = new ProcessModelSql(connection);
                assertEquals(List.of("Configured"), sql.queryStrings(
                        "select name from system_roles where 'process_instance.terminate' = any(permissions)"));
                assertEquals(1, sql.queryInt("select lock_version from system_roles where id = 10"));
                assertEquals(1, sql.queryInt("""
                        select count(*) from information_schema.columns where table_name = 'process_instance_events'
                            and column_name = 'event_type' and is_nullable = 'YES'
                        """));
            }
        }
    }
}
