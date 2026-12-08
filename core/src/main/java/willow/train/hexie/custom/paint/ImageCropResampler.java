package willow.train.hexie.custom.paint;

import java.util.Arrays;

/**
 * Pure-Java stateful 3x3 (9-tile) alignment crop session and nearest-neighbor ARGB resampler
 * for Free Paint image import ({@code ImageImportCropOverlay}) and carriage texture extraction
 * ({@code CarriageTexturePickerPopup}).
 *
 * <p>Preserves the exact {@code 240x186} stage layout, scale clamps ({@code 0.01..8.0}),
 * center-preserving zoom, checkerboard compositing, outer-8-tile dimming factors
 * ({@code 115/255, 120/255, 132/255}), and center-tile nearest sampling verbatim in pure Java ARGB.</p>
 */
public final class ImageCropResampler {
    public static final int STAGE_W = 240;
    public static final int STAGE_H = 186;
    public static final double MIN_SCALE = 0.01;
    public static final double MAX_SCALE = 8.0;
    public static final double BUTTON_ZOOM_FACTOR = 1.25;
    public static final double SCROLL_ZOOM_FACTOR = 1.15;

    /** Final cropped center-tile ARGB pixel buffer and alpha-compositing mode. */
    public record CropResult(int width, int height, int[] argbPixels, boolean compositeAlpha) {}

    /** Computed 3x3 tile grid coordinates relative to the top-left of the stage rectangle. */
    public record StageGridLayout(
            int stageW,
            int stageH,
            int tileW,
            int tileH,
            int gridW,
            int gridH,
            int gridOffsetX,
            int gridOffsetY,
            int centerOffsetX,
            int centerOffsetY,
            double pxPerTargetW,
            double pxPerTargetH
    ) {}

    private final int targetW;
    private final int targetH;
    private final int srcWidth;
    private final int srcHeight;
    private final int[] srcArgb;
    private final StageGridLayout stageLayout;
    private final int[] previewBuffer;

    private double cropOffsetX;
    private double cropOffsetY;
    private double scale = 1.0;
    private boolean compositeAlpha = false;
    private boolean previewDirty = true;

    public ImageCropResampler(int targetW, int targetH, int srcW, int srcH, int[] srcArgb) {
        if (srcW <= 0 || srcH <= 0) {
            throw new IllegalArgumentException("Source image dimensions must be positive: " + srcW + "x" + srcH);
        }
        int expected = srcW * srcH;
        if (srcArgb == null || srcArgb.length < expected) {
            throw new IllegalArgumentException("Source ARGB buffer too small for " + srcW + "x" + srcH);
        }
        this.targetW = Math.max(1, targetW);
        this.targetH = Math.max(1, targetH);
        this.srcWidth = srcW;
        this.srcHeight = srcH;
        this.srcArgb = Arrays.copyOf(srcArgb, expected);
        this.stageLayout = computeStageLayout(STAGE_W, STAGE_H, this.targetW, this.targetH);
        this.previewBuffer = new int[(this.targetW * 3) * (this.targetH * 3)];
        resetFit();
    }

    /**
     * Computes the exact 3x3 grid layout inside a {@code stageW x stageH} box (default {@code 240x186})
     * preserving the {@code targetW : targetH} aspect ratio verbatim to {@code ImageImportCropOverlay}.
     */
    public static StageGridLayout computeStageLayout(int stageW, int stageH, int targetW, int targetH) {
        int safeTargetW = Math.max(1, targetW);
        int safeTargetH = Math.max(1, targetH);
        double cellScale = Math.min(
                (stageW - 12.0) / (3.0 * safeTargetW),
                (stageH - 12.0) / (3.0 * safeTargetH));
        int tileW = Math.max(6, (int) Math.floor(safeTargetW * cellScale));
        int tileH = Math.max(6, (int) Math.floor(safeTargetH * cellScale));
        int gridW = tileW * 3;
        int gridH = tileH * 3;
        int gridOffsetX = (stageW - gridW) / 2;
        int gridOffsetY = (stageH - gridH) / 2;
        int centerOffsetX = gridOffsetX + tileW;
        int centerOffsetY = gridOffsetY + tileH;
        double pxPerTargetW = (double) tileW / (double) safeTargetW;
        double pxPerTargetH = (double) tileH / (double) safeTargetH;
        return new StageGridLayout(
                stageW, stageH, tileW, tileH, gridW, gridH,
                gridOffsetX, gridOffsetY, centerOffsetX, centerOffsetY,
                pxPerTargetW, pxPerTargetH);
    }

