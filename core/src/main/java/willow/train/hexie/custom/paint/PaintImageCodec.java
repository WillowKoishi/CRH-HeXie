package willow.train.hexie.custom.paint;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;

/**
 * Pure-JVM RGBA PNG codec and strict validator for Free Paint textures (16x16 or 32x32, &lt;= 16 KiB).
 * Migrated verbatim from legacy {@code PaintImageCodec}.
 */
public final class PaintImageCodec {
    public record DecodedPaint(int width, int height, int[] argbPixels, byte[] canonicalPngBytes, String sha256) {}

    private PaintImageCodec() {}

    public static DecodedPaint decodeAndValidate(byte[] pngBytes) {
        if (pngBytes == null || pngBytes.length == 0 || pngBytes.length > PaintLimits.MAX_PNG_BYTES) {
            return null;
        }
        if (pngBytes.length < 24 || (pngBytes[0] & 0xFF) != 0x89 || pngBytes[1] != 0x50
                || pngBytes[2] != 0x4E || pngBytes[3] != 0x47) {
            return null;
        }
        // A small compressed sticker or workbench PNG can still have a large pixel buffer.
        // Check the dimensions in the PNG IHDR before asking ImageIO to allocate it.
        ByteBuffer header = ByteBuffer.wrap(pngBytes);
        if (!PaintResolution.isAllowedSize(header.getInt(16), header.getInt(20))) return null;
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(pngBytes));
            if (img == null) return null;
            int w = img.getWidth();
            int h = img.getHeight();
            if (!PaintResolution.isAllowedSize(w, h)) return null;
            int[] argb = new int[w * h];
            img.getRGB(0, 0, w, h, argb, 0, w);
            return new DecodedPaint(w, h, argb, pngBytes, PaintLimits.sha256Hex(pngBytes));
        } catch (Throwable t) {
            return null;
        }
    }

    public static byte[] encodeArgbToPng(int size, int[] argbPixels) throws IOException {
        if (!PaintResolution.isAllowedSize(size, size)) {
            throw new IllegalArgumentException("Unsupported paint size: " + size);
        }
        if (argbPixels == null || argbPixels.length != size * size) {
            throw new IllegalArgumentException("Pixel array length mismatch");
        }
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        img.setRGB(0, 0, size, size, argbPixels, 0, size);
        ByteArrayOutputStream out = new ByteArrayOutputStream(2048);
        ImageIO.write(img, "PNG", out);
        byte[] bytes = out.toByteArray();
        if (bytes.length > PaintLimits.MAX_PNG_BYTES) {
            throw new IOException("Encoded PNG exceeds max size (" + bytes.length + " > " + PaintLimits.MAX_PNG_BYTES + ")");
        }
        return bytes;
    }

    public static int sampleEdgeColorRgb(int size, int[] argbPixels) {
        if (argbPixels == null || size <= 0 || argbPixels.length < size * size) {
            return PaintLimits.DEFAULT_EDGE_COLOR;
        }
        long sr = 0, sg = 0, sb = 0, count = 0;
        for (int i = 0; i < size; i++) {
            int[] borders = {
                    argbPixels[i],
                    argbPixels[(size - 1) * size + i],
                    argbPixels[i * size],
                    argbPixels[i * size + (size - 1)]
            };
            for (int c : borders) {
                if (((c >>> 24) & 0xFF) >= 128) {
                    sr += (c >>> 16) & 0xFF;
                    sg += (c >>> 8) & 0xFF;
                    sb += c & 0xFF;
                    count++;
                }
            }
        }
        if (count == 0) return PaintLimits.DEFAULT_EDGE_COLOR;
        return ((int) (sr / count) << 16) | ((int) (sg / count) << 8) | (int) (sb / count);
    }

    public static int[] generateDefault25GBackPixels(int size) {
        int[] px = new int[size * size];
        int upper = 0xFFE8E4D8, stripe = 0xFFC8C2B0, lower = 0xFFDAD5C5, trim = 0xFFB0AA98;
        int dadoRow = (size * 10) / 16;
        for (int y = 0; y < size; y++) {
            int color = (y == 0 || y == size - 1) ? trim : (y == dadoRow ? stripe : (y < dadoRow ? upper : lower));
            for (int x = 0; x < size; x++) px[y * size + x] = color;
        }
        return px;
    }

    public static int[] generateDefault25GFrontPixels(int size) {
        int[] px = new int[size * size];
        int green = 0xFF1E5631, yellow = 0xFFE6C229, darkGreen = 0xFF164024;
        int stripeStart = (size * 11) / 16, stripeEnd = (size * 13) / 16;
        for (int y = 0; y < size; y++) {
            int color = (y >= stripeStart && y < stripeEnd) ? yellow : ((y == 0 || y == size - 1) ? darkGreen : green);
            for (int x = 0; x < size; x++) px[y * size + x] = color;
        }
        return px;
    }
}
