package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.dtos.ProcessListFilter;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.user.services.UserDeputyService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.test.database.replace=none",
        "spring.datasource.url=jdbc:h2:mem:process-lists",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver"})
@ContextConfiguration(classes = ProcessListServiceTest.Config.class)
public class ProcessListServiceTest {
    @Autowired
    EntityManager em;
    @Autowired
    JsonMapper jsonMapper;
    private PermissionService permissions;
    private UserDeputyService deputies;
    private ProcessListService service;

    @BeforeEach
    void setup() {
        permissions = mock(PermissionService.class);
        var users = mock(UserRepository.class);
        var definitions = mock(ProcessNodeDefinitionService.class);
        when(definitions.getProcessNodeDefinition(anyString(), anyInt())).thenReturn(Optional.empty());
        var person = mock(UserEntity.class);
        when(person.getId()).thenReturn("someone");
        when(person.getFullName()).thenReturn("Andere Person");
        when(users.findAllById(any())).thenReturn(List.of(person));
        deputies = mock(UserDeputyService.class);
        service = new ProcessListService(em, permissions, users, definitions, deputies);
        when(permissions.getProcessInstancesWithPermission("me", PROCESS_INSTANCE_READ)).thenReturn(List.of(1L, 2L));
        sql("create alias if not exists compact_case_number_search_key for 'de.aivot.prosuna.backend.process.services.ProcessListServiceTest.compactKey'");
        sql("drop table if exists process_instance_tasks");
        sql("drop table if exists process_instances");
        sql("drop table if exists process_nodes");
        sql("drop table if exists processes");
        sql("create table processes (id int primary key, internal_title varchar)");
        sql("create table process_nodes (id int primary key, name varchar, description varchar, process_node_definition_key varchar, process_node_definition_version int)");
        sql("create table process_instances (id bigint primary key, case_number varchar, assigned_file_numbers varchar array, process_id int, initial_process_version int, assigned_user_id varchar, status smallint, status_override varchar, started timestamp with time zone, finished timestamp with time zone, created_for_test_claim_id int, deadline timestamp with time zone)");
        sql("create table process_instance_tasks (id bigint primary key, process_instance_id bigint, process_node_id int, process_version int, assigned_user_id varchar, status smallint, status_override varchar, started timestamp with time zone, finished timestamp with time zone, deadline timestamp with time zone)");
        sql("insert into processes values (10, 'Anmeldung'), (20, 'Geschützt')");
        sql("insert into process_nodes values (100, 'Prüfung', 'Unterlagen prüfen', 'missing', 1)");
        sql("insert into process_instances values (1, 'ABC-100', ARRAY['AZ-2026', '100%_literal'], 10, 1, null, 1, 'Eigener Status', CURRENT_TIMESTAMP, null, null, DATEADD('DAY',2,CURRENT_TIMESTAMP)), (2, 'ABC-200', ARRAY['AZ-Alt'], 10, 2, 'someone', 3, null, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 1, null), (3, 'SECRET', ARRAY['AZ-secret'], 20, 1, 'secret-user', 5, null, CURRENT_TIMESTAMP, null, null, DATEADD('DAY',1,CURRENT_TIMESTAMP))");
        sql("insert into process_instance_tasks values (11,1,100,1,'me',0,'Fachliche Prüfung',CURRENT_TIMESTAMP,null,DATEADD('DAY',-1,CURRENT_TIMESTAMP)), (12,1,100,1,'someone',7,null,CURRENT_TIMESTAMP,null,null), (13,2,100,2,null,2,null,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,DATEADD('DAY',-1,CURRENT_TIMESTAMP)), (14,3,100,1,'me',0,null,CURRENT_TIMESTAMP,null,DATEADD('DAY',-2,CURRENT_TIMESTAMP)), (15,1,100,1,'me',6,null,CURRENT_TIMESTAMP,null,null), (16,1,100,1,'me',1,null,CURRENT_TIMESTAMP,null,null)");
        sql("alter table process_instances add column identities varchar default '{}'");
        sql("alter table process_instance_tasks add column assigned_customer_identity_id varchar");
    }

