package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.SelectInputPresentation;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class SelectInputElementTest {
    @Test
    void shouldUseDropdownAsDefaultPresentation() {
        assertEquals(SelectInputPresentation.Dropdown, new SelectInputElement().getPresentation());
    }

    @Test
    void shouldFormatAuthoredValuesAsStrings() {
        assertEquals("42", new SelectInputElement().formatValue(42));
    }

    @Test
    void shouldRoundTripComboboxPresentationThroughBaseElementSerialization() throws Exception {
        var element = new SelectInputElement()
                .setPresentation(SelectInputPresentation.Combobox);

        var serialized = JsonMapperFactory
                .getInstance()
                .writeValueAsString(element);

        var deserialized = JsonMapperFactory
                .getInstance()
                .readValue(serialized, BaseElement.class);

        var select = assertInstanceOf(SelectInputElement.class, deserialized);
        assertEquals(SelectInputPresentation.Combobox, select.getPresentation());
    }

    @Test
    void preservesOptionalSubLabelsWithoutChangingGroupsOrDisplayValues() throws Exception {
        var plain = SelectInputElementOption.of("a", "Gruppe A", "group");
        var described = SelectInputElementOption.of("b", "Gruppe B", "group").setSubLabel("Weitere Angaben");
        var element = new SelectInputElement().setOptions(List.of(plain, described));
        var mapper = JsonMapperFactory.getInstance();
        var json = mapper.writeValueAsString(element);
        var options = mapper.readTree(json).path("options");
        assertFalse(options.get(0).has("subLabel"));
        assertEquals("Weitere Angaben", options.get(1).path("subLabel").asString());

        var select = assertInstanceOf(SelectInputElement.class, mapper.readValue(json, BaseElement.class));
        assertEquals(element.getOptions(), select.getOptions());
        assertEquals("Gruppe B", select.toDisplayValue("b"));
        assertNotEquals(described, SelectInputElementOption.of("b", "Gruppe B", "group"));
    }

    @Test
    void shouldNormalizeUnknownPresentationToDropdown() throws Exception {
        var objectMapper = JsonMapperFactory.getInstance();
        var serialized = objectMapper
                .writeValueAsString(new SelectInputElement())
                .replace("\"presentation\":\"dropdown\"", "\"presentation\":\"unknown\"");
        var deserialized = objectMapper.readValue(serialized, BaseElement.class);

        var select = assertInstanceOf(SelectInputElement.class, deserialized);
        assertEquals(SelectInputPresentation.Dropdown, select.getPresentation());
    }
}
