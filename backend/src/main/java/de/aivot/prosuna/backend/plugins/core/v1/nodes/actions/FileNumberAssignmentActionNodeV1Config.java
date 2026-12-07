package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

/**
 * Configuration of {@link FileNumberAssignmentActionNodeV1}.
 */
@LayoutElementPOJOBinding(id = FileNumberAssignmentActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class FileNumberAssignmentActionNodeV1Config {
    public static final String MODE_FIELD_ID = "mode";
    public static final String EXISTING_FILE_NUMBER_FIELD_ID = "existingFileNumber";
    public static final String GENERATION_FIELD_ID = "generation";
    public static final String TEMPLATE_FIELD_ID = "template";
    public static final String TASK_VIEW_FIELD_ID = "taskView";
    public static final String UI_DEFINITION_FIELD_ID = "uiDefinition";
    public static final String FILE_NUMBER_DATA_KEY_FIELD_ID = "fileNumberDataKey";
    public static final String ASSIGNMENT_CONTEXT_FIELD_ID = "assignmentContext";

    /** Selects how the file number is obtained. Without a value, the file number is generated automatically. */
    @Nullable
    @InputElementPOJOBinding(id = MODE_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Art der Vergabe"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie, ob ein bestehendes Aktenzeichen übernommen, ein Aktenzeichen automatisch erzeugt oder in einer Mitarbeitendenaufgabe eingegeben wird."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public String mode;

    /** File number assigned in the existing mode. A blank runtime value fails the task. */
    @Nullable
    @InputElementPOJOBinding(id = EXISTING_FILE_NUMBER_FIELD_ID, type = ElementType.Text,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Aktenzeichen"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie das Aktenzeichen an oder übernehmen Sie es aus den Vorgangsdaten."),
            @ElementPOJOBindingProperty(key = "maxCharacters", intValue = FileNumberAssignmentActionNodeV1.MAX_FILE_NUMBER_LENGTH),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public String existingFileNumber;

    /** Generation method in the automatic mode. Without a value, the template is used. */
    @Nullable
    @InputElementPOJOBinding(id = GENERATION_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Generierungslogik"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie, wie Prosuna das Aktenzeichen erzeugt."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public String generation;

    /** Identifier template used for template generation. It is literal-only so authoring can validate it. */
    @Nullable
    @InputElementPOJOBinding(id = TEMPLATE_FIELD_ID, type = ElementType.Text, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Formatvorlage"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "%YY steht für das zweistellige Jahr, %YYYY für das vierstellige Jahr. %M, %D, %h und %m stehen für Monat, Tag, Stunde und Minute. Verwenden Sie genau einmal %I(n) mit 4 bis 12 Stellen. Das Aktenzeichen darf höchstens 96 Zeichen lang sein. Ein Beispiel ist AZ-%YYYY-%I(4)."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public String template;

    /** Kind of the manual task view. Without a value, staff enter the file number in a text field. */
    @Nullable
    @InputElementPOJOBinding(id = TASK_VIEW_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Aufgabenansicht"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie, ob Mitarbeiter:innen das Aktenzeichen in ein Textfeld eingeben oder ob Sie die Aufgabenansicht mit einer eigenen UI-Definition gestalten."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public String taskView;

    /** Task view built by the author. Its inputs with data keys are written to the process data on completion. */
    @Nullable
    @InputElementPOJOBinding(id = UI_DEFINITION_FIELD_ID, type = ElementType.UiDefinitionInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "UI-Definition der Aufgabe"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie fest, welche Angaben bei der Vergabe angezeigt oder erfasst werden. Eingabeelemente mit Datenschlüssel werden mit Vorgangsdaten vorbelegt; ihre Werte werden beim Abschluss in die Vorgangsdaten übernommen."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public GroupLayoutElement uiDefinition;

    /** Data key of the UI definition input that holds the file number. It must not be inside a repeating group. */
    @Nullable
    @InputElementPOJOBinding(id = FILE_NUMBER_DATA_KEY_FIELD_ID, type = ElementType.ProcessDataKeyInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Datenschlüssel des Aktenzeichens"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie den Datenschlüssel des Eingabeelements der UI-Definition an, in das das Aktenzeichen eingegeben wird, zum Beispiel antrag.aktenzeichen."),
            @ElementPOJOBindingProperty(key = "disableWildCards", boolValue = true),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public String fileNumberDataKey;

    /** Group of people for the manual task. Without a selection, nobody can be assigned and the task fails. */
    @Nullable
    @InputElementPOJOBinding(id = ASSIGNMENT_CONTEXT_FIELD_ID, type = ElementType.AssignmentContext, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Verantwortlicher Personenkreis"),
            @ElementPOJOBindingProperty(key = "text", strValue = "Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. Prosuna weist die Aufgabe zur Eingabe des Aktenzeichens einer berechtigten Person aus diesem Personenkreis zu."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public AssignmentContextInputElementValue assignmentContext;
}
