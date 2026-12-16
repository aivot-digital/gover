package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.SelectInputPresentation;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.ElementConfigurationErrors;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.PrintableElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.SummaryLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Action;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Change;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Entry;
import de.aivot.prosuna.backend.plugins.core.v1.operators.bool.NoCodeOrOperator;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.text;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.timestamp;

/**
 * Adds the review of a data review to the fields of a UI definition and compares their values.
 * <p>
 * A field is an input or, if its elements are only known at runtime, a whole group with a dynamic structure. The rows
 * of a replicating container are rated as a whole.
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

    @Nonnull
    static String ratingId(@Nonnull BaseElement field) {
        return id("rating-" + field.getId());
    }

    /** Staff and the participant use the same ID, because they never write a note in the same view. */
    @Nonnull
    static String noteId(@Nonnull BaseElement field) {
        return id("note-" + field.getId());
    }

    // region Fields

    @Nonnull
    static GroupLayoutElement copy(@Nonnull GroupLayoutElement definition) {
        return (GroupLayoutElement) JsonMapperFactory.getInstance().convertValue(definition, BaseElement.class);
    }

    @Nonnull
    static List<BaseFormElement> fields(@Nonnull GroupLayoutElement definition) {
        var fields = new ArrayList<BaseFormElement>();
        mapFields(copy(definition), field -> {
            fields.add(field);
            return field;
        });
        return fields;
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

    private static boolean isField(@Nonnull BaseElement element) {
        return element instanceof BaseInputElement<?> input
                ? !Boolean.TRUE.equals(input.getTechnical())
                : element instanceof GroupLayoutElement && hasDynamicStructure(element);
    }

    private static boolean hasDynamicStructure(@Nonnull BaseElement element) {
        return element.getOverride() != null && element.getOverride().getType() != null;
    }

    static boolean containsDynamicStructure(@Nonnull BaseElement element) {
        var found = new AtomicBoolean();
        ElementStreamUtils.applyAction(element, child -> found.compareAndSet(false, hasDynamicStructure(child)));
        return found.get();
    }

    @Nonnull
    static String label(@Nonnull BaseElement field) {
        return ElementConfigurationErrors.describeElement(field);
    }

    static boolean isVisible(@Nonnull BaseElement field, @Nonnull DerivedRuntimeElementData data) {
        var state = data.getElementStates().get(field.getId());
        return state != null && Boolean.TRUE.equals(state.getVisible());
    }

    /** Whether the UI definition itself prevents changes, which no setting of the review can lift. */
    static boolean isReadOnly(@Nonnull BaseElement field, @Nonnull DerivedRuntimeElementData data) {
        return current(field, data.getElementStates()) instanceof BaseInputElement<?> input
                && Boolean.TRUE.equals(input.getDisabled());
    }

    /**
     * Makes all inputs read-only except the fields that may be edited. This includes the inputs in summaries, because
     * a client could otherwise change them without a trace.
     */
    @Nonnull
    static BaseFormElement lock(@Nonnull BaseFormElement element, @Nonnull Predicate<BaseFormElement> isEditable,
                                @Nonnull AuthoredElementValues values, @Nonnull ComputedElementStates states) {
        if (isField(element) && isEditable.test(element)) {
            return element;
        }
        if (!isField(element) && element instanceof GroupLayoutElement group) {
            group.setChildren(group.getChildren().stream()
                    .map(child -> lock(child, isEditable, values, states))
                    .collect(Collectors.toCollection(ArrayList::new)));
            return group;
        }

        var frozen = freeze(element, states);
        ElementStreamUtils.applyActionWithParents(frozen, (parents, child) -> {
            if (child instanceof BaseInputElement<?> input && !Boolean.TRUE.equals(input.getDisabled())) {
                // A disabled input with a value function computes its value again instead of keeping the current one.
                if (Stream.concat(parents.stream(), Stream.of(child)).anyMatch(owner -> values.containsKey(owner.getId()))) {
                    input.setValue(null);
                }
                input.setDisabled(true);
            }
        });
        return frozen;
    }

    /** Replaces dynamic structures with their current result, because they could unlock a field again. */
    @Nonnull
    private static BaseFormElement freeze(@Nonnull BaseFormElement element, @Nonnull ComputedElementStates states) {
        var current = hasDynamicStructure(element) ? current(element, states) : element;
        var frozen = current == element
                ? element
                : (BaseFormElement) JsonMapperFactory.getInstance().convertValue(current, BaseElement.class);
        frozen.setOverride(null);
        if (frozen instanceof GroupLayoutElement group) {
            group.setChildren(group.getChildren().stream()
                    .map(child -> freeze(child, states))
                    .collect(Collectors.toCollection(ArrayList::new)));
        } else if (frozen instanceof SummaryLayoutElement summary) {
            summary.setChildren(summary.getChildren().stream()
                    .map(child -> freeze(child, states))
                    .collect(Collectors.toCollection(ArrayList::new)));
        }
        return frozen;
    }

    /** The element as it is displayed, including changes by a dynamic structure. */
    @Nonnull
    private static BaseElement current(@Nonnull BaseElement element, @Nonnull ComputedElementStates states) {
        var state = states.get(element.getId());
        return state != null && state.getOverride() != null ? state.getOverride() : element;
    }

    // endregion

    // region Review elements

    /** Adds elements below a field that are only displayed together with it. */
    @Nonnull
    static GroupLayoutElement wrap(@Nonnull BaseFormElement field, @Nonnull Stream<? extends BaseFormElement> additions) {
        var group = new GroupLayoutElement();
        group.setId(id("field-" + field.getId()));
        group.setVisibility(field.getVisibility());
        group.addChild(field);
        additions.forEach(group::addChild);
        return group;
    }

    @Nonnull
    static SelectInputElement rating(@Nonnull BaseFormElement field) {
        var rating = new SelectInputElement()
                .setPresentation(SelectInputPresentation.Radio)
                .setDisplayInline(true)
                .setToggleButtons(true)
                .setOptions(Action.ratings().stream()
                        .map(action -> SelectInputElementOption.of(action.key(), action.label()))
                        .toList());
        rating.setId(ratingId(field));
        rating.setLabel("Bewertung: " + label(field));
        return rating;
    }

    @Nonnull
    static TextInputElement note(@Nonnull BaseFormElement field, @Nonnull String hint) {
        var note = new TextInputElement().setIsMultiline(true);
        note.setId(noteId(field));
        note.setLabel("Kommentar: " + label(field));
        note.setHint(hint);
        return note;
    }

    @Nonnull
    static ElementVisibilityFunctions visibleIfNoteIsRequired(@Nonnull BaseFormElement field) {
        return ElementVisibilityFunctions
                .of(NoCodeExpression.of(
                        NoCodeOrOperator.OPERATOR_ID,
                        ratingEquals(field, Action.Corrected),
                        ratingEquals(field, Action.CorrectionNeeded)
                ))
                .recalculateReferencedIds();
    }

    @Nonnull
    private static NoCodeExpression ratingEquals(@Nonnull BaseFormElement field, @Nonnull Action action) {
        return NoCodeExpression.of(
                NoCodeEqualsOperator.OPERATOR_ID,
                new NoCodeReference(ratingId(field)),
                new NoCodeStaticValue(action.key())
        );
    }

    /** Empty if nobody has changed or commented on the field yet. */
    @Nonnull
    static Stream<AlertContentElement> exchange(@Nonnull BaseFormElement field, @Nonnull DataReviewState state, boolean forStaff) {
        var entries = state.history().stream().filter(entry -> entry.elementId().equals(field.getId())).toList();
        if (entries.stream().noneMatch(DataReviewForm::isNoteworthy)) {
            return Stream.empty();
        }

        var rating = state.rating(field.getId());
        var alert = new AlertContentElement()
                .setTitle(forStaff ? "Bisheriger Austausch" : switch (rating) {
                    case CorrectionNeeded -> "Korrektur nötig";
                    case Corrected -> "Wert wurde korrigiert";
                    case null, default -> "Bisheriger Austausch";
                })
                .setText(entries.stream().map(entry -> "- " + describe(entry, forStaff)).collect(Collectors.joining("\n")))
                .setAlertType(rating == Action.CorrectionNeeded ? AlertType.Warning : AlertType.Info);
        alert.setId(id("exchange-" + field.getId()));
        return Stream.of(alert);
    }

    static boolean isNoteworthy(@Nonnull Entry entry) {
        return entry.action() != Action.Correct || !entry.changes().isEmpty();
    }

    /** Describes an entry in Markdown. Participants must not learn which staff member acted. */
    @Nonnull
    static String describe(@Nonnull Entry entry, boolean forStaff) {
        var name = StringUtils.isNullOrEmpty(entry.personName()) ? entry.personId() : entry.personName();
        var actor = forStaff
                ? (entry.staff() ? "" : "Beteiligte ") + text(StringUtils.quote(name))
                : entry.staff() ? "Prüfung" : "Ihre Rückmeldung";
        var description = "Runde " + entry.round() + ", " + actor + ", " + timestamp(entry.at()) + ": **" + entry.action().label() + "**";
        if (!entry.changes().isEmpty()) {
            description += " (" + entry.changes().stream()
                    .map(change -> (change.elementId().equals(entry.elementId()) ? "" : text(change.label()) + ": ")
                            + text(StringUtils.quote(change.oldText())) + " → " + text(StringUtils.quote(change.newText())))
                    .collect(Collectors.joining("; ")) + ")";
        }
        return StringUtils.isNullOrEmpty(entry.note()) ? description : description + ". Kommentar: " + text(entry.note());
    }

    // endregion

    // region Values

    @Nonnull
    static List<Change> changes(@Nonnull BaseElement field, @Nonnull Map<String, Object> before, @Nonnull DerivedRuntimeElementData after) {
        return inputs(field, after.getElementStates())
                .filter(input -> !Objects.equals(
                        normalize(DataReviewState.toJsonValue(before.get(input.getId()))),
                        normalize(DataReviewState.toJsonValue(after.getEffectiveValues().get(input.getId())))
                ))
                .map(input -> {
                    var oldValue = before.get(input.getId());
                    var newValue = after.getEffectiveValues().get(input.getId());
                    return new Change(input.getId(), label(input),
                            DataReviewState.toJsonValue(oldValue), DataReviewState.toJsonValue(newValue),
                            display(input, oldValue), display(input, newValue));
                })
                .toList();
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
        if (current instanceof BaseInputElement<?> input) {
            return Boolean.TRUE.equals(input.getTechnical()) ? Stream.empty() : Stream.of(input);
        }
        return current instanceof GroupLayoutElement group
                ? group.getChildren().stream().flatMap(child -> inputs(child, states))
                : Stream.empty();
    }

    /**
     * Treats values alike that people cannot tell apart, such as a missing and an empty text. Forms send one or the
     * other depending on whether a field was touched.
     */
    @Nullable
    private static Object normalize(@Nullable Object value) {
        return switch (value) {
            case null -> null;
            case Boolean bool -> bool ? true : null;
            case Number number -> new BigDecimal(number.toString()).stripTrailingZeros();
            case String string -> string.isBlank() ? null : string.trim();
            case List<?> list -> list.isEmpty() ? null : list.stream().map(DataReviewForm::normalize).collect(Collectors.toCollection(ArrayList::new));
            case Map<?, ?> map -> {
                // The ID of a row is technical and can change with every form.
                if (map.size() == 2 && map.containsKey("id") && map.containsKey("values")) {
                    yield normalize(map.get("values"));
                }
                var normalized = new LinkedHashMap<Object, Object>();
                map.forEach((key, entry) -> {
                    var normalizedEntry = normalize(entry);
                    if (normalizedEntry != null) {
                        normalized.put(key, normalizedEntry);
                    }
                });
                yield normalized.isEmpty() ? null : normalized;
            }
            default -> value;
        };
    }

    @Nonnull
    private static String display(@Nonnull BaseInputElement<?> input, @Nullable Object value) {
        if (input instanceof ReplicatingContainerLayoutElement container) {
            var rows = JsonMapperFactory.Utils.convertToList(value, EffectiveReplicatingContainerLayoutElementValue.class);
            return rows.isEmpty() ? "Keine Einträge" : rows.stream()
                    .map(row -> displayRow(container, row.getValues()))
                    .collect(Collectors.joining(" | "));
        }
        return input instanceof PrintableElement<?> printable ? printable.display(value) : String.valueOf(value);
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
