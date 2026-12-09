package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.projections.ProcessVersionStatusCountProjection;
import jakarta.annotation.Nonnull;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ProcessVersionRepository extends JpaRepository<ProcessVersionEntity, ProcessVersionEntityId>, JpaSpecificationExecutor<ProcessVersionEntity> {
    @Query(value = """
            SELECT max(process_version) from process_versions where process_id = :processDefinitionId;
            """, nativeQuery = true)
    Optional<Integer> maxVersionForProcessDefinition(@Param("processDefinitionId") Integer processDefinitionId);

    /**
     * The number for a new version of the process, which never reuses the number of a deleted version.
     */
    @Query(value = "SELECT fun_next_process_version(:processId)", nativeQuery = true)
    int nextVersionForProcess(@Param("processId") Integer processId);

    long countAllByStatusIs(ProcessVersionStatus status);

    boolean existsByProcessIdAndStatus(Integer processId, ProcessVersionStatus status);

    @Query(value = """
            SELECT count(*) from process_versions pv
                        JOIN process_nodes pn on pv.process_id = pn.process_id and pv.process_version = pn.process_version
                        WHERE pv.status = :processVersionStatus AND pn.data_key = :s;
            """, nativeQuery = true)
    long countAllByStatusIsAndHasNode(ProcessVersionStatus processVersionStatus, String s);

    @Nonnull
    @Query("select version.status as status, count(version) as total from ProcessVersionEntity version group by version.status")
    List<ProcessVersionStatusCountProjection> countByStatus();
}
