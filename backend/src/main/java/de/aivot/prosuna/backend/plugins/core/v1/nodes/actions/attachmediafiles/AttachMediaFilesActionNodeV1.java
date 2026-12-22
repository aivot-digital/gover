package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.attachmediafiles;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.asset.entities.VStorageIndexItemWithAssetEntity;
import de.aivot.prosuna.backend.asset.permissions.AssetPermissionProvider;
import de.aivot.prosuna.backend.asset.services.VStorageIndexItemWithAssetService;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.attachmediafiles.AttachMediaFilesActionNodeV1Config.FILES_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.attachmediafiles.AttachMediaFilesActionNodeV1Config.MediaFile.ASSET_KEY_FIELD_ID;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;

/** Copies the selected assets into a task-owned attachment set. */
@Component
public class AttachMediaFilesActionNodeV1 implements ProcessNodeDefinition<AttachMediaFilesActionNodeV1Config> {
    public static final String NODE_KEY = "attach_media_files";
    private static final String PORT_OUTPUT = "output";
    private static final String OUTPUT_FILES = "files";
    private static final String UNAVAILABLE_FILE_MESSAGE = "Die ausgewählte Datei in Zeile %d ist nicht verfügbar. Wählen Sie eine vorhandene Datei aus.";

    private final VStorageIndexItemWithAssetService assets;
    private final MediaAttachmentSetWriter writer;
    private final PermissionService permissions;

    public AttachMediaFilesActionNodeV1(@Nonnull VStorageIndexItemWithAssetService assets,
                                        @Nonnull MediaAttachmentSetWriter writer,
                                        @Nonnull PermissionService permissions) {
        this.assets = assets;
        this.writer = writer;
        this.permissions = permissions;
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return NODE_KEY;
    }

    @Nonnull
    @Override
    public String getComponentVersion() {
        return "1.0.0";
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
    }

    @Nonnull
    @Override
    public ProcessNodeType getType() {
        return ProcessNodeType.Action;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionType[] getExecutionTypes() {
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic};
    }

