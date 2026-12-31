package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Edits lists that share arrays at random and compares the complete data before and after a decision. Every record has a
 * reference that no list shows, so it is found again wherever it ends up, independently of how rows are matched.
 */
final class SharedListEdits {
    private static final String REFERENCE = "ref";

    private final Random random;
    private final Map<Object, Map<String, Set<Object>>> entered = new HashMap<>();
    private final Set<Object> removed = new HashSet<>();
    private final Set<Object> removedByReview = new HashSet<>();
    private final List<Map<String, Object>> added = new ArrayList<>();
    private final StringBuilder log = new StringBuilder();
    private int count;
    private boolean areRowsChanged;

    SharedListEdits(long seed) {
        // The first numbers of consecutive seeds are nearly the same, so that all of them would create three lists.
        random = new Random(seed * 7919000003L);
    }

    /** Three people, of whom only two have an address, with different numbers of jobs. */
    static Map<String, Object> data() {
        return Map.of(
                "people", List.of(
                        Map.of("name", "Kim", "age", "7", REFERENCE, 1, "jobs", List.of(
                                Map.of("title", "Amt", "place", "Musterstadt", REFERENCE, 11), Map.of("title", "Schule", "place", "Neustadt", REFERENCE, 12))),
                        Map.of("name", "Robin", "age", "8", REFERENCE, 2, "jobs", List.of(Map.of("title", "Bäckerei", "place", "Altdorf", REFERENCE, 21))),
                        Map.of("name", "Ada", "age", "9", REFERENCE, 3)),
                "addresses", List.of(Map.of("street", "Weg 1", "city", "Musterstadt", REFERENCE, 101), Map.of("street", "Weg 2", "city", "Neustadt", REFERENCE, 102)));
    }

    private static ReplicatingContainerLayoutElement list(String id, String dataKey, BaseFormElement... children) {
        var list = new ReplicatingContainerLayoutElement();
        list.setId(id);
        list.setLabel(id);
        list.setDestinationKey(dataKey);
        list.setChildren(List.of(children));
        return list;
    }

    private static TextInputElement field(String id, String dataKey) {
        var field = new TextInputElement();
        field.setId(id);
        field.setLabel(id);
        field.setDestinationKey(dataKey);
        return field;
    }

    /** Whether the last edit added, removed or moved rows of the list itself. */
    boolean areRowsChanged() {
        return areRowsChanged;
    }

    /** Two or three lists with and without their own data key, which show people, their jobs or addresses. */
    List<ReplicatingContainerLayoutElement> randomLists() {
        return IntStream.range(0, 2 + random.nextInt(2)).mapToObj(index -> randomList("list" + index)).toList();
    }

    private ReplicatingContainerLayoutElement randomList(String id) {
        var first = id + "First";
        var second = id + "Second";
        var inner = id + "Jobs";
        return switch (random.nextInt(9)) {
            case 0 -> list(id, "people", field(first, "name"), list(inner, "jobs", field(second, "title")));
            case 1 -> list(id, "people", field(first, "age"), list(inner, "jobs", field(second, "place")));
            case 2 -> list(id, "people", field(first, "name"), field(second, "age"));
            case 3 -> list(id, "addresses", field(first, "street"), field(second, "city"));
            case 4 -> list(id, null, field(first, "addresses[*].city"));
            case 5 -> list(id, null, field(first, "people[*].name"), field(second, "addresses[*].street"));
            case 6 -> list(id, null, field(first, "addresses[*].street"), field(second, "people[*].age"));
            case 7 -> list(id, null, field(first, "people[*].name"), list(inner, null, field(second, "people[*].jobs[*].title")));
            default -> list(id, null, field(first, "people[*].age"), list(inner, "people[*].jobs", field(second, "place")));
        };
    }

    /** @return whether somebody edited the rows or something inside them */
    boolean edit(ReplicatingContainerLayoutElement list, AuthoredElementValues values, boolean isReviewed) {
        return edit(list, values, isReviewed, "", List.of(), true);
    }

