package de.aivot.prosuna.backend.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ByteArrayResource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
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

    @ParameterizedTest
    @CsvSource({
            "docx, application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml, true",
            "docx, application/vnd.openxmlformats-officedocument.wordprocessingml.template.main+xml, false",
            "docx, application/vnd.ms-word.document.macroEnabled.main+xml, false",
            "docx, application/vnd.ms-word.template.macroEnabledTemplate.main+xml, false",
            "xlsx, application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml, true",
            "xlsx, application/vnd.openxmlformats-officedocument.spreadsheetml.template.main+xml, false",
            "xlsx, application/vnd.ms-excel.sheet.macroEnabled.main+xml, false",
            "xlsx, application/vnd.ms-excel.sheet.binary.macroEnabled.main, false",
            "pptx, application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml, true",
            "pptx, application/vnd.openxmlformats-officedocument.presentationml.template.main+xml, false",
            "pptx, application/vnd.openxmlformats-officedocument.presentationml.slideshow.main+xml, false",
            "pptx, application/vnd.ms-powerpoint.presentation.macroEnabled.main+xml, false"
    })
    void comparesTheDeclaredTypeOfTheMainOpenXmlPart(String extension, String type, boolean expected) throws IOException {
        var folder = Map.of("docx", "word", "xlsx", "xl", "pptx", "ppt").get(extension);
        var override = "<Override PartName=\"/%s/main.xml\" ContentType=\"%s\"/>".formatted(folder, type);

        assertEquals(expected, matches(extension, openXml(override, folder + "/main.xml", folder + "/main.xml")));
        // A type that another part declares does not count.
        var otherPart = "<Override PartName=\"/%s/other.xml\" ContentType=\"%s\"/>".formatted(folder, type);
        assertFalse(matches(extension, openXml(otherPart, folder + "/main.xml", folder + "/main.xml", folder + "/other.xml")));
    }

    @Test
    void findsTheMainOpenXmlPartInAllValidNotations() throws IOException {
        var type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";

        // Some programs declare the type for the extension and use absolute targets. Part names ignore the case.
        assertTrue(matches("docx", openXml("<Default Extension=\"XML\" ContentType=\"" + type + "\"/>", "/word/document.xml", "word/document.xml")));
        assertTrue(matches("docx", openXml("<Override PartName=\"/Word/Document2.xml\" ContentType=\"" + type + "\"/>", "word/document2.xml", "word/document2.xml")));
        // The type of the part has priority over the type of the extension.
        assertFalse(matches("docx", openXml("<Default Extension=\"xml\" ContentType=\"" + type + "\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/xml\"/>",
                "word/document.xml", "word/document.xml")));
        assertTrue(matches("docx", OfficeFileFixture.zip(
                "word/document.xml", "<document/>",
                "_rels/.rels", OfficeFileFixture.relationships("word/document.xml").replace(
                        "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "http://purl.oclc.org/ooxml/officeDocument/relationships"),
                "[Content_Types].xml", OfficeFileFixture.contentTypes("<Default Extension=\"xml\" ContentType=\"" + type + "\"/>"))));
    }

    @ParameterizedTest
    @CsvSource({
            "word/document.xml, true",
            "/word/document.xml, true",
            "./word/document.xml, true",
            "word/../word/./document.xml, true",
            "/word/../word/document.xml, true",
            "word//document.xml, true",
            "word/%64ocument%2Exml, true",
            // These targets are outside of the package or not valid.
            "../word/document.xml, false",
            "/../word/document.xml, false",
            "word/../../word/document.xml, false",
            "%2E%2E/word/document.xml, false",
            "https://example.org/word/document.xml, false",
            "//example.org/word/document.xml, false",
            "file:///word/document.xml, false",
            "file:word/document.xml, false",
            "word/document.xml?version=1, false",
            "word/%zz/document.xml, false",
            "word\\document.xml, false",
            "'', false",
            "/, false",
            ".., false"
    })
    void resolvesTheTargetOfTheMainOpenXmlPartInsideThePackage(String target, boolean expected) throws IOException {
        var override = "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>";

        assertEquals(expected, matches("docx", openXml(override, target, "word/document.xml")));
        // An external target is not a part of the package, even if a part has the same name.
        assertFalse(matches("docx", openXml(override, target + "\" TargetMode=\"External", "word/document.xml")));
    }

    @Test
    void rejectsNamesOutsideOfTheOpenXmlPackage() throws IOException {
        // The names in the archive do not make these targets valid.
        for (var name : List.of("../document.xml", "https://example.org/document.xml", "")) {
            var override = "<Override PartName=\"/" + name + "\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>";
            assertFalse(matches("docx", openXml(override, name, name)), name);
        }
    }

    @Test
    void doesNotResolveEndlessTargets() throws IOException {
        // Normalizing takes quadratic time, and the repeated text needs only a few kilobytes in the archive.
        var file = openXml("", "a/".repeat(400_000) + "../".repeat(400_000) + "word/document.xml", "word/document.xml");

        assertFalse(assertTimeoutPreemptively(Duration.ofSeconds(10), () -> matches("docx", file)));
    }

    @Test
    void rejectsIncompleteOpenXmlPackages() throws IOException {
        var override = "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>";
        var contentTypes = OfficeFileFixture.contentTypes(override);
        var relationships = OfficeFileFixture.relationships("word/document.xml");

        assertFalse(matches("docx", openXml(override, "word/document.xml")));
        assertFalse(matches("docx", OfficeFileFixture.zip("[Content_Types].xml", contentTypes, "word/document.xml", "")));
        assertFalse(matches("docx", OfficeFileFixture.zip("_rels/.rels", relationships, "word/document.xml", "")));
        assertFalse(matches("docx", OfficeFileFixture.zip("[Content_Types].xml", "kein XML", "_rels/.rels", relationships, "word/document.xml", "")));
        assertFalse(matches("docx", OfficeFileFixture.zip("[Content_Types].xml", contentTypes, "_rels/.rels", "<Relationships><Relationship/>", "word/document.xml", "")));
    }

    @Test
    void rejectsOpenXmlPackagesWhoseTypeListIsNotReadToTheEnd() throws IOException {
        // The type of the main part could follow behind the part that is read.
        var declaration = "<Default Extension=\"xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>";
        var macroEnabled = "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.ms-word.document.macroEnabled.main+xml\"/>";

        for (var separator : List.of(" ".repeat(3 * 1024 * 1024), "<damaged>")) {
            assertFalse(matches("docx", openXml(declaration + separator + macroEnabled, "word/document.xml", "word/document.xml")));
        }
    }

    @ParameterizedTest
    @CsvSource({"odt, text-template", "odt, text-master", "ods, spreadsheet-template", "odp, presentation-template", "odg, graphics-template"})
    void rejectsOpenDocumentTemplatesUnderTheExtensionOfDocuments(String extension, String type) throws IOException {
        assertFalse(matches(extension, OfficeFileFixture.openDocument(type)));
        assertFalse(matches("f" + extension, OfficeFileFixture.flatOpenDocument(type)));
    }

    @Test
    void doesNotAllocateMemoryByTheEntriesOfAnArchive() throws IOException {
        // ZipFile reserves up to 256 MB for each of these entries, because it treats the number as a Java version.
        var entries = new ArrayList<>(List.of(
                "[Content_Types].xml", OfficeFileFixture.contentTypes("<Default Extension=\"xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"),
                "_rels/.rels", OfficeFileFixture.relationships("word/document.xml"),
                "word/document.xml", "<document/>"
        ));
        for (var i = 0; i < 100; i++) {
            entries.addAll(List.of("META-INF/versions/2147483600/" + i, ""));
        }
        assertTrue(matches("docx", OfficeFileFixture.zip(entries.toArray(String[]::new))));

        // The entry list has a size limit, no matter where its entries are.
        for (var i = 0; i < 100; i++) {
            entries.addAll(List.of(i + "x".repeat(60_000), ""));
        }
        assertFalse(matches("docx", OfficeFileFixture.zip(entries.toArray(String[]::new))));
    }

    @Test
    void readsArchivesWithAComment() throws IOException {
        var archive = OfficeFileFixture.of("odt");
        var comment = "Erstellt mit einem Fachverfahren".getBytes(StandardCharsets.US_ASCII);
        var withComment = ByteBuffer.allocate(archive.length + comment.length).order(ByteOrder.LITTLE_ENDIAN)
                .put(archive)
                .put(comment)
                .putShort(archive.length - 2, (short) comment.length)
                .array();

        assertTrue(matches("odt", withComment));
    }

    @Test
    void readsZip64Values() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("content.xml"));
            var type = "application/vnd.oasis.opendocument.text".getBytes(StandardCharsets.US_ASCII);
            var entry = new ZipEntry("mimetype");
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(type.length);
            var crc = new CRC32();
            crc.update(type);
            entry.setCrc(crc.getValue());
            // Reserves the space for the ZIP64 field with an unused ID.
            entry.setExtra(ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 0x7777).putShort((short) 24).array());
            zip.putNextEntry(entry);
            zip.write(type);
        }
        var archive = ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        var directory = archive.getInt(archive.limit() - 6);
        var entry = directory + 46 + "content.xml".length();
        var zip64 = entry + 46 + "mimetype".length();
        archive.putShort(zip64, (short) 1)
                .putLong(zip64 + 4, archive.getInt(entry + 24))
                .putLong(zip64 + 12, archive.getInt(entry + 20))
                .putLong(zip64 + 20, archive.getInt(entry + 42))
                .putInt(entry + 24, -1)
                .putInt(entry + 20, -1)
                .putInt(entry + 42, -1);

        assertTrue(matches("odt", archive.array()));
        assertFalse(matches("ods", archive.array()));
    }

    @Test
    void readsZip64EndRecords() throws IOException {
        var archive = OfficeFileFixture.of("odt");
        var end = archive.length - 22;
        var numbers = ByteBuffer.wrap(archive).order(ByteOrder.LITTLE_ENDIAN);
        // Written by "zip -fz", for example: the end record only refers to the ZIP64 record and its locator.
        var zip64 = ByteBuffer.allocate(archive.length + 76).order(ByteOrder.LITTLE_ENDIAN)
                .put(archive, 0, end)
                .putInt(0x06064B50).putLong(44).putShort((short) 45).putShort((short) 45).putInt(0).putInt(0)
                .putLong(numbers.getShort(end + 8)).putLong(numbers.getShort(end + 10))
                .putLong(numbers.getInt(end + 12)).putLong(numbers.getInt(end + 16))
                .putInt(0x07064B50).putInt(0).putLong(end).putInt(1)
                .put(archive, end, 22);

        for (var field : new int[]{12, 16}) {
            zip64.putInt(end + 76 + field, -1);
            assertTrue(matches("odt", zip64.array()));
            assertFalse(matches("ods", zip64.array()));
        }
    }

    @Test
    void acceptsZipEntryNamesThatAreNotUtf8() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.ISO_8859_1)) {
            zip.putNextEntry(new ZipEntry("Übersicht.png"));
            zip.putNextEntry(new ZipEntry("mimetype"));
            zip.write("application/vnd.oasis.opendocument.text".getBytes(StandardCharsets.US_ASCII));
        }

        assertTrue(matches("odt", bytes.toByteArray()));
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
            // The generic type does not name a format.
            "pdf, application/octet-stream, true",
            "pdf, Application/Octet-Stream; type=pdf, true",
            "pdf, application/octet-stream;charset=not-a-charset, false",
            "pdf, application/octet-stream-pdf, false",
            "pdf, '', false",
            "dwg, image/vnd.dwg, true"
    })
    void comparesTheContentTypeWithTheExtension(String extension, String contentType, boolean expected) {
        assertEquals(expected, FileFormatUtils.matchesContentType(extension, contentType));
    }

    /** @param parts names of the parts besides the two lists */
    private static byte[] openXml(String declarations, String target, String... parts) throws IOException {
        var entries = new ArrayList<>(List.of(
                "[Content_Types].xml", OfficeFileFixture.contentTypes(declarations),
                "_rels/.rels", OfficeFileFixture.relationships(target)
        ));
        for (var part : parts) {
            entries.addAll(List.of(part, "<document/>"));
        }
        return OfficeFileFixture.zip(entries.toArray(String[]::new));
    }

    private static boolean matches(String extension, byte[] content) throws IOException {
        return FileFormatUtils.matchesContent(extension, new ByteArrayResource(content));
    }
}
