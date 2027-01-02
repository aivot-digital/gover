package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceEventType;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProcessInstanceHistoryEventRepository extends JpaRepository<ProcessInstanceEventEntity, Long>, JpaSpecificationExecutor<ProcessInstanceEventEntity> {
    /** Waits for the instance lock like {@link ProcessInstanceAttachmentSetRepository#save}. */
    @Nonnull
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    <S extends ProcessInstanceEventEntity> S save(@Nonnull S entity);

    boolean existsByProcessInstanceIdAndEventTypeAndIdGreaterThan(
            @Nonnull Long instanceId, @Nonnull ProcessInstanceEventType eventType, @Nonnull Long id);

    @Nonnull
    List<ProcessInstanceEventEntity> findAllByProcessInstanceIdAndEventType(
            @Nonnull Long instanceId, @Nonnull ProcessInstanceEventType eventType);

    long countByProcessInstanceTaskIdAndTitle(@Nullable Long taskId, @Nonnull String title);

    @Nonnull
    Optional<ProcessInstanceEventEntity> findFirstByProcessInstanceTaskIdOrderByIdDesc(@Nullable Long taskId);

    @Nonnull
    List<ProcessInstanceEventEntity> findAllByProcessInstanceTaskIdAndIdGreaterThanAndTitleIn(
            @Nullable Long taskId, @Nonnull Long id, @Nonnull Collection<String> titles);

    @Nonnull
    Optional<ProcessInstanceEventEntity> findFirstByProcessInstanceIdAndEventTypeOrderByTimestampDescIdDesc(
            @Nonnull Long instanceId, @Nonnull ProcessInstanceEventType eventType);
}
