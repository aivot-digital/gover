package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.EffectiveValueSource;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ComparableElementValue;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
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
    private static final String INTERNAL_LABEL_PREFIX = "Interne Zusatzinformationen › ";

    /**
     * @param path     the keys and records up to the value. A record is its index in the process data, or an ID if it is new.
     * @param value    the new value, or {@code null} to clear it
     * @param records  only for an array: all its records in their new order. What is missing was removed.
     * @param internal whether it comes from the internal information
     */
    record Change(@Nonnull List<Object> path, @Nullable Object value, @Nullable List<Object> records, boolean internal) {
    }

    /**
     * The inputs of the reviewed data or of the internal information.
     *
     * @param unedited the same inputs for the process data before any edit
     */
    record Form(@Nonnull GroupLayoutElement inputs, @Nonnull DerivedRuntimeElementData derived,
                @Nonnull GroupLayoutElement uneditedInputs, @Nonnull DerivedRuntimeElementData unedited, boolean internal) {
    }

    /**
     * @param destinations what the reviewed data show, as paths like in a change
     * @param arrays       the arrays among them
     * @param skipped      the labels of computed lists in the internal information that are not saved, because other data would get lost
     */
    record Collected(@Nonnull DataReviewChanges changes, @Nonnull List<List<Object>> destinations, @Nonnull List<List<Object>> arrays,
                     @Nonnull Set<String> skipped) {
    }

    /**
     * Process data with the changes.
     *
     * @param records the record at each place of the changed arrays
     */
    record Work(@Nonnull Map<String, Object> data, @Nonnull Map<List<Object>, List<Object>> records) {
        /** Where a value is in the data, or {@code null} if its record was removed. */
        @Nullable
        List<Object> place(@Nonnull List<Object> path) {
            var place = new ArrayList<Object>();
            for (var index = 0; index < path.size(); index++) {
                var order = records.get(path.subList(0, index));
                var step = order == null ? path.get(index) : (Object) order.indexOf(path.get(index));
                if (Integer.valueOf(-1).equals(step)) {
                    return null;
                }
                place.add(step);
            }
            return place;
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
                var place = place(destination);
                if (place != null && DataReviewScope.valueAt(data, place.subList(0, place.size() - 1)) instanceof Object container
                        && (!(container instanceof Map<?, ?> values) || values.containsKey(place.getLast().toString()))) {
                    selected = with(selected, place, DataReviewScope.valueAt(data, place));
                }
            }
            return asMap(selected);
        }
    }

    /** @throws ResponseException with the labels of the fields whose edits contradict each other */
    @Nonnull
    static Collected collect(@Nonnull Map<String, Object> processData, @Nonnull List<Form> forms) throws ResponseException {
        var collector = new Collector(processData);
        for (var form : forms) {
            collector.addInputs(collector.all, form.internal(), Level.of(form.inputs(), form.derived()), Level.of(form.uneditedInputs(), form.unedited()),
                    DataReviewScope.of(processData), form.internal() ? INTERNAL_LABEL_PREFIX : "", false);
        }
        return collector.collect();
    }

    /** The process data with the changes. The given data stay as they are. */
    @Nonnull
    Work apply(@Nonnull Map<String, Object> processData, boolean withInternal) {
        var applied = new LinkedHashMap<List<Object>, Change>();
        // The internal changes come last. They contain what the others do to the same array.
        changes.stream().filter(change -> withInternal || !change.internal()).forEach(change -> applied.put(change.path(), change));
        Object data = JsonMapperFactory.Utils.convertToMapPreservingNulls(processData);
        var records = new HashMap<List<Object>, List<Object>>();
        // Outer records contain the inner ones, and a larger value contains what another field writes inside it.
        for (var change : applied.values().stream().sorted(Comparator.comparing((Change change) -> change.records() == null).thenComparing(change -> change.path().size())).toList()) {
            var place = new Work(asMap(data), records).place(change.path());
            if (place == null) {
                continue;
            }
            if (change.records() == null) {
                data = with(data, place, change.value());
                continue;
            }
            var stored = DataReviewScope.valueAt(data, place) instanceof List<?> items ? items : List.of();
            data = with(data, place, change.records().stream()
                    .<Object>map(record -> isNew(record, stored.size()) ? Map.of() : stored.get((Integer) record)).collect(Collectors.toCollection(ArrayList::new)));
            records.put(change.path(), change.records());
        }
        return new Work(asMap(data), records);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(@Nonnull Object data) {
        return (Map<String, Object>) data;
    }

    /** A copy with the value at this place. Missing containers and records are added. */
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
        var values = container instanceof Map<?, ?> map ? new LinkedHashMap<Object, Object>(map) : new LinkedHashMap<>();
        values.put(step.toString(), with(values.get(step.toString()), inner, value));
        return values;
    }

    private static boolean isNew(@Nonnull Object record, int size) {
        return !(record instanceof Integer index) || index >= size;
    }

    /** The records that an array of this size has in the process data. */
    @Nonnull
    private static List<Object> indices(int size) {
        return IntStream.range(0, size).<Object>mapToObj(index -> index).toList();
    }

    private static boolean isSame(@Nullable Object first, @Nullable Object second) {
        return Objects.equals(ComparableElementValue.of(first), ComparableElementValue.of(second));
    }

    private static boolean isInside(@Nonnull List<Object> path, @Nonnull List<Object> outer) {
        return path.size() >= outer.size() && path.subList(0, outer.size()).equals(outer);
    }

    @Nonnull
    private static List<Object> append(@Nonnull List<Object> path, @Nonnull Object step) {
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
        private static Level of(@Nonnull GroupLayoutElement inputs, @Nonnull DerivedRuntimeElementData data) {
            return new Level(inputs.getChildren(), data.getEffectiveValues(), data.getElementStates());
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
     * What an input shows for one value.
     *
     * @param arrays   after how many steps the path reaches an array
     * @param shown    what the input shows without an edit
     * @param isStored whether the process data contain the value
     */
    private record Cell(@Nonnull List<Object> path, @Nonnull List<Integer> arrays, @Nonnull String label, @Nullable Object value, @Nullable Object shown,
                        boolean isStored, boolean isChanged, boolean isComputed, boolean internal) {
    }

    /**
     * The rows that a list or table shows of an array.
     *
     * @param size     the number of records in the process data
     * @param isScalar whether the records are single values
     */
    private record Rows(@Nonnull List<Object> array, @Nonnull String label, @Nonnull List<Object> records, int size, boolean isScalar, boolean isComputed, boolean internal) {
        private boolean isChanged() {
            return !records.equals(indices(size));
        }
    }

    /** The records in different arrays that one row shows together. */
    private record Link(@Nonnull String label, @Nonnull List<List<Object>> records, boolean internal) {
    }

    /**
     * A list or table with computed rows. It is saved as a whole or not at all.
     *
     * @param shown   the values in the records that it shows, as paths with {@link DataReviewScope#ALL_RECORDS}
     * @param content what the rows contain
     */
    private record ComputedRows(@Nonnull List<Rows> arrays, boolean isUnedited, @Nonnull List<List<Object>> shown, @Nonnull Part content) {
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
        private final Part all = new Part();
        private final List<ComputedRows> computedRows = new ArrayList<>();
        /** What the reviewed computed lists and tables show that are not saved. */
        private final List<ComputedRows> unsaved = new ArrayList<>();
        private final Set<String> skipped = new LinkedHashSet<>();

        private Collector(@Nonnull Map<String, Object> processData) {
            this.processData = processData;
        }

        /** @param unedited the level before any edit, or {@code null} if it did not exist */
        private void addInputs(@Nonnull Part part, boolean internal, @Nonnull Level level, @Nullable Level unedited,
                               @Nonnull DataReviewScope scope, @Nonnull String labelPrefix, boolean isInComputedRows) throws ResponseException {
            for (var element : level.inputs()) {
                if (!(element instanceof BaseInputElement<?> input) || !level.values().containsKey(input.getId())) {
                    continue;
                }
                var uneditedInput = unedited == null ? null : unedited.find(input);
                var field = new Field(input, uneditedInput, level.values().get(input.getId()), uneditedInput == null ? null : unedited.values().get(input.getId()),
                        labelPrefix + DataReviewForm.label(input), internal, isInComputedRows || isDerived(level, input), isInComputedRows);
                if (input instanceof ReplicatingContainerLayoutElement list) {
                    addList(part, field, list, level, unedited, scope);
                } else if (StringUtils.isNullOrEmpty(input.getDestinationKey())) {
                    continue;
                } else if (input instanceof TableInputElement table && hasRecords(table, field.value(), scope)) {
                    addTable(part, field, table, scope);
                } else {
                    part.cells().add(cell(field, scope.locate(input.getDestinationKey()), arraysIn(input.getDestinationKey(), scope)));
                }
            }
        }

        /** @param isDerived whether nobody entered the value */
        private record Field(@Nonnull BaseInputElement<?> input, @Nullable BaseInputElement<?> uneditedInput, @Nullable Object value, @Nullable Object uneditedValue,
                             @Nonnull String label, boolean internal, boolean isDerived, boolean isInComputedRows) {
            private boolean isUnedited() {
                return uneditedInput != null && isSame(value, uneditedValue);
            }
        }

        private static boolean isDerived(@Nonnull Level level, @Nonnull BaseInputElement<?> input) {
            var state = level.states().get(input.getId());
            return state != null && state.getValueSource() != null && state.getValueSource() != EffectiveValueSource.Authored;
        }

        /** After how many steps the path for this data key reaches an array. */
        @Nonnull
        private static List<Integer> arraysIn(@Nonnull String dataKey, @Nonnull DataReviewScope scope) {
            var segments = ProcessDataValueUtils.parseDestinationKeySegments(dataKey, true);
            return IntStream.range(0, segments.size()).filter(index -> segments.get(index).matches("\\*|\\d+")).map(index -> scope.path().size() + index).boxed().toList();
        }

        @Nonnull
        private Cell cell(@Nonnull Field field, @Nonnull List<Object> path, @Nonnull List<Integer> arrays) {
            var stored = expand(processData, path, Map.of()).stream().map(record -> DataReviewScope.valueAt(processData, record)).filter(Objects::nonNull).findFirst().orElse(null);
            var shown = stored == null ? null : DataReviewState.toJsonValue(field.input().formatValue(stored));
            var value = DataReviewState.toJsonValue(field.value());
            // A default fills a value that is not stored. Nobody entered it.
            var isComputed = field.isDerived() || stored == null && field.isUnedited();
            var isChanged = field.isDerived() && stored == null ? value != null : !isSame(value, shown) && (isComputed || !field.isUnedited());
            return new Cell(path, arrays, field.label(), withHiddenEntries(stored, shown, value), shown, stored != null, isChanged, isComputed, field.internal());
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

        private void addList(@Nonnull Part part, @Nonnull Field field, @Nonnull ReplicatingContainerLayoutElement list, @Nonnull Level level, @Nullable Level unedited,
                             @Nonnull DataReviewScope scope) throws ResponseException {
            if (field.value() != null && !List.of().equals(field.value()) && !DataReviewForm.hasRows(field.value())) {
                // The stored value is something else, which the list cannot show.
                return;
            }
            var hasOwnArray = StringUtils.isNotNullOrEmpty(list.getDestinationKey());
            var before = field.uneditedInput() instanceof ReplicatingContainerLayoutElement uneditedList ? uneditedList : null;
            // The fields in the rows can address other arrays than before. Without rows, only the definition of these fields is known.
            var knownLists = before == null ? List.of(list) : DataReviewForm.rows(field.value()).isEmpty() ? List.of(before) : List.of(list, before);
            var arrays = new LinkedHashMap<List<Object>, Boolean>();
            var shown = new ArrayList<List<Object>>();
            var shownCount = 0;
            for (var known : knownLists) {
                if (hasOwnArray) {
                    arrays.put(scope.locate(list.getDestinationKey()), false);
                } else {
                    collectArrays(known.writableChildren(), scope, arrays);
                }
                if (known == knownLists.getFirst()) {
                    shownCount = arrays.keySet().stream().mapToInt(array -> storedRecords(array).size()).max().orElse(0);
                }
                collectShown(known.writableChildren(), scope.row(known, null, 0), shown);
            }
            var rowCount = shownCount;
            // The steps for the records name the row that the paths come from.
            shown.replaceAll(path -> path.stream().map(step -> "#0".equals(step) ? DataReviewScope.ALL_RECORDS : step).toList());
            if (arrays.keySet().stream().anyMatch(array -> array.contains(DataReviewScope.ALL_RECORDS))) {
                // shortcut: a list of the records in all records of an array cannot be edited. The configuration check can reject it once somebody builds one.
                if (field.isDerived() || field.isUnedited()) {
                    return;
                }
                throw ResponseException.badRequest("Änderungen an " + StringUtils.quote(field.label()) + " lassen sich nicht speichern, weil das Feld zu mehreren Datensätzen gehört. "
                        + "Nehmen Sie die Änderungen zurück, und wenden Sie sich an die Person, die den Prozess modelliert hat.");
            }
            var isComputed = field.isDerived() || field.isUnedited() && arrays.keySet().stream().allMatch(array -> storedRecords(array).isEmpty());
            var content = isComputed && !field.isInComputedRows() ? new Part() : part;

            var rows = new ArrayList<Row>();
            for (var row : DataReviewForm.rows(field.value())) {
                // Computed rows are new ones, and their IDs depend on their contents.
                var rowScope = scope.row(list, isComputed ? null : row.getId(), rows.size());
                var firstCell = content.cells().size();
                var firstRows = content.rows().size();
                addInputs(content, field.internal(), level.row(list, row.getId()),
                        before != null && DataReviewForm.rowIds(field.uneditedValue()).contains(row.getId())
                                ? Objects.requireNonNull(unedited).row(before, row.getId()) : null,
                        rowScope, field.label() + " › ", isComputed);
                rows.add(new Row(rowScope, Stream.concat(
                        content.cells().subList(firstCell, content.cells().size()).stream().filter(Cell::isChanged).map(Cell::path),
                        content.rows().subList(firstRows, content.rows().size()).stream().filter(Rows::isChanged).map(Rows::array)).toList()));
            }

            Predicate<Row> isEmptyRow = row -> row.changes().isEmpty()
                    && arrays.keySet().stream().allMatch(array -> isNew(row.scope().record(array), storedRecords(array).size()));
            if (!hasOwnArray && !arrays.containsValue(false)) {
                rows.removeIf(isEmptyRow);
            }
            var listRows = new ArrayList<Rows>();
            arrays.forEach((array, isScalar) -> {
                var size = storedRecords(array).size();
                var records = rows.stream().map(row -> row.scope().record(array)).collect(Collectors.toCollection(ArrayList::new));
                // The fields in the rows can belong to arrays of different lengths. A row without a value does not extend the shorter one.
                while (!hasOwnArray && !records.isEmpty() && isNew(records.getLast(), size)) {
                    var row = rows.get(records.size() - 1);
                    var record = append(array, records.getLast());
                    if (row.changes().stream().anyMatch(change -> isInside(change, record)) || !isScalar && isEmptyRow.test(row)) {
                        break;
                    }
                    records.removeLast();
                }
                // Nobody removed the records that the list no longer shows because its fields address other arrays.
                indices(size).stream().skip(rowCount).filter(record -> !records.contains(record)).forEach(records::add);
                listRows.add(new Rows(array, field.label(), records, size, isScalar, isComputed, field.internal()));
            });
            addRows(part, field, listRows, isComputed, shown, content);
            if (!isComputed && arrays.size() > 1) {
                rows.forEach(row -> part.links().add(new Link(field.label(), arrays.keySet().stream().map(array -> append(array, row.scope().record(array))).toList(), field.internal())));
            }
        }

        /** @param changes the paths that the inputs in the row change */
        private record Row(@Nonnull DataReviewScope scope, @Nonnull List<List<Object>> changes) {
        }

        private void addRows(@Nonnull Part part, @Nonnull Field field, @Nonnull List<Rows> rows, boolean isComputed, @Nonnull List<List<Object>> shown, @Nonnull Part content) {
            if (isComputed && !field.isInComputedRows()) {
                computedRows.add(new ComputedRows(rows, field.isUnedited(), shown, content));
            } else {
                part.rows().addAll(rows);
            }
        }

        @Nonnull
        private List<?> storedRecords(@Nonnull List<Object> array) {
            return DataReviewScope.valueAt(processData, array) instanceof List<?> records ? records : List.of();
        }

        /**
         * Finds the arrays that the fields in the rows of a list without its own one address, and whether their records are
         * single values.
         *
         * @param scope the scope around the list
         */
        private static void collectArrays(@Nonnull List<BaseFormElement> children, @Nonnull DataReviewScope scope, @Nonnull Map<List<Object>, Boolean> arrays) {
            for (var child : children) {
                if (child instanceof BaseInputElement<?> input && StringUtils.isNotNullOrEmpty(input.getDestinationKey())) {
                    var path = scope.locate(input.getDestinationKey());
                    var index = path.indexOf(DataReviewScope.ALL_RECORDS);
                    if (index >= 0) {
                        arrays.merge(path.subList(0, index), index == path.size() - 1, Boolean::logicalAnd);
                    }
                } else if (child instanceof ReplicatingContainerLayoutElement list) {
                    collectArrays(list.writableChildren(), scope, arrays);
                }
            }
        }

        private static void collectShown(@Nonnull List<BaseFormElement> children, @Nonnull DataReviewScope scope, @Nonnull List<List<Object>> shown) {
            for (var child : children) {
                if (child instanceof ReplicatingContainerLayoutElement list) {
                    collectShown(list.writableChildren(), scope.row(list, null, 0), shown);
                } else if (child instanceof BaseInputElement<?> input && StringUtils.isNotNullOrEmpty(input.getDestinationKey())) {
                    var path = scope.locate(input.getDestinationKey());
                    if (input instanceof TableInputElement table) {
                        columns(table).forEach(column -> shown.add(append(append(path, DataReviewScope.ALL_RECORDS), column)));
                    } else {
                        shown.add(path);
                    }
                }
            }
        }

        @Nonnull
        private static List<String> columns(@Nonnull TableInputElement table) {
            return Stream.ofNullable(table.getFields()).flatMap(List::stream).map(column -> column.getKey()).filter(Objects::nonNull).distinct().toList();
        }

        /** Other values are saved as a whole. */
        private boolean hasRecords(@Nonnull TableInputElement table, @Nullable Object value, @Nonnull DataReviewScope scope) {
            var array = scope.locate(table.getDestinationKey());
            return !array.contains(DataReviewScope.ALL_RECORDS)
                    && Stream.of(value == null ? List.of() : value, storedRecords(array)).allMatch(rows -> rows instanceof List<?> list && list.stream().allMatch(Map.class::isInstance));
        }

        private void addTable(@Nonnull Part part, @Nonnull Field field, @Nonnull TableInputElement table, @Nonnull DataReviewScope scope) {
            var array = scope.locate(table.getDestinationKey());
            var stored = storedRecords(array);
            var isComputed = field.isDerived() || field.isUnedited() && stored.isEmpty();
            var content = isComputed && !field.isInComputedRows() ? new Part() : part;
            var records = new ArrayList<Object>();
            for (var row : field.value() instanceof List<?> rows ? rows : List.of()) {
                var values = (Map<?, ?>) row;
                var key = values.get(TableInputElement.RECORD_KEY);
                var record = !isComputed && DataReviewScope.isRecordOf(array, key) ? DataReviewScope.record(key) : "#" + records.size();
                records.add(record);
                for (var column : columns(table)) {
                    var value = DataReviewState.toJsonValue(values.get(column));
                    var path = append(append(array, record), column);
                    var storedValue = DataReviewScope.valueAt(processData, path);
                    content.cells().add(new Cell(path, List.of(), field.label(), value, storedValue, storedValue != null, !isSame(value, storedValue), isComputed, field.internal()));
                }
            }
            addRows(part, field, List.of(new Rows(array, field.label(), records, stored.size(), false, isComputed, field.internal())), isComputed,
                    columns(table).stream().map(column -> append(append(array, DataReviewScope.ALL_RECORDS), column)).toList(), content);
        }

        @Nonnull
        private Collected collect() throws ResponseException {
            addComputedRows();
            addFurtherRecords();
            // The reviewed fields name the new records, so that the internal information does not change these names.
            all.rows().sort(Comparator.comparing(Rows::internal));
            var reviewed = all.reviewed();
            var plan = new Plan(processData, all);
            var changes = plan.changes();
            if (all.cells().size() > reviewed.cells().size() || all.rows().size() > reviewed.rows().size()) {
                var reviewedChanges = new DataReviewChanges(new Plan(processData, reviewed).changes());
                requireSameReviewedData(plan, reviewed, reviewedChanges.apply(processData, false), new DataReviewChanges(changes).apply(processData, true));
                changes = Stream.concat(reviewedChanges.changes().stream(), changes.stream()
                        .filter(change -> !reviewedChanges.changes().contains(change))
                        .map(change -> new Change(change.path(), change.value(), change.records(), true))).toList();
            }
            return new Collected(new DataReviewChanges(changes),
                    Stream.concat(reviewed.cells().stream().map(Cell::path), unsaved.stream().flatMap(computed -> computed.shown().stream()))
                            .flatMap(path -> plan.expand(path).stream()).distinct().toList(),
                    Stream.concat(reviewed.rows().stream(), unsaved.stream().flatMap(computed -> computed.arrays().stream()))
                            .map(rows -> plan.canonical(rows.array())).distinct().sorted(Comparator.comparing(List::size)).toList(), skipped);
        }

        /** Decides which of the computed lists and tables are saved. They never stop or replace an edit. */
        private void addComputedRows() throws ResponseException {
            var saved = new HashSet<List<Object>>();
            for (var computed : computedRows) {
                for (var rows : computed.arrays()) {
                    var array = rows.array();
                    var stored = storedRecords(array);
                    var shownHere = computed.shown().stream().filter(path -> path.size() > array.size() && isInside(path, array)).toList();
                    if (saved.contains(array) || !stored.isEmpty() && computed.isUnedited() || isShownByAnotherField(rows)) {
                        if (!rows.internal()) {
                            unsaved.add(new ComputedRows(List.of(rows), true, shownHere, computed.content()));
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
                                + "Die gespeicherten Datensätze enthalten weitere Angaben, die das Formular nicht zeigt und die dabei verloren gehen würden. Es wurde nichts gespeichert. "
                                + "Nehmen Sie die Änderungen zurück, von denen das Feld abhängt, oder wenden Sie sich an die Person, die den Prozess modelliert hat.");
                    }
                    saved.add(array);
                    all.rows().add(rows);
                    computed.content().cells().stream().filter(cell -> isInside(cell.path(), array)).forEach(all.cells()::add);
                    computed.content().rows().stream().filter(inner -> isInside(inner.array(), array)).forEach(all.rows()::add);
                }
            }
        }

        /** The internal information does not count for reviewed data, which {@link #requireSameReviewedData} then protects. */
        private boolean isShownByAnotherField(@Nonnull Rows computed) {
            var array = computed.array();
            return all.rows().stream().filter(rows -> computed.internal() || !rows.internal())
                    .anyMatch(rows -> rows.isChanged() && isInside(rows.array(), array) || rows.size() > 0 && rows.array().equals(array))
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

        /** A data key with an index, for example {@code people[2].name}, adds the records up to this index. */
        private void addFurtherRecords() {
            var known = all.rows().stream().flatMap(rows -> rows.records().stream().map(record -> append(rows.array(), record))).collect(Collectors.toCollection(HashSet::new));
            for (var cell : all.cells()) {
                for (var index : cell.isChanged() ? cell.arrays() : List.<Integer>of()) {
                    var array = cell.path().subList(0, index);
                    var record = cell.path().get(index);
                    var size = storedRecords(array).size();
                    if (array.contains(DataReviewScope.ALL_RECORDS) || record.equals(DataReviewScope.ALL_RECORDS) || !isNew(record, size)
                            || DataReviewScope.valueAt(processData, array) instanceof Map || !known.add(cell.path().subList(0, index + 1))) {
                        continue;
                    }
                    var records = new ArrayList<>(indices(record instanceof Integer last ? last : size));
                    records.add(record);
                    all.rows().add(new Rows(array, cell.label(), records, size, index == cell.path().size() - 1, cell.isComputed(), cell.internal()));
                }
            }
        }

        /** People must see everything that the decision changes in reviewed data, and nobody shows them the internal information. */
        private void requireSameReviewedData(@Nonnull Plan plan, @Nonnull Part reviewed, @Nonnull Work reviewedWork, @Nonnull Work work) throws ResponseException {
            for (var rows : reviewed.rows()) {
                var array = plan.canonical(rows.array());
                if (!Objects.equals(reviewedWork.records().get(array), work.records().get(array))) {
                    throw contradiction(Stream.concat(Stream.of(rows.label()), plan.internalLabels(array)));
                }
            }
            for (var cell : reviewed.cells()) {
                var path = plan.expand(cell.path()).stream().findFirst().orElse(null);
                if (path == null) {
                    continue;
                }
                var reviewedPlace = reviewedWork.place(path);
                var place = work.place(path);
                if (!Objects.equals(reviewedPlace, place)
                        || place != null && !isSame(DataReviewScope.valueAt(reviewedWork.data(), place), DataReviewScope.valueAt(work.data(), place))) {
                    throw contradiction(Stream.concat(Stream.of(cell.label()), plan.internalLabels(path)));
                }
            }
        }
    }

    /**
     * The paths of a value in all records that it concerns.
     *
     * @param orders the records of the changed arrays. The others have their stored ones.
     */
    @Nonnull
    private static List<List<Object>> expand(@Nonnull Map<String, Object> processData, @Nonnull List<Object> path, @Nonnull Map<List<Object>, List<Object>> orders) {
        var index = path.indexOf(DataReviewScope.ALL_RECORDS);
        if (index < 0) {
            return List.of(path);
        }
        var array = path.subList(0, index);
        var records = orders.containsKey(array) ? orders.get(array)
                : DataReviewScope.valueAt(processData, array) instanceof List<?> stored ? indices(stored.size()) : List.of();
        return records.stream().flatMap(record -> expand(processData, Stream.of(array.stream(), Stream.of(record), path.stream().skip(index + 1)).flatMap(steps -> steps).toList(), orders).stream()).toList();
    }

    /** Merges what several inputs change, independently of the order of the fields. */
    private static final class Plan {
        private final Map<String, Object> processData;
        private final Part part;
        /** The k-th new record of every field is the same one, which has the ID from the first field. */
        private final Map<List<Object>, Map<Object, Object>> newRecords = new HashMap<>();
        private final Map<List<Object>, List<Object>> orders = new LinkedHashMap<>();
        private final Map<List<Object>, Cell> values = new LinkedHashMap<>();

        private Plan(@Nonnull Map<String, Object> processData, @Nonnull Part part) throws ResponseException {
            this.processData = processData;
            this.part = part;
            // The path of an inner array contains the final ID of the record around it.
            for (var level : part.rows().stream().collect(Collectors.groupingBy(rows -> rows.array().size(), TreeMap::new, Collectors.toList())).values()) {
                var rowsByArray = level.stream().collect(Collectors.groupingBy(rows -> canonical(rows.array()), LinkedHashMap::new, Collectors.toList()));
                for (var entry : rowsByArray.entrySet()) {
                    merge(entry.getKey(), entry.getValue().stream().filter(Rows::isChanged).toList());
                }
            }
            checkLinks();
            mergeValues();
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
            return DataReviewChanges.expand(processData, canonical(path), orders);
        }

        private void merge(@Nonnull List<Object> array, @Nonnull List<Rows> changed) throws ResponseException {
            if (changed.isEmpty() || changed.stream().allMatch(Rows::isComputed) && removedFrom(array) != null) {
                return;
            }
            requireRecords(array, changed.stream().map(Rows::label).toList());
            var size = changed.getFirst().size();
            var ids = new ArrayList<>();
            var known = new HashMap<Object, Object>();
            newRecords.put(array, known);
            for (var rows : changed) {
                var index = 0;
                for (var record : rows.records()) {
                    if (isNew(record, size)) {
                        if (index == ids.size()) {
                            ids.add(record);
                        }
                        known.put(record, ids.get(index++));
                    }
                }
            }
            var sequences = changed.stream().map(rows -> rows.records().stream().map(record -> known.getOrDefault(record, record)).toList()).toList();
            var order = indices(size).stream().filter(record -> sequences.stream().allMatch(sequence -> sequence.contains(record))).collect(Collectors.toCollection(ArrayList::new));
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
                    if (index < 0 && isNew(record, size)) {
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

        private void checkLinks() throws ResponseException {
            for (var link : part.links()) {
                var places = new HashSet<Integer>();
                for (var path : link.records()) {
                    var record = canonical(path);
                    var order = orders.get(record.subList(0, record.size() - 1));
                    var place = order != null ? order.indexOf(record.getLast()) : record.getLast() instanceof Integer index ? index : -1;
                    if (place >= 0) {
                        places.add(place);
                    }
                }
                if (places.size() > 1) {
                    var arrays = link.records().stream().map(record -> canonical(record.subList(0, record.size() - 1))).toList();
                    throw contradiction(Stream.concat(Stream.of(link.label()),
                            part.rows().stream().filter(rows -> rows.isChanged() && arrays.contains(canonical(rows.array()))).map(Rows::label)));
                }
            }
        }

        private void mergeValues() throws ResponseException {
            // What a computed value must not overwrite: for the internal information everything that another field shows, but for reviewed data no unedited internal field.
            var shown = new HashMap<List<Object>, Boolean>();
            var aroundShown = new HashMap<List<Object>, Boolean>();
            for (var cell : part.cells()) {
                if (cell.isComputed() || !cell.isChanged() && !cell.isStored()) {
                    continue;
                }
                for (var path : expand(cell.path())) {
                    var countsForReviewed = cell.isChanged() || !cell.internal();
                    shown.merge(path, countsForReviewed, Boolean::logicalOr);
                    around(path).forEach(outer -> aroundShown.merge(outer, countsForReviewed, Boolean::logicalOr));
                    if (!cell.isChanged()) {
                        continue;
                    }
                    requireRecords(path, List.of(cell.label()));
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

        /** A field and another one for a larger value around it can both be edited if they agree, or if the larger value leaves the part as it was. */
        private static void requireAgreement(@Nonnull List<Object> outerPath, @Nonnull Cell outer, @Nonnull List<Object> path, @Nonnull Cell inner) throws ResponseException {
            var inOuter = path.subList(outerPath.size(), path.size());
            var part = DataReviewScope.valueAt(outer.value(), inOuter);
            if (!isSame(part, inner.value()) && (outer.value() == null || !isSame(part, DataReviewScope.valueAt(outer.shown(), inOuter)))) {
                throw contradiction(Stream.of(outer.label(), inner.label()));
            }
        }

        @Nonnull
        private List<Change> changes() {
            var changes = new ArrayList<Change>();
            orders.forEach((array, records) -> changes.add(new Change(array, null, records, false)));
            values.forEach((path, cell) -> changes.add(new Change(path, cell.value(), null, false)));
            // An array of single values has no empty records.
            part.rows().stream().filter(rows -> rows.isScalar() && rows.isChanged()).forEach(rows -> rows.records().stream()
                    .filter(record -> isNew(record, rows.size()))
                    .map(record -> canonical(append(rows.array(), record)))
                    .filter(path -> !values.containsKey(path))
                    .forEach(path -> changes.add(new Change(path, null, null, false))));
            return changes.stream().distinct().toList();
        }

        /** The fields of the internal information that change something at this path. */
        @Nonnull
        private Stream<String> internalLabels(@Nonnull List<Object> path) {
            return Stream.concat(
                    part.rows().stream().filter(rows -> rows.internal() && rows.isChanged() && isInside(path, canonical(rows.array()))).map(Rows::label),
                    part.cells().stream().filter(cell -> cell.internal() && cell.isChanged()
                            && expand(cell.path()).stream().anyMatch(changed -> isInside(path, changed) || isInside(changed, path))).map(Cell::label));
        }
    }
}