    @Test
    void resolvesOnlyTheAssignedIdentityTitleFromTheTaskInstance() throws Exception {
        setIdentities(1L, identity("applicant", " Antragstellende "), identity("representative", "Bevollmächtigte"));
        setIdentities(2L, identity("applicant", "Weitere Beteiligte"));
        sql("update process_instance_tasks set assigned_customer_identity_id = 'applicant' where id in (12, 13)");

        var tasks = service.tasks("me", PageRequest.of(0, 12), filter("all", "all", null));
        var assigned = tasks.stream().filter(task -> task.id() == 12L).findFirst().orElseThrow();
        assertEquals("Antragstellende", assigned.assignedCustomerIdentityLabel());
        assertEquals("Weitere Beteiligte", tasks.stream().filter(task -> task.id() == 13L)
                .findFirst().orElseThrow().assignedCustomerIdentityLabel());
        var response = jsonMapper.valueToTree(assigned);
        assertEquals("Antragstellende", response.get("assignedCustomerIdentityLabel").asString());
        assertFalse(response.has("identities"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void fallsBackToTheIdentityIdWhenItsTitleIsMissing(String title) throws Exception {
        setIdentities(1L, identity("applicant", title));
        sql("update process_instance_tasks set assigned_customer_identity_id = 'applicant' where id = 12");

        var tasks = service.tasks("me", PageRequest.of(0, 12), filter("all", "someone", null));

        assertEquals("applicant", tasks.getContent().getFirst().assignedCustomerIdentityLabel());
    }

    @Test
    void fallsBackToTheAssignedIdentityIdWhenItsEntryIsMissing() throws Exception {
        setIdentities(1L, identity("representative", "Bevollmächtigte"));
        sql("update process_instance_tasks set assigned_customer_identity_id = 'applicant' where id = 12");

        var tasks = service.tasks("me", PageRequest.of(0, 12), filter("all", "someone", null));

        assertEquals("applicant", tasks.getContent().getFirst().assignedCustomerIdentityLabel());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void omitsTheIdentityLabelWhenNoIdentityIsAssigned(String identityId) throws Exception {
        setIdentities(1L, identity("applicant", "Antragstellende"));
        em.createNativeQuery("update process_instance_tasks set assigned_customer_identity_id = :identityId where id = 12")
                .setParameter("identityId", identityId).executeUpdate();

        var tasks = service.tasks("me", PageRequest.of(0, 12), filter("all", "someone", null));

        assertNull(tasks.getContent().getFirst().assignedCustomerIdentityLabel());
    }

    @Test
    void scopesInstancesBeforePaginationAndAllowsSystemOverride() throws Exception {
        var first = service.instances("me", PageRequest.of(0, 1, Sort.by("id")), filter("all", "all", null));
        assertEquals(2, first.getTotalElements());
        assertEquals(1L, first.getContent().getFirst().id());
        assertNull(first.getContent().getFirst().assignedUserName());
        var second = service.instances("me", PageRequest.of(1, 1, Sort.by("id")), filter("all", "all", null));
        assertEquals("Andere Person", second.getContent().getFirst().assignedUserName());
        when(permissions.getProcessInstancesWithPermission("me", PROCESS_INSTANCE_READ)).thenReturn(List.of());
        assertEquals(0, service.instances("me", PageRequest.of(0, 12), filter("all", "all", null)).getTotalElements());
        when(permissions.hasSystemPermission("me", PROCESS_INSTANCE_READ)).thenReturn(true);
        assertEquals(3, service.instances("me", PageRequest.of(0, 12), filter("all", "all", null)).getTotalElements());
    }

    @Test
    void instanceRowsExposeTheirOwnDeadlineAndSortMissingDeadlinesLast() throws Exception {
        when(permissions.hasSystemPermission("me", PROCESS_INSTANCE_READ)).thenReturn(true);
        var ascending = service.instances("me", PageRequest.of(0, 12, Sort.by("deadline")), filter("all", "all", null));
        assertEquals(List.of(3L, 1L, 2L), ascending.getContent().stream().map(row -> row.id()).toList());
        assertNotNull(ascending.getContent().getFirst().deadline());
        assertNull(ascending.getContent().getLast().deadline());
        var descending = service.instances("me", PageRequest.of(0, 12, Sort.by(Sort.Direction.DESC, "deadline")), filter("all", "all", null));
        assertEquals(List.of(1L, 3L, 2L), descending.getContent().stream().map(row -> row.id()).toList());
    }

    @Test
    void openAndOverdueUseSystemStatusesAndAssignmentWithinReadableScope() throws Exception {
        var page = PageRequest.of(0, 12, Sort.by("deadline"));
        var mine = service.tasks("me", page, filter("open", "mine", null));
        assertEquals(List.of(11L, 15L, 16L), mine.getContent().stream().map(row -> row.id()).toList());
        assertEquals("Fachliche Prüfung", mine.getContent().getFirst().statusOverride());
        assertEquals(3, service.countOpenAssignedTasks("me"));
        assertEquals(4, service.tasks("me", page, filter("open", "all", null)).getTotalElements());
        assertEquals(1, service.tasks("me", page, filter("overdue", "all", null)).getTotalElements());
        assertEquals(ProcessTaskStatus.Completed, service.tasks("me", page, filter("all", "unassigned", null)).getContent().getFirst().status());
        assertEquals(1, service.tasks("me", page, filter("all", "someone", null)).getTotalElements());
    }

    @Test
    void unassignedExcludesTasksHandedOverToParticipants() throws Exception {
        sql("update process_instance_tasks set assigned_user_id = null where id in (12, 16)");
        sql("update process_instance_tasks set assigned_customer_identity_id = 'applicant' where id = 12");

        var unassigned = service.tasks("me", PageRequest.of(0, 12, Sort.by("id")), filter("all", "unassigned", null));

        assertEquals(List.of(13L, 16L), unassigned.getContent().stream().map(row -> row.id()).toList());
        assertEquals(1L, service.counts("me", null, "unassigned", true).get("open"));
        // Instances have no participant assignment of their own.
        assertEquals(1, service.instances("me", PageRequest.of(0, 12), filter("all", "unassigned", null)).getTotalElements());
    }

    @Test
    void mineIncludesTasksOfRepresentedUsersButNotTheirCases() throws Exception {
        when(deputies.findActivelyRepresentedUserIds("me")).thenReturn(List.of("someone"));
        var page = PageRequest.of(0, 12);

        var mine = service.tasks("me", page, filter("open", "mine", null));

        assertEquals(Set.of(11L, 12L, 15L, 16L), mine.getContent().stream().map(row -> row.id()).collect(Collectors.toSet()));
        assertEquals(4, service.countOpenAssignedTasks("me"));
        assertEquals(4L, service.counts("me", null, "mine", true).get("open"));
        // Instance 2 is assigned to the represented user, but deputies take over tasks only.
        assertEquals(0, service.instances("me", page, filter("all", "mine", null)).getTotalElements());
    }

    @Test
    void namesTheCurrentDeputiesOfTheAssigneeOnlyForOpenTasks() throws Exception {
        sql("update process_instance_tasks set assigned_user_id = 'someone' where id = 13");
        when(deputies.findActiveDeputies(Set.of("someone")))
                .thenReturn(Map.of("someone", List.of(new UserEntity().setId("deputy").setFullName("Daniel Müller"))));

        var rows = service.tasks("me", PageRequest.of(0, 12), filter("all", "someone", null)).getContent();

        var open = rows.stream().filter(row -> row.id() == 12L).findFirst().orElseThrow();
        assertEquals(List.of("Daniel Müller"), open.assignedUserDeputies().stream().map(deputy -> deputy.name()).toList());
        var completed = rows.stream().filter(row -> row.id() == 13L).findFirst().orElseThrow();
        assertTrue(completed.assignedUserDeputies().isEmpty());
    }

    @Test
    void runningInstancesAndStaffTasksRemainInActiveAndOpenViews() throws Exception {
        sql("update process_instance_tasks set status = 8 where id = 11");
        sql("update process_instance_tasks set status = 9 where id = 15");

        var instances = service.instances("me", PageRequest.of(0, 12), filter("active", "all", null));
        assertEquals(1, instances.getTotalElements());
        assertEquals(ProcessInstanceStatus.Running, instances.getContent().getFirst().status());

        var tasks = service.tasks("me", PageRequest.of(0, 12), filter("open", "mine", null));
        assertEquals(3, tasks.getTotalElements());
        assertEquals(ProcessTaskStatus.InProgress, tasks.getContent().stream()
                .filter(task -> task.id() == 11L).findFirst().orElseThrow().status());
        assertEquals(ProcessTaskStatus.AwaitingStaff, tasks.getContent().stream()
                .filter(task -> task.id() == 15L).findFirst().orElseThrow().status());
        assertEquals(1, service.tasks("me", PageRequest.of(0, 12), filter("overdue", "all", null)).getTotalElements());
    }

    @Test
    void taskCountsOptionsAndRowsRespectAbsentGrantsAndSystemOverride() throws Exception {
        when(permissions.getProcessInstancesWithPermission("me", PROCESS_INSTANCE_READ)).thenReturn(List.of());
        assertEquals(0, service.tasks("me", PageRequest.of(0, 12), filter("all", "all", null)).getTotalElements());
        assertEquals(0, service.countOpenAssignedTasks("me"));
        assertTrue(service.options("me", true, null).processes().isEmpty());
        when(permissions.hasSystemPermission("me", PROCESS_INSTANCE_READ)).thenReturn(true);
        assertEquals(6, service.tasks("me", PageRequest.of(0, 12), filter("all", "all", null)).getTotalElements());
        assertEquals(4, service.countOpenAssignedTasks("me"));
        assertEquals(2, service.options("me", true, null).processes().size());
    }

    @Test
    void filtersProcessesAndVersionsAndChecksExplicitInstanceScope() throws Exception {
        var filter = new ProcessListFilter(null, "all", 10, 2, null, "all", null, null);
        assertEquals(1, service.instances("me", PageRequest.of(0, 12), filter).getTotalElements());
        assertEquals(1, service.tasks("me", PageRequest.of(0, 12), filter).getTotalElements());
        var forbidden = ResponseException.forbidden("Kein Zugriff");
        doThrow(forbidden).when(permissions).requireProcessInstancePermission("me", 3L, PROCESS_INSTANCE_READ);
        assertThrows(ResponseException.class, () -> service.tasks("me", PageRequest.of(0, 12), new ProcessListFilter(null, "all", null, null, 3L, "all", null, null)));
        assertThrows(ResponseException.class, () -> service.options("me", true, 3L));
    }

    @Test
    void optionsIncludeHistoricalAssignmentsButNeverUnreadableProcesses() throws Exception {
        var options = service.options("me", false, null);
        assertEquals(List.of("Anmeldung"), options.processes().stream().map(value -> value.label()).toList());
        assertEquals(List.of("someone"), options.assignees().stream().map(value -> value.value()).toList());
        assertEquals(1, service.instances("me", PageRequest.of(0, 12), filter("ended", "all", null)).getTotalElements());
        assertEquals(1, service.instances("me", PageRequest.of(0, 12), filter("active", "all", null)).getTotalElements());
        assertEquals(0, service.instances("me", PageRequest.of(0, 12), filter("failed", "all", null)).getTotalElements());
    }

    @Test
    void searchesCaseNumbersAndAllFileNumbersLiterallyIgnoringCase() throws Exception {
        sql("create alias if not exists array_to_string for 'de.aivot.prosuna.backend.process.services.ProcessListServiceTest.joinArray'");
        assertEquals(1, service.instances("me", PageRequest.of(0, 12), filter("all", "all", "abc-100")).getTotalElements());
        assertEquals(1, service.instances("me", PageRequest.of(0, 12), filter("all", "all", "az-alt")).getTotalElements());
        assertEquals(1, service.instances("me", PageRequest.of(0, 12), filter("all", "all", "%_")).getTotalElements());
        assertEquals(0, service.instances("me", PageRequest.of(0, 12), filter("all", "all", "secret")).getTotalElements());
        assertEquals(4, service.tasks("me", PageRequest.of(0, 12), filter("all", "all", "AZ-2026")).getTotalElements());
    }

    @Test
    void searchesCanonicalNumbersWithoutChangingLiteralFileNumbersOrAccess() throws Exception {
        sql("create alias if not exists array_to_string for 'de.aivot.prosuna.backend.process.services.ProcessListServiceTest.joinArray'");
        sql("update process_instances set case_number = '7K0M-9X1Q-0042' where id = 1");
        sql("update process_instances set case_number = '7KOM-9X1Q-0042' where id = 2");
        sql("update process_instances set case_number = '7K0M-9X1Q-0043' where id = 3");
        var page = PageRequest.of(0, 12);
        assertEquals(1, service.instances("me", page, filter("all", "all", "7kom 9xlq 0042")).getTotalElements());
        assertEquals(2, service.instances("me", page, filter("all", "all", "7KOM-9X1Q-0042")).getTotalElements());
        assertEquals(1, service.instances("me", page, filter("all", "all", "9xlq")).getTotalElements());
        assertEquals(4, service.tasks("me", page, filter("all", "all", "7kom9xiq0042")).getTotalElements());
        assertEquals(0, service.instances("me", page, filter("all", "all", "7kom9xiq0043")).getTotalElements());
        assertEquals(0, service.instances("me", page, filter("all", "all", "AZ-A1t")).getTotalElements());
        assertEquals(0, service.instances("me", page, filter("all", "all", "7kom9xiq0044")).getTotalElements());
    }

    @Test
    void instanceTabCountsRespectScopeAndOnlyReturnActionableCategories() throws Exception {
        assertEquals(Map.of("active", 1L, "failed", 0L), service.counts("me", null, null, false));
        when(permissions.hasSystemPermission("me", PROCESS_INSTANCE_READ)).thenReturn(true);
        assertEquals(Map.of("active", 1L, "failed", 1L), service.counts("me", null, null, false));
    }

    @Test
    void taskTabCountsIncludeOtherAssigneesAndKeepOverdueWithinOpen() throws Exception {
        assertEquals(3, service.countOpenAssignedTasks("me"));
        assertEquals(Map.of("open", 4L, "overdue", 1L, "failed", 0L), service.counts("me", null, null, true));
        sql("update process_instance_tasks set status = 4 where id = 11");
        assertEquals(Map.of("open", 3L, "overdue", 0L, "failed", 1L), service.counts("me", null, null, true));
        when(permissions.hasSystemPermission("me", PROCESS_INSTANCE_READ)).thenReturn(true);
        assertEquals(Map.of("open", 4L, "overdue", 1L, "failed", 1L), service.counts("me", null, null, true));
    }

    @Test
    void tabCountsMatchUnfilteredRowsWithinTheListScope() throws Exception {
        for (Long instanceId : new Long[]{null, 1L, 2L}) {
            for (var tasks : List.of(false, true)) {
                var counts = service.counts("me", instanceId, null, tasks);
                for (var entry : counts.entrySet()) {
                    var filter = new ProcessListFilter(null, entry.getKey(), null, null, instanceId, "all", null, null);
                    var rows = tasks ? service.tasks("me", PageRequest.of(0, 1), filter)
                            : service.instances("me", PageRequest.of(0, 1), filter);
                    assertEquals(rows.getTotalElements(), entry.getValue(), entry.getKey());
                }
            }
        }
        // A nested task list still describes only its own instance, including when it has no active tasks.
        assertEquals(Map.of("open", 0L, "overdue", 0L, "failed", 0L), service.counts("me", 2L, null, true));
    }

    @Test
    void tabCountsFollowTheAssignmentFilter() throws Exception {
        // A task that failed before it was assigned must not be counted in the list of the user's own tasks.
        sql("update process_instance_tasks set status = 4, assigned_user_id = null where id = 12");
        for (var assignee : List.of("all", "mine", "unassigned", "someone")) {
            for (var tasks : List.of(false, true)) {
                var counts = service.counts("me", null, assignee, tasks);
                for (var entry : counts.entrySet()) {
                    var filter = filter(entry.getKey(), assignee, null);
                    var rows = tasks ? service.tasks("me", PageRequest.of(0, 1), filter)
                            : service.instances("me", PageRequest.of(0, 1), filter);
                    assertEquals(rows.getTotalElements(), entry.getValue(), assignee + " " + entry.getKey());
                }
            }
        }
        assertEquals(0L, service.counts("me", null, "mine", true).get("failed"));
        assertEquals(1L, service.counts("me", null, "unassigned", true).get("failed"));
    }

    @Test
    void tabCountsDoNotLeakUnreadableInstances() throws Exception {
        when(permissions.getProcessInstancesWithPermission("me", PROCESS_INSTANCE_READ)).thenReturn(List.of());
        for (var tasks : List.of(false, true)) {
            assertTrue(service.counts("me", null, null, tasks).values().stream().allMatch(count -> count == 0));
            doThrow(ResponseException.forbidden("Kein Zugriff")).when(permissions)
                    .requireProcessInstancePermission("me", 3L, PROCESS_INSTANCE_READ);
            assertThrows(ResponseException.class, () -> service.counts("me", 3L, null, tasks));
        }
    }

    @Test
    void excludesTestInstancesBeforePaginationWithoutRestrictingTabCounts() throws Exception {
        sql("update process_instances set status = 1 where id = 2");
        var page = PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "id"));
        var included = new ProcessListFilter(null, "active", null, null, null, "all", true, null);
        var excluded = new ProcessListFilter(null, "active", null, null, null, "all", false, null);
        assertEquals(2, service.instances("me", page, filter("active", "all", null)).getTotalElements());
        var all = service.instances("me", page, included);
        assertEquals(2, all.getTotalElements());
        assertTrue(all.getContent().getFirst().test());

        var regular = service.instances("me", page, excluded);
        assertEquals(1, regular.getTotalElements());
        assertEquals(1L, regular.getContent().getFirst().id());
        assertFalse(regular.getContent().getFirst().test());
        assertTrue(service.instances("me", page.next(), excluded).isEmpty());
        assertEquals(Map.of("active", 2L, "failed", 0L), service.counts("me", null, null, false));
    }

    @Test
    void testExclusionPreservesAccessScopeAndUsesTheParentInstanceForTasks() throws Exception {
        var filter = new ProcessListFilter(null, "all", null, null, null, "all", false, null);
        var page = PageRequest.of(0, 12, Sort.by("id"));
        assertEquals(List.of(1L), service.instances("me", page, filter).getContent().stream().map(row -> row.id()).toList());
        assertEquals(List.of(11L, 12L, 15L, 16L), service.tasks("me", page, filter).getContent().stream().map(row -> row.id()).toList());

        when(permissions.getProcessInstancesWithPermission("me", PROCESS_INSTANCE_READ)).thenReturn(List.of());
        assertEquals(0, service.instances("me", page, filter).getTotalElements());
        assertEquals(0, service.tasks("me", page, filter).getTotalElements());
        when(permissions.hasSystemPermission("me", PROCESS_INSTANCE_READ)).thenReturn(true);
        assertEquals(List.of(1L, 3L), service.instances("me", page, filter).getContent().stream().map(row -> row.id()).toList());
        assertEquals(5, service.tasks("me", page, filter).getTotalElements());
    }

    @Test
    void excludesLockedInstancesAndTheirTasksBeforePaginationIndependentlyOfTestVisibility() throws Exception {
        sql("update process_instances set status = " + ProcessInstanceStatus.Locked.ordinal() + " where id = 1");
        sql("update process_instances set status = " + ProcessInstanceStatus.Running.ordinal() + " where id = 2");
        sql("update process_instance_tasks set status = 0, finished = null where id = 13");
        var page = PageRequest.of(0, 1, Sort.by("id"));
        var active = new ProcessListFilter(null, "active", null, null, null, "all", true, false);
        var open = new ProcessListFilter(null, "open", null, null, null, "all", true, false);

        assertEquals(2, service.instances("me", page, filter("active", "all", null)).getTotalElements());
        assertEquals(5, service.tasks("me", page, filter("open", "all", null)).getTotalElements());
        var instances = service.instances("me", page, active);
        assertEquals(1, instances.getTotalElements());
        assertEquals(2L, instances.getContent().getFirst().id());
        var tasks = service.tasks("me", page, open);
        assertEquals(1, tasks.getTotalElements());
        assertEquals(13L, tasks.getContent().getFirst().id());
        assertEquals(2L, service.counts("me", null, null, false).get("active"));
        assertEquals(5L, service.counts("me", null, null, true).get("open"));

        var neither = new ProcessListFilter(null, "all", null, null, null, "all", false, false);
        assertTrue(service.instances("me", page, neither).isEmpty());
        assertTrue(service.tasks("me", page, neither).isEmpty());
        var scoped = new ProcessListFilter(null, "all", null, null, 1L, "all", null, false);
        assertTrue(service.tasks("me", page, scoped).isEmpty());
    }

    @Test
    void lockFilterDoesNotHideTechnicallyPausedInstancesOrPausedTasks() throws Exception {
        sql("update process_instances set status = " + ProcessInstanceStatus.Paused.ordinal() + " where id = 1");
        sql("update process_instances set status = " + ProcessInstanceStatus.Locked.ordinal() + " where id = 2");
        var page = PageRequest.of(0, 12, Sort.by("id"));
        var filter = new ProcessListFilter(null, "all", null, null, null, "all", null, false);
        assertEquals(List.of(1L), service.instances("me", page, filter).stream().map(row -> row.id()).toList());
        assertEquals(List.of(11L, 12L, 15L, 16L), service.tasks("me", page, filter).stream().map(row -> row.id()).toList());
    }

    public static String compactKey(String value) {
        return value != null && value.matches("[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}") ? value.replace("-", "") : null;
    }

    public static String joinArray(String[] values, String delimiter) {
        return String.join(delimiter, values);
    }

    private ProcessListFilter filter(String view, String assignee, String search) {
        return new ProcessListFilter(search, view, null, null, null, assignee, null, null);
    }

    private void sql(String sql) {
        em.createNativeQuery(sql).executeUpdate();
    }

    private IdentityData identity(String id, String title) {
        return new IdentityData("session-" + id, id, IdentityType.Email, null, null, null,
                id + "@example.org", Map.of(), null, Map.of(), title);
    }

    private void setIdentities(long instanceId, IdentityData... identities) {
        var map = new IdentityDataMap();
        for (var identity : identities) map.put(identity.identityId(), identity);
        em.createNativeQuery("update process_instances set identities = :identities where id = :id")
                .setParameter("identities", jsonMapper.writeValueAsString(map))
                .setParameter("id", instanceId).executeUpdate();
    }

    @Configuration(proxyBeanMethods = false)
    @EntityScan("de.aivot.prosuna.backend")
    @org.springframework.data.jpa.repository.config.EnableJpaRepositories("de.aivot.prosuna.backend.process.repositories")
    static class Config {
        @Bean
        JsonMapper jsonMapper() {
            return JsonMapperTestUtils.createMapper();
        }
    }
}
