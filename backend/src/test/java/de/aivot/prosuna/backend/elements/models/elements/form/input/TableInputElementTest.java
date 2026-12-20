package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.enums.TableColumnDataType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TableInputElementTest {
    @Test
    void displaysEachRowWithItsColumnsAndGermanNumbers() {
        var table = new TableInputElement().setFields(List.of(
                new TableInputElementColumn().setKey("name").setLabel("Name").setDatatype(TableColumnDataType.String),
                new TableInputElementColumn().setKey("weight").setLabel("Gewicht").setDatatype(TableColumnDataType.Number).setDecimalPlaces(2)));

        assertEquals("Name: Hugo, Gewicht: 1.025,67 | Name: Ida, Gewicht: Keine Angabe",
                table.toDisplayValue(List.of(Map.of("name", "Hugo", "weight", 1025.67), Map.of("name", "Ida"))));
        assertEquals("Keine Zeilen hinzugefügt", table.toDisplayValue(List.of()));
    }
}
