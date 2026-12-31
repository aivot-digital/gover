package de.aivot.prosuna.backend.utils;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.core.io.InputStreamSource;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;

/**
 * Finds and reads single entries of an uploaded ZIP archive with limited memory and without a temporary file.
 * {@link java.util.zip.ZipFile} is not suitable for uploads: it loads an entry list of any size and reserves up to
 * 256 MB for a single entry with a name such as "META-INF/versions/2147483600/a".
 */
final class ZipEntryReader {
    // Enough for about 40,000 entries, far more than Office files have.
    private static final int MAX_DIRECTORY_LENGTH = 4 * 1024 * 1024;

    // The archive ends with this record and an optional comment. It refers to the directory, the list of all entries.
    private static final int END_SIGNATURE = 0x06054B50;
    private static final int END_LENGTH = 22;
    private static final int MAX_COMMENT_LENGTH = 0xFFFF;

    private static final int DIRECTORY_ENTRY_SIGNATURE = 0x02014B50;
    private static final int DIRECTORY_ENTRY_LENGTH = 46;
    private static final int COMPRESSED_LENGTH_FIELD = 20;
    private static final int LENGTH_FIELD = 24;
    private static final int OFFSET_FIELD = 42;

    private static final int LOCAL_ENTRY_SIGNATURE = 0x04034B50;
    private static final int LOCAL_ENTRY_LENGTH = 30;

    private static final long ZIP64_MARKER = 0xFFFFFFFFL;
    private static final int ZIP64_EXTRA_FIELD = 1;

    private final InputStreamSource content;
    private final ByteBuffer directory;

    private ZipEntryReader(@Nonnull InputStreamSource content, @Nonnull ByteBuffer directory) {
        this.content = content;
        this.directory = directory;
    }

    /**
     * Damaged archives can also cause an {@link IndexOutOfBoundsException} or {@link java.io.EOFException}, here and
     * in the other methods.
     *
     * @throws ZipException if the archive is damaged or its entry list is too long
     */
    @Nonnull
    static ZipEntryReader open(@Nonnull InputStreamSource content) throws IOException {
        final long length;
        try (var input = content.getInputStream()) {
            length = input.transferTo(OutputStream.nullOutputStream());
        }

        var tailStart = Math.max(0, length - MAX_DIRECTORY_LENGTH - END_LENGTH - MAX_COMMENT_LENGTH);
        final ByteBuffer tail;
        try (var input = content.getInputStream()) {
            input.skipNBytes(tailStart);
            tail = ByteBuffer.wrap(input.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN);
        }

        for (var end = tail.limit() - END_LENGTH; end >= Math.max(0, tail.limit() - END_LENGTH - MAX_COMMENT_LENGTH); end--) {
            if (tail.getInt(end) == END_SIGNATURE) {
                var directoryLength = Integer.toUnsignedLong(tail.getInt(end + 12));
                var directoryStart = Integer.toUnsignedLong(tail.getInt(end + 16));
                if (directoryLength == ZIP64_MARKER || directoryStart == ZIP64_MARKER) {
                    // A locator in front of this record contains the position of the ZIP64 record with both numbers.
                    var zip64End = (int) (tail.getLong(end - 12) - tailStart);
                    directoryLength = tail.getLong(zip64End + 40);
                    directoryStart = tail.getLong(zip64End + 48);
                }
                // A directory that is too long starts before the tail.
                directoryStart -= tailStart;
                if (directoryStart < 0 || directoryLength < 0 || directoryLength > end - directoryStart) {
                    throw new ZipException("The entry list is damaged or too long.");
                }
                return new ZipEntryReader(content, tail
                        .slice((int) directoryStart, (int) directoryLength)
                        .order(ByteOrder.LITTLE_ENDIAN));
            }
        }
        throw new ZipException("The entry list is missing.");
    }

    boolean contains(@Nonnull String name) throws ZipException {
        return find(name) >= 0;
    }

    /**
     * @return at most the given number of bytes of the unpacked entry, or null if there is no such entry
     */
    @Nullable
    byte[] read(@Nonnull String name, int maxLength) throws IOException {
        var entry = find(name);
        if (entry < 0) {
            return null;
        }

        var inflater = new Inflater(true);
        try (var input = content.getInputStream()) {
            input.skipNBytes(getNumber(entry, OFFSET_FIELD));
            var header = ByteBuffer.wrap(input.readNBytes(LOCAL_ENTRY_LENGTH)).order(ByteOrder.LITTLE_ENDIAN);
            if (header.getInt(0) != LOCAL_ENTRY_SIGNATURE) {
                throw new ZipException("The entry is damaged.");
            }
            input.skipNBytes(getUnsignedShort(header, 26) + getUnsignedShort(header, 28));
            return switch (getUnsignedShort(directory, entry + 10)) {
                case ZipEntry.STORED -> input.readNBytes((int) Math.clamp(getNumber(entry, LENGTH_FIELD), 0, maxLength));
                case ZipEntry.DEFLATED -> new InflaterInputStream(input, inflater).readNBytes(maxLength);
                default -> throw new ZipException("The compression method is not supported.");
            };
        } finally {
            inflater.end();
        }
    }

    /**
     * @return the position in the directory, or -1; names ignore the case, as in Office Open XML packages
     */
    private int find(@Nonnull String name) throws ZipException {
        for (var entry = 0; entry < directory.limit(); entry += DIRECTORY_ENTRY_LENGTH + getNameLength(entry)
                + getExtraLength(entry) + getUnsignedShort(directory, entry + 32)) {
            if (directory.getInt(entry) != DIRECTORY_ENTRY_SIGNATURE) {
                throw new ZipException("The entry list is damaged.");
            }
            if (getNameLength(entry) == name.length()) {
                var bytes = new byte[name.length()];
                directory.get(entry + DIRECTORY_ENTRY_LENGTH, bytes);
                if (new String(bytes, StandardCharsets.ISO_8859_1).equalsIgnoreCase(name)) {
                    return entry;
                }
            }
        }
        return -1;
    }

    private int getNameLength(int entry) {
        return getUnsignedShort(directory, entry + 28);
    }

    private int getExtraLength(int entry) {
        return getUnsignedShort(directory, entry + 30);
    }

    /**
     * Some programs always write numbers in the ZIP64 format, also for small files. The extra field then contains the
     * marked numbers in the order length, compressed length, offset.
     */
    private long getNumber(int entry, int field) throws ZipException {
        if (!isZip64(entry, field)) {
            return Integer.toUnsignedLong(directory.getInt(entry + field));
        }

        var extra = entry + DIRECTORY_ENTRY_LENGTH + getNameLength(entry);
        var end = extra + getExtraLength(entry);
        while (extra < end) {
            var value = extra + 4;
            if (getUnsignedShort(directory, extra) == ZIP64_EXTRA_FIELD) {
                if (field == OFFSET_FIELD) {
                    value += isZip64(entry, LENGTH_FIELD) ? Long.BYTES : 0;
                    value += isZip64(entry, COMPRESSED_LENGTH_FIELD) ? Long.BYTES : 0;
                }
                return directory.getLong(value);
            }
            extra = value + getUnsignedShort(directory, extra + 2);
        }
        throw new ZipException("The ZIP64 field is missing.");
    }

    private boolean isZip64(int entry, int field) {
        return Integer.toUnsignedLong(directory.getInt(entry + field)) == ZIP64_MARKER;
    }

    private static int getUnsignedShort(@Nonnull ByteBuffer buffer, int position) {
        return Short.toUnsignedInt(buffer.getShort(position));
    }
}
