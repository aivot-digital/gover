package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.enums.ConditionOperator;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IconSelectInputElementTest {
    @Test
    void roundTripsAsAnIndependentInputWithItsDataKey() throws Exception {
        var element = assertInstanceOf(IconSelectInputElement.class, ElementType.getElementClass(ElementType.IconSelectInput));
        element.setLabel("Symbol");
        element.setRequired(true);
        element.setDestinationKey("kontakt.symbol");
        var mapper = JsonMapperFactory.getInstance();
        var serialized = mapper.writeValueAsString(element);
        assertEquals(58, mapper.readTree(serialized).get("type").asInt());
        var restored = assertInstanceOf(IconSelectInputElement.class, mapper.readValue(serialized, BaseElement.class));
        assertEquals("kontakt.symbol", restored.getDestinationKey());
        assertEquals(element, restored);
    }

    @Test
    void validatesRequiredSelectionsAndPreservesPreviouslySavedKeys() {
        var field = new IconSelectInputElement();
        assertDoesNotThrow(() -> field.validate(null));
        assertDoesNotThrow(() -> field.validate("legacyIcon"));
        assertThrows(ValidationException.class, () -> field.validate("kein Symbol"));
        assertThrows(ValidationException.class, () -> field.validate("x".repeat(65)));
        field.setRequired(true);
        assertThrows(ValidationException.class, () -> field.validate(null));
        assertThrows(ValidationException.class, () -> field.validate("  "));
        assertThrows(ValidationException.class, () -> field.validate(42));
        assertDoesNotThrow(() -> field.validate("inPerson"));
    }

    @Test
    void comparesAndPrintsScalarKeys() {
        var field = new IconSelectInputElement();
        assertEquals("inPerson", field.formatValue(" inPerson "));
        assertTrue(field.evaluate(ConditionOperator.Equals, "call", " call "));
        assertTrue(field.evaluate(ConditionOperator.NotEquals, "call", "inbox"));
        assertTrue(field.evaluate(ConditionOperator.Empty, "  ", null));
        assertTrue(field.evaluate(ConditionOperator.NotEmpty, "call", null));
        assertEquals("call", field.toDisplayValue("call"));
        assertEquals("Keine Angabe", field.toDisplayValue(null));
    }
}
