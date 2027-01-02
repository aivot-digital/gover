package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.enums.EffectiveValueSource;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElementColumn;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link DataReviewActionNodeV1Test} covers what a complete review saves. These tests cover the rules for the changes. */
class DataReviewChangesTest {
    private static final List<Map<String, Object>> PEOPLE = List.of(Map.of("name", "Kim", "school", "A", "ref", 1), Map.of("name", "Robin", "school", "B", "ref", 2));

    @Test
    void recordsInNestedListsKeepTheDataThatTheListsDoNotShow() throws Exception {
        var families = list("families", null, list("children", null, text("name", "families[*].children[*].name")));
        var data = Map.<String, Object>of("families", List.of(
                Map.of("code", "A", "children", List.of(Map.of("name", "Kim", "ref", 1), Map.of("name", "Robin", "ref", 2))),
                Map.of("code", "B", "children", List.of(Map.of("name", "Alex", "ref", 3)))));
        var kim = row(stored("families/0/children/0/"), "name", "Kim");
        var robin = stored("families/0/children/1/");
        var alex = row(stored("families/1/children/0/"), "name", "Alex");
        var shown = values("families", List.of(
                row(stored("families/0/"), "children", List.of(kim, row(robin, "name", "Robin"))),
                row(stored("families/1/"), "children", List.of(alex))));

        assertEquals(data, save(data, form(shown, shown, families)).data());

        var edited = values("families", List.of(
                row(stored("families/1/"), "children", List.of(row("new", "name", "Sam"), alex)),
                row(stored("families/0/"), "children", List.of(row(robin, "name", "Robyn")))));
        var work = save(data, form(shown, edited, families));
        assertEquals(Map.of("families", List.of(
                Map.of("code", "B", "children", List.of(Map.of("name", "Sam"), Map.of("name", "Alex", "ref", 3))),
                Map.of("code", "A", "children", List.of(Map.of("name", "Robyn", "ref", 2))))), work.data());
        assertEquals(List.of("families", 1, "children", 0, "name"), work.place(List.of("families", 0, "children", 1, "name")));
        assertEquals(List.of("families", 0, "children", 0), work.place(List.of("families", 1, "children", "new")));
        assertNull(work.place(List.of("families", 0, "children", 0)));
    }

    /** The lists have the array as their own one or only address it with their fields. */
    @Test
    void twoListsOfTheSameArrayMergeTheirEdits() throws Exception {
        for (var key : Arrays.asList("people", null)) {
            var lists = new BaseFormElement[]{
                    list("names", key, text("name", key == null ? "people[*].name" : "name")), list("schools", "people", text("school", "school"))};
            // Each text stands for the rows of a list: the numbers are stored ones, everything else is the value of a new one.
            assertMerged(lists, "1", "0 1", PEOPLE.get(1));
            assertMerged(lists, "1", "1", PEOPLE.get(1));
            assertMerged(lists, "", "0 1");
            assertMerged(lists, "1 0", "0 1", PEOPLE.get(1), PEOPLE.get(0));
            assertMerged(lists, "1 0", "1 0", PEOPLE.get(1), PEOPLE.get(0));
            assertMerged(lists, "0 1 Sam", "0 1", PEOPLE.get(0), PEOPLE.get(1), Map.of("name", "Sam"));
            assertMerged(lists, "0 Sam 1", "0 1", PEOPLE.get(0), Map.of("name", "Sam"), PEOPLE.get(1));
            // The first new row of each list is the same record.
            assertMerged(lists, "0 1 Sam", "0 1 C", PEOPLE.get(0), PEOPLE.get(1), Map.of("name", "Sam", "school", "C"));
            assertMerged(lists, "0 1 Sam Tom", "0 1 C", PEOPLE.get(0), PEOPLE.get(1), Map.of("name", "Sam", "school", "C"), Map.of("name", "Tom"));
            // One list removes the first record, and the other one adds another record.
            assertMerged(lists, "1", "0 1 C", PEOPLE.get(1), Map.of("school", "C"));
        }
    }

    @Test
    void twoDifferentOrdersContradictEachOther() {
        var data = Map.<String, Object>of("people", List.of(Map.of("name", "Kim"), Map.of("name", "Robin"), Map.of("name", "Ada")));
        var shown = shownLists(data);
        var edited = new EffectiveElementValues();
        edited.put("names", rows("names", "name", data, "1 0 2"));
        edited.put("schools", rows("schools", "school", data, "0 2 1"));

        assertStopped(data, form(shown, edited, list("names", "people", text("name", "name")), list("schools", "people", text("school", "school"))), "names", "schools");
    }

