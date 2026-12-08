package willow.train.hexie.custom.paint;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;

/**
 * Verbatim pure-Java port of {@code PanelTexturePacker}: evaluates all 7 adaptive lossless codecs
 * (SOLID, PAL_BITPACK, PAL_BITPACK_DEFLATE, PAL_RLE_DEFLATE, PAL_ROWXOR_DEFLATE, PLANAR_FILTER_DEFLATE, PNG_FALLBACK)
 * and selects the strictly smallest byte representation.
 */
public final class PanelTexturePacker {
    private static final Logger LOG = Logger.getLogger(PanelTexturePacker.class.getName());
    private static final int MAX_DIM = 256;
    private static final int MAX_PIXELS = 65536;
    private static final int MAX_INFLATED_BYTES = 128 * 1024;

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

        public int id() { return id; }
        public String shortLabel() { return shortLabel; }

        public static Codec byId(int id) throws IOException {
            for (Codec c : values()) {
                if (c.id == id) return c;
            }
            throw new IOException("Unsupported texture codec ID: " + id);
        }
    }

    public record PackedTexture(Codec codec, boolean opaqueOnly, int width, int height, byte[] payload) {}

    private PanelTexturePacker() {}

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
            for (int i = 0; i < pixelCount; i++) indices[i] = colorToIdx.get(argb[i]);
            int bpp = bitsPerPixel(palSize);
            byte[] palHeader = encodePaletteHeader(palette, opaqueOnly);

            byte[] rawBitpack = concat(palHeader, bitPackIndices(indices, bpp));
            bestCodec = Codec.PAL_BITPACK;
            bestPayload = rawBitpack;

            byte[] defBitpack = rawDeflate(rawBitpack);
            if (defBitpack.length < bestPayload.length) {
                bestCodec = Codec.PAL_BITPACK_DEFLATE;
                bestPayload = defBitpack;
            }

            byte[] defRle = rawDeflate(concat(palHeader, encodePackBitsRle(indices)));
            if (defRle.length < bestPayload.length) {
                bestCodec = Codec.PAL_RLE_DEFLATE;
                bestPayload = defRle;
            }

            int[] rowXor = new int[pixelCount];
            System.arraycopy(indices, 0, rowXor, 0, width);
            for (int y = 1; y < height; y++) {
                int rowOff = y * width, prevOff = (y - 1) * width;
                for (int x = 0; x < width; x++) rowXor[rowOff + x] = indices[rowOff + x] ^ indices[prevOff + x];
            }
            byte[] defXor = rawDeflate(concat(palHeader, bitPackIndices(rowXor, bpp)));
            if (defXor.length < bestPayload.length) {
                bestCodec = Codec.PAL_ROWXOR_DEFLATE;
                bestPayload = defXor;
            }
        }

        byte[] defPlanar = rawDeflate(encodePlanarFiltered(width, height, argb, opaqueOnly));
        if (bestPayload == null || defPlanar.length < bestPayload.length) {
            bestCodec = Codec.PLANAR_FILTER_DEFLATE;
            bestPayload = defPlanar;
        }

        if (width == height && PaintResolution.isAllowedSize(width, height)) {
            try {
                byte[] png = PaintImageCodec.encodeArgbToPng(width, argb);
                if (png.length < bestPayload.length) {
                    bestCodec = Codec.PNG_FALLBACK;
                    bestPayload = png;
                }
            } catch (IOException ex) {
                LOG.log(Level.FINE, "PNG fallback encoding failed during texture packing; retaining best lossless codec", ex);
            }
        }
        return new PackedTexture(bestCodec, opaqueOnly, width, height, bestPayload);
    }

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

    private static int[] decodeSolid(boolean opaqueOnly, int pixelCount, byte[] payload) throws IOException {
        int expected = opaqueOnly ? 3 : 4;
        if (payload.length != expected) throw new IOException("Invalid SOLID payload size: " + payload.length);
        int col = opaqueOnly
                ? (0xFF000000 | ((payload[0] & 0xFF) << 16) | ((payload[1] & 0xFF) << 8) | (payload[2] & 0xFF))
                : (((payload[0] & 0xFF) << 24) | ((payload[1] & 0xFF) << 16) | ((payload[2] & 0xFF) << 8) | (payload[3] & 0xFF));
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
            if (!opaqueOnly) out[pos++] = (byte) ((col >>> 24) & 0xFF);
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
            int r = data[pos++] & 0xFF, g = data[pos++] & 0xFF, b = data[pos++] & 0xFF;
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
        int perByte = 8 / bpp, mask = (1 << bpp) - 1;
        byte[] out = new byte[(indices.length + perByte - 1) / perByte];
        for (int i = 0; i < indices.length; i++) {
            out[i / perByte] |= (byte) ((indices[i] & mask) << ((perByte - 1 - (i % perByte)) * bpp));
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
        int perByte = 8 / bpp, mask = (1 << bpp) - 1;
        int needed = (pixelCount + perByte - 1) / perByte;
        if (data.length - offset < needed) throw new IOException("Truncated bitpacked indices");
        for (int i = 0; i < pixelCount; i++) {
            int b = data[offset + (i / perByte)] & 0xFF;
            out[i] = (b >>> ((perByte - 1 - (i % perByte)) * bpp)) & mask;
        }
        return out;
    }

    private static int[] decodePaletteBitpack(boolean opaqueOnly, int pixelCount, byte[] data,
                                              boolean rowXor, int width, int height) throws IOException {
        PaletteRead pr = readPaletteHeader(data, opaqueOnly);
        int[] pal = pr.palette();
        int[] idx = bitUnpackIndices(data, pr.nextOffset(), pixelCount, bitsPerPixel(pal.length));
        if (rowXor) {
            for (int y = 1; y < height; y++) {
                int rowOff = y * width, prevOff = (y - 1) * width;
                for (int x = 0; x < width; x++) idx[rowOff + x] ^= idx[prevOff + x];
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

    private static byte[] encodePackBitsRle(int[] indices) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(indices.length);
        int n = indices.length, i = 0, litLen = 0;
        byte[] litBuf = new byte[128];
        while (i < n) {
            int val = indices[i] & 0xFF, run = 1;
            while (i + run < n && run < 129 && (indices[i + run] & 0xFF) == val) run++;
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
        int pos = pr.nextOffset(), written = 0;
        while (written < pixelCount) {
            if (pos >= data.length) throw new IOException("Truncated RLE stream");
            int ctrl = data[pos++] & 0xFF;
            if (ctrl < 128) {
                int len = ctrl + 1;
                if (pos + len > data.length || written + len > pixelCount) throw new IOException("RLE literal run out of bounds");
                for (int k = 0; k < len; k++) {
                    int idx = data[pos++] & 0xFF;
                    if (idx >= pal.length) throw new IOException("RLE palette index out of range");
                    out[written++] = pal[idx];
                }
            } else {
                int len = (ctrl - 128) + 2;
                if (pos >= data.length || written + len > pixelCount) throw new IOException("RLE repeat run out of bounds");
                int idx = data[pos++] & 0xFF;
                if (idx >= pal.length) throw new IOException("RLE palette index out of range");
                Arrays.fill(out, written, written + len, pal[idx]);
                written += len;
            }
        }
        return out;
    }

    private static byte[] encodePlanarFiltered(int width, int height, int[] argb, boolean opaqueOnly) {
        int channels = opaqueOnly ? 3 : 4;
        int[] shifts = opaqueOnly ? new int[]{16, 8, 0} : new int[]{16, 8, 0, 24};
        byte[] out = new byte[channels * height * (width + 1)];
        int outPos = 0;
        byte[] prevRow = new byte[width], curRow = new byte[width], cand = new byte[width], bestRow = new byte[width];
        for (int ch = 0; ch < channels; ch++) {
            int shift = shifts[ch];
            Arrays.fill(prevRow, (byte) 0);
            for (int y = 0; y < height; y++) {
                int rowOff = y * width;
                for (int x = 0; x < width; x++) curRow[x] = (byte) ((argb[rowOff + x] >>> shift) & 0xFF);
                int bestFilter = 0, bestScore = Integer.MAX_VALUE;
                for (int f = 0; f < 5; f++) {
                    int score = 0;
                    for (int x = 0; x < width; x++) {
                        int raw = curRow[x] & 0xFF;
                        int a = x > 0 ? (curRow[x - 1] & 0xFF) : 0;
                        int b = prevRow[x] & 0xFF;
                        int c = x > 0 ? (prevRow[x - 1] & 0xFF) : 0;
                        byte res = (byte) ((raw - predict(f, a, b, c)) & 0xFF);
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
        if (data.length != expected) throw new IOException("Invalid planar filtered length: " + data.length);
        int[] out = new int[width * height];
        if (opaqueOnly) Arrays.fill(out, 0xFF000000);
        int[] shifts = opaqueOnly ? new int[]{16, 8, 0} : new int[]{16, 8, 0, 24};
        int pos = 0;
        byte[] prevRow = new byte[width], curRow = new byte[width];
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
        int pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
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
                    if (total > MAX_INFLATED_BYTES) throw new IOException("Deflate output exceeded safety limit");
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
