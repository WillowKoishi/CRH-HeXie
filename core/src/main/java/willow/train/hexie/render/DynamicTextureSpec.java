package willow.train.hexie.render;

import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * Channel B — Dynamic RGBA pixel surface uploaded to the renderer's {@code ImageSource} registry
 * (used for FreePaint panels, FreeSticker decals, dynamic LED/LCD displays, and signage atlases).
 */
public final class DynamicTextureSpec {
    public enum Format { SRGB8_ALPHA8 }
    public enum RowOrder { TOP_DOWN, BOTTOM_UP }

    private final String textureId;
    private final long revision;
    private final int width;
    private final int height;
    private final int strideBytes;
    private final RowOrder rowOrder;
    private final Format format;
    private final byte[] rgbaPixels;

    public DynamicTextureSpec(
            String textureId,
            long revision,
            int width,
            int height,
            int strideBytes,
            RowOrder rowOrder,
            Format format,
            byte[] rgbaPixels) {
        this.textureId = Objects.requireNonNull(textureId, "textureId");
        if (textureId.isBlank()) throw new IllegalArgumentException("Blank textureId");
        this.revision = revision;
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Invalid texture dimensions: " + width + "x" + height);
        }
        if (strideBytes < 4L * width) {
            throw new IllegalArgumentException("strideBytes < 4 * width: " + strideBytes);
        }
        this.rowOrder = Objects.requireNonNull(rowOrder, "rowOrder");
        this.format = Objects.requireNonNull(format, "format");
        Objects.requireNonNull(rgbaPixels, "rgbaPixels");
        long required = (height - 1L) * strideBytes + 4L * width;
        if (rgbaPixels.length < required) {
            throw new IllegalArgumentException("rgbaPixels buffer too small: " + rgbaPixels.length + " < " + required);
        }
        this.width = width;
        this.height = height;
        this.strideBytes = strideBytes;
        this.rgbaPixels = rgbaPixels.clone();
    }

    private DynamicTextureSpec(String id, DynamicTextureSpec source, byte[] immutablePixels) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Blank textureId");
        textureId = id;
        revision = source.revision;
        width = source.width;
        height = source.height;
        strideBytes = source.strideBytes;
        rowOrder = source.rowOrder;
        format = source.format;
        rgbaPixels = immutablePixels;
    }

    /** Share immutable storage until alpha normalization actually changes a pixel. */
    public DynamicTextureSpec cutoutAs(String id, int threshold) {
        if (threshold < 0 || threshold > 255) throw new IllegalArgumentException("Invalid alpha threshold");
        byte[] pixels = rgbaPixels;
        for (int y = 0; y < height; y++) {
            int row = y * strideBytes;
            for (int x = 0; x < width; x++) {
                int i = row + x * 4 + 3;
                byte alpha = (byte) ((pixels[i] & 255) < threshold ? 0 : 255);
                if (pixels[i] == alpha) continue;
                if (pixels == rgbaPixels) pixels = pixels.clone();
                pixels[i] = alpha;
            }
        }
        return new DynamicTextureSpec(id, this, pixels);
    }

    public static DynamicTextureSpec tightTopDown(String textureId, long revision, int width, int height, byte[] rgba) {
        return new DynamicTextureSpec(textureId, revision, width, height, width * 4,
                RowOrder.TOP_DOWN, Format.SRGB8_ALPHA8, rgba);
    }

    /** Apply the alpha test to the private pixel copy before publishing it. A threshold of zero forces opacity. */
    public static DynamicTextureSpec tightTopDownCutout(
            String textureId, long revision, int width, int height, byte[] rgba, int alphaThreshold) {
        if (alphaThreshold < 0 || alphaThreshold > 255) throw new IllegalArgumentException("Invalid alpha threshold");
        DynamicTextureSpec spec = tightTopDown(textureId, revision, width, height, rgba);
        byte[] pixels = spec.rgbaPixels;
        for (int i = 3, end = width * height * 4; i < end; i += 4) {
            pixels[i] = (byte) ((pixels[i] & 0xFF) < alphaThreshold ? 0 : 255);
        }
        return spec;
    }

    public String textureId() { return textureId; }
    public long revision() { return revision; }
    public int width() { return width; }
    public int height() { return height; }
    public int strideBytes() { return strideBytes; }
    public RowOrder rowOrder() { return rowOrder; }
    public Format format() { return format; }
    public byte[] rgbaPixelsCopy() { return rgbaPixels.clone(); }

    /** Returns a read-only {@link ByteBuffer} view over the immutable internal RGBA buffer without an extra array copy. */
    public ByteBuffer asReadOnlyByteBuffer() {
        return ByteBuffer.wrap(rgbaPixels).asReadOnlyBuffer();
    }
}
