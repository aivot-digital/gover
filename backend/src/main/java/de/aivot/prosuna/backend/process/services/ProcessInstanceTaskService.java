package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.lib.services.EntityService;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_EDIT_TASK;

@Service
public class ProcessInstanceTaskService implements EntityService<ProcessInstanceTaskEntity, Long> {

    private final ProcessInstanceTaskRepository processInstanceTaskRepository;
    private final PermissionService permissions;

    @Autowired
    public ProcessInstanceTaskService(ProcessInstanceTaskRepository processInstanceTaskRepository,
                                      PermissionService permissions) {
        this.processInstanceTaskRepository = processInstanceTaskRepository;
        this.permissions = permissions;
    }

    @Nonnull
    @Override
    public ProcessInstanceTaskEntity create(@Nonnull ProcessInstanceTaskEntity entity) throws ResponseException {
        entity.setId(null);
        return processInstanceTaskRepository.save(entity);
    }

    @Nullable
    @Override
    public Page<ProcessInstanceTaskEntity> performList(@Nonnull Pageable pageable,
                                                       @Nullable Specification<ProcessInstanceTaskEntity> specification,
                                                       @Nullable Filter<ProcessInstanceTaskEntity> filter) throws ResponseException {
        return processInstanceTaskRepository.findAll(specification, pageable);
    }

    @Nonnull
    @Override
    public Optional<ProcessInstanceTaskEntity> retrieve(@Nonnull Long id) throws ResponseException {
        return processInstanceTaskRepository.findById(id);
    }

    public void authorizeStaffMutation(@Nonnull String userId, @Nonnull Long instanceId, @Nonnull Long taskId) throws ResponseException {
        requireEditableTaskOfInstance(userId, instanceId, taskId);
    }

    @Nonnull
    public ProcessInstanceTaskEntity retrieveForStaffView(@Nonnull String userId,
                                                         @Nonnull Long instanceId,
                                                         @Nonnull Long taskId) throws ResponseException {
        var task = requireEditableTaskOfInstance(userId, instanceId, taskId);
        if (task.getStatus() != ProcessTaskStatus.Running && task.getStatus() != ProcessTaskStatus.InProgress &&
                task.getStatus() != ProcessTaskStatus.AwaitingStaff) {
            throw ResponseException.forbidden();
        }
        return task;
    }

    @Nonnull
    private ProcessInstanceTaskEntity requireEditableTaskOfInstance(@Nonnull String userId,
                                                                    @Nonnull Long instanceId,
                                                                    @Nonnull Long taskId) throws ResponseException {
        var task = retrieve(taskId).orElseThrow(ResponseException::notFound);
        // Both IDs come from the request. A mismatched pair must never combine another
        // instance's data or permissions with this task's execution context.
        if (!instanceId.equals(task.getProcessInstanceId())) {
            throw ResponseException.notFound();
        }
        permissions.requireProcessInstancePermission(userId, task.getProcessInstanceId(), PROCESS_INSTANCE_EDIT_TASK);
        return task;
    }

    @Nonnull
    @Override
    public Optional<ProcessInstanceTaskEntity> retrieve(@Nonnull Specification<ProcessInstanceTaskEntity> specification) throws ResponseException {
        return processInstanceTaskRepository.findOne(specification);
    }

    @Override
    public boolean exists(@Nonnull Long id) {
        return processInstanceTaskRepository.existsById(id);
    }

    @Override
    public boolean exists(@Nonnull Specification<ProcessInstanceTaskEntity> specification) {
        return processInstanceTaskRepository.exists(specification);
    }

    @Nonnull
    @Override
    public ProcessInstanceTaskEntity performUpdate(@Nonnull Long id,
                                                  @Nonnull ProcessInstanceTaskEntity entity,
                                                  @Nonnull ProcessInstanceTaskEntity existingEntity) throws ResponseException {
        existingEntity.setStatus(entity.getStatus());
        existingEntity.setStatusOverride(entity.getStatusOverride());

        if (entity.getStatus().isTerminal() && existingEntity.getFinished() == null) {
            existingEntity.setFinished(Instant.now());
        }

        existingEntity.setRuntimeData(entity.getRuntimeData());
        existingEntity.setNodeData(entity.getNodeData());
        existingEntity.setProcessData(entity.getProcessData());

        existingEntity.setAssignedUserId(entity.getAssignedUserId());

        existingEntity.setDeadline(entity.getDeadline());
        existingEntity.setDeadlineKey(entity.getDeadlineKey());
        existingEntity.setDeadlineStrict(entity.getDeadlineStrict());

        existingEntity.setPostponedUntil(entity.getPostponedUntil());

        existingEntity.setRetryCount(entity.getRetryCount());
        existingEntity.setNextRetryAt(entity.getNextRetryAt());

        return processInstanceTaskRepository.save(existingEntity);
    }

    @Override
    public void performDelete(@Nonnull ProcessInstanceTaskEntity entity) throws ResponseException {
        processInstanceTaskRepository.delete(entity);
    }

    public long countAssignedTasks(@Nonnull String assignedUserId,
                                   @Nonnull Collection<ProcessTaskStatus> statuses) {
        return processInstanceTaskRepository.countByAssignedUserIdAndStatusIn(assignedUserId, statuses);
    }

    public Optional<ProcessInstanceTaskEntity> retrieveLatestForInstanceIdAndNodeId(Long id, Integer previousProcessNodeId) {
        return processInstanceTaskRepository
                .findFirstByProcessInstanceIdAndProcessNodeIdOrderByStartedDesc(id, previousProcessNodeId);
    }

    @Nonnull
    public Optional<ProcessInstanceTaskEntity> retrieveByProcessInstanceIdAndAccessKey(@Nonnull Long processInstanceId,
                                                                                       @Nonnull String accessKey) {
        return processInstanceTaskRepository.findByProcessInstanceIdAndAccessKey(processInstanceId, accessKey);
    }

    /** The next attempt of a task that was restarted. */
    @Nonnull
    public Optional<ProcessInstanceTaskEntity> retrieveNextAttempt(@Nonnull Long taskId) {
        return processInstanceTaskRepository.findFirstByRestartForTaskIdOrderByIdDesc(taskId);
    }

    public Optional<ProcessInstanceTaskEntity> retrieveLatestForInstanceId(@Nonnull Long processInstanceId) {
        return processInstanceTaskRepository
                .findFirstByProcessInstanceIdOrderByStartedDescIdDesc(processInstanceId);
    }

    @Nonnull
    public ProcessInstanceTaskEntity save(@Nonnull ProcessInstanceTaskEntity entity) {
        return processInstanceTaskRepository.save(entity);
    }
}
