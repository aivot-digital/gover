package de.aivot.prosuna.backend.plugins.core.v1.storage;

import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageFolder;
import de.aivot.prosuna.backend.storage.models.StorageItem;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import de.aivot.prosuna.backend.storage.utils.StoragePathUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedList;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Component
public class LocalDiskStorageProviderDefinitionV1 implements StorageProviderDefinition<LocalDiskStorageProviderDefinitionV1.Config> {
    /** Names of unfinished uploads. Folders do not list them, as a synchronization would add them to the index. */
    private static final String PARTIAL_UPLOAD_PREFIX = ".upload-";

    private final LocalDiskStorageProviderDefinitionPropertiesV1 properties;
    private final StorageProviderRepository storageProviderRepository;

    public LocalDiskStorageProviderDefinitionV1(LocalDiskStorageProviderDefinitionPropertiesV1 properties,
                                                StorageProviderRepository storageProviderRepository) {
        this.properties = properties;
        this.storageProviderRepository = storageProviderRepository;
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
    }

    @Nonnull
    @Override
    public String getName() {
        return "Lokaler Speicheranbieter";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Speichert Dateien auf dem lokalen Dateisystem des Servers.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                Bindet ein Verzeichnis im lokalen Dateisystem des Prosuna-Servers als Speicheranbieter ein.

                Dateien und Ordner werden direkt unterhalb des konfigurierten Speicherpfads gelesen, geschrieben und verwaltet. Der Anbieter eignet sich für Installationen, bei denen der Anwendung ein dauerhaftes lokales oder eingebundenes Dateisystem zur Verfügung steht.
                """;
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return "local_disk_storage";
    }

    @Nonnull
    @Override
    public String getComponentVersion() {
        return "1.0.0";
    }

    @Nonnull
    @Override
    public Boolean getSupportsMetadataAttributes() {
        return false;
    }

    @Nullable
    @Override
    public ConfigLayoutElement getProviderConfigLayout() throws ResponseException {
        ConfigLayoutElement config;
        try {
            config = ElementPOJOMapper.createFromPOJO(Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e);
        }

        var allowedRootsInfo = new AlertContentElement();
        allowedRootsInfo.setTitle("Erlaubte lokale Stammverzeichnisse");
        var configuredAllowedLocalRoots = properties.getAllowedLocalRoots();
        if (configuredAllowedLocalRoots == null || configuredAllowedLocalRoots.isEmpty()) {
            allowedRootsInfo.setAlertType(AlertType.Error);
            allowedRootsInfo.setText("""
                    Es sind keine erlaubten lokalen Stammverzeichnisse konfiguriert.
                    Lokale Speicheranbieter können nicht erstellt werden, bis mindestens ein erlaubtes lokales Stammverzeichnis konfiguriert ist.
                    """);
        } else {
            allowedRootsInfo.setAlertType(AlertType.Info);
            var allowedRootsList = new StringBuilder();
            for (var allowedRoot : configuredAllowedLocalRoots) {
                allowedRootsList.append("- ").append(allowedRoot).append("\n");
            }
            allowedRootsInfo.setText("Die folgenden lokalen Stammverzeichnisse sind erlaubt:\n" + allowedRootsList);
        }
        config.getChildren().add(allowedRootsInfo);

        return config;
    }

    @Override
    public void validateConfiguration(@Nonnull StorageProviderEntity provider, @Nonnull Config config) throws ResponseException {
        var configuredAllowedLocalRoots = properties.getAllowedLocalRoots();
        if (configuredAllowedLocalRoots == null || configuredAllowedLocalRoots.isEmpty()) {
            throw noAllowedLocalRootsConfiguredException();
        }

        var allowedLocalRoots = configuredAllowedLocalRoots.stream()
                .filter(path -> path != null && !path.isBlank())
                .map(LocalDiskStorageProviderDefinitionV1::toAbsoluteNormalizedPath)
                .toList();
        if (allowedLocalRoots.isEmpty()) {
            throw noAllowedLocalRootsConfiguredException();
        }

        var rootPathReal = config.getRealRootPath();
        var isAllowedRoot = allowedLocalRoots.stream()
                .anyMatch(rootPathReal::startsWith);
        if (!isAllowedRoot) {
            throw ResponseException.badRequest(
                    "Das Stammverzeichnis %s ist nicht zulässig. Es muss unter einem der konfigurierten erlaubten lokalen Stammverzeichnisse liegen."
                            .formatted(StringUtils.quote(rootPathReal.toString()))
            );
        }

        validateNonOverlappingRootPath(provider.getId(), rootPathReal);
    }

    @Override
    public Class<LocalDiskStorageProviderDefinitionV1.Config> getConfigClass() {
        return Config.class;
    }

    @Override
    public void initializeProvider(@Nonnull Config config) throws StorageException {
        var rootPathReal = config.getRealRootPath();
        try {
            Files.createDirectories(rootPathReal);
        } catch (IOException e) {
            throw localDiskError(e,
                    "Das Stammverzeichnis des Speicheranbieters konnte nicht erstellt werden.");
        }
    }

    @Override
    public boolean shouldResync(@Nullable Config oldConfig, @Nonnull Config newConfig) {
        if (oldConfig == null) {
            return true;
        }
        return !oldConfig.getRealRootPath().equals(newConfig.getRealRootPath());
    }

    @Override
    public void testConnection(@Nonnull Config config, @Nonnull Boolean mustCheckWritable) throws StorageException {
        var rootPathReal = config.getRealRootPath();
        var quotedRootPath = StringUtils.quote(rootPathReal.toString());
        if (!Files.isDirectory(rootPathReal)) {
            throw new StorageException(
                    "Die Verbindung zum lokalen Dateisystem konnte nicht hergestellt werden. " +
                            "Das Stammverzeichnis %s existiert nicht oder ist kein Verzeichnis.",
                    quotedRootPath
            );
        }
        if (!Files.isReadable(rootPathReal)) {
            throw new StorageException(
                    "Die Verbindung zum lokalen Dateisystem konnte nicht hergestellt werden. " +
                            "Das Stammverzeichnis %s ist nicht lesbar.",
                    quotedRootPath
            );
        }
        // A directory that can only be read is a valid storage for a read-only provider, so the plain connection
        // test must not require write access.
        if (mustCheckWritable && !Files.isWritable(rootPathReal)) {
            throw new StorageException(
                    "Das Stammverzeichnis %s des lokalen Dateisystems ist nicht beschreibbar.",
                    quotedRootPath
            );
        }
    }

    @Override
    public boolean writableCheckLeavesStorageUnchanged() {
        // The check asks the file system for the permission and creates no file.
        return true;
    }

    /**
     * Ensures the given path is prefixed with a single '/'.
     */
    private static String toPrefixWithSlash(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        return path.startsWith("/") ? path : "/" + path;
    }

    private static String toSuffixWithSlash(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        return path.endsWith("/") ? path : path + "/";
    }

    @Nonnull
    private static Path toAbsoluteNormalizedPath(@Nonnull String path) {
        return Path.of(path).toAbsolutePath().normalize();
    }

    private void validateNonOverlappingRootPath(@Nullable Integer providerId,
                                                @Nonnull Path rootPathReal) throws ResponseException {
        for (var existingProvider : storageProviderRepository.findAllByStorageProviderDefinitionKey(getKey())) {
            if (Objects.equals(existingProvider.getId(), providerId)) {
                continue;
            }

            var existingRootPath = getConfiguredRootPath(existingProvider);
            if (existingRootPath.isEmpty()) {
                continue;
            }

            if (pathsOverlap(rootPathReal, existingRootPath.get())) {
                throw ResponseException.badRequest(
                        "Das Stammverzeichnis %s überschneidet sich mit dem Stammverzeichnis %s des lokalen Speicheranbieters %s mit der ID %s. Lokale Speicheranbieter dürfen keine überlappenden Stammverzeichnisse verwenden."
                                .formatted(
                                        StringUtils.quote(rootPathReal.toString()),
                                        StringUtils.quote(existingRootPath.get().toString()),
                                        StringUtils.quote(existingProvider.getName()),
                                        StringUtils.quote(String.valueOf(existingProvider.getId()))
                                )
                );
            }
        }
    }

    @Nonnull
    private static Optional<Path> getConfiguredRootPath(@Nonnull StorageProviderEntity provider) {
        var rawRoot = provider.getConfiguration().getLiteral("root");
        if (!(rawRoot instanceof String root) || root.isBlank()) {
            return Optional.empty();
        }

        try {
            return Optional.of(toAbsoluteNormalizedPath(root));
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }

    private static boolean pathsOverlap(@Nonnull Path left, @Nonnull Path right) {
        return left.startsWith(right) || right.startsWith(left);
    }

    @Nonnull
    private static ResponseException noAllowedLocalRootsConfiguredException() {
        return ResponseException.badRequest(
                "Lokale Speicheranbieter können nicht erstellt werden, da keine erlaubten lokalen Stammverzeichnisse über storage.local.v1.allowed-local-roots konfiguriert sind."
        );
    }

    @Nonnull
    @Override
    public StorageFolder createFolder(@Nonnull Config config, @Nonnull String pathFromRoot) throws StorageException {
        var folderToCreatePathReal = getSecurePath(config.getRealRootPath(), pathFromRoot);

        try {
            ExternalRequestGuard.dispatch(() -> Files.createDirectories(folderToCreatePathReal));
            return withFileAttributes(new StorageFolder(
                    toSuffixWithSlash(toPrefixWithSlash(pathFromRoot)),
                    folderToCreatePathReal.getFileName().toString(),
                    new LinkedList<>(),
                    new LinkedList<>(),
                    false
            ), folderToCreatePathReal);
        } catch (IOException e) {
            throw localDiskError(e,
                    "Fehler beim Erstellen des Verzeichnisses %s.",
                    StringUtils.quote(pathFromRoot));
        }
    }

    @Nonnull
    @Override
    public Optional<StorageFolder> retrieveFolder(@Nonnull Config config, @Nonnull String pathFromRoot, boolean recursive) throws StorageException {
        // Get the path to the real root directory on the filesystem
        var rootPathReal = config.getRealRootPath();

        // Get the path to the real desired folder on the filesystem
        var folderToRetrievePathReal = getSecurePath(rootPathReal, pathFromRoot);

        // Check if the folder, which should be retrieved, exists
        if (!Files.exists(folderToRetrievePathReal) || !Files.isDirectory(folderToRetrievePathReal)) {
            return Optional.empty();
        }

        StorageFolder folder;
        if (recursive) {
            folder = retrieveFolderRecursive(rootPathReal, folderToRetrievePathReal, pathFromRoot);
        } else {
            folder = retrieveFolderFlat(rootPathReal, folderToRetrievePathReal, pathFromRoot);
        }

        return Optional.of(folder);
    }

    private StorageFolder retrieveFolderRecursive(@Nonnull Path rootPathReal,
                                                  @Nonnull Path folderToRetrievePathReal,
                                                  @Nonnull String pathFromRoot) throws StorageException {
        // Extract the name of this folder based on the real path
        var folderToRetrieveName = folderToRetrievePathReal
                .getFileName()
                .toString();

        // Create the folder object, which will be returned
        var folderObject = withFileAttributes(new StorageFolder(
                toSuffixWithSlash(toPrefixWithSlash(pathFromRoot)),
                folderToRetrieveName,
                new LinkedList<>(),
                new LinkedList<>(),
                false
        ), folderToRetrievePathReal);

        try (var files = Files.list(folderToRetrievePathReal)) {
            var children = files.toList();
            for (var childPathReal : children) {
                var pathFromRootToChild = rootPathReal.relativize(childPathReal).toString();
                pathFromRootToChild = toPrefixWithSlash(pathFromRootToChild);
                var filename = childPathReal.getFileName().toString();

                if (Files.isDirectory(childPathReal)) {
                    var subfolder = retrieveFolderRecursive(rootPathReal, childPathReal, pathFromRootToChild);
                    folderObject.addSubfolder(subfolder);
                } else if (Files.isRegularFile(childPathReal) && !filename.startsWith(PARTIAL_UPLOAD_PREFIX)) {
                    var attributes = readFileAttributes(childPathReal);
                    var document = withFileAttributes(new StorageDocument(pathFromRootToChild, filename, attributes.size(), StorageItemMetadata.empty()), attributes);
                    folderObject.addDocument(document);
                }
            }
        } catch (IOException e) {
            throw localDiskError(e,
                    "Fehler beim Lesen des Verzeichnisses %s.",
                    StringUtils.quote(pathFromRoot));
        }

        return folderObject;
    }

    /**
     * Retrieve a folder non-recursively, only listing its immediate subfolders and documents.
     *
     * @param rootPathReal             The real root path on the filesystem.
     * @param folderToRetrievePathReal The real folder path to retrieve on the filesystem.
     * @param pathFromRoot             The path from the root to the folder to retrieve.
     * @return The retrieved folder with its immediate subfolders and documents.
     */
    private StorageFolder retrieveFolderFlat(@Nonnull Path rootPathReal,
                                             @Nonnull Path folderToRetrievePathReal,
                                             @Nonnull String pathFromRoot) throws StorageException {
        // Extract the name of this folder based on the real path
        var folderToRetrieveName = folderToRetrievePathReal
                .getFileName()
                .toString();

        // Create the folder object, which will be returned
        var folderObject = withFileAttributes(new StorageFolder(
                toSuffixWithSlash(toPrefixWithSlash(pathFromRoot)),
                folderToRetrieveName,
                new LinkedList<>(),
                new LinkedList<>(),
                false
        ), folderToRetrievePathReal);

        // Extract the name from the folderToRetrievePath
        var folderName = folderToRetrievePathReal.getFileName().toString();
        folderObject.setName(folderName);

        // List all files and directories in the folder
        try (var dirEntries = Files.list(folderToRetrievePathReal)) {
            for (var childPathReal : dirEntries.toList()) {
                var pathFromTheRootToThisFile = rootPathReal
                        .relativize(childPathReal)
                        .toString();
                pathFromTheRootToThisFile = toPrefixWithSlash(pathFromTheRootToThisFile);
                var filename = childPathReal.getFileName().toString();

                if (Files.isDirectory(childPathReal)) {
                    var subfolder = withFileAttributes(new StorageFolder(
                            toSuffixWithSlash(pathFromTheRootToThisFile),
                            filename,
                            new LinkedList<>(),
                            new LinkedList<>(),
                            false
                    ), childPathReal);
                    folderObject.addSubfolder(subfolder);
                } else if (Files.isRegularFile(childPathReal) && !filename.startsWith(PARTIAL_UPLOAD_PREFIX)) {
                    var attributes = readFileAttributes(childPathReal);

                    var document = withFileAttributes(new StorageDocument(
                            pathFromTheRootToThisFile,
                            filename,
                            attributes.size(),
                            StorageItemMetadata.empty()
                    ), attributes);
                    folderObject.addDocument(document);
                }
            }
        } catch (IOException e) {
            throw localDiskError(e,
                    "Fehler beim Lesen des Verzeichnisses %s.",
                    StringUtils.quote(pathFromRoot));
        }

        return folderObject;
    }

    @Override
    public boolean folderExists(@Nonnull Config config, @Nonnull String path) {
        var folderToCheckPathReal = getSecurePath(config.getRealRootPath(), path);
        return Files.exists(folderToCheckPathReal) && Files.isDirectory(folderToCheckPathReal);
    }

    @Nonnull
    @Override
    public StorageFolder moveFolder(@Nonnull Config config,
                                    @Nonnull String sourcePathFromRoot,
                                    @Nonnull String targetPathFromRoot) throws StorageException {
        var sourcePathReal = getSecurePath(config.getRealRootPath(), sourcePathFromRoot);
        var targetPathReal = getSecurePath(config.getRealRootPath(), targetPathFromRoot);

        if (!Files.exists(sourcePathReal) || !Files.isDirectory(sourcePathReal)) {
            throw new StorageException("Der Quellordner %s konnte nicht gefunden werden.", StringUtils.quote(sourcePathFromRoot));
        }

        if (sourcePathReal.equals(targetPathReal)) {
            return retrieveFolder(config, toSuffixWithSlash(toPrefixWithSlash(targetPathFromRoot)), true)
                    .orElseThrow(() -> new StorageException("Der Ordner %s konnte nicht abgerufen werden.", StringUtils.quote(targetPathFromRoot)));
        }

        if (targetPathReal.startsWith(sourcePathReal)) {
            throw new StorageException("Der Zielordner %s darf nicht innerhalb des Quellordners %s liegen.", StringUtils.quote(targetPathFromRoot), StringUtils.quote(sourcePathFromRoot));
        }

        var targetParentDirectoryReal = targetPathReal.getParent();
        if (targetParentDirectoryReal == null || !Files.exists(targetParentDirectoryReal) || !Files.isDirectory(targetParentDirectoryReal)) {
            throw new StorageException("Das Zielverzeichnis für den Ordner %s existiert nicht.", StringUtils.quote(targetPathFromRoot));
        }

        if (Files.exists(targetPathReal)) {
            deleteFolder(config, targetPathFromRoot);
        }

        try {
            Files.move(sourcePathReal, targetPathReal, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw localDiskError(e,
                    "Fehler beim Verschieben des Ordners von %s nach %s.",
                    StringUtils.quote(sourcePathFromRoot),
                    StringUtils.quote(targetPathFromRoot));
        }

        return retrieveFolder(config, toSuffixWithSlash(toPrefixWithSlash(targetPathFromRoot)), true)
                .orElseGet(() -> new StorageFolder(
                        toSuffixWithSlash(toPrefixWithSlash(targetPathFromRoot)),
                        StringUtils.getLastPathSegment(targetPathFromRoot),
                        new LinkedList<>(),
                        new LinkedList<>(),
                        true
                ));
    }

    @Nonnull
    @Override
    public StorageFolder copyFolder(@Nonnull Config config,
                                    @Nonnull String sourcePathFromRoot,
                                    @Nonnull String targetPathFromRoot) throws StorageException {
        var sourcePathReal = getSecurePath(config.getRealRootPath(), sourcePathFromRoot);
        var targetPathReal = getSecurePath(config.getRealRootPath(), targetPathFromRoot);

        if (!Files.exists(sourcePathReal) || !Files.isDirectory(sourcePathReal)) {
            throw new StorageException("Der Quellordner %s konnte nicht gefunden werden.", StringUtils.quote(sourcePathFromRoot));
        }

        if (sourcePathReal.equals(targetPathReal)) {
            return retrieveFolder(config, toSuffixWithSlash(toPrefixWithSlash(targetPathFromRoot)), true)
                    .orElseThrow(() -> new StorageException("Der Ordner %s konnte nicht abgerufen werden.", StringUtils.quote(targetPathFromRoot)));
        }

        if (targetPathReal.startsWith(sourcePathReal)) {
            throw new StorageException("Der Zielordner %s darf nicht innerhalb des Quellordners %s liegen.", StringUtils.quote(targetPathFromRoot), StringUtils.quote(sourcePathFromRoot));
        }

        var targetParentDirectoryReal = targetPathReal.getParent();
        if (targetParentDirectoryReal == null || !Files.exists(targetParentDirectoryReal) || !Files.isDirectory(targetParentDirectoryReal)) {
            throw new StorageException("Das Zielverzeichnis für den Ordner %s existiert nicht.", StringUtils.quote(targetPathFromRoot));
        }

        if (Files.exists(targetPathReal)) {
            deleteFolder(config, targetPathFromRoot);
        }

        try (var sourceEntries = Files.walk(sourcePathReal)) {
            for (var sourceEntry : sourceEntries.toList()) {
                try {
                    var relative = sourcePathReal.relativize(sourceEntry);
                    var targetEntry = targetPathReal.resolve(relative);

                    if (Files.isDirectory(sourceEntry)) {
                        Files.createDirectories(targetEntry);
                    } else {
                        Files.copy(sourceEntry, targetEntry, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (IOException e) {
                    throw localDiskError(e,
                            "Fehler beim Kopieren des Ordners von %s nach %s.",
                            StringUtils.quote(sourcePathFromRoot),
                            StringUtils.quote(targetPathFromRoot));
                }
            }
        } catch (IOException e) {
            throw localDiskError(e,
                    "Fehler beim Kopieren des Ordners von %s nach %s.",
                    StringUtils.quote(sourcePathFromRoot),
                    StringUtils.quote(targetPathFromRoot));
        }

        return retrieveFolder(config, toSuffixWithSlash(toPrefixWithSlash(targetPathFromRoot)), true)
                .orElseGet(() -> new StorageFolder(
                        toSuffixWithSlash(toPrefixWithSlash(targetPathFromRoot)),
                        StringUtils.getLastPathSegment(targetPathFromRoot),
                        new LinkedList<>(),
                        new LinkedList<>(),
                        true
                ));
    }

    @Override
    public void deleteFolder(@Nonnull Config config, @Nonnull String path) throws StorageException {
        var folderToDeletePathReal = getSecurePath(config.getRealRootPath(), path);

        try {
            var filesToDelete = Files.walk(folderToDeletePathReal)
                    .map(Path::toFile)
                    .sorted((a, b) -> -a.compareTo(b)) // Delete files before directories
                    .toList();

            for (var file : filesToDelete) {
                if (!file.delete()) {
                    throw new StorageException(
                            "Fehler beim Löschen der Datei oder des Verzeichnisses %s.",
                            StringUtils.quote(config.getRealRootPath().relativize(file.toPath()).toString())
                    );
                }
            }
        } catch (NoSuchFileException e) {
            // If the folder does not exist, we can consider it as already deleted, so we ignore this exception
            return;
        } catch (IOException e) {
            throw localDiskError(e,
                    "Fehler beim Löschen des Verzeichnisses %s.",
                    StringUtils.quote(path));
        }
    }

    @Nonnull
    @Override
    public String resolveDocumentPath(@Nonnull String pathFromRoot) throws StorageException {
        var fileNameIndex = pathFromRoot.lastIndexOf('/') + 1;
        var resolvedPath = pathFromRoot.substring(0, fileNameIndex) + sanitizeFilename(pathFromRoot.substring(fileNameIndex));
        for (var name : resolvedPath.split("/")) {
            // File systems limit the bytes of a name, and folders keep their umlauts.
            if (name.getBytes(StandardCharsets.UTF_8).length > 255) throw StoragePathUtils.nameTooLong(name);
        }
        return resolvedPath;
    }

    @Nonnull
    @Override
    public StorageDocument storeDocument(@Nonnull Config config, @Nonnull String path, @Nonnull InputStream data, @Nonnull StorageItemMetadata metadata) throws StorageException {
        // Check if the parent directory exists
        var documentPathReal = getSecurePath(config.getRealRootPath(), path);
        var parentDirectoryReal = documentPathReal.getParent();
        if (parentDirectoryReal == null || !Files.exists(parentDirectoryReal) || !Files.isDirectory(parentDirectoryReal)) {
            throw new StorageException("Das übergeordnete Verzeichnis für die Datei %s existiert nicht.", StringUtils.quote(path));
        }

        // Sanitize the filename
        var sanitizedFilename = sanitizeFilename(documentPathReal.getFileName().toString());
        var sanitizedDocumentPathReal = parentDirectoryReal.resolve(sanitizedFilename);

        // Write the data to another file first. If writing fails or is given up, no partial file remains and the
        // previous one is kept. Another upload to the same path can neither be mixed up with this one nor be deleted.
        var partialDocumentPathReal = parentDirectoryReal.resolve(PARTIAL_UPLOAD_PREFIX + UUID.randomUUID());
        try {
            try {
                Files.copy(data, partialDocumentPathReal);
                ExternalRequestGuard.dispatch(() ->
                        Files.move(partialDocumentPathReal, sanitizedDocumentPathReal, StandardCopyOption.REPLACE_EXISTING));
            } finally {
                Files.deleteIfExists(partialDocumentPathReal);
            }
            var relativePathFromRoot = config.getRealRootPath().relativize(sanitizedDocumentPathReal).toString();
            relativePathFromRoot = toPrefixWithSlash(relativePathFromRoot);
            var attributes = readFileAttributes(sanitizedDocumentPathReal);
            return withFileAttributes(new StorageDocument(relativePathFromRoot, sanitizedFilename, attributes.size(), StorageItemMetadata.empty()), attributes);
        } catch (IOException e) {
            throw localDiskError(e,
                    "Fehler beim Speichern der Datei %s.",
                    StringUtils.quote(path));
        }
    }

    @Nonnull
    @Override
    public Optional<StorageDocument> retrieveDocument(@Nonnull Config config, @Nonnull String pathFromRoot) throws StorageException {
        var documentPathReal = getSecurePath(config.getRealRootPath(), pathFromRoot);
        if (!Files.exists(documentPathReal) || !Files.isRegularFile(documentPathReal)) {
            return Optional.empty();
        }
        var relativePathFromRoot = config.getRealRootPath().relativize(documentPathReal).toString();
        relativePathFromRoot = toPrefixWithSlash(relativePathFromRoot);

        var attributes = readFileAttributes(documentPathReal);

        var document = withFileAttributes(new StorageDocument(relativePathFromRoot, documentPathReal.getFileName().toString(), attributes.size(), StorageItemMetadata.empty()), attributes);
        return Optional.of(document);
    }

    @Nonnull
    @Override
    public InputStream retrieveDocumentContent(@Nonnull Config config, @Nonnull String pathFromRoot) throws StorageException {
        var documentPathReal = getSecurePath(config.getRealRootPath(), pathFromRoot);
        try {
            return Files.newInputStream(documentPathReal);
        } catch (IOException e) {
            throw localDiskError(e,
                    "Fehler beim Lesen der Datei %s.",
                    StringUtils.quote(pathFromRoot));
        }
    }

    @Override
    public boolean documentExists(@Nonnull Config config, @Nonnull String path) {
        var documentPathReal = getSecurePath(config.getRealRootPath(), path);
        return Files.exists(documentPathReal) && Files.isRegularFile(documentPathReal);
    }

    @Nonnull
    @Override
    public StorageDocument moveDocument(@Nonnull Config config,
                                        @Nonnull String sourcePathFromRoot,
                                        @Nonnull String targetPathFromRoot) throws StorageException {
        var sourcePathReal = getSecurePath(config.getRealRootPath(), sourcePathFromRoot);
        var targetPathReal = getSecurePath(config.getRealRootPath(), targetPathFromRoot);

        if (!Files.exists(sourcePathReal) || !Files.isRegularFile(sourcePathReal)) {
            throw new StorageException("Die Quelldatei %s konnte nicht gefunden werden.", StringUtils.quote(sourcePathFromRoot));
        }

        var targetParentDirectoryReal = targetPathReal.getParent();
        if (targetParentDirectoryReal == null || !Files.exists(targetParentDirectoryReal) || !Files.isDirectory(targetParentDirectoryReal)) {
            throw new StorageException("Das Zielverzeichnis für die Datei %s existiert nicht.", StringUtils.quote(targetPathFromRoot));
        }

        var sanitizedTargetFilename = sanitizeFilename(targetPathReal.getFileName().toString());
        var sanitizedTargetPathReal = targetParentDirectoryReal.resolve(sanitizedTargetFilename);

        try {
            Files.move(sourcePathReal, sanitizedTargetPathReal, StandardCopyOption.REPLACE_EXISTING);
            var relativeTargetPathFromRoot = config.getRealRootPath().relativize(sanitizedTargetPathReal).toString();
            relativeTargetPathFromRoot = toPrefixWithSlash(relativeTargetPathFromRoot);
            var attributes = readFileAttributes(sanitizedTargetPathReal);
            return withFileAttributes(new StorageDocument(relativeTargetPathFromRoot, sanitizedTargetFilename, attributes.size(), StorageItemMetadata.empty()), attributes);
        } catch (IOException e) {
            throw localDiskError(e,
                    "Fehler beim Verschieben der Datei von %s nach %s.",
                    StringUtils.quote(sourcePathFromRoot),
                    StringUtils.quote(targetPathFromRoot));
        }
    }

    @Nonnull
    @Override
    public StorageDocument copyDocument(@Nonnull Config config,
                                        @Nonnull String sourcePathFromRoot,
                                        @Nonnull String targetPathFromRoot) throws StorageException {
        var sourcePathReal = getSecurePath(config.getRealRootPath(), sourcePathFromRoot);
        var targetPathReal = getSecurePath(config.getRealRootPath(), targetPathFromRoot);

        if (!Files.exists(sourcePathReal) || !Files.isRegularFile(sourcePathReal)) {
            throw new StorageException("Die Quelldatei %s konnte nicht gefunden werden.", StringUtils.quote(sourcePathFromRoot));
        }

        var targetParentDirectoryReal = targetPathReal.getParent();
        if (targetParentDirectoryReal == null || !Files.exists(targetParentDirectoryReal) || !Files.isDirectory(targetParentDirectoryReal)) {
            throw new StorageException("Das Zielverzeichnis für die Datei %s existiert nicht.", StringUtils.quote(targetPathFromRoot));
        }

        var sanitizedTargetFilename = sanitizeFilename(targetPathReal.getFileName().toString());
        var sanitizedTargetPathReal = targetParentDirectoryReal.resolve(sanitizedTargetFilename);

        try {
            Files.copy(sourcePathReal, sanitizedTargetPathReal, StandardCopyOption.REPLACE_EXISTING);
            var relativeTargetPathFromRoot = config.getRealRootPath().relativize(sanitizedTargetPathReal).toString();
            relativeTargetPathFromRoot = toPrefixWithSlash(relativeTargetPathFromRoot);
            var attributes = readFileAttributes(sanitizedTargetPathReal);
            return withFileAttributes(new StorageDocument(relativeTargetPathFromRoot, sanitizedTargetFilename, attributes.size(), StorageItemMetadata.empty()), attributes);
        } catch (IOException e) {
            throw localDiskError(e,
                    "Fehler beim Kopieren der Datei von %s nach %s.",
                    StringUtils.quote(sourcePathFromRoot),
                    StringUtils.quote(targetPathFromRoot));
        }
    }

    @Override
    public void deleteDocument(@Nonnull Config config, @Nonnull String path) throws StorageException {
        var documentPathReal = getSecurePath(config.getRealRootPath(), path);
        try {
            Files.delete(documentPathReal);
        } catch (IOException e) {
            if (e instanceof java.nio.file.NoSuchFileException) {
                // If the file does not exist, we can consider it as already deleted, so we ignore this exception
                return;
            }

            throw localDiskError(e,
                    "Fehler beim Löschen der Datei %s.",
                    StringUtils.quote(path));
        }
    }

    /**
     * Get a pathFromRoot resolved against a base directory with basic sanitization to prevent pathFromRoot traversal attacks. Given the base directory /home/user/storage and the
     * input pathFromRoot /test.txt will return /home/user/storage/test.txt. Given the base directory /home/user/storage and the input pathFromRoot / will return
     * /home/user/storage/. Given the base directory /home/user/storage and the input pathFromRoot ./subdir/file.txt will return /home/user/storage/subdir/file.txt. Given the base
     * directory /home/user/storage and the input pathFromRoot /../etc/passwd will throw a SecurityException.
     *
     * @param baseDirectory The base directory to resolve against.
     * @param path          The input pathFromRoot to sanitize and resolve.
     * @return The securely resolved pathFromRoot.
     */
    @Nonnull
    protected static Path getSecurePath(@Nonnull Path baseDirectory, @Nonnull String path) {
        // Normalize the base directory to ensure consistent comparison
        Path normalizedBase = baseDirectory.toAbsolutePath().normalize();

        // Resolve the input pathFromRoot against the base directory and normalize
        Path resolved;
        if (path.startsWith(".")) {
            resolved = normalizedBase.resolve(path).normalize();
        } else {
            resolved = normalizedBase.resolve("." + path).normalize();
        }

        // Ensure the resolved pathFromRoot is within the base directory
        if (!resolved.startsWith(normalizedBase)) {
            throw new SecurityException("Der angegebene Pfad liegt außerhalb des erlaubten Speicherverzeichnisses: " + path);
        }

        return resolved;
    }

    /**
     * Sanitize a filename by removing potentially dangerous characters and patterns. This method ensures the filename does not contain pathFromRoot segments, special characters,
     * or hidden file indicators.
     *
     * @param filename The input filename to sanitize.
     * @return The sanitized filename.
     */
    @Nonnull
    protected static String sanitizeFilename(@Nullable String filename) {
        if (filename == null || filename.isEmpty()) {
            return "default_filename_" + System.currentTimeMillis();
        }

        // 1. Replace all non-alphanumeric/dot/hyphen characters with an underscore
        // This removes spaces, slashes, and special characters like : * ? " < > |
        var sanitized = StringUtils
                .replaceSpecialGermanCharacters(filename)
                .replaceAll("[^a-zA-Z0-9( .)_-]", "_");

        // 2. Prevent hidden files (starting with a dot) or empty names
        if (sanitized.startsWith(".") || sanitized.isEmpty()) {
            sanitized = "file_" + sanitized;
        }

        return sanitized;
    }

    @Nonnull
    private static StorageException localDiskError(@Nonnull IOException cause, @Nonnull String format, Object... args) {
        // Filesystem exception messages can contain absolute server paths. Only expose known reasons.
        String reason = switch (cause) {
            case AccessDeniedException ignored -> "Der Zugriff wurde verweigert.";
            case NoSuchFileException ignored -> "Die Datei oder das Verzeichnis wurde nicht gefunden.";
            case FileAlreadyExistsException ignored -> "Unter diesem Namen existiert bereits eine Datei oder ein Verzeichnis.";
            case DirectoryNotEmptyException ignored -> "Das Verzeichnis ist nicht leer.";
            default -> switch (cause instanceof FileSystemException fs ? fs.getReason() : cause.getMessage()) {
                case "No space left on device", "Disk quota exceeded" -> "Es steht kein Speicherplatz mehr zur Verfügung.";
                case "Read-only file system" -> "Das Dateisystem ist schreibgeschützt.";
                case "Permission denied", "Operation not permitted" -> "Der Zugriff wurde verweigert.";
                case null, default -> null;
            };
        };
        var message = format.formatted(args);
        return new StorageException(reason == null ? message : message + " " + reason, cause);
    }

    @Nonnull
    private static BasicFileAttributes readFileAttributes(@Nonnull Path path) throws StorageException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class);
        } catch (IOException e) {
            throw localDiskError(e,
                    "Fehler beim Lesen der Dateiattribute für %s.",
                    StringUtils.quote(path.getFileName().toString()));
        }
    }

    @Nonnull
    private static <T extends StorageItem> T withFileAttributes(@Nonnull T item,
                                                                @Nonnull Path path) throws StorageException {
        return withFileAttributes(item, readFileAttributes(path));
    }

    @Nonnull
    private static <T extends StorageItem> T withFileAttributes(@Nonnull T item,
                                                                @Nonnull BasicFileAttributes attributes) {
        item
                .setCreated(attributes.creationTime().toInstant())
                .setUpdated(attributes.lastModifiedTime().toInstant());
        return item;
    }

    @LayoutElementPOJOBinding(id = "config", type = ElementType.ConfigLayout)
    public static class Config {
        @InputElementPOJOBinding(id = "root", type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Stammverzeichnis"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Das Verzeichnis auf dem Server, in dem die Dateien gespeichert werden."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        public String root;

        public Path getRealRootPath() {
            return Path.of(root).toAbsolutePath().normalize();
        }
    }
}
