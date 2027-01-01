package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DateInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DateRangeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NumberInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElementColumn;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.enums.TableColumnDataType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Edits fields that share data at random, in one or several turns, and knows what the complete data have to be after the
 * decision. Every record has a reference and a text that no field shows, so it is found again wherever it ends up,
 * independently of how the review matches rows and records.
 */
final class SharedListEdits {
    /** The form must never show a text that starts with this. */
    static final String HIDDEN = "hidden-";
    private static final String REFERENCE = "ref";
    private static final List<Object> NAMES = List.of("Mia", "Noa", "Pia");

    private final Random random;
    /** The place of a row in the original data, by its ID. A row that somebody added has none. */
    private final Map<String, Integer> places = new HashMap<>();
    private boolean isFirstView = true;
    private final Map<Object, Map<String, Object>> entered = new HashMap<>();
    private final Set<Object> removed = new HashSet<>();
    private final List<Added> added = new ArrayList<>();
    /** The order of the references that fields with changed rows show, by array. */
    private final Map<String, List<List<Object>>> orders = new HashMap<>();
    private List<Object> names = NAMES;

    private final Map<Object, Map<String, Object>> enteredNow = new HashMap<>();
    private final Set<Object> removedNow = new HashSet<>();
    private final Set<String> orderedNow = new HashSet<>();
    private final List<List<Object>> together = new ArrayList<>();
    /** Edits of this turn that a review must not accept. */
    private final List<String> contradictions = new ArrayList<>();

    private final StringBuilder log = new StringBuilder();
    private int count;
    /** Counts only the turns with edits. */
    private int turn;

    /** @param parent the reference of the record that contains the new one */
    private record Added(Map<String, Object> values, Object parent, int turn) {
    }

    SharedListEdits(long seed) {
        // The first numbers of consecutive seeds are nearly the same, so that all of them would create three lists.
        random = new Random(seed * 7919000003L);
    }

    /** Three people, of whom only two have an address, with different numbers of jobs. */
    static Map<String, Object> data() {
        return entry(0, "amount", 7.456, "mode", "people", "names", NAMES, "period", entry(201, "start", "2026-01-01", "end", "2026-01-31"),
                "people", List.of(
                        entry(1, "name", "Kim", "age", "7", "score", 7.456, "jobs", List.of(
                                entry(11, "title", "Amt", "place", "Musterstadt"), entry(12, "title", "Schule", "place", "Neustadt"))),
                        entry(2, "name", "Robin", "age", "8", "score", 8.125, "jobs", List.of(entry(21, "title", "Bäckerei", "place", "Altdorf"))),
                        entry(3, "name", "Ada", "age", "9", "score", 9)),
                "addresses", List.of(entry(101, "street", "Weg 1", "city", "Musterstadt"), entry(102, "street", "Weg 2", "city", "Neustadt")));
    }

    private static Map<String, Object> entry(int reference, Object... values) {
        var entry = new LinkedHashMap<String, Object>();
        for (var index = 0; index < values.length; index += 2) {
            entry.put((String) values[index], values[index + 1]);
        }
        entry.put(REFERENCE, reference);
        entry.put(HIDDEN, HIDDEN + reference);
        return entry;
    }

    // region Fields

    private static <E extends BaseInputElement<?>> E field(E field, String id, String dataKey) {
        field.setId(id);
        field.setLabel(id);
        field.setDestinationKey(dataKey);
        return field;
    }

    private static TextInputElement text(String id, String dataKey) {
        return field(new TextInputElement(), id, dataKey);
    }

    private static NumberInputElement number(String id, String dataKey) {
        return field(new NumberInputElement().setDecimalPlaces(2), id, dataKey);
    }

    private static TableInputElement table(String id, String dataKey, String... columns) {
        return field(new TableInputElement().setFields(Arrays.stream(columns)
                .map(column -> new TableInputElementColumn().setKey(column).setLabel(column).setDatatype(TableColumnDataType.String).setOptional(true)).toList()), id, dataKey);
    }

    private static ReplicatingContainerLayoutElement list(String id, String dataKey, BaseFormElement... children) {
        var list = field(new ReplicatingContainerLayoutElement(), id, dataKey);
        list.setChildren(List.of(children));
        return list;
    }

