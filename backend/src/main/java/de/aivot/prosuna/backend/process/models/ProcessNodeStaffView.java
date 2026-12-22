package de.aivot.prosuna.backend.process.models;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;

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
                                                   @Nonnull LayoutElement<?> layout,
                                                   @Nonnull List<TaskViewEvent> events,
                                                   @Nonnull AuthoredElementValues prefilledValues) {
        var data = of(context, layout, events, prefilledValues).data();
        // A draft from before rows had fixed IDs may not show which rows are left, so these lists start over.
        AuthoredInputValueService.adoptPrefilledRowIds((BaseElement) layout, data, prefilledValues)
                .forEach(listId -> data.put(listId, prefilledValues.get(listId)));
        return new ProcessNodeStaffView(layout, events, data, prefilledValues);
    }
}