    @Test
    void aFieldWithoutAValueAddsNoRecordToAShorterArray() throws Exception {
        var people = list("people", null, text("name", "people[*].name"), text("title", "jobs[*].title"));
        var data = Map.<String, Object>of("people", List.of(Map.of("name", "Kim"), Map.of("name", "Robin")), "jobs", List.of(Map.of("title", "Amt")));
        // The job of the second person is hidden, so it has no value.
        var kim = row(stored("people/0/"), "name", "Kim");
        kim.getValues().put("title", "Amt");
        var shown = values("people", List.of(kim, row(stored("people/1/"), "name", "Robin")));
        assertEquals(data, save(data, form(shown, shown, people)).data());

        var edited = values("people", List.of(kim, row(stored("people/1/"), "name", "Robyn")));
        assertEquals(Map.of("people", List.of(Map.of("name", "Kim"), Map.of("name", "Robyn")), "jobs", data.get("jobs")), save(data, form(shown, edited, people)).data());
    }

    @Test
    void aDataKeyWithAnIndexAddsTheRecordsUpToIt() throws Exception {
        var data = Map.<String, Object>of("people", PEOPLE);
        var saved = save(data, form(values("fourth", null), values("fourth", "Sam"), text("fourth", "people[3].name")));
        assertEquals(Map.of("people", List.of(PEOPLE.get(0), PEOPLE.get(1), Map.of(), Map.of("name", "Sam"))), saved.data());
    }

    /** A change for a record that no other change adds must not replace the array by an object. */
    @Test
    void aChangeWithoutItsRecordNeverReplacesAnArray() {
        var changes = new DataReviewChanges(List.of(new DataReviewChanges.Change(List.of("people", "+2", "name"), "Sam", null, false, null)));
        assertThrows(IllegalStateException.class, () -> changes.apply(Map.of("people", PEOPLE), true));
    }

    @Test
    void theReviewedDataAreAvailableWithoutTheInternalChanges() throws Exception {
        var data = Map.<String, Object>of("city", "Musterstadt", "note", "alt");
        var reviewed = form(values("city", "Musterstadt"), values("city", "Neustadt"), text("city", "city"));
        var internal = form(new DataReviewChanges.View(group(text("note", "note")), derived(values("note", "neu"))), new DataReviewChanges.View(group(text("note", "note")), derived(values("note", "alt"))), true);

        var collected = DataReviewChanges.collect(data, DataReviewChanges.NONE, List.of(reviewed, internal), true);

        assertEquals(Map.of("city", "Neustadt", "note", "alt"), collected.changes().apply(data, false).data());
        var work = collected.changes().apply(data, true);
        assertEquals(Map.of("city", "Neustadt", "note", "neu"), work.data());
        assertEquals(Map.of("city", "Neustadt"), work.select(collected));
        assertEquals(Map.of("city", "Musterstadt", "note", "alt"), data);
    }

    @Test
    void computedRowsReplaceOnlyRecordsThatTheyShowCompletely() throws Exception {
        var table = new TableInputElement().setFields(List.of(new TableInputElementColumn().setKey("name").setLabel("Name")));
        table.setId("table");
        table.setLabel("table");
        table.setDestinationKey("people");
        var before = values("table", List.of(Map.of("name", "Kim")));
        var after = values("table", List.of(Map.of("name", "Robin"), Map.of("name", "Sam")));
        for (var isInternal : List.of(false, true)) {
            var form = form(new DataReviewChanges.View(group(table), computed(after)), new DataReviewChanges.View(group(table), computed(before)), isInternal);
            assertEquals(Map.of("people", after.get("table")), save(Map.of("people", before.get("table")), form).data());
            assertEquals(Map.of("people", after.get("table")), save(Map.of(), form).data());

            var data = Map.<String, Object>of("people", PEOPLE);
            if (!isInternal) {
                assertStopped(data, form, "table");
                continue;
            }
            var collected = DataReviewChanges.collect(data, DataReviewChanges.NONE, List.of(form), true);
            assertEquals(Set.of("Interne Zusatzinformationen › table"), collected.skipped());
            assertEquals(data, collected.changes().apply(data, true).data());
        }
    }

    private static void assertMerged(BaseFormElement[] lists, String names, String schools, Object... expected) throws ResponseException {
        var data = Map.<String, Object>of("people", PEOPLE);
        var edited = new EffectiveElementValues();
        edited.put("names", rows("names", "name", data, names));
        edited.put("schools", rows("schools", "school", data, schools));
        assertEquals(Map.of("people", List.of(expected)), save(data, form(shownLists(data), edited, lists)).data(), names + " | " + schools);
    }

