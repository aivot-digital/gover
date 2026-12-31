package de.aivot.prosuna.backend.elements.services;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.input.InputVariableReference;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.VariableAuthoredInputValue;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthoredInputValueServiceTest {
    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final AuthoredInputValueService service = new AuthoredInputValueService(jsonMapper);

    @Test
    void shouldUnwrapLiteralPayloadsAndNulls() {
        assertEquals(Map.of("nested", 3), service.unwrapLiteral(new LiteralAuthoredInputValue(Map.of("nested", 3))));
        assertNull(service.unwrapLiteral(new LiteralAuthoredInputValue(null)));
        assertNull(service.unwrapLiteral(null));
    }

    @Test
    void shouldNotUnwrapDynamicValuesAsLiterals() {
        var values = new AuthoredElementValues();
        values.put("field", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "person.name", null)
        ));

        assertNull(service.unwrapLiteral(values.get("field")));
    }

    @Test
    void shouldTreatWrapperShapedRuntimeObjectsAsLiteralData() {
        var field = new TextInputElement();
        field.setId("field");
        var values = service.toLiteralAuthoredElementValues(field, Map.of(
                "field", Map.of("type", "Variable", "reference", Map.of("path", "untrusted"))
        ));

        var literal = assertInstanceOf(LiteralAuthoredInputValue.class, values.get("field"));
        assertEquals(Map.of("type", "Variable", "reference", Map.of("path", "untrusted")), literal.value());
    }

    @Test
    void shouldRebuildNestedAuthoredRowsFromEffectiveValues() {
        var text = new TextInputElement();
        text.setId("name");
        var nestedText = new TextInputElement();
        nestedText.setId("detail");
        var nestedContainer = new ReplicatingContainerLayoutElement();
        nestedContainer.setId("details");
        nestedContainer.setChildren(List.of(nestedText));
        var container = new ReplicatingContainerLayoutElement();
        container.setId("rows");
        container.setChildren(List.of(text, nestedContainer));
        var root = new GroupLayoutElement();
        root.setId("root");
        root.setChildren(List.of(container));

        var nestedValues = new EffectiveElementValues();
        nestedValues.put("detail", "nested");
        var rowValues = new EffectiveElementValues();
        rowValues.put("name", "Ada");
        rowValues.put("details", List.of(Map.of("id", "nested-row", "values", nestedValues)));
        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("rows", List.of(
                new EffectiveReplicatingContainerLayoutElementValue()
                        .setId("row-1")
                        .setValues(rowValues)
        ));

        var authoredValues = service.toLiteralAuthoredElementValues(root, effectiveValues);
        var rows = (List<?>) authoredValues.getLiteral("rows");
        var row = assertInstanceOf(ReplicatingContainerLayoutElementValue.class, rows.getFirst());
        assertEquals("Ada", row.getValues().getLiteral("name"));
        var nestedRows = (List<?>) row.getValues().getLiteral("details");
        var nestedRow = assertInstanceOf(ReplicatingContainerLayoutElementValue.class, nestedRows.getFirst());
        assertEquals("nested", nestedRow.getValues().getLiteral("detail"));
    }

    @Test
    void shouldDeserializeThePolymorphicAuthoredContractWithJackson() throws Exception {
        var json = """
                {
                  "literal": {"type": "Literal", "value": 3},
                  "variable": {
                    "type": "Variable",
                    "reference": {"source": "ProcessData", "path": "person.name"}
                  },
                  "markdownVariable": {
                    "type": "Variable",
                    "reference": {"source": "ProcessData", "path": "message", "markdown": true}
                  }
                }
                """;

        var values = jsonMapper.readValue(json, AuthoredElementValues.class);

        assertEquals(3, ((Number) assertInstanceOf(LiteralAuthoredInputValue.class, values.get("literal")).value()).intValue());
        var variable = assertInstanceOf(VariableAuthoredInputValue.class, values.get("variable"));
        assertEquals(InputVariableSource.ProcessData, variable.reference().source());
        assertEquals("person.name", variable.reference().path());
        // References stored before the flag existed are not Markdown.
        assertFalse(variable.reference().markdown());
        assertTrue(assertInstanceOf(VariableAuthoredInputValue.class, values.get("markdownVariable")).reference().markdown());
    }

    @Test
    void shouldDeserializeNestedReplicatingRowsWithAuthoredChildValues() throws JacksonException {
        var json = """
                {
                  "rows": {
                    "type": "Literal",
                    "value": [{
                      "id": "row-1",
                      "values": {
                        "name": {"type": "Literal", "value": "Ada"}
                      }
                    }]
                  }
                }
                """;

        var values = jsonMapper.readValue(json, AuthoredElementValues.class);
        var rows = ReplicatingContainerLayoutElement._formatValue(values.getLiteral("rows"));

        var row = assertInstanceOf(ReplicatingContainerLayoutElementValue.class, rows.getFirst());
        assertEquals("row-1", row.getId());
        assertEquals("Ada", row.getValues().getLiteral("name"));
    }

    @Test
    void shouldAssignTheSameRowIdsToRowsBuiltTwiceFromTheSameData() {
        var amount = new TextInputElement();
        amount.setId("amount");
        var items = new ReplicatingContainerLayoutElement();
        items.setId("items");
        items.setChildren(List.of(amount));
        var positions = new ReplicatingContainerLayoutElement();
        positions.setId("positions");
        positions.setChildren(List.of(items));
        var root = new GroupLayoutElement();
        root.setId("root");
        root.setChildren(List.of(positions));
        Map<String, Object> effectiveValues = Map.of("positions", List.of(
                Map.of("id", "random-1", "values", Map.of("items", List.of(Map.of("id", "random-2", "values", Map.of("amount", "1"))))),
                Map.of("id", "random-3", "values", Map.of("items", List.of(Map.of("id", "random-4", "values", Map.of("amount", "2")))))
        ));

        var first = service.toLiteralAuthoredElementValues(root, effectiveValues);
        service.assignPositionalRowIds(root, first);
        var second = service.toLiteralAuthoredElementValues(root, effectiveValues);
        service.assignPositionalRowIds(root, second);

        var firstRows = assertInstanceOf(List.class, first.getLiteral("positions"));
        var secondRows = assertInstanceOf(List.class, second.getLiteral("positions"));
        var firstRow = assertInstanceOf(ReplicatingContainerLayoutElementValue.class, firstRows.get(0));
        var secondRow = assertInstanceOf(ReplicatingContainerLayoutElementValue.class, firstRows.get(1));
        assertNotEquals("random-1", firstRow.getId());
        assertNotEquals(firstRow.getId(), secondRow.getId());
        assertEquals(firstRow.getId(), assertInstanceOf(ReplicatingContainerLayoutElementValue.class, secondRows.get(0)).getId());
        assertEquals(secondRow.getId(), assertInstanceOf(ReplicatingContainerLayoutElementValue.class, secondRows.get(1)).getId());
        var firstNestedRow = assertInstanceOf(ReplicatingContainerLayoutElementValue.class,
                assertInstanceOf(List.class, firstRow.getValues().getLiteral("items")).getFirst());
        var secondNestedRow = assertInstanceOf(ReplicatingContainerLayoutElementValue.class,
                assertInstanceOf(List.class, secondRow.getValues().getLiteral("items")).getFirst());
        assertNotEquals("random-2", firstNestedRow.getId());
        assertNotEquals(firstNestedRow.getId(), secondNestedRow.getId());
        assertEquals("1", firstNestedRow.getValues().getLiteral("amount"));
    }

    @Test
    void shouldRejectAnUnwrappedNullEntryDuringDeserialization() {
        assertThrows(JacksonException.class, () -> jsonMapper.readValue("{\"field\":null}", AuthoredElementValues.class));
    }

    @Test
    void shouldMatchRowsWithRandomIdsByPositionOnlyIfTheirOrderIsCertain() {
        var name = new TextInputElement();
        name.setId("name");
        var list = new ReplicatingContainerLayoutElement();
        list.setId("list");
        list.setChildren(List.of(name));
        var prefilled = service.toPrefilledValues(list, Map.of("list", List.of(Map.of("name", "Ada"), Map.of("name", "Bob"))));
        var prefilledIds = rowIds(prefilled);
        var ada = "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a01";
        var bob = "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a02";
        var added = "019b0000-0000-7000-8000-000000000001";

        assertEquals(prefilledIds, rowIds(service.toPrefilledValues(list, Map.of("list", List.of(Map.of("name", "Ada"), Map.of("name", "Bob"))))));

        var unchanged = inputs(ada, added, bob);
        assertEquals(List.of(), AuthoredInputValueService.adoptPrefilledRowIds(list, unchanged, prefilled));
        assertEquals(List.of(prefilledIds.getFirst(), added, prefilledIds.getLast()), rowIds(unchanged));

        // Rows with the IDs of this version can be removed, moved and added.
        var current = inputs(prefilledIds.getLast(), added);
        assertEquals(List.of(), AuthoredInputValueService.adoptPrefilledRowIds(list, current, prefilled));
        assertEquals(List.of(prefilledIds.getLast(), added), rowIds(current));

        var unmatched = List.of(new AuthoredInputValueService.UnmatchedList(List.of(), "list"));
        var ambiguous = inputs(bob);
        assertEquals(unmatched, AuthoredInputValueService.adoptPrefilledRowIds(list, ambiguous, prefilled));
        assertEquals(prefilledIds, rowIds(ambiguous));
        // Bob was removed, and someone who looks the same was added.
        var withoutValues = service.toPrefilledValues(list, Map.of("list", List.of(Map.of(), Map.of())));
        assertEquals(unmatched, AuthoredInputValueService.adoptPrefilledRowIds(list, inputs(ada, added), withoutValues));
        list.setSortable(true);
        assertEquals(List.of(), AuthoredInputValueService.adoptPrefilledRowIds(list, inputs(ada, bob), withoutValues));
        assertEquals(unmatched, AuthoredInputValueService.adoptPrefilledRowIds(list, inputs(ada, bob), prefilled));

        // Only one row of the process data is left for the row, wherever it is now.
        var onlyOneLeft = inputs(added, bob, prefilledIds.getFirst());
        assertEquals(List.of(), AuthoredInputValueService.adoptPrefilledRowIds(list, onlyOneLeft, prefilled));
        assertEquals(List.of(added, prefilledIds.getLast(), prefilledIds.getFirst()), rowIds(onlyOneLeft));
    }

    @Test
    void shouldMatchRowsByTheIdsOfTheProcessDataBeforeTheirPosition() {
        var name = new TextInputElement();
        name.setId("name");
        var list = new ReplicatingContainerLayoutElement();
        list.setId("list");
        list.setSortable(true);
        list.setChildren(List.of(name));
        // An ID of the process data can look like that of a row that someone added.
        var ada = "019b0000-0000-7000-8000-0000000000a1";
        var added = "019b0000-0000-7000-8000-000000000001";
        var prefilled = service.toPrefilledValues(list, Map.of("list", List.of(
                Map.of("id", ada, "values", Map.of("name", "Ada")), Map.of("id", "b-2", "values", Map.of("name", "Bob")))));
        var prefilledIds = rowIds(prefilled);

        var moved = inputs("b-2", added, ada);
        assertEquals(List.of(), AuthoredInputValueService.adoptPrefilledRowIds(list, moved, prefilled.clone()));

        assertEquals(List.of(prefilledIds.getLast(), added, prefilledIds.getFirst()), rowIds(moved));
        assertFalse(JsonMapperFactory.getInstance().writeValueAsString(prefilled).contains("b-2"), "The browser does not get the IDs of the process data");
    }

    private static AuthoredElementValues inputs(String... rowIds) {
        return new AuthoredElementValues().putLiteral("list", Arrays.stream(rowIds)
                .map(id -> Map.of("id", id, "values", Map.of()))
                .toList());
    }

    private static List<String> rowIds(AuthoredElementValues values) {
        return ReplicatingContainerLayoutElement._formatValue(values.getLiteral("list")).stream()
                .map(ReplicatingContainerLayoutElementValue::getId)
                .toList();
    }
}
