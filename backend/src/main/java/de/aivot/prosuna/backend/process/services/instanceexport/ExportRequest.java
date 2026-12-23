package de.aivot.prosuna.backend.process.services.instanceexport;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Set;
import java.util.UUID;

/** A null selection means all eligible attachments, never an empty set. */
public record ExportRequest(@Nonnull ExportScope scope, @Nullable Long firstTaskId, @Nullable Long lastTaskId,
                            @Nullable Set<UUID> attachmentKeys) {
    void validate() throws ResponseException {
        if (scope == null) {
            throw ResponseException.badRequest("Wählen Sie einen Exportumfang aus.");
        }
        if (scope != ExportScope.Pdf && (firstTaskId != null || lastTaskId != null)) {
            throw ResponseException.badRequest("Ein Ausschnitt ist nur für das Verlaufsprotokoll möglich.");
        }
        if (attachmentKeys != null && (scope != ExportScope.Instance || attachmentKeys.isEmpty() || attachmentKeys.stream().anyMatch(java.util.Objects::isNull))) {
            throw ResponseException.badRequest("Wählen Sie für das Vorgangspaket mindestens eine verfügbare Anlage aus.");
        }
    }
}
