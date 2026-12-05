package de.aivot.prosuna.backend.process.configs;

import de.aivot.prosuna.backend.process.models.ProcessChangeContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import org.hibernate.Session;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;

import java.sql.SQLException;

/**
 * Passes the {@link ProcessChangeContext} to the database at the start of every writing JPA transaction, so the change
 * history triggers can attribute each change. Every JPA transaction begins here, regardless of the code path that
 * writes a process model. Read-only transactions are skipped: PostgreSQL rejects their writes anyway.
 */
public class ProcessChangeContextJpaDialect extends HibernateJpaDialect {
    @Override
    public Object beginTransaction(EntityManager entityManager, TransactionDefinition definition)
            throws PersistenceException, SQLException, TransactionException {
        var transactionData = super.beginTransaction(entityManager, definition);

        if (!definition.isReadOnly()) {
            var context = ProcessChangeContext.current();
            entityManager.unwrap(Session.class).doWork(context::applyTo);
        }

        return transactionData;
    }
}
