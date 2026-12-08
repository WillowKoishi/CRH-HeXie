package willow.train.hexie.mc.neoforge1211.signage.client;

import java.util.Objects;
import net.minecraft.client.gui.GuiGraphics;
import org.jetbrains.annotations.NotNull;

/** Textured GUI sprite slice backed by {@link GuiImageCache.ImageData}. */
public class RenderablePicture {
    public static final int COLOR_DEFAULT = 0xffffff;

    private final int uOffset, vOffset, uWidth, vHeight;
    private int color;
    private float fuOffset, fvOffset, fuWidth, fvHeight;
    private int cachedImageWidth = -1, cachedImageHeight = -1;
    private float zoom = 1.0f, alpha;
    private final GuiImageCache.ImageData data;

    public RenderablePicture(@NotNull GuiImageCache.ImageData imageData, int uOffset, int vOffset,
                             int uWidth, int vHeight, int color, float alpha) {
        this.data = ensureLoaded(Objects.requireNonNull(imageData, "imageData"));
        this.uOffset = uOffset;
        this.vOffset = vOffset;
        this.uWidth = uWidth;
        this.vHeight = vHeight;
        this.color = color;
        this.alpha = alpha;
        refreshImage();
    }

    public RenderablePicture(@NotNull GuiImageCache.ImageData imageData, int uOffset, int vOffset,
                             int uWidth, int vHeight) {
        this(imageData, uOffset, vOffset, uWidth, vHeight, COLOR_DEFAULT, 1.0f);
    }

    public RenderablePicture(@NotNull GuiImageCache.ImageData imageData, int uWidth, int vHeight) {
        this(imageData, 0, 0, uWidth, vHeight, COLOR_DEFAULT, 1.0f);
    }

    public RenderablePicture(@NotNull GuiImageCache.ImageData imageData) {
        // Load before the following arguments capture the full image's dimensions.
        this(ensureLoaded(Objects.requireNonNull(imageData, "imageData")),
                0, 0, imageData.width, imageData.height, COLOR_DEFAULT, 1.0f);
    }

    private static GuiImageCache.ImageData ensureLoaded(GuiImageCache.ImageData imageData) {
        GuiImageCache.loadPendingImages();
        return imageData;
    }

    public double widthHeightRatio() {
        return data.aspectRatio();
    }

    public int width() {
        return (int) (zoom * uWidth);
    }

    public int height() {
        return (int) (zoom * vHeight);
    }

    public void zoom(float zoom) {
        this.zoom = Math.min(Math.max(zoom, 0), 5);
    }

    public void setColor(int r, int g, int b, float a) {
        this.color = packRgb(r, g, b);
        this.alpha = a;
    }

    public void refreshImage() {
        if (data.width <= 0 || data.height <= 0) {
            return;
        }
        fuOffset = ((float) uOffset) / ((float) data.width);
        fvOffset = ((float) vOffset) / ((float) data.height);
        fuWidth = ((float) uWidth) / ((float) data.width);
        fvHeight = ((float) vHeight) / ((float) data.height);
        cachedImageWidth = data.width;
        cachedImageHeight = data.height;
    }

    public void render(GuiGraphics graphics, int x, int y, int width, int height) {
        if (data.width <= 0 || data.height <= 0) {
            return;
        }
        if (cachedImageWidth != data.width || cachedImageHeight != data.height) {
            refreshImage();
        }
        graphics.setColor(
                ((color >> 16) & 0xff) / 255.0f,
                ((color >> 8) & 0xff) / 255.0f,
                (color & 0xff) / 255.0f,
                1.0f);
        try {
            graphics.blit(data.location, x, y, width, height,
                    (float) uOffset, (float) vOffset,
                    uWidth, vHeight, data.width, data.height);
        } finally {
            graphics.setColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    public void renderLazy(GuiGraphics graphics, int x, int y) {
        render(graphics, x, y, (int) (uWidth * zoom), (int) (vHeight * zoom));
    }

    private int packRgb(int r, int g, int b) {
        return 0xff000000 | ((r & 0xff) << 16) | ((g & 0xff) << 8) | (b & 0xff);
    }
}
