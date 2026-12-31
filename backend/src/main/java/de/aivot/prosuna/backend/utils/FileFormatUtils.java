package de.aivot.prosuna.backend.utils;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.core.io.InputStreamSource;
import org.springframework.http.MediaType;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.zip.ZipException;

/**
 * Knows which content types and which content fit the extensions that uploads allow by default. Extensions without a
 * rule, such as additional formats of an installation, always fit.
 */
public final class FileFormatUtils {
    private static final int HEADER_LENGTH = 1024;
    private static final int XML_HEADER_LENGTH = 65_536;
    // Enough for more than 10,000 parts of an Office Open XML package.
    private static final int MAX_PACKAGE_LIST_LENGTH = 2 * 1024 * 1024;
    // Normalizing a path takes quadratic time. The main parts of Office files have short names such as "word/document.xml".
    private static final int MAX_TARGET_LENGTH = 1024;
    // Letters, digits, "-", ".", "_" and "~".
    private static final Pattern ENCODED_UNRESERVED_CHARACTER = Pattern.compile("%(2[DE]|3\\d|[46][1-9A-F]|[57][\\dA]|5F|7E)", Pattern.CASE_INSENSITIVE);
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
     * Compares the content type without parameters such as {@code charset}. The generic type
     * {@code application/octet-stream} does not name a format, so it fits every extension.
     */
    public static boolean matchesContentType(@Nonnull String extension, @Nonnull String contentType) {
        var expected = getContentTypes(extension);
        if (expected.isEmpty()) {
            return true;
        }
        try {
            var type = MediaType.parseMediaType(contentType);
            return MediaType.APPLICATION_OCTET_STREAM.equalsTypeAndSubtype(type)
                    || expected.contains((type.getType() + "/" + type.getSubtype()).toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * @return whether the content can prove the format; false for text formats and extensions without a rule
     */
    public static boolean hasSignature(@Nonnull String extension) {
        return switch (normalize(extension)) {
            case "csv", "txt", "md" -> false;
            default -> !getContentTypes(extension).isEmpty();
        };
    }

    /**
     * Accepts content that does not show its format. Use {@link #checkContent} where the content has to prove it.
     */
    public static boolean matchesContent(@Nonnull String extension, @Nonnull InputStreamSource content) throws IOException {
        return checkContent(extension, content) != ContentMatch.MISMATCH;
    }

    /**
     * Checks the content against the extension. Text formats have no signature, so only content that is recognizably
     * another known format is rejected for them.
     */
    @Nonnull
    public static ContentMatch checkContent(@Nonnull String extension, @Nonnull InputStreamSource content) throws IOException {
        var header = readHeader(content);
        return switch (normalize(extension)) {
            // PDF readers accept leading bytes before the signature, and some systems write them.
            case "pdf" -> ContentMatch.of(header.contains(PDF_SIGNATURE));
            case "png" -> ContentMatch.of(header.startsWith(PNG_SIGNATURE));
            case "jpg", "jpeg" -> ContentMatch.of(header.startsWith(JPEG_SIGNATURE));
            case "doc" -> ContentMatch.of(isOle(header, content, "WordDocument"));
            // Excel 5 and 95 name the stream "Book".
            case "xls" -> ContentMatch.of(isOle(header, content, "Workbook", "Book")
                    || EARLY_EXCEL_SIGNATURES.stream().anyMatch(header::startsWith));
            case "ppt" -> ContentMatch.of(isOle(header, content, "PowerPoint Document"));
            // Office stores password-protected documents in an OLE container. The encryption hides whether it is a text
            // document, a spreadsheet or a presentation.
            case "docx", "xlsx", "pptx" -> isOle(header, content, "EncryptedPackage")
                    ? ContentMatch.UNCONFIRMED
                    : ContentMatch.of(isZip(header, content, zip -> isOpenXmlPackage(zip, getContentTypes(extension).getFirst())));
            // The type also tells documents from templates.
            case "odt", "ods", "odp", "odg", "odf" -> ContentMatch.of(isZip(header, content, zip ->
                    isOpenDocumentPackage(zip, getContentTypes(extension).getFirst())));
            case "fodt", "fods", "fodp", "fodg" -> ContentMatch.of(
                    isFlatOpenDocument(content, getContentTypes(extension).getFirst().replace("-flat-xml", "")));
            case "csv", "txt", "md" -> List.of(PDF_SIGNATURE, PNG_SIGNATURE, JPEG_SIGNATURE, ZIP_SIGNATURE, OLE_SIGNATURE)
                    .stream()
                    .anyMatch(header::startsWith) ? ContentMatch.MISMATCH : ContentMatch.UNCONFIRMED;
            default -> ContentMatch.UNCONFIRMED;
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

    private static boolean isZip(@Nonnull String header,
                                 @Nonnull InputStreamSource content,
                                 @Nonnull ZipCheck check) throws IOException {
        if (!header.startsWith(ZIP_SIGNATURE)) {
            return false;
        }
        try {
            return check.matches(ZipEntryReader.open(content));
        } catch (ZipException | EOFException | IndexOutOfBoundsException e) {
            // The archive is damaged. Its lengths can also point outside of the file.
            return false;
        }
    }

    // Templates and macro-enabled files have the same structure as documents. Only the declared type of the main part,
    // which the package relationships name, tells them apart.
    private static boolean isOpenXmlPackage(@Nonnull ZipEntryReader zip, @Nonnull String expectedType) throws IOException {
        var relationships = zip.read("_rels/.rels", MAX_PACKAGE_LIST_LENGTH);
        var contentTypes = zip.read("[Content_Types].xml", MAX_PACKAGE_LIST_LENGTH);
        if (relationships == null || contentTypes == null) {
            return false;
        }

        try {
            var mainPart = findInXml(relationships, "Relationship", relationship ->
                    getAttribute(relationship, "Type").endsWith("/relationships/officeDocument")
                            ? resolveTarget(relationship)
                            : null);
            if (StringUtils.isNullOrEmpty(mainPart)) {
                return false;
            }

            var type = findInXml(contentTypes, "Override", override ->
                    getAttribute(override, "PartName").equalsIgnoreCase("/" + mainPart)
                            ? getAttribute(override, "ContentType")
                            : null);
            if (type == null) {
                var extension = mainPart.substring(mainPart.lastIndexOf('.') + 1);
                type = findInXml(contentTypes, "Default", defaultType ->
                        getAttribute(defaultType, "Extension").equalsIgnoreCase(extension)
                                ? getAttribute(defaultType, "ContentType")
                                : null);
            }
            return (expectedType + ".main+xml").equalsIgnoreCase(type) && zip.contains(mainPart);
        } catch (XMLStreamException e) {
            // A list that is damaged or cut off at the limit can hide the type of the main part.
            return false;
        }
    }

    /**
     * Resolves the target of a package relationship, which is a URI reference relative to the package root.
     *
     * @return the name of the part in the archive, or an empty string if the target does not name a part of the package
     */
    @Nonnull
    private static String resolveTarget(@Nonnull XMLStreamReader relationship) {
        var target = getAttribute(relationship, "Target");
        if ("External".equals(getAttribute(relationship, "TargetMode")) || target.length() > MAX_TARGET_LENGTH) {
            return "";
        }
        try {
            // An encoded unreserved character means the same as the character itself. Part names keep all others encoded.
            var uri = URI.create(ENCODED_UNRESERVED_CHARACTER
                    .matcher(target)
                    .replaceAll(match -> Character.toString(Integer.parseInt(match.group(1), 16)))).normalize();
            var path = uri.getRawPath();
            // A scheme or host refers to another place, and a normalized path that leaves the package starts with "..".
            if (!uri.toString().equals(path) || path.startsWith("..") || path.startsWith("/..")) {
                return "";
            }
            return path.startsWith("/") ? path.substring(1) : path;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private static boolean isOpenDocumentPackage(@Nonnull ZipEntryReader zip, @Nonnull String expectedType) throws IOException {
        var type = zip.read("mimetype", HEADER_LENGTH);
        return type != null && expectedType.equals(new String(type, StandardCharsets.US_ASCII).trim());
    }

    private static boolean isFlatOpenDocument(@Nonnull InputStreamSource content,
                                              @Nonnull String expectedType) throws IOException {
        try (var input = content.getInputStream()) {
            // The root element is at the start. The limit keeps the parser from collecting an endless comment in memory.
            var reader = createXmlReader(input.readNBytes(XML_HEADER_LENGTH));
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

    /**
     * @return the first value that the function finds in an element with this name, or null
     */
    @Nullable
    private static String findInXml(@Nonnull byte[] xml,
                                    @Nonnull String elementName,
                                    @Nonnull Function<XMLStreamReader, String> find) throws XMLStreamException {
        var reader = createXmlReader(xml);
        try {
            while (reader.hasNext()) {
                if (reader.next() == XMLStreamConstants.START_ELEMENT && elementName.equals(reader.getLocalName())) {
                    var value = find.apply(reader);
                    if (value != null) {
                        return value;
                    }
                }
            }
            return null;
        } finally {
            reader.close();
        }
    }

    @Nonnull
    private static String getAttribute(@Nonnull XMLStreamReader reader, @Nonnull String name) {
        return Objects.requireNonNullElse(reader.getAttributeValue(null, name), "");
    }

    @Nonnull
    private static XMLStreamReader createXmlReader(@Nonnull byte[] xml) throws XMLStreamException {
        var factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        return factory.createXMLStreamReader(new ByteArrayInputStream(xml));
    }

    public enum ContentMatch {
        MATCH,
        MISMATCH,
        /** The content does not contradict the extension, but does not prove it either. */
        UNCONFIRMED;

        @Nonnull
        private static ContentMatch of(boolean matches) {
            return matches ? MATCH : MISMATCH;
        }
    }

    @FunctionalInterface
    private interface ZipCheck {
        boolean matches(@Nonnull ZipEntryReader zip) throws IOException;
    }
}
