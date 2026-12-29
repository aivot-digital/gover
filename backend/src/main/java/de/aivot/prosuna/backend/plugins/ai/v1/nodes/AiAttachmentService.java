package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.GotenbergConfig;
import de.aivot.prosuna.backend.plugins.ai.properties.AiPluginProperties;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.exceptions.*;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.utils.MultipartUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BiConsumer;

import static de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiRequestConfig.*;

/** Loads only active files in selected sets of the current instance. Nothing is sent to the model until all files pass. */
@Service
public class AiAttachmentService {
    private final ProcessInstanceAttachmentSetService setService;
    private final ProcessInstanceAttachmentService attachmentService;
    private final StorageService storage;
    private final HttpService http;
    private final GotenbergConfig gotenberg;
    private final AiPluginProperties limits;

    public AiAttachmentService(@Nonnull ProcessInstanceAttachmentSetService setService, @Nonnull ProcessInstanceAttachmentService attachmentService,
                               @Nonnull StorageService storage, @Nonnull HttpService http, @Nonnull GotenbergConfig gotenberg,
                               @Nonnull AiPluginProperties limits) {
        this.setService = setService;
        this.attachmentService = attachmentService;
        this.storage = storage;
        this.http = http;
        this.gotenberg = gotenberg;
        this.limits = limits;
    }

    /** Reports the number of the file it is about to prepare and the number of all files. */
    @Nonnull
    Prepared prepare(@Nonnull Long instanceId, @Nonnull List<String> keys, @Nonnull String mode,
                     @Nonnull BiConsumer<Integer, Integer> progress) throws ProcessNodeExecutionException {
        var prepared = new Prepared(limits.getMaxRequestBytes(), mode);
        int remainingBytes = limits.getMaxRequestBytes();
        int remainingPages = limits.getMaxPdfPages();
        var files = selectedFiles(instanceId, keys, mode);
        for (var selected : files) {
            progress.accept(prepared.documents.size() + 1, files.size());
            var file = selected.file();
            var name = file.getFileName();
            var label = "Anlage " + (prepared.documents.size() + 1);
            try (var input = storage.getDocumentContent(file.getStorageProviderId(), file.getStoragePathFromRoot())) {
                var bytes = input.readNBytes(remainingBytes + 1);
                remainingBytes -= bytes.length;
                if (remainingBytes < 0) throw tooLarge();
                var document = new LinkedHashMap<String, Object>();
                document.put("key", file.getKey().toString());
                document.put("name", name);
                var sentMode = switch (selected.type()) {
                    case Text -> {
                        prepared.addText(label, decode(bytes));
                        yield TEXT;
                    }
                    case Jpeg, Png -> {
                        String format = selected.type() == FileType.Png ? "png" : "jpeg";
                        prepared.addImage(label, format, cleanImage(bytes, format));
                        yield IMAGES;
                    }
                    case Pdf, Office -> {
                        var pdf = selected.type() == FileType.Office ? convertOffice(bytes, selected.extension()) : bytes;
                        int pages = pageCount(pdf);
                        remainingPages -= pages;
                        if (remainingPages < 0) {
                            throw new ProcessNodeExecutionExceptionInvalidDataType(
                                    "Die ausgewählten PDF- und Office-Dateien dürfen zusammen höchstens %d Seiten enthalten.", limits.getMaxPdfPages());
                        }
                        document.put("pageCount", pages);
                        yield preparePdf(prepared, label, pdf, pages);
                    }
                };
                document.put("mode", sentMode);
                document.put("sha256", AiRequestSnapshot.sha256(bytes));
                prepared.documents.add(document);
            } catch (IOException | ResponseException e) {
                var advice = selected.type() == FileType.Text ? "Prüfen Sie die Datei und die UTF-8-Kodierung." : "Prüfen Sie die Datei.";
                throw forHistory(name, new ProcessNodeExecutionExceptionIO("Die Anlage konnte nicht gelesen werden. " + advice));
            } catch (ProcessNodeExecutionException e) {
                throw forHistory(name, e);
            }
        }
        return prepared;
    }

    private enum FileType { Text, Png, Jpeg, Pdf, Office }

    private record SelectedFile(@Nonnull ProcessInstanceAttachmentEntity file, @Nonnull FileType type,
                                @Nonnull String extension) {}

