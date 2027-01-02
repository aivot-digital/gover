package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElementColumn;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewChanges.append;

/**
 * Where the values on one level of a form belong in the process data. The level is the form itself or a row of a list. The
 * data are those with which the turn started, so a row is known wherever somebody moves it.
 */
final class DataReviewScope {
    /** All records of an array, for an input outside of its rows. */
    static final String ALL_RECORDS = "*";
    /** The last step of a path that means the records of an array or a record itself, and not their values. */
    static final String RECORDS = "";

    private final DataReviewChanges.Work work;
    /** The keys and records up to the level. A record is its index in the process data, or an ID if it is new. */
    private final List<Object> path;
    /** The rows around the level from the outside in, which stand for the wildcards in the data keys. */
    private final List<Row> rows;
    /** See {@link #locateByIndex}. The same as the path if no data key around the level contains an index. */
    private final List<Object> indexPath;
    private final Map<ReplicatingContainerLayoutElement, KnownRows> knownRows = new IdentityHashMap<>();

    private DataReviewScope(@Nonnull DataReviewChanges.Work work, @Nonnull List<Object> path, @Nonnull List<Row> rows, @Nonnull List<Object> indexPath) {
        this.work = work;
        this.path = path;
        this.rows = rows;
        this.indexPath = indexPath;
    }

    @Nonnull
    static DataReviewScope of(@Nonnull DataReviewChanges.Work work) {
        return new DataReviewScope(work, List.of(), List.of(), List.of());
    }

    @Nonnull
    List<Object> path() {
        return path;
    }

    /** The path of the value with this data key. It contains {@link #ALL_RECORDS} for each wildcard without a row. */
    @Nonnull
    List<Object> locate(@Nonnull String dataKey) {
        var located = new ArrayList<>(path);
        var level = 0;
        for (var segment : ProcessDataValueUtils.parseDestinationKeySegments(dataKey, true)) {
            located.add(ALL_RECORDS.equals(segment) && level < rows.size() ? record(rows.get(level++), located)
                    : segment.matches("\\d+") ? work.recordAt(located, Integer.parseInt(segment))
                    : segment);
        }
        return List.copyOf(located);
    }

    /** After how many steps the path of a data key reaches an array. */
    @Nonnull
    List<Integer> arraysIn(@Nonnull String dataKey) {
        var segments = ProcessDataValueUtils.parseDestinationKeySegments(dataKey, true);
        return IntStream.range(0, segments.size()).filter(index -> segments.get(index).matches("\\*|\\d+")).map(index -> path.size() + index).boxed().toList();
    }

    /**
     * The path with the index that a data key names instead of the record there, for example {@code people, [2], name}. It
     * finds the input again after another record got this index. {@link #ALL_RECORDS} stands for the rows in such a record.
     *
     * @return {@code null} without an index
     */
    @Nullable
    List<Object> locateByIndex(@Nonnull String dataKey) {
        var located = locate(dataKey);
        var byIndex = new ArrayList<>(indexPath);
        for (var segment : ProcessDataValueUtils.parseDestinationKeySegments(dataKey, true)) {
            var isInIndex = !byIndex.equals(located.subList(0, byIndex.size()));
            byIndex.add(segment.matches("\\d+") ? "[" + segment + "]" : isInIndex && segment.equals(ALL_RECORDS) ? ALL_RECORDS : located.get(byIndex.size()));
        }
        return byIndex.equals(located) ? null : List.copyOf(byIndex);
    }

    /** Whether one path is the same as the other one or a part of it. {@link #ALL_RECORDS} stands for any record. */
    static boolean overlaps(@Nonnull List<Object> first, @Nonnull List<Object> second) {
        return IntStream.range(0, Math.min(first.size(), second.size())).allMatch(index -> first.get(index).equals(second.get(index))
                || Stream.of(first, second).anyMatch(path -> path.get(index).equals(ALL_RECORDS)) && Stream.of(first, second).noneMatch(path -> path.get(index).equals(RECORDS)));
    }

