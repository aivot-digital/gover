package de.aivot.prosuna.backend.process.services.instanceexport;

import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Only the explicit records below cross the export boundary. Never serialize JPA entities or raw event details. */
record ExportSnapshot(@Nonnull Instance instance, @Nonnull List<Step> history, @Nonnull List<Event> events,
                      @Nonnull Map<Long, Data> data, @Nonnull List<Attachment> attachments) {
    record Instance(long id, @Nonnull String caseNumber, @Nonnull String process, int processId, int initialVersion,
                    @Nonnull ProcessInstanceStatus status, @Nullable String statusOverride, @Nonnull List<String> fileNumbers,
                    @Nullable String assignedUserId, @Nonnull Instant started, @Nullable Instant finished,
                    @Nullable Instant deadline, boolean test, @Nonnull Instant exportedAt, @Nonnull ExportScope scope,
                    boolean excerpt, boolean attachmentSelection) {}

    record Step(int number, long taskId, @Nullable Long previousTaskId, @Nullable Long restartForTaskId,
                @Nullable String incomingPort, int processVersion, int nodeId, @Nonnull String dataKey,
                @Nonnull String name, @Nonnull ProcessTaskStatus status, @Nullable String statusOverride,
                @Nonnull Instant started, @Nullable Instant finished, @Nullable Instant deadline,
                @Nullable String assignedUserId, @Nullable String assignedIdentityId, @Nullable String summary,
                @Nonnull List<Event> events) {}

    record Event(long id, @Nullable Long taskId, @Nullable Long restartForTaskId, @Nonnull Instant timestamp,
                 @Nonnull ProcessNodeExecutionLogLevel level, boolean technical, boolean audit, boolean historyRelevant,
                 boolean manual, @JsonIgnore boolean executionNotice, @Nonnull String title, @Nullable String message,
                 @Nullable String actorId, @Nullable String actor, @Nullable String representedUserId,
                 @Nullable String representedUser, @Nullable String concernedUserId, @Nullable String concernedIdentityId) {}

    record Data(@Nonnull Map<String, Object> process, @Nonnull Map<String, Object> element) {}

    enum AttachmentExclusion {
        PREVIOUS_EXPORT, HISTORY_ONLY, NOT_SELECTED
    }

    record Attachment(@Nonnull UUID key, @Nonnull String fileName, @Nonnull String originalFileName,
                      @Nullable Long taskId, @Nullable Integer setId, @Nullable String setName, @Nullable String setDataKey,
                      @Nullable String group, @Nullable Integer position, @Nullable String path,
                      @Nullable AttachmentExclusion exclusionCode) {
        @JsonGetter("exclusionReason")
        @Nullable
        public String exclusionReason() {
            return switch (exclusionCode) {
                case PREVIOUS_EXPORT -> "Früheres Exportpaket";
                case HISTORY_ONLY -> "Verlaufspaket ohne Dateien";
                case NOT_SELECTED -> "Nicht ausgewählt";
                case null -> null;
            };
        }
    }
}
