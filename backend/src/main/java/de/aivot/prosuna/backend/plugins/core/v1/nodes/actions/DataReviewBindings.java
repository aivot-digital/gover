package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Action;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Which data the inputs of a review stand for. A dynamic structure can use the ID of an element for other data after an
 * edit, so the ID alone does not tell what a value or a choice belongs to. The identity of an input is its section, its
 * data key, its row and its ID. Forms send the bindings for which they collected their inputs back with every request,
 * so that the server can tell what somebody entered for other data.
 *
 * @param inputs       the section and the data key by the key of the input in the review. The entries of a list without
 *                     a row ID apply to rows that somebody added since.
 * @param inputFields  the field that contained each input, see {@link DataReviewForm#inputFields}. A rating covers the
 *                     inputs that its field contained.
 * @param computedRows the IDs of the rows that lists took from their default, by the key of the list
 * @param shownRows    the rows that the form received last for the lists whose rows can change without an edit of the list,
 *                     by the key of the list. What differs from them was entered by somebody.
 */
record DataReviewBindings(@Nonnull Map<String, String> inputs, @Nonnull Map<String, String> inputFields, @Nonnull Map<String, Set<String>> computedRows,
                          @Nonnull Map<String, Object> shownRows) {
    static final String FIELD_ID = DataReviewForm.id("bindings");
    static final String REVIEWED = "reviewed";
    static final String INTERNAL = "internal";
    private static final String INPUTS = "inputs";
    private static final String INPUT_FIELDS = "inputFields";
    private static final String COMPUTED_ROWS = "computedRows";
    private static final String SHOWN_ROWS = "shownRows";
    private static final String REPLACED = "replaced";

    static final DataReviewBindings NONE = new DataReviewBindings(Map.of(), Map.of(), Map.of(), Map.of());

    /** {@code null} if the form did not receive any bindings yet. */
    @Nullable
    static DataReviewBindings of(@Nonnull AuthoredElementValues values) {
        if (!(values.getLiteral(FIELD_ID) instanceof Map<?, ?> stored)) {
            return null;
        }
        var computedRows = new TreeMap<String, Set<String>>();
        if (stored.get(COMPUTED_ROWS) instanceof Map<?, ?> map) {
            map.forEach((key, ids) -> computedRows.put(String.valueOf(key), ids instanceof List<?> list
                    ? list.stream().map(String::valueOf).collect(Collectors.toCollection(TreeSet::new)) : Set.of()));
        }
        var shownRows = new TreeMap<String, Object>();
        if (stored.get(SHOWN_ROWS) instanceof Map<?, ?> map) {
            map.forEach((key, rows) -> shownRows.put(String.valueOf(key), rows));
        }
        return new DataReviewBindings(DataReviewState.texts(stored.get(INPUTS)), DataReviewState.texts(stored.get(INPUT_FIELDS)), computedRows, shownRows);
    }

    /**
     * The fields whose inputs belonged to other data when the form sent them, so that the server replaced them. Nobody
     * has seen the values yet that apply instead.
     */
    @Nonnull
    static List<String> replacedFields(@Nonnull AuthoredElementValues values) {
        return values.getLiteral(FIELD_ID) instanceof Map<?, ?> stored && stored.get(REPLACED) instanceof List<?> labels
                ? labels.stream().map(String::valueOf).toList()
                : List.of();
    }

    /** Stores the bindings for the form, which only needs them if an input can change what it stands for. */
    void put(@Nonnull AuthoredElementValues values, @Nonnull Set<String> replacedFields) {
        if (inputs.isEmpty() && computedRows.isEmpty()) {
            values.remove(FIELD_ID);
            return;
        }
        var stored = new LinkedHashMap<String, Object>();
        stored.put(INPUTS, new TreeMap<>(inputs));
        stored.put(INPUT_FIELDS, new TreeMap<>(inputFields));
        stored.put(COMPUTED_ROWS, computedRows.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> List.copyOf(entry.getValue()), (first, second) -> first, TreeMap::new)));
        stored.put(SHOWN_ROWS, new TreeMap<>(shownRows));
        if (!replacedFields.isEmpty()) {
            stored.put(REPLACED, List.copyOf(replacedFields));
        }
        values.putLiteral(FIELD_ID, stored);
    }

    /** Adds the computed rows. Earlier ones stay known, because the inputs can still contain them. */
    @Nonnull
    DataReviewBindings withComputedRows(@Nonnull Map<String, Set<String>> currentRows) {
        var rows = new TreeMap<String, Set<String>>(computedRows);
        currentRows.forEach((key, ids) -> rows.merge(key, ids, (known, current) -> {
            var all = new TreeSet<>(known);
            all.addAll(current);
            return all;
        }));
        return new DataReviewBindings(inputs, inputFields, rows, shownRows);
    }

    @Nonnull
    DataReviewBindings withShownRows(@Nonnull Map<String, Object> currentRows) {
        return new DataReviewBindings(inputs, inputFields, computedRows, currentRows);
    }

    /**
     * Removes what somebody entered while an input stood for other data: its value and the rating of its field with the
     * comments. The value of the current binding applies then, and the field needs another rating. The choice to edit a
     * whole group stays as long as one of its inputs does, because it only unlocks the group, and the edit that led to the
     * new binding can be inside.
     *
     * @param sections       the definition of each section
     * @param states         the states of the dynamic structures
     * @param replacedFields receives the fields that somebody has to look at again
     * @return the current bindings. Inputs that the structures leave out for now keep theirs.
     */
    @Nonnull
    DataReviewBindings apply(@Nonnull Map<String, GroupLayoutElement> sections, @Nonnull ComputedElementStates states,
                             @Nonnull AuthoredElementValues values, @Nonnull Set<String> replacedFields) {
        // Inputs that wrongly share their ID get all of their bindings, so that they do not replace each other each time.
        var found = new TreeMap<String, Set<String>>();
        sections.forEach((section, definition) -> collect(DataReviewForm.displayedInputs(definition, states), section, "", "", states, found));
        var current = new DataReviewBindings(new TreeMap<>(inputs), new TreeMap<>(DataReviewForm.inputFields(sections.get(REVIEWED), states)), computedRows, shownRows);
        found.forEach((key, bindings) -> current.inputs.put(key, String.join("|", bindings)));
        // Fields that are hidden for now keep their inputs, so that their ratings can come back with them.
        inputFields.forEach((key, field) -> {
            if (!current.inputFields.containsKey(field)) {
                current.inputFields.putIfAbsent(key, field);
            }
        });
        sections.forEach((section, definition) ->
                replaceInFields(DataReviewForm.fields(definition, states), INTERNAL.equals(section), "", "", states, current, values, replacedFields));
        return current;
    }

    private static void collect(@Nonnull Stream<BaseInputElement<?>> elements, @Nonnull String section, @Nonnull String keyPrefix, @Nonnull String newRowPrefix,
                                @Nonnull ComputedElementStates states, @Nonnull Map<String, Set<String>> found) {
        elements.forEach(input -> {
            var id = input.getId();
            found.computeIfAbsent(keyPrefix + id, key -> new TreeSet<>()).add(section + ":" + DataReviewForm.dataKey(input));
            if (!(input instanceof ReplicatingContainerLayoutElement list)) {
                return;
            }
            var newRow = newRowPrefix + id + "//";
            var noStates = new ComputedElementStates();
            collect(rowInputs(list, noStates), section, newRow, newRow, noStates, found);
            DataReviewForm.forEachRow(list, keyPrefix + id, states, (row, rowKey) -> collect(rowInputs(list, row.getStates()), section, rowKey, newRow, row.getStates(), found));
        });
    }

    private void replaceInFields(@Nonnull List<BaseFormElement> fields, boolean isInternal, @Nonnull String keyPrefix, @Nonnull String newRowPrefix,
                                 @Nonnull ComputedElementStates states, @Nonnull DataReviewBindings current,
                                 @Nonnull AuthoredElementValues values, @Nonnull Set<String> replacedFields) {
        for (var field : fields) {
            var hasOtherData = replaceInputs(DataReviewForm.displayedInputs(field, states).toList(), DataReviewForm.rowContainer(field) != null, isInternal,
                    keyPrefix, newRowPrefix, states, current, values, replacedFields);
            var choice = values.getLiteral(DataReviewForm.choiceId(field));
            var hasOtherInputs = hasOtherInputs(keyPrefix + field.getId(), choice, current);
            if (!hasOtherData && !hasOtherInputs) {
                continue;
            }
            // Nobody has to look at a locked field without a choice again, because nobody decided about it.
            if (choice != null || isInternal) {
                replacedFields.add(DataReviewForm.label(field));
            }
            if (field instanceof BaseInputElement<?> || hasOtherInputs || !DataReviewForm.isEditing(choice)) {
                List.of(DataReviewForm.choiceId(field), DataReviewForm.noteId(field), DataReviewForm.changeNoteId(field)).forEach(values::remove);
            }
        }
    }

    /**
     * Whether a field contains inputs that it did not contain when staff rated it. A correction in a group can add some, so
     * there the group must have lost all earlier ones. Rows do not count, because computed ones can have other IDs each time.
     */
    private boolean hasOtherInputs(@Nonnull String fieldKey, @Nullable Object choice, @Nonnull DataReviewBindings current) {
        var isCorrected = Action.Corrected.key().equals(choice);
        if (!isCorrected && !DataReviewForm.isRating(choice)) {
            return false;
        }
        var rated = inputsOf(fieldKey);
        var shown = current.inputsOf(fieldKey);
        return !rated.isEmpty() && !rated.containsAll(shown)
                && (!isCorrected || shown.stream().noneMatch(key -> !key.equals(fieldKey) && rated.contains(key)));
    }

    @Nonnull
    private Set<String> inputsOf(@Nonnull String fieldKey) {
        return inputFields.entrySet().stream()
                .filter(entry -> entry.getValue().equals(fieldKey))
                .map(entry -> entry.getKey().replaceAll("/[^/]*/", "//"))
                .collect(Collectors.toSet());
    }

    /**
     * @param hasRatedRows whether the fields in the rows have their own ratings, otherwise they belong to the field around them
     * @return whether an input stands for other data than before
     */
    private boolean replaceInputs(@Nonnull List<BaseInputElement<?>> elements, boolean hasRatedRows, boolean isInternal,
                                  @Nonnull String keyPrefix, @Nonnull String newRowPrefix, @Nonnull ComputedElementStates states,
                                  @Nonnull DataReviewBindings current, @Nonnull AuthoredElementValues values, @Nonnull Set<String> replacedFields) {
        var hasChanged = new AtomicBoolean();
        for (var input : elements) {
            var id = input.getId();
            // The form has no binding for a new row yet, but it has the one that applied to all new rows.
            var key = inputs.containsKey(keyPrefix + id) ? keyPrefix + id : newRowPrefix + id;
            // Nobody enters or sees the values of technical inputs.
            if (!Boolean.TRUE.equals(input.getTechnical()) && (!inputs.containsKey(key) || !inputs.get(key).equals(current.inputs.get(key)))) {
                values.remove(id);
                // Without a binding, the form has never shown the input, so its value is left over from other data.
                hasChanged.compareAndSet(false, inputs.containsKey(key));
            }
            if (!(input instanceof ReplicatingContainerLayoutElement list)
                    || !(ReplicatingContainerLayoutElement._formatValue(values.getLiteral(id)) instanceof List<ReplicatingContainerLayoutElementValue> rows)) {
                continue;
            }
            var newRow = newRowPrefix + id + "//";
            DataReviewForm.forEachRow(list, keyPrefix + id, states, (row, rowKey) -> rows.stream()
                    .filter(entered -> row.getId() != null && row.getId().equals(entered.getId()) && entered.getValues() != null)
                    .findFirst()
                    .ifPresent(entered -> {
                        if (hasRatedRows) {
                            replaceInFields(DataReviewForm.rowFields(list, row.getStates()), isInternal, rowKey, newRow, row.getStates(), current,
                                    entered.getValues(), replacedFields);
                        } else if (replaceInputs(rowInputs(list, row.getStates()).toList(), false, isInternal, rowKey, newRow, row.getStates(), current,
                                entered.getValues(), replacedFields)) {
                            hasChanged.set(true);
                        }
                    }));
            values.putLiteral(id, rows);
        }
        return hasChanged.get();
    }

    @Nonnull
    private static Stream<BaseInputElement<?>> rowInputs(@Nonnull ReplicatingContainerLayoutElement list, @Nonnull ComputedElementStates rowStates) {
        return list.getChildren().stream().flatMap(child -> DataReviewForm.displayedInputs(child, rowStates));
    }

}
