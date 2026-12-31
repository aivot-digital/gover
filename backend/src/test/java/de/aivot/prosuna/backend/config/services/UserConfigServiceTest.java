package de.aivot.prosuna.backend.config.services;

import de.aivot.prosuna.backend.config.entities.UserConfigEntity;
import de.aivot.prosuna.backend.config.enums.ConfigType;
import de.aivot.prosuna.backend.config.filters.UserConfigFilter;
import de.aivot.prosuna.backend.config.models.UserConfigDefinition;
import de.aivot.prosuna.backend.config.repositories.UserConfigRepository;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.mail.config.ProcessNotificationInstanceAssignmentChangedUserConfigDefinition;
import de.aivot.prosuna.backend.mail.config.ProcessNotificationTaskAssignedUserConfigDefinition;
import de.aivot.prosuna.backend.mail.config.SubmissionNotificationAssignedUserConfigDefinition;
import jakarta.annotation.Nonnull;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Runs the list against a real table, so the stored values are matched by the queries of the repository and not by
 * a stubbed answer.
 */
@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.data.jpa.repositories.enabled=false",
        "spring.jpa.properties.hibernate.connection.url=jdbc:h2:mem:user-configs;NON_KEYWORDS=KEY,VALUE",
        "spring.jpa.properties.hibernate.connection.username=sa", "spring.jpa.properties.hibernate.connection.password=",
        "spring.jpa.properties.hibernate.connection.driver_class=org.h2.Driver"})
@ContextConfiguration(classes = UserConfigServiceTest.Config.class)
class UserConfigServiceTest {
    private static final String PRIVATE_KEY = "test.notification.private";
    private static final String PUBLIC_KEY = "test.notification.public";
    private static final String DEFAULT_VALUE = "default";

    @Autowired
    private EntityManager em;
    private UserConfigService service;

    @BeforeEach
    void setup() {
        sql("drop table if exists user_configs");
        sql("""
                create table user_configs (user_id varchar(36), key varchar(64), value text, public_config boolean,
                    primary key (user_id, key))
                """);
        sql("""
                insert into user_configs values
                    ('user', 'test.notification.private', 'stored private', false),
                    ('user', 'test.notification.public', 'stored public', true),
                    ('other', 'test.notification.private', 'private of other', false)
                """);

        service = new UserConfigService(
                new JpaRepositoryFactory(em).getRepository(UserConfigRepository.class),
                List.of(new TestUserConfigDefinition(PRIVATE_KEY, false), new TestUserConfigDefinition(PUBLIC_KEY, true))
        );
    }

    @Test
    void listReturnsTheStoredValuesOfTheUser() {
        assertEquals(
                Map.of(PRIVATE_KEY, "stored private", PUBLIC_KEY, "stored public"),
                list(UserConfigFilter.create().setUserId("user"))
        );
    }

    @Test
    void listReturnsTheStoredValuesForDefinitionsMatchedByAPartOfTheirKey() {
        // Without the stored values, the default of the definitions would be returned.
        assertEquals(
                Map.of(PRIVATE_KEY, "stored private", PUBLIC_KEY, "stored public"),
                list(UserConfigFilter.create().setUserId("user").setKey("Notification"))
        );
        assertEquals(
                Map.of(PRIVATE_KEY, "stored private"),
                list(UserConfigFilter.create().setUserId("user").setKey("PRIVATE"))
        );
    }

    @Test
    void listReturnsTheDefaultValueWhereTheUserHasStoredNothing() {
        assertEquals(
                Map.of(PRIVATE_KEY, "private of other", PUBLIC_KEY, DEFAULT_VALUE),
                list(UserConfigFilter.create().setUserId("other"))
        );
        assertEquals(
                Map.of(PRIVATE_KEY, DEFAULT_VALUE, PUBLIC_KEY, DEFAULT_VALUE),
                list(UserConfigFilter.create().setUserId("unknown").setKey("notification"))
        );
    }

