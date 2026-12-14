package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.attachmediafiles;

import de.aivot.prosuna.backend.asset.entities.VStorageIndexItemWithAssetEntity;
import de.aivot.prosuna.backend.asset.permissions.AssetPermissionProvider;
import de.aivot.prosuna.backend.asset.services.VStorageIndexItemWithAssetService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssetSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.attachmediafiles.AttachMediaFilesActionNodeV1Config.FILES_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.attachmediafiles.AttachMediaFilesActionNodeV1Config.MediaFile.ASSET_KEY_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.attachmediafiles.AttachMediaFilesActionNodeV1Config.SET_NAME_FIELD_ID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AttachMediaFilesActionNodeV1Test {
    private final VStorageIndexItemWithAssetService assets = mock(VStorageIndexItemWithAssetService.class);
    private final MediaAttachmentSetWriter writer = mock(MediaAttachmentSetWriter.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final AttachMediaFilesActionNodeV1 definition = new AttachMediaFilesActionNodeV1(assets, writer, permissions);
    private final ProcessNodeEntity node = node(new AuthoredElementValues());
    private final ProcessInstanceTaskEntity task = new ProcessInstanceTaskEntity().setId(17L).setProcessInstanceId(8L);
    private final ProcessExecutionData processData = new ProcessExecutionData().addProcessData("existing", 42);
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    @Test
    void copiesConfiguredFilesInOrderAndExposesReferencesForOutputMappings() throws Exception {
        var firstFile = file("Merkblatt.pdf");
        var secondFile = file("Checkliste.pdf");
        when(assets.retrieveByAssetKey(first)).thenReturn(Optional.of(firstFile));
        when(assets.retrieveByAssetKey(second)).thenReturn(Optional.of(secondFile));
        when(writer.write(task, "unterlagen", "Versandunterlagen", List.of(firstFile, secondFile))).thenReturn(List.of(
                item("Merkblatt.pdf", "process-instance-attachment:31"),
                item("Checkliste.pdf", "process-instance-attachment:32")
        ));

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                definition.init(execution(config(first.toString(), second.toString()))));

        assertEquals("output", result.getViaPort());
        assertEquals(Map.of("existing", 42), result.getProcessData());
        assertEquals(definition.getOutputs().stream().map(ProcessNodeOutput::key).collect(Collectors.toSet()), result.getNodeData().keySet());
        assertEquals(List.of(
                Map.of("name", "Merkblatt.pdf", "originalFileName", "Merkblatt.pdf", "uri", "process-instance-attachment:31", "size", 5),
                Map.of("name", "Checkliste.pdf", "originalFileName", "Checkliste.pdf", "uri", "process-instance-attachment:32", "size", 5)
        ), result.getNodeData().get("files"));
    }

    @Test
    void missingOrInvalidSelectionFailsBeforeCreatingASet() throws Exception {
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> definition.init(execution(new AttachMediaFilesActionNodeV1Config())));
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> definition.init(execution(config())));
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> definition.init(execution(config(" "))));
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> definition.init(execution(config("1-2-3-4-5"))));

        when(assets.retrieveByAssetKey(first)).thenReturn(Optional.of(file("Merkblatt.pdf")));
        when(assets.retrieveByAssetKey(second)).thenReturn(Optional.of(file("Checkliste.pdf").setMissing(true)));
        var unavailable = assertThrows(ProcessNodeExecutionExceptionMissingValue.class,
                () -> definition.init(execution(config(first.toString(), second.toString()))));
        assertTrue(unavailable.getMessage().contains("Zeile 2"));

        when(assets.retrieveByAssetKey(second)).thenThrow(ResponseException.internalServerError());
        assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> definition.init(execution(config(first.toString(), second.toString()))));
        verifyNoInteractions(writer);
    }

    @Test
    void reportsUnavailableFilesWhenAuthoringAndLeavesRuntimeLookupToInit() throws Exception {
        var config = config(first.toString());
        when(assets.retrieveByAssetKey(first)).thenReturn(Optional.empty());

        var errors = definition.validateConfiguration(validation(config, ProcessNodeConfigurationValidationPhase.Authoring));
        assertTrue(errors.get(FILES_FIELD_ID).getFirst().contains("Zeile 1"));
        assertNull(definition.validateConfiguration(validation(config, ProcessNodeConfigurationValidationPhase.Runtime)));
        verify(assets).retrieveByAssetKey(first);
    }

    @Test
    void exposesAStablePortAndForwardsTheSetByTheNodeDataKey() {
        var empty = new AttachMediaFilesActionNodeV1Config();
        var configured = config(first.toString());
        var previous = ProcessNodeDefinitionMetadata.empty();

        assertEquals(List.of("output"), definition.getPorts(empty).stream().map(ProcessNodePort::key).toList());
        assertEquals(definition.getPorts(empty), definition.getPorts(configured));
        assertSame(previous, definition.getMetadata(node, empty, previous));

        var forwarded = definition.getMetadata(node, configured, previous).forwardedAttachmentSets().getFirst();
        assertEquals("unterlagen", forwarded.dataKey());
        assertEquals("Versandunterlagen", forwarded.label());
        assertTrue(forwarded.isMultifile());
        assertTrue(previous.forwardedAttachmentSets().isEmpty());
    }

    @Test
    void usesTheExistingRequiredPickerAndRemovesInstallationSpecificReferencesOnExport() throws Exception {
        var layout = definition.getConfigurationLayout(layoutContext(null, node));
        var rows = layout.findChild(FILES_FIELD_ID, ReplicatingContainerLayoutElement.class).orElseThrow();
        assertEquals(1, rows.getMinimumRequiredSets());
        assertTrue(rows.findChild(AttachMediaFilesActionNodeV1Config.MediaFile.ASSET_KEY_FIELD_ID, AssetSelectInputElement.class)
                .orElseThrow().getRequired());
        assertEquals(255, layout.findChild(SET_NAME_FIELD_ID, TextInputElement.class).orElseThrow().getMaxCharacters());

        var exported = definition.cleanConfigurationForExport(selection(first).putLiteral(SET_NAME_FIELD_ID, "Unterlagen"));
        assertFalse(exported.containsKey(FILES_FIELD_ID));
        assertEquals("Unterlagen", exported.getLiteral(SET_NAME_FIELD_ID));
    }

    @Test
    void anAuthorCanReorderOrRemoveSavedReferencesWithoutAssetRead() {
        var author = new UserEntity().setId("author");
        var stored = selection(first, first, second);
        var reordered = new AuthoredElementValues().putLiteral(FILES_FIELD_ID, List.of(
                row(second.toString()), row(first.toString().toUpperCase(Locale.ROOT)), row(first.toString())
        ));

        assertDoesNotThrow(() -> definition.getConfigurationLayout(layoutContext(author, node(stored))));
        assertDoesNotThrow(() -> definition.requireConfigurationWritePermission(author, reordered, stored));
        assertDoesNotThrow(() -> definition.requireConfigurationWritePermission(author, selection(second, first), stored));
        assertDoesNotThrow(() -> definition.requireConfigurationWritePermission(author, selection(second), stored));
    }

    @Test
    void introducingAnAssetReferenceRequiresAssetRead() throws Exception {
        var author = new UserEntity().setId("author");
        var stored = selection(first);
        var added = selection(first, second);

        assertForbiddenSelection(author, added, stored);
        assertForbiddenSelection(author, selection(second), stored);
        assertForbiddenSelection(author, selection(first, first), stored);
        assertForbiddenSelection(author, stored, null);

        when(permissions.hasSystemPermission("author", AssetPermissionProvider.ASSET_READ)).thenReturn(true);
        assertDoesNotThrow(() -> definition.requireConfigurationWritePermission(author, added, stored));
    }

    @Test
    void anEmptyFileSelectionDoesNotRequireAssetRead() {
        var author = new UserEntity().setId("author");
        var stored = selection(first);
        var cleared = new AuthoredElementValues().putLiteral(FILES_FIELD_ID, null);

        assertDoesNotThrow(() -> definition.requireConfigurationWritePermission(author, cleared, stored));
        assertDoesNotThrow(() -> definition.requireConfigurationWritePermission(author, selection(), stored));
        verifyNoInteractions(permissions);
    }

    private ProcessNodeEntity node(AuthoredElementValues configuration) {
        return new ProcessNodeEntity().setId(4).setProcessId(1).setProcessVersion(2)
                .setProcessNodeDefinitionKey(definition.getKey()).setDataKey("unterlagen").setConfiguration(configuration);
    }

    private ProcessNodeExecutionInitContext<AttachMediaFilesActionNodeV1Config> execution(AttachMediaFilesActionNodeV1Config config) {
        return new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), node,
                new ProcessInstanceEntity().setId(8L), task, null, processData, config);
    }

    private ProcessNodeConfigurationValidationContext<AttachMediaFilesActionNodeV1Config> validation(
            AttachMediaFilesActionNodeV1Config config, ProcessNodeConfigurationValidationPhase phase) {
        return new ProcessNodeConfigurationValidationContext<>(node, config, DerivedRuntimeElementData.empty(), phase);
    }

    private static ProcessNodeDefinitionConfigurationLayoutContext layoutContext(UserEntity user, ProcessNodeEntity node) {
        return new ProcessNodeDefinitionConfigurationLayoutContext(user, new ProcessEntity(), new ProcessVersionEntity(), node);
    }

    private void assertForbiddenSelection(UserEntity user, AuthoredElementValues selection, AuthoredElementValues stored) {
        var exception = assertThrows(ResponseException.class,
                () -> definition.requireConfigurationWritePermission(user, selection, stored));
        assertEquals(HttpStatus.FORBIDDEN, exception.getStatus());
    }

    private static AuthoredElementValues selection(UUID... keys) {
        var rows = java.util.Arrays.stream(keys)
                .map(key -> new AuthoredElementValues().putLiteral(ASSET_KEY_FIELD_ID, key.toString()))
                .toList();
        return new AuthoredElementValues().putLiteral(FILES_FIELD_ID, rows);
    }

    private static ReplicatingContainerLayoutElementValue row(String key) {
        return new ReplicatingContainerLayoutElementValue()
                .setId(UUID.randomUUID().toString())
                .setValues(new AuthoredElementValues().putLiteral(ASSET_KEY_FIELD_ID, key));
    }

    private static AttachMediaFilesActionNodeV1Config config(String... keys) {
        var config = new AttachMediaFilesActionNodeV1Config();
        config.attachmentSetName = "  Versandunterlagen  ";
        config.mediaFiles = java.util.Arrays.stream(keys).map(key -> {
            var file = new AttachMediaFilesActionNodeV1Config.MediaFile();
            file.assetKey = key;
            return file;
        }).toList();
        return config;
    }

    private static VStorageIndexItemWithAssetEntity file(String name) {
        return new VStorageIndexItemWithAssetEntity().setFilename(name).setDirectory(false).setMissing(false);
    }

    private static FileUploadInputElementItem item(String name, String uri) {
        return new FileUploadInputElementItem().setName(name).setOriginalFileName(name).setUri(uri).setSize(5);
    }
}