    /**
     * @param path      the path of the record around the list
     * @param positions the original positions of the rows around the list
     * @param isKnown   whether the rows around the list are in the data
     */
    private boolean edit(ReplicatingContainerLayoutElement list, AuthoredElementValues values, boolean isReviewed, String path, List<Integer> positions, boolean isKnown) {
        var original = Stream.ofNullable(ReplicatingContainerLayoutElement._formatValue(values.getLiteral(list.getId()))).flatMap(List::stream).toList();
        var rows = new ArrayList<>(original);
        var listPath = list.getDestinationKey() == null ? path : path + list.getDestinationKey() + "[*].";
        var action = isKnown ? List.of("none", "none", "edit", "add", "insert", "remove", "remove", "reverse", "empty", "replace").get(random.nextInt(10)) : "add";
        var index = original.isEmpty() ? -1 : random.nextInt(original.size());
        var newRow = new ReplicatingContainerLayoutElementValue().setId(UUID.randomUUID().toString()).setValues(new AuthoredElementValues());
        switch (action) {
            case "add" -> rows.add(newRow);
            case "insert" -> rows.addFirst(newRow);
            case "remove" -> rows.removeIf(row -> index >= 0 && row == original.get(index));
            case "reverse" -> Collections.reverse(rows);
            case "empty" -> rows.clear();
            case "replace" -> {
                if (index >= 0) rows.set(index, newRow);
            }
            default -> { }
        }
        log.append(list.getId()).append(' ').append(action).append(' ').append(index).append("; ");

        var isEdited = false;
        for (var row : rows) {
            var position = original.indexOf(row);
            var rowPositions = append(positions, position);
            var newValues = new HashMap<String, Map<String, Object>>();
            for (var child : list.getChildren()) {
                var isFieldEdited = false;
                if (child instanceof ReplicatingContainerLayoutElement inner) {
                    rate(row.getValues(), inner, false);
                    isFieldEdited = (position >= 0 || random.nextBoolean())
                            && edit(inner, row.getValues(), isReviewed, listPath, rowPositions, position >= 0);
                } else if (position < 0 || action.equals("edit") && position == index) {
                    var key = path(listPath, ((TextInputElement) child).getDestinationKey());
                    var value = "Neu " + ++count;
                    if (position >= 0 && record(key, rowPositions) instanceof Map<?, ?> record) {
                        var expected = entered.computeIfAbsent(record.get(REFERENCE), reference -> new HashMap<>())
                                .computeIfAbsent(name(key), name -> new HashSet<>());
                        expected.add(value);
                        // Reviewed data win over internal information.
                        if (!isReviewed) {
                            expected.add(record.get(name(key)));
                        }
                    } else {
                        newValues.computeIfAbsent(array(key), array -> new HashMap<>()).put(name(key), value);
                    }
                    row.getValues().putLiteral(child.getId(), value);
                    isFieldEdited = position >= 0;
                }
                if (!(child instanceof ReplicatingContainerLayoutElement)) {
                    rate(row.getValues(), child, isFieldEdited);
                }
                isEdited |= isFieldEdited;
            }
            newValues.values().stream().filter(record -> !record.isEmpty()).forEach(added::add);
        }
        for (var position = 0; position < original.size(); position++) {
            if (!rows.contains(original.get(position))) {
                var rowPositions = append(positions, position);
                inputs(list).map(child -> record(path(listPath, child.getDestinationKey()), rowPositions)).forEach(record -> remove(record, isReviewed));
            }
        }
        values.putLiteral(list.getId(), rows.isEmpty() ? null : rows);
        areRowsChanged = !rows.equals(original);
        rate(values, list, areRowsChanged);
        return isEdited || !rows.equals(original);
    }

    private static Stream<TextInputElement> inputs(ReplicatingContainerLayoutElement list) {
        return list.getChildren().stream().filter(TextInputElement.class::isInstance).map(TextInputElement.class::cast);
    }

    private void remove(Object value, boolean isReviewed) {
        if (value instanceof Map<?, ?> record) {
            removed.add(record.get(REFERENCE));
            if (isReviewed) {
                removedByReview.add(record.get(REFERENCE));
            }
            record.values().forEach(entry -> {
                if (entry instanceof List<?> list) {
                    list.forEach(item -> remove(item, false));
                }
            });
        }
    }

    /** A field that somebody edited needs a comment. Lists rate their rows apart from the fields in them. */
    static void rate(AuthoredElementValues values, BaseFormElement field, boolean isEdited) {
        values.putLiteral(DataReviewForm.choiceId(field), isEdited ? "corrected" : "correct").putLiteral(DataReviewForm.noteId(field), "Geprüft");
    }

    private static String path(String path, String dataKey) {
        return dataKey.startsWith("people[") || dataKey.startsWith("addresses[") ? dataKey : path + dataKey;
    }

    private static String array(String key) {
        return key.substring(0, key.lastIndexOf("[*]"));
    }

    private static String name(String key) {
        return key.substring(key.lastIndexOf('.') + 1);
    }

    /** The record that contains the field, or {@code null} for a new one. */
    private static Object record(String key, List<Integer> positions) {
        Object value = data();
        var depth = 0;
        for (var segment : key.substring(0, key.lastIndexOf("[*]") + 3).split("\\.")) {
            value = value instanceof Map<?, ?> map ? map.get(segment.replace("[*]", "")) : null;
            var position = positions.get(depth++);
            value = value instanceof List<?> list && position >= 0 && position < list.size() ? list.get(position) : null;
        }
        return value;
    }

    private static List<Integer> append(List<Integer> positions, int position) {
        return Stream.concat(positions.stream(), Stream.of(position)).toList();
    }

    List<String> findProblems(Map<String, Object> after) {
        var problems = new ArrayList<String>();
        var earlier = new HashMap<Object, Map<?, ?>>();
        collectRecords(data(), earlier, new ArrayList<>());
        var newRecords = new ArrayList<Map<?, ?>>();
        var records = new HashMap<Object, Map<?, ?>>();
        collectRecords(after, records, newRecords);
        earlier.forEach((reference, record) -> {
            var found = records.get(reference);
            if (found == null) {
                if (!removed.contains(reference)) problems.add("lost " + record);
                return;
            }
            if (removedByReview.contains(reference)) {
                problems.add("not removed " + record);
            }
            record.forEach((key, value) -> {
                var expected = entered.getOrDefault(reference, Map.of()).getOrDefault(key, Set.of(value));
                if (!(value instanceof List<?>) && !expected.contains(found.get(key))) {
                    problems.add("changed " + key + " of " + record + " to " + found.get(key));
                }
            });
        });
        entered.forEach((reference, values) -> {
            if (!records.containsKey(reference)) problems.add("lost edit " + values);
        });
        for (var record : added) {
            if (newRecords.stream().noneMatch(found -> found.entrySet().containsAll(record.entrySet()))) {
                problems.add("lost new " + record);
            }
        }
        return problems;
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

    @Override
    public String toString() {
        return log.toString();
    }
}
