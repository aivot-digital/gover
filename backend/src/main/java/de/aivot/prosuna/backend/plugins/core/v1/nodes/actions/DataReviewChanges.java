package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.enums.EffectiveValueSource;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ComparableElementValue;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * What a review changes in the process data, which stay as they are until the decision. An input that nobody edited changes
 * nothing, so it can neither overwrite data nor contradict another input.
 */
record DataReviewChanges(@Nonnull List<Change> changes) {
    static final DataReviewChanges NONE = new DataReviewChanges(List.of());
    private static final String INTERNAL_LABEL_PREFIX = "Interne Zusatzinformationen › ";

    /**
     * @param path     the keys and records up to the value. A record is its index in the process data, or an ID if it is new.
     *                 After a new value for the whole array, it is the index in this value.
     * @param value    the new value, or {@code null} to clear it
     * @param records  only for an array: all its records in their new order. What is missing was removed.
     * @param internal whether it comes from the internal information
     * @param inputs   the inputs with an index in their data key that made it, see {@link Collector#addIndexInput}. They can show
     *                 another record later. {@code null} without such an input.
     */
    record Change(@Nonnull List<Object> path, @Nullable Object value, @Nullable List<Object> records, boolean internal, @Nullable List<List<Object>> inputs) {
        /** What it does, no matter which input made it. */
        @Nonnull
        private List<Object> effect() {
            return Arrays.asList(path, value, records);
        }
    }

    /** The inputs of a form with their values. */
    record View(@Nonnull GroupLayoutElement inputs, @Nonnull DerivedRuntimeElementData derived) {
    }

    /**
     * The form for the reviewed data or for the internal information.
     *
     * @param unedited what it shows when the turn starts
     * @param original what it shows for the process data without the changes of the earlier turns
     */
    record Form(@Nonnull View edited, @Nonnull View unedited, @Nonnull View original, boolean internal) {
    }

    /**
     * @param changes      the changes of this turn and those of the earlier ones that still apply
     * @param kept         the changes of the earlier turns that still apply, before this turn changed anything
     * @param destinations what the reviewed data show, as paths like in a change
     * @param arrays       the arrays among them
     * @param recordIds    the ID of each added record that a field before it has added as well, by its path with the ID from its own field
     * @param rowNames     how the rows of such records are called in the next turn
     * @param internalRowNames the same for the internal information
     * @param skipped      the labels of computed lists in the internal information that are not saved, because other data would get lost
     */
    record Collected(@Nonnull DataReviewChanges changes, @Nonnull DataReviewChanges kept, @Nonnull List<List<Object>> destinations, @Nonnull List<List<Object>> arrays,
                     @Nonnull Map<List<Object>, Object> recordIds, @Nonnull RowNames rowNames, @Nonnull RowNames internalRowNames, @Nonnull Set<String> skipped) {
        /** The path with the IDs that the changes use. */
        @Nonnull
        List<Object> finalPath(@Nonnull List<Object> path) {
            var result = new ArrayList<Object>();
            path.forEach(step -> result.add(recordIds.getOrDefault(append(result, step), step)));
            return result;
        }
    }

    /**
     * New names of rows.
     *
     * @param rows    the new ID by the key of the row in the review
     * @param records the new {@link TableInputElement#RECORD_KEY name of the record} in a table by the current one
     */
    record RowNames(@Nonnull Map<String, String> rows, @Nonnull Map<String, String> records) {
        /** A key of the review, in which every second part is a row. */
        @Nonnull
        String key(@Nonnull String key) {
            var parts = key.split("/", -1);
            var renamed = new StringBuilder(parts[0]);
            for (int index = 1, end = parts[0].length(); index < parts.length; index++) {
                end += 1 + parts[index].length();
                renamed.append('/').append(index % 2 == 1 && rows.get(key.substring(0, end)) instanceof String id ? DataReviewForm.rowKeyPart(id) : parts[index]);
            }
            return renamed.toString();
        }

        @Nonnull
        <T> Map<String, T> keys(@Nonnull Map<String, T> entries) {
            var renamed = new LinkedHashMap<String, T>();
            entries.forEach((key, entry) -> renamed.put(key(key), entry));
            return renamed;
        }

        /** The values of a form or a row. */
        @Nonnull
        EffectiveElementValues values(@Nonnull String keyPrefix, @Nonnull Map<String, Object> values) {
            var renamed = new EffectiveElementValues();
            values.forEach((id, value) -> renamed.put(id, value(keyPrefix + id, value)));
            return renamed;
        }

        /** The value of the input with this key. */
        @Nullable
        Object value(@Nonnull String key, @Nullable Object value) {
            if (DataReviewForm.hasRows(value)) {
                return DataReviewForm.rows(value).stream().map(row -> {
                    var rowKey = key + "/" + DataReviewForm.rowKeyPart(row.getId());
                    return new EffectiveReplicatingContainerLayoutElementValue().setId(rows.getOrDefault(rowKey, row.getId()))
                            .setValues(row.getValues() == null ? null : values(rowKey + "/", row.getValues()));
                }).toList();
            }
            return !(value instanceof List<?> items) ? value : items.stream().map(item -> {
                if (!(DataReviewPart.entries(item).get(TableInputElement.RECORD_KEY) instanceof String name) || !records.containsKey(name)) {
                    return item;
                }
                var row = new LinkedHashMap<Object, Object>(DataReviewPart.entries(item));
                row.put(TableInputElement.RECORD_KEY, records.get(name));
                return row;
            }).toList();
        }
    }

    /**
     * Process data with changes.
     *
     * @param orders the record at each place of the changed arrays
     * @param counts how many records these arrays had before
     */
    record Work(@Nonnull Map<String, Object> data, @Nonnull Map<List<Object>, List<Object>> orders, @Nonnull Map<List<Object>, Integer> counts) {
        /** Where a value is in the data, or {@code null} if its record was removed. */
        @Nullable
        List<Object> place(@Nonnull List<Object> path) {
            var place = new ArrayList<Object>();
            for (var index = 0; index < path.size(); index++) {
                var order = orders.get(path.subList(0, index));
                var step = order == null ? path.get(index) : (Object) order.indexOf(path.get(index));
                if (Integer.valueOf(-1).equals(step)) {
                    return null;
                }
                place.add(step);
            }
            return place;
        }

        /** {@code null} without such a value. */
        @Nullable
        Object valueAt(@Nonnull List<Object> path) {
            return place(path) instanceof List<Object> place ? DataReviewScope.valueAt(data, place) : null;
        }

        /** Whether there is a value at this path, which can be {@code null}. */
        boolean contains(@Nonnull List<Object> path) {
            return place(path) instanceof List<Object> place && switch (DataReviewScope.valueAt(data, place.subList(0, place.size() - 1))) {
                case Map<?, ?> values -> values.containsKey(place.getLast().toString());
                case List<?> items -> place.getLast() instanceof Integer index && index < items.size();
                case null, default -> false;
            };
        }

        /** The first path that contains a value, with a record for each {@link DataReviewScope#ALL_RECORDS}. */
        @Nullable
        List<Object> find(@Nonnull List<Object> path) {
            return expand(this, path, orders).stream().filter(this::contains).findFirst().orElse(null);
        }

        /** The record at each place of an array. */
        @Nonnull
        List<Object> records(@Nonnull List<Object> array) {
            if (orders.containsKey(array)) {
                return orders.get(array);
            }
            var found = array.contains(DataReviewScope.ALL_RECORDS) ? find(array) : array;
            return found != null && valueAt(found) instanceof List<?> items
                    ? IntStream.range(0, items.size()).<Object>mapToObj(index -> index).toList() : List.of();
        }

        /** The record that a data key with an index means, for example {@code people[2].name}. It can be a new one. */
        @Nonnull
        Object recordAt(@Nonnull List<Object> array, int index) {
            var records = records(array);
            if (index < records.size()) {
                return records.get(index);
            }
            // An earlier new record can have moved to another place.
            var added = "+" + index;
            while (records.contains(added)) {
                added = "+" + added;
            }
            return added;
        }

        /** Whether the array had the record before the changes of its records, even if they removed it. */
        boolean isStored(@Nonnull List<Object> array, @Nonnull Object record) {
            return record instanceof Integer index && index < (counts.containsKey(array) ? counts.get(array) : records(array).size());
        }

        /** The arrays around this path to which somebody added the record that contains it. */
        @Nonnull
        Stream<List<Object>> arraysWithNewRecord(@Nonnull List<Object> path) {
            return around(path).filter(array -> orders.containsKey(array) && !isStored(array, path.get(array.size())));
        }

