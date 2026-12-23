package de.aivot.prosuna.backend.plugins.core.v1.operators.user;

import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.nocode.enums.NoCodeDataType;
import de.aivot.prosuna.backend.nocode.exceptions.NoCodeException;
import de.aivot.prosuna.backend.nocode.models.NoCodeParameterOption;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.plugins.core.v1.operators.list.NoCodeListConcatOperator;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NoCodeAssignmentSelectionOperatorTest {
    private final DerivedRuntimeElementData data = DerivedRuntimeElementData.empty();
    private final NoCodeAssignmentSelectionOperator operator = new NoCodeAssignmentSelectionOperator();

    @Test
    void offersOneOperatorWithTypeBeforeId() {
        var operators = Arrays.stream(new CommonOperatorsV1(null, null, null).getOperators())
                .filter(NoCodeAssignmentSelectionOperator.class::isInstance).toList();
        assertEquals(1, operators.size());
        assertEquals("Personenkreis erstellen", operators.getFirst().getLabel());
        var signature = operators.getFirst().getSignatures()[0];
        assertEquals(NoCodeDataType.List, signature.returnType());
        assertEquals(2, signature.parameters().length);
        assertEquals("Typ", signature.parameters()[0].label());
        assertArrayEquals(new NoCodeParameterOption[]{
                new NoCodeParameterOption("Person", "user"),
                new NoCodeParameterOption("Team", "team"),
                new NoCodeParameterOption("Organisationseinheit", "orgUnit")
        }, signature.parameters()[0].options());
        assertEquals("ID", signature.parameters()[1].label());
        assertEquals(NoCodeDataType.Runtime, signature.parameters()[1].type());
    }

    @Test
    void createsCombinableReferencesWithoutLookingUpAccounts() throws NoCodeException {
        assertEquals(List.of(Map.of("type", "user", "id", "anna"), Map.of("type", "team", "id", "5")),
                new NoCodeListConcatOperator().evaluate(data,
                        operator.evaluate(data, "user", "anna").getValue(),
                        operator.evaluate(data, "team", 5).getValue()).getValue());
        assertEquals(List.of(Map.of("type", "orgUnit", "id", "12")), operator.evaluate(data, "orgUnit", "12").getValue());
    }

    @Test
    void rejectsUnknownTypesMissingArgumentsAndMalformedIds() {
        assertThrows(NoCodeException.class, () -> operator.evaluate(data, "team"));
        for (var invalid : Arrays.asList(null, " ", "role", "Team", 23, List.of("team"))) {
            assertThrows(NoCodeException.class, () -> operator.evaluate(data, invalid, "17"));
        }
        for (var invalid : Arrays.asList(null, " ", 23, List.of("anna"), Map.of("id", "anna"))) {
            assertThrows(NoCodeException.class, () -> operator.evaluate(data, "user", invalid));
        }
        for (var invalid : Arrays.asList(null, " ", "aaa", 1.5, 0, -1, Long.MAX_VALUE)) {
            assertThrows(NoCodeException.class, () -> operator.evaluate(data, "team", invalid));
            assertThrows(NoCodeException.class, () -> operator.evaluate(data, "orgUnit", invalid));
        }
    }
}
