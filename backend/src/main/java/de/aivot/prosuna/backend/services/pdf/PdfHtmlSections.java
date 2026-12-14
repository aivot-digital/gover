package de.aivot.prosuna.backend.services.pdf;

import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;

import java.util.regex.Pattern;

/** Separates letter content from the per-page header and footer expected by the PDF renderer. */
public record PdfHtmlSections(@Nonnull String content, @Nonnull String header, @Nonnull String footer) {
    private static final String HEADER_HTML_SECTION_SEPARATOR = "<!-- KOPFZEILE -->";
    private static final String FOOTER_HTML_SECTION_SEPARATOR = "<!-- FUSSZEILE -->";
    private static final Pattern HTML_DOCUMENT_BLOCK_PATTERN = Pattern.compile(
            "<html\\b.*?</html>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    @Nonnull
    public static PdfHtmlSections parse(@Nonnull String resolvedHtml) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var headerSeparatorIndex = resolvedHtml.indexOf(HEADER_HTML_SECTION_SEPARATOR);
        var footerSeparatorIndex = resolvedHtml.indexOf(FOOTER_HTML_SECTION_SEPARATOR);

        if (headerSeparatorIndex >= 0
                && resolvedHtml.indexOf(HEADER_HTML_SECTION_SEPARATOR, headerSeparatorIndex + HEADER_HTML_SECTION_SEPARATOR.length()) >= 0) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Die Dokumentvorlage enthält mehrere Abschnittstrenner %s.",
                    StringUtils.quote(HEADER_HTML_SECTION_SEPARATOR)
            );
        }
        if (footerSeparatorIndex >= 0
                && resolvedHtml.indexOf(FOOTER_HTML_SECTION_SEPARATOR, footerSeparatorIndex + FOOTER_HTML_SECTION_SEPARATOR.length()) >= 0) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Die Dokumentvorlage enthält mehrere Abschnittstrenner %s.",
                    StringUtils.quote(FOOTER_HTML_SECTION_SEPARATOR)
            );
        }

        if (headerSeparatorIndex >= 0 && footerSeparatorIndex >= 0 && footerSeparatorIndex < headerSeparatorIndex) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Der Abschnittstrenner %s muss nach %s stehen.",
                    StringUtils.quote(FOOTER_HTML_SECTION_SEPARATOR),
                    StringUtils.quote(HEADER_HTML_SECTION_SEPARATOR)
            );
        }

        var contentStart = headerSeparatorIndex < 0 ? 0 : headerSeparatorIndex + HEADER_HTML_SECTION_SEPARATOR.length();
        var contentEnd = footerSeparatorIndex < 0 ? resolvedHtml.length() : footerSeparatorIndex;
        var headerHtml = headerSeparatorIndex < 0 ? "" : normalizeHtmlSection(resolvedHtml.substring(0, headerSeparatorIndex), "Kopfzeile");
        var footerHtml = footerSeparatorIndex < 0 ? "" : normalizeHtmlSection(
                resolvedHtml.substring(footerSeparatorIndex + FOOTER_HTML_SECTION_SEPARATOR.length()), "Fußzeile");
        var contentHtml = normalizeHtmlSection(resolvedHtml.substring(contentStart, contentEnd), "Inhalt");
        if (contentHtml.isEmpty()) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Die Dokumentvorlage enthält keinen HTML-Abschnitt für den Dokumentinhalt."
            );
        }

        return new PdfHtmlSections(contentHtml, headerHtml, footerHtml);
    }

    @Nonnull
    private static String normalizeHtmlSection(@Nonnull String htmlSection,
                                        @Nonnull String sectionName) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var normalizedSection = htmlSection.trim();
        var matcher = HTML_DOCUMENT_BLOCK_PATTERN.matcher(normalizedSection);
        if (matcher.find() && matcher.find()) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Der Abschnitt %s der Dokumentvorlage enthält mehrere HTML-Blöcke.",
                    StringUtils.quote(sectionName)
            );
        }

        return normalizedSection;
    }
}
