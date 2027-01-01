package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.ElementConfigurationErrors;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.PrintableElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReviewFrameHistoryEntry;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReviewFrameLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReviewFrameStatus;
import de.aivot.prosuna.backend.elements.models.elements.layout.SummaryLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ComparableElementValue;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Action;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Change;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Entry;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Proposal;
import de.aivot.prosuna.backend.plugins.core.v1.operators.bool.NoCodeOrOperator;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.document;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.text;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.timestamp;

/**
 * Adds the review of a data review to the fields of a UI definition and compares their values.
 * <p>
 * A field is an input or, if its elements are only known at runtime, a whole group with a dynamic structure. In a
 * replicating container, the review rates whether rows were added or removed, and every field of every row on its own,
 * see {@link #rowContainer(BaseElement)}.
 */
final class DataReviewForm {
    private static final String PREFIX = "data-review-";

    private DataReviewForm() {
    }

    @Nonnull
    static String id(@Nonnull String name) {
        return PREFIX + name;
    }

    static boolean isReviewElement(@Nonnull String elementId) {
        return elementId.startsWith(PREFIX);
    }

    /** Staff and the participant use the same IDs, because they never answer in the same view. */
    @Nonnull
    static String choiceId(@Nonnull BaseElement field) {
        return id("choice-" + field.getId());
    }

    @Nonnull
    static String noteId(@Nonnull BaseElement field) {
        return id("note-" + field.getId());
    }

    /** The participant's comment on a change has its own field, because unlike the comment on keeping it is never required. */
    @Nonnull
    static String changeNoteId(@Nonnull BaseElement field) {
        return id("change-note-" + field.getId());
    }

    /** Whether the choice lets its author change the field, while all others judge the value that the form showed. */
    static boolean isEditing(@Nullable Object choice) {
        return Action.Corrected.key().equals(choice) || Action.Changed.key().equals(choice);
    }

    /** Whether staff judged the values of a field with this choice. */
    static boolean isRating(@Nullable Object choice) {
        return Action.Correct.key().equals(choice) || Action.CorrectionNeeded.key().equals(choice);
    }

    // region Fields

    @Nonnull
    @SuppressWarnings("unchecked")
    static <T extends BaseElement> T copy(@Nonnull T element) {
        return (T) JsonMapperFactory.getInstance().convertValue(element, BaseElement.class);
    }

    /**
     * The definition as a copy whose fields are disabled as displayed in these states, because the dynamic structure of
     * a field can also disable or enable it. A list is the result of its dynamic structure, because the review rates the
     * fields that it displays. The structure must not run again after these fields got frames, which it does not know.
     * The states of a row apply to the fields in that row.
     */
    @Nonnull
    @SuppressWarnings("unchecked")
    static <T extends BaseFormElement> T displayed(@Nonnull T definition, @Nonnull ComputedElementStates states) {
        return (T) mapFields(copy(definition), field -> {
            var state = states.get(field.getId());
            if (state == null || state.isDerivationFailed()) {
                return field;
            }
            if (current(field, states) instanceof ReplicatingContainerLayoutElement list) {
                var displayed = copy(list);
                displayed.setOverride(null);
                return displayed;
            }
            if (field instanceof BaseInputElement<?> input && current(field, states) instanceof BaseInputElement<?> displayed) {
                input.setDisabled(displayed.getDisabled());
            }
            return field;
        });
    }

    /**
     * The states of a task view as if its layout had no frames. The view shows a list as {@link #displayed}, so only the
     * frame knows the result of its dynamic structure.
     */
    @Nonnull
    static ComputedElementStates withoutFrames(@Nonnull ComputedElementStates states) {
        var copy = JsonMapperFactory.getInstance().convertValue(states, ComputedElementStates.class);
        removeFrames(copy);
        return copy;
    }

    private static void removeFrames(@Nonnull ComputedElementStates states) {
        for (var state : List.copyOf(states.values())) {
            var override = state.getOverride() instanceof ReviewFrameLayoutElement frame ? frame.getChildren().getFirst() : state.getOverride();
            if (override instanceof ReplicatingContainerLayoutElement list && states.get(list.getId()) instanceof ComputedElementState listState) {
                listState.setOverride(withoutFrame(list));
            }
            if (state.getSubStates() != null) {
                state.getSubStates().forEach(row -> removeFrames(row.getStates()));
            }
        }
    }

    @Nonnull
    private static BaseFormElement withoutFrame(@Nonnull BaseFormElement field) {
        var unframed = field instanceof ReviewFrameLayoutElement frame ? frame.getChildren().getFirst() : field;
        if (rowContainer(unframed) instanceof ReplicatingContainerLayoutElement list) {
            mapRowFields(list, DataReviewForm::withoutFrame);
        }
        return unframed;
    }

    @Nonnull
    static List<BaseFormElement> fields(@Nonnull GroupLayoutElement definition) {
        return fields(definition, new ComputedElementStates());
    }

    /** @param states see {@link #displayed} */
    @Nonnull
    static List<BaseFormElement> fields(@Nonnull GroupLayoutElement definition, @Nonnull ComputedElementStates states) {
        return listFields(List.of(displayed(definition, states)));
    }

    @Nonnull
    private static List<BaseFormElement> listFields(@Nonnull List<BaseFormElement> elements) {
        var fields = new ArrayList<BaseFormElement>();
        elements.forEach(element -> mapFields(element, field -> {
            fields.add(field);
            return field;
        }));
        return fields;
    }

    /**
     * The field as a container whose rows are rated field by field, or {@code null}. A container inside a row is a field
     * of that row, and its own rows are rated the same way. A container that the UI definition disables stays a whole,
     * because the form disables everything inside it, including the choices. If the container has a dynamic structure,
     * pass it as {@link #displayed}.
     */
    @Nullable
    static ReplicatingContainerLayoutElement rowContainer(@Nonnull BaseElement field) {
        return field instanceof ReplicatingContainerLayoutElement container && !Boolean.TRUE.equals(container.getDisabled())
                ? container
                : null;
    }

