package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.department.entities.DepartmentEntity;
import de.aivot.prosuna.backend.department.repositories.DepartmentRepository;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider;
import de.aivot.prosuna.backend.process.repositories.*;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.user.services.UserDeputyService;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcessInstanceDetailsServiceTest {
    private final PermissionService permissions = mock(PermissionService.class);
    private final ProcessInstanceRepository instances = mock(ProcessInstanceRepository.class);
    private final ProcessRepository processes = mock(ProcessRepository.class);
    private final DepartmentRepository departments = mock(DepartmentRepository.class);
    private final ProcessNodeRepository nodes = mock(ProcessNodeRepository.class);
    private final ProcessInstanceTaskRepository tasks = mock(ProcessInstanceTaskRepository.class);
    private final ProcessNodeDefinitionService definitions = mock(ProcessNodeDefinitionService.class);
    private final UserDeputyService deputies = mock(UserDeputyService.class);
    private final ProcessInstanceLifecycleService lifecycle = mock(ProcessInstanceLifecycleService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ProcessTaskPaymentService payments = mock(ProcessTaskPaymentService.class);
    private final ProcessInstanceDetailsService service = new ProcessInstanceDetailsService(
            permissions, instances, processes, departments, nodes, tasks, definitions, deputies, lifecycle,
            users, payments);

    @Test
    void taskDetailsRequireReadAccessToTheActualOwningInstance() throws ResponseException {
        when(tasks.findById(8L)).thenReturn(Optional.of(new ProcessInstanceTaskEntity().setProcessInstanceId(18L)));
        doThrow(ResponseException.forbidden()).when(permissions).requireProcessInstancePermission(
                "user", 18L, ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ);
        assertThrows(ResponseException.class, () -> service.retrieveTask("user", 8L));
        verifyNoInteractions(instances, processes, departments, nodes, definitions, lifecycle, users);
    }

    @Test
    void taskAndInstanceShowTheSameCurrentLockAndClearItAfterUnlock() throws ResponseException {
        var instance = new ProcessInstanceEntity().setId(17L).setProcessId(3).setInitialNodeId(4).setStatus(ProcessInstanceStatus.Locked);
        var task = new ProcessInstanceTaskEntity().setId(8L).setProcessInstanceId(17L).setProcessId(3).setProcessNodeId(4);
        var lock = new ProcessInstanceEventEntity().setId(42L).setProcessInstanceId(17L).setTriggeringUserId("actor")
                .setTimestamp(java.time.Instant.parse("2026-10-01T08:00:00Z")).setMessage("Vermerk: Rückfrage");
        when(tasks.findById(8L)).thenReturn(Optional.of(task));
        when(instances.findById(17L)).thenReturn(Optional.of(instance));
        when(processes.findById(3)).thenReturn(Optional.of(new ProcessEntity().setId(3).setDepartmentId(6).setInternalTitle("Prüfung")));
        when(lifecycle.version(instance)).thenReturn(new ProcessVersionEntity());
        when(payments.review(anyList())).thenReturn(new ProcessTaskPaymentService.PaymentReview(Map.of(), List.of()));
        when(lifecycle.currentLock(17L)).thenReturn(lock);
        when(users.findById("actor")).thenReturn(Optional.of(new UserEntity().setFullName("Kim Müller")));

        var currentLock = service.retrieveTask("user", 8L).currentLock();
        assertEquals(lock.getTimestamp(), currentLock.timestamp());
        assertEquals("Kim Müller", currentLock.actor());
        assertEquals(lock.getMessage(), currentLock.message());
        assertEquals(service.retrieve("user", 17L).currentLock(), currentLock);

        instance.setStatus(ProcessInstanceStatus.Running);
        assertNull(service.retrieveTask("user", 8L).currentLock());
        verify(lifecycle, times(2)).currentLock(17L);
    }

    @Test
    void taskDetailsExposeOnlyDisplayMetadataWithoutRequiringModelAccess() throws ResponseException {
        var task = new ProcessInstanceTaskEntity().setId(8L).setProcessInstanceId(17L).setProcessId(3).setProcessNodeId(4);
        when(tasks.findById(8L)).thenReturn(Optional.of(task));
        when(instances.findById(17L)).thenReturn(Optional.of(new ProcessInstanceEntity().setId(17L)));
        when(processes.findById(3)).thenReturn(Optional.of(new ProcessEntity().setId(3).setInternalTitle("Prüfung")));
        var node = new ProcessNodeEntity().setName("Unterlagen prüfen").setDescription("Nachweise prüfen");
        when(nodes.findById(4)).thenReturn(Optional.of(node));
        var definition = mock(de.aivot.prosuna.backend.process.models.ProcessNodeDefinition.class);
        when(definition.getKey()).thenReturn("test.manual");
        when(definition.getComponentKey()).thenReturn("manual");
        when(definition.getName()).thenReturn("Freie Aufgabe");
        when(definition.getAbstract()).thenReturn("Allgemeine Prüfung");
        when(definitions.getProcessNodeDefinition(node)).thenReturn(Optional.of(definition));

        var result = service.retrieveTask("user", 8L);
        assertSame(task, result.task());
        assertEquals("Prüfung", result.process().internalTitle());
        assertEquals("Unterlagen prüfen", result.node().name());
        assertEquals("Freie Aufgabe", result.provider().name());
        var json = de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils.createMapper().valueToTree(result);
        assertEquals(java.util.Set.of("id", "internalTitle"), json.get("process").propertyNames());
        assertEquals(java.util.Set.of("name", "description"), json.get("node").propertyNames());
        verify(permissions).requireProcessInstancePermission("user", 17L, ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ);
        verifyNoMoreInteractions(permissions);
    }

    @Test
    void taskDetailsNameTheCurrentDeputiesOfTheAssigneeOnlyWhileTheTaskIsOpen() throws ResponseException {
        var task = new ProcessInstanceTaskEntity().setId(8L).setProcessInstanceId(17L).setProcessId(3).setProcessNodeId(4)
                .setAssignedUserId("assignee").setStatus(ProcessTaskStatus.InProgress);
        when(tasks.findById(8L)).thenReturn(Optional.of(task));
        when(instances.findById(17L)).thenReturn(Optional.of(new ProcessInstanceEntity().setId(17L)));
        when(processes.findById(3)).thenReturn(Optional.of(new ProcessEntity().setId(3).setInternalTitle("Prüfung")));
        when(deputies.findActiveDeputies(Set.of("assignee")))
                .thenReturn(Map.of("assignee", List.of(new UserEntity().setId("deputy").setFullName("Daniel Müller"))));

        var deputy = service.retrieveTask("user", 8L).assignedUserDeputies().getFirst();
        assertEquals("deputy", deputy.id());
        assertEquals("Daniel Müller", deputy.name());

        task.setStatus(ProcessTaskStatus.Completed);
        assertTrue(service.retrieveTask("user", 8L).assignedUserDeputies().isEmpty());
    }

    @Test
    void rejectsAnotherInstanceBeforeReadingItsData() throws ResponseException {
        doThrow(ResponseException.forbidden()).when(permissions).requireProcessInstancePermission(
                "user", 18L, ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ);
        assertThrows(ResponseException.class, () -> service.retrieve("user", 18L));
        verifyNoInteractions(instances, processes, departments, nodes, tasks, definitions);
    }

    @Test
    void returnsInstanceMetadataAndAllActiveTasksWithoutProcessModelPermission() throws ResponseException {
        var instance = new ProcessInstanceEntity().setId(17L).setProcessId(3).setInitialNodeId(4)
                .setAssignedUserId("instance-owner").setStatusOverride("Vorgang wird geprüft");
        var process = new ProcessEntity().setId(3).setDepartmentId(6).setInternalTitle("Prüfung");
        var trigger = new ProcessNodeEntity().setId(4).setName("Eingang");
        when(instances.findById(17L)).thenReturn(Optional.of(instance));
        when(processes.findById(3)).thenReturn(Optional.of(process));
        when(departments.findById(6)).thenReturn(Optional.of(new DepartmentEntity().setName("Fachbereich")));
        when(nodes.findById(4)).thenReturn(Optional.of(trigger));
        when(tasks.findAllByProcessInstanceId(17L)).thenReturn(Arrays.stream(ProcessTaskStatus.values())
                .map(status -> new ProcessInstanceTaskEntity().setId((long) status.ordinal() + 1)
                        .setProcessNodeId(4).setStatus(status).setStatusOverride("Unterlagen angefordert")
                        .setAssignedCustomerIdentityId(status == ProcessTaskStatus.AwaitingCustomer ? "applicant" : null)
                        .setAssignedUserId("task-assignee").setDeadline(java.time.Instant.parse("2026-10-01T08:00:00Z"))).toList());
        when(deputies.findActiveDeputies(Set.of("task-assignee")))
                .thenReturn(Map.of("task-assignee", List.of(new UserEntity().setId("deputy").setFullName("Daniel Müller"))));

        when(lifecycle.version(instance)).thenReturn(new ProcessVersionEntity());
        when(payments.review(anyList())).thenReturn(new ProcessTaskPaymentService.PaymentReview(Map.of(),
                List.of((long) ProcessTaskStatus.AwaitingPayment.ordinal() + 1)));
        var result = service.retrieve("user", 17L);

        assertEquals("Prüfung", result.processName());
        assertEquals("Fachbereich", result.departmentName());
        assertEquals("Eingang", result.triggerName());
        // Includes the executing task, because it has an assignee and a deadline.
        assertEquals(7, result.activeTasks().size());
        assertEquals(List.of((long) ProcessTaskStatus.AwaitingPayment.ordinal() + 1), result.pendingPaymentTaskIds());
        var customerTask = result.activeTasks().stream()
                .filter(task -> task.status() == ProcessTaskStatus.AwaitingCustomer).findFirst().orElseThrow();
        assertEquals("applicant", customerTask.assignedCustomerIdentityId());
        assertTrue(result.activeTasks().stream().filter(task -> task.status() != ProcessTaskStatus.AwaitingCustomer)
                .allMatch(task -> task.assignedCustomerIdentityId() == null));
        var json = de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils.createMapper().valueToTree(customerTask);
        assertEquals("applicant", json.get("assignedCustomerIdentityId").asString());
        assertTrue(result.activeTasks().stream().anyMatch(task -> task.status() == ProcessTaskStatus.InProgress));
        assertTrue(result.activeTasks().stream().anyMatch(task -> task.status() == ProcessTaskStatus.AwaitingStaff));
        assertTrue(result.activeTasks().stream().allMatch(task -> java.time.Instant.parse("2026-10-01T08:00:00Z").equals(task.deadline())));
        assertEquals("instance-owner", result.instance().getAssignedUserId());
        assertEquals("Vorgang wird geprüft", result.instance().getStatusOverride());
        assertTrue(result.activeTasks().stream().allMatch(task -> "Unterlagen angefordert".equals(task.statusOverride())
                && "task-assignee".equals(task.assignedUserId())));
        assertTrue(result.activeTasks().stream().allMatch(task -> task.assignedUserDeputies().size() == 1
                && "Daniel Müller".equals(task.assignedUserDeputies().getFirst().name())));
        assertTrue(result.activeTasks().stream().noneMatch(task -> task.status() == ProcessTaskStatus.Completed
                || task.status() == ProcessTaskStatus.Failed || task.status() == ProcessTaskStatus.Restarted));
        verify(permissions).requireProcessInstancePermission("user", 17L, ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ);
        verifyNoMoreInteractions(permissions);
    }

    /** Unlocking the instance needs a decision on every deadline that is offered here. */
    @Test
    void listsExecutingTasksOnlyIfTheyWaitForAStaffAction() throws ResponseException {
        var instance = new ProcessInstanceEntity().setId(17L).setProcessId(3).setInitialNodeId(4);
        when(instances.findById(17L)).thenReturn(Optional.of(instance));
        when(processes.findById(3)).thenReturn(Optional.of(new ProcessEntity().setDepartmentId(6)));
        when(tasks.findAllByProcessInstanceId(17L)).thenReturn(List.of(
                executingTask(1L),
                executingTask(2L).setAssignedUserId("task-assignee"),
                executingTask(3L).setDeadline(java.time.Instant.parse("2026-10-01T08:00:00Z"))));
        when(payments.review(anyList())).thenReturn(new ProcessTaskPaymentService.PaymentReview(Map.of(), List.of()));
        when(lifecycle.version(instance)).thenReturn(new ProcessVersionEntity());

        var activeTasks = service.retrieve("user", 17L).activeTasks();

        assertEquals(List.of(2L, 3L), activeTasks.stream().map(task -> task.id()).toList());
        assertEquals(java.time.Instant.parse("2026-10-01T08:00:00Z"), activeTasks.getLast().deadline());
    }

    private static ProcessInstanceTaskEntity executingTask(Long id) {
        return new ProcessInstanceTaskEntity().setId(id).setProcessNodeId(4).setStatus(ProcessTaskStatus.Executing);
    }

    @Test
    void includesLastLockAndPaidFailedTasksWithoutPresentingThemAsActive() throws ResponseException {
        var instance = new ProcessInstanceEntity().setId(17L).setProcessId(3).setInitialNodeId(4).setStatus(ProcessInstanceStatus.Failed);
        var task = new ProcessInstanceTaskEntity().setId(8L).setProcessInstanceId(17L).setStatus(ProcessTaskStatus.Failed);
        when(instances.findById(17L)).thenReturn(Optional.of(instance));
        when(processes.findById(3)).thenReturn(Optional.of(new ProcessEntity().setDepartmentId(6)));
        when(tasks.findAllByProcessInstanceId(17L)).thenReturn(List.of(task));
        when(payments.review(List.of(task))).thenReturn(new ProcessTaskPaymentService.PaymentReview(Map.of(8L, new PaymentTransactionEntity()), List.of()));
        when(lifecycle.lastLockEventId(17L)).thenReturn(123L);
        when(lifecycle.version(instance)).thenReturn(new ProcessVersionEntity());

        var details = service.retrieve("user", 17L);
        assertNull(details.currentLock());
        assertEquals(123L, details.lastLockEventId());
        assertEquals(List.of(8L), details.paidTaskIds());
        assertTrue(details.activeTasks().isEmpty());
    }
}
