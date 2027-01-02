package de.aivot.prosuna.backend.storage.models;

import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import jakarta.annotation.Nonnull;

/**
 * The place at which a file is or may be stored, so that exactly this file can be deleted again.
 *
 * @param provider the storage provider as it was configured for the upload. Its ID alone can stand for another place by now.
 */
public record StoredFile(@Nonnull StorageProviderEntity provider, @Nonnull String pathFromRoot) {
}