    /** The lists whose rows a default can compute, also those in groups, which are rated as a whole. */
    @Nonnull
    static List<BaseFormElement> lists(@Nonnull List<BaseFormElement> fields, @Nonnull ComputedElementStates states) {
        return fields.stream()
                .flatMap(field -> field instanceof GroupLayoutElement ? displayedInputs(field, states) : Stream.of(field))
                .filter(field -> rowContainer(field) != null)
                .toList();
    }

    /** The fields in a row of a container, as fresh copies. */
    @Nonnull
    static List<BaseFormElement> rowFields(@Nonnull ReplicatingContainerLayoutElement container, @Nonnull ComputedElementStates rowStates) {
        return listFields(rowElements(container, rowStates));
    }

    /** The elements in a row of a container, as fresh copies. The dynamic structure of a field can differ from row to row. */
    @Nonnull
    static List<BaseFormElement> rowElements(@Nonnull ReplicatingContainerLayoutElement container, @Nonnull ComputedElementStates rowStates) {
        return container.getChildren().stream().map(child -> displayed(child, rowStates)).toList();
    }

    /** The states of the elements in a row, which are empty for an unknown row. */
    @Nonnull
    static ComputedElementStates rowStates(@Nonnull ComputedElementStates states, @Nonnull String containerId, @Nullable String rowId) {
        var state = states.get(containerId);
        return state == null || state.getSubStates() == null || rowId == null ? new ComputedElementStates() : state.getSubStates().stream()
                .filter(row -> rowId.equals(row.getId()))
                .findFirst()
                .map(ComputedElementSubState::getStates)
                .orElseGet(ComputedElementStates::new);
    }

    /** Frames the fields in the rows of a list and of the lists inside these rows. Other fields have no rows to frame. */
    static void frameRows(@Nonnull BaseFormElement field, @Nonnull UnaryOperator<BaseFormElement> frame) {
        if (rowContainer(field) instanceof ReplicatingContainerLayoutElement container) {
            mapRowFields(container, rowField -> {
                frameRows(rowField, frame);
                return frame.apply(rowField);
            });
        }
    }

    /** Maps the fields in the rows of a container, which share one definition. */
    static void mapRowFields(@Nonnull ReplicatingContainerLayoutElement container, @Nonnull UnaryOperator<BaseFormElement> mapper) {
        container.setChildren(container.getChildren().stream()
                .map(child -> mapFields(child, mapper))
                .collect(Collectors.toCollection(ArrayList::new)));
    }

    /** Elements in a summary only provide context, so they are no fields. */
    @Nonnull
    static BaseFormElement mapFields(@Nonnull BaseFormElement element, @Nonnull UnaryOperator<BaseFormElement> mapper) {
        if (isField(element)) {
            return mapper.apply(element);
        }
        if (element instanceof GroupLayoutElement group) {
            group.setChildren(group.getChildren().stream()
                    .map(child -> mapFields(child, mapper))
                    .collect(Collectors.toCollection(ArrayList::new)));
        }
        return element;
    }

    /** Summaries show values of other fields, which may be outdated, so they must not write them. */
    static void removeSummaries(@Nonnull BaseElement element) {
        if (element instanceof GroupLayoutElement group) {
            group.setChildren(withoutSummaries(group.getChildren()));
        } else if (element instanceof ReplicatingContainerLayoutElement container) {
            container.setChildren(withoutSummaries(container.getChildren()));
        }
    }

    /** Removes the summaries from the dynamic structures, which replace the elements of the definition. */
    static void removeSummaries(@Nonnull ComputedElementStates states) {
        states.values().forEach(state -> {
            if (state.getOverride() != null) {
                removeSummaries(state.getOverride());
            }
            if (state.getSubStates() != null) {
                state.getSubStates().forEach(row -> removeSummaries(row.getStates()));
            }
        });
    }

    @Nonnull
    private static List<BaseFormElement> withoutSummaries(@Nonnull List<BaseFormElement> children) {
        var kept = new ArrayList<>(children);
        kept.removeIf(SummaryLayoutElement.class::isInstance);
        kept.forEach(DataReviewForm::removeSummaries);
        return kept;
    }

    private static boolean isField(@Nonnull BaseElement element) {
        return element instanceof BaseInputElement<?> input
                ? !Boolean.TRUE.equals(input.getTechnical())
                : element instanceof GroupLayoutElement && hasDynamicStructure(element);
    }

    private static boolean hasDynamicStructure(@Nonnull BaseElement element) {
        return element.getOverride() != null && element.getOverride().getType() != null;
    }

    /** Whether a dynamic structure inside the rows can give them other fields than the definition. */
    static boolean hasDynamicRows(@Nonnull ReplicatingContainerLayoutElement container) {
        var found = new AtomicBoolean();
        container.getChildren().forEach(child -> ElementStreamUtils.applyAction(child, element ->
                found.compareAndSet(false, element instanceof LayoutElement<?> && hasDynamicStructure(element))));
        return found.get();
    }

    @Nonnull
    static String label(@Nonnull BaseElement field) {
        return ElementConfigurationErrors.describeElement(field);
    }

    static boolean isVisible(@Nonnull BaseElement field, @Nonnull ComputedElementStates states) {
        var state = states.get(field.getId());
        return state != null && Boolean.TRUE.equals(state.getVisible());
    }

    /** Whether the derivation of a group failed, for example its visibility, which leaves out everything inside it. */
    static boolean hasFailedGroup(@Nonnull GroupLayoutElement definition, @Nonnull DerivedRuntimeElementData data) {
        var failed = new AtomicBoolean();
        ElementStreamUtils.applyAction(definition, data.getElementStates(), (element, state) ->
                failed.compareAndSet(false, element instanceof GroupLayoutElement && state.isDerivationFailed()));
        return failed.get();
    }

    /** Whether the UI definition itself prevents changes, which no choice in the review can lift. */
    static boolean isReadOnly(@Nonnull BaseElement field, @Nonnull DerivedRuntimeElementData data) {
        return current(field, data.getElementStates()) instanceof BaseInputElement<?> input
                && Boolean.TRUE.equals(input.getDisabled());
    }

