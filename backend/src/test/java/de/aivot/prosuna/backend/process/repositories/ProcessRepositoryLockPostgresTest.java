package de.aivot.prosuna.backend.process.repositories;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.jpa.repository.Query;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// The process deletion relies on its row lock to keep new instances out. A foreign-key check takes FOR KEY SHARE,
// which only FOR UPDATE blocks (not FOR NO KEY UPDATE), and H2 does not model that. Runs against an explicitly
// supplied database in a schema of its own, because the lock has to be observed from a second session.
@EnabledIfEnvironmentVariable(named = "PROSUNA_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class ProcessRepositoryLockPostgresTest {
    @Test
    void lockByIdMakesTheInsertOfANewInstanceWait() throws Exception {
        var lockQuery = ProcessRepository.class.getMethod("lockById", Integer.class)
                .getAnnotation(Query.class)
                .value()
                .replace(":id", "?");
        var schema = "process_lock_test_" + UUID.randomUUID().toString().replace("-", "");

        try (var setup = connect(); var holder = connect(); var inserter = connect()) {
            setup.createStatement().execute("create schema " + schema);
            try {
                setup.createStatement().execute("create table " + schema + ".processes (id int primary key)");
                setup.createStatement().execute("create table " + schema + ".process_instances (" +
                        "id bigint primary key, process_id int not null references " + schema + ".processes (id))");
                setup.createStatement().execute("insert into " + schema + ".processes values (7)");

                holder.setAutoCommit(false);
                holder.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                holder.createStatement().execute("set local search_path = " + schema);
                try (var lock = holder.prepareStatement(lockQuery)) {
                    lock.setInt(1, 7);
                    try (var rows = lock.executeQuery()) {
                        assertTrue(rows.next());
                        assertEquals(7, rows.getInt(1));
                    }
                }

                inserter.createStatement().execute("set lock_timeout = '1s'");
                var waited = assertThrows(SQLException.class, () -> inserter.createStatement()
                        .execute("insert into " + schema + ".process_instances values (1, 7)"));
                assertEquals("55P03", waited.getSQLState()); // lock_not_available
            } finally {
                holder.rollback();
                setup.createStatement().execute("drop schema " + schema + " cascade");
            }
        }
    }

    private static Connection connect() throws SQLException {
        var properties = new Properties();
        for (var key : new String[]{"user", "password"}) {
            var value = System.getenv("PROSUNA_TEST_POSTGRES_" + key.toUpperCase(Locale.ROOT));
            if (value != null) properties.setProperty(key, value);
        }
        return DriverManager.getConnection(System.getenv("PROSUNA_TEST_POSTGRES_URL"), properties);
    }
}
