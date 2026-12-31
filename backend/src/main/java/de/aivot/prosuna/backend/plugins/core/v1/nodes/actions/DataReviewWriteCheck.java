package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.EffectiveValueSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.utils.ComparableElementValue;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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

    private record Write(boolean isReviewed, @Nonnull List<String> path, @Nonnull String label, @Nullable Object value, @Nonnull BaseInputElement<?> input) {
        /** Whether the field shows these data as its value. It rounds numbers and reads them from texts, which is no edit. */
        private boolean shows(@Nullable Object data) {
            return Objects.equals(value, ComparableElementValue.of(value instanceof Number ? input.formatValue(data) : data));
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
                addWrite(located.newRow(), new Write(scope.isReviewed(), located.path(), label, ComparableElementValue.of(values.get(input.getId())), bound));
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
        var written = JsonMapperFactory.Utils.convertToMapPreservingNulls(writtenData);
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
            if (records.containsKey(path) && !(canStay && shown.contains(path))) {
                affect(path);
            }
        });
        writes.values().stream().flatMap(List::stream).forEach(write -> {
            var record = nearestRecord(write.path());
            var path = write.path().subList(record == null ? 0 : record.size(), write.path().size());
            // Either the value was not written, or somebody edited a row that somebody else removed in another list.
            var isMissing = record == null || records.containsKey(record)
                    ? write.value() != null && read(record == null ? written : records.get(record), path) == null
                    && writesAt(write.path()).stream().allMatch(other -> other.value() != null)
                    : !write.shows(read(earlierRecords.get(record), path));
            // A table writes the whole array, so its records have no marks anymore but keep their positions.
            var isInTable = isMissing && prefixes(write.path()).skip(1).anyMatch(prefix -> !writesAt(prefix).isEmpty()) && write.shows(read(written, write.path()));
            if (isMissing && !isInTable) {
                affected.add(write.label());
            }
        });
        compareNewRows(written, records);
        return affected;
    }

    private void collectRecords(@Nullable Object value, @Nonnull Map<List<String>, Map<?, ?>> records) {
        if (value instanceof Map<?, ?> map) {
            if (map.get(EARLIER_PATH) instanceof List<?> path) {
                var earlierPath = path.stream().map(String::valueOf).toList();
                if (records.put(earlierPath, map) != null) {
                    affect(earlierPath);
                }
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
            // would notice that one reviewed field undoes the correction of another one. Fields can also address parts of
            // the value.
            if (!outerPaths.contains(path) && (fields.stream().noneMatch(field -> field.shows(written))
                    || fields.stream().anyMatch(field -> field.isReviewed() && !field.shows(written) && !field.shows(earlier)))) {
                fields.forEach(field -> affected.add(field.label()));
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
        newRows.forEach((row, writtenFields) -> {
            var fields = writtenFields.stream().filter(field -> field.value() != null).toList();
            if (fields.isEmpty()) {
                return;
            }
            var arrayPath = row.arrayPath();
            var record = nearestRecord(arrayPath);
            var items = read(record == null ? written : records.get(record), arrayPath.subList(record == null ? 0 : record.size(), arrayPath.size()))
                    instanceof List<?> list ? list : List.of();
            // New rows of several lists can be the same record.
            var used = usedItems.computeIfAbsent(append(arrayPath, row.listKey()), key -> new HashSet<>());
            for (var index = 0; index < items.size(); index++) {
                var item = items.get(index);
                if (!used.contains(index) && !(item instanceof Map<?, ?> map && map.containsKey(EARLIER_PATH)) && contains(item, fields, arrayPath.size() + 1)) {
                    used.add(index);
                    return;
                }
            }
            fields.forEach(field -> affected.add(field.label()));
        });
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
