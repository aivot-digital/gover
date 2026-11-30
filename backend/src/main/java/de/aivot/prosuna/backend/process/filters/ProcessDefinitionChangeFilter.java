package de.aivot.prosuna.backend.process.filters;

import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.process.entities.ProcessChangeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessChangeActorType;
import de.aivot.prosuna.backend.process.enums.ProcessChangeEntityType;
import de.aivot.prosuna.backend.process.enums.ProcessChangeOperation;
import de.aivot.prosuna.backend.utils.specification.SpecificationBuilder;
import jakarta.annotation.Nonnull;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;
import java.util.UUID;

public class ProcessDefinitionChangeFilter implements Filter<ProcessChangeEntity> {
    private Long id;
    private UUID changeSetId;
    private Integer processDefinitionId;
    private List<Integer> processDefinitionIds;
    private Integer processDefinitionVersion;
    private ProcessChangeEntityType entityType;
    private String entityKey;
    private ProcessChangeOperation operation;
    private ProcessChangeActorType actorType;
    private String actorId;

    public static ProcessDefinitionChangeFilter create() {
        return new ProcessDefinitionChangeFilter();
    }

    @Nonnull
    @Override
    public Specification<ProcessChangeEntity> build() {
        var builder = SpecificationBuilder
                .create(ProcessChangeEntity.class)
                .withEquals("id", id)
                .withEquals("changeSetId", changeSetId)
                .withEquals("processId", processDefinitionId)
                .withInList("processId", processDefinitionIds)
                .withEquals("processVersion", processDefinitionVersion)
                .withEquals("entityType", entityType)
                .withEquals("entityKey", entityKey)
                .withEquals("operation", operation)
                .withEquals("actorType", actorType)
                .withEquals("actorId", actorId);

        return builder.build();
    }

    public Long getId() {
        return id;
    }

    public ProcessDefinitionChangeFilter setId(Long id) {
        this.id = id;
        return this;
    }

    public UUID getChangeSetId() {
        return changeSetId;
    }

    public ProcessDefinitionChangeFilter setChangeSetId(UUID changeSetId) {
        this.changeSetId = changeSetId;
        return this;
    }

    public Integer getProcessDefinitionId() {
        return processDefinitionId;
    }

    public ProcessDefinitionChangeFilter setProcessDefinitionId(Integer processDefinitionId) {
        this.processDefinitionId = processDefinitionId;
        return this;
    }

    public List<Integer> getProcessDefinitionIds() {
        return processDefinitionIds;
    }

    public ProcessDefinitionChangeFilter setProcessDefinitionIds(List<Integer> processDefinitionIds) {
        this.processDefinitionIds = processDefinitionIds;
        return this;
    }

    public Integer getProcessDefinitionVersion() {
        return processDefinitionVersion;
    }

    public ProcessDefinitionChangeFilter setProcessDefinitionVersion(Integer processDefinitionVersion) {
        this.processDefinitionVersion = processDefinitionVersion;
        return this;
    }

    public ProcessChangeEntityType getEntityType() {
        return entityType;
    }

    public ProcessDefinitionChangeFilter setEntityType(ProcessChangeEntityType entityType) {
        this.entityType = entityType;
        return this;
    }

    public String getEntityKey() {
        return entityKey;
    }

    public ProcessDefinitionChangeFilter setEntityKey(String entityKey) {
        this.entityKey = entityKey;
        return this;
    }

    public ProcessChangeOperation getOperation() {
        return operation;
    }

    public ProcessDefinitionChangeFilter setOperation(ProcessChangeOperation operation) {
        this.operation = operation;
        return this;
    }

    public ProcessChangeActorType getActorType() {
        return actorType;
    }

    public ProcessDefinitionChangeFilter setActorType(ProcessChangeActorType actorType) {
        this.actorType = actorType;
        return this;
    }

    public String getActorId() {
        return actorId;
    }

    public ProcessDefinitionChangeFilter setActorId(String actorId) {
        this.actorId = actorId;
        return this;
    }
}