    // Validate the entire selection before downloading files or handing any document to Gotenberg.
    @Nonnull
    private List<SelectedFile> selectedFiles(@Nonnull Long instanceId, @Nonnull List<String> keys, @Nonnull String mode)
            throws ProcessNodeExecutionException {
        var files = new ArrayList<SelectedFile>();
        long remaining = limits.getMaxRequestBytes();
        for (var key : new LinkedHashSet<>(keys)) {
            int before = files.size();
            // A loop can create several sets for one key. Keep the numbering in the prompt and the
            // request snapshot stable even when the database returns these sets in a different order.
            var sets = setService.findAllByProcessInstanceIdAndDataKey(instanceId, key).stream()
                    .sorted(Comparator.comparing(ProcessInstanceAttachmentSetEntity::getId))
                    .toList();
            for (var set : sets) {
                for (var file : attachmentService.findAllByAttachmentSetId(set.getId())) {
                    if (!instanceId.equals(file.getProcessInstanceId())) {
                        throw new ProcessNodeExecutionExceptionInvalidDataType("Die Anlage gehört nicht zum aktuellen Vorgang.");
                    }
                    if (files.size() >= limits.getMaxAttachments()) {
                        throw new ProcessNodeExecutionExceptionInvalidDataType(
                                "Wählen Sie für die KI-Anfrage höchstens %d Anlagen aus.", limits.getMaxAttachments());
                    }
                    // The index may not have a size. Enforce the limit again on the actual bytes.
                    var size = file.getSizeInBytes();
                    if (size != null && size > 0) {
                        if (size > remaining) throw forHistory(file.getFileName(), tooLarge());
                        remaining -= size;
                    }
                    files.add(selectFile(file, mode));
                }
            }
            if (files.size() == before) {
                throw new ProcessNodeExecutionExceptionMissingValue("Ein ausgewählter Anlagensatz fehlt oder enthält keine Anlagen.")
                        .setHistoryMessage("Der ausgewählte Anlagensatz %s fehlt oder enthält keine Anlagen.".formatted(StringUtils.quote(key)));
            }
        }
        return files;
    }

    @Nonnull
    private static SelectedFile selectFile(@Nonnull ProcessInstanceAttachmentEntity file, @Nonnull String mode)
            throws ProcessNodeExecutionException {
        var name = file.getFileName();
        var extension = StringUtils.extractExtensionFromFileName(name).orElse("");
        var type = switch (extension) {
            case "txt", "md", "csv" -> IMAGES.equals(mode) ? null : FileType.Text;
            case "jpg", "jpeg" -> TEXT.equals(mode) ? null : FileType.Jpeg;
            case "png" -> TEXT.equals(mode) ? null : FileType.Png;
            case "pdf" -> FileType.Pdf;
            case "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "fodt", "ods", "fods",
                 "odp", "fodp", "odg", "fodg" -> FileType.Office;
            default -> null;
        };
        if (type == null) {
            throw forHistory(name, new ProcessNodeExecutionExceptionInvalidDataType(
                    "Das Dateiformat passt nicht zur gewählten Verarbeitung. Prüfen Sie die Anlagensätze und die Verarbeitung der Anlagen."));
        }
        return new SelectedFile(file, type, extension);
    }

