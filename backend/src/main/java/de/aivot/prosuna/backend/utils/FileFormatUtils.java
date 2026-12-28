package de.aivot.prosuna.backend.utils;

import jakarta.annotation.Nonnull;
import org.springframework.core.io.InputStreamSource;
import org.springframework.http.MediaType;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * Knows which content types and which content fit the extensions that uploads allow by default. Extensions without a
 * rule, such as additional formats of an installation, always fit.
 */
public final class FileFormatUtils {
    private static final int HEADER_LENGTH = 1024;
    private static final int XML_HEADER_LENGTH = 65_536;
    private static final int OLE_DIRECTORY_ENTRY_LENGTH = 128;
    private static final String OPEN_DOCUMENT_NAMESPACE = "urn:oasis:names:tc:opendocument:xmlns:office:1.0";
    private static final String OPEN_DOCUMENT_TYPE_PREFIX = "application/vnd.oasis.opendocument.";
    private static final String OPEN_XML_TYPE_PREFIX = "application/vnd.openxmlformats-officedocument.";

    private static final String PDF_SIGNATURE = "%PDF-";
    private static final String PNG_SIGNATURE = "\u0089PNG\r\n\u001A\n";
    private static final String JPEG_SIGNATURE = "\u00FF\u00D8\u00FF";
    private static final String ZIP_SIGNATURE = "PK\u0003\u0004";
    // Legacy Office files and password-protected Office Open XML files.
    private static final String OLE_SIGNATURE = "\u00D0\u00CF\u0011\u00E0\u00A1\u00B1\u001A\u00E1";
    // The first Excel versions wrote their records without an OLE container.
    private static final List<String> EARLY_EXCEL_SIGNATURES = List.of("\t\u0000", "\t\u0002", "\t\u0004", "\t\b");

    /**
     * Includes names that some browsers and systems send instead of the registered type. An upload still needs its type
     * on the list of the installation, so these names only take effect where an operator allowed them.
     */
    private static final Map<String, List<String>> CONTENT_TYPES = Map.ofEntries(
            Map.entry("pdf", List.of("application/pdf", "application/x-pdf")),
            Map.entry("png", List.of("image/png", "image/x-png")),
            Map.entry("jpg", List.of("image/jpeg", "image/jpg", "image/pjpeg")),
            Map.entry("jpeg", List.of("image/jpeg", "image/jpg", "image/pjpeg")),
            Map.entry("doc", List.of("application/msword")),
            Map.entry("docx", List.of(OPEN_XML_TYPE_PREFIX + "wordprocessingml.document", "application/msword")),
            Map.entry("xls", List.of("application/vnd.ms-excel", "application/msexcel", "application/x-msexcel", "application/x-excel")),
            Map.entry("xlsx", List.of(OPEN_XML_TYPE_PREFIX + "spreadsheetml.sheet", "application/vnd.ms-excel", "application/msexcel",
                    "application/x-msexcel", "application/x-excel")),
            Map.entry("ppt", List.of("application/vnd.ms-powerpoint", "application/mspowerpoint")),
            Map.entry("pptx", List.of(OPEN_XML_TYPE_PREFIX + "presentationml.presentation", "application/vnd.ms-powerpoint", "application/mspowerpoint")),
            Map.entry("odt", List.of(OPEN_DOCUMENT_TYPE_PREFIX + "text")),
            Map.entry("ods", List.of(OPEN_DOCUMENT_TYPE_PREFIX + "spreadsheet")),
            Map.entry("odp", List.of(OPEN_DOCUMENT_TYPE_PREFIX + "presentation")),
            Map.entry("odg", List.of(OPEN_DOCUMENT_TYPE_PREFIX + "graphics")),
            Map.entry("odf", List.of(OPEN_DOCUMENT_TYPE_PREFIX + "formula")),
            Map.entry("fodt", List.of(OPEN_DOCUMENT_TYPE_PREFIX + "text-flat-xml", "application/xml", "text/xml")),
            Map.entry("fods", List.of(OPEN_DOCUMENT_TYPE_PREFIX + "spreadsheet-flat-xml", "application/xml", "text/xml")),
            Map.entry("fodp", List.of(OPEN_DOCUMENT_TYPE_PREFIX + "presentation-flat-xml", "application/xml", "text/xml")),
            Map.entry("fodg", List.of(OPEN_DOCUMENT_TYPE_PREFIX + "graphics-flat-xml", "application/xml", "text/xml")),
            // Browsers on Windows with Excel installed send CSV files as application/vnd.ms-excel.
            Map.entry("csv", List.of("text/csv", "application/vnd.ms-excel", "text/plain", "application/csv", "text/x-csv", "application/x-csv",
                    "text/comma-separated-values")),
            Map.entry("txt", List.of("text/plain")),
            Map.entry("md", List.of("text/markdown", "text/x-markdown", "text/plain"))
    );

