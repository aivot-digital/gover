package de.aivot.prosuna.backend.marketplace.services;

import de.aivot.prosuna.backend.dataObject.entities.DataObjectSchemaEntity;
import de.aivot.prosuna.backend.dataObject.permissions.DataObjectPermissionProvider;
import de.aivot.prosuna.backend.dataObject.services.DataObjectSchemaService;
import de.aivot.prosuna.backend.elements.models.elements.layout.DialogLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.marketplace.controllers.MarketplaceModuleController;
import de.aivot.prosuna.backend.marketplace.dtos.MarketplaceModuleDetails;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.preset.entities.PresetVersionEntity;
import de.aivot.prosuna.backend.preset.entities.PresetVersionEntityId;
import de.aivot.prosuna.backend.preset.permissions.PresetPermissionProvider;
import de.aivot.prosuna.backend.preset.repositories.PresetVersionRepository;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MarketplaceModuleServiceTest {
    private final Jwt jwt = Jwt.withTokenValue("synthetic-token").header("alg", "none").subject("reader").build();
    private final UUID presetKey = UUID.fromString("1e65d320-56a7-42e5-bf6e-cd6e0fdc7c97");
    private final ProcessNodeService nodes = mock(ProcessNodeService.class);
    private final PresetVersionRepository versions = mock(PresetVersionRepository.class);
    private final DataObjectSchemaService dataObjectSchemas = mock(DataObjectSchemaService.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final MarketplaceClient marketplace = mock(MarketplaceClient.class);
    private final MarketplaceModuleController controller = new MarketplaceModuleController(
            new MarketplaceModuleService(nodes, versions, dataObjectSchemas, permissions, marketplace));
    private final MarketplaceModuleDetails details = new MarketplaceModuleDetails(
            "example-module", "example", "example-org", "Example", null, false,
            "2.0", null, null, null, List.of("1.0", "2.0"));

    @Test
    void retrievesDetailsForANestedStoredProcessNodeLink() throws Exception {
        var layout = new DialogLayoutElement();
        layout.setChildren(List.of(linkedGroup()));
        when(nodes.retrieveStoredUiDefinition(jwt, 1, "uiDefinition")).thenReturn(layout);
        when(marketplace.retrieve("example-module")).thenReturn(Optional.of(details));

        var response = controller.retrieveForProcessNode(jwt, 1, "uiDefinition", "linked-group", "example-module");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertSame(details, response.getBody());
    }

    @Test
    void doesNotAskTheMarketplaceForLinksOutsideTheSelectedGroup() throws Exception {
        when(nodes.retrieveStoredUiDefinition(jwt, 1, "formLayout")).thenReturn(linkedGroup());

        var wrongGroup = controller.retrieveForProcessNode(jwt, 1, "formLayout", "other-group", "example-module");
        var wrongModule = controller.retrieveForProcessNode(jwt, 1, "formLayout", "linked-group", "other-module");

        assertEquals(HttpStatus.NOT_FOUND, wrongGroup.getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, wrongModule.getStatusCode());
        assertEquals("no-store", wrongModule.getHeaders().getCacheControl());
        verifyNoInteractions(marketplace);
    }

    @Test
    void rejectsDeniedProcessReadBeforeTheMarketplaceCall() throws Exception {
        when(nodes.retrieveStoredUiDefinition(jwt, 1, "formLayout")).thenThrow(ResponseException.forbidden());

        var error = assertThrows(ResponseException.class, () ->
                controller.retrieveForProcessNode(jwt, 1, "formLayout", "linked-group", "example-module"));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        verifyNoInteractions(marketplace);
    }

    @Test
    void retrievesDetailsForTheStoredPresetVersion() throws Exception {
        var id = new PresetVersionEntityId(presetKey, 3);
        when(versions.findById(id)).thenReturn(Optional.of(new PresetVersionEntity().setRootElement(linkedGroup())));
        when(marketplace.retrieve("example-module")).thenReturn(Optional.of(details));

        var response = controller.retrieveForPresetVersion(jwt, presetKey, 3, "linked-group", "example-module");

        verify(permissions).requireSystemPermission(jwt, PresetPermissionProvider.PRESET_READ);
        assertSame(details, response.getBody());
    }

    @Test
    void deniesPresetLookupBeforeLoadingTheVersionWithoutReadPermission() throws Exception {
        doThrow(ResponseException.forbidden()).when(permissions).requireSystemPermission(jwt, PresetPermissionProvider.PRESET_READ);

        var error = assertThrows(ResponseException.class, () ->
                controller.retrieveForPresetVersion(jwt, presetKey, 3, "linked-group", "example-module"));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        verifyNoInteractions(versions, marketplace);
    }

    @Test
    void retrievesDetailsForTheStoredDataModel() throws Exception {
        when(dataObjectSchemas.retrieve("example_schema")).thenReturn(Optional.of(
                new DataObjectSchemaEntity().setSchema(linkedGroup())));
        when(marketplace.retrieve("example-module")).thenReturn(Optional.of(details));

        var response = controller.retrieveForDataObjectSchema(jwt, "example_schema", "linked-group", "example-module");

        verify(permissions).requireSystemPermission(jwt, DataObjectPermissionProvider.OBJECT_SCHEMA_READ);
        assertSame(details, response.getBody());
    }

    @Test
    void deniesDataModelLookupWithoutReadPermission() throws Exception {
        doThrow(ResponseException.forbidden()).when(permissions)
                .requireSystemPermission(jwt, DataObjectPermissionProvider.OBJECT_SCHEMA_READ);

        var error = assertThrows(ResponseException.class, () ->
                controller.retrieveForDataObjectSchema(jwt, "example_schema", "linked-group", "example-module"));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        verifyNoInteractions(dataObjectSchemas, marketplace);
    }

    private static GroupLayoutElement linkedGroup() {
        var group = new GroupLayoutElement()
                .setMarketplaceLink(new GroupLayoutElement.GroupLayoutMarketplaceLink()
                        .setMarketplaceId("example-module")
                        .setMarketplaceVersion("1.0"));
        group.setId("linked-group");
        return group;
    }
}