    private static EffectiveElementValues shownLists(Map<String, Object> data) {
        var all = ((List<?>) data.get("people")).size() == 2 ? "0 1" : "0 1 2";
        var shown = new EffectiveElementValues();
        shown.put("names", rows("names", "name", data, all));
        shown.put("schools", rows("schools", "school", data, all));
        return shown;
    }

    private static List<EffectiveReplicatingContainerLayoutElementValue> rows(String list, String field, Map<String, Object> data, String rows) {
        return Stream.of(rows.split(" ")).filter(row -> !row.isEmpty()).map(row -> row.matches("\\d")
                ? row(stored(list + "/" + row + "/"), field, ((Map<?, ?>) ((List<?>) data.get("people")).get(Integer.parseInt(row))).get(field))
                : row(list + row, field, row)).toList();
    }

    /** Saves the edits of the form. The order of its inputs must not matter. */
    private static DataReviewChanges.Work save(Map<String, Object> data, DataReviewChanges.Form form) throws ResponseException {
        var work = DataReviewChanges.collect(data, DataReviewChanges.NONE, List.of(form), true).changes().apply(data, true);
        assertEquals(work.data(), DataReviewChanges.collect(data, DataReviewChanges.NONE, List.of(reversed(form)), true).changes().apply(data, true).data());
        return work;
    }

    private static void assertStopped(Map<String, Object> data, DataReviewChanges.Form form, String... labels) {
        for (var ordered : List.of(form, reversed(form))) {
            var error = assertThrows(ResponseException.class, () -> DataReviewChanges.collect(data, DataReviewChanges.NONE, List.of(ordered), true));
            Stream.of(labels).forEach(label -> assertTrue(error.getMessage().contains("„" + label + "“"), error.getMessage()));
        }
    }

    private static DataReviewChanges.Form reversed(DataReviewChanges.Form form) {
        var inputs = group(new ArrayList<>(form.edited().inputs().getChildren()).reversed().toArray(BaseFormElement[]::new));
        return form(new DataReviewChanges.View(inputs, form.edited().derived()), new DataReviewChanges.View(inputs, form.unedited().derived()), form.internal());
    }

    private static DataReviewChanges.Form form(EffectiveElementValues shown, EffectiveElementValues edited, BaseFormElement... inputs) {
        return form(new DataReviewChanges.View(group(inputs), derived(edited)), new DataReviewChanges.View(group(inputs), derived(shown)), false);
    }

    /** A form of the first turn. */
    private static DataReviewChanges.Form form(DataReviewChanges.View edited, DataReviewChanges.View unedited, boolean internal) {
        return new DataReviewChanges.Form(edited, unedited, unedited, internal);
    }

    private static DerivedRuntimeElementData derived(EffectiveElementValues values) {
        return new DerivedRuntimeElementData().setEffectiveValues(values);
    }

    private static DerivedRuntimeElementData computed(EffectiveElementValues values) {
        var states = new ComputedElementStates();
        values.keySet().forEach(id -> states.put(id, new ComputedElementState().setValueSource(EffectiveValueSource.Derived)));
        return derived(values).setElementStates(states);
    }

    private static EffectiveElementValues values(String id, Object value) {
        var values = new EffectiveElementValues();
        values.put(id, value);
        return values;
    }

    private static EffectiveReplicatingContainerLayoutElementValue row(String id, String field, Object value) {
        return new EffectiveReplicatingContainerLayoutElementValue().setId(id).setValues(values(field, value));
    }

    private static String stored(String rowPath) {
        return AuthoredInputValueService.rowId(rowPath);
    }

    private static GroupLayoutElement group(BaseFormElement... children) {
        var group = new GroupLayoutElement();
        group.setId("group");
        group.setChildren(List.of(children));
        return group;
    }

    private static ReplicatingContainerLayoutElement list(String id, String destinationKey, BaseFormElement... children) {
        var list = new ReplicatingContainerLayoutElement();
        list.setId(id);
        list.setLabel(id);
        list.setDestinationKey(destinationKey);
        list.setChildren(List.of(children));
        return list;
    }

    private static TextInputElement text(String id, String destinationKey) {
        var text = new TextInputElement();
        text.setId(id);
        text.setLabel(id);
        text.setDestinationKey(destinationKey);
        return text;
    }
}
