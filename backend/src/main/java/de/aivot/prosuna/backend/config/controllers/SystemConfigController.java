package de.aivot.prosuna.backend.config.controllers;

import de.aivot.prosuna.backend.asset.configs.DefaultStorageAssetsSystemConfigDefinition;
import de.aivot.prosuna.backend.audit.enums.AuditAction;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.config.dtos.SystemConfigRequestDto;
import de.aivot.prosuna.backend.config.dtos.SystemConfigResponseDto;
import de.aivot.prosuna.backend.config.entities.SystemConfigEntity;
import de.aivot.prosuna.backend.config.filters.SystemConfigFilter;
import de.aivot.prosuna.backend.config.models.SystemConfigDefinition;
import de.aivot.prosuna.backend.config.permissions.ConfigPermissionProvider;
import de.aivot.prosuna.backend.config.services.SystemConfigService;
import de.aivot.prosuna.backend.elements.dtos.ElementValuesDerivationRequestDTO;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.configs.DefaultStorageProcessAttachmentsSystemConfigDefinition;
import de.aivot.prosuna.backend.storage.permissions.StoragePermissionProvider;
import de.aivot.prosuna.backend.user.configs.DefaultUserSystemRoleSystemConfigDefinition;
import de.aivot.prosuna.backend.userRoles.configs.MostPrivilegedSystemRoleSystemConfigDefinition;
import de.aivot.prosuna.backend.userRoles.permissions.SystemRolePermissionProvider;
import de.aivot.prosuna.backend.user.services.UserService;
import de.aivot.prosuna.backend.utils.StringUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * This controller provides functionality to list, retrieve and update system configurations.
 */
