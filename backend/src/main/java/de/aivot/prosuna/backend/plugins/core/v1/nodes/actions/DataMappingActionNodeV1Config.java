package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ReplicatingContainerLayoutElementElementPOJOBinding;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

import java.util.List;

@LayoutElementPOJOBinding(id = DataMappingActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class DataMappingActionNodeV1Config {
    public static final String CLEANUP_EMPTY_CONTAINERS_FIELD_ID = "cleanupEmptyContainers";
    public static final String RULES_FIELD_ID = "rules";
    public static final String CLEANUP_SOURCE_FIELD_ID = "cleanupSource";
    public static final String DELETE_ONLY_FIELD_ID = "deleteOnly";
    public static final String OPERATION_FIELD_ID = "operation";
    public static final String SOURCE_FIELD_ID = "source";
    public static final String TARGET_FIELD_ID = "target";

    /** Prunes containers emptied by a removal. A missing value keeps the containers. */
    @InputElementPOJOBinding(id = CLEANUP_EMPTY_CONTAINERS_FIELD_ID, type = ElementType.Checkbox, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Leere übergeordnete Objekte und Listen entfernen"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Entfernt Objekte und Listen, die beim Verschieben oder Löschen leer werden.")
    })
    @Nullable
    public Boolean cleanupEmptyContainers;

    /** Rules in execution order. At least one rule is required. */
    @Nullable
    public List<MappingRule> rules;

    @ReplicatingContainerLayoutElementElementPOJOBinding(id = RULES_FIELD_ID, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Regeln für die Vorgangsdaten"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Prosuna führt die Regeln in der angezeigten Reihenfolge aus. Jede weitere Regel verwendet den Datenstand der vorherigen Regel."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "headlineTemplate", strValue = "Regel #"),
            @ElementPOJOBindingProperty(key = "addLabel", strValue = "Regel hinzufügen"),
            @ElementPOJOBindingProperty(key = "removeLabel", strValue = "Regel entfernen"),
            @ElementPOJOBindingProperty(key = "sortable", boolValue = true)
    })
    public static class MappingRule {
        /** Whether a previous rule removed its source. A missing value means it copied. */
        @InputElementPOJOBinding(id = CLEANUP_SOURCE_FIELD_ID, type = ElementType.Checkbox, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Wert an der Quelle entfernen"),
                @ElementPOJOBindingProperty(key = "technical", boolValue = true)
        })
        @Nullable
        public Boolean cleanupSource;

        /** Whether a previous rule only removed its source. Applies when source removal is enabled. */
        @InputElementPOJOBinding(id = DELETE_ONLY_FIELD_ID, type = ElementType.Checkbox, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Nur löschen"),
                @ElementPOJOBindingProperty(key = "technical", boolValue = true)
        })
        @Nullable
        public Boolean deleteOnly;

        /** The operation key. A missing value uses the previous rule settings or defaults to copying. */
        @InputElementPOJOBinding(id = OPERATION_FIELD_ID, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Aktion"),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        @Nullable
        public String operation;

        /** Process data path to read or remove. A missing value is invalid. */
        @InputElementPOJOBinding(id = SOURCE_FIELD_ID, type = ElementType.ProcessDataKeyInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Quelle"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie den Datenschlüssel der Quelle. Im Beispiel personen[*].name steht [*] für alle Einträge der Liste personen."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "disableWildCards", falseValue = true)
        })
        @Nullable
        public String source;

        /** Process data path to write. Required for copy and move and ignored for delete. */
        @InputElementPOJOBinding(id = TARGET_FIELD_ID, type = ElementType.ProcessDataKeyInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Ziel"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Vorhandene Zielwerte werden ersetzt. Quelle und Ziel brauchen gleich viele Listenplatzhalter [*]."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "disableWildCards", falseValue = true)
        })
        @Nullable
        public String target;
    }
}
