package willow.train.hexie.custom.sticker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath.UV;

/**
 * Pure-Java Sutherland-Hodgman 2D/3D polygon clipper for Free Sticker parametric window previews,
 * ported verbatim from {@code StickerWorldRenderer.drawClippedWindowPreview} (L275-395).
 *
 * <p>Clips both the translucent rounded-rectangle frame ring and the inner glass pane strictly against
 * sampled frontmost host surface rectangles/quads so overhanging window previews never float in empty air.
 */
public final class StickerWindowPreviewClipper {
    public static final double CLIP_EPSILON = 1e-7;
    public static final double CORNER_RADIUS_EPSILON = 1e-4;
    public static final double FRAME_THICKNESS_EPSILON = 1e-4;
    public static final double INNER_EXTENT_EPSILON = 1e-3;
    public static final float GLASS_ALPHA_EPSILON = 0.004f;
    public static final double MIN_POLYGON_AREA = 1e-9;

    public static final int ROUNDED_CORNER_STEPS = 6;
    public static final int SHARP_CORNER_STEPS = 1;

    public static final double DEFAULT_SURFACE_BIAS = 0.006;
    public static final double DEFAULT_OUTLINE_BIAS = 0.008;
    public static final int OUTLINE_PREVIEW_ARGB = 0xCC7CE6FF;

    private StickerWindowPreviewClipper() {}

    /** Axis-aligned host surface rectangle in the sticker's facing-plane {@code (u, v)} coordinates. */
    public record Rect2D(float minU, float minV, float maxU, float maxV) {
        public boolean isValid() {
            return Float.isFinite(minU) && Float.isFinite(minV)
                    && Float.isFinite(maxU) && Float.isFinite(maxV)
                    && maxU - minU > CLIP_EPSILON
                    && maxV - minV > CLIP_EPSILON;
        }

        /** Returns the 4 CCW corners of this rectangle as a {@link Poly2D}. */
        public Poly2D toPoly2D() {
            return new Poly2D(
                    new float[]{minU, maxU, maxU, minU},
                    new float[]{minV, minV, maxV, maxV});
        }

        /** Returns the 4 CCW corners of this rectangle as a {@link UV} list. */
        public List<UV> toUvList() {
            List<UV> pts = new ArrayList<>(4);
            pts.add(new UV(minU, minV));
            pts.add(new UV(maxU, minV));
            pts.add(new UV(maxU, maxV));
            pts.add(new UV(minU, maxV));
            return pts;
        }
    }

    /** 2D polygon in facing-plane {@code (u, v)} coordinates with defensive array isolation. */
    public record Poly2D(float[] us, float[] vs) {
        public Poly2D {
            Objects.requireNonNull(us, "us");
            Objects.requireNonNull(vs, "vs");
            if (us.length != vs.length) {
                throw new IllegalArgumentException("Mismatched Poly2D coordinate lengths: " + us.length + " vs " + vs.length);
            }
            us = us.clone();
            vs = vs.clone();
        }

        @Override
        public float[] us() {
            return us.clone();
        }

        @Override
        public float[] vs() {
            return vs.clone();
        }

        public int vertexCount() {
            return us.length;
        }

        public float u(int index) {
            return us[index];
        }

        public float v(int index) {
            return vs[index];
        }

        /** Signed shoelace area (positive for CCW polygons). */
        public double signedArea() {
            int n = us.length;
            if (n < 3) return 0.0;
            double area2 = 0.0;
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                area2 += (double) us[i] * vs[j] - (double) us[j] * vs[i];
            }
            return area2 * 0.5;
        }

        public boolean isDegenerate() {
            if (us.length < 3) return true;
            double area = signedArea();
            return !Double.isFinite(area) || Math.abs(area) <= MIN_POLYGON_AREA;
        }

        public List<UV> toUvList() {
            List<UV> pts = new ArrayList<>(us.length);
            for (int i = 0; i < us.length; i++) {
                pts.add(new UV(us[i], vs[i]));
            }
            return pts;
        }

