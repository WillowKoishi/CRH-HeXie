package willow.train.hexie.core.sticker;

import java.io.ByteArrayInputStream;
import javax.imageio.ImageIO;

/** Checks PNG dimensions before decoding; usable on a headless dedicated server. */
public final class StickerImageValidation {
    private StickerImageValidation() {}
    public static boolean isValid(byte[] bytes) {
        if (bytes == null || bytes.length < 24 || (bytes[0] & 255) != 137
                || bytes[1] != 80 || bytes[2] != 78 || bytes[3] != 71) return false;
        try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) return false;
            var reader = readers.next();
            try {
                reader.setInput(stream);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 8192 || height > 8192
                        || (long) width * height > 16777216L) return false;
                return reader.read(0) != null;
            } finally { reader.dispose(); }
        } catch (java.io.IOException | RuntimeException e) { return false; }
    }
}
