package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.process.entities.ProcessModelSql;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.projections.ProcessInstanceStatusCountProjection;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfEnvironmentVariable(named = "PROSUNA_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.data.jpa.repositories.enabled=false", "spring.test.database.replace=none"})
@ContextConfiguration(classes = ProcessStatisticsPostgresTest.Config.class)
@DirtiesContext
class ProcessStatisticsPostgresTest {
    @Autowired private EntityManager em;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void countsRetainedInstancesAcrossVersionsAndSeparatesStartsAndEndings() {
        var instances = new JpaRepositoryFactory(em).getRepository(ProcessInstanceRepository.class);
        jdbc.execute("set local time zone 'Europe/Berlin'");
        jdbc.execute("""
                insert into departments (id, name, created, updated) values (1, 'Test', now(), now());
                insert into processes (id, internal_title, department_id, access_key, slug) values
                    (1, 'First', 1, gen_random_uuid(), 'first'), (2, 'Second', 1, gen_random_uuid(), 'second');
                insert into process_versions (process_id, process_version, public_title) values (1, 1, 'First');
                update process_versions set status = 1 where process_id = 1;
                insert into process_versions (process_id, process_version, public_title) values
                    (1, 2, 'First'), (2, 1, 'Second');
                insert into process_nodes (id, process_id, process_version, data_key, process_node_definition_key, process_node_definition_version)
                    values (1, 1, 1, 'start', 'test', 1), (2, 1, 2, 'start', 'test', 1), (3, 2, 1, 'start', 'test', 1);
                insert into users (id) values ('tester');
                insert into process_test_claims (id, access_key, process_id, process_version, owning_user_id)
                    values (1, 'claim', 1, 2, 'tester');
                insert into process_instances (case_number, access_key, process_id, initial_process_version, initial_node_id,
                                               status, started, finished, created_for_test_claim_id) values
                    ('a', 'a', 1, 1, 1, 3, '2026-03-27', '2026-03-29 21:59:59Z', null),
                    ('b', 'b', 1, 2, 2, 4, '2026-03-28 23:00Z', '2026-03-28 23:30Z', null),
                    ('c', 'c', 1, 2, 2, 1, '2026-03-29 22:00Z', null, null),
                    ('d', 'd', 1, 2, 2, 3, '2026-03-29', '2026-03-29', 1),
                    ('e', 'e', 2, 1, 3, 5, '2026-03-29', null, null)
                """);

        var date = LocalDate.of(2026, 3, 29);
        var days = instances.getProcessActivity(1, date.minusDays(1), date, "day", 1, 3, 4);
        assertEquals(2, days.size());
        assertEquals(0, days.getFirst().getStarted());
        assertEquals(date, days.getLast().getPeriodStart());
        assertEquals(1, days.getLast().getStarted());
        assertEquals(0, days.getLast().getStillRunning());
        assertEquals(1, days.getLast().getCompleted());
        assertEquals(1, days.getLast().getAborted());
        assertEquals(Map.of(ProcessInstanceStatus.Completed, 1L, ProcessInstanceStatus.Aborted, 1L,
                        ProcessInstanceStatus.Running, 1L),
                instances.countCurrentInstances(1).stream().collect(Collectors.toMap(
                        ProcessInstanceStatusCountProjection::getStatus, ProcessInstanceStatusCountProjection::getTotal)));
        assertEquals(4, instances.countCurrentInstances(null).stream().mapToLong(ProcessInstanceStatusCountProjection::getTotal).sum());

        var month = instances.getProcessActivity(null, date, date, "month", 1, 3, 4).getFirst();
        assertEquals(date, month.getPeriodStart());
        assertEquals(date, month.getPeriodEnd());
        assertEquals(2, month.getStarted());
        assertEquals(1, month.getAborted());
        assertEquals(0, month.getStillRunning());

        var nextDay = date.plusDays(1);
        assertEquals(1, instances.getProcessActivity(1, nextDay, nextDay, "day", 1, 3, 4).getFirst().getStillRunning());
        jdbc.update("update process_instances set status = 3, finished = '2026-04-02' where case_number = 'c'");
        var afterCompletion = instances.getProcessActivity(null, nextDay, nextDay, "day", 1, 3, 4).getFirst();
        assertEquals(1, afterCompletion.getStarted());
        assertEquals(0, afterCompletion.getStillRunning());
        assertEquals(0, afterCompletion.getCompleted());

        jdbc.update("delete from process_instances where case_number = 'a'");
        assertEquals(0, instances.getProcessActivity(null, date, date, "day", 1, 3, 4).getFirst().getCompleted());
    }

    @Test
    void migrationOnlyGrantsStatisticsToTheConfiguredFullAccessRole() {
        assertEquals(List.of("Full"), jdbc.queryForList(
                "select name from system_roles where 'process_definition.statistics' = any(permissions)", String.class));
    }

    @Configuration(proxyBeanMethods = false)
    @EntityScan("de.aivot.prosuna.backend")
    static class Config {
        @Bean
        PostgresTestDatabase database() throws SQLException {
            return PostgresTestDatabase.create();
        }

        @Bean
        DataSource dataSource(PostgresTestDatabase database) throws SQLException {
            database.migrate("1.15.0");
            try (var connection = database.connect()) {
                var sql = new ProcessModelSql(connection);
                sql.execute("""
                        insert into system_roles (id, name, permissions) values
                            (10, 'Full', '{process_definition.read,process_instance.read}'),
                            (11, 'Custom', '{process_definition.read,process_instance.read}')
                        """);
                sql.execute("insert into system_configs (key, value) values ('system_roles.most_privileged_role', '10')");
            }
            database.migrate(null);
            return database.dataSource();
        }

        @Bean
        JsonMapper jsonMapper() {
            return JsonMapperTestUtils.createMapper();
        }
    }
}
