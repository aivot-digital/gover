package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface PublishedTriggerRepository extends Repository<ProcessNodeEntity, Integer> {
    record Option(@Nonnull Integer id, @Nonnull String processName, @Nonnull Integer processVersion,
                  @Nonnull String name, @Nullable String description, @Nullable String icon) {
    }

    // Before creation there is no instance ID. Use the grants for new instances of this exact version,
    // including the owning department and the version's team and department presets.
    String AVAILABLE = """
            FROM process_nodes n
            JOIN processes p ON p.id = n.process_id AND p.published_version = n.process_version
            WHERE n.process_node_definition_key = :definitionKey
              AND n.process_node_definition_version = :majorVersion
              AND (:systemAccess OR EXISTS (
                  SELECT 1 FROM v_potential_process_instance_access a
                  WHERE a.process_id = n.process_id AND a.process_version = n.process_version
                    AND a.user_id = :userId AND a.user_is_enabled
                    AND :permission = ANY(a.permissions)
              ))
            """;

    @Query(value = "SELECT EXISTS(SELECT 1 " + AVAILABLE + " AND n.id = :nodeId)", nativeQuery = true)
    boolean isAvailable(@Nonnull @Param("definitionKey") String definitionKey,
                        @Nonnull @Param("majorVersion") Integer majorVersion,
                        @Nonnull @Param("nodeId") Integer nodeId,
                        @Nonnull @Param("userId") String userId,
                        @Nonnull @Param("permission") String permission,
                        @Param("systemAccess") boolean systemAccess);

    // Match version labels literally. A shared version prefix or a number in a title would otherwise
    // produce fuzzy hits for unrelated versions. Compare pg_trgm's score and threshold as real.
    String MATCHING = """
            FROM (
                SELECT n.id, p.internal_title, n.process_version, COALESCE(NULLIF(n.name, ''), :defaultName) AS name,
                       n.description, n.configuration,
                       CASE WHEN :search = '' THEN TRUE
                            WHEN LOWER(:search) ~ '^version [0-9]+$' THEN LOWER(:search) = CONCAT('version ', n.process_version)
                            ELSE POSITION(LOWER(:search) IN LOWER(CONCAT_WS(' ', p.internal_title,
                                COALESCE(NULLIF(n.name, ''), :defaultName), n.description, 'Version', n.process_version))) > 0 END AS direct_match,
                       CASE WHEN :search = '' OR LOWER(:search) LIKE 'version %' THEN 0
                            ELSE word_similarity(:search, CONCAT_WS(' ', p.internal_title,
                                COALESCE(NULLIF(n.name, ''), :defaultName), n.description)) END AS similarity
            """ + AVAILABLE + """
            ) candidates
            WHERE direct_match OR similarity > CAST(0.1 AS real)
            """;

    @Query(value = """
            SELECT id, internal_title, process_version, name, description, jsonb_extract_path_text(configuration, 'icon', 'value')
            """ + MATCHING + " ORDER BY direct_match DESC, similarity DESC, internal_title, name, id",
            countQuery = "SELECT COUNT(*) " + MATCHING, nativeQuery = true)
    @Nonnull
    Page<Option> findAvailable(@Nonnull @Param("definitionKey") String definitionKey,
                               @Nonnull @Param("majorVersion") Integer majorVersion,
                               @Nonnull @Param("defaultName") String defaultName,
                               @Nonnull @Param("userId") String userId,
                               @Nonnull @Param("permission") String permission,
                               @Param("systemAccess") boolean systemAccess,
                               @Nonnull @Param("search") String search,
                               @Nonnull Pageable pageable);
}
