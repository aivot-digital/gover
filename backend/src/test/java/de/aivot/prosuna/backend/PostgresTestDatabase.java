package de.aivot.prosuna.backend;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Assumptions;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Throwaway PostgreSQL database for tests of database logic that H2 cannot run, such as PL/pgSQL triggers and the
 * Flyway migrations.
 * <p>
 * Configure a PostgreSQL 18 server with {@code PROSUNA_TEST_DB_URL} (for example
 * {@code jdbc:postgresql://localhost:5432/postgres}), {@code PROSUNA_TEST_DB_USERNAME} and
 * {@code PROSUNA_TEST_DB_PASSWORD}. The user needs the right to create databases. Each instance creates its own
 * database and drops it on {@link #close()}, so existing data on the server stays untouched. Without the URL the tests
 * are skipped, except in CI, where a missing configuration must not go unnoticed.
 */
public final class PostgresTestDatabase implements AutoCloseable {
    private static final Pattern DATABASE_IN_URL = Pattern.compile("^(jdbc:postgresql://[^/]+/)([^?]*)(.*)$");

    private final String serverUrl;
    private final String url;
    private final String username;
    private final String password;
    private final String name;

    private PostgresTestDatabase(String serverUrl, String username, String password) throws SQLException {
        var matcher = DATABASE_IN_URL.matcher(serverUrl);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("PROSUNA_TEST_DB_URL must look like jdbc:postgresql://host:port/database");
        }

        this.serverUrl = serverUrl;
        this.username = username;
        this.password = password;
        this.name = "prosuna_test_" + UUID.randomUUID().toString().replace("-", "");
        this.url = matcher.group(1) + name + matcher.group(3);

        try (var connection = DriverManager.getConnection(serverUrl, username, password);
             var statement = connection.createStatement()) {
            statement.execute("create database " + name);
        }
    }

    @Nonnull
    public static PostgresTestDatabase create() throws SQLException {
        var serverUrl = System.getenv("PROSUNA_TEST_DB_URL");
        if (serverUrl == null || serverUrl.isBlank()) {
            if ("true".equalsIgnoreCase(System.getenv("CI"))) {
                fail("PROSUNA_TEST_DB_URL is not set. The PostgreSQL tests must run in CI.");
            }
            Assumptions.abort("PROSUNA_TEST_DB_URL is not set, so the PostgreSQL tests are skipped.");
        }

        return new PostgresTestDatabase(
                serverUrl,
                System.getenv().getOrDefault("PROSUNA_TEST_DB_USERNAME", "prosuna"),
                System.getenv().getOrDefault("PROSUNA_TEST_DB_PASSWORD", "prosuna")
        );
    }

    /**
     * Runs the application's Flyway migrations up to the given version, or all of them if it is {@code null}.
     */
    public void migrate(@Nullable String targetVersion) {
        var configuration = Flyway.configure()
                .dataSource(url, username, password)
                .locations("classpath:db/migration");
        if (targetVersion != null) {
            configuration.target(targetVersion);
        }
        configuration.load().migrate();
    }

    @Nonnull
    public Connection connect() throws SQLException {
        return DriverManager.getConnection(url, username, password);
    }

    @Nonnull
    public DataSource dataSource() {
        return new DriverManagerDataSource(url, username, password);
    }

    /**
     * Entity manager factory on this database with the application's schema check and naming, so the mappings of the
     * given entities are verified as well. The caller initializes it with {@code afterPropertiesSet()}.
     */
    @Nonnull
    public LocalContainerEntityManagerFactoryBean entityManagerFactoryBean(@Nonnull Class<?>... managedTypes) {
        var factoryBean = new LocalContainerEntityManagerFactoryBean();
        factoryBean.setDataSource(dataSource());
        factoryBean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factoryBean.setManagedTypes(PersistenceManagedTypes.of(
                Arrays.stream(managedTypes).map(Class::getName).toList(), List.of()));
        factoryBean.setJpaPropertyMap(Map.of(
                "hibernate.hbm2ddl.auto", "validate",
                "hibernate.physical_naming_strategy", "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"
        ));
        return factoryBean;
    }

    @Override
    public void close() throws SQLException {
        try (var connection = DriverManager.getConnection(serverUrl, username, password);
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + name + " with (force)");
        }
    }
}
