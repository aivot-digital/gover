package de.aivot.prosuna.backend.asset.controllers;

import de.aivot.prosuna.backend.asset.controllers.AssetController;
import de.aivot.prosuna.backend.asset.dtos.AssetCreateRequestDTO;
import de.aivot.prosuna.backend.asset.dtos.AssetMoveRequestDTO;
import de.aivot.prosuna.backend.asset.dtos.AssetRequestDTO;
import de.aivot.prosuna.backend.asset.entities.AssetEntity;
import de.aivot.prosuna.backend.asset.entities.VStorageIndexItemWithAssetEntity;
import de.aivot.prosuna.backend.asset.entities.VStorageIndexItemWithAssetEntityId;
import de.aivot.prosuna.backend.asset.permissions.AssetPermissionProvider;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.asset.repositories.VStorageIndexItemWithAssetRepository;
import de.aivot.prosuna.backend.asset.services.VStorageIndexItemWithAssetService;
import de.aivot.prosuna.backend.audit.services.AuditLogService;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.services.StorageProviderService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssetControllerTest {
    @Mock
    private AuditLogService auditLogService;

    @Mock
    private UserService userService;

    @Mock
    private PermissionService permissionService;

    @Mock
    private StorageProviderService storageProviderService;

    @Mock
    private VStorageIndexItemWithAssetRepository storageIndexItemWithAssetRepository;

    @Mock
    private VStorageIndexItemWithAssetService storageIndexItemWithAssetService;

    @Mock
    private StorageService storageService;

    @Mock
    private AssetRepository assetRepository;

    @Mock
    private HttpServletRequest request;

    private AssetController assetController;
    private Jwt jwt;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);

        assetController = new AssetController(
                new AuditService(auditLogService),
                userService,
                permissionService,
                storageProviderService,
                storageIndexItemWithAssetRepository,
                storageIndexItemWithAssetService,
                storageService,
                assetRepository
        );
        jwt = new Jwt(
                "token-value",
                Instant.now(),
                Instant.now().plusSeconds(60),
                Map.of("alg", "none"),
                Map.of("sub", "user-1")
        );
    }

    @Test
    void deleteFolder_DeletesProviderScopedFolderWithoutDirectAssetDeletion() throws Exception {
        var execUser = new UserEntity()
                .setId("user-1")
                .setFullName("Jane Doe");
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets);

        when(userService.fromJWT(jwt)).thenReturn(Optional.of(execUser));
        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/folders/images/"));

        assetController.deleteFolder(jwt, 42, request);

        verify(permissionService).requireSystemPermission("user-1", AssetPermissionProvider.ASSET_DELETE);
        verify(storageService).deleteFolder(42, "/images/");
        verifyNoInteractions(assetRepository);
        verify(auditLogService).create(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void deleteFolder_DoesNotAuditARefusedRootFolderDeletion() throws Exception {
        var execUser = new UserEntity()
                .setId("user-1")
                .setFullName("Jane Doe");
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets);
        var refusal = ResponseException.badRequest("Das Stammverzeichnis kann nicht gelöscht werden.");

        when(userService.fromJWT(jwt)).thenReturn(Optional.of(execUser));
        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/folders/"));
        doThrow(refusal).when(storageService).deleteFolder(42, "/");

        var exception = assertThrows(ResponseException.class, () -> assetController.deleteFolder(jwt, 42, request));

        assertSame(refusal, exception);
        verify(permissionService).requireSystemPermission("user-1", AssetPermissionProvider.ASSET_DELETE);
        verifyNoInteractions(assetRepository, auditLogService);
    }

    @Test
    void createFile_RejectsIfFileAlreadyExists() throws Exception {
        var execUser = new UserEntity()
                .setId("user-1")
                .setFullName("Jane Doe");
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets)
                .setReadOnlyStorage(false);
        MultipartFile newFile = new MockMultipartFile(
                "file",
                "existing.pdf",
                "application/pdf",
                "content".getBytes()
        );

        when(userService.fromJWT(jwt)).thenReturn(Optional.of(execUser));
        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(assetRepository.findByStorageProviderIdAndStoragePathFromRoot(42, "/images/existing.pdf"))
                .thenReturn(Optional.empty());
        when(storageService.getDocument(42, "/images/existing.pdf"))
                .thenReturn(Optional.of(new StorageDocument(
                        "/images/existing.pdf",
                        "existing.pdf",
                        7L,
                        StorageItemMetadata.empty()
                )));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/files/images/existing.pdf"));

        var responseException = assertThrows(
                ResponseException.class,
                () -> assetController.createFile(
                        jwt,
                        42,
                        newFile,
                        new AssetCreateRequestDTO(false, StorageItemMetadata.empty()),
                        request
                )
        );

        assertEquals("Am angegebenen Pfad existiert bereits eine Datei.", responseException.getTitle());
        verify(storageService, never()).storeDocument(eq(42), eq("/images/existing.pdf"), any(InputStream.class), any(StorageItemMetadata.class));
    }

    @Test
    void updateFile_RejectsReplacementWithDifferentExtension() throws Exception {
        var execUser = new UserEntity()
                .setId("user-1")
                .setFullName("Jane Doe");
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets)
                .setReadOnlyStorage(false);
        var asset = new AssetEntity()
                .setKey(UUID.randomUUID())
                .setStorageProviderId(42)
                .setStoragePathFromRoot("/images/existing.pdf")
                .setPrivate(false);
        MultipartFile replacementFile = new MockMultipartFile(
                "file",
                "replacement.png",
                "image/png",
                "%PDF-updated-content".getBytes()
        );

        when(userService.fromJWT(jwt)).thenReturn(Optional.of(execUser));
        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(assetRepository.findByStorageProviderIdAndStoragePathFromRoot(42, "/images/existing.pdf"))
                .thenReturn(Optional.of(asset));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/files/images/existing.pdf"));

        var responseException = assertThrows(
                ResponseException.class,
                () -> assetController.updateFile(jwt, 42, replacementFile, new AssetRequestDTO(true, null), null, request)
        );

        assertEquals("Der Dateiinhalt kann nur durch eine Datei mit derselben Dateiendung ersetzt werden.", responseException.getTitle());
        verify(storageService, never()).storeDocument(eq(42), eq("/images/existing.pdf"), any(InputStream.class), any(StorageItemMetadata.class));
    }

    @Test
    void updateFile_AllowsReplacementWithSameExtensionIgnoringCase() throws Exception {
        var execUser = new UserEntity()
                .setId("user-1")
                .setFullName("Jane Doe");
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets)
                .setReadOnlyStorage(false);
        var asset = new AssetEntity()
                .setKey(UUID.randomUUID())
                .setStorageProviderId(42)
                .setStoragePathFromRoot("/images/existing.pdf")
                .setPrivate(false);
        var updatedIndexItem = new VStorageIndexItemWithAssetEntity()
                .setStorageProviderId(42)
                .setPathFromRoot("/images/existing.pdf")
                .setFilename("existing.pdf")
                .setMimeType("application/pdf")
                .setMetadata(StorageItemMetadata.empty());
        MultipartFile replacementFile = new MockMultipartFile(
                "file",
                "replacement.PDF",
                "application/pdf",
                "%PDF-updated-content".getBytes()
        );

        when(userService.fromJWT(jwt)).thenReturn(Optional.of(execUser));
        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(assetRepository.findByStorageProviderIdAndStoragePathFromRoot(42, "/images/existing.pdf"))
                .thenReturn(Optional.of(asset));
        when(storageIndexItemWithAssetRepository.findById(VStorageIndexItemWithAssetEntityId.of(42, "/images/existing.pdf")))
                .thenReturn(Optional.of(updatedIndexItem));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/files/images/existing.pdf"));

        var result = assetController.updateFile(jwt, 42, replacementFile, new AssetRequestDTO(true, null), null, request);

        assertEquals(updatedIndexItem, result);
        verify(storageService).storeDocument(eq(42), eq("/images/existing.pdf"), any(InputStream.class), eq(StorageItemMetadata.empty()));
    }

    @Test
    void updateFile_RejectsAReplacementWhoseContentDoesNotFitTheExtension() throws Exception {
        mockStoredPdf(Instant.parse("2030-05-01T12:00:00Z"));
        var replacementFile = new MockMultipartFile("file", "replacement.pdf", "application/pdf", "Hinweis".getBytes());

        var exception = assertThrows(ResponseException.class, () -> assetController.updateFile(
                jwt, 42, replacementFile, new AssetRequestDTO(true, null), null, request));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertTrue(exception.getTitle().contains("existing.pdf"));
        verify(storageService, never()).storeDocument(anyInt(), anyString(), any(InputStream.class), any(StorageItemMetadata.class));
        verify(assetRepository, never()).save(any());
    }

    @Test
    void createFile_ChecksTheContentAgainstTheTargetPath() throws Exception {
        when(userService.fromJWT(jwt)).thenReturn(Optional.of(new UserEntity().setId("user-1").setFullName("Jane Doe")));
        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets)
                .setReadOnlyStorage(false)));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/files/images/logo.png"));
        var file = new MockMultipartFile("file", "logo.svg", "image/svg+xml", "<svg/>".getBytes());

        var exception = assertThrows(ResponseException.class, () -> assetController.createFile(
                jwt, 42, file, new AssetCreateRequestDTO(false, StorageItemMetadata.empty()), request));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertTrue(exception.getTitle().contains("logo.png"));
        verify(storageService, never()).storeDocument(anyInt(), anyString(), any(InputStream.class), any(StorageItemMetadata.class));
    }

    @Test
    void updateFile_RejectsAReplacementBasedOnAnOutdatedFile() throws Exception {
        var replacementFile = mockStoredPdf(Instant.parse("2030-05-01T12:00:00.000123Z"));

        var exception = assertThrows(ResponseException.class, () -> assetController.updateFile(
                jwt, 42, replacementFile, new AssetRequestDTO(true, null), "2030-05-01T11:00:00Z", request));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals(LockVersioned.CONFLICT_DETAILS, exception.getDetails());
        verify(storageService, never()).storeDocument(anyInt(), anyString(), any(InputStream.class), any(StorageItemMetadata.class));
        verify(assetRepository, never()).save(any());
    }

    @Test
    void updateFile_ReplacesAFileBasedOnItsCurrentState() throws Exception {
        var replacementFile = mockStoredPdf(Instant.parse("2030-05-01T12:00:00.000123Z"));

        assetController.updateFile(jwt, 42, replacementFile, new AssetRequestDTO(true, null), "2030-05-01T12:00:00.000123Z", request);

        verify(storageService).storeDocument(eq(42), eq("/images/existing.pdf"), any(InputStream.class), eq(StorageItemMetadata.empty()));
    }

    @Test
    void updateFile_RejectsAVisibilityChangeBasedOnAnOutdatedFile() throws Exception {
        // The file picker publishes a file in the state the user confirmed. Another file under the same path has
        // another state.
        mockStoredPdf(Instant.parse("2030-05-01T12:00:00.000123Z"));

        var exception = assertThrows(ResponseException.class, () -> assetController.updateFile(
                jwt, 42, null, new AssetRequestDTO(false, null), "2030-05-01T11:00:00Z", request));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals(LockVersioned.CONFLICT_DETAILS, exception.getDetails());
        verify(assetRepository, never()).save(any());
    }

    @Test
    void updateFile_ChangesTheVisibilityBasedOnTheCurrentState() throws Exception {
        mockStoredPdf(Instant.parse("2030-05-01T12:00:00.000123Z"));

        assetController.updateFile(jwt, 42, null, new AssetRequestDTO(true, null), "2030-05-01T12:00:00.000123Z", request);

        verify(assetRepository).save(any());
        verify(storageService, never()).storeDocument(anyInt(), anyString(), any(InputStream.class), any(StorageItemMetadata.class));
    }

    @Test
    void updateFileMetadata_RejectsMetadataBasedOnAnOutdatedFile() throws Exception {
        mockStoredPdf(Instant.parse("2030-05-01T12:00:00Z"));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/files-metadata/images/existing.pdf"));

        var exception = assertThrows(ResponseException.class, () -> assetController.updateFileMetadata(
                jwt, 42, StorageItemMetadata.empty(), "2030-05-01T11:00:00Z", request));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        verify(storageService, never()).updateDocumentMetadata(anyInt(), anyString(), any());
    }

    @Test
    void updateFile_RejectsAMalformedState() throws Exception {
        var replacementFile = mockStoredPdf(Instant.parse("2030-05-01T12:00:00Z"));

        var exception = assertThrows(ResponseException.class, () -> assetController.updateFile(
                jwt, 42, replacementFile, new AssetRequestDTO(true, null), "yesterday", request));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        verify(storageService, never()).storeDocument(anyInt(), anyString(), any(InputStream.class), any(StorageItemMetadata.class));
    }

    private MultipartFile mockStoredPdf(Instant updated) throws Exception {
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets)
                .setReadOnlyStorage(false);
        var asset = new AssetEntity()
                .setKey(UUID.randomUUID())
                .setStorageProviderId(42)
                .setStoragePathFromRoot("/images/existing.pdf")
                .setPrivate(false);
        var indexItem = new VStorageIndexItemWithAssetEntity()
                .setStorageProviderId(42)
                .setPathFromRoot("/images/existing.pdf")
                .setFilename("existing.pdf")
                .setMimeType("application/pdf")
                .setMetadata(StorageItemMetadata.empty())
                .setUpdated(updated);

        when(userService.fromJWT(jwt)).thenReturn(Optional.of(new UserEntity().setId("user-1").setFullName("Jane Doe")));
        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(assetRepository.findByStorageProviderIdAndStoragePathFromRoot(42, "/images/existing.pdf"))
                .thenReturn(Optional.of(asset));
        when(storageIndexItemWithAssetRepository.findById(VStorageIndexItemWithAssetEntityId.of(42, "/images/existing.pdf")))
                .thenReturn(Optional.of(indexItem));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/files/images/existing.pdf"));
        return new MockMultipartFile("file", "replacement.pdf", "application/pdf", "%PDF-updated-content".getBytes());
    }

    @Test
    void moveFile_RejectsIfTargetFileAlreadyExistsInStorage() throws Exception {
        var execUser = new UserEntity()
                .setId("user-1")
                .setFullName("Jane Doe");
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets)
                .setReadOnlyStorage(false);

        when(userService.fromJWT(jwt)).thenReturn(Optional.of(execUser));
        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(assetRepository.findByStorageProviderIdAndStoragePathFromRoot(42, "/images/target.pdf"))
                .thenReturn(Optional.empty());
        when(storageService.getDocument(42, "/images/target.pdf"))
                .thenReturn(Optional.of(new StorageDocument(
                        "/images/target.pdf",
                        "target.pdf",
                        7L,
                        StorageItemMetadata.empty()
                )));

        var responseException = assertThrows(
                ResponseException.class,
                () -> assetController.moveFile(jwt, 42, new AssetMoveRequestDTO("/images/source.pdf", "/images/target.pdf"))
        );

        assertEquals("Am Zielpfad existiert bereits eine Datei.", responseException.getTitle());
        verify(storageService, never()).moveDocument(42, "/images/source.pdf", "/images/target.pdf");
    }

    @Test
    void updateFileMetadata_UpdatesMetadataInStorage() throws Exception {
        var execUser = new UserEntity()
                .setId("user-1")
                .setFullName("Jane Doe");
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets)
                .setReadOnlyStorage(false);
        var asset = new AssetEntity()
                .setKey(UUID.randomUUID())
                .setStorageProviderId(42)
                .setStoragePathFromRoot("/images/existing.pdf")
                .setPrivate(false);
        var existingMetadata = StorageItemMetadata.empty();
        existingMetadata.put("x-amz-meta-color", "red");
        var updatedMetadata = StorageItemMetadata.empty();
        updatedMetadata.put("x-amz-meta-color", "blue");
        var updatedIndexItem = new VStorageIndexItemWithAssetEntity()
                .setStorageProviderId(42)
                .setPathFromRoot("/images/existing.pdf")
                .setFilename("existing.pdf")
                .setMimeType("application/pdf")
                .setMetadata(updatedMetadata);

        when(userService.fromJWT(jwt)).thenReturn(Optional.of(execUser));
        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(assetRepository.findByStorageProviderIdAndStoragePathFromRoot(42, "/images/existing.pdf"))
                .thenReturn(Optional.of(asset));
        when(storageIndexItemWithAssetRepository.findById(VStorageIndexItemWithAssetEntityId.of(42, "/images/existing.pdf")))
                .thenReturn(Optional.of(new VStorageIndexItemWithAssetEntity().setMetadata(existingMetadata)))
                .thenReturn(Optional.of(updatedIndexItem));
        when(storageService.updateDocumentMetadata(42, "/images/existing.pdf", updatedMetadata))
                .thenReturn(new StorageDocument(
                        "/images/existing.pdf",
                        "existing.pdf",
                        7L,
                        updatedMetadata
                ));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/files-metadata/images/existing.pdf"));

        var result = assetController.updateFileMetadata(jwt, 42, updatedMetadata, null, request);

        assertEquals(updatedIndexItem, result);
        verify(storageService).updateDocumentMetadata(42, "/images/existing.pdf", updatedMetadata);
    }

    @Test
    void listFolderContent_DelegatesFiltersToRepository() throws Exception {
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets);
        var expectedItems = java.util.List.of(new VStorageIndexItemWithAssetEntity()
                .setStorageProviderId(42)
                .setPathFromRoot("/images/folder/")
                .setDirectory(true)
                .setFilename("folder"));

        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/folders/images/"));
        when(storageIndexItemWithAssetRepository.listAllInFolder(
                42,
                "/images/",
                false,
                "(?:^image/.*$|^application/pdf$)",
                true
        )).thenReturn(expectedItems);

        var result = assetController.listFolderContent(jwt, 42, request, java.util.List.of("image", "application/pdf"), true);

        assertEquals(expectedItems, result);
        verify(permissionService).requireSystemPermission(jwt, AssetPermissionProvider.ASSET_READ);
        verify(storageIndexItemWithAssetRepository).listAllInFolder(
                42,
                "/images/",
                false,
                "(?:^image/.*$|^application/pdf$)",
                true
        );
    }

    @Test
    void listFolderContent_PassesDecodedFolderPathLiterally() throws Exception {
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets);
        var expectedItems = java.util.List.<VStorageIndexItemWithAssetEntity>of();

        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/folders/Userstore/Mustermann%20(Aivot)%2C%20Max/"));
        when(storageIndexItemWithAssetRepository.listAllInFolder(
                42,
                "/Userstore/Mustermann (Aivot), Max/",
                false,
                null,
                null
        )).thenReturn(expectedItems);

        var result = assetController.listFolderContent(jwt, 42, request, null, null);

        assertEquals(expectedItems, result);
        verify(storageIndexItemWithAssetRepository).listAllInFolder(
                42,
                "/Userstore/Mustermann (Aivot), Max/",
                false,
                null,
                null
        );
    }

    @Test
    void listFolderContent_PreservesPlusInFolderPath() throws Exception {
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets);
        var expectedItems = java.util.List.<VStorageIndexItemWithAssetEntity>of();

        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/folders/images/a+b/"));
        when(storageIndexItemWithAssetRepository.listAllInFolder(
                42,
                "/images/a+b/",
                false,
                null,
                null
        )).thenReturn(expectedItems);

        var result = assetController.listFolderContent(jwt, 42, request, null, null);

        assertEquals(expectedItems, result);
        verify(storageIndexItemWithAssetRepository).listAllInFolder(
                42,
                "/images/a+b/",
                false,
                null,
                null
        );
    }

    @Test
    void listFolderContent_PassesNullPatternWhenContentTypeFilterIsBlank() throws Exception {
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets);
        var expectedItems = java.util.List.<VStorageIndexItemWithAssetEntity>of();

        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(request.getRequestURL()).thenReturn(new StringBuffer("http://localhost/api/assets/42/folders/images/"));
        when(storageIndexItemWithAssetRepository.listAllInFolder(
                42,
                "/images/",
                false,
                null,
                null
        )).thenReturn(expectedItems);

        var result = assetController.listFolderContent(jwt, 42, request, java.util.List.of("", " "), null);

        assertEquals(expectedItems, result);
        verify(storageIndexItemWithAssetRepository).listAllInFolder(
                42,
                "/images/",
                false,
                null,
                null
        );
    }

    @Test
    void search_DelegatesToAssetIndexSearchService() throws Exception {
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets);
        Page<VStorageIndexItemWithAssetEntity> expectedPage = new PageImpl<>(java.util.List.of());
        var contentTypes = java.util.List.of("application/pdf", "text/html");

        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(storageIndexItemWithAssetService.searchIndexItems(42, "readme", contentTypes, false, PageRequest.of(0, 20)))
                .thenReturn(expectedPage);

        var result = assetController.search(jwt, 42, PageRequest.of(0, 20), "readme", contentTypes, false);

        assertEquals(expectedPage, result);
        verify(permissionService).requireSystemPermission(jwt, AssetPermissionProvider.ASSET_READ);
        verify(storageIndexItemWithAssetService).searchIndexItems(42, "readme", contentTypes, false, PageRequest.of(0, 20));
    }

    @Test
    void downloadFileContent_ServesActiveContentAsSandboxedAttachment() throws Exception {
        mockFileContent("/folder/page.html", "text/html");

        var response = assetController.downloadFileContent(jwt, 42, false, request);

        var headers = response.getHeaders();
        assertEquals("text/html", headers.getContentType().toString());
        assertTrue(headers.getFirst(HttpHeaders.CONTENT_DISPOSITION).startsWith("attachment;"));
        assertEquals(
                "default-src 'none'; style-src 'unsafe-inline'; sandbox",
                headers.getFirst("Content-Security-Policy")
        );
        verify(permissionService).requireSystemPermission(jwt, AssetPermissionProvider.ASSET_READ);
    }

    @Test
    void downloadFileContent_DisplaysPassiveContentInline() throws Exception {
        mockFileContent("/folder/document.pdf", "application/pdf");

        var response = assetController.downloadFileContent(jwt, 42, false, request);

        var headers = response.getHeaders();
        assertTrue(headers.getFirst(HttpHeaders.CONTENT_DISPOSITION).startsWith("inline;"));
        assertFalse(headers.containsHeader("Content-Security-Policy"));
    }

    private void mockFileContent(String filePath, String mimeType) throws Exception {
        var storageProvider = new StorageProviderEntity()
                .setId(42)
                .setType(StorageProviderType.Assets);
        var indexItem = new VStorageIndexItemWithAssetEntity()
                .setStorageProviderId(42)
                .setPathFromRoot(filePath)
                .setFilename(filePath.substring(filePath.lastIndexOf('/') + 1))
                .setMimeType(mimeType);

        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(storageProvider));
        when(request.getRequestURL())
                .thenReturn(new StringBuffer("http://localhost/api/assets/42/files-content" + filePath));
        when(storageIndexItemWithAssetRepository.findById(VStorageIndexItemWithAssetEntityId.of(42, filePath)))
                .thenReturn(Optional.of(indexItem));
        when(storageService.getDocumentContent(42, filePath))
                .thenReturn(new ByteArrayInputStream(new byte[0]));
    }
}
