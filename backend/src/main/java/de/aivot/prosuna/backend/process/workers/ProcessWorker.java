package de.aivot.prosuna.backend.process.workers;

import de.aivot.prosuna.backend.communication.exceptions.CommunicationException;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessWorkRequestEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionBrokenImplementation;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskConflict;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessTaskHandoffInvitation;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultExternalCall;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultPaymentRequested;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.services.ProcessDataService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodeExecutionLoggerFactory;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessTaskExecutionService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.utils.RandomUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.utils.Tuple3;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;


@Service
public class ProcessWorker {
    private static final Logger LOG = LoggerFactory.getLogger(ProcessWorker.class);
    private static final String STORED_TITLE = "Ergebnis gespeichert";

    private static final String CHECK_EXTERNAL_ACTION = "Eine externe Aktion, etwa eine Anfrage oder ein Versand, kann bereits stattgefunden haben. "
            + "Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen.";

    /** Pauses between attempts to store the outcome of an element that ran outside a transaction. */
    List<Duration> storeRetryDelays = List.of(Duration.ofSeconds(1), Duration.ofSeconds(5), Duration.ofSeconds(30));

    private final ProcessInstanceRepository processInstanceRepository;
    private final ProcessNodeRepository processDefinitionNodeRepository;
    private final ProcessNodeDefinitionService processNodeProviderService;
    private final ProcessInstanceTaskRepository processInstanceTaskRepository;
    private final ProcessNodeExecutionResultHandler processNodeExecutionResultHandler;
    private final ProcessDataService processDataService;
    private final ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory;
    private final ProcessNodeService processNodeService;
    private final ProcessTaskExecutionService execution;
    private final ProcessInstanceAttachmentService attachments;

    @Autowired
    public ProcessWorker(ProcessInstanceRepository processInstanceRepository,
                         ProcessNodeRepository processDefinitionNodeRepository,
                         ProcessNodeDefinitionService processNodeProviderService,
                         ProcessInstanceTaskRepository processInstanceTaskRepository,
                         ProcessNodeExecutionResultHandler processNodeExecutionResultHandler,
                         ProcessDataService processDataService,
                         ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory,
                         ProcessNodeService processNodeService, ProcessTaskExecutionService execution,
                         ProcessInstanceAttachmentService attachments) {
        this.processInstanceRepository = processInstanceRepository;
        this.processDefinitionNodeRepository = processDefinitionNodeRepository;
        this.processNodeProviderService = processNodeProviderService;
        this.processInstanceTaskRepository = processInstanceTaskRepository;
        this.processNodeExecutionResultHandler = processNodeExecutionResultHandler;
        this.processDataService = processDataService;
        this.processNodeExecutionLoggerFactory = processNodeExecutionLoggerFactory;
        this.processNodeService = processNodeService;
        this.execution = execution;
        this.attachments = attachments;
    }

    /**
     * Records an execution failure in a new transaction, because the failed execution's own transaction did not
     * commit. A participating transactional service can, for example, mark the shared execution transaction
     * rollback-only after the worker has already recorded its failure, so the commit discards that failure state.
     * Repeating the work automatically would repeat its side effects, so the instance fails and staff decide.
     */
    public void recordFailedExecution(@Nonnull Long instanceId, @Nullable Long taskId,
                                      @Nonnull RuntimeException exception) {
        try {
            execution.inInstance(instanceId, () -> {
                var instance = processInstanceRepository.findById(instanceId).orElse(null);
                if (instance == null) return null;
                var logger = processNodeExecutionLoggerFactory.create(instanceId, taskId, null, null);
                // The instance may have finished between rollback and recording the failure.
                if (instance.getStatus() == ProcessInstanceStatus.Aborted || instance.getStatus() == ProcessInstanceStatus.Completed) {
                    logger.logException(exception);
                    return null;
                }
                if (taskId != null) {
                    processInstanceTaskRepository.findById(taskId)
                            .filter(task -> !task.getStatus().isTerminal())
                            .ifPresent(task -> processInstanceTaskRepository.save(task
                                    .setStatus(ProcessTaskStatus.Failed)
                                    .setFinished(Instant.now())));
                }
                if (instance.getStatus() == ProcessInstanceStatus.Locked) {
                    logger.recordFailureWhileLocked();
                } else {
                    processInstanceRepository.save(instance.setStatus(ProcessInstanceStatus.Failed));
                }
                logger.logException(exception);
                return null;
            });
        } catch (ResponseException ignored) {
            // The instance no longer exists, so no failure state remains to be recorded.
        }
    }

    /**
     * Creates and runs the task for the payload's next node. The caller must hold the instance lock and has checked
     * that the work is still due, e.g. that the predecessor has no successor yet.
     *
     * @return The execution of an element that runs outside a transaction. The caller must start it with
     * {@link #runExecution} once this transaction has committed.
     */
    @Nullable
    public PendingExecution<?> workOnNodeLocked(@Nonnull DoWorkWorkerPayload payload) {
        ProcessNodeExecutionLogger logger = processNodeExecutionLoggerFactory
                .create(payload.processInstanceId(), null, null, null);

        Optional<Tuple3<ProcessInstanceEntity, ProcessNodeEntity, ProcessNodeDefinition<?>>> instanceNodeProvider;
        try {
            instanceNodeProvider = fetchInstanceNodeProvider(payload.processInstanceId, payload.nextNodeId);
        } catch (Exception exception) {
            logger.logException(exception);
            return null;
        }
        if (instanceNodeProvider.isEmpty()) {
            return null;
        }
        var resolved = instanceNodeProvider.get();
        var currentProcessInstance = resolved.first();
        var nextProcessNode = resolved.second();
        var nextProcessNodeDefinition = resolved.third();

        try {
            return workOnNextProcessNode(
                    nextProcessNode,
                    nextProcessNodeDefinition,
                    logger,
                    currentProcessInstance,
                    payload.previousTaskId,
                    payload.previousNodeId,
                    payload.previousNodePortKey,
                    payload.restartForTaskId
            );
        } catch (Exception exception) {
            logger.logException(exception);
            currentProcessInstance.setStatus(ProcessInstanceStatus.Failed);
            processInstanceRepository.save(currentProcessInstance);
            return null;
        }
    }

    /** Resumes the waiting task. The caller must hold the instance lock and has checked that the task can run. */
    public void resumeLocked(@Nonnull Long instanceId, @Nonnull Long taskId) {
        var task = processInstanceTaskRepository.findById(taskId).orElse(null);
        // A payment can still have requested this during a staff action that then failed. Its task has returned to the
        // staff member, who decides how it continues. Repeating the action uses the payment and its current status.
        if (task == null || task.getStatus() == ProcessTaskStatus.AwaitingStaff || task.getStatus() == ProcessTaskStatus.InProgress) {
            return;
        }
        resumeWorkOnCurrentNodeLocked(new ResumeWorkWorkerPayload(instanceId, taskId, task.getProcessNodeId()));
    }

    @Nullable
    HandoffInvitationFailure deliverHandoffInvitationLocked(@Nonnull ProcessInstanceEntity instance,
                                                            @Nonnull ProcessInstanceTaskEntity task,
                                                            @Nonnull ProcessTaskHandoffInvitation invitation) {
        var logger = processNodeExecutionLoggerFactory.create(instance.getId(), task.getId(), null, null);
        return processNodeExecutionResultHandler.deliverHandoffInvitation(logger, instance, task, invitation);
    }