    /**
     * Everything except the fields that may be edited. This includes the inputs in summaries, because a client could
     * otherwise change them without a trace.
     */
    @Nonnull
    static Stream<String> lockedElementIds(@Nonnull BaseFormElement element, @Nonnull Predicate<BaseFormElement> isEditable) {
        if (!isField(element) && element instanceof GroupLayoutElement group) {
            return group.getChildren().stream().flatMap(child -> lockedElementIds(child, isEditable));
        }
        return isField(element) && isEditable.test(element) ? Stream.empty() : Stream.of(element.getId());
    }

    /** The element as it is displayed, including changes by a dynamic structure. */
    @Nonnull
    static BaseElement current(@Nonnull BaseElement element, @Nonnull ComputedElementStates states) {
        var state = states.get(element.getId());
        return state != null && state.getOverride() != null ? state.getOverride() : element;
    }

    /**
     * What decides which stored values the inputs take and whether they are locked, for comparing two derivations. Other
     * properties are left out, because a label with the current time, for example, differs each time.
     */
    @Nonnull
    static List<Object> structure(@Nonnull BaseElement element, @Nonnull ComputedElementStates states) {
        var current = current(element, states);
        var structure = new ArrayList<Object>(Arrays.asList(current.getId(), current.getType()));
        if (current instanceof BaseInputElement<?> input) {
            structure.addAll(Arrays.asList(input.getDestinationKey(), Boolean.TRUE.equals(input.getDisabled()), Boolean.TRUE.equals(input.getTechnical())));
        }
        if (current instanceof ReplicatingContainerLayoutElement list) {
            // As long as there are no rows, the data keys of the fields can be all that says which rows to load.
            list.getChildren().forEach(child -> structure.add(structure(child, new ComputedElementStates())));
            subStates(list, states).forEach(row -> {
                // Only the rows of other lists have to match, and computed rows can have other IDs in each derivation.
                structure.add(rowContainer(list) == null ? null : row.getId());
                list.getChildren().forEach(child -> structure.add(structure(child, row.getStates())));
            });
        } else if (current instanceof LayoutElement<?> layout && !(current instanceof SummaryLayoutElement)) {
            layout.getChildren().forEach(child -> structure.add(structure(child, states)));
        }
        return structure;
    }

    @Nonnull
    private static List<ComputedElementSubState> subStates(@Nonnull BaseElement list, @Nonnull ComputedElementStates states) {
        var state = states.get(list.getId());
        return state == null || state.getSubStates() == null ? List.of() : state.getSubStates();
    }

    /**
     * Finds inputs that share their ID in the definition or in a row although they stand for different values. Dynamic
     * structures can create them, and all of them would show and save the value of one.
     *
     * @return the labels of these inputs
     */
    @Nonnull
    static Set<String> inputsWithSameId(@Nonnull BaseElement definition, @Nonnull ComputedElementStates states) {
        var labels = new LinkedHashSet<String>();
        collectInputsWithSameId(displayedInputs(definition, states), states, labels);
        return labels;
    }

    private static void collectInputsWithSameId(@Nonnull Stream<BaseInputElement<?>> inputs, @Nonnull ComputedElementStates states,
                                                @Nonnull Set<String> labels) {
        var known = new HashMap<String, BaseInputElement<?>>();
        inputs.forEach(input -> {
            var other = known.putIfAbsent(input.getId(), input);
            if (other != null && (other.getType() != input.getType() || !Objects.equals(other.getDestinationKey(), input.getDestinationKey()))) {
                labels.addAll(List.of(label(other), label(input)));
            }
            if (input instanceof ReplicatingContainerLayoutElement list) {
                var knownInRows = new HashMap<String, BaseInputElement<?>>();
                for (var row : subStates(list, states)) {
                    var rowInputs = list.getChildren().stream().flatMap(child -> displayedInputs(child, row.getStates())).toList();
                    collectInputsWithSameId(rowInputs.stream(), row.getStates(), labels);
                    // Rows can bind an ID to different data, but the values of a list and of another input have no common format.
                    rowInputs.forEach(rowInput -> {
                        var otherInRow = knownInRows.putIfAbsent(rowInput.getId(), rowInput);
                        if (otherInRow != null && otherInRow instanceof ReplicatingContainerLayoutElement != rowInput instanceof ReplicatingContainerLayoutElement) {
                            labels.addAll(List.of(label(otherInRow), label(rowInput)));
                        }
                    });
                }
            }
        });
    }

    /** All inputs outside rows, including lists, technical ones and those in groups with a dynamic structure. */
    @Nonnull
    static Stream<BaseInputElement<?>> displayedInputs(@Nonnull BaseElement element, @Nonnull ComputedElementStates states) {
        var current = current(element, states);
        if (current instanceof BaseInputElement<?> input) {
            return Stream.of(input);
        }
        return current instanceof LayoutElement<?> layout && !(current instanceof SummaryLayoutElement)
                ? layout.getChildren().stream().flatMap(child -> displayedInputs(child, states))
                : Stream.empty();
    }

    /**
     * The key of the field that decides about each visible input, by the key of the input in the review. The inputs in rows
     * have their own fields, unless their list or the group around it is rated as a whole. A field also belongs to itself.
     */
    @Nonnull
    static Map<String, String> inputFields(@Nonnull GroupLayoutElement definition, @Nonnull ComputedElementStates states) {
        var inputFields = new HashMap<String, String>();
        collectInputFields(fields(definition, states), "", states, inputFields);
        return inputFields;
    }

    private static void collectInputFields(@Nonnull List<BaseFormElement> fields, @Nonnull String keyPrefix, @Nonnull ComputedElementStates states,
                                           @Nonnull Map<String, String> inputFields) {
        for (var field : fields) {
            var key = keyPrefix + field.getId();
            if (!isVisible(field, states)) {
                continue;
            }
            inputFields.put(key, key);
            if (rowContainer(field) instanceof ReplicatingContainerLayoutElement list) {
                forEachRow(list, key, states, (row, rowKey) -> collectInputFields(rowFields(list, row.getStates()), rowKey, row.getStates(), inputFields));
            } else {
                collectInputFields(field, key, keyPrefix, states, inputFields);
            }
        }
    }