        /** Whether the other data differ in what a path of {@link DataReviewScope#shownPaths} means. */
        boolean differsFrom(@Nonnull Work other, @Nonnull List<Object> path) {
            var isRecord = path.getLast().equals(DataReviewScope.RECORDS);
            var target = isRecord ? path.subList(0, path.size() - 1) : path;
            var before = valueAt(target);
            var after = other.valueAt(target);
            return (place(target) == null) != (other.place(target) == null)
                    || (isRecord && before instanceof List && after instanceof List ? DataReviewForm.hasOtherOrder(records(target), other.records(target)) : !isSame(before, after));
        }

        /** Only these values, which the output of the review contains. */
        @Nonnull
        Map<String, Object> select(@Nonnull Collected collected) {
            Object selected = new LinkedHashMap<String, Object>();
            for (var array : collected.arrays()) {
                if (place(array) instanceof List<Object> place && DataReviewScope.valueAt(data, place) instanceof List<?> items) {
                    selected = with(selected, place, items.stream().map(item -> item instanceof Map<?, ?> ? Map.of() : item).toList());
                }
            }
            for (var destination : collected.destinations()) {
                if (contains(destination)) {
                    selected = with(selected, Objects.requireNonNull(place(destination)), valueAt(destination));
                }
            }
            return asMap(selected);
        }
    }

    /**
     * Finds what a turn changes, and adds the earlier changes that still apply.
     *
     * @param earlier    the changes of the earlier turns, with which this one started
     * @param isDecision whether the changes are saved now. Until then, computed values and rows keep following their source.
     * @throws ResponseException with the labels of the fields whose edits contradict each other
     */
    @Nonnull
    static Collected collect(@Nonnull Map<String, Object> processData, @Nonnull DataReviewChanges earlier, @Nonnull List<Form> forms, boolean isDecision) throws ResponseException {
        var collector = new Collector(processData, earlier, isDecision);
        for (var form : forms) {
            collector.addInputs(collector.all, form.internal(), new Levels(Level.of(form.edited()), Level.of(form.unedited()), Level.of(form.original())),
                    DataReviewScope.of(collector.start(form.internal())), "", form.internal() ? INTERNAL_LABEL_PREFIX : "", false);
        }
        return collector.collect(forms.stream().anyMatch(Form::internal));
    }

