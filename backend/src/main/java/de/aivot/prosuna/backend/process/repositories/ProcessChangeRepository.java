package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.process.entities.ProcessChangeEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.repository.Repository;

import java.util.Optional;

/**
 * Read-only on purpose: only database triggers write the change history. JpaRepository and JpaSpecificationExecutor
 * would expose save, update and delete methods, so the read methods are declared individually.
 */
public interface ProcessChangeRepository extends Repository<ProcessChangeEntity, Long> {
    Optional<ProcessChangeEntity> findById(Long id);

    boolean existsById(Long id);

    Optional<ProcessChangeEntity> findOne(Specification<ProcessChangeEntity> specification);

    Page<ProcessChangeEntity> findAll(Specification<ProcessChangeEntity> specification, Pageable pageable);

    boolean exists(Specification<ProcessChangeEntity> specification);
}
