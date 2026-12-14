package de.aivot.prosuna.backend.services;

import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.services.pdf.PdfHtmlSections;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultPdfTemplateTest {
    private static final Path LETTER_TEMPLATES = Path.of("..", "default-assets", "Vorlagen", "Briefe");
    private static final Pattern CSS_URL_PATTERN = Pattern.compile("url\\s*\\(", Pattern.CASE_INSENSITIVE);
    private static final Pattern NON_DATA_SRC_PATTERN = Pattern.compile(
            "src\\s*=\\s*[\"'](?!data:)[^\"']+",
            Pattern.CASE_INSENSITIVE
    );

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void dinLetterHasAFirstPageLetterheadAndASelfContainedFooter(String form)
            throws IOException, ProcessNodeExecutionExceptionInvalidConfiguration {
        var template = LETTER_TEMPLATES.resolve("Brief – DIN 5008 – Form " + form + ".html");
        var sections = PdfHtmlSections.parse(Files.readString(template));

        assertTrue(sections.header().isEmpty(), "The letterhead appears in the document content on the first page.");
        assertTrue(sections.content().contains("class=\"letterhead\""), "The first page must include a letterhead.");
        assertFalse(sections.footer().isBlank(), "The page numbers require a repeating footer.");
        assertFalse(
                CSS_URL_PATTERN.matcher(sections.footer()).find(),
                "The footer must render without fetching CSS assets."
        );
        assertFalse(
                NON_DATA_SRC_PATTERN.matcher(sections.footer()).find(),
                "The footer must render without fetching external src assets."
        );
    }
}
