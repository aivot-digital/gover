package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.EffectiveValueSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElementColumn;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.utils.ComparableElementValue;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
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
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Compares the process data before and after a decision. The final write matches rows by position and lets several lists
 * share an array, so a combination of edits that it does not support could drop a record or change data that the form does
 * not show. This check does not depend on how the write matches rows: it marks every earlier record, so that it finds it
 * again wherever it ends up.
 */
final class DataReviewWriteCheck {
    /** Marks a record with its earlier path. The control character keeps it apart from the keys of process data. */
    private static final String EARLIER_PATH = "\u0000earlierPath";
    /** Stands for the position of a row that the earlier data do not contain. */
    private static final String NEW_ROW = "+";
    private static final String WILDCARD = "*";

    private final Map<String, Object> earlierData;
    private final Map<String, Object> markedData;
    private final Map<List<String>, Map<?, ?>> earlierRecords = new LinkedHashMap<>();
    private final Set<List<String>> earlierItems = new HashSet<>();
    /** What the fields write into earlier records and outside of records, by path. */
    private final Map<List<String>, List<Write>> writes = new LinkedHashMap<>();
    /** The paths around those of the writes. */
    private final Set<List<String>> outerPaths = new HashSet<>();
    /** What the fields write outside of rows into every item of an array. */
    private final List<Write> broadcasts = new ArrayList<>();
    private final Map<NewRow, List<Write>> newRows = new LinkedHashMap<>();
    /** The fields that write a whole array of records instead of single values in its rows. */
    private final List<Write> tables = new ArrayList<>();
    /** The record in each row of a list or table, or an empty path for a new one, by the path of the array followed by the key of the field. */
    private final Map<List<String>, Map<Integer, List<String>>> shownRows = new LinkedHashMap<>();
    /**
     * The arrays of the tables that share their records with other fields, with the {@link #shownRows} of one of these fields.
     * They tell which records the result contains, because a table writes its rows without marks.
     */
    private final Map<List<String>, Map<Integer, List<String>>> tableRows = new LinkedHashMap<>();
    /** The records of the rows that the lists still have. */
    private final Set<List<String>> shown = new HashSet<>();
    /** The records of the rows that somebody removed from a list, with whether the write may keep them. */
    private final Map<List<String>, Boolean> removed = new LinkedHashMap<>();
    /** The lists whose rows a function has computed. */
    private final Set<String> computedLists = new HashSet<>();
    /**
     * The records and values that these lists decide, with a wildcard for every position. Only the write finds out to which
     * records their rows belong, see {@link ElementDataTransformService#findRowConflicts}.
     */
    private final Set<List<String>> computedPaths = new HashSet<>();
    /** The arrays with the rows of the lists. */
    private final Set<List<String>> arrays = new HashSet<>();
    /** The labels of the fields by the path that they address, with a wildcard for every position. */
    private final Map<List<String>, Set<String>> labels = new HashMap<>();
    private final Set<String> affected = new LinkedHashSet<>();

    /** @param input the field, or {@code null} for the cell of a table, which shows the data as they are */
    private record Write(boolean isReviewed, @Nonnull List<String> path, @Nonnull String label, @Nullable Object value, @Nullable BaseInputElement<?> input) {
        /** Whether the field shows these data as its value. It can round or reformat them, e.g. a time, which is no edit. */
        private boolean shows(@Nullable Object data) {
            return Objects.equals(value, ComparableElementValue.of(data))
                    || input != null && Objects.equals(value, ComparableElementValue.of(input.formatValue(data)));
        }
    }

    /** A row that adds a record to an array. */
    private record NewRow(@Nonnull List<String> arrayPath, @Nonnull String listKey, @Nonnull String rowKey) {
    }

    /**
     * @param path     the path of the record around the inputs, or an empty one for the process data
     * @param newRow   the row that adds the record around the inputs, or {@code null} in an earlier record
     * @param indices  the earlier positions of the rows around the inputs, with -1 for new rows
     * @param listKeys the lists around the inputs
     * @param rowKeys  the rows around the inputs
     */
    private record Scope(boolean isReviewed, boolean isComputed, @Nonnull List<String> path, @Nullable NewRow newRow, @Nonnull List<Integer> indices,
                         @Nonnull List<String> listKeys, @Nonnull List<String> rowKeys, @Nonnull String label) {
        @Nonnull
        private Scope at(@Nonnull List<String> path, @Nullable NewRow newRow) {
            return new Scope(isReviewed, isComputed, path, newRow, indices, listKeys, rowKeys, label);
        }
    }

