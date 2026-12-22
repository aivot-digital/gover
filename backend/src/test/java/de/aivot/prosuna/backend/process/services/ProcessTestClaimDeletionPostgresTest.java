package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.config.repositories.SystemConfigRepository;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessTestClaimRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.storage.services.StorageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.IsolationLevelDataSourceAdapter;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@EnabledIfEnvironmentVariable(named = "PROSUNA_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.flyway.enabled=false", "spring.test.database.replace=none"})
@ContextConfiguration(classes = ProcessTestClaimDeletionPostgresTest.Config.class)
@DirtiesContext
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ProcessTestClaimDeletionPostgresTest {
    @Autowired private ProcessTestClaimService claims;
    @Autowired private PostgresTestDatabase database;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private StorageService storage;
    @MockitoBean private ProcessVersionRepository versions;
    @MockitoBean private CaseNumberGeneratorService caseNumbers;

    @Test
    @Sql("/process/test-claim-deletion.sql")
    void endingSessionWaitsForWorkerAndRemovesItsChangesAndExistingEvidenceOnFirstAttempt() throws Exception {
        try (var executor = Executors.newSingleThreadExecutor();
             var worker = database.connect();
             var statement = worker.createStatement()) {
            worker.setAutoCommit(false);
            statement.execute("select id from process_instances where id = 42 for update");
            var deletion = executor.submit(() -> claims.delete(8));

            // Wait for the actual row lock conflict so the worker commits after the deletion's first read.
            await().atMost(10, TimeUnit.SECONDS).until(() -> {
                if (deletion.isDone()) deletion.get();
                try (var rows = statement.executeQuery("""
                        select exists (select from pg_locks
                            where not granted and pg_backend_pid() = any(pg_blocking_pids(pid)))
                        """)) {
                    rows.next();
                    return rows.getBoolean(1);
                }
            });
            statement.execute("""
                    insert into process_instance_tasks (id, access_key, process_instance_id, process_id, process_version, process_node_id)
                    values (17, 'task', 42, 1, 1, 1);
                    insert into process_instance_events (process_instance_id, process_instance_task_id, title)
                    values (42, 17, 'Task created');
                    insert into process_instance_attachment_sets (id, name, data_key, process_instance_id, process_instance_task_id)
                    values (2, 'Task', 'task', 42, 17);
                    insert into process_instance_attachments (key, file_name, original_file_name, attachment_set_id, process_instance_id,
                                                              process_instance_task_id, storage_provider_id, storage_path_from_root)
                    values (gen_random_uuid(), 'task.pdf', 'task.pdf', 2, 42, 17, 1, '/task.pdf');
                    """);
            worker.commit();
            assertEquals(8, deletion.get(10, TimeUnit.SECONDS).getId());
        }

        for (var table : List.of("process_test_claims", "process_instances", "process_instance_tasks",
                "process_instance_events", "process_instance_attachment_sets", "process_instance_attachments")) {
            assertEquals(0, jdbc.queryForObject("select count(*) from " + table, Integer.class), table);
        }
        verify(storage).deleteDocument(1, "/evidence.pdf");
        verify(storage).deleteDocument(1, "/task.pdf");
    }

    @Configuration(proxyBeanMethods = false)
    @EntityScan("de.aivot.prosuna.backend")
    @EnableJpaRepositories(basePackageClasses = ProcessInstanceRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = {
                    ProcessTestClaimRepository.class, ProcessInstanceRepository.class,
                    ProcessInstanceAttachmentRepository.class, ProcessInstanceAttachmentSetRepository.class}))
    @Import({ProcessTestClaimService.class, ProcessInstanceService.class})
    static class Config {
        @Bean
        PostgresTestDatabase database() throws SQLException {
            return PostgresTestDatabase.create();
        }

        @Bean
        DataSource dataSource(PostgresTestDatabase database) {
            database.migrate(null);
            // Reproduce the application's pool default on the isolated test database.
            var source = new IsolationLevelDataSourceAdapter();
            source.setTargetDataSource(database.dataSource());
            source.setIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
            return source;
        }

        @Bean
        ProcessInstanceAttachmentService attachments(ProcessInstanceAttachmentRepository attachments,
                                                     StorageService storage, ProcessInstanceRepository instances) {
            return new ProcessInstanceAttachmentService(attachments, storage, mock(SystemConfigRepository.class), instances);
        }

        @Bean
        JsonMapper jsonMapper() {
            return JsonMapperTestUtils.createMapper();
        }
    }
}
