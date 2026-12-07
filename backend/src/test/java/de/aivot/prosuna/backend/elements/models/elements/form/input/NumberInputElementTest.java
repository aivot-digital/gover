package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.exceptions.ValidationException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class NumberInputElementTest {
    @Test
    void formatValueRoundsToTheConfiguredDecimalPlaces() {
        var element = new NumberInputElement().setDecimalPlaces(2);

        assertEquals(new BigDecimal("1.24"), element.formatValue("1.235"));
        assertEquals(new BigDecimal("1234.57"), element.formatValue("1.234,567"));
    }

    @Test
    void formatValueSaturatesEnormousExponentsAndRoundsTinyValuesToZero() {
        var element = new NumberInputElement().setDecimalPlaces(2);
        var saturated = new BigDecimal("1e100").setScale(2);

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertEquals(saturated, element.formatValue("1e300000000"));
            assertEquals(saturated, element.formatValue("1e999999999"));
            assertEquals(saturated, element.formatValue(new BigDecimal("1e300000000")));
            assertEquals(saturated, element.formatValue("1,5e300000000"));
            assertEquals(saturated.negate(), element.formatValue("-1e300000000"));
            assertEquals(new BigDecimal("0.00"), element.formatValue("1e-300000000"));
            assertEquals(new BigDecimal("0.00"), element.formatValue("1e-999999999"));
        });
    }

    @Test
    void validateRejectsEnormousExponentsInRequiredFields() {
        var element = new NumberInputElement();
        element.setRequired(true);

        assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> assertThrows(ValidationException.class, () -> element.validate("1e300000000"))
        );
    }

    @Test
    void validateReportsTheRangeErrorForEnormousValuesInOptionalFields() {
        var element = new NumberInputElement();

        // Form derivation formats the value first and skips validation if an optional field is then empty.
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            var tooLarge = assertThrows(
                    ValidationException.class,
                    () -> element.validate(element.formatValue("1e300000000"))
            );
            assertEquals("Der Wert darf maximal 2.147.483.648 betragen.", tooLarge.getMessage());

            var tooSmall = assertThrows(
                    ValidationException.class,
                    () -> element.validate(element.formatValue(-1e150))
            );
            assertEquals("Der Wert muss mindestens -2.147.483.648 betragen.", tooSmall.getMessage());
        });
    }
}
