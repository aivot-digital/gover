package de.aivot.prosuna.backend.process.repositories;

import de.aivot.prosuna.backend.process.entities.FileNumberCounterEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FileNumberCounterRepository extends JpaRepository<FileNumberCounterEntity, String> {
}
