package willow.train.hexie.core.paint;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Adaptive multi-algorithm lossless image compressor/decompressor for {@code .crhpanel} binary files.
 *
 * <p>For every texture, {@link #packBest(int, int, int[])} evaluates all applicable lossless codecs
 * (solid color, frequency-sorted palette bitpacking, palette + raw deflate, palette + PackBits RLE +
 * raw deflate, palette + row-XOR differential + raw deflate, planar PNG-style adaptive filter + raw
 * deflate, and canonical PNG fallback), selects the strictly smallest byte payload, and records its
 * 4-bit {@link Codec#id()} so the decoder reconstructs the exact original ARGB pixels bit-for-bit.</p>
 */
public final class PanelTexturePacker {
    private static final int MAX_DIM = 256;
    private static final int MAX_PIXELS = 65536;
    private static final int MAX_INFLATED_BYTES = 128 * 1024;

    /**
     * 4-bit codec identifiers (0..15; 7..15 reserved for future lossless algorithms).
     */
    public enum Codec {
        SOLID(0, "SOLID"),
        PAL_BITPACK(1, "PAL_BITPACK"),
        PAL_BITPACK_DEFLATE(2, "PAL_PACK_Z"),
        PAL_RLE_DEFLATE(3, "PAL_RLE_Z"),
        PAL_ROWXOR_DEFLATE(4, "PAL_XOR_Z"),
        PLANAR_FILTER_DEFLATE(5, "PLANAR_Z"),
        PNG_FALLBACK(6, "PNG");

        private final int id;
        private final String shortLabel;

        Codec(int id, String shortLabel) {
            this.id = id;
            this.shortLabel = shortLabel;
        }

        public int id() {
            return id;
        }

        public String shortLabel() {
            return shortLabel;
        }

        public static Codec byId(int id) throws IOException {
            for (Codec c : values()) {
                if (c.id == id) return c;
            }
            throw new IOException("Unsupported texture codec ID: " + id);
        }
    }

    public record PackedTexture(Codec codec, boolean opaqueOnly, int width, int height, byte[] payload) {}

    private PanelTexturePacker() {}

    /**
     * Evaluates all applicable lossless compression schemes and returns the smallest encoded form.
     */
    public static PackedTexture packBest(int width, int height, int[] argb) throws IOException {
        validateDims(width, height);
        int pixelCount = width * height;
        if (argb == null || argb.length != pixelCount) {
            throw new IllegalArgumentException("Pixel array length does not match " + width + "x" + height);
        }

        boolean opaqueOnly = true;
        Map<Integer, Integer> counts = new HashMap<>();
        for (int c : argb) {
            if ((c >>> 24) != 0xFF) opaqueOnly = false;
            counts.merge(c, 1, Integer::sum);
        }

        // Fast-path optimal: single solid color (3 bytes RGB or 4 bytes ARGB)
        if (counts.size() == 1) {
            int col = argb[0];
            byte[] solid = opaqueOnly
                    ? new byte[]{(byte) ((col >>> 16) & 0xFF), (byte) ((col >>> 8) & 0xFF), (byte) (col & 0xFF)}
                    : new byte[]{(byte) ((col >>> 24) & 0xFF), (byte) ((col >>> 16) & 0xFF),
                            (byte) ((col >>> 8) & 0xFF), (byte) (col & 0xFF)};
            return new PackedTexture(Codec.SOLID, opaqueOnly, width, height, solid);
        }

        Codec bestCodec = null;
        byte[] bestPayload = null;

        // Palette-based codecs when unique colors <= 256
        if (counts.size() <= 256) {
            List<Map.Entry<Integer, Integer>> sorted = new ArrayList<>(counts.entrySet());
            sorted.sort((a, b) -> {
                int cmp = Integer.compare(b.getValue(), a.getValue());
                return cmp != 0 ? cmp : Integer.compare(a.getKey(), b.getKey());
            });
            int palSize = sorted.size();
            int[] palette = new int[palSize];
            Map<Integer, Integer> colorToIdx = new HashMap<>(palSize * 2);
            for (int i = 0; i < palSize; i++) {
                int col = sorted.get(i).getKey();
                palette[i] = col;
                colorToIdx.put(col, i);
            }
            int[] indices = new int[pixelCount];
            for (int i = 0; i < pixelCount; i++) {
                indices[i] = colorToIdx.get(argb[i]);
            }
            int bpp = bitsPerPixel(palSize);
            byte[] palHeader = encodePaletteHeader(palette, opaqueOnly);

            // 1) PAL_BITPACK (uncompressed tight bitpack)
            byte[] packedIndices = bitPackIndices(indices, bpp);
            byte[] rawBitpack = concat(palHeader, packedIndices);
            bestCodec = Codec.PAL_BITPACK;
            bestPayload = rawBitpack;

            // 2) PAL_BITPACK_DEFLATE
            byte[] defBitpack = rawDeflate(rawBitpack);
            if (defBitpack.length < bestPayload.length) {
                bestCodec = Codec.PAL_BITPACK_DEFLATE;
                bestPayload = defBitpack;
            }

            // 3) PAL_RLE_DEFLATE (PackBits RLE over palette indices -> raw deflate)
            byte[] rlePayload = concat(palHeader, encodePackBitsRle(indices));
            byte[] defRle = rawDeflate(rlePayload);
            if (defRle.length < bestPayload.length) {
                bestCodec = Codec.PAL_RLE_DEFLATE;
                bestPayload = defRle;
            }

            // 4) PAL_ROWXOR_DEFLATE (row-to-row XOR delta on indices -> bitpack -> raw deflate)
            int[] rowXor = new int[pixelCount];
            System.arraycopy(indices, 0, rowXor, 0, width);
            for (int y = 1; y < height; y++) {
                int rowOff = y * width;
                int prevOff = (y - 1) * width;
                for (int x = 0; x < width; x++) {
                    rowXor[rowOff + x] = indices[rowOff + x] ^ indices[prevOff + x];
                }
            }
            byte[] xorPayload = concat(palHeader, bitPackIndices(rowXor, bpp));
            byte[] defXor = rawDeflate(xorPayload);
            if (defXor.length < bestPayload.length) {
                bestCodec = Codec.PAL_ROWXOR_DEFLATE;
                bestPayload = defXor;
            }
        }

        // 5) PLANAR_FILTER_DEFLATE (works for ANY color count, excels on >256-color imported photos)
        byte[] planar = encodePlanarFiltered(width, height, argb, opaqueOnly);
        byte[] defPlanar = rawDeflate(planar);
        if (bestPayload == null || defPlanar.length < bestPayload.length) {
            bestCodec = Codec.PLANAR_FILTER_DEFLATE;
            bestPayload = defPlanar;
        }

        // 6) PNG_FALLBACK (canonical PNG benchmark)
        if (width == height && PaintResolution.isAllowedSize(width, height)) {
            try {
                byte[] png = PaintImageCodec.encodeArgbToPng(width, argb);
                if (png.length < bestPayload.length) {
                    bestCodec = Codec.PNG_FALLBACK;
                    bestPayload = png;
                }
            } catch (IOException ignored) {
                // Skip PNG fallback if larger than PaintLimits or unavailable
            }
        }

        return new PackedTexture(bestCodec, opaqueOnly, width, height, bestPayload);
    }

    /**
     * Decodes a compressed texture payload back into an exact {@code int[width * height]} ARGB array.
     */
    public static int[] unpack(Codec codec, boolean opaqueOnly, int width, int height, byte[] payload) throws IOException {
        validateDims(width, height);
        if (payload == null) throw new IOException("Null texture payload");
        int pixelCount = width * height;

        return switch (codec) {
            case SOLID -> decodeSolid(opaqueOnly, pixelCount, payload);
            case PAL_BITPACK -> decodePaletteBitpack(opaqueOnly, pixelCount, payload, false, width, height);
            case PAL_BITPACK_DEFLATE -> decodePaletteBitpack(opaqueOnly, pixelCount, rawInflate(payload), false, width, height);
            case PAL_RLE_DEFLATE -> decodePaletteRle(opaqueOnly, pixelCount, rawInflate(payload));
            case PAL_ROWXOR_DEFLATE -> decodePaletteBitpack(opaqueOnly, pixelCount, rawInflate(payload), true, width, height);
            case PLANAR_FILTER_DEFLATE -> decodePlanarFiltered(width, height, opaqueOnly, rawInflate(payload));
            case PNG_FALLBACK -> decodePngFallback(width, height, payload);
        };
    }

    // ---- Codec implementations ----

    private static int[] decodeSolid(boolean opaqueOnly, int pixelCount, byte[] payload) throws IOException {
        int expected = opaqueOnly ? 3 : 4;
        if (payload.length != expected) {
            throw new IOException("Invalid SOLID payload size: " + payload.length);
        }
        int col;
        if (opaqueOnly) {
            col = 0xFF000000
                    | ((payload[0] & 0xFF) << 16)
                    | ((payload[1] & 0xFF) << 8)
                    | (payload[2] & 0xFF);
        } else {
            col = ((payload[0] & 0xFF) << 24)
                    | ((payload[1] & 0xFF) << 16)
                    | ((payload[2] & 0xFF) << 8)
                    | (payload[3] & 0xFF);
        }
        int[] out = new int[pixelCount];
        Arrays.fill(out, col);
        return out;
    }

    private static byte[] encodePaletteHeader(int[] palette, boolean opaqueOnly) {
        int stride = opaqueOnly ? 3 : 4;
        byte[] out = new byte[1 + palette.length * stride];
        out[0] = (byte) ((palette.length - 1) & 0xFF);
        int pos = 1;
        for (int col : palette) {
            if (!opaqueOnly) {
                out[pos++] = (byte) ((col >>> 24) & 0xFF);
            }
            out[pos++] = (byte) ((col >>> 16) & 0xFF);
            out[pos++] = (byte) ((col >>> 8) & 0xFF);
            out[pos++] = (byte) (col & 0xFF);
        }
        return out;
    }

    private record PaletteRead(int[] palette, int nextOffset) {}

    private static PaletteRead readPaletteHeader(byte[] data, boolean opaqueOnly) throws IOException {
        if (data.length < 1) throw new IOException("Truncated palette header");
        int count = (data[0] & 0xFF) + 1;
        int stride = opaqueOnly ? 3 : 4;
        int end = 1 + count * stride;
        if (data.length < end) throw new IOException("Truncated palette entries");
        int[] palette = new int[count];
        int pos = 1;
        for (int i = 0; i < count; i++) {
            int a = opaqueOnly ? 0xFF : (data[pos++] & 0xFF);
            int r = data[pos++] & 0xFF;
            int g = data[pos++] & 0xFF;
            int b = data[pos++] & 0xFF;
            palette[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        return new PaletteRead(palette, end);
    }

    private static int bitsPerPixel(int palSize) {
        if (palSize <= 2) return 1;
        if (palSize <= 4) return 2;
        if (palSize <= 16) return 4;
        return 8;
    }

    private static byte[] bitPackIndices(int[] indices, int bpp) {
        if (bpp == 8) {
            byte[] out = new byte[indices.length];
            for (int i = 0; i < indices.length; i++) out[i] = (byte) (indices[i] & 0xFF);
            return out;
        }
        int perByte = 8 / bpp;
        int mask = (1 << bpp) - 1;
        int byteLen = (indices.length + perByte - 1) / perByte;
        byte[] out = new byte[byteLen];
        for (int i = 0; i < indices.length; i++) {
            int byteIdx = i / perByte;
            int shift = (perByte - 1 - (i % perByte)) * bpp;
            out[byteIdx] |= (byte) ((indices[i] & mask) << shift);
        }
        return out;
    }

    private static int[] bitUnpackIndices(byte[] data, int offset, int pixelCount, int bpp) throws IOException {
        int[] out = new int[pixelCount];
        if (bpp == 8) {
            if (data.length - offset < pixelCount) throw new IOException("Truncated 8bpp indices");
            for (int i = 0; i < pixelCount; i++) out[i] = data[offset + i] & 0xFF;
            return out;
        }
        int perByte = 8 / bpp;
        int mask = (1 << bpp) - 1;
        int needed = (pixelCount + perByte - 1) / perByte;
        if (data.length - offset < needed) throw new IOException("Truncated bitpacked indices");
        for (int i = 0; i < pixelCount; i++) {
            int b = data[offset + (i / perByte)] & 0xFF;
            int shift = (perByte - 1 - (i % perByte)) * bpp;
            out[i] = (b >>> shift) & mask;
        }
        return out;
    }

    private static int[] decodePaletteBitpack(boolean opaqueOnly, int pixelCount, byte[] data,
                                              boolean rowXor, int width, int height) throws IOException {
        PaletteRead pr = readPaletteHeader(data, opaqueOnly);
        int[] pal = pr.palette();
        int bpp = bitsPerPixel(pal.length);
        int[] idx = bitUnpackIndices(data, pr.nextOffset(), pixelCount, bpp);
        if (rowXor) {
            for (int y = 1; y < height; y++) {
                int rowOff = y * width;
                int prevOff = (y - 1) * width;
                for (int x = 0; x < width; x++) {
                    idx[rowOff + x] ^= idx[prevOff + x];
                }
            }
        }
        int[] out = new int[pixelCount];
        for (int i = 0; i < pixelCount; i++) {
            int p = idx[i];
            if (p < 0 || p >= pal.length) throw new IOException("Palette index out of range: " + p);
            out[i] = pal[p];
        }
        return out;
    }

    /**
     * PackBits-style byte RLE:
     * - control byte {@code 0..127}: {@code ctrl + 1} literal bytes follow (1..128)
     * - control byte {@code 128..255}: repeat next single byte {@code (ctrl - 128) + 2} times (2..129)
     */
    private static byte[] encodePackBitsRle(int[] indices) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(indices.length);
        int n = indices.length;
        int i = 0;
        byte[] litBuf = new byte[128];
        int litLen = 0;

        while (i < n) {
            int val = indices[i] & 0xFF;
            int run = 1;
            while (i + run < n && run < 129 && (indices[i + run] & 0xFF) == val) {
                run++;
            }
            if (run >= 3 || (run == 2 && litLen == 0)) {
                if (litLen > 0) {
                    out.write(litLen - 1);
                    out.write(litBuf, 0, litLen);
                    litLen = 0;
                }
                out.write(128 + (run - 2));
                out.write(val);
                i += run;
            } else {
                litBuf[litLen++] = (byte) val;
                i++;
                if (litLen == 128) {
                    out.write(127);
                    out.write(litBuf, 0, 128);
                    litLen = 0;
                }
            }
        }
        if (litLen > 0) {
            out.write(litLen - 1);
            out.write(litBuf, 0, litLen);
        }
        return out.toByteArray();
    }

    private static int[] decodePaletteRle(boolean opaqueOnly, int pixelCount, byte[] data) throws IOException {
        PaletteRead pr = readPaletteHeader(data, opaqueOnly);
        int[] pal = pr.palette();
        int[] out = new int[pixelCount];
        int pos = pr.nextOffset();
        int written = 0;

        while (written < pixelCount) {
            if (pos >= data.length) throw new IOException("Truncated RLE stream");
            int ctrl = data[pos++] & 0xFF;
            if (ctrl < 128) {
                int len = ctrl + 1;
                if (pos + len > data.length || written + len > pixelCount) {
                    throw new IOException("RLE literal run out of bounds");
                }
                for (int k = 0; k < len; k++) {
                    int idx = data[pos++] & 0xFF;
                    if (idx >= pal.length) throw new IOException("RLE palette index out of range");
                    out[written++] = pal[idx];
                }
            } else {
                int len = (ctrl - 128) + 2;
                if (pos >= data.length || written + len > pixelCount) {
                    throw new IOException("RLE repeat run out of bounds");
                }
                int idx = data[pos++] & 0xFF;
                if (idx >= pal.length) throw new IOException("RLE palette index out of range");
                int col = pal[idx];
                Arrays.fill(out, written, written + len, col);
                written += len;
            }
        }
        return out;
    }

    /**
     * Planar channel separation (R, G, B, [A]) with per-row adaptive PNG predictors (None/Sub/Up/Avg/Paeth).
     */
    private static byte[] encodePlanarFiltered(int width, int height, int[] argb, boolean opaqueOnly) {
        int channels = opaqueOnly ? 3 : 4;
        int[] shifts = opaqueOnly ? new int[]{16, 8, 0} : new int[]{16, 8, 0, 24};
        byte[] out = new byte[channels * height * (width + 1)];
        int outPos = 0;

        byte[] prevRow = new byte[width];
        byte[] curRow = new byte[width];
        byte[] cand = new byte[width];
        byte[] bestRow = new byte[width];

        for (int ch = 0; ch < channels; ch++) {
            int shift = shifts[ch];
            Arrays.fill(prevRow, (byte) 0);
            for (int y = 0; y < height; y++) {
                int rowOff = y * width;
                for (int x = 0; x < width; x++) {
                    curRow[x] = (byte) ((argb[rowOff + x] >>> shift) & 0xFF);
                }

                int bestFilter = 0;
                int bestScore = Integer.MAX_VALUE;
                for (int f = 0; f < 5; f++) {
                    int score = 0;
                    for (int x = 0; x < width; x++) {
                        int raw = curRow[x] & 0xFF;
                        int a = x > 0 ? (curRow[x - 1] & 0xFF) : 0;
                        int b = prevRow[x] & 0xFF;
                        int c = x > 0 ? (prevRow[x - 1] & 0xFF) : 0;
                        int pred = predict(f, a, b, c);
                        byte res = (byte) ((raw - pred) & 0xFF);
                        cand[x] = res;
                        score += Math.abs(res);
                    }
                    if (score < bestScore) {
                        bestScore = score;
                        bestFilter = f;
                        System.arraycopy(cand, 0, bestRow, 0, width);
                    }
                }
                out[outPos++] = (byte) bestFilter;
                System.arraycopy(bestRow, 0, out, outPos, width);
                outPos += width;
                System.arraycopy(curRow, 0, prevRow, 0, width);
            }
        }
        return out;
    }

    private static int[] decodePlanarFiltered(int width, int height, boolean opaqueOnly, byte[] data) throws IOException {
        int channels = opaqueOnly ? 3 : 4;
        int expected = channels * height * (width + 1);
        if (data.length != expected) {
            throw new IOException("Invalid planar filtered length: " + data.length + " != " + expected);
        }
        int[] out = new int[width * height];
        if (opaqueOnly) {
            Arrays.fill(out, 0xFF000000);
        }
        int[] shifts = opaqueOnly ? new int[]{16, 8, 0} : new int[]{16, 8, 0, 24};
        int pos = 0;
        byte[] prevRow = new byte[width];
        byte[] curRow = new byte[width];

        for (int ch = 0; ch < channels; ch++) {
            int shift = shifts[ch];
            Arrays.fill(prevRow, (byte) 0);
            for (int y = 0; y < height; y++) {
                int f = data[pos++] & 0xFF;
                if (f > 4) throw new IOException("Invalid planar row filter: " + f);
                int rowOff = y * width;
                for (int x = 0; x < width; x++) {
                    int res = data[pos++] & 0xFF;
                    int a = x > 0 ? (curRow[x - 1] & 0xFF) : 0;
                    int b = prevRow[x] & 0xFF;
                    int c = x > 0 ? (prevRow[x - 1] & 0xFF) : 0;
                    int val = (res + predict(f, a, b, c)) & 0xFF;
                    curRow[x] = (byte) val;
                    out[rowOff + x] |= (val << shift);
                }
                System.arraycopy(curRow, 0, prevRow, 0, width);
            }
        }
        return out;
    }

    private static int predict(int filter, int a, int b, int c) {
        return switch (filter) {
            case 0 -> 0;
            case 1 -> a;
            case 2 -> b;
            case 3 -> (a + b) >>> 1;
            case 4 -> paeth(a, b, c);
            default -> 0;
        };
    }

    private static int paeth(int a, int b, int c) {
        int p = a + b - c;
        int pa = Math.abs(p - a);
        int pb = Math.abs(p - b);
        int pc = Math.abs(p - c);
        if (pa <= pb && pa <= pc) return a;
        return pb <= pc ? b : c;
    }

    private static int[] decodePngFallback(int width, int height, byte[] payload) throws IOException {
        var decoded = PaintImageCodec.decodeAndValidate(payload);
        if (decoded == null || decoded.width() != width || decoded.height() != height) {
            throw new IOException("Invalid PNG fallback payload");
        }
        return decoded.argbPixels();
    }

    // ---- Raw Deflate / Inflate (nowrap=true saves 6 bytes of zlib wrapper; file CRC32 handles integrity) ----

    private static byte[] rawDeflate(byte[] input) {
        Deflater def = new Deflater(Deflater.BEST_COMPRESSION, true);
        try {
            def.setInput(input);
            def.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, input.length / 2));
            byte[] buf = new byte[1024];
            while (!def.finished()) {
                int n = def.deflate(buf);
                if (n <= 0) break;
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            def.end();
        }
    }

    private static byte[] rawInflate(byte[] input) throws IOException {
        Inflater inf = new Inflater(true);
        try {
            inf.setInput(input);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(4096, Math.max(128, input.length * 4)));
            byte[] buf = new byte[1024];
            int total = 0;
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) break;
                } else {
                    total += n;
                    if (total > MAX_INFLATED_BYTES) {
                        throw new IOException("Deflate output exceeded safety limit (" + MAX_INFLATED_BYTES + " B)");
                    }
                    out.write(buf, 0, n);
                }
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new IOException("Corrupt deflate stream", e);
        } finally {
            inf.end();
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static void validateDims(int width, int height) throws IOException {
        if (width <= 0 || height <= 0 || width > MAX_DIM || height > MAX_DIM || (long) width * height > MAX_PIXELS) {
            throw new IOException("Unsupported texture dimensions: " + width + "x" + height);
        }
    }
}
