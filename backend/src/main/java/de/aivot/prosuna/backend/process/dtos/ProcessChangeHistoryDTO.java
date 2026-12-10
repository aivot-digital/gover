package de.aivot.prosuna.backend.process.dtos;

import de.aivot.prosuna.backend.models.lib.DiffItem;
import de.aivot.prosuna.backend.process.enums.ProcessChangeActorType;
import de.aivot.prosuna.backend.process.enums.ProcessChangeEntityType;
import de.aivot.prosuna.backend.process.enums.ProcessChangeOperation;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Views of the change history (Änderungsverlauf) of a process.
 */
public final class ProcessChangeHistoryDTO {
    private ProcessChangeHistoryDTO() {
    }

    /**
     * Who made a change and when. {@code name} is set for staff members only.
     */
    public record Actor(
            @Nonnull ProcessChangeActorType type, @Nullable String id, @Nullable String name, @Nonnull Instant recordedAt
    ) {
    }

    /**
     * One user action with the changes it made to the requested process version and to the process itself.
     */
    public record ChangeSet(
            @Nonnull UUID changeSetId, @Nonnull Actor actor, @Nullable String requestRoute,
            @Nullable UUID restoredFromChangeSetId, @Nonnull List<Change> changes
    ) {
    }

    /**
     * One changed object. {@code label} is its name or title, if it has one; for process elements,
     * {@code nodeDefinitionKey} and {@code nodeDefinitionVersion} identify their type.
     */
    public record Change(
            @Nonnull Long id, @Nonnull ProcessChangeEntityType entityType, @Nonnull String entityKey,
            @Nullable Integer processVersion, @Nonnull ProcessChangeOperation operation,
            @Nonnull List<String> changedColumns, @Nullable String label,
            @Nullable String nodeDefinitionKey, @Nullable Integer nodeDefinitionVersion
    ) {
    }

    /**
     * A change with the fields it changed compared to the previous entry of the same object.
     */
    public record ChangeDetail(@Nonnull Change change, @Nonnull List<DiffItem> diff) {
    }

    /**
     * Who last changed a process version, and who published and revoked it.
     */
    public record VersionActors(
            @Nonnull Integer processVersion, @Nullable Actor lastChange, @Nullable Actor published,
            @Nullable Actor revoked
    ) {
    }
}
