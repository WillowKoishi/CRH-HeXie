package willow.train.hexie.custom.asset;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Check the first image before allocating pixels, including when the file has already been cached. */
public record ImageLimits(int maxDimension, long maxPixels) {
    public static final int WORKBENCH_DIMENSION = 8192;
    public static final ImageLimits WORKBENCH =
            new ImageLimits(WORKBENCH_DIMENSION, (long) WORKBENCH_DIMENSION * WORKBENCH_DIMENSION);

    public BufferedImage decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return null;
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                if (!allows(reader.getWidth(0), reader.getHeight(0))) return null;
                BufferedImage image = reader.read(0);
                return image != null && allows(image.getWidth(), image.getHeight()) ? image : null;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException invalid) {
            return null;
        }
    }

    private boolean allows(int width, int height) {
        return width > 0 && height > 0 && width <= maxDimension && height <= maxDimension
                && (long) width * height <= maxPixels;
    }
}
