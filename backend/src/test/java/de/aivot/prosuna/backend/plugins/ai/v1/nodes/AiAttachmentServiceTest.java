package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.core.models.HttpResponseImpl;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.exceptions.*;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.utils.MultipartUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.util.MultiValueMap;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AiAttachmentServiceTest {
    private static final byte[] ZIP_HEADER = "PK\003\004Office original".getBytes(UTF_8);
    private static final URI INFO = URI.create("http://pdf.example:3000/forms/pdf/info");
    private static final URI OFFICE = INFO.resolve("../libreoffice/convert");
    private static final URI TEXT = INFO.resolve("extract-text");
    private static final URI RENDER = INFO.resolve("render");

    private final AiNodeTestFixture f = new AiNodeTestFixture();
    private final AiCompletionActionNodeV1 node = new AiCompletionActionNodeV1(f.chat);
    private final AiCompletionActionNodeV1Config config = new AiCompletionActionNodeV1Config();

    @BeforeEach
    void configure() throws Exception {
        f.configure(config.request);
        config.request.attachmentSetDataKeys = List.of("docs");
        when(f.sets.findAllByProcessInstanceIdAndDataKey(99L, "docs"))
                .thenReturn(List.of(new ProcessInstanceAttachmentSetEntity().setId(17)));
    }

    private ProcessInstanceAttachmentEntity file(String name, byte[] bytes) throws Exception {
        var path = "private/path/" + name;
        var file = new ProcessInstanceAttachmentEntity().setProcessInstanceId(99L).setKey(UUID.randomUUID())
                .setFileName(name).setStorageProviderId(2).setStoragePathFromRoot(path);
        when(f.storage.readDocument(eq(2), eq(path), anyInt())).thenAnswer(call -> Arrays.copyOf(bytes, Math.min(bytes.length, call.<Integer>getArgument(2))));
        return file;
    }

    private void select(ProcessInstanceAttachmentEntity... files) {
        when(f.files.findAllByAttachmentSetId(17)).thenReturn(List.of(files));
    }

    private static byte[] image(String format) throws Exception {
        var bytes = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), format, bytes));
        return bytes.toByteArray();
    }

    // Four different grays let us check mirrored orientations as well as rotations after JPEG compression.
    private static byte[] photo(String format, ByteOrder order, int orientation) throws Exception {
        var image = new BufferedImage(64, 32, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 64; x++) {
                int quadrant = 1 + x / 32 + 2 * (y / 16);
                image.setRGB(x, y, quadrant * 50 * 0x010101);
            }
        }
        var encoded = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, format, encoded));
        var bytes = encoded.toByteArray();
        var tiff = ByteBuffer.allocate(26).order(order)
                .putShort((short) (order == ByteOrder.LITTLE_ENDIAN ? 0x4949 : 0x4d4d)).putShort((short) 42)
                .putInt(8).putShort((short) 1)
                .putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation)
                .putShort((short) 0).putInt(0).array();
        if (format.equals("png")) {
            int afterHeader = 33;
            var chunk = ByteBuffer.allocate(tiff.length + 4).put("eXIf".getBytes(UTF_8)).put(tiff).array();
            var crc = new CRC32();
            crc.update(chunk);
            return ByteBuffer.allocate(bytes.length + chunk.length + 8).put(bytes, 0, afterHeader)
                    .putInt(tiff.length).put(chunk).putInt((int) crc.getValue())
                    .put(bytes, afterHeader, bytes.length - afterHeader).array();
        }
        int afterJfif = 4 + Short.toUnsignedInt(ByteBuffer.wrap(bytes).getShort(4));
        return ByteBuffer.allocate(bytes.length + tiff.length + 10).put(bytes, 0, afterJfif)
                .putShort((short) 0xffe1).putShort((short) (tiff.length + 8)).put("Exif\0\0".getBytes(UTF_8)).put(tiff)
                .put(bytes, afterJfif, bytes.length - afterJfif).array();
    }

    @ParameterizedTest
    @CsvSource({"1,1234", "2,2143", "3,4321", "4,3412", "5,1324", "6,3142", "7,4231", "8,2413", "9,1234"})
    void orientsUploadedPhotosBeforeRemovingMetadata(int orientation, String quadrants) throws Exception {
        var jpeg = photo("jpeg", ByteOrder.LITTLE_ENDIAN, orientation);
        var png = photo("png", ByteOrder.BIG_ENDIAN, orientation);
        select(file("Foto.jpg", jpeg), file("Scan.png", png));
        f.reply("OK");
        var result = node.init(f.context(config));
        var request = f.request();
        var snapshot = f.verifySnapshot(result.getNodeData(), request);
        assertEquals(AiNodeTestFixture.checksum(jpeg), snapshot.at("/attachments/0/sha256").asString());
        assertEquals(AiNodeTestFixture.checksum(png), snapshot.at("/attachments/1/sha256").asString());
        for (int part : List.of(2, 4)) {
            var url = request.at("/messages/1/content/" + part + "/image_url/url").asString();
            var bytes = Base64.getDecoder().decode(url.substring(url.indexOf(',') + 1));
            assertFalse(new String(bytes, ISO_8859_1).contains(part == 2 ? "Exif" : "eXIf"));
            var image = ImageIO.read(new ByteArrayInputStream(bytes));
            boolean swap = orientation >= 5 && orientation <= 8;
            assertEquals(swap ? 32 : 64, image.getWidth());
            assertEquals(swap ? 64 : 32, image.getHeight());
            for (int i = 0; i < 4; i++) {
                int x = (1 + 2 * (i % 2)) * image.getWidth() / 4;
                int y = (1 + 2 * (i / 2)) * image.getHeight() / 4;
                assertEquals((quadrants.charAt(i) - '0') * 50, image.getRGB(x, y) & 255, 3);
            }
        }
    }

    @Test
    void ignoresAnExifDirectoryOutsideItsSegmentAndStillRemovesTheMetadata() throws Exception {
        var jpeg = photo("jpeg", ByteOrder.BIG_ENDIAN, 6);
        int tiffHeader = new String(jpeg, ISO_8859_1).indexOf("Exif\0\0") + 6;
        ByteBuffer.wrap(jpeg).putInt(tiffHeader + 4, Integer.MAX_VALUE);
        select(file("Foto.jpeg", jpeg));
        f.reply("OK");
        node.init(f.context(config));
        var url = f.request().at("/messages/1/content/2/image_url/url").asString();
        var bytes = Base64.getDecoder().decode(url.substring(url.indexOf(',') + 1));
        assertFalse(new String(bytes, ISO_8859_1).contains("Exif"));
        assertEquals(64, ImageIO.read(new ByteArrayInputStream(bytes)).getWidth());
    }

    private void pdf(int pages) throws Exception {
        select(file("Nachweis.pdf", "%PDF-Original".getBytes(UTF_8)));
        pageCount(pages);
    }

    private void pageCount(int pages) throws Exception {
        var info = "{\"document.pdf\":{\"pages\":" + pages + ",\"encrypted\":false}}";
        when(f.pdf.postMultipart(eq(INFO), any())).thenReturn(new HttpResponseImpl<>(200, info.getBytes(UTF_8)));
    }

    private void noSubmission() throws Exception {
        verifyNoInteractions(f.http);
    }

    @Test
    void reportsEachAttachmentTheWaitingTimeAndTheProcessingOfTheAnswer() throws Exception {
        select(file("a.txt", "A".getBytes(UTF_8)), file("b.txt", "B".getBytes(UTF_8)));
        f.reply("OK");
        node.init(f.context(config));
        assertEquals(List.of("PreparingAttachments 1/2", "PreparingAttachments 2/2", "WaitingForAiProvider", "ProcessingResponse"), f.steps);
    }

    /** Reporting a step waits for the instance lock, so staff may terminate the instance meanwhile. */
    @Test
    void sendsNothingIfTheTaskEndsWhileAStepIsReported() throws Exception {
        select(file("a.txt", "A".getBytes(UTF_8)));
        f.reply("OK");
        var ended = new ProcessNodeExecutionExceptionTaskConflict("Aufgabe beendet", "Aufgabe beendet");
        assertSame(ended, assertThrows(ProcessNodeExecutionExceptionTaskConflict.class, () -> node.init(f.context(config, (nodeData, call) -> {
            if (!f.steps.isEmpty()) throw ended;
            call.run();
        }))));
        assertEquals(List.of("PreparingAttachments 1/1"), f.steps);
        verify(f.http, never()).sendAsync(any(), any());
    }

    @Test
    void numbersSetsWithTheSameKeyInCreationOrderAndPreservesFileOrderWithinEachSet() throws Exception {
        when(f.sets.findAllByProcessInstanceIdAndDataKey(99L, "docs")).thenReturn(List.of(
                new ProcessInstanceAttachmentSetEntity().setId(33), new ProcessInstanceAttachmentSetEntity().setId(17)));
        select(file("b.txt", "B".getBytes(UTF_8)), file("a.txt", "A".getBytes(UTF_8)));
        var third = file("c.txt", "C".getBytes(UTF_8));
        when(f.files.findAllByAttachmentSetId(33)).thenReturn(List.of(third));
        f.reply("OK");
        var result = node.init(f.context(config));
        var request = f.request();
        assertEquals("Anfrage\n\nAnlage 1\nB\n\nAnlage 2\nA\n\nAnlage 3\nC", request.at("/messages/1/content").asString());
        var snapshot = f.verifySnapshot(result.getNodeData(), request);
        assertEquals("b.txt", snapshot.at("/attachments/0/name").asString());
        assertEquals("a.txt", snapshot.at("/attachments/1/name").asString());
        assertEquals("c.txt", snapshot.at("/attachments/2/name").asString());
    }

    @ParameterizedTest
    @CsvSource({"txt,instance-key", "md,task-key", "csv,process-instance-attachment:abc", "pdf,private/path"})
    void blocksTechnicalReferencesInAttachmentTextBeforeSubmission(String extension, String reference) throws Exception {
        var text = ("Vertraulicher Inhalt " + reference).getBytes(UTF_8);
        if ("pdf".equals(extension)) {
            config.request.attachmentMode = "text";
            pdf(1);
            when(f.pdf.postMultipart(eq(TEXT), any())).thenReturn(new HttpResponseImpl<>(200, text));
        } else {
            select(file("Dokument." + extension, text));
        }
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("Eine Anlage"));
        assertFalse(error.getMessage().contains(reference));
        noSubmission();
    }

    @Test
    void textModeCombinesSetsWithoutDisclosingReferences() throws Exception {
        config.request.attachmentMode = "text";
        pdf(1);
        config.request.attachmentSetDataKeys = List.of("docs", "table", "docs");
        when(f.sets.findAllByProcessInstanceIdAndDataKey(99L, "table"))
                .thenReturn(List.of(new ProcessInstanceAttachmentSetEntity().setId(18)));
        var csv = file("Daten[1].CSV", "Stadt\nKöln".getBytes(UTF_8));
        when(f.files.findAllByAttachmentSetId(18)).thenReturn(List.of(csv));
        when(f.pdf.postMultipart(eq(TEXT), any())).thenReturn(new HttpResponseImpl<>(200, "Beleg".getBytes(UTF_8)));
        f.reply("OK");
        var result = node.init(f.context(config));
        var request = f.request();
        assertEquals("Anfrage\n\nAnlage 1\nBeleg\n\nAnlage 2\nStadt\nKöln", request.at("/messages/1/content").asString());
        assertFalse(f.bodyText().contains("Daten[1]"));
        var snapshot = f.verifySnapshot(result.getNodeData(), request);
        assertEquals("text", snapshot.path("attachmentMode").asString());
        var attachments = snapshot.path("attachments");
        assertEquals(2, attachments.size());
        assertEquals(Set.of("key", "name", "mode", "sha256", "pageCount"), attachments.get(0).propertyNames());
        assertEquals("Nachweis.pdf", attachments.at("/0/name").asString());
        assertEquals(1, attachments.at("/0/pageCount").asInt());
        assertEquals("text", attachments.at("/0/mode").asString());
        assertEquals(AiNodeTestFixture.checksum("%PDF-Original".getBytes(UTF_8)), attachments.at("/0/sha256").asString());
        assertEquals(Set.of("key", "name", "mode", "sha256"), attachments.get(1).propertyNames());
        assertEquals(csv.getKey().toString(), attachments.at("/1/key").asString());
        assertEquals(AiNodeTestFixture.checksum("Stadt\nKöln".getBytes(UTF_8)), attachments.at("/1/sha256").asString());
        verify(f.pdf, never()).postMultipart(eq(RENDER), any());
        assertNull(result.getRuntimeData());
        f.task.setNodeData(result.getNodeData());
        var summary = node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                config, f.node, f.instance, f.task, null, null, null, "success"));
        assertTrue(summary.contains("Daten\\[1\\]\\.CSV"));
        assertTrue(summary.contains("/api/process-instance-attachments/" + csv.getKey() + "/file/"));
        assertFalse(summary.contains("Verarbeitung"));
        assertFalse(summary.contains("Nur Text"));
        for (var marker : List.of("private/path", "%PDF-", "Beleg", "Köln")) {
            assertFalse(summary.contains(marker));
            assertFalse(result.getNodeData().toString().contains(marker));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"text", "both"})
    void readsMarkdownAsUtf8WithoutRenderingOrFetchingLinkedContent(String mode) throws Exception {
        config.request.attachmentMode = mode;
        var markdown = "# Köln\n\n[Beleg](https://example.org/1)";
        select(file("Beleg.MD", ("\uFEFF" + markdown).getBytes(UTF_8)));
        f.reply("OK");
        var result = node.init(f.context(config));
        var request = f.request();
        assertEquals("Anfrage\n\nAnlage 1\n" + markdown, request.at("/messages/1/content").asString());
        assertEquals("text", f.verifySnapshot(result.getNodeData(), request).at("/attachments/0/mode").asString());
        verifyNoInteractions(f.pdf);
    }

    @ParameterizedTest
    @ValueSource(strings = {"doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "fodt", "ods", "fods",
            "odp", "fodp", "odg", "fodg"})
    void convertsOfficeDocumentsBeforeTextExtractionAndRetainsOnlyTheOriginalReference(String extension) throws Exception {
        config.request.attachmentMode = "text";
        var original = switch (extension) {
            case "doc", "ppt", "xls" -> HexFormat.of().parseHex("D0CF11E0A1B11AE1");
            case "fodt", "fods", "fodp", "fodg" -> """
                    <?xml version="1.0"?>
                    <office:document xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"/>
                    """.getBytes(UTF_8);
            default -> ZIP_HEADER;
        };
        var name = "Privat." + extension.toUpperCase(Locale.ROOT);
        select(file(name, original));
        var converted = "%PDF-converted".getBytes(UTF_8);
        when(f.pdf.postMultipart(eq(OFFICE), any())).thenReturn(new HttpResponseImpl<>(200, converted));
        pageCount(1);
        when(f.pdf.postMultipart(eq(TEXT), any())).thenReturn(new HttpResponseImpl<>(200, "Auszug".getBytes(UTF_8)));
        f.reply("OK");
        var result = node.init(f.context(config));
        var request = f.request();
        assertEquals("Anfrage\n\nAnlage 1\nAuszug", request.at("/messages/1/content").asString());
        var document = f.verifySnapshot(result.getNodeData(), request).at("/attachments/0");
        assertEquals(AiNodeTestFixture.checksum(original), document.path("sha256").asString());
        assertEquals(name, document.path("name").asString());
        assertEquals(1, document.path("pageCount").asInt());
        assertEquals("text", document.path("mode").asString());
        var office = filePart(OFFICE);
        assertEquals("document." + extension, office.getFilename());
        assertArrayEquals(original, office.getByteArray());
        assertArrayEquals(converted, filePart(INFO).getByteArray());
        assertArrayEquals(converted, filePart(TEXT).getByteArray());
        verify(f.pdf, never()).postMultipart(eq(RENDER), any());
        assertFalse(f.bodyText().contains(name));
        assertFalse(f.bodyText().contains("Office original"));
        assertFalse(f.bodyText().contains("%PDF-"));
    }

    private ByteArrayResource filePart(URI uri) throws Exception {
        var body = ArgumentCaptor.forClass(MultipartUtils.MultipartBodyPublisher.class);
        verify(f.pdf).postMultipart(eq(uri), body.capture());
        var form = (MultiValueMap<?, ?>) body.getValue().build();
        return (ByteArrayResource) form.get("files").getFirst();
    }

    @ParameterizedTest
    @ValueSource(strings = {"images", "both"})
    void rendersTheConvertedOfficePagesAndOnlyAddsTextInCombinedMode(String mode) throws Exception {
        config.request.attachmentMode = mode;
        select(file("Nachweis.docx", ZIP_HEADER));
        var converted = "%PDF-converted".getBytes(UTF_8);
        when(f.pdf.postMultipart(eq(OFFICE), any())).thenReturn(new HttpResponseImpl<>(200, converted));
        pageCount(1);
        when(f.pdf.postMultipart(eq(RENDER), any())).thenReturn(new HttpResponseImpl<>(200, image("jpeg")));
        when(f.pdf.postMultipart(eq(TEXT), any())).thenReturn(new HttpResponseImpl<>(200, "Auszug".getBytes(UTF_8)));
        f.reply("OK");
        var result = node.init(f.context(config));
        var request = f.request();
        var parts = request.at("/messages/1/content");
        assertEquals("image_url", parts.get(parts.size() - 1).path("type").asString());
        assertArrayEquals(converted, filePart(RENDER).getByteArray());
        assertEquals(mode, f.verifySnapshot(result.getNodeData(), request).at("/attachments/0/mode").asString());
        if (mode.equals("images")) {
            verify(f.pdf, never()).postMultipart(eq(TEXT), any());
            assertFalse(f.bodyText().contains("Auszug"));
        } else {
            assertEquals("Anlage 1\nAuszug", parts.at("/1/text").asString());
        }
    }

    @Test
    void countsOfficeAndPdfPagesTogether() throws Exception {
        config.request.attachmentMode = "text";
        f.properties.setMaxPdfPages(2);
        select(file("first.pdf", "%PDF-1".getBytes(UTF_8)), file("second.ods", ZIP_HEADER));
        pageCount(2);
        when(f.pdf.postMultipart(eq(TEXT), any())).thenReturn(new HttpResponseImpl<>(200, "A\fB".getBytes(UTF_8)));
        when(f.pdf.postMultipart(eq(OFFICE), any())).thenReturn(new HttpResponseImpl<>(200, "%PDF-2".getBytes(UTF_8)));
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("2 Seiten"));
        verify(f.pdf, times(1)).postMultipart(eq(TEXT), any());
        noSubmission();
    }

    @ParameterizedTest
    @ValueSource(strings = {"doc", "xls", "xlsx", "odt", "fodt"})
    void rejectsMislabeledOfficeDocumentsBeforeConversion(String extension) throws Exception {
        select(file("Privat." + extension, "<html><body>internal</body></html>".getBytes(UTF_8)));
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        assertFalse(error.getMessage().contains("internal"));
        assertTrue(error.getMessage().contains("Office-Format"));
        verifyNoInteractions(f.pdf, f.http);
    }

    @Test
    void doesNotAcceptAFlatDocumentWithAnExternalDocumentType() throws Exception {
        select(file("Privat.fodt", """
                <!DOCTYPE document SYSTEM "https://example.org/schema">
                <document xmlns="urn:oasis:names:tc:opendocument:xmlns:office:1.0"/>
                """.getBytes(UTF_8)));
        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        verifyNoInteractions(f.pdf, f.http);
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 400, 404})
    void stopsBeforeTheModelWhenConversionFailsOrReturnsSomethingOtherThanPdf(int status) throws Exception {
        select(file("Privat.xlsx", ZIP_HEADER));
        when(f.pdf.postMultipart(eq(OFFICE), any())).thenReturn(new HttpResponseImpl<>(status, "internal".getBytes(UTF_8)));
        var error = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("LibreOffice"));
        assertFalse(error.getMessage().contains("internal"));
        assertFalse(error.getMessage().contains("Privat.xlsx"));
        assertTrue(error.getHistoryMessage().contains("Privat.xlsx"));
        verify(f.pdf, never()).postMultipart(eq(INFO), any());
        noSubmission();
    }

    @Test
    void imagesOnlyRendersEachPageInOrderWithoutExtractingText() throws Exception {
        pdf(2);
        config.request.attachmentMode = "images";
        var jpeg = image("jpeg");
        when(f.pdf.postMultipart(eq(RENDER), any())).thenReturn(new HttpResponseImpl<>(200, jpeg));
        f.reply("OK");
        var result = node.init(f.context(config));
        var request = f.request();
        var snapshot = f.verifySnapshot(result.getNodeData(), request);
        assertEquals("images", snapshot.at("/attachments/0/mode").asString());
        assertEquals(2, snapshot.at("/attachments/0/pageCount").asInt());
        assertFalse(result.getNodeData().toString().contains("base64"));
        var parts = request.at("/messages/1/content");
        assertEquals(5, parts.size());
        for (int page = 1; page <= 2; page++) {
            assertEquals("Anlage 1, Seite " + page, parts.get(page * 2 - 1).path("text").asString());
            assertEquals("image_url", parts.get(page * 2).path("type").asString());
            assertTrue(parts.get(page * 2).at("/image_url/url").asString().startsWith("data:image/jpeg;base64,"));
        }
        var bodies = ArgumentCaptor.forClass(MultipartUtils.MultipartBodyPublisher.class);
        verify(f.pdf, times(2)).postMultipart(eq(RENDER), bodies.capture());
        for (int i = 0; i < 2; i++) {
            var form = (MultiValueMap<?, ?>) bodies.getAllValues().get(i).build();
            assertEquals(List.of(String.valueOf(i + 1)), form.get("pages"));
            assertEquals(List.of("jpeg"), form.get("format"));
            var part = (ByteArrayResource) form.get("files").getFirst();
            assertEquals("document.pdf", part.getFilename());
            assertArrayEquals("%PDF-Original".getBytes(UTF_8), part.getByteArray());
        }
        verify(f.pdf, never()).postMultipart(eq(TEXT), any());
        assertFalse(f.bodyText().contains("%PDF-"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "\n\f", "Ausgelesener Text"})
    void combinedModeSupportsScansAndStructuredOutput(String extracted) throws Exception {
        pdf(1);
        var structured = new AiProcessDataTransformationActionNodeV1Config();
        structured.request = config.request;
        var structuredNode = new AiProcessDataTransformationActionNodeV1(f.chat);
        structured.request.attachmentMode = (String) structuredNode.getInitialConfiguration().getLiteral("attachmentMode");
        var field = new AiProcessDataTransformationActionNodeV1Config.ResultField();
        field.type = "text";
        field.key = "name";
        structured.fields = List.of(field);
        var jpeg = image("jpeg");
        when(f.pdf.postMultipart(eq(RENDER), any())).thenReturn(new HttpResponseImpl<>(200, jpeg));
        when(f.pdf.postMultipart(eq(TEXT), any())).thenReturn(new HttpResponseImpl<>(200, extracted == null ? null : extracted.getBytes(UTF_8)));
        f.reply("{\"name\":\"Ada\"}");
        var result = structuredNode.init(f.context(structured));
        var request = f.request();
        assertEquals("json_schema", request.at("/response_format/type").asString());
        var parts = request.at("/messages/1/content");
        var hasText = extracted != null && !extracted.isBlank();
        var snapshot = f.verifySnapshot(result.getNodeData(), request);
        assertEquals("both", snapshot.path("attachmentMode").asString());
        assertEquals(hasText ? "both" : "images", snapshot.at("/attachments/0/mode").asString());
        assertEquals(1, snapshot.at("/attachments/0/pageCount").asInt());
        assertFalse(snapshot.toString().contains("Ausgelesener Text"));
        assertFalse(snapshot.toString().contains("base64"));
        assertEquals(hasText ? 4 : 3, parts.size());
        if (hasText) assertEquals("Anlage 1\n" + extracted, parts.at("/1/text").asString());
        assertEquals("image_url", parts.get(parts.size() - 1).path("type").asString());
    }

    @Test
    void missingModeUsesTextAndImagesForMixedFileTypes() throws Exception {
        select(file("text.txt", "Grüße".getBytes(UTF_8)), file("Bild.PNG", image("png")), file("Foto.jpg", image("jpeg")));
        f.reply("OK");
        var result = node.init(f.context(config));
        var request = f.request();
        var snapshot = f.verifySnapshot(result.getNodeData(), request);
        assertEquals("both", snapshot.path("attachmentMode").asString());
        assertEquals("text", snapshot.at("/attachments/0/mode").asString());
        assertEquals("images", snapshot.at("/attachments/1/mode").asString());
        assertEquals("images", snapshot.at("/attachments/2/mode").asString());
        assertFalse(snapshot.toString().contains("Grüße"));
        assertFalse(snapshot.toString().contains("base64"));
        var parts = request.at("/messages/1/content");
        assertEquals("Anlage 1\nGrüße", parts.at("/1/text").asString());
        assertTrue(parts.at("/3/image_url/url").asString().startsWith("data:image/png;base64,"));
        assertTrue(parts.at("/5/image_url/url").asString().startsWith("data:image/jpeg;base64,"));
    }

    @ParameterizedTest
    @CsvSource({"md,text", "png,images", "jpeg,both", "txt,both"})
    void refusesCorruptImagesAndInvalidUtf8(String extension, String mode) throws Exception {
        config.request.attachmentMode = mode;
        select(file("Anlage." + extension, new byte[]{(byte) 0xff, 3}));
        assertThrows(ProcessNodeExecutionException.class, () -> node.init(f.context(config)));
        noSubmission();
    }

    @ParameterizedTest
    @CsvSource({"png,text", "jpg,text", "jpeg,text", "csv,images", "txt,images", "md,images", "odf,both"})
    void incompatibleFileInMixedSetPreventsTheEntireChatRequest(String extension, String mode) throws Exception {
        config.request.attachmentMode = mode;
        var name = "second." + extension;
        select(file("first.docx", ZIP_HEADER), file(name, new byte[]{2}));
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        assertTrue(error.getHistoryMessage().contains(name));
        assertFalse(error.getMessage().contains(name));
        verifyNoInteractions(f.storage, f.pdf, f.http);
    }

    @Test
    void rejectsOversizedSelectionsUsingIndexSizesBeforeDownloadingAnyFile() throws Exception {
        f.properties.setMaxRequestBytes(100);
        select(file("first.pdf", new byte[60]).setSizeInBytes(60L), file("second.csv", new byte[60]).setSizeInBytes(60L));
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("Größenbegrenzung"));
        verifyNoInteractions(f.storage, f.pdf, f.http);
    }

    @Test
    void keepsFilenamesOutOfLogsWhenDecodingFailsAndRejectsEmptyUtf8WithBom() throws Exception {
        select(file("private.csv", new byte[]{(byte) 0xff}));
        var error = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(f.context(config)));
        assertFalse(error.getMessage().contains("private.csv"));
        assertTrue(error.getHistoryMessage().contains("private.csv"));
        select(file("private.txt", "\uFEFF  \n".getBytes(UTF_8)));
        var empty = assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(f.context(config)));
        assertFalse(empty.getMessage().contains("private.txt"));
        assertTrue(empty.getHistoryMessage().contains("private.txt"));
        noSubmission();
    }

    @Test
    void neverSubmitsPartialDataForMissingOrForeignAttachments() throws Exception {
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(f.context(config)));
        var first = file("a.txt", "first".getBytes(UTF_8));
        select(first, file("b.txt", "second".getBytes(UTF_8)).setProcessInstanceId(100L));
        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        verifyNoInteractions(f.storage);
        select(first);
        config.request.attachmentSetDataKeys = List.of("docs", "missing");
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(f.context(config)));
        verifyNoInteractions(f.storage);
        noSubmission();
    }

    @Test
    void textOnlyRequestsExistingOcrAndRejectsMixedPdfWithUnreadablePage() throws Exception {
        config.request.attachmentMode = "text";
        pdf(3);
        when(f.pdf.postMultipart(eq(TEXT), any())).thenReturn(new HttpResponseImpl<>(200, "Seite 1\f\fSeite 3".getBytes(UTF_8)));
        var error = assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("Seite 2"));
        assertFalse(error.getMessage().contains("Nachweis.pdf"));
        assertTrue(error.getHistoryMessage().contains("Nachweis.pdf"));
        var form = ArgumentCaptor.forClass(MultipartUtils.MultipartBodyPublisher.class);
        verify(f.pdf).postMultipart(eq(TEXT), form.capture());
        assertEquals(List.of("true"), ((MultiValueMap<?, ?>) form.getValue().build()).get("invisible"));
        noSubmission();
    }

    @Test
    void unsupportedGotenbergRoutesDoNotFallBackToSendingRawFiles() throws Exception {
        pdf(1);
        when(f.pdf.postMultipart(eq(INFO), any())).thenReturn(new HttpResponseImpl<>(404, null));
        var error = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("Gotenberg"));
        noSubmission();
    }

    @Test
    void scanRequiresImageModeAndPdfServiceErrorsAreRedacted() throws Exception {
        config.request.attachmentMode = "text";
        pdf(1);
        when(f.pdf.postMultipart(eq(TEXT), any())).thenReturn(new HttpResponseImpl<>(200, "\n\f".getBytes(UTF_8)));
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(f.context(config)));
        when(f.pdf.postMultipart(eq(INFO), any())).thenReturn(new HttpResponseImpl<>(503, "internal".getBytes(UTF_8)));
        var error = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("503"));
        assertFalse(error.getMessage().contains("internal"));
        noSubmission();
    }

    @Test
    void enforcesFilePageSourceAndRequestLimitsBeforeSubmission() throws Exception {
        pdf(3);
        f.properties.setMaxPdfPages(2);
        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        verify(f.pdf, never()).postMultipart(eq(TEXT), any());
        f.properties.setMaxAttachments(1);
        select(file("a.txt", new byte[64]), file("b.txt", new byte[64]));
        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        f.properties.setMaxAttachments(2);
        f.properties.setMaxRequestBytes(100);
        select(file("a.txt", "A".repeat(64).getBytes(UTF_8)), file("b.txt", "B".repeat(64).getBytes(UTF_8)));
        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        select(file("c.txt", "small".getBytes(UTF_8)));
        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        noSubmission();
    }
}