    private static void collectInputFields(@Nonnull BaseElement element, @Nonnull String fieldKey, @Nonnull String keyPrefix,
                                           @Nonnull ComputedElementStates states, @Nonnull Map<String, String> inputFields) {
        displayedInputs(element, states)
                // Nobody sees the values of technical inputs.
                .filter(input -> !Boolean.TRUE.equals(input.getTechnical()) && isVisible(input, states))
                .forEach(input -> {
                    var key = keyPrefix + input.getId();
                    inputFields.put(key, fieldKey);
                    if (input instanceof ReplicatingContainerLayoutElement list) {
                        forEachRow(list, key, states, (row, rowKey) ->
                                list.getChildren().forEach(child -> collectInputFields(child, fieldKey, rowKey, row.getStates(), inputFields)));
                    }
                });
    }

    /** The {@link #rowKey keys} of all displayed rows, also of those inside of other rows. */
    @Nonnull
    static Set<String> rowKeys(@Nonnull GroupLayoutElement definition, @Nonnull ComputedElementStates states) {
        var rowKeys = new HashSet<String>();
        collectRowKeys(definition, "", states, rowKeys);
        return rowKeys;
    }

    private static void collectRowKeys(@Nonnull BaseElement element, @Nonnull String keyPrefix, @Nonnull ComputedElementStates states, @Nonnull Set<String> rowKeys) {
        displayedInputs(element, states).filter(ReplicatingContainerLayoutElement.class::isInstance).map(ReplicatingContainerLayoutElement.class::cast)
                .forEach(list -> forEachRow(list, keyPrefix + list.getId(), states, (row, rowKey) -> {
                    rowKeys.add(rowKey);
                    list.getChildren().forEach(child -> collectRowKeys(child, rowKey, row.getStates(), rowKeys));
                }));
    }

    /** @param action receives each row of the list with the prefix for the keys of its inputs */
    static void forEachRow(@Nonnull ReplicatingContainerLayoutElement list, @Nonnull String listKey, @Nonnull ComputedElementStates states,
                           @Nonnull BiConsumer<ComputedElementSubState, String> action) {
        var rows = subStates(list, states);
        for (var index = 0; index < rows.size(); index++) {
            action.accept(rows.get(index), rowKey(listKey, rows.get(index).getId(), index));
        }
    }

    // endregion

    // region Review elements

    /**
     * Frames a field with its review status. The frame keeps the ID of the former choice, so drafts keep their answers,
     * and the history moves into its dialog.
     *
     * @param key       the key of the field in the review, or {@code null} for a row that the review does not know yet
     * @param unlocking the option that unlocks the field, which is useless if the UI definition itself locks it
     */
    @Nonnull
    static ReviewFrameLayoutElement frame(@Nonnull BaseFormElement field, @Nullable String key, @Nonnull String label,
                                          @Nonnull Action unlocking, @Nonnull List<ReviewFrameStatus> options,
                                          @Nonnull ReviewFrameStatus pending, boolean required,
                                          @Nonnull DataReviewState state, boolean forStaff) {
        var isLocked = field instanceof BaseInputElement<?> input && Boolean.TRUE.equals(input.getDisabled());
        var frame = new ReviewFrameLayoutElement()
                .setOptions(options.stream()
                        .filter(option -> !isLocked || !unlocking.key().equals(option.value()))
                        .toList())
                .setPending(pending)
                // The choice has its own row below the field, so the status reads as text without a tooltip.
                .setShowStatusLabel(true)
                .setDetailsTitle("Prüfverlauf – " + label(field));
        if (key != null) {
            addHistory(frame, field, key, state, forStaff);
        }
        frame.setId(choiceId(field));
        frame.setLabel(label + ": " + label(field));
        frame.setRequired(required);
        frame.setVisibility(field.getVisibility());
        // The frame takes the field's place in the layout, so it takes its width and the field fills the frame.
        frame.setWeight(field.getWeight());
        field.setWeight(null);
        return frame;
    }

    /** The comment only appears after a choice that it can explain. */
    @Nonnull
    static TextInputElement note(@Nonnull String id, @Nonnull BaseFormElement field, @Nonnull String hint, boolean required,
                                 @Nonnull Action... choices) {
        var note = new TextInputElement().setIsMultiline(true);
        note.setId(id);
        note.setLabel("Kommentar: " + label(field));
        note.setHint(hint);
        note.setRequired(required);
        note.setVisibility(ElementVisibilityFunctions
                .of(choices.length == 1
                        ? choiceEquals(field, choices[0])
                        : NoCodeExpression.of(NoCodeOrOperator.OPERATOR_ID, Arrays.stream(choices)
                        .map(choice -> choiceEquals(field, choice))
                        .toArray(NoCodeExpression[]::new)))
                .recalculateReferencedIds());
        return note;
    }

    @Nonnull
    private static NoCodeExpression choiceEquals(@Nonnull BaseFormElement field, @Nonnull Action action) {
        return NoCodeExpression.of(
                NoCodeEqualsOperator.OPERATOR_ID,
                new NoCodeReference(choiceId(field)),
                new NoCodeStaticValue(action.key())
        );
    }

