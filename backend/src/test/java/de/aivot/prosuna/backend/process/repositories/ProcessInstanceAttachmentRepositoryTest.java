package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.filters.ProcessInstanceAttachmentFilter;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.data.jpa.repositories.enabled=false",
        "spring.jpa.properties.hibernate.connection.url=jdbc:h2:mem:process-instance-attachments;NON_KEYWORDS=KEY",
        "spring.jpa.properties.hibernate.connection.username=sa", "spring.jpa.properties.hibernate.connection.password=",
        "spring.jpa.properties.hibernate.connection.driver_class=org.h2.Driver"})
@ContextConfiguration(classes = ProcessInstanceAttachmentRepositoryTest.Config.class)
class ProcessInstanceAttachmentRepositoryTest {
    private static final UUID FIRST = key(1);
    private static final UUID SECOND = key(2);
    private static final UUID REMOVED = key(3);
    private static final UUID OTHER_TASK = key(4);
    private static final UUID DUE = key(5);
    private static final UUID RETAINED = key(6);

    @Autowired
    private EntityManager em;
    private ProcessInstanceAttachmentRepository attachments;

    @BeforeEach
    void setup() {
        sql("drop table if exists process_instance_attachments");
        sql("""
                create table process_instance_attachments (
                    key uuid primary key, file_name varchar(255), original_file_name varchar(255), "group" text,
                    position int, attachment_set_id int, process_instance_id bigint, process_instance_task_id bigint,
                    storage_provider_id int, storage_path_from_root text, uploaded_by_user_id varchar(36),
                    removed_at timestamp with time zone, deletion_due_at timestamp with time zone,
                    retained boolean not null default false
                )
                """);
        // Set 3 of task 9 holds two referenced uploads, one removed upload and one that is retained although it was
        // removed; set 4 belongs to task 8, whose removed upload is due for deletion.
        sql("""
                insert into process_instance_attachments values
                    ('%s', 'b.pdf', 'b.pdf', null, 2, 3, 42, 9, 5, '/b.pdf', null, null, null, true),
                    ('%s', 'a.pdf', 'a.pdf', null, 1, 3, 42, 9, 5, '/a.pdf', null, null, null, false),
                    ('%s', 'c.pdf', 'c.pdf', null, 3, 3, 42, 9, 5, '/c.pdf', null, '2026-10-28 08:00:00+00', null, false),
                    ('%s', 'd.pdf', 'd.pdf', null, 1, 4, 42, 8, 5, '/d.pdf', null, null, null, false),
                    ('%s', 'e.pdf', 'e.pdf', null, 2, 4, 42, 8, 5, '/e.pdf', null, '2026-10-28 08:00:00+00', '2026-10-28 09:00:00+00', false),
                    ('%s', 'f.pdf', 'f.pdf', null, 4, 3, 42, 9, 5, '/f.pdf', null, '2026-10-28 08:00:00+00', null, true)
                """.formatted(SECOND, FIRST, REMOVED, OTHER_TASK, DUE, RETAINED));
        attachments = new JpaRepositoryFactory(em).getRepository(ProcessInstanceAttachmentRepository.class);
    }

    @Test
    void attachmentSetReadsLeaveOutRemovedUploads() {
        assertEquals(List.of(FIRST, SECOND), keys(attachments.findAllByAttachmentSetIdAndRemovedAtIsNullOrderByPositionAscKeyAsc(3)));
    }

    @Test
    void processInstanceReadsLeaveOutRemovedUploadsUnlessAllRowsAreNeeded() {
        assertEquals(3, attachments.findAllByProcessInstanceIdAndRemovedAtIsNull(42L).size());
        assertEquals(6, attachments.findAllByProcessInstanceId(42L).size());
    }

    @Test
    void filterLeavesOutRemovedUploads() {
        var listed = attachments.findAll(ProcessInstanceAttachmentFilter.create().setProcessInstanceId(42L).build());

        assertFalse(keys(listed).contains(REMOVED));
        assertFalse(keys(listed).contains(DUE));
        assertEquals(3, listed.size());
    }

    @Test
    void filterListsOnlyRetainedEarlierVersionsOnRequest() {
        assertEquals(List.of(RETAINED), keys(attachments.findAll(
                ProcessInstanceAttachmentFilter.create().setProcessInstanceId(42L).setReplaced(true).build())));
    }

    @Test
    void taskReadsFindTheRemovedAndAllUploadsOfTheTask() {
        assertEquals(List.of(REMOVED), keys(attachments.findAllByProcessInstanceTaskIdAndRemovedAtIsNotNullAndRetainedIsFalseAndDeletionDueAtIsNull(9L)));
        assertEquals(List.of(), keys(attachments.findAllByProcessInstanceTaskIdAndRemovedAtIsNotNullAndRetainedIsFalseAndDeletionDueAtIsNull(8L)));
        assertEquals(4, attachments.findAllByProcessInstanceTaskIdAndAttachmentSetIdIn(9L, List.of(3, 4)).size());
        assertTrue(attachments.existsByProcessInstanceTaskId(9L));
        assertFalse(attachments.existsByProcessInstanceTaskId(10L));
        assertTrue(attachments.existsByAttachmentSetId(4));
        assertFalse(attachments.existsByAttachmentSetId(5));
    }

