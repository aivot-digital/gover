package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.nocode.models.NoCodeTestData;
import jakarta.annotation.Nonnull;

import java.io.Serializable;
import java.util.Map;

/** Editor drafts for the print preview, using the same source and value drafts as the No-Code test. */
public record HtmlTemplatePreviewTestData(
        int version,
        @Nonnull Map<NoCodeTestData.Source, NoCodeTestData.SourceValues> sourceValues
) implements Serializable {
    public HtmlTemplatePreviewTestData {
        if (version != 1) {
            throw new IllegalArgumentException("Die Version der Testdaten für die Druckvorschau wird nicht unterstützt.");
        }
        sourceValues = sourceValues == null ? Map.of() : Map.copyOf(sourceValues);
    }
}
