package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import jakarta.annotation.Nonnull;

import java.awt.geom.AffineTransform;
import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static javax.imageio.plugins.tiff.BaselineTIFFTagSet.TAG_ORIENTATION;
import static javax.imageio.plugins.tiff.TIFFTag.TIFF_SHORT;

/** Applies the original display orientation before ImageIO discards the metadata. */
final class AiImageOrientation {
    private static final int JPEG_APP1 = 0xe1;
    private static final int EXIF = 0x45786966; // Exif
    private static final int PNG_EXIF = 0x65584966; // eXIf
    private static final int PNG_END = 0x49454e44; // IEND
    private static final int TIFF_ENTRY_BYTES = 12;

    private AiImageOrientation() {
    }

    @Nonnull
    static BufferedImage apply(@Nonnull BufferedImage image, @Nonnull byte[] original, @Nonnull String format) {
        var bytes = ByteBuffer.wrap(original);
        int orientation = "jpeg".equals(format) ? jpegOrientation(bytes) : pngOrientation(bytes);
        int w = image.getWidth();
        int h = image.getHeight();
        // EXIF orientations 5–8 exchange the axes. Use exact quarter turns to preserve the pixel grid.
        var transform = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
            default -> null;
        };
        if (transform == null) return image;
        return new AffineTransformOp(transform, AffineTransformOp.TYPE_NEAREST_NEIGHBOR).filter(image, null);
    }

    private static int jpegOrientation(@Nonnull ByteBuffer bytes) {
        bytes.position(2); // ImageIO already decoded the JPEG and verified its signature.
        while (bytes.remaining() >= 4 && bytes.get() == (byte) 0xff) {
            int marker = Byte.toUnsignedInt(bytes.get());
            while (marker == 0xff && bytes.hasRemaining()) marker = Byte.toUnsignedInt(bytes.get());
            if (marker == 0xda || marker == 0xd9 || bytes.remaining() < 2) break; // Start of scan or end of image.
            int size = Short.toUnsignedInt(bytes.getShort()) - 2;
            if (size < 0 || size > bytes.remaining()) break;
            int start = bytes.position();
            // APP1 may also contain XMP. Only the Exif header precedes a TIFF directory.
            if (marker == JPEG_APP1 && size >= 6 && bytes.getInt(start) == EXIF && bytes.getShort(start + 4) == 0) {
                return tiffOrientation(bytes.slice(start + 6, size - 6));
            }
            bytes.position(start + size);
        }
        return 1;
    }

    private static int pngOrientation(@Nonnull ByteBuffer bytes) {
        bytes.position(8); // PNG signature
        while (bytes.remaining() >= 12) {
            int size = bytes.getInt();
            int type = bytes.getInt();
            if (size < 0 || size > bytes.remaining() - 4 || type == PNG_END) break;
            if (type == PNG_EXIF) return tiffOrientation(bytes.slice(bytes.position(), size));
            bytes.position(bytes.position() + size + 4); // Skip data and CRC.
        }
        return 1;
    }

    // Read only the single inline SHORT in the primary directory. Never follow pointers to thumbnails or GPS data.
    private static int tiffOrientation(@Nonnull ByteBuffer tiff) {
        if (tiff.remaining() < 8) return 1;
        int order = tiff.getShort();
        if (order == 0x4949) tiff.order(ByteOrder.LITTLE_ENDIAN);
        else if (order != 0x4d4d) return 1;
        if (tiff.getShort() != 42) return 1;
        int offset = tiff.getInt();
        if (offset < 8 || offset > tiff.limit() - 2) return 1;
        int entries = Short.toUnsignedInt(tiff.getShort(offset));
        offset += 2;
        if (entries > (tiff.limit() - offset) / TIFF_ENTRY_BYTES) return 1;
        for (int i = 0; i < entries; i++, offset += TIFF_ENTRY_BYTES) {
            if (tiff.getShort(offset) == TAG_ORIENTATION && tiff.getShort(offset + 2) == TIFF_SHORT && tiff.getInt(offset + 4) == 1) {
                return tiff.getShort(offset + 8);
            }
        }
        return 1;
    }
}