    @Nonnull
    @Override
    public String getName() {
        return "Dateien als Anlagen hinzufügen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Übernimmt ausgewählte Dateien aus „Dateien und Medien“ als Anlagen in einen neuen Anlagensatz des Vorgangs.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Fügen Sie einem Vorgang Dateien hinzu, die Sie in mehreren Vorgängen verwenden möchten.

                # Was richten Sie ein?

                Geben Sie unter **„Name des Anlagensatzes“** an, wie die Sammlung im Vorgang heißen soll. Wählen Sie unter **„Dateien“** pro Zeile eine vorhandene Datei aus „Dateien und Medien“ aus. Für weitere Dateien fügen Sie weitere Zeilen hinzu.

                # Was passiert bei der Ausführung?

                Prosuna kopiert den aktuellen Stand der ausgewählten Dateien in einen neuen Anlagensatz. Sobald alle Anlagen gespeichert sind, läuft der Vorgang am Ausgang **„Anlagen hinzugefügt“** weiter.

                # Welches Ergebnis steht danach bereit?

                Folgeschritte können den Anlagensatz über den Datenschlüssel dieses Prozesselements auswählen. Die **„Dateiverweise“** stehen als Elementdaten bereit. Über eine Zuordnung können Sie diese auch in die Vorgangsdaten übernehmen. Im Verlauf sehen Sie, welche Anlagen hinzugefügt wurden.

                # Wie sieht ein Beispiel aus?

                Legen Sie ein Merkblatt und eine Checkliste in einem Anlagensatz „Informationen zum weiteren Ablauf“ ab. Wählen Sie diesen Satz in der folgenden Nachrichtenaktion als Anhang aus.

                # Was ist zu beachten?

                Stellen Sie die Dateien vor der Auswahl unter „Dateien und Medien“ bereit. Fehlt bei der Ausführung eine ausgewählte Datei oder kann Prosuna sie nicht speichern, schlägt die Aufgabe fehl. Bereits gespeicherte Anlagen behalten ihren Stand, wenn sich die Quelldateien später ändern.
                """;
    }

    @Nonnull
    @Override
    public Class<AttachMediaFilesActionNodeV1Config> getNodeConfigurationClass() {
        return AttachMediaFilesActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        try {
            return ElementPOJOMapper.createFromPOJO(AttachMediaFilesActionNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für „Dateien als Anlagen hinzufügen“ konnten nicht geladen werden.");
        }
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull AttachMediaFilesActionNodeV1Config configuration) {
        return List.of(new ProcessNodePort(PORT_OUTPUT, "Anlagen hinzugefügt", "Alle ausgewählten Dateien sind als Anlagen im neuen Anlagensatz gespeichert."));
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(new ProcessNodeOutput(
                OUTPUT_FILES, "Dateiverweise", "Verweise auf die hinzugefügten Anlagen in der eingestellten Reihenfolge.",
                "Array<{ name: string; originalFileName: string; uri: string; size: number; }>"
        ));
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity node,
                                                     @Nonnull AttachMediaFilesActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        var name = StringUtils.toNullableTrimmedString(configuration.attachmentSetName);
        if (name == null) {
            return previousMetadata;
        }
        return ProcessNodeDefinitionMetadata.reuse(previousMetadata)
                .addForwardedAttachmentSet(node.getDataKey(), name, null, true, node);
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<AttachMediaFilesActionNodeV1Config> context) {
        var files = context.configuration().mediaFiles;
        if (!context.isAuthoring() || files == null) {
            return null;
        }

        var errors = new ArrayList<String>();
        for (var index = 0; index < files.size(); index++) {
            var file = files.get(index);
            var key = parseKey(file == null ? null : file.assetKey);
            if (key == null) {
                continue;
            }
            try {
                if (findFile(key).isEmpty()) {
                    errors.add(UNAVAILABLE_FILE_MESSAGE.formatted(index + 1));
                }
            } catch (ResponseException e) {
                errors.add("Die Dateiauswahl in Zeile %d konnte nicht geprüft werden.".formatted(index + 1));
            }
        }
        return errors.isEmpty() ? null : Map.of(FILES_FIELD_ID, errors);
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<AttachMediaFilesActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var name = StringUtils.toNullableTrimmedString(configuration.attachmentSetName);
        if (name == null) {
            throw new ProcessNodeExecutionExceptionMissingValue("Geben Sie einen Namen für den Anlagensatz ein.");
        }
        if (configuration.mediaFiles == null || configuration.mediaFiles.isEmpty()) {
            throw new ProcessNodeExecutionExceptionMissingValue("Wählen Sie mindestens eine Datei aus „Dateien und Medien“ aus.");
        }

        var files = new ArrayList<VStorageIndexItemWithAssetEntity>();
        for (var file : configuration.mediaFiles) {
            files.add(resolveFile(file, files.size() + 1));
        }

        var output = writer.write(context.getThisTask(), context.getThisNode().getDataKey(), name, files)
                .stream()
                .map(item -> Map.<String, Object>of(
                        "name", item.getName(),
                        "originalFileName", item.getOriginalFileName(),
                        "uri", item.getUri(),
                        "size", item.getSize()
                ))
                .toList();

        return ProcessNodeExecutionResultTaskCompleted.of(PORT_OUTPUT)
                .setProcessData(context.getCurrentProcessExecutionData().getProcessData())
                .setNodeData(Map.of(OUTPUT_FILES, output));
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<AttachMediaFilesActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var files = ExecutionSummaryMarkdown.list(summary.data(OUTPUT_FILES));
        var sentence = files.size() == 1
                ? "Eine Datei wurde" + summary.completedAt() + " als Anlage hinzugefügt."
                : files.size() + " Dateien wurden" + summary.completedAt() + " als Anlagen hinzugefügt.";
        var names = files.stream()
                .map(file -> ExecutionSummaryMarkdown.map(file).get("name"))
                .filter(Objects::nonNull)
                .map(Object::toString)
                .collect(Collectors.joining(", "));
        return sentence
                + detail("Anlagensatz", StringUtils.toNullableTrimmedString(context.configurationOfExecutingNode().attachmentSetName))
                + detail("Dateien", names)
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(FILES_FIELD_ID);
        return configuration;
    }

    @Override
    public void requireConfigurationWritePermission(@Nonnull UserEntity user,
                                                     @Nonnull AuthoredElementValues configuration,
                                                     @Nullable AuthoredElementValues existingConfiguration) throws ResponseException {
        var selection = configuration.get(FILES_FIELD_ID);
        if (selection == null || selection instanceof LiteralAuthoredInputValue literal
                && (literal.value() == null || literal.value() instanceof Collection<?> rows && rows.isEmpty())) {
            return;
        }
        if (permissions.hasSystemPermission(user.getId(), AssetPermissionProvider.ASSET_READ)) {
            return;
        }

        var requested = countSelectedAssets(configuration);
        var stored = existingConfiguration == null ? Map.<UUID, Integer>of() : countSelectedAssets(existingConfiguration);
        if (requested == null || stored == null || !requested.entrySet().stream()
                .allMatch(entry -> entry.getValue() <= stored.getOrDefault(entry.getKey(), 0))) {
            throw ResponseException.forbidden("Sie haben keine Berechtigung, Dateien aus „Dateien und Medien“ auszuwählen.");
        }
    }

    @Nullable
    private static Map<UUID, Integer> countSelectedAssets(@Nonnull AuthoredElementValues configuration) {
        var selection = configuration.get(FILES_FIELD_ID);
        if (selection == null || selection instanceof LiteralAuthoredInputValue literal && literal.value() == null) {
            return Map.of();
        }
        if (!(selection instanceof LiteralAuthoredInputValue literal && literal.value() instanceof Collection<?> rows)) {
            return null;
        }
        try {
            var files = ReplicatingContainerLayoutElement._formatValue(rows);
            if (files == null) {
                return Map.of();
            }
            var counts = new HashMap<UUID, Integer>();
            for (var file : files) {
                var asset = file.getValues() == null ? null : file.getValues().get(ASSET_KEY_FIELD_ID);
                if (asset == null || asset instanceof LiteralAuthoredInputValue input && input.value() == null) {
                    continue;
                }
                if (!(asset instanceof LiteralAuthoredInputValue input && input.value() instanceof String value)) {
                    return null;
                }
                if (StringUtils.isNullOrEmpty(value)) {
                    continue;
                }
                var key = parseKey(value);
                if (key == null) {
                    return null;
                }
                counts.merge(key, 1, Integer::sum);
            }
            return counts;
        } catch (IllegalArgumentException | JacksonException e) {
            return null;
        }
    }

    @Nonnull
    private VStorageIndexItemWithAssetEntity resolveFile(@Nullable AttachMediaFilesActionNodeV1Config.MediaFile file,
                                                        int row) throws ProcessNodeExecutionException {
        if (file == null || StringUtils.isNullOrEmpty(file.assetKey)) {
            throw new ProcessNodeExecutionExceptionMissingValue("Wählen Sie in Zeile %d eine Datei aus.", row);
        }
        var key = parseKey(file.assetKey);
        if (key == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie in Zeile %d eine gültige Datei aus.", row);
        }
        try {
            return findFile(key).orElseThrow(() -> new ProcessNodeExecutionExceptionMissingValue(UNAVAILABLE_FILE_MESSAGE, row));
        } catch (ResponseException e) {
            throw new ProcessNodeExecutionExceptionIO(e, "Die Dateiauswahl in Zeile %d konnte nicht geladen werden.", row);
        }
    }

    @Nonnull
    private Optional<VStorageIndexItemWithAssetEntity> findFile(@Nonnull UUID key) throws ResponseException {
        return assets.retrieveByAssetKey(key).filter(asset -> !asset.getDirectory() && !asset.getMissing());
    }

    @Nullable
    private static UUID parseKey(@Nullable String value) {
        var normalized = StringUtils.toNullableTrimmedString(value);
        if (normalized == null) {
            return null;
        }
        try {
            var key = UUID.fromString(normalized);
            return key.toString().equalsIgnoreCase(normalized) ? key : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
