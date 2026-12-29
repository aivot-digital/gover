package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.audit.enums.AuditAction;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.mail.services.ProcessInstanceMailService;
import de.aivot.prosuna.backend.mail.services.ProcessTaskMailService;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.dtos.ProcessAssignmentOptionDTO;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ManualAssignmentRecipientUnavailableException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.user.services.UserService;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryLabels;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryInterventions;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.thymeleaf.templateresolver.AbstractConfigurableTemplateResolver;

import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.*;

@Service
public class ProcessAssignmentService {
    private static final Set<ProcessTaskStatus> ACTIVE_TASK_STATUSES = Set.of(ProcessTaskStatus.Running, ProcessTaskStatus.InProgress,
            ProcessTaskStatus.AwaitingStaff, ProcessTaskStatus.Paused, ProcessTaskStatus.AwaitingCustomer, ProcessTaskStatus.AwaitingPayment);
    private static final List<String> INSTANCE_ASSIGNMENT_PERMISSIONS = List.of(PROCESS_INSTANCE_READ);
    private static final List<String> TASK_ASSIGNMENT_PERMISSIONS = List.of(PROCESS_INSTANCE_READ, PROCESS_INSTANCE_EDIT_TASK);
    private final PermissionService permissions;
    private final UserRepository users;
    private final ProcessInstanceRepository instances;
    private final ProcessInstanceTaskRepository tasks;
    private final ScopedAuditService audit;
    private final ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory;
    private final UserService userService;
    private final AbstractConfigurableTemplateResolver abstractConfigurableTemplateResolver;
    private final ProcessNodeRepository nodes;
    private final ProcessNodeDefinitionService nodeDefinitions;
    private final ProcessTaskMailService taskMails;
    private final ProcessInstanceMailService instanceMails;

    // The mail services and the process element definitions depend on this service through the process elements
    // that assign instances, so they are resolved on first use.
    public ProcessAssignmentService(PermissionService permissions, UserRepository users,
                                    ProcessInstanceRepository instances, ProcessInstanceTaskRepository tasks,
                                    AuditService audit, ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory, UserService userService, AbstractConfigurableTemplateResolver abstractConfigurableTemplateResolver,
                                    ProcessNodeRepository nodes,
                                    @Lazy ProcessNodeDefinitionService nodeDefinitions,
                                    @Lazy ProcessTaskMailService taskMails,
                                    @Lazy ProcessInstanceMailService instanceMails) {
        this.permissions = permissions;
        this.users = users;
        this.instances = instances;
        this.tasks = tasks;
        this.audit = audit.createScopedAuditService(ProcessAssignmentService.class, "Vorgänge");
        this.processNodeExecutionLoggerFactory = processNodeExecutionLoggerFactory;
        this.userService = userService;
        this.abstractConfigurableTemplateResolver = abstractConfigurableTemplateResolver;
        this.nodes = nodes;
        this.nodeDefinitions = nodeDefinitions;
        this.taskMails = taskMails;
        this.instanceMails = instanceMails;
    }

    @Nonnull
    @Transactional(readOnly = true)
    public List<ProcessAssignmentOptionDTO> instanceOptions(@Nonnull String actorId, @Nonnull Long instanceId) throws ResponseException {
        requireAssignableInstance(actorId, instanceId);
        return options(instanceId, INSTANCE_ASSIGNMENT_PERMISSIONS);
    }

    @Nonnull
    @Transactional(readOnly = true)
    public List<ProcessAssignmentOptionDTO> manualInstanceOptions(@Nonnull String actorId, @Nonnull Long instanceId) throws ResponseException {
        requireAssignableInstance(actorId, instanceId);
        return instances.findManualInstanceAssignmentOptions(instanceId, PROCESS_INSTANCE_READ, null);
    }

    @Transactional(readOnly = true)
    public void requireManualInstanceAssignee(@Nonnull String actorId, @Nonnull Long instanceId,
                                              @Nonnull String userId) throws ResponseException {
        requireAssignableInstance(actorId, instanceId);
        requireManualInstanceAssignee(instanceId, userId);
    }

