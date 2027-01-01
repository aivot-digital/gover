package de.aivot.prosuna.backend.av.services;

import de.aivot.prosuna.backend.av.exceptions.AVCheckFailedException;
import de.aivot.prosuna.backend.av.exceptions.AVFileTooLargeException;
import de.aivot.prosuna.backend.av.exceptions.AVVirusFoundException;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ClamConfig;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.utils.FileFormatUtils;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

@Component
public class AVService {
    private static final Logger logger = LoggerFactory.getLogger(AVService.class);
    private static final byte[] PING_COMMAND = "zPING\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] INSTREAM_COMMAND = "zINSTREAM\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] STREAM_END = new byte[]{0, 0, 0, 0};
    private static final int CHUNK_SIZE = 8192;
    private static final int MAX_SCANNER_RESPONSE_BYTES = 2048;
    // Connecting and the PING of the health check keep a short timeout, so an unresponsive scanner is noticed quickly.
    // Only the scan result may take as long as clam.timeout.
    private static final int CONNECT_AND_PING_TIMEOUT_MILLIS = 20_000;

    private final ProsunaConfig prosunaConfig;
    private final ClamConfig clamConfig;
    private final MeterRegistry meterRegistry;

    public AVService(ProsunaConfig prosunaConfig, ClamConfig clamConfig, MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        this.prosunaConfig = prosunaConfig;
        this.clamConfig = clamConfig;
    }

    public boolean testServiceStatus() throws IOException {
        try (var clamAvSocket = openScannerSocket(CONNECT_AND_PING_TIMEOUT_MILLIS);
             var uploadStream = new BufferedOutputStream(clamAvSocket.getOutputStream());
             var responseStream = clamAvSocket.getInputStream()) {
            uploadStream.write(PING_COMMAND);
            uploadStream.flush();

            return "PONG".equalsIgnoreCase(readScannerResponse(responseStream));
        }
    }

    public void testMultipartFiles(MultipartFile[] files) throws ResponseException {
        if (files != null) {
            for (var file : files) {
                if (!file.isEmpty()) {
                    var validationError = getContentTypeAndExtensionValidationError(file);
                    if (validationError == null) {
                        validationError = getContentValidationError(file);
                    }
                    if (validationError != null) {
                        throw new ResponseException(HttpStatus.NOT_ACCEPTABLE, validationError);
                    }

                    testFile(file);
                }
            }
        }
    }

    public boolean testContentTypeAndExtension(MultipartFile file) {
        return getContentTypeAndExtensionValidationError(file) == null;
    }

    private String getContentTypeAndExtensionValidationError(MultipartFile file) {
        var filename = file.getOriginalFilename();
        if (filename == null) {
            return "Der Name der Anlage fehlt.";
        }

        var splitFilename = filename.split("\\.");
        if (splitFilename.length < 2) {
            return String.format("Die Anlage \"%s\" hat keine Dateiendung. Ergänzen Sie die Endung, die zum Format der Datei passt.", filename);
        }

        var extension = extractExtension(filename);
        if (prosunaConfig.getFileExtensions().stream().noneMatch(ext -> ext.equalsIgnoreCase(extension))) {
            return String.format("Die Dateiendung der Anlage \"%s\" ist nicht erlaubt. Erlaubte Dateiendungen: %s.",
                    filename, String.join(", ", prosunaConfig.getFileExtensions()));
        }

        var contentType = file.getContentType();
        if (contentType == null) {
            return String.format("Der Inhaltstyp der Anlage \"%s\" fehlt. Er muss mit der Datei übermittelt werden.", filename);
        }

        if (!isAllowedContentType(contentType)) {
            if (!isGenericContentType(contentType)) {
                return String.format("Der Inhaltstyp \"%s\" der Anlage \"%s\" ist nicht erlaubt. Speichern Sie die Datei in einem erlaubten Format und laden Sie sie erneut hoch.",
                        contentType, filename);
            }

            // Browsers send this type for formats they do not know. The content check decides for formats that it can
            // prove, but only if the installation allows the format itself.
            var isAllowedFormat = FileFormatUtils.hasSignature(extension)
                    && FileFormatUtils.getContentTypes(extension).stream().anyMatch(this::isAllowedContentType);
            if (!isAllowedFormat) {
                return String.format("Der Inhaltstyp der Anlage \"%s\" wurde nicht erkannt. Laden Sie die Datei mit einem anderen Browser hoch oder speichern Sie sie in einem anderen erlaubten Format.", filename);
            }
        } else if (!FileFormatUtils.matchesContentType(extension, contentType)) {
            return String.format("Die Dateiendung der Anlage \"%s\" passt nicht zum Inhaltstyp \"%s\". Prüfen Sie, ob die Datei die richtige Endung hat, und laden Sie sie erneut hoch.",
                    filename, contentType);
        }

        return null;
    }

    private String getContentValidationError(@Nonnull MultipartFile file) throws AVCheckFailedException {
        var filename = resolveFilename(file.getOriginalFilename());
        try {
            var match = FileFormatUtils.checkContent(extractExtension(filename), file);
            if (match == FileFormatUtils.ContentMatch.MISMATCH) {
                return String.format("Der Inhalt der Anlage \"%s\" passt nicht zur Dateiendung. Öffnen Sie die Datei, speichern Sie sie im passenden Format und laden Sie sie erneut hoch.", filename);
            }

            // A generic type that is not on the list was only accepted because the content can prove the format. The
            // encryption of a password-protected Office file hides it.
            var contentType = file.getContentType();
            if (match == FileFormatUtils.ContentMatch.UNCONFIRMED && isGenericContentType(contentType) && !isAllowedContentType(contentType)) {
                return String.format("Das Format der Anlage \"%s\" konnte wegen des Passwortschutzes nicht erkannt werden. Entfernen Sie den Passwortschutz oder laden Sie die Datei mit einem anderen Browser hoch.", filename);
            }
            return null;
        } catch (IOException ex) {
            throw createUnreadableFileException(filename, ex);
        }
    }

    private static String extractExtension(@Nonnull String filename) {
        var splitFilename = filename.split("\\.");
        return splitFilename[splitFilename.length - 1];
    }

    // Only the type without parameters is accepted without an entry on the list, so this comparison is literal.
    private static boolean isGenericContentType(@Nullable String contentType) {
        return MediaType.APPLICATION_OCTET_STREAM_VALUE.equalsIgnoreCase(contentType);
    }

    private boolean isAllowedContentType(@Nonnull String contentType) {
        var allowed = prosunaConfig.getContentTypes();
        if (allowed.stream().anyMatch(contentType::equalsIgnoreCase)) {
            return true;
        }

        // Text uploads can include parameters such as charset. Never strip restrictions from configured entries.
        try {
            var type = MediaType.parseMediaType(contentType);
            return type.isConcrete() && "text".equals(type.getType())
                    && allowed.stream().anyMatch(("text/" + type.getSubtype())::equalsIgnoreCase);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public void testFile(MultipartFile file) throws AVCheckFailedException, AVVirusFoundException {
        try (InputStream fileInputStream = file.getInputStream()) {
            testFile(fileInputStream, file.getOriginalFilename());
        } catch (IOException ex) {
            throw createUnreadableFileException(resolveFilename(file.getOriginalFilename()), ex);
        }
    }

    private static AVCheckFailedException createUnreadableFileException(@Nonnull String filename, @Nonnull IOException cause) {
        return new AVCheckFailedException(
                String.format("Die Datei \"%s\" konnte nicht gelesen werden: %s", filename, cause.getMessage()),
                cause
        );
    }

    public void testFile(InputStream fileInputStream) throws AVCheckFailedException, AVVirusFoundException {
        testFile(fileInputStream, "unbekannt");
    }

    public void testFile(InputStream fileInputStream, String filename) throws AVCheckFailedException, AVVirusFoundException {
        try {
            scanFile(fileInputStream, filename);
        } catch (AVVirusFoundException exception) {
            meterRegistry.counter("prosuna.av.scans", "result", "infected").increment();
            throw exception;
        } catch (AVCheckFailedException exception) {
            meterRegistry.counter("prosuna.av.scans", "result", "error").increment();
            throw exception;
        }
        meterRegistry.counter("prosuna.av.scans", "result", "clean").increment();
    }

    private void scanFile(InputStream fileInputStream, String filename) throws AVCheckFailedException, AVVirusFoundException {
        var resolvedFilename = resolveFilename(filename);
        try (var clamAvSocket = openScannerSocket(resolveScannerTimeout(clamConfig.getTimeout()));
             var uploadStream = new BufferedOutputStream(clamAvSocket.getOutputStream());
             var responseStream = clamAvSocket.getInputStream()) {
            try {
                // Connecting is only preparation: the scanner receives the file after this command.
                ExternalRequestGuard.dispatch(() -> {
                    uploadStream.write(INSTREAM_COMMAND);
                    uploadStream.flush();
                    return null;
                });

                var buffer = new byte[CHUNK_SIZE];
                int readBytes;
                while ((readBytes = fileInputStream.read(buffer)) != -1) {
                    writeChunkLength(uploadStream, readBytes);
                    uploadStream.write(buffer, 0, readBytes);
                }

                uploadStream.write(STREAM_END);
                uploadStream.flush();
            } catch (IOException ex) {
                // ClamAV replies and closes the connection as soon as a stream exceeds its StreamMaxLength, so sending
                // the rest fails. Only a reply that has already arrived is read: other failures, such as an unreadable
                // file, get no reply, and waiting for one would only delay the error.
                if (isStreamSizeLimitResponse(readAvailableScannerResponse(responseStream))) {
                    throw createFileTooLargeException(resolvedFilename);
                }
                throw ex;
            }

            var response = readScannerResponse(responseStream);
            validateScannerResponse(response, resolvedFilename);
        } catch (IOException ex) {
            throw new AVCheckFailedException(
                    String.format("Die Verbindung zum Virenscanner ist fehlgeschlagen: %s", ex.getMessage()),
                    ex
            );
        }
    }

    private static void writeChunkLength(BufferedOutputStream uploadStream, int length) throws IOException {
        uploadStream.write((length >>> 24) & 0xFF);
        uploadStream.write((length >>> 16) & 0xFF);
        uploadStream.write((length >>> 8) & 0xFF);
        uploadStream.write(length & 0xFF);
    }

    static int parseScannerPort(String rawPort) throws IOException {
        if (rawPort == null || rawPort.isBlank()) {
            throw new IOException("Der ClamAV-Port ist nicht konfiguriert.");
        }

        try {
            var port = Integer.parseInt(rawPort);
            if (port < 1 || port > 65535) {
                throw new IOException("Ungültiger ClamAV-Port: " + rawPort);
            }
            return port;
        } catch (NumberFormatException ex) {
            throw new IOException("Ungültiger ClamAV-Port: " + rawPort, ex);
        }
    }

    static int resolveScannerTimeout(Integer rawTimeout) throws IOException {
        if (rawTimeout == null) {
            return 0;
        }

        if (rawTimeout < 0) {
            throw new IOException("Ungültiges ClamAV-Timeout: " + rawTimeout);
        }

        return rawTimeout;
    }

    static void validateScannerResponse(String response, String filename) throws AVCheckFailedException, AVVirusFoundException {
        if ("stream: OK".equalsIgnoreCase(response)) {
            return;
        }

        if (response == null || response.isBlank()) {
            throw new AVCheckFailedException(
                    String.format("Der Virenscanner hat für die Datei \"%s\" keine verwertbare Antwort geliefert.", filename)
            );
        }

        if (isStreamSizeLimitResponse(response)) {
            throw createFileTooLargeException(filename);
        }

        if (response.toUpperCase(Locale.ROOT).contains("ERROR")) {
            throw new AVCheckFailedException(
                    String.format("Der Virenscanner konnte die Datei \"%s\" nicht prüfen: %s", filename, response)
            );
        }

        throw new AVVirusFoundException(filename, response);
    }

    // clamd replies "INSTREAM size limit exceeded. ERROR" when a stream exceeds its StreamMaxLength.
    private static boolean isStreamSizeLimitResponse(String response) {
        return response != null && response.toUpperCase(Locale.ROOT).contains("INSTREAM SIZE LIMIT EXCEEDED");
    }

    private static AVFileTooLargeException createFileTooLargeException(String filename) {
        // The person uploading the file only learns that it is too large; operators have to fix the configuration.
        logger.warn("ClamAV did not scan a file because it exceeds StreamMaxLength. Set StreamMaxLength and MaxFileSize of ClamAV to at least PROSUNA_MAX_UPLOAD_FILE.");
        return new AVFileTooLargeException(filename);
    }

    private static String readAvailableScannerResponse(InputStream responseStream) {
        try {
            return responseStream.available() > 0 ? readScannerResponse(responseStream) : null;
        } catch (IOException ignored) {
            return null;
        }
    }

    private static String readScannerResponse(InputStream responseStream) throws IOException {
        var response = new ByteArrayOutputStream();
        int currentByte;

        while ((currentByte = responseStream.read()) != -1) {
            if (currentByte == 0 || currentByte == '\n') {
                break;
            }

            response.write(currentByte);

            if (response.size() >= MAX_SCANNER_RESPONSE_BYTES) {
                break;
            }
        }

        return response.toString(StandardCharsets.US_ASCII).trim();
    }

    private static String resolveFilename(String filename) {
        return filename == null || filename.isBlank() ? "unbekannt" : filename;
    }

    private Socket openScannerSocket(int readTimeout) throws IOException {
        var host = clamConfig.getHost();
        if (host == null || host.isBlank()) {
            throw new IOException("Der ClamAV-Host ist nicht konfiguriert.");
        }

        var socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, parseScannerPort(clamConfig.getPort())), CONNECT_AND_PING_TIMEOUT_MILLIS);
            socket.setSoTimeout(readTimeout);
            return socket;
        } catch (IOException ex) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            throw ex;
        }
    }
}