    public int targetWidth() {
        return targetW;
    }

    public int targetHeight() {
        return targetH;
    }

    public int previewWidth() {
        return targetW * 3;
    }

    public int previewHeight() {
        return targetH * 3;
    }

    public int srcWidth() {
        return srcWidth;
    }

    public int srcHeight() {
        return srcHeight;
    }

    public StageGridLayout stageLayout() {
        return stageLayout;
    }

    public double offsetX() {
        return cropOffsetX;
    }

    public double offsetY() {
        return cropOffsetY;
    }

    public double scale() {
        return scale;
    }

    public boolean compositeAlpha() {
        return compositeAlpha;
    }

    public boolean isPreviewDirty() {
        return previewDirty;
    }

    public void setCompositeAlpha(boolean compositeAlpha) {
        this.compositeAlpha = compositeAlpha;
    }

    public void toggleCompositeAlpha() {
        this.compositeAlpha = !this.compositeAlpha;
    }

    public void setOffset(double offsetX, double offsetY) {
        if (!Double.isFinite(offsetX) || !Double.isFinite(offsetY)) return;
        this.cropOffsetX = offsetX;
        this.cropOffsetY = offsetY;
        this.previewDirty = true;
    }

    /**
     * Pans the image by normalized tile deltas (positive {@code dxTiles}/{@code dyTiles} drags the
     * image right/down under the fixed center crop frame, moving {@code cropOffset} negatively).
     */
    public void panByNormalized(double dxTiles, double dyTiles) {
        if (!Double.isFinite(dxTiles) || !Double.isFinite(dyTiles)) return;
        this.cropOffsetX -= (dxTiles * targetW) / scale;
        this.cropOffsetY -= (dyTiles * targetH) / scale;
        this.previewDirty = true;
    }

    /** Pans incrementally by stage screen-pixel drag deltas using the canonical {@code 240x186} layout. */
    public void panByStagePixels(double dxStagePx, double dyStagePx) {
        if (!Double.isFinite(dxStagePx) || !Double.isFinite(dyStagePx)) return;
        this.cropOffsetX -= dxStagePx / (stageLayout.pxPerTargetW() * scale);
        this.cropOffsetY -= dyStagePx / (stageLayout.pxPerTargetH() * scale);
        this.previewDirty = true;
    }

    /**
     * Updates crop offset relative to a drag-start anchor offset and total stage-pixel drag delta,
     * eliminating cumulative floating-point drift during mouse dragging.
     */
    public void panFromAnchorStagePixels(double anchorOffX, double anchorOffY,
                                         double dxStagePx, double dyStagePx) {
        if (!Double.isFinite(anchorOffX) || !Double.isFinite(anchorOffY)
                || !Double.isFinite(dxStagePx) || !Double.isFinite(dyStagePx)) {
            return;
        }
        this.cropOffsetX = anchorOffX - dxStagePx / (stageLayout.pxPerTargetW() * scale);
        this.cropOffsetY = anchorOffY - dyStagePx / (stageLayout.pxPerTargetH() * scale);
        this.previewDirty = true;
    }