    void recordHandoffInvitationFailureLocked(@Nonnull ProcessInstanceEntity instance, @Nonnull ProcessInstanceTaskEntity task,
                                               @Nonnull HandoffInvitationFailure failure, int failedDeliveryAttempts) {
        // Continuing the failed instance releases this request without running the open task again.
        processInstanceRepository.save(instance.setStatus(ProcessInstanceStatus.Failed).setUpdated(Instant.now()));
        processNodeExecutionLoggerFactory.create(instance.getId(), task.getId(), null, null).logf(
                ProcessNodeExecutionLogLevel.Error,
                false,
                true,
                true,
                null,
                task.getAssignedCustomerIdentityId(),
                null,
                "Versand der Einladung fehlgeschlagen",
                Map.of("reason", failure.name(), "failedDeliveryAttempts", failedDeliveryAttempts),
                "%s Setzen Sie den Vorgang fort, sobald die Ursache behoben ist.",
                failure.historyMessage()
        );
    }

    /**
     * An update for a task that its hard deadline has already ended is not processed. Record it in the history, so
     * staff can decide on further steps. A lock may have delayed processing of an earlier notification.
     */
    void recordResumeAfterDeadline(@Nonnull Long instanceId, @Nonnull Long taskId) {
        var task = processInstanceTaskRepository.findById(taskId).orElse(null);
        if (task == null || task.getStatus() != ProcessTaskStatus.DeadlineExceeded) {
            return;
        }
        var details = new LinkedHashMap<String, Object>();
        details.put("deadline", task.getDeadline());
        details.put("deadlineKey", task.getDeadlineKey());
        processNodeExecutionLoggerFactory.create(instanceId, taskId, null, null).logf(
                ProcessNodeExecutionLogLevel.Warn,
                false,
                true,
                true,
                task.getAssignedUserId(),
                task.getAssignedCustomerIdentityId(),
                task.getAssignedCustomerIdentityId(), // No identity title is available for this notification.
                "Rückmeldung wegen Fristablaufs nicht verarbeitet",
                details,
                "Die Aufgabe wurde wegen Überschreitung der Frist (%s) beendet. " +
                        "Eine Rückmeldung zu dieser Aufgabe, etwa zu einer Zahlung, konnte deshalb nicht mehr verarbeitet werden. " +
                        "Prüfen Sie, ob weitere Schritte erforderlich sind.",
                ExecutionSummaryMarkdown.timestamp(task.getDeadline())
        );
    }

    private void resumeWorkOnCurrentNodeLocked(ResumeWorkWorkerPayload payload) {
        var logger = processNodeExecutionLoggerFactory
                .create(payload.currentProcessInstanceId(), payload.currentTaskId, null, null);


        Optional<Tuple3<ProcessInstanceEntity, ProcessNodeEntity, ProcessNodeDefinition<?>>> instanceNodeProvider;
        try {
            instanceNodeProvider = fetchInstanceNodeProvider(payload.currentProcessInstanceId, payload.currentNodeId);
        } catch (Exception exception) {
            logger.logException(exception);
            return;
        }
        if (instanceNodeProvider.isEmpty()) {
            return;
        }
        var resolved = instanceNodeProvider.get();
        var currentProcessInstance = resolved.first();
        var currentProcessNode = resolved.second();
        var currentProcessNodeDefinition = resolved.third();

        ProcessInstanceTaskEntity currentTask;
        try {
            currentTask = processInstanceTaskRepository
                    .findById(payload.currentTaskId)
                    .orElseThrow(() -> new ProcessNodeExecutionExceptionUnknown(
                            "Die Aufgabe mit der ID „%d“ wurde nicht gefunden.",
                            payload.currentTaskId
                    ));
        } catch (Exception exception) {
            logger.logException(exception);
            currentProcessInstance.setStatus(ProcessInstanceStatus.Failed);
            processInstanceRepository.save(currentProcessInstance);
            return;
        }

        try {
            resumeWorkOnCurrentProcessTask(
                    logger,
                    currentProcessInstance,
                    currentTask,
                    currentProcessNode,
                    currentProcessNodeDefinition
            );
        } catch (Exception exception) {
            logger.logException(exception);
            currentProcessInstance.setStatus(ProcessInstanceStatus.Failed);
            processInstanceRepository.save(currentProcessInstance);
        }

    }

    private Optional<Tuple3<ProcessInstanceEntity, ProcessNodeEntity, ProcessNodeDefinition<?>>> fetchInstanceNodeProvider(@Nonnull Long processInstanceId, @Nonnull Integer nodeId) throws Exception {
        // Fetch the process instance
        // If this fails, we cannot continue
        ProcessInstanceEntity instance = processInstanceRepository
                .findById(processInstanceId)
                .orElseThrow(() -> new RuntimeException(
                        "Der Vorgang mit der ID „%d“ wurde nicht gefunden."
                                .formatted(processInstanceId)
                ));

        if (instance.getStatus() == ProcessInstanceStatus.Completed
                || instance.getStatus() == ProcessInstanceStatus.Aborted
                || instance.getStatus() == ProcessInstanceStatus.Locked
                || instance.getStatus() == ProcessInstanceStatus.Paused) {
            // Pending work may only proceed after a lock or pause has been lifted.
            return Optional.empty();
        }

        ProcessNodeEntity node;
        try {
            // Fetch the current node
            node = processDefinitionNodeRepository
                    .findById(nodeId)
                    .orElseThrow(() -> new ProcessNodeExecutionExceptionUnknown(
                            "Das Prozesselement mit der ID „%d“ wurde nicht gefunden.",
                            nodeId
                    ));
        } catch (Exception exception) {
            instance.setStatus(ProcessInstanceStatus.Failed);
            processInstanceRepository.save(instance);
            throw exception;
        }

        ProcessNodeDefinition<?> provider;
        try {
            provider = processNodeProviderService
                    .getProcessNodeDefinition(node)
                    .orElseThrow(() -> new ProcessNodeExecutionExceptionUnknown(
                            "Der Prozesselementanbieter mit dem Schlüssel „%s“ und der Version „%d“ wurde nicht gefunden.",
                            node.getProcessNodeDefinitionKey(),
                            node.getProcessNodeDefinitionVersion()
                    ));
        } catch (Exception exception) {
            instance.setStatus(ProcessInstanceStatus.Failed);
            processInstanceRepository.save(instance);
            throw exception;
        }

        return Optional.of(new Tuple3<>(
                instance,
                node,
                provider
        ));
    }

