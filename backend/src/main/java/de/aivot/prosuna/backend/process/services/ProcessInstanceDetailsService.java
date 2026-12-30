package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.department.entities.DepartmentEntity;
import de.aivot.prosuna.backend.department.repositories.DepartmentRepository;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.dtos.ProcessDeputyDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceDetailsDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceLockDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessTaskDetailsDTO;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider;
import de.aivot.prosuna.backend.process.repositories.*;
import de.aivot.prosuna.backend.user.services.UserDeputyService;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ProcessInstanceDetailsService {
    private final PermissionService permissions;
    private final ProcessInstanceRepository instances;
    private final ProcessRepository processes;
    private final DepartmentRepository departments;
    private final ProcessNodeRepository nodes;
    private final ProcessInstanceTaskRepository tasks;
    private final ProcessNodeDefinitionService definitions;
    private final UserDeputyService deputies;
    private final ProcessInstanceLifecycleService lifecycle;
    private final UserRepository users;
    private final ProcessTaskPaymentService payments;

    public ProcessInstanceDetailsService(PermissionService permissions, ProcessInstanceRepository instances,
                                         ProcessRepository processes, DepartmentRepository departments,
                                         ProcessNodeRepository nodes, ProcessInstanceTaskRepository tasks,
                                         ProcessNodeDefinitionService definitions, UserDeputyService deputies,
                                         ProcessInstanceLifecycleService lifecycle, UserRepository users,
                                         ProcessTaskPaymentService payments) {
        this.lifecycle = lifecycle;
        this.users = users;
        this.payments = payments;
        this.permissions = permissions;
        this.instances = instances;
        this.processes = processes;
        this.departments = departments;
        this.nodes = nodes;
        this.tasks = tasks;
        this.definitions = definitions;
        this.deputies = deputies;
    }

    @Nonnull
    @Transactional(readOnly = true)
    public ProcessInstanceDetailsDTO retrieve(@Nonnull String userId, @Nonnull Long id) throws ResponseException {
        permissions.requireProcessInstancePermission(userId, id, ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ);
        var instance = instances.findById(id).orElseThrow(ResponseException::notFound);
        var process = processes.findById(instance.getProcessId()).orElseThrow(ResponseException::notFound);
        var trigger = nodes.findById(instance.getInitialNodeId());
        var activeStatuses = Set.of(ProcessTaskStatus.Running, ProcessTaskStatus.InProgress, ProcessTaskStatus.AwaitingStaff,
                ProcessTaskStatus.Paused, ProcessTaskStatus.AwaitingCustomer, ProcessTaskStatus.AwaitingPayment);
        // Only labels needed by the instance view are exposed, never the process configuration.
        var allTasks = tasks.findAllByProcessInstanceId(id);
        var openTasks = allTasks.stream()
                // An executing task is only active for staff if it waits for the call of a staff action. Its deadline still
                // needs a decision to unlock the instance. Automatic executions have neither an assignee nor a deadline.
                .filter(task -> activeStatuses.contains(task.getStatus()) || task.getStatus() == ProcessTaskStatus.Executing
                        && (task.getAssignedUserId() != null || task.getDeadline() != null))
                .sorted(Comparator.comparing(task -> task.getId()))
                .toList();
        var activeDeputies = deputies.findActiveDeputies(openTasks.stream()
                .map(task -> task.getAssignedUserId()).filter(Objects::nonNull).collect(Collectors.toSet()));
        var version = lifecycle.version(instance);
        var activeTasks = openTasks.stream()
                .map(task -> {
                    var node = nodes.findById(task.getProcessNodeId());
                    return new ProcessInstanceDetailsDTO.ActiveTask(task.getId(),
                        node.map(this::nodeName).orElse("Unbenannte Aufgabe"),
                        task.getStatus(), task.getStatusOverride(), task.getAssignedUserId(),
                        ProcessDeputyDTO.of(activeDeputies, task.getAssignedUserId()),
                        task.getAssignedCustomerIdentityId(), task.getDeadline(),
                        node.map(value -> ProcessInstanceLifecycleService.deadlineDays(value, task)).orElse(null),
                        task.getDeadlineStrict());
                })
                .toList();
        var lock = currentLock(instance);
        var review = payments.review(allTasks);
        return new ProcessInstanceDetailsDTO(instance, process.getInternalTitle(), process.getDepartmentId(),
                departments.findById(process.getDepartmentId()).map(DepartmentEntity::getName).orElse(null),
                trigger.map(this::nodeName).orElse("Nicht verfügbar"),
                trigger.flatMap(definitions::getProcessNodeDefinition).map(definition -> definition.getName()).orElse(null),
                lock, lock == null ? lifecycle.lastLockEventId(id) : lock.id(),
                List.copyOf(review.paid().keySet()), review.pendingTaskIds(),
                version.getInstanceDeadlineDays(), version.getRetentionTimeValue(), version.getRetentionTimeUnit(),
                activeTasks);
    }

    @Nonnull
    @Transactional(readOnly = true)
    public ProcessTaskDetailsDTO retrieveTask(@Nonnull String userId, @Nonnull Long taskId) throws ResponseException {
        var task = tasks.findById(taskId).orElseThrow(ResponseException::notFound);
        permissions.requireProcessInstancePermission(userId, task.getProcessInstanceId(), ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ);
        var instance = instances.findById(task.getProcessInstanceId()).orElseThrow(ResponseException::notFound);
        var process = processes.findById(task.getProcessId()).orElseThrow(ResponseException::notFound);
        var node = nodes.findById(task.getProcessNodeId());
        // Deputies take over open tasks only; for ended tasks a current deputy would wrongly appear involved.
        var assignedUserDeputies = task.getAssignedUserId() == null || !ProcessListService.OPEN_TASK_STATUSES.contains(task.getStatus())
                ? List.<ProcessDeputyDTO>of()
                : ProcessDeputyDTO.of(deputies.findActiveDeputies(Set.of(task.getAssignedUserId())), task.getAssignedUserId());
        return new ProcessTaskDetailsDTO(task, assignedUserDeputies, instance, currentLock(instance),
                new ProcessTaskDetailsDTO.ProcessSummary(process.getId(), process.getInternalTitle()),
                node.map(value -> new ProcessTaskDetailsDTO.NodeSummary(value.getName(), value.getDescription())).orElse(null),
                node.flatMap(definitions::getProcessNodeDefinition).map(value -> new ProcessTaskDetailsDTO.ProviderSummary(
                        value.getKey(), value.getComponentKey(), value.getName(), value.getAbstract())).orElse(null));
    }

    @Nullable
    private ProcessInstanceLockDTO currentLock(@Nonnull ProcessInstanceEntity instance) throws ResponseException {
        if (instance.getStatus() != ProcessInstanceStatus.Locked) {
            return null;
        }
        var lock = lifecycle.currentLock(instance.getId());
        var actor = lock.getTriggeringUserId() == null ? null
                : users.findById(lock.getTriggeringUserId()).map(UserEntity::getFullName).orElse(null);
        return new ProcessInstanceLockDTO(lock.getId(), lock.getTimestamp(), actor, lock.getMessage(),
                lifecycle.failedWhileLocked(lock));
    }

    @Nonnull
    private String nodeName(@Nonnull ProcessNodeEntity node) {
        return definitions.getProcessNodeDefinition(node).map(node::resolveName)
                .orElseGet(() -> node.getName() == null || node.getName().isBlank() ? "Unbenanntes Prozesselement" : node.getName());
    }
}
