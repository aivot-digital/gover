package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DataReviewPartTest {
    /** A table with the columns name, city and age. Staff turn the first value into the second one. */
    @Test
    void aCorrectionInATableStaysOpenWhileItIsInPlace() {
        // One cell, in which the other rows can have the same value.
        assertOpen(1, "Kim A 1, Robin B 2", "Kimberly A 1, Robin B 2", "Kimberly A 1, Bobby B 2");
        assertOpen(1, "Kim A 1, Robin B 2", "Kimberly A 1, Robin B 2", "Kimberly A 9, Robin B 2");
        assertOpen(1, "Kim A 1, Robin B 2", "Kimberly A 1, Robin B 2", "Kimberly A 9, Robin B 2", "Kimberly C 9, Robin B 2", "Kimberly C 9");
        assertOpen(1, "Kim A 1, Robin B 2", "Kimberly A 1, Robin B 2", "Kimberly A 1");
        assertOpen(1, "Pat C 3, Kim A 1", "Pat C 3, Kimberly A 1", "Kimberly A 9");
        assertOpen(1, "Kim A 1, Robin B 2", "Kim B 1, Robin B 2", "Kim B 1, Robin A 2");
        assertOpen(1, "Kim A 1, Robin B 2", "Kim B 1, Robin B 2", "Kimmy B 1, Robin C 2");
        assertOpen(1, "Kim A 1, Robin B 2", "Kim - 1, Robin B 2", "Kim - 1, Robin - 2");
        assertOpen(1, "Kim A 1, Robin A 1", "Robin A 1, Robin A 1", "Robin A 1, Bobby A 1");
        assertOpen(1, "Kim A 1, Robin A 1", "Robin A 1, Robin A 1", "Robin A 1");
        // Another row that takes the place of the corrected one and has the same city.
        assertOpen(1, "Ada A 1, Kim A 2", "Ada A 1, Kimberly A 2", "Kimberly B 2, Tom A 3");
        assertOpen(1, "Ada A 1, Kim A 2", "Ada A 1, Kimberly A 2", "Kimberly B 9, Tom A 2");
        // Rows that somebody removed, added, moved or emptied.
        assertOpen(1, "Kim A 1, Robin B 2", "Robin B 2", "Bobby B 2");
        assertOpen(1, "Kim A 1, Robin B 2", "Robin B 2", "Robin B 2, Kim A 9");
        assertOpen(1, "Kim A 1, Kim A 1, Robin B 2", "Robin B 2", "Robin B 2, Kim A 1");
        assertOpen(1, "Kim A 1", "", "Tom C 3");
        assertOpen(1, "Kim A 1", "Kim A 1, Tom C 3", "Kimmy A 1, Tom C 3");
        assertOpen(1, "Kim A 1, Robin B 2", "Robin B 2, Kim A 1", "Robin B 2, Kim A 1, Tom C 3");
        // Removing a row and adding another one is no edit, not even with a common cell.
        assertOpen(1, "Kim A 1, Robin B 2", "Robin B 2, Alex A 5", "Robin B 2");
        // Several corrections are settled one by one, also in a row that was empty.
        assertOpen(2, "- - -, - - -", "Kim A 1, - - -", "Kim A 2, - - -");
        assertOpen(1, "Kim A 1, Robin B 2", "Kimberly A 7, Robin B 2", "Kim A 7, Robin B 2");
        assertOpen(1, "Kim A 1, Robin B 2", "Kimberly A 1, Bobby B 2, Tom C 3", "Kim A 1, Bobby B 2");
    }

    @Test
    void aCorrectionInATableIsSettledWhenItIsChanged() {
        for (var changed : List.of("Kim A 1, Robin B 2", "Kimmy A 1, Robin B 2", "- A 1, Robin B 2", "Kimmy C 9, Robin B 2", "Robin B 2", "Kimmy A 1, Bobby B 9, Tom C 3", "")) {
            assertOpen(0, "Kim A 1, Robin B 2", "Kimberly A 1, Robin B 2", changed);
        }
        assertOpen(0, "Kim A 1, Robin B 2", "Kim B 1, Robin B 2", "Kim A 1, Robin B 2");
        assertOpen(0, "Kim A 1, Robin B 2", "Kim B 1, Robin B 2", "Kim A 1, Bobby B 2, Tom B 3");
        assertOpen(0, "Kim A 1, Robin A 1", "Robin A 1, Robin A 1", "Kim A 1, Robin A 1");
        assertOpen(0, "Kim - -, Robin - -", "Robin - -, Robin - -", "Kim - -, Robin - -");
        assertOpen(0, "Kim A 1", "Kim A 1, Kim A 1", "Kim A 1");
        assertOpen(0, "Pat C 3, Kim A 1, Kim A 1", "Kim A 1, Kim A 1", "Kim A 1, Kim A 1, Pat C 3");
        assertOpen(0, "Kim A 1, Robin B 2", "Kim - 1, Robin - 2", "Kim A 1, Robin B 2");
        assertOpen(0, "Kim A 1, Robin B 2", "Robin B 2", "Bobby B 2, Kim A 1");
        assertOpen(0, "Kim A 1", "Kim A 1, Tom C 3", "Kim A 1");
        assertOpen(0, "Kim A 1", "Kim A 1, Tom C 3", "Kim A 1, Tim C 3");
        assertOpen(0, "Kim A 1, Robin B 2", "Robin B 2, Kim A 1", "Kim A 1, Robin B 2");
        // Staff can also add and edit rows at once.
        assertOpen(0, "Kim A 1, Robin B 2", "Kimberly A 1, Robin B 2, Tom C 3", "Kimmy A 1, Robin B 2");
        // Taking a correction back in several steps.
        assertOpen(0, "Kim A 1, Kim A 1", "", "Kim A 1", "Kim A 1, Kim A 1");
        assertOpen(0, "Kim A 1, Robin B 2", "Kimberly A 1, Robin B 2", "Kimberly A 9, Robin B 2", "Kim A 9, Robin B 2");
    }

    @Test
    void aCorrectionOfOtherValuesWithPartsIsSettledByPart() {
        var range = Map.of("start", "2026-01-01", "end", "2026-01-31");
        var corrected = Map.of("start", "2026-01-05", "end", "2026-01-31");
        assertOpen(1, range, corrected, Map.of("start", "2026-01-05", "end", "2026-02-28"));
        assertOpen(1, range, corrected, Map.of("start", "2026-01-05"));
        assertOpen(0, range, corrected, Map.of("start", "2026-01-02", "end", "2026-01-31"));
        assertOpen(0, range, corrected, null);
        assertOpen(1, range, null, Map.of("start", "2026-01-01"));

        assertOpen(1, List.of("a"), List.of("a", "c"), List.of("a", "c", "d"));
        assertOpen(1, List.of("a"), List.of("a", "c"), List.of("c"));
        assertOpen(0, List.of("a"), List.of("a", "c"), List.of("a", "d"));
        assertOpen(1, List.of("a", "b"), List.of("b"), List.of("b", "d"));
        assertOpen(1, List.of("a"), List.of("c"), List.of());
        assertOpen(0, List.of("a"), List.of("c"), List.of("a"));

        // A file that somebody uploads again has another name and address in the storage.
        assertOpen(1, List.of(file("a", 1)), List.of(file("a", 1), file("b", 2)), List.of(file("b", 2)));
        assertOpen(1, List.of(file("a", 1)), List.of(), List.of(file("b", 2)));
        assertOpen(0, List.of(file("a", 1)), List.of(file("b", 2)), List.of(file("a", 3)));
        assertEquals(List.of(), DataReviewPart.between("Kim", "Kimberly"));
    }

    @Test
    void aPointOnAMapCountsAsAWhole() {
        assertEquals(List.of(), DataReviewPart.between(Map.of("latitude", 52.1, "longitude", 10.1, "address", "Weg 1"), Map.of("latitude", 52.2, "longitude", 10.2, "address", "Weg 1")));
        assertEquals(List.of(), DataReviewPart.between(null, Map.of("latitude", 52.2, "longitude", 10.2)));
    }

    @Test
    void aCorrectionFollowsAChangeWithoutAnAnswer() {
        var before = table("Ada A 1");
        var corrected = table("Ada A 1, Kim B 2, Tom C 3");
        var parts = DataReviewPart.between(before, corrected);
        var moved = DataReviewPart.follow(parts, corrected, table("Bob D 4, Ada A 1, Kim B 2, Tom C 3"));
        assertEquals(List.of(2, 3), moved.stream().map(DataReviewPart::index).toList());
        assertEquals(1, DataReviewPart.stillInPlace(moved, table("Bob D 4, Ada A 1, Kim B 2, Tom C 3"), table("Bob D 4, Ada A 1, Tom C 3")).size());

        // The rows are gone without an answer, so only an agreement settles them.
        var gone = DataReviewPart.follow(parts, corrected, before);
        assertEquals(List.of(-1, -1), gone.stream().map(DataReviewPart::index).toList());
        assertEquals(gone, DataReviewPart.follow(gone, before, table("Bob D 4")));
        assertEquals(gone, DataReviewPart.stillInPlace(gone, before, table("Bob D 4")));
        assertEquals(parts, DataReviewPart.stillInPlace(parts, before, table("Bob D 4")));
    }

    @Test
    void staffReplaceTheirOwnCorrection() {
        var parts = DataReviewPart.between(table("Kim A 1, Robin B 2"), table("Kimberly A 1, Robin B 2"));
        assertEquals(1, DataReviewPart.stillInPlace(parts, table("Kimberly A 1, Robin B 2"), table("Kimberly A 1, Bobby B 2")).size());
        assertEquals(0, DataReviewPart.stillInPlace(parts, table("Kimberly A 1, Robin B 2"), table("Kimber A 1, Robin B 2")).size());
    }

    private static void assertOpen(int expected, String before, String corrected, String... answers) {
        assertOpen(expected, table(before), table(corrected), Arrays.stream(answers).map(DataReviewPartTest::table).toArray());
    }

    /** @param answers what the participant makes of the corrected value in each round */
    private static void assertOpen(int expected, Object before, Object corrected, Object... answers) {
        var parts = DataReviewPart.between(before, corrected);
        var current = corrected;
        for (var answer : answers == null ? new Object[]{null} : answers) {
            // The parts are stored between the rounds.
            parts = DataReviewPart.stillInPlace(JsonMapperFactory.Utils.convertToList(DataReviewState.toJsonValue(parts), DataReviewPart.class), current, answer);
            current = answer;
        }
        assertEquals(expected, parts.size(), before + " -> " + corrected + " -> " + Arrays.toString(answers) + ": " + parts);
    }

    private static List<Map<String, Object>> table(String rows) {
        var table = new ArrayList<Map<String, Object>>();
        for (var row : rows.isEmpty() ? new String[0] : rows.split(", ")) {
            var cells = row.split(" ");
            var values = new LinkedHashMap<String, Object>();
            values.put("name", "-".equals(cells[0]) ? "" : cells[0]);
            values.put("city", "-".equals(cells[1]) ? null : cells[1]);
            values.put("age", "-".equals(cells[2]) ? null : Integer.valueOf(cells[2]));
            table.add(values);
        }
        return table;
    }

    private static Map<String, Object> file(String name, int number) {
        return Map.of("name", "Nachweis-" + number + ".pdf", "originalFileName", name + ".pdf", "uri", "process-instance-attachment:" + number, "size", 10);
    }
}
