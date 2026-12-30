package de.aivot.prosuna.backend.process.workers;

import static de.aivot.prosuna.backend.process.ProcessTaskExecutionTestSupport.passthrough;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultInstanceCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.*;
import de.aivot.prosuna.backend.process.services.ProcessDataService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodeExecutionLoggerFactory;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessTaskExecutionService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import jakarta.annotation.Nonnull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.UnexpectedRollbackException;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProcessWorkerTest {
    @Test
    void lateFailureKeepsTheLockAndPreventsAutomaticRedispatch() {
        var instance = runningInstance().setStatus(ProcessInstanceStatus.Locked);
        var instances = mock(ProcessInstanceRepository.class);
        when(instances.findById(42L)).thenReturn(Optional.of(instance));
        var logger = mock(ProcessNodeExecutionLogger.class);
        var factory = mock(ProcessNodeExecutionLoggerFactory.class);
        when(factory.create(42L, null, null, null)).thenReturn(logger);
        var worker = createWorker(instances, mock(ProcessInstanceTaskRepository.class), factory, passthrough());
        worker.recordFailedExecution(42L, null, new UnexpectedRollbackException("rollback"));
        assertEquals(ProcessInstanceStatus.Locked, instance.getStatus());
        verify(logger).recordFailureWhileLocked();
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceStatus.class, names = {"Aborted", "Completed"})
    void recordsLateFailureWithoutChangingFinishedInstanceOrTask(ProcessInstanceStatus status) {
        var instance = runningInstance().setStatus(status);
        var instances = mock(ProcessInstanceRepository.class);
        when(instances.findById(42L)).thenReturn(Optional.of(instance));
        var tasks = mock(ProcessInstanceTaskRepository.class);
        var events = mock(ProcessInstanceHistoryEventRepository.class);
        var factory = mock(ProcessNodeExecutionLoggerFactory.class);
        when(factory.create(42L, 100L, null, null)).thenReturn(new ProcessNodeExecutionLogger(42L, 100L, null, null, events));
        var worker = createWorker(instances, tasks, factory, passthrough());

        worker.recordFailedExecution(42L, 100L, new UnexpectedRollbackException("rollback"));

        var event = org.mockito.ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events).save(event.capture());
        assertEquals(42L, event.getValue().getProcessInstanceId());
        assertEquals(100L, event.getValue().getProcessInstanceTaskId());
        assertEquals(ProcessNodeExecutionLogLevel.Error, event.getValue().getLevel());
        assertEquals("rollback", event.getValue().getMessage());
        assertEquals(status, instance.getStatus());
        verify(instances, never()).save(any());
        verifyNoInteractions(tasks);
    }

    @Test
    void recordsFailedInstanceInANewTransaction() throws Exception {
        var instance = runningInstance();
        var instanceRepository = mock(ProcessInstanceRepository.class);
        when(instanceRepository.findById(42L)).thenReturn(Optional.of(instance));
        var logger = mock(ProcessNodeExecutionLogger.class);
        var loggerFactory = mock(ProcessNodeExecutionLoggerFactory.class);
        when(loggerFactory.create(42L, null, null, null)).thenReturn(logger);
        var rollback = new UnexpectedRollbackException("Transaction silently rolled back");
        var execution = mock(ProcessTaskExecutionService.class);
        when(execution.inInstance(eq(42L), any()))
                .thenAnswer(invocation -> ((ProcessTaskExecutionService.Operation<?>) invocation.getArgument(1)).run());
        var worker = createWorker(instanceRepository, mock(ProcessInstanceTaskRepository.class), loggerFactory, execution);

        assertDoesNotThrow(() -> worker.recordFailedExecution(42L, null, rollback));

        assertEquals(ProcessInstanceStatus.Failed, instance.getStatus());
        verify(instanceRepository).save(instance);
        verify(logger).logException(rollback);
    }

    @Test
    void resume_RecordsFailedTaskAndInstance_WhenSharedTransactionWasMarkedRollbackOnly() throws Exception {
        var instance = runningInstance();
        var instanceRepository = mock(ProcessInstanceRepository.class);
        when(instanceRepository.findById(42L)).thenReturn(Optional.of(instance));
        var task = new ProcessInstanceTaskEntity().setStatus(ProcessTaskStatus.AwaitingPayment);
        var taskRepository = mock(ProcessInstanceTaskRepository.class);
        when(taskRepository.findById(100L)).thenReturn(Optional.of(task));
        var logger = mock(ProcessNodeExecutionLogger.class);
        var loggerFactory = mock(ProcessNodeExecutionLoggerFactory.class);
        when(loggerFactory.create(42L, 100L, null, null)).thenReturn(logger);
        var rollback = new UnexpectedRollbackException("Transaction silently rolled back");
        var execution = mock(ProcessTaskExecutionService.class);
        when(execution.inInstance(eq(42L), any()))
                .thenAnswer(invocation -> ((ProcessTaskExecutionService.Operation<?>) invocation.getArgument(1)).run());
        var worker = createWorker(instanceRepository, taskRepository, loggerFactory, execution);

        assertDoesNotThrow(() -> worker.recordFailedExecution(42L, 100L, rollback));

        assertEquals(ProcessTaskStatus.Failed, task.getStatus());
        assertNotNull(task.getFinished());
        verify(taskRepository).save(task);
        assertEquals(ProcessInstanceStatus.Failed, instance.getStatus());
        verify(logger).logException(rollback);
    }

    @Test
    void handoffInvitationFailureIsVisibleAndPreservesTheCurrentTask() {
        var instance = runningInstance();
        var task = new ProcessInstanceTaskEntity().setId(100L).setStatus(ProcessTaskStatus.AwaitingCustomer)
                .setAssignedCustomerIdentityId("recipient").setAccessKey("current-link")
                .setNodeData(Map.of("signatures", List.of(Map.of("name", "Ada Beispiel"))));
        var savedData = task.getNodeData();
        var instances = mock(ProcessInstanceRepository.class);
        var tasks = mock(ProcessInstanceTaskRepository.class);
        var events = mock(ProcessInstanceHistoryEventRepository.class);
        var loggers = mock(ProcessNodeExecutionLoggerFactory.class);
        when(loggers.create(42L, 100L, null, null)).thenReturn(new ProcessNodeExecutionLogger(42L, 100L, null, null, events));
        var worker = createWorker(instances, tasks, loggers, mock(ProcessTaskExecutionService.class));

        worker.recordHandoffInvitationFailureLocked(instance, task, HandoffInvitationFailure.DeliveryFailed, 3);

        assertEquals(ProcessInstanceStatus.Failed, instance.getStatus());
        verify(instances).save(instance);
        verifyNoInteractions(tasks);
        assertEquals(ProcessTaskStatus.AwaitingCustomer, task.getStatus());
        assertEquals("current-link", task.getAccessKey());
        assertEquals(savedData, task.getNodeData());
        var event = org.mockito.ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events).save(event.capture());
        assertEquals(ProcessNodeExecutionLogLevel.Error, event.getValue().getLevel());
        assertTrue(event.getValue().getHistoryRelevant());
        assertEquals("Versand der Einladung fehlgeschlagen", event.getValue().getTitle());
        assertEquals("recipient", event.getValue().getConcernedIdentityId());
        assertEquals("recipient", event.getValue().getConcernedIdentityTitle());
        assertEquals(Map.of("reason", "DeliveryFailed", "failedDeliveryAttempts", 3), event.getValue().getDetails());
        assertFalse(event.getValue().getMessage().contains("current-link"));
    }

    @Test
    void resume_DoesNotAssumeTheNotificationArrivedLateWhenProcessingWasDelayed() throws Exception {
        var task = new ProcessInstanceTaskEntity().setStatus(ProcessTaskStatus.DeadlineExceeded)
                .setDeadline(Instant.parse("2030-05-01T10:00:00Z")).setDeadlineKey("payment").setAssignedUserId("staff")
                .setAssignedCustomerIdentityId("applicant");
        var taskRepository = mock(ProcessInstanceTaskRepository.class);
        when(taskRepository.findById(100L)).thenReturn(Optional.of(task));
        var events = mock(ProcessInstanceHistoryEventRepository.class);
        var loggerFactory = mock(ProcessNodeExecutionLoggerFactory.class);
        when(loggerFactory.create(42L, 100L, null, null)).thenReturn(new ProcessNodeExecutionLogger(42L, 100L, null, null, events));
        var worker = createWorker(mock(ProcessInstanceRepository.class), taskRepository, loggerFactory,
                mock(ProcessTaskExecutionService.class));

        worker.recordResumeAfterDeadline(42L, 100L);

        var event = org.mockito.ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events).save(event.capture());
        assertEquals("Rückmeldung wegen Fristablaufs nicht verarbeitet", event.getValue().getTitle());
        assertFalse(event.getValue().getMessage().contains("ist eine Rückmeldung zu dieser Aufgabe eingegangen"));
        assertEquals("applicant", event.getValue().getConcernedIdentityId());
        assertEquals("applicant", event.getValue().getConcernedIdentityTitle());
        assertEquals(ProcessNodeExecutionLogLevel.Warn, event.getValue().getLevel());
        assertTrue(event.getValue().getHistoryRelevant());
        assertEquals("staff", event.getValue().getConcernedUserId());
        assertTrue(event.getValue().getMessage().contains("nicht mehr verarbeitet"));
        assertEquals("payment", event.getValue().getDetails().get("deadlineKey"));
        assertEquals(ProcessTaskStatus.DeadlineExceeded, task.getStatus());
    }

    @ParameterizedTest
    @EnumSource(value = ProcessTaskStatus.class, names = {"Completed", "Paused"})
    void resume_StaysSilent_WhenTheTaskIsNotProcessedForAnotherReason(ProcessTaskStatus status) throws Exception {
        var taskRepository = mock(ProcessInstanceTaskRepository.class);
        when(taskRepository.findById(100L)).thenReturn(Optional.of(new ProcessInstanceTaskEntity().setStatus(status)));
        var events = mock(ProcessInstanceHistoryEventRepository.class);
        var loggerFactory = mock(ProcessNodeExecutionLoggerFactory.class);
        when(loggerFactory.create(any(), any(), any(), any())).thenReturn(new ProcessNodeExecutionLogger(42L, 100L, null, null, events));
        var worker = createWorker(mock(ProcessInstanceRepository.class), taskRepository, loggerFactory,
                mock(ProcessTaskExecutionService.class));

        worker.recordResumeAfterDeadline(42L, 100L);

        verifyNoInteractions(events);
    }

    private static ProcessInstanceEntity runningInstance() {
        return new ProcessInstanceEntity(42L, null, UUID.randomUUID().toString(), 7, 1, ProcessInstanceStatus.Running,
                null, null, List.of(), new IdentityDataMap(), Instant.now(), Instant.now(), null, null, Map.of(), 11,
                null, null);
    }

    private static ProcessWorker createWorker(ProcessInstanceRepository instanceRepository,
                                              ProcessInstanceTaskRepository taskRepository,
                                              ProcessNodeExecutionLoggerFactory loggerFactory,
                                              ProcessTaskExecutionService execution) {
        return new ProcessWorker(instanceRepository, mock(ProcessNodeRepository.class), mock(ProcessNodeDefinitionService.class),
                taskRepository, mock(ProcessNodeExecutionResultHandler.class), mock(ProcessDataService.class),
                loggerFactory, mock(ProcessNodeService.class), execution, mock(ProcessInstanceAttachmentService.class));
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceStatus.class, names = {"Completed", "Aborted", "Locked"})
    void queuedWork_DoesNotExecuteForTerminalOrLockedInstance(ProcessInstanceStatus status) {
        var instance = mock(ProcessInstanceEntity.class);
        when(instance.getStatus()).thenReturn(status);
        var instanceRepository = mock(ProcessInstanceRepository.class);
        when(instanceRepository.findById(42L)).thenReturn(Optional.of(instance));
        var nodeRepository = mock(ProcessNodeRepository.class);
        var taskRepository = mock(ProcessInstanceTaskRepository.class);
        var definitionService = mock(ProcessNodeDefinitionService.class);
        var resultHandler = mock(ProcessNodeExecutionResultHandler.class);
        var worker = new ProcessWorker(
                instanceRepository,
                nodeRepository,
                definitionService,
                taskRepository,
                resultHandler,
                mock(ProcessDataService.class),
                mock(ProcessNodeExecutionLoggerFactory.class),
                mock(ProcessNodeService.class),
                passthrough(),
                mock(ProcessInstanceAttachmentService.class)
        );

        when(taskRepository.findById(100L)).thenReturn(Optional.of(new ProcessInstanceTaskEntity().setId(100L).setProcessNodeId(11)));
        worker.workOnNodeLocked(new ProcessWorker.DoWorkWorkerPayload(42L, null, null, null, 11, null));
        worker.resumeLocked(42L, 100L);

        verifyNoInteractions(nodeRepository, definitionService, resultHandler);
        verify(taskRepository, never()).save(any());
        verify(instanceRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(ExecutionFailure.class)
    @ExtendWith(OutputCaptureExtension.class)
    void doWork_MarksProcessInstanceAndTaskFailed_WhenExecutionFails(ExecutionFailure executionFailure, CapturedOutput output) {
        var processInstance = new ProcessInstanceEntity(
                42L,
                null,
                UUID.randomUUID().toString(),
                7,
                1,
                ProcessInstanceStatus.Running,
                null,
                null,
                List.of(),
                new IdentityDataMap(),
                Instant.now(),
                Instant.now(),
                null,
                null,
                Map.of(),
                11,
                null,
                null
        );

        var processNodeDefinition = new ThrowingProcessNodeDefinition(executionFailure == ExecutionFailure.MISSING_RESULT);
        var processNode = new ProcessNodeEntity()
                .setId(11)
                .setProcessId(7)
                .setProcessVersion(1)
                .setName("Init node")
                .setDataKey("initNode")
                .setProcessNodeDefinitionKey(processNodeDefinition.getKey())
                .setProcessNodeDefinitionVersion(processNodeDefinition.getMajorVersion())
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());

        var savedProcessInstances = new ArrayList<ProcessInstanceEntity>();
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var savedEvents = new ArrayList<ProcessInstanceEventEntity>();

        var processInstanceRepository = createProxy(ProcessInstanceRepository.class, (methodName, args) -> switch (methodName) {
            case "findById" -> Optional.of(processInstance);
            case "save" -> {
                var entity = (ProcessInstanceEntity) args[0];
                savedProcessInstances.add(entity);
                yield entity;
            }
            default -> defaultValue(args);
        });

        var processNodeRepository = createProxy(ProcessNodeRepository.class, (methodName, args) -> switch (methodName) {
            case "findById" -> Optional.of(processNode);
            case "findAllByProcessId" -> List.of(processNode);
            default -> defaultValue(args);
        });

        var processInstanceTaskRepository = createProxy(ProcessInstanceTaskRepository.class, (methodName, args) -> switch (methodName) {
            case "save" -> {
                var task = (ProcessInstanceTaskEntity) args[0];
                if (task.getId() == null) {
                    task.setId(100L + savedTasks.size());
                }
                savedTasks.add(task);
                yield task;
            }
            case "getLatestTasksByProcessInstanceId" -> List.of();
            case "findFirstByProcessInstanceIdAndProcessNodeIdOrderByStartedDesc" -> null;
            default -> defaultValue(args);
        });

        var processInstanceAttachmentRepository = createProxy(ProcessInstanceAttachmentRepository.class, (methodName, args) -> switch (methodName) {
            case "findAllByProcessInstanceIdAndRemovedAtIsNull" -> List.of();
            default -> defaultValue(args);
        });
        var processInstanceAttachmentSetRepository = createProxy(ProcessInstanceAttachmentSetRepository.class, (methodName, args) -> switch (methodName) {
            case "findAllByProcessInstanceId" -> List.of();
            default -> defaultValue(args);
        });
        var processInstanceHistoryEventRepository = createProxy(ProcessInstanceHistoryEventRepository.class, (methodName, args) -> switch (methodName) {
            case "save" -> {
                var event = (ProcessInstanceEventEntity) args[0];
                savedEvents.add(event);
                yield event;
            }
            default -> defaultValue(args);
        });

        var resultHandler = new TestProcessNodeExecutionResultHandler();

        var worker = new ProcessWorker(
                processInstanceRepository,
                processNodeRepository,
                new ProcessNodeDefinitionService(List.of(processNodeDefinition)),
                processInstanceTaskRepository,
                resultHandler,
                new ProcessDataService(
                        processInstanceTaskRepository,
                        processNodeRepository,
                        processInstanceAttachmentRepository,
                        processInstanceAttachmentSetRepository,
                        JsonMapperTestUtils.createMapper()
                ),
                new ProcessNodeExecutionLoggerFactory(processInstanceHistoryEventRepository, null),
                new TestProcessNodeService(executionFailure),
                passthrough(),
                mock(ProcessInstanceAttachmentService.class)
        );

        worker.workOnNodeLocked(new ProcessWorker.DoWorkWorkerPayload(42L, null, null, null, 11, null));

        assertEquals(ProcessInstanceStatus.Failed, processInstance.getStatus());
        assertEquals(1, savedProcessInstances.size());
        assertEquals(processInstance, savedProcessInstances.getFirst());

        assertEquals(2, savedTasks.size());
        var failedTask = savedTasks.getLast();
        assertEquals(ProcessTaskStatus.Failed, failedTask.getStatus());
        assertNotNull(failedTask.getFinished());
        assertEquals(executionFailure == ExecutionFailure.PROVIDER || executionFailure == ExecutionFailure.MISSING_RESULT,
                processNodeDefinition.wasInitCalled());
        assertFalse(resultHandler.wasHandleResultCalled());

        var errorEvents = savedEvents.stream()
                .filter(event -> event.getLevel() == ProcessNodeExecutionLogLevel.Error)
                .toList();
        assertEquals(1, errorEvents.size());
        var event = errorEvents.getFirst();
        assertEquals(failedTask.getId(), event.getProcessInstanceTaskId());
        assertTrue(event.getMessage().contains(processNode.getName()));
        assertEquals(processNodeDefinition.getName(), event.getDetails().get("providerName"));
        if (executionFailure == ExecutionFailure.PROVIDER) {
            assertTrue(event.getMessage().contains("nicht gestartet werden"));
        }
        if (executionFailure == ExecutionFailure.MISSING_RESULT) {
            assertTrue(event.getMessage().contains("kein verwertbares Ergebnis"));
        }
        if (executionFailure == ExecutionFailure.RUNTIME_CONFIGURATION) {
            assertTrue(event.getMessage().endsWith("Prüfen Sie die dynamischen Eingaben des Prozesselements."));
        }
        if (executionFailure == ExecutionFailure.REJECTED_SCRIPT_CHANGE) {
            assertTrue(event.getMessage().endsWith(ScriptChangeRejectedException.MESSAGE));
        }
        assertTrue(output.getAll().contains(processNodeDefinition.getKey()));
        assertFalse(output.getAll().contains(processNode.getName()));
        assertFalse(output.getAll().contains(processNodeDefinition.getName()));
    }

    @ParameterizedTest
    @EnumSource(ExecutionFailure.class)
    @ExtendWith(OutputCaptureExtension.class)
    void resumeWork_MarksProcessInstanceAndTaskFailed_WhenExecutionFails(ExecutionFailure executionFailure, CapturedOutput output) {
        var processInstance = new ProcessInstanceEntity(
                42L,
                null,
                UUID.randomUUID().toString(),
                7,
                1,
                ProcessInstanceStatus.Running,
                null,
                null,
                List.of(),
                new IdentityDataMap(),
                Instant.now(),
                Instant.now(),
                null,
                null,
                Map.of(),
                11,
                null,
                null
        );

        var processNodeDefinition = new ThrowingProcessNodeDefinition(executionFailure == ExecutionFailure.MISSING_RESULT);
        var processNode = new ProcessNodeEntity()
                .setId(11)
                .setProcessId(7)
                .setProcessVersion(1)
                .setName("Resume node")
                .setDataKey("resumeNode")
                .setProcessNodeDefinitionKey(processNodeDefinition.getKey())
                .setProcessNodeDefinitionVersion(processNodeDefinition.getMajorVersion())
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());

        var currentTask = new ProcessInstanceTaskEntity(
                100L,
                UUID.randomUUID().toString(),
                processInstance.getId(),
                processInstance.getProcessId(),
                1,
                processNode.getId(),
                null,
                null,
                null,
                ProcessTaskStatus.Running,
                null,
                Instant.now(),
                Instant.now(),
                null,
                null,
                new HashMap<>(),
                new HashMap<>(),
                new HashMap<>(),
                new HashMap<>(),
                null,
                null,
                null,
                null,
                null,
                null
        );

        var savedProcessInstances = new ArrayList<ProcessInstanceEntity>();
        var savedTasks = new ArrayList<ProcessInstanceTaskEntity>();
        var savedEvents = new ArrayList<ProcessInstanceEventEntity>();

        var processInstanceRepository = createProxy(ProcessInstanceRepository.class, (methodName, args) -> switch (methodName) {
            case "findById" -> Optional.of(processInstance);
            case "save" -> {
                var entity = (ProcessInstanceEntity) args[0];
                savedProcessInstances.add(entity);
                yield entity;
            }
            default -> defaultValue(args);
        });

        var processNodeRepository = createProxy(ProcessNodeRepository.class, (methodName, args) -> switch (methodName) {
            case "findById" -> Optional.of(processNode);
            case "findAllByProcessId" -> List.of(processNode);
            default -> defaultValue(args);
        });

        var processInstanceTaskRepository = createProxy(ProcessInstanceTaskRepository.class, (methodName, args) -> switch (methodName) {
            case "findById" -> Optional.of(currentTask);
            case "save" -> {
                var task = (ProcessInstanceTaskEntity) args[0];
                savedTasks.add(task);
                yield task;
            }
            case "getLatestTasksByProcessInstanceId" -> List.of(currentTask);
            case "findFirstByProcessInstanceIdAndProcessNodeIdOrderByStartedDesc" -> Optional.empty();
            default -> defaultValue(args);
        });

        var processInstanceAttachmentRepository = createProxy(ProcessInstanceAttachmentRepository.class, (methodName, args) -> switch (methodName) {
            case "findAllByProcessInstanceIdAndRemovedAtIsNull" -> List.of();
            default -> defaultValue(args);
        });
        var processInstanceAttachmentSetRepository = createProxy(ProcessInstanceAttachmentSetRepository.class, (methodName, args) -> switch (methodName) {
            case "findAllByProcessInstanceId" -> List.of();
            default -> defaultValue(args);
        });
        var processInstanceHistoryEventRepository = createProxy(ProcessInstanceHistoryEventRepository.class, (methodName, args) -> switch (methodName) {
            case "save" -> {
                var event = (ProcessInstanceEventEntity) args[0];
                savedEvents.add(event);
                yield event;
            }
            default -> defaultValue(args);
        });

        var resultHandler = new TestProcessNodeExecutionResultHandler();

        var worker = new ProcessWorker(
                processInstanceRepository,
                processNodeRepository,
                new ProcessNodeDefinitionService(List.of(processNodeDefinition)),
                processInstanceTaskRepository,
                resultHandler,
                new ProcessDataService(
                        processInstanceTaskRepository,
                        processNodeRepository,
                        processInstanceAttachmentRepository,
                        processInstanceAttachmentSetRepository,
                        JsonMapperTestUtils.createMapper()
                ),
                new ProcessNodeExecutionLoggerFactory(processInstanceHistoryEventRepository, null),
                new TestProcessNodeService(executionFailure),
                passthrough(),
                mock(ProcessInstanceAttachmentService.class)
        );

        worker.resumeLocked(42L, 100L);

        assertEquals(ProcessInstanceStatus.Failed, processInstance.getStatus());
        assertEquals(1, savedProcessInstances.size());
        assertEquals(processInstance, savedProcessInstances.getFirst());

        assertEquals(1, savedTasks.size());
        var failedTask = savedTasks.getFirst();
        assertEquals(currentTask, failedTask);
        assertEquals(ProcessTaskStatus.Failed, failedTask.getStatus());
        assertNotNull(failedTask.getFinished());
        assertEquals(executionFailure == ExecutionFailure.PROVIDER || executionFailure == ExecutionFailure.MISSING_RESULT,
                processNodeDefinition.wasResumeCalled());
        assertFalse(resultHandler.wasHandleResultCalled());

        var errorEvents = savedEvents.stream()
                .filter(event -> event.getLevel() == ProcessNodeExecutionLogLevel.Error)
                .toList();
        assertEquals(1, errorEvents.size());
        var event = errorEvents.getFirst();
        assertEquals(failedTask.getId(), event.getProcessInstanceTaskId());
        assertTrue(event.getMessage().contains(processNode.getName()));
        assertEquals(processNodeDefinition.getName(), event.getDetails().get("providerName"));
        if (executionFailure == ExecutionFailure.PROVIDER) {
            assertTrue(event.getMessage().contains("nicht fortgesetzt werden"));
        }
        if (executionFailure == ExecutionFailure.MISSING_RESULT) {
            assertTrue(event.getMessage().contains("kein verwertbares Ergebnis"));
        }
        if (executionFailure == ExecutionFailure.RUNTIME_CONFIGURATION) {
            assertTrue(event.getMessage().endsWith("Prüfen Sie die dynamischen Eingaben des Prozesselements."));
        }
        if (executionFailure == ExecutionFailure.REJECTED_SCRIPT_CHANGE) {
            assertTrue(event.getMessage().endsWith(ScriptChangeRejectedException.MESSAGE));
        }
        assertTrue(output.getAll().contains(processNodeDefinition.getKey()));
        assertFalse(output.getAll().contains(processNode.getName()));
        assertFalse(output.getAll().contains(processNodeDefinition.getName()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void forwardsTheAlreadyDerivedConfigurationFromInitAndResume(boolean resume) throws Exception {
        var instance = new ProcessInstanceEntity().setId(42L).setProcessId(7).setStatus(ProcessInstanceStatus.Running);
        var node = new ProcessNodeEntity().setId(11).setProcessVersion(1).setName("Test node")
                .setConfiguration(new AuthoredElementValues());
        var task = new ProcessInstanceTaskEntity().setId(100L).setProcessInstanceId(42L).setProcessNodeId(11);
        @SuppressWarnings("unchecked")
        ProcessNodeDefinition<AuthoredElementValues> definition = mock(ProcessNodeDefinition.class);
        var effectiveConfiguration = new AuthoredElementValues().putLiteral("label", "Resolved value");
        var data = new ProcessExecutionData();
        var result = new ProcessNodeExecutionResultInstanceCompleted();
        when(definition.init(any())).thenReturn(result);
        when(definition.resume(any())).thenReturn(result);
        var instances = mock(ProcessInstanceRepository.class);
        when(instances.findById(42L)).thenReturn(Optional.of(instance));
        var nodes = mock(ProcessNodeRepository.class);
        when(nodes.findById(11)).thenReturn(Optional.of(node));
        var definitions = mock(ProcessNodeDefinitionService.class);
        when(definitions.getProcessNodeDefinition(node)).thenReturn(Optional.of(definition));
        var tasks = mock(ProcessInstanceTaskRepository.class);
        when(tasks.findById(100L)).thenReturn(Optional.of(task));
        when(tasks.save(any())).thenAnswer(invocation -> {
            ProcessInstanceTaskEntity saved = invocation.getArgument(0);
            return saved.setId(100L);
        });
        var handler = mock(ProcessNodeExecutionResultHandler.class);
        var dataService = mock(ProcessDataService.class);
        when(dataService.foldProcessInstanceData(same(instance), isNull(), any())).thenReturn(data);
        var nodeService = mock(ProcessNodeService.class);
        when(nodeService.deriveRuntimeConfiguration(same(node), same(definition), isNull(), eq(false), same(data), any(ProcessInstanceTaskEntity.class)))
                .thenReturn(new ProcessNodeService.ProcessConfigurationDetails<>(effectiveConfiguration, new DerivedRuntimeElementData()));
        var executionLogger = mock(ProcessNodeExecutionLogger.class);
        when(executionLogger.withTaskId(100L)).thenReturn(executionLogger);
        var loggerFactory = mock(ProcessNodeExecutionLoggerFactory.class);
        when(loggerFactory.create(any(), any(), any(), any())).thenReturn(executionLogger);
        var worker = new ProcessWorker(instances, nodes, definitions, tasks, handler, dataService, loggerFactory, nodeService, passthrough(),
                mock(ProcessInstanceAttachmentService.class));

        if (resume) {
            worker.resumeLocked(42L, 100L);
            verify(definition).resume(argThat(context -> context.getConfigurationOfExecutingNode() == effectiveConfiguration));
        } else {
            worker.workOnNodeLocked(new ProcessWorker.DoWorkWorkerPayload(42L, null, null, null, 11, null));
            verify(definition).init(argThat(context -> context.getConfigurationOfExecutingNode() == effectiveConfiguration));
        }

        verify(nodeService).deriveRuntimeConfiguration(same(node), same(definition), isNull(), eq(false), same(data), any(ProcessInstanceTaskEntity.class));
        verify(handler).handleResult(same(executionLogger), isNull(), same(definition), same(effectiveConfiguration),
                same(node), same(instance), any(ProcessInstanceTaskEntity.class), isNull(), same(result));
    }

    private enum ExecutionFailure {
        RUNTIME_CONFIGURATION,
        REJECTED_SCRIPT_CHANGE,
        RUNTIME_CONFIGURATION_EXCEPTION,
        PROVIDER,
        MISSING_RESULT,
    }

    private interface ProxyHandler {
        Object invoke(String methodName, Object[] args);
    }

    private static <T> T createProxy(Class<T> type, ProxyHandler handler) {
        return type.cast(Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[]{type},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "toString" -> type.getSimpleName() + "Proxy";
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> null;
                        };
                    }

                    return handler.invoke(method.getName(), args);
                }
        ));
    }

    private static Object defaultValue(Object[] args) {
        return null;
    }

    private static final class ThrowingProcessNodeDefinition implements ProcessNodeDefinition<AuthoredElementValues> {
        private final boolean emptyResult;
        private boolean initCalled;
        private boolean resumeCalled;

        private ThrowingProcessNodeDefinition(boolean emptyResult) {
            this.emptyResult = emptyResult;
        }

        @Override
        public String getParentPluginKey() {
            return "test";
        }

        @Override
        public String getComponentKey() {
            return "throwing-init";
        }

        @Override
        public String getComponentVersion() {
            return "1.0.0";
        }

        @Override
        public String getName() {
            return "Throwing init";
        }

        @Override
        public String getAbstract() {
            return "Test node";
        }

        @Override
        public String getDescription() {
            return "Test node";
        }

        @Nonnull
        @Override
        public ProcessNodeType getType() {
            return ProcessNodeType.Action;
        }

        @Nonnull
        @Override
        public ProcessNodeExecutionType[] getExecutionTypes() {
            return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic};
        }

        @Nonnull
        @Override
        public List<ProcessNodePort> getPorts(@Nonnull AuthoredElementValues configuration) {
            return List.of();
        }

        @Override
        public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<AuthoredElementValues> context) {
            initCalled = true;
            if (emptyResult) {
                return null;
            }
            throw new RuntimeException("init failure");
        }

        @Override
        public ProcessNodeExecutionResult resume(@Nonnull ProcessNodeExecutionInitContext<AuthoredElementValues> context) {
            resumeCalled = true;
            if (emptyResult) {
                return null;
            }
            throw new RuntimeException("resume failure");
        }

        private boolean wasInitCalled() {
            return initCalled;
        }

        private boolean wasResumeCalled() {
            return resumeCalled;
        }

        @Nonnull
        @Override
        public Class<AuthoredElementValues> getNodeConfigurationClass() {
            return AuthoredElementValues.class;
        }
    }

    private static final class TestProcessNodeService extends ProcessNodeService {
        private final ExecutionFailure executionFailure;

        private TestProcessNodeService(ExecutionFailure executionFailure) {
            super(null, null, null, null, null, null, null, new ProsunaConfig(), null, null, null, null, null);
            this.executionFailure = executionFailure;
        }

        @Nonnull
        @Override
        public <NodeConfig> ProcessConfigurationDetails<NodeConfig> deriveRuntimeConfiguration(
                @Nonnull ProcessNodeEntity entity,
                @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                UserEntity user,
                @Nonnull Boolean skipErrors,
                @Nonnull ProcessExecutionData processExecutionData,
                ProcessInstanceTaskEntity task
        ) throws ResponseException {
            if (executionFailure == ExecutionFailure.RUNTIME_CONFIGURATION_EXCEPTION) {
                throw ResponseException.badRequest("invalid node configuration");
            }
            @SuppressWarnings("unchecked")
            var configuration = (NodeConfig) new AuthoredElementValues();
            var derivedRuntimeElementData = new DerivedRuntimeElementData();
            if (executionFailure == ExecutionFailure.RUNTIME_CONFIGURATION) {
                derivedRuntimeElementData.putError("configuration", "invalid runtime configuration");
            }
            if (executionFailure == ExecutionFailure.REJECTED_SCRIPT_CHANGE) {
                derivedRuntimeElementData.putError("configuration", ScriptChangeRejectedException.MESSAGE);
            }
            return new ProcessConfigurationDetails<>(configuration, derivedRuntimeElementData);
        }
    }

    private static final class TestProcessNodeExecutionResultHandler extends ProcessNodeExecutionResultHandler {
        private boolean handleResultCalled;

        private TestProcessNodeExecutionResultHandler() {
            super(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        }

        @Override
        public <NodeConfig> void handleResult(ProcessNodeExecutionLogger logger,
                                 UserEntity triggeringUser,
                                 ProcessNodeDefinition<NodeConfig> provider,
                                 NodeConfig configurationOfExecutingNode,
                                 ProcessNodeEntity currentNode,
                                 ProcessInstanceEntity processInstance,
                                 ProcessInstanceTaskEntity processInstanceTask,
                                 ProcessInstanceTaskEntity previousTask,
                                 ProcessNodeExecutionResult executionResult) {
            handleResultCalled = true;
        }

        private boolean wasHandleResultCalled() {
            return handleResultCalled;
        }
    }
}