    @Test
    void listOfPublicConfigsLeavesOutTheNonPublicValues() {
        assertEquals(
                Map.of(PUBLIC_KEY, "stored public"),
                list(UserConfigFilter.create().setUserId("user").setPublicConfig(true))
        );
        assertEquals(
                Map.of(PUBLIC_KEY, "stored public"),
                list(UserConfigFilter.create().setUserId("user").setPublicConfig(true).setKey("notification"))
        );
        assertEquals(
                Map.of(),
                list(UserConfigFilter.create().setUserId("user").setPublicConfig(true).setKey("private"))
        );
    }

    @Test
    void partialKeySearchPreservesStoredAndDefaultValuesAcrossPages() throws Exception {
        var task = new ProcessNotificationTaskAssignedUserConfigDefinition();
        var instance = new ProcessNotificationInstanceAssignmentChangedUserConfigDefinition();
        var submission = new SubmissionNotificationAssignedUserConfigDefinition();
        service = new UserConfigService(
                new JpaRepositoryFactory(em).getRepository(UserConfigRepository.class),
                List.of(task, instance, submission)
        );
        service.save(task.getKey(), "user", new UserConfigEntity().setValue("app"));
        service.save(instance.getKey(), "user", new UserConfigEntity().setValue("mail"));
        var all = list(UserConfigFilter.create().setUserId("user"));
        assertEquals(Map.of(task.getKey(), "app", instance.getKey(), "mail",
                submission.getKey(), submission.serializeValueToDB(submission.getDefaultValue())), all);

        for (var fragment : List.of("process", "PROCESS", "mail.notification", "assign")) {
            var expected = all.entrySet().stream()
                    .filter(entry -> entry.getKey().contains(fragment.toLowerCase(java.util.Locale.ROOT)))
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
            assertEquals(expected, list(UserConfigFilter.create().setUserId("user").setKey(fragment)));
        }
        for (var key : all.keySet()) {
            var fragment = key.substring(3, key.length() - 2);
            assertEquals(all.get(key), list(UserConfigFilter.create().setUserId("user").setKey(fragment)).get(key));
        }

        var filter = UserConfigFilter.create().setUserId("user").setKey("process");
        var paged = new java.util.HashMap<String, String>();
        for (int page = 0; page < 2; page++) {
            var result = service.list(PageRequest.of(page, 1), filter);
            assertEquals(2, result.getTotalPages());
            assertEquals(1, result.getNumberOfElements());
            var config = result.getContent().getFirst();
            paged.put(config.getKey(), config.getValue());
        }
        assertEquals(list(filter), paged);
    }

    @Test
    void unmatchedPartialKeyReturnsAnEmptyPage() {
        var filter = UserConfigFilter.create().setUserId("user").setKey("gibt-es-nicht");
        var result = service.list(PageRequest.of(0, 100), filter);
        assertEquals(0, result.getTotalElements());
        assertEquals(List.of(), result.getContent());
    }

    private Map<String, String> list(UserConfigFilter filter) {
        return service
                .list(PageRequest.of(0, 10), filter)
                .stream()
                .collect(Collectors.toMap(UserConfigEntity::getKey, UserConfigEntity::getValue));
    }

    private void sql(String statement) {
        em.createNativeQuery(statement).executeUpdate();
    }

    private record TestUserConfigDefinition(@Nonnull String key, boolean publicConfig) implements UserConfigDefinition {
        @Nonnull
        @Override
        public String getKey() {
            return key;
        }

        @Nonnull
        @Override
        public ConfigType getType() {
            return ConfigType.TEXT;
        }

        @Nonnull
        @Override
        public String getCategory() {
            return "Test";
        }

        @Nonnull
        @Override
        public String getLabel() {
            return "Text config";
        }

        @Nonnull
        @Override
        public String getDescription() {
            return "Text config for tests";
        }

        @Nonnull
        @Override
        public Boolean isPublicConfig() {
            return publicConfig;
        }

        @Override
        public Object getDefaultValue() {
            return DEFAULT_VALUE;
        }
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
