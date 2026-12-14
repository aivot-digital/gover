package de.aivot.prosuna.backend.process.services.instanceexport;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.storage.services.StorageService;
import jakarta.annotation.Nonnull;
import org.apache.commons.io.output.UnsynchronizedByteArrayOutputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Component
class ExportArchive {
    private final JsonMapper json;
    private final StorageService storage;
    private final long limit;

    ExportArchive(@Nonnull JsonMapper json, @Nonnull StorageService storage,
                  @Value("${prosuna.export.max-uncompressed-size}") @Nonnull DataSize limit) {
        this.json = json;
        this.storage = storage;
        this.limit = limit.toBytes();
    }

    @Nonnull
    byte[] create(@Nonnull ExportSnapshot snapshot, @Nonnull byte[] pdf,
                  @Nonnull List<ProcessInstanceAttachmentEntity> attachments) throws ResponseException {
        // Grow in segments so larger ZIPs only need one contiguous copy, at handoff to the caller.
        var bytes = UnsynchronizedByteArrayOutputStream.builder().get();
        try (var zip = new ZipOutputStream(bytes)) {
            var archive = new Writer(zip);
            var summary = packageSummary(snapshot);
            archive.readme("README.md", summary.german());
            archive.readme("README.en.md", summary.english());
            archive.add("history.pdf", new ByteArrayInputStream(pdf));
            archive.json("process-instance.json", snapshot.instance());
            archive.json("history.json", snapshot.history());
            archive.json("events.json", snapshot.events());
            archive.json("attachments/index.json", snapshot.attachments());
            for (var step : snapshot.history()) {
                var prefix = String.format(Locale.ROOT, "tasks/%03d-%d/", step.number(), step.taskId());
                var data = snapshot.data().get(step.taskId());
                var previous = step.previousTaskId() == null ? new ExportSnapshot.Data(Map.of(), Map.of()) : snapshot.data().get(step.previousTaskId());
                archive.json(prefix + "task.json", step);
                archive.json(prefix + "node-data.json", data.element());
                archive.json(prefix + "process-data.json", data.process());
                archive.json(prefix + "changes.json", Map.of("available", previous != null, "changes",
                        previous == null ? List.of() : ExportData.changes(previous.process(), data.process())));
            }
            var byKey = attachments.stream().collect(Collectors.toMap(ProcessInstanceAttachmentEntity::getKey, Function.identity()));
            for (var file : snapshot.attachments()) {
                if (file.path() == null) continue;
                var attachment = byKey.get(file.key());
                try (var input = storage.getDocumentContent(attachment.getStorageProviderId(), attachment.getStoragePathFromRoot())) {
                    archive.add(file.path(), input);
                } catch (IOException | ResponseException e) {
                    throw ResponseException.internalServerErrorWithDetails(e,
                            "Die Anlage „" + file.fileName() + "“ konnte nicht gelesen werden. Prüfen Sie die Verfügbarkeit der Datei.", null);
                }
            }
            archive.json("manifest.json", Map.of("formatVersion", 1, "scope", snapshot.instance().scope(),
                    "exportedAt", snapshot.instance().exportedAt(), "caseNumber", snapshot.instance().caseNumber(),
                    "attachmentSelection", snapshot.instance().attachmentSelection(), "sha256", archive.checksums));
        } catch (SizeLimit e) {
            throw ResponseException.badRequest("Die unkomprimierten Dateien überschreiten die Exportgrenze von %d MiB. Verringern Sie den Exportumfang.", limit / 1048576);
        } catch (IOException | tools.jackson.core.JacksonException e) {
            throw ResponseException.internalServerErrorWithDetails(e, "Das Exportpaket konnte nicht erstellt werden.", null);
        }
        return bytes.toByteArray();
    }

    private record PackageSummary(@Nonnull String german, @Nonnull String english) {}

    @Nonnull
    private static PackageSummary packageSummary(@Nonnull ExportSnapshot snapshot) {
        if (snapshot.instance().scope() == ExportScope.History) {
            return new PackageSummary(
                    "In diesem **Verlaufspaket** sind die Anlagen nur im Verzeichnis aufgeführt. Die Dateien selbst sind nicht beigefügt.",
                    "This **history package** lists the attachments in the index. The files themselves are not included.");
        }
        if (snapshot.attachments().stream().noneMatch(file -> file.path() != null)) {
            return new PackageSummary(
                    "Dieses **Vorgangspaket** enthält keine Anlagen als Dateien. Deshalb fehlt der Ordner `attachments/files/`.",
                    "This **case package** contains no attachment files, so there is no `attachments/files/` folder.");
        }
        if (snapshot.instance().attachmentSelection()) {
            return new PackageSummary(
                    "Dieses **Vorgangspaket** enthält nur die für den Export ausgewählten Anlagen. Sie finden sie im Ordner `attachments/files/`.",
                    "This **case package** includes only the attachments selected for export. You can find them in `attachments/files/`.");
        }
        return new PackageSummary(
                "Dieses **Vorgangspaket** enthält alle Anlagen, die Prosuna exportieren kann. Sie finden sie im Ordner `attachments/files/`.",
                "This **case package** includes all attachments that Prosuna can export. You can find them in `attachments/files/`.");
    }

    private static final class SizeLimit extends RuntimeException {}

    // The attachment service needs the finished ZIP in memory. Bound the total input and read one stream at a time.
    // Expose an entry stream with OutputStream's no-op close. Jackson closes its target after each
    // document, but only create() owns the ZIP and can close it after the manifest.
    private final class Writer extends OutputStream {
        private final ZipOutputStream zip;
        private final Map<String, String> checksums = new LinkedHashMap<>();
        private final MessageDigest digest;
        private final byte[] buffer = new byte[16384];
        private long remaining = limit;

        Writer(@Nonnull ZipOutputStream zip) {
            this.zip = zip;
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        void readme(@Nonnull String name, @Nonnull String summary) throws IOException {
            var content = new ClassPathResource("instance-export/" + name).getContentAsString(StandardCharsets.UTF_8)
                    .replace("<!-- package-summary -->", summary);
            add(name, new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
        }

        void json(@Nonnull String path, @Nonnull Object value) throws IOException {
            zip.putNextEntry(new ZipEntry(path));
            try {
                json.writerWithDefaultPrettyPrinter().writeValue(this, value);
            } catch (tools.jackson.core.JacksonException e) {
                // Jackson can wrap an exception raised by the stream during serialization.
                if (remaining < 0) throw new SizeLimit();
                throw e;
            }
            finish(path);
        }

        void add(@Nonnull String path, @Nonnull InputStream input) throws IOException {
            zip.putNextEntry(new ZipEntry(path));
            for (int count; (count = input.read(buffer)) != -1;) {
                write(buffer, 0, count);
            }
            finish(path);
        }

        @Override
        public void write(int value) throws IOException {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override
        public void write(@Nonnull byte[] bytes, int offset, int count) throws IOException {
            remaining -= count;
            if (remaining < 0) throw new SizeLimit();
            digest.update(bytes, offset, count);
            zip.write(bytes, offset, count);
        }

        private void finish(@Nonnull String path) throws IOException {
            zip.closeEntry();
            checksums.put(path, HexFormat.of().formatHex(digest.digest()));
        }
    }
}
