package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RangeInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.utils.ComparableElementValue;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * A part of a value that staff corrected: the start or end of a range, an option, a file, or a row or cell of a table. The
 * participant can answer each part on its own. All other values, for example a point on a map, only count as a whole.
 *
 * @param entry the corrected end of a range or column of a table
 * @param row   the {@link TableInputElement#RECORD_KEY record} of the corrected or added row
 * @param item  the added or removed option or file, or the contents of a removed row
 */
record DataReviewPart(@Nonnull Kind kind, @Nullable String entry, @Nullable String row, @Nullable Object item) {
    /** shortcut: beyond this number of comparisons, edited rows count as removed and added, which needs an agreement more often. */
    private static final int MAX_ROW_COMPARISONS = 250_000;
    /** See {@link FileUploadInputElementItem}. */
    private static final Set<String> FILE_ENTRIES = Set.of("name", "originalFileName", "uri", "size");
    private static final Set<String> RANGE_ENTRIES = Set.of("start", "end");

    enum Kind {
        Edited,
        Added,
        Removed,
        /** The items have another order. */
        Moved,
        /** A table whose rows name no record. Nobody can tell what belongs to which row, so only an agreement settles it. */
        Whole
    }

    /** The parts in which two values differ, or none if they are not made of parts. */
    @Nonnull
    static List<DataReviewPart> between(@Nullable Object oldValue, @Nullable Object newValue) {
        var before = ComparableElementValue.of(oldValue);
        var after = ComparableElementValue.of(newValue);
        if (isRange(before) && isRange(after)) {
            return differentEntries(before, after).map(entry -> new DataReviewPart(Kind.Edited, entry, null, null)).toList();
        }
        if (!isList(before) || !isList(after)) {
            return List.of();
        }
        var parts = new ArrayList<DataReviewPart>();
        if (hasRows(before) || hasRows(after)) {
            var oldRows = rows(oldValue);
            var newRows = rows(newValue);
            if (oldRows == null || newRows == null) {
                return List.of(new DataReviewPart(Kind.Whole, null, null, null));
            }
            newRows.forEach((row, contents) -> {
                if (oldRows.containsKey(row)) {
                    differentEntries(oldRows.get(row), contents).forEach(entry -> parts.add(new DataReviewPart(Kind.Edited, entry, row, null)));
                } else {
                    parts.add(new DataReviewPart(Kind.Added, null, row, null));
                }
            });
            oldRows.forEach((row, contents) -> {
                if (!newRows.containsKey(row)) {
                    parts.add(new DataReviewPart(Kind.Removed, null, null, contents));
                }
            });
            if (DataReviewForm.hasOtherOrder(List.copyOf(oldRows.keySet()), List.copyOf(newRows.keySet()))) {
                parts.add(new DataReviewPart(Kind.Moved, null, null, null));
            }
            return parts;
        }
        var oldItems = items(before);
        var newItems = items(after);
        without(newItems, oldItems).forEach(item -> parts.add(new DataReviewPart(Kind.Added, null, null, item)));
        without(oldItems, newItems).forEach(item -> parts.add(new DataReviewPart(Kind.Removed, null, null, item)));
        if (DataReviewForm.hasOtherOrder(oldItems, newItems)) {
            parts.add(new DataReviewPart(Kind.Moved, null, null, null));
        }
        return parts;
    }

    /**
     * The parts that are still as staff corrected them after somebody changed the value. A part that the old value did not
     * contain anymore changed without an answer, so it stays open.
     */
    @Nonnull
    static List<DataReviewPart> stillInPlace(@Nonnull List<DataReviewPart> parts, @Nullable Object oldValue, @Nullable Object newValue) {
        var before = ComparableElementValue.of(oldValue);
        var after = ComparableElementValue.of(newValue);
        if (Objects.equals(before, after)) {
            return parts;
        }
        if (isRange(before) && isRange(after)) {
            return parts.stream().filter(part -> Objects.equals(entries(before).get(part.entry()), entries(after).get(part.entry()))).toList();
        }
        if (!isList(before) || !isList(after)) {
            return List.of();
        }
        if (hasRows(before) || hasRows(after)) {
            var oldRows = rows(oldValue);
            var newRows = rows(newValue);
            if (oldRows == null || newRows == null) {
                return parts;
            }
            // Each row that somebody added only restores a single one.
            var added = new ArrayList<>(newRows.entrySet().stream().filter(row -> !oldRows.containsKey(row.getKey())).map(row -> withoutStoredName(row.getValue())).toList());
            return parts.stream().filter(part -> switch (part.kind()) {
                case Whole -> true;
                case Edited -> !oldRows.containsKey(part.row()) || newRows.containsKey(part.row())
                        && Objects.equals(entries(oldRows.get(part.row())).get(part.entry()), entries(newRows.get(part.row())).get(part.entry()));
                case Added -> Objects.equals(oldRows.get(part.row()), newRows.get(part.row())) || !oldRows.containsKey(part.row());
                case Removed -> !added.remove(withoutStoredName(item(part.item())));
                case Moved -> !DataReviewForm.hasOtherOrder(List.copyOf(oldRows.keySet()), List.copyOf(newRows.keySet()));
            }).toList();
        }
        var oldItems = items(before);
        var newItems = items(after);
        var removed = without(oldItems, newItems);
        var added = without(newItems.stream().map(DataReviewPart::withoutStoredName).toList(), oldItems.stream().map(DataReviewPart::withoutStoredName).toList());
        return parts.stream().filter(part -> switch (part.kind()) {
            case Added -> !removed.remove(item(part.item()));
            case Removed -> !added.remove(withoutStoredName(item(part.item())));
            case Moved -> !DataReviewForm.hasOtherOrder(oldItems, newItems);
            case Edited, Whole -> true;
        }).toList();
    }

    /** The contents of the rows by their record, or {@code null} if a row names none. */
    @Nullable
    private static Map<String, Object> rows(@Nullable Object value) {
        var rows = new LinkedHashMap<String, Object>();
        for (var row : value instanceof List<?> list ? list : List.of()) {
            if (!(entries(row).get(TableInputElement.RECORD_KEY) instanceof String key) || rows.put(key, item(row)) != null) {
                return null;
            }
        }
        return rows;
    }

    /**
     * Finds the earlier place of each item: first those with the same contents, then edited rows of a table. An edited row
     * has to be between the same unchanged ones and to have a common cell or the same place.
     *
     * @return the earlier place of each item, or -1 for a new one
     */
    @Nonnull
    static int[] origins(@Nonnull List<Object> before, @Nonnull List<Object> after) {
        var places = new HashMap<Object, TreeSet<Integer>>();
        for (var index = 0; index < before.size(); index++) {
            places.computeIfAbsent(before.get(index), item -> new TreeSet<>()).add(index);
        }
        var origins = new int[after.size()];
        Arrays.fill(origins, -1);
        // An edit can turn a row into the copy of another one, which stays where it is unless somebody removed rows.
        for (var index = 0; index < before.size() && before.size() <= after.size(); index++) {
            if (before.get(index).equals(after.get(index))) {
                places.get(before.get(index)).remove(index);
                origins[index] = index;
            }
        }
        var last = -1;
        for (var index = 0; index < after.size(); index++) {
            var same = places.get(after.get(index));
            if (origins[index] < 0 && same != null && !same.isEmpty()) {
                // Equal items keep their order if possible.
                origins[index] = Objects.requireNonNullElse(same.higher(last), same.first());
                same.remove(origins[index]);
            }
            last = Math.max(last, origins[index]);
        }

        record Edit(int from, int to, int equalEntries) {
        }
        var removed = places.values().stream().flatMap(TreeSet::stream).filter(index -> isRow(before.get(index))).toList();
        var added = IntStream.range(0, after.size()).filter(index -> origins[index] < 0 && isRow(after.get(index))).boxed().toList();
        if ((long) removed.size() * added.size() <= MAX_ROW_COMPARISONS) {
            var edits = added.stream()
                    .flatMap(to -> removed.stream().map(from -> new Edit(from, to, equalEntries(before.get(from), after.get(to)))))
                    .filter(edit -> edit.equalEntries() > 0 || edit.from() == edit.to())
                    .sorted(Comparator.comparingInt(Edit::equalEntries).reversed().thenComparingInt(edit -> Math.abs(edit.from() - edit.to())))
                    .toList();
            for (var edit : edits) {
                if (origins[edit.to()] < 0 && indexOf(origins, edit.from()) < 0 && IntStream.range(0, origins.length)
                        .noneMatch(index -> origins[index] >= 0 && (index < edit.to()) != (origins[index] < edit.from()))) {
                    origins[edit.to()] = edit.from();
                }
            }
        }
        return origins;
    }

    private static int indexOf(@Nonnull int[] origins, int origin) {
        return IntStream.range(0, origins.length).filter(index -> origins[index] == origin).findFirst().orElse(-1);
    }

    /** Takes away one item for each equal one. */
    @Nonnull
    private static List<Object> without(@Nonnull List<Object> items, @Nonnull List<Object> others) {
        var remaining = new ArrayList<>(items);
        others.forEach(remaining::remove);
        return remaining;
    }

    /** A missing value can be a range as well. See {@link RangeInputElementValue}. */
    private static boolean isRange(@Nullable Object value) {
        return value == null || value instanceof Map<?, ?> map && RANGE_ENTRIES.containsAll(map.keySet());
    }

    private static boolean isList(@Nullable Object value) {
        return value == null || value instanceof List<?>;
    }

    @Nonnull
    static List<Object> items(@Nullable Object value) {
        return value instanceof List<?> list ? list.stream().map(DataReviewPart::item).toList() : List.of();
    }

    /** A row without any values is an item as well. */
    @Nonnull
    private static Object item(@Nullable Object value) {
        return Objects.requireNonNullElse(ComparableElementValue.of(value), Map.of());
    }

    @Nonnull
    static Map<?, ?> entries(@Nullable Object item) {
        return item instanceof Map<?, ?> map ? map : Map.of();
    }

    @Nonnull
    private static Stream<String> differentEntries(@Nullable Object before, @Nullable Object after) {
        return Stream.concat(entries(before).keySet().stream(), entries(after).keySet().stream()).distinct()
                .filter(key -> !Objects.equals(entries(before).get(key), entries(after).get(key)))
                .map(String::valueOf);
    }

    private static int equalEntries(@Nullable Object before, @Nullable Object after) {
        return (int) entries(before).entrySet().stream().filter(entry -> entry.getValue().equals(entries(after).get(entry.getKey()))).count();
    }

    /** Files are complete items, because nobody can edit them. */
    private static boolean isRow(@Nonnull Object item) {
        return item instanceof Map<?, ?> && !isFile(item);
    }

    private static boolean hasRows(@Nullable Object comparable) {
        return items(comparable).stream().anyMatch(DataReviewPart::isRow);
    }

    private static boolean isFile(@Nullable Object item) {
        return entries(item).containsKey("uri") && FILE_ENTRIES.containsAll(entries(item).keySet());
    }

    /** A file that somebody uploads again is stored under another name, also inside of rows. */
    @Nullable
    static Object withoutStoredName(@Nullable Object comparable) {
        if (isFile(comparable)) {
            var file = entries(comparable);
            return Arrays.asList(file.get("originalFileName") == null ? file.get("name") : file.get("originalFileName"), file.get("size"));
        }
        if (comparable instanceof List<?> list) {
            return list.stream().map(DataReviewPart::withoutStoredName).toList();
        }
        if (comparable instanceof Map<?, ?> map) {
            var copy = new HashMap<Object, Object>();
            map.forEach((key, value) -> copy.put(key, withoutStoredName(value)));
            return copy;
        }
        return comparable;
    }
}
