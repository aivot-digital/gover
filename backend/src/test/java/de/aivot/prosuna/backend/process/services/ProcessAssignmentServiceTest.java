package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.mail.services.ProcessInstanceMailService;
import de.aivot.prosuna.backend.mail.services.ProcessTaskMailService;
import de.aivot.prosuna.backend.permissions.repositories.VUserSystemPermissionRepository;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.InstanceAssignmentActionNodeV1;
import de.aivot.prosuna.backend.process.dtos.ProcessAssignmentOptionDTO;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.thymeleaf.templateresolver.AbstractConfigurableTemplateResolver;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcessAssignmentServiceTest {
    private final ProcessInstanceRepository instances = mock(ProcessInstanceRepository.class);
    private final ProcessInstanceTaskRepository tasks = mock(ProcessInstanceTaskRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final UserService userService = mock(UserService.class);
    private final ProcessInstanceHistoryEventRepository events = mock(ProcessInstanceHistoryEventRepository.class);
    private final VUserSystemPermissionRepository systemPermissions = mock(VUserSystemPermissionRepository.class);
    private final PermissionService permissions = new PermissionService(null, null, systemPermissions, null, null, null, instances);
    private final AuditService auditService = mock(AuditService.class);
    private final ScopedAuditService audit = mock(ScopedAuditService.class);
    private final ProcessNodeRepository nodes = mock(ProcessNodeRepository.class);
    private final ProcessNodeDefinitionService nodeDefinitions = mock(ProcessNodeDefinitionService.class);
    private final ProcessTaskMailService taskMails = mock(ProcessTaskMailService.class);
    private final ProcessInstanceMailService instanceMails = mock(ProcessInstanceMailService.class);
    private final ProcessNodeEntity node = new ProcessNodeEntity();
    private final ProcessNodeDefinition<?> nodeDefinition = mock(ProcessNodeDefinition.class);
    private ProcessAssignmentService service;
    private final UserEntity actor = user("actor");
    private final UserEntity recipient = user("recipient");
    private final ProcessInstanceEntity instance = new ProcessInstanceEntity().setId(17L).setProcessId(2)
            .setStatus(ProcessInstanceStatus.Running).setAssignedUserId("previous");
    private final ProcessInstanceTaskEntity task = new ProcessInstanceTaskEntity().setId(5L).setProcessInstanceId(17L)
            .setProcessNodeId(9).setStatus(ProcessTaskStatus.Running).setAssignedUserId("previous");

    @BeforeEach
    void setup() throws ResponseException {
        when(auditService.createScopedAuditService(any(), anyString())).thenReturn(audit);
        when(audit.create()).thenAnswer(invocation -> AuditLogPayload.create(audit));
        service = new ProcessAssignmentService(permissions, users, instances, tasks, auditService,
                new ProcessNodeExecutionLoggerFactory(events, null), userService, mock(AbstractConfigurableTemplateResolver.class),
                nodes, nodeDefinitions, taskMails, instanceMails);
        when(nodes.findById(9)).thenReturn(Optional.of(node));
        doReturn(Optional.of(nodeDefinition)).when(nodeDefinitions).getProcessNodeDefinition(node);
        when(userService.retrieve("previous")).thenReturn(Optional.of(user("previous")));
        when(userService.retrieve("recipient")).thenReturn(Optional.of(recipient));
        when(instances.lockAccessById(17L)).thenReturn(Optional.of(17L));
        when(tasks.findInstanceIdById(5L)).thenReturn(Optional.of(17L));
        when(instances.findById(17L)).thenReturn(Optional.of(instance));
        when(tasks.findById(5L)).thenReturn(Optional.of(task));
        when(users.findById("recipient")).thenReturn(Optional.of(recipient));
        when(instances.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(tasks.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void rejectsBothInstanceAndTaskReassignmentDuringALock() {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        instance.setStatus(ProcessInstanceStatus.Locked);
        when(instances.existsByIdAndStatus(17L, ProcessInstanceStatus.Locked)).thenReturn(true);
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> service.reassignInstance(actor, 17L, null)).getStatus());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> service.reassignTask(actor, 5L, "recipient")).getStatus());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> service.taskOptions("actor", 5L)).getStatus());
        verifyNoInteractions(audit, events);
        verify(tasks, never()).saveAndFlush(any());
    }

    @Test
    void assignsWithinScopeAndAuditsOldAndNewAssignee() throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        grant("recipient", PROCESS_INSTANCE_READ);
        var result = service.reassignInstance(actor, 17L, "recipient");
        assertEquals("recipient", result.getAssignedUserId());
        assertNotNull(result.getUpdated());
        assertEquals("previous", task.getAssignedUserId());
        verify(instances).saveAndFlush(instance);
        var history = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events).save(history.capture());
        assertNull(history.getValue().getProcessInstanceTaskId());
        assertEquals(true, history.getValue().getDetails().get("manualIntervention"));
        var payload = ArgumentCaptor.forClass(AuditLogPayload.class);
        verify(audit).addAuditEntry(payload.capture());
        assertNotNull(payload.getValue().getDiff());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reassignsTasksWithScopedOrSystemPermissions(boolean systemAccess) throws Exception {
        if (systemAccess) {
            when(systemPermissions.hasPermission("actor", PROCESS_INSTANCE_EDIT_TASK)).thenReturn(true);
            when(systemPermissions.hasPermissionWithoutDeputies("recipient", PROCESS_INSTANCE_READ)).thenReturn(true);
            when(systemPermissions.hasPermissionWithoutDeputies("recipient", PROCESS_INSTANCE_EDIT_TASK)).thenReturn(true);
        } else {
            grant("actor", PROCESS_INSTANCE_EDIT_TASK);
            grant("recipient", PROCESS_INSTANCE_READ);
            grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        }
        var result = service.reassignTask(actor, 5L, "recipient");
        var history = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events).save(history.capture());
        assertEquals(5L, history.getValue().getProcessInstanceTaskId());
        assertEquals(true, history.getValue().getDetails().get("manualIntervention"));
        assertEquals("recipient", result.getAssignedUserId());
        assertEquals(ProcessTaskStatus.AwaitingStaff, result.getStatus());
        assertNull(result.getFinished());
        assertEquals("previous", instance.getAssignedUserId());
        verify(audit).addAuditEntry(any());
    }

    @Test
    void manualTaskReassignmentNotifiesTheNewAndThePreviousAssignee() throws Exception {
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);

        service.reassignTask(actor, 5L, "recipient");

        // The mail services leave out the person who made the change, so the actor is passed on as its trigger.
        verify(taskMails).sendAssigned(same(actor), same(recipient), same(instance), same(task), same(node), same(nodeDefinition), eq(true));
        verify(taskMails).sendUnassigned(same(actor), argThat(user -> "previous".equals(user.getId())), same(instance), same(task), same(node), same(nodeDefinition));
        verifyNoInteractions(instanceMails);
    }

    @Test
    void assigningATaskThatHadNoAssigneeNotifiesOnlyTheNewAssignee() throws Exception {
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        task.setAssignedUserId(null);

        service.reassignTask(actor, 5L, "recipient");

        verify(taskMails).sendAssigned(same(actor), same(recipient), same(instance), same(task), same(node), same(nodeDefinition), eq(false));
        verify(taskMails, never()).sendUnassigned(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aFailedMailKeepsTheManualTaskReassignmentAndIsRecordedInTheHistory() throws Exception {
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        doThrow(new IllegalStateException("SMTP unavailable")).when(taskMails)
                .sendAssigned(any(), any(), any(), any(), any(), any(), anyBoolean());

        var result = service.reassignTask(actor, 5L, "recipient");

        assertEquals("recipient", result.getAssignedUserId());
        // The previous assignee is still informed, and the failed mail adds an entry next to the reassignment itself.
        verify(taskMails).sendUnassigned(any(), any(), any(), any(), any(), any());
        var saved = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events, times(2)).save(saved.capture());
        assertEquals("E-Mail-Benachrichtigung nicht versendet", saved.getValue().getTitle());
        assertEquals(ProcessNodeExecutionLogLevel.Warn, saved.getValue().getLevel());
    }

    @Test
    void manualInstanceReassignmentNotifiesTheNewAndThePreviousAssignee() throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        grant("recipient", PROCESS_INSTANCE_READ);

        service.reassignInstance(actor, 17L, "recipient");

        verify(instanceMails).sendAssigned(same(actor), same(recipient), same(instance), eq(true));
        verify(instanceMails).sendUnassigned(same(actor), argThat(user -> "previous".equals(user.getId())), same(instance), eq(true));
        verifyNoInteractions(taskMails);
    }

    /** The history of an instance shows its errors, but not its warnings. */
    @Test
    void aFailedMailAboutTheInstanceStaysAnErrorOfTheInstance() throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        grant("recipient", PROCESS_INSTANCE_READ);
        doThrow(new IllegalStateException("SMTP unavailable")).when(instanceMails).sendAssigned(any(), any(), any(), anyBoolean());

        service.reassignInstance(actor, 17L, "recipient");

        var saved = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events, times(2)).save(saved.capture());
        assertEquals("E-Mail-Benachrichtigung nicht versendet", saved.getValue().getTitle());
        assertEquals(ProcessNodeExecutionLogLevel.Error, saved.getValue().getLevel());
    }

    @Test
    void manualInstanceUnassignmentNotifiesOnlyThePreviousAssignee() throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);

        service.reassignInstance(actor, 17L, null);

        verify(instanceMails).sendUnassigned(same(actor), argThat(user -> "previous".equals(user.getId())), same(instance), eq(false));
        verify(instanceMails, never()).sendAssigned(any(), any(), any(), anyBoolean());
    }

    @Test
    void reassigningStartedTaskWaitsForNewAssigneeAndAuditsStatus() throws Exception {
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        task.setStatus(ProcessTaskStatus.InProgress);

        assertEquals(ProcessTaskStatus.AwaitingStaff, service.reassignTask(actor, 5L, "recipient").getStatus());

        var payload = ArgumentCaptor.forClass(AuditLogPayload.class);
        verify(audit).addAuditEntry(payload.capture());
        assertEquals(Map.of("old", ProcessTaskStatus.InProgress, "new", ProcessTaskStatus.AwaitingStaff),
                payload.getValue().getDiff().get("status"));
    }

    @Test
    void assigningSamePersonKeepsWorkInProgress() throws Exception {
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        task.setStatus(ProcessTaskStatus.InProgress).setAssignedUserId("recipient");

        assertEquals(ProcessTaskStatus.InProgress, service.reassignTask(actor, 5L, "recipient").getStatus());
        verifyNoInteractions(taskMails);
    }

    @ParameterizedTest
    @EnumSource(value = ProcessTaskStatus.class, names = {"Paused", "AwaitingCustomer", "AwaitingPayment"})
    void reassignmentPreservesSpecialWaitingStatuses(ProcessTaskStatus status) throws Exception {
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        task.setStatus(status);

        assertEquals(status, service.reassignTask(actor, 5L, "recipient").getStatus());
    }

    @Test
    void rejectsActorWithPermissionOnlyOnAnotherInstance() throws Exception {
        when(instances.hasPermission("actor", 18L, PROCESS_INSTANCE_REASSIGN)).thenReturn(true);
        when(instances.hasPermission("actor", 18L, PROCESS_INSTANCE_EDIT_TASK)).thenReturn(true);
        assertThrows(ResponseException.class, () -> service.reassignInstance(actor, 17L, "recipient"));
        assertThrows(ResponseException.class, () -> service.reassignTask(actor, 5L, "recipient"));
        assertThrows(ResponseException.class, () -> service.instanceOptions("actor", 17L));
        assertThrows(ResponseException.class, () -> service.manualInstanceOptions("actor", 17L));
        assertThrows(ResponseException.class, () -> service.requireManualInstanceAssignee("actor", 17L, "recipient"));
        assertThrows(ResponseException.class, () -> service.taskOptions("actor", 5L));
        verify(instances, never()).findManualInstanceAssignmentOptions(anyLong(), anyString(), any());
        verifyNoInteractions(users, audit);
        verify(instances, never()).saveAndFlush(any());
        verify(tasks, never()).saveAndFlush(any());
    }

    @Test
    void separatesReassignmentAndTaskEditPermissions() throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        assertThrows(ResponseException.class, () -> service.reassignTask(actor, 5L, "recipient"));
        verify(tasks, never()).saveAndFlush(any());
    }

    @Test
    void checksRecipientsOnTheActualInstanceAtSaveTime() throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        when(instances.hasPermissionWithoutDeputies("recipient", 18L, PROCESS_INSTANCE_READ)).thenReturn(true);
        assertThrows(ResponseException.class, () -> service.reassignInstance(actor, 17L, "recipient"));
        grant("recipient", PROCESS_INSTANCE_READ);
        assertThrows(ResponseException.class, () -> service.reassignTask(actor, 5L, "recipient"));
        verifyNoInteractions(audit);
        verify(instances, never()).saveAndFlush(any());
        verify(tasks, never()).saveAndFlush(any());
    }

    @Test
    void rejectsInactiveDeletedAndMissingRecipients() throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        grant("recipient", PROCESS_INSTANCE_READ);
        recipient.setEnabled(false);
        assertThrows(ResponseException.class, () -> service.reassignInstance(actor, 17L, "recipient"));
        recipient.setEnabled(true).setDeletedInIdp(true);
        assertThrows(ResponseException.class, () -> service.reassignInstance(actor, 17L, "recipient"));
        assertThrows(ResponseException.class, () -> service.reassignInstance(actor, 17L, "missing"));
        verifyNoInteractions(audit);
    }

    @Test
    void manualInstanceUnassignmentRetainsItsActorInHistory() throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        assertNull(service.reassignInstance(actor, 17L, null).getAssignedUserId());
        assertEquals("previous", task.getAssignedUserId());
        verifyNoInteractions(users);
        verify(audit).addAuditEntry(any());
        var event = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events).save(event.capture());
        assertEquals("actor", event.getValue().getTriggeringUserId());
        assertEquals("Zuweisung des Vorgangs geändert", event.getValue().getTitle());
        assertEquals("Die Zuweisung des Vorgangs wurde durch die Mitarbeiter:in „actor“ von „previous“ entfernt.",
                event.getValue().getMessage());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectsClearingTaskAssignmentsEvenWithSystemPermission(boolean systemAccess) {
        if (systemAccess) when(systemPermissions.hasPermission("actor", PROCESS_INSTANCE_EDIT_TASK)).thenReturn(true);
        else grant("actor", PROCESS_INSTANCE_EDIT_TASK);

        var exception = assertThrows(ResponseException.class, () -> service.reassignTask(actor, 5L, null));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("Die Zuweisung einer Aufgabe kann nicht aufgehoben werden. Bitte wählen Sie eine andere Person aus.", exception.getMessage());
        assertEquals("previous", task.getAssignedUserId());
        assertNull(task.getUpdated());
        verify(tasks, never()).saveAndFlush(any());
        verifyNoInteractions(audit, users);
    }

    @Test
    void listsOnlyEligibleRecipientsIncludingGlobalGrantsAndRechecksWhenSaving() throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        grant("recipient", PROCESS_INSTANCE_READ);
        var global = user("global");
        var otherScope = user("other-scope");
        when(systemPermissions.hasPermissionWithoutDeputies("global", PROCESS_INSTANCE_READ)).thenReturn(true);
        when(systemPermissions.hasPermissionWithoutDeputies("global", PROCESS_INSTANCE_EDIT_TASK)).thenReturn(true);
        when(instances.hasPermissionWithoutDeputies("other-scope", 18L, PROCESS_INSTANCE_READ)).thenReturn(true);
        when(users.findAllByEnabledTrueAndDeletedInIdpFalseOrderByFullNameAsc()).thenReturn(List.of(recipient, global, otherScope));
        assertEquals(List.of("recipient", "global"), service.instanceOptions("actor", 17L).stream().map(option -> option.id()).toList());
        assertEquals(List.of("global"), service.taskOptions("actor", 5L).stream().map(option -> option.id()).toList());
        when(instances.hasPermissionWithoutDeputies("recipient", 17L, PROCESS_INSTANCE_READ)).thenReturn(false);
        assertThrows(ResponseException.class, () -> service.reassignInstance(actor, 17L, "recipient"));
        verifyNoInteractions(audit);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void manualAssignmentUsesActorsEffectiveAccessAndRechecksRecipientsMembership(boolean systemAccess) throws ResponseException {
        if (systemAccess) {
            when(systemPermissions.hasPermission("actor", PROCESS_INSTANCE_REASSIGN)).thenReturn(true);
        } else {
            when(instances.hasPermission("actor", 17L, PROCESS_INSTANCE_REASSIGN)).thenReturn(true);
        }
        var options = List.of(new ProcessAssignmentOptionDTO("recipient", "Recipient", null));
        when(instances.findManualInstanceAssignmentOptions(17L, PROCESS_INSTANCE_READ, null)).thenReturn(options);
        when(instances.findManualInstanceAssignmentOptions(17L, PROCESS_INSTANCE_READ, "recipient"))
                .thenReturn(options).thenReturn(List.of());

        assertEquals(options, service.manualInstanceOptions("actor", 17L));
        service.requireManualInstanceAssignee("actor", 17L, "recipient");
        var error = assertThrows(ResponseException.class,
                () -> service.requireManualInstanceAssignee("actor", 17L, "recipient"));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertThrows(ResponseException.class, () -> service.requireManualInstanceAssignee(17L, "recipient"));
    }

    @Test
    void runtimeOptionsFilterCurrentRightsForAutomaticRecipientAndManualDispatcher() throws Exception {
        when(instances.existsById(17L)).thenReturn(true);
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("dispatcher", PROCESS_INSTANCE_READ);
        grant("dispatcher", PROCESS_INSTANCE_EDIT_TASK);
        grant("dispatcher", PROCESS_INSTANCE_REASSIGN);
        var dispatcher = user("dispatcher");
        when(users.findAllByEnabledTrueAndDeletedInIdpFalseOrderByFullNameAsc())
                .thenReturn(List.of(recipient, dispatcher));

        assertEquals(List.of("recipient", "dispatcher"), service.runtimeInstanceOptions(17L, List.of())
                .stream().map(option -> option.id()).toList());
        assertEquals(List.of("dispatcher"), service.runtimeInstanceOptions(17L,
                        List.of(PROCESS_INSTANCE_EDIT_TASK, PROCESS_INSTANCE_REASSIGN))
                .stream().map(option -> option.id()).toList());

        service.requireRuntimeInstanceAssignee(17L, "recipient");
        when(instances.hasPermissionWithoutDeputies("recipient", 17L, PROCESS_INSTANCE_READ)).thenReturn(false);
        assertThrows(ResponseException.class, () -> service.requireRuntimeInstanceAssignee(17L, "recipient"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void excludesDeputyOnlyRecipientsFromOptionsAndAllAssignmentPaths(boolean systemAccess) throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        for (var key : List.of(PROCESS_INSTANCE_READ, PROCESS_INSTANCE_EDIT_TASK)) {
            if (systemAccess) when(systemPermissions.hasPermission("recipient", key)).thenReturn(true);
            else when(instances.hasPermission("recipient", 17L, key)).thenReturn(true);
        }
        when(users.findAllByEnabledTrueAndDeletedInIdpFalseOrderByFullNameAsc()).thenReturn(List.of(recipient));

        assertTrue(service.instanceOptions("actor", 17L).isEmpty());
        assertTrue(service.taskOptions("actor", 5L).isEmpty());
        var error = assertThrows(ResponseException.class, () -> service.reassignInstance(actor, 17L, "recipient"));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertTrue(error.getMessage().contains("Stellvertretung"));
        assertThrows(ResponseException.class, () -> service.reassignTask(actor, 5L, "recipient"));
        assertThrows(ResponseException.class, () -> service.saveRuntimeAssignment(task, "recipient"));
        assertEquals("previous", instance.getAssignedUserId());
        assertEquals("previous", task.getAssignedUserId());
        verify(instances, never()).saveAndFlush(any());
        verify(tasks, never()).saveAndFlush(any());
        verifyNoInteractions(audit);
    }

    @ParameterizedTest
    @ValueSource(strings = {PROCESS_INSTANCE_READ, PROCESS_INSTANCE_EDIT_TASK})
    void requiresEachTaskPermissionIndependentlyOfDeputies(String deputyOnlyPermission) throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        when(instances.hasPermissionWithoutDeputies("recipient", 17L, deputyOnlyPermission)).thenReturn(false);
        when(users.findAllByEnabledTrueAndDeletedInIdpFalseOrderByFullNameAsc()).thenReturn(List.of(recipient));

        assertEquals(PROCESS_INSTANCE_READ.equals(deputyOnlyPermission) ? 0 : 1,
                service.instanceOptions("actor", 17L).size());
        assertTrue(service.taskOptions("actor", 5L).isEmpty());
        assertThrows(ResponseException.class, () -> service.reassignTask(actor, 5L, "recipient"));
        verify(tasks, never()).saveAndFlush(any());
        verifyNoInteractions(audit);
    }

    @Test
    void allowsDeputiesToAssignTasksToEligibleRecipients() throws Exception {
        when(instances.hasPermission("actor", 17L, PROCESS_INSTANCE_EDIT_TASK)).thenReturn(true);
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);

        assertEquals("recipient", service.reassignTask(actor, 5L, "recipient").getAssignedUserId());
        verify(audit).addAuditEntry(any());
    }

    @ParameterizedTest
    @EnumSource(value = ProcessTaskStatus.class, names = {"Completed", "Aborted", "Failed", "Restarted"})
    void preservesAssignmentsOnFinishedTasks(ProcessTaskStatus status) throws Exception {
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        task.setStatus(status);
        assertThrows(ResponseException.class, () -> service.reassignTask(actor, 5L, "recipient"));
        assertThrows(ResponseException.class, () -> service.taskOptions("actor", 5L));
        verify(tasks, never()).saveAndFlush(any());
        verifyNoInteractions(audit, users);
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceStatus.class, names = {"Completed", "Aborted"})
    void preservesAssignmentsOnFinishedInstancesEvenWithSystemPermission(ProcessInstanceStatus status) throws Exception {
        when(systemPermissions.hasPermission("actor", PROCESS_INSTANCE_REASSIGN)).thenReturn(true);
        instance.setStatus(status);

        var error = assertThrows(ResponseException.class, () -> service.reassignInstance(actor, 17L, "recipient"));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertThrows(ResponseException.class, () -> service.reassignInstance(actor, 17L, null));
        assertThrows(ResponseException.class, () -> service.instanceOptions("actor", 17L));
        assertThrows(ResponseException.class, () -> service.manualInstanceOptions("actor", 17L));
        assertThrows(ResponseException.class, () -> service.requireManualInstanceAssignee("actor", 17L, "recipient"));
        verify(instances, never()).findManualInstanceAssignmentOptions(anyLong(), anyString(), any());
        assertEquals("previous", instance.getAssignedUserId());
        assertNull(instance.getUpdated());
        verify(instances, never()).saveAndFlush(any());
        verifyNoInteractions(audit, users);
    }

    @Test
    void allowsAssigningFailedInstancesForRecovery() throws Exception {
        grant("actor", PROCESS_INSTANCE_REASSIGN);
        grant("recipient", PROCESS_INSTANCE_READ);
        instance.setStatus(ProcessInstanceStatus.Failed);
        when(users.findAllByEnabledTrueAndDeletedInIdpFalseOrderByFullNameAsc()).thenReturn(List.of(recipient));

        assertEquals(List.of("recipient"), service.instanceOptions("actor", 17L).stream().map(option -> option.id()).toList());
        assertEquals("recipient", service.reassignInstance(actor, 17L, "recipient").getAssignedUserId());
        assertEquals(ProcessInstanceStatus.Failed, instance.getStatus());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void automaticEligibilityRequiresBothOwnTaskPermissionsInTheActualScope(boolean systemAccess) {
        for (var key : List.of(PROCESS_INSTANCE_READ, PROCESS_INSTANCE_EDIT_TASK)) {
            when(instances.hasPermissionWithoutDeputies("recipient", 18L, key)).thenReturn(true);
            when(instances.hasPermission("recipient", 17L, key)).thenReturn(true);
        }
        assertFalse(service.canReceiveTaskAssignment("recipient", 17L, List.of(PROCESS_INSTANCE_EDIT_TASK)));
        if (systemAccess) {
            when(systemPermissions.hasPermissionWithoutDeputies("recipient", PROCESS_INSTANCE_EDIT_TASK)).thenReturn(true);
        } else {
            grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        }
        assertFalse(service.canReceiveTaskAssignment("recipient", 17L, List.of(PROCESS_INSTANCE_EDIT_TASK)));
        if (systemAccess) {
            when(systemPermissions.hasPermissionWithoutDeputies("recipient", PROCESS_INSTANCE_READ)).thenReturn(true);
        } else {
            grant("recipient", PROCESS_INSTANCE_READ);
        }
        assertTrue(service.canReceiveTaskAssignment("recipient", 17L, List.of(PROCESS_INSTANCE_EDIT_TASK)));
        assertFalse(service.canReceiveTaskAssignment("recipient", 17L, List.of(PROCESS_INSTANCE_UPDATE)));
        recipient.setEnabled(false);
        assertFalse(service.canReceiveTaskAssignment("recipient", 17L, List.of()));
        recipient.setEnabled(true).setDeletedInIdp(true);
        assertFalse(service.canReceiveTaskAssignment("recipient", 17L, List.of()));
        assertFalse(service.canReceiveTaskAssignment("missing", 17L, List.of()));
    }

    @Test
    void runtimeAssignmentsUseInstanceLockAndCheckCurrentRights() throws Exception {
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        service.saveRuntimeAssignment(task, "recipient");
        assertEquals("recipient", task.getAssignedUserId());
        assertEquals(ProcessTaskStatus.AwaitingStaff, task.getStatus());
        var order = inOrder(instances, tasks);
        order.verify(instances).lockAccessById(17L);
        order.verify(instances).hasPermissionWithoutDeputies("recipient", 17L, PROCESS_INSTANCE_READ);
        order.verify(instances).hasPermissionWithoutDeputies("recipient", 17L, PROCESS_INSTANCE_EDIT_TASK);
        order.verify(tasks).saveAndFlush(task);
        verifyNoInteractions(audit);
    }

    @Test
    void runtimeAssignmentTakesTheTaskBackFromTheParticipant() throws Exception {
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        task.setStatus(ProcessTaskStatus.AwaitingCustomer).setAssignedUserId(null).setAssignedCustomerIdentityId("applicant");

        service.saveRuntimeAssignment(task, "recipient");

        assertEquals("recipient", task.getAssignedUserId());
        assertNull(task.getAssignedCustomerIdentityId());
        assertEquals(ProcessTaskStatus.AwaitingStaff, task.getStatus());
    }

    @Test
    void taskOnlyReturnsFromTheParticipantToSomeoneWithThePermissionsOfTheElement() throws Exception {
        useNodeDefinition(new InstanceAssignmentActionNodeV1(null, null, null));
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        task.setStatus(ProcessTaskStatus.AwaitingCustomer).setAssignedUserId(null).setAssignedCustomerIdentityId("applicant");

        assertThrows(ResponseException.class, () -> service.saveRuntimeAssignment(task, "recipient"));
        assertNull(task.getAssignedUserId());
        assertEquals("applicant", task.getAssignedCustomerIdentityId());
        assertEquals(ProcessTaskStatus.AwaitingCustomer, task.getStatus());
        verify(tasks, never()).saveAndFlush(any());

        grant("recipient", PROCESS_INSTANCE_REASSIGN);
        service.saveRuntimeAssignment(task, "recipient");
        assertEquals("recipient", task.getAssignedUserId());
        assertNull(task.getAssignedCustomerIdentityId());
        assertEquals(ProcessTaskStatus.AwaitingStaff, task.getStatus());
    }

    @Test
    void rejectsRuntimeAssignmentAfterPermissionWithdrawal() throws Exception {
        grant("recipient", PROCESS_INSTANCE_READ);
        assertThrows(ResponseException.class, () -> service.saveRuntimeAssignment(task, "recipient"));
        assertEquals("previous", task.getAssignedUserId());
        verify(tasks, never()).saveAndFlush(any());
        verify(instances).lockAccessById(17L);
    }

    @ParameterizedTest
    @CsvSource({"false, Running, Running", "true, Running, Running", "false, Running, Paused", "false, Failed, AwaitingStaff"})
    void instanceAssignmentTasksRequireTheRecipientsOwnReassignPermission(boolean systemAccess, ProcessInstanceStatus instanceStatus,
                                                                          ProcessTaskStatus taskStatus) throws Exception {
        instance.setStatus(instanceStatus);
        task.setStatus(taskStatus);
        useNodeDefinition(new InstanceAssignmentActionNodeV1(null, null, null));
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        // Neither a deputyship nor the permission for another instance is sufficient.
        when(instances.hasPermission("recipient", 17L, PROCESS_INSTANCE_REASSIGN)).thenReturn(true);
        when(instances.hasPermissionWithoutDeputies("recipient", 18L, PROCESS_INSTANCE_REASSIGN)).thenReturn(true);
        when(users.findAllByEnabledTrueAndDeletedInIdpFalseOrderByFullNameAsc()).thenReturn(List.of(recipient));

        assertTrue(service.taskOptions("actor", 5L).isEmpty());
        var error = assertThrows(ResponseException.class, () -> service.reassignTask(actor, 5L, "recipient"));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertThrows(ResponseException.class, () -> service.saveRuntimeAssignment(task, "recipient"));
        assertEquals("previous", task.getAssignedUserId());
        verify(tasks, never()).saveAndFlush(any());
        verifyNoInteractions(audit, events);

        if (systemAccess) {
            when(systemPermissions.hasPermissionWithoutDeputies("recipient", PROCESS_INSTANCE_REASSIGN)).thenReturn(true);
        } else {
            grant("recipient", PROCESS_INSTANCE_REASSIGN);
        }
        assertEquals(List.of("recipient"), service.taskOptions("actor", 5L).stream().map(option -> option.id()).toList());
        assertEquals("recipient", service.reassignTask(actor, 5L, "recipient").getAssignedUserId());
        task.setAssignedUserId("previous");
        service.saveRuntimeAssignment(task, "recipient");
        assertEquals("recipient", task.getAssignedUserId());
    }

    @Test
    void otherTasksDoNotRequireTheReassignPermission() throws Exception {
        useNodeDefinition(mock(ProcessNodeDefinition.class, CALLS_REAL_METHODS));
        grant("actor", PROCESS_INSTANCE_EDIT_TASK);
        grant("recipient", PROCESS_INSTANCE_READ);
        grant("recipient", PROCESS_INSTANCE_EDIT_TASK);
        when(users.findAllByEnabledTrueAndDeletedInIdpFalseOrderByFullNameAsc()).thenReturn(List.of(recipient));

        assertEquals(List.of("recipient"), service.taskOptions("actor", 5L).stream().map(option -> option.id()).toList());
        assertEquals("recipient", service.reassignTask(actor, 5L, "recipient").getAssignedUserId());
    }

    private void useNodeDefinition(ProcessNodeDefinition<?> definition) {
        doReturn(Optional.of(definition)).when(nodeDefinitions).getProcessNodeDefinition(node);
    }

    private void grant(String userId, String permission) {
        when(instances.hasPermission(userId, 17L, permission)).thenReturn(true);
        when(instances.hasPermissionWithoutDeputies(userId, 17L, permission)).thenReturn(true);
    }

    private static UserEntity user(String id) {
        return new UserEntity().setId(id).setFullName(id).setEnabled(true).setDeletedInIdp(false);
    }
}
