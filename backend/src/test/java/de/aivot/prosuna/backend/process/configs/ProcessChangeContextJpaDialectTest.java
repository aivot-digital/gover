package de.aivot.prosuna.backend.process.configs;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.process.entities.ProcessChangeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessChangeActorType;
import de.aivot.prosuna.backend.process.enums.ProcessChangeEntityType;
import de.aivot.prosuna.backend.process.enums.ProcessChangeOperation;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs real JPA transactions on PostgreSQL to check that the change history triggers receive the context of the
 * request. See {@link PostgresTestDatabase} for the configuration.
 */
class ProcessChangeContextJpaDialectTest {
    private static PostgresTestDatabase database;
    private static LocalContainerEntityManagerFactoryBean factoryBean;
    private static EntityManagerFactory entityManagerFactory;
    private static JpaTransactionManager transactionManager;
    private static int departmentId;

    @BeforeAll
    static void setUp() throws SQLException {
        database = PostgresTestDatabase.create();
        database.migrate(null);

        factoryBean = new LocalContainerEntityManagerFactoryBean();
        factoryBean.setDataSource(database.dataSource());
        factoryBean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factoryBean.setManagedTypes(PersistenceManagedTypes.of(ProcessChangeEntity.class.getName()));
        factoryBean.setJpaPropertyMap(Map.of(
                // Same schema check and naming as the application, so the entity mapping is verified as well.
                "hibernate.hbm2ddl.auto", "validate",
                "hibernate.physical_naming_strategy", "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"
        ));
        ProcessChangeHistoryConfiguration
                .processChangeContextJpaDialectPostProcessor()
                .postProcessBeforeInitialization(factoryBean, "entityManagerFactory");
        factoryBean.afterPropertiesSet();

        entityManagerFactory = factoryBean.getObject();
        transactionManager = new JpaTransactionManager(entityManagerFactory);

        departmentId = inTransaction(() -> ((Number) entityManager()
                .createNativeQuery("insert into departments (name, created, updated) values ('Bauamt Musterstadt', now(), now()) returning id")
                .getSingleResult()).intValue());
    }

    @AfterAll
    static void tearDown() throws SQLException {
        if (factoryBean != null) {
            factoryBean.destroy();
        }
        if (database != null) {
            database.close();
        }
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    @Test
    void transactionManagerUsesTheDialect() {
        assertInstanceOf(ProcessChangeContextJpaDialect.class, transactionManager.getJpaDialect());
    }

    @Test
    void attributesAllTransactionsOfARequestToOneChangeSet() {
        var request = new MockHttpServletRequest("POST", "/api/processes/import/");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/processes/import/");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var jwt = Jwt.withTokenValue("token").header("alg", "none").claim("sub", "user-1").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        // An import saves the process and its version in separate transactions.
        var processId = inTransaction(ProcessChangeContextJpaDialectTest::createProcess);
        inTransaction(() -> createDraft(processId));

        var changes = changesOf(processId);
        assertEquals(2, changes.size());
        assertEquals(changes.get(0).getChangeSetId(), changes.get(1).getChangeSetId());
        for (var change : changes) {
            assertEquals(ProcessChangeActorType.USER, change.getActorType());
            assertEquals("user-1", change.getActorId());
            assertEquals("POST /api/processes/import/", change.getRequestRoute());
        }

        var process = changes.getFirst();
        assertEquals(ProcessChangeEntityType.PROCESS, process.getEntityType());
        assertEquals(ProcessChangeOperation.INSERT, process.getOperation());
        assertEquals(List.of(), process.getChangedColumns());
        assertEquals("Antrag Musterstadt", process.getRowData().get("internal_title"));
    }

    @Test
    void attributesBackgroundWorkToTheSystemPerTransaction() {
        var processId = inTransaction(ProcessChangeContextJpaDialectTest::createProcess);
        inTransaction(() -> createDraft(processId));

        var changes = changesOf(processId);
        assertEquals(2, changes.size());
        assertTrue(changes.stream().allMatch(change -> change.getActorType() == ProcessChangeActorType.SYSTEM));
        assertNotEquals(changes.get(0).getChangeSetId(), changes.get(1).getChangeSetId());
    }

    private static int createProcess() {
        return ((Number) entityManager()
                .createNativeQuery("insert into processes (internal_title, department_id, access_key, slug) " +
                        "values ('Antrag Musterstadt', :departmentId, gen_random_uuid(), 'antrag-' || gen_random_uuid()) returning id")
                .setParameter("departmentId", departmentId)
                .getSingleResult()).intValue();
    }

    private static Object createDraft(int processId) {
        return entityManager()
                .createNativeQuery("insert into process_versions (process_id, process_version, status, public_title) " +
                        "values (:processId, 1, 0, 'Antrag')")
                .setParameter("processId", processId)
                .executeUpdate();
    }

    private static List<ProcessChangeEntity> changesOf(int processId) {
        var readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        return readOnly.execute(status -> entityManager()
                .createQuery("select c from ProcessChangeEntity c where c.processId = :processId order by c.id", ProcessChangeEntity.class)
                .setParameter("processId", processId)
                .getResultList());
    }

    private static <T> T inTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    private static EntityManager entityManager() {
        return EntityManagerFactoryUtils.getTransactionalEntityManager(entityManagerFactory);
    }
}