    @Transactional(readOnly = true)
    public void requireManualInstanceAssignee(@Nonnull Long instanceId, @Nonnull String userId) throws ResponseException {
        if (instances.findManualInstanceAssignmentOptions(instanceId, PROCESS_INSTANCE_READ, userId).isEmpty()) {
            throw new ManualAssignmentRecipientUnavailableException(userId);
        }
    }

    /**
     * Returns eligible recipients for a process node without requiring a human actor.
     */
    @Nonnull
    @Transactional(readOnly = true)
    public List<ProcessAssignmentOptionDTO> runtimeInstanceOptions(@Nonnull Long instanceId,
                                                                   @Nonnull List<String> additionalPermissions) throws ResponseException {
        if (!instances.existsById(instanceId)) throw ResponseException.notFound();
        return options(instanceId, INSTANCE_ASSIGNMENT_PERMISSIONS).stream()
                .filter(option -> additionalPermissions.stream().allMatch(permission ->
                        permissions.hasProcessInstancePermission(option.id(), instanceId, permission)))
                .toList();
    }

    /**
     * Rechecks the recipient immediately before a process node changes the assignment.
     */
    @Transactional(readOnly = true)
    public void requireRuntimeInstanceAssignee(@Nonnull Long instanceId, @Nonnull String userId) throws ResponseException {
        validateAssignee(userId, instanceId, INSTANCE_ASSIGNMENT_PERMISSIONS);
    }

    @Nonnull
    @Transactional(readOnly = true)
    public List<ProcessAssignmentOptionDTO> taskOptions(@Nonnull String actorId, @Nonnull Long taskId) throws ResponseException {
        var task = requireAssignableTask(actorId, taskId);
        return options(task.getProcessInstanceId(), taskAssigneePermissions(task));
    }

    @Nonnull
    @Transactional(rollbackFor = ResponseException.class)
    public ProcessInstanceEntity reassignInstance(@Nonnull UserEntity actor, @Nonnull Long instanceId,
                                                  @Nullable String assignedUserId) throws ResponseException {
        instances.lockAccessById(instanceId).orElseThrow(ResponseException::notFound);
        var instance = requireAssignableInstance(actor.getId(), instanceId);

        validateAssignee(assignedUserId, instanceId, INSTANCE_ASSIGNMENT_PERMISSIONS);

        var previousUserId = instance.getAssignedUserId();
        var previousUser = previousUserId != null
                ? userService
                .retrieve(previousUserId)
                .orElseThrow(() -> ResponseException.badRequest("Die vorherige Zuweisung konnte nicht gefunden werden."))
                : null;

        instance.setAssignedUserId(assignedUserId).setUpdated(Instant.now());

        var assignedUser = assignedUserId != null
                ? userService
                .retrieve(assignedUserId)
                .orElseThrow(() -> ResponseException.badRequest("Die ausgewählte Person konnte nicht gefunden werden."))
                : null;

        var result = instances.saveAndFlush(instance);

        audit
                .create()
                .withUser(actor)
                .withAuditAction(
                        AuditAction.Update,
                        ProcessInstanceEntity.class,
                        instanceId,
                        "id",
                        Map.of(
                                "id", instanceId,
                                "processDefinitionId", instance.getProcessId()
                        )
                )
                .withDiff(Collections.singletonMap("assignedUserId", previousUserId), Collections.singletonMap("assignedUserId", assignedUserId))
                .withMessage("Die Zuweisung des Vorgangs mit der ID %s wurde geändert.", instanceId).log();

        String message;
        if (previousUser == null) {
            if (assignedUser == null) {
                message = String.format(
                        "Die Zuweisung des Vorgangs wurde durch die Mitarbeiter:in %s entfernt.",
                        ProcessHistoryLabels.quotedUser(actor)
                );
            } else {
                message = String.format(
                        "Die Zuweisung des Vorgangs wurde durch die Mitarbeiter:in %s auf %s gesetzt.",
                        ProcessHistoryLabels.quotedUser(actor),
                        ProcessHistoryLabels.quotedUser(assignedUser)
                );
            }
        } else {
            if (assignedUser == null) {
                message = String.format(
                        "Die Zuweisung des Vorgangs wurde durch die Mitarbeiter:in %s von %s entfernt.",
                        ProcessHistoryLabels.quotedUser(actor),
                        ProcessHistoryLabels.quotedUser(previousUser)
                );
            } else {
                message = String.format(
                        "Die Zuweisung des Vorgangs wurde durch die Mitarbeiter:in %s von %s auf %s geändert.",
                        ProcessHistoryLabels.quotedUser(actor),
                        ProcessHistoryLabels.quotedUser(previousUser),
                        ProcessHistoryLabels.quotedUser(assignedUser)
                );
            }
        }

        processNodeExecutionLoggerFactory
                .create(
                        instance.getId(),
                        null,
                        actor.getId(),
                        null
                )
                .logf(
                        ProcessNodeExecutionLogLevel.Info,
                        false,
                        true,
                        true,
                        assignedUserId,
                        null,
                        null,
                        "Zuweisung des Vorgangs geändert",
                        ProcessHistoryInterventions.details(),
                        message
                );

        notifyAboutInstanceAssignment(actor, result, previousUser, assignedUser);

        return result;
    }