    /** Two or three fields that show people, their jobs or addresses, and some others. */
    List<BaseFormElement> randomFields() {
        var fields = new ArrayList<BaseFormElement>();
        IntStream.range(0, 2 + random.nextInt(2)).forEach(index -> fields.add(randomRows("list" + index)));
        switch (random.nextInt(4)) {
            case 0 -> Collections.addAll(fields, field(new DateRangeInputElement(), "period", "period"), field(new DateInputElement(), "start", "period.start"));
            case 1 -> Collections.addAll(fields, number("amount", "amount"), list("names", null, text("item", "names[*]")));
            case 2 -> fields.add(text("mode", "mode"));
            default -> { }
        }
        return fields;
    }

    private BaseFormElement randomRows(String id) {
        var first = id + "First";
        var second = id + "Second";
        var inner = id + "Jobs";
        return switch (random.nextInt(13)) {
            case 0 -> list(id, "people", text(first, "name"), list(inner, "jobs", text(second, "title")));
            case 1 -> list(id, "people", text(first, "age"), list(inner, "jobs", text(second, "place")));
            case 2 -> list(id, "people", text(first, "name"), text(second, "age"));
            case 3 -> list(id, "addresses", text(first, "street"), text(second, "city"));
            case 4 -> list(id, null, text(first, "addresses[*].city"));
            case 5 -> list(id, null, text(first, "people[*].name"), text(second, "addresses[*].street"));
            case 6 -> list(id, null, text(first, "addresses[*].street"), text(second, "people[*].age"));
            case 7 -> list(id, null, text(first, "people[*].name"), list(inner, null, text(second, "people[*].jobs[*].title")));
            case 8 -> list(id, null, text(first, "people[*].age"), list(inner, "people[*].jobs", text(second, "place")));
            case 9 -> list(id, "people", number(first, "score"), text(second, "name"));
            case 10 -> list(id, "people", text(first, "name"), table(inner, "jobs", "title"));
            case 11 -> table(id, "addresses", "street");
            default -> table(id, "people", "name", "age");
        };
    }

    // endregion

    // region Edits

    /** A later turn can change again what an earlier one changed. */
    void startTurn(boolean hasEdits) {
        isFirstView = log.isEmpty();
        enteredNow.clear();
        removedNow.clear();
        orderedNow.clear();
        together.clear();
        contradictions.clear();
        turn += hasEdits ? 1 : 0;
        log.append("| ");
    }

    /**
     * Every turn has to call this for all fields.
     *
     * @param isActive whether this turn can edit the field
     * @return whether it did
     */
    boolean edit(BaseFormElement field, AuthoredElementValues values, boolean isActive) {
        if (field instanceof ReplicatingContainerLayoutElement || field instanceof TableInputElement) {
            return editRows(field, values, "", List.of(), isActive ? 0.8 : 0);
        }
        var isEdited = isActive && random.nextInt(3) > 0;
        if (isEdited) {
            var key = ((BaseInputElement<?>) field).getDestinationKey();
            var value = switch (key) {
                case "period" -> {
                    var period = new HashMap<Object, Object>((Map<?, ?>) values.getLiteral("period"));
                    var end = random.nextBoolean() ? "end" : "start";
                    period.put(end, date(end));
                    enter((Map<?, ?>) data().get("period"), end, period.get(end));
                    yield period;
                }
                case "period.start" -> enter((Map<?, ?>) data().get("period"), "start", date("start"));
                case "amount" -> enter(data(), "amount", ++count + 0.5);
                default -> enter(data(), "mode", "people".equals(values.getLiteral("mode")) ? "addresses" : "people");
            };
            values.putLiteral(field.getId(), value);
            log.append(field.getId()).append("; ");
        }
        rate(values, field, isEdited);
        return isEdited;
    }

    /** The start stays before the end. */
    private String date(String end) {
        return (end.equals("start") ? "2025-12-%02d" : "2026-02-%02d").formatted(1 + ++count % 28);
    }

