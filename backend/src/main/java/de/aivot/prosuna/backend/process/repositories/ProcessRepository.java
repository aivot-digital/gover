package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import jakarta.annotation.Nonnull;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProcessRepository extends JpaRepository<ProcessEntity, Integer>, JpaSpecificationExecutor<ProcessEntity> {
    // Native FOR UPDATE: PESSIMISTIC_WRITE renders FOR NO KEY UPDATE on PostgreSQL, which lets the foreign-key check of
    // a new process instance (FOR KEY SHARE) through. FOR UPDATE makes that insert wait until the transaction ends.
    // Return only the ID so acquiring the lock does not cache a potentially stale entity.
    @Query(value = "SELECT id FROM processes WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<Integer> lockById(@Param("id") Integer id);

    /**
     * Limits recent dashboard processes in the database for both system-wide and effective domain-scoped access.
     */
    @Query(value = """
            SELECT p.*
            FROM processes p
            WHERE :hasSystemAccess = true
               OR EXISTS (
                    SELECT 1
                    FROM v_user_process_access_permissions access
                    WHERE access.user_id = :userId
                      AND access.target_process_id = p.id
                      AND access.permissions::text[] @> ARRAY[:permission]
               )
            ORDER BY p.updated DESC
            """, nativeQuery = true)
    List<ProcessEntity> findDashboardProcesses(@Param("userId") String userId,
                                               @Param("hasSystemAccess") boolean hasSystemAccess,
                                               @Param("permission") String permission,
                                               Pageable pageable);

    @Query(
            value = "SELECT DISTINCT p.target_process_id FROM v_user_process_access_permissions p WHERE p.user_id = :userId AND p.target_process_id IS NOT NULL AND p.permissions::text[] @> ARRAY[:permission]",
            nativeQuery = true
    )
    List<Integer> getProcessIdsWithPermission(@Nonnull @Param("userId") String userId,
                                              @Nonnull @Param("permission") String permission);

    @Query(
            value = "SELECT EXISTS(SELECT 1 FROM v_user_process_access_permissions p WHERE p.user_id = :userId AND p.target_process_id = :processId AND p.permissions::text[] @> ARRAY[:permission])",
            nativeQuery = true
    )
    boolean hasPermission(@Nonnull @Param("userId") String userId,
                          @Nonnull @Param("processId") Integer processId,
                          @Nonnull @Param("permission") String permission);

    @Query(
            value = "SELECT EXISTS(SELECT 1 FROM v_user_process_access_permissions p WHERE p.user_id = :userId AND p.target_process_id IS NOT NULL AND p.permissions::text[] @> ARRAY[:permission])",
            nativeQuery = true
    )
    boolean hasPermissionInAnyProcess(@Nonnull @Param("userId") String userId,
                                      @Nonnull @Param("permission") String permission);

    Optional<ProcessEntity> findByAccessKey(UUID accessKey);

    Optional<ProcessEntity> findBySlug(@Nonnull String slug);

    boolean existsBySlug(@Nonnull String slug);

    boolean existsBySlugAndIdIsNot(@Nonnull String slug, @Nonnull Integer id);

    long countByPublishedVersionIsNotNull();

    boolean existsByDepartmentId(@Nonnull Integer departmentId);

    long countByDepartmentId(@Nonnull Integer departmentId);
}
