package de.aivot.prosuna.backend.utils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Smallest files that carry what identifies each Office format. */
public final class OfficeFileFixture {
    private OfficeFileFixture() {
    }

    public static byte[] of(String extension) throws IOException {
        return switch (extension) {
            case "doc" -> ole("WordDocument");
            case "xls" -> ole("Workbook");
            case "ppt" -> ole("PowerPoint Document");
            case "docx" -> openXml("word/document.xml", "wordprocessingml.document");
            case "xlsx" -> openXml("xl/workbook.xml", "spreadsheetml.sheet");
            case "pptx" -> openXml("ppt/presentation.xml", "presentationml.presentation");
            case "odt" -> openDocument("text");
            case "ods" -> openDocument("spreadsheet");
            case "odp" -> openDocument("presentation");
            case "odg" -> openDocument("graphics");
            case "odf" -> openDocument("formula");
            case "fodt" -> flatOpenDocument("text");
            case "fods" -> flatOpenDocument("spreadsheet");
            case "fodp" -> flatOpenDocument("presentation");
            case "fodg" -> flatOpenDocument("graphics");
            default -> throw new IllegalArgumentException(extension);
        };
    }

    /** An OLE header and a directory with one stream. */
    public static byte[] ole(String streamName) {
        return ByteBuffer.allocate(1024)
                .put(HexFormat.of().parseHex("D0CF11E0A1B11AE1"))
                .put(512, streamName.getBytes(StandardCharsets.UTF_16LE))
                .array();
    }

    /** @param entries alternating names and contents */
    public static byte[] zip(String... entries) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var i = 0; i < entries.length; i += 2) {
                zip.putNextEntry(new ZipEntry(entries[i]));
                zip.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
            }
        }
        return bytes.toByteArray();
    }

    private static byte[] openXml(String mainPart, String type) throws IOException {
        return zip(
                "[Content_Types].xml", contentTypes("""
                        <Override PartName="/%s" ContentType="application/vnd.openxmlformats-officedocument.%s.main+xml"/>
                        """.formatted(mainPart, type)),
                "_rels/.rels", relationships(mainPart),
                mainPart, "<document/>"
        );
    }

    public static String contentTypes(String declarations) {
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                %s
                </Types>
                """.formatted(declarations);
    }

    public static String relationships(String mainPart) {
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
                <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="%s"/>
                </Relationships>
                """.formatted(mainPart);
    }

    public static byte[] openDocument(String type) throws IOException {
        return zip("mimetype", "application/vnd.oasis.opendocument." + type, "content.xml", "<document/>");
    }

    public static byte[] flatOpenDocument(String type) {
        return """
                <?xml version="1.0"?>
                <!-- Exported -->
                <office:document xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                                 office:mimetype="application/vnd.oasis.opendocument.%s"/>
                """.formatted(type).getBytes(StandardCharsets.UTF_8);
    }
}
