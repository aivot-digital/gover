package de.aivot.prosuna.backend.process.services.instanceexport;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;

import static java.nio.charset.StandardCharsets.UTF_8;

public enum ExportScope {
    Pdf("Verlaufsprotokoll", "Vorgangsverlauf"),
    History("Verlaufspaket", "Verlaufspaket"),
    Instance("Vorgangspaket", "Vorgangspaket");

    public final String label;
    private final String prefix;

    ExportScope(@Nonnull String label, @Nonnull String prefix) {
        this.label = label;
        this.prefix = prefix;
    }

    @Nonnull
    public String mimeType() {
        return this == Pdf ? "application/pdf" : "application/zip";
    }

    @Nonnull
    String fileName(@Nonnull String caseNumber, @Nullable String customName) {
        var base = customName == null || customName.isBlank() ? prefix + "-" + caseNumber : customName.strip();
        var stem = sanitize(base.replaceFirst("(?i)\\.(pdf|zip)$", ""));
        return fitFileName(stem, this == Pdf ? ".pdf" : ".zip");
    }

    @Nonnull
    static String safeName(@Nonnull String name) {
        var safe = sanitize(name);
        var dot = safe.lastIndexOf('.');
        if (dot > 0) return fitFileName(safe.substring(0, dot), safe.substring(dot));
        return fitFileName(safe, "");
    }

    @Nonnull
    private static String sanitize(@Nonnull String name) {
        var safe = name.replaceAll("[\\p{Cntrl}/\\\\:*?\"<>|]", "_").replaceAll("^[. ]+|[. ]+$", "");
        return safe.isBlank() ? "Datei" : safe;
    }

    @Nonnull
    private static String fitFileName(@Nonnull String stem, @Nonnull String extension) {
        // A filename component may be limited to 255 bytes after extraction. Keep the extension
        // and let the UTF-8 encoder stop before a partial character, including surrogate pairs.
        var name = stem + extension;
        if (name.getBytes(UTF_8).length <= 255) return name;
        var available = 255 - extension.getBytes(UTF_8).length;
        if (available < 4) return fitFileName(name, "");
        var chars = CharBuffer.wrap(stem);
        UTF_8.newEncoder().encode(chars, ByteBuffer.allocate(available), true);
        return stem.substring(0, chars.position()).stripTrailing() + extension;
    }
}
