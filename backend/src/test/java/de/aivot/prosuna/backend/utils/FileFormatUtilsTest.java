package de.aivot.prosuna.backend.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ByteArrayResource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileFormatUtilsTest {
    @ParameterizedTest
    @CsvSource({
            "pdf, 255044462D312E37",
            "png, 89504E470D0A1A0A0000",
            "jpg, FFD8FFE000104A464946",
            "JPEG, FFD8FFE1",
            "xls, 0908100000060500",
            // Text files with a byte order mark, among them the "Unicode Text" export of Excel.
            "csv, EFBBBF537461647428",
            "txt, FFFE48006900",
            "md, 2320546974656C",
            // Extensions without a rule always fit.
            "zip, 00",
            "'', 00"
    })
    void acceptsContentThatFitsTheExtension(String extension, String content) throws IOException {
        assertTrue(matches(extension, HexFormat.of().parseHex(content)));
    }

    @Test
    void acceptsAPdfWithLeadingBytes() throws IOException {
        assertTrue(matches("pdf", "\r\n%PDF-1.4".getBytes(StandardCharsets.US_ASCII)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "odg", "odf", "fodt", "fods", "fodp", "fodg"})
    void acceptsOfficeFilesOnlyUnderTheirOwnExtension(String extension) throws IOException {
        var content = OfficeFileFixture.of(extension);

        assertTrue(matches(extension, content));
        for (var other : new String[]{"pdf", "png", "jpg", "doc", "xls", "ppt", "docx", "xlsx", "pptx", "odt", "ods", "odp", "odg", "odf", "fodt", "fods", "fodp", "fodg"}) {
            assertEquals(other.equals(extension), matches(other, content), extension + " as " + other);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"pdf", "png", "jpg", "jpeg", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "odg", "odf",
            "fodt", "fods", "fodp", "fodg"})
    void rejectsTextUnderTheExtensionOfAnotherFormat(String extension) throws IOException {
        assertFalse(matches(extension, "<html><body>Hinweis</body></html>".getBytes(StandardCharsets.UTF_8)));
        assertFalse(matches(extension, new byte[]{1}));
    }

    @ParameterizedTest
    @ValueSource(strings = {"csv", "txt", "md"})
    void rejectsOtherKnownFormatsAsText(String extension) throws IOException {
        assertFalse(matches(extension, "%PDF-1.7".getBytes(StandardCharsets.US_ASCII)));
        assertFalse(matches(extension, HexFormat.of().parseHex("89504E470D0A1A0A")));
        assertFalse(matches(extension, HexFormat.of().parseHex("FFD8FFE0")));
        assertFalse(matches(extension, OfficeFileFixture.of("xlsx")));
        assertFalse(matches(extension, OfficeFileFixture.of("xls")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"docx", "xlsx", "pptx"})
    void acceptsPasswordProtectedOpenXmlButNotLegacyOffice(String extension) throws IOException {
        assertTrue(matches(extension, OfficeFileFixture.ole("EncryptedPackage")));
        assertFalse(matches(extension, OfficeFileFixture.of("doc")));
    }

    @Test
    void acceptsOtherExcelStreamNamesButNoOtherOleFile() throws IOException {
        assertTrue(matches("xls", OfficeFileFixture.ole("Book")));
        assertTrue(matches("xls", OfficeFileFixture.ole("WORKBOOK")));
        for (var extension : new String[]{"doc", "xls", "ppt", "docx", "xlsx", "pptx"}) {
            assertFalse(matches(extension, OfficeFileFixture.ole("__properties_version1.0")));
        }
    }

    @Test
    void acceptsZipEntryNamesThatAreNotUtf8() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.ISO_8859_1)) {
            for (var name : new String[]{"[Content_Types].xml", "word/document.xml", "word/media/Übersicht.png"}) {
                zip.putNextEntry(new ZipEntry(name));
            }
        }

        assertTrue(matches("docx", bytes.toByteArray()));
    }

    @Test
    void onlyReadsTheStartOfFlatOpenDocuments() throws IOException {
        var document = new String(OfficeFileFixture.of("fodt"), StandardCharsets.UTF_8);

        assertTrue(matches("fodt", (document.replace("/>", ">") + "x".repeat(100_000)).getBytes(StandardCharsets.UTF_8)));
        assertFalse(matches("fodt", document.replace("Exported", "x".repeat(100_000)).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void rejectsArchivesThatAreNoOfficeFile() throws IOException {
        var archive = OfficeFileFixture.zip("notes.txt", "Hinweis", "mimetype", "text/plain");
        var damaged = "PK\u0003\u0004damaged".getBytes(StandardCharsets.US_ASCII);

        for (var extension : new String[]{"docx", "xlsx", "pptx", "odt", "ods", "odp", "odg", "odf"}) {
            assertFalse(matches(extension, archive));
            assertFalse(matches(extension, damaged));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "pdf, application/pdf, true",
            "PDF, Application/PDF, true",
            "pdf, text/plain, false",
            "pdf, image/png, false",
            "jpg, image/jpeg, true",
            "csv, application/vnd.ms-excel, true",
            "csv, text/csv;charset=UTF-8, true",
            "csv, application/x-csv, true",
            "md, text/plain, true",
            "txt, text/markdown, false",
            "docx, application/vnd.openxmlformats-officedocument.spreadsheetml.sheet, false",
            "odt, no-content-type, false",
            "dwg, image/vnd.dwg, true"
    })
    void comparesTheContentTypeWithTheExtension(String extension, String contentType, boolean expected) {
        assertEquals(expected, FileFormatUtils.matchesContentType(extension, contentType));
    }

    private static boolean matches(String extension, byte[] content) throws IOException {
        return FileFormatUtils.matchesContent(extension, new ByteArrayResource(content));
    }
}
