package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The write itself is correct for all known edits, so these tests damage its result. */
class DataReviewWriteCheckTest {
    private static final Map<String, Object> EARLIER_DATA = Map.of(
            "city", "Musterstadt",
            "people", List.of(Map.of("name", "Kim", "ref", 1), Map.of("name", "Robin", "ref", 2, "jobs", List.of(Map.of("title", "Amt")))),
            "tags", List.of("a", "b"),
            "other", Map.of("records", List.of(Map.of("ref", 3))));

    @Test
    void acceptsAnUnchangedAndAnEditedResult() {
        assertEquals(Set.of(), check(List.of("Kim", "Robin"), data -> { }));
        assertEquals(Set.of(), check(List.of("Kim", "Bobby"), data -> person(data, 1).put("name", "Bobby")));
        assertEquals(Set.of(), check(List.of("Kim", "Robin", "Tom"), data -> people(data).add(Map.of("name", "Tom"))));
        // The order of the rows does not matter.
        assertEquals(Set.of(), check(List.of("Kim", "Robin"), data -> people(data).addFirst(people(data).removeLast())));
    }

    @Test
    void namesTheFieldsWhoseDataWouldBeLost() {
        assertEquals(Set.of("Personen"), check(List.of("Kim", "Robin"), data -> people(data).removeFirst()));
        assertEquals(Set.of("Personen"), check(List.of("Kim", "Robin"), data -> person(data, 0).remove("ref")));
        assertEquals(Set.of("Personen"), check(List.of("Kim", "Robin"), data -> person(data, 1).remove("jobs")));
        assertEquals(Set.of("Personen › Name"), check(List.of("Kim", "Robin"), data -> person(data, 0).put("name", "Robin")));
        assertEquals(Set.of("Personen › Name"), check(List.of("Kim", "Bobby"), data -> { }));
        assertEquals(Set.of("Personen › Name"), check(List.of("Kim", "Robin", "Tom"), data -> { }));
        assertEquals(Set.of("Personen"), check(List.of("Robin"), data -> { }));
        // Data that no field shows are named by their key.
        assertEquals(Set.of("city"), check(List.of("Kim", "Robin"), data -> data.put("city", null)));
        assertEquals(Set.of("tags"), check(List.of("Kim", "Robin"), data -> data.put("tags", List.of("b"))));
        assertEquals(Set.of("other"), check(List.of("Kim", "Robin"), data -> data.remove("other")));
    }

    /** @param names the names in the form, where the known ones stand for the rows of the earlier data */
    private static Set<String> check(List<String> names, Consumer<Map<String, Object>> damage) {
        var name = new TextInputElement();
        name.setId("name");
        name.setLabel("Name");
        name.setDestinationKey("name");
        var people = new ReplicatingContainerLayoutElement();
        people.setId("people");
        people.setLabel("Personen");
        people.setDestinationKey("people");
        people.setChildren(List.of(name));
        var check = new DataReviewWriteCheck(EARLIER_DATA);
        var values = new AuthoredElementValues().putLiteral("people", rows(names));
        check.addForm(true, List.<BaseFormElement>of(people), DataReviewForm.literals(values), new AuthoredElementValues().putLiteral("people", rows(List.of("Kim", "Robin"))), List.of(people));
        var written = JsonMapperFactory.Utils.convertToMapPreservingNulls(check.markedData());
        damage.accept(written);
        return check.findAffectedFields(written);
    }

    private static List<ReplicatingContainerLayoutElementValue> rows(List<String> names) {
        return names.stream().map(name -> new ReplicatingContainerLayoutElementValue()
                // Bobby is the new name of Robin.
                .setId("Bobby".equals(name) ? "Robin" : name)
                .setValues(new AuthoredElementValues().putLiteral("name", name))).toList();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> people(Map<String, Object> data) {
        return (List<Object>) data.get("people");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> person(Map<String, Object> data, int index) {
        return (Map<String, Object>) people(data).get(index);
    }
}