    @Nonnull
    private byte[] convertOffice(@Nonnull byte[] bytes, @Nonnull String extension) throws ProcessNodeExecutionException {
        // LibreOffice detects content independently of the extension and may load linked stylesheets
        // for HTML. Reject mislabeled documents before handing them to the converter.
        if (!hasOfficeHeader(bytes, extension)) {
            throw new ProcessNodeExecutionExceptionInvalidDataType(
                    "Der Inhalt der Anlage passt nicht zum Office-Format. Speichern Sie die Datei im passenden Format und laden Sie sie erneut hoch.");
        }
        // Use the print view. Single-page spreadsheet export would also include hidden sheets.
        var body = new MultipartUtils.MultipartBodyPublisher().addPart("files", "document." + extension, bytes);
        var pdf = post("libreoffice/convert", body);
        if (pdf.length < 5 || !new String(pdf, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-")) {
            throw new ProcessNodeExecutionExceptionIO(
                    "Der PDF-Dienst hat für das Office-Dokument keine PDF-Datei geliefert. Prüfen Sie die Datei und die LibreOffice-Konvertierung in Gotenberg.");
        }
        return pdf;
    }

    private static boolean hasOfficeHeader(@Nonnull byte[] bytes, @Nonnull String extension) {
        if (bytes.length < 8) return false;
        var header = ByteBuffer.wrap(bytes);
        return switch (extension) {
            // Legacy Office uses OLE compound files. Early Excel workbooks can also start with a BIFF record.
            case "doc", "ppt", "xls" -> header.getLong(0) == 0xD0CF11E0A1B11AE1L ||
                    ("xls".equals(extension) && switch (header.getShort(0)) {
                        case 0x0900, 0x0902, 0x0904, 0x0908 -> true;
                        default -> false;
                    });
            case "fodt", "fods", "fodp", "fodg" -> hasOpenDocumentRoot(bytes);
            // Office Open XML and packaged OpenDocument both use ZIP containers.
            default -> header.getInt(0) == 0x504B0304;
        };
    }

    private static boolean hasOpenDocumentRoot(@Nonnull byte[] bytes) {
        var factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try {
            var reader = factory.createXMLStreamReader(new ByteArrayInputStream(bytes));
            try {
                reader.nextTag();
                return "document".equals(reader.getLocalName())
                        && "urn:oasis:names:tc:opendocument:xmlns:office:1.0".equals(reader.getNamespaceURI());
            } finally {
                reader.close();
            }
        } catch (XMLStreamException e) {
            return false;
        }
    }

    @Nonnull
    private String preparePdf(@Nonnull Prepared prepared, @Nonnull String label,
                              @Nonnull byte[] bytes, int pages) throws IOException, ProcessNodeExecutionException {
        var mode = prepared.mode;
        var sentMode = IMAGES;
        if (!IMAGES.equals(mode)) {
            var text = decode(pdf(bytes, "extract-text", null));
            // A PDF may mix digital pages and scanned pages. Detect gaps before sending partial text.
            if (TEXT.equals(mode)) {
                var sections = text.split("\f", pages + 1);
                for (int page = 0; page < pages; page++) {
                    if (page >= sections.length || sections[page].isBlank()) {
                        throw new ProcessNodeExecutionExceptionMissingValue(
                                "Seite %d enthält keinen auslesbaren Text. Wählen Sie eine Verarbeitung mit Bildern.", page + 1);
                    }
                }
            }
            if (!text.isBlank()) {
                prepared.addText(label, text);
                sentMode = mode;
            }
        }
        if (!TEXT.equals(mode)) {
            // Render one page at a time to bound memory and keep page order without unpacking ZIPs.
            for (int page = 1; page <= pages; page++) {
                var image = pdf(bytes, "render", page);
                if (image.length < 4 || image[0] != (byte) 0xff || image[1] != (byte) 0xd8) {
                    throw new IOException("Invalid PDF rendering");
                }
                prepared.addImage(label + ", Seite " + page, "jpeg", image);
            }
        }
        return sentMode;
    }

    private int pageCount(@Nonnull byte[] bytes) throws ProcessNodeExecutionException {
        var body = pdf(bytes, "info", null);
        try {
            var info = JsonMapperFactory.getInstance().readTree(body).path("document.pdf");
            var pages = info.path("pages");
            if (pages.isInt() && pages.intValue() > 0 && !info.path("encrypted").asBoolean(false)) {
                return pages.intValue();
            }
        } catch (tools.jackson.core.JacksonException e) {
            throw new ProcessNodeExecutionExceptionIO("Die Seitenzahl der PDF-Datei konnte nicht ermittelt werden.");
        }
        throw new ProcessNodeExecutionExceptionInvalidDataType("Prüfen Sie, ob die PDF-Datei Seiten enthält und ohne Passwort lesbar ist.");
    }

    @Nonnull
    private byte[] pdf(@Nonnull byte[] bytes, @Nonnull String operation, @Nullable Integer page) throws ProcessNodeExecutionException {
        var body = new MultipartUtils.MultipartBodyPublisher().addPart("files", "document.pdf", bytes);
        if ("extract-text".equals(operation)) {
            // Searchable scans carry an OCR layer under the page image.
            body.addPart("invisible", "true");
        } else if (page != null) {
            body.addPart("pages", page.toString()).addPart("format", "jpeg").addPart("quality", "85");
        }
        return post("pdf/" + operation, body);
    }

    @Nonnull
    private byte[] post(@Nonnull String path, @Nonnull MultipartUtils.MultipartBodyPublisher body) throws ProcessNodeExecutionException {
        var uri = URI.create("http://" + gotenberg.getHost() + ":" + gotenberg.getPort() + "/forms/" + path);
        try {
            var response = ExternalRequestGuard.send(() -> http.postMultipart(uri, body));
            if (response.statusCode() != 200 && "libreoffice/convert".equals(path)) {
                throw new ProcessNodeExecutionExceptionIO(
                        "Der PDF-Dienst konnte das Office-Dokument nicht umwandeln (HTTP %d). Prüfen Sie, ob die Datei ohne Passwort lesbar ist und Gotenberg die LibreOffice-Konvertierung anbietet.",
                        response.statusCode());
            }
            if (response.statusCode() == 404) {
                throw new ProcessNodeExecutionExceptionIO(
                        "Der PDF-Dienst bietet die benötigte Funktion nicht an (HTTP 404). Prüfen Sie die Adresse und die installierte Gotenberg-Version.");
            }
            if (response.statusCode() != 200) {
                throw new ProcessNodeExecutionExceptionIO(
                        "Der PDF-Dienst konnte die Anlage nicht verarbeiten (HTTP %d). Prüfen Sie die Datei und den PDF-Dienst.", response.statusCode());
            }
            // RestClient returns null for a successful response with no bytes, e.g. a scanned page.
            if (response.body() == null) {
                if ("pdf/extract-text".equals(path)) return new byte[0];
                throw new ProcessNodeExecutionExceptionIO("Der PDF-Dienst hat keine Daten geliefert. Prüfen Sie die Datei und den PDF-Dienst.");
            }
            if (response.body().length > limits.getMaxRequestBytes()) throw tooLarge();
            return response.body();
        } catch (HttpConnectionException e) {
            throw AiChatService.connectionFailure(e, "PDF-Dienst",
                    "Der PDF-Dienst konnte die Anlage nicht rechtzeitig verarbeiten. Prüfen Sie die Anzahl und Größe der PDF-Seiten.");
        }
    }

    @Nonnull
    private static String decode(@Nonnull byte[] bytes) throws IOException {
        var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if (text.indexOf('\0') >= 0) throw new IOException("Unexpected binary data");
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /** Decode before submission to reject mislabeled uploads and drop embedded metadata such as GPS coordinates. */
    @Nonnull
    private static byte[] cleanImage(@Nonnull byte[] bytes, @Nonnull String format) throws IOException, ProcessNodeExecutionExceptionInvalidDataType {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var reader = ImageIO.getImageReadersByFormatName(format).next();
            try {
                reader.setInput(input);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 25_000_000) {
                    throw new ProcessNodeExecutionExceptionInvalidDataType("Ein Bild hat mehr als 25 Millionen Bildpunkte. Verringern Sie die Auflösung.");
                }
                var output = new ByteArrayOutputStream();
                var image = AiImageOrientation.apply(reader.read(0), bytes, format);
                if (!ImageIO.write(image, format, output)) throw new IOException("Unsupported image encoding");
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        }
    }

    @Nonnull
    private static ProcessNodeExecutionException forHistory(@Nonnull String name, @Nonnull ProcessNodeExecutionException error) {
        // Filenames can contain personal data. Only the history is scoped to the current process instance.
        return error.setHistoryMessage("Anlage %s – %s".formatted(StringUtils.quote(name), error.getMessage()));
    }

    @Nonnull
    static ProcessNodeExecutionExceptionInvalidDataType tooLarge() {
        return new ProcessNodeExecutionExceptionInvalidDataType(
                "Die Daten überschreiten die Größenbegrenzung für KI-Anfragen. Verringern Sie den Umfang der Daten oder Anlagen.");
    }

    static final class Prepared {
        final String mode;
        final List<Map<String, Object>> parts = new ArrayList<>();
        final List<Map<String, Object>> documents = new ArrayList<>();
        private int remainingBytes;

        Prepared(int limit, @Nonnull String mode) {
            remainingBytes = limit;
            this.mode = mode;
        }

        private void addText(@Nonnull String label, @Nonnull String text) throws ProcessNodeExecutionException {
            if (text.isBlank()) {
                throw new ProcessNodeExecutionExceptionMissingValue(
                        "Die Anlage enthält keinen auslesbaren Text. Wählen Sie bei einem Scan eine Verarbeitung mit Bildern.");
            }
            remainingBytes -= text.getBytes(StandardCharsets.UTF_8).length;
            if (remainingBytes < 0) throw tooLarge();
            parts.add(Map.of("type", "text", "text", label + "\n" + text));
        }

        private void addImage(@Nonnull String label, @Nonnull String format, @Nonnull byte[] bytes) throws ProcessNodeExecutionException {
            long length = ((bytes.length + 2L) / 3) * 4;
            if (length > remainingBytes) throw tooLarge();
            remainingBytes -= (int) length;
            parts.add(Map.of("type", "text", "text", label));
            parts.add(Map.of("type", "image_url", "image_url", Map.of(
                    "url", "data:image/" + format + ";base64," + Base64.getEncoder().encodeToString(bytes))));
        }
    }
}