    /** The process data with the changes. The given data stay as they are. */
    @Nonnull
    Work apply(@Nonnull Map<String, Object> processData, boolean withInternal) {
        var applied = new LinkedHashMap<List<Object>, Change>();
        // The internal changes come last. They contain what the others do to the same array.
        changes.stream().filter(change -> withInternal || !change.internal()).forEach(change -> applied.put(List.of(change.path(), change.records() == null), change));
        Object data = processData;
        var orders = new HashMap<List<Object>, List<Object>>();
        var counts = new HashMap<List<Object>, Integer>();
        // Outer records and values contain what other fields change inside them. The records of a new array refer to its value.
        for (var change : applied.values().stream().sorted(Comparator.<Change>comparingInt(change -> change.path().size()).thenComparing(change -> change.records() != null)).toList()) {
            var place = new Work(asMap(data), orders, counts).place(change.path());
            if (place == null) {
                continue;
            }
            if (change.records() == null) {
                data = with(data, place, change.value());
                continue;
            }
            var stored = DataReviewScope.valueAt(data, place) instanceof List<?> items ? items : List.of();
            data = with(data, place, change.records().stream()
                    .<Object>map(record -> record instanceof Integer index && index < stored.size() ? stored.get(index) : Map.of()).collect(Collectors.toCollection(ArrayList::new)));
            orders.put(change.path(), change.records());
            counts.put(change.path(), stored.size());
        }
        return new Work(asMap(data), orders, counts);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(@Nonnull Object data) {
        return (Map<String, Object>) data;
    }

    /**
     * A copy with the value at this place. Missing containers and records are added.
     *
     * @throws IllegalStateException if the place is not in a record of an array, because the array would get lost
     */
    @Nullable
    private static Object with(@Nullable Object container, @Nonnull List<Object> place, @Nullable Object value) {
        if (place.isEmpty()) {
            return value;
        }
        var step = place.getFirst();
        var inner = place.subList(1, place.size());
        if (step instanceof Integer index && !(container instanceof Map)) {
            var items = container instanceof List<?> list ? new ArrayList<Object>(list) : new ArrayList<>();
            while (items.size() <= index) {
                items.add(new LinkedHashMap<>());
            }
            items.set(index, with(items.get(index), inner, value));
            return items;
        }
        if (container instanceof List) {
            throw new IllegalStateException("An array has no entry \"" + step + "\".");
        }
        var values = container instanceof Map<?, ?> map ? new LinkedHashMap<Object, Object>(map) : new LinkedHashMap<>();
        values.put(step.toString(), with(values.get(step.toString()), inner, value));
        return values;
    }

    private static boolean isSame(@Nullable Object first, @Nullable Object second) {
        return Objects.equals(ComparableElementValue.of(first), ComparableElementValue.of(second));
    }

    private static boolean isInside(@Nonnull List<Object> path, @Nonnull List<Object> outer) {
        return path.size() >= outer.size() && path.subList(0, outer.size()).equals(outer);
    }

    @Nonnull
    static List<Object> append(@Nonnull List<Object> path, @Nonnull Object step) {
        return Stream.concat(path.stream(), Stream.of(step)).toList();
    }

    /** All paths around a path, from the outside in. */
    @Nonnull
    private static Stream<List<Object>> around(@Nonnull List<Object> path) {
        return IntStream.range(1, path.size()).mapToObj(size -> path.subList(0, size));
    }

    @Nonnull
    private static ResponseException contradiction(@Nonnull Stream<String> labels) {
        var fields = labels.distinct().map(StringUtils::quote).collect(Collectors.joining(", "));
        return ResponseException.badRequest("Die Angaben in " + fields
                + " lassen sich nicht zusammen speichern, weil mehrere Felder dieselben Daten unterschiedlich ändern oder ein Datensatz danach zu anderen Angaben gehören würde. "
                + (fields.contains(INTERNAL_LABEL_PREFIX) ? "Interne Zusatzinformationen können Angaben, die auch die geprüften Daten zeigen, nicht abweichend ändern. " : "")
                + "Es wurde nichts gespeichert. Nehmen Sie eine der Änderungen zurück, oder geben Sie überall dasselbe an, und wiederholen Sie die Aktion.");
    }

    /** The inputs and values on one level of a form, which is the form itself or a row of a list. */
    private record Level(@Nonnull List<BaseFormElement> inputs, @Nonnull Map<String, Object> values, @Nonnull ComputedElementStates states) {
        @Nonnull
        private static Level of(@Nonnull View view) {
            return new Level(view.inputs().getChildren(), view.derived().getEffectiveValues(), view.derived().getElementStates());
        }

        @Nonnull
        private Level row(@Nonnull ReplicatingContainerLayoutElement list, @Nullable String rowId) {
            var state = states.get(list.getId());
            var rowStates = Stream.ofNullable(state == null ? null : state.getSubStates()).flatMap(List::stream)
                    .filter(row -> Objects.equals(row.getId(), rowId)).map(ComputedElementSubState::getStates).findFirst();
            return new Level(list.getRowChildren(rowId), DataReviewForm.rowValues(values.get(list.getId()), rowId), rowStates.orElseGet(ComputedElementStates::new));
        }

        /** The same input, unless a dynamic structure gave its ID to other data. */
        @Nullable
        private BaseInputElement<?> find(@Nonnull BaseInputElement<?> input) {
            return inputs.stream()
                    .filter(other -> other.getId().equals(input.getId()) && values.containsKey(other.getId()) && DataReviewForm.dataKey(other).equals(DataReviewForm.dataKey(input)))
                    .map(other -> (BaseInputElement<?>) other).findFirst().orElse(null);
        }
    }

    /**
     * The same level of a {@link Form}.
     *
     * @param unedited {@code null} if the level did not exist when the turn started
     * @param original {@code null} if the level does not exist without the earlier changes
     */
    private record Levels(@Nonnull Level edited, @Nullable Level unedited, @Nullable Level original) {
        @Nonnull
        private Levels row(@Nonnull ReplicatingContainerLayoutElement list, @Nullable String rowId) {
            return new Levels(edited.row(list, rowId), row(unedited, list, rowId), row(original, list, rowId));
        }

        @Nullable
        private static Level row(@Nullable Level level, @Nonnull ReplicatingContainerLayoutElement list, @Nullable String rowId) {
            return level != null && level.find(list) instanceof ReplicatingContainerLayoutElement known && DataReviewForm.rowIds(level.values().get(known.getId())).contains(rowId)
                    ? level.row(known, rowId) : null;
        }
    }

    /**
     * What an input shows for one value.
     *
     * @param arrays     see {@link DataReviewScope#arraysIn}
     * @param shown      what the input shows without an edit
     * @param isStored   whether the data contained the value when the turn started
     * @param isComputed whether nobody entered the value
     * @param isDerived  whether the form computes the value again in the next turn
     * @param indexInput see {@link Collector#addIndexInput}
     */
    private record Cell(@Nonnull List<Object> path, @Nonnull List<Integer> arrays, @Nonnull String label, @Nullable Object value, @Nullable Object shown,
                        boolean isStored, boolean isChanged, boolean isComputed, boolean isDerived, boolean internal, @Nullable List<Object> indexInput) {
    }

    /**
     * The rows that a list or table shows of an array.
     *
     * @param arrays   see {@link DataReviewScope.Array}
     * @param start    the records when the turn started
     * @param isScalar whether the records are single values
     * @param indexInput see {@link Collector#addIndexInput}
     */
    private record Rows(@Nonnull List<Object> array, @Nonnull List<Integer> arrays, @Nonnull String label, @Nonnull List<Object> records, @Nonnull List<Object> start,
                        boolean isScalar, boolean isComputed, boolean internal, @Nullable List<Object> indexInput) {
        private boolean isChanged() {
            return !records.equals(start);
        }

        @Nonnull
        private List<Object> newRecords() {
            return records.stream().filter(record -> !start.contains(record)).toList();
        }
    }

    /** The records in different arrays that one row shows together. */
    private record Link(@Nonnull String label, @Nonnull List<List<Object>> records, boolean internal) {
    }

    /**
     * A list or table with computed rows. It is saved as a whole or not at all.
     *
     * @param isOriginal whether no edit changed the rows, not even in an earlier turn
     * @param isDerived  whether nobody can edit the rows
     * @param shown      the values in the records that it shows, as paths with {@link DataReviewScope#ALL_RECORDS}
     * @param content    what the rows contain
     */
    private record ComputedRows(@Nonnull List<Rows> arrays, boolean isOriginal, boolean isDerived, @Nonnull List<List<Object>> shown, @Nonnull Part content) {
    }

    private record Part(@Nonnull List<Cell> cells, @Nonnull List<Rows> rows, @Nonnull List<Link> links) {
        private Part() {
            this(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        }

        @Nonnull
        private Part reviewed() {
            return new Part(cells.stream().filter(cell -> !cell.internal()).toList(), rows.stream().filter(row -> !row.internal()).toList(),
                    links.stream().filter(link -> !link.internal()).toList());
        }
    }

    private static final class Collector {
        private final Map<String, Object> processData;
        private final DataReviewChanges earlier;
        private final boolean isDecision;
        /** The data with which the turn started, for the reviewed data without the internal information. */
        private final Work reviewedStart;
        private final Work start;
        private final Part all = new Part();
        private final List<ComputedRows> computedRows = new ArrayList<>();
        /** What the reviewed computed lists and tables show that are not saved. Nobody entered it, but it must not change unnoticed. */
        private final Part unsaved = new Part();
        /** The reviewed computed rows that the decision saves, as long as they still follow their source. */
        private final List<Rows> pending = new ArrayList<>();
        /** What the inputs with an index in their data key show now, see {@link #addIndexInput}. The internal information is separate. */
        private final Map<Boolean, Map<List<Object>, List<Object>>> indexInputs = Map.of(false, new HashMap<>(), true, new HashMap<>());
        /** The records that the rows of lists show if they were added, by the key of the row in the review. The internal information is separate. */
        private final Map<Boolean, Map<String, List<List<Object>>>> addedRows = Map.of(false, new HashMap<>(), true, new HashMap<>());
        /** The records that the rows of tables name. */
        private final Set<List<Object>> namedRecords = new HashSet<>();
        private final Set<String> skipped = new LinkedHashSet<>();

        private Collector(@Nonnull Map<String, Object> processData, @Nonnull DataReviewChanges earlier, boolean isDecision) {
            this.processData = processData;
            this.earlier = earlier;
            this.isDecision = isDecision;
            this.reviewedStart = earlier.apply(processData, false);
            this.start = earlier.apply(processData, true);
        }

        @Nonnull
        private Work start(boolean internal) {
            return internal ? start : reviewedStart;
        }

        private void addInputs(@Nonnull Part part, boolean internal, @Nonnull Levels levels, @Nonnull DataReviewScope scope, @Nonnull String keyPrefix, @Nonnull String labelPrefix,
                               boolean isInComputedRows) throws ResponseException {
            var level = levels.edited();
            for (var element : level.inputs()) {
                if (!(element instanceof BaseInputElement<?> input) || !level.values().containsKey(input.getId())) {
                    continue;
                }
                var uneditedInput = levels.unedited() == null ? null : levels.unedited().find(input);
                var originalInput = levels.original() == null ? null : levels.original().find(input);
                var value = level.values().get(input.getId());
                var uneditedValue = uneditedInput == null ? null : levels.unedited().values().get(input.getId());
                var field = new Field(keyPrefix + input.getId(), input, uneditedInput, value, uneditedValue, originalInput != null && isSame(value, levels.original().values().get(input.getId())),
                        labelPrefix + DataReviewForm.label(input), internal, isInComputedRows || isDerived(level, input), isInComputedRows);
                if (input instanceof ReplicatingContainerLayoutElement list) {
                    addList(part, field, list, levels, scope);
                } else if (StringUtils.isNullOrEmpty(input.getDestinationKey())) {
                    continue;
                } else if (input instanceof TableInputElement table) {
                    addTable(part, field, table, scope);
                } else {
                    addCell(part, field, input.getDestinationKey(), scope);
                }
            }
        }

        /**
         * @param key        the key in the review
         * @param isOriginal whether the input shows the same without the changes of this turn and the earlier ones
         * @param isDerived  whether nobody entered the value
         */
        private record Field(@Nonnull String key, @Nonnull BaseInputElement<?> input, @Nullable BaseInputElement<?> uneditedInput, @Nullable Object value, @Nullable Object uneditedValue,
                             boolean isOriginal, @Nonnull String label, boolean internal, boolean isDerived, boolean isInComputedRows) {
            private boolean isUnedited() {
                return uneditedInput != null && isSame(value, uneditedValue);
            }
        }

        private static boolean isDerived(@Nonnull Level level, @Nonnull BaseInputElement<?> input) {
            var state = level.states().get(input.getId());
            return state != null && state.getValueSource() != null && state.getValueSource() != EffectiveValueSource.Authored;
        }

        /**
         * Remembers what an input with an index in its data key shows. After its record moved, it shows another one, but its changes
         * still belong to the first one. The same applies to the arrays around it, to which it can add the record.
         *
         * @param path      what it shows, which is the value or the array
         * @param indexPath see {@link DataReviewScope#locateByIndex}
         * @return the name of the input for {@link Change#inputs}, or {@code null} without an index
         */
        @Nullable
        private List<Object> addIndexInput(boolean internal, @Nonnull BaseInputElement<?> input, @Nonnull List<Object> path, @Nullable List<Object> indexPath) {
            if (indexPath == null) {
                return null;
            }
            var shown = IntStream.range(0, path.size()).mapToObj(index -> indexPath.get(index).equals(DataReviewScope.ALL_RECORDS) ? DataReviewScope.ALL_RECORDS : path.get(index)).toList();
            IntStream.rangeClosed(1, path.size()).forEach(size -> indexInputs.get(internal).put(append(indexPath.subList(0, size), input.getId()), shown.subList(0, size)));
            return append(indexPath, input.getId());
        }

        private void addCell(@Nonnull Part part, @Nonnull Field field, @Nonnull String dataKey, @Nonnull DataReviewScope scope) throws ResponseException {
            var start = start(field.internal());
            var path = scope.locate(dataKey);
            var arrays = scope.arraysIn(dataKey);
            var stored = start.find(path) instanceof List<Object> found ? start.valueAt(found) : null;
            var shown = stored == null ? null : DataReviewState.toJsonValue(field.input().formatValue(stored));
            var value = DataReviewState.toJsonValue(field.value());
            // A default fills a value that is not stored. Nobody entered it, but somebody can clear it.
            var isCleared = stored == null && value == null && !field.isDerived() && field.uneditedInput() != null && !field.isUnedited();
            var isComputed = field.isDerived() || stored == null && field.isUnedited();
            var isChanged = isCleared || (field.isDerived() && stored == null ? value != null : !isSame(value, shown) && (isComputed || !field.isUnedited()));
            if (isOfSameKind(start, path, arrays, scope)) {
                part.cells().add(new Cell(path, arrays, field.label(), withHiddenEntries(stored, shown, value), shown, stored != null, isChanged, isComputed, field.isDerived(), field.internal(),
                        addIndexInput(field.internal(), field.input(), path, scope.locateByIndex(dataKey))));
            } else if (isChanged && !isComputed) {
                throw incompleteField(field);
            }
        }

        /** Keeps the entries of an object that the input does not know. */
        @Nullable
        private static Object withHiddenEntries(@Nullable Object stored, @Nullable Object shown, @Nullable Object value) {
            if (!(stored instanceof Map<?, ?> entries) || shown != null && !(shown instanceof Map) || value != null && !(value instanceof Map)) {
                return value;
            }
            var result = new LinkedHashMap<Object, Object>(entries);
            result.keySet().removeAll(DataReviewPart.entries(shown).keySet());
            if (value == null && result.isEmpty()) {
                return null;
            }
            result.putAll(DataReviewPart.entries(value));
            return result;
        }

        private void addList(@Nonnull Part part, @Nonnull Field field, @Nonnull ReplicatingContainerLayoutElement list, @Nonnull Levels levels,
                             @Nonnull DataReviewScope scope) throws ResponseException {
            var start = start(field.internal());
            var hasOwnArray = StringUtils.isNotNullOrEmpty(list.getDestinationKey());
            var before = field.uneditedInput() instanceof ReplicatingContainerLayoutElement uneditedList ? uneditedList : null;
            // The fields in the rows can address other arrays than before. Without rows, only the definition of these fields is known.
            var knownLists = before == null ? List.of(list) : DataReviewForm.rows(field.value()).isEmpty() ? List.of(before) : List.of(list, before);
            var arrays = new LinkedHashMap<List<Object>, DataReviewScope.Array>();
            var shownByIndex = new LinkedHashMap<List<Object>, List<Object>>();
            for (var known : knownLists) {
                scope.arrays(known).forEach((array, definition) -> arrays.merge(array, definition, DataReviewScope.Array::merge));
                collectShown(field.internal(), known.writableChildren(), scope.row(known, null, null, 0), shownByIndex);
            }
            var shown = shownByIndex.keySet().stream().map(Collector::forAllRows).toList();
            var shownCount = scope.arrays(knownLists.getFirst()).keySet().stream().mapToInt(array -> start.records(array).size()).max().orElse(0);
            if (!canBeSaved(field, arrays, scope)) {
                return;
            }
            var isComputed = field.isDerived() || field.isUnedited() && arrays.keySet().stream().allMatch(array -> start.records(array).isEmpty());
            var content = isComputed && !field.isInComputedRows() ? new Part() : part;

            var rows = new ArrayList<Row>();
            for (var row : DataReviewForm.rows(field.value())) {
                // Computed rows are new ones, and their IDs depend on their contents.
                var rowScope = scope.row(list, before, isComputed ? null : row.getId(), rows.size());
                var firstCell = content.cells().size();
                var firstRows = content.rows().size();
                var rowKey = DataReviewForm.rowKey(field.key(), row.getId(), rows.size());
                if (!isComputed && rowScope.isAddedRow()) {
                    addedRows.get(field.internal()).put(rowKey.substring(0, rowKey.length() - 1), arrays.keySet().stream().map(array -> append(array, rowScope.record(array))).toList());
                }
                addInputs(content, field.internal(), levels.row(list, row.getId()), rowScope, rowKey, field.label() + " › ", isComputed);
                rows.add(new Row(rowScope, List.copyOf(content.cells().subList(firstCell, content.cells().size())), List.copyOf(content.rows().subList(firstRows, content.rows().size()))));
            }

            Predicate<Row> isEmptyNewRow = row -> row.scope().isNewRow() && row.changes().findAny().isEmpty();
            var listRows = new ArrayList<Rows>();
            arrays.forEach((array, definition) -> {
                var stored = start.records(array);
                var records = rows.stream().map(row -> row.scope().record(array)).collect(Collectors.toCollection(ArrayList::new));
                // The fields in the rows can belong to arrays of different lengths. A row without a value does not extend the shorter one.
                while (!hasOwnArray && !records.isEmpty() && !stored.contains(records.getLast())) {
                    var row = rows.get(records.size() - 1);
                    var record = append(array, records.getLast());
                    if (row.changes().anyMatch(change -> isInside(change, record)) || !definition.isScalar() && isEmptyNewRow.test(row)) {
                        break;
                    }
                    records.removeLast();
                }
                // Nobody removed the records that the list no longer shows because its fields address other arrays.
                stored.stream().skip(shownCount).filter(record -> !records.contains(record)).forEach(records::add);
                var indexPath = hasOwnArray ? scope.locateByIndex(list.getDestinationKey()) : shownByIndex.entrySet().stream()
                        .filter(entry -> entry.getValue() != null && isInside(entry.getKey(), array)).map(entry -> entry.getValue().subList(0, array.size())).findFirst().orElse(null);
                listRows.add(new Rows(array, definition.arrays(), field.label(), records, stored, definition.isScalar(), isComputed, field.internal(),
                        addIndexInput(field.internal(), list, array, indexPath)));
            });
            addRows(part, field, listRows, isComputed, shown, content);
            if (!isComputed && arrays.size() > 1) {
                rows.forEach(row -> part.links().add(new Link(field.label(), arrays.keySet().stream().map(array -> append(array, row.scope().record(array))).toList(), field.internal())));
            }
        }

        /** @param rows the lists and tables in the row */
        private record Row(@Nonnull DataReviewScope scope, @Nonnull List<Cell> cells, @Nonnull List<Rows> rows) {
            /** The paths that the inputs in the row change. */
            @Nonnull
            private Stream<List<Object>> changes() {
                return Stream.concat(cells.stream().filter(Cell::isChanged).map(Cell::path), rows.stream().filter(Rows::isChanged).map(Rows::array));
            }
        }

        private void addRows(@Nonnull Part part, @Nonnull Field field, @Nonnull List<Rows> rows, boolean isComputed, @Nonnull List<List<Object>> shown, @Nonnull Part content) {
            if (isComputed && !field.isInComputedRows()) {
                computedRows.add(new ComputedRows(rows, field.isOriginal(), field.isDerived(), shown, content));
            } else {
                part.rows().addAll(rows);
            }
        }

        /** The steps for the records name the row that {@link #collectShown} took the path from. */
        @Nonnull
        private static List<Object> forAllRows(@Nonnull List<Object> path) {
            return path.stream().map(step -> "#0".equals(step) ? DataReviewScope.ALL_RECORDS : step).toList();
        }

        /** @param shown receives the paths with their {@link DataReviewScope#locateByIndex index paths} */
        private void collectShown(boolean internal, @Nonnull List<BaseFormElement> children, @Nonnull DataReviewScope scope, @Nonnull Map<List<Object>, List<Object>> shown) {
            for (var child : children) {
                if (child instanceof ReplicatingContainerLayoutElement list) {
                    collectShown(internal, list.writableChildren(), scope.row(list, null, null, 0), shown);
                } else if (child instanceof BaseInputElement<?> input && StringUtils.isNotNullOrEmpty(input.getDestinationKey())) {
                    var path = scope.locate(input.getDestinationKey());
                    var indexPath = scope.locateByIndex(input.getDestinationKey());
                    var columns = input instanceof TableInputElement table ? columnPaths(table, path, indexPath) : Collections.singletonMap(path, indexPath);
                    columns.forEach((shownPath, shownIndexPath) -> addIndexInput(internal, input, shownPath, shownIndexPath));
                    shown.putAll(columns);
                }
            }
        }

        /** What the columns of a table show, with the {@link DataReviewScope#locateByIndex index paths}. */
        @Nonnull
        private static Map<List<Object>, List<Object>> columnPaths(@Nonnull TableInputElement table, @Nonnull List<Object> array, @Nullable List<Object> indexPath) {
            var paths = new LinkedHashMap<List<Object>, List<Object>>();
            DataReviewScope.columns(table).forEach(column -> paths.put(append(append(array, DataReviewScope.ALL_RECORDS), column),
                    indexPath == null ? null : append(append(indexPath, DataReviewScope.ALL_RECORDS), column)));
            return paths;
        }

        /**
         * Whether the rows of a list or table belong to records.
         *
         * shortcut: a field for the records in all records of an array, or for data of another kind, does not show what an edit would replace, so the
         * edit stops, see also {@link #isOfSameKind}. The configuration check can reject such a field once somebody builds one.
         *
         * @throws ResponseException if somebody edited rows that do not
         */
        private boolean canBeSaved(@Nonnull Field field, @Nonnull Map<List<Object>, DataReviewScope.Array> arrays, @Nonnull DataReviewScope scope) throws ResponseException {
            var start = start(field.internal());
            if (arrays.keySet().stream().noneMatch(array -> array.contains(DataReviewScope.ALL_RECORDS) || !isOfSameKind(start, array, arrays.get(array).arrays(), scope) || switch (start.valueAt(array)) {
                case null -> false;
                // A table does not show a single value, while a list has an empty row for it.
                case List<?> items -> field.input() instanceof TableInputElement && !items.stream().allMatch(Map.class::isInstance);
                default -> true;
            })) {
                return true;
            }
            if (field.isDerived() || field.isUnedited()) {
                return false;
            }
            throw incompleteField(field);
        }

        @Nonnull
        private static ResponseException incompleteField(@Nonnull Field field) {
            return ResponseException.badRequest("Änderungen an " + StringUtils.quote(field.label()) + " lassen sich nicht speichern, weil das Feld die gespeicherten Daten nicht vollständig zeigt. "
                    + "Es wurde nichts gespeichert. Nehmen Sie die Änderungen an diesem Feld zurück.");
        }

        /** Whether the data have no object where the data key expects an array, and the other way around. A value for {@code people.name} would replace an array of people. */
        private static boolean isOfSameKind(@Nonnull Work start, @Nonnull List<Object> path, @Nonnull List<Integer> arrays, @Nonnull DataReviewScope scope) {
            return IntStream.range(scope.path().size(), path.size())
                    .noneMatch(step -> (arrays.contains(step) ? Map.class : List.class).isInstance(start.valueAt(path.subList(0, step))));
        }

        private void addTable(@Nonnull Part part, @Nonnull Field field, @Nonnull TableInputElement table, @Nonnull DataReviewScope scope) throws ResponseException {
            var start = start(field.internal());
            var array = scope.locate(table.getDestinationKey());
            var arrays = scope.arraysIn(table.getDestinationKey());
            if (!canBeSaved(field, Map.of(array, new DataReviewScope.Array(false, arrays)), scope)) {
                part.cells().add(new Cell(array, List.of(), field.label(), null, null, true, false, false, false, field.internal(), null));
                return;
            }
            var indexPath = scope.locateByIndex(table.getDestinationKey());
            var columns = columnPaths(table, array, indexPath);
            // Also without a row.
            columns.forEach((columnPath, columnIndexPath) -> addIndexInput(field.internal(), table, columnPath, columnIndexPath));
            var stored = start.records(array);
            var isComputed = field.isDerived() || field.isUnedited() && stored.isEmpty();
            var content = isComputed && !field.isInComputedRows() ? new Part() : part;
            var records = new ArrayList<Object>();
            for (var row : field.value() instanceof List<?> rows ? rows : List.of()) {
                var values = (Map<?, ?>) row;
                var key = values.get(TableInputElement.RECORD_KEY);
                var record = !isComputed && DataReviewScope.isRecordOf(array, key) ? DataReviewScope.record(key) : "#" + records.size();
                records.add(record);
                if (!isComputed) {
                    namedRecords.add(append(array, record));
                }
                columns.forEach((columnPath, columnIndexPath) -> {
                    var column = columnPath.getLast().toString();
                    var value = DataReviewState.toJsonValue(values.get(column));
                    var path = append(append(array, record), column);
                    var shown = DataReviewScope.cellValue(start.valueAt(path));
                    content.cells().add(new Cell(path, List.of(), field.label(), value, shown, start.valueAt(path) != null, !isSame(value, shown), isComputed, field.isDerived(), field.internal(),
                            addIndexInput(field.internal(), table, columnPath, columnIndexPath)));
                });
            }
            addRows(part, field, List.of(new Rows(array, arrays, field.label(), records, stored, false, isComputed, field.internal(), addIndexInput(field.internal(), table, array, indexPath))), isComputed,
                    List.copyOf(columns.keySet()), content);
        }

        @Nonnull
        private Collected collect(boolean hasInternal) throws ResponseException {
            var shown = new Shown(false);
            var shownInternally = new Shown(true);
            // Participants do not see the internal information, so they cannot drop a change in it either.
            var earlierChanges = earlier.changes().stream()
                    .collect(Collectors.partitioningBy(change -> change.internal() ? !hasInternal || shownInternally.contains(change) : shown.contains(change)));
            var kept = earlierChanges.get(true);
            addComputedRows(kept);
            addFurtherRecords();
            // The reviewed fields name the new records, so that the internal information does not change these names.
            all.rows().sort(Comparator.comparing(Rows::internal));
            var reviewed = all.reviewed();
            var reviewedPlan = new Plan(reviewedStart, reviewed, unsaved, isDecision);
            var plan = hasInternal ? new Plan(start, all, unsaved, isDecision) : reviewedPlan;
            var changes = reviewedPlan.changes(false);
            var known = changes.stream().map(Change::effect).collect(Collectors.toSet());
            var internalChanges = plan.changes(true).stream().filter(change -> !known.contains(change.effect())).toList();
            var composed = new ArrayList<>(compose(kept.stream().filter(change -> !change.internal()), changes, List.of()));
            var reviewedWork = new DataReviewChanges(composed).apply(processData, false);
            composed.addAll(composeInternal(kept, earlierChanges.get(false), internalChanges, changes, reviewedWork));
            var work = new DataReviewChanges(composed).apply(processData, true);
            if (hasInternal) {
                requireSameReviewedData(plan, reviewed, reviewedWork, work);
            }
            // A later new record can get the ID of a removed one, but not its values.
            composed.removeIf(change -> (change.internal() ? work : reviewedWork).place(change.path()) == null);
            return new Collected(new DataReviewChanges(isDecision ? withoutAddedNulls(composed) : composed), new DataReviewChanges(kept),
                    Stream.concat(reviewed.cells().stream(), unsaved.cells().stream()).flatMap(cell -> plan.expand(cell.path()).stream()).distinct().toList(),
                    Stream.concat(reviewed.rows().stream(), unsaved.rows().stream())
                            .map(rows -> plan.canonical(rows.array())).distinct().sorted(Comparator.comparing(List::size)).toList(), plan.recordIds(), rowNames(plan, false), rowNames(plan, true), skipped);
        }

        /**
         * Adds the changes of this turn to earlier ones.
         *
         * @param others further changes that replace earlier ones
         */
        @Nonnull
        private static List<Change> compose(@Nonnull Stream<Change> earlier, @Nonnull List<Change> changes, @Nonnull List<Change> others) {
            var arrays = Stream.concat(changes.stream(), others.stream()).filter(change -> change.records() != null).map(Change::path).collect(Collectors.toSet());
            var values = Stream.concat(changes.stream(), others.stream()).filter(change -> change.records() == null).map(Change::path).collect(Collectors.toSet());
            // The records of an array can change after a field replaced its value, but not the other way around.
            return Stream.concat(earlier.filter(change -> !(change.records() != null && arrays.contains(change.path()))
                    && Stream.concat(Stream.of(change.path()), around(change.path())).noneMatch(values::contains)), changes.stream()).toList();
        }

        /**
         * Adds the internal changes of this turn to earlier ones. They build on the reviewed data, so they must not bring back what these
         * lost with an input that the form no longer shows.
         *
         * @param dropped the earlier changes without an input
         * @throws ResponseException if somebody edited a record that is gone with such a change
         */
        @Nonnull
        private List<Change> composeInternal(@Nonnull List<Change> kept, @Nonnull List<Change> dropped, @Nonnull List<Change> internalChanges, @Nonnull List<Change> changes,
                                             @Nonnull Work reviewedWork) throws ResponseException {
            var lostRecords = new HashMap<List<Object>, List<Object>>();
            dropped.stream().filter(change -> !change.internal() && change.records() != null).forEach(change -> lostRecords.put(change.path(), change.records()));
            Predicate<List<Object>> isInLostRecord = path -> around(path).anyMatch(array -> lostRecords.containsKey(array)
                    && !(path.get(array.size()) instanceof Integer) && lostRecords.get(array).contains(path.get(array.size())));
            for (var cell : all.cells()) {
                if (cell.internal() && cell.isChanged() && !cell.isComputed() && isInLostRecord.test(cell.path())) {
                    throw contradiction(Stream.of(cell.label()));
                }
            }
            return compose(kept.stream().filter(Change::internal), internalChanges, changes).stream().filter(change -> !isInLostRecord.test(change.path())).map(change -> {
                if (change.records() == null || !lostRecords.containsKey(change.path())) {
                    return change;
                }
                // The records of an internal change also contain what the reviewed change did to them.
                var before = lostRecords.get(change.path());
                var records = new ArrayList<>(reviewedWork.records(change.path()));
                records.removeIf(record -> before.contains(record) && !change.records().contains(record));
                change.records().stream().filter(record -> !before.contains(record)).forEach(records::add);
                return new Change(change.path(), null, records, true, change.inputs());
            }).toList();
        }

        @Nonnull
        private RowNames rowNames(@Nonnull Plan plan, boolean internal) {
            var rows = new HashMap<String, String>();
            addedRows.get(internal).forEach((key, records) -> records.stream().map(plan::canonical)
                    .filter(path -> plan.records(path.subList(0, path.size() - 1)).contains(path.getLast())).findFirst()
                    .ifPresent(path -> rows.put(key, path.getLast().toString())));
            var records = new HashMap<String, String>();
            namedRecords.forEach(path -> records.put(DataReviewScope.recordKey(path), DataReviewScope.recordKey(plan.canonical(path))));
            return new RowNames(rows, records);
        }

        /** Somebody can clear a default that was never stored, or leave a field of a new record empty. Both add no entry. */
        @Nonnull
        private List<Change> withoutAddedNulls(@Nonnull List<Change> changes) {
            var original = NONE.apply(processData, false);
            var values = changes.stream().filter(change -> change.records() == null).map(Change::path).collect(Collectors.toSet());
            var arrays = changes.stream().filter(change -> change.records() != null).map(Change::path).collect(Collectors.toSet());
            return changes.stream().filter(change -> change.records() != null || change.value() != null || original.contains(change.path())
                    || arrays.contains(change.path().subList(0, change.path().size() - 1)) || around(change.path()).anyMatch(values::contains)).toList();
        }

        /** Decides which of the computed lists and tables are saved. They never stop or replace an edit. */
        private void addComputedRows(@Nonnull List<Change> kept) throws ResponseException {
            var saved = new HashSet<List<Object>>();
            for (var computed : computedRows) {
                for (var rows : computed.arrays()) {
                    var array = rows.array();
                    var stored = start(rows.internal()).valueAt(array) instanceof List<?> records ? records : List.of();
                    var shownHere = computed.shown().stream().filter(path -> path.size() > array.size() && isInside(path, array)).toList();
                    if (saved.contains(array) || !stored.isEmpty() && computed.isOriginal() || isShownByAnotherField(rows, kept)) {
                        if (!rows.internal()) {
                            unsaved.rows().add(rows);
                            shownHere.forEach(path -> unsaved.cells().add(new Cell(path, List.of(), rows.label(), null, null, false, false, true, true, false, null)));
                        }
                        continue;
                    }
                    var shown = shownHere.stream().map(path -> path.subList(array.size(), path.size())).toList();
                    if (!isShownCompletely(stored, shown)) {
                        if (rows.internal()) {
                            skipped.add(rows.label());
                            continue;
                        }
                        throw ResponseException.badRequest("Das Feld " + StringUtils.quote(rows.label()) + " ergibt nach Ihren Änderungen andere Datensätze. "
                                + "Die gespeicherten Datensätze enthalten weitere Angaben, die das Formular nicht zeigt und die dabei verloren gehen würden. "
                                + "Es wurde nichts gespeichert. Nehmen Sie die Änderungen zurück, von denen das Feld abhängt.");
                    }
                    saved.add(array);
                    if (!isDecision && !rows.internal()) {
                        pending.add(rows);
                    }
                    if (isDecision) {
                        all.rows().add(rows);
                        computed.content().cells().stream().filter(cell -> isInside(cell.path(), array)).forEach(all.cells()::add);
                        computed.content().rows().stream().filter(inner -> isInside(inner.array(), array)).forEach(all.rows()::add);
                    }
                }
            }
        }

        /**
         * Whether another field decides about the array, or did so in an earlier turn. The internal information does not count for
         * reviewed data, which {@link #requireSameReviewedData} then protects. It gives way to everything that the reviewed data show.
         *
         * @param kept the changes of the earlier turns that still apply
         */
        private boolean isShownByAnotherField(@Nonnull Rows computed, @Nonnull List<Change> kept) {
            var array = computed.array();
            if (computed.internal() && (Stream.concat(all.cells().stream(), unsaved.cells().stream()).anyMatch(cell -> !cell.internal() && DataReviewScope.overlaps(cell.path(), array))
                    || Stream.concat(all.rows().stream(), unsaved.rows().stream()).anyMatch(rows -> !rows.internal() && isInside(rows.array(), array)))) {
                return true;
            }
            if (kept.stream().anyMatch(change -> (computed.internal() || !change.internal())
                    && (isInside(change.path(), array) || change.records() == null && isInside(array, change.path())))) {
                return true;
            }
            return all.rows().stream().filter(rows -> computed.internal() || !rows.internal())
                    .anyMatch(rows -> rows.isChanged() && isInside(rows.array(), array) || !rows.start().isEmpty() && rows.array().equals(array))
                    || all.cells().stream().filter(cell -> !cell.isComputed() && (computed.internal() || !cell.internal()))
                    .anyMatch(cell -> cell.isChanged() && isInside(cell.path(), array) || (cell.isChanged() || cell.isStored()) && isInside(array, cell.path()));
        }

        /** Whether stored data contain nothing but the values with these paths. */
        private static boolean isShownCompletely(@Nullable Object stored, @Nonnull List<List<Object>> shown) {
            if (stored == null || shown.stream().anyMatch(List::isEmpty)) {
                return true;
            }
            return switch (stored) {
                case List<?> items -> {
                    var inItem = shown.stream().map(path -> path.subList(1, path.size())).toList();
                    yield items.stream().allMatch(item -> isShownCompletely(item, inItem));
                }
                case Map<?, ?> values -> values.entrySet().stream().allMatch(entry -> isShownCompletely(entry.getValue(),
                        shown.stream().filter(path -> path.getFirst().equals(entry.getKey())).map(path -> path.subList(1, path.size())).toList()));
                default -> false;
            };
        }

        /** A data key with an index, for example {@code people[2].name} or {@code people[2].jobs}, adds the records up to this index. */
        private void addFurtherRecords() {
            var known = all.rows().stream().flatMap(rows -> rows.records().stream().map(record -> append(rows.array(), record))).collect(Collectors.toSet());
            var changedRows = all.rows().stream().filter(Rows::isChanged).map(rows -> new Cell(append(rows.array(), DataReviewScope.RECORDS), rows.arrays(), rows.label(), null, null,
                    false, true, rows.isComputed(), false, rows.internal(), rows.indexInput()));
            var further = new ArrayList<Rows>();
            for (var cell : Stream.concat(all.cells().stream(), changedRows).toList()) {
                var start = start(cell.internal());
                // Until the decision, a computed value adds nothing.
                for (var step : cell.isChanged() && (isDecision || !cell.isComputed()) ? cell.arrays() : List.<Integer>of()) {
                    var array = cell.path().subList(0, step);
                    var record = cell.path().get(step);
                    var stored = start.records(array);
                    if (array.contains(DataReviewScope.ALL_RECORDS) || record.equals(DataReviewScope.ALL_RECORDS) || stored.contains(record)
                            || known.contains(cell.path().subList(0, step + 1))) {
                        continue;
                    }
                    var records = new ArrayList<>(stored);
                    while (!records.contains(record) && record.toString().matches("\\++\\d+") && !start.recordAt(array, records.size()).equals(record)) {
                        records.add(start.recordAt(array, records.size()));
                    }
                    records.add(record);
                    // Each input adds them, because the form can hide the others later.
                    further.add(new Rows(array, List.of(), cell.label(), records, stored, step == cell.path().size() - 1, cell.isComputed(), cell.internal(),
                            cell.indexInput() == null ? null : append(cell.indexInput().subList(0, step), cell.indexInput().getLast())));
                }
            }
            // Their names tell that these records have to keep their places, see Plan#removeEmptyValues.
            all.rows().addAll(0, further);
        }

        /** People must see everything that the decision changes in reviewed data, and nobody shows them the internal information. */
        private void requireSameReviewedData(@Nonnull Plan plan, @Nonnull Part reviewed, @Nonnull Work reviewedWork, @Nonnull Work work) throws ResponseException {
            for (var rows : Stream.of(reviewed.rows(), unsaved.rows(), pending).flatMap(List::stream).toList()) {
                var array = plan.canonical(rows.array());
                if (!reviewedWork.records(array).equals(work.records(array))) {
                    throw contradiction(Stream.concat(Stream.of(rows.label()), plan.internalLabels(array)));
                }
            }
            for (var cell : Stream.concat(reviewed.cells().stream(), unsaved.cells().stream()).toList()) {
                var shownPath = plan.canonical(cell.path());
                for (var path : Stream.of(reviewedWork, work).flatMap(data -> DataReviewChanges.expand(data, shownPath, data.orders()).stream()).distinct().toList()) {
                    if (!Objects.equals(reviewedWork.place(path), work.place(path)) || !isSame(reviewedWork.valueAt(path), work.valueAt(path))) {
                        throw contradiction(Stream.concat(Stream.of(cell.label()), plan.internalLabels(path)));
                    }
                }
            }
        }

        /**
         * What the inputs of the reviewed data or of the internal information show. An earlier change outside of them has lost its
         * input. {@link DataReviewState#proposalsIn} looks for the corrections by staff in the same places.
         */
        private final class Shown {
            private final boolean internal;
            private final Set<List<Object>> values;
            private final Set<List<Object>> arrays;
            private final Set<List<Object>> all;

            /** The inputs must be known, but not yet what the computed rows and further records add. */
            private Shown(boolean internal) {
                this.internal = internal;
                values = Collector.this.all.cells().stream().filter(cell -> cell.internal() == internal)
                        .flatMap(cell -> DataReviewChanges.expand(start(internal), cell.path(), Map.of()).stream()).collect(Collectors.toSet());
                // A default list that somebody emptied shows nothing else.
                arrays = Stream.concat(Collector.this.all.rows().stream(), computedRows.stream().filter(computed -> !computed.isDerived()).flatMap(computed -> computed.arrays().stream()))
                        .filter(rows -> rows.internal() == internal).map(Rows::array).collect(Collectors.toSet());
                all = Stream.concat(values.stream(), arrays.stream()).flatMap(path -> Stream.concat(Stream.of(path), around(path))).collect(Collectors.toSet());
            }

            private boolean contains(@Nonnull Change change) {
                var path = change.path();
                // An input shows the value, a part of it or a larger value around it.
                return all.contains(path) || around(path).anyMatch(values::contains)
                        // The input that made the change shows another record by now.
                        || change.inputs() != null && change.inputs().stream().map(indexInputs.get(internal)::get).anyMatch(shown -> shown != null && !DataReviewScope.overlaps(shown, path))
                        // The record stays because something else in its array is shown, and would be empty without its values.
                        || start(internal).arraysWithNewRecord(path).anyMatch(array -> all.contains(array) && !arrays.contains(array));
            }
        }
    }

    /**
     * The paths of a value in all records that it concerns.
     *
     * @param orders the records of the changed arrays. The others have those of the data.
     */
    @Nonnull
    private static List<List<Object>> expand(@Nonnull Work work, @Nonnull List<Object> path, @Nonnull Map<List<Object>, List<Object>> orders) {
        var index = path.indexOf(DataReviewScope.ALL_RECORDS);
        if (index < 0) {
            return List.of(path);
        }
        var array = path.subList(0, index);
        return (orders.containsKey(array) ? orders.get(array) : work.records(array)).stream()
                .flatMap(record -> expand(work, Stream.of(array.stream(), Stream.of(record), path.stream().skip(index + 1)).flatMap(steps -> steps).toList(), orders).stream()).toList();
    }

    /** Merges what several inputs change, independently of the order of the fields. */
    private static final class Plan {
        private final Work start;
        private final Part part;
        private final Part unsaved;
        private final boolean isDecision;
        /** The k-th new record of every field is the same one, which has the ID from the first field. */
        private final Map<List<Object>, Map<Object, Object>> newRecords = new HashMap<>();
        private final Map<List<Object>, List<Object>> orders = new LinkedHashMap<>();
        private final Map<List<Object>, Cell> values = new LinkedHashMap<>();
        /** See {@link Change#inputs}, by the path of the change. */
        private final Map<List<Object>, List<List<Object>>> indexInputs = new HashMap<>();

        /** @param unsaved see {@link Collector#unsaved} */
        private Plan(@Nonnull Work start, @Nonnull Part part, @Nonnull Part unsaved, boolean isDecision) throws ResponseException {
            this.start = start;
            this.part = part;
            this.unsaved = unsaved;
            this.isDecision = isDecision;
            // The path of an inner array contains the final ID of the record around it.
            for (var level : part.rows().stream().collect(Collectors.groupingBy(rows -> rows.array().size(), TreeMap::new, Collectors.toList())).values()) {
                var rowsByArray = level.stream().collect(Collectors.groupingBy(rows -> canonical(rows.array()), LinkedHashMap::new, Collectors.toList()));
                for (var entry : rowsByArray.entrySet()) {
                    merge(entry.getKey(), entry.getValue().stream().filter(Rows::isChanged).toList());
                }
            }
            checkLinks();
            mergeValues();
            if (isDecision) {
                removeEmptyValues();
            }
        }

        /** The path with the final IDs of new records. */
        @Nonnull
        private List<Object> canonical(@Nonnull List<Object> path) {
            var canonical = new ArrayList<Object>();
            for (var step : path) {
                canonical.add(newRecords.getOrDefault(canonical, Map.of()).getOrDefault(step, step));
            }
            return canonical;
        }

        @Nonnull
        private List<List<Object>> expand(@Nonnull List<Object> path) {
            return DataReviewChanges.expand(start, canonical(path), orders);
        }

        private void merge(@Nonnull List<Object> array, @Nonnull List<Rows> changed) throws ResponseException {
            if (changed.isEmpty() || changed.stream().allMatch(Rows::isComputed) && removedFrom(array) != null) {
                return;
            }
            requireRecords(array, changed.stream().map(Rows::label).toList());
            changed.forEach(rows -> addIndexInput(array, rows.indexInput()));
            var ids = new ArrayList<>();
            var known = new HashMap<Object, Object>();
            newRecords.put(array, known);
            var isReviewed = Stream.concat(part.rows().stream(), unsaved.rows().stream()).anyMatch(rows -> !rows.internal() && canonical(rows.array()).equals(array));
            for (var rows : changed) {
                var added = rows.newRecords();
                // A computed value of the internal information can only fill a new record that the reviewed data have as well.
                var count = isReviewed && rows.internal() && rows.isComputed() ? Math.min(added.size(), ids.size()) : added.size();
                for (var index = 0; index < count; index++) {
                    if (index == ids.size()) {
                        ids.add(added.get(index));
                    }
                    known.put(added.get(index), ids.get(index));
                }
            }
            var sequences = changed.stream().map(rows -> rows.records().stream().map(record -> known.getOrDefault(record, record)).toList()).toList();
            var order = start.records(array).stream().filter(record -> changed.stream().noneMatch(rows -> rows.start().contains(record) && !rows.records().contains(record)))
                    .collect(Collectors.toCollection(ArrayList::new));
            for (var sequence : sequences) {
                // Rows that the field does not show keep their place.
                var moved = sequence.stream().filter(order::contains).toList().iterator();
                var shown = Set.copyOf(sequence);
                order.replaceAll(record -> shown.contains(record) ? moved.next() : record);
            }
            for (var sequence : sequences) {
                var place = 0;
                for (var record : sequence) {
                    var index = order.indexOf(record);
                    if (index < 0 && ids.contains(record)) {
                        order.add(place, record);
                        index = place;
                    }
                    place = index < 0 ? place : index + 1;
                }
            }
            for (var sequence : sequences) {
                if (!sequence.stream().filter(order::contains).toList().equals(order.stream().filter(sequence::contains).toList())) {
                    throw contradiction(changed.stream().map(Rows::label));
                }
            }
            orders.put(array, order);
        }

        private void addIndexInput(@Nonnull List<Object> path, @Nullable List<Object> input) {
            if (input != null) {
                indexInputs.computeIfAbsent(path, key -> new ArrayList<>()).add(input);
            }
        }

        /** Stops an edit in a record that another field removed. */
        private void requireRecords(@Nonnull List<Object> path, @Nonnull List<String> labels) throws ResponseException {
            var array = removedFrom(path);
            if (array != null) {
                throw contradiction(Stream.concat(labels.stream(), part.rows().stream().filter(rows -> rows.isChanged() && canonical(rows.array()).equals(array)).map(Rows::label)));
            }
        }

        @Nullable
        private List<Object> removedFrom(@Nonnull List<Object> path) {
            return IntStream.range(0, path.size()).mapToObj(size -> path.subList(0, size))
                    .filter(array -> orders.containsKey(array) && !orders.get(array).contains(path.get(array.size()))).findFirst().orElse(null);
        }

        /** Records that one row shows together have to stay together. */
        private void checkLinks() throws ResponseException {
            for (var link : part.links()) {
                var records = link.records().stream().map(this::canonical).collect(Collectors.toMap(path -> path.subList(0, path.size() - 1), List::getLast, (first, second) -> first));
                var places = new HashSet<Integer>();
                records.forEach((array, record) -> places.add(records(array).indexOf(record)));
                places.remove(-1);
                // A record that lost the others of its row must not join another row.
                var hasRecordOfOtherRow = places.size() == 1 && records.entrySet().stream().anyMatch(entry -> {
                    var place = places.iterator().next();
                    var order = records(entry.getKey());
                    return place < order.size() && !order.get(place).equals(entry.getValue()) && start.records(entry.getKey()).contains(order.get(place));
                });
                if (places.size() > 1 || hasRecordOfOtherRow) {
                    throw contradiction(Stream.concat(Stream.of(link.label()),
                            part.rows().stream().filter(rows -> rows.isChanged() && records.containsKey(canonical(rows.array()))).map(Rows::label)));
                }
            }
        }

        @Nonnull
        private List<Object> records(@Nonnull List<Object> array) {
            return orders.containsKey(array) ? orders.get(array) : start.records(array);
        }

        private void mergeValues() throws ResponseException {
            // What a computed value must not overwrite. One of the internal information gives way to everything that the reviewed data show or that somebody
            // entered, but a reviewed one only to what somebody entered, without the unedited internal fields.
            var shown = new HashMap<List<Object>, Boolean>();
            var aroundShown = new HashMap<List<Object>, Boolean>();
            for (var cell : Stream.concat(part.cells().stream(), unsaved.cells().stream()).toList()) {
                var isEntered = !cell.isComputed() && (cell.isChanged() || cell.isStored());
                if (cell.internal() && !isEntered) {
                    continue;
                }
                for (var path : expand(cell.path())) {
                    var countsForReviewed = isEntered && (cell.isChanged() || !cell.internal());
                    shown.merge(path, countsForReviewed, Boolean::logicalOr);
                    around(path).forEach(outer -> aroundShown.merge(outer, countsForReviewed, Boolean::logicalOr));
                    if (!isEntered || !cell.isChanged()) {
                        continue;
                    }
                    requireRecords(path, List.of(cell.label()));
                    addIndexInput(path, cell.indexInput());
                    var other = values.putIfAbsent(path, cell);
                    if (other != null && !isSame(other.value(), cell.value())) {
                        throw contradiction(Stream.of(other.label(), cell.label()));
                    }
                }
            }
            for (var rows : part.rows()) {
                var array = canonical(rows.array());
                Stream.concat(around(array), Stream.of(array)).forEach(outer -> aroundShown.merge(outer, rows.isChanged() || !rows.internal(), Boolean::logicalOr));
            }
            unsaved.rows().stream().map(rows -> canonical(rows.array())).flatMap(array -> Stream.concat(around(array), Stream.of(array))).forEach(outer -> aroundShown.putIfAbsent(outer, false));
            for (var entry : values.entrySet()) {
                for (var outer : around(entry.getKey()).filter(values::containsKey).toList()) {
                    requireAgreement(outer, values.get(outer), entry.getKey(), entry.getValue());
                }
            }
            for (var array : orders.keySet()) {
                for (var outer : Stream.concat(around(array), Stream.of(array)).filter(values::containsKey).toList()) {
                    throw contradiction(Stream.concat(Stream.of(values.get(outer).label()),
                            part.rows().stream().filter(rows -> rows.isChanged() && canonical(rows.array()).equals(array)).map(Rows::label)));
                }
            }
            for (var cell : part.cells()) {
                if (!cell.isComputed() || !cell.isChanged()) {
                    continue;
                }
                for (var path : expand(cell.path())) {
                    var isShown = Stream.concat(Stream.of(shown.get(path), aroundShown.get(path)), around(path).map(shown::get))
                            .anyMatch(countsForReviewed -> countsForReviewed != null && (countsForReviewed || cell.internal()));
                    if (!isShown && removedFrom(path) == null) {
                        values.put(path, cell);
                        shown.put(path, true);
                        around(path).forEach(outer -> aroundShown.put(outer, true));
                    }
                }
            }
        }

        /**
         * Removes new single values that stayed empty. Until the decision, somebody can still fill them. A value keeps its place
         * as long as another one follows that a data key with an index added, for example {@code names[2]}, or if another one
         * follows and a row shows it together with a record of another array.
         */
        private void removeEmptyValues() {
            var emptyValues = new HashSet<List<Object>>();
            var scalars = part.rows().stream().filter(Rows::isScalar).map(rows -> canonical(rows.array())).distinct().toList();
            for (var array : scalars) {
                records(array).stream().filter(record -> !start.isStored(array, record)).map(record -> append(array, record))
                        .filter(path -> (values.containsKey(path) ? values.get(path).value() : start.valueAt(path)) == null).forEach(emptyValues::add);
            }
            // The reviewed data decide about their arrays, so that the internal information does not change them.
            var reviewed = part.reviewed().rows().stream().map(rows -> canonical(rows.array())).collect(Collectors.toSet());
            var needed = new HashSet<List<Object>>();
            for (var size = -1; size < needed.size(); ) {
                size = needed.size();
                for (var link : part.links()) {
                    var shown = link.records().stream().map(this::canonical)
                            .filter(path -> records(path.subList(0, path.size() - 1)).contains(path.getLast()) && (!link.internal() || !reviewed.contains(path.subList(0, path.size() - 1)))).toList();
                    if (shown.stream().anyMatch(path -> !emptyValues.contains(path) || needed.contains(path))) {
                        needed.addAll(shown);
                    }
                }
            }
            for (var array : scalars) {
                var order = new ArrayList<>(records(array));
                var lastByIndex = IntStream.range(0, order.size()).filter(place -> order.get(place).toString().startsWith("+") && !emptyValues.contains(append(array, order.get(place)))).max().orElse(-1);
                var placed = Set.copyOf(order.subList(0, lastByIndex + 1));
                order.removeIf(record -> emptyValues.contains(append(array, record)) && !placed.contains(record) && !needed.contains(append(array, record)));
                while (!order.isEmpty() && emptyValues.contains(append(array, order.getLast()))) {
                    order.removeLast();
                }
                if (!order.equals(records(array))) {
                    orders.put(array, order);
                }
            }
            emptyValues.stream().filter(path -> !records(path.subList(0, path.size() - 1)).contains(path.getLast())).forEach(values::remove);
        }

        /** A field and another one for a larger value around it can both be edited if they agree, or if the larger value leaves the part as it was. */
        private static void requireAgreement(@Nonnull List<Object> outerPath, @Nonnull Cell outer, @Nonnull List<Object> path, @Nonnull Cell inner) throws ResponseException {
            var inOuter = path.subList(outerPath.size(), path.size());
            var part = DataReviewScope.valueAt(outer.value(), inOuter);
            if (!isSame(part, inner.value()) && (outer.value() == null || !isSame(part, DataReviewScope.valueAt(outer.shown(), inOuter)))) {
                throw contradiction(Stream.of(outer.label(), inner.label()));
            }
        }

        @Nonnull
        private List<Change> changes(boolean internal) {
            var changes = new ArrayList<Change>();
            orders.forEach((array, records) -> {
                // Without a record before and after, there is not even an array.
                if (!records.isEmpty() || !start.records(array).isEmpty()) {
                    changes.add(new Change(array, null, records, internal, indexInputs.get(array)));
                }
            });
            values.forEach((path, cell) -> {
                if (isDecision || !cell.isComputed() || !cell.isDerived() && isInNewRecord(path)) {
                    changes.add(new Change(path, cell.value(), null, internal, indexInputs.get(path)));
                }
            });
            // An array of single values has no empty records.
            part.rows().stream().filter(Rows::isScalar).forEach(rows -> rows.newRecords().stream()
                    .map(record -> canonical(append(rows.array(), record)))
                    .filter(path -> !values.containsKey(path) && records(path.subList(0, path.size() - 1)).contains(path.getLast()))
                    .forEach(path -> changes.add(new Change(path, null, null, internal, indexInputs.get(path)))));
            return changes.stream().distinct().toList();
        }

        /** The next turn only knows the values of a new record from the changes. */
        private boolean isInNewRecord(@Nonnull List<Object> path) {
            return around(path).anyMatch(array -> (orders.containsKey(array) || start.orders().containsKey(array)) && !start.isStored(array, path.get(array.size())));
        }

        /** See {@link Collected#recordIds}. */
        @Nonnull
        private Map<List<Object>, Object> recordIds() {
            var ids = new HashMap<List<Object>, Object>();
            newRecords.forEach((array, records) -> records.forEach((record, id) -> {
                if (!record.equals(id)) {
                    ids.put(append(array, record), id);
                }
            }));
            return ids;
        }

        /** The fields of the internal information that change something at this path, or changed it in an earlier turn. */
        @Nonnull
        private Stream<String> internalLabels(@Nonnull List<Object> path) {
            var changed = internalLabels(path, true).toList();
            return changed.isEmpty() ? internalLabels(path, false) : changed.stream();
        }

        @Nonnull
        private Stream<String> internalLabels(@Nonnull List<Object> path, boolean isChanged) {
            return Stream.concat(
                    part.rows().stream().filter(rows -> rows.internal() && (rows.isChanged() || !isChanged) && isInside(path, canonical(rows.array()))).map(Rows::label),
                    part.cells().stream().filter(cell -> cell.internal() && (cell.isChanged() || !isChanged)
                            && expand(cell.path()).stream().anyMatch(shown -> isInside(path, shown) || isInside(shown, path))).map(Cell::label));
        }
    }
}