    private FileFormatUtils() {
    }

    /**
     * @return the content types that fit the extension, or an empty list for an extension without a rule
     */
    @Nonnull
    public static List<String> getContentTypes(@Nonnull String extension) {
        return CONTENT_TYPES.getOrDefault(normalize(extension), List.of());
    }

    /**
     * Compares the content type without parameters such as {@code charset}.
     */
    public static boolean matchesContentType(@Nonnull String extension, @Nonnull String contentType) {
        var expected = getContentTypes(extension);
        if (expected.isEmpty()) {
            return true;
        }
        try {
            var type = MediaType.parseMediaType(contentType);
            return expected.contains((type.getType() + "/" + type.getSubtype()).toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * @return whether the content alone proves the format; false for text formats and extensions without a rule
     */
    public static boolean hasSignature(@Nonnull String extension) {
        return switch (normalize(extension)) {
            case "csv", "txt", "md" -> false;
            default -> !getContentTypes(extension).isEmpty();
        };
    }

    /**
     * Checks the content against the extension. Text formats have no signature, so only content that is recognizably
     * another known format is rejected for them.
     */
    public static boolean matchesContent(@Nonnull String extension, @Nonnull InputStreamSource content) throws IOException {
        var header = readHeader(content);
        return switch (normalize(extension)) {
            // PDF readers accept leading bytes before the signature, and some systems write them.
            case "pdf" -> header.contains(PDF_SIGNATURE);
            case "png" -> header.startsWith(PNG_SIGNATURE);
            case "jpg", "jpeg" -> header.startsWith(JPEG_SIGNATURE);
            case "doc" -> isOle(header, content, "WordDocument");
            // Excel 5 and 95 name the stream "Book".
            case "xls" -> isOle(header, content, "Workbook", "Book") || EARLY_EXCEL_SIGNATURES.stream().anyMatch(header::startsWith);
            case "ppt" -> isOle(header, content, "PowerPoint Document");
            case "docx" -> isOpenXml(header, content, "word/");
            case "xlsx" -> isOpenXml(header, content, "xl/");
            case "pptx" -> isOpenXml(header, content, "ppt/");
            case "odt", "ods", "odp", "odg", "odf" -> header.startsWith(ZIP_SIGNATURE)
                    && isOpenDocumentPackage(content, getContentTypes(extension).getFirst());
            case "fodt", "fods", "fodp", "fodg" ->
                    isFlatOpenDocument(content, getContentTypes(extension).getFirst().replace("-flat-xml", ""));
            case "csv", "txt", "md" -> List.of(PDF_SIGNATURE, PNG_SIGNATURE, JPEG_SIGNATURE, ZIP_SIGNATURE, OLE_SIGNATURE)
                    .stream()
                    .noneMatch(header::startsWith);
            default -> true;
        };
    }

    @Nonnull
    private static String normalize(@Nonnull String extension) {
        return extension.toLowerCase(Locale.ROOT);
    }

    // ISO-8859-1 maps every byte to the character with the same number, so signatures compare as strings.
    @Nonnull
    private static String readHeader(@Nonnull InputStreamSource content) throws IOException {
        try (var input = content.getInputStream()) {
            return new String(input.readNBytes(HEADER_LENGTH), StandardCharsets.ISO_8859_1);
        }
    }

    private static boolean isOpenXml(@Nonnull String header,
                                     @Nonnull InputStreamSource content,
                                     @Nonnull String mainFolder) throws IOException {
        // Office stores password-protected documents in an OLE container. The encryption hides whether it is a text
        // document, a spreadsheet or a presentation.
        return isOle(header, content, "EncryptedPackage")
                || header.startsWith(ZIP_SIGNATURE) && matchesZip(content, zip -> zip.getEntry("[Content_Types].xml") != null
                && zip.stream().anyMatch(entry -> entry.getName().startsWith(mainFolder)));
    }

    // Other programs use OLE containers too, so the format shows in the names of the streams. The directory can be
    // anywhere in the file, but its entries always start at a multiple of their length, with the name in UTF-16.
    private static boolean isOle(@Nonnull String header,
                                 @Nonnull InputStreamSource content,
                                 @Nonnull String... streamNames) throws IOException {
        if (!header.startsWith(OLE_SIGNATURE)) {
            return false;
        }
        try (var input = new BufferedInputStream(content.getInputStream())) {
            for (var entry = input.readNBytes(OLE_DIRECTORY_ENTRY_LENGTH); entry.length > 0; entry = input.readNBytes(OLE_DIRECTORY_ENTRY_LENGTH)) {
                var name = new String(entry, StandardCharsets.UTF_16LE);
                // Some programs write the names in another case, such as "WORKBOOK".
                if (Arrays.stream(streamNames).anyMatch(streamName -> name.regionMatches(true, 0, streamName + '\0', 0, streamName.length() + 1))) {
                    return true;
                }
            }
            return false;
        }
    }

    private static boolean isOpenDocumentPackage(@Nonnull InputStreamSource content,
                                                 @Nonnull String expectedType) throws IOException {
        return matchesZip(content, zip -> {
            var entry = zip.getEntry("mimetype");
            if (entry == null) {
                return false;
            }
            try (var input = zip.getInputStream(entry)) {
                return expectedType.equals(new String(input.readNBytes(HEADER_LENGTH), StandardCharsets.US_ASCII).trim());
            }
        });
    }

    // ZipFile needs a file, but reads only the list of entries. Reading the entries from a stream would unpack them,
    // so a small upload could keep the server busy with gigabytes of data.
    private static boolean matchesZip(@Nonnull InputStreamSource content, @Nonnull ZipCheck check) throws IOException {
        var file = Files.createTempFile("prosuna-upload-", ".zip");
        try {
            try (var input = content.getInputStream()) {
                Files.copy(input, file, StandardCopyOption.REPLACE_EXISTING);
            }
            // This charset accepts every entry name. Names of older programs are not always valid in UTF-8.
            try (var zip = new ZipFile(file.toFile(), StandardCharsets.ISO_8859_1)) {
                return check.matches(zip);
            } catch (ZipException | EOFException e) {
                return false;
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static boolean isFlatOpenDocument(@Nonnull InputStreamSource content,
                                              @Nonnull String expectedType) throws IOException {
        var factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (var input = content.getInputStream()) {
            // The root element is at the start. The limit keeps the parser from collecting an endless comment in memory.
            var reader = factory.createXMLStreamReader(new ByteArrayInputStream(input.readNBytes(XML_HEADER_LENGTH)));
            try {
                reader.nextTag();
                return "document".equals(reader.getLocalName())
                        && OPEN_DOCUMENT_NAMESPACE.equals(reader.getNamespaceURI())
                        && expectedType.equals(reader.getAttributeValue(OPEN_DOCUMENT_NAMESPACE, "mimetype"));
            } finally {
                reader.close();
            }
        } catch (XMLStreamException e) {
            return false;
        }
    }

    @FunctionalInterface
    private interface ZipCheck {
        boolean matches(@Nonnull ZipFile zip) throws IOException;
    }
}