    @Nullable
    private <NodeConfig> PendingExecution<NodeConfig> workOnNextProcessNode(@Nonnull ProcessNodeEntity currentNode,
                                                    @Nonnull ProcessNodeDefinition<NodeConfig> currentNodeProvider,
                                                    @Nonnull ProcessNodeExecutionLogger logger,
                                                    @Nonnull ProcessInstanceEntity processInstance,
                                                    @Nullable Long previousTaskId,
                                                    @Nullable Integer previousNodeId,
                                                    @Nullable String previousNodePortKey,
                                                    @Nullable Long restartForTaskId) throws ProcessNodeExecutionException {
        if (restartForTaskId != null) {
            var previousAttempt = processInstanceTaskRepository.findById(restartForTaskId)
                    .orElseThrow(() -> new ProcessNodeExecutionExceptionUnknown(
                            "Die Aufgabe mit der ID „%d“ wurde nicht gefunden.", restartForTaskId));
            // The status of the previous attempt is checked by the caller; only its reference must match here.
            if (!processInstance.getId().equals(previousAttempt.getProcessInstanceId())
                    || !currentNode.getId().equals(previousAttempt.getProcessNodeId())) {
                throw new ProcessNodeExecutionExceptionUnknown(
                        "Die Aufgabe mit der ID „%d“ gehört nicht zu diesem Vorgang und Prozesselement.", restartForTaskId);
            }
            // The attempt may have failed after its result was stored, e.g. because its payment was cancelled.
            if (currentNodeProvider.runsOutsideTransaction()) attachments.deleteAttachmentsOfAttempt(previousAttempt);
        }

        var startedAt = Instant.now();

        var taskEntity = processInstanceTaskRepository.save(
                new ProcessInstanceTaskEntity(
                        null,
                        RandomUtils.generateRandomString(ProcessInstanceTaskEntity.ACCESS_KEY_LENGTH),
                        processInstance.getId(),
                        processInstance.getProcessId(),
                        currentNode.getProcessVersion(),
                        currentNode.getId(),
                        previousTaskId,
                        previousNodeId,
                        previousNodePortKey,
                        currentNodeProvider.runsOutsideTransaction() ? ProcessTaskStatus.Executing : ProcessTaskStatus.Running,
                        null,
                        startedAt,
                        startedAt,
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
                ).setRestartForTaskId(restartForTaskId)
        );

        logger = logger
                .withTaskId(taskEntity.getId());

        logger.logf(
                ProcessNodeExecutionLogLevel.Info,
                true,
                false,
                "Aufgabe " + StringUtils.quote(currentNode.resolveName(currentNodeProvider)) + " gestartet",
                "Die Aufgabe für das Prozesselement „%s“ (ID: %d) wurde gestartet. Die Aufgabe wird nun vom System verarbeitet und gegebenenfalls an eine Mitarbeiter:in zugewiesen.",
                currentNode.resolveName(currentNodeProvider),
                currentNode.getId()
        );

        if (currentNodeProvider.runsOutsideTransaction()) {
            return new PendingExecution<>(processInstance, taskEntity, currentNode, currentNodeProvider);
        }

        ProcessNodeExecutionResult initResult;
        ProcessNodeExecutionInitContext<NodeConfig> context;
        try {
            context = getRuntimeContext(logger, processInstance, taskEntity, currentNode, currentNodeProvider);
            initResult = currentNodeProvider.init(context);
        } catch (ProcessNodeExecutionException e) {
            taskEntity.setStatus(ProcessTaskStatus.Failed);
            taskEntity.setFinished(Instant.now());
            processInstanceTaskRepository.save(taskEntity);
            logger.logException(e);
            throw e;
        } catch (Exception e) {
            taskEntity.setStatus(ProcessTaskStatus.Failed);
            taskEntity.setFinished(Instant.now());
            processInstanceTaskRepository.save(taskEntity);
            var ex = startFailure(e, currentNode, currentNodeProvider);
            logger.logException(ex);
            throw ex;
        }

        handleResult(currentNode, currentNodeProvider, context.getConfigurationOfExecutingNode(), logger, null, processInstance, previousTaskId, previousNodeId, initResult, taskEntity);
        return null;
    }

    @Nonnull
    private static ProcessNodeExecutionException startFailure(@Nonnull Exception cause, @Nonnull ProcessNodeEntity node,
                                                              @Nonnull ProcessNodeDefinition<?> definition) {
        return new ProcessNodeExecutionExceptionUnknown(
                cause,
                "Der Prozesselementanbieter %s konnte die Aufgabe nicht starten.",
                StringUtils.quote(definition.getKey())
        ).setHistoryMessage(
                ("Die Aufgabe für das Prozesselement %s konnte nicht gestartet werden. "
                        + "Bitte wenden Sie sich an den technischen Support.")
                        .formatted(StringUtils.quote(node.resolveName(definition)))
        ).setHistoryDetails(Map.of("providerName", definition.getName()));
    }

    /** Whether the element that the request starts runs outside a transaction, see {@link ProcessNodeDefinition#runsOutsideTransaction}. */
    public boolean runsOutsideTransaction(@Nonnull ProcessWorkRequestEntity request) {
        var nodeId = switch (request.getKind()) {
            case Start -> processInstanceRepository.findById(request.getProcessInstanceId()).map(ProcessInstanceEntity::getInitialNodeId);
            case Transition -> Optional.ofNullable(request.getToNodeId());
            case Restart -> processInstanceTaskRepository.findById(request.getTaskId()).map(ProcessInstanceTaskEntity::getProcessNodeId);
            case Resume, HandoffInvitation -> Optional.<Integer>empty();
        };
        return nodeId.flatMap(processDefinitionNodeRepository::findById)
                .flatMap(processNodeProviderService::getProcessNodeDefinition)
                .filter(ProcessNodeDefinition::runsOutsideTransaction)
                .isPresent();
    }

    /**
     * Runs an element without a transaction or the instance lock and stores its outcome in a short transaction. It
     * never runs the element twice: only storing the outcome is repeated, because the call cannot be undone.
     */
    public <NodeConfig> void runExecution(@Nonnull PendingExecution<NodeConfig> pending) {
        runExecution(pending, null, processNodeExecutionLoggerFactory.create(pending.instance().getId(), pending.task().getId(), null, null));
    }

    /**
     * Prepares the external call of a staff event within the transaction that stores its
     * {@link ProcessNodeExecutionResultExternalCall}. The returned operation runs it like {@link #runExecution} and must
     * be called after the commit. If the call fails or the platform rejects its result, the task returns to the staff
     * member instead of failing. It only fails if the backend stops or if every attempt to store the outcome ends in an
     * unexpected error, e.g. of the database. The operation throws an exception for the staff member if the result was
     * not used.
     *
     * @param previousStatus the status of the task before the event
     */
    @Nonnull
    public <NodeConfig> ProcessTaskExecutionService.Operation<Void> prepareStaffCall(
            @Nonnull ProcessNodeDefinition<NodeConfig> definition,
            @Nonnull ProcessNodeExecutionContextUIStaff<NodeConfig> context,
            @Nonnull ProcessTaskStatus previousStatus,
            @Nonnull ProcessNodeExecutionResultExternalCall.Call call
    ) {
        var logger = context.getLogger();
        var pending = new PendingExecution<>(context.getThisProcessInstance(), context.getThisTask(), context.getThisNode(), definition);
        var staffCall = new StaffCall<>(context, previousStatus, call, logger.countLogged(STORED_TITLE));
        return () -> {
            var failure = runExecution(pending, staffCall, logger);
            if (failure instanceof ProcessNodeExecutionExceptionTaskConflict) throw ResponseException.conflict(failure.getMessage());
            if (failure != null) throw ProcessHistoryExecutionNotices.toStaffResponse(failure);
            return null;
        };
    }

