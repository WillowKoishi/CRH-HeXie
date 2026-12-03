package willow.train.hexie.core.paint;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/**
 * Pure-JVM RGBA PNG codec and strict validator for Free Paint textures (16x16 or 32x32, <= 16 KiB).
 * Works identically on dedicated servers (headless) and clients without requiring OpenGL/NativeImage.
 */
public final class PaintImageCodec {
    public record DecodedPaint(int width, int height, int[] argbPixels, byte[] canonicalPngBytes, String sha256) {}

    private PaintImageCodec() {}

    /**
     * Validates raw PNG bytes from client upload or disk cache:
     * - Size <= {@link PaintLimits#MAX_PNG_BYTES}
     * - Decodable image with exact dimensions 16x16 or 32x32
     * Returns decoded ARGB pixels and verified SHA-256 of the raw PNG bytes, or null if invalid.
     */
    public static DecodedPaint decodeAndValidate(byte[] pngBytes) {
        if (pngBytes == null || pngBytes.length == 0 || pngBytes.length > PaintLimits.MAX_PNG_BYTES) {
            return null;
        }
        // Quick PNG magic header check
        if (pngBytes.length < 24
                || (pngBytes[0] & 0xFF) != 0x89
                || pngBytes[1] != 0x50
                || pngBytes[2] != 0x4E
                || pngBytes[3] != 0x47) {
            return null;
        }
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(pngBytes));
            if (img == null) return null;
            int w = img.getWidth();
            int h = img.getHeight();
            if (!PaintResolution.isAllowedSize(w, h)) return null;
            int[] argb = new int[w * h];
            img.getRGB(0, 0, w, h, argb, 0, w);
            String hash = PaintLimits.sha256Hex(pngBytes);
            return new DecodedPaint(w, h, argb, pngBytes, hash);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Encodes an ARGB pixel array (length = size * size) into a canonical RGBA PNG byte array.
     */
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

    /**
     * Computes an average opaque border color (0xRRGGBB) from an ARGB pixel canvas to auto-tint panel edges cleanly.
     */
    public static int sampleEdgeColorRgb(int size, int[] argbPixels) {
        if (argbPixels == null || size <= 0 || argbPixels.length < size * size) {
            return FreePaintConfig.DEFAULT_EDGE_COLOR;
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
                int a = (c >>> 24) & 0xFF;
                if (a >= 128) {
                    sr += (c >>> 16) & 0xFF;
                    sg += (c >>> 8) & 0xFF;
                    sb += c & 0xFF;
                    count++;
                }
            }
        }
        if (count == 0) return FreePaintConfig.DEFAULT_EDGE_COLOR;
        int r = (int) (sr / count);
        int g = (int) (sg / count);
        int b = (int) (sb / count);
        return (r << 16) | (g << 8) | b;
    }

    /**
     * Generates a procedural 25G carriage interior wall default canvas (warm cream wall + lower dado rail)
     * as a clean fallback when the 25G resource texture cannot be sampled directly.
     */
    public static int[] generateDefault25GBackPixels(int size) {
        int[] px = new int[size * size];
        int upper = 0xFFE8E4D8;
        int stripe = 0xFFC8C2B0;
        int lower = 0xFFDAD5C5;
        int trim = 0xFFB0AA98;
        int dadoRow = (size * 10) / 16;
        for (int y = 0; y < size; y++) {
            int color;
            if (y == 0 || y == size - 1) color = trim;
            else if (y == dadoRow) color = stripe;
            else if (y < dadoRow) color = upper;
            else color = lower;
            for (int x = 0; x < size; x++) {
                px[y * size + x] = color;
            }
        }
        return px;
    }

    /**
     * Generates a default 25G green exterior livery canvas for a brand-new Free Paint panel.
     */
    public static int[] generateDefault25GFrontPixels(int size) {
        int[] px = new int[size * size];
        int green = 0xFF1E5631;
        int yellow = 0xFFE6C229;
        int darkGreen = 0xFF164024;
        int stripeStart = (size * 11) / 16;
        int stripeEnd = (size * 13) / 16;
        for (int y = 0; y < size; y++) {
            int color;
            if (y >= stripeStart && y < stripeEnd) color = yellow;
            else if (y == size - 1 || y == 0) color = darkGreen;
            else color = green;
            for (int x = 0; x < size; x++) {
                px[y * size + x] = color;
            }
        }
        return px;
    }
}
