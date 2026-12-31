package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.process.dtos.ProcessAssignmentOptionDTO;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.projections.DashboardActivityBucketProjection;
import de.aivot.prosuna.backend.process.projections.DashboardInstanceCountsProjection;
import de.aivot.prosuna.backend.process.projections.ProcessActivityProjection;
import de.aivot.prosuna.backend.process.projections.ProcessInstanceStatusCountProjection;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProcessInstanceRepository extends JpaRepository<ProcessInstanceEntity, Long>, JpaSpecificationExecutor<ProcessInstanceEntity> {
    // All ACL mutations and staff assignments lock the owning instance before checking rights.
    // Return only the ID so acquiring the lock does not cache a potentially stale entity.
    @Query(value = "SELECT id FROM process_instances WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<Long> lockAccessById(@Param("id") Long id);

    boolean existsByIdAndStatusAndKeepUntilAfter(@Nonnull Long id, @Nonnull ProcessInstanceStatus status, @Nonnull Instant now);

    boolean existsByIdAndStatus(@Nonnull Long id, @Nonnull ProcessInstanceStatus status);

    List<ProcessInstanceEntity> findAllByStatus(ProcessInstanceStatus status);

    Optional<ProcessInstanceEntity> findByAccessKey(String accessKey);

    Optional<ProcessInstanceEntity> findByInboundReference(String inboundReference);

    boolean existsByInboundReference(String inboundReference);

    List<ProcessInstanceEntity> findAllByStatusInAndKeepUntilLessThanEqual(@Nonnull Collection<ProcessInstanceStatus> statuses,
                                                                         Instant keepUntil,
                                                                         Pageable pageable);

    long countByStatusInAndKeepUntilLessThanEqual(@Nonnull Collection<ProcessInstanceStatus> statuses,
                                                Instant keepUntil);

    List<ProcessInstanceEntity> findAllByCreatedForTestClaimId(Integer createdForTestClaimId);

    List<ProcessInstanceEntity> findAllByProcessId(Integer processId);

    boolean existsByProcessId(Integer processId);

    long countAllByStatusIn(Collection<ProcessInstanceStatus> statuses);

    long countByAssignedUserIdAndStatusIn(String assignedUserId, Collection<ProcessInstanceStatus> statuses);

    boolean existsByCaseNumber(String caseNumber);

    @Query(
            value = "SELECT EXISTS(SELECT 1 FROM v_user_process_instance_access_permissions p WHERE p.user_id = :userId AND p.target_process_instance_id = :processInstanceId AND p.permissions::text[] @> ARRAY[:permission])",
            nativeQuery = true
    )
    boolean hasPermission(@Param("userId") String userId,
                          @Param("processInstanceId") Long processInstanceId,
                          @Param("permission") String permission);

    // Same grants as hasPermission for several users at once. "= ANY" matches like "@>" and also runs on H2 in tests.
    @Query(value = """
            SELECT DISTINCT p.user_id
            FROM v_user_process_instance_access_permissions p
            WHERE p.user_id IN (:userIds)
              AND p.target_process_instance_id = :processInstanceId
              AND :permission = ANY(p.permissions)
            """, nativeQuery = true)
    List<String> findUserIdsWithPermission(@Nonnull @Param("userIds") Collection<String> userIds,
                                           @Nonnull @Param("processInstanceId") Long processInstanceId,
                                           @Nonnull @Param("permission") String permission);

    // Match own rights to the same source as the effective instance grant. A right held in
    // another domain must not turn deputy-only access to this instance into assignable access.
    @Query(value = """
            SELECT EXISTS(
                SELECT 1
                FROM v_user_process_instance_access_permissions access
                JOIN v_user_domain_permissions domain_access
                  ON domain_access.user_id = access.user_id
                 AND (domain_access.department_id = access.via_source_department_id
                      OR domain_access.team_id = access.via_source_team_id)
                WHERE access.user_id = :userId
                  AND access.target_process_instance_id = :processInstanceId
                  AND access.permissions::text[] @> ARRAY[:permission]
                  AND domain_access.direct_permissions::text[] @> ARRAY[:permission]
            )
            """, nativeQuery = true)
    boolean hasPermissionWithoutDeputies(@Nonnull @Param("userId") String userId,
                                         @Nonnull @Param("processInstanceId") Long processInstanceId,
                                         @Nonnull @Param("permission") String permission);

    // A manual assignment node can select a recipient only through their own membership
    // in the same department or team that grants access to the running instance.
    @Query(value = """
            SELECT u.id, u.full_name AS name, u.email
            FROM users u
            WHERE u.enabled AND NOT u.deleted_in_idp
              AND (CAST(:userId AS varchar) IS NULL OR u.id = :userId)
              AND EXISTS (
                  SELECT 1
                  FROM v_user_process_instance_access_permissions access
                  JOIN v_user_domain_permissions membership
                    ON membership.user_id = access.user_id
                   AND (membership.department_id = access.via_source_department_id
                        OR membership.team_id = access.via_source_team_id)
                  WHERE access.user_id = u.id
                    AND access.target_process_instance_id = :instanceId
                    AND membership.is_direct_member
                    AND :permission = ANY(membership.direct_permissions)
                    AND :permission = ANY(access.permissions)
              )
            ORDER BY u.full_name, u.id
            """, nativeQuery = true)
    List<ProcessAssignmentOptionDTO> findManualInstanceAssignmentOptions(@Nonnull @Param("instanceId") Long instanceId,
                                                                        @Nonnull @Param("permission") String permission,
                                                                        @Nullable @Param("userId") String userId);

    @Query(
            value = "SELECT DISTINCT p.target_process_instance_id FROM v_user_process_instance_access_permissions p WHERE p.user_id = :userId AND p.target_process_instance_id IS NOT NULL AND p.permissions::text[] @> ARRAY[:permission]",
            nativeQuery = true
    )
    List<Long> getProcessInstanceIdsWithPermission(@Param("userId") String userId,
                                                   @Param("permission") String permission);

    @Query(
            value = "SELECT EXISTS(SELECT 1 FROM v_user_process_instance_access_permissions p WHERE p.user_id = :userId AND p.target_process_instance_id IS NOT NULL AND p.permissions::text[] @> ARRAY[:permission])",
            nativeQuery = true
    )
    boolean hasPermissionInAnyProcessInstance(@Param("userId") String userId,
                                              @Param("permission") String permission);

    @Query(value = """
            WITH periods AS (
                SELECT generate_series(
                    CAST(:firstPeriodStart AS date),
                    CAST(:lastPeriodStart AS date),
                    make_interval(days => :bucketDays)
                ) AS period_start
            ),
            accessible_instances AS MATERIALIZED (
                -- Keep the materialized access set narrow; instance payloads can be large and are irrelevant here.
                SELECT instance.id, instance.status, instance.started, instance.finished
                FROM process_instances instance
                WHERE instance.created_for_test_claim_id IS NULL
                  AND (instance.started >= :firstPeriodStart OR instance.finished >= :firstPeriodStart)
                  AND (
                        :hasSystemAccess = true
                        OR EXISTS (
                            SELECT 1
                            FROM v_user_process_instance_access_permissions access
                            WHERE access.user_id = :userId
                              AND access.target_process_instance_id = instance.id
                              AND access.permissions::text[] @> ARRAY[:permission]
                        )
                  )
            )
            SELECT periods.period_start::date AS "periodStart",
                   COUNT(DISTINCT instance.id) FILTER (
                       WHERE instance.started >= periods.period_start
                         AND instance.started < periods.period_start + make_interval(days => :bucketDays)
                   ) AS "startedCount",
                   COUNT(DISTINCT instance.id) FILTER (
                       WHERE instance.status = :completedStatus
                         AND instance.finished >= periods.period_start
                         AND instance.finished < periods.period_start + make_interval(days => :bucketDays)
                   ) AS "completedCount"
            FROM periods
            LEFT JOIN accessible_instances instance
              ON (instance.started >= periods.period_start AND instance.started < periods.period_start + make_interval(days => :bucketDays))
              OR (instance.finished >= periods.period_start AND instance.finished < periods.period_start + make_interval(days => :bucketDays))
            GROUP BY periods.period_start
            ORDER BY periods.period_start
            """, nativeQuery = true)
    List<DashboardActivityBucketProjection> getDashboardActivity(@Param("userId") String userId,
                                                                 @Param("hasSystemAccess") boolean hasSystemAccess,
                                                                 @Param("permission") String permission,
                                                                 @Param("completedStatus") int completedStatus,
                                                                 @Param("firstPeriodStart") LocalDate firstPeriodStart,
                                                                 @Param("lastPeriodStart") LocalDate lastPeriodStart,
                                                                 @Param("bucketDays") int bucketDays);

    @Query(value = """
            SELECT COUNT(*)
            FROM process_instances instance
            WHERE instance.created_for_test_claim_id IS NULL
              AND instance.status IN (:activeStatuses)
              AND (
                    :hasSystemAccess = true
                    OR EXISTS (
                        SELECT 1
                        FROM v_user_process_instance_access_permissions access
                        WHERE access.user_id = :userId
                          AND access.target_process_instance_id = instance.id
                          AND access.permissions::text[] @> ARRAY[:permission]
                    )
              )
            """, nativeQuery = true)
    long countActiveDashboardInstances(@Param("userId") String userId,
                                       @Param("hasSystemAccess") boolean hasSystemAccess,
                                       @Param("permission") String permission,
                                       @Param("activeStatuses") Collection<Integer> activeStatuses);

    @Query(value = """
            SELECT instance.*
            FROM process_instances instance
            WHERE instance.assigned_user_id = :userId
              AND instance.status IN (:statuses)
              AND (
                    :hasSystemAccess = true
                    OR EXISTS (
                        SELECT 1
                        FROM v_user_process_instance_access_permissions access
                        WHERE access.user_id = :userId
                          AND access.target_process_instance_id = instance.id
                          AND access.permissions::text[] @> ARRAY[:permission]
                    )
              )
            -- Deadlines take precedence; otherwise instances waiting the longest are shown first.
            ORDER BY instance.deadline ASC NULLS LAST, instance.started ASC, instance.id ASC
            """, nativeQuery = true)
    List<ProcessInstanceEntity> findDashboardInstances(@Param("userId") String userId,
                                                       @Param("statuses") Collection<Integer> statuses,
                                                       @Param("hasSystemAccess") boolean hasSystemAccess,
                                                       @Param("permission") String permission,
                                                       Pageable pageable);

    @Query(value = """
            SELECT COUNT(*) AS "totalCount",
                   COUNT(*) FILTER (WHERE instance.deadline IS NOT NULL AND instance.deadline < :now) AS "overdueCount"
            FROM process_instances instance
            WHERE instance.assigned_user_id = :userId
              AND instance.status IN (:statuses)
              AND (
                    :hasSystemAccess = true
                    OR EXISTS (
                        SELECT 1
                        FROM v_user_process_instance_access_permissions access
                        WHERE access.user_id = :userId
                          AND access.target_process_instance_id = instance.id
                          AND access.permissions::text[] @> ARRAY[:permission]
                    )
              )
            """, nativeQuery = true)
    DashboardInstanceCountsProjection getDashboardInstanceCounts(@Param("userId") String userId,
                                                                 @Param("statuses") Collection<Integer> statuses,
                                                                 @Param("hasSystemAccess") boolean hasSystemAccess,
                                                                 @Param("permission") String permission,
                                                                 @Param("now") Instant now);

    /**
     * Reads the highest increment used for the already rendered static parts of a case number template.
     *
     * <p>Match the rendered prefix, suffix and counter width across the whole instance. A change in one of the
     * temporal placeholders starts a new counter for that combination.</p>
     */
    @Query(value = """
            SELECT MAX(CAST(SUBSTRING(case_number FROM :incrementStart FOR :padding) AS BIGINT))
            FROM process_instances
            WHERE CHAR_LENGTH(case_number) = :expectedLength
              AND LEFT(case_number, :prefixLength) = :prefix
              AND RIGHT(case_number, :suffixLength) = :suffix
              AND SUBSTRING(case_number FROM :incrementStart FOR :padding) ~ '^[0-9]+$'
            """, nativeQuery = true)
    Long getMaxCaseNumberIncrement(@Param("prefix") String prefix,
                                      @Param("suffix") String suffix,
                                      @Param("prefixLength") int prefixLength,
                                      @Param("suffixLength") int suffixLength,
                                      @Param("incrementStart") int incrementStart,
                                      @Param("padding") int padding,
                                      @Param("expectedLength") int expectedLength);

    /**
     * Serializes file number generation until the current transaction ends. File numbers may be shared between
     * instances and therefore have no unique constraint that could reject a concurrently generated duplicate.
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtext('prosuna.file-numbers'))", nativeQuery = true)
    Integer lockFileNumberGeneration();

    /**
     * Reads the highest counter among all assigned file numbers that match the rendered static parts of a file number
     * template, analogous to {@link #getMaxCaseNumberIncrement}.
     */
    @Query(value = """
            SELECT MAX(CAST(SUBSTRING(assigned.file_number FROM :prefixLength + 1 FOR :width) AS BIGINT))
            FROM process_instances, UNNEST(assigned_file_numbers) AS assigned(file_number)
            WHERE CHAR_LENGTH(assigned.file_number) = :expectedLength
              AND LEFT(assigned.file_number, :prefixLength) = :prefix
              AND RIGHT(assigned.file_number, :suffixLength) = :suffix
              AND SUBSTRING(assigned.file_number FROM :prefixLength + 1 FOR :width) ~ '^[0-9]+$'
            """, nativeQuery = true)
    Long getMaxFileNumberIncrement(@Param("prefix") String prefix,
                                   @Param("suffix") String suffix,
                                   @Param("prefixLength") int prefixLength,
                                   @Param("suffixLength") int suffixLength,
                                   @Param("width") int width,
                                   @Param("expectedLength") int expectedLength);

    /** Reads the highest assigned file number that consists only of digits, the counter of serial file numbers. */
    @Query(value = """
            SELECT MAX(CAST(assigned.file_number AS BIGINT))
            FROM process_instances, UNNEST(assigned_file_numbers) AS assigned(file_number)
            WHERE assigned.file_number ~ '^[0-9]{1,18}$'
            """, nativeQuery = true)
    Long getMaxSerialFileNumber();

    @Nonnull
    @Query("""
            select instance.status as status, count(instance) as total
            from ProcessInstanceEntity instance
            where instance.createdForTestClaimId is null and instance.status in :statuses
            group by instance.status
            """)
    List<ProcessInstanceStatusCountProjection> countRealInstancesByStatus(
            @Nonnull @Param("statuses") Collection<ProcessInstanceStatus> statuses);

    @Nonnull
    @Query("""
            select instance.status as status, count(instance) as total
            from ProcessInstanceEntity instance
            where instance.createdForTestClaimId is null
              and (:processId is null or instance.processId = :processId)
            group by instance.status
            """)
    List<ProcessInstanceStatusCountProjection> countCurrentInstances(@Nullable @Param("processId") Integer processId);

    // Count starts and endings independently so each can use its own date index. The connection's
    // time zone is the application time zone, including on days with a daylight saving transition.
    @Nonnull
    @Query(value = """
            WITH events AS (
                SELECT started AS event_time, true AS is_start, status
                FROM process_instances
                WHERE created_for_test_claim_id IS NULL
                  AND (CAST(:processId AS integer) IS NULL OR process_id = :processId)
                  AND started >= CAST(:firstDay AS date) AND started < CAST(:lastDay AS date) + 1
                UNION ALL
                SELECT finished, false, status
                FROM process_instances
                WHERE created_for_test_claim_id IS NULL
                  AND (CAST(:processId AS integer) IS NULL OR process_id = :processId)
                  AND finished >= CAST(:firstDay AS date) AND finished < CAST(:lastDay AS date) + 1
                  AND status IN (:completed, :aborted)
            ), totals AS (
                SELECT date_trunc(:unit, event_time)::date AS period,
                       count(*) FILTER (WHERE is_start) AS started,
                       count(*) FILTER (WHERE is_start AND status = :running) AS still_running,
                       count(*) FILTER (WHERE NOT is_start AND status = :completed) AS completed,
                       count(*) FILTER (WHERE NOT is_start AND status = :aborted) AS aborted
                FROM events GROUP BY 1
            )
            SELECT greatest(day::date, :firstDay) AS "periodStart",
                   least((day + CAST('1 ' || :unit AS interval))::date - 1, :lastDay) AS "periodEnd",
                   coalesce(started, 0) AS started, coalesce(still_running, 0) AS "stillRunning",
                   coalesce(completed, 0) AS completed, coalesce(aborted, 0) AS aborted
            FROM generate_series(date_trunc(:unit, CAST(:firstDay AS timestamp)),
                                 CAST(:lastDay AS timestamp), CAST('1 ' || :unit AS interval)) AS days(day)
            LEFT JOIN totals ON period = day::date
            ORDER BY day
            """, nativeQuery = true)
    List<ProcessActivityProjection> getProcessActivity(@Nullable @Param("processId") Integer processId,
                                                       @Nonnull @Param("firstDay") LocalDate firstDay,
                                                       @Nonnull @Param("lastDay") LocalDate lastDay,
                                                       @Nonnull @Param("unit") String unit,
                                                       @Param("running") int running,
                                                       @Param("completed") int completed,
                                                       @Param("aborted") int aborted);
}
