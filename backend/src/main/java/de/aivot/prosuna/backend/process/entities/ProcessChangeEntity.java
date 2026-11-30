package de.aivot.prosuna.backend.process.entities;

import de.aivot.prosuna.backend.process.enums.ProcessChangeActorType;
import de.aivot.prosuna.backend.process.enums.ProcessChangeEntityType;
import de.aivot.prosuna.backend.process.enums.ProcessChangeOperation;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Entry of the change history of a process model. Only the database trigger {@code fun_record_process_change} writes
 * entries; the application reads them and never changes or deletes them.
 */
@Entity
@Immutable
@Table(name = "process_changes")
public class ProcessChangeEntity {
    @Id
    private Long id;

    private UUID changeSetId;

    private Instant recordedAt;

    private Integer processId;

    private Integer processVersion;

    @Enumerated(EnumType.STRING)
    private ProcessChangeEntityType entityType;

    private String entityKey;

    @Enumerated(EnumType.STRING)
    private ProcessChangeOperation operation;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> changedColumns;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> rowData;

    @Enumerated(EnumType.STRING)
    private ProcessChangeActorType actorType;

    private String actorId;

    private String requestRoute;

    private UUID restoredFromChangeSetId;

    private String comment;

    // Empty constructor for JPA
    protected ProcessChangeEntity() {
    }

    // region Getters

    @Nonnull
    public Long getId() {
        return id;
    }

    @Nonnull
    public UUID getChangeSetId() {
        return changeSetId;
    }

    @Nonnull
    public Instant getRecordedAt() {
        return recordedAt;
    }

    @Nonnull
    public Integer getProcessId() {
        return processId;
    }

    @Nullable
    public Integer getProcessVersion() {
        return processVersion;
    }

    @Nonnull
    public ProcessChangeEntityType getEntityType() {
        return entityType;
    }

    @Nonnull
    public String getEntityKey() {
        return entityKey;
    }

    @Nonnull
    public ProcessChangeOperation getOperation() {
        return operation;
    }

    @Nonnull
    public List<String> getChangedColumns() {
        return changedColumns;
    }

    @Nonnull
    public Map<String, Object> getRowData() {
        return rowData;
    }

    @Nonnull
    public ProcessChangeActorType getActorType() {
        return actorType;
    }

    @Nullable
    public String getActorId() {
        return actorId;
    }

    @Nullable
    public String getRequestRoute() {
        return requestRoute;
    }

    @Nullable
    public UUID getRestoredFromChangeSetId() {
        return restoredFromChangeSetId;
    }

    @Nullable
    public String getComment() {
        return comment;
    }

    // endregion
}