    private static void addHistory(@Nonnull ReviewFrameLayoutElement frame, @Nonnull BaseFormElement field,
                                   @Nonnull String key, @Nonnull DataReviewState state, boolean forStaff) {
        // A locked list is rated as a whole, so the corrections in its rows from before belong to its history.
        var entries = state.history().stream()
                .filter(entry -> entry.elementId().equals(key)
                        || rowContainer(field) == null && entry.elementId().startsWith(key + "/") && entry.action() != Action.Correct)
                .toList().reversed();
        if (entries.isEmpty()) {
            return;
        }
        if (forStaff && state.isAboutSameData(key)) {
            // A reply starts the next round. Never promote an older comment or one from a nested row to this field.
            entries.stream()
                    .filter(entry -> !entry.staff() && entry.round() == state.round() - 1 && entry.elementId().equals(key))
                    .findFirst()
                    .ifPresent(entry -> frame.setParticipantComment(entry.note()));
        }
        frame.setHistory(entries.stream().map(entry -> {
            // Participants must not learn which staff member acted.
            var name = StringUtils.isNullOrEmpty(entry.personName()) ? entry.personId() : entry.personName();
            var actor = forStaff ? (entry.staff() ? name : "Beteiligte " + StringUtils.quote(name))
                    : entry.staff() ? "Prüfung" : "Ihre Rückmeldung";
            var changes = new ArrayList<ReviewFrameHistoryEntry.Change>();
            for (var change : entry.changes()) {
                if (rowContainer(field) instanceof ReplicatingContainerLayoutElement list && change.elementId().equals(key)) {
                    describeRows(list, change, changes);
                } else {
                    changes.add(new ReviewFrameHistoryEntry.Change(change.elementId().equals(entry.elementId()) ? null : change.label(),
                            change.oldText(), change.newText()));
                }
            }
            var action = (Boolean.TRUE.equals(entry.automatic()) ? "Automatisch geändert" : entry.action().label())
                    + (entry.elementId().equals(key) ? "" : ": " + entry.label());
            return new ReviewFrameHistoryEntry(entry.round(), actor, timestamp(entry.at()), action, entry.note(), changes);
        }).toList());
    }

    /** Names a row like the form does. */
    @Nonnull
    static String rowLabel(@Nonnull ReplicatingContainerLayoutElement container, int index) {
        var template = StringUtils.isNullOrEmpty(container.getHeadlineTemplate()) ? "Datensatz #" : container.getHeadlineTemplate();
        return template.replaceFirst("#", String.valueOf(index + 1));
    }

    /** Compare surviving rows separately so removing the first row does not report all following rows as moved. */
    private static void describeRows(@Nonnull ReplicatingContainerLayoutElement list, @Nonnull Change change,
                                     @Nonnull List<ReviewFrameHistoryEntry.Change> changes) {
        var before = rows(change.oldValue());
        var after = rows(change.newValue());
        var oldIds = before.stream().map(EffectiveReplicatingContainerLayoutElementValue::getId).collect(Collectors.toSet());
        var newIds = after.stream().map(EffectiveReplicatingContainerLayoutElementValue::getId).collect(Collectors.toSet());
        var retained = new ArrayList<String>();
        var reordered = new ArrayList<String>();
        for (int i = 0; i < before.size(); i++) {
            var row = before.get(i);
            if (newIds.contains(row.getId())) {
                retained.add(row.getId());
            } else {
                changes.add(new ReviewFrameHistoryEntry.Change(rowLabel(list, i) + " entfernt",
                        displayRow(list, row.getValues()), null));
            }
        }
        for (int i = 0; i < after.size(); i++) {
            var row = after.get(i);
            if (oldIds.contains(row.getId())) {
                reordered.add(row.getId());
            } else {
                changes.add(new ReviewFrameHistoryEntry.Change(rowLabel(list, i) + " hinzugefügt",
                        null, displayRow(list, row.getValues())));
            }
        }
        if (!retained.equals(reordered)) {
            changes.add(new ReviewFrameHistoryEntry.Change("Reihenfolge der Datensätze geändert", change.oldText(), change.newText()));
        }
    }

    /** Links changed files for staff only, because participants cannot open these links. */
    @Nonnull
    static String describeFiles(@Nonnull List<Entry> history) {
        record Field(int round, boolean staff, @Nonnull String at, @Nonnull String path) {}
        var changes = new LinkedHashMap<Field, FileChanges>();
        for (var entry : history) {
            if (entry.changes().isEmpty()) continue;
            var files = fileChanges(entry);
            if (!files.removed().isEmpty() || !files.added().isEmpty()) {
                changes.put(new Field(entry.round(), entry.staff(), entry.at(), entry.elementId()), files);
            }
        }

        // A changed row list contains complete rows. Prefer field links from the same handover, keeping
        // files without a more specific entry (in particular, files of deleted rows) on the list.
        changes.forEach((field, files) -> {
            var path = field.path();
            for (int i = path.indexOf('/'); i >= 0; i = path.indexOf('/', i + 1)) {
                var parent = changes.get(new Field(field.round(), field.staff(), field.at(), path.substring(0, i)));
                if (parent != null) {
                    parent.removed().keySet().removeAll(files.removed().keySet());
                    parent.added().keySet().removeAll(files.added().keySet());
                }
            }
        });

        var lines = new ArrayList<String>();
        changes.forEach((field, files) -> {
            var links = fileLinks("Frühere Dateien", files.removed()) + fileLinks("Neue Dateien", files.added());
            if (!links.isEmpty()) {
                lines.add("- Runde " + field.round() + (field.staff() ? " · Prüfung · " : " · Beteiligte · ")
                        + plainText(files.label()) + links);
            }
        });
        return String.join("\n", lines);
    }

    private record FileChanges(@Nonnull String label, @Nonnull Map<String, String> removed, @Nonnull Map<String, String> added) {}

    @Nonnull
    private static FileChanges fileChanges(@Nonnull Entry entry) {
        var oldFiles = new LinkedHashMap<String, String>();
        var newFiles = new LinkedHashMap<String, String>();
        entry.changes().forEach(change -> {
            collectFiles(change.oldValue(), oldFiles);
            collectFiles(change.newValue(), newFiles);
        });
        var unchanged = oldFiles.keySet().stream().filter(newFiles::containsKey).toList();
        oldFiles.keySet().removeAll(unchanged);
        newFiles.keySet().removeAll(unchanged);
        return new FileChanges(entry.label(), oldFiles, newFiles);
    }

