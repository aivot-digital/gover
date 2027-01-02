package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.projections.DashboardTaskCountsProjection;
import de.aivot.prosuna.backend.process.projections.ProcessTaskAssignmentProjection;
import de.aivot.prosuna.backend.process.projections.ProcessTaskRestartProjection;
import de.aivot.prosuna.backend.process.projections.ProcessTaskStatusCountProjection;
import jakarta.annotation.Nonnull;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProcessInstanceTaskRepository extends JpaRepository<ProcessInstanceTaskEntity, Long>, JpaSpecificationExecutor<ProcessInstanceTaskEntity> {
    @Nonnull
    @Query("""
            select task.id from ProcessInstanceTaskEntity task
            join ProcessInstanceEntity instance on instance.id = task.processInstanceId
            where task.id > :afterId and task.deadline <= :now and task.deadlineStrict = true
              and task.status in :statuses and instance.status = de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus.Running
            order by task.id
            """)
    List<Long> findDueDeadlineIds(@Param("afterId") long afterId, @Nonnull @Param("now") Instant now,
                                  @Nonnull @Param("statuses") Collection<ProcessTaskStatus> statuses, @Nonnull Pageable page);

    Optional<ProcessInstanceTaskEntity> findFirstByProcessInstanceIdOrderByStartedDescIdDesc(Long processInstanceId);

    Optional<ProcessInstanceTaskEntity> findByProcessInstanceIdAndAccessKey(Long processInstanceId, String accessKey);

    Optional<ProcessInstanceTaskEntity> findFirstByProcessInstanceIdAndProcessNodeIdOrderByStartedDesc(Long processInstanceId, Integer processDefinitionNodeId);

    Optional<ProcessInstanceTaskEntity> findFirstByProcessInstanceIdAndProcessNodeIdAndIdNotOrderByStartedDesc(Long processInstanceId,
                                                                                                               Integer processDefinitionNodeId,
                                                                                                               Long excludedTaskId);

    Optional<ProcessInstanceTaskEntity> findFirstByProcessInstanceIdAndProcessNodeIdAndStatusOrderByStartedDescIdDesc(Long processInstanceId,
                                                                                                                      Integer processDefinitionNodeId,
                                                                                                                      ProcessTaskStatus status);

    @Query("select task.processInstanceId from ProcessInstanceTaskEntity task where task.id = :id")
    Optional<Long> findInstanceIdById(@Param("id") Long id);

    List<ProcessInstanceTaskEntity> findAllByProcessInstanceId(Long processInstanceId);

    boolean existsByPreviousProcessInstanceTaskId(Long previousProcessInstanceTaskId);

    boolean existsByRestartForTaskId(Long restartForTaskId);

    @Nonnull
    Optional<ProcessInstanceTaskEntity> findFirstByRestartForTaskIdOrderByIdDesc(@Nonnull Long restartForTaskId);

    boolean existsByProcessInstanceId(Long processInstanceId);

    /** The history hides restarted tasks, so no task represents these while their restart is pending or never happens. */
    @Nonnull
    @Query("""
            select task from ProcessInstanceTaskEntity task
            where task.processInstanceId = :instanceId
              and task.status = de.aivot.prosuna.backend.process.enums.ProcessTaskStatus.Restarted
              and not exists (select 1 from ProcessInstanceTaskEntity replacement
                              where replacement.processInstanceId = :instanceId and replacement.restartForTaskId = task.id)
            """)
    List<ProcessInstanceTaskEntity> findRestartedWithoutReplacement(@Nonnull @Param("instanceId") Long instanceId);

    @Nonnull
    @Query("""
            select new de.aivot.prosuna.backend.process.projections.ProcessTaskRestartProjection(
                task.id, task.restartForTaskId)
            from ProcessInstanceTaskEntity task
            where task.processInstanceId = :instanceId and task.processNodeId = :nodeId
            """)
    List<ProcessTaskRestartProjection> findRestartLinks(@Nonnull @Param("instanceId") Long instanceId,
                                                       @Nonnull @Param("nodeId") Integer nodeId);

    @Query("""
            select new de.aivot.prosuna.backend.process.projections.ProcessTaskAssignmentProjection(
                task.id, task.processNodeId, task.status, task.assignedUserId)
            from ProcessInstanceTaskEntity task
            where task.processInstanceId = :instanceId
            """)
    List<ProcessTaskAssignmentProjection> findAssignmentSnapshots(@Param("instanceId") Long instanceId);

    List<ProcessInstanceTaskEntity> findAllByAssignedUserIdInAndStatusIn(Collection<String> assignedUserIds,
                                                                         Collection<ProcessTaskStatus> statuses);

    long countByAssignedUserIdAndStatusIn(String assignedUserId,
                                          Collection<ProcessTaskStatus> statuses);

    @Query(value = """
            SELECT task.*
            FROM process_instance_tasks task
            WHERE (task.assigned_user_id = :userId
                   -- Deputies take over the tasks of the people they currently represent.
                   OR task.assigned_user_id IN (SELECT deputy.original_user_id
                                                FROM v_user_is_recursively_deputy_for deputy
                                                WHERE deputy.deputy_user_id = :userId))
              AND task.status in (:statuses)
              AND (
                    :hasSystemAccess = true
                    OR EXISTS (
                        SELECT 1
                        FROM v_user_process_instance_access_permissions access
                        WHERE access.user_id = :userId
                          AND access.target_process_instance_id = task.process_instance_id
                          AND access.permissions::text[] @> ARRAY[:permission]
                    )
              )
            -- Deadlines take precedence; otherwise tasks waiting the longest are shown first.
            ORDER BY task.deadline ASC NULLS LAST, task.started ASC, task.id ASC
            """, nativeQuery = true)
    List<ProcessInstanceTaskEntity> findDashboardTasks(@Param("userId") String userId,
                                                       @Param("statuses") Collection<Short> statuses,
                                                       @Param("hasSystemAccess") boolean hasSystemAccess,
                                                       @Param("permission") String permission,
                                                       Pageable pageable);

    @Query(value = """
            SELECT COUNT(*) AS "totalCount",
                   COUNT(*) FILTER (WHERE task.deadline IS NOT NULL AND task.deadline < :now) AS "overdueCount"
            FROM process_instance_tasks task
            WHERE (task.assigned_user_id = :userId
                   -- Deputies take over the tasks of the people they currently represent.
                   OR task.assigned_user_id IN (SELECT deputy.original_user_id
                                                FROM v_user_is_recursively_deputy_for deputy
                                                WHERE deputy.deputy_user_id = :userId))
              AND task.status in (:statuses)
              AND (
                    :hasSystemAccess = true
                    OR EXISTS (
                        SELECT 1
                        FROM v_user_process_instance_access_permissions access
                        WHERE access.user_id = :userId
                          AND access.target_process_instance_id = task.process_instance_id
                          AND access.permissions::text[] @> ARRAY[:permission]
                    )
              )
            """, nativeQuery = true)
    DashboardTaskCountsProjection getDashboardTaskCounts(@Param("userId") String userId,
                                                          @Param("statuses") Collection<Short> statuses,
                                                          @Param("hasSystemAccess") boolean hasSystemAccess,
                                                          @Param("permission") String permission,
                                                          @Param("now") Instant now);

    @Query(
            value = """
                    SELECT distinct on (process_node_id) * from process_instance_tasks where process_instance_id = :processInstanceId order by process_node_id, started desc;
                    """,
            nativeQuery = true
    )
    List<ProcessInstanceTaskEntity> getLatestTasksByProcessInstanceId(@Param("processInstanceId") Long processInstanceId);

    long countAllByStatusIs(ProcessTaskStatus status);

    /**
     * Counts the open tasks of real instances. The statuses are literals, because Postgres can only match them to the
     * partial index {@code idx_process_instance_tasks_open_status} if they are known when the query is planned.
     */
    @Nonnull
    @Query(value = """
            SELECT task.status AS status, COUNT(*) AS total
            FROM process_instance_tasks task
            JOIN process_instances instance ON instance.id = task.process_instance_id
            WHERE task.status IN (0, 1, 6, 7, 8, 9, 11)
              AND instance.created_for_test_claim_id IS NULL
            GROUP BY task.status
            """, nativeQuery = true)
    List<ProcessTaskStatusCountProjection> countOpenTasksOfRealInstancesByStatus();

    /** Reports that the calling backend still runs these tasks. */
    @Modifying
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @Query(value = "UPDATE process_instance_tasks SET execution_heartbeat = :now WHERE id IN (:ids) AND status = 11", nativeQuery = true)
    void renewExecutionHeartbeats(@Nonnull @Param("ids") Collection<Long> ids, @Nonnull @Param("now") Instant now);

    /** The status is a literal for the partial index, see {@link #countOpenTasksOfRealInstancesByStatus}. */
    @Nonnull
    @Query(value = """
            SELECT id FROM process_instance_tasks
            WHERE status = 11 AND COALESCE(execution_heartbeat, started) < :lastExpectedHeartbeat
            ORDER BY id
            """, nativeQuery = true)
    List<Long> findInterruptedExecutionIds(@Nonnull @Param("lastExpectedHeartbeat") Instant lastExpectedHeartbeat);
}