        public static Poly2D fromUvList(List<UV> pts) {
            Objects.requireNonNull(pts, "pts");
            int n = pts.size();
            float[] us = new float[n];
            float[] vs = new float[n];
            for (int i = 0; i < n; i++) {
                UV p = pts.get(i);
                us[i] = (float) p.u();
                vs[i] = (float) p.v();
            }
            return new Poly2D(us, vs);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Poly2D other)) return false;
            return Arrays.equals(us, other.us) && Arrays.equals(vs, other.vs);
        }

        @Override
        public int hashCode() {
            return 31 * Arrays.hashCode(us) + Arrays.hashCode(vs);
        }

        @Override
        public String toString() {
            return "Poly2D[us=" + Arrays.toString(us) + ", vs=" + Arrays.toString(vs) + "]";
        }
    }

    /** Complete 2D clipped preview result (disjoint convex frame polygons, glass polygons, and outer contour). */
    public record ClippedWindow(
            List<Poly2D> framePolys,
            List<Poly2D> glassPolys,
            List<UV> outerContour
    ) {
        public static final ClippedWindow EMPTY = new ClippedWindow(List.of(), List.of(), List.of());

        public ClippedWindow {
            framePolys = framePolys == null ? List.of() : List.copyOf(framePolys);
            glassPolys = glassPolys == null ? List.of() : List.copyOf(glassPolys);
            outerContour = outerContour == null ? List.of() : List.copyOf(outerContour);
        }
    }

    /** Sampled outward-facing 3D host surface quad (for sloped/curved surfaces verbatim to {@code WorldSurfQuad}). */
    public record SurfaceQuad(Vec p0, Vec p1, Vec p2, Vec p3, Vec normal, double outDist) {
        public SurfaceQuad {
            Objects.requireNonNull(p0, "p0");
            Objects.requireNonNull(p1, "p1");
            Objects.requireNonNull(p2, "p2");
            Objects.requireNonNull(p3, "p3");
            Objects.requireNonNull(normal, "normal");
        }
    }

    /** Clipped 3D convex polygon lying directly on a sampled host surface quad. */
    public record ClippedPoly3D(List<Vec> vertices, Vec normal) {
        public ClippedPoly3D {
            vertices = vertices == null ? List.of() : List.copyOf(vertices);
            Objects.requireNonNull(normal, "normal");
        }
    }

    /** Complete 3D surface-clipped preview result matching {@code StickerWorldRenderer.drawClippedWindowPreview}. */
    public record ClippedSurfaceWindow(
            List<ClippedPoly3D> framePolys,
            List<ClippedPoly3D> glassPolys,
            List<UV> outerContour,
            double maxOutDist
    ) {
        public static final ClippedSurfaceWindow EMPTY =
                new ClippedSurfaceWindow(List.of(), List.of(), List.of(), Double.NEGATIVE_INFINITY);

        public ClippedSurfaceWindow {
            framePolys = framePolys == null ? List.of() : List.copyOf(framePolys);
            glassPolys = glassPolys == null ? List.of() : List.copyOf(glassPolys);
            outerContour = outerContour == null ? List.of() : List.copyOf(outerContour);
        }

        public double outlineOutwardOffset() {
            return Double.isFinite(maxOutDist) ? maxOutDist + DEFAULT_OUTLINE_BIAS : DEFAULT_OUTLINE_BIAS;
        }
    }

    /**
     * Exact corner-subdivision step count verbatim to {@code StickerWorldRenderer.java:288}:
     * {@code steps = rOut > 1e-4 ? 6 : 1}.
     */
    public static int defaultCornerSteps(WindowParams params) {
        if (params == null) return SHARP_CORNER_STEPS;
        double hw = params.width() * 0.5;
        double hh = params.height() * 0.5;
        double rOut = Math.min(params.cornerRadius(), Math.min(hw, hh));
        return rOut > CORNER_RADIUS_EPSILON ? ROUNDED_CORNER_STEPS : SHARP_CORNER_STEPS;
    }

    /** Exact translucent preview frame ARGB verbatim to {@code StickerWorldRenderer.java:295}. */
    public static int framePreviewArgb(WindowParams params) {
        Objects.requireNonNull(params, "params");
        return (0xA8 << 24) | (params.frameColorRgb() & 0xFFFFFF);
    }

    /** Exact translucent preview glass ARGB verbatim to {@code StickerWorldRenderer.java:296-297}. */
    public static int glassPreviewArgb(WindowParams params) {
        Objects.requireNonNull(params, "params");
        int gAlpha = Math.max(12, Math.min(200, Math.round(params.glassAlpha() * 170f)));
        return (gAlpha << 24) | (params.glassColorRgb() & 0xFFFFFF);
    }

    /** True when the window's glass pane exceeds the visibility threshold ({@code > 0.004f}). */
    public static boolean hasVisibleGlass(WindowParams params) {
        return params != null && params.glassAlpha() > GLASS_ALPHA_EPSILON;
    }

    /**
     * Clips an arbitrary 2D polygon against each axis-aligned host surface rectangle using exact
     * 4-half-plane Sutherland-Hodgman clipping.
     */
    public static List<Poly2D> clipPolygonToRects(Poly2D subject, List<Rect2D> hostRects) {
        if (subject == null || subject.vertexCount() < 3 || hostRects == null || hostRects.isEmpty()) {
            return List.of();
        }
        List<UV> subjectPts = subject.toUvList();
        for (int i = 0; i < subjectPts.size(); i++) {
            UV pt = subjectPts.get(i);
            if (!Double.isFinite(pt.u()) || !Double.isFinite(pt.v())) {
                return List.of();
            }
        }
        List<Poly2D> out = new ArrayList<>(hostRects.size());
        for (Rect2D rect : hostRects) {
            if (rect == null || !rect.isValid()) continue;
            List<UV> poly = subjectPts;
            poly = clipHalfPlane(poly, 1.0, 0.0, -rect.minU());
            if (poly.size() < 3) continue;
            poly = clipHalfPlane(poly, -1.0, 0.0, rect.maxU());
            if (poly.size() < 3) continue;
            poly = clipHalfPlane(poly, 0.0, 1.0, -rect.minV());
            if (poly.size() < 3) continue;
            poly = clipHalfPlane(poly, 0.0, -1.0, rect.maxV());
            poly = deduplicateLoop(poly);
            if (isNonDegenerateUv(poly)) {
                out.add(Poly2D.fromUvList(poly));
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    /** Clips the parametric window's outer frame ring against {@code hostRects} using {@link #defaultCornerSteps(WindowParams)}. */
    public static List<Poly2D> clipFrameRing(WindowParams params, List<Rect2D> hostRects) {
        return clipFrameRing(params, hostRects, defaultCornerSteps(params));
    }

    /**
     * Clips the parametric window's outer frame ring strictly against {@code hostRects}, returning
     * pairwise-disjoint CCW convex polygons covering {@code (outer \ inner) ∩ hostRect}.
     */
    public static List<Poly2D> clipFrameRing(WindowParams params, List<Rect2D> hostRects, int cornerSegments) {
        if (params == null || hostRects == null || hostRects.isEmpty()) return List.of();
        WindowLoops loops = buildLoops(params, cornerSegments);
        if (loops.thick <= FRAME_THICKNESS_EPSILON || loops.outerLoop.size() < 3) {
            return List.of();
        }
        List<Poly2D> framePolys = new ArrayList<>();
        for (Rect2D rect : hostRects) {
            if (rect == null || !rect.isValid()) continue;
            List<UV> cutPoly = clipByConvexLoop2D(rect.toUvList(), loops.outerLoop);
            if (!isNonDegenerateUv(cutPoly)) continue;
            if (loops.innerLoop == null) {
                framePolys.add(Poly2D.fromUvList(cutPoly));
                continue;
            }
            List<UV> remaining = cutPoly;
            int innerN = loops.innerLoop.size();
            for (int k = 0; k < innerN && remaining.size() >= 3; k++) {
                UV e0 = loops.innerLoop.get(k);
                UV e1 = loops.innerLoop.get((k + 1) % innerN);
                Split2D split = splitByEdge2D(remaining, e0, e1);
                List<UV> outside = deduplicateLoop(split.out);
                if (isNonDegenerateUv(outside)) {
                    framePolys.add(Poly2D.fromUvList(outside));
                }
                remaining = deduplicateLoop(split.in);
            }
        }
        return framePolys.isEmpty() ? List.of() : List.copyOf(framePolys);
    }

    /** Clips the parametric window's inner glass pane against {@code hostRects} using {@link #defaultCornerSteps(WindowParams)}. */
    public static List<Poly2D> clipGlassPane(WindowParams params, List<Rect2D> hostRects) {
        return clipGlassPane(params, hostRects, defaultCornerSteps(params));
    }

    /**
     * Clips the parametric window's inner glass pane strictly against {@code hostRects}, returning
     * CCW convex polygons covering {@code inner ∩ hostRect} when {@link #hasVisibleGlass(WindowParams)} holds.
     */
    public static List<Poly2D> clipGlassPane(WindowParams params, List<Rect2D> hostRects, int cornerSegments) {
        if (params == null || !hasVisibleGlass(params) || hostRects == null || hostRects.isEmpty()) return List.of();
        WindowLoops loops = buildLoops(params, cornerSegments);
        if (loops.innerLoop == null || loops.innerLoop.size() < 3) {
            return List.of();
        }
        List<Poly2D> glassPolys = new ArrayList<>();
        for (Rect2D rect : hostRects) {
            if (rect == null || !rect.isValid()) continue;
            List<UV> glassPoly = clipByConvexLoop2D(rect.toUvList(), loops.innerLoop);
            if (isNonDegenerateUv(glassPoly)) {
                glassPolys.add(Poly2D.fromUvList(glassPoly));
            }
        }
        return glassPolys.isEmpty() ? List.of() : List.copyOf(glassPolys);
    }

    /** Single-pass clipped frame ring, glass pane, and outer contour using {@link #defaultCornerSteps(WindowParams)}. */
    public static ClippedWindow clipWindow(WindowParams params, List<Rect2D> hostRects) {
        return clipWindow(params, hostRects, defaultCornerSteps(params));
    }

    /**
     * Single-pass clip of both frame ring and glass pane against {@code hostRects} (exact 2D counterpart of
     * {@code StickerWorldRenderer.drawClippedWindowPreview}, gating glass on {@link #hasVisibleGlass(WindowParams)}).
     */
    public static ClippedWindow clipWindow(WindowParams params, List<Rect2D> hostRects, int cornerSegments) {
        if (params == null) return ClippedWindow.EMPTY;
        WindowLoops loops = buildLoops(params, cornerSegments);
        if (hostRects == null || hostRects.isEmpty() || loops.outerLoop.size() < 3) {
            return new ClippedWindow(List.of(), List.of(), loops.rawOuterLoop);
        }
        List<Poly2D> framePolys = new ArrayList<>();
        List<Poly2D> glassPolys = new ArrayList<>();
        boolean emitFrame = loops.thick > FRAME_THICKNESS_EPSILON;
        boolean emitGlass = hasVisibleGlass(params);

        for (Rect2D rect : hostRects) {
            if (rect == null || !rect.isValid()) continue;
            List<UV> cutPoly = clipByConvexLoop2D(rect.toUvList(), loops.outerLoop);
            if (!isNonDegenerateUv(cutPoly)) continue;
            if (loops.innerLoop == null) {
                if (emitFrame) {
                    framePolys.add(Poly2D.fromUvList(cutPoly));
                }
                continue;
            }
            List<UV> glassPoly = cutPoly;
            int innerN = loops.innerLoop.size();
            for (int k = 0; k < innerN && glassPoly.size() >= 3; k++) {
                UV e0 = loops.innerLoop.get(k);
                UV e1 = loops.innerLoop.get((k + 1) % innerN);
                Split2D split = splitByEdge2D(glassPoly, e0, e1);
                if (emitFrame) {
                    List<UV> outside = deduplicateLoop(split.out);
                    if (isNonDegenerateUv(outside)) {
                        framePolys.add(Poly2D.fromUvList(outside));
                    }
                }
                glassPoly = deduplicateLoop(split.in);
            }
            if (emitGlass && isNonDegenerateUv(glassPoly)) {
                glassPolys.add(Poly2D.fromUvList(glassPoly));
            }
        }
        return new ClippedWindow(framePolys, glassPolys, loops.rawOuterLoop);
    }

    /**
     * Clips the window preview directly onto arbitrary sampled 3D host surface quads with default
     * {@link #DEFAULT_SURFACE_BIAS} and {@link #defaultCornerSteps(WindowParams)}.
     */
    public static ClippedSurfaceWindow clipToSurfaceQuads(WindowParams params, Cell anchorCell, Face facing,
                                                          List<SurfaceQuad> surfaceQuads) {
        return clipToSurfaceQuads(params, anchorCell, facing, surfaceQuads,
                DEFAULT_SURFACE_BIAS, defaultCornerSteps(params));
    }

    /**
     * Verbatim pure-Java port of {@code StickerWorldRenderer.drawClippedWindowPreview(L275-395)} for
     * arbitrary sloped/curved 3D host surface quads.
     */
    public static ClippedSurfaceWindow clipToSurfaceQuads(WindowParams params, Cell anchorCell, Face facing,
                                                          List<SurfaceQuad> surfaceQuads,
                                                          double outwardBias, int cornerSegments) {
        if (params == null || anchorCell == null || facing == null || !Double.isFinite(outwardBias)) {
            return ClippedSurfaceWindow.EMPTY;
        }
        WindowLoops loops = buildLoops(params, cornerSegments);
        if (surfaceQuads == null || surfaceQuads.isEmpty() || loops.outerLoop.size() < 3) {
            return new ClippedSurfaceWindow(List.of(), List.of(), loops.rawOuterLoop, Double.NEGATIVE_INFINITY);
        }

        Vec uAxis = StickerPlaneMath.axisU(facing);
        Vec vAxis = StickerPlaneMath.axisV(facing);
        Vec planeOrigin = StickerPlaneMath.faceCenter(anchorCell, facing);
        boolean emitFrame = loops.thick > FRAME_THICKNESS_EPSILON;
        boolean emitGlass = hasVisibleGlass(params);

        List<ClippedPoly3D> framePolys = new ArrayList<>();
        List<ClippedPoly3D> glassPolys = new ArrayList<>();
        double maxSurfOut = Double.NEGATIVE_INFINITY;

        for (SurfaceQuad sq : surfaceQuads) {
            if (!isFiniteSurfaceQuad(sq)) continue;
            maxSurfOut = Math.max(maxSurfOut, sq.outDist());
            Vec[] p = {sq.p0(), sq.p1(), sq.p2(), sq.p3()};
            List<ClipVtx3D> basePoly = new ArrayList<>(4);
            for (int i = 0; i < 4; i++) {
                Vec rel = p[i].sub(planeOrigin);
                basePoly.add(new ClipVtx3D(
                        p[i].add(sq.normal().scale(outwardBias)),
                        rel.dot(uAxis),
                        rel.dot(vAxis)));
            }

            List<ClipVtx3D> cutPoly = clipByConvexLoop3D(basePoly, loops.outerLoop);
            if (!isNonDegenerate3D(cutPoly)) continue;

            if (loops.innerLoop == null) {
                if (emitFrame) {
                    framePolys.add(toClippedPoly3D(cutPoly, sq.normal()));
                }
                continue;
            }
            List<ClipVtx3D> glassPoly = cutPoly;
            int innerN = loops.innerLoop.size();
            for (int k = 0; k < innerN && glassPoly.size() >= 3; k++) {
                UV e0 = loops.innerLoop.get(k);
                UV e1 = loops.innerLoop.get((k + 1) % innerN);
                Split3D split = splitByEdge3D(glassPoly, e0, e1);
                if (emitFrame) {
                    List<ClipVtx3D> outside = deduplicateLoop3D(split.out);
                    if (isNonDegenerate3D(outside)) {
                        framePolys.add(toClippedPoly3D(outside, sq.normal()));
                    }
                }
                glassPoly = deduplicateLoop3D(split.in);
            }
            if (emitGlass && isNonDegenerate3D(glassPoly)) {
                glassPolys.add(toClippedPoly3D(glassPoly, sq.normal()));
            }
        }
        return new ClippedSurfaceWindow(framePolys, glassPolys, loops.rawOuterLoop, maxSurfOut);
    }

    // ==================== Internal Sutherland-Hodgman Geometry ====================

    private record WindowLoops(double thick, List<UV> rawOuterLoop, List<UV> outerLoop, List<UV> innerLoop) {}

    private static WindowLoops buildLoops(WindowParams w, int cornerSegments) {
        double cx = w.offsetU();
        double cy = w.offsetV();
        double hw = w.width() * 0.5;
        double hh = w.height() * 0.5;
        double thick = Math.min(w.frameThickness(), Math.min(hw, hh));
        double rOut = Math.min(w.cornerRadius(), Math.min(hw, hh));
        double ihw = Math.max(0.0, hw - thick);
        double ihh = Math.max(0.0, hh - thick);
        double rIn = Math.max(0.0, Math.min(rOut - thick, Math.min(ihw, ihh)));
        int steps = cornerSegments > 0 ? cornerSegments : (rOut > CORNER_RADIUS_EPSILON ? ROUNDED_CORNER_STEPS : SHARP_CORNER_STEPS);

        List<UV> rawOuter = StickerPlaneMath.ensureCcw(StickerPlaneMath.sampleRoundedRect(cx, cy, hw, hh, rOut, steps));
        List<UV> outer = deduplicateLoop(rawOuter);
        List<UV> inner = (ihw > INNER_EXTENT_EPSILON && ihh > INNER_EXTENT_EPSILON)
                ? deduplicateLoop(StickerPlaneMath.ensureCcw(StickerPlaneMath.sampleRoundedRect(cx, cy, ihw, ihh, rIn, steps)))
                : null;
        if (inner != null && inner.size() < 3) {
            inner = null;
        }
        return new WindowLoops(thick, rawOuter, outer, inner);
    }

    private record Split2D(List<UV> in, List<UV> out) {}

    private static List<UV> clipHalfPlane(List<UV> in, double nx, double ny, double offset) {
        if (in.isEmpty()) return in;
        List<UV> out = new ArrayList<>(in.size() + 2);
        UV prev = in.get(in.size() - 1);
        double dp = nx * prev.u() + ny * prev.v() + offset;
        for (int i = 0; i < in.size(); i++) {
            UV cur = in.get(i);
            double dc = nx * cur.u() + ny * cur.v() + offset;
            if (dc >= -CLIP_EPSILON) {
                if (dp < -CLIP_EPSILON) {
                    out.add(lerpUv(prev, cur, clamp01(dp / (dp - dc))));
                }
                out.add(cur);
            } else if (dp >= -CLIP_EPSILON) {
                out.add(lerpUv(prev, cur, clamp01(dp / (dp - dc))));
            }
            prev = cur;
            dp = dc;
        }
        return out;
    }

    private static List<UV> clipByConvexLoop2D(List<UV> poly, List<UV> loopCcw) {
        List<UV> cur = poly;
        int m = loopCcw.size();
        for (int k = 0; k < m && cur.size() >= 3; k++) {
            UV a = loopCcw.get(k);
            UV b = loopCcw.get((k + 1) % m);
            if (Math.hypot(b.u() - a.u(), b.v() - a.v()) <= 1e-9) continue;
            cur = deduplicateLoop(splitByEdge2D(cur, a, b).in);
        }
        return cur;
    }

    private static Split2D splitByEdge2D(List<UV> poly, UV a, UV b) {
        int n = poly.size();
        if (n == 0) return new Split2D(List.of(), List.of());
        double ex = b.u() - a.u();
        double ey = b.v() - a.v();
        double len = Math.hypot(ex, ey);
        if (len <= 1e-9) {
            return new Split2D(poly, List.of());
        }
        ex /= len;
        ey /= len;
        List<UV> in = new ArrayList<>(n + 2);
        List<UV> out = new ArrayList<>(n + 2);
        for (int i = 0; i < n; i++) {
            UV p = poly.get(i);
            UV q = poly.get((i + 1) % n);
            double dp = ex * (p.v() - a.v()) - ey * (p.u() - a.u());
            double dq = ex * (q.v() - a.v()) - ey * (q.u() - a.u());
            if (dp >= -CLIP_EPSILON) in.add(p);
            if (dp <= CLIP_EPSILON) out.add(p);
            if ((dp > CLIP_EPSILON && dq < -CLIP_EPSILON) || (dp < -CLIP_EPSILON && dq > CLIP_EPSILON)) {
                UV mid = lerpUv(p, q, clamp01(dp / (dp - dq)));
                in.add(mid);
                out.add(mid);
            }
        }
        return new Split2D(in, out);
    }

    private record ClipVtx3D(Vec pos, double u, double v) {
        ClipVtx3D lerp(ClipVtx3D o, double t) {
            if (!Double.isFinite(t) || t <= 0.0) return this;
            if (t >= 1.0) return o;
            return new ClipVtx3D(
                    pos.add(o.pos.sub(pos).scale(t)),
                    u + (o.u - u) * t,
                    v + (o.v - v) * t);
        }
    }

    private record Split3D(List<ClipVtx3D> in, List<ClipVtx3D> out) {}

    private static List<ClipVtx3D> clipByConvexLoop3D(List<ClipVtx3D> poly, List<UV> loopCcw) {
        List<ClipVtx3D> cur = poly;
        int m = loopCcw.size();
        for (int k = 0; k < m && cur.size() >= 3; k++) {
            UV a = loopCcw.get(k);
            UV b = loopCcw.get((k + 1) % m);
            if (Math.hypot(b.u() - a.u(), b.v() - a.v()) <= 1e-9) continue;
            cur = deduplicateLoop3D(splitByEdge3D(cur, a, b).in);
        }
        return cur;
    }

    private static Split3D splitByEdge3D(List<ClipVtx3D> poly, UV a, UV b) {
        int n = poly.size();
        if (n == 0) return new Split3D(List.of(), List.of());
        double ex = b.u() - a.u();
        double ey = b.v() - a.v();
        double len = Math.hypot(ex, ey);
        if (len <= 1e-9) {
            return new Split3D(poly, List.of());
        }
        ex /= len;
        ey /= len;
        List<ClipVtx3D> in = new ArrayList<>(n + 2);
        List<ClipVtx3D> out = new ArrayList<>(n + 2);
        for (int i = 0; i < n; i++) {
            ClipVtx3D p = poly.get(i);
            ClipVtx3D q = poly.get((i + 1) % n);
            double dp = ex * (p.v - a.v()) - ey * (p.u - a.u());
            double dq = ex * (q.v - a.v()) - ey * (q.u - a.u());
            if (dp >= -CLIP_EPSILON) in.add(p);
            if (dp <= CLIP_EPSILON) out.add(p);
            if ((dp > CLIP_EPSILON && dq < -CLIP_EPSILON) || (dp < -CLIP_EPSILON && dq > CLIP_EPSILON)) {
                ClipVtx3D mid = p.lerp(q, clamp01(dp / (dp - dq)));
                in.add(mid);
                out.add(mid);
            }
        }
        return new Split3D(in, out);
    }

    private static ClippedPoly3D toClippedPoly3D(List<ClipVtx3D> poly, Vec normal) {
        List<Vec> verts = new ArrayList<>(poly.size());
        for (ClipVtx3D v : poly) {
            verts.add(v.pos);
        }
        return new ClippedPoly3D(verts, normal);
    }

    private static List<UV> deduplicateLoop(List<UV> pts) {
        if (pts == null || pts.isEmpty()) return List.of();
        List<UV> out = new ArrayList<>(pts.size());
        for (int i = 0; i < pts.size(); i++) {
            UV cur = pts.get(i);
            if (out.isEmpty()) {
                out.add(cur);
            } else {
                UV last = out.get(out.size() - 1);
                if (Math.hypot(cur.u() - last.u(), cur.v() - last.v()) > CLIP_EPSILON) {
                    out.add(cur);
                }
            }
        }
        if (out.size() > 1) {
            UV first = out.get(0);
            UV last = out.get(out.size() - 1);
            if (Math.hypot(first.u() - last.u(), first.v() - last.v()) <= CLIP_EPSILON) {
                out.remove(out.size() - 1);
            }
        }
        return out;
    }

    private static List<ClipVtx3D> deduplicateLoop3D(List<ClipVtx3D> pts) {
        if (pts == null || pts.isEmpty()) return List.of();
        List<ClipVtx3D> out = new ArrayList<>(pts.size());
        for (int i = 0; i < pts.size(); i++) {
            ClipVtx3D cur = pts.get(i);
            if (out.isEmpty()) {
                out.add(cur);
            } else {
                ClipVtx3D last = out.get(out.size() - 1);
                if (Math.hypot(cur.u - last.u, cur.v - last.v) > CLIP_EPSILON) {
                    out.add(cur);
                }
            }
        }
        if (out.size() > 1) {
            ClipVtx3D first = out.get(0);
            ClipVtx3D last = out.get(out.size() - 1);
            if (Math.hypot(first.u - last.u, first.v - last.v) <= CLIP_EPSILON) {
                out.remove(out.size() - 1);
            }
        }
        return out;
    }

    private static boolean isNonDegenerateUv(List<UV> poly) {
        int n = poly.size();
        if (n < 3) return false;
        double area2 = 0.0;
        for (int i = 0; i < n; i++) {
            UV a = poly.get(i);
            UV b = poly.get((i + 1) % n);
            area2 += a.u() * b.v() - b.u() * a.v();
        }
        return Double.isFinite(area2) && Math.abs(area2) * 0.5 > MIN_POLYGON_AREA;
    }

    private static boolean isNonDegenerate3D(List<ClipVtx3D> poly) {
        int n = poly.size();
        if (n < 3) return false;
        double area2 = 0.0;
        for (int i = 0; i < n; i++) {
            ClipVtx3D a = poly.get(i);
            ClipVtx3D b = poly.get((i + 1) % n);
            area2 += a.u * b.v - b.u * a.v;
        }
        return Double.isFinite(area2) && Math.abs(area2) * 0.5 > MIN_POLYGON_AREA;
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    private static boolean isFiniteSurfaceQuad(SurfaceQuad sq) {
        return sq != null
                && Double.isFinite(sq.outDist())
                && isFiniteVec(sq.p0())
                && isFiniteVec(sq.p1())
                && isFiniteVec(sq.p2())
                && isFiniteVec(sq.p3())
                && isFiniteVec(sq.normal());
    }

    private static UV lerpUv(UV a, UV b, double t) {
        if (!Double.isFinite(t) || t <= 0.0) return a;
        if (t >= 1.0) return b;
        return new UV(a.u() + (b.u() - a.u()) * t, a.v() + (b.v() - a.v()) * t);
    }

    private static double clamp01(double t) {
        if (!Double.isFinite(t)) return 0.0;
        return Math.max(0.0, Math.min(1.0, t));
    }
}
