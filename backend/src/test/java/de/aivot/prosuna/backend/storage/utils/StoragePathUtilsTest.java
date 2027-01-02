package de.aivot.prosuna.backend.storage.utils;

import de.aivot.prosuna.backend.plugins.core.v1.storage.S3StorageProviderDefinitionV1;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

class StoragePathUtilsTest {
    @Test
    void normalizeDocumentPathDecodesPercentEscapesWithoutTreatingPlusAsSpace() throws StorageException {
        assertEquals(
                "/folder/file name+.txt",
                StoragePathUtils.normalizeDocumentPath("folder/file%20name+.txt")
        );
        assertEquals(
                "/folder/file+.txt",
                StoragePathUtils.normalizeDocumentPath("/folder/file%2b.txt")
        );
    }

    @Test
    void normalizeFolderPathNormalizesDecodedSeparators() throws StorageException {
        assertEquals(
                "/folder/sub/",
                StoragePathUtils.normalizeFolderPath("\\folder%2fsub")
        );
    }

    @Test
    void normalizePathRejectsLiteralTraversalSegments() {
        assertThrows(StorageException.class, () -> StoragePathUtils.normalizeFolderPath("/folder/./"));
        assertThrows(StorageException.class, () -> StoragePathUtils.normalizeDocumentPath("/folder/../file.txt"));
    }

    @Test
    void normalizePathRejectsPercentEncodedTraversalSegments() {
        assertThrows(StorageException.class, () -> StoragePathUtils.normalizeFolderPath("/%2e/"));
        assertThrows(StorageException.class, () -> StoragePathUtils.normalizeFolderPath("/%2e%2e/"));
        assertThrows(StorageException.class, () -> StoragePathUtils.normalizeFolderPath("/%2E%2E/"));
        assertThrows(StorageException.class, () -> StoragePathUtils.normalizeDocumentPath("/folder%2f..%2ffile.txt"));
        assertThrows(StorageException.class, () -> StoragePathUtils.normalizeDocumentPath("/folder%5c..%5cfile.txt"));
    }

    @Test
    void normalizePathRejectsInvalidPercentEscapes() {
        assertThrows(StorageException.class, () -> StoragePathUtils.normalizeDocumentPath("/folder/%"));
        assertThrows(StorageException.class, () -> StoragePathUtils.normalizeDocumentPath("/folder/%2"));
        assertThrows(StorageException.class, () -> StoragePathUtils.normalizeDocumentPath("/folder/%zz/file.txt"));
        assertThrows(StorageException.class, () -> StoragePathUtils.normalizeDocumentPath("/folder/%c3%28/file.txt"));
    }

    @Test
    void resolveDocumentPathRejectsNamesAndPathsThatCannotBeIndexedOrStored() throws StorageException {
        var provider = mock(StorageProviderDefinition.class, CALLS_REAL_METHODS);
        var s3 = mock(S3StorageProviderDefinitionV1.class, CALLS_REAL_METHODS);
        var longest = "/" + "a".repeat(255) + "/" + "b".repeat(255);

        assertEquals(longest, StoragePathUtils.resolveDocumentPath(provider, longest));
        assertThrows(StorageException.class, () -> StoragePathUtils.resolveDocumentPath(provider, longest + "b"));
        assertThrows(StorageException.class, () -> StoragePathUtils.resolveDocumentPath(provider, "/a" + longest.substring(1)));
        assertThrows(StorageException.class, () -> StoragePathUtils.resolveDocumentPath(provider, "/abc".repeat(513)));
        // S3 limits the bytes of the whole path without its first slash.
        assertEquals("/" + "ü/".repeat(341) + "a", StoragePathUtils.resolveDocumentPath(s3, "/" + "ü/".repeat(341) + "a"));
        assertThrows(StorageException.class, () -> StoragePathUtils.resolveDocumentPath(s3, "/" + "ü/".repeat(341) + "ab"));
    }
}
