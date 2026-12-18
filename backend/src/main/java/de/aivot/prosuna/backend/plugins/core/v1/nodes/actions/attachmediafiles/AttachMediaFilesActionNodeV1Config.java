package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.attachmediafiles;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ReplicatingContainerLayoutElementElementPOJOBinding;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

import java.util.List;

@LayoutElementPOJOBinding(id = AttachMediaFilesActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class AttachMediaFilesActionNodeV1Config {
    public static final String SET_NAME_FIELD_ID = "attachmentSetName";
    public static final String FILES_FIELD_ID = "mediaFiles";

    /** Display name of the set created for this execution. A missing name is invalid. */
    @InputElementPOJOBinding(id = SET_NAME_FIELD_ID, type = ElementType.Text, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Name des Anlagensatzes"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Unter diesem Namen finden Sie die Anlagen im Vorgang."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "maxCharacters", intValue = 255)
    })
    @Nullable
    public String attachmentSetName;

    /** Source files in the order they will appear in the set. At least one row is required. */
    @Nullable
    public List<MediaFile> mediaFiles;

    @ReplicatingContainerLayoutElementElementPOJOBinding(id = FILES_FIELD_ID, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Dateien"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie für jeden Eintrag eine vorhandene Datei aus „Dateien und Medien“ aus."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "minimumRequiredSets", intValue = 1),
            @ElementPOJOBindingProperty(key = "headlineTemplate", strValue = "Datei #"),
            @ElementPOJOBindingProperty(key = "addLabel", strValue = "Datei hinzufügen"),
            @ElementPOJOBindingProperty(key = "removeLabel", strValue = "Dateieintrag entfernen"),
            @ElementPOJOBindingProperty(key = "sortable", boolValue = true)
    })
    public static class MediaFile {
        public static final String ASSET_KEY_FIELD_ID = "assetKey";

        /** Stable key of the source file in this installation. A row without a key is invalid. */
        @InputElementPOJOBinding(id = ASSET_KEY_FIELD_ID, type = ElementType.AssetSelectInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Datei"),
                @ElementPOJOBindingProperty(key = "dialogTitle", strValue = "Datei auswählen"),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        @Nullable
        public String assetKey;
    }
}