    /**
     * @param path      the path of the record around the field
     * @param positions the places of the rows around the field in the original data
     * @param chance    the probability of an edit
     */
    private boolean editRows(BaseFormElement field, AuthoredElementValues values, String path, List<Integer> positions, double chance) {
        if (field instanceof TableInputElement table) {
            var original = ((List<?>) Objects.requireNonNullElse(values.getLiteral(table.getId()), List.of())).stream().map(row -> new HashMap<>(row((Map<?, ?>) row))).toList();
            var rows = edit(field, original, row -> row.get(TableInputElement.RECORD_KEY) instanceof String key && key.matches(".*/\\d+") ? Integer.parseInt(key.substring(key.lastIndexOf('/') + 1)) : -1,
                    HashMap::new, positions, chance);
            var keys = table.getFields().stream().map(column -> path + table.getDestinationKey() + "[*]." + column.getKey()).toList();
            for (var index = 0; index < rows.rows().size(); index++) {
                var row = rows.rows().get(index);
                for (var key : rows.isEdited(row) ? keys : List.<String>of()) {
                    row.put(name(key), enter(key, rows.positions(index), "Neu " + ++count, rows.newValues(index)));
                }
            }
            finish(rows, keys);
            values.putLiteral(table.getId(), rows.rows());
            rate(values, table, rows.isAnyEdited());
            return rows.isAnyEdited();
        }

        var list = (ReplicatingContainerLayoutElement) field;
        var original = Stream.ofNullable(ReplicatingContainerLayoutElement._formatValue(values.getLiteral(list.getId()))).flatMap(List::stream).toList();
        if (isFirstView) {
            IntStream.range(0, original.size()).forEach(index -> places.put(original.get(index).getId(), index));
        }
        // A row that shows two arrays can contain a record of an earlier turn, which has no reference to find it again.
        var isJoined = list.getDestinationKey() == null && list.getChildren().stream().map(child -> ((BaseInputElement<?>) child).getDestinationKey()).filter(key -> key != null && key.contains("[*]."))
                .map(key -> key.substring(0, key.indexOf('['))).distinct().count() > 1;
        var rows = edit(field, original, row -> places.getOrDefault(row.getId(), -1),
                () -> new ReplicatingContainerLayoutElementValue().setId(UUID.randomUUID().toString()).setValues(new AuthoredElementValues()), positions, turn > 1 && isJoined ? 0 : chance);
        var listPath = list.getDestinationKey() == null ? path : path + list.getDestinationKey() + "[*].";
        var keys = new ArrayList<String>();
        var isInnerEdited = false;
        for (var child : list.getChildren()) {
            var isRows = child instanceof ReplicatingContainerLayoutElement || child instanceof TableInputElement;
            var key = isRows ? null : path(listPath, ((BaseInputElement<?>) child).getDestinationKey());
            if (key != null) {
                keys.add(key);
            }
            for (var index = 0; index < rows.rows().size(); index++) {
                var row = rows.rows().get(index);
                if (isRows) {
                    // The same applies to the records inside of one that somebody added.
                    var isKnown = !rows.positions(index).contains(-1) || row != rows.edited() && rows.isEdited(row);
                    isInnerEdited |= editRows(child, row.getValues(), listPath, rows.positions(index), isKnown ? chance * 0.7 : 0);
                    continue;
                }
                var isEdited = rows.isEdited(row);
                if (isEdited) {
                    row.getValues().putLiteral(child.getId(), key.equals("names[*]") ? "Neu " + ++count
                            : enter(key, rows.positions(index), child instanceof NumberInputElement ? (Object) (++count + 0.5) : "Neu " + ++count, rows.newValues(index)));
                }
                rate(row.getValues(), child, row == rows.edited());
            }
        }
        if (keys.equals(List.of("names[*]"))) {
            names = rows.isAnyEdited() ? rows.rows().stream().map(row -> row.getValues().getLiteral("item")).toList() : names;
        } else {
            finish(rows, keys);
        }
        values.putLiteral(list.getId(), rows.rows());
        rate(values, list, rows.isChanged());
        return isInnerEdited || rows.isAnyEdited();
    }

    private static Map<String, Object> row(Map<?, ?> row) {
        var copy = new HashMap<String, Object>();
        row.forEach((key, value) -> copy.put((String) key, value));
        return copy;
    }

