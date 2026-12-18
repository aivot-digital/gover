package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.process.entities.ProcessChangeEntity;
import de.aivot.prosuna.backend.process.projections.ProcessChangeTableSizeProjection;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the size query of the change history on PostgreSQL. See {@link PostgresTestDatabase} for the configuration.
 */
class ProcessChangeRepositoryTest {
    @Test
    void measuresEveryTableOfTheChangeHistory() throws SQLException {
        try (var database = PostgresTestDatabase.create()) {
            database.migrate(null);
            var factoryBean = database.entityManagerFactoryBean(ProcessChangeEntity.class);
            factoryBean.afterPropertiesSet();
            try {
                var entityManagerFactory = factoryBean.getObject();
                var repository = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory))
                        .getRepository(ProcessChangeRepository.class);
                var readOnly = new TransactionTemplate(new JpaTransactionManager(entityManagerFactory));
                readOnly.setReadOnly(true);

                Map<String, Long> sizes = readOnly.execute(status -> repository.measureTableSizes().stream()
                        .collect(Collectors.toMap(ProcessChangeTableSizeProjection::getTableName, ProcessChangeTableSizeProjection::getBytes)));

                assertEquals(List.of("process_change_seal_queue", "process_change_seals", "process_changes"),
                        sizes.keySet().stream().sorted().toList());
                // Even empty tables occupy pages for their indexes.
                assertTrue(sizes.values().stream().allMatch(bytes -> bytes > 0), sizes.toString());
            } finally {
                factoryBean.destroy();
            }
        }
    }
}
