package de.aivot.prosuna.backend.storage.repositories;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.storage.entities.StorageIndexItemEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** PostgreSQL stores the metadata as JSON and times with fewer digits than Java, so H2 does not show that the queries work. */
@EnabledIfEnvironmentVariable(named = "PROSUNA_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.data.jpa.repositories.enabled=false", "spring.test.database.replace=none"})
@ContextConfiguration(classes = StorageIndexItemPostgresTest.Config.class)
@DirtiesContext
class StorageIndexItemPostgresTest {
    private static final Instant FIRST = Instant.parse("2030-04-01T10:00:00.123456789Z");

    @Autowired
    private EntityManager em;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void anItemIsOnlyAddedOrReplacedInTheStateThatWasRead() {
        jdbc.update("""
                insert into storage_providers (id, storage_provider_definition_key, storage_provider_definition_version, name, description, type)
                values (-1, 'test', 1, 'Test', '', 0)
                """);
        var items = new JpaRepositoryFactory(em).getRepository(StorageIndexItemRepository.class);

        assertEquals(1, items.insertIfAbsent(item(7L, "text/plain", "Max", FIRST)));
        assertEquals(0, items.insertIfAbsent(item(8L, "text/plain", "Erika", FIRST.plusSeconds(1))));
        var read = items.findUpdated(-1, "/a.pdf").orElseThrow();
        var stored = items.findAll().getFirst();
        assertEquals(7L, stored.getSizeInBytes());
        assertEquals("Max", stored.getMetadata().get("author"));
        assertEquals("text/plain", stored.getMimeType());

        assertEquals(1, items.replaceIfUnchanged(item(21L, "application/pdf", "Erika", FIRST.plusSeconds(2)), read));
        assertEquals(0, items.replaceIfUnchanged(item(9L, "text/plain", "Max", FIRST.plusSeconds(3)), read));
        em.clear();
        stored = items.findAll().getFirst();
        assertEquals(21L, stored.getSizeInBytes());
        assertEquals("Erika", stored.getMetadata().get("author"));
        assertEquals("application/pdf", stored.getMimeType());
    }

    /** The entity stays in the persistence context, so only a query of its own shows the change of another transaction. */
    @Test
    void theVersionOfAProviderIsReadFromTheDatabase() {
        jdbc.update("""
                insert into storage_providers (id, storage_provider_definition_key, storage_provider_definition_version, name, description, type, lock_version)
                values (-2, 'test', 1, 'Test', '', 0, 3)
                """);
        var providers = new JpaRepositoryFactory(em).getRepository(StorageProviderRepository.class);
        assertEquals(3L, providers.findById(-2).orElseThrow().getLockVersion());
        jdbc.update("update storage_providers set lock_version = 4 where id = -2");

        assertEquals(Optional.of(4L), providers.findLockVersionForShare(-2));
        assertEquals(Optional.empty(), providers.findLockVersionForShare(-3));
    }

    private static StorageIndexItemEntity item(Long size, String mimeType, String author, Instant updated) {
        var metadata = StorageItemMetadata.empty();
        metadata.put("author", author);
        return new StorageIndexItemEntity(-1, StorageProviderType.Assets, "/a.pdf", false, "a.pdf", size, mimeType, false,
                metadata, updated, updated);
    }

    @Configuration(proxyBeanMethods = false)
    @EntityScan("de.aivot.prosuna.backend")
    static class Config {
        @Bean
        PostgresTestDatabase database() throws SQLException {
            return PostgresTestDatabase.create();
        }

        @Bean
        DataSource dataSource(PostgresTestDatabase database) {
            database.migrate(null);
            var source = (DriverManagerDataSource) database.dataSource();
            var properties = new Properties();
            // Like the connection URL in application.yml.
            properties.setProperty("stringtype", "unspecified");
            source.setConnectionProperties(properties);
            return source;
        }

        @Bean
        JsonMapper jsonMapper() {
            return JsonMapperTestUtils.createMapper();
        }
    }
}