    /**
     * @param earlierList the list as it was before an edit, whose rows can belong to other arrays, or {@code null}
     * @param rowId       the ID of the row, or {@code null} if it shows no record of the process data
     * @param position    names a row without an ID
     */
    @Nonnull
    DataReviewScope row(@Nonnull ReplicatingContainerLayoutElement list, @Nullable ReplicatingContainerLayoutElement earlierList,
                        @Nullable String rowId, int position) {
        var lists = (earlierList == null ? List.of(list) : List.of(list, earlierList)).stream().map(this::knownRows).toList();
        var arrays = lists.stream().flatMap(known -> known.arrays().keySet().stream()).collect(Collectors.toSet());
        var id = rowId == null ? "#" + position : rowId;
        var known = rowId == null ? null : lists.stream().flatMap(rowsOfList -> rowsOfList.rows().stream()).filter(row -> row.id().equals(rowId)).findFirst().orElse(null);
        return inRow(list, known == null ? new Row(id, -1, null, rowPath(list, id), arrays) : new Row(id, known.position(), known.index(), known.path(), arrays));
    }

    @Nonnull
    private DataReviewScope inRow(@Nonnull ReplicatingContainerLayoutElement list, @Nonnull Row row) {
        var rowPath = path;
        var rowIndexPath = indexPath;
        if (StringUtils.isNotNullOrEmpty(list.getDestinationKey())) {
            var array = locate(list.getDestinationKey());
            var arrayByIndex = locateByIndex(list.getDestinationKey());
            rowPath = append(array, record(row, array));
            rowIndexPath = arrayByIndex == null ? rowPath : append(arrayByIndex, ALL_RECORDS);
        }
        return new DataReviewScope(work, rowPath, Stream.concat(rows.stream(), Stream.of(row)).toList(), rowIndexPath);
    }

    /** What is at this path, or {@code null} without such a value. */
    @Nullable
    static Object valueAt(@Nullable Object data, @Nonnull List<Object> path) {
        var value = data;
        for (var step : path) {
            value = value instanceof List<?> list ? step instanceof Integer index && index < list.size() ? list.get(index) : null
                    : value instanceof Map<?, ?> map ? map.get(step.toString())
                    : null;
        }
        return value;
    }

    /** The record of an array that the innermost row shows. */
    @Nonnull
    Object record(@Nonnull List<Object> array) {
        return record(rows.getLast(), array);
    }

    /** Whether the innermost row shows no record of the process data. */
    boolean isAddedRow() {
        return rows.getLast().index() == null;
    }

    /** Whether somebody added the innermost row in this turn. */
    boolean isNewRow() {
        return rows.getLast().position() < 0 && rows.getLast().index() == null;
    }

    /** The record that a row shows in an array, or the ID of the row if it is new there. */
    @Nonnull
    private Object record(@Nonnull Row row, @Nonnull List<Object> array) {
        var records = work.records(array);
        if (row.position() >= 0 && row.arrays().contains(array)) {
            return row.position() < records.size() ? records.get(row.position()) : row.id();
        }
        // A summary can show another array next to the one that the list writes.
        return row.index() != null && records.contains(row.index()) ? row.index() : row.id();
    }

    /**
     * The arrays that the rows of a list write. A list without its own array writes those that the fields in its rows address.
     */
    @Nonnull
    Map<List<Object>, Array> arrays(@Nonnull ReplicatingContainerLayoutElement list) {
        return knownRows(list).arrays();
    }

    @Nonnull
    private Map<List<Object>, Array> findArrays(@Nonnull ReplicatingContainerLayoutElement list,
                                                @Nonnull Function<ReplicatingContainerLayoutElement, List<BaseFormElement>> childrenOf) {
        var arrays = new LinkedHashMap<List<Object>, Array>();
        if (StringUtils.isNotNullOrEmpty(list.getDestinationKey())) {
            arrays.put(locate(list.getDestinationKey()), new Array(false, arraysIn(list.getDestinationKey())));
        } else {
            collectArrays(childrenOf.apply(list), childrenOf, arrays);
        }
        return arrays;
    }

