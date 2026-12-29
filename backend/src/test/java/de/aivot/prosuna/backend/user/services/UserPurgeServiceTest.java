package de.aivot.prosuna.backend.user.services;

import de.aivot.prosuna.backend.config.repositories.UserConfigRepository;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.department.repositories.DepartmentMembershipRepository;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.search.repositories.SearchRecentItemRepository;
import de.aivot.prosuna.backend.teams.repositories.TeamMembershipRepository;
import de.aivot.prosuna.backend.user.repositories.UserApiKeyRepository;
import de.aivot.prosuna.backend.user.repositories.UserDeputyRepository;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Runs the purge against real tables, so the derived delete queries and the masked values that must pass the
 * entity validation are checked, and only rows of the purged account disappear.
 */
@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.data.jpa.repositories.enabled=false",
        "spring.jpa.properties.hibernate.connection.url=jdbc:h2:mem:user-purge;NON_KEYWORDS=KEY,VALUE",
        "spring.jpa.properties.hibernate.connection.username=sa", "spring.jpa.properties.hibernate.connection.password=",
        "spring.jpa.properties.hibernate.connection.driver_class=org.h2.Driver"})
@ContextConfiguration(classes = UserPurgeServiceTest.Config.class)
class UserPurgeServiceTest {
    private static final List<String> USER_TABLES = List.of(
            "user_api_keys", "team_memberships", "department_memberships", "user_configs", "search_recent_items");

    @Autowired
    private EntityManager em;
    private UserRepository users;
    private UserPurgeService service;

    @BeforeEach
    void setup() {
        for (var table : List.of("users", "user_deputies", "user_api_keys", "team_memberships", "department_memberships",
                "user_configs", "search_recent_items", "process_instances", "process_instance_tasks")) {
            sql("drop table if exists " + table);
        }
        sql("""
                create table users (id varchar(36) primary key, email varchar(255), first_name varchar(255),
                    last_name varchar(255), full_name varchar(511), enabled boolean, verified boolean,
                    deleted_in_idp boolean, system_role_id int, lock_version bigint default 0 not null)
                """);
        sql("""
                create table user_deputies (id int primary key, original_user_id varchar(36), deputy_user_id varchar(36),
                    from_date date, until_date date, lock_version bigint default 0 not null)
                """);
        sql("""
                create table user_api_keys (id int primary key, user_id varchar(36), name varchar(255),
                    created timestamp with time zone, expiration timestamp with time zone, key_hash varchar(64))
                """);
        sql("""
                create table team_memberships (id int primary key, team_id int, user_id varchar(36),
                    created timestamp with time zone, updated timestamp with time zone, lock_version bigint default 0 not null)
                """);
        sql("""
                create table department_memberships (id int primary key, department_id int, user_id varchar(36),
                    created timestamp with time zone, updated timestamp with time zone, lock_version bigint default 0 not null)
                """);
        sql("""
                create table user_configs (user_id varchar(36), key varchar(64), value text, public_config boolean,
                    primary key (user_id, key))
                """);
        sql("""
                create table search_recent_items (id bigint primary key, user_id varchar(36), origin_table varchar(64),
                    item_id text, created timestamp with time zone, last_accessed timestamp with time zone)
                """);

        // Only the columns the open work check reads.
        sql("create table process_instances (id bigint primary key, assigned_user_id varchar(36), status smallint)");
        sql("create table process_instance_tasks (id bigint primary key, assigned_user_id varchar(36), status smallint)");

        sql("""
                insert into users values
                    ('gone', 'max@example.org', 'Max', 'Mustermann', 'Max Mustermann', true, true, false, 1, 0),
                    ('kept', 'erika@example.org', 'Erika', 'Beispiel', 'Erika Beispiel', true, true, false, 1, 0),
                    ('other', 'robin@example.org', 'Robin', 'Muster', 'Robin Muster', true, true, false, 2, 0)
                """);
        sql("""
                insert into user_deputies values
                    (1, 'gone', 'kept', current_date, null, 0),
                    (2, 'kept', 'gone', current_date, null, 0),
                    (3, 'kept', 'other', current_date, null, 0)
                """);
        sql("insert into user_api_keys values (1, 'gone', 'Fachsystem', now(), now(), 'a'), (2, 'kept', 'Fachsystem', now(), now(), 'b')");
        sql("insert into team_memberships values (1, 6, 'gone', now(), now(), 0), (2, 6, 'kept', now(), now(), 0)");
        sql("insert into department_memberships values (1, 5, 'gone', now(), now(), 0), (2, 5, 'kept', now(), now(), 0)");
        sql("insert into user_configs values ('gone', 'theme', 'dark', false), ('kept', 'theme', 'dark', false)");
        sql("insert into search_recent_items values (1, 'gone', 'processes', '1', now(), now()), (2, 'kept', 'processes', '1', now(), now())");

        var factory = new JpaRepositoryFactory(em);
        users = factory.getRepository(UserRepository.class);
        service = new UserPurgeService(
                users,
                factory.getRepository(UserApiKeyRepository.class),
                factory.getRepository(UserDeputyRepository.class),
                factory.getRepository(TeamMembershipRepository.class),
                factory.getRepository(DepartmentMembershipRepository.class),
                factory.getRepository(UserConfigRepository.class),
                factory.getRepository(SearchRecentItemRepository.class),
                factory.getRepository(ProcessInstanceRepository.class),
                factory.getRepository(ProcessInstanceTaskRepository.class)
        );
    }

