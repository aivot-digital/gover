package de.aivot.prosuna.backend.elements.models.elements.form.content;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RichTextContentElementTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void preservesShorteningSetting(boolean collapseLongText) {
        var mapper = JsonMapperFactory.getInstance();
        var element = new RichTextContentElement()
                .setContent("**Informationen**")
                .setCollapseLongText(collapseLongText);

        var restored = assertInstanceOf(RichTextContentElement.class,
                mapper.readValue(mapper.writeValueAsString(element), BaseElement.class));

        assertEquals(collapseLongText, restored.getCollapseLongText());
        assertEquals(element, restored);
        assertEquals(element.hashCode(), restored.hashCode());
        assertNotEquals(element, restored.setCollapseLongText(!collapseLongText));
    }

    @Test
    void acceptsExistingElementsWithoutShorteningSetting() {
        var element = assertInstanceOf(RichTextContentElement.class, JsonMapperFactory.getInstance()
                .readValue("""
                        {"type":"10","id":"text","content":"**Informationen**"}
                        """, BaseElement.class));

        assertEquals("**Informationen**", element.getContent());
        assertNull(element.getCollapseLongText());
    }
}
