package de.aivot.prosuna.backend.process.permissions;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProcessInstanceExportPermissionMigrationTest {
    @Test
    void grantsExportOnceOnlyToTheConfiguredRoleWithReadAccess() throws SQLException {
        try (var database = PostgresTestDatabase.create()) {
            database.migrate("1.9.1");
            var sql = new JdbcTemplate(database.dataSource());
            sql.update("""
                    insert into system_roles (id, name, permissions, lock_version) values
                        (1, 'Other', '{process_instance.read}', 2),
                        (7, 'Configured', '{process_instance.read,process_instance.update}', 4)
                    """);
            sql.update("insert into system_configs (key, value) values ('system_roles.most_privileged_role', '7')");

            database.migrate(null);
            assertEquals(List.of("process_instance.read", "process_instance.update", "process_instance.export"),
                    sql.queryForList("select unnest(permissions) from system_roles where id = 7", String.class));

            // Flyway skips applied migrations. Run the SQL again to check the guard itself.
            try (var connection = database.connect()) {
                ScriptUtils.executeSqlScript(connection,
                        new ClassPathResource("db/migration/V1_10_0__process_instance_export_permission.sql"));
            }
            assertEquals(List.of("process_instance.read", "process_instance.update", "process_instance.export"),
                    sql.queryForList("select unnest(permissions) from system_roles where id = 7", String.class));
            assertEquals(List.of("process_instance.read"),
                    sql.queryForList("select unnest(permissions) from system_roles where id = 1", String.class));
            assertEquals(List.of(2L, 5L), sql.queryForList("select lock_version from system_roles order by id", Long.class));
        }
    }

    @Test
    void leavesTheConfiguredRoleWithoutReadAccessUnchanged() throws SQLException {
        try (var database = PostgresTestDatabase.create()) {
            database.migrate("1.9.1");
            var sql = new JdbcTemplate(database.dataSource());
            sql.update("insert into system_roles (id, name) values (7, 'Configured')");
            sql.update("insert into system_configs (key, value) values ('system_roles.most_privileged_role', '7')");

            database.migrate(null);

            assertEquals(0, sql.queryForObject("select cardinality(permissions) from system_roles where id = 7", Integer.class));
            assertEquals(0L, sql.queryForObject("select lock_version from system_roles where id = 7", Long.class));
        }
    }
}
