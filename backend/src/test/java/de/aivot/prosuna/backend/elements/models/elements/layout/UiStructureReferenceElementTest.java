package de.aivot.prosuna.backend.elements.models.elements.layout;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UiStructureReferenceElementTest {
    @Test
    void shouldKeepTheReferenceWhenSerialized() {
        var reference = new UiStructureReferenceElement()
                .setSourceNodeDataKey("form")
                .setSourceFieldId("formLayout")
                .setSourceElementId("st_person");
        var mapper = JsonMapperFactory.getInstance();

        assertEquals(reference, mapper.readValue(mapper.writeValueAsString(reference), BaseElement.class));
    }
}
