package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.models.ProcessInterventionAttachmentProjection;
import jakarta.annotation.Nonnull;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ProcessInstanceAttachmentSetRepository extends JpaRepository<ProcessInstanceAttachmentSetEntity, Integer>, JpaSpecificationExecutor<ProcessInstanceAttachmentSetEntity> {
    @Nonnull
    @Query("""
            SELECT e.processInstanceId AS processInstanceId, e.details AS details, u.fullName AS actor
            FROM ProcessInstanceEventEntity e
            LEFT JOIN UserEntity u ON u.id = e.triggeringUserId
            WHERE e.processInstanceId IN :instanceIds
              AND e.eventType IN (InstanceLocked, InstanceUnlocked, InstanceTerminated)
            """)
    List<ProcessInterventionAttachmentProjection> findInterventions(@Nonnull @Param("instanceIds") List<Long> instanceIds);

    List<ProcessInstanceAttachmentSetEntity> findAllByProcessInstanceId(Long processInstanceId);

    List<ProcessInstanceAttachmentSetEntity> findAllByProcessInstanceIdAndProcessInstanceTaskId(Long processInstanceId,
                                                                                               Long processInstanceTaskId);

    List<ProcessInstanceAttachmentSetEntity> findAllByProcessInstanceIdAndDataKey(Long processInstanceId,
                                                                                   String dataKey);

    Optional<ProcessInstanceAttachmentSetEntity> findFirstByProcessInstanceIdAndProcessInstanceTaskIdAndDataKeyOrderByIdDesc(Long processInstanceId,
                                                                                                                              Long processInstanceTaskId,
                                                                                                                              String dataKey);
}