    /**
     * The rows of a field after a random edit.
     *
     * @param edited the row with new values that was there before
     * @param added  the values of each row for records that do not exist yet, by array
     */
    private record Rows<R>(List<R> original, List<R> rows, R edited, ToIntFunction<R> positionOf, List<Integer> outer, Map<Integer, Map<String, Map<String, Object>>> added) {
        private boolean isEdited(R row) {
            return row == edited || original.stream().noneMatch(other -> other == row);
        }

        private boolean isChanged() {
            return rows.size() != original.size() || IntStream.range(0, rows.size()).anyMatch(index -> rows.get(index) != original.get(index));
        }

        private boolean isAnyEdited() {
            return edited != null || isChanged();
        }

        private List<Integer> positions(int index) {
            return append(outer, positionOf.applyAsInt(rows.get(index)));
        }

        private Map<String, Map<String, Object>> newValues(int index) {
            return added.computeIfAbsent(index, key -> new HashMap<>());
        }
    }

    private <R> Rows<R> edit(BaseFormElement field, List<R> original, ToIntFunction<R> positionOf, Supplier<R> newRow, List<Integer> outer, double chance) {
        var rows = new ArrayList<>(original);
        if (chance == 0) {
            // All courses of a review have to make the same edits.
            return new Rows<>(original, rows, null, positionOf, outer, new HashMap<>());
        }
        var known = original.stream().filter(row -> positionOf.applyAsInt(row) >= 0).toList();
        var row = known.isEmpty() ? null : known.get(random.nextInt(known.size()));
        var action = random.nextDouble() >= chance ? "none" : List.of("edit", "edit", "add", "insert", "remove", "reverse", "empty", "replace").get(random.nextInt(8));
        switch (action) {
            case "add" -> rows.add(newRow.get());
            case "insert" -> rows.addFirst(newRow.get());
            case "remove" -> rows.removeIf(other -> other == row);
            case "reverse" -> Collections.reverse(rows);
            case "empty" -> rows.removeAll(known);
            case "replace" -> rows.replaceAll(other -> other == row ? newRow.get() : other);
            default -> { }
        }
        if (!action.equals("none")) {
            log.append(field.getId()).append(' ').append(action).append(' ').append(row == null ? "" : append(outer, positionOf.applyAsInt(row))).append("; ");
        }
        return new Rows<>(original, rows, action.equals("edit") ? row : null, positionOf, outer, new HashMap<>());
    }

    /** @param newValues takes the value if there is no such record yet */
    private Object enter(String key, List<Integer> positions, Object value, Map<String, Map<String, Object>> newValues) {
        if (record(key, positions) instanceof Map<?, ?> record) {
            return enter(record, name(key), value);
        }
        newValues.computeIfAbsent(array(key), array -> new HashMap<>()).put(name(key), value);
        return value;
    }

    private Object enter(Map<?, ?> record, String name, Object value) {
        var reference = record.get(REFERENCE);
        var earlier = enteredNow.computeIfAbsent(reference, key -> new HashMap<>()).put(name, value);
        if (earlier != null && !earlier.equals(value) || removedNow.contains(reference)) {
            contradictions.add("edit of " + name + " in " + reference);
        }
        entered.computeIfAbsent(reference, key -> new HashMap<>()).put(name, value);
        return value;
    }