    @Test
    void deletionReadsFindOnlyAttachmentsDueForDeletion() {
        assertEquals(List.of(DUE), keys(attachments.findTop100ByDeletionDueAtLessThanOrderByDeletionDueAtAsc(Instant.parse("2026-10-28T10:00:00Z"))));
        assertEquals(List.of(), keys(attachments.findTop100ByDeletionDueAtLessThanOrderByDeletionDueAtAsc(Instant.parse("2026-10-28T09:00:00Z"))));
        assertTrue(attachments.findByKeyAndDeletionDueAtIsNotNull(DUE).isPresent());
        assertTrue(attachments.findByKeyAndDeletionDueAtIsNotNull(REMOVED).isEmpty());
    }

    @Test
    void resolvesOnlyInterventionSetsOfTheSameInstanceEvenWhenTheActorIsMissing() {
        sql("drop table if exists process_instance_events");
        sql("drop table if exists users");
        sql("create table users (id varchar primary key, full_name varchar)");
        sql("insert into users values ('kim', 'Kim Müller')");
        sql("""
                create table process_instance_events (
                    process_instance_id bigint, event_type varchar, details varchar, triggering_user_id varchar
                )
                """);
        sql("""
                insert into process_instance_events values
                    (42, 'InstanceLocked', '{"attachmentSetId":1}', 'kim'),
                    (42, 'InstanceUnlocked', '{"attachmentSetId":2}', 'missing'),
                    (43, 'InstanceTerminated', '{"attachmentSetId":3}', 'kim'),
                    (43, 'InstanceLocked', '{"attachmentSetId":4}', 'kim'),
                    (42, 'ExecutionFailedWhileLocked', '{"attachmentSetId":4}', 'kim'),
                    (42, 'InstanceLocked', '{}', 'kim')
                """);
        var service = new ProcessInstanceAttachmentSetService(new JpaRepositoryFactory(em)
                .getRepository(ProcessInstanceAttachmentSetRepository.class));
        var lock = new ProcessInstanceAttachmentSetEntity().setId(1).setProcessInstanceId(42L);
        var unlock = new ProcessInstanceAttachmentSetEntity().setId(2).setProcessInstanceId(42L);
        var termination = new ProcessInstanceAttachmentSetEntity().setId(3).setProcessInstanceId(43L);
        var trigger = new ProcessInstanceAttachmentSetEntity().setId(4).setProcessInstanceId(42L);

        service.populateInterventions(List.of(lock, unlock, termination, trigger));

        assertEquals("Kim Müller", lock.getIntervention().actor());
        assertNull(unlock.getIntervention().actor());
        assertEquals("Kim Müller", termination.getIntervention().actor());
        assertNull(trigger.getIntervention());

        var mapper = JsonMapperTestUtils.createMapper();
        assertEquals("Kim Müller", mapper.valueToTree(lock).get("intervention").get("actor").asString());
        assertTrue(mapper.valueToTree(unlock).hasNonNull("intervention"));
        assertFalse(mapper.valueToTree(trigger).has("intervention"));
    }

    @Test
    void taskAttachmentExistenceIncludesRemovedUploads() {
        attachments.deleteById(OTHER_TASK);

        assertTrue(attachments.existsByProcessInstanceTaskId(8L));
    }

    @Test
    void resolvesSizesByBothProviderAndPathOnlyForRequestedAttachments() {
        sql("drop table if exists storage_index_items");
        sql("create table storage_index_items (storage_provider_id int, path_from_root varchar, size_in_bytes bigint)");
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var other = UUID.randomUUID();
        var missing = UUID.randomUUID();
        sql("""
                insert into process_instance_attachments (key, storage_provider_id, storage_path_from_root) values
                ('%s', 1, '/same.pdf'), ('%s', 2, '/same.pdf'), ('%s', 1, '/other.pdf'), ('%s', 1, '/missing.pdf')
                """.formatted(first, second, other, missing));
        sql("""
                insert into storage_index_items values
                (1, '/same.pdf', 0), (2, '/same.pdf', 5000000000), (1, '/other.pdf', 42)
                """);

        var sizes = attachments.findSizesByKeys(List.of(first, second, missing)).stream()
                .collect(Collectors.toMap(item -> item.getKey(), item -> item.getSizeInBytes()));

        assertEquals(Map.of(first, 0L, second, 5_000_000_000L), sizes);
    }

    private static List<UUID> keys(List<ProcessInstanceAttachmentEntity> entities) {
        return entities.stream().map(ProcessInstanceAttachmentEntity::getKey).toList();
    }

    private static UUID key(int index) {
        return UUID.fromString("00000000-0000-0000-0000-00000000000" + index);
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
