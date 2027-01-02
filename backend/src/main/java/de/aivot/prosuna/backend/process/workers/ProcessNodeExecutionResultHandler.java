package de.aivot.prosuna.backend.process.workers;

import de.aivot.prosuna.backend.communication.exceptions.CommunicationException;
import de.aivot.prosuna.backend.communication.models.CommunicationMessage;
import de.aivot.prosuna.backend.communication.models.CommunicationMessageAttachment;
import de.aivot.prosuna.backend.communication.models.CommunicationMessageCallToAction;
import de.aivot.prosuna.backend.communication.services.CommunicationService;
import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.department.entities.DepartmentEntity;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.DepartmentService;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.mail.services.ProcessInstanceMailService;
import de.aivot.prosuna.backend.mail.services.ProcessTaskMailService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.repositories.PaymentTransactionRepository;
import de.aivot.prosuna.backend.payment.services.PaymentTaskAttemptService;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.*;
import de.aivot.prosuna.backend.process.models.*;
import de.aivot.prosuna.backend.process.models.executionResult.*;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.repositories.*;
import de.aivot.prosuna.backend.process.services.ProcessAssignmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.process.services.ProcessTaskExecutionService;
import de.aivot.prosuna.backend.process.services.ProcessWorkRequestService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import de.aivot.prosuna.backend.user.services.UserDeputyService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.utils.DatabaseFailureUtils;
import de.aivot.prosuna.backend.utils.MapUtils;
import de.aivot.prosuna.backend.utils.RandomUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryLabels;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.stream.Stream;

@Service
public class ProcessNodeExecutionResultHandler {
    private static final Logger logger = LoggerFactory.getLogger(ProcessNodeExecutionResultHandler.class);
    private static final String TASK_ASSIGNED_TITLE = "Aufgabe zugewiesen";
    private static final String TASK_REASSIGNED_TITLE = "Aufgabe neu zugewiesen";
    private static final String TASK_ASSIGNMENT_REMOVED_TITLE = "Aufgabenzuweisung automatisch aufgehoben";
    /** Every change of an assignment records one of these events in the same transaction. */
    private static final List<String> TASK_ASSIGNMENT_TITLES = List.of(TASK_ASSIGNED_TITLE, TASK_REASSIGNED_TITLE,
            TASK_ASSIGNMENT_REMOVED_TITLE, ProcessAssignmentService.TASK_ASSIGNMENT_CHANGED_TITLE);