    /** Remembers which records the changed rows show together and in which order. */
    private <R> void finish(Rows<R> rows, List<String> keys) {
        for (var row : rows.original()) {
            if (rows.rows().stream().noneMatch(other -> other == row)) {
                var positions = append(rows.outer(), rows.positionOf().applyAsInt(row));
                keys.stream().map(key -> record(key, positions)).distinct().forEach(this::remove);
            }
        }
        rows.added().forEach((index, values) -> values.forEach((array, record) ->
                added.add(new Added(record, record(array + "[*].x", rows.positions(index), rows.outer().size()) instanceof Map<?, ?> parent ? parent.get(REFERENCE) : null, turn))));
        for (var index = 0; index < rows.rows().size(); index++) {
            var positions = rows.positions(index);
            together.add(keys.stream().map(key -> record(key, positions)).filter(Objects::nonNull).<Object>map(record -> ((Map<?, ?>) record).get(REFERENCE)).distinct().toList());
        }
        if (!rows.isChanged()) {
            return;
        }
        keys.stream().map(SharedListEdits::array).distinct().forEach(array -> {
            var order = IntStream.range(0, rows.rows().size()).mapToObj(index -> record(array + "[*].x", rows.positions(index)))
                    .filter(Objects::nonNull).<Object>map(record -> ((Map<?, ?>) record).get(REFERENCE)).toList();
            if (!order.isEmpty()) {
                var id = arrays(data()).entrySet().stream().filter(entry -> entry.getValue().contains(order.getFirst())).findFirst().orElseThrow().getKey();
                if (orderedNow.add(id)) {
                    orders.remove(id);
                }
                orders.computeIfAbsent(id, key -> new ArrayList<>()).add(order);
            }
        });
    }

    private void remove(Object value) {
        if (!(value instanceof Map<?, ?> record)) {
            return;
        }
        var reference = record.get(REFERENCE);
        if (enteredNow.containsKey(reference)) {
            contradictions.add("removal of " + reference);
        }
        removed.add(reference);
        removedNow.add(reference);
        entered.remove(reference);
        // What an earlier turn added to the record is gone as well.
        added.removeIf(other -> Objects.equals(other.parent(), reference) && other.turn() < turn);
        record.values().forEach(entry -> {
            if (entry instanceof List<?> list) {
                list.forEach(this::remove);
            }
        });
    }

    /** A field that somebody edited needs a comment. Lists rate their rows apart from the fields in them. */
    static void rate(AuthoredElementValues values, BaseFormElement field, boolean isEdited) {
        values.putLiteral(DataReviewForm.choiceId(field), isEdited ? "corrected" : "correct").putLiteral(DataReviewForm.noteId(field), "Geprüft");
    }

    // endregion

    private static String path(String path, String dataKey) {
        return dataKey.startsWith("people[") || dataKey.startsWith("addresses[") || dataKey.startsWith("names[") ? dataKey : path + dataKey;
    }

    private static String array(String key) {
        return key.substring(0, key.lastIndexOf("[*]"));
    }

    private static String name(String key) {
        return key.substring(key.lastIndexOf('.') + 1);
    }

    private static List<Integer> append(List<Integer> positions, int position) {
        return Stream.concat(positions.stream(), Stream.of(position)).toList();
    }

    /** The original record that contains the field, or {@code null} if somebody added it, or removed it in an earlier turn. */
    private Object record(String key, List<Integer> positions) {
        return record(key, positions, positions.size());
    }

    /** @param depth how many of the positions lead to the record */
    private Object record(String key, List<Integer> positions, int depth) {
        Object value = depth == 0 ? null : data();
        var segments = key.substring(0, key.lastIndexOf("[*]") + 3).split("\\.");
        for (var index = 0; index < Math.min(depth, segments.length); index++) {
            value = value instanceof Map<?, ?> map ? map.get(segments[index].replace("[*]", "")) : null;
            var position = positions.get(index);
            value = value instanceof List<?> list && position >= 0 && position < list.size() ? list.get(position) : null;
        }
        return value instanceof Map<?, ?> record && removed.contains(record.get(REFERENCE)) && !removedNow.contains(record.get(REFERENCE)) ? null : value;
    }

    // region Result

