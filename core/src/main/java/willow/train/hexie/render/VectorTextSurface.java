package willow.train.hexie.render;

import java.util.List;
import java.util.Objects;

/**
 * Channel B — Structured 2D vector &amp; bitmap text surface rendered onto a physical 3D plane or
 * vertically curved strip profile attached to an action group (used for 800x600 CTCS-2 DMI LCDs,
 * carriage side/end destination displays, curved vehicle markings, head number plates, and station boards).
 */
public record VectorTextSurface(
        String surfaceId,
        long ownerGroupId,
        long revision,
        RenderPose localPose,
        double physicalWidthMeters,
        double physicalHeightMeters,
        int canvasWidthPx,
        int canvasHeightPx,
        int backgroundArgb,
        boolean emissive,
        List<RectPrimitive> rects,
        List<LinePrimitive> lines,
        List<TextRun> textRuns,
        List<ImagePrimitive> images,
        List<QuadPrimitive> quads,
        boolean doubleSided,
        boolean opaque,
        List<DepthSample> verticalDepthProfile,
        boolean dynamicSurface
) {
    public enum TextAlign { LEFT, CENTER, RIGHT }

    /**
     * One sample along a piecewise vertical depth profile for curved exterior surfaces
     * (e.g., CRH1A/CRH2A sloped body panels). {@code vFrac = 0.0} is the top edge (+height/2),
     * {@code vFrac = 1.0} is the bottom edge (-height/2), and {@code localDepthZ} is the
     * surface-local outward +Z depth offset in meters.
     */
    public record DepthSample(double vFrac, double localDepthZ) {
        public DepthSample {
            if (!Double.isFinite(vFrac) || vFrac < 0.0 || vFrac > 1.0) {
                throw new IllegalArgumentException("DepthSample vFrac out of [0, 1]: " + vFrac);
            }
            if (!Double.isFinite(localDepthZ)) {
                throw new IllegalArgumentException("Non-finite DepthSample localDepthZ: " + localDepthZ);
            }
        }
    }

    /**
     * Optional axis-aligned pixel-space clip rectangle enforced during 2D text rasterization
     * (e.g., 94% visible bezel mask on scrolling passenger information displays).
     */
    public record ClipRect(float x, float y, float width, float height) {
        public ClipRect {
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(width) || !Float.isFinite(height)
                    || width <= 0.0f || height <= 0.0f) {
                throw new IllegalArgumentException("Invalid ClipRect geometry");
            }
        }
    }

    public VectorTextSurface(
            String surfaceId, long ownerGroupId, long revision, RenderPose localPose,
            double physicalWidthMeters, double physicalHeightMeters,
            int canvasWidthPx, int canvasHeightPx, int backgroundArgb, boolean emissive,
            List<RectPrimitive> rects, List<LinePrimitive> lines, List<TextRun> textRuns) {
        this(surfaceId, ownerGroupId, revision, localPose, physicalWidthMeters, physicalHeightMeters,
                canvasWidthPx, canvasHeightPx, backgroundArgb, emissive,
                rects, lines, textRuns, List.of(), List.of(), false, false, List.of(), false);
    }

    public VectorTextSurface(
            String surfaceId, long ownerGroupId, long revision, RenderPose localPose,
            double physicalWidthMeters, double physicalHeightMeters,
            int canvasWidthPx, int canvasHeightPx, int backgroundArgb, boolean emissive,
            List<RectPrimitive> rects, List<LinePrimitive> lines, List<TextRun> textRuns,
            List<ImagePrimitive> images) {
        this(surfaceId, ownerGroupId, revision, localPose, physicalWidthMeters, physicalHeightMeters,
                canvasWidthPx, canvasHeightPx, backgroundArgb, emissive,
                rects, lines, textRuns, images, List.of(), false, false, List.of(), false);
    }

    public VectorTextSurface(
            String surfaceId, long ownerGroupId, long revision, RenderPose localPose,
            double physicalWidthMeters, double physicalHeightMeters,
            int canvasWidthPx, int canvasHeightPx, int backgroundArgb, boolean emissive,
            List<RectPrimitive> rects, List<LinePrimitive> lines, List<TextRun> textRuns,
            List<ImagePrimitive> images, List<QuadPrimitive> quads) {
        this(surfaceId, ownerGroupId, revision, localPose, physicalWidthMeters, physicalHeightMeters,
                canvasWidthPx, canvasHeightPx, backgroundArgb, emissive,
                rects, lines, textRuns, images, quads, false, false, List.of(), false);
    }

    public VectorTextSurface(
            String surfaceId, long ownerGroupId, long revision, RenderPose localPose,
            double physicalWidthMeters, double physicalHeightMeters,
            int canvasWidthPx, int canvasHeightPx, int backgroundArgb, boolean emissive,
            List<RectPrimitive> rects, List<LinePrimitive> lines, List<TextRun> textRuns,
            List<ImagePrimitive> images, List<QuadPrimitive> quads,
            boolean doubleSided, boolean opaque) {
        this(surfaceId, ownerGroupId, revision, localPose, physicalWidthMeters, physicalHeightMeters,
                canvasWidthPx, canvasHeightPx, backgroundArgb, emissive,
                rects, lines, textRuns, images, quads, doubleSided, opaque, List.of(), false);
    }

    public VectorTextSurface(
            String surfaceId, long ownerGroupId, long revision, RenderPose localPose,
            double physicalWidthMeters, double physicalHeightMeters,
            int canvasWidthPx, int canvasHeightPx, int backgroundArgb, boolean emissive,
            List<RectPrimitive> rects, List<LinePrimitive> lines, List<TextRun> textRuns,
            List<ImagePrimitive> images, List<QuadPrimitive> quads,
            boolean doubleSided, boolean opaque, List<DepthSample> verticalDepthProfile) {
        this(surfaceId, ownerGroupId, revision, localPose, physicalWidthMeters, physicalHeightMeters,
                canvasWidthPx, canvasHeightPx, backgroundArgb, emissive,
                rects, lines, textRuns, images, quads, doubleSided, opaque, verticalDepthProfile, false);
    }

    public VectorTextSurface withOpaque(boolean isOpaque) {
        return new VectorTextSurface(surfaceId, ownerGroupId, revision, localPose,
                physicalWidthMeters, physicalHeightMeters, canvasWidthPx, canvasHeightPx,
                backgroundArgb, emissive, rects, lines, textRuns, images, quads,
                doubleSided, isOpaque, verticalDepthProfile, dynamicSurface);
    }

    public VectorTextSurface withDoubleSided(boolean isDoubleSided) {
        return new VectorTextSurface(surfaceId, ownerGroupId, revision, localPose,
                physicalWidthMeters, physicalHeightMeters, canvasWidthPx, canvasHeightPx,
                backgroundArgb, emissive, rects, lines, textRuns, images, quads,
                isDoubleSided, opaque, verticalDepthProfile, dynamicSurface);
    }

    public VectorTextSurface withVerticalDepthProfile(List<DepthSample> profile) {
        return new VectorTextSurface(surfaceId, ownerGroupId, revision, localPose,
                physicalWidthMeters, physicalHeightMeters, canvasWidthPx, canvasHeightPx,
                backgroundArgb, emissive, rects, lines, textRuns, images, quads,
                doubleSided, opaque, profile, dynamicSurface);
    }

    public VectorTextSurface withDynamicSurface(boolean dynamic) {
        return new VectorTextSurface(surfaceId, ownerGroupId, revision, localPose,
                physicalWidthMeters, physicalHeightMeters, canvasWidthPx, canvasHeightPx,
                backgroundArgb, emissive, rects, lines, textRuns, images, quads,
                doubleSided, opaque, verticalDepthProfile, dynamic);
    }

    public boolean isCurved() {
        return !verticalDepthProfile.isEmpty();
    }

    /** Arbitrary filled 4-vertex polygon in surface pixel coordinates (used for CTCS2 DMI rings, pointer, signal discs, curves, arrows). */
    public record QuadPrimitive(
            float x1, float y1,
            float x2, float y2,
            float x3, float y3,
            float x4, float y4,
            int argbColor
    ) {
        public QuadPrimitive {
            if (!Float.isFinite(x1) || !Float.isFinite(y1) || !Float.isFinite(x2) || !Float.isFinite(y2)
                    || !Float.isFinite(x3) || !Float.isFinite(y3) || !Float.isFinite(x4) || !Float.isFinite(y4)) {
                throw new IllegalArgumentException("Non-finite QuadPrimitive coordinate");
            }
        }
    }

    /** Resource or registered texture rectangle composited into the 2D surface (supports normalized source UV crop). */
    public record ImagePrimitive(
            String resourceId,
            float x,
            float y,
            float width,
            float height,
            int argbTint,
            float srcU0,
            float srcV0,
            float srcU1,
            float srcV1
    ) {
        public ImagePrimitive(String resourceId, float x, float y, float width, float height, int argbTint) {
            this(resourceId, x, y, width, height, argbTint, 0f, 0f, 1f, 1f);
        }

        public ImagePrimitive {
            Objects.requireNonNull(resourceId, "resourceId");
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(width) || !Float.isFinite(height)
                    || width < 0.0f || height < 0.0f) {
                throw new IllegalArgumentException("Invalid ImagePrimitive geometry");
            }
            if (!Float.isFinite(srcU0) || !Float.isFinite(srcV0) || !Float.isFinite(srcU1) || !Float.isFinite(srcV1)) {
                srcU0 = 0f; srcV0 = 0f; srcU1 = 1f; srcV1 = 1f;
            }
        }
    }

    public record TextRun(
            String text,
            String fontId,
            float x,
            float y,
            float pixelHeight,
            int argbColor,
            TextAlign align,
            boolean bold,
            boolean italic,
            float maxWidthPx,
            float letterSpacingPx,
            float widthScale,
            boolean tightInkBounds,
            boolean shrinkUniform,
            ClipRect clipRect
    ) {
        public TextRun(String text, String fontId, float x, float y, float pixelHeight,
                       int argbColor, TextAlign align, boolean bold, boolean italic) {
            this(text, fontId, x, y, pixelHeight, argbColor, align, bold, italic,
                    0.0f, 0.0f, 1.0f, false, false, null);
        }

        public TextRun(String text, String fontId, float x, float y, float pixelHeight,
                       int argbColor, TextAlign align, boolean bold, boolean italic, float maxWidthPx) {
            this(text, fontId, x, y, pixelHeight, argbColor, align, bold, italic,
                    maxWidthPx, 0.0f, 1.0f, false, false, null);
        }

        public TextRun(String text, String fontId, float x, float y, float pixelHeight,
                       int argbColor, TextAlign align, boolean bold, boolean italic,
                       float maxWidthPx, float letterSpacingPx, float widthScale,
                       boolean tightInkBounds, boolean shrinkUniform) {
            this(text, fontId, x, y, pixelHeight, argbColor, align, bold, italic,
                    maxWidthPx, letterSpacingPx, widthScale, tightInkBounds, shrinkUniform, null);
        }

        public static TextRun sign(String text, String fontId, float x, float y, float pixelHeight,
                                   int argbColor, TextAlign align, float maxWidthPx) {
            return new TextRun(text, fontId, x, y, pixelHeight, argbColor, align, false, false,
                    maxWidthPx, 0.0f, 1.0f, true, false, null);
        }

        public static TextRun signUniform(String text, String fontId, float x, float y, float pixelHeight,
                                          int argbColor, TextAlign align, float maxWidthPx) {
            return new TextRun(text, fontId, x, y, pixelHeight, argbColor, align, false, false,
                    maxWidthPx, 0.0f, 1.0f, true, true, null);
        }

        public static TextRun signScaled(String text, String fontId, float x, float y, float pixelHeight,
                                         int argbColor, TextAlign align, float maxWidthPx,
                                         float letterSpacingPx, float widthScale, boolean shrinkUniform) {
            return new TextRun(text, fontId, x, y, pixelHeight, argbColor, align, false, false,
                    maxWidthPx, letterSpacingPx, widthScale, true, shrinkUniform, null);
        }

        public TextRun withClipRect(ClipRect clip) {
            return new TextRun(text, fontId, x, y, pixelHeight, argbColor, align, bold, italic,
                    maxWidthPx, letterSpacingPx, widthScale, tightInkBounds, shrinkUniform, clip);
        }

        public TextRun withClipRect(float clipX, float clipY, float clipWidth, float clipHeight) {
            return withClipRect(new ClipRect(clipX, clipY, clipWidth, clipHeight));
        }

        public boolean hasClipRect() {
            return clipRect != null;
        }

        public TextRun {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(fontId, "fontId");
            Objects.requireNonNull(align, "align");
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(pixelHeight) || pixelHeight <= 0.0f
                    || !Float.isFinite(maxWidthPx) || maxWidthPx < 0.0f) {
                throw new IllegalArgumentException("Invalid TextRun metrics");
            }
            if (!Float.isFinite(letterSpacingPx)) letterSpacingPx = 0.0f;
            if (!Float.isFinite(widthScale) || widthScale <= 0.0f) widthScale = 1.0f;
        }
    }

    public record RectPrimitive(
            float x,
            float y,
            float width,
            float height,
            int argbFill,
            int argbStroke,
            float strokeWidth
    ) {
        public RectPrimitive {
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(width) || !Float.isFinite(height)
                    || !Float.isFinite(strokeWidth) || width < 0.0f || height < 0.0f || strokeWidth < 0.0f) {
                throw new IllegalArgumentException("Invalid RectPrimitive geometry");
            }
        }
    }

    public record LinePrimitive(
            float x1,
            float y1,
            float x2,
            float y2,
            int argbColor,
            float width
    ) {
        public LinePrimitive {
            if (!Float.isFinite(x1) || !Float.isFinite(y1) || !Float.isFinite(x2) || !Float.isFinite(y2)
                    || !Float.isFinite(width) || width <= 0.0f) {
                throw new IllegalArgumentException("Invalid LinePrimitive geometry");
            }
        }
    }

    public VectorTextSurface {
        Objects.requireNonNull(surfaceId, "surfaceId");
        if (surfaceId.isBlank()) throw new IllegalArgumentException("Blank surfaceId");
        Objects.requireNonNull(localPose, "localPose");
        if (!Double.isFinite(physicalWidthMeters) || physicalWidthMeters <= 0.0
                || !Double.isFinite(physicalHeightMeters) || physicalHeightMeters <= 0.0) {
            throw new IllegalArgumentException("Invalid physical dimensions");
        }
        if (canvasWidthPx <= 0 || canvasHeightPx <= 0) {
            throw new IllegalArgumentException("Invalid canvas pixel dimensions");
        }
        rects = rects == null ? List.of() : List.copyOf(rects);
        lines = lines == null ? List.of() : List.copyOf(lines);
        textRuns = textRuns == null ? List.of() : List.copyOf(textRuns);
        images = images == null ? List.of() : List.copyOf(images);
        quads = quads == null ? List.of() : List.copyOf(quads);
        verticalDepthProfile = verticalDepthProfile == null ? List.of() : List.copyOf(verticalDepthProfile);
        if (!verticalDepthProfile.isEmpty()) {
            if (verticalDepthProfile.size() < 2) {
                throw new IllegalArgumentException(
                        "verticalDepthProfile must be empty or contain at least 2 samples: " + verticalDepthProfile.size());
            }
            double prevV = -1.0;
            for (DepthSample sample : verticalDepthProfile) {
                if (sample.vFrac() < prevV) {
                    throw new IllegalArgumentException(
                            "verticalDepthProfile vFrac must be monotonic non-decreasing: " + prevV + " -> " + sample.vFrac());
                }
                prevV = sample.vFrac();
            }
        }
    }
}
