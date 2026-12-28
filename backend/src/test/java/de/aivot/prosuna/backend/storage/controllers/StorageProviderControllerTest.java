package de.aivot.prosuna.backend.storage.controllers;

import de.aivot.prosuna.backend.audit.services.AuditLogService;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.storage.permissions.StoragePermissionProvider;
import de.aivot.prosuna.backend.storage.repositories.StorageIndexItemRepository;
import de.aivot.prosuna.backend.storage.services.StorageProviderConfigurationService;
import de.aivot.prosuna.backend.storage.services.StorageProviderDefinitionService;
import de.aivot.prosuna.backend.storage.services.StorageProviderService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.user.services.UserService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.verify;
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
    private StorageProviderConfigurationService storageProviderConfigurationService;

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
                storageProviderDefinitionService,
                storageProviderConfigurationService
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
}