    /** Compares the data after the decision with what the edits have to result in. */
    List<String> findProblems(Map<String, Object> after) {
        var problems = new ArrayList<>(contradictions.stream().map(contradiction -> "accepted " + contradiction).toList());
        var newRecords = new ArrayList<Map<?, ?>>();
        var records = new HashMap<Object, Map<?, ?>>();
        collectRecords(after, records, newRecords);
        var earlier = new HashMap<Object, Map<?, ?>>();
        collectRecords(data(), earlier, new ArrayList<>());
        earlier.forEach((reference, record) -> {
            if (removed.contains(reference) || !records.containsKey(reference)) {
                if (removed.contains(reference) == records.containsKey(reference)) {
                    problems.add((removed.contains(reference) ? "not removed " : "lost ") + record);
                }
                return;
            }
            records.get(reference).keySet().stream().filter(key -> !record.containsKey(key)).forEach(key -> {
                if (!entered.getOrDefault(reference, Map.of()).containsKey((String) key) && !key.equals("jobs")) {
                    problems.add("added " + key + " to " + reference);
                }
            });
            record.forEach((key, value) -> {
                var expected = entered.getOrDefault(reference, Map.of()).getOrDefault((String) key, value);
                var found = records.get(reference).get(key);
                if (!(value instanceof List || value instanceof Map) && !isSame(expected, found)) {
                    problems.add("changed " + key + " of " + reference + " to " + found + " instead of " + expected);
                }
            });
        });
        if (!names.equals(after.get("names"))) {
            problems.add("changed names to " + after.get("names") + " instead of " + names);
        }
        for (var record : added) {
            if (newRecords.stream().noneMatch(found -> record.values().entrySet().stream().allMatch(entry -> isSame(entry.getValue(), found.get(entry.getKey()))))) {
                problems.add("lost new " + record.values());
            }
        }
        newRecords.forEach(record -> record.forEach((key, value) -> {
            if (value != null && !(value instanceof List) && added.stream().noneMatch(other -> isSame(other.values().get((String) key), value))) {
                problems.add("invented " + key + " " + value);
            }
        }));
        var arrays = arrays(after);
        arrays(data()).forEach((id, original) -> {
            var found = arrays.getOrDefault(id, List.of());
            if (!removed.contains(id.split("/")[0]) && !Set.copyOf(found).equals(Set.copyOf(original.stream().filter(records::containsKey).toList()))) {
                problems.add("moved records from " + id);
            }
            for (var order : orders.getOrDefault(id, List.of(original))) {
                if (!order.stream().filter(found::contains).toList().equals(found.stream().filter(order::contains).toList())) {
                    problems.add("order " + found + " of " + id + " instead of " + order);
                }
            }
        });
        var indexes = new HashMap<Object, Integer>();
        places(after, indexes);
        for (var references : together) {
            if (references.stream().filter(records::containsKey).map(indexes::get).distinct().count() > 1) {
                problems.add("separated " + references);
            }
        }
        return problems;
    }

    private static boolean isSame(Object first, Object second) {
        return first instanceof Number number && second instanceof Number other ? number.doubleValue() == other.doubleValue() : Objects.equals(first, second);
    }

    private static void collectRecords(Object value, Map<Object, Map<?, ?>> records, List<Map<?, ?>> newRecords) {
        if (value instanceof Map<?, ?> map) {
            if (map.containsKey(REFERENCE)) {
                records.put(map.get(REFERENCE), map);
            } else {
                newRecords.add(map);
            }
            map.values().forEach(entry -> collectRecords(entry, records, newRecords));
        } else if (value instanceof List<?> list) {
            list.forEach(item -> collectRecords(item, records, newRecords));
        }
    }

    /** The references in each array, whose name starts with the reference of the record around it. */
    private static Map<String, List<Object>> arrays(Map<?, ?> record) {
        var arrays = new HashMap<String, List<Object>>();
        record.forEach((key, value) -> {
            if (value instanceof List<?> list) {
                arrays.put(record.get(REFERENCE) + "/" + key, list.stream().filter(Map.class::isInstance).<Object>map(item -> ((Map<?, ?>) item).get(REFERENCE)).filter(Objects::nonNull).toList());
                list.stream().filter(Map.class::isInstance).forEach(item -> arrays.putAll(arrays((Map<?, ?>) item)));
            }
        });
        return arrays;
    }

    private static void places(Object value, Map<Object, Integer> places) {
        if (value instanceof Map<?, ?> map) {
            map.values().forEach(entry -> places(entry, places));
        } else if (value instanceof List<?> list) {
            for (var index = 0; index < list.size(); index++) {
                if (list.get(index) instanceof Map<?, ?> map && map.get(REFERENCE) != null) {
                    places.put(map.get(REFERENCE), index);
                }
                places(list.get(index), places);
            }
        }
    }

    // endregion

    @Override
    public String toString() {
        return log.toString();
    }
}
