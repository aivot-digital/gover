package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.manual;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

@LayoutElementPOJOBinding(id = ManualTriggerNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class ManualTriggerConfigV1 {
    public static final String ICON_FIELD_ID = "icon";
    public static final String UI_DEFINITION_FIELD_ID = "ui_definition";

    /** Catalog ID for the start dialog. A missing or unknown ID uses the default start icon. */
    @Nullable
    @InputElementPOJOBinding(id = ICON_FIELD_ID, type = ElementType.IconSelectInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Symbol für den Auslöser"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Das Symbol hilft Mitarbeiter:innen, den Auslöser in der Auswahl zu erkennen. Ohne eigene Auswahl erscheint das Symbol des Prozesselements.")
    })
    public String icon;

    /** Optional staff inputs. Without a layout the start dialog asks only for confirmation. */
    @Nullable
    @InputElementPOJOBinding(id = UI_DEFINITION_FIELD_ID, type = ElementType.UiDefinitionInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Angaben zum Start"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie bei Bedarf fest, welche Angaben Mitarbeiter:innen beim Start erfassen. Werte aus Feldern mit Datenschlüssel werden in die Vorgangsdaten übernommen.")
    })
    public GroupLayoutElement uiDefinition;
}
