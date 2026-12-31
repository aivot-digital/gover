package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RangeInputElementValue;
import de.aivot.prosuna.backend.elements.utils.ComparableElementValue;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * A part of a value that staff corrected: the start or end of a range, an option, a file, or a row or cell of a table. The
 * participant can answer each part on its own. All other values, for example a point on a map, only count as a whole. The
 * items of a list have no IDs, so they are found again by their contents and their place. If these leave open
 * whether an item is the corrected one, the correction stays open, because the participant can still settle it by agreeing.
 *
 * @param entry       the key of the corrected entry, for example the column of a table, or {@code null} for a whole item
 * @param index       the place of the item that staff added or edited, or {@code null} if the value is no list. Without such
 *                    an item, because the value changed without the participant, only an agreement settles the correction.
 * @param removedItem the item that staff removed. Without anything else, staff changed the order of the items.
 */
record DataReviewPart(@Nullable String entry, @Nullable Integer index, @Nullable Object removedItem) {
    /** shortcut: beyond this number of comparisons, edited rows count as removed and added, which needs an agreement more often. */
    private static final int MAX_ROW_COMPARISONS = 250_000;
    /** See {@link FileUploadInputElementItem}. */
    private static final Set<String> FILE_ENTRIES = Set.of("name", "originalFileName", "uri", "size");
    private static final Set<String> RANGE_ENTRIES = Set.of("start", "end");

    /** The parts in which two values differ, or none if they are not made of parts. */
    @Nonnull
    static List<DataReviewPart> between(@Nullable Object oldValue, @Nullable Object newValue) {
        var before = ComparableElementValue.of(oldValue);
        var after = ComparableElementValue.of(newValue);
        if (isRange(before) && isRange(after)) {
            return differentEntries(before, after).map(entry -> new DataReviewPart(entry, null, null)).toList();
        }
        if (!isList(before) || !isList(after)) {
            return List.of();
        }
        var oldItems = items(before);
        var newItems = items(after);
        var origins = origins(oldItems, newItems);
        var parts = new ArrayList<DataReviewPart>();
        for (var index = 0; index < origins.length; index++) {
            var place = index;
            if (origins[index] < 0) {
                parts.add(new DataReviewPart(null, place, null));
            } else {
                differentEntries(oldItems.get(origins[index]), newItems.get(index)).forEach(entry -> parts.add(new DataReviewPart(entry, place, null)));
            }
        }
        IntStream.range(0, oldItems.size()).filter(index -> indexOf(origins, index) < 0)
                .forEach(index -> parts.add(new DataReviewPart(null, null, oldItems.get(index))));
        if (hasOtherOrder(origins)) {
            parts.add(new DataReviewPart(null, null, null));
        }
        return parts;
    }

    /** The parts at their places after the value changed without an answer to them, for example because it is computed. */
    @Nonnull
    static List<DataReviewPart> follow(@Nonnull List<DataReviewPart> parts, @Nullable Object oldValue, @Nullable Object newValue) {
        var before = items(ComparableElementValue.of(oldValue));
        var after = items(ComparableElementValue.of(newValue));
        var origins = origins(before, after);
        return parts.stream().map(part -> part.isAt(before) ? new DataReviewPart(part.entry(), part.findPlace(before, after, origins), null) : part).toList();
    }

    /**
     * The parts that are still as staff corrected them after somebody changed the value.
     *
     * @param oldValue the value to which the places of the parts refer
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
        var oldItems = items(before);
        var newItems = items(after);
        var origins = origins(oldItems, newItems);
        // Each item that somebody added only restores a single one.
        var added = new ArrayList<>(newItems.stream().map(DataReviewPart::withoutStoredName).toList());
        oldItems.stream().map(DataReviewPart::withoutStoredName).forEach(added::remove);
        return parts.stream().<DataReviewPart>mapMulti((part, inPlace) -> {
            if (part.isAt(oldItems)) {
                var place = part.findPlace(oldItems, newItems, origins);
                if (place >= 0) {
                    inPlace.accept(new DataReviewPart(part.entry(), place, null));
                }
            } else if (part.index() != null || (part.removedItem() == null ? !hasOtherOrder(origins) : !added.remove(withoutStoredName(item(part.removedItem()))))) {
                inPlace.accept(part);
            }
        }).toList();
    }

    private boolean isAt(@Nonnull List<Object> items) {
        return index() != null && index() >= 0 && index() < items.size();
    }

    /** The place of the added item or the edited cell now, or -1 if somebody changed or removed it. */
    private int findPlace(@Nonnull List<Object> before, @Nonnull List<Object> after, @Nonnull int[] origins) {
        var item = before.get(Objects.requireNonNull(index()));
        var next = indexOf(origins, index());
        if (entry() == null) {
            return next >= 0 && after.get(next).equals(item) ? next : -1;
        }
        var value = entries(item).get(entry());
        if (next >= 0 && Objects.equals(entries(after.get(next)).get(entry()), value)) {
            return next;
        }
        // A row with common cells is the corrected one, unless its value was unique and is in another row now.
        if (next >= 0 && equalEntries(item, after.get(next)) > 0
                && (value == null || before.stream().filter(other -> value.equals(entries(other).get(entry()))).count() > 1)) {
            return -1;
        }
        // Nobody can recognize the row, so any other new or edited one with this value can be the corrected one. If a row is
        // missing, a copy of it can be as well.
        return IntStream.range(0, origins.length)
                .filter(other -> Objects.equals(entries(after.get(other)).get(entry()), value))
                .filter(other -> origins[other] < 0 || !after.get(other).equals(before.get(origins[other])) || next < 0 && after.get(other).equals(item))
                .findFirst().orElse(-1);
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

    private static boolean hasOtherOrder(@Nonnull int[] origins) {
        var known = Arrays.stream(origins).filter(origin -> origin >= 0).toArray();
        return IntStream.range(1, known.length).anyMatch(index -> known[index] < known[index - 1]);
    }

    private static int indexOf(@Nonnull int[] origins, int origin) {
        return IntStream.range(0, origins.length).filter(index -> origins[index] == origin).findFirst().orElse(-1);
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