@RestController
@RequestMapping("/api/system-configs/")
@Tag(
        name = OpenApiConstants.Tags.SystemConfigsName,
        description = OpenApiConstants.Tags.SystemConfigDescription
)
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class SystemConfigController {
    private final ScopedAuditService auditService;
    private final SystemConfigService systemConfigService;
    private final UserService userService;
    private final PermissionService permissionService;
    private final ElementDerivationService elementDerivationService;

    @Autowired
    public SystemConfigController(AuditService auditService,
                                  SystemConfigService systemConfigService,
                                  UserService userService,
                                  PermissionService permissionService,
                                  ElementDerivationService elementDerivationService) {
        this.auditService = auditService.createScopedAuditService(SystemConfigController.class, "Systemkonfiguration");
        this.systemConfigService = systemConfigService;
        this.userService = userService;
        this.permissionService = permissionService;
        this.elementDerivationService = elementDerivationService;
    }

    @GetMapping("")
    @Operation(
            summary = "List System Configurations",
            description = "Retrieve a paginated list of system configurations with optional filtering. " +
                    "Requires the system-level permission `" + ConfigPermissionProvider.SYSTEM_CONFIG_READ + "`."
    )
    public Page<SystemConfigResponseDto> list(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @ParameterObject @PageableDefault Pageable pageable,
            @Nonnull @ParameterObject @Valid SystemConfigFilter filter
    ) throws ResponseException {
        permissionService
                .requireSystemPermission(jwt, ConfigPermissionProvider.SYSTEM_CONFIG_READ);

        return systemConfigService
                .list(pageable, filter)
                .map(entity -> {
                    var def = systemConfigService
                            .getDefinition(entity.getKey())
                            .orElseThrow(RuntimeException::new); // This should never happen

                    try {
                        return SystemConfigResponseDto.fromEntity(entity, def);
                    } catch (ResponseException e) {
                        throw new RuntimeException(e); // This should never happen
                    }
                });
    }

    @GetMapping("resource-defaults/")
    @Operation(
            summary = "Retrieve Resource Defaults",
            description = "Returns the default role and storage assignments the caller can read. Role assignments require `" +
                    SystemRolePermissionProvider.SYSTEM_ROLE_READ + "` and storage assignments require `" +
                    StoragePermissionProvider.STORAGE_PROVIDER_READ + "`."
    )
    public ResponseEntity<Map<String, String>> retrieveResourceDefaults(
            @Nullable @AuthenticationPrincipal Jwt jwt
    ) throws ResponseException {
        var defaults = new HashMap<String, String>();

        if (permissionService.hasSystemPermission(jwt, SystemRolePermissionProvider.SYSTEM_ROLE_READ)) {
            addDefault(defaults, DefaultUserSystemRoleSystemConfigDefinition.KEY);
            addDefault(defaults, MostPrivilegedSystemRoleSystemConfigDefinition.KEY);
        }

        if (permissionService.hasSystemPermission(jwt, StoragePermissionProvider.STORAGE_PROVIDER_READ)) {
            addDefault(defaults, DefaultStorageProcessAttachmentsSystemConfigDefinition.KEY);
            addDefault(defaults, DefaultStorageAssetsSystemConfigDefinition.DEFAULT_STORAGE_ASSETS_KEY);
        }

        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(defaults);
    }

    private void addDefault(@Nonnull Map<String, String> defaults, @Nonnull String key) throws ResponseException {
        systemConfigService.retrieve(key).getValueAsString().ifPresent(value -> defaults.put(key, value));
    }

    @GetMapping("definitions/")
    @Operation(
            summary = "List System Configuration Definitions",
            description = "Retrieve a list of all system configuration definitions. This endpoint can be used to get metadata about the available system configurations, such as their types, categories and descriptions. This is especially useful for clients to dynamically adapt to available configurations. " +
                    "Requires the system-level permission `" + ConfigPermissionProvider.SYSTEM_CONFIG_READ + "`."
    )
    public List<SystemConfigDefinition<?>> list(
            @Nullable @AuthenticationPrincipal Jwt jwt
    ) throws ResponseException {
        permissionService
                .requireSystemPermission(jwt, ConfigPermissionProvider.SYSTEM_CONFIG_READ);

        return systemConfigService
                .getSystemConfigDefinitions();
    }

    @PostMapping("definitions/derive/")
    @Operation(
            summary = "Derive System Configuration Category",
            description = "Derives configuration values against the configuration elements of all system configuration definitions in a category. " +
                    "Requires the system-level permission `" + ConfigPermissionProvider.SYSTEM_CONFIG_READ + "`."
    )
    public DerivedRuntimeElementData deriveCategory(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @RequestParam String category,
            @Nonnull @Valid @RequestBody ElementValuesDerivationRequestDTO request
    ) throws ResponseException {
        permissionService
                .requireSystemPermission(jwt, ConfigPermissionProvider.SYSTEM_CONFIG_READ);

        var configElements = systemConfigService
                .getSystemConfigDefinitions()
                .stream()
                .filter(definition -> definition.getCategory().equals(category))
                .map(SystemConfigDefinition::getConfigElement)
                .filter(BaseFormElement.class::isInstance)
                .map(BaseFormElement.class::cast)
                .collect(Collectors.toCollection(LinkedList::new));

        if (configElements.isEmpty()) {
            throw ResponseException.notFound();
        }

        var categoryLayout = new GroupLayoutElement()
                .setChildren(configElements);
        categoryLayout.setId(category);

        return elementDerivationService.derive(new ElementDerivationRequest(
                categoryLayout,
                request.authoredElementValues(),
                request.derivationOptions()
        ));
    }

    @PutMapping("{key}/")
    @Operation(
            summary = "Update System Configuration",
            description = "Update the value of a specific system configuration identified by its key. " +
                    "Requires the system-level permission `" + ConfigPermissionProvider.SYSTEM_CONFIG_UPDATE + "`."
    )
    public SystemConfigResponseDto update(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable String key,
            @Nonnull @RequestBody @Valid SystemConfigRequestDto updateRequest
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        permissionService
                .requireSystemPermission(user.getId(), ConfigPermissionProvider.SYSTEM_CONFIG_UPDATE);

        var def = systemConfigService
                .getDefinition(key)
                .orElseThrow(() -> ResponseException.notFound("Für den Schlüssel \"" + key + "\" wurde keine Systemkonfiguration gefunden."));

        var entity = updateRequest
                .toEntity();

        var config = systemConfigService
                .save(key, entity, Boolean.TRUE.equals(updateRequest.changeConfirmed()));

        // Log the action of updating the system configuration
        auditService
                .create()
                .withUser(user)
                .withAuditAction(
                        AuditAction.Update,
                        SystemConfigEntity.class,
                        config.getKey(),
                        "key"
                )
                .withMessage(
                        "Die Systemkonfiguration %s wurde von der Mitarbeiter:in %s aktualisiert.",
                        StringUtils.quote(config.getKey()),
                        StringUtils.quote(user.getFullName())
                )
                .log();

        return SystemConfigResponseDto
                .fromEntity(config, def);
    }
}
