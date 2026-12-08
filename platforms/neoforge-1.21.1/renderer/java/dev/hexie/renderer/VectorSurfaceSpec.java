package dev.hexie.renderer;

import java.util.List;
import java.util.Objects;

/**
 * Channel C — Immutable standalone renderer descriptor for a 2D vector &amp; typography surface
 * projected onto a planar or vertically curved 3D mesh attached to an action group.
 *
 * <p>Supports:
 * <ul>
 *   <li>Static sign lettering routed through the shared 4-mip {@code SignTextTextures} atlas;</li>
 *   <li>Dynamic 20 Hz surfaces ({@link #dynamicSurface()}) updated in-place via {@code glTexSubImage2D}
 *       with zero {@code sectionsVersion++} churn (CTCS-2 DMI LCDs, scrolling PIS LEDs);</li>
 *   <li>Piecewise curved vertical depth profiles ({@link #verticalDepthProfile()}) for sloped CRH1A/CRH2A
 *       carbody side panels;</li>
 *   <li>Per-run pixel-space clipping ({@link ClipRect}) for 94% PIS bezel masking.</li>
 * </ul>
 */
public record VectorSurfaceSpec(
        String surfaceId,
        long groupId,
        long attachParentId,
        long revision,
        Pose worldPose,
        double widthMeters,
        double heightMeters,
        int pixelWidth,
        int pixelHeight,
        int backgroundArgb,
        boolean doubleSided,
        boolean emissive,
        boolean opaque,
        List<TextRun> textRuns,
        List<RectPrim> rects,
        List<LinePrim> lines,
        List<ImagePrim> images,
        List<QuadPrim> quads,
        List<DepthSample> verticalDepthProfile,
        boolean dynamicSurface
) {
    public enum Align { LEFT, CENTER, RIGHT }

    /**
     * One sample along a piecewise vertical depth profile for curved exterior surfaces.
     * {@code vFrac = 0.0} corresponds to the top edge ({@code +heightMeters / 2}),
     * {@code vFrac = 1.0} corresponds to the bottom edge ({@code -heightMeters / 2}),
     * and {@code localDepthZ} is the surface-local outward {@code +Z} offset in meters.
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
     * Axis-aligned pixel-space clip rectangle enforced via {@code Graphics2D.setClip}
     * during 2D text rasterization (e.g., 94% visible bezel window on scrolling PIS displays).
     */
    public record ClipRect(float x, float y, float width, float height) {
        public ClipRect {
            if (!Float.isFinite(x) || !Float.isFinite(y)
                    || !Float.isFinite(width) || !Float.isFinite(height)
                    || width <= 0.0f || height <= 0.0f) {
                throw new IllegalArgumentException("Invalid ClipRect geometry");
            }
        }
    }

    public record TextRun(
            String text,
            String fontId,
            float x,
            float y,
            float pixelHeight,
            float letterSpacingPx,
            int argbColor,
            Align align,
            boolean bold,
            boolean italic,
            float maxWidthPx,
            float widthScale,
            boolean tightInkBounds,
            boolean shrinkUniform,
            ClipRect clipRect
    ) {
        public TextRun(String text, String fontId, float x, float y, float pixelHeight,
                       float letterSpacingPx, int argbColor, Align align, boolean bold, boolean italic) {
            this(text, fontId, x, y, pixelHeight, letterSpacingPx, argbColor, align, bold, italic,
                    0.0f, 1.0f, false, false, null);
        }

        public TextRun(String text, String fontId, float x, float y, float pixelHeight,
                       float letterSpacingPx, int argbColor, Align align, boolean bold, boolean italic,
                       float maxWidthPx, float widthScale, boolean tightInkBounds, boolean shrinkUniform) {
            this(text, fontId, x, y, pixelHeight, letterSpacingPx, argbColor, align, bold, italic,
                    maxWidthPx, widthScale, tightInkBounds, shrinkUniform, null);
        }

        public TextRun {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(fontId, "fontId");
            Objects.requireNonNull(align, "align");
            if (!Float.isFinite(x) || !Float.isFinite(y)
                    || !Float.isFinite(pixelHeight) || pixelHeight <= 0.0f
                    || !Float.isFinite(maxWidthPx) || maxWidthPx < 0.0f) {
                throw new IllegalArgumentException("Invalid TextRun metrics");
            }
            if (!Float.isFinite(letterSpacingPx)) letterSpacingPx = 0.0f;
            if (!Float.isFinite(widthScale) || widthScale <= 0.0f) widthScale = 1.0f;
        }

        public boolean hasClipRect() {
            return clipRect != null;
        }

        public TextRun withClipRect(ClipRect clip) {
            return new TextRun(text, fontId, x, y, pixelHeight, letterSpacingPx, argbColor, align,
                    bold, italic, maxWidthPx, widthScale, tightInkBounds, shrinkUniform, clip);
        }
    }

    public record RectPrim(
            float x,
            float y,
            float width,
            float height,
            int argbColor,
            boolean filled,
            float strokeWidth
    ) {
        public RectPrim {
            if (!Float.isFinite(x) || !Float.isFinite(y)
                    || !Float.isFinite(width) || !Float.isFinite(height)
                    || !Float.isFinite(strokeWidth) || width < 0.0f || height < 0.0f || strokeWidth < 0.0f) {
                throw new IllegalArgumentException("Invalid RectPrim geometry");
            }
        }
    }

    public record LinePrim(
            float x1,
            float y1,
            float x2,
            float y2,
            int argbColor,
            float strokeWidth
    ) {
        public LinePrim {
            if (!Float.isFinite(x1) || !Float.isFinite(y1)
                    || !Float.isFinite(x2) || !Float.isFinite(y2)
                    || !Float.isFinite(strokeWidth) || strokeWidth <= 0.0f) {
                throw new IllegalArgumentException("Invalid LinePrim geometry");
            }
        }
    }

    public record ImagePrim(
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
        public ImagePrim(String resourceId, float x, float y, float width, float height, int argbTint) {
            this(resourceId, x, y, width, height, argbTint, 0.0f, 0.0f, 1.0f, 1.0f);
        }

        public ImagePrim {
            Objects.requireNonNull(resourceId, "resourceId");
            if (!Float.isFinite(x) || !Float.isFinite(y)
                    || !Float.isFinite(width) || !Float.isFinite(height)
                    || width < 0.0f || height < 0.0f) {
                throw new IllegalArgumentException("Invalid ImagePrim geometry");
            }
            if (!Float.isFinite(srcU0) || !Float.isFinite(srcV0)
                    || !Float.isFinite(srcU1) || !Float.isFinite(srcV1)) {
                srcU0 = 0.0f; srcV0 = 0.0f; srcU1 = 1.0f; srcV1 = 1.0f;
            }
        }
    }

    public record QuadPrim(
            float x1, float y1,
            float x2, float y2,
            float x3, float y3,
            float x4, float y4,
            int argbColor
    ) {
        public QuadPrim {
            if (!Float.isFinite(x1) || !Float.isFinite(y1)
                    || !Float.isFinite(x2) || !Float.isFinite(y2)
                    || !Float.isFinite(x3) || !Float.isFinite(y3)
                    || !Float.isFinite(x4) || !Float.isFinite(y4)) {
                throw new IllegalArgumentException("Non-finite QuadPrim coordinate");
            }
        }
    }

    /** Convenience 18-argument constructor defaulting to flat plane and static surface. */
    public VectorSurfaceSpec(
            String surfaceId, long groupId, long attachParentId, long revision, Pose worldPose,
            double widthMeters, double heightMeters, int pixelWidth, int pixelHeight,
            int backgroundArgb, boolean doubleSided, boolean emissive, boolean opaque,
            List<TextRun> textRuns, List<RectPrim> rects, List<LinePrim> lines,
            List<ImagePrim> images, List<QuadPrim> quads) {
        this(surfaceId, groupId, attachParentId, revision, worldPose, widthMeters, heightMeters,
                pixelWidth, pixelHeight, backgroundArgb, doubleSided, emissive, opaque,
                textRuns, rects, lines, images, quads, List.of(), false);
    }

    /** Convenience 19-argument constructor defaulting {@link #dynamicSurface()} to {@code false}. */
    public VectorSurfaceSpec(
            String surfaceId, long groupId, long attachParentId, long revision, Pose worldPose,
            double widthMeters, double heightMeters, int pixelWidth, int pixelHeight,
            int backgroundArgb, boolean doubleSided, boolean emissive, boolean opaque,
            List<TextRun> textRuns, List<RectPrim> rects, List<LinePrim> lines,
            List<ImagePrim> images, List<QuadPrim> quads, List<DepthSample> verticalDepthProfile) {
        this(surfaceId, groupId, attachParentId, revision, worldPose, widthMeters, heightMeters,
                pixelWidth, pixelHeight, backgroundArgb, doubleSided, emissive, opaque,
                textRuns, rects, lines, images, quads, verticalDepthProfile, false);
    }

    public VectorSurfaceSpec {
        Objects.requireNonNull(surfaceId, "surfaceId");
        if (surfaceId.isBlank()) throw new IllegalArgumentException("Blank surfaceId");
        worldPose = worldPose == null ? Pose.IDENTITY : worldPose;
        if (!Double.isFinite(widthMeters) || widthMeters <= 0.0
                || !Double.isFinite(heightMeters) || heightMeters <= 0.0) {
            throw new IllegalArgumentException("Invalid physical dimensions");
        }
        if (pixelWidth <= 0 || pixelHeight <= 0) {
            throw new IllegalArgumentException("Invalid canvas pixel dimensions");
        }
        textRuns = textRuns == null ? List.of() : List.copyOf(textRuns);
        rects = rects == null ? List.of() : List.copyOf(rects);
        lines = lines == null ? List.of() : List.copyOf(lines);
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

    public boolean isCurved() {
        return !verticalDepthProfile.isEmpty();
    }

    public boolean isVisuallyEmpty() {
        return !opaque
                && ((backgroundArgb >>> 24) & 0xFF) == 0
                && textRuns.isEmpty()
                && rects.isEmpty()
                && lines.isEmpty()
                && images.isEmpty()
                && quads.isEmpty();
    }

    public VectorSurfaceSpec withVerticalDepthProfile(List<DepthSample> profile) {
        return new VectorSurfaceSpec(surfaceId, groupId, attachParentId, revision, worldPose,
                widthMeters, heightMeters, pixelWidth, pixelHeight, backgroundArgb,
                doubleSided, emissive, opaque, textRuns, rects, lines, images, quads,
                profile, dynamicSurface);
    }

    public VectorSurfaceSpec withDynamicSurface(boolean dynamic) {
        return new VectorSurfaceSpec(surfaceId, groupId, attachParentId, revision, worldPose,
                widthMeters, heightMeters, pixelWidth, pixelHeight, backgroundArgb,
                doubleSided, emissive, opaque, textRuns, rects, lines, images, quads,
                verticalDepthProfile, dynamic);
    }
}
