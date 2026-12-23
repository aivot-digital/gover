package de.aivot.prosuna.backend.elements.uiPresets;

import de.aivot.prosuna.backend.elements.annotations.AssignmentContextPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.AssignmentPurpose;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.*;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.input.InputModePolicy;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import static de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue.*;

/** A node configuration group. Child IDs share the flat value map with all other groups of the node. */
public final class AssignmentContextPreset extends GroupLayoutElement {
    private final AssignmentPurpose assignmentPurpose;

    public AssignmentContextPreset(@Nonnull AssignmentContextPOJOBinding binding,
                                   @Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) {
        assignmentPurpose = binding.purpose();
        setId(binding.id());
        setName(switch (assignmentPurpose) {
            case ProcessInstance -> "Personenkreis für die Vorgangszuweisung";
            case ProcessInstanceAssignmentTask -> "Personenkreis für die Zuweisungsaufgabe";
            default -> "Verantwortlicher Personenkreis";
        });

        var selection = new DomainAndUserSelectInputElement();
        selection.setId(selectionId(getId()));
        selection.setLabel("Personenkreis");
        selection.setRequired(true);
        selection.setPlaceholder("Organisationseinheit, Team oder Mitarbeiter:in suchen");
        selection.setAllowedTypes(List.of("orgUnit", "team", "user"));
        selection.setInputModePolicy(new InputModePolicy(
                List.of(InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode), InputMode.Literal));
        selection.setProcessAccessConstraint(new DomainAndUserSelectProcessAccessConstraint()
                .setProcessId(context.thisNode().getProcessId())
                .setProcessVersion(context.thisNode().getProcessVersion())
                .setRequiredPermissions(assignmentPurpose.requiredPermissions()));
        addChild(selection);

        var general = preference(generalId(getId()), "Bevorzugung bei der Zuweisung");
        general.getOptions().add(SelectInputElementOption.of(GENERAL_ASSIGNEE_PREFERENCE_PREVIOUS_PROCESS_STEP_ASSIGNEE,
                "Zuständige Person des vorherigen Prozessschritts bevorzugen"));
        general.getOptions().add(SelectInputElementOption.of(GENERAL_ASSIGNEE_PREFERENCE_UNINVOLVED_USER,
                "Bisher unbeteiligte Person bevorzugen"));
        if (assignmentPurpose.supportsTaskPreferences()) {
            general.getOptions().add(SelectInputElementOption.of(GENERAL_ASSIGNEE_PREFERENCE_PROCESS_INSTANCE_ASSIGNEE,
                    "Zuständige Person des Vorgangs bevorzugen"));
            var repeat = preference(repeatId(getId()), "Bevorzugung bei erneuter Ausführung (Schleife)");
            repeat.getOptions().add(SelectInputElementOption.of(REPEAT_EXECUTION_ASSIGNEE_PREFERENCE_PREVIOUS_ITERATION_ASSIGNEE,
                    "Zuletzt zuständige Person bevorzugen"));
            repeat.getOptions().add(SelectInputElementOption.of(REPEAT_EXECUTION_ASSIGNEE_PREFERENCE_DIFFERENT_FROM_PREVIOUS_ITERATION_ASSIGNEE,
                    "Andere Person bevorzugen"));
        }
    }

    @Nonnull
    private SelectInputElement preference(@Nonnull String id, @Nonnull String label) {
        var preference = new SelectInputElement();
        preference.setId(id);
        preference.setLabel(label);
        preference.setRequired(true);
        preference.setOptions(new ArrayList<>(List.of(SelectInputElementOption.of("none", "Keine Bevorzugung"))));
        addChild(preference);
        return preference;
    }

    @Nonnull
    public AssignmentPurpose getAssignmentPurpose() {
        return assignmentPurpose;
    }

    @Nonnull
    public String getText() {
        if (assignmentPurpose == AssignmentPurpose.Approval) {
            return "Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. Die zuständige Person braucht am Vorgang die Berechtigungen „Vorgang anzeigen“ und „Aufgaben bearbeiten“.";
        }
        return assignmentPurpose == AssignmentPurpose.ProcessInstance
                ? "Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. Prosuna weist den Vorgang einer berechtigten Person aus diesem Personenkreis zu."
                : "Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. Prosuna weist die Aufgabe einer berechtigten Person aus diesem Personenkreis zu.";
    }

    @Nonnull
    public static String selectionId(@Nonnull String id) {
        return id + "_selection";
    }

    @Nonnull
    public static String generalId(@Nonnull String id) {
        return id + "_general_preference";
    }

    @Nonnull
    public static String repeatId(@Nonnull String id) {
        return id + "_repeat_preference";
    }

    /** Old versions and restored history contain one literal. An explicit edit, including a clear, wins per child. */
    public void expandLegacyValue(@Nonnull AuthoredElementValues values) {
        if (!values.containsKey(getId())) {
            return;
        }
        var previous = values.remove(getId());
        // Never reinterpret a previously unsupported dynamic wrapper as executable code.
        if (previous instanceof LiteralAuthoredInputValue literal) {
            var context = literal.value() instanceof AssignmentContextInputElementValue typed
                    ? typed : AssignmentContextInputElement._formatValue(literal.value());
            if (context != null) {
                values.putIfAbsent(selectionId(getId()), new LiteralAuthoredInputValue(context.getDomainAndUserSelection()));
                if (context.getGeneralAssigneePreference() != null) {
                    values.putIfAbsent(generalId(getId()), new LiteralAuthoredInputValue(context.getGeneralAssigneePreference()));
                }
                if (context.getRepeatExecutionAssigneePreference() != null) {
                    values.putIfAbsent(repeatId(getId()), new LiteralAuthoredInputValue(context.getRepeatExecutionAssigneePreference()));
                }
            }
        }
    }

    @Nonnull
    public AuthoredElementValues childValues(@Nonnull AuthoredElementValues authored) {
        var result = new AuthoredElementValues();
        result.putAll(authored);
        expandLegacyValue(result);
        result.putIfAbsent(generalId(getId()), new LiteralAuthoredInputValue("none"));
        if (assignmentPurpose.supportsTaskPreferences()) {
            result.putIfAbsent(repeatId(getId()), new LiteralAuthoredInputValue("none"));
        }
        return result;
    }

    /** The restricted group has no repeat input, so normal select validation cannot see a stale or injected value. */
    public boolean hasUnsupportedRepeatPreference(@Nonnull AuthoredElementValues values) {
        var repeat = values.get(repeatId(getId()));
        return !assignmentPurpose.supportsTaskPreferences() && repeat != null &&
                (!(repeat instanceof LiteralAuthoredInputValue literal) || literal.value() != null && !"none".equals(literal.value()));
    }

    @Nullable
    public static AssignmentContextInputElementValue mapValue(@Nonnull AssignmentContextPOJOBinding binding,
                                                               @Nonnull EffectiveElementValues values) {
        var id = binding.id();
        var selection = DomainAndUserSelectInputElement._formatValue(values.get(selectionId(id)));
        if (selection == null) {
            return null;
        }
        return new AssignmentContextInputElementValue()
                .setSelectionFieldId(selectionId(id))
                .setDomainAndUserSelection(selection)
                .setGeneralAssigneePreference((String) values.get(generalId(id)))
                .setRepeatExecutionAssigneePreference((String) values.get(repeatId(id)));
    }

    public static void removeForExport(@Nonnull AuthoredElementValues values, @Nonnull String id) {
        values.remove(id);
        values.remove(selectionId(id));
        values.remove(generalId(id));
        values.remove(repeatId(id));
    }
}
