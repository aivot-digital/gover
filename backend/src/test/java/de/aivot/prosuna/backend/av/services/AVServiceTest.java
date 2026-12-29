package de.aivot.prosuna.backend.av.services;

import de.aivot.prosuna.backend.av.exceptions.AVCheckFailedException;
import de.aivot.prosuna.backend.av.exceptions.AVFileTooLargeException;
import de.aivot.prosuna.backend.av.exceptions.AVVirusFoundException;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ClamConfig;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.utils.OfficeFileFixture;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AVServiceTest {
    @Test
    void testServiceStatusShouldUseClamdPingProtocol() throws Exception {
        try (var scanner = new ServerSocket(0)) {
            var scannerTask = startScannerTask(scanner, socket -> {
                var command = socket.getInputStream().readNBytes("zPING\0".length());
                assertArrayEquals("zPING\0".getBytes(StandardCharsets.US_ASCII), command);

                socket.getOutputStream().write("PONG\0".getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
            });

            assertTrue(createService(scanner).testServiceStatus());
            scannerTask.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void testServiceStatusShouldNotUseTheScanTimeout() throws Exception {
        try (var scanner = new ServerSocket(0)) {
            var scannerTask = startScannerTask(scanner, socket -> {
                socket.getInputStream().readNBytes("zPING\0".length());
                Thread.sleep(300);
                socket.getOutputStream().write("PONG\0".getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
            });

            assertTrue(createService(scanner, 50).testServiceStatus());
            scannerTask.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void testFileShouldWaitForTheScanResultOnlyAsLongAsTheScanTimeout() throws Exception {
        try (var scanner = new ServerSocket(0)) {
            var scannerTask = startScannerTask(scanner, socket -> {
                var input = new DataInputStream(socket.getInputStream());
                input.readNBytes("zINSTREAM\0".length());
                int chunkLength;
                while ((chunkLength = input.readInt()) > 0) {
                    input.readNBytes(chunkLength);
                }
                // Keep the connection open without replying, like a scanner that is still busy.
                Thread.sleep(1000);
            });

            var content = new ByteArrayInputStream("content".getBytes(StandardCharsets.US_ASCII));
            var exception = assertThrows(AVCheckFailedException.class, () -> createService(scanner, 100).testFile(content, "datei.pdf"));

            assertInstanceOf(SocketTimeoutException.class, exception.getCause());
            scannerTask.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void testFileShouldUseClamdInstreamProtocol() throws Exception {
        var content = new byte[9000];
        Arrays.fill(content, (byte) 'a');

        try (var scanner = new ServerSocket(0)) {
            var scannerTask = startScannerTask(scanner, socket -> {
                var input = new DataInputStream(socket.getInputStream());
                var command = input.readNBytes("zINSTREAM\0".length());
                assertArrayEquals("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII), command);

                var receivedContent = new ByteArrayOutputStream();
                int chunkLength;
                while ((chunkLength = input.readInt()) != 0) {
                    receivedContent.write(input.readNBytes(chunkLength));
                }
                assertArrayEquals(content, receivedContent.toByteArray());

                socket.getOutputStream().write("stream: OK\0".getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
            });

            createService(scanner).testFile(new ByteArrayInputStream(content), "clean.txt");
            scannerTask.get(5, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest
    @CsvSource({"stream: OK,clean", "stream: Eicar-Test-Signature FOUND,infected", "stream: Size limit ERROR,error", "INSTREAM size limit exceeded. ERROR,error"})
    void testFileShouldCountScanResult(String scannerResponse, String expectedResult) throws Exception {
        var meterRegistry = new SimpleMeterRegistry();

        try (var scanner = new ServerSocket(0)) {
            var scannerTask = startScannerTask(scanner, socket -> {
                var input = new DataInputStream(socket.getInputStream());
                input.readNBytes("zINSTREAM\0".length());
                int chunkLength;
                while ((chunkLength = input.readInt()) != 0) {
                    input.readNBytes(chunkLength);
                }
                socket.getOutputStream().write((scannerResponse + "\0").getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
            });

            try {
                createService(scanner, meterRegistry).testFile(new ByteArrayInputStream(new byte[]{1}), "file.txt");
            } catch (AVCheckFailedException | AVVirusFoundException expected) {
                // Only the recorded result matters here.
            }
            scannerTask.get(5, TimeUnit.SECONDS);
        }

        assertEquals(1, meterRegistry.get("prosuna.av.scans").tag("result", expectedResult).counter().count());
    }

    @Test
    void parseScannerPortShouldRejectInvalidValues() {
        assertThrows(IOException.class, () -> AVService.parseScannerPort("invalid"));
        assertThrows(IOException.class, () -> AVService.parseScannerPort("70000"));
        assertThrows(IOException.class, () -> AVService.resolveScannerTimeout(-1));
    }

    @Test
    void validateScannerResponseShouldTreatBlankResponsesAsCheckFailures() {
        var exception = assertThrows(AVCheckFailedException.class, () ->
                AVService.validateScannerResponse(" ", "report.pdf")
        );

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exception.getStatus());
        assertTrue(String.valueOf(exception.getDetails()).contains("keine verwertbare Antwort"));
    }

    @Test
    void validateScannerResponseShouldReportStreamsAboveTheScannerLimitAsTooLarge() {
        var exception = assertThrows(AVFileTooLargeException.class, () ->
                AVService.validateScannerResponse("INSTREAM size limit exceeded. ERROR", "gross.pdf")
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("Die Datei ist zu groß, um sie auf Schadsoftware zu prüfen. Verwenden Sie eine kleinere Datei.", exception.getTitle());
        assertEquals("Der Virenscanner hat die Datei „gross.pdf“ wegen ihrer Größe nicht geprüft.", exception.getDetails());
    }

    @Test
    void testFileShouldReportStreamsAboveTheScannerLimitWhenTheScannerClosesTheConnectionEarly() throws Exception {
        try (var scanner = new ServerSocket(0)) {
            var scannerTask = startScannerTask(scanner, socket -> {
                var input = new DataInputStream(socket.getInputStream());
                input.readNBytes("zINSTREAM\0".length());
                input.readNBytes(input.readInt());
                // Like clamd above StreamMaxLength: reply and close the connection without reading the rest.
                socket.getOutputStream().write("INSTREAM size limit exceeded. ERROR\0".getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
            });

            // Larger than the socket buffers, so sending fails once the scanner has closed the connection.
            var content = new ByteArrayInputStream(new byte[64 * 1024 * 1024]);
            var exception = assertThrows(AVFileTooLargeException.class, () -> createService(scanner).testFile(content, "gross.pdf"));

            assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
            scannerTask.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void testFileShouldReportAClosedConnectionWithoutReplyAsCheckFailure() throws Exception {
        try (var scanner = new ServerSocket(0)) {
            var scannerTask = startScannerTask(scanner, socket -> socket.getInputStream().readNBytes("zINSTREAM\0".length()));

            var content = new ByteArrayInputStream(new byte[64 * 1024 * 1024]);
            var exception = assertThrows(AVCheckFailedException.class, () -> createService(scanner).testFile(content, "datei.pdf"));

            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exception.getStatus());
            assertTrue(String.valueOf(exception.getDetails()).startsWith("Die Verbindung zum Virenscanner ist fehlgeschlagen"));
            scannerTask.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void validateScannerResponseShouldKeepVirusResponsesAsVirusFindings() {
        var exception = assertThrows(AVVirusFoundException.class, () ->
                AVService.validateScannerResponse("stream: Eicar FOUND", "report.pdf")
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
    }

    @ParameterizedTest
    @CsvSource({
            "hinweis.txt, text/plain, true",
            "hinweis.txt, text/plain;charset=UTF-8, true",
            "hinweis.md, text/markdown, true",
            "hinweis.md, text/markdown; charset=UTF-8; variant=Original, true",
            "Hinweis.MD, TEXT/PLAIN; charset=\"UTF-8\", true",
            "hinweis.csv, text/csv; charset=utf-8, true",
            "hinweis.md, text/markdown; charset=not-a-charset, false",
            "hinweis.md, text/*; charset=UTF-8, false",
            "hinweis.md, text/html; charset=UTF-8, false",
            "hinweis.md, application/octet-stream; charset=UTF-8, false",
            "Hinweis.MD, text/plain, true",
            "hinweis.md, application/octet-stream, false",
            "hinweis.txt, application/octet-stream, false",
            "daten.csv, application/octet-stream, false",
            "daten.csv, application/vnd.ms-excel, true",
            "daten.csv, text/plain, true",
            "hinweis.txt, text/markdown, false",
            "hinweis.txt, application/pdf, false",
            "hinweis.html, text/plain, false"
    })
    void shouldValidateTextUploadsAgainstApplicationDefaults(String filename, String contentType, boolean allowed) throws IOException {
        var service = uploadService(new MockEnvironment());
        var file = new MockMultipartFile("file", filename, contentType, "Hinweis".getBytes(StandardCharsets.UTF_8));
        assertEquals(allowed, service.testContentTypeAndExtension(file));
    }

    @Test
    void explicitUploadSettingsShouldStillRestrictTextFiles() throws IOException {
        var service = uploadService(new MockEnvironment()
                .withProperty("PROSUNA_FILE_EXTENSIONS", "txt")
                .withProperty("PROSUNA_CONTENT_TYPES", "text/plain"));
        var content = "Hinweis".getBytes(StandardCharsets.UTF_8);
        assertTrue(service.testContentTypeAndExtension(new MockMultipartFile("file", "hinweis.txt", "text/plain", content)));
        assertFalse(service.testContentTypeAndExtension(new MockMultipartFile("file", "hinweis.md", "text/plain", content)));
        assertFalse(service.testContentTypeAndExtension(new MockMultipartFile("file", "hinweis.txt", "text/markdown", content)));
        assertFalse(service.testContentTypeAndExtension(new MockMultipartFile("file", "hinweis.txt", "text/markdown; charset=UTF-8", content)));
        assertFalse(service.testContentTypeAndExtension(new MockMultipartFile("file", "hinweis.md", "text/plain; charset=UTF-8", content)));
    }

    @Test
    void configuredContentTypeParametersRemainRequired() throws IOException {
        var service = uploadService(new MockEnvironment().withProperty("PROSUNA_CONTENT_TYPES", "text/plain;charset=UTF-8"));
        var content = "Hinweis".getBytes(StandardCharsets.UTF_8);
        assertTrue(service.testContentTypeAndExtension(new MockMultipartFile("file", "hinweis.txt", "text/plain;charset=UTF-8", content)));
        assertFalse(service.testContentTypeAndExtension(new MockMultipartFile("file", "hinweis.txt", "text/plain", content)));
        assertFalse(service.testContentTypeAndExtension(new MockMultipartFile("file", "hinweis.txt", "text/plain;charset=ISO-8859-1", content)));
    }

    private static AVService uploadService(MockEnvironment environment) throws IOException {
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
                .forEach(environment.getPropertySources()::addLast);
        var config = Binder.get(environment).bind("prosuna", ProsunaConfig.class).get();
        return new AVService(config, new ClamConfig(), new SimpleMeterRegistry());
    }

    @Test
    void testMultipartFilesShouldPreserveValidationReason() {
        var prosunaConfig = new ProsunaConfig();
        prosunaConfig.setFileExtensions(List.of("pdf"));
        prosunaConfig.setContentTypes(List.of("application/pdf"));

        var service = new AVService(prosunaConfig, new ClamConfig(), new SimpleMeterRegistry()) {
            @Override
            public void testFile(MultipartFile file) {
                throw new AssertionError("Virenscan darf bei ungültigem Dateityp nicht starten.");
            }
        };

        var file = new MockMultipartFile("file", "report.exe", "application/pdf", "content".getBytes());

        var exception = assertThrows(ResponseException.class, () -> service.testMultipartFiles(new MultipartFile[]{file}));

        assertEquals(HttpStatus.NOT_ACCEPTABLE, exception.getStatus());
        assertEquals("Die Dateiendung der Anlage \"report.exe\" ist nicht erlaubt. Erlaubte Dateiendungen: pdf.", exception.getTitle());
    }

    @ParameterizedTest
    @CsvSource({
            "folien.ppt, application/vnd.ms-powerpoint",
            "folien.ppt, application/mspowerpoint",
            "brief.fodt, application/vnd.oasis.opendocument.text-flat-xml",
            "tabelle.fods, application/vnd.oasis.opendocument.spreadsheet-flat-xml",
            "folien.fodp, application/vnd.oasis.opendocument.presentation-flat-xml",
            "skizze.fodg, application/vnd.oasis.opendocument.graphics-flat-xml"
    })
    void applicationDefaultsShouldAcceptTheContentTypesOfAllowedOfficeFiles(String filename, String contentType) throws IOException {
        var environment = new MockEnvironment();
        new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .forEach(environment.getPropertySources()::addLast);
        var prosunaConfig = Binder.get(environment).bind("prosuna", ProsunaConfig.class).get();
        var service = new AVService(prosunaConfig, new ClamConfig(), new SimpleMeterRegistry());

        assertTrue(service.testContentTypeAndExtension(new MockMultipartFile("file", filename, contentType, new byte[]{1})));
    }

    @ParameterizedTest
    @CsvSource({
            // The content proves the format, so the generic type is enough.
            "report.pdf, application/octet-stream, %PDF-1.7, true",
            "report.pdf, application/octet-stream, Hinweis, false",
            // With parameters it needs its own entry on the list.
            "report.pdf, application/octet-stream;type=pdf, %PDF-1.7, false",
            "report.pdf, application/pdf, %PDF-1.7, true",
            "report.pdf, application/pdf, Hinweis, false",
            "report.pdf, text/plain, %PDF-1.7, false",
            "report.pdf, image/png, %PDF-1.7, false",
            "report.pdf., application/pdf, Hinweis, false",
            "hinweis.txt, text/plain, %PDF-1.7, false"
    })
    void uploadsNeedAMatchingExtensionContentTypeAndContent(String filename, String contentType, String content, boolean allowed) throws Exception {
        assertUpload(new MockEnvironment(), filename, contentType, content, allowed);
    }

    @ParameterizedTest
    @CsvSource({
            // The generic type does not get around the content types of the installation.
            "report.pdf, application/octet-stream, %PDF-1.7, false",
            "report.pdf, application/pdf, %PDF-1.7, false",
            "hinweis.txt, text/plain, Hinweis, true",
            // Additional formats of the installation are only checked against its lists.
            "plan.dwg, image/vnd.dwg, AC1032, true",
            "plan.dwg, text/plain, AC1032, true",
            "plan.dwg, application/octet-stream, AC1032, false"
    })
    void customUploadListsRemainEffective(String filename, String contentType, String content, boolean allowed) throws Exception {
        assertUpload(new MockEnvironment()
                .withProperty("PROSUNA_FILE_EXTENSIONS", "pdf,txt,dwg")
                .withProperty("PROSUNA_CONTENT_TYPES", "text/plain,image/vnd.dwg"), filename, contentType, content, allowed);
    }

    @ParameterizedTest
    @CsvSource({
            "hinweis.md, Hinweis, true",
            "report.pdf, %PDF-1.7, true",
            "report.pdf, Hinweis, false"
    })
    void anExplicitlyAllowedGenericTypeStillNeedsMatchingContent(String filename, String content, boolean allowed) throws Exception {
        assertUpload(new MockEnvironment()
                .withProperty("PROSUNA_CONTENT_TYPES", "application/octet-stream"), filename, "application/octet-stream", content, allowed);
    }

    @ParameterizedTest
    @CsvSource({
            "report.pdf, application/octet-stream;type=pdf, %PDF-1.7, true",
            "report.pdf, Application/Octet-Stream;Type=PDF, %PDF-1.7, true",
            "report.pdf, application/octet-stream;type=pdf, Hinweis, false",
            "hinweis.md, application/octet-stream;type=pdf, Hinweis, true",
            // Only the configured parameters are allowed.
            "report.pdf, application/octet-stream, %PDF-1.7, false",
            "report.pdf, application/octet-stream;type=doc, %PDF-1.7, false",
            "report.pdf, application/octet-stream;type=pdf;version=1, %PDF-1.7, false",
            "report.pdf, application/octet-stream;charset=not-a-charset, %PDF-1.7, false",
            // A malformed type does not fit any extension, even if it is on the list.
            "report.pdf, application/;type=pdf, %PDF-1.7, false"
    })
    void anExplicitlyAllowedGenericTypeCanHaveParameters(String filename, String contentType, String content, boolean allowed) throws Exception {
        assertUpload(new MockEnvironment()
                .withProperty("PROSUNA_CONTENT_TYPES", "application/octet-stream;type=pdf,application/;type=pdf"), filename, contentType, content, allowed);
    }

    @Test
    void passwordProtectedOfficeFilesNeedAnAllowedContentType() throws Exception {
        var passwordProtected = OfficeFileFixture.ole("EncryptedPackage");
        var openXmlType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

        assertUpload(new MockEnvironment(), "antrag.docx", openXmlType, passwordProtected, true);
        assertUpload(new MockEnvironment(), "antrag.docx", "application/octet-stream", OfficeFileFixture.of("docx"), true);
        // The encryption hides the format, so the content does not prove it.
        assertUpload(new MockEnvironment(), "antrag.docx", "application/octet-stream", passwordProtected, false);
        assertUpload(new MockEnvironment()
                .withProperty("PROSUNA_CONTENT_TYPES", "application/octet-stream"), "antrag.docx", "application/octet-stream", passwordProtected, true);
        assertUpload(new MockEnvironment()
                .withProperty("PROSUNA_CONTENT_TYPES", "application/octet-stream;type=docx"), "antrag.docx", "application/octet-stream;type=docx", passwordProtected, true);
    }

    private static void assertUpload(MockEnvironment environment, String filename, String contentType, String content, boolean allowed) throws Exception {
        assertUpload(environment, filename, contentType, content.getBytes(StandardCharsets.UTF_8), allowed);
    }

    private static void assertUpload(MockEnvironment environment, String filename, String contentType, byte[] content, boolean allowed) throws Exception {
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
                .forEach(environment.getPropertySources()::addLast);
        var config = Binder.get(environment).bind("prosuna", ProsunaConfig.class).get();
        var scanned = new ArrayList<MultipartFile>();
        var service = new AVService(config, new ClamConfig(), new SimpleMeterRegistry()) {
            @Override
            public void testFile(MultipartFile file) {
                scanned.add(file);
            }
        };
        var file = new MockMultipartFile("file", filename, contentType, content);

        if (allowed) {
            service.testMultipartFiles(new MultipartFile[]{file});
            assertEquals(List.of(file), scanned);
        } else {
            var exception = assertThrows(ResponseException.class, () -> service.testMultipartFiles(new MultipartFile[]{file}));
            assertEquals(HttpStatus.NOT_ACCEPTABLE, exception.getStatus());
            assertTrue(exception.getTitle().contains(filename));
            assertTrue(scanned.isEmpty());
        }
    }

    private static AVService createService(ServerSocket scanner) {
        return createService(scanner, new SimpleMeterRegistry());
    }

    private static AVService createService(ServerSocket scanner, SimpleMeterRegistry meterRegistry) {
        return createService(scanner, meterRegistry, 2000);
    }

    private static AVService createService(ServerSocket scanner, int timeout) {
        return createService(scanner, new SimpleMeterRegistry(), timeout);
    }

    private static AVService createService(ServerSocket scanner, SimpleMeterRegistry meterRegistry, int timeout) {
        var clamConfig = new ClamConfig();
        clamConfig.setHost("127.0.0.1");
        clamConfig.setPort(String.valueOf(scanner.getLocalPort()));
        clamConfig.setTimeout(timeout);
        return new AVService(new ProsunaConfig(), clamConfig, meterRegistry);
    }

    private static FutureTask<Void> startScannerTask(ServerSocket scanner, SocketHandler handler) {
        var task = new FutureTask<Void>(() -> {
            try (var socket = scanner.accept()) {
                handler.handle(socket);
            }
            return null;
        });
        Thread.ofVirtual().start(task);
        return task;
    }

    @FunctionalInterface
    private interface SocketHandler {
        void handle(java.net.Socket socket) throws Exception;
    }
}
