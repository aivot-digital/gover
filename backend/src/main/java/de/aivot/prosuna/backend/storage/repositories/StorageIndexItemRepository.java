package de.aivot.prosuna.backend.storage.repositories;

import de.aivot.prosuna.backend.storage.entities.StorageIndexItemEntity;
import de.aivot.prosuna.backend.storage.entities.StorageIndexItemEntityId;
import de.aivot.prosuna.backend.storage.projections.StorageIndexItemStateProjection;
import jakarta.annotation.Nonnull;
import jakarta.transaction.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface StorageIndexItemRepository extends JpaRepository<StorageIndexItemEntity, StorageIndexItemEntityId>, JpaSpecificationExecutor<StorageIndexItemEntity> {
    // A projection, so the sync's later reads of these rows still come from the database, not the persistence context.
    @Query("""
            select new de.aivot.prosuna.backend.storage.projections.StorageIndexItemStateProjection(
                item.pathFromRoot, item.directory, item.updated)
            from StorageIndexItemEntity item
            where item.storageProviderId = :storageProviderId
            """)
    List<StorageIndexItemStateProjection> findStatesByStorageProviderId(@Param("storageProviderId") Integer storageProviderId);

    /** Marks the item missing only if it was not changed since {@code expectedUpdated} was read. */
    @Modifying
    @Transactional
    @Query("""
            update StorageIndexItemEntity item
            set item.missing = true, item.updated = :updated
            where item.storageProviderId = :storageProviderId
              and item.pathFromRoot = :pathFromRoot
              and item.updated = :expectedUpdated
            """)
    int markMissingIfUnchanged(@Param("storageProviderId") Integer storageProviderId,
                               @Param("pathFromRoot") String pathFromRoot,
                               @Param("expectedUpdated") Instant expectedUpdated,
                               @Param("updated") Instant updated);

    /** Returns when the item was last changed. Reading only this value keeps the item out of the persistence context. */
    @Query("""
            select item.updated from StorageIndexItemEntity item
            where item.storageProviderId = :storageProviderId and item.pathFromRoot = :pathFromRoot
            """)
    Optional<Instant> findUpdated(@Param("storageProviderId") Integer storageProviderId,
                                  @Param("pathFromRoot") String pathFromRoot);

    /** Adds the item unless its path is already indexed. Waits for a transaction that is just adding it. */
    @Modifying
    @Query("""
            insert into StorageIndexItemEntity (storageProviderId, storageProviderType, pathFromRoot, directory, filename,
                                                mimeType, sizeInBytes, missing, metadata, created, updated)
            values (:#{#item.storageProviderId}, :#{#item.storageProviderType}, :#{#item.pathFromRoot}, :#{#item.directory},
                    :#{#item.filename}, :#{#item.mimeType}, :#{#item.sizeInBytes}, :#{#item.missing}, :#{#item.metadata},
                    :#{#item.created}, :#{#item.updated})
            on conflict do nothing
            """)
    int insertIfAbsent(@Param("item") StorageIndexItemEntity item);

    /** Replaces the item only if it was not changed since {@code expectedUpdated} was read. */
    @Modifying
    @Query("""
            update StorageIndexItemEntity item
            set item.storageProviderType = :#{#item.storageProviderType}, item.directory = :#{#item.directory},
                item.filename = :#{#item.filename}, item.mimeType = :#{#item.mimeType}, item.sizeInBytes = :#{#item.sizeInBytes},
                item.missing = :#{#item.missing}, item.metadata = :#{#item.metadata}, item.created = :#{#item.created},
                item.updated = :#{#item.updated}
            where item.storageProviderId = :#{#item.storageProviderId}
              and item.pathFromRoot = :#{#item.pathFromRoot}
              and item.updated = :expectedUpdated
            """)
    int replaceIfUnchanged(@Param("item") StorageIndexItemEntity item, @Param("expectedUpdated") Instant expectedUpdated);

    List<StorageIndexItemEntity> findAllByStorageProviderIdAndDirectoryIsTrue(Integer storageProviderId);

    @Query(
            value = """
                        SELECT * FROM storage_index_items
                        WHERE storage_provider_id = :storageProviderId AND
                              path_from_root <> CAST(:folderPath AS TEXT) AND
                              left(path_from_root, char_length(CAST(:folderPath AS TEXT))) = CAST(:folderPath AS TEXT) AND
                              position(
                                  '/' in trim(trailing '/' from substring(path_from_root from char_length(CAST(:folderPath AS TEXT)) + 1))
                              ) = 0 AND
                              (missing = false OR :includeMissing = true)
                        ORDER BY directory DESC
            """,
            nativeQuery = true
    )
    List<StorageIndexItemEntity> listAllInFolder(@Param("storageProviderId") Integer id,
                                                 @Param("folderPath") String folderPath,
                                                 @Param("includeMissing") boolean includeMissing);

    Optional<StorageIndexItemEntity> findByStorageProviderIdAndPathFromRootAndDirectoryIsFalse(
            @Nonnull Integer storageProviderId,
            @Nonnull String pathFromRoot
    );

    @Modifying
    @Transactional
    @Query(
            value = """
                    UPDATE storage_index_items
                    SET path_from_root = CAST(:targetPath AS text),
                        updated = now()
                    WHERE storage_provider_id = :storageProviderId
                      AND path_from_root = CAST(:sourcePath AS text)
                      AND directory = false
                    """,
            nativeQuery = true
    )
    int moveDocumentPath(@Param("storageProviderId") Integer storageProviderId,
                         @Param("sourcePath") String sourcePath,
                         @Param("targetPath") String targetPath);

    // The prefix is compared literally. A LIKE pattern would read the underscores and percent signs of a folder
    // name as wildcards and also remove the items of other folders, such as "/a-b/" for "/a_b/".
    @Modifying
    @Transactional
    @Query(
            value = """
                    DELETE FROM storage_index_items
                    WHERE storage_provider_id = :storageProviderId
                      AND LEFT(path_from_root, LENGTH(CAST(:folderPath AS text))) = CAST(:folderPath AS text)
                    """,
            nativeQuery = true
    )
    int deleteFolderTree(@Param("storageProviderId") Integer storageProviderId,
                         @Param("folderPath") String folderPath);
}
