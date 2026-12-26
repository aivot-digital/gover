package de.aivot.prosuna.backend.elements.models.elements.layout;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.ReviewFrameIcon;
import de.aivot.prosuna.backend.elements.enums.ReviewFrameTone;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReviewFrameLayoutElementTest {
    @Test
    void shouldKeepItsStatusesAndChildrenWhenSerialized() {
        var frame = frame();
        var mapper = JsonMapperFactory.getInstance();

        var json = mapper.writeValueAsString(frame);

        var copy = mapper.readValue(json, BaseElement.class);

        // Compares the JSON, because a text field reads a missing "required" as false.
        assertEquals(json, mapper.writeValueAsString(copy));
        var restored = (ReviewFrameLayoutElement) copy;
        assertEquals(frame.getPending(), restored.getPending());
        assertEquals(frame.getRequest(), restored.getRequest());
        assertEquals(frame.getHistory(), restored.getHistory());
        assertTrue(json.contains("\"tone\":\"success\""), json);
        assertTrue(json.contains("\"icon\":\"check\""), json);
    }

    @Test
    void onlyReviewGroupsSendInstructionsToTheTaskView() {
        var mapper = JsonMapperFactory.getInstance();
        var group = new GroupLayoutElement();
        assertFalse(mapper.writeValueAsString(group).contains("reviewInstructions"));

        group.setReviewInstructions(new GroupLayoutElement.ReviewInstructions(2, "Bitte prüfen", "Hinweis"));
        var restored = (GroupLayoutElement) mapper.readValue(mapper.writeValueAsString(group), BaseElement.class);
        assertEquals(group.getReviewInstructions(), restored.getReviewInstructions());
    }

    @Test
    void shouldAcceptOnlyTheValuesOfItsOptions() {
        var frame = frame();

        assertDoesNotThrow(() -> frame.validate("correct"));
        assertDoesNotThrow(() -> frame.validate(null));
        assertThrows(ValidationException.class, () -> frame.validate("forged"));
        frame.setRequired(true);
        assertThrows(ValidationException.class, () -> frame.validate(null));
    }

    private static ReviewFrameLayoutElement frame() {
        var field = new TextInputElement();
        field.setId("name");
        var frame = new ReviewFrameLayoutElement()
                .setOptions(List.of(new ReviewFrameStatus("correct", "Korrekt", ReviewFrameTone.Success, ReviewFrameIcon.Check)))
                .setPending(new ReviewFrameStatus(null, "Nicht bewertet", ReviewFrameTone.Neutral, ReviewFrameIcon.Pending))
                .setInstruction("Bitte prüfen")
                .setRequest("Bitte prüfen Sie die Schreibweise.")
                .setHistory(List.of(new ReviewFrameHistoryEntry(1, "Prüfung", "19.12.2026 um 15:00:00 Uhr", "Korrigiert",
                        "Schreibweise", List.of(new ReviewFrameHistoryEntry.Change(null, "Mustr", "Muster")))))
                .setDetailsTitle("Prüfverlauf – Name")
                .setShowStatusLabel(true)
                .setChildren(List.of(field));
        frame.setId("frame");
        return frame;
    }
}