    private void collectArrays(@Nonnull List<BaseFormElement> children, @Nonnull Function<ReplicatingContainerLayoutElement, List<BaseFormElement>> childrenOf,
                               @Nonnull Map<List<Object>, Array> arrays) {
        for (var child : children) {
            if (child instanceof BaseInputElement<?> input && StringUtils.isNotNullOrEmpty(input.getDestinationKey())) {
                var located = locate(input.getDestinationKey());
                var index = located.indexOf(ALL_RECORDS);
                if (index >= 0) {
                    var arraysAround = arraysIn(input.getDestinationKey()).stream().filter(step -> step < index).toList();
                    arrays.merge(located.subList(0, index), new Array(index == located.size() - 1, arraysAround), Array::merge);
                }
            } else if (child instanceof ReplicatingContainerLayoutElement list) {
                collectArrays(childrenOf.apply(list), childrenOf, arrays);
            }
        }
    }

    @Nonnull
    private KnownRows knownRows(@Nonnull ReplicatingContainerLayoutElement list) {
        var known = knownRows.get(list);
        if (known == null) {
            var arrays = findArrays(list, ReplicatingContainerLayoutElement::writableChildren);
            known = new KnownRows(arrays, findRows(list, arrays.keySet()));
            knownRows.put(list, known);
        }
        return known;
    }

    /** The rows that a list shows when the turn starts. */
    @Nonnull
    private List<Row> findRows(@Nonnull ReplicatingContainerLayoutElement list, @Nonnull Set<List<Object>> arrays) {
        var found = new ArrayList<Row>();
        var ids = new HashSet<String>();
        var count = arrays.stream().mapToInt(array -> work.records(array).size()).max().orElse(0);
        for (var position = 0; position < count; position++) {
            var place = position;
            var records = arrays.stream().map(work::records).filter(all -> place < all.size()).map(all -> all.get(place)).toList();
            var index = records.stream().filter(Integer.class::isInstance).map(Integer.class::cast).findFirst().orElse(null);
            var rowPath = rowPath(list, index == null ? records.getFirst() : index);
            var id = index == null ? records.getFirst().toString() : AuthoredInputValueService.rowId(rowPath);
            if (!ids.add(id)) {
                // Arrays of different lengths can show the same record next to different ones.
                id = AuthoredInputValueService.rowId(rowPath(list, records));
                ids.add(id);
            }
            found.add(new Row(id, position, index, rowPath, arrays));
        }
        // Summaries and the placeholders of a dynamic structure can address further records. They follow the rows that the list writes.
        for (var array : findArrays(list, ReplicatingContainerLayoutElement::getChildren).keySet()) {
            for (var record : arrays.contains(array) ? List.of() : work.records(array)) {
                var rowPath = rowPath(list, record);
                var id = record instanceof Integer ? AuthoredInputValueService.rowId(rowPath) : record.toString();
                if (arrays.stream().noneMatch(written -> work.isStored(written, record)) && found.stream().noneMatch(row -> record.equals(row.index())) && ids.add(id)) {
                    found.add(new Row(id, -1, record instanceof Integer index ? index : null, rowPath, arrays));
                }
            }
        }
        return found;
    }

    /** See {@link AuthoredInputValueService#rowPath}, which only knows the indexes of rows. */
    @Nonnull
    private String rowPath(@Nonnull ReplicatingContainerLayoutElement list, @Nonnull Object record) {
        return (rows.isEmpty() ? "" : rows.getLast().path()) + list.getId() + "/" + record + "/";
    }

