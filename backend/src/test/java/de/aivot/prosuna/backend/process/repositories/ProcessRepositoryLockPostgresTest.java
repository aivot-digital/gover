package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

import java.sql.Connection;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// The process deletion relies on its row lock to keep new instances out. A foreign-key check takes FOR KEY SHARE,
// which only FOR UPDATE blocks (not FOR NO KEY UPDATE), and H2 does not model that.
class ProcessRepositoryLockPostgresTest {
    @Test
    void lockByIdMakesTheInsertOfANewInstanceWait() throws Exception {
        var lockQuery = ProcessRepository.class.getMethod("lockById", Integer.class)
                .getAnnotation(Query.class)
                .value()
                .replace(":id", "?");
        try (var database = PostgresTestDatabase.create();
             var holder = database.connect();
             var inserter = database.connect();
             var insert = inserter.createStatement()) {
            try (var setup = holder.createStatement()) {
                setup.execute("create table processes (id int primary key)");
                setup.execute("create table process_instances (" +
                        "id bigint primary key, process_id int not null references processes (id))");
                setup.execute("insert into processes values (7)");
            }

            holder.setAutoCommit(false);
            holder.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            try (var lock = holder.prepareStatement(lockQuery)) {
                lock.setInt(1, 7);
                try (var rows = lock.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(7, rows.getInt(1));
                }

                insert.execute("set lock_timeout = '1s'");
                var waited = assertThrows(SQLException.class, () ->
                        insert.execute("insert into process_instances values (1, 7)"));
                assertEquals("55P03", waited.getSQLState()); // lock_not_available
            } finally {
                holder.rollback();
            }
        }
    }
}