    private final ProcessWorkRequestService workRequestService;
    private final CommunicationService communicationService;
    private final ProcessInstanceRepository processInstanceRepository;
    private final ProcessVersionRepository processVersionRepository;
    private final ProcessAssignmentService assignmentService;
    private final ProcessInstanceTaskRepository processInstanceTaskRepository;
    private final ProcessEdgeRepository processDefinitionEdgeRepository;
    private final UserService userService;
    private final ProcessTaskMailService processTaskMailService;
    private final ProcessNodeRepository processNodeRepository;
    private final ProcessNodeDefinitionService processNodeDefinitionService;
    private final ProcessService processService;
    private final ProcessNodeService processNodeService;
    private final BusinessTime businessTime;
    private final DepartmentService departmentService;
    private final VDepartmentShadowedService shadowedDepartmentService;
    private final ProcessTaskExecutionService execution;
    private final ExecutorService assignmentMails = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("assignment-mail").factory());
    private final ProcessInstanceMailService processInstanceMailService;
    private final ProcessInstanceAttachmentService processInstanceAttachmentService;
    private final UserDeputyService deputyService;
    private final ProsunaConfig prosunaConfig;
    private final PaymentTransactionRepository payments;
    private final PaymentTaskAttemptService paymentAttempts;

    @Autowired
    public ProcessNodeExecutionResultHandler(ProcessAssignmentService assignmentService,
                                             ProcessWorkRequestService workRequestService,
                                             CommunicationService communicationService,
                                             ProcessInstanceRepository processInstanceRepository,
                                             ProcessVersionRepository processVersionRepository,
                                             ProcessInstanceTaskRepository processInstanceTaskRepository,
                                             ProcessEdgeRepository processDefinitionEdgeRepository,
                                             UserService userService,
                                             ProcessTaskMailService processTaskMailService,
                                             ProcessNodeRepository processNodeRepository,
                                             ProcessNodeDefinitionService processNodeDefinitionService,
                                             ProcessService processService,
                                             DepartmentService departmentService, ProcessInstanceMailService processInstanceMailService,
                                             ProcessNodeService processNodeService,
                                             BusinessTime businessTime,
                                             ProcessInstanceAttachmentService processInstanceAttachmentService,
                                             UserDeputyService deputyService,
                                             ProsunaConfig prosunaConfig,
                                             VDepartmentShadowedService shadowedDepartmentService,
                                             ProcessTaskExecutionService execution,
                                             PaymentTransactionRepository payments,
                                             PaymentTaskAttemptService paymentAttempts) {
        this.assignmentService = assignmentService;
        this.workRequestService = workRequestService;
        this.communicationService = communicationService;
        this.processInstanceRepository = processInstanceRepository;
        this.processVersionRepository = processVersionRepository;
        this.processInstanceTaskRepository = processInstanceTaskRepository;
        this.processDefinitionEdgeRepository = processDefinitionEdgeRepository;
        this.userService = userService;
        this.processTaskMailService = processTaskMailService;
        this.processNodeRepository = processNodeRepository;
        this.processNodeDefinitionService = processNodeDefinitionService;
        this.processService = processService;
        this.processNodeService = processNodeService;
        this.businessTime = businessTime;
        this.departmentService = departmentService;
        this.shadowedDepartmentService = shadowedDepartmentService;
        this.processInstanceMailService = processInstanceMailService;
        this.processInstanceAttachmentService = processInstanceAttachmentService;
        this.deputyService = deputyService;
        this.prosunaConfig = prosunaConfig;
        this.execution = execution;
        this.payments = payments;
        this.paymentAttempts = paymentAttempts;
    }

    /** Assignments that were stored shortly before a shutdown are still announced. */
    @PreDestroy
    void finishAssignmentMails() throws InterruptedException {
        assignmentMails.shutdown();
        assignmentMails.awaitTermination(10, TimeUnit.SECONDS);
    }

    public <NodeConfig> void handleResult(@Nonnull ProcessNodeExecutionLogger logger,
                                        @Nullable UserEntity triggeringUser,
                                        @Nonnull ProcessNodeDefinition<NodeConfig> provider,
                                        @Nonnull NodeConfig configurationOfExecutingNode,
                                        @Nonnull ProcessNodeEntity currentNode,
                                        @Nonnull ProcessInstanceEntity processInstance,
                                        @Nonnull ProcessInstanceTaskEntity processInstanceTask,
                                        @Nullable ProcessInstanceTaskEntity previousTask,
                                        @Nullable ProcessNodeExecutionResult executionResult) throws ProcessNodeExecutionException {
        handleResultInternal(
                logger,
                triggeringUser,
                provider,
                configurationOfExecutingNode,
                currentNode,
                processInstance,
                processInstanceTask,
                previousTask,
                executionResult,
                Map.of()
        );
    }

    public <NodeConfig> void handleResultWithAdditionalIdentities(
            @Nonnull ProcessNodeExecutionLogger logger,
            @Nullable UserEntity triggeringUser,
            @Nonnull ProcessNodeDefinition<NodeConfig> provider,
            @Nonnull NodeConfig configurationOfExecutingNode,
            @Nonnull ProcessNodeEntity currentNode,
            @Nonnull ProcessInstanceEntity processInstance,
            @Nonnull ProcessInstanceTaskEntity processInstanceTask,
            @Nullable ProcessInstanceTaskEntity previousTask,
            @Nullable ProcessNodeExecutionResult executionResult,
            @Nonnull Map<String, IdentityData> additionalIdentities
    ) throws ProcessNodeExecutionException {
        handleResultInternal(
                logger,
                triggeringUser,
                provider,
                configurationOfExecutingNode,
                currentNode,
                processInstance,
                processInstanceTask,
                previousTask,
                executionResult,
                additionalIdentities
        );
    }

    private <NodeConfig> void handleResultInternal(
            @Nonnull ProcessNodeExecutionLogger logger,
            @Nullable UserEntity triggeringUser,
            @Nonnull ProcessNodeDefinition<NodeConfig> provider,
            @Nonnull NodeConfig configurationOfExecutingNode,
            @Nonnull ProcessNodeEntity currentNode,
            @Nonnull ProcessInstanceEntity processInstance,
            @Nonnull ProcessInstanceTaskEntity processInstanceTask,
            @Nullable ProcessInstanceTaskEntity previousTask,
            @Nullable ProcessNodeExecutionResult executionResult,
            @Nonnull Map<String, IdentityData> additionalIdentities
    ) throws ProcessNodeExecutionException {
        if (processInstance.getStatus() == ProcessInstanceStatus.Completed
                || processInstance.getStatus() == ProcessInstanceStatus.Locked
                || processInstance.getStatus() == ProcessInstanceStatus.Aborted
                || processInstanceTask.getStatus().isTerminal()) {
            // A delayed result must not change a locked or finished instance or overwrite a terminal task summary.
            return;
        }

        if (executionResult == null) {
            logger.logf(
                    ProcessNodeExecutionLogLevel.Error,
                    true,
                    true,
                    "Leeres Ergebnis",
                    Map.of("providerName", provider.getName()),
                    "%s",
                    unusableResultMessage(currentNode, provider)
            );
            throw new ProcessNodeExecutionExceptionBrokenImplementation(
                    "Der Prozesselementanbieter %s hat kein Ergebnis zurückgegeben.", StringUtils.quote(provider.getKey()))
                    .setAlreadyLogged(true);
        }

        if (Boolean.TRUE.equals(executionResult.getClearCurrentlyAssignedUser())
                && executionResult instanceof ProcessNodeExecutionResultTaskAssigned) {
            throw new ProcessNodeExecutionExceptionBrokenImplementation(
                    "Ein Ausführungsergebnis darf die Zuweisung einer Aufgabe nicht gleichzeitig aufheben und neu setzen."
            );
        }

        validateAdditionalIdentities(
                processInstance,
                executionResult,
                additionalIdentities
        );

        var selectedDeadline = resolveSelectedDeadline(currentNode, provider, configurationOfExecutingNode, executionResult);
        var context = new HandlerContext<>(
                logger,
                triggeringUser,
                provider,
                configurationOfExecutingNode,
                currentNode,
                processInstance,
                processInstanceTask,
                previousTask,
                executionResult,
                additionalIdentities,
                selectedDeadline
        );

        if (executionResult instanceof ProcessNodeExecutionResultPaymentRequested paymentRequested) {
            requireNoPaidEarlierAttempt(context.withResult(paymentRequested));
        }

        // Customer assignments validate the new assignee before dispatching any communication.
        if (!(executionResult instanceof ProcessNodeExecutionResultTaskAssignedCustomer)) {
            handleCommunicationRequest(context);
        }

        switch (executionResult) {
            case ProcessNodeExecutionResultPaymentRequested paymentRequested ->
                    handlePaymentRequested(context.withResult(paymentRequested));
            case ProcessNodeExecutionResultExternalCall externalCall ->
                    handleExternalCall(context.withResult(externalCall));
            case ProcessNodeExecutionResultTaskUpdated taskUpdated ->
                    handleTaskUpdated(context.withResult(taskUpdated));
            case ProcessNodeExecutionResultTaskCompleted taskCompleted ->
                    handleTaskComplete(context.withResult(taskCompleted));
            case ProcessNodeExecutionResultInstanceCompleted instanceCompleted ->
                    handleInstanceComplete(context.withResult(instanceCompleted));
            case ProcessNodeExecutionResultInstanceAssigned instanceAssigned ->
                    handleAssignedInstance(context.withResult(instanceAssigned));
            case ProcessNodeExecutionResultTaskAssigned assigned -> handleAssigned(context.withResult(assigned));
            case ProcessNodeExecutionResultTaskAssignedCustomer assignedCustomer ->
                    handleAssignedCustomer(context.withResult(assignedCustomer));
            case ProcessNodeExecutionResultNoop ignored -> {
                // Do nothing here.
            }
            default -> throw new ProcessNodeExecutionExceptionBrokenImplementation(
                    "Der Prozesselementanbieter %s hat ein Ergebnis mit dem unbekannten Typ %s geliefert.",
                    StringUtils.quote(provider.getKey()), StringUtils.quote(executionResult.getClass().getName())
            ).setHistoryMessage(unusableResultMessage(currentNode, provider)).setHistoryDetails(Map.of(
                    "providerName", provider.getName(),
                    "resultClass", executionResult.getClass().getName()
            ));
        }

        clearCurrentlyAssignedUser(context);
        updateTaskDeadline(context);

        if (!(executionResult instanceof ProcessNodeExecutionResultInstanceCompleted)) {
            ensureInstanceRunning(processInstance);
        }
    }

    private void ensureInstanceRunning(@Nonnull ProcessInstanceEntity instance) {
        if (instance.getStatus() != ProcessInstanceStatus.Running) {
            instance.setStatus(ProcessInstanceStatus.Running);
            processInstanceRepository.save(instance);
        }
    }

    @Nullable
    private <C> ProcessNodeDeadlineDefinition resolveSelectedDeadline(@Nonnull ProcessNodeEntity node,
                                                                      @Nonnull ProcessNodeDefinition<C> provider,
                                                                      @Nonnull C configuration,
                                                                      @Nonnull ProcessNodeExecutionResult result)
            throws ProcessNodeExecutionExceptionBrokenImplementation {
        if (result.getNewDeadlineKey() == null) {
            return null;
        }
        var resolution = processNodeService.resolvePorts(node, provider, configuration);
        if (!resolution.problems().isEmpty()) {
            throw portResolutionError(node, provider, resolution.problems());
        }
        return resolution.deadlineDefinitions().stream()
                .filter(definition -> definition.key().equals(result.getNewDeadlineKey()))
                .findFirst()
                .orElseThrow(() -> new ProcessNodeExecutionExceptionBrokenImplementation(
                        "Die Frist mit dem Schlüssel „%s“ wird für dieses Prozesselement nicht angeboten.", result.getNewDeadlineKey()));
    }

    private void updateTaskDeadline(@Nonnull HandlerContext<?, ?> context) {
        var definition = context.selectedDeadline;
        if (definition == null || definition.key().equals(context.processInstanceTask.getDeadlineKey())) {
            // Repeated results in the same phase must not extend its deadline.
            return;
        }
        var setting = context.currentNode.getDeadlines().get(definition.key());
        var newDeadline = setting == null || setting.days() == null ? null
                : businessTime.zonedNow().plusDays(setting.days()).toInstant();
        var newDeadlineKey = newDeadline == null ? null : definition.key();
        var previousDeadline = context.processInstanceTask.getDeadline();
        var previousDeadlineKey = context.processInstanceTask.getDeadlineKey();
        if (newDeadline == null && previousDeadline == null && previousDeadlineKey == null) {
            return;
        }
        context.processInstanceTask
                .setDeadline(newDeadline)
                .setDeadlineKey(newDeadlineKey)
                .setDeadlineStrict(newDeadline != null && setting.strict());
        processInstanceTaskRepository.save(context.processInstanceTask);

        var details = new LinkedHashMap<String, Object>();
        details.put("previousDeadline", previousDeadline);
        details.put("previousDeadlineKey", previousDeadlineKey);
        details.put("newDeadline", newDeadline);
        details.put("newDeadlineKey", newDeadlineKey);
        var message = newDeadline == null
                ? "Die Frist der Aufgabe wurde aufgehoben. Für die Phase „%s“ ist keine Frist festgelegt.".formatted(definition.label())
                : previousDeadline == null
                ? "Für die Phase „%s“ wurde eine Frist bis %s gesetzt."
                        .formatted(definition.label(), ExecutionSummaryMarkdown.timestamp(newDeadline))
                : "Die Frist der Aufgabe wurde von %s auf %s geändert (Phase „%s“)."
                        .formatted(ExecutionSummaryMarkdown.timestamp(previousDeadline), ExecutionSummaryMarkdown.timestamp(newDeadline), definition.label());
        context.logger.logf(
                ProcessNodeExecutionLogLevel.Info,
                false,
                true,
                true,
                null,
                null,
                null,
                "Frist der Aufgabe geändert",
                details,
                "%s",
                message
        );
    }

    private void clearCurrentlyAssignedUser(@Nonnull HandlerContext<?, ?> context) throws ProcessNodeExecutionExceptionInvalidAssignment {
        var previousAssignedUserId = context.processInstanceTask.getAssignedUserId();
        if (!Boolean.TRUE.equals(context.result.getClearCurrentlyAssignedUser()) || previousAssignedUserId == null) {
            return;
        }

        var assignmentFailureMessage = ("Die Aufgabenzuweisung für das Prozesselement %s konnte nicht aufgehoben werden. "
                + "Bitte wenden Sie sich an den technischen Support.")
                .formatted(StringUtils.quote(context.currentNode.resolveName(context.provider)));
        var previousAssignedUser = requireOptionalUser(context, previousAssignedUserId, assignmentFailureMessage)
                .orElseThrow(() -> {
                    var exception = new ProcessNodeExecutionExceptionInvalidAssignment(
                            "Die bisherige Aufgabenzuweisung beim Prozesselementanbieter %s verweist auf ein unbekanntes Konto.",
                            StringUtils.quote(context.provider.getKey())
                    );
                    exception.setHistoryMessage(assignmentFailureMessage).setHistoryDetails(Map.of(
                            "providerName", context.provider.getName(),
                            "userId", previousAssignedUserId
                    ));
                    return exception;
                });

        context.processInstanceTask.setAssignedUserId(null);
        processInstanceTaskRepository.save(context.processInstanceTask);

        // The triggering user initiated the process step; clearing its staff assignment is automatic.
        var removalDescription = switch (context.result) {
            case ProcessNodeExecutionResultTaskAssignedCustomer assignedCustomer -> {
                var identityId = assignedCustomer.getIdentityId();
                if (identityId == null) {
                    yield "automatisch aufgehoben, da zur weiteren Bearbeitung per E-Mail eingeladen wurde.";
                }
                var identity = context.processInstance.getIdentities().get(identityId);
                var identityTitle = StringUtils.toNullableTrimmedString(identity.title());
                yield "automatisch aufgehoben, da die Aufgabe an die Identität %s übergeben wurde."
                        .formatted(StringUtils.quote(ProcessHistoryLabels.nameOrId(identityId, identityTitle)));
            }
            case ProcessNodeExecutionResultPaymentRequested ignored ->
                    "automatisch aufgehoben, da eine Zahlung angefordert wurde.";
            default -> "im Prozessablauf automatisch aufgehoben.";
        };

        context.logger.logf(
                ProcessNodeExecutionLogLevel.Info,
                false,
                true,
                true,
                previousAssignedUserId,
                null,
                null,
                TASK_ASSIGNMENT_REMOVED_TITLE,
                Map.of("previousAssignedUserId", previousAssignedUserId),
                "Die Aufgabenzuweisung an %s wurde %s",
                ProcessHistoryLabels.quotedUser(previousAssignedUser),
                removalDescription
        );
    }

    private void validateAdditionalIdentities(@Nonnull ProcessInstanceEntity processInstance,
                                              @Nonnull ProcessNodeExecutionResult executionResult,
                                              @Nonnull Map<String, IdentityData> additionalIdentities)
            throws ProcessNodeExecutionExceptionBrokenImplementation {
        if (additionalIdentities.isEmpty()) {
            return;
        }
        if (!(executionResult instanceof ProcessNodeExecutionResultTaskCompleted)
                && !(executionResult instanceof ProcessNodeExecutionResultInstanceCompleted)) {
            throw new ProcessNodeExecutionExceptionBrokenImplementation(
                    "Neue Identitäten dürfen nur beim Abschluss einer Aufgabe oder eines Vorgangs übernommen werden."
            );
        }

        var processIdentities = processInstance.getIdentities();

        for (var entry : additionalIdentities.entrySet()) {
            var identity = entry.getValue();
            if (identity == null || !Objects.equals(entry.getKey(), identity.identityId())) {
                throw new ProcessNodeExecutionExceptionBrokenImplementation(
                        "Eine neue Identität besitzt keine konsistente Identitäts-ID."
                );
            }
            if (processIdentities != null && processIdentities.containsKey(entry.getKey())) {
                throw new ProcessNodeExecutionExceptionBrokenImplementation(
                        "Die neue Identität %s existiert bereits im Vorgang.",
                        StringUtils.quote(entry.getKey())
                );
            }
        }
    }

    private void applyAdditionalIdentities(@Nonnull ProcessInstanceEntity processInstance,
                                           @Nonnull Map<String, IdentityData> additionalIdentities) {
        if (additionalIdentities.isEmpty()) {
            return;
        }

        var processIdentities = processInstance.getIdentities();
        if (processIdentities == null) {
            processIdentities = new IdentityDataMap();
            processInstance.setIdentities(processIdentities);
        }
        processIdentities.putAll(additionalIdentities);
    }

    private void handleCommunicationRequest(@Nonnull HandlerContext<?, ?> context) throws ProcessNodeExecutionException {
        var communicationRequest = context.result.getCommunicationRequest();
        if (communicationRequest == null) {
            return;
        }
        if (context.result.getSentCommunicationLog() != null) {
            // An earlier attempt to store this result sent the message, but its history entry was rolled back.
            context.result.getSentCommunicationLog().run();
            return;
        }
        if (context.result instanceof ProcessNodeExecutionResultPaymentRequested requested && hasPaymentEnded(requested)) {
            // The task continues at once, so the message would ask for a payment that is already paid or cancelled.
            return;
        }

        IdentityData recipientIdentity = null;
        if (communicationRequest.recipientIdentityId() != null) {
            var processIdentities = context.processInstance.getIdentities();
            recipientIdentity = processIdentities == null
                    ? null
                    : processIdentities.get(communicationRequest.recipientIdentityId());
            if (recipientIdentity == null) {
                recipientIdentity = context.additionalIdentities.get(communicationRequest.recipientIdentityId());
            }
            if (recipientIdentity == null) {
                markCommunicationFailed(context);
                throw new ProcessNodeExecutionExceptionMissingValue(
                        "Die Empfängeridentität %s ist im Vorgang nicht vorhanden.",
                        StringUtils.quote(communicationRequest.recipientIdentityId())
                );
            }
        }

        var callToActions = new ArrayList<>(communicationRequest.message().callToActions());
        if (context.result instanceof ProcessNodeExecutionResultTaskAssignedCustomer assignment && assignment.getTaskLinkLabel() != null) {
            callToActions.addFirst(taskLink(context.processInstance, context.processInstanceTask, assignment.getTaskLinkLabel()));
        }
        var message = prepareCommunicationMessage(context, communicationRequest.message(), callToActions);

        final Map<String, Object> sendResult;
        try {
            // An earlier attempt to store this result may have delivered the message, but its failure was rolled back.
            if (context.result.getCommunicationFailure() != null) throw context.result.getCommunicationFailure();
            sendResult = recipientIdentity != null
                    ? communicationService.sendMessage(recipientIdentity, message)
                    : communicationService.sendMessageToEmail(communicationRequest.recipientEmailAddress(), message);
        } catch (CommunicationException e) {
            context.result.setCommunicationFailure(e);
            markCommunicationFailed(context);
            // Callers report the exception to Sentry, so only the history message names the recipient.
            if (recipientIdentity != null) {
                throw new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Beim Versand der Nachricht an eine Identität ist ein Fehler aufgetreten."
                ).setHistoryMessage(
                        "Beim Versand der Nachricht an die Identität %s ist ein Fehler aufgetreten.".formatted(
                                StringUtils.quote(ProcessHistoryLabels.nameOrId(recipientIdentity.identityId(), recipientIdentity.title()))
                        )
                );
            }
            throw new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Die Nachricht an eine E-Mail-Adresse konnte nicht versendet werden."
            ).setHistoryMessage(
                    "Die Nachricht an die E-Mail-Adresse %s konnte nicht versendet werden: %s".formatted(
                            StringUtils.quote(communicationRequest.recipientEmailAddress()),
                            e.getMessage()
                    )
            );
        }

        context.result.setRuntimeData(ExecutionSummaryMarkdown.withMetadata(
                ExecutionSummaryMarkdown.preserveMetadata(context.processInstanceTask.getRuntimeData(), context.result.getRuntimeData()),
                communicationReceipt(recipientIdentity)));

        var recipient = recipientIdentity;
        context.result.setSentCommunicationLog(() -> logCommunicationSent(context.logger, context.processInstance, recipient,
                communicationRequest.recipientEmailAddress(), message, sendResult));
        context.result.getSentCommunicationLog().run();

        if (communicationRequest.nodeDataOutputKey() == null) {
            return;
        }

        var nodeData = context.result.getNodeData() == null
                ? new LinkedHashMap<String, Object>()
                : new LinkedHashMap<>(context.result.getNodeData());
        nodeData.put(communicationRequest.nodeDataOutputKey(), sendResult);
        context.result.setNodeData(nodeData);
    }

    @Nonnull
    private CommunicationMessage prepareCommunicationMessage(@Nonnull HandlerContext<?, ?> context,
                                                             @Nonnull CommunicationMessage original,
                                                             @Nonnull List<CommunicationMessageCallToAction> callToActions)
            throws ProcessNodeExecutionException {
        return new CommunicationMessage.Builder()
                .subject(original.subject())
                .body(original.body())
                .markdownBody(original.markdownBody())
                .callToActions(callToActions)
                .timestamp(original.timestamp())
                .attachments(original.attachments())
                .sendingUser(context.triggeringUser)
                .sendingDepartment(resolveSendingDepartment(context, original.signatureDepartment()))
                .signatureDepartment(original.signatureDepartment())
                .referenceId(context.processInstance.getCaseNumber())
                .build();
    }

    @Nonnull
    private CommunicationMessageCallToAction taskLink(@Nonnull ProcessInstanceEntity instance,
                                                      @Nonnull ProcessInstanceTaskEntity task, @Nonnull String label) {
        var taskUrl = prosunaConfig.createUrl("/process/", instance.getAccessKey(), "tasks", task.getAccessKey());
        return new CommunicationMessageCallToAction(label, taskUrl);
    }

    @Nonnull
    private Map<String, Object> communicationReceipt(@Nullable IdentityData recipient) {
        var receipt = new LinkedHashMap<String, Object>();
        receipt.put(ExecutionSummaryMarkdown.SENT_AT, Instant.now());
        receipt.put(ExecutionSummaryMarkdown.DELIVERY_CHANNEL, communicationService.describeDeliveryChannel(recipient));
        return receipt;
    }

    /** Delivers the invitation for the current committed assignment under the instance lock. */
    @Nullable
    HandoffInvitationFailure deliverHandoffInvitation(@Nonnull ProcessNodeExecutionLogger executionLogger,
                                                       @Nonnull ProcessInstanceEntity instance,
                                                       @Nonnull ProcessInstanceTaskEntity task,
                                                       @Nonnull ProcessTaskHandoffInvitation invitation) {
        var identities = instance.getIdentities();
        var recipient = identities == null ? null : identities.get(invitation.recipientIdentityId());
        if (recipient == null) return HandoffInvitationFailure.RecipientMissing;

        // An explicitly selected signature department also serves as the sending department.
        var signatureDepartmentId = invitation.signatureDepartmentId();
        var signatureDepartment = signatureDepartmentId == null ? null
                : shadowedDepartmentService.retrieve(signatureDepartmentId).orElse(null);
        if (signatureDepartmentId != null && signatureDepartment == null) {
            return HandoffInvitationFailure.SignatureDepartmentMissing;
        }

        var sendingDepartment = departmentService.retrieve(invitation.sendingDepartmentId()).orElse(null);
        if (sendingDepartment == null) {
            return Objects.equals(signatureDepartmentId, invitation.sendingDepartmentId())
                    ? HandoffInvitationFailure.SignatureDepartmentMissing
                    : HandoffInvitationFailure.SendingDepartmentMissing;
        }

        var callToActions = new ArrayList<>(invitation.callToActions());
        callToActions.addFirst(taskLink(instance, task, invitation.taskLinkLabel()));
        try {
            var message = new CommunicationMessage.Builder()
                    .subject(invitation.subject())
                    .body(invitation.body())
                    .markdownBody(invitation.markdownBody())
                    .callToActions(callToActions)
                    .timestamp(invitation.timestamp())
                    .attachments(invitation.attachments().stream().<CommunicationMessageAttachment>map(
                            ProcessTaskHandoffInvitation.Attachment::toMessageAttachment).toList())
                    .sendingUser(invitation.sendingUserId() == null ? null : userService.retrieve(invitation.sendingUserId()).orElse(null))
                    .sendingDepartment(sendingDepartment)
                    .signatureDepartment(signatureDepartment)
                    .referenceId(invitation.referenceId())
                    .build();
            var result = communicationService.sendMessage(recipient, message);
            var nodeData = new LinkedHashMap<>(task.getNodeData());
            nodeData.put(invitation.nodeDataOutputKey(), result);
            task.setNodeData(nodeData);
            task.setRuntimeData(ExecutionSummaryMarkdown.withMetadata(task.getRuntimeData(), communicationReceipt(recipient)));
            processInstanceTaskRepository.save(task);
            logCommunicationSent(executionLogger, instance, recipient, null, message, result);
            return null;
        } catch (CommunicationException exception) {
            if (DatabaseFailureUtils.isTransient(exception)) {
                throw new IllegalStateException("The database was unavailable while sending the hand-off invitation", exception);
            }
            return HandoffInvitationFailure.DeliveryFailed;
        } catch (ResponseException exception) {
            throw new IllegalStateException("The sender of the hand-off invitation could not be loaded", exception);
        }
    }

    private void logCommunicationSent(@Nonnull ProcessNodeExecutionLogger executionLogger,
                                      @Nonnull ProcessInstanceEntity instance,
                                      @Nullable IdentityData recipientIdentity,
                                      @Nullable String recipientEmailAddress,
                                      @Nonnull CommunicationMessage message,
                                      @Nonnull Map<String, Object> sendResult) {
        var processInstanceDetails = new LinkedHashMap<String, Object>();
        processInstanceDetails.put("id", instance.getId());
        processInstanceDetails.put("caseNumber", instance.getCaseNumber());
        processInstanceDetails.put("processId", instance.getProcessId());
        processInstanceDetails.put("initialProcessVersion", instance.getInitialProcessVersion());

        var messageDetails = new LinkedHashMap<String, Object>();
        messageDetails.put("subject", message.subject());
        messageDetails.put("body", message.body());
        messageDetails.put("markdownBody", message.markdownBody());
        messageDetails.put("referenceId", message.referenceId());
        messageDetails.put("sendingUser", createSendingUserDetails(message.sendingUser()));
        messageDetails.put("sendingDepartment", createSendingDepartmentDetails(message.sendingDepartment()));
        messageDetails.put("signatureDepartment", createSignatureDepartmentDetails(message.signatureDepartment()));

        var eventDetails = new LinkedHashMap<String, Object>();
        eventDetails.put("processInstance", processInstanceDetails);
        if (recipientIdentity != null) {
            var recipientIdentityDetails = new LinkedHashMap<String, Object>();
            recipientIdentityDetails.put("identityId", recipientIdentity.identityId());
            recipientIdentityDetails.put("type", recipientIdentity.type());
            recipientIdentityDetails.put("providerKey", recipientIdentity.providerKey());
            recipientIdentityDetails.put("metadataIdentifier", recipientIdentity.metadataIdentifier());
            recipientIdentityDetails.put("emailAddress", recipientIdentity.emailAddress());
            recipientIdentityDetails.put("communicationProviderBindingId", recipientIdentity.communicationProviderBindingId());
            eventDetails.put("recipientIdentity", recipientIdentityDetails);
        } else {
            eventDetails.put("recipientEmailAddress", recipientEmailAddress);
        }
        eventDetails.put("message", messageDetails);
        eventDetails.put("sendResult", sendResult);

        if (recipientIdentity != null) {
            executionLogger.logf(
                    ProcessNodeExecutionLogLevel.Info,
                    false,
                    true,
                    true,
                    null,
                    null,
                    null,
                    "Nachricht versendet",
                    eventDetails,
                    "Die Nachricht mit dem Betreff %s wurde an die Identität %s versendet.",
                    StringUtils.quote(message.subject()),
                    StringUtils.quote(ProcessHistoryLabels.nameOrId(recipientIdentity.identityId(), recipientIdentity.title()))
            );
        } else {
            executionLogger.logf(
                    ProcessNodeExecutionLogLevel.Info,
                    false,
                    true,
                    true,
                    null,
                    null,
                    null,
                    "Nachricht versendet",
                    eventDetails,
                    "Die Nachricht mit dem Betreff %s wurde erfolgreich an die E-Mail-Adresse %s versendet.",
                    StringUtils.quote(message.subject()),
                    StringUtils.quote(recipientEmailAddress)
            );
        }
    }

    @Nonnull
    private DepartmentEntity resolveSendingDepartment(@Nonnull HandlerContext<?, ?> context,
                                                       @Nullable VDepartmentShadowedEntity signatureDepartment)
            throws ProcessNodeExecutionException {
        if (signatureDepartment != null) {
            var departmentId = signatureDepartment.getId();
            var department = departmentId == null
                    ? Optional.<DepartmentEntity>empty()
                    : departmentService.retrieve(departmentId);
            if (department.isEmpty()) {
                markCommunicationFailed(context);
                throw new ProcessNodeExecutionExceptionMissingValue(
                        "Die ausgewählte Organisationseinheit für die E-Mail-Signatur ist nicht vorhanden."
                );
            }
            return department.get();
        }

        final Optional<ProcessEntity> process;
        try {
            process = processService.retrieve(context.processInstance.getProcessId());
        } catch (ResponseException e) {
            markCommunicationFailed(context);
            throw new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Der Prozess %s des Vorgangs konnte nicht geladen werden.",
                    context.processInstance.getProcessId()
            );
        }

        if (process.isEmpty()) {
            markCommunicationFailed(context);
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Der Prozess %s des Vorgangs ist nicht vorhanden.",
                    context.processInstance.getProcessId()
            );
        }

        var departmentId = process.get().getDepartmentId();
        if (departmentId == null) {
            markCommunicationFailed(context);
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Für den Prozess %s ist keine Organisationseinheit hinterlegt.",
                    process.get().getId()
            );
        }
        var department = departmentService.retrieve(departmentId);
        if (department.isEmpty()) {
            markCommunicationFailed(context);
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Die Organisationseinheit %s des Prozesses ist nicht vorhanden.",
                    departmentId
            );
        }
        return department.get();
    }

    @Nullable
    private static Map<String, Object> createSendingUserDetails(@Nullable UserEntity user) {
        if (user == null) {
            return null;
        }
        var details = new LinkedHashMap<String, Object>();
        details.put("id", user.getId());
        details.put("name", user.getFullName());
        return details;
    }

    @Nullable
    private static Map<String, Object> createSendingDepartmentDetails(@Nullable DepartmentEntity department) {
        if (department == null) {
            return null;
        }
        var details = new LinkedHashMap<String, Object>();
        details.put("id", department.getId());
        details.put("name", department.getName());
        return details;
    }

    @Nullable
    private static Map<String, Object> createSignatureDepartmentDetails(
            @Nullable VDepartmentShadowedEntity department
    ) {
        if (department == null) {
            return null;
        }
        var details = new LinkedHashMap<String, Object>();
        details.put("id", department.getId());
        details.put("name", department.getName());
        return details;
    }

    private void markCommunicationFailed(@Nonnull HandlerContext<?, ?> context) {
        if (context.result instanceof ProcessNodeExecutionResultTaskAssignedCustomer assignment && assignment.isHandoff()) {
            return;
        }
        var task = context.processInstanceTask;
        task.setStatus(ProcessTaskStatus.Failed);
        task.setFinished(Instant.now());
        processInstanceTaskRepository.save(task);
    }

    private void handlePaymentRequested(@Nonnull HandlerContext<?, ProcessNodeExecutionResultPaymentRequested> context) throws ProcessNodeExecutionException {
        context.processInstanceTask.setStatus(ProcessTaskStatus.AwaitingPayment);
        assignAndSaveDataLayersAndStatusOverride(context, false);

        ensureInstanceRunning(context.processInstance);

        context.logger.logf(
                ProcessNodeExecutionLogLevel.Info,
                false,
                true,
                true,
                null,
                null,
                null,
                "Zahlung angefordert",
                Map.of("transactionKey", context.result.getTransactionKey()),
                "Die Zahlung mit der Request-ID %s wurde beim Zahlungsanbieter %s bereitgestellt. Die Aufgabe wartet auf die Zahlungsbestätigung.",
                StringUtils.quote(String.valueOf(context.processInstanceTask.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID))),
                StringUtils.quote(context.result.getPaymentProviderName())
        );

        if (hasPaymentEnded(context.result)) {
            workRequestService.enqueueResume(context.processInstance.getId(), context.processInstanceTask.getId());
        }
    }

    /**
     * An earlier attempt can be paid while the provider creates the new payment. Nobody has been asked to pay the new one
     * yet, so the task fails or returns to staff, and its next execution takes over the earlier payment. A confirmation
     * takes the same instance lock, so none can be missed between this check and the message.
     */
    private void requireNoPaidEarlierAttempt(@Nonnull HandlerContext<?, ProcessNodeExecutionResultPaymentRequested> context)
            throws ProcessNodeExecutionException {
        // Once the message may have arrived, nobody can claim that no one was asked to pay.
        if (context.result.getSentCommunicationLog() != null || context.result.getCommunicationFailure() != null
                || hasPaymentEnded(context.result)) return;
        var earlier = paymentAttempts.findPaidEarlierAttempt(context.processInstanceTask).orElse(null);
        if (earlier == null) return;
        throw new ProcessNodeExecutionExceptionUnknown(
                "Die Zahlung mit der Request-ID „%s“ aus einem früheren Versuch wurde inzwischen bestätigt. Deshalb wurde niemand zu einer neuen Zahlung aufgefordert. "
                        + "Führen Sie die Aufgabe erneut aus, um die frühere Zahlung zu übernehmen.",
                earlier.transaction().getPaymentRequest().getRequestId()
        ).setHistoryDetails(ProcessHistoryExecutionNotices.DETAILS);
    }

    /** The payment can already have ended while the task could not be resumed yet, or with the answer of the provider. */
    private boolean hasPaymentEnded(@Nonnull ProcessNodeExecutionResultPaymentRequested result) {
        return payments.findById(result.getTransactionKey())
                .filter(payment -> payment.getStatus() != XBezahldienstStatus.INITIAL)
                .isPresent();
    }

    /** Hands the task over to the call that {@link ProcessWorker#prepareStaffCall} runs after the commit. */
    private void handleExternalCall(@Nonnull HandlerContext<?, ProcessNodeExecutionResultExternalCall> context)
            throws ProcessNodeExecutionException {
        if (context.triggeringUser == null) {
            throw new ProcessNodeExecutionExceptionBrokenImplementation(
                    "Der Prozesselementanbieter %s darf einen externen Aufruf nur nach einer Aktion von Mitarbeitenden zurückgeben.",
                    StringUtils.quote(context.provider.getKey()));
        }
        context.processInstanceTask.setStatus(ProcessTaskStatus.Executing);
        applyDataLayersAndStatusOverride(context, false);
        // The task may have been started days ago, so without a heartbeat it would count as interrupted at once.
        processInstanceTaskRepository.saveAndFlush(context.processInstanceTask);
        processInstanceTaskRepository.renewExecutionHeartbeats(List.of(context.processInstanceTask.getId()), Instant.now());
    }

    @Nonnull
    static String unusableResultMessage(@Nonnull ProcessNodeEntity node, @Nonnull ProcessNodeDefinition<?> provider) {
        return ("Das Prozesselement %s hat kein verwertbares Ergebnis geliefert. "
                + "Bitte wenden Sie sich an den technischen Support.")
                .formatted(StringUtils.quote(node.resolveName(provider)));
    }

    @Nonnull
    private static String taskAssignmentFailureMessage(@Nonnull HandlerContext<?, ?> context) {
        return ("Die Aufgabe für das Prozesselement %s konnte nicht zugewiesen werden. "
                + "Bitte wenden Sie sich an den technischen Support.")
                .formatted(StringUtils.quote(context.currentNode.resolveName(context.provider)));
    }

    private <NodeConfig> void handleAssigned(@Nonnull HandlerContext<NodeConfig, ProcessNodeExecutionResultTaskAssigned> context) throws ProcessNodeExecutionException {
        String previousAssignedUserId = context.processInstanceTask.getAssignedUserId();
        context.result.selectAssignee(context.processInstance);
        var assignedUserId = context.result.getAssignedUserId();

        UserEntity assignedUser;
        try {
            assignedUser = userService
                    .retrieve(assignedUserId)
                    .orElse(null);
        } catch (ResponseException e) {
            throw new ProcessNodeExecutionExceptionInvalidAssignment(
                    e,
                    "Der Prozesselementanbieter %s hat für die Aufgabenzuweisung eine ungültige Konto-ID zurückgegeben.",
                    StringUtils.quote(context.provider.getKey())
            ).setHistoryMessage(taskAssignmentFailureMessage(context)).setHistoryDetails(Map.of(
                    "providerName", context.provider.getName(),
                    "assignedUserId", assignedUserId
            ));
        }

        if (assignedUser == null) {
            throw new ProcessNodeExecutionExceptionInvalidAssignment(
                    "Der Prozesselementanbieter %s hat für die Aufgabenzuweisung eine unbekannte Konto-ID zurückgegeben.",
                    StringUtils.quote(context.provider.getKey())
            ).setHistoryMessage(taskAssignmentFailureMessage(context)).setHistoryDetails(Map.of(
                    "providerName", context.provider.getName(),
                    "assignedUserId", assignedUserId
            ));
        }

        context.provider.getTaskAssignmentContext(context.configurationOfExecutingNode)
                .ifPresent(assignment -> TaskAssignmentSelection.capture(context.currentNode.getConfiguration(), assignment, context.result));
        applyDataLayersAndStatusOverride(context, false);
        try {
            assignmentService.saveRuntimeAssignment(context.processInstanceTask, context.result.getAssignedUserId());
        } catch (ResponseException exception) {
            throw new ProcessNodeExecutionExceptionInvalidAssignment(exception,
                    "Die ausgewählte Person hat nicht die erforderlichen Berechtigungen für diese Aufgabe. Bitte wählen Sie eine andere berechtigte Person aus.");
        }

        // Assignment notifications must already contain the new deadline.
        updateTaskDeadline(context);

        boolean unchanged = Objects.equals(previousAssignedUserId, assignedUser.getId());
        UserEntity previousAssignedUser = null;
        if (previousAssignedUserId != null && !unchanged) {
            boolean lookupFailed = false;
            try {
                previousAssignedUser = userService.retrieve(previousAssignedUserId).orElse(null);
            } catch (ResponseException e) {
                lookupFailed = true;
                context.logger.logException(new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Die bisherige Aufgabenzuweisung an die Person mit der ID %s konnte nicht aufgelöst werden.",
                        StringUtils.quote(previousAssignedUserId)
                ));
            }
            if (previousAssignedUser == null && !lookupFailed) {
                context.logger.logf(
                        ProcessNodeExecutionLogLevel.Warn,
                        true,
                        true,
                        "Bisherige Aufgabenzuweisung nicht auflösbar",
                        "Die bisher zugewiesene Person mit der ID %s konnte nicht per E-Mail informiert werden.",
                        StringUtils.quote(previousAssignedUserId)
                );
            }
        }

        String assignedUserLabel = ProcessHistoryLabels.quotedUser(assignedUser);
        String logMessageTitle;
        String logMessageDetails;
        if (unchanged) {
            logMessageTitle = "Zuweisung zur Aufgabe unverändert";
            logMessageDetails = "Die Aufgabe ist weiterhin %s zugewiesen.".formatted(assignedUserLabel);
        } else if (previousAssignedUserId == null) {
            logMessageTitle = TASK_ASSIGNED_TITLE;
            logMessageDetails = "Die Aufgabe wurde %s zugewiesen.".formatted(assignedUserLabel);
        } else {
            logMessageTitle = TASK_REASSIGNED_TITLE;
            String previousUserLabel = previousAssignedUser != null
                    ? ProcessHistoryLabels.quotedUser(previousAssignedUser)
                    : "der Person mit der ID " + StringUtils.quote(previousAssignedUserId);
            logMessageDetails = "Die Aufgabe wurde von %s auf %s neu zugewiesen."
                    .formatted(previousUserLabel, assignedUserLabel);
        }
        logMessageDetails += context.triggeringUser != null
                ? " Die Zuweisung erfolgte durch %s.".formatted(ProcessHistoryLabels.quotedUser(context.triggeringUser))
                : " Die Zuweisung erfolgte automatisch.";
        context.logger.logf(
                ProcessNodeExecutionLogLevel.Info,
                context.triggeringUser == null,
                true,
                true,
                assignedUser.getId(),
                null,
                null,
                logMessageTitle,
                Map.of(),
                "%s",
                logMessageDetails
        );

        ensureInstanceRunning(context.processInstance);

        if (unchanged) {
            return;
        }

        var previousUser = previousAssignedUser;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            sendAssignmentMails(context, assignedUser, previousUser, previousAssignedUserId != null, null);
            return;
        }
        var assignmentEventId = context.logger.latestEventId();
        // The assignment can still roll back and may then be stored again, but a mail cannot be taken back. No mail is sent
        // if only the acknowledgement of the commit is lost, because the assignment then counts as stored. This thread
        // keeps its connection until the synchronization has ended, so another one waits for the mail server.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                assignmentMails.execute(() -> sendAssignmentMails(context, assignedUser, previousUser, previousAssignedUserId != null, assignmentEventId));
            }
        });
    }

    private void sendAssignmentMails(@Nonnull HandlerContext<?, ?> context, @Nonnull UserEntity assignedUser,
                                     @Nullable UserEntity previousAssignedUser, boolean isReassignment,
                                     @Nullable Long assignmentEventId) {
        var handledUserIds = new HashSet<String>();
        // Staff can change the deadline while a mail that names it is prepared. Everybody left then gets the new one.
        var deadlineChanged = new AtomicBoolean(true);
        while (deadlineChanged.getAndSet(false)) {
            var task = processInstanceTaskRepository.findById(context.processInstanceTask.getId()).orElse(context.processInstanceTask);
            // The mail service skips the triggering user but still notifies their deputies, so always call it.
            try (var ignored = sendOnlyIf(context, current -> {
                if (current.getStatus().isTerminal() || !assignedUser.getId().equals(current.getAssignedUserId())
                        || assignmentChanges(context, assignmentEventId).anyMatch(change -> TASK_ASSIGNMENT_REMOVED_TITLE.equals(change.getTitle())
                        || change.getConcernedUserId() != null && !assignedUser.getId().equals(change.getConcernedUserId()))) {
                    return false;
                }
                deadlineChanged.set(!Objects.equals(task.getDeadline(), current.getDeadline()));
                return !deadlineChanged.get();
            })) {
                processTaskMailService.sendAssigned(
                        context.triggeringUser,
                        assignedUser,
                        context.processInstance,
                        task,
                        context.currentNode,
                        context.provider,
                        isReassignment,
                        handledUserIds
                );
            } catch (ExternalRequestGuard.RefusedException e) {
                logger.debug("The assignment of the task {} to the user {} or its deadline has changed, so the e-mail was not sent.", task.getId(), assignedUser.getId());
            } catch (Exception e) {
                context.logger.logNotificationFailure(new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Die E-Mail-Benachrichtigung für eine zugewiesene Aufgabe konnte nicht versendet werden."
                ).setHistoryMessage(
                        "Die E-Mail-Benachrichtigung für die zugewiesene Aufgabe an %s konnte nicht versendet werden."
                                .formatted(ProcessHistoryLabels.quotedUser(assignedUser))
                ));
            }
        }

        if (previousAssignedUser != null) {
            try (var ignored = sendOnlyIf(context, task -> !previousAssignedUser.getId().equals(task.getAssignedUserId())
                    && assignmentChanges(context, assignmentEventId).noneMatch(change -> previousAssignedUser.getId().equals(change.getConcernedUserId())))) {
                processTaskMailService.sendUnassigned(
                        context.triggeringUser,
                        previousAssignedUser,
                        context.processInstance,
                        context.processInstanceTask,
                        context.currentNode,
                        context.provider
                );
            } catch (ExternalRequestGuard.RefusedException e) {
                logger.debug("The task {} was assigned to the user {} again, so no e-mail was sent.", context.processInstanceTask.getId(), previousAssignedUser.getId());
            } catch (Exception e) {
                context.logger.logNotificationFailure(new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Die E-Mail-Benachrichtigung über das Ende einer Aufgabenzuweisung konnte nicht versendet werden."
                ).setHistoryMessage(
                        "Die E-Mail-Benachrichtigung über das Ende der Aufgabenzuweisung an %s konnte nicht versendet werden."
                                .formatted(ProcessHistoryLabels.quotedUser(previousAssignedUser))
                ));
            }
        }
    }

    /**
     * The changes after the assignment that a notice describes. The current assignee alone does not show them: staff can
     * reassign the task and then undo that, and both changes have their own notices.
     */
    @Nonnull
    private static Stream<ProcessInstanceEventEntity> assignmentChanges(@Nonnull HandlerContext<?, ?> context, @Nullable Long assignmentEventId) {
        return context.logger.eventsAfter(assignmentEventId, TASK_ASSIGNMENT_TITLES).stream();
    }

    /**
     * Preparing a mail can take a while, and staff can reassign the task meanwhile. Their notices are sent under the
     * lock on the instance, so an outdated mail would arrive after them. It is therefore checked again under this lock,
     * directly before it is handed over.
     */
    @Nonnull
    private ExternalRequestGuard.Scope sendOnlyIf(@Nonnull HandlerContext<?, ?> context, @Nonnull Predicate<ProcessInstanceTaskEntity> stillApplies) {
        return ExternalRequestGuard.startWith(request -> {
            try {
                return Boolean.TRUE.equals(execution.inInstance(context.processInstance.getId(), () -> {
                    if (processInstanceTaskRepository.findById(context.processInstanceTask.getId()).filter(stillApplies).isEmpty()) return false;
                    request.run();
                    return true;
                }));
            } catch (ResponseException e) {
                // The instance was deleted meanwhile.
                return false;
            }
        });
    }

    private static boolean isSameUser(@Nullable UserEntity user1, @Nullable UserEntity user2) {
        if (user1 == null && user2 == null) {
            return true;
        }

        if (user1 == null || user2 == null) {
            return false;
        }

        return Objects.equals(user1.getId(), user2.getId());
    }

    private void handleAssignedInstance(HandlerContext<?, ProcessNodeExecutionResultInstanceAssigned> context) throws ProcessNodeExecutionException {
        var viaPort = context.result.getViaPort();
        if (viaPort != null) {
            requireCompletionPath(context, viaPort);
            var processData = context.result.getProcessData() != null
                    ? context.result.getProcessData()
                    : context.previousTask != null
                    ? context.previousTask.getProcessData()
                    : context.processInstance.getInitialPayload();
            applyOutputMappings(context.provider, context.currentNode.getOutputMappings(),
                    context.result.getNodeData() != null ? context.result.getNodeData() : Map.of(), processData);
        }

        var selectedUserId = context.result.getAssignedUserId();
        if (selectedUserId != null) {
            try {
                if (context.result.isDirectMembershipRequired()) {
                    assignmentService.requireManualInstanceAssignee(context.processInstance.getId(), selectedUserId);
                } else {
                    assignmentService.requireRuntimeInstanceAssignee(context.processInstance.getId(), selectedUserId);
                }
            } catch (ResponseException e) {
                throw new ProcessNodeExecutionExceptionInvalidAssignment(e,
                        "Die ausgewählte Person kann diesem Vorgang nicht zugewiesen werden.");
            }
        }

        var assignmentFailureMessage = ("Die Zuweisung des Vorgangs konnte im Prozesselement %s nicht verarbeitet werden. "
                + "Bitte wenden Sie sich an den technischen Support.")
                .formatted(StringUtils.quote(context.currentNode.resolveName(context.provider)));
        var previousAssignedUser = requireOptionalUser(context, context.processInstance.getAssignedUserId(), assignmentFailureMessage);
        var newlyAssignedUser = requireOptionalUser(context, selectedUserId, assignmentFailureMessage);
        var triggeringUser = Optional.ofNullable(context.triggeringUser);
        var assignmentSnapshot = new LinkedHashMap<String, Object>();
        previousAssignedUser.ifPresent(user -> {
            assignmentSnapshot.put(ExecutionSummaryMarkdown.PREVIOUS_ASSIGNED_USER_ID, user.getId());
            assignmentSnapshot.put(ExecutionSummaryMarkdown.PREVIOUS_ASSIGNED_USER_NAME, user.getFullName());
        });
        newlyAssignedUser.ifPresent(user -> assignmentSnapshot.put(ExecutionSummaryMarkdown.ASSIGNED_USER_NAME, user.getFullName()));
        context.result.setRuntimeData(ExecutionSummaryMarkdown.withMetadata(context.result.getRuntimeData(), assignmentSnapshot));

        context
                .processInstance
                .setAssignedUserId(
                        newlyAssignedUser
                                .map(UserEntity::getId)
                                .orElse(null)
                );
        if (viaPort == null) {
            assignAndSaveDataLayersAndStatusOverride(context, false);
        }
        if (context.processInstance.getStatus() != ProcessInstanceStatus.Running) {
            context.processInstance.setStatus(ProcessInstanceStatus.Running);
        }
        processInstanceRepository.save(context.processInstance);


        String logMessageTitle;
        StringBuilder logMessageDetailsBuilder = new StringBuilder();
        boolean sendAssignedEmail = false;
        boolean sendUnassignedEmail = false;

        // Determine the log message based on the previous and newly assigned users
        if (previousAssignedUser.isEmpty()) {

            // Determine the log message based on the newly assigned user
            if (newlyAssignedUser.isEmpty()) {
                logMessageTitle = "Zuweisung zu Vorgang unverändert";
                logMessageDetailsBuilder
                        .append("Dem Vorgang ist weiterhin keine Person zugewiesen.");
            } else {
                logMessageTitle = "Vorgang zugewiesen";
                logMessageDetailsBuilder
                        .append(String.format(
                                "Der Vorgang wurde %s zugewiesen.",
                                ProcessHistoryLabels.quotedUser(newlyAssignedUser.get())
                        ));
                sendAssignedEmail = true;
            }
        } else {

            // Determine the log message based on the newly assigned user
            if (newlyAssignedUser.isEmpty()) {
                logMessageTitle = "Zuweisung zu Vorgang entfernt";
                logMessageDetailsBuilder
                        .append(String.format(
                                "Die Zuweisung des Vorgangs an %s wurde aufgehoben.",
                                ProcessHistoryLabels.quotedUser(previousAssignedUser.get())
                        ));
                sendUnassignedEmail = true;
            } else {
                if (isSameUser(previousAssignedUser.get(), newlyAssignedUser.get())) {
                    logMessageTitle = "Zuweisung zu Vorgang unverändert";
                    logMessageDetailsBuilder
                            .append(String.format(
                                    "Der Vorgang bleibt %s zugewiesen.",
                                    ProcessHistoryLabels.quotedUser(newlyAssignedUser.get())
                            ));
                } else {
                    logMessageTitle = "Vorgang neu zugewiesen";
                    logMessageDetailsBuilder
                            .append(String.format(
                                    "Die zuständige Person des Vorgangs wurde von %s auf %s geändert.",
                                    ProcessHistoryLabels.quotedUser(previousAssignedUser.get()),
                                    ProcessHistoryLabels.quotedUser(newlyAssignedUser.get())
                            ));
                    sendAssignedEmail = true;
                    sendUnassignedEmail = true;
                }
            }
        }

        if (triggeringUser.isEmpty()) {
            logMessageDetailsBuilder
                    .append(" Die Aktion wurde automatisch ausgeführt.");
        } else {
            logMessageDetailsBuilder
                    .append(String.format(
                            " Die Aktion wurde durch %s ausgeführt.",
                            ProcessHistoryLabels.quotedUser(triggeringUser.get())
                    ));
        }

        context.logger.logf(
                ProcessNodeExecutionLogLevel.Info,
                false,
                true,
                logMessageTitle,
                logMessageDetailsBuilder.toString()
        );

        if (viaPort != null) {
            var completionResult = new ProcessNodeExecutionResultTaskCompleted(viaPort);
            completionResult.setRuntimeData(context.result.getRuntimeData());
            completionResult.setNodeData(context.result.getNodeData());
            completionResult.setProcessData(context.result.getProcessData());
            handleTaskComplete(context.withResult(completionResult));
        }


        if (sendAssignedEmail) {
            try {
                processInstanceMailService.sendAssigned(
                        triggeringUser.orElse(null),
                        newlyAssignedUser.get(),
                        context.processInstance,
                        previousAssignedUser.isPresent()
                );
            } catch (Exception e) {
                context.logger.logNotificationFailure(new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Die E-Mail-Benachrichtigung über einen zugewiesenen Vorgang konnte nicht versendet werden."
                ).setHistoryMessage(
                        "Die E-Mail-Benachrichtigung über den zugewiesenen Vorgang an %s konnte nicht versendet werden."
                                .formatted(ProcessHistoryLabels.quotedUser(newlyAssignedUser.get()))
                ));
            }
        }

        if (sendUnassignedEmail) {
            try {
                processInstanceMailService.sendUnassigned(
                        triggeringUser.orElse(null),
                        previousAssignedUser.get(),
                        context.processInstance,
                        newlyAssignedUser.isPresent()
                );
            } catch (Exception e) {
                context.logger.logNotificationFailure(new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Die E-Mail-Benachrichtigung über das Ende einer Vorgangszuweisung konnte nicht versendet werden."
                ).setHistoryMessage(
                        "Die E-Mail-Benachrichtigung über das Ende der Vorgangszuweisung an %s konnte nicht versendet werden."
                                .formatted(ProcessHistoryLabels.quotedUser(previousAssignedUser.get()))
                ));
            }
        }
    }

    @Nonnull
    private Optional<UserEntity> requireOptionalUser(@Nonnull HandlerContext<?, ?> context,
                                                     @Nullable String userId,
                                                     @Nonnull String assignmentFailureMessage) throws ProcessNodeExecutionExceptionInvalidAssignment {
        Optional<UserEntity> user = Optional.empty();
        if (userId != null) {
            try {
                user = userService.retrieve(userId);
            } catch (ResponseException e) {
                var exception = new ProcessNodeExecutionExceptionInvalidAssignment(
                        e,
                        "Ein Konto für die Zuweisung beim Prozesselementanbieter %s konnte nicht geladen werden.",
                        StringUtils.quote(context.provider.getKey())
                );
                exception.setHistoryMessage(assignmentFailureMessage)
                        .setHistoryDetails(Map.of("providerName", context.provider.getName(), "userId", userId));
                throw exception;
            }
        }
        return user;
    }

    private void handleAssignedCustomer(@Nonnull HandlerContext<?, ProcessNodeExecutionResultTaskAssignedCustomer> context) throws ProcessNodeExecutionException {
        var identityId = context.result.getIdentityId();
        var communicationRequest = context.result.getCommunicationRequest();
        var task = context.processInstanceTask;
        var previousIdentityId = task.getAssignedCustomerIdentityId();
        var awaitingCustomer = task.getStatus() == ProcessTaskStatus.AwaitingCustomer;

        if (context.result.isHandoff()) {
            if (!awaitingCustomer || identityId == null || Objects.equals(identityId, previousIdentityId)) {
                throw new ProcessNodeExecutionExceptionInvalidAssignment(
                        "Für die Weitergabe muss eine offene Aufgabe für Beteiligte einer anderen Identität zugewiesen werden."
                );
            }
        } else if (awaitingCustomer) {
            throw new ProcessNodeExecutionExceptionInvalidAssignment(
                    "Eine bereits zugewiesene Aufgabe für Beteiligte benötigt bei erneuter Zuweisung einen neuen Aufgabenlink."
            );
        }
        if (context.result.getTaskLinkLabel() != null
                && (communicationRequest == null || !Objects.equals(identityId, communicationRequest.recipientIdentityId()))) {
            throw new ProcessNodeExecutionExceptionInvalidAssignment(
                    "Die Einladung mit dem Aufgabenlink muss an die zugewiesene Identität versendet werden."
            );
        }

        if (identityId == null) {
            if (communicationRequest == null || communicationRequest.recipientEmailAddress() == null) {
                throw new ProcessNodeExecutionExceptionInvalidAssignment(
                        "Eine Aufgabe für Beteiligte ohne Identität benötigt eine Einladung per E-Mail."
                );
            }

            handleCommunicationRequest(context);
            context.processInstanceTask.setAssignedCustomerIdentityId(null);
            context.processInstanceTask.setStatus(ProcessTaskStatus.AwaitingCustomer);
            assignAndSaveDataLayersAndStatusOverride(context, false);
            context.logger.logf(
                    ProcessNodeExecutionLogLevel.Info,
                    true,
                    true,
                    true,
                    null,
                    null,
                    null,
                    "Aufgabe per E-Mail zugewiesen",
                    Map.of(),
                    "Zur Bearbeitung der Aufgabe %s wurde eine Einladung an %s versendet.",
                    StringUtils.quote(context.currentNode.resolveName(context.provider)),
                    StringUtils.quote(communicationRequest.recipientEmailAddress())
            );
            return;
        }

        var processIdentities = context.processInstance.getIdentities();
        var assignedCustomer = processIdentities == null ? null : processIdentities.get(identityId);
        if (assignedCustomer == null) {
            throw new ProcessNodeExecutionExceptionInvalidAssignment(
                    "Der Prozesselementanbieter %s hat für die Aufgabenzuweisung eine ungültige Identitäts-ID zurückgegeben.",
                    StringUtils.quote(context.provider.getKey())
            ).setHistoryMessage(taskAssignmentFailureMessage(context)).setHistoryDetails(Map.of(
                    "providerName", context.provider.getName(),
                    "assignedIdentityId", identityId
            ));
        }

        ProcessTaskHandoffInvitation invitation = null;
        if (context.result.isHandoff()) {
            // Upload references are scoped to the task, so changing only the recipient cannot isolate its uploads.
            if (processInstanceAttachmentService.hasAttachmentsOfTask(task.getId())) {
                throw new ProcessNodeExecutionExceptionInvalidAssignment(
                        "Für die Weitergabe einer Aufgabe mit eigenen Anlagen ist eine neue Aufgabe erforderlich."
                );
            }
            var newAccessKey = RandomUtils.generateRandomString(ProcessInstanceTaskEntity.ACCESS_KEY_LENGTH);
            var request = Objects.requireNonNull(communicationRequest);
            var message = prepareCommunicationMessage(context, request.message(), request.message().callToActions());
            try {
                invitation = ProcessTaskHandoffInvitation.of(identityId, newAccessKey,
                        Objects.requireNonNull(context.result.getTaskLinkLabel()), request.nodeDataOutputKey(), message);
            } catch (IOException exception) {
                throw new ProcessNodeExecutionExceptionIO(exception, "Die Dateien der Einladung konnten nicht gelesen werden.");
            }
            task.setAccessKey(newAccessKey);
        } else {
            handleCommunicationRequest(context);
        }
        context.processInstanceTask.setAssignedCustomerIdentityId(assignedCustomer.identityId());
        context.processInstanceTask.setStatus(ProcessTaskStatus.AwaitingCustomer);

        assignAndSaveDataLayersAndStatusOverride(context, false);

        if (invitation != null) {
            workRequestService.enqueueHandoffInvitation(context.processInstance.getId(), task.getId(), invitation);
            var details = new LinkedHashMap<String, Object>();
            details.put("previousIdentityId", previousIdentityId);
            details.put("assignedIdentityId", assignedCustomer.identityId());
            context.logger.logf(ProcessNodeExecutionLogLevel.Info, false, true, true, null,
                    assignedCustomer.identityId(), assignedCustomer.title(), "Aufgabe weitergegeben", details,
                    "Die Aufgabe wurde an die Identität %s weitergegeben.",
                    StringUtils.quote(ProcessHistoryLabels.nameOrId(assignedCustomer.identityId(), assignedCustomer.title())));
        } else if (context.triggeringUser != null) {
            var message = context.result.getTaskLinkLabel() != null
                    ? "%s hat den Versand der Einladung ausgelöst. Prosuna hat die Aufgabe der Identität %s zugewiesen."
                    : "Die Aufgabe wurde durch %s der Identität %s zugewiesen.";
            context.logger.logf(
                    ProcessNodeExecutionLogLevel.Info,
                    false,
                    true,
                    true,
                    null,
                    null,
                    null,
                    "Aufgabe neu zugewiesen",
                    Map.of(),
                    message,
                    ProcessHistoryLabels.quotedUser(context.triggeringUser),
                    StringUtils.quote(ProcessHistoryLabels.nameOrId(assignedCustomer.identityId(), assignedCustomer.title()))
            );
        } else {
            context.logger.logf(
                    ProcessNodeExecutionLogLevel.Info,
                    true,
                    true,
                    true,
                    null,
                    null,
                    null,
                    "Aufgabe " + StringUtils.quote(context.currentNode.resolveName(context.provider)) + " automatisch zugewiesen",
                    Map.of(),
                    "Die Aufgabe wurde automatisch der Identität %s zugewiesen.",
                    StringUtils.quote(ProcessHistoryLabels.nameOrId(assignedCustomer.identityId(), assignedCustomer.title()))
            );
        }
    }

    private void handleTaskUpdated(@Nonnull HandlerContext<?, ProcessNodeExecutionResultTaskUpdated> context) throws ProcessNodeExecutionException {
        var status = context.processInstanceTask.getStatus();
        if (context.triggeringUser != null || status == ProcessTaskStatus.InProgress) {
            context.processInstanceTask.setStatus(ProcessTaskStatus.InProgress);
        } else if (status != ProcessTaskStatus.AwaitingStaff
                && status != ProcessTaskStatus.AwaitingCustomer
                && status != ProcessTaskStatus.AwaitingPayment) {
            context.processInstanceTask.setStatus(ProcessTaskStatus.Running);
        }
        context.processInstanceTask.setUpdated(Instant.now());
        assignAndSaveDataLayersAndStatusOverride(context, true);

        if (context.triggeringUser != null && context.processInstance.getStatus() != ProcessInstanceStatus.Running) {
            context.processInstance.setStatus(ProcessInstanceStatus.Running);
            processInstanceRepository.save(context.processInstance);
        } else {
            ensureInstanceRunning(context.processInstance);
        }

        if (context.triggeringUser != null) {
            context.logger.logf(
                    ProcessNodeExecutionLogLevel.Debug,
                    true,
                    false,
                    "Eingaben für " + StringUtils.quote(context.currentNode.resolveName(context.provider)) + " gespeichert",
                    "Für die Aufgabe %s wurden durch die Mitarbeiter:in %s Eingaben abgespeichert.",
                    StringUtils.quote(context.currentNode.resolveName(context.provider)),
                    ProcessHistoryLabels.quotedUser(context.triggeringUser)
            );
        } else {
            context.logger.logf(
                    ProcessNodeExecutionLogLevel.Debug,
                    true,
                    false,
                    "Eingaben für " + StringUtils.quote(context.currentNode.resolveName(context.provider)) + " gespeichert",
                    "Für die Aufgabe %s wurden durch die zugewiesene Mitarbeiter:in Eingaben abgespeichert.",
                    StringUtils.quote(context.currentNode.resolveName(context.provider))
            );
        }
    }

    /** Deletes the files that were removed from the upload fields of the task before it completed. */
    private void deleteRemovedUploads(@Nonnull HandlerContext<?, ?> context) {
        processInstanceAttachmentService.deleteRemovedUploadsOfTask(
                context.processInstanceTask,
                context.triggeringUser != null ? context.triggeringUser.getId() : null
        );
    }

    private void handleTaskComplete(@Nonnull HandlerContext<?, ProcessNodeExecutionResultTaskCompleted> context) throws ProcessNodeExecutionException {
        var completionPath = requireCompletionPath(context, context.result.getViaPort());
        var port = completionPath.port();
        var outEdge = completionPath.edge();

        context.processInstanceTask.setStatus(ProcessTaskStatus.Completed);
        context.processInstanceTask.setFinished(Instant.now());
        applyDataLayersAndStatusOverride(context, true);
        deleteRemovedUploads(context);

        applyAdditionalIdentities(context.processInstance, context.additionalIdentities);
        var fileNumber = context.result.getAssignedFileNumber();
        var addFileNumber = fileNumber != null && !context.processInstance.getAssignedFileNumbers().contains(fileNumber);
        if (addFileNumber) {
            var fileNumbers = new ArrayList<>(context.processInstance.getAssignedFileNumbers());
            fileNumbers.add(fileNumber);
            context.processInstance.setAssignedFileNumbers(fileNumbers);
        }
        var updateInstance = addFileNumber
                || !context.additionalIdentities.isEmpty()
                || context.processInstance.getStatus() != ProcessInstanceStatus.Running;
        context.processInstance.setStatus(ProcessInstanceStatus.Running);
        generateAndSaveExecutionSummary(context, context.result.getViaPort());
        if (updateInstance) {
            processInstanceRepository.save(context.processInstance);
        } else {
            ensureInstanceRunning(context.processInstance);
        }

        var nextNode = processNodeRepository
                .findById(outEdge.getToNodeId())
                .map(node -> processNodeDefinitionService
                        .getProcessNodeDefinition(node)
                        .map(node::resolveName)
                        .orElse("UNKNOWN"))
                .orElse("UNKNOWN");

        if (context.triggeringUser != null) {
            context.logger.logf(
                    ProcessNodeExecutionLogLevel.Info,
                    true,
                    true,
                    "Aufgabe " + StringUtils.quote(context.currentNode.resolveName(context.provider)) + " abgeschlossen",
                    """
                            Die Aufgabe für das Prozesselement %s wurde durch die Mitarbeiter:in %s abgeschlossen.
                            Für die ausgehende Verbindung wird der Ausgangsport %s verwendet.
                            Das nächste Prozesselement ist %s.
                            """,
                    StringUtils.quote(context.currentNode.resolveName(context.provider)),
                    ProcessHistoryLabels.quotedUser(context.triggeringUser),
                    StringUtils.quote(port.label()),
                    StringUtils.quote(nextNode)
            );
        } else {
            context.logger.logf(
                    ProcessNodeExecutionLogLevel.Info,
                    true,
                    true,
                    "Aufgabe " + StringUtils.quote(context.currentNode.resolveName(context.provider)) + " abgeschlossen",
                    """
                            Die Aufgabe für das Prozesselement %s wurde abgeschlossen.
                            Für die ausgehende Verbindung wird der Ausgangsport %s verwendet.
                            Das nächste Prozesselement ist %s.
                            """,
                    StringUtils.quote(context.currentNode.resolveName(context.provider)),
                    StringUtils.quote(port.label()),
                    StringUtils.quote(nextNode)
            );
        }

        workRequestService.enqueueTransition(
                context.processInstance.getId(),
                context.processInstanceTask.getId(),
                context.result.getViaPort(),
                outEdge.getToNodeId()
        );
    }

    private <C> CompletionPath requireCompletionPath(@Nonnull HandlerContext<C, ?> context,
                                                    @Nonnull String viaPort) throws ProcessNodeExecutionExceptionBrokenImplementation {
        var provider = context.provider;
        var currentNode = context.currentNode;
        var task = context.processInstanceTask;
        var resolution = processNodeService.resolvePorts(currentNode, provider, context.configurationOfExecutingNode);
        if (!resolution.problems().isEmpty()) {
            throw portResolutionError(currentNode, provider, resolution.problems());
        }
        var port = resolution.ports().stream()
                .filter(candidate -> candidate.key().equals(viaPort))
                .findFirst()
                .orElseThrow(() -> completionPathError(
                        provider, viaPort,
                        "Der Prozesselementanbieter %s stellt den gewählten Ausgangsport nicht bereit.",
                        ("Für das Prozesselement %s stellt der Anbieter %s keinen Ausgangsport mit dem Schlüssel %s bereit. "
                                + "Bitte wenden Sie sich an den technischen Support.")
                                .formatted(StringUtils.quote(currentNode.resolveName(provider)),
                                        StringUtils.quote(provider.getName()), StringUtils.quote(viaPort))));

        if (port.deadlineKey() != null
                && (task.getDeadline() == null || !port.deadlineKey().equals(task.getDeadlineKey()))) {
            throw completionPathError(provider, viaPort,
                    "Der gewählte Ausgangsport des Prozesselementanbieters %s gehört nicht zur aktiven Frist.",
                    "Der Ausgangsport %s des Prozesselements %s gehört nicht zur aktiven Frist dieser Aufgabe."
                            .formatted(StringUtils.quote(port.label()), StringUtils.quote(currentNode.resolveName(provider))));
        }
        var edge = processDefinitionEdgeRepository.findByFromNodeIdAndViaPort(currentNode.getId(), viaPort)
                .orElseThrow(() -> completionPathError(
                        provider, viaPort,
                        "Für den gewählten Ausgangsport des Prozesselementanbieters %s fehlt eine Verbindung.",
                        ("Für den Ausgangsport %s des Prozesselements %s fehlt eine Verbindung. "
                                + "Bitte prüfen Sie den Aufbau Ihrer Prozessdefinition.")
                                .formatted(StringUtils.quote(port.label()), StringUtils.quote(currentNode.resolveName(provider)))));
        return new CompletionPath(port, edge);
    }

    private static ProcessNodeExecutionExceptionBrokenImplementation completionPathError(
            @Nonnull ProcessNodeDefinition<?> provider,
            @Nullable String portKey,
            @Nonnull String message,
            @Nonnull String historyMessage) {
        var error = new ProcessNodeExecutionExceptionBrokenImplementation(message, StringUtils.quote(provider.getKey()));
        error.setHistoryMessage(historyMessage);
        if (portKey != null) {
            error.setHistoryDetails(Map.of("portKey", portKey));
        }
        return error;
    }

    private static ProcessNodeExecutionExceptionBrokenImplementation portResolutionError(
            @Nonnull ProcessNodeEntity node, @Nonnull ProcessNodeDefinition<?> provider, @Nonnull List<String> problems) {
        var error = new ProcessNodeExecutionExceptionBrokenImplementation(
                "Die Ausgangsports und Fristen des Prozesselementanbieters %s konnten nicht ermittelt werden.",
                StringUtils.quote(provider.getKey()));
        error.setHistoryMessage("Der Vorgang kann am Prozesselement %s nicht fortgesetzt werden. %s"
                .formatted(StringUtils.quote(node.resolveName(provider)), String.join(" ", problems)))
                .setHistoryDetails(Map.of("problems", problems));
        return error;
    }

    private record CompletionPath(ProcessNodePort port, ProcessEdgeEntity edge) {
    }

    private void handleInstanceComplete(@Nonnull HandlerContext<?, ProcessNodeExecutionResultInstanceCompleted> context) throws ProcessNodeExecutionException {
        var completionTime = Instant.now();
        var keepUntil = resolveRetentionDate(context, completionTime);

        context.processInstanceTask.setStatus(ProcessTaskStatus.Completed);
        context.processInstanceTask.setFinished(completionTime);
        applyDataLayersAndStatusOverride(context, true);
        deleteRemovedUploads(context);

        applyAdditionalIdentities(context.processInstance, context.additionalIdentities);
        context.processInstance.setStatus(ProcessInstanceStatus.Completed);
        context.processInstance.setFinished(completionTime);
        context.processInstance.setKeepUntil(keepUntil);
        generateAndSaveExecutionSummary(context, null);
        processInstanceRepository.save(context.processInstance);

        context.logger.logf(
                ProcessNodeExecutionLogLevel.Info,
                true,
                true,
                "Vorgang abgeschlossen",
                "Der Vorgang wurde abgeschlossen. Abschließendes Prozesselement: %s.",
                StringUtils.quote(context.currentNode.resolveName(context.provider))
        );
    }

    private <NodeConfig> void generateAndSaveExecutionSummary(@Nonnull HandlerContext<NodeConfig, ?> context,
                                                              @Nullable String viaPort) {
        String summary = null;
        try {
            summary = context.provider.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                    context.configurationOfExecutingNode,
                    context.currentNode,
                    context.processInstance,
                    context.processInstanceTask,
                    context.previousTask,
                    context.triggeringUser,
                    representedUser(context.triggeringUser, context.processInstanceTask.getAssignedUserId()),
                    viaPort
            ));
        } catch (Exception exception) {
            // A presentation failure must not retry a node that has already performed its execution side effects.
            logger.warn("Could not generate execution summary for task {} (node definition {}).",
                    context.processInstanceTask.getId(), context.currentNode.getProcessNodeDefinitionKey(), exception);
        }
        context.processInstanceTask.setExecutionSummaryMarkdown(summary == null || summary.isBlank() ? null : summary);
        processInstanceTaskRepository.save(context.processInstanceTask);
    }

    /**
     * The summary is stored when the task ends, so it keeps naming the represented person after the deputy period.
     */
    @Nullable
    private UserEntity representedUser(@Nullable UserEntity triggeringUser, @Nullable String assignedUserId)
            throws ResponseException {
        if (triggeringUser == null || assignedUserId == null || triggeringUser.getId().equals(assignedUserId)
                || !deputyService.isActiveDeputyFor(triggeringUser.getId(), assignedUserId)) {
            return null;
        }
        return userService.retrieve(assignedUserId).orElse(null);
    }

    @Nullable
    private Instant resolveRetentionDate(@Nonnull HandlerContext<?, ProcessNodeExecutionResultInstanceCompleted> context,
                                         @Nonnull Instant completionTime) throws ProcessNodeExecutionException {
        if (context.result.getRetentionDate() != null) {
            return context.result.getRetentionDate();
        }

        var versionId = ProcessVersionEntityId.of(context.currentNode.getProcessId(), context.currentNode.getProcessVersion());
        var version = processVersionRepository.findById(versionId)
                .orElseThrow(() -> new ProcessNodeExecutionExceptionBrokenImplementation(
                        "Der Vorgang konnte nicht abgeschlossen werden, weil die Prozessversion %d des abschließenden Prozesselements nicht gefunden wurde.",
                        context.currentNode.getProcessVersion()
                ));
        if (version.getRetentionTimeValue() == null && version.getRetentionTimeUnit() == null) {
            return null;
        }
        if (version.getRetentionTimeValue() == null || version.getRetentionTimeUnit() == null) {
            throw new ProcessNodeExecutionExceptionBrokenImplementation(
                    "Die Aufbewahrungsfrist der Prozessversion %d ist unvollständig. Prüfen Sie die Fristeinstellungen dieser Prozessversion.",
                    version.getProcessVersion()
            );
        }
        return ProcessRetentionTime.calculate(completionTime, version.getRetentionTimeValue(), version.getRetentionTimeUnit());
    }

    private void assignAndSaveDataLayersAndStatusOverride(@Nonnull HandlerContext<?, ?> context,
                                                          boolean applyOutputMappings) throws ProcessNodeExecutionException {
        applyDataLayersAndStatusOverride(context, applyOutputMappings);
        processInstanceTaskRepository.save(context.processInstanceTask);
    }

    private void applyDataLayersAndStatusOverride(@Nonnull HandlerContext<?, ?> context,
                                                  boolean applyOutputMappings) throws ProcessNodeExecutionException {
        var newRuntimeData = ExecutionSummaryMarkdown.preserveMetadata(
                context.processInstanceTask.getRuntimeData(), context.result.getRuntimeData());
        TaskAssignmentSelection.preserve(context.processInstanceTask.getRuntimeData(), newRuntimeData);
        if (context.result instanceof ProcessNodeExecutionResultTaskAssignedCustomer assignment && assignment.isHandoff()) {
            newRuntimeData.remove(ProcessNodeDefinition.CUSTOMER_TASK_VIEW_DATA_RUNTIME_KEY);
        }
        context.processInstanceTask.setRuntimeData(newRuntimeData);

        var newNodeData = context.result.getNodeData();
        if (newNodeData == null) {
            newNodeData = new HashMap<>();
        }
        context.processInstanceTask.setNodeData(newNodeData);

        var newProcessData = context.result.getProcessData();
        if (newProcessData == null) {
            newProcessData = context.previousTask != null ?
                    context.previousTask.getProcessData() :
                    context.processInstance.getInitialPayload();
        }
        if (applyOutputMappings) {
            context.processInstanceTask.setProcessData(applyOutputMappings(
                    context.provider,
                    context.currentNode.getOutputMappings(),
                    newNodeData,
                    newProcessData
            ));
        } else {
            context.processInstanceTask.setProcessData(newProcessData);
        }

        // Apply task status overrides
        if (context.result.getTaskStatusOverride() != null) {
            context.processInstanceTask.setStatusOverride(context.result.getTaskStatusOverride());
        }
        if (Boolean.TRUE.equals(context.result.getClearTaskStatusOverride())) {
            context.processInstanceTask.setStatusOverride(null);
        }

    }

    private static <NodeConfig> Map<String, Object> applyOutputMappings(@Nonnull ProcessNodeDefinition<NodeConfig> provider,
                                                                        @Nonnull Map<String, String> outputMappings,
                                                                        @Nonnull Map<String, Object> nodeData,
                                                                        @Nonnull Map<String, Object> processData) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        // Nested writes would otherwise change the stored data of earlier tasks, the initial payload, the node data or
        // other wildcard matches. Every destination therefore gets its own copy.
        var executionData = new ProcessExecutionData()
                .addProcessData(MapUtils.deepCopy(processData));

        for (var nodeProviderOutput : provider.getOutputs()) {
            var targetFieldPath = StringUtils.toNullableTrimmedString(outputMappings.get(nodeProviderOutput.key()));
            if (targetFieldPath == null) {
                continue;
            }

            var outputValue = nodeData.get(nodeProviderOutput.key());
            try {
                if (ProcessDataValueUtils.hasWildcardSegment(targetFieldPath)) {
                    var wildcardBindings = ProcessDataValueUtils
                            .resolveMatchingProcessDataValues(executionData, targetFieldPath)
                            .stream()
                            .map(ProcessDataValueUtils.ResolvedProcessDataValue::wildcardIndices)
                            .toList();

                    for (var wildcardBinding : wildcardBindings) {
                        ProcessDataValueUtils.writeProcessDataValue(
                                executionData,
                                targetFieldPath,
                                MapUtils.deepCopyValue(outputValue),
                                wildcardBinding
                        );
                    }
                } else {
                    ProcessDataValueUtils.writeProcessDataValue(
                            executionData,
                            targetFieldPath,
                            MapUtils.deepCopyValue(outputValue)
                    );
                }
            } catch (IllegalArgumentException | IllegalStateException e) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        e,
                        "Die Datenzuordnung „%s“ für den Ausgangswert „%s“ ist ungültig: %s",
                        targetFieldPath,
                        nodeProviderOutput.key(),
                        e.getMessage()
                );
            }
        }

        return executionData.getProcessData();
    }

    private record HandlerContext<NodeConfig, T extends ProcessNodeExecutionResult>(
            @Nonnull ProcessNodeExecutionLogger logger,
            @Nullable UserEntity triggeringUser,
            @Nonnull ProcessNodeDefinition<NodeConfig> provider,
            @Nonnull NodeConfig configurationOfExecutingNode,
            @Nonnull ProcessNodeEntity currentNode,
            @Nonnull ProcessInstanceEntity processInstance,
            @Nonnull ProcessInstanceTaskEntity processInstanceTask,
            @Nullable ProcessInstanceTaskEntity previousTask,
            @Nonnull T result,
            @Nonnull Map<String, IdentityData> additionalIdentities,
            @Nullable ProcessNodeDeadlineDefinition selectedDeadline
    ) {
        public <S extends ProcessNodeExecutionResult> HandlerContext<NodeConfig, S> withResult(@Nonnull S newResult) {
            return new HandlerContext<>(
                    logger,
                    triggeringUser,
                    provider,
                    configurationOfExecutingNode,
                    currentNode,
                    processInstance,
                    processInstanceTask,
                    previousTask,
                    newResult,
                    additionalIdentities,
                    selectedDeadline
            );
        }
    }
}
