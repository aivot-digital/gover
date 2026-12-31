package de.aivot.prosuna.backend.submission.services;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DateInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DateTimeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RangeInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TimeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TimeRangeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.SummaryLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.BaseStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.utils.ApplicationTimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DestinationKeyPayloadServiceTest {
    private final ElementDataTransformService service = new ElementDataTransformService();
    private ZoneId originalZoneId;

    @BeforeEach
    void configureApplicationTimeZone() {
        originalZoneId = ApplicationTimeZone.getZoneId();
        ApplicationTimeZone.configure(ZoneId.of("Europe/Berlin"));
    }

    @AfterEach
    void restoreApplicationTimeZone() {
        ApplicationTimeZone.configure(originalZoneId);
    }

    @Test
    void shouldBuildPayloadFromDestinationKeys() {
        var firstName = new TextInputElement();
        firstName.setId("firstName");
        firstName.setDestinationKey("person.first_name");

        var street = new TextInputElement();
        street.setId("street");
        street.setDestinationKey("person.address.street");

        var ignored = new TextInputElement();
        ignored.setId("ignored");

        var hidden = new TextInputElement();
        hidden.setId("hidden");
        hidden.setDestinationKey("person.last_name");

        var group = new GroupLayoutElement();
        group.setChildren(new LinkedList<>(List.of(firstName, street, ignored, hidden)));

        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("firstName", "Ada");
        effectiveValues.put("street", "Main Street 1");
        effectiveValues.put("ignored", "should-not-be-exported");

        var payload = service.buildPayload(createRoot(group), effectiveValues);

        assertEquals(
                Map.of(
                        "person", Map.of(
                                "first_name", "Ada",
                                "address", Map.of("street", "Main Street 1")
                        )
                ),
                payload
        );
    }

    @Test
    void shouldBuildUpdatedProcessDataWithoutMutatingCurrentProcessData() {
        var name = new TextInputElement();
        name.setId("name");
        name.setDestinationKey("person.name");

        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("name", "Ada");
        var derivedRuntimeData = new DerivedRuntimeElementData()
                .setEffectiveValues(effectiveValues);

        var person = new LinkedHashMap<String, Object>();
        person.put("name", "Vorheriger Name");
        person.put("reference", "bleibt erhalten");
        var currentProcessData = new LinkedHashMap<String, Object>();
        currentProcessData.put("person", person);
        currentProcessData.put("optional", null);

        var updatedProcessData = service.buildUpdatedProcessData(
                List.of(createRoot(name)),
                derivedRuntimeData,
                currentProcessData,
                new AuthoredElementValues()
        );

        var expectedPerson = new LinkedHashMap<String, Object>();
        expectedPerson.put("name", "Ada");
        expectedPerson.put("reference", "bleibt erhalten");
        var expectedProcessData = new LinkedHashMap<String, Object>();
        expectedProcessData.put("person", expectedPerson);
        expectedProcessData.put("optional", null);
        assertEquals(expectedProcessData, updatedProcessData);
        assertEquals("Vorheriger Name", person.get("name"));
        assertNull(currentProcessData.get("optional"));
        assertNotSame(currentProcessData, updatedProcessData);
    }

    @Test
    void shouldKeepUnmappedDataWithNestedRowsThatOnlyTheirFieldsAddress() {
        var childName = new TextInputElement();
        childName.setId("childName");
        childName.setDestinationKey("families[*].children[*].name");
        var children = new ReplicatingContainerLayoutElement();
        children.setId("children");
        children.setChildren(new LinkedList<>(List.of(childName)));
        var families = new ReplicatingContainerLayoutElement();
        families.setId("families");
        families.setChildren(new LinkedList<>(List.of(children)));

        var currentValues = new AuthoredElementValues().putLiteral("families", List.of(
                row("f1", "children", List.of(row("c1", "childName", "Kim"), row("c2", "childName", "Robin"))),
                row("f2", "children", List.of(row("c3", "childName", "Alex")))));
        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("families", List.of(
                Map.of("id", "f2", "values", Map.of("children", List.of(
                        Map.of("id", "new", "values", Map.of("childName", "Sam")),
                        Map.of("id", "c3", "values", Map.of("childName", "Alex"))))),
                Map.of("id", "f1", "values", Map.of("children", List.of(
                        Map.of("id", "c2", "values", Map.of("childName", "Robyn")))))));

        var updated = service.buildUpdatedProcessData(
                List.of(createRoot(families)),
                new DerivedRuntimeElementData().setEffectiveValues(effectiveValues),
                Map.of("families", List.of(
                        Map.of("code", "A", "children", List.of(Map.of("name", "Kim", "ref", 1), Map.of("name", "Robin", "ref", 2))),
                        Map.of("code", "B", "children", List.of(Map.of("name", "Alex", "ref", 3))))),
                currentValues
        );

        assertEquals(Map.of("families", List.of(
                Map.of("code", "B", "children", List.of(Map.of("name", "Sam"), Map.of("name", "Alex", "ref", 3))),
                Map.of("code", "A", "children", List.of(Map.of("name", "Robyn", "ref", 2)))
        )), updated);
    }

    @Test
    void shouldKeepUnmappedDataOfRowsThatTwoContainersShare() {
        for (var containerKey : Arrays.asList("children", null)) {
            var prefix = containerKey == null ? "children[*]." : "";
            var group = new GroupLayoutElement();
            group.addChild(container("names", containerKey, "childName", prefix + "name"));
            group.addChild(container("schools", containerKey, "school", prefix + "school"));
            var currentValues = new AuthoredElementValues()
                    .putLiteral("names", List.of(row("n1", "childName", "Kim"), row("n2", "childName", "Robin")))
                    .putLiteral("schools", List.of(row("s1", "school", "A"), row("s2", "school", "B")));
            var effectiveValues = new EffectiveElementValues();
            effectiveValues.put("names", List.of(Map.of("id", "n2", "values", Map.of("childName", "Robin"))));
            effectiveValues.put("schools", List.of(Map.of("id", "s2", "values", Map.of("school", "B"))));

            var updated = service.buildUpdatedProcessData(List.of(createRoot(group)), new DerivedRuntimeElementData().setEffectiveValues(effectiveValues),
                    Map.of("children", List.of(
                            Map.of("name", "Kim", "school", "A", "ref", 1),
                            Map.of("name", "Robin", "school", "B", "ref", 2))),
                    currentValues);

            assertEquals(Map.of("children", List.of(Map.of("name", "Robin", "school", "B", "ref", 2))), updated);
        }
    }

    @Test
    void shouldKeepANewRowThatOnlyOneOfTwoContainersHas() {
        for (var containerKey : Arrays.asList("children", null)) {
            var group = new GroupLayoutElement();
            group.addChild(container("names", containerKey, "childName", (containerKey == null ? "children[*]." : "") + "name"));
            group.addChild(container("schools", "children", "school", "school"));
            var currentValues = new AuthoredElementValues()
                    .putLiteral("names", List.of(row("n1", "childName", "Kim")))
                    .putLiteral("schools", List.of(row("s1", "school", "A")));
            var effectiveValues = new EffectiveElementValues();
            effectiveValues.put("names", List.of(Map.of("id", "n1", "values", Map.of("childName", "Kim")), Map.of("id", "n2", "values", Map.of("childName", "Robin"))));
            effectiveValues.put("schools", List.of(Map.of("id", "s1", "values", Map.of("school", "A"))));

            var updated = service.buildUpdatedProcessData(List.of(createRoot(group)), new DerivedRuntimeElementData().setEffectiveValues(effectiveValues),
                    Map.of("children", List.of(Map.of("name", "Kim", "school", "A", "ref", 1))), currentValues);

            assertEquals(Map.of("children", List.of(Map.of("name", "Kim", "school", "A", "ref", 1), Map.of("name", "Robin"))), updated);
        }
    }

    @Test
    void shouldNotMixTheItemsOfAnArrayThatRowsShowInASummary() {
        var title = new TextInputElement();
        title.setId("title");
        title.setDestinationKey("jobs[*].title");
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.setChildren(List.of(title));
        var people = container("people", null, "firstName", "people[*].firstName");
        people.setChildren(new LinkedList<>(List.of(people.getChildren().getFirst(), summary)));
        var kim = new AuthoredElementValues().putLiteral("firstName", "Kim").putLiteral("title", "Bäckerin");
        var robin = new AuthoredElementValues().putLiteral("firstName", "Robin").putLiteral("title", "Lehrer");
        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("people", List.of(Map.of("id", "p2", "values", Map.of("firstName", "Robin", "title", "Lehrer"))));

        var updated = service.buildUpdatedProcessData(List.of(createRoot(people)), new DerivedRuntimeElementData().setEffectiveValues(effectiveValues),
                Map.of("people", List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robin")),
                        "jobs", List.of(Map.of("title", "Bäckerin", "ref", 1), Map.of("title", "Lehrer", "ref", 2))),
                new AuthoredElementValues().putLiteral("people", List.of(new ReplicatingContainerLayoutElementValue().setId("p1").setValues(kim),
                        new ReplicatingContainerLayoutElementValue().setId("p2").setValues(robin))));

        assertEquals(Map.of("people", List.of(Map.of("firstName", "Robin")), "jobs", List.of(Map.of("title", "Lehrer", "ref", 2))), updated);
    }

    @Test
    void shouldNotAppendEmptyEntriesToArraysThatOnlyFieldsAddress() {
        var people = container("people", null, "firstName", "people[*].firstName");
        var title = new TextInputElement();
        title.setId("title");
        title.setDestinationKey("jobs[*].title");
        people.setChildren(new LinkedList<>(List.of(people.getChildren().getFirst(), title)));
        var processData = Map.<String, Object>of(
                "people", List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robin")),
                "jobs", List.of(Map.of("title", "Bäckerin")));
        var effectiveValues = new EffectiveElementValues();
        // The job of the second person is hidden, so it has no value.
        effectiveValues.put("people", List.of(
                Map.of("id", "p1", "values", Map.of("firstName", "Kim", "title", "Bäckerin")),
                Map.of("id", "p2", "values", Map.of("firstName", "Robin"))));

        var updated = service.buildUpdatedProcessData(List.of(createRoot(people)), new DerivedRuntimeElementData().setEffectiveValues(effectiveValues), processData,
                new AuthoredElementValues().putLiteral("people", List.of(row("p1", "firstName", "Kim"), row("p2", "firstName", "Robin"))));

        assertEquals(processData, updated);
    }

    @Test
    void shouldUseTheUnmappedDataOfARowOnlyOnce() {
        var currentValues = new AuthoredElementValues()
                .putLiteral("pets", List.of(row("p1", "petName", "Bello"), row("same", "petName", "Mia"), row("same", "petName", "Rex")));
        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("pets", List.of(
                Map.of("id", "p1", "values", Map.of("petName", "Bello")),
                Map.of("id", "p1", "values", Map.of("petName", "Kopie")),
                Map.of("id", "same", "values", Map.of("petName", "Mia")),
                Map.of("id", "same", "values", Map.of("petName", "Rex"))));

        var updated = service.buildUpdatedProcessData(
                List.of(createRoot(container("pets", "pets", "petName", "name"))),
                new DerivedRuntimeElementData().setEffectiveValues(effectiveValues),
                Map.of("pets", List.of(Map.of("name", "Bello", "amount", 100), Map.of("name", "Mia", "amount", 2), Map.of("name", "Rex", "amount", 3))),
                currentValues);

        // Rows of the process data can share an ID as well, so each of them keeps its own data.
        assertEquals(Map.of("pets", List.of(Map.of("name", "Bello", "amount", 100), Map.of("name", "Kopie"),
                Map.of("name", "Mia", "amount", 2), Map.of("name", "Rex", "amount", 3))), updated);
    }

    private static ReplicatingContainerLayoutElement container(String id, String destinationKey, String fieldId, String fieldDestinationKey) {
        var field = new TextInputElement();
        field.setId(fieldId);
        field.setDestinationKey(fieldDestinationKey);
        var container = new ReplicatingContainerLayoutElement();
        container.setId(id);
        container.setDestinationKey(destinationKey);
        container.setChildren(new LinkedList<>(List.of(field)));
        return container;
    }

    private static ReplicatingContainerLayoutElementValue row(String id, String elementId, Object value) {
        return new ReplicatingContainerLayoutElementValue().setId(id).setValues(new AuthoredElementValues().putLiteral(elementId, value));
    }

    @Test
    void shouldSerializeSemanticTemporalValuesWithoutElementSpecificProjection() {
        var month = new DateInputElement();
        month.setId("month");
        month.setDestinationKey("period.month");

        var time = new TimeInputElement();
        time.setId("time");
        time.setDestinationKey("period.time");

        var dateTime = new DateTimeInputElement();
        dateTime.setId("dateTime");
        dateTime.setDestinationKey("period.date_time");

        var timeRange = new TimeRangeInputElement();
        timeRange.setId("timeRange");
        timeRange.setDestinationKey("period.time_range");

        var group = new GroupLayoutElement();
        group.setChildren(new LinkedList<>(List.of(month, time, dateTime, timeRange)));

        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("month", YearMonth.of(2026, 7));
        effectiveValues.put("time", LocalTime.of(9, 30));
        effectiveValues.put("dateTime", Instant.parse("2026-07-29T07:00:00Z"));
        effectiveValues.put(
                "timeRange",
                new RangeInputElementValue<>(
                        LocalTime.of(9, 30),
                        LocalTime.of(10, 45, 15)
                )
        );

        var payload = service.buildPayload(createRoot(group), effectiveValues);

        assertEquals(
                Map.of(
                        "period", Map.of(
                                "month", "2026-07",
                                "time", "09:30:00",
                                "date_time", "2026-07-29T09:00:00+02:00",
                                "time_range", Map.of(
                                        "start", "09:30:00",
                                        "end", "10:45:15"
                                )
                        )
                ),
                payload
        );
    }

    @Test
    void shouldUseRuntimeOverrideDestinationKeyWhenBuildingPayload() {
        var table = new TableInputElement();
        table.setId("table");

        var tableOverride = new TableInputElement();
        tableOverride.setId("table");
        tableOverride.setDestinationKey("tabellenKeyViaCodeGesetzt");

        var elementStates = new ComputedElementStates();
        elementStates.put("table", new ComputedElementState().setOverride(tableOverride));

        var tableRows = List.of(
                Map.of("name", "Ada"),
                Map.of("name", "Grace")
        );
        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("table", tableRows);

        var payload = service.buildPayload(createRoot(table), effectiveValues, elementStates);

        assertEquals(
                Map.of("tabellenKeyViaCodeGesetzt", tableRows),
                payload
        );
    }

    @Test
    void shouldUseRuntimeOverrideDestinationKeysInReplicatingContainerRows() {
        var firstName = new TextInputElement();
        firstName.setId("rowFirstName");

        var firstNameOverride = new TextInputElement();
        firstNameOverride.setId("rowFirstName");
        firstNameOverride.setDestinationKey("first_name");

        var people = new ReplicatingContainerLayoutElement();
        people.setId("people");
        people.setDestinationKey("people");
        people.setChildren(new LinkedList<>(List.of(firstName)));

        var firstPerson = new EffectiveElementValues();
        firstPerson.put("rowFirstName", "Ada");

        var secondPerson = new EffectiveElementValues();
        secondPerson.put("rowFirstName", "Grace");

        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("people", List.of(firstPerson, secondPerson));

        var peopleState = new ComputedElementState().setSubStates(List.of(
                ComputedElementSubState.of("row-1", elementStatesWithOverride("rowFirstName", firstNameOverride)),
                ComputedElementSubState.of("row-2", elementStatesWithOverride("rowFirstName", firstNameOverride))
        ));
        var elementStates = new ComputedElementStates();
        elementStates.put("people", peopleState);

        var payload = service.buildPayload(createRoot(people), effectiveValues, elementStates);

        assertEquals(
                Map.of(
                        "people", List.of(
                                Map.of("first_name", "Ada"),
                                Map.of("first_name", "Grace")
                        )
                ),
                payload
        );
    }

    @Test
    void shouldBuildReplicatingContainerPayloadFromDestinationKeys() {
        var firstName = new TextInputElement();
        firstName.setId("rowFirstName");
        firstName.setDestinationKey("first_name");

        var street = new TextInputElement();
        street.setId("rowStreet");
        street.setDestinationKey("address.street");

        var people = new ReplicatingContainerLayoutElement();
        people.setId("people");
        people.setDestinationKey("payload.people");
        people.setChildren(new LinkedList<>(List.of(firstName, street)));

        var firstPerson = new EffectiveElementValues();
        firstPerson.put("rowFirstName", "Ada");
        firstPerson.put("rowStreet", "Main Street 1");

        var secondPerson = new EffectiveElementValues();
        secondPerson.put("rowFirstName", "Grace");
        secondPerson.put("rowStreet", "Side Alley 2");

        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("people", List.of(firstPerson, secondPerson));

        var payload = service.buildPayload(createRoot(people), effectiveValues);

        assertEquals(
                Map.of(
                        "payload", Map.of(
                                "people", List.of(
                                        Map.of(
                                                "first_name", "Ada",
                                                "address", Map.of("street", "Main Street 1")
                                        ),
                                        Map.of(
                                                "first_name", "Grace",
                                                "address", Map.of("street", "Side Alley 2")
                                        )
                                )
                        )
                ),
                payload
        );
    }

    @Test
    void shouldPatchExistingReplicatingContainerRowsWithoutDroppingSiblingFields() {
        var firstName = new TextInputElement();
        firstName.setId("rowFirstName");
        firstName.setDestinationKey("first_name");

        var people = new ReplicatingContainerLayoutElement();
        people.setId("people");
        people.setDestinationKey("payload.people");
        people.setChildren(new LinkedList<>(List.of(firstName)));

        var firstPerson = new EffectiveElementValues();
        firstPerson.put("rowFirstName", "Ada Updated");

        var secondPerson = new EffectiveElementValues();
        secondPerson.put("rowFirstName", "Grace Updated");

        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("people", List.of(firstPerson, secondPerson));

        var payload = service.buildPayload(
                createRoot(people),
                effectiveValues,
                Map.of(
                        "payload", Map.of(
                                "people", List.of(
                                        Map.of(
                                                "first_name", "Ada",
                                                "age", 33,
                                                "address", Map.of(
                                                        "street", "Main Street 1",
                                                        "city", "Berlin"
                                                )
                                        ),
                                        Map.of(
                                                "first_name", "Grace",
                                                "age", 41,
                                                "address", Map.of(
                                                        "street", "Side Alley 2",
                                                        "city", "Hamburg"
                                                )
                                        )
                                ),
                                "untouched", "value"
                        )
                )
        );

        assertEquals(
                Map.of(
                        "payload", Map.of(
                                "people", List.of(
                                        Map.of(
                                                "first_name", "Ada Updated",
                                                "age", 33,
                                                "address", Map.of(
                                                        "street", "Main Street 1",
                                                        "city", "Berlin"
                                                )
                                        ),
                                        Map.of(
                                                "first_name", "Grace Updated",
                                                "age", 41,
                                                "address", Map.of(
                                                        "street", "Side Alley 2",
                                                        "city", "Hamburg"
                                                )
                                        )
                                ),
                                "untouched", "value"
                        )
                ),
                payload
        );
    }

    @Test
    void shouldWriteDestinationKeysWithExplicitArrayIndexes() {
        var firstMemberName = new TextInputElement();
        firstMemberName.setId("firstMemberName");
        firstMemberName.setDestinationKey("members[0].first_name");

        var secondTag = new TextInputElement();
        secondTag.setId("secondTag");
        secondTag.setDestinationKey("tags[1]");

        var group = new GroupLayoutElement();
        group.setChildren(new LinkedList<>(List.of(firstMemberName, secondTag)));

        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("firstMemberName", "Ada");
        effectiveValues.put("secondTag", "vip");

        var payload = service.buildPayload(createRoot(group), effectiveValues);

        assertEquals(
                Map.of(
                        "members", List.of(Map.of("first_name", "Ada")),
                        "tags", Arrays.asList(null, "vip")
                ),
                payload
        );
    }

    @Test
    void shouldResolveWildcardDestinationKeysInsideReplicatingContainers() {
        var firstName = new TextInputElement();
        firstName.setId("rowFirstName");
        firstName.setDestinationKey("members[*].first_name");

        var people = new ReplicatingContainerLayoutElement();
        people.setId("people");
        people.setChildren(new LinkedList<>(List.of(firstName)));

        var firstPerson = new EffectiveElementValues();
        firstPerson.put("rowFirstName", "Ada");

        var secondPerson = new EffectiveElementValues();
        secondPerson.put("rowFirstName", "Grace");

        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("people", List.of(firstPerson, secondPerson));

        var payload = service.buildPayload(createRoot(people), effectiveValues);

        assertEquals(
                Map.of(
                        "members", List.of(
                                Map.of("first_name", "Ada"),
                                Map.of("first_name", "Grace")
                        )
                ),
                payload
        );
    }

    @Test
    void shouldBroadcastWildcardDestinationKeysOutsideReplicatingContainers() {
        var lastName = new TextInputElement();
        lastName.setId("rowLastName");
        lastName.setDestinationKey("last_name");

        var people = new ReplicatingContainerLayoutElement();
        people.setId("people");
        people.setDestinationKey("members");
        people.setChildren(new LinkedList<>(List.of(lastName)));

        var sharedFirstName = new TextInputElement();
        sharedFirstName.setId("sharedFirstName");
        sharedFirstName.setDestinationKey("members[*].first_name");

        var group = new GroupLayoutElement();
        group.setChildren(new LinkedList<>(List.of(people, sharedFirstName)));

        var firstPerson = new EffectiveElementValues();
        firstPerson.put("rowLastName", "Lovelace");

        var secondPerson = new EffectiveElementValues();
        secondPerson.put("rowLastName", "Hopper");

        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("people", List.of(firstPerson, secondPerson));
        effectiveValues.put("sharedFirstName", "Ada");

        var payload = service.buildPayload(createRoot(group), effectiveValues);

        assertEquals(
                Map.of(
                        "members", List.of(
                                Map.of(
                                        "last_name", "Lovelace",
                                        "first_name", "Ada"
                                ),
                                Map.of(
                                        "last_name", "Hopper",
                                        "first_name", "Ada"
                                )
                        )
                ),
                payload
        );
    }

    @Test
    void shouldBuildEffectiveValuesFromDestinationKeys() {
        var firstName = new TextInputElement();
        firstName.setId("firstName");
        firstName.setDestinationKey("person.first_name");

        var street = new TextInputElement();
        street.setId("street");
        street.setDestinationKey("person.address.street");

        var group = new GroupLayoutElement();
        group.setChildren(new LinkedList<>(List.of(firstName, street)));

        Map<String, Object> payload = Map.of(
                "person", Map.of(
                        "first_name", "Ada",
                        "address", Map.of("street", "Main Street 1")
                )
        );

        var effectiveValues = service.buildEffectiveValues(createRoot(group), payload);

        assertEquals("Ada", effectiveValues.get("firstName"));
        assertEquals("Main Street 1", effectiveValues.get("street"));
    }

    @Test
    void shouldBuildReplicatingContainerEffectiveValuesFromDestinationKeys() {
        var firstName = new TextInputElement();
        firstName.setId("rowFirstName");
        firstName.setDestinationKey("first_name");

        var street = new TextInputElement();
        street.setId("rowStreet");
        street.setDestinationKey("address.street");

        var people = new ReplicatingContainerLayoutElement();
        people.setId("people");
        people.setDestinationKey("payload.people");
        people.setChildren(new LinkedList<>(List.of(firstName, street)));

        Map<String, Object> payload = Map.of(
                "payload", Map.of(
                        "people", List.of(
                                Map.of(
                                        "id", "person-1",
                                        "first_name", "Ada",
                                        "address", Map.of("street", "Main Street 1")
                                ),
                                Map.of(
                                        "id", "person-2",
                                        "first_name", "Grace",
                                        "address", Map.of("street", "Side Alley 2")
                                )
                        )
                )
        );

        var effectiveValues = service.buildEffectiveValues(createRoot(people), payload);

        var rows = assertInstanceOf(List.class, effectiveValues.get("people"));
        assertEquals(2, rows.size());
        var firstRow = assertReplicatingRowValues(rows.get(0), Map.of(
                "rowFirstName", "Ada",
                "rowStreet", "Main Street 1"
        ));
        assertEquals("person-1", firstRow.getId());
        var secondRow = assertReplicatingRowValues(rows.get(1), Map.of(
                "rowFirstName", "Grace",
                "rowStreet", "Side Alley 2"
        ));
        assertEquals("person-2", secondRow.getId());
    }

    @Test
    void shouldBuildEffectiveValuesForWildcardReplicatingContainersWithoutDestinationKey() {
        var firstName = new TextInputElement();
        firstName.setId("rowFirstName");
        firstName.setDestinationKey("members[*].first_name");

        var tag = new TextInputElement();
        tag.setId("rowTag");
        tag.setDestinationKey("members[*].tags[1]");

        var people = new ReplicatingContainerLayoutElement();
        people.setId("people");
        people.setChildren(new LinkedList<>(List.of(firstName, tag)));

        Map<String, Object> payload = Map.of(
                "members", List.of(
                        Map.of(
                                "first_name", "Ada",
                                "tags", Arrays.asList(null, "founder")
                        ),
                        Map.of(
                                "first_name", "Grace",
                                "tags", Arrays.asList(null, "admiral")
                        )
                )
        );

        var effectiveValues = service.buildEffectiveValues(createRoot(people), payload);

        var rows = assertInstanceOf(List.class, effectiveValues.get("people"));
        assertEquals(2, rows.size());
        assertReplicatingRowValues(rows.get(0), Map.of(
                "rowFirstName", "Ada",
                "rowTag", "founder"
        ));
        assertReplicatingRowValues(rows.get(1), Map.of(
                "rowFirstName", "Grace",
                "rowTag", "admiral"
        ));
    }

    private static EffectiveReplicatingContainerLayoutElementValue assertReplicatingRowValues(Object row, Map<?, ?> expectedValues) {
        var rowValue = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, row);
        assertNotNull(rowValue.getId());
        assertEquals(expectedValues, rowValue.getValues());
        return rowValue;
    }

    private static FormLayoutElement createRoot(BaseFormElement child) {
        var step = new GenericStepElement();
        step.setChildren(new LinkedList<>(List.of(child)));

        var root = new FormLayoutElement();
        root.setChildren(new LinkedList<BaseStepElement>(List.of(step)));
        return root;
    }

    private static ComputedElementStates elementStatesWithOverride(String elementId, BaseElement override) {
        var elementStates = new ComputedElementStates();
        elementStates.put(elementId, new ComputedElementState().setOverride(override));
        return elementStates;
    }
}
