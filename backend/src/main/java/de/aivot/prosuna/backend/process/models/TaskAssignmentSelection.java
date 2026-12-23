package de.aivot.prosuna.backend.process.models;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElement;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Freeze dynamic references for this attempt only. Membership and access are always resolved afresh. */
public final class TaskAssignmentSelection {
    private static final String RUNTIME_KEY = "resolvedAssignmentSelection";

    private TaskAssignmentSelection() {
    }

    public static void capture(@Nonnull AuthoredElementValues configuration,
                               @Nonnull AssignmentContextInputElementValue context,
                               @Nonnull ProcessNodeExecutionResult result) {
        var fieldId = context.getSelectionFieldId();
        var selection = context.getDomainAndUserSelection();
        if (fieldId == null || selection == null || selection.isEmpty()) {
            return;
        }
        var authored = configuration.get(fieldId);
        if (authored == null || authored instanceof LiteralAuthoredInputValue) {
            return;
        }
        var runtime = new LinkedHashMap<String, Object>();
        if (result.getRuntimeData() != null) {
            runtime.putAll(result.getRuntimeData());
        }
        runtime.put(RUNTIME_KEY, Map.of("fieldId", fieldId, "selection", selection));
        result.setRuntimeData(runtime);
    }

    public static void preserve(@Nullable Map<String, Object> previous, @Nonnull Map<String, Object> next) {
        if (previous != null && previous.containsKey(RUNTIME_KEY)) {
            next.put(RUNTIME_KEY, previous.get(RUNTIME_KEY));
        }
    }

    @Nonnull
    public static Optional<AssignmentContextInputElementValue> read(@Nonnull ProcessInstanceTaskEntity task) {
        var snapshot = snapshot(task);
        var selection = DomainAndUserSelectInputElement._formatValue(snapshot.get("selection"));
        return selection == null ? Optional.empty()
                : Optional.of(new AssignmentContextInputElementValue().setDomainAndUserSelection(selection));
    }

    public static void apply(@Nonnull ProcessInstanceTaskEntity task, @Nonnull AssignmentContextPreset group,
                             @Nonnull AuthoredElementValues values) {
        var snapshot = snapshot(task);
        var id = AssignmentContextPreset.selectionId(group.getId());
        if (id.equals(snapshot.get("fieldId"))) {
            values.putLiteral(id, snapshot.get("selection"));
        }
    }

    @Nonnull
    private static Map<?, ?> snapshot(@Nonnull ProcessInstanceTaskEntity task) {
        var data = task.getRuntimeData();
        return data != null && data.get(RUNTIME_KEY) instanceof Map<?, ?> snapshot ? snapshot : Map.of();
    }
}
