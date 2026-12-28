package de.aivot.prosuna.backend.search.migrations;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SearchItemsDeletedDataObjectsMigrationTest {
    private static final String DATA_OBJECT_SEARCH_IDS = """
            select id from v_search_items
            where origin_table = 'data_object_items' and user_id = 'user-1'
            order by id
            """;

    @Test
    void searchViewNoLongerListsDeletedDataObjects() throws SQLException {
        try (var database = PostgresTestDatabase.create()) {
            database.migrate("1.11.0");
            var sql = new JdbcTemplate(database.dataSource());
            sql.update("insert into system_roles (id, name, permissions) values (7, 'Lesen', '{data_object_item.read}')");
            sql.update("insert into users (id, system_role_id) values ('user-1', 7)");
            sql.update("""
                    insert into data_object_schemas (key, name, description, id_gen, schema)
                    values ('standorte', 'Standorte', '', 'serial', '{}')
                    """);
            sql.update("""
                    insert into data_object_items (schema_key, id, data, deleted) values
                        ('standorte', '1', '{"ort": "Musterstadt"}', null),
                        ('standorte', '2', '{"ort": "Beispielstadt"}', now())
                    """);

            // Before the migration, the deleted data object is still listed and leads to a "not found" page.
            assertEquals(List.of("standorte,1", "standorte,2"), sql.queryForList(DATA_OBJECT_SEARCH_IDS, String.class));

            database.migrate(null);

            assertEquals(List.of("standorte,1"), sql.queryForList(DATA_OBJECT_SEARCH_IDS, String.class));
            // The other sources of the view are kept.
            assertEquals(1, sql.queryForObject("""
                    select count(*) from v_search_items
                    where origin_table = 'data_object_schemas' and user_id = 'user-1'
                    """, Integer.class));
        }
    }
}