    /** Directly nudges the crop origin in source-image pixel units. */
    public void nudgeSrcPixels(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) return;
        this.cropOffsetX += dx;
        this.cropOffsetY += dy;
        this.previewDirty = true;
    }

    /** Nudges the crop origin by target-pixel steps (used by arrow-key fine alignment). */
    public void nudgeTargetPixels(double dxTargetPx, double dyTargetPx) {
        nudgeSrcPixels(dxTargetPx / scale, dyTargetPx / scale);
    }

    /** Zooms by {@code factor} while keeping the center of the active crop tile fixed in source space. */
    public void zoomKeepingCenter(double factor) {
        if (!Double.isFinite(factor) || factor <= 0.0) return;
        double centerSrcX = cropOffsetX + (targetW * 0.5) / scale;
        double centerSrcY = cropOffsetY + (targetH * 0.5) / scale;
        this.scale = clampScale(scale * factor);
        this.cropOffsetX = centerSrcX - (targetW * 0.5) / scale;
        this.cropOffsetY = centerSrcY - (targetH * 0.5) / scale;
        this.previewDirty = true;
    }

    /** Applies standard mouse-wheel zoom ({@code 1.15x} in / {@code 1/1.15x} out). */
    public void zoomByScroll(double scrollDelta) {
        zoomKeepingCenter(scrollDelta > 0 ? SCROLL_ZOOM_FACTOR : (1.0 / SCROLL_ZOOM_FACTOR));
    }

    /** Resets to 1:1 native pixel scale centered on the source image. */
    public void resetOneToOne() {
        this.scale = 1.0;
        this.cropOffsetX = (srcWidth - targetW) * 0.5;
        this.cropOffsetY = (srcHeight - targetH) * 0.5;
        this.previewDirty = true;
    }

    /** Fits the entire source image inside the center crop tile and centers it. */
    public void resetFit() {
        double fitScale = Math.min((double) targetW / srcWidth, (double) targetH / srcHeight);
        this.scale = clampScale(fitScale);
        this.cropOffsetX = (srcWidth - targetW / this.scale) * 0.5;
        this.cropOffsetY = (srcHeight - targetH / this.scale) * 0.5;
        this.previewDirty = true;
    }

    /**
     * Returns the dirty-cached {@code (targetW * 3) x (targetH * 3)} ARGB preview buffer with
     * alpha-composited checkerboards and dimmed outer 8 helper tiles.
     *
     * <p>Callers should treat the returned array as read-only.</p>
     */
    public int[] previewGrid3x3Argb() {
        if (!previewDirty) {
            return previewBuffer;
        }
        int pw = targetW * 3;
        int ph = targetH * 3;
        double step = 1.0 / scale;
        double baseOffX = cropOffsetX - targetW * step;
        double baseOffY = cropOffsetY - targetH * step;
        for (int py = 0; py < ph; py++) {
            int sy = (int) Math.floor(baseOffY + py * step);
            boolean inCenterY = py >= targetH && py < targetH * 2;
            for (int px = 0; px < pw; px++) {
                int sx = (int) Math.floor(baseOffX + px * step);
                boolean inCenter = inCenterY && px >= targetW && px < targetW * 2;
                int bg = ((px + py) & 1) == 0
                        ? (inCenter ? 0xC8 : 0x4A)
                        : (inCenter ? 0xA4 : 0x3E);
                int r = bg, g = bg, b = bg;
                if (sx >= 0 && sx < srcWidth && sy >= 0 && sy < srcHeight) {
                    int argb = srcArgb[sy * srcWidth + sx];
                    int a = (argb >>> 24) & 0xFF;
                    if (a > 0) {
                        int inv = 255 - a;
                        r = (((argb >>> 16) & 0xFF) * a + bg * inv) / 255;
                        g = (((argb >>> 8) & 0xFF) * a + bg * inv) / 255;
                        b = ((argb & 0xFF) * a + bg * inv) / 255;
                    }
                }
                if (!inCenter) {
                    r = (r * 115) / 255;
                    g = (g * 120) / 255;
                    b = (b * 132) / 255;
                }
                previewBuffer[py * pw + px] = (0xFF << 24) | (r << 16) | (g << 8) | b;
            }
        }
        previewDirty = false;
        return previewBuffer;
    }

    /** Samples ONLY the center tile {@code [0..targetW) x [0..targetH)} into a fresh ARGB array. */
    public CropResult sampleCrop() {
        int[] out = new int[targetW * targetH];
        double step = 1.0 / scale;
        for (int py = 0; py < targetH; py++) {
            int sy = (int) Math.floor(cropOffsetY + py * step);
            for (int px = 0; px < targetW; px++) {
                int sx = (int) Math.floor(cropOffsetX + px * step);
                if (sx >= 0 && sx < srcWidth && sy >= 0 && sy < srcHeight) {
                    out[py * targetW + px] = srcArgb[sy * srcWidth + sx];
                } else {
                    out[py * targetW + px] = 0x00000000;
                }
            }
        }
        return new CropResult(targetW, targetH, out, compositeAlpha);
    }

    /**
     * Extracts the primary square region ({@code min(srcW, srcH)}) and resamples with nearest-neighbor
     * into {@code targetSize x targetSize} ARGB verbatim to {@code CarriageTexturePickerPopup}.
     */
    public static int[] resampleNearestSquare(int[] srcArgb, int srcW, int srcH, int targetSize) {
        if (srcW <= 0 || srcH <= 0 || targetSize <= 0) {
            throw new IllegalArgumentException("Dimensions must be positive");
        }
        if (srcArgb == null || srcArgb.length < srcW * srcH) {
            throw new IllegalArgumentException("Source ARGB buffer too small for " + srcW + "x" + srcH);
        }
        int sample = Math.min(srcW, srcH);
        int[] out = new int[targetSize * targetSize];
        for (int py = 0; py < targetSize; py++) {
            int sy = Math.min(srcH - 1, (py * sample) / targetSize);
            for (int px = 0; px < targetSize; px++) {
                int sx = Math.min(srcW - 1, (px * sample) / targetSize);
                out[py * targetSize + px] = srcArgb[sy * srcW + sx];
            }
        }
        return out;
    }

    /** General nearest-neighbor resampler for full-extent {@code srcW x srcH -> targetW x targetH} ARGB buffers. */
    public static int[] resampleNearest(int[] srcArgb, int srcW, int srcH, int targetW, int targetH) {
        if (srcW <= 0 || srcH <= 0 || targetW <= 0 || targetH <= 0) {
            throw new IllegalArgumentException("Dimensions must be positive");
        }
        if (srcArgb == null || srcArgb.length < srcW * srcH) {
            throw new IllegalArgumentException("Source ARGB buffer too small for " + srcW + "x" + srcH);
        }
        int[] out = new int[targetW * targetH];
        for (int py = 0; py < targetH; py++) {
            int sy = Math.min(srcH - 1, (py * srcH) / targetH);
            for (int px = 0; px < targetW; px++) {
                int sx = Math.min(srcW - 1, (px * srcW) / targetW);
                out[py * targetW + px] = srcArgb[sy * srcW + sx];
            }
        }
        return out;
    }

    /** Swizzles a packed ABGR (0xAABBGGRR) pixel array into canonical ARGB (0xAARRGGBB). */
    public static int[] abgrToArgb(int[] abgrPixels) {
        if (abgrPixels == null) return new int[0];
        int[] out = new int[abgrPixels.length];
        for (int i = 0; i < abgrPixels.length; i++) {
            int abgr = abgrPixels[i];
            int a = (abgr >>> 24) & 0xFF;
            int b = (abgr >>> 16) & 0xFF;
            int g = (abgr >>> 8) & 0xFF;
            int r = abgr & 0xFF;
            out[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        return out;
    }

    /**
     * Flat-panel alpha-over composite verbatim to {@code FreePaintScreen}: outputs opaque {@code 0xFF}
     * alpha for partial source alpha and preserves {@code dstArgb} when source alpha is 0.
     */
    public static int compositeOverOpaqueArgb(int dstArgb, int srcArgb) {
        int sa = (srcArgb >>> 24) & 0xFF;
        if (sa == 255) return srcArgb;
        if (sa == 0) return dstArgb;
        int dr = (dstArgb >>> 16) & 0xFF;
        int dg = (dstArgb >>> 8) & 0xFF;
        int db = dstArgb & 0xFF;
        int sr = (srcArgb >>> 16) & 0xFF;
        int sg = (srcArgb >>> 8) & 0xFF;
        int sb = srcArgb & 0xFF;
        int inv = 255 - sa;
        return 0xFF000000
                | (((sr * sa + dr * inv) / 255) << 16)
                | (((sg * sa + dg * inv) / 255) << 8)
                | ((sb * sa + db * inv) / 255);
    }

    /**
     * Roof-canvas alpha-over composite verbatim to {@code FreePaintRoofScreen}: preserves destination
     * translucency via {@code min(255, sa + (da * (255 - sa)) / 255)}.
     */
    public static int compositeOverArgb(int dstArgb, int srcArgb) {
        int sa = (srcArgb >>> 24) & 0xFF;
        if (sa >= 255) return srcArgb;
        if (sa <= 0) return dstArgb;
        int inv = 255 - sa;
        int r = (((srcArgb >>> 16) & 0xFF) * sa + ((dstArgb >>> 16) & 0xFF) * inv) / 255;
        int g = (((srcArgb >>> 8) & 0xFF) * sa + ((dstArgb >>> 8) & 0xFF) * inv) / 255;
        int b = ((srcArgb & 0xFF) * sa + (dstArgb & 0xFF) * inv) / 255;
        int a = Math.min(255, sa + (((dstArgb >>> 24) & 0xFF) * inv) / 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static double clampScale(double rawScale) {
        return Math.max(MIN_SCALE, Math.min(MAX_SCALE, rawScale));
    }
}
