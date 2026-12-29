package de.aivot.prosuna.backend.storage.controllers;

import de.aivot.prosuna.backend.audit.services.AuditLogService;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.permissions.StoragePermissionProvider;
import de.aivot.prosuna.backend.storage.repositories.StorageIndexItemRepository;
import de.aivot.prosuna.backend.storage.services.StorageProviderDefinitionService;
import de.aivot.prosuna.backend.storage.services.StorageProviderService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.user.services.UserService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StorageProviderControllerTest {
    @Mock
    private AuditLogService auditLogService;

    @Mock
    private UserService userService;

    @Mock
    private StorageProviderService storageProviderService;

    @Mock
    private PermissionService permissionService;

    @Mock
    private StorageIndexItemRepository storageIndexItemRepository;

    @Mock
    private StorageService storageService;

    @Mock
    private StorageProviderDefinitionService storageProviderDefinitionService;

    @Mock
    private HttpServletRequest request;

    private StorageProviderController controller;
    private Jwt jwt;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);

        controller = new StorageProviderController(
                new AuditService(auditLogService),
                userService,
                storageProviderService,
                permissionService,
                storageIndexItemRepository,
                storageService,
                storageProviderDefinitionService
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
    void getFolderPreservesPlusInFolderPath() throws Exception {
        when(request.getRequestURL())
                .thenReturn(new StringBuffer("http://localhost/api/storage-providers/42/folders/folder+a/"));
        when(storageIndexItemRepository.listAllInFolder(42, "/folder+a/", false))
                .thenReturn(List.of());

        controller.getFolder(jwt, 42, request);

        verify(permissionService)
                .requireSystemPermission(jwt, StoragePermissionProvider.STORAGE_PROVIDER_READ);
        verify(storageIndexItemRepository)
                .listAllInFolder(42, "/folder+a/", false);
    }

    @Test
    void getFolderKeepsFoldersNamedLikeTheMarkerOfTheAddress() throws Exception {
        // The address marks the start of the folder path with "/folders/". A folder of the storage can have that name.
        when(request.getRequestURL())
                .thenReturn(new StringBuffer("http://localhost/api/storage-providers/42/folders/Archiv/folders/Januar/"));
        when(storageIndexItemRepository.listAllInFolder(42, "/Archiv/folders/Januar/", false))
                .thenReturn(List.of());

        controller.getFolder(jwt, 42, request);

        verify(storageIndexItemRepository)
                .listAllInFolder(42, "/Archiv/folders/Januar/", false);
    }

    @Test
    void getFolderDecodesEncodedCharactersOfFolderNames() throws Exception {
        // The explorer encodes characters with a meaning in an address, for example "#" and "?".
        when(request.getRequestURL())
                .thenReturn(new StringBuffer("http://localhost/api/storage-providers/42/folders/Archiv%232026/Was%20ist%20das%3F/"));
        when(storageIndexItemRepository.listAllInFolder(42, "/Archiv#2026/Was ist das?/", false))
                .thenReturn(List.of());

        controller.getFolder(jwt, 42, request);

        verify(storageIndexItemRepository)
                .listAllInFolder(42, "/Archiv#2026/Was ist das?/", false);
    }

    @Test
    void getFolderWithoutPathListsTheRootFolder() throws Exception {
        when(request.getRequestURL())
                .thenReturn(new StringBuffer("http://localhost/api/storage-providers/42/folders/"));
        when(storageIndexItemRepository.listAllInFolder(42, "/", false))
                .thenReturn(List.of());

        controller.getFolder(jwt, 42, request);

        verify(storageIndexItemRepository)
                .listAllInFolder(42, "/", false);
    }

    @Test
    void testStorageProviderRequiresTheUpdatePermissionBeforeAnythingIsTested() throws Exception {
        doThrow(ResponseException.forbidden())
                .when(permissionService)
                .requireSystemPermission(jwt, StoragePermissionProvider.STORAGE_PROVIDER_UPDATE);

        var exception = assertThrows(ResponseException.class, () -> controller.testStorageProvider(jwt, 42, false));

        assertEquals(HttpStatus.FORBIDDEN, exception.getStatus());
        verifyNoInteractions(storageProviderService, storageProviderDefinitionService);
    }

    @Test
    void testStorageProviderChecksTheUpdatePermissionForTheWritableCheckAsWell() throws Exception {
        var provider = provider();
        var definition = definitionOf(provider);

        controller.testStorageProvider(jwt, 42, true);

        var order = inOrder(permissionService, storageProviderService);
        order.verify(permissionService).requireSystemPermission(jwt, StoragePermissionProvider.STORAGE_PROVIDER_UPDATE);
        order.verify(storageProviderService).testConnection(provider, definition, true);
    }

    @Test
    void testStorageProviderReportsASuccessfulTest() throws Exception {
        var provider = provider();
        var definition = definitionOf(provider);

        var result = controller.testStorageProvider(jwt, 42, false);

        assertEquals(Map.of("success", true), result);
        verify(storageProviderService).testConnection(provider, definition, false);
    }

    @Test
    void testStorageProviderReportsAFailedTestWithItsReason() throws Exception {
        var provider = provider();
        var definition = definitionOf(provider);
        doThrow(new StorageException("Der angegebene Bucket existiert nicht."))
                .when(storageProviderService)
                .testConnection(provider, definition, true);

        var result = controller.testStorageProvider(jwt, 42, true);

        assertEquals(Map.of("success", false, "error", "Der angegebene Bucket existiert nicht."), result);
    }

    @Test
    void testStorageProviderRejectsARequestTheServiceRefuses() throws Exception {
        var provider = provider().setReadOnlyStorage(true);
        var definition = definitionOf(provider);
        // A refused request is not the result of a test: it must not be reported as a storage that failed its test.
        var refusal = ResponseException.badRequest("Der Speicheranbieter ist schreibgeschützt.");
        doThrow(refusal).when(storageProviderService).testConnection(provider, definition, true);

        var exception = assertThrows(ResponseException.class, () -> controller.testStorageProvider(jwt, 42, true));

        assertSame(refusal, exception);
    }

    @Test
    void testStorageProviderReportsAMissingProviderDefinition() throws Exception {
        var provider = provider();
        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("de.aivot.core.s3_storage", 1)).thenReturn(Optional.empty());

        var result = controller.testStorageProvider(jwt, 42, true);

        assertEquals(false, result.get("success"));
        verify(storageProviderService, never()).testConnection(any(), any(), anyBoolean());
    }

    @Test
    void testStorageProviderReportsAnUnknownProviderAsNotFound() {
        when(storageProviderService.retrieve(42)).thenReturn(Optional.empty());

        var exception = assertThrows(ResponseException.class, () -> controller.testStorageProvider(jwt, 42, false));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
    }

    private static StorageProviderEntity provider() {
        return new StorageProviderEntity()
                .setId(42)
                .setName("Ablage")
                .setStorageProviderDefinitionKey("de.aivot.core.s3_storage")
                .setStorageProviderDefinitionVersion(1)
                .setReadOnlyStorage(false);
    }

    /** Registers the provider and returns the definition the controller resolves for it. */
    private StorageProviderDefinition<?> definitionOf(StorageProviderEntity provider) {
        var definition = mock(StorageProviderDefinition.class);
        when(storageProviderService.retrieve(42)).thenReturn(Optional.of(provider));
        doReturn(Optional.of(definition))
                .when(storageProviderDefinitionService)
                .retrieveProviderDefinition("de.aivot.core.s3_storage", 1);
        return definition;
    }
}