    @Nonnull
    private static String fileLinks(@Nonnull String label, @Nonnull Map<String, String> files) {
        var links = files.entrySet().stream()
                .map(file -> document(file.getKey(), file.getValue()))
                .collect(Collectors.joining(", "));
        return links.isEmpty() ? "" : ". " + label + ": " + links;
    }

    /** Collects the original names of the stored files in a value by their attachment keys, also from rows. */
    private static void collectFiles(@Nullable Object value, @Nonnull Map<String, String> files) {
        if (value instanceof List<?> list) {
            list.forEach(item -> collectFiles(item, files));
        } else if (value instanceof Map<?, ?> map) {
            var prefix = FileUploadMultipartInputService.PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX;
            if (map.get("uri") instanceof String uri && uri.startsWith(prefix)) {
                files.put(uri.substring(prefix.length()), String.valueOf(map.get("originalFileName") != null ? map.get("originalFileName") : map.get("name")));
            } else {
                map.values().forEach(item -> collectFiles(item, files));
            }
        }
    }

    /**
     * Escapes plain text for Markdown. The frontend links URLs before it resolves escapes, so the colon is escaped as
     * well, which keeps URLs as plain text.
     */
    @Nonnull
    static String plainText(@Nullable Object value) {
        return text(value).replace(":", "\\:");
    }

    // endregion

    // region Values

    /**
     * @param keyPrefix precedes the element IDs of the changes, so that they name the row in which they happened
     */
    @Nonnull
    static List<Change> changes(@Nonnull BaseElement field, @Nonnull String keyPrefix,
                                @Nonnull Map<String, Object> before, @Nonnull DerivedRuntimeElementData after) {
        return inputs(field, after.getElementStates())
                .filter(input -> !Objects.equals(
                        ComparableElementValue.of(before.get(input.getId())),
                        ComparableElementValue.of(after.getEffectiveValues().get(input.getId()))
                ))
                .map(input -> {
                    var oldValue = before.get(input.getId());
                    var newValue = after.getEffectiveValues().get(input.getId());
                    return new Change(keyPrefix + input.getId(), label(input),
                            DataReviewState.toJsonValue(oldValue), DataReviewState.toJsonValue(newValue),
                            display(input, oldValue),
                            input instanceof FileUploadInputElement upload ? displayFiles(upload, newValue, oldValue) : display(input, newValue));
                })
                .toList();
    }

    /**
     * Whether rows were added, removed or moved. The rows are matched by ID, so changes inside them do not count, because
     * their fields are rated on their own.
     *
     * @param keyPrefix see {@link #changes(BaseElement, String, Map, DerivedRuntimeElementData)}
     */
    @Nonnull
    static List<Change> rowChanges(@Nonnull ReplicatingContainerLayoutElement container, @Nonnull String keyPrefix,
                                   @Nonnull Map<String, Object> before, @Nonnull DerivedRuntimeElementData after) {
        var oldValue = before.get(container.getId());
        var newValue = after.getEffectiveValues().get(container.getId());
        if (rowIds(oldValue).equals(rowIds(newValue))) {
            return List.of();
        }
        return List.of(new Change(keyPrefix + container.getId(), label(container),
                DataReviewState.toJsonValue(oldValue), DataReviewState.toJsonValue(newValue),
                display(container, oldValue), display(container, newValue)));
    }

    /**
     * Adds the single corrections in a change, so that the participant can answer or change each of them: every value and the
     * parts of it, every added or removed row and the order of the rows.
     *
     * @param key                the key of the changed input
     * @param includesRowValues  whether the values in the rows belong to the change. Otherwise they have their own fields.
     * @param field              a proposal for the field in which staff corrected the data
     * @param proposals          the open proposals, see {@link DataReviewState#proposals}
     */
    static void collectCorrections(@Nonnull String key, @Nullable Object oldValue, @Nullable Object newValue, boolean includesRowValues,
                                   @Nonnull Proposal field, @Nonnull Map<String, Proposal> proposals) {
        if (!hasRows(oldValue) && !hasRows(newValue)) {
            if (Objects.equals(ComparableElementValue.of(oldValue), ComparableElementValue.of(newValue))) {
                return;
            }
            // The parts from earlier rounds that staff left as they are stay open.
            var earlier = proposals.containsKey(key) ? DataReviewPart.stillInPlace(proposals.get(key).openParts(), oldValue, newValue) : List.<DataReviewPart>of();
            proposals.put(key, field.withParts(Stream.concat(earlier.stream(), DataReviewPart.between(oldValue, newValue).stream()).toList()));
            return;
        }
        var oldIds = rowIds(oldValue);
        var newIds = rowIds(newValue);
        oldIds.stream().filter(id -> !newIds.contains(id)).forEach(id -> proposals.put(key + "/" + rowKeyPart(id), field.withRemovedRow(rowValues(oldValue, id))));
        newIds.stream().filter(id -> !oldIds.contains(id)).forEach(id -> proposals.put(key + "/" + rowKeyPart(id), field));
        if (hasOtherOrder(oldIds, newIds)) {
            proposals.put(key, field);
        }
        if (includesRowValues) {
            newIds.stream().filter(oldIds::contains).forEach(id -> {
                var oldValues = rowValues(oldValue, id);
                var newValues = rowValues(newValue, id);
                Stream.concat(oldValues.keySet().stream(), newValues.keySet().stream()).distinct().forEach(input ->
                        collectCorrections(key + "/" + rowKeyPart(id) + "/" + input, oldValues.get(input), newValues.get(input), true, field, proposals));
            });
        }
    }

    /** Whether the items that both lists contain have another order. */
    static <T> boolean hasOtherOrder(@Nonnull List<T> first, @Nonnull List<T> second) {
        return !first.stream().distinct().filter(second::contains).toList().equals(second.stream().distinct().filter(first::contains).toList());
    }

    /** Other lists, for example the rows of a table or files, have no IDs, see {@link DataReviewPart}. */
    static boolean hasRows(@Nullable Object value) {
        return value instanceof List<?> list && !list.isEmpty() && list.stream().allMatch(row -> row instanceof EffectiveReplicatingContainerLayoutElementValue
                || row instanceof Map<?, ?> map && map.size() == 2 && map.containsKey("id") && map.containsKey("values"));
    }

