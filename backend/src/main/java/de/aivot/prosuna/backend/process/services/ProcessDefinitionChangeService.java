package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.lib.services.ReadEntityService;
import de.aivot.prosuna.backend.process.entities.ProcessChangeEntity;
import de.aivot.prosuna.backend.process.repositories.ProcessChangeRepository;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Reads the change history of process models. Entries are written only by database triggers and cannot be changed.
 */
@Service
public class ProcessDefinitionChangeService implements ReadEntityService<ProcessChangeEntity, Long> {

    private final ProcessChangeRepository processDefinitionChangeRepository;

    @Autowired
    public ProcessDefinitionChangeService(ProcessChangeRepository processDefinitionChangeRepository) {
        this.processDefinitionChangeRepository = processDefinitionChangeRepository;
    }

    @Nullable
    @Override
    public Page<ProcessChangeEntity> performList(@Nonnull Pageable pageable,
                                                 @Nullable Specification<ProcessChangeEntity> specification,
                                                 @Nullable Filter<ProcessChangeEntity> filter) throws ResponseException {
        return processDefinitionChangeRepository.findAll(specification, pageable);
    }

    @Nonnull
    @Override
    public Optional<ProcessChangeEntity> retrieve(@Nonnull Long id) throws ResponseException {
        return processDefinitionChangeRepository.findById(id);
    }

    @Nonnull
    @Override
    public Optional<ProcessChangeEntity> retrieve(@Nonnull Specification<ProcessChangeEntity> specification) throws ResponseException {
        return processDefinitionChangeRepository.findOne(specification);
    }

    @Override
    public boolean exists(@Nonnull Long id) {
        return processDefinitionChangeRepository.existsById(id);
    }

    @Override
    public boolean exists(@Nonnull Specification<ProcessChangeEntity> specification) {
        return processDefinitionChangeRepository.exists(specification);
    }
}
