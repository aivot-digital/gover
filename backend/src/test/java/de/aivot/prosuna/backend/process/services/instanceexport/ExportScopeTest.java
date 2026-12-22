package de.aivot.prosuna.backend.process.services.instanceexport;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class ExportScopeTest {
    @Test
    void keepsLongAttachmentNamesWholeWhenTheyFitAndPreservesTheirExtensionWhenShortening() {
        var exact = "a".repeat(250) + ".docx";
        assertEquals(exact, ExportScope.safeName(exact));
        assertEquals("Ö".repeat(125) + ".docx", ExportScope.safeName("Ö".repeat(200) + ".docx"));
        assertEquals("_Akte_Nr_1.pdf", ExportScope.safeName("../Akte\\Nr:1.pdf"));
        assertEquals("Datei", ExportScope.safeName(".."));
    }

    @Test
    void keepsTheRequestedFormatAndNeverSplitsASurrogatePair() {
        var name = ExportScope.Instance.fileName("17", "a".repeat(249) + "📄Bericht.PDF");
        assertEquals("a".repeat(249) + ".zip", name);
        assertTrue(UTF_8.newEncoder().canEncode(name));
        assertEquals("Übersicht.pdf", ExportScope.Pdf.fileName("17", " Übersicht.zip "));
    }
}
