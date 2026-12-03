package willow.train.hexie.core.paint;

/** Supported pixel canvas resolutions for Free Paint panels. */
public enum PaintResolution {
    RES_16(16),
    RES_32(32);

    private final int size;

    PaintResolution(int size) {
        this.size = size;
    }

    public int size() {
        return size;
    }

    public static PaintResolution fromSize(int size) {
        return size >= 32 ? RES_32 : RES_16;
    }

    public static boolean isAllowedSize(int width, int height) {
        return (width == 16 && height == 16) || (width == 32 && height == 32);
    }
}
