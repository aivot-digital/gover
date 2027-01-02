package de.aivot.prosuna.backend.process.workers;

import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.repositories.PaymentTransactionRepository;
import de.aivot.prosuna.backend.payment.services.PaymentTaskAttemptService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.communication.services.CommunicationService;
import de.aivot.prosuna.backend.department.services.DepartmentService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.mail.services.ProcessInstanceMailService;
import de.aivot.prosuna.backend.mail.services.ProcessTaskMailService;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.InstanceAssignmentActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.InstanceUnassignmentActionNodeV1;
import de.aivot.prosuna.backend.process.entities.ProcessEdgeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionBrokenImplementation;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultInstanceAssigned;
import de.aivot.prosuna.backend.process.repositories.ProcessEdgeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.services.ProcessAssignmentService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodePortResolver;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import de.aivot.prosuna.backend.user.services.UserDeputyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import de.aivot.prosuna.backend.process.services.ProcessWorkRequestService;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InstanceAssignmentResultHandlerTest {
    private final ProcessAssignmentService assignments = mock(ProcessAssignmentService.class);
    private final ProcessWorkRequestService workRequests = mock(ProcessWorkRequestService.class);
    private final ProcessInstanceRepository instances = mock(ProcessInstanceRepository.class);
    private final ProcessInstanceTaskRepository tasks = mock(ProcessInstanceTaskRepository.class);
    private final ProcessEdgeRepository edges = mock(ProcessEdgeRepository.class);
    private final UserService users = mock(UserService.class);
    private final ProcessInstanceMailService instanceMail = mock(ProcessInstanceMailService.class);
    private final ProcessNodeExecutionLogger logger = mock(ProcessNodeExecutionLogger.class);
    private final InstanceAssignmentActionNodeV1 provider = new InstanceAssignmentActionNodeV1(
            mock(AssignmentContextAssigneeResolverService.class), assignments, mock(UserDeputyService.class));
    private final InstanceUnassignmentActionNodeV1 unassignmentProvider = new InstanceUnassignmentActionNodeV1();
    private final de.aivot.prosuna.backend.process.services.ProcessNodeService nodeService = mock(de.aivot.prosuna.backend.process.services.ProcessNodeService.class);
    private final ProcessNodeExecutionResultHandler handler = new ProcessNodeExecutionResultHandler(
            assignments, workRequests, mock(CommunicationService.class), instances, mock(de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository.class), tasks, edges, users,
            mock(ProcessTaskMailService.class), mock(ProcessNodeRepository.class),
            mock(ProcessNodeDefinitionService.class), mock(ProcessService.class),
            mock(DepartmentService.class), instanceMail, nodeService, null, mock(ProcessInstanceAttachmentService.class),
            mock(UserDeputyService.class),
            new ProsunaConfig(), null, null, mock(PaymentTransactionRepository.class), mock(PaymentTaskAttemptService.class));

    @BeforeEach
    void setUp() throws Exception {
        when(nodeService.resolvePorts(any(), any(), any())).thenReturn(new de.aivot.prosuna.backend.process.models.ProcessNodePortResolution(
                java.util.List.of(new de.aivot.prosuna.backend.process.models.ProcessNodePort("success", "Erfolg", "Fortsetzen")), java.util.List.of()));
        when(users.retrieve("previous")).thenReturn(Optional.of(user("previous")));
        when(users.retrieve("recipient")).thenReturn(Optional.of(user("recipient")));
        when(edges.findByFromNodeIdAndViaPort(12, "success"))
                .thenReturn(Optional.of(new ProcessEdgeEntity(1, 42, 3, 12, 13, "success")));
    }

    @Test
    void completionUsesResolvedNodePortsAndRejectsPortsRemovedByConfiguration() throws Exception {
        var dynamic = new de.aivot.prosuna.backend.process.models.ProcessNodePort("configured", "Konfiguriert", "Fortsetzen");
        when(nodeService.resolvePorts(any(), any(), any())).thenReturn(new de.aivot.prosuna.backend.process.models.ProcessNodePortResolution(java.util.List.of(dynamic), java.util.List.of()));
        when(edges.findByFromNodeIdAndViaPort(12, "configured")).thenReturn(Optional.of(new ProcessEdgeEntity(1, 42, 3, 12, 13, "configured")));
        var instance = instance();
        var task = task();
        var completion = new de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted().setViaPort("configured");
        completion.setProcessData(Map.of());
        handler.handleResult(logger, null, provider, new InstanceAssignmentActionNodeV1.Config(), node(), instance, task, null, completion);
        assertEquals(ProcessTaskStatus.Completed, task.getStatus());
        verify(workRequests).enqueueTransition(anyLong(), anyLong(), anyString(), anyInt());

        clearInvocations(tasks, workRequests);
        when(nodeService.resolvePorts(any(), any(), any())).thenReturn(new de.aivot.prosuna.backend.process.models.ProcessNodePortResolution(java.util.List.of(), java.util.List.of()));
        var newTask = task();
        var error = assertThrows(ProcessNodeExecutionExceptionBrokenImplementation.class, () -> handler.handleResult(
                logger, null, provider, new InstanceAssignmentActionNodeV1.Config(), node(), instance(), newTask, null, completion));
        assertTrue(error.getMessage().contains(provider.getKey()));
        assertFalse(error.getMessage().contains(node().getName()));
        assertTrue(error.getHistoryMessage().contains(node().getName()));
        assertEquals("configured", error.getHistoryDetails().get("portKey"));
        verify(tasks, never()).save(any());
        verifyNoInteractions(workRequests);
    }

    @Test
    void assignmentCompletesTaskMapsOutputAndQueuesNextNode() throws Exception {
        var instance = instance();
        var task = task();
        var node = node();
        node.setOutputMappings(Map.of("assignedUserId", "responsibleUserId"));

        handler.handleResult(logger, null, provider, new InstanceAssignmentActionNodeV1.Config(), node, instance, task, null, result("recipient"));

        assertEquals("recipient", instance.getAssignedUserId());
        assertEquals(ProcessTaskStatus.Completed, task.getStatus());
        assertEquals("recipient", task.getNodeData().get("assignedUserId"));
        assertEquals("recipient", task.getProcessData().get("responsibleUserId"));
        verify(assignments).requireRuntimeInstanceAssignee(99L, "recipient");
        verify(instances).save(instance);
        verify(tasks).save(task);
        verify(workRequests).enqueueTransition(anyLong(), anyLong(), anyString(), anyInt());
        verify(instanceMail).sendAssigned(isNull(), any(UserEntity.class), same(instance), eq(true));
        verify(instanceMail).sendUnassigned(isNull(), any(UserEntity.class), same(instance), eq(true));
    }

    @Test
    void invalidOutgoingPathDoesNotChangeAssignment() {
        when(edges.findByFromNodeIdAndViaPort(12, "success")).thenReturn(Optional.empty());
        var instance = instance();

        var error = assertThrows(ProcessNodeExecutionExceptionBrokenImplementation.class,
                () -> handler.handleResult(logger, null, provider, new InstanceAssignmentActionNodeV1.Config(), node(), instance, task(), null, result("recipient")));

        assertTrue(error.getMessage().contains(provider.getKey()));
        assertFalse(error.getMessage().contains(node().getName()));
        assertFalse(error.getMessage().contains("Erfolg"));
        assertTrue(error.getHistoryMessage().contains(node().getName()));
        assertTrue(error.getHistoryMessage().contains("Erfolg"));
        assertEquals("success", error.getHistoryDetails().get("portKey"));
        assertEquals("previous", instance.getAssignedUserId());
        verifyNoInteractions(instances, tasks, workRequests, instanceMail);
    }

    @Test
    void portResolutionProblemsAreRecordedInHistory() {
        var problem = "Der Schlüssel des Ausgangsports „Individuelle Angabe“ wird mehrfach verwendet.";
        when(nodeService.resolvePorts(any(), any(), any())).thenReturn(
                new de.aivot.prosuna.backend.process.models.ProcessNodePortResolution(java.util.List.of(), java.util.List.of(problem)));

        var error = assertThrows(ProcessNodeExecutionExceptionBrokenImplementation.class,
                () -> handler.handleResult(logger, null, provider, new InstanceAssignmentActionNodeV1.Config(),
                        node(), instance(), task(), null, result("recipient")));

        assertTrue(error.getMessage().contains(provider.getKey()));
        assertFalse(error.getMessage().contains("Individuelle Angabe"));
        assertTrue(error.getHistoryMessage().contains(problem));
        assertEquals(java.util.List.of(problem), error.getHistoryDetails().get("problems"));
        verifyNoInteractions(instances, tasks, workRequests);
    }

    @Test
    void failedPortResolutionExplainsWhyTheProcessCannotContinueWithoutRepeatingTheReason() {
        var resolution = ProcessNodePortResolver.failed();
        when(nodeService.resolvePorts(any(), any(), any())).thenReturn(resolution);
        var node = node().setName("Prüfung");

        var error = assertThrows(ProcessNodeExecutionExceptionBrokenImplementation.class,
                () -> handler.handleResult(logger, null, provider, new InstanceAssignmentActionNodeV1.Config(),
                        node, instance(), task(), null, result("recipient")));

        assertEquals("Der Vorgang kann am Prozesselement „Prüfung“ nicht fortgesetzt werden. "
                + "Die Ausgangsports und Fristen konnten nicht ermittelt werden. Prüfen Sie die Konfiguration des Prozesselements.",
                error.getHistoryMessage());
        assertEquals(resolution.problems(), error.getHistoryDetails().get("problems"));
        verifyNoInteractions(instances, tasks, workRequests);
    }

    @Test
    void revokedRecipientAccessDoesNotChangeAssignment() throws Exception {
        doThrow(ResponseException.badRequest("Kein Zugriff"))
                .when(assignments).requireRuntimeInstanceAssignee(99L, "recipient");
        var instance = instance();

        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class,
                () -> handler.handleResult(logger, null, provider, new InstanceAssignmentActionNodeV1.Config(), node(), instance, task(), null, result("recipient")));

        assertEquals("previous", instance.getAssignedUserId());
        verifyNoInteractions(instances, tasks, workRequests, instanceMail);
    }

    @Test
    void revokedMembershipPreventsManualAssignmentAndTaskCompletion() throws Exception {
        var instance = instance();
        var task = task().setStatus(ProcessTaskStatus.AwaitingStaff);
        var selected = result("recipient").requireDirectMembership();
        doThrow(ResponseException.badRequest("Kein Zugriff"))
                .when(assignments).requireManualInstanceAssignee(99L, "recipient");

        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> handler.handleResult(
                logger, user("dispatcher"), provider, new InstanceAssignmentActionNodeV1.Config(),
                node(), instance, task, null, selected));

        assertEquals("previous", instance.getAssignedUserId());
        assertEquals(ProcessTaskStatus.AwaitingStaff, task.getStatus());
        verifyNoInteractions(instances, tasks, workRequests, instanceMail);
    }

    @Test
    void invalidOutputMappingDoesNotChangeAssignment() {
        var instance = instance();
        var node = node();
        node.setOutputMappings(Map.of("assignedUserId", "case..owner"));

        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> handler.handleResult(logger, null, provider, new InstanceAssignmentActionNodeV1.Config(), node, instance, task(), null, result("recipient")));

        assertEquals("previous", instance.getAssignedUserId());
        verifyNoInteractions(instances, tasks, workRequests, instanceMail);
    }

    @Test
    void assigningExistingRecipientStillCompletesWithoutMail() throws Exception {
        var instance = instance();
        var task = task();

        handler.handleResult(logger, null, provider, new InstanceAssignmentActionNodeV1.Config(), node(), instance, task, null, result("previous"));

        assertEquals("previous", instance.getAssignedUserId());
        assertEquals(ProcessTaskStatus.Completed, task.getStatus());
        verify(logger).logf(ProcessNodeExecutionLogLevel.Info, false, true,
                "Zuweisung zu Vorgang unverändert",
                "Der Vorgang bleibt „previous“ zugewiesen. Die Aktion wurde automatisch ausgeführt.");
        verifyNoInteractions(instanceMail);
    }

    @Test
    void removingAssignmentCompletesTaskAndNotifiesPreviousRecipient() throws Exception {
        var instance = instance();
        var task = task();

        handler.handleResult(logger, null, unassignmentProvider, new InstanceUnassignmentActionNodeV1.Config(), node(), instance, task, null, clearResult());

        assertNull(instance.getAssignedUserId());
        assertEquals(ProcessTaskStatus.Completed, task.getStatus());
        assertNotNull(task.getFinished());
        assertEquals(Map.of("case", "data"), task.getProcessData());
        verify(instances).save(instance);
        verify(tasks).save(task);
        verify(workRequests).enqueueTransition(anyLong(), anyLong(), anyString(), anyInt());
        verify(instanceMail).sendUnassigned(isNull(), any(UserEntity.class), same(instance), eq(false));
        verify(instanceMail, never()).sendAssigned(any(), any(), any(), anyBoolean());
        verify(assignments, never()).requireRuntimeInstanceAssignee(anyLong(), anyString());
    }

    @Test
    void removingAbsentAssignmentStillCompletesWithoutNotification() throws Exception {
        var instance = instance().setAssignedUserId(null);
        var task = task();

        handler.handleResult(logger, null, unassignmentProvider, new InstanceUnassignmentActionNodeV1.Config(), node(), instance, task, null, clearResult());

        assertNull(instance.getAssignedUserId());
        assertEquals(ProcessTaskStatus.Completed, task.getStatus());
        verify(workRequests).enqueueTransition(anyLong(), anyLong(), anyString(), anyInt());
        verifyNoInteractions(instanceMail);
    }

    private static ProcessNodeExecutionResultInstanceAssigned result(String userId) {
        var result = ProcessNodeExecutionResultInstanceAssigned.assignAndContinue(userId, "success");
        result.setNodeData(Map.of("assignedUserId", userId));
        result.setProcessData(Map.of("case", "data"));
        return result;
    }

    private static ProcessNodeExecutionResultInstanceAssigned clearResult() {
        var result = ProcessNodeExecutionResultInstanceAssigned.clear().setViaPort("success");
        result.setProcessData(Map.of("case", "data"));
        return result;
    }

    private static ProcessInstanceEntity instance() {
        return new ProcessInstanceEntity().setId(99L).setAssignedUserId("previous")
                .setStatus(ProcessInstanceStatus.Running);
    }

    private static ProcessInstanceTaskEntity task() {
        return new ProcessInstanceTaskEntity().setId(17L).setProcessInstanceId(99L)
                .setStatus(ProcessTaskStatus.Running).setProcessData(Map.of("case", "data"));
    }

    private static ProcessNodeEntity node() {
        return new ProcessNodeEntity().setId(12).setName("Vorgang zuweisen")
                .setOutputMappings(Map.of());
    }

    private static UserEntity user(String id) {
        return new UserEntity().setId(id).setFullName(id);
    }
}
