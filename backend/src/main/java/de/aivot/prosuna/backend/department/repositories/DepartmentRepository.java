package de.aivot.prosuna.backend.department.repositories;

import de.aivot.prosuna.backend.department.entities.DepartmentEntity;
import jakarta.annotation.Nonnull;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

public interface DepartmentRepository extends JpaRepository<DepartmentEntity, Integer>, JpaSpecificationExecutor<DepartmentEntity> {
    @Nonnull
    List<DepartmentEntity> findAllByParentDepartmentId(@Nonnull Integer parentDepartmentId);
}
