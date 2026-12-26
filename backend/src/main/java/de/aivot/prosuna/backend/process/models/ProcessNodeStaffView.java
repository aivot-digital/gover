package de.aivot.prosuna.backend.process.models;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Complete staff task view returned by a process node definition.
 *
 * @param prefilledValues The values from process data that the view is prefilled with, without values that staff saved,
 *                        if completing the task writes them back. Rows are matched by their ID, so rows must have the
 *                        same IDs each time the view is built.
 */
public record ProcessNodeStaffView(
        @Nonnull LayoutElement<?> layout,
        @Nonnull List<TaskViewEvent> events,
        @Nonnull AuthoredElementValues data,
        @Nullable AuthoredElementValues prefilledValues
) {
    public static final String UNMATCHED_LISTS_ALERT_ID = "unmatched-lists";

    /**
     * Create a staff task view and replace the initial data with a non-empty saved snapshot when present.
     *
     * @param context     The context containing the task runtime data.
     * @param layout      The staff task view layout.
     * @param events      The events offered by the staff task view.
     * @param initialData The data generated from stable sources such as configuration and process data.
     * @return The complete staff task view with effective data.
     */
    @Nonnull
    public static ProcessNodeStaffView of(@Nonnull ProcessNodeExecutionContextUIStaff<?> context,
                                          @Nonnull LayoutElement<?> layout,
                                          @Nonnull List<TaskViewEvent> events,
                                          @Nonnull AuthoredElementValues initialData) {
        var savedData = ProcessNodeDefinition.getAutoSavedTaskViewData(
                context.getThisTask().getRuntimeData(),
                ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY
        );
        return new ProcessNodeStaffView(
                layout,
                events,
                savedData == null || savedData.isEmpty() ? initialData : savedData,
                null
        );
    }

    /**
     * Create a staff task view like {@link #of} whose values are written back to the process data that they come from.
     *
     * @param prefilledValues The values built with {@link AuthoredInputValueService#toPrefilledValues}.
     */
    @Nonnull
    public static ProcessNodeStaffView ofPrefilled(@Nonnull ProcessNodeExecutionContextUIStaff<?> context,
                                                   @Nonnull GroupLayoutElement layout,
                                                   @Nonnull List<TaskViewEvent> events,
                                                   @Nonnull AuthoredElementValues prefilledValues) {
        var data = of(context, layout, events, prefilledValues).data();
        // Lists of a draft from before rows had fixed IDs start over if the draft does not show which rows are left. The
        // layout names them, because the next draft replaces this one.
        var unmatchedLists = AuthoredInputValueService.adoptPrefilledRowIds(layout, data, prefilledValues);
        if (!unmatchedLists.isEmpty()) {
            var children = new ArrayList<>(layout.getChildren());
            children.addFirst(unmatchedListsAlert(layout, unmatchedLists));
            layout.setChildren(children);
        }
        return new ProcessNodeStaffView(layout, events, data, prefilledValues);
    }

    @Nonnull
    private static AlertContentElement unmatchedListsAlert(@Nonnull GroupLayoutElement layout,
                                                           @Nonnull List<AuthoredInputValueService.UnmatchedList> unmatchedLists) {
        var lists = unmatchedLists.stream()
                .map(list -> listLabel(layout, list.listId()) + list.surroundingRows().stream()
                        .map(row -> " (" + listLabel(layout, row.listId()) + ", Datensatz " + (row.index() + 1) + ")")
                        .collect(Collectors.joining()))
                .collect(Collectors.joining(", "));
        var alert = new AlertContentElement()
                .setTitle("Zwischengespeicherte Änderungen verworfen")
                .setText("Einige Ihrer zwischengespeicherten Änderungen konnten den vorhandenen Datensätzen nicht eindeutig zugeordnet werden. Betroffen: " + lists + ". "
                        + "Dort sehen Sie wieder die Angaben aus den Vorgangsdaten. Prüfen Sie diese und nehmen Sie Ihre Änderungen erneut vor. "
                        + "Ihre übrigen Eingaben sind erhalten geblieben.")
                .setAlertType(AlertType.Warning);
        alert.setId(UNMATCHED_LISTS_ALERT_ID);
        return alert;
    }

    @Nonnull
    private static String listLabel(@Nonnull GroupLayoutElement layout, @Nonnull String listId) {
        return layout.findChild(listId, ReplicatingContainerLayoutElement.class)
                .map(ReplicatingContainerLayoutElement::getLabel)
                .filter(StringUtils::isNotNullOrEmpty)
                .map(label -> StringUtils.quote(ExecutionSummaryMarkdown.text(label)))
                .orElse("Liste ohne Bezeichnung");
    }
}
