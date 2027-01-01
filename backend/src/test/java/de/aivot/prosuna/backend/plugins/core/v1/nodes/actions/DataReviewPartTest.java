package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DataReviewPartTest {
    /** A table with the columns name, city and age, whose rows name their record. Staff turn the first value into the second one. */
    @Test
    void aCorrectionInATableStaysOpenWhileItIsInPlace() {
        // One cell, no matter what happens to the other cells and rows.
        for (var answer : List.of("1:Kimberly A 1, 2:Bobby B 2", "1:Kimberly A 9, 2:Robin B 2", "1:Kimberly C 9, 2:Robin B 2", "1:Kimberly A 1", "2:Robin B 2, 1:Kimberly B 9",
                "1:Kimberly B 2, 2:Robin A 1", "3:Tom C 3, 1:Kimberly A 1")) {
            assertOpen(1, "1:Kim A 1, 2:Robin B 2", "1:Kimberly A 1, 2:Robin B 2", answer);
        }
        assertOpen(1, "1:Kim A 1, 2:Robin B 2", "1:Kimberly A 1, 2:Robin B 2", "1:Kimberly A 9, 2:Robin B 2", "1:Kimberly C 9, 2:Robin B 2", "1:Kimberly C 9");
        // The address says nothing about which row is which.
        assertOpen(1, "1:Kim A 7, 2:Robin B 8", "1:Kim A 8, 2:Robin B 8", "1:Kim C 8, 2:Robin A 9");
        assertOpen(1, "1:Kim A 1, 2:Robin B 2", "1:Kim - 1, 2:Robin B 2", "1:Kim - 1, 2:Robin - 2");
        assertOpen(1, "1:Kim A 1, 2:Robin A 1", "1:Robin A 1, 2:Robin A 1", "1:Robin A 1, 2:Bobby A 1");
        // Rows that somebody removed, added or moved.
        assertOpen(1, "1:Kim A 1, 2:Robin B 2", "2:Robin B 2", "2:Bobby B 2");
        assertOpen(1, "1:Kim A 1, 2:Robin B 2", "2:Robin B 2", "2:Robin B 2, 3:Kim A 9");
        assertOpen(1, "1:Kim A 1, 2:Kim A 1, 3:Robin B 2", "3:Robin B 2", "3:Robin B 2, 4:Kim A 1");
        assertOpen(1, "1:Kim A 1", "", "2:Tom C 3");
        assertOpen(1, "1:Kim A 1", "1:Kim A 1, 2:Tom C 3", "1:Kimmy A 1, 2:Tom C 3");
        assertOpen(1, "1:Kim A 1, 2:Robin B 2", "2:Robin B 2, 1:Kim A 1", "2:Robin B 2, 1:Kim A 1, 3:Tom C 3");
        assertOpen(1, "1:Kim A 1, 2:Robin B 2", "2:Robin B 2, 3:Alex A 5", "2:Robin B 2");
        // Several corrections are settled one by one, also in a row that was empty.
        assertOpen(2, "1:- - -, 2:- - -", "1:Kim A 1, 2:- - -", "1:Kim A 2, 2:- - -");
        assertOpen(1, "1:Kim A 1, 2:Robin B 2", "1:Kimberly A 7, 2:Robin B 2", "1:Kim A 7, 2:Robin B 2");
        assertOpen(1, "1:Kim A 1, 2:Robin B 2", "1:Kimberly A 1, 2:Bobby B 2, 3:Tom C 3", "1:Kim A 1, 2:Bobby B 2");
    }

    @Test
    void aCorrectionInATableIsSettledWhenItIsChanged() {
        for (var changed : List.of("1:Kim A 1, 2:Robin B 2", "1:Kimmy A 1, 2:Robin B 2", "1:- A 1, 2:Robin B 2", "1:Kimmy C 9, 2:Robin B 2", "2:Robin B 2",
                "1:Kimmy A 1, 2:Kimberly B 9, 3:Tom C 3", "")) {
            assertOpen(0, "1:Kim A 1, 2:Robin B 2", "1:Kimberly A 1, 2:Robin B 2", changed);
        }
        assertOpen(0, "1:Kim A 1, 2:Robin B 2", "1:Kim B 1, 2:Robin B 2", "1:Kim A 1, 2:Bobby B 2, 3:Tom B 3");
        assertOpen(0, "1:Kim A 1", "1:Kim A 1, 2:Kim A 1", "1:Kim A 1");
        assertOpen(0, "1:Kim A 1, 2:Robin B 2", "1:Kim - 1, 2:Robin - 2", "1:Kim A 1, 2:Robin B 2");
        // Nobody can bring back a removed row itself, so a new one with the same contents counts.
        assertOpen(0, "1:Kim A 1, 2:Robin B 2", "2:Robin B 2", "2:Bobby B 2, 3:Kim A 1");
        assertOpen(0, "1:Kim A 1, 2:Kim A 1", "", "3:Kim A 1", "3:Kim A 1, 4:Kim A 1");
        assertOpen(0, "1:Kim A 1", "1:Kim A 1, 2:Tom C 3", "1:Kim A 1");
        assertOpen(0, "1:Kim A 1", "1:Kim A 1, 2:Tom C 3", "1:Kim A 1, 2:Tim C 3");
        assertOpen(0, "1:Kim A 1, 2:Robin B 2", "2:Robin B 2, 1:Kim A 1", "1:Kim A 1, 2:Robin B 2");
        // Staff can also add and edit rows at once.
        assertOpen(0, "1:Kim A 1, 2:Robin B 2", "1:Kimberly A 1, 2:Robin B 2, 3:Tom C 3", "1:Kimmy A 1, 2:Robin B 2");
        // Taking a correction back in several steps.
        assertOpen(0, "1:Kim A 1, 2:Robin B 2", "1:Kimberly A 1, 2:Robin B 2", "1:Kimberly A 9, 2:Robin B 2", "1:Kim A 9, 2:Robin B 2");
    }

    /** Computed rows name no record, so nobody can tell which one somebody corrected. */
    @Test
    void onlyAnAgreementSettlesACorrectionInATableWithoutRecords() {
        assertOpen(1, "Kim A 1, Robin B 2", "Kimberly A 1, Robin B 2", "Kim A 1, Robin B 2");
        assertOpen(1, "Kim A 1", "1:Kimberly A 1", "1:Kim A 1");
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

    /** Its source can change a computed table while the correction waits for an answer. */
    @Test
    void aCorrectionStaysOpenIfItIsGoneWithoutAnAnswer() {
        var parts = DataReviewPart.between(table("1:Ada A 1, 2:Bob B 2"), table("1:Ada A 9, 3:Kim B 2"));
        assertEquals(3, parts.size());
        assertEquals(parts.stream().filter(part -> part.kind() == DataReviewPart.Kind.Added || part.entry() != null).toList(),
                DataReviewPart.stillInPlace(parts, table("4:Tom C 3"), table("4:Tim C 3, 5:Bob B 2")));
        assertEquals(1, DataReviewPart.stillInPlace(DataReviewPart.between(List.of("a"), List.of("a", "c")), List.of("a"), List.of("b")).size());
    }

    @Test
    void staffReplaceTheirOwnCorrection() {
        var parts = DataReviewPart.between(table("1:Kim A 1, 2:Robin B 2"), table("1:Kimberly A 1, 2:Robin B 2"));
        assertEquals(1, DataReviewPart.stillInPlace(parts, table("1:Kimberly A 1, 2:Robin B 2"), table("1:Kimberly A 1, 2:Bobby B 2")).size());
        assertEquals(0, DataReviewPart.stillInPlace(parts, table("1:Kimberly A 1, 2:Robin B 2"), table("1:Kimber A 1, 2:Robin B 2")).size());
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
            var cells = row.substring(row.indexOf(':') + 1).split(" ");
            var values = new LinkedHashMap<String, Object>();
            if (row.contains(":")) {
                values.put(TableInputElement.RECORD_KEY, "/people/" + row.substring(0, row.indexOf(':')));
            }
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