    @Test
    void purgeRemovesAccessAndMasksTheKeptRow() {
        service.purge(users.findById("gone").orElseThrow());
        em.flush();
        em.clear();

        assertOnlyAccessOfGoneRemoved();

        var purged = users.findById("gone").orElseThrow();
        assertEquals("M******", purged.getFirstName());
        assertEquals("M******", purged.getLastName());
        assertEquals("m******@example.org", purged.getEmail());
        assertEquals(false, purged.getEnabled());
        assertEquals(true, purged.getDeletedInIdp());
        assertEquals(false, purged.getVerified());
        assertEquals(null, purged.getSystemRoleId());
        assertEquals("Erika", users.findById("kept").orElseThrow().getFirstName());
    }

    @Test
    void revokeAccessRemovesAccessButKeepsTheAccountIdentifiable() {
        service.revokeAccess(users.findById("gone").orElseThrow());
        em.flush();
        em.clear();

        assertOnlyAccessOfGoneRemoved();

        var revoked = users.findById("gone").orElseThrow();
        assertEquals("Max", revoked.getFirstName());
        assertEquals("Mustermann", revoked.getLastName());
        assertEquals("max@example.org", revoked.getEmail());
        assertEquals(false, revoked.getEnabled());
        assertEquals(false, revoked.getDeletedInIdp());
        assertEquals(true, revoked.getVerified());
        assertEquals(null, revoked.getSystemRoleId());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "update users set enabled = true where id = 'bare'",
            "update users set system_role_id = 1 where id = 'bare'",
            "insert into user_api_keys values (3, 'bare', 'Fachsystem', now(), now(), 'c')",
            "insert into user_deputies values (4, 'bare', 'kept', current_date, null, 0)",
            "insert into user_deputies values (4, 'kept', 'bare', current_date, null, 0)",
            "insert into team_memberships values (3, 6, 'bare', now(), now(), 0)",
            "insert into department_memberships values (3, 5, 'bare', now(), now(), 0)"
    })
    void revokeAccessReportsWhetherTheAccountStillHadAccess(String grantAccess) {
        sql("insert into users values ('bare', 'kim@example.org', 'Kim', 'Muster', 'Kim Muster', false, true, false, null, 0)");
        sql("insert into user_configs values ('bare', 'theme', 'dark', false)");
        assertEquals(false, revokeAccessOfBare());

        sql(grantAccess);
        assertEquals(true, revokeAccessOfBare());
        assertEquals(false, revokeAccessOfBare());
    }

    private boolean revokeAccessOfBare() {
        var hadAccess = service.revokeAccess(users.findById("bare").orElseThrow());
        em.flush();
        em.clear();
        return hadAccess;
    }

    /** Automatic executions are left out, because they never have an assignee. */
    @ParameterizedTest
    @EnumSource(value = ProcessTaskStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "Executing")
    void onlyUnfinishedTasksCountAsOpen(ProcessTaskStatus status) {
        sql("insert into process_instance_tasks values (1, 'gone', " + status.getDatabaseValue() + ")");

        assertEquals(!status.isTerminal(), service.hasOpenTasks("gone"));
        assertEquals(false, service.hasOpenTasks("kept"));
    }

    @ParameterizedTest
    @EnumSource(ProcessInstanceStatus.class)
    void onlyUnfinishedInstancesCountAsOpen(ProcessInstanceStatus status) {
        sql("insert into process_instances values (1, 'gone', " + status.ordinal() + ")");

        var finished = status == ProcessInstanceStatus.Completed || status == ProcessInstanceStatus.Aborted;
        assertEquals(!finished, service.hasOpenInstances("gone"));
        assertEquals(false, service.hasOpenInstances("kept"));
    }

    private void assertOnlyAccessOfGoneRemoved() {
        for (var table : USER_TABLES) {
            assertEquals(0, count(table, "user_id = 'gone'"), table);
            assertEquals(1, count(table, "user_id = 'kept'"), table);
        }
        assertEquals(0, count("user_deputies", "original_user_id = 'gone' or deputy_user_id = 'gone'"));
        assertEquals(1, count("user_deputies", "original_user_id = 'kept' and deputy_user_id = 'other'"));
    }

    private long count(String table, String condition) {
        return ((Number) em.createNativeQuery("select count(*) from " + table + " where " + condition).getSingleResult()).longValue();
    }

    private void sql(String statement) {
        em.createNativeQuery(statement).executeUpdate();
    }

    @Configuration(proxyBeanMethods = false)
    @EntityScan("de.aivot.prosuna.backend")
    static class Config {
        @Bean
        JsonMapper jsonMapper() {
            return JsonMapperTestUtils.createMapper();
        }
    }
}