    DataReviewWriteCheck(@Nonnull Map<String, Object> earlierData) {
        this.earlierData = earlierData;
        markedData = new LinkedHashMap<>();
        earlierData.forEach((key, value) -> markedData.put(key, mark(value, List.of(key), false)));
    }

    /** The earlier data for a second write, whose result {@link #findAffectedFields} compares. */
    @Nonnull
    Map<String, Object> markedData() {
        return markedData;
    }

    @Nullable
    private Object mark(@Nullable Object value, @Nonnull List<String> path, boolean isItem) {
        if (isItem && value != null) {
            earlierItems.add(path);
        }
        if (value instanceof Map<?, ?> map) {
            var copy = new LinkedHashMap<String, Object>();
            map.forEach((key, entry) -> copy.put(String.valueOf(key), mark(entry, append(path, String.valueOf(key)), false)));
            if (isItem) {
                copy.put(EARLIER_PATH, path);
                earlierRecords.put(path, copy);
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            var copy = new ArrayList<Object>();
            list.forEach(item -> copy.add(mark(item, append(path, String.valueOf(copy.size())), true)));
            return copy;
        }
        return value;
    }

    // region Collect what the form writes

    /**
     * Collects what a definition writes.
     *
     * @param isReviewed    whether its rows decide, also about records that the other definition shows as well
     * @param inputs        the inputs of the definition with those of its dynamic structures
     * @param states        their states, which tell which lists are computed
     * @param earlierValues the values on which the rows are based. Rows that the form never showed have no values.
     * @param earlierInputs the inputs of the rows in the earlier values
     */
    void addForm(boolean isReviewed, @Nonnull List<BaseFormElement> inputs, @Nonnull ComputedElementStates states, @Nonnull Map<String, Object> values,
                 @Nonnull AuthoredElementValues earlierValues, @Nonnull List<BaseFormElement> earlierInputs) {
        addComputedLists(states);
        collect(inputs, values, earlierValues, earlierInputs, new Scope(isReviewed, false, List.of(), null, List.of(), List.of(), List.of(), ""));
    }

    private void addComputedLists(@Nonnull ComputedElementStates states) {
        states.forEach((id, state) -> {
            if (state.getValueSource() == EffectiveValueSource.Derived) {
                computedLists.add(id);
            }
            Stream.ofNullable(state.getSubStates()).flatMap(List::stream).forEach(row -> addComputedLists(row.getStates()));
        });
    }

    private void collect(@Nonnull List<BaseFormElement> inputs, @Nonnull Map<String, Object> values,
                         @Nonnull AuthoredElementValues earlierValues, @Nonnull List<BaseFormElement> earlierInputs, @Nonnull Scope scope) {
        for (var input : inputs) {
            if (!(input instanceof BaseInputElement<?> bound) || !values.containsKey(input.getId())) {
                continue;
            }
            var label = (scope.label().isEmpty() ? "" : scope.label() + " › ") + DataReviewForm.label(input);
            var segments = segments(bound);
            var located = segments.isEmpty() ? null : locate(scope, segments);
            if (located != null) {
                addLabel(located.path(), label);
            }
            if (input instanceof ReplicatingContainerLayoutElement list) {
                if (located != null) {
                    arrays.add(located.path());
                }
                collectRows(list, values.get(list.getId()), earlierValues, earlierInputs, scope, located, label);
            } else if (located != null) {
                for (var index = 1; index < located.path().size(); index++) {
                    if (isPosition(located.path().get(index))) {
                        arrays.add(located.path().subList(0, index));
                        addLabel(located.path().subList(0, index), scope.label().isEmpty() ? label : scope.label());
                    }
                }
                if (scope.isComputed()) {
                    computedPaths.add(pattern(located.path()));
                    continue;
                }
                var write = new Write(scope.isReviewed(), located.path(), label, ComparableElementValue.of(values.get(input.getId())), bound);
                if (located.newRow() == null && !located.path().contains(WILDCARD)
                        && (input instanceof TableInputElement || hasRecords(write.value()) || hasRecords(read(earlierData, located.path())))) {
                    tables.add(write);
                } else {
                    addWrite(located.newRow(), write);
                }
            }
        }
    }

    private void addWrite(@Nullable NewRow newRow, @Nonnull Write write) {
        if (newRow != null) {
            newRows.computeIfAbsent(newRow, row -> new ArrayList<>()).add(write);
        } else if (write.path().contains(WILDCARD)) {
            broadcasts.add(write);
        } else {
            writes.computeIfAbsent(write.path(), path -> new ArrayList<>()).add(write);
            for (var size = 1; size < write.path().size(); size++) {
                outerPaths.add(write.path().subList(0, size));
            }
        }
    }

    private static boolean hasRecords(@Nullable Object value) {
        return value instanceof List<?> items && items.stream().anyMatch(Map.class::isInstance);
    }

    /** Checks a table by row if other fields use its records as well, and as a single value otherwise. */
    private void addTables() {
        var sharedTables = tables.stream().filter(table -> {
            // Nobody can edit the rows of a locked computed table, so its value only counts as a whole.
            if (Boolean.TRUE.equals(table.input().getDisabled()) && table.input().getValue() != null) return false;
            var size = table.path().size();
            return Stream.concat(arrays.stream(), removed.keySet().stream()).anyMatch(path -> path.size() >= size && matches(path.subList(0, size), table.path()))
                    || tables.stream().filter(other -> other != table && other.input() instanceof TableInputElement).anyMatch(other -> prefixes(table.path()).anyMatch(other.path()::equals));
        }).toList();
        tables.forEach(table -> {
            if (sharedTables.contains(table)) {
                addTableRows(table);
            } else {
                addWrite(null, table);
            }
        });
    }

    private void addTableRows(@Nonnull Write table) {
        var arrayPath = table.path();
        arrays.add(arrayPath);
        var columns = table.input() instanceof TableInputElement input ? input.getFields().stream().map(TableInputElementColumn::getKey).toList() : List.<String>of();
        var items = DataReviewPart.items(table.value());
        var recordPaths = findRecords(table, items, columns);
        for (var index = 0; index < items.size(); index++) {
            var recordPath = recordPaths.get(index);
            var newRow = recordPath.isEmpty() ? new NewRow(arrayPath, table.input().getId(), "#" + index) : null;
            var path = recordPath.isEmpty() ? append(arrayPath, NEW_ROW) : recordPath;
            var row = DataReviewPart.entries(items.get(index));
            var record = recordPath.isEmpty() ? Map.of() : DataReviewPart.entries(ComparableElementValue.of(read(earlierData, path)));
            Stream.concat(columns.stream(), row.keySet().stream().map(String::valueOf)).distinct().forEach(key -> {
                var value = row.get(key);
                // A table does not show objects and lists in its rows, so they only count as its value if they differ.
                if (!(value instanceof Map || value instanceof List) || !value.equals(record.get(key))) {
                    addWrite(newRow, new Write(table.isReviewed(), append(path, key), table.label(), value, null));
                }
            });
        }
        recordsIn(arrayPath).filter(path -> !recordPaths.contains(path)).forEach(path -> removed.put(path, false));
        var records = IntStream.range(0, items.size()).boxed().collect(Collectors.toMap(Function.identity(), recordPaths::get, (first, second) -> first, TreeMap::new));
        shownRows.put(append(arrayPath, table.input().getId()), records);
        tableRows.put(arrayPath, records);
    }

    /**
     * Finds the record of each row in a table, or an empty path for a new row. The rows have no IDs, but they keep the values
     * that the table does not show. Without such values, only the visible ones and the place can tell.
     */
    @Nonnull
    private List<List<String>> findRecords(@Nonnull Write table, @Nonnull List<Object> rows, @Nonnull List<String> columns) {
        var records = DataReviewPart.items(ComparableElementValue.of(read(earlierData, table.path())));
        var origins = DataReviewPart.origins(records, rows);
        var recordPaths = new ArrayList<List<String>>();
        for (var index = 0; index < rows.size(); index++) {
            var path = append(table.path(), String.valueOf(origins[index]));
            var isKnown = earlierRecords.containsKey(path) && hiddenValues(records.get(origins[index]), columns).equals(hiddenValues(rows.get(index), columns))
                    // Somebody can also have replaced the row by a new one in its place.
                    && !(removed.containsKey(path) && Collections.disjoint(DataReviewPart.entries(records.get(origins[index])).entrySet(), DataReviewPart.entries(rows.get(index)).entrySet()));
            recordPaths.add(isKnown ? path : List.of());
        }
        // A row can be moved and edited at once.
        for (var index = 0; index < rows.size(); index++) {
            var hiddenValues = hiddenValues(rows.get(index), columns);
            if (recordPaths.get(index).isEmpty() && !hiddenValues.isEmpty()) {
                recordPaths.set(index, recordsIn(table.path())
                        .filter(path -> !recordPaths.contains(path) && hiddenValues.equals(hiddenValues(records.get(Integer.parseInt(path.getLast())), columns)))
                        .findFirst().orElse(List.of()));
            }
        }
        return recordPaths;
    }

    @Nonnull
    private static Map<?, ?> hiddenValues(@Nonnull Object row, @Nonnull List<String> columns) {
        var values = new HashMap<>(DataReviewPart.entries(row));
        columns.forEach(values::remove);
        return values;
    }

    /** The paths of the earlier records in an array, in their order. */
    @Nonnull
    private Stream<List<String>> recordsIn(@Nonnull List<String> arrayPath) {
        return earlierRecords.keySet().stream().filter(path -> path.size() == arrayPath.size() + 1 && path.subList(0, arrayPath.size()).equals(arrayPath));
    }

    /** @param located the array of a list with its own data key, or {@code null} */
    private void collectRows(@Nonnull ReplicatingContainerLayoutElement list, @Nullable Object value,
                             @Nonnull AuthoredElementValues earlierValues, @Nonnull List<BaseFormElement> earlierInputs,
                             @Nonnull Scope scope, @Nullable Scope located, @Nonnull String label) {
        var earlierList = earlierInputs.stream()
                .filter(earlier -> earlier.getId().equals(list.getId()))
                .filter(ReplicatingContainerLayoutElement.class::isInstance)
                .map(ReplicatingContainerLayoutElement.class::cast)
                .findFirst().orElse(list);
        var earlierRows = Objects.requireNonNullElse(
                ReplicatingContainerLayoutElement._formatValue(earlierValues.getLiteral(list.getId())), List.<ReplicatingContainerLayoutElementValue>of());
        var isComputed = scope.isComputed() || computedLists.contains(list.getId());
        var openIndices = new LinkedHashSet<Integer>();
        for (var index = 0; index < earlierRows.size(); index++) {
            openIndices.add(index);
        }
        var listKey = (scope.rowKeys().isEmpty() ? "" : scope.rowKeys().getLast() + "/") + list.getId();
        var rows = DataReviewForm.rows(value);
        for (var position = 0; position < rows.size(); position++) {
            var row = rows.get(position);
            var index = openIndices.stream()
                    .filter(open -> !isComputed && row.getId() != null && row.getId().equals(earlierRows.get(open).getId()))
                    .findFirst().orElse(-1);
            openIndices.remove(index);
            var rowScope = rowScope(scope, isComputed, located, index, listKey, position, label);
            if (row.getValues() != null) {
                var earlierRowValues = index < 0 ? null : earlierRows.get(index).getValues();
                collect(list.getRowChildren(row.getId()), row.getValues(), earlierRowValues == null ? new AuthoredElementValues() : earlierRowValues,
                        index < 0 ? List.of() : earlierList.getRowChildren(row.getId()), rowScope);
            }
        }
        // Nobody has seen a row without values, so it was not removed either.
        openIndices.removeIf(index -> earlierRows.get(index).getValues() == null);
        for (var index : openIndices) {
            var rowScope = rowScope(scope, isComputed, located, index, listKey, -1, label);
            if (located != null) {
                addRemoved(rowScope, rowScope.path());
            } else {
                collectRemovedRecords(earlierList.writableChildren(), rowScope, rowScope.indices().size());
            }
        }
    }

    @Nonnull
    private Scope rowScope(@Nonnull Scope scope, boolean isComputed, @Nullable Scope located, int index, @Nonnull String listKey, int position, @Nonnull String label) {
        var row = new Scope(scope.isReviewed(), isComputed, scope.path(), scope.newRow(), append(scope.indices(), index), append(scope.listKeys(), listKey),
                append(scope.rowKeys(), listKey + "#" + position), label);
        return located == null ? row : enterRow(row.at(located.path(), located.newRow()), row.indices().size() - 1, position >= 0);
    }

    /** A row of a list without its own data key has a record in each array that the fields in the rows address. */
    private void collectRemovedRecords(@Nonnull List<BaseFormElement> inputs, @Nonnull Scope rowScope, int depth) {
        for (var input : inputs) {
            if (!(input instanceof BaseInputElement<?> bound)) {
                continue;
            }
            var segments = segments(bound);
            var end = -1;
            for (var wildcards = 0; wildcards < depth && end < segments.size(); wildcards++) {
                end++;
                while (end < segments.size() && !WILDCARD.equals(segments.get(end))) {
                    end++;
                }
            }
            if (end < segments.size() && !segments.isEmpty()) {
                addRemoved(rowScope, locate(rowScope, segments.subList(0, end + 1), false).path());
            } else if (segments.isEmpty() && input instanceof ReplicatingContainerLayoutElement list) {
                collectRemovedRecords(list.writableChildren(), rowScope, depth);
            }
        }
    }

    private void addRemoved(@Nonnull Scope scope, @Nonnull List<String> path) {
        if (scope.isComputed()) {
            computedPaths.add(pattern(path));
        } else {
            removed.merge(path, !scope.isReviewed(), Boolean::logicalAnd);
        }
        // A list without rows has no fields that name its arrays.
        addLabel(path.subList(0, path.size() - 1), scope.label());
    }

    @Nonnull
    private Scope locate(@Nonnull Scope scope, @Nonnull List<String> segments) {
        return locate(scope, segments, true);
    }

    /** Finds the path that a data key addresses in the earlier data. */
    @Nonnull
    private Scope locate(@Nonnull Scope scope, @Nonnull List<String> segments, boolean isShown) {
        var located = scope;
        var depth = 0;
        for (var segment : segments) {
            located = WILDCARD.equals(segment) && depth < scope.indices().size()
                    ? enterRow(located, depth++, isShown)
                    : located.at(append(located.path(), segment), located.newRow());
        }
        return located;
    }

    @Nonnull
    private Scope enterRow(@Nonnull Scope scope, int depth, boolean isShown) {
        var path = append(scope.path(), String.valueOf(scope.indices().get(depth)));
        var newRow = scope.newRow();
        if (isShown && newRow == null) {
            var rowKey = scope.rowKeys().get(depth);
            shownRows.computeIfAbsent(append(scope.path(), scope.listKeys().get(depth)), key -> new TreeMap<>())
                    .put(Integer.valueOf(rowKey.substring(rowKey.lastIndexOf('#') + 1)), earlierItems.contains(path) ? path : List.of());
        }
        if (newRow != null || !earlierItems.contains(path)) {
            newRow = newRow != null ? newRow : new NewRow(scope.path(), scope.listKeys().get(depth), scope.rowKeys().get(depth));
            path = append(scope.path(), NEW_ROW);
        } else if (isShown) {
            shown.add(path);
        }
        return scope.at(path, newRow);
    }

    @Nonnull
    private static List<String> segments(@Nonnull BaseInputElement<?> input) {
        return StringUtils.isNullOrEmpty(input.getDestinationKey()) ? List.of()
                : ProcessDataValueUtils.parseDestinationKeySegments(input.getDestinationKey(), true);
    }

    // endregion

    // region Compare

    /**
     * Finds the fields whose data the write would lose or change without somebody having removed or edited them.
     *
     * @param writtenData the result of a write to the {@link #markedData}
     */
    @Nonnull
    Set<String> findAffectedFields(@Nonnull Map<String, Object> writtenData) {
        addTables();
        compareAll(writtenData);
        // Any other field can have decided which record is in which row, so the result is complete if it is so for one of them.
        for (var arrayPath : List.copyOf(tableRows.keySet())) {
            for (var shown : shownRows.entrySet()) {
                if (affected.isEmpty()) {
                    return affected;
                }
                if (shown.getKey().subList(0, shown.getKey().size() - 1).equals(arrayPath)) {
                    var lastAffected = List.copyOf(affected);
                    var lastRows = tableRows.put(arrayPath, shown.getValue());
                    compareAll(writtenData);
                    if (affected.size() >= lastAffected.size()) {
                        tableRows.put(arrayPath, lastRows);
                        affected.clear();
                        affected.addAll(lastAffected);
                    }
                }
            }
        }
        return affected;
    }

    private void compareAll(@Nonnull Map<String, Object> writtenData) {
        affected.clear();
        var written = JsonMapperFactory.Utils.convertToMapPreservingNulls(writtenData);
        markTableRows(written);
        var records = new HashMap<List<String>, Map<?, ?>>();
        collectRecords(written, records);

        compareEntries(markedData, written, List.of());
        earlierRecords.forEach((path, record) -> {
            if (records.get(path) instanceof Map<?, ?> writtenRecord) {
                compareEntries(record, writtenRecord, path);
            } else if (prefixes(path).noneMatch(prefix -> removed.containsKey(prefix) || computedPaths.contains(pattern(prefix)) || !writesAt(prefix).isEmpty())) {
                affect(path);
            }
        });
        removed.forEach((path, canStay) -> {
            if (records.containsKey(path) && !(canStay && shown.contains(path) && !tableRows.containsKey(path.subList(0, path.size() - 1)))) {
                affect(path);
            }
        });
        shownRows.forEach((key, paths) -> {
            var arrayPath = key.subList(0, key.size() - 1);
            var order = paths.values().stream().filter(path -> !path.isEmpty()).map(List::getLast).toList();
            // Another field can undo a move without changing any value.
            if (tableRows.containsKey(arrayPath) && DataReviewForm.hasOtherOrder(order, recordsIn(arrayPath).map(List::getLast).toList())
                    && DataReviewForm.hasOtherOrder(order, writtenItems(written, records, arrayPath).stream().map(DataReviewWriteCheck::earlierPath).filter(Objects::nonNull).map(List::getLast).toList())) {
                affect(arrayPath);
            }
        });
        writes.values().stream().flatMap(List::stream).forEach(write -> {
            var record = nearestRecord(write.path());
            var path = write.path().subList(record == null ? 0 : record.size(), write.path().size());
            // Either the value was not written, or somebody edited a row that somebody else removed in another list.
            var isEdited = record != null && !write.shows(read(earlierRecords.get(record), path));
            var isMissing = record == null || records.containsKey(record)
                    ? write.value() != null && read(record == null ? written : records.get(record), path) == null
                    && (isEdited && isInTable(write.path()) || writesAt(write.path()).stream().allMatch(other -> other.value() != null))
                    : isEdited;
            if (isMissing) {
                affect(List.of(write), write.path());
            }
        });
        compareNewRows(written, records);
    }

    /** A table writes its rows without marks, so they get them afterwards. */
    private void markTableRows(@Nonnull Map<String, Object> written) {
        // A table can be inside the row of another one.
        tableRows.entrySet().stream().sorted(Comparator.comparingInt(entry -> entry.getKey().size())).forEach(entry -> {
            var records = new HashMap<List<String>, Map<?, ?>>();
            collectRecords(written, records);
            var items = writtenItems(written, records, entry.getKey());
            entry.getValue().forEach((index, path) -> {
                if (index < items.size() && !path.isEmpty()) {
                    markLike(items.get(index), read(markedData, path));
                }
            });
        });
    }

    /** Marks a record like the earlier one, also the records inside it, which a table leaves in their place. */
    @SuppressWarnings("unchecked")
    private static void markLike(@Nullable Object written, @Nullable Object marked) {
        if (written instanceof Map<?, ?> map && marked instanceof Map<?, ?> markedMap) {
            if (markedMap.containsKey(EARLIER_PATH)) {
                ((Map<String, Object>) map).put(EARLIER_PATH, markedMap.get(EARLIER_PATH));
            }
            markedMap.forEach((key, value) -> markLike(map.get(key), value));
        } else if (written instanceof List<?> items && marked instanceof List<?> markedItems) {
            for (var index = 0; index < items.size() && index < markedItems.size(); index++) {
                markLike(items.get(index), markedItems.get(index));
            }
        }
    }

    /** The items of an array in the result, where the records around it can have other positions than before. */
    @Nonnull
    private List<?> writtenItems(@Nonnull Map<String, Object> written, @Nonnull Map<List<String>, Map<?, ?>> records, @Nonnull List<String> arrayPath) {
        var record = nearestRecord(arrayPath);
        return read(record == null ? written : records.get(record), arrayPath.subList(record == null ? 0 : record.size(), arrayPath.size()))
                instanceof List<?> items ? items : List.of();
    }

    /** The path from the mark of a record, or {@code null} without one. */
    @Nullable
    private static List<String> earlierPath(@Nullable Object item) {
        return item instanceof Map<?, ?> map && map.get(EARLIER_PATH) instanceof List<?> path ? path.stream().map(String::valueOf).toList() : null;
    }

    private void collectRecords(@Nullable Object value, @Nonnull Map<List<String>, Map<?, ?>> records) {
        if (value instanceof Map<?, ?> map) {
            var earlierPath = earlierPath(map);
            if (earlierPath != null && records.put(earlierPath, map) != null) {
                affect(earlierPath);
            }
            map.values().forEach(entry -> collectRecords(entry, records));
        } else if (value instanceof List<?> list) {
            list.forEach(item -> collectRecords(item, records));
        }
    }

    private void compareEntries(@Nonnull Map<?, ?> earlier, @Nonnull Map<?, ?> written, @Nonnull List<String> path) {
        Stream.concat(earlier.keySet().stream(), written.keySet().stream()).distinct().filter(key -> !EARLIER_PATH.equals(key))
                .forEach(key -> compare(earlier.get(key), written.get(key), append(path, String.valueOf(key))));
    }

    private void compare(@Nullable Object earlier, @Nullable Object written, @Nonnull List<String> path) {
        var fields = writesAt(path);
        if (!fields.isEmpty()) {
            // Several fields can have the same data key. The reviewed data win over the internal information, but nobody
            // would notice that one reviewed field undoes the correction of another one. In the records of a table, this also
            // applies to the internal information. Fields can also address parts of the value.
            if (!outerPaths.contains(path) && (fields.stream().noneMatch(field -> field.shows(written))
                    || fields.stream().anyMatch(field -> (field.isReviewed() || isInTable(path)) && !field.shows(written) && !field.shows(earlier)))) {
                affect(fields, path);
            }
        } else if (computedPaths.contains(pattern(path))) {
            // The function has computed the value.
            return;
        } else if (earlier instanceof Map<?, ?> || written instanceof Map<?, ?>) {
            compareEntries(earlier instanceof Map<?, ?> map ? map : Map.of(), written instanceof Map<?, ?> map ? map : Map.of(), path);
        } else if (earlier instanceof List<?> list && list.stream().noneMatch(Map.class::isInstance)) {
            compareItems(list, written, path);
        } else if (!(earlier instanceof List<?>) && !arrays.contains(path)
                && !Objects.equals(ComparableElementValue.of(earlier), ComparableElementValue.of(written))) {
            affect(path);
        }
    }

    /** Items without fields, such as the texts of a list, cannot be marked. Their values must all be there. */
    private void compareItems(@Nonnull List<?> earlier, @Nullable Object written, @Nonnull List<String> path) {
        var open = new ArrayList<>(ComparableElementValue.of(written) instanceof List<?> items ? items : List.of());
        for (var index = 0; index < earlier.size(); index++) {
            var itemPath = append(path, String.valueOf(index));
            var fields = writesAt(itemPath);
            var expected = fields.isEmpty() ? Stream.of(earlier.get(index)).map(ComparableElementValue::of) : fields.stream().map(Write::value);
            if (!removed.containsKey(itemPath) && !computedPaths.contains(pattern(itemPath)) && expected.noneMatch(value -> value == null || open.remove(value))) {
                affect(itemPath);
            }
        }
    }

    private void compareNewRows(@Nonnull Map<String, Object> written, @Nonnull Map<List<String>, Map<?, ?>> records) {
        var usedItems = new HashMap<List<String>, Set<Integer>>();
        // The keys of the items that new rows fill.
        var knownKeys = new HashMap<List<String>, Set<String>>();
        newRows.forEach((row, writtenFields) -> {
            var fields = writtenFields.stream().filter(field -> field.value() != null).toList();
            if (fields.isEmpty()) {
                return;
            }
            var arrayPath = row.arrayPath();
            var items = writtenItems(written, records, arrayPath);
            // New rows of several lists can be the same record.
            var used = usedItems.computeIfAbsent(append(arrayPath, row.listKey()), key -> new HashSet<>());
            for (var index = 0; index < items.size(); index++) {
                var item = items.get(index);
                if (!used.contains(index) && earlierPath(item) == null && contains(item, fields, arrayPath.size() + 1)) {
                    used.add(index);
                    knownKeys.computeIfAbsent(append(arrayPath, String.valueOf(index)), key -> new HashSet<>())
                            .addAll(fields.stream().map(field -> field.path().get(arrayPath.size() + 1)).toList());
                    return;
                }
            }
            affect(fields, arrayPath);
        });
        findUnknownRecords(written, List.of(), knownKeys);
    }

    /**
     * Other fields can still have the row that somebody removed from a table, and write it into a record that nobody added.
     *
     * @param knownKeys the keys that new rows fill, by the path of the array followed by the place of the item
     */
    private void findUnknownRecords(@Nullable Object value, @Nonnull List<String> path, @Nonnull Map<List<String>, Set<String>> knownKeys) {
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, entry) -> findUnknownRecords(entry, append(path, String.valueOf(key)), knownKeys));
        } else if (value instanceof List<?> items) {
            for (var index = 0; index < items.size(); index++) {
                var item = items.get(index);
                if (earlierPath(item) instanceof List<String> recordPath) {
                    findUnknownRecords(item, recordPath, knownKeys);
                } else if (isInTable(path) && ComparableElementValue.of(item) instanceof Map<?, ?> record
                        && !knownKeys.getOrDefault(append(path, String.valueOf(index)), Set.of()).containsAll(record.keySet())) {
                    affect(path);
                }
            }
        }
    }

    /** @param start the length of the path to the item */
    private static boolean contains(@Nullable Object item, @Nonnull List<Write> fields, int start) {
        return fields.stream().allMatch(field -> {
            var path = field.path().subList(start, field.path().size());
            var values = readAll(item, path).map(ComparableElementValue::of).toList();
            return fields.stream().filter(other -> other.path().equals(field.path())).anyMatch(other -> values.contains(other.value()));
        });
    }

    @Nonnull
    private List<Write> writesAt(@Nonnull List<String> path) {
        return Stream.concat(writes.getOrDefault(path, List.of()).stream(), broadcasts.stream().filter(write -> matches(write.path(), path))).toList();
    }

    /** The longest path of an earlier record that contains the path, or {@code null} outside records. */
    @Nullable
    private List<String> nearestRecord(@Nonnull List<String> path) {
        return prefixes(path).filter(earlierRecords::containsKey).findFirst().orElse(null);
    }

    @Nullable
    private static Object read(@Nullable Object value, @Nonnull List<String> path) {
        return readAll(value, path).filter(Objects::nonNull).findFirst().orElse(null);
    }

    /** The values at a path, which can be several in new rows and for a wildcard. */
    @Nonnull
    private static Stream<Object> readAll(@Nullable Object value, @Nonnull List<String> path) {
        if (path.isEmpty()) {
            return Stream.of(value).filter(Objects::nonNull);
        }
        var segment = path.getFirst();
        var rest = path.subList(1, path.size());
        if (value instanceof Map<?, ?> map) {
            return map.get(segment) == null ? Stream.empty() : readAll(map.get(segment), rest);
        }
        if (!(value instanceof List<?> list)) {
            return Stream.empty();
        }
        if (segment.equals(NEW_ROW) || segment.equals(WILDCARD)) {
            return list.stream().filter(Objects::nonNull).flatMap(item -> readAll(item, rest));
        }
        return isPosition(segment) && Integer.parseInt(segment) < list.size() && list.get(Integer.parseInt(segment)) != null
                ? readAll(list.get(Integer.parseInt(segment)), rest)
                : Stream.empty();
    }

    // endregion

    // region Paths

    /** The path itself and those around it, the longest one first. */
    @Nonnull
    private static Stream<List<String>> prefixes(@Nonnull List<String> path) {
        return IntStream.range(0, path.size()).mapToObj(cut -> path.subList(0, path.size() - cut));
    }

    /** A wildcard addresses every item of the array. */
    private static boolean matches(@Nonnull List<String> wildcardPath, @Nonnull List<String> path) {
        return wildcardPath.size() == path.size() && IntStream.range(0, path.size()).allMatch(index -> wildcardPath.get(index).equals(path.get(index))
                || wildcardPath.get(index).equals(WILDCARD) && isPosition(path.get(index)));
    }

    private void addLabel(@Nonnull List<String> path, @Nonnull String label) {
        labels.computeIfAbsent(pattern(path), key -> new LinkedHashSet<>()).add(label);
    }

    /** Names the fields that address the path or, if there are none, the closest data around it. */
    private void affect(@Nonnull List<String> path) {
        affected.addAll(prefixes(path).map(prefix -> labels.get(pattern(prefix))).filter(Objects::nonNull).findFirst().orElse(Set.of(path.getFirst())));
    }

    /** Whether a table shares the record around the path with other fields. */
    private boolean isInTable(@Nonnull List<String> path) {
        return prefixes(path).anyMatch(tableRows::containsKey);
    }

    /** Names the fields and, if they share the records of a table, all fields of these records, because they contradict each other. */
    private void affect(@Nonnull List<Write> fields, @Nonnull List<String> path) {
        fields.forEach(field -> affected.add(field.label()));
        prefixes(path).filter(tableRows::containsKey).forEach(this::affect);
    }

    @Nonnull
    private static List<String> pattern(@Nonnull List<String> path) {
        return path.stream().map(segment -> isPosition(segment) ? WILDCARD : segment).toList();
    }

    private static boolean isPosition(@Nonnull String segment) {
        return segment.equals(NEW_ROW) || segment.equals(WILDCARD) || segment.chars().allMatch(Character::isDigit) && !segment.isEmpty();
    }

    @Nonnull
    private static <T> List<T> append(@Nonnull List<T> list, @Nonnull T item) {
        var appended = new ArrayList<>(list);
        appended.add(item);
        return List.copyOf(appended);
    }

    // endregion
}
