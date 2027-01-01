package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Where the values on one level of a form belong in the process data. The level is the form itself or a row of a list.
 *
 * @param processData the process data, which do not change while the review runs
 * @param path        the keys and records up to the level. A record is its index in the process data, or an ID if it is new.
 * @param rows        the rows around the level from the outside in, which stand for the wildcards in the data keys
 */
record DataReviewScope(@Nonnull Map<String, Object> processData, @Nonnull List<Object> path, @Nonnull List<Row> rows) {
    /** All records of an array, for an input outside of its rows. */
    static final String ALL_RECORDS = "*";

    @Nonnull
    static DataReviewScope of(@Nonnull Map<String, Object> processData) {
        return new DataReviewScope(processData, List.of(), List.of());
    }

    /** The path of the value with this data key. It contains {@link #ALL_RECORDS} for each wildcard without a row. */
    @Nonnull
    List<Object> locate(@Nonnull String dataKey) {
        var located = new ArrayList<>(path);
        var level = 0;
        for (var segment : ProcessDataValueUtils.parseDestinationKeySegments(dataKey, true)) {
            located.add(ALL_RECORDS.equals(segment) && level < rows.size() ? rows.get(level++).record(size(processData, located))
                    : segment.matches("\\d+") ? (Object) Integer.valueOf(segment)
                    : segment);
        }
        return List.copyOf(located);
    }

    /**
     * @param rowId    the ID of the row, or {@code null} if it shows no record of the process data
     * @param position where the row is in the list, which is where the search for its record begins
     */
    @Nonnull
    DataReviewScope row(@Nonnull ReplicatingContainerLayoutElement list, @Nullable String rowId, int position) {
        var parent = rows.isEmpty() ? "" : rows.getLast().path();
        var row = new Row(parent == null || rowId == null ? null : parent + list.getId() + "/", rowId == null ? "#" + position : rowId, position);
        var rowPath = path;
        if (StringUtils.isNotNullOrEmpty(list.getDestinationKey())) {
            rowPath = new ArrayList<>(locate(list.getDestinationKey()));
            rowPath.add(row.record(size(processData, rowPath)));
        }
        return new DataReviewScope(processData, List.copyOf(rowPath), Stream.concat(rows.stream(), Stream.of(row)).toList());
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
        return rows.getLast().record(size(processData, array));
    }

    private static int size(@Nonnull Map<String, Object> processData, @Nonnull List<Object> array) {
        return valueAt(processData, array) instanceof List<?> records ? records.size() : 0;
    }

    /** The name of a record in the rows of a table, see {@link TableInputElement#RECORD_KEY}. */
    @Nonnull
    static String recordKey(@Nonnull List<Object> array, @Nonnull Object record) {
        return Stream.concat(array.stream(), Stream.of(record))
                .map(step -> "/" + step.toString().replace("~", "~0").replace("/", "~1"))
                .collect(Collectors.joining());
    }

    static boolean isRecordOf(@Nonnull List<Object> array, @Nullable Object recordKey) {
        return recordKey instanceof String key && key.startsWith(recordKey(array, "")) && key.indexOf('/', recordKey(array, "").length()) < 0;
    }

    /** The record with this name as a step of a path. */
    @Nonnull
    static Object record(@Nonnull Object recordKey) {
        var record = recordKey.toString().substring(recordKey.toString().lastIndexOf('/') + 1);
        return record.matches("\\d{1,9}") ? (Object) Integer.valueOf(record) : record.replace("~1", "/").replace("~0", "~");
    }

    /** Whether the record is in the process data and not a new one. */
    static boolean isStored(@Nonnull Object recordKey) {
        return record(recordKey) instanceof Integer;
    }

    /**
     * A row of a list. Its ID belongs to the record that it showed in the process data, so it is known wherever the row is
     * now, see {@link AuthoredInputValueService#assignPositionalRowIds}.
     */
    static final class Row {
        @Nullable
        private final String listPath;
        private final String id;
        private final int position;
        @Nullable
        private Integer index;
        private int searched;

        private Row(@Nullable String listPath, @Nonnull String id, int position) {
            this.listPath = listPath;
            this.id = id;
            this.position = position;
        }

        /** The index of the record that the row shows in an array of this size, or the ID of the row if it is new there. */
        @Nonnull
        Object record(int size) {
            if (index == null && listPath != null) {
                index = IntStream.concat(IntStream.of(position), IntStream.range(searched, size))
                        .filter(other -> AuthoredInputValueService.rowId(listPath + other + "/").equals(id)).boxed().findFirst().orElse(null);
                searched = Math.max(searched, size);
            }
            return index != null && index < size ? index : id;
        }

        /** See {@link AuthoredInputValueService#rowPath}. The rows inside of a new one have no record either. */
        @Nullable
        private String path() {
            return index == null ? null : listPath + index + "/";
        }
    }
}