    @Nonnull
    @Transactional(rollbackFor = ResponseException.class)
    public ProcessInstanceTaskEntity reassignTask(@Nonnull UserEntity actor, @Nonnull Long taskId,
                                                  @Nullable String assignedUserId) throws ResponseException {
        var instanceId = tasks.findInstanceIdById(taskId).orElseThrow(ResponseException::notFound);
        instances.lockAccessById(instanceId).orElseThrow(ResponseException::notFound);
        // Load the task and evaluate both parties' rights only after acquiring the instance lock.
        var task = requireAssignableTask(actor.getId(), taskId);
        // Staff may transfer tasks; clearing an assignment is reserved for internal lifecycle operations.
        if (assignedUserId == null) {
            throw ResponseException.badRequest("Die Zuweisung einer Aufgabe kann nicht aufgehoben werden. Bitte wählen Sie eine andere Person aus.");
        }
        validateAssignee(assignedUserId, task.getProcessInstanceId(), taskAssigneePermissions(task));
        var previousUserId = task.getAssignedUserId();
        var previousStatus = task.getStatus();
        applyTaskAssignment(task, assignedUserId);
        task.setUpdated(Instant.now());
        var result = tasks.saveAndFlush(task);
        var oldState = new HashMap<String, Object>();
        var newState = new HashMap<String, Object>();
        oldState.put("assignedUserId", previousUserId);
        newState.put("assignedUserId", assignedUserId);
        if (previousStatus != result.getStatus()) {
            oldState.put("status", previousStatus);
            newState.put("status", result.getStatus());
        }
        audit.create().withUser(actor).withAuditAction(AuditAction.Update, ProcessInstanceTaskEntity.class, taskId,
                        "id", Map.of("id", taskId, "processInstanceId", task.getProcessInstanceId()))
                .withDiff(oldState, newState)
                .withMessage("Die Zuweisung der Aufgabe mit der ID %s wurde geändert.", taskId).log();

        var previousUser = previousUserId != null
                ? userService
                .retrieve(previousUserId)
                .orElseThrow(() -> ResponseException.badRequest("Die vorherige Zuweisung konnte nicht gefunden werden."))
                : null;

        var assignedUser = assignedUserId != null
                ? userService
                .retrieve(assignedUserId)
                .orElseThrow(() -> ResponseException.badRequest("Die ausgewählte Person konnte nicht gefunden werden."))
                : null;

        String message;
        if (previousUser == null) {
            if (assignedUser == null) {
                message = String.format(
                        "Die Zuweisung der Aufgabe wurde durch die Mitarbeiter:in %s entfernt.",
                        ProcessHistoryLabels.quotedUser(actor)
                );
            } else {
                message = String.format(
                        "Die Zuweisung der Aufgabe wurde durch die Mitarbeiter:in %s auf %s gesetzt.",
                        ProcessHistoryLabels.quotedUser(actor),
                        ProcessHistoryLabels.quotedUser(assignedUser)
                );
            }
        } else {
            if (assignedUser == null) {
                message = String.format(
                        "Die Zuweisung der Aufgabe wurde durch die Mitarbeiter:in %s von %s entfernt.",
                        ProcessHistoryLabels.quotedUser(actor),
                        ProcessHistoryLabels.quotedUser(previousUser)
                );
            } else {
                message = String.format(
                        "Die Zuweisung der Aufgabe wurde durch die Mitarbeiter:in %s von %s auf %s geändert.",
                        ProcessHistoryLabels.quotedUser(actor),
                        ProcessHistoryLabels.quotedUser(previousUser),
                        ProcessHistoryLabels.quotedUser(assignedUser)
                );
            }
        }

        processNodeExecutionLoggerFactory
                .create(
                        task.getProcessInstanceId(),
                        task.getId(),
                        actor.getId(),
                        null
                )
                .logf(
                        ProcessNodeExecutionLogLevel.Info,
                        false,
                        true,
                        true,
                        assignedUserId,
                        null,
                        null,
                        "Zuweisung der Aufgabe geändert",
                        ProcessHistoryInterventions.details(),
                        message
                );

        notifyAboutTaskAssignment(actor, result, previousUser, assignedUser);

        return result;
    }

