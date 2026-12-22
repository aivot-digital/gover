package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.manual.ManualTriggerNodeV1;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_TRIGGER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest(showSql = false, properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.data.jpa.repositories.enabled=false", "spring.test.database.replace=none",
        "spring.datasource.url=jdbc:h2:mem:published-triggers;MODE=PostgreSQL",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver"})
@ContextConfiguration(classes = PublishedTriggerRepositoryTest.Config.class)
public class PublishedTriggerRepositoryTest {
    @Autowired
    private EntityManager em;
    @Autowired
    private JdbcTemplate jdbc;
    private PublishedTriggerRepository triggers;
    private final ManualTriggerNodeV1 definition = new ManualTriggerNodeV1();

    @BeforeEach
    void setUp() {
        triggers = new JpaRepositoryFactory(em).getRepository(PublishedTriggerRepository.class);
        jdbc.execute("create alias if not exists word_similarity for 'de.aivot.prosuna.backend.process.repositories.PublishedTriggerRepositoryTest.wordSimilarity'");
        jdbc.execute("create alias if not exists jsonb_extract_path_text for \"de.aivot.prosuna.backend.process.repositories.PublishedTriggerRepositoryTest.jsonbExtractPathText\"");
        jdbc.execute("create table if not exists processes(id int, published_version int, internal_title varchar)");
        jdbc.execute("""
                create table if not exists process_nodes(id int, process_id int, process_version int, name varchar,
                    description varchar, process_node_definition_key varchar, process_node_definition_version int,
                    configuration varchar default '{}')
                """);
        jdbc.execute("""
                create table if not exists v_potential_process_instance_access(process_id int, process_version int,
                    user_id varchar, user_is_enabled boolean, permissions varchar array)
                """);
        jdbc.update("insert into processes values(1, 2, 'A'), (2, 1, 'B')");
        jdbc.update("""
                insert into process_nodes (id, process_id, process_version, name, description, process_node_definition_key, process_node_definition_version) values
                (10,1,2,'Telefon','Anruf',?,1), (11,1,2,'Post',null,?,1),
                (12,1,3,'Entwurf',null,?,1), (13,1,2,'Andere Version',null,?,2),
                (14,1,2,'Anderer Typ',null,'other',1), (20,2,1,'Post',null,?,1)
                """, definition.getKey(), definition.getKey(), definition.getKey(), definition.getKey(), definition.getKey());
        jdbc.update("update process_nodes set configuration = ? where id = 10", """
                {"icon":{"type":"Literal","value":"call"},"ui_definition":{"type":"Literal","value":{"id":"start"}}}
                """);
        jdbc.update("""
                insert into v_potential_process_instance_access values
                (1,2,'staff',true,array[cast(? as varchar)]), (1,2,'staff',true,array[cast(? as varchar)]),
                (2,2,'staff',true,array[cast(? as varchar)]), (2,1,'staff',true,array['process_instance.read']),
                (2,1,'someone',true,array[cast(? as varchar)]), (2,1,'staff',false,array[cast(? as varchar)])
                """, PROCESS_INSTANCE_TRIGGER, PROCESS_INSTANCE_TRIGGER, PROCESS_INSTANCE_TRIGGER, PROCESS_INSTANCE_TRIGGER, PROCESS_INSTANCE_TRIGGER);
    }

    public static String jsonbExtractPathText(String json, String field, String property) {
        var input = new org.json.JSONObject(json).optJSONObject(field);
        return input == null ? null : input.optString(property, null);
    }

    // H2 has no pg_trgm. Simulate a high-scoring fuzzy match to verify direct hits still come first.
    public static float wordSimilarity(String search, String text) {
        return switch (search) {
            case "Telefon" -> "A Post".equals(text) ? 0.9f : 0f;
            case "Version 1" -> 0.3f;
            case "BÜRGER" -> 0.1f;
            default -> 0f;
        };
    }

    @Test
    void onlyListsEffectiveGrantsForThisUserAndVersionAndRechecksOneId() {
        assertEquals(List.of(11, 10), ids(false, ""));
        assertEquals(List.of(new PublishedTriggerRepository.Option(10, "A", 2, "Telefon", "Anruf", "call")),
                page(false, "ANRUF", 0, 12).getContent());
        assertTrue(triggers.isAvailable(definition.getKey(), 1, 10, "staff", PROCESS_INSTANCE_TRIGGER, false));
        assertFalse(triggers.isAvailable(definition.getKey(), 1, 20, "staff", PROCESS_INSTANCE_TRIGGER, false));
        assertTrue(triggers.isAvailable(definition.getKey(), 1, 20, "staff", PROCESS_INSTANCE_TRIGGER, true));
        jdbc.update("update processes set published_version = null where id = 1");
        assertTrue(ids(false, "").isEmpty());
        assertFalse(triggers.isAvailable(definition.getKey(), 1, 10, "staff", PROCESS_INSTANCE_TRIGGER, true));
    }

    @Test
    void systemGrantStillRequiresPublicationAndMatchingDefinition() {
        assertEquals(List.of(11, 10, 20), ids(true, ""));
    }

    @Test
    void filtersBeforeCountingAndPagingAndDoesNotDuplicateOverlappingGrants() {
        var first = page(false, "poST", 0, 1);
        assertEquals(1, first.getTotalElements());
        assertEquals(11, first.getContent().getFirst().id());
        assertTrue(page(false, "poST", 1, 1).isEmpty());
        var second = page(true, "poST", 1, 1);
        assertEquals(2, second.getTotalPages());
        assertEquals(2, second.getTotalElements());
        assertEquals(20, second.getContent().getFirst().id());
        assertEquals(2, page(false, "", 0, 1).getTotalElements());
    }

    @Test
    void searchesProcessTitleVersionAndFallbackNameAndTreatsWildcardsLiterally() {
        jdbc.update("update processes set internal_title = 'Bürgerbüro' where id = 1");
        jdbc.update("update process_nodes set name = null, description = '100%_ok' where id = 10");
        assertEquals(List.of(10, 11), ids(true, "BÜRGER"));
        assertEquals(List.of(10, 11), ids(true, "Version 2"));
        assertTrue(ids(false, "Version 1").isEmpty());
        assertEquals(List.of(10), ids(true, "%_"));
        assertEquals("Manueller Start", page(false, "manueller", 0, 12).getContent().getFirst().name());
    }

    @Test
    void aVersionLabelMatchesTheWholeVersionNumberBeforePagination() {
        jdbc.update("update processes set published_version = 10 where id = 1");
        jdbc.update("update process_nodes set process_version = 10 where process_id = 1 and process_version = 2");
        var first = page(true, "Version 1", 0, 1);
        assertEquals(1, first.getTotalElements());
        assertEquals(20, first.getContent().getFirst().id());
        assertEquals(List.of(11, 10), ids(true, "vErSiOn 10"));
    }

    @Test
    void ordersDirectMatchesBeforeSimilarOnesAndBreaksTiesById() {
        assertEquals(List.of(10, 11), ids(false, "Telefon"));
        assertEquals(2, page(false, "Telefon", 0, 1).getTotalElements());
        jdbc.update("update process_nodes set name = 'Post' where id = 10");
        assertEquals(10, page(false, "", 0, 1).getContent().getFirst().id());
        assertEquals(11, page(false, "", 1, 1).getContent().getFirst().id());
    }

    private List<Integer> ids(boolean system, String search) {
        return page(system, search, 0, 12).stream().map(PublishedTriggerRepository.Option::id).toList();
    }

    private Page<PublishedTriggerRepository.Option> page(boolean system, String search, int page, int size) {
        return triggers.findAvailable(definition.getKey(), 1, definition.getName(), "staff", PROCESS_INSTANCE_TRIGGER,
                system, search, PageRequest.of(page, size));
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