    /** Returns why the result was not used, or null if it was stored. */
    @Nullable
    private <NodeConfig> ProcessNodeExecutionException runExecution(@Nonnull PendingExecution<NodeConfig> pending,
                                                                    @Nullable StaffCall<NodeConfig> staffCall,
                                                                    @Nonnull ProcessNodeExecutionLogger logger) {
        var instanceId = pending.instance().getId();
        var taskId = pending.task().getId();

        ProcessNodeExecutionInitContext<NodeConfig> context = null;
        ProcessNodeExecutionResult result = null;
        ProcessNodeExecutionException failure = null;
        try (var ignoredChanges = ScriptChangeGuard.readOnly(change -> whileExecuting(instanceId, taskId, task -> change.run()));
             var ignoredRequests = ExternalRequestGuard.startWith(request -> startWhileExecuting(instanceId, taskId, request))) {
            try {
                if (staffCall == null) {
                    context = getRuntimeContext(logger, pending.instance(), pending.task(), pending.node(), pending.definition());
                    result = pending.definition().init(context);
                } else {
                    context = createExecutingContext(logger, pending.instance(), pending.task(), pending.node(),
                            staffCall.context().getCurrentProcessExecutionData(),
                            staffCall.context().getConfigurationOfExecutingNode(), new EffectiveElementValues());
                    result = staffCall.call().run(context);
                }
            } catch (Exception exception) {
                // An earlier request of the element was sent, so the refusal of a later one is not the whole story.
                if (exception instanceof ProcessNodeExecutionException failed
                        && ProcessHistoryExecutionNotices.isNotice(failed.getHistoryDetails())) {
                    throw failed;
                }
                // Scripts and elements can turn these two into other errors, which would hide the reason from staff.
                ExternalRequestGuard.requireNoneRefused();
                if (ScriptChangeRejectedException.isCauseOf(exception)) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration(exception, ScriptChangeRejectedException.MESSAGE);
                }
                throw exception;
            }
        } catch (ProcessNodeExecutionException exception) {
            failure = exception;
        } catch (ExternalRequestGuard.RefusedException exception) {
            failure = endedBeforeRequest();
        } catch (Exception exception) {
            failure = staffCall == null
                    ? startFailure(exception, pending.node(), pending.definition())
                    : new ProcessNodeExecutionExceptionUnknown(exception, "Die Aktion für das Prozesselement %s konnte nicht ausgeführt werden.",
                            StringUtils.quote(pending.node().resolveName(pending.definition())));
        }
        // At shutdown, the listener interrupts calls that take too long. Their failure still has to be stored, but no
        // database connection is handed out to an interrupted thread.
        Thread.interrupted();

