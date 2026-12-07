package de.aivot.prosuna.backend.marketplace.controllers;

import de.aivot.prosuna.backend.dataObject.permissions.DataObjectPermissionProvider;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.marketplace.dtos.MarketplaceModuleDetails;
import de.aivot.prosuna.backend.marketplace.services.MarketplaceModuleService;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.preset.entities.PresetVersionEntityId;
import de.aivot.prosuna.backend.preset.permissions.PresetPermissionProvider;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;
import java.util.UUID;

@RestController
@Tag(name = "Marketplace")
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class MarketplaceModuleController {
    private final MarketplaceModuleService marketplaceModuleService;

    public MarketplaceModuleController(@Nonnull MarketplaceModuleService marketplaceModuleService) {
        this.marketplaceModuleService = marketplaceModuleService;
    }

    @GetMapping("/api/process-nodes/{nodeId}/marketplace-module/")
    @Operation(
            summary = "Retrieve Marketplace Details for a Process Node",
            description = "Returns details for a group linked in a stored UI definition. Requires `" +
                    ProcessPermissionProvider.PROCESS_DEFINITION_READ + "` for the node's process."
    )
    public ResponseEntity<MarketplaceModuleDetails> retrieveForProcessNode(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Integer nodeId,
            @Nonnull @RequestParam String fieldId,
            @Nonnull @RequestParam String elementId,
            @Nonnull @RequestParam String moduleId
    ) throws ResponseException {
        return respond(marketplaceModuleService.retrieveForProcessNode(jwt, nodeId, fieldId, elementId, moduleId));
    }

    @GetMapping("/api/presets/{presetKey}/versions/{version}/marketplace-module/")
    @Operation(
            summary = "Retrieve Marketplace Details for a Preset Version",
            description = "Returns details for a group linked in the stored preset version. Requires `" +
                    PresetPermissionProvider.PRESET_READ + "`."
    )
    public ResponseEntity<MarketplaceModuleDetails> retrieveForPresetVersion(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable UUID presetKey,
            @Nonnull @PathVariable Integer version,
            @Nonnull @RequestParam String elementId,
            @Nonnull @RequestParam String moduleId
    ) throws ResponseException {
        var id = new PresetVersionEntityId(presetKey, version);
        return respond(marketplaceModuleService.retrieveForPresetVersion(jwt, id, elementId, moduleId));
    }

    @GetMapping("/api/data-objects/{schemaKey}/marketplace-module/")
    @Operation(
            summary = "Retrieve Marketplace Details for a Data Model",
            description = "Returns details for a group linked in the stored data model. Requires `" +
                    DataObjectPermissionProvider.OBJECT_SCHEMA_READ + "`."
    )
    public ResponseEntity<MarketplaceModuleDetails> retrieveForDataObjectSchema(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable String schemaKey,
            @Nonnull @RequestParam String elementId,
            @Nonnull @RequestParam String moduleId
    ) throws ResponseException {
        return respond(marketplaceModuleService.retrieveForDataObjectSchema(jwt, schemaKey, elementId, moduleId));
    }

    @Nonnull
    private static ResponseEntity<MarketplaceModuleDetails> respond(@Nonnull Optional<MarketplaceModuleDetails> module) {
        var cacheControl = CacheControl.noStore();
        return module.map(value -> ResponseEntity.ok().cacheControl(cacheControl).body(value))
                .orElseGet(() -> ResponseEntity.notFound().cacheControl(cacheControl).build());
    }
}