    /**
     * What a key stands for in the values, see {@link DataReviewState#proposals}: the value of an input or the values of a row.
     *
     * @return {@code null} without such a value or row
     */
    @Nullable
    static Object valueAt(@Nonnull Map<String, Object> values, @Nonnull String key) {
        var parts = key.split("/");
        Object current = values;
        for (var index = 0; index < parts.length && current != null; index++) {
            var part = parts[index];
            current = index % 2 == 0
                    ? ((Map<?, ?>) current).get(part)
                    : rows(current).stream().filter(row -> rowKeyPart(row.getId()).equals(part)).findFirst().<Object>map(row -> Objects.requireNonNullElse(row.getValues(), Map.of())).orElse(null);
        }
        return current;
    }

    @Nonnull
    static List<String> rowIds(@Nullable Object value) {
        return rows(value).stream()
                .map(EffectiveReplicatingContainerLayoutElementValue::getId)
                .toList();
    }

    /** The values of the row with this ID, or none without such a row. */
    @Nonnull
    static Map<String, Object> rowValues(@Nullable Object value, @Nullable String rowId) {
        return rows(value).stream()
                .filter(row -> rowId != null && rowId.equals(row.getId()) && row.getValues() != null)
                .findFirst()
                .<Map<String, Object>>map(EffectiveReplicatingContainerLayoutElementValue::getValues)
                .orElse(Map.of());
    }

    /** Rows from a derivation keep their values as they are, stored rows are converted. */
    @Nonnull
    static List<EffectiveReplicatingContainerLayoutElementValue> rows(@Nullable Object value) {
        if (value instanceof List<?> list && list.stream().allMatch(EffectiveReplicatingContainerLayoutElementValue.class::isInstance)) {
            return list.stream().map(EffectiveReplicatingContainerLayoutElementValue.class::cast).toList();
        }
        return JsonMapperFactory.Utils.convertToList(value, EffectiveReplicatingContainerLayoutElementValue.class);
    }

    /** The data keys of the inputs with a value by their key in the review. An input without a data key has an empty one. */
    @Nonnull
    static Map<String, String> dataKeys(@Nonnull List<BaseFormElement> inputs, @Nonnull Map<String, Object> values) {
        var dataKeys = new LinkedHashMap<String, String>();
        collectDataKeys(inputs, values, "", dataKeys);
        return dataKeys;
    }

    /** The values without their input modes, also in rows. */
    @Nonnull
    static EffectiveElementValues literals(@Nonnull AuthoredElementValues data) {
        var values = new EffectiveElementValues();
        data.keySet().forEach(id -> {
            var value = data.getLiteral(id);
            values.put(id, value instanceof List<?> list && !list.isEmpty() && list.stream().allMatch(ReplicatingContainerLayoutElementValue.class::isInstance)
                    ? list.stream()
                    .map(ReplicatingContainerLayoutElementValue.class::cast)
                    .map(row -> new EffectiveReplicatingContainerLayoutElementValue()
                            .setId(row.getId())
                            .setValues(row.getValues() == null ? null : literals(row.getValues())))
                    .toList()
                    : value);
        });
        return values;
    }

    private static void collectDataKeys(@Nonnull List<BaseFormElement> inputs, @Nonnull Map<String, Object> values,
                                        @Nonnull String keyPrefix, @Nonnull Map<String, String> dataKeys) {
        for (var input : inputs) {
            if (!values.containsKey(input.getId())) {
                continue;
            }
            dataKeys.put(keyPrefix + input.getId(), dataKey(input));
            if (input instanceof ReplicatingContainerLayoutElement list) {
                var rows = rows(values.get(list.getId()));
                for (var index = 0; index < rows.size(); index++) {
                    var row = rows.get(index);
                    if (row.getValues() != null) {
                        collectDataKeys(list.getRowChildren(row.getId()), row.getValues(),
                                rowKey(keyPrefix + list.getId(), row.getId(), index), dataKeys);
                    }
                }
            }
        }
    }

    /** A list without its own data key gets its rows from the arrays that the fields in the rows address, so these are its data. */
    @Nonnull
    static String dataKey(@Nonnull BaseElement input) {
        return input instanceof ReplicatingContainerLayoutElement list && StringUtils.isNullOrEmpty(list.getDestinationKey())
                ? rowArrays(list).distinct().sorted().collect(Collectors.joining(", "))
                : input instanceof BaseInputElement<?> bound ? Objects.requireNonNullElse(bound.getDestinationKey(), "") : "";
    }

    /** The data keys of the fields in the rows up to the wildcard for these rows. */
    @Nonnull
    private static Stream<String> rowArrays(@Nonnull ReplicatingContainerLayoutElement list) {
        return list.definedChildren().stream()
                .flatMap(child -> displayedInputs(child, new ComputedElementStates()))
                // The keys in a list inside the rows end with the wildcard for the rows of that list.
                .flatMap(input -> input instanceof ReplicatingContainerLayoutElement rows && StringUtils.isNullOrEmpty(rows.getDestinationKey())
                        ? rowArrays(rows).map(array -> array.substring(0, array.length() - 1))
                        : Stream.of(dataKey(input)))
                .filter(key -> key.contains("*"))
                .map(key -> key.substring(0, key.lastIndexOf('*') + 1));
    }

    /** Precedes the element IDs of the fields in a row to form their keys in the review. */
    @Nonnull
    static String rowKey(@Nonnull String listKey, @Nullable String rowId, int index) {
        return listKey + "/" + (rowId == null ? "#" + index : rowKeyPart(rowId)) + "/";
    }

    /** A default can return its own IDs, which must neither look like another row or input nor like a row without an ID. */
    @Nonnull
    private static String rowKeyPart(@Nullable String rowId) {
        return String.valueOf(rowId).replace("%", "%25").replace("/", "%2F").replaceFirst("^#", "%23");
    }

