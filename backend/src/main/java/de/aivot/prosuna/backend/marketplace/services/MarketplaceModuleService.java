package de.aivot.prosuna.backend.marketplace.services;

import de.aivot.prosuna.backend.dataObject.permissions.DataObjectPermissionProvider;
import de.aivot.prosuna.backend.dataObject.services.DataObjectSchemaService;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.marketplace.dtos.MarketplaceModuleDetails;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.preset.entities.PresetVersionEntityId;
import de.aivot.prosuna.backend.preset.permissions.PresetPermissionProvider;
import de.aivot.prosuna.backend.preset.repositories.PresetVersionRepository;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class MarketplaceModuleService {
    private final ProcessNodeService processNodeService;
    private final PresetVersionRepository presetVersionRepository;
    private final DataObjectSchemaService dataObjectSchemaService;
    private final PermissionService permissionService;
    private final MarketplaceClient marketplaceClient;

    MarketplaceModuleService(@Nonnull ProcessNodeService processNodeService,
                             @Nonnull PresetVersionRepository presetVersionRepository,
                             @Nonnull DataObjectSchemaService dataObjectSchemaService,
                             @Nonnull PermissionService permissionService,
                             @Nonnull MarketplaceClient marketplaceClient) {
        this.processNodeService = processNodeService;
        this.presetVersionRepository = presetVersionRepository;
        this.dataObjectSchemaService = dataObjectSchemaService;
        this.permissionService = permissionService;
        this.marketplaceClient = marketplaceClient;
    }

    @Nonnull
    public Optional<MarketplaceModuleDetails> retrieveForProcessNode(@Nullable Jwt jwt,
                                                                    @Nonnull Integer nodeId,
                                                                    @Nonnull String fieldId,
                                                                    @Nonnull String elementId,
                                                                    @Nonnull String moduleId) throws ResponseException {
        var root = processNodeService.retrieveStoredUiDefinition(jwt, nodeId, fieldId);
        return retrieveForStoredLink(root, elementId, moduleId);
    }

    @Nonnull
    public Optional<MarketplaceModuleDetails> retrieveForPresetVersion(@Nullable Jwt jwt,
                                                                      @Nonnull PresetVersionEntityId id,
                                                                      @Nonnull String elementId,
                                                                      @Nonnull String moduleId) throws ResponseException {
        permissionService.requireSystemPermission(jwt, PresetPermissionProvider.PRESET_READ);
        var preset = presetVersionRepository.findById(id).orElseThrow(ResponseException::notFound);
        return retrieveForStoredLink(preset.getRootElement(), elementId, moduleId);
    }

    @Nonnull
    public Optional<MarketplaceModuleDetails> retrieveForDataObjectSchema(@Nullable Jwt jwt,
                                                                         @Nonnull String schemaKey,
                                                                         @Nonnull String elementId,
                                                                         @Nonnull String moduleId) throws ResponseException {
        permissionService.requireSystemPermission(jwt, DataObjectPermissionProvider.OBJECT_SCHEMA_READ);
        var schema = dataObjectSchemaService.retrieve(schemaKey).orElseThrow(ResponseException::notFound);
        return retrieveForStoredLink(schema.getSchema(), elementId, moduleId);
    }

    @Nonnull
    private Optional<MarketplaceModuleDetails> retrieveForStoredLink(@Nullable BaseElement root,
                                                                    @Nonnull String elementId,
                                                                    @Nonnull String moduleId) throws ResponseException {
        if (!hasStoredLink(root, elementId, moduleId)) {
            return Optional.empty();
        }
        return marketplaceClient.retrieve(moduleId);
    }

    private static boolean hasStoredLink(@Nullable BaseElement element,
                                         @Nonnull String elementId,
                                         @Nonnull String moduleId) {
        if (element instanceof GroupLayoutElement group && elementId.equals(group.getId())) {
            var link = group.getMarketplaceLink();
            return link != null && moduleId.equals(link.getMarketplaceId());
        }
        return element instanceof LayoutElement<?> layout && layout.getChildren().stream()
                .anyMatch(child -> hasStoredLink(child, elementId, moduleId));
    }
}
