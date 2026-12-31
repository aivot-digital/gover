package de.aivot.prosuna.backend.asset.controllers;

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
import de.aivot.prosuna.backend.asset.utils.AssetContentResponseUtils;
import de.aivot.prosuna.backend.audit.enums.AuditAction;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageFolder;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.services.StorageProviderService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.storage.utils.StoragePathUtils;
import de.aivot.prosuna.backend.user.services.UserService;
import de.aivot.prosuna.backend.utils.FileFormatUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.InputStreamResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/assets/{storageProviderId}/")
@Tag(
        name = OpenApiConstants.Tags.AssetsName,
        description = OpenApiConstants.Tags.AssetsDescription
)
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class AssetController {
    private static final String BASED_ON_UPDATED_DESCRIPTION = "The `updated` timestamp of the file as the client loaded it (ISO 8601). Omitted, the last save wins.";

    private static final String MODULE_NAME = "Dateien und Medien";

    private final ScopedAuditService auditService;

    private final UserService userService;
    private final PermissionService permissionService;
    private final StorageProviderService storageProviderService;
    private final VStorageIndexItemWithAssetRepository storageIndexItemWithAssetRepository;
    private final VStorageIndexItemWithAssetService storageIndexItemWithAssetService;
    private final StorageService storageService;
    private final AssetRepository assetRepository;

    @Autowired
    public AssetController(AuditService auditService,
                           UserService userService,
                           PermissionService permissionService,
                           StorageProviderService storageProviderService,
                           VStorageIndexItemWithAssetRepository storageIndexItemWithAssetRepository,
                           VStorageIndexItemWithAssetService storageIndexItemWithAssetService,
                           StorageService storageService,
                           AssetRepository assetRepository) {
        this.auditService = auditService.createScopedAuditService(AssetController.class, MODULE_NAME);

        this.userService = userService;
        this.permissionService = permissionService;
        this.storageProviderService = storageProviderService;
        this.storageIndexItemWithAssetRepository = storageIndexItemWithAssetRepository;
        this.storageIndexItemWithAssetService = storageIndexItemWithAssetService;
        this.storageService = storageService;
        this.assetRepository = assetRepository;
    }

    // region Folders

    @GetMapping(value = {
            "folders/",
            "folders/**",
    }, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "List assets in a folder",
            description = "Retrieves the list of all items in a specified folder path. This includes files as well as subfolders. " +
                    "You can use this endpoint to navigate trough the filesystem for a specific storage provider."
    )
    public List<VStorageIndexItemWithAssetEntity> listFolderContent(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @Nonnull HttpServletRequest request,
            @Nullable @RequestParam(required = false) List<String> contentType,
            @Nullable @RequestParam(required = false) Boolean isPublic

    ) throws ResponseException {
        permissionService
                .requireSystemPermission(jwt, AssetPermissionProvider.ASSET_READ);

        var storageProvider = getStorageProvider(storageProviderId);

        var normalizedPath = getNormalizedFolderPath(request);

        return storageIndexItemWithAssetRepository
                .listAllInFolder(
                        storageProvider.getId(),
                        normalizedPath,
                        false,
                        createContentTypePattern(contentType),
                        isPublic
                );
    }

    @GetMapping("search/")
    @Operation(
            summary = "Search assets in storage provider",
            description = "Search files and folders in the specified asset storage provider by filename or path. " +
                    "Returns a paginated result list and supports optional filtering by content type. " +
                    "The content type filter narrows down files; matching folders are returned in any case."
    )
    public Page<VStorageIndexItemWithAssetEntity> search(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @Nonnull @ParameterObject @PageableDefault Pageable pageable,
            @RequestParam(name = "search", defaultValue = "") String search,
            @RequestParam(name = "contentType", required = false) List<String> contentType,
            @Nullable @RequestParam(required = false) Boolean isPublic
    ) throws ResponseException {
        permissionService
                .requireSystemPermission(jwt, AssetPermissionProvider.ASSET_READ);

        getStorageProvider(storageProviderId);

        return storageIndexItemWithAssetService
                .searchIndexItems(storageProviderId, search, contentType, isPublic, pageable);
    }

    @PostMapping(
            value = "folders/**",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @Operation(
            summary = "Create a new folder",
            description = "Create a new folder at the given path in the storage provider. " +
                    "You can use this to create new folders in the filesystem for assets to be placed in."
    )
    public StorageFolder createFolder(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @Nonnull HttpServletRequest request
    ) throws ResponseException {
        var execUser = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        permissionService
                .requireSystemPermission(execUser.getId(), AssetPermissionProvider.ASSET_CREATE);

        var storageProvider = getStorageProvider(storageProviderId);

        var folderPath = getNormalizedFolderPath(request);

        var created = storageService.createFolder(storageProvider.getId(), folderPath);

        auditService
                .create()
                .withUser(execUser)
                .withAuditAction(
                        AuditAction.Create,
                        AssetEntity.class,
                        created.getPathFromRoot(),
                        "storagePathFromRoot",
                        Map.of(
                                "storageProviderId", storageProvider.getId(),
                                "isFolder", true
                        )
                )
                .withMessage(
                        "Der Ordner %s wurde von der Mitarbeiter:in %s erstellt.",
                        StringUtils.quote(created.getPathFromRoot()),
                        StringUtils.quote(execUser.getFullName())
                )
                .log();

        return created;
    }

    @DeleteMapping(
            value = "folders/**"
    )
    @Operation(
            summary = "Delete a folder",
            description = "Delete the folder at the given path. " +
                    "This will delete this folder, as well as all subfolders and assets in the subfolders."
    )
    public void deleteFolder(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @Nonnull HttpServletRequest request
    ) throws ResponseException {
        var execUser = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        permissionService
                .requireSystemPermission(execUser.getId(), AssetPermissionProvider.ASSET_DELETE);

        var storageProvider = getStorageProvider(storageProviderId);

        var folderPath = getNormalizedFolderPath(request);

        storageService.deleteFolder(storageProvider.getId(), folderPath);

        auditService
                .create()
                .withUser(execUser)
                .withAuditAction(
                        AuditAction.Delete,
                        AssetEntity.class,
                        folderPath,
                        "storagePathFromRoot",
                        Map.of(
                                "storageProviderId", storageProvider.getId(),
                                "isFolder", true
                        )
                )
                .withMessage(
                        "Der Ordner %s wurde von der Mitarbeiter:in %s gelöscht.",
                        StringUtils.quote(folderPath),
                        StringUtils.quote(execUser.getFullName())
                )
                .log();
    }

    // endregion

    // region Files

    @PostMapping(
            value = "files/**",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @Operation(
            summary = "Create a new asset",
            description = "Upload a new asset file and create an asset record. " +
                    "This stores the file in the given storage provider, registers a storage index item and creates a new asset object."
    )
    public VStorageIndexItemWithAssetEntity createFile(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @Nonnull @RequestPart(value = "file", required = true) MultipartFile newAssetFile,
            @Nonnull @Valid @RequestPart(value = "data", required = true) AssetCreateRequestDTO newAsset,
            @Nonnull HttpServletRequest request
    ) throws ResponseException {
        var execUser = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        permissionService
                .requireSystemPermission(execUser.getId(), AssetPermissionProvider.ASSET_CREATE);

        var filePath = getNormalizedFilePath(request);

        var storageProvider = getStorageProvider(storageProviderId);
        ensureFilePathIsAvailable(
                storageProvider.getId(),
                filePath,
                "Am angegebenen Pfad existiert bereits eine Datei."
        );

        validateFileContent(filePath, newAssetFile);

        StorageDocument storedDocument;
        try {
            storedDocument = storageService
                    .storeDocument(storageProvider.getId(),
                            filePath,
                            newAssetFile.getInputStream(),
                            newAsset.metadata() != null ? newAsset.metadata() : StorageItemMetadata.empty());
        } catch (ResponseException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        var asset = assetRepository
                .findByStorageProviderIdAndStoragePathFromRoot(storageProvider.getId(), storedDocument.getPathFromRoot())
                .orElseGet(() -> new AssetEntity()
                        .setKey(UUID.randomUUID())
                        .setStorageProviderId(storageProvider.getId())
                        .setStoragePathFromRoot(storedDocument.getPathFromRoot()));
        asset
                .setUploaderId(execUser.getId())
                .setPrivate(newAsset.isPrivate() != null && newAsset.isPrivate());
        assetRepository.save(asset);

        auditService
                .create()
                .withUser(execUser)
                .withAuditAction(
                        AuditAction.Create,
                        AssetEntity.class,
                        filePath,
                        "storagePathFromRoot",
                        Map.of(
                                "storageProviderId", storageProvider.getId(),
                                "isFolder", false
                        )
                )
                .withMessage(
                        "Die Datei %s wurde von der Mitarbeiter:in %s erstellt.",
                        StringUtils.quote(filePath),
                        StringUtils.quote(execUser.getFullName())
                )
                .log();

        return storageIndexItemWithAssetRepository
                .findById(VStorageIndexItemWithAssetEntityId.of(
                        asset.getStorageProviderId(),
                        asset.getStoragePathFromRoot()
                ))
                .orElseThrow(ResponseException::internalServerError);
    }

    @GetMapping(
            value = "files/**",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @Operation(
            summary = "Retrieve an asset",
            description = "Retrieve details of a specific asset by its path and storage provider."
    )
    public VStorageIndexItemWithAssetEntity retrieveFile(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @Nonnull HttpServletRequest request
    ) throws ResponseException {
        permissionService
                .requireSystemPermission(jwt, AssetPermissionProvider.ASSET_READ);

        var storageProvider = getStorageProvider(storageProviderId);

        var filePath = getNormalizedFilePath(request);

        return storageIndexItemWithAssetRepository
                .findById(VStorageIndexItemWithAssetEntityId.of(
                        storageProvider.getId(),
                        filePath
                ))
                .orElseThrow(ResponseException::notFound);
    }

    @PutMapping(
            value = "files/**",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @Operation(
            summary = "Update an asset",
            description = "Update the details of an existing asset. " +
                    "Note that the filename cannot be changed by this endpoint, because this needs a move. " +
                    "With `basedOnUpdated`, rejects the update with 409 when the file changed after the client loaded it."
    )
    public VStorageIndexItemWithAssetEntity updateFile(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @Nullable @RequestPart(value = "file", required = false) MultipartFile newAssetFile,
            @Nonnull @Valid @RequestPart(value = "data", required = true) AssetRequestDTO updatedAsset,
            @Parameter(description = BASED_ON_UPDATED_DESCRIPTION)
            @Nullable @RequestParam(required = false) String basedOnUpdated,
            @Nonnull HttpServletRequest request
    ) throws ResponseException {
        var execUser = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        permissionService
                .requireSystemPermission(jwt, AssetPermissionProvider.ASSET_UPDATE);

        var storageProvider = getStorageProvider(storageProviderId);

        var filePath = getNormalizedFilePath(request);

        var asset = assetRepository
                .findByStorageProviderIdAndStoragePathFromRoot(storageProvider.getId(), filePath)
                .orElseThrow(ResponseException::notFound);

        if (basedOnUpdated != null) {
            requireBasedOnCurrentFile(basedOnUpdated, storageIndexItemWithAssetRepository
                    .findById(VStorageIndexItemWithAssetEntityId.of(storageProvider.getId(), filePath))
                    .orElse(null));
        }

        if (newAssetFile != null && !newAssetFile.isEmpty()) {
            if (storageProvider.getReadOnlyStorage()) {
                throw ResponseException.badRequest("Der Speicheranbieter ist schreibgeschützt. Der Dateiinhalt kann nicht aktualisiert werden.");
            }

            validateReplacementFileExtension(filePath, newAssetFile);
            validateFileContent(filePath, newAssetFile);

            try {
                storageService
                        .storeDocument(
                                storageProvider.getId(),
                                filePath,
                                newAssetFile.getInputStream(),
                                updatedAsset.metadata() != null ? updatedAsset.metadata() : StorageItemMetadata.empty()
                        );
            } catch (Exception e) {
                throw ResponseException.badRequest("Fehler beim Speichern des Datei-Inhalts.");
            }
        }

        var oldPrivate = asset.getPrivate();
        var newPrivate = updatedAsset.isPrivate() != null && updatedAsset.isPrivate();

        assetRepository
                .save(asset.setPrivate(newPrivate));

        auditService
                .create()
                .withUser(execUser)
                .withAuditAction(
                        AuditAction.Update,
                        AssetEntity.class,
                        filePath,
                        "storagePathFromRoot",
                        Map.of(
                                "storageProviderId", storageProvider.getId(),
                                "isFolder", false,
                                "fileContentUpdated", newAssetFile != null && !newAssetFile.isEmpty()
                        )
                )
                .withDiff(
                        Map.of("isPrivate", oldPrivate),
                        Map.of("isPrivate", newPrivate)
                )
                .withMessage(
                        "Die Datei %s wurde von der Mitarbeiter:in %s aktualisiert.",
                        StringUtils.quote(filePath),
                        StringUtils.quote(execUser.getFullName())
                )
                .log();

        return storageIndexItemWithAssetRepository
                .findById(VStorageIndexItemWithAssetEntityId.of(
                        asset.getStorageProviderId(),
                        asset.getStoragePathFromRoot()
                ))
                .orElseThrow(ResponseException::internalServerError);
    }

    @PutMapping(
            value = "files-metadata/**",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @Operation(
            summary = "Update asset metadata",
            description = "Update only the storage metadata of an existing asset without replacing the file content. " +
                    "With `basedOnUpdated`, rejects the update with 409 when the file changed after the client loaded it."
    )
    public VStorageIndexItemWithAssetEntity updateFileMetadata(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @Nullable @RequestBody StorageItemMetadata metadata,
            @Parameter(description = BASED_ON_UPDATED_DESCRIPTION)
            @Nullable @RequestParam(required = false) String basedOnUpdated,
            @Nonnull HttpServletRequest request
    ) throws ResponseException {
        var execUser = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        permissionService
                .requireSystemPermission(execUser.getId(), AssetPermissionProvider.ASSET_UPDATE);

        var storageProvider = getStorageProvider(storageProviderId);
        var filePath = getNormalizedFileMetadataPath(request);

        assetRepository
                .findByStorageProviderIdAndStoragePathFromRoot(storageProvider.getId(), filePath)
                .orElseThrow(ResponseException::notFound);

        var existingIndexItem = storageIndexItemWithAssetRepository
                .findById(VStorageIndexItemWithAssetEntityId.of(
                        storageProvider.getId(),
                        filePath
                ))
                .orElse(null);

        if (basedOnUpdated != null) {
            requireBasedOnCurrentFile(basedOnUpdated, existingIndexItem);
        }

        var updatedMetadata = metadata != null ? metadata : StorageItemMetadata.empty();

        storageService.updateDocumentMetadata(
                storageProvider.getId(),
                filePath,
                updatedMetadata
        );

        auditService
                .create()
                .withUser(execUser)
                .withAuditAction(
                        AuditAction.Update,
                        AssetEntity.class,
                        filePath,
                        "storagePathFromRoot",
                        Map.of(
                                "storageProviderId", storageProvider.getId(),
                                "isFolder", false,
                                "metadataUpdated", true
                        )
                )
                .withDiff(
                        Map.of("metadata", existingIndexItem != null ? existingIndexItem.getMetadata() : StorageItemMetadata.empty()),
                        Map.of("metadata", updatedMetadata)
                )
                .withMessage(
                        "Die Metadaten der Datei %s wurden von der Mitarbeiter:in %s aktualisiert.",
                        StringUtils.quote(filePath),
                        StringUtils.quote(execUser.getFullName())
                )
                .log();

        return storageIndexItemWithAssetRepository
                .findById(VStorageIndexItemWithAssetEntityId.of(
                        storageProvider.getId(),
                        filePath
                ))
                .orElseThrow(ResponseException::internalServerError);
    }

    @GetMapping("files-content/**")
    @Operation(
            summary = "Download an asset content",
            description = "Streams the file content of an asset for authenticated users. Content that browsers could run, such as HTML or SVG, is always served as a sandboxed attachment."
    )
    public ResponseEntity<InputStreamResource> downloadFileContent(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @RequestParam(defaultValue = "false") boolean download,
            @Nonnull HttpServletRequest request
    ) throws ResponseException {
        permissionService
                .requireSystemPermission(jwt, AssetPermissionProvider.ASSET_READ);

        var storageProvider = getStorageProvider(storageProviderId);

        var filePath = getNormalizedFileContentPath(request);

        var storageIndexItem = storageIndexItemWithAssetRepository
                .findById(VStorageIndexItemWithAssetEntityId.of(
                        storageProvider.getId(),
                        filePath
                ))
                .orElseThrow(ResponseException::notFound);

        var inputStream = storageService
                .getDocumentContent(storageProvider.getId(), filePath);

        var filename = storageIndexItem.getFilename();
        if (filename == null || filename.isBlank()) {
            filename = filePath.substring(filePath.lastIndexOf('/') + 1);
        }

        return AssetContentResponseUtils.createContentResponse(
                storageIndexItem.getMimeType(),
                filename,
                download,
                inputStream
        );
    }

    @PostMapping(
            value = "move-file/",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @Operation(
            summary = "Move an asset",
            description = "Move an asset file from a source path to a target path in the same storage provider."
    )
    public VStorageIndexItemWithAssetEntity moveFile(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @Nonnull @Valid @RequestBody AssetMoveRequestDTO moveRequest
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        permissionService
                .requireSystemPermission(user.getId(), AssetPermissionProvider.ASSET_UPDATE);

        var storageProvider = getStorageProvider(storageProviderId);
        if (storageProvider.getReadOnlyStorage()) {
            throw ResponseException.badRequest("Der Speicheranbieter ist schreibgeschützt. Die Datei kann nicht verschoben werden.");
        }

        var sourcePath = normalizeFilePathInput(moveRequest.sourcePath());
        var targetPath = normalizeFilePathInput(moveRequest.targetPath());

        if (sourcePath.equals(targetPath)) {
            return storageIndexItemWithAssetRepository
                    .findById(VStorageIndexItemWithAssetEntityId.of(
                            storageProvider.getId(),
                            sourcePath
                    ))
                    .orElseThrow(ResponseException::internalServerError);
        }

        ensureFilePathIsAvailable(
                storageProvider.getId(),
                targetPath,
                "Am Zielpfad existiert bereits eine Datei."
        );

        // After the move, there is no need to update the asset because the asset path from root is updated automatically by the database because of the foreign key reference.
        var movedDocument = storageService.moveDocument(storageProvider.getId(), sourcePath, targetPath);

        auditService
                .create()
                .withUser(user)
                .withAuditAction(
                        AuditAction.Update,
                        AssetEntity.class,
                        sourcePath,
                        "storagePathFromRoot",
                        Map.of(
                                "storageProviderId", storageProvider.getId(),
                                "isFolder", false
                        )
                )
                .withDiff(
                        Map.of("storagePathFromRoot", sourcePath),
                        Map.of("storagePathFromRoot", targetPath)
                )
                .withMessage(
                        "Die Datei %s wurde von der Mitarbeiter:in %s nach %s verschoben.",
                        StringUtils.quote(sourcePath),
                        StringUtils.quote(user.getFullName()),
                        StringUtils.quote(targetPath)
                )
                .log();

        return storageIndexItemWithAssetRepository
                .findById(VStorageIndexItemWithAssetEntityId.of(
                        storageProvider.getId(),
                        movedDocument.getPathFromRoot()
                ))
                .orElseThrow(ResponseException::internalServerError);
    }

    @PostMapping(
            value = "copy-file/",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @Operation(
            summary = "Copy an asset",
            description = "Copy an asset file from a source path to a target path in the same storage provider. " +
                    "Requires both system-level permissions `" + AssetPermissionProvider.ASSET_READ + "` and `" +
                    AssetPermissionProvider.ASSET_CREATE + "`."
    )
    public VStorageIndexItemWithAssetEntity copyFile(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @Nonnull @Valid @RequestBody AssetMoveRequestDTO copyRequest
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        // Copying reads the source asset and creates a new asset record at the target path.
        permissionService
                .requireSystemPermission(user.getId(), AssetPermissionProvider.ASSET_READ);
        permissionService
                .requireSystemPermission(user.getId(), AssetPermissionProvider.ASSET_CREATE);

        var storageProvider = getStorageProvider(storageProviderId);
        if (storageProvider.getReadOnlyStorage()) {
            throw ResponseException.badRequest("Der Speicheranbieter ist schreibgeschützt. Die Datei kann nicht kopiert werden.");
        }

        var sourcePath = normalizeFilePathInput(copyRequest.sourcePath());
        var targetPath = normalizeFilePathInput(copyRequest.targetPath());

        var sourceAsset = assetRepository
                .findByStorageProviderIdAndStoragePathFromRoot(storageProvider.getId(), sourcePath)
                .orElseThrow(ResponseException::notFound);

        if (sourcePath.equals(targetPath)) {
            throw ResponseException.conflict("Quell- und Zielpfad dürfen nicht identisch sein.");
        }

        var conflictingAsset = assetRepository
                .findByStorageProviderIdAndStoragePathFromRoot(storageProvider.getId(), targetPath);
        if (conflictingAsset.isPresent()) {
            throw ResponseException.conflict("Am Zielpfad existiert bereits eine Datei.");
        }

        var copiedDocument = storageService.copyDocument(storageProvider.getId(), sourcePath, targetPath);

        var copiedAsset = new AssetEntity()
                .setKey(UUID.randomUUID())
                .setUploaderId(user.getId())
                .setPrivate(sourceAsset.getPrivate())
                .setStorageProviderId(storageProvider.getId())
                .setStoragePathFromRoot(copiedDocument.getPathFromRoot());
        assetRepository.save(copiedAsset);

        auditService
                .create()
                .withUser(user)
                .withAuditAction(
                        AuditAction.Create,
                        AssetEntity.class,
                        targetPath,
                        "storagePathFromRoot",
                        Map.of(
                                "storageProviderId", storageProvider.getId(),
                                "isFolder", false,
                                "copyOf", sourcePath
                        )
                )
                .withMessage(
                        "Die Datei %s wurde von der Mitarbeiter:in %s nach %s kopiert.",
                        StringUtils.quote(sourcePath),
                        StringUtils.quote(user.getFullName()),
                        StringUtils.quote(targetPath)
                )
                .log();

        return storageIndexItemWithAssetRepository
                .findById(VStorageIndexItemWithAssetEntityId.of(
                        storageProvider.getId(),
                        copiedDocument.getPathFromRoot()
                ))
                .orElseThrow(ResponseException::internalServerError);
    }

    @DeleteMapping("files/**")
    @Operation(
            summary = "Delete an asset",
            description = "Delete a specific asset by its path and storage provider. " +
                    "This will remove both the asset record and the associated file from storage."
    )
    public void deleteFile(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer storageProviderId,
            @Nonnull HttpServletRequest request
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        permissionService
                .requireSystemPermission(user.getId(), AssetPermissionProvider.ASSET_DELETE);

        var storageProvider = getStorageProvider(storageProviderId);

        var filePath = getNormalizedFilePath(request);

        storageService.deleteDocument(storageProvider.getId(), filePath);

        auditService
                .create()
                .withUser(user)
                .withAuditAction(
                        AuditAction.Delete,
                        AssetEntity.class,
                        filePath,
                        "storagePathFromRoot",
                        Map.of(
                                "storageProviderId", storageProvider.getId(),
                                "isFolder", false
                        )
                )
                .withMessage(
                        "Die Datei %s wurde von der Mitarbeiter:in %s gelöscht.",
                        StringUtils.quote(filePath),
                        StringUtils.quote(user.getFullName())
                )
                .log();
    }

    // endregion

    // region Utilities

    @Nullable
    private static String createContentTypePattern(@Nullable List<String> contentTypes) {
        if (contentTypes == null) {
            return null;
        }

        var patterns = contentTypes
                .stream()
                .filter(contentType -> !StringUtils.isNullOrEmpty(contentType))
                .map(contentType -> contentType.trim().toLowerCase())
                .map(AssetController::createContentTypePatternFragment)
                .toList();

        if (patterns.isEmpty()) {
            return null;
        }

        return "(?:" + String.join("|", patterns) + ")";
    }

    @Nonnull
    private static String createContentTypePatternFragment(@Nonnull String contentType) {
        if (contentType.endsWith("/")) {
            return "^" + escapeRegex(contentType) + ".*$";
        }

        if (!contentType.contains("/")) {
            return "^" + escapeRegex(contentType + "/") + ".*$";
        }

        return "^" + escapeRegex(contentType) + "$";
    }

    @Nonnull
    private static String escapeRegex(@Nonnull String value) {
        var builder = new StringBuilder(value.length() * 2);

        for (var i = 0; i < value.length(); i++) {
            var character = value.charAt(i);
            if ("\\.[]{}()*+-?^$|".indexOf(character) >= 0) {
                builder.append('\\');
            }
            builder.append(character);
        }

        return builder.toString();
    }

    @Nonnull
    private static String getNormalizedFolderPath(@Nonnull HttpServletRequest request) throws ResponseException {
        var requestUrl = request
                .getRequestURL()
                .toString();

        var marker = "/folders/";
        var markerIndex = requestUrl.indexOf(marker);
        if (markerIndex < 0) {
            return "/";
        }

        var normalizedPath = requestUrl.substring(markerIndex + marker.length());
        if (normalizedPath.isBlank()) {
            return "/";
        }

        if (!normalizedPath.startsWith("/")) {
            normalizedPath = "/" + normalizedPath;
        }

        if (!normalizedPath.endsWith("/")) {
            throw ResponseException.notAcceptable("Der Pfad eines Ordners muss mit einem Schrägstrich (/) enden.");
        }

        return normalizeFolderPathInput(normalizedPath);
    }

    @Nonnull
    private static String getNormalizedFilePath(@Nonnull HttpServletRequest request) throws ResponseException {
        var requestUrl = request
                .getRequestURL()
                .toString();

        var marker = "/files/";
        var markerIndex = requestUrl.indexOf(marker);
        if (markerIndex < 0) {
            throw ResponseException.notAcceptable("Das Stammverzeichnis eines Speichers kann keine Datei sein.");
        }

        var normalizedPath = requestUrl.substring(markerIndex + marker.length());
        if (normalizedPath.isBlank()) {
            throw ResponseException.notAcceptable("Das Stammverzeichnis eines Speichers kann keine Datei sein.");
        }

        if (!normalizedPath.startsWith("/")) {
            normalizedPath = "/" + normalizedPath;
        }

        if (normalizedPath.endsWith("/")) {
            throw ResponseException.notAcceptable("Der Pfad einer Datei darf nicht mit einem Schrägstrich (/) enden.");
        }

        return normalizeFilePathInput(normalizedPath);
    }

    @Nonnull
    private static String getNormalizedFileContentPath(@Nonnull HttpServletRequest request) throws ResponseException {
        var requestUrl = request
                .getRequestURL()
                .toString();

        var marker = "/files-content/";
        var markerIndex = requestUrl.indexOf(marker);
        if (markerIndex < 0) {
            throw ResponseException.notAcceptable("Das Stammverzeichnis eines Speichers kann keine Datei sein.");
        }

        var normalizedPath = requestUrl.substring(markerIndex + marker.length());
        if (normalizedPath.isBlank()) {
            throw ResponseException.notAcceptable("Das Stammverzeichnis eines Speichers kann keine Datei sein.");
        }

        if (!normalizedPath.startsWith("/")) {
            normalizedPath = "/" + normalizedPath;
        }

        if (normalizedPath.endsWith("/")) {
            throw ResponseException.notAcceptable("Der Pfad einer Datei darf nicht mit einem Schrägstrich (/) enden.");
        }

        return normalizeFilePathInput(normalizedPath);
    }

    @Nonnull
    private static String getNormalizedFileMetadataPath(@Nonnull HttpServletRequest request) throws ResponseException {
        var requestUrl = request
                .getRequestURL()
                .toString();

        var marker = "/files-metadata/";
        var markerIndex = requestUrl.indexOf(marker);
        if (markerIndex < 0) {
            throw ResponseException.notAcceptable("Das Stammverzeichnis eines Speichers kann keine Datei sein.");
        }

        var normalizedPath = requestUrl.substring(markerIndex + marker.length());
        if (normalizedPath.isBlank()) {
            throw ResponseException.notAcceptable("Das Stammverzeichnis eines Speichers kann keine Datei sein.");
        }

        if (!normalizedPath.startsWith("/")) {
            normalizedPath = "/" + normalizedPath;
        }

        if (normalizedPath.endsWith("/")) {
            throw ResponseException.notAcceptable("Der Pfad einer Datei darf nicht mit einem Schrägstrich (/) enden.");
        }

        return normalizeFilePathInput(normalizedPath);
    }

    @Nonnull
    private static String normalizeFilePathInput(@Nonnull String path) throws ResponseException {
        if (path.trim().isBlank()) {
            throw ResponseException.notAcceptable("Der Pfad einer Datei darf nicht leer sein.");
        }
        if (path.trim().endsWith("/")) {
            throw ResponseException.notAcceptable("Der Pfad einer Datei darf nicht mit einem Schrägstrich (/) enden.");
        }
        try {
            return StoragePathUtils.normalizeDocumentPath(path);
        } catch (StorageException e) {
            throw ResponseException.badRequest(e.getMessage());
        }
    }

    @Nonnull
    private static String normalizeFolderPathInput(@Nonnull String path) throws ResponseException {
        try {
            return StoragePathUtils.normalizeFolderPath(path);
        } catch (StorageException e) {
            throw ResponseException.badRequest(e.getMessage());
        }
    }

    private static void validateReplacementFileExtension(@Nonnull String existingFilePath,
                                                         @Nonnull MultipartFile replacementFile) throws ResponseException {
        var existingExtension = StringUtils.extractExtensionFromFileName(StringUtils.getLastPathSegment(existingFilePath));
        var replacementExtension = StringUtils.extractExtensionFromFileName(replacementFile.getOriginalFilename());

        if (!existingExtension.equals(replacementExtension)) {
            throw ResponseException.badRequest("Der Dateiinhalt kann nur durch eine Datei mit derselben Dateiendung ersetzt werden.");
        }
    }

    // Only the content is checked: this area also holds formats that uploads do not allow, such as SVG or CSS.
    private static void validateFileContent(@Nonnull String filePath,
                                            @Nonnull MultipartFile file) throws ResponseException {
        var fileName = StringUtils.getLastPathSegment(filePath);
        var extension = StringUtils.extractExtensionFromFileName(fileName).orElse("");
        try {
            if (!file.isEmpty() && !FileFormatUtils.matchesContent(extension, file)) {
                throw ResponseException.badRequest(
                        "Der Inhalt der Datei %s passt nicht zur Dateiendung. Öffnen Sie die Datei, speichern Sie sie im passenden Format und laden Sie sie erneut hoch.",
                        StringUtils.quote(fileName)
                );
            }
        } catch (IOException e) {
            throw ResponseException.internalServerError(e, "Der Inhalt der Datei %s konnte nicht gelesen werden.", StringUtils.quote(fileName));
        }
    }

    private void ensureFilePathIsAvailable(@Nonnull Integer storageProviderId,
                                           @Nonnull String filePath,
                                           @Nonnull String message) throws ResponseException {
        var assetExists = assetRepository
                .findByStorageProviderIdAndStoragePathFromRoot(storageProviderId, filePath)
                .isPresent();
        if (assetExists || storageService.getDocument(storageProviderId, filePath).isPresent()) {
            throw ResponseException.conflict(message);
        }
    }

    @Nonnull
    private StorageProviderEntity getStorageProvider(@Nonnull Integer storageProviderId) throws ResponseException {
        var storageProvider = storageProviderService
                .retrieve(storageProviderId)
                .orElseThrow(ResponseException::notFound);
        if (storageProvider.getType() != StorageProviderType.Assets) {
            throw ResponseException.forbidden("Der angegebene Speicheranbieter ist kein Speicher für Dateien und Medien.");
        }
        return storageProvider;
    }

    // endregion

    /**
     * Files have no lock version, but every content or metadata write changes the `updated` timestamp of their index
     * item, so a client that states the timestamp it loaded gets the usual conflict instead of overwriting a newer file.
     * shortcut: check and write are not atomic, so two writes in the same instant can still overwrite each other; lock
     * the index item if concurrent replacements become common.
     */
    private static void requireBasedOnCurrentFile(@Nonnull String basedOnUpdated,
                                                  @Nullable VStorageIndexItemWithAssetEntity current) throws ResponseException {
        Instant expected;
        try {
            expected = Instant.parse(basedOnUpdated);
        } catch (DateTimeParseException e) {
            throw ResponseException.badRequest("Der Bearbeitungsstand der Datei ist ungültig.");
        }
        if (current == null || !expected.equals(current.getUpdated())) {
            throw ResponseException.conflictWithDetails(LockVersioned.CONFLICT_MESSAGE, LockVersioned.CONFLICT_DETAILS);
        }
    }
}
