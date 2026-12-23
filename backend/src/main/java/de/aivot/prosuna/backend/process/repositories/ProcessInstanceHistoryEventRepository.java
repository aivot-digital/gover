package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceEventType;
import jakarta.annotation.Nonnull;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;

public interface ProcessInstanceHistoryEventRepository extends JpaRepository<ProcessInstanceEventEntity, Long>, JpaSpecificationExecutor<ProcessInstanceEventEntity> {
    boolean existsByProcessInstanceIdAndEventTypeAndIdGreaterThan(
            @Nonnull Long instanceId, @Nonnull ProcessInstanceEventType eventType, @Nonnull Long id);

    @Nonnull
    Optional<ProcessInstanceEventEntity> findFirstByProcessInstanceIdAndEventTypeOrderByTimestampDescIdDesc(
            @Nonnull Long instanceId, @Nonnull ProcessInstanceEventType eventType);
}
