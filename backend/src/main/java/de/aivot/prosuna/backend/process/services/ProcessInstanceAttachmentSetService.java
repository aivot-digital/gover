package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.lib.services.ReadEntityService;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ProcessInstanceAttachmentSetService implements ReadEntityService<ProcessInstanceAttachmentSetEntity, Integer> {
    private final ProcessInstanceAttachmentSetRepository repository;

    public ProcessInstanceAttachmentSetService(ProcessInstanceAttachmentSetRepository repository) {
        this.repository = repository;
    }

    @Nonnull
    public ProcessInstanceAttachmentSetEntity create(@Nonnull ProcessInstanceAttachmentSetEntity entity) throws ResponseException {
        entity.setId(null);
        return ScriptChangeGuard.save(() -> repository.save(entity));
    }

    @Nullable
    @Override
    public Page<ProcessInstanceAttachmentSetEntity> performList(@Nonnull Pageable pageable,
                                                                @Nullable Specification<ProcessInstanceAttachmentSetEntity> specification,
                                                                @Nullable Filter<ProcessInstanceAttachmentSetEntity> filter) throws ResponseException {
        return repository.findAll(specification, pageable);
    }

    @Nonnull
    @Override
    public Optional<ProcessInstanceAttachmentSetEntity> retrieve(@Nonnull Integer id) throws ResponseException {
        return repository.findById(id);
    }

    @Nonnull
    @Override
    public Optional<ProcessInstanceAttachmentSetEntity> retrieve(@Nonnull Specification<ProcessInstanceAttachmentSetEntity> specification) throws ResponseException {
        return repository.findOne(specification);
    }

    // Taskless sets also include trigger uploads. Only the intervention event identifies the actual source.
    public void populateInterventions(@Nonnull List<ProcessInstanceAttachmentSetEntity> sets) {
        var taskless = sets.stream().filter(set -> set.getProcessInstanceTaskId() == null)
                .collect(Collectors.toMap(ProcessInstanceAttachmentSetEntity::getId, Function.identity()));
        if (taskless.isEmpty()) {
            return;
        }

        var instanceIds = taskless.values().stream().map(ProcessInstanceAttachmentSetEntity::getProcessInstanceId).distinct().toList();
        for (var event : repository.findInterventions(instanceIds)) {
            if (event.getDetails().get("attachmentSetId") instanceof Number id) {
                var set = taskless.get(id.intValue());
                if (set != null && set.getProcessInstanceId().equals(event.getProcessInstanceId())) {
                    set.setIntervention(new ProcessInstanceAttachmentSetEntity.Intervention(event.getActor()));
                }
            }
        }
    }

    @Nonnull
    public List<ProcessInstanceAttachmentSetEntity> findAllByProcessInstanceIdAndTaskId(@Nonnull Long processInstanceId,
                                                                                        @Nonnull Long processInstanceTaskId) {
        return repository.findAllByProcessInstanceIdAndProcessInstanceTaskId(processInstanceId, processInstanceTaskId);
    }

    @Nonnull
    public List<ProcessInstanceAttachmentSetEntity> findAllByProcessInstanceIdAndDataKey(@Nonnull Long processInstanceId,
                                                                                         @Nonnull String dataKey) {
        return repository.findAllByProcessInstanceIdAndDataKey(processInstanceId, dataKey);
    }

    @Nonnull
    public Optional<ProcessInstanceAttachmentSetEntity> retrieveLatestByProcessInstanceIdAndTaskIdAndDataKey(@Nonnull Long processInstanceId,
                                                                                                             @Nonnull Long processInstanceTaskId,
                                                                                                             @Nonnull String dataKey) {
        return repository.findFirstByProcessInstanceIdAndProcessInstanceTaskIdAndDataKeyOrderByIdDesc(
                processInstanceId,
                processInstanceTaskId,
                dataKey
        );
    }

    @Override
    public boolean exists(@Nonnull Integer id) {
        return repository.existsById(id);
    }

    @Override
    public boolean exists(@Nonnull Specification<ProcessInstanceAttachmentSetEntity> specification) {
        return repository.exists(specification);
    }
}
