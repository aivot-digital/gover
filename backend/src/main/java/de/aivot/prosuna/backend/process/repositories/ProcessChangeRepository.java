package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.process.entities.ProcessChangeEntity;
import de.aivot.prosuna.backend.process.projections.ProcessChangeTableSizeProjection;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.util.List;

/**
 * Read-only on purpose: only database triggers write the change history. JpaRepository would expose save and delete
 * methods.
 */
public interface ProcessChangeRepository extends Repository<ProcessChangeEntity, Long> {
    /**
     * Measures the tables of the change history. The size functions read catalog data, so this stays cheap however
     * large the history grows.
     */
    @Query(value = """
            select relation::text as "tableName", pg_total_relation_size(relation) as "bytes"
            from unnest(array ['process_changes', 'process_change_seals', 'process_change_seal_queue']::regclass[]) relation
            """, nativeQuery = true)
    List<ProcessChangeTableSizeProjection> measureTableSizes();
}