    /**
     * A manual change of the assignment notifies the same accounts as an assignment by a process element. The mail
     * services leave out the person who made the change and still inform that person's deputies.
     */
    private void notifyAboutInstanceAssignment(@Nonnull UserEntity actor,
                                               @Nonnull ProcessInstanceEntity instance,
                                               @Nullable UserEntity previousUser,
                                               @Nullable UserEntity assignedUser) {
        if (isSameUser(previousUser, assignedUser)) {
            return;
        }

        var logger = processNodeExecutionLoggerFactory.create(instance.getId(), null, actor.getId(), null);

        if (assignedUser != null) {
            try {
                instanceMails.sendAssigned(actor, assignedUser, instance, previousUser != null);
            } catch (Exception e) {
                logger.logException(new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Die E-Mail-Benachrichtigung über einen zugewiesenen Vorgang konnte nicht versendet werden."
                ).setHistoryMessage(
                        "Die E-Mail-Benachrichtigung über den zugewiesenen Vorgang an %s konnte nicht versendet werden."
                                .formatted(ProcessHistoryLabels.quotedUser(assignedUser))
                ));
            }
        }

        if (previousUser != null) {
            try {
                instanceMails.sendUnassigned(actor, previousUser, instance, assignedUser != null);
            } catch (Exception e) {
                logger.logException(new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Die E-Mail-Benachrichtigung über das Ende einer Vorgangszuweisung konnte nicht versendet werden."
                ).setHistoryMessage(
                        "Die E-Mail-Benachrichtigung über das Ende der Vorgangszuweisung an %s konnte nicht versendet werden."
                                .formatted(ProcessHistoryLabels.quotedUser(previousUser))
                ));
            }
        }
    }

    private void notifyAboutTaskAssignment(@Nonnull UserEntity actor,
                                           @Nonnull ProcessInstanceTaskEntity task,
                                           @Nullable UserEntity previousUser,
                                           @Nullable UserEntity assignedUser) {
        if (assignedUser == null || isSameUser(previousUser, assignedUser)) {
            return;
        }

        var logger = processNodeExecutionLoggerFactory.create(task.getProcessInstanceId(), task.getId(), actor.getId(), null);

        // The mails name the task after its process element.
        var instance = instances.findById(task.getProcessInstanceId()).orElse(null);
        var node = nodes.findById(task.getProcessNodeId()).orElse(null);
        var nodeDefinition = node != null ? nodeDefinitions.getProcessNodeDefinition(node).orElse(null) : null;
        if (instance == null || node == null || nodeDefinition == null) {
            logger.logException(new ProcessNodeExecutionExceptionUnknown(
                    "Die E-Mail-Benachrichtigung über eine zugewiesene Aufgabe konnte nicht versendet werden, weil das Prozesselement der Aufgabe nicht geladen werden konnte."
            ));
            return;
        }

        try {
            taskMails.sendAssigned(actor, assignedUser, instance, task, node, nodeDefinition, previousUser != null);
        } catch (Exception e) {
            logger.logException(new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Die E-Mail-Benachrichtigung für eine zugewiesene Aufgabe konnte nicht versendet werden."
            ).setHistoryMessage(
                    "Die E-Mail-Benachrichtigung für die zugewiesene Aufgabe an %s konnte nicht versendet werden."
                            .formatted(ProcessHistoryLabels.quotedUser(assignedUser))
            ));
        }

        if (previousUser != null) {
            try {
                taskMails.sendUnassigned(actor, previousUser, instance, task, node, nodeDefinition);
            } catch (Exception e) {
                logger.logException(new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Die E-Mail-Benachrichtigung über das Ende einer Aufgabenzuweisung konnte nicht versendet werden."
                ).setHistoryMessage(
                        "Die E-Mail-Benachrichtigung über das Ende der Aufgabenzuweisung an %s konnte nicht versendet werden."
                                .formatted(ProcessHistoryLabels.quotedUser(previousUser))
                ));
            }
        }
    }

    private static boolean isSameUser(@Nullable UserEntity first, @Nullable UserEntity second) {
        return Objects.equals(first != null ? first.getId() : null, second != null ? second.getId() : null);
    }

    /**
     * Runtime assignments use the same lock and eligibility rules as manual assignments.
     */
    @Transactional(rollbackFor = ResponseException.class)
    public void saveRuntimeAssignment(@Nonnull ProcessInstanceTaskEntity task, @Nonnull String assignedUserId) throws ResponseException {
        instances.lockAccessById(task.getProcessInstanceId()).orElseThrow(ResponseException::notFound);
        validateAssignee(assignedUserId, task.getProcessInstanceId(), taskAssigneePermissions(task));
        if (task.getStatus() == ProcessTaskStatus.AwaitingCustomer) {
            // The participant has answered and the node hands the task back to staff.
            task.setStatus(ProcessTaskStatus.AwaitingStaff);
            task.setAssignedCustomerIdentityId(null);
        }
        applyTaskAssignment(task, assignedUserId);
        tasks.saveAndFlush(task);
    }

    private void applyTaskAssignment(@Nonnull ProcessInstanceTaskEntity task, @Nonnull String assignedUserId) {
        if (!assignedUserId.equals(task.getAssignedUserId()) &&
                (task.getStatus() == ProcessTaskStatus.Running || task.getStatus() == ProcessTaskStatus.InProgress)) {
            task.setStatus(ProcessTaskStatus.AwaitingStaff);
        }
        task.setAssignedUserId(assignedUserId);
    }

    /**
     * Check the same account and instance rights as persistence before applying node preferences or load balancing.
     * Node-specific permissions may extend, but never replace, the read and edit permissions required for every task.
     * This does not define the configured candidate pool; the resolver must establish that pool separately.
     */
    public boolean canReceiveTaskAssignment(@Nonnull String userId, @Nonnull Long instanceId,
                                            @Nonnull List<String> requiredPermissions) {
        return canReceiveRuntimeAssignment(userId, instanceId, TASK_ASSIGNMENT_PERMISSIONS, requiredPermissions);
    }

    /**
     * Checks the same account and instance rights as {@link #requireRuntimeInstanceAssignee}: the person responsible
     * for an instance needs only their own read access, not the task permissions, plus any permissions the node adds.
     */
    public boolean canReceiveInstanceAssignment(@Nonnull String userId, @Nonnull Long instanceId,
                                                @Nonnull List<String> requiredPermissions) {
        return canReceiveRuntimeAssignment(userId, instanceId, INSTANCE_ASSIGNMENT_PERMISSIONS, requiredPermissions);
    }

    private boolean canReceiveRuntimeAssignment(@Nonnull String userId, @Nonnull Long instanceId,
                                                @Nonnull List<String> basePermissions,
                                                @Nonnull List<String> requiredPermissions) {
        var permissionsToCheck = combine(basePermissions, requiredPermissions);
        return users.findById(userId)
                .map(user -> canReceiveAssignment(user, instanceId, permissionsToCheck))
                .orElse(false);
    }

    @Nonnull
    private ProcessInstanceEntity requireAssignableInstance(@Nonnull String actorId, @Nonnull Long instanceId) throws ResponseException {
        permissions.requireProcessInstancePermission(actorId, instanceId, PROCESS_INSTANCE_REASSIGN);
        var instance = instances.findById(instanceId).orElseThrow(ResponseException::notFound);
        if (instance.getStatus() == ProcessInstanceStatus.Locked) {
            throw ResponseException.conflict("Die Zuweisung eines gesperrten Vorgangs kann nicht geändert werden.");
        }
        if (instance.getStatus() == ProcessInstanceStatus.Completed || instance.getStatus() == ProcessInstanceStatus.Aborted) {
            throw ResponseException.badRequest("Die Zuweisung abgeschlossener oder abgebrochener Vorgänge kann nicht mehr geändert werden.");
        }
        return instance;
    }

    @Nonnull
    private ProcessInstanceTaskEntity requireAssignableTask(@Nonnull String actorId, @Nonnull Long taskId) throws ResponseException {
        var task = tasks.findById(taskId).orElseThrow(ResponseException::notFound);
        permissions.requireProcessInstancePermission(actorId, task.getProcessInstanceId(), PROCESS_INSTANCE_EDIT_TASK);
        if (instances.existsByIdAndStatus(task.getProcessInstanceId(), ProcessInstanceStatus.Locked)) {
            throw ResponseException.conflict("Während der Sperre des Vorgangs können Aufgaben nicht neu zugewiesen werden.");
        }
        if (!ACTIVE_TASK_STATUSES.contains(task.getStatus())) {
            throw ResponseException.badRequest("Nur aktive Aufgaben können neu zugewiesen werden.");
        }
        return task;
    }

    /**
     * The process element decides what its assignee must be allowed to do. Without a known element nobody can open the
     * task, so the permissions every task requires are sufficient.
     */
    @Nonnull
    private List<String> taskAssigneePermissions(@Nonnull ProcessInstanceTaskEntity task) {
        return nodes.findById(task.getProcessNodeId())
                .flatMap(node -> nodeDefinitions.getProcessNodeDefinition(node))
                .map(definition -> combine(TASK_ASSIGNMENT_PERMISSIONS, definition.getTaskAssigneePermissions()))
                .orElse(TASK_ASSIGNMENT_PERMISSIONS);
    }

    @Nonnull
    private static List<String> combine(@Nonnull List<String> basePermissions, @Nonnull List<String> additionalPermissions) {
        return Stream.concat(basePermissions.stream(), additionalPermissions.stream()).distinct().toList();
    }

    @Nonnull
    private List<ProcessAssignmentOptionDTO> options(@Nonnull Long instanceId, @Nonnull List<String> requiredPermissions) {
        return users.findAllByEnabledTrueAndDeletedInIdpFalseOrderByFullNameAsc().stream()
                .filter(user -> canReceiveAssignment(user, instanceId, requiredPermissions))
                .map(user -> new ProcessAssignmentOptionDTO(user.getId(), user.getFullName(), user.getEmail()))
                .toList();
    }

    private void validateAssignee(@Nullable String userId, @Nonnull Long instanceId,
                                  @Nonnull List<String> requiredPermissions) throws ResponseException {
        // Instance assignments can be cleared even when the previous assignee has lost access.
        if (userId == null) return;
        var user = users.findById(userId).orElseThrow(() -> ResponseException.badRequest("Die ausgewählte Person wurde nicht gefunden."));
        if (!canReceiveAssignment(user, instanceId, requiredPermissions)) {
            throw ResponseException.badRequest("Die ausgewählte Person ist nicht aktiv oder hat nicht die erforderlichen eigenen Berechtigungen für diesen Vorgang. Berechtigungen aus einer Stellvertretung reichen für eine Zuweisung nicht aus.");
        }
    }

    private boolean canReceiveAssignment(@Nonnull UserEntity user, @Nonnull Long instanceId, @Nonnull List<String> requiredPermissions) {
        return Boolean.TRUE.equals(user.getEnabled()) && Boolean.FALSE.equals(user.getDeletedInIdp())
                && requiredPermissions.stream().allMatch(permission ->
                permissions.hasProcessInstancePermissionWithoutDeputies(user.getId(), instanceId, permission));
    }
}