    /**
     * What the inputs of this level show when the turn starts. Inputs without such a value are missing. The result goes to
     * the browser, also to the one of the participant, so it only contains what the inputs show and no other stored data.
     */
    @Nonnull
    AuthoredElementValues values(@Nonnull List<BaseFormElement> inputs) {
        var values = new AuthoredElementValues();
        for (var element : inputs) {
            if (element instanceof ReplicatingContainerLayoutElement list) {
                putRows(values, list);
            } else if (element instanceof BaseInputElement<?> input && StringUtils.isNotNullOrEmpty(input.getDestinationKey())
                    && work.find(locate(input.getDestinationKey())) instanceof List<Object> found) {
                var value = work.valueAt(found);
                values.putLiteral(input.getId(), input instanceof TableInputElement table ? tableRows(table, found, value)
                        : value instanceof Map || value instanceof List ? DataReviewState.toJsonValue(input.formatValue(value))
                        : value);
            }
        }
        return values;
    }

    /**
     * What the inputs of a form and the rows in them show, also if it has no value in the data yet. An array or a record
     * itself has the last step {@link #RECORDS}. Inputs without a data key are missing.
     *
     * @return the paths by the key in the review, which is the one of an input or a row
     */
    @Nonnull
    Map<String, List<List<Object>>> shownPaths(@Nonnull GroupLayoutElement definition, @Nonnull ComputedElementStates states) {
        var shownPaths = new LinkedHashMap<String, List<List<Object>>>();
        collectShownPaths(ElementStreamUtils.collectRuntimeInputs(definition, states).getChildren(), states, "", shownPaths);
        return shownPaths;
    }

    private void collectShownPaths(@Nonnull List<BaseFormElement> inputs, @Nonnull ComputedElementStates states, @Nonnull String keyPrefix,
                                   @Nonnull Map<String, List<List<Object>>> shownPaths) {
        for (var element : inputs) {
            if (!(element instanceof BaseInputElement<?> input) || !DataReviewForm.isVisible(input, states)) {
                continue;
            }
            var key = keyPrefix + input.getId();
            if (input instanceof ReplicatingContainerLayoutElement list) {
                var arrays = arrays(list).keySet();
                shownPaths.put(key, arrays.stream().flatMap(array -> Stream.of(append(array, RECORDS), append(append(array, ALL_RECORDS), RECORDS))).toList());
                var position = new AtomicInteger();
                DataReviewForm.forEachRow(list, key, states, (row, rowKey) -> {
                    var scope = row(list, null, row.getId(), position.getAndIncrement());
                    shownPaths.put(rowKey.substring(0, rowKey.length() - 1), arrays.stream().map(array -> append(append(array, scope.record(array)), RECORDS)).toList());
                    scope.collectShownPaths(list.getRowChildren(row.getId()), row.getStates(), rowKey, shownPaths);
                });
            } else if (StringUtils.isNotNullOrEmpty(input.getDestinationKey())) {
                var located = locate(input.getDestinationKey());
                shownPaths.put(key, input instanceof TableInputElement table
                        ? Stream.concat(Stream.of(append(located, RECORDS)), Stream.concat(Stream.of(RECORDS), columns(table).stream()).map(column -> append(append(located, ALL_RECORDS), column))).toList()
                        : List.of(located));
            }
        }
    }

    private void putRows(@Nonnull AuthoredElementValues values, @Nonnull ReplicatingContainerLayoutElement list) {
        var known = knownRows(list);
        if (StringUtils.isNotNullOrEmpty(list.getDestinationKey())) {
            var found = work.find(locate(list.getDestinationKey()));
            if (found == null) {
                return;
            }
            if (!(work.valueAt(found) instanceof List)) {
                values.putLiteral(list.getId(), null);
                return;
            }
        } else if (known.rows().isEmpty() && known.arrays().keySet().stream().noneMatch(work.orders()::containsKey)) {
            // A default only fills a list that nobody emptied.
            return;
        }
        values.putLiteral(list.getId(), known.rows().stream()
                .map(row -> new ReplicatingContainerLayoutElementValue().setId(row.id()).setValues(inRow(list, row).values(list.getRowChildren(row.id()))))
                .collect(Collectors.toCollection(ArrayList::new)));
    }