        return storeOutcome(pending, new ExecutionOutcome<>(context, result, failure, failure != null && failure.isAlreadyLogged(), staffCall), logger);
    }

    @Nullable
    private <NodeConfig> ProcessNodeExecutionException storeOutcome(@Nonnull PendingExecution<NodeConfig> pending,
                                                                    @Nonnull ExecutionOutcome<NodeConfig> outcome,
                                                                    @Nonnull ProcessNodeExecutionLogger logger) {
        var instanceId = pending.instance().getId();
        var taskId = pending.task().getId();
        for (int attempt = 0; ; attempt++) {
            try {
                return execution.inInstance(instanceId, () -> storeOutcomeLocked(pending, outcome, logger));
            } catch (ResponseException exception) {
                // The instance was deleted meanwhile, e.g. together with its test session.
                return endedBeforeResult();
            } catch (UnusableStaffResultException exception) {
                return storeOutcome(pending, new ExecutionOutcome<>(outcome.context(), outcome.result(), exception.failure, false, outcome.staffCall()), logger);
            } catch (RuntimeException exception) {
                // Not only failures known as temporary are repeated: a lost result can mean paying for the call again.
                if (attempt < storeRetryDelays.size() && pause(storeRetryDelays.get(attempt))) continue;
                try {
                    return recordUnstoredOutcome(pending, outcome, logger, exception);
                } catch (RuntimeException recordingException) {
                    // The task no longer reports its execution, so it ends as interrupted once the database is back.
                    LOG.error("Could not record that the outcome of task {} was not stored", taskId, recordingException);
                    return resultNotStored(exception);
                }
            }
        }
    }

    private static boolean pause(@Nonnull Duration duration) {
        try {
            Thread.sleep(duration);
            return true;
        } catch (InterruptedException exception) {
            return false;
        }
    }

    /** Returns why the result was not used, or null if it was stored. */
    @Nullable
    private <NodeConfig> ProcessNodeExecutionException storeOutcomeLocked(@Nonnull PendingExecution<NodeConfig> pending,
                                                                          @Nonnull ExecutionOutcome<NodeConfig> outcome,
                                                                          @Nonnull ProcessNodeExecutionLogger logger) throws ResponseException {
        var instance = processInstanceRepository.findById(pending.instance().getId()).orElseThrow(ResponseException::notFound);
        var task = processInstanceTaskRepository.findById(pending.task().getId()).orElseThrow(ResponseException::notFound);
        if (isStored(outcome, logger)) return outcome.failure();
        if (outcome.failure() != null) {
            // An earlier attempt to store this failure rolled back together with its log entry.
            outcome.failure().setAlreadyLogged(outcome.failureLogged());
        }
        if (hasEnded(instance, task)) {
            discardOutcome(pending, outcome, task, logger);
            return endedBeforeResult();
        }

        var staffCall = outcome.staffCall();
        ProcessNodeExecutionException failure = null;
        // Elements may finish while staff have locked the instance. The next step stays held until it runs again.
        var instanceStatus = instance.getStatus();
        instance.setStatus(ProcessInstanceStatus.Running);
        task.setStatus(ProcessTaskStatus.Running);
        try {
            if (outcome.failure() != null) throw outcome.failure();
            var context = Objects.requireNonNull(outcome.context());
            var result = outcome.result();
            // Process data read before the call may be outdated by now, so storing it could undo newer changes. Only the
            // first task has no earlier data. A message is sent once, but staff would only learn of a failed delivery
            // after the element has finished, so it is limited to payments, which need their address first.
            if (result != null && (!(result instanceof ProcessNodeExecutionResultTaskCompleted || result instanceof ProcessNodeExecutionResultTaskAssigned
                    || result instanceof ProcessNodeExecutionResultPaymentRequested)
                    || result.getProcessData() != null && task.getPreviousProcessNodeId() != null
                    || result.getCommunicationRequest() != null && !(result instanceof ProcessNodeExecutionResultPaymentRequested))) {
                throw new ProcessNodeExecutionExceptionBrokenImplementation(
                        "Der Prozesselementanbieter %s läuft außerhalb der Transaktion. Er darf Aufgaben nur abschließen, zuweisen oder auf eine Zahlung warten lassen. Vorgangsdaten darf nur die erste Aufgabe zurückgeben, eine Nachricht nur eine Zahlungsanforderung.",
                        StringUtils.quote(pending.definition().getKey())
                ).setHistoryMessage(ProcessNodeExecutionResultHandler.unusableResultMessage(pending.node(), pending.definition()));
            }
            // PostgreSQL never accepts NUL characters, so repeating to store the result would only delay the failure.
            if (result != null && StringUtils.containsNulCharacter(result.getNodeData())) {
                throw new ProcessNodeExecutionExceptionInvalidDataType(
                        "Das Ergebnis des Prozesselements %s enthält ein NUL-Zeichen (\\u0000), das nicht gespeichert werden kann.",
                        StringUtils.quote(pending.node().resolveName(pending.definition()))
                );
            }
            attachments.publishAttachmentsOfAttempt(task);
            applyResult(pending.node(), pending.definition(), context.getConfigurationOfExecutingNode(), logger,
                    staffCall == null ? null : staffCall.context().getCallingUser(), instance,
                    task.getPreviousProcessInstanceTaskId(), task.getPreviousProcessNodeId(), result, task);
            processInstanceRepository.save(instance.setStatus(instanceStatus));
        } catch (ProcessNodeExecutionException exception) {
            // The element knows what its own failure means. Otherwise it has succeeded, so every call that it started has taken place.
            failure = outcome.failure() != null ? exception : outcome.withAdvice(exception);
            // Staff continue with the task, so nothing of the result may stay.
            if (staffCall != null && outcome.failure() == null) throw new UnusableStaffResultException(failure);
            logger.logException(failure);
            // Handling the result logged the message in this transaction, unless the failure comes from an earlier one.
            logUnusedResult(outcome, task, logger, outcome.failure() == null, staffCall != null);
            instance.setStatus(instanceStatus);
            if (staffCall == null) {
                failExecutionLocked(instance, task, logger);
            } else {
                // Restores the data stored by the event, which includes the inputs. Of what the call recorded, only the
                // payment stays: repeating the action must not create another one before the first is resolved.
                var runtimeData = new HashMap<>(pending.task().getRuntimeData());
                for (var key : List.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID)) {
                    if (task.getRuntimeData().get(key) != null) runtimeData.put(key, task.getRuntimeData().get(key));
                }
                processInstanceTaskRepository.save(task.setStatus(staffCall.previousStatus()).setUpdated(Instant.now())
                        .setRuntimeData(runtimeData).setNodeData(pending.task().getNodeData()));
                processInstanceRepository.save(instance);
            }
        }
        logger.logf(
                ProcessNodeExecutionLogLevel.Debug,
                true,
                false,
                STORED_TITLE,
                "Das Ergebnis der Ausführung des Prozesselements %s wurde gespeichert.",
                StringUtils.quote(pending.node().resolveName(pending.definition()))
        );
        return failure;
    }

    /**
     * Whether an earlier attempt was committed although it reported an error, because its connection broke before the
     * acknowledgement. The status does not show this: an assigned task may have been completed, restarted or ended since
     * then or may execute the call of a staff event, and a task can also end while its outcome is not stored. The event
     * is committed together with the outcome.
     */
    private static boolean isStored(@Nonnull ExecutionOutcome<?> outcome, @Nonnull ProcessNodeExecutionLogger logger) {
        return logger.countLogged(STORED_TITLE) > (outcome.staffCall() == null ? 0 : outcome.staffCall().storedBefore());
    }

    /** Tells staff what the task did outside Prosuna although its result is not used, because a repetition does it again. */
    private static void logUnusedResult(@Nonnull ExecutionOutcome<?> outcome, @Nonnull ProcessInstanceTaskEntity task,
                                        @Nonnull ProcessNodeExecutionLogger logger, boolean messageLogged, boolean returnedToStaff) {
        if (outcome.result() != null && outcome.result().getSentCommunicationLog() != null) {
            if (!messageLogged) outcome.result().getSentCommunicationLog().run();
            logNotice(logger, "Nachricht trotz Fehler versendet", noticeDetails(task),
                    "Die Nachricht der Aufgabe wurde bereits versendet, das Ergebnis der Aufgabe aber nicht übernommen. "
                            + "Bei einer erneuten Ausführung wird die Nachricht noch einmal versendet.");
        }
        if (paymentRequestId(task) != null) {
            logNotice(logger, "Zahlung prüfen", noticeDetails(task),
                    ("Die Zahlung mit der Request-ID „%s“ kann beim Zahlungsanbieter bereits angelegt sein, obwohl die Aufgabe sie nicht übernommen hat. "
                            + (returnedToStaff
                            ? "Die Aufgabe zeigt, ob sie diese Zahlung bei einer erneuten Ausführung verwendet oder ob Sie die Zahlung vorher beim Zahlungsanbieter prüfen müssen."
                            : "Prüfen Sie dies dort, bevor Sie die Zahlung erneut anfordern.")).formatted(paymentRequestId(task)));
        }
    }

    private static void logNotice(@Nonnull ProcessNodeExecutionLogger logger, @Nonnull String title,
                                  @Nonnull Map<String, Object> details, @Nonnull String message) {
        logger.logf(ProcessNodeExecutionLogLevel.Warn, false, true, true, null, null, null, title, details, "%s", message);
    }

    /** Names the payment that a task requests or has requested, so staff can look for it at the payment provider. */
    @Nullable
    private static Object paymentRequestId(@Nonnull ProcessInstanceTaskEntity task) {
        return task.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID);
    }

    @Nonnull
    private static Map<String, Object> noticeDetails(@Nonnull ProcessInstanceTaskEntity task) {
        var details = new HashMap<String, Object>();
        details.put(ProcessHistoryExecutionNotices.DETAILS_KEY, true);
        var paymentKey = task.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY);
        if (paymentKey != null) details.put("transactionKey", paymentKey);
        return details;
    }

    /** Fails the task after every attempt to store its outcome, unless one of them was committed after all. */
    @Nonnull
    private ProcessNodeExecutionException recordUnstoredOutcome(@Nonnull PendingExecution<?> pending, @Nonnull ExecutionOutcome<?> outcome,
                                       @Nonnull ProcessNodeExecutionLogger logger, @Nonnull RuntimeException exception) {
        var instanceId = pending.instance().getId();
        var taskId = pending.task().getId();
        LOG.error("Could not store the outcome of task {}", taskId, exception);
        // The failure of the element says whether its action has taken place, so it matters more than the storage error.
        var failure = outcome.failure() != null
                ? outcome.failure().setAlreadyLogged(outcome.failureLogged())
                : outcome.withAdvice(new ProcessNodeExecutionExceptionUnknown(
                        exception,
                        "Das Ergebnis des Prozesselements %s konnte nicht gespeichert werden.",
                        StringUtils.quote(pending.node().resolveName(pending.definition()))
                ));
        try {
            return execution.inInstance(instanceId, () -> {
                var instance = processInstanceRepository.findById(instanceId).orElseThrow(ResponseException::notFound);
                var task = processInstanceTaskRepository.findById(taskId).orElseThrow(ResponseException::notFound);
                if (isStored(outcome, logger)) return outcome.failure();
                if (logger.hasLogged(outcome.discardTitle())) return endedBeforeResult();
                if (task.getStatus() == ProcessTaskStatus.Executing) {
                    failExecutionLocked(instance, task, logger);
                } else {
                    attachments.deleteAttachmentsOfAttempt(task);
                }
                logger.logException(failure);
                logUnusedResult(outcome, task, logger, false, false);
                return failure;
            });
        } catch (ResponseException ignored) {
            // The instance no longer exists.
            return endedBeforeResult();
        }
    }

    @Nonnull
    private static ProcessNodeExecutionException resultNotStored(@Nonnull RuntimeException exception) {
        return new ProcessNodeExecutionExceptionUnknown(exception, "Das Ergebnis der Aufgabe konnte nicht gespeichert werden.");
    }

    @Nonnull
    private static ProcessNodeExecutionException endedBeforeResult() {
        var message = "Die Aufgabe wurde beendet, bevor das Ergebnis übernommen werden konnte. Einzelheiten zeigt der Vorgangsverlauf.";
        return new ProcessNodeExecutionExceptionTaskConflict(message, message);
    }

    private void failExecutionLocked(@Nonnull ProcessInstanceEntity instance, @Nonnull ProcessInstanceTaskEntity task,
                                     @Nonnull ProcessNodeExecutionLogger logger) {
        var now = Instant.now();
        processInstanceTaskRepository.save(task.setStatus(ProcessTaskStatus.Failed).setFinished(now).setUpdated(now));
        if (instance.getStatus() == ProcessInstanceStatus.Locked) {
            logger.recordFailureWhileLocked();
        } else if (instance.getStatus() == ProcessInstanceStatus.Running) {
            instance.setStatus(ProcessInstanceStatus.Failed);
        }
        processInstanceRepository.save(instance);
        attachments.deleteAttachmentsOfAttempt(task);
    }

    private void discardOutcome(@Nonnull PendingExecution<?> pending, @Nonnull ExecutionOutcome<?> outcome,
                                @Nonnull ProcessInstanceTaskEntity task, @Nonnull ProcessNodeExecutionLogger logger) {
        // The status of an ended task does not show whether an earlier attempt to discard the outcome was committed.
        if (logger.hasLogged(outcome.discardTitle())) return;
        if (!task.getStatus().isTerminal()) {
            var now = Instant.now();
            processInstanceTaskRepository.save(task.setStatus(ProcessTaskStatus.Aborted).setFinished(now).setUpdated(now));
        }
        var failure = outcome.failure();
        var name = StringUtils.quote(pending.node().resolveName(pending.definition()));
        var message = failure == null
                ? "Das Ergebnis des Prozesselements %s ist erst eingetroffen, nachdem die Aufgabe beendet war, und wurde nicht übernommen."
                        .formatted(name)
                        + (outcome.hasStartedExternalCall() ? " Eine externe Aktion, etwa ein Versand, kann trotzdem stattgefunden haben." : "")
                : "Die Ausführung des Prozesselements %s endete nach dem Ende der Aufgabe ohne Ergebnis. Grund: %s"
                        .formatted(name, Objects.requireNonNullElse(failure.getHistoryMessage(), failure.getMessage()));
        logger.logf(
                failure == null ? ProcessNodeExecutionLogLevel.Warn : ProcessNodeExecutionLogLevel.Info,
                false,
                true,
                true,
                null,
                null,
                null,
                outcome.discardTitle(),
                Map.of(ProcessHistoryExecutionNotices.DETAILS_KEY, true, "taskStatus", task.getStatus().name()),
                "%s",
                message
        );
        // A conflict means that the task had ended before the request was sent.
        if (!(failure instanceof ProcessNodeExecutionExceptionTaskConflict)) logUnusedResult(outcome, task, logger, false, false);
        attachments.deleteAttachmentsOfAttempt(task);
    }

    /** Ends a task whose backend no longer reports the execution. Its external effects are unknown, so staff decide. */
    public void failInterruptedExecution(@Nonnull Long taskId, @Nonnull Instant lastExpectedHeartbeat) {
        var instanceId = processInstanceTaskRepository.findInstanceIdById(taskId).orElse(null);
        if (instanceId == null) return;
        try {
            execution.inInstance(instanceId, () -> {
                var instance = processInstanceRepository.findById(instanceId).orElseThrow(ResponseException::notFound);
                var task = processInstanceTaskRepository.findById(taskId).orElseThrow(ResponseException::notFound);
                // The execution may have finished or reported again while this check waited for the lock.
                if (!task.isExecutionInterrupted(lastExpectedHeartbeat)) return null;
                var logger = processNodeExecutionLoggerFactory.create(instanceId, taskId, null, null);
                failExecutionLocked(instance, task, logger);
                logger.logf(
                        ProcessNodeExecutionLogLevel.Error,
                        false,
                        true,
                        true,
                        null,
                        null,
                        null,
                        "Ergebnis unbekannt",
                        noticeDetails(task),
                        "%s",
                        "Die Ausführung wurde unterbrochen. Es ist nicht bekannt, ob eine externe Aktion, etwa eine Anfrage oder ein Versand, "
                                + "bereits stattgefunden hat. Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen."
                                + (paymentRequestId(task) == null ? ""
                                        : " Das gilt auch für die Zahlung mit der Request-ID „" + paymentRequestId(task) + "“ beim Zahlungsanbieter.")
                );
                return null;
            });
        } catch (ResponseException ignored) {
            // The instance no longer exists.
        }
    }

    /**
     * Stores what an element is about to send and then starts the call. Two transactions are needed: the request must be
     * traceable before it is sent, and staff may end the task as soon as the first one has committed.
     */
    private void startExternalCall(@Nonnull Long instanceId, @Nonnull Long taskId, @Nonnull Map<String, Object> nodeData,
                                   @Nonnull Runnable call) throws ProcessNodeExecutionException {
        if (!whileExecuting(instanceId, taskId, task -> processInstanceTaskRepository.save(task.setNodeData(nodeData)))) {
            throw endedBeforeRequest();
        }
        try {
            ExternalRequestGuard.dispatch(() -> {
                call.run();
                return null;
            });
        } catch (ExternalRequestGuard.RefusedException exception) {
            throw endedBeforeRequest();
        }
    }

    /** Adds entries, because the reported step and data recorded for a call must not replace each other. */
    @Nonnull
    private static ProcessInstanceTaskEntity addRuntimeData(@Nonnull ProcessInstanceTaskEntity task, @Nonnull Map<String, Object> entries) {
        var runtimeData = new LinkedHashMap<>(task.getRuntimeData());
        runtimeData.putAll(entries);
        return task.setRuntimeData(runtimeData);
    }

    private void recordRuntimeData(@Nonnull Long instanceId, @Nonnull Long taskId, @Nonnull Supplier<Map<String, Object>> entries)
            throws ProcessNodeExecutionException {
        if (!whileExecuting(instanceId, taskId, task -> processInstanceTaskRepository.save(addRuntimeData(task, entries.get())))) {
            throw endedBeforeRequest();
        }
    }

    /**
     * Runs the handoff of a request under the instance lock, unless the task has ended. The handoff takes no time, so the
     * lock is not held while the element waits for the answer.
     */
    private boolean startWhileExecuting(@Nonnull Long instanceId, @Nonnull Long taskId, @Nonnull Runnable call) {
        var started = new AtomicBoolean();
        try {
            return whileExecuting(instanceId, taskId, task -> {
                call.run();
                started.set(true);
            });
        } catch (RuntimeException exception) {
            if (!started.get()) throw exception;
            // The request is on its way and this transaction has not changed anything, so its answer is still needed.
            LOG.warn("Could not finish the transaction that started the external call of task {}", taskId, exception);
            return true;
        }
    }

    /** Runs the action under the instance lock and returns whether it ran. It does not run once the task has ended. */
    private boolean whileExecuting(@Nonnull Long instanceId, @Nonnull Long taskId, @Nonnull Consumer<ProcessInstanceTaskEntity> action) {
        try {
            return Boolean.TRUE.equals(execution.inInstance(instanceId, () -> {
                var instance = processInstanceRepository.findById(instanceId).orElseThrow(ResponseException::notFound);
                var task = processInstanceTaskRepository.findById(taskId).orElseThrow(ResponseException::notFound);
                if (hasEnded(instance, task)) return false;
                action.accept(task);
                return true;
            }));
        } catch (ResponseException exception) {
            return false;
        }
    }

    @Nonnull
    private static ProcessNodeExecutionException endedBeforeRequest() {
        var message = ExternalRequestGuard.RefusedException.MESSAGE;
        return new ProcessNodeExecutionExceptionTaskConflict(message, message);
    }

    /** Whether the outcome of an execution can no longer be used. A locked instance still accepts it. */
    private static boolean hasEnded(@Nonnull ProcessInstanceEntity instance, @Nonnull ProcessInstanceTaskEntity task) {
        return task.getStatus() != ProcessTaskStatus.Executing || instance.getStatus() == ProcessInstanceStatus.Completed
                || instance.getStatus() == ProcessInstanceStatus.Aborted;
    }

    /** Stores the current step for the open history. Losing it must never affect the execution or its outcome. */
    private void reportStep(@Nonnull Long instanceId, @Nonnull Long taskId, @Nonnull ProcessTaskExecutionStep step,
                            @Nullable Integer current, @Nullable Integer total) {
        var progress = new HashMap<String, Object>();
        progress.put("step", step.name());
        progress.put("current", current);
        progress.put("total", total);
        try {
            execution.inInstance(instanceId, () -> {
                var task = processInstanceTaskRepository.findById(taskId).orElseThrow(ResponseException::notFound);
                if (task.getStatus() == ProcessTaskStatus.Executing) {
                    processInstanceTaskRepository.save(addRuntimeData(task, Map.of(ProcessTaskExecutionStep.RUNTIME_KEY, progress)));
                }
                return null;
            });
        } catch (ResponseException | RuntimeException exception) {
            LOG.warn("Could not report the current step of task {}", taskId, exception);
        }
    }

    private <NodeConfig> void resumeWorkOnCurrentProcessTask(
            ProcessNodeExecutionLogger logger,
            ProcessInstanceEntity processInstance,
            ProcessInstanceTaskEntity taskEntity,
            ProcessNodeEntity currentNode,
            ProcessNodeDefinition<NodeConfig> currentNodeProvider
    ) throws ProcessNodeExecutionException {
        logger.logf(
                ProcessNodeExecutionLogLevel.Info,
                true,
                false,
                "Aufgabe " + StringUtils.quote(currentNode.resolveName(currentNodeProvider)) + " wieder aufgenommen",
                "Die Aufgabe für das Prozesselement „%s“ (ID: %d) wurde wieder aufgenommen. Die Aufgabe wird vom System weiter bearbeitet und gegebenenfalls an eine Mitarbeiter:in zugewiesen.",
                currentNode.resolveName(currentNodeProvider),
                currentNode.getId()
        );

        ProcessNodeExecutionResult resumeResult;
        ProcessNodeExecutionInitContext<NodeConfig> context;
        try {
            context = getRuntimeContext(logger, processInstance, taskEntity, currentNode, currentNodeProvider);
            resumeResult = currentNodeProvider.resume(context);
        } catch (ProcessNodeExecutionException e) {
            taskEntity.setStatus(ProcessTaskStatus.Failed);
            taskEntity.setFinished(Instant.now());
            processInstanceTaskRepository.save(taskEntity);
            logger.logException(e);
            throw e;
        } catch (Exception e) {
            taskEntity.setStatus(ProcessTaskStatus.Failed);
            taskEntity.setFinished(Instant.now());
            processInstanceTaskRepository.save(taskEntity);
            var ex = new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Der Prozesselementanbieter %s konnte die Aufgabe nicht fortsetzen.",
                    StringUtils.quote(currentNodeProvider.getKey())
            ).setHistoryMessage(
                    ("Die Aufgabe für das Prozesselement %s konnte nicht fortgesetzt werden. "
                            + "Bitte wenden Sie sich an den technischen Support.")
                            .formatted(StringUtils.quote(currentNode.resolveName(currentNodeProvider)))
            ).setHistoryDetails(Map.of("providerName", currentNodeProvider.getName()));
            logger.logException(ex);
            throw ex;
        }

        handleResult(currentNode, currentNodeProvider, context.getConfigurationOfExecutingNode(), logger, null, processInstance, taskEntity.getPreviousProcessInstanceTaskId(), taskEntity.getPreviousProcessNodeId(), resumeResult, taskEntity);
    }

    @Nonnull
    private <NodeConfig> ProcessNodeExecutionInitContext<NodeConfig> getRuntimeContext(@Nonnull ProcessNodeExecutionLogger logger,
                                                                                       @Nonnull ProcessInstanceEntity processInstance,
                                                                                       @Nonnull ProcessInstanceTaskEntity taskEntity,
                                                                                       @Nonnull ProcessNodeEntity currentNode,
                                                                                       @Nonnull ProcessNodeDefinition<NodeConfig> currentNodeProvider) throws ProcessNodeExecutionException {
        var processData = processDataService
                .foldProcessInstanceData(
                        processInstance,
                        taskEntity.getPreviousProcessNodeId(),
                        taskEntity
                );

        ProcessNodeService.ProcessConfigurationDetails<NodeConfig> configuration;
        try {
            configuration = processNodeService
                    .deriveRuntimeConfiguration(currentNode, currentNodeProvider, null, false, processData, taskEntity);
        } catch (ResponseException e) {
            var ex = new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Die Konfiguration des Prozesselementanbieters %s konnte nicht abgeleitet werden.",
                    StringUtils.quote(currentNodeProvider.getKey())
            ).setHistoryMessage(
                    ("Die Konfiguration des Prozesselements %s konnte nicht abgeleitet werden. "
                            + "Bitte wenden Sie sich an den technischen Support.")
                            .formatted(StringUtils.quote(currentNode.resolveName(currentNodeProvider)))
            ).setHistoryDetails(Map.of("providerName", currentNodeProvider.getName()));
            logger.logException(ex);
            throw ex;
        }

        // The derivation reports a refused request as an error of the configuration, although the task has ended.
        ExternalRequestGuard.requireNoneRefused();
        if (configuration.derivedRuntimeElementData().hasAnyError()) {
            // Other errors can contain process data or internals, so the history only names this one.
            var advice = configuration.derivedRuntimeElementData().hasError(ScriptChangeRejectedException.MESSAGE)
                    ? ScriptChangeRejectedException.MESSAGE
                    : "Prüfen Sie die dynamischen Eingaben des Prozesselements.";
            var ex = new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Die dynamische Konfiguration des Prozesselementanbieters %s konnte nicht aufgelöst werden.",
                    StringUtils.quote(currentNodeProvider.getKey())
            ).setHistoryMessage(
                    "Die dynamische Konfiguration des Prozesselements %s konnte nicht aufgelöst werden. %s"
                            .formatted(StringUtils.quote(currentNode.resolveName(currentNodeProvider)), advice)
            ).setHistoryDetails(Map.of("providerName", currentNodeProvider.getName()));
            logger.logException(ex);
            throw ex;
        }

        var effectiveValues = configuration.derivedRuntimeElementData().getEffectiveValues();
        return taskEntity.getStatus() == ProcessTaskStatus.Executing
                ? createExecutingContext(logger, processInstance, taskEntity, currentNode, processData, configuration.configuration(), effectiveValues)
                : new ProcessNodeExecutionInitContext<>(logger, currentNode, processInstance, taskEntity, null, processData,
                        configuration.configuration(), effectiveValues);
    }

    @Nonnull
    private <NodeConfig> ProcessNodeExecutionInitContext<NodeConfig> createExecutingContext(@Nonnull ProcessNodeExecutionLogger logger,
                                                                                            @Nonnull ProcessInstanceEntity instance,
                                                                                            @Nonnull ProcessInstanceTaskEntity task,
                                                                                            @Nonnull ProcessNodeEntity node,
                                                                                            @Nonnull ProcessExecutionData processData,
                                                                                            @Nonnull NodeConfig configuration,
                                                                                            @Nonnull EffectiveElementValues effectiveValues) {
        return new ProcessNodeExecutionInitContext<>(logger, node, instance, task, null, processData, configuration, effectiveValues,
                (nodeData, call) -> startExternalCall(instance.getId(), task.getId(), nodeData, call),
                (step, current, total) -> reportStep(instance.getId(), task.getId(), step, current, total),
                runtimeData -> recordRuntimeData(instance.getId(), task.getId(), runtimeData));
    }

    private <NodeConfig> void handleResult(@Nonnull ProcessNodeEntity currentNode,
                                           @Nonnull ProcessNodeDefinition<NodeConfig> currentNodeProvider,
                                           @Nonnull NodeConfig configurationOfExecutingNode,
                                           @Nonnull ProcessNodeExecutionLogger logger,
                                           @Nullable UserEntity triggeringUser,
                                           @Nonnull ProcessInstanceEntity processInstance,
                                           @Nullable Long previousTaskId,
                                           @Nullable Integer previousNodeId,
                                           @Nullable ProcessNodeExecutionResult result,
                                           @Nonnull ProcessInstanceTaskEntity taskEntity) throws ProcessNodeExecutionException {
        try {
            applyResult(currentNode, currentNodeProvider, configurationOfExecutingNode, logger, triggeringUser, processInstance,
                    previousTaskId, previousNodeId, result, taskEntity);
        } catch (Exception e) {
            taskEntity.setStatus(ProcessTaskStatus.Failed);
            taskEntity.setFinished(Instant.now());
            processInstanceTaskRepository.save(taskEntity);
            logger.logException(e);
            throw e;
        }
    }

    private <NodeConfig> void applyResult(@Nonnull ProcessNodeEntity currentNode,
                                          @Nonnull ProcessNodeDefinition<NodeConfig> currentNodeProvider,
                                          @Nonnull NodeConfig configurationOfExecutingNode,
                                          @Nonnull ProcessNodeExecutionLogger logger,
                                          @Nullable UserEntity triggeringUser,
                                          @Nonnull ProcessInstanceEntity processInstance,
                                          @Nullable Long previousTaskId,
                                          @Nullable Integer previousNodeId,
                                          @Nullable ProcessNodeExecutionResult result,
                                          @Nonnull ProcessInstanceTaskEntity taskEntity) throws ProcessNodeExecutionException {
        if (result == null) {
            throw new ProcessNodeExecutionExceptionUnknown(
                    "Der Prozesselementanbieter %s hat kein Ergebnis zurückgegeben.",
                    StringUtils.quote(currentNodeProvider.getKey())
            ).setHistoryMessage(ProcessNodeExecutionResultHandler.unusableResultMessage(currentNode, currentNodeProvider))
                    .setHistoryDetails(Map.of("providerName", currentNodeProvider.getName()));
        }

        ProcessInstanceTaskEntity previousTask;
        if (previousTaskId != null) {
            previousTask = processInstanceTaskRepository
                    .findById(previousTaskId)
                    .orElse(null);
        } else if (previousNodeId != null) {
            previousTask = processInstanceTaskRepository
                    .findFirstByProcessInstanceIdAndProcessNodeIdOrderByStartedDesc(
                            processInstance.getId(),
                            previousNodeId
                    )
                    .orElse(null);
        } else {
            previousTask = null;
        }

        processNodeExecutionResultHandler
                .handleResult(
                        logger,
                        triggeringUser,
                        currentNodeProvider,
                        configurationOfExecutingNode,
                        currentNode,
                        processInstance,
                        taskEntity,
                        previousTask,
                        result
                );
    }

    /** A stored task whose element still has to run outside the transaction that created the task. */
    public record PendingExecution<NodeConfig>(
            @Nonnull ProcessInstanceEntity instance,
            @Nonnull ProcessInstanceTaskEntity task,
            @Nonnull ProcessNodeEntity node,
            @Nonnull ProcessNodeDefinition<NodeConfig> definition
    ) {

    }

    private record ExecutionOutcome<NodeConfig>(
            @Nullable ProcessNodeExecutionInitContext<NodeConfig> context,
            @Nullable ProcessNodeExecutionResult result,
            @Nullable ProcessNodeExecutionException failure,
            boolean failureLogged,
            @Nullable StaffCall<NodeConfig> staffCall
    ) {
        @Nonnull
        private String discardTitle() {
            return failure == null ? "Ergebnis nicht übernommen" : "Ausführung ohne Ergebnis beendet";
        }

        private boolean hasStartedExternalCall() {
            return context != null && context.hasStartedExternalCall();
        }

        /** An element can succeed without an external action, e.g. if it only assigns the review before a delivery. */
        @Nonnull
        private ProcessNodeExecutionException withAdvice(@Nonnull ProcessNodeExecutionException exception) {
            // The platform sends the message of a result, which can follow without a call, e.g. for a payment requested before.
            // A failed delivery counts as well, because the connection can break after the server has accepted the message.
            var messageMayBeSent = exception.getCause() instanceof CommunicationException
                    || result != null && result.getSentCommunicationLog() != null;
            return hasStartedExternalCall() || messageMayBeSent
                    ? ProcessHistoryExecutionNotices.withAdvice(exception, CHECK_EXTERNAL_ACTION) : exception;
        }
    }

    /** @param storedBefore how many outcomes the task had stored before this call, see {@link #isStored} */
    private record StaffCall<NodeConfig>(
            @Nonnull ProcessNodeExecutionContextUIStaff<NodeConfig> context,
            @Nonnull ProcessTaskStatus previousStatus,
            @Nonnull ProcessNodeExecutionResultExternalCall.Call call,
            long storedBefore
    ) {

    }

    /** Rolls back a result of a staff event that turned out to be unusable while it was stored. */
    private static final class UnusableStaffResultException extends RuntimeException {
        private final ProcessNodeExecutionException failure;

        private UnusableStaffResultException(@Nonnull ProcessNodeExecutionException failure) {
            super(failure);
            this.failure = failure;
        }
    }

    public record DoWorkWorkerPayload(
            @Nonnull Long processInstanceId,
            @Nullable Long previousTaskId,
            @Nullable Integer previousNodeId,
            @Nullable String previousNodePortKey,
            @Nonnull Integer nextNodeId,
            @Nullable Long restartForTaskId
    ) {

    }

    public record ResumeWorkWorkerPayload(
            @Nonnull Long currentProcessInstanceId,
            @Nonnull Long currentTaskId,
            @Nonnull Integer currentNodeId
    ) {

    }
}
