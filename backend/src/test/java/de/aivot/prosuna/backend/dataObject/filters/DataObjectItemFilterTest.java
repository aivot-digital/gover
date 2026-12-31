package de.aivot.prosuna.backend.dataObject.filters;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DataObjectItemFilterTest {
    @Test
    void validateAcceptsCompleteFieldFilters() {
        var filter = new DataObjectItemFilter().setDataFields(List.of(
                field("ort", "eq", "Musterstadt"),
                field("status", "ne", "archiviert")
        ));

        assertDoesNotThrow(filter::validate);
        assertDoesNotThrow(filter::build);
    }

    @Test
    void validateAcceptsAFilterWithoutFieldFilters() {
        assertDoesNotThrow(() -> new DataObjectItemFilter().validate());
    }

    // An unknown operator adds no condition, so the list would contain all items instead of the requested ones.
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"equals", "EQ", "gt", ""})
    void validateRejectsUnknownOperators(String operator) {
        var filter = new DataObjectItemFilter().setDataFields(List.of(field("ort", operator, "Musterstadt")));

        var exception = assertThrows(ResponseException.class, filter::validate);

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertDoesNotThrow(filter::build);
    }

    @Test
    void validateRejectsFieldFiltersWithoutPathOrValue() {
        var withoutPath = new DataObjectItemFilter().setDataFields(List.of(field(null, "eq", "Musterstadt")));
        var withoutValue = new DataObjectItemFilter().setDataFields(List.of(field("ort", "eq", null)));

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseException.class, withoutPath::validate).getStatus());
        // A missing value is not a search for empty fields, so the message says that there is no such search.
        assertEquals(
                "Der Feldfilter für „ort“ enthält keinen Vergleichswert. Eine Suche nach leeren Feldern wird nicht unterstützt.",
                assertThrows(ResponseException.class, withoutValue::validate).getTitle()
        );
        assertDoesNotThrow(withoutPath::build);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void validateNamesAMissingOperatorInsteadOfAnUnknownOne(String operator) {
        var filter = new DataObjectItemFilter().setDataFields(List.of(field("ort", operator, "Musterstadt")));

        assertEquals(
                "Der Feldfilter für „ort“ enthält keinen Vergleich. Unterstützt werden „eq“ und „ne“.",
                assertThrows(ResponseException.class, filter::validate).getTitle()
        );
    }

    @Test
    void validateNamesAnUnknownOperator() {
        var filter = new DataObjectItemFilter().setDataFields(List.of(field("ort", "equals", "Musterstadt")));

        assertEquals(
                "Der Feldfilter für „ort“ verwendet den unbekannten Vergleich „equals“. Unterstützt werden „eq“ und „ne“.",
                assertThrows(ResponseException.class, filter::validate).getTitle()
        );
    }

    private static DataObjectItemFilter.DataObjectFilterField field(String path, String operator, String value) {
        return new DataObjectItemFilter.DataObjectFilterField()
                .setPath(path)
                .setOperator(operator)
                .setValue(value);
    }
}