    @Nullable
    private Object tableRows(@Nonnull TableInputElement table, @Nonnull List<Object> array, @Nullable Object value) {
        if (!(value instanceof List<?> items)) {
            return null;
        }
        var records = work.records(array);
        var rows = new ArrayList<>();
        for (var index = 0; index < items.size(); index++) {
            if (items.get(index) instanceof Map<?, ?> item) {
                var row = new LinkedHashMap<String, Object>();
                columns(table).stream().filter(item::containsKey).forEach(column -> row.put(column, cellValue(item.get(column))));
                row.put(TableInputElement.RECORD_KEY, recordKey(append(array, records.get(index))));
                rows.add(row);
            }
        }
        return rows;
    }

    @Nonnull
    static List<String> columns(@Nonnull TableInputElement table) {
        return Stream.ofNullable(table.getFields()).flatMap(List::stream).map(TableInputElementColumn::getKey).filter(Objects::nonNull).distinct().toList();
    }

    /** What a cell shows of a stored value. It cannot show an object, which can contain data that nobody configured. */
    @Nullable
    static Object cellValue(@Nullable Object stored) {
        return stored instanceof Map || stored instanceof List ? null : stored;
    }

    /** The name of a record in the rows of a table, see {@link TableInputElement#RECORD_KEY}. An ID that looks like an index starts with "~2". */
    @Nonnull
    static String recordKey(@Nonnull List<Object> record) {
        return record.stream().map(step -> "/" + (step instanceof String id && id.matches("\\d+") ? "~2" + id : step.toString().replace("~", "~0").replace("/", "~1")))
                .collect(Collectors.joining());
    }

    static boolean isRecordOf(@Nonnull List<Object> array, @Nullable Object recordKey) {
        var prefix = recordKey(array) + "/";
        return recordKey instanceof String key && key.startsWith(prefix) && key.indexOf('/', prefix.length()) < 0;
    }

    /** The record with this name as a step of a path. */
    @Nonnull
    static Object record(@Nonnull Object recordKey) {
        var record = recordKey.toString().substring(recordKey.toString().lastIndexOf('/') + 1);
        return record.matches("\\d{1,9}") ? (Object) Integer.valueOf(record) : record.replace("~2", "").replace("~1", "/").replace("~0", "~");
    }

    /** Whether the record is in the process data and not a new one. */
    static boolean isStored(@Nonnull Object recordKey) {
        return record(recordKey) instanceof Integer;
    }

    /** Whether a browser can have given this ID to a new row. Others could look like a part of a path. */
    static boolean isNewId(@Nullable String id) {
        return id != null && id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    }

    /**
     * @param isScalar whether the records are single values
     * @param arrays   after how many steps the path reaches another array around this one
     */
    record Array(boolean isScalar, @Nonnull List<Integer> arrays) {
        @Nonnull
        Array merge(@Nonnull Array other) {
            return new Array(isScalar && other.isScalar, arrays);
        }
    }

    private record KnownRows(@Nonnull Map<List<Object>, Array> arrays, @Nonnull List<Row> rows) {
    }

    /**
     * A row of a list. Its ID belongs to its record, so it stays the same in all rounds.
     *
     * @param position where the row is in the arrays that the list writes, or -1 if it is in none of them yet
     * @param index    the record of the process data to which its ID belongs, or {@code null} for a new one
     * @param path     the path of the row in the form, which starts with the one of the row around its list
     * @param arrays   the arrays that the list writes
     */
    private record Row(@Nonnull String id, int position, @Nullable Integer index, @Nonnull String path, @Nonnull Set<List<Object>> arrays) {
    }
}