    /** The values without those of the review elements, also in rows. */
    @Nonnull
    static EffectiveElementValues withoutReviewElements(@Nonnull Map<String, Object> values) {
        var result = new EffectiveElementValues();
        values.forEach((id, value) -> {
            if (isReviewElement(id)) {
                return;
            }
            result.put(id, value instanceof List<?> list && !list.isEmpty()
                    && list.stream().allMatch(EffectiveReplicatingContainerLayoutElementValue.class::isInstance)
                    ? list.stream()
                    .map(EffectiveReplicatingContainerLayoutElementValue.class::cast)
                    .map(row -> new EffectiveReplicatingContainerLayoutElementValue()
                            .setId(row.getId())
                            .setValues(row.getValues() == null ? null : withoutReviewElements(row.getValues())))
                    .toList()
                    : value);
        });
        return result;
    }

    /** The error of the container itself, without the errors in its rows, whose fields are rated on their own. */
    @Nonnull
    static ComputedElementStates ownErrors(@Nonnull ReplicatingContainerLayoutElement container, @Nonnull DerivedRuntimeElementData data) {
        var errors = new ComputedElementStates();
        var state = data.getElementStates().get(container.getId());
        if (state != null && state.getError() != null) {
            errors.put(container.getId(), new ComputedElementState().setError(state.getError()).setErrorDetails(state.getErrorDetails()));
        }
        return errors;
    }

    /** The error states of a row, so that the form shows the errors in that row. */
    @Nonnull
    static ComputedElementStates rowErrors(@Nonnull ComputedElementStates errors, @Nonnull String containerId, @Nullable String rowId) {
        var state = errors.computeIfAbsent(containerId, id -> new ComputedElementState());
        if (state.getSubStates() == null) {
            state.setSubStates(new LinkedList<>());
        }
        return state.getSubStates().stream()
                .filter(row -> Objects.equals(row.getId(), rowId))
                .findFirst()
                .orElseGet(() -> {
                    var row = ComputedElementSubState.of(rowId, new ComputedElementStates());
                    state.getSubStates().add(row);
                    return row;
                })
                .getStates();
    }

    static void putError(@Nonnull ComputedElementStates states, @Nonnull String elementId, @Nonnull String error) {
        states.computeIfAbsent(elementId, id -> new ComputedElementState()).setError(error);
    }

    /** The errors of a field, including the errors in its rows. */
    @Nonnull
    static ComputedElementStates errors(@Nonnull BaseElement field, @Nonnull DerivedRuntimeElementData data) {
        var errors = new ComputedElementStates();
        Stream.concat(Stream.of(field), inputs(field, data.getElementStates()))
                .map(BaseElement::getId)
                .forEach(id -> {
                    var state = data.getElementStates().get(id);
                    if (state != null) {
                        var candidate = new ComputedElementStates();
                        candidate.put(id, state);
                        if (new DerivedRuntimeElementData(new EffectiveElementValues(), candidate).hasAnyError()) {
                            errors.put(id, state);
                        }
                    }
                });
        return errors;
    }

    @Nonnull
    private static Stream<BaseInputElement<?>> inputs(@Nonnull BaseElement element, @Nonnull ComputedElementStates states) {
        var current = current(element, states);
        // In a task view each row field is already wrapped with its choice and comment.
        if (current instanceof ReviewFrameLayoutElement frame && !frame.getChildren().isEmpty()) {
            return inputs(frame.getChildren().getFirst(), states);
        }
        if (current instanceof BaseInputElement<?> input) {
            return Boolean.TRUE.equals(input.getTechnical()) ? Stream.empty() : Stream.of(input);
        }
        return current instanceof GroupLayoutElement group
                ? group.getChildren().stream().flatMap(child -> inputs(child, states))
                : Stream.empty();
    }

    @Nonnull
    private static String display(@Nonnull BaseInputElement<?> input, @Nullable Object value) {
        if (input instanceof ReplicatingContainerLayoutElement container) {
            var rows = JsonMapperFactory.Utils.convertToList(value, EffectiveReplicatingContainerLayoutElementValue.class);
            return rows.isEmpty() ? "Keine Einträge" : rows.stream()
                    .map(row -> displayRow(container, row.getValues()))
                    .collect(Collectors.joining(" | "));
        }
        if (input instanceof FileUploadInputElement upload) {
            return displayFiles(upload, value, null);
        }
        return input instanceof PrintableElement<?> printable ? printable.display(value) : String.valueOf(value);
    }

    /**
     * People know files by the name under which they were uploaded, while the stored names repeat after a replacement.
     * A new file with the name of an earlier one is marked, because the change would otherwise be invisible.
     */
    @Nonnull
    private static String displayFiles(@Nonnull FileUploadInputElement upload, @Nullable Object value, @Nullable Object earlierValue) {
        var files = upload.formatValue(value);
        if (files == null) {
            return upload.toDisplayValue(null);
        }
        var earlierFiles = Objects.requireNonNullElse(upload.formatValue(earlierValue), List.<FileUploadInputElementItem>of());
        return files.stream()
                .map(file -> earlierFiles.stream().noneMatch(earlier -> Objects.equals(earlier.getUri(), file.getUri()))
                        && earlierFiles.stream().anyMatch(earlier -> originalName(earlier).equals(originalName(file)))
                        ? originalName(file) + " (neu)"
                        : originalName(file))
                .collect(Collectors.joining(", "));
    }

    @Nonnull
    private static String originalName(@Nonnull FileUploadInputElementItem file) {
        return Objects.requireNonNullElse(file.getOriginalFileName(), Objects.requireNonNullElse(file.getName(), "Unbenannte Datei"));
    }

    @Nonnull
    private static String displayRow(@Nonnull ReplicatingContainerLayoutElement container, @Nullable Map<String, Object> values) {
        return container.getChildren().stream()
                .flatMap(child -> inputs(child, new ComputedElementStates()))
                .filter(input -> values != null && values.containsKey(input.getId()))
                .map(input -> label(input) + ": " + display(input, values.get(input.getId())))
                .collect(Collectors.joining(", "));
    }

    // endregion
}
