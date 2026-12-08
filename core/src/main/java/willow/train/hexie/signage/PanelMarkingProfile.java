package willow.train.hexie.signage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.render.VectorTextSurface;

/**
 * Pure-Java exterior marking surface geometry, curved depth profiling ({@code D3-07}), and style
 * profiles for CRH2A, CRH1A, and 25G DC600V modular panels (exact Ref {@code CRH2PanelBlock},
 * {@code CRH1PanelBlock}, {@code Carriage25GPanelBlock}, {@code SignTextRenderer.verticalOnly}, and
 * {@code MarkingGroups}).
 */
public enum PanelMarkingProfile {
    CRH2A(PanelMarkingStyle.EMU_3, SignTypography.EMU_DARK, 0.0, true, new double[]{1.0}),
    CRH1A(PanelMarkingStyle.EMU_3, SignTypography.EMU_DARK, 2.0 / 16.0, true, new double[]{0.0, 7.9 / 16.0, 1.0, 2.0}),
    CARRIAGE25G(PanelMarkingStyle.SERIES_25, SignTypography.RED, 0.0, false, new double[0]);

    /** Minimum vertical strip count matching {@code SignTextRenderer.verticalOnly} ({@code rows() = 4}). */
    public static final int DEFAULT_VERTICAL_SUBDIVISIONS = 4;

    private static final double EPS = 1e-6;
    private static final double MESH_KINK_MERGE_Y = 0.005;
    private static final int MAX_MESH_BREAKS = 24;

    private final PanelMarkingStyle defaultStyle;
    private final int defaultColor;
    private final double harmonyOffsetY;
    private final boolean curved;
    private final double[] kinkHeights;

    PanelMarkingProfile(PanelMarkingStyle defaultStyle, int defaultColor, double harmonyOffsetY,
                        boolean curved, double[] kinkHeights) {
        this.defaultStyle = defaultStyle;
        this.defaultColor = defaultColor;
        this.harmonyOffsetY = harmonyOffsetY;
        this.curved = curved;
        this.kinkHeights = kinkHeights;
    }

    public PanelMarkingStyle defaultStyle() { return defaultStyle; }
    public int defaultColor() { return defaultColor; }
    public double harmonyOffsetY() { return harmonyOffsetY; }

    /** {@code true} for curved/sloped CRH1A &amp; CRH2A shells; {@code false} for flat 25G sheet panels. */
    public boolean isCurved() { return curved; }

    /** Returns a copy of exact analytical piecewise kink heights in panel-local meters. */
    public double[] kinkHeights() { return kinkHeights.clone(); }

    /** Reference exterior local-Z depth at {@code y = 1.0} (matches {@code CRH1PanelBlock/CRH2PanelBlock.markingDepth()}). */
    public double markingDepth() {
        return markingDepth(1.0);
    }

    /** Exact exterior surface local-Z depth at {@code localY} matching original authored profiles verbatim. */
    public double markingDepth(double localY) {
        return switch (this) {
            case CRH1A -> {
                double h = Math.max(0.0, Math.min(32.0, localY * 16.0));
                if (h <= 7.9) yield (0.6 + 2.0 * h / 7.9) / 16.0;
                if (h <= 16.0) yield (2.6 - 0.1 * (h - 7.9) / 8.1) / 16.0;
                yield (2.5 - 0.7 * (h - 16.0) / 16.0) / 16.0;
            }
            case CARRIAGE25G -> 1.0 / 16.0;
            case CRH2A -> 3.0 / 16.0 - Math.max(0.0, localY - 1.0) * 0.025;
        };
    }

    /**
     * Samples the front-most exterior surface local-Z depth at {@code (localX, localY)} from
     * authored part mesh triangles supplied via {@link PartTriangleSource}, falling back cleanly to
     * {@link #markingDepth(double)} if no mesh or covering exterior triangle is available.
     */
    public double sampleDepth(double localX, double localY,
                              PartTriangleSource triangleSource, String modelId, String materialId) {
        if (triangleSource != null && modelId != null && !modelId.isBlank()) {
            List<PartTriangleSource.TriangleVertex> verts = triangleSource.trianglesFor(modelId, materialId);
            if (verts != null && verts.size() >= 3) {
                double sampled = sampleExteriorTriangleZ(verts, localX, localY);
                if (Double.isFinite(sampled)) {
                    return sampled;
                }
            }
        }
        return markingDepth(localY);
    }

    /**
     * Builds the vertical depth profile for a {@link VectorTextSurface} spanning panel-local heights
     * {@code [minY, maxY]} with outward clearance {@code proudOffset} ({@code D3-07}).
     *
     * <p>For curved profiles ({@link #CRH1A}, {@link #CRH2A}), emits {@code >= 4} uniform vertical
     * subdivisions PLUS every exact piecewise kink height strictly inside {@code (minY, maxY)}.
     * Each sample carries normalized {@code vFrac} in {@code [0, 1]} ({@code 0.0} = top {@code maxY},
     * {@code 1.0} = bottom {@code minY}) and {@code localDepthZ = markingDepth(y) + proudOffset}.
     */
    public List<VectorTextSurface.DepthSample> buildVerticalDepthProfile(
            double minY, double maxY, double proudOffset) {
        return buildVerticalDepthProfile(minY, maxY, proudOffset, 0.0);
    }

    /**
     * Overload of {@link #buildVerticalDepthProfile(double, double, double)} allowing callers that
     * position the surface's {@code localPose} at {@code z = referenceDepthZ} to express each sample
     * as relative offset {@code markingDepth(y) + proudOffset - referenceDepthZ}.
     */
    public List<VectorTextSurface.DepthSample> buildVerticalDepthProfile(
            double minY, double maxY, double proudOffset, double referenceDepthZ) {
        double safeMinY = Double.isFinite(minY) ? minY : 0.0;
        double safeMaxY = Double.isFinite(maxY) ? maxY : safeMinY;
        double safeProud = Double.isFinite(proudOffset) ? proudOffset : 0.0;
        double safeRefZ = Double.isFinite(referenceDepthZ) ? referenceDepthZ : 0.0;
        if (safeMaxY < safeMinY) {
            double tmp = safeMinY;
            safeMinY = safeMaxY;
            safeMaxY = tmp;
        }
        double spanY = safeMaxY - safeMinY;
        if (!curved || spanY <= EPS) {
            double topZ = markingDepth(safeMaxY) + safeProud - safeRefZ;
            double botZ = markingDepth(safeMinY) + safeProud - safeRefZ;
            return List.of(
                    new VectorTextSurface.DepthSample(0.0, topZ),
                    new VectorTextSurface.DepthSample(1.0, botZ));
        }
        List<Double> sampleVs = collectAnalyticalSampleVs(safeMinY, safeMaxY, spanY);
        List<VectorTextSurface.DepthSample> out = new ArrayList<>(sampleVs.size());
        for (double v : sampleVs) {
            double y = safeMaxY - v * spanY;
            double z = markingDepth(y) + safeProud - safeRefZ;
            out.add(new VectorTextSurface.DepthSample(v, z));
        }
        return List.copyOf(out);
    }

    /**
     * Mesh-aware vertical depth profile builder backed by {@link PartTriangleSource} ({@code D3-07}).
     * Queries authored panel mesh triangles at horizontal slice {@code sampleX} and merges mesh
     * slope breaks with the profile's analytical kinks and {@code >= 4} uniform subdivisions;
     * falls back cleanly to {@link #buildVerticalDepthProfile(double, double, double)} when the
     * triangle source has no mesh for {@code (modelId, materialId)}.
     */
    public List<VectorTextSurface.DepthSample> buildVerticalDepthProfile(
            double minY, double maxY, double proudOffset,
            PartTriangleSource triangleSource, String modelId, String materialId, double sampleX) {
        return buildVerticalDepthProfile(minY, maxY, proudOffset, 0.0,
                triangleSource, modelId, materialId, sampleX);
    }

    /**
     * Full mesh-aware vertical depth profile builder with explicit {@code referenceDepthZ}.
     */
    public List<VectorTextSurface.DepthSample> buildVerticalDepthProfile(
            double minY, double maxY, double proudOffset, double referenceDepthZ,
            PartTriangleSource triangleSource, String modelId, String materialId, double sampleX) {
        List<PartTriangleSource.TriangleVertex> verts =
                (triangleSource != null && modelId != null && !modelId.isBlank())
                        ? triangleSource.trianglesFor(modelId, materialId)
                        : List.of();
        if (verts == null || verts.size() < 3 || !Double.isFinite(sampleX)) {
            return buildVerticalDepthProfile(minY, maxY, proudOffset, referenceDepthZ);
        }

        double safeMinY = Double.isFinite(minY) ? minY : 0.0;
        double safeMaxY = Double.isFinite(maxY) ? maxY : safeMinY;
        double safeProud = Double.isFinite(proudOffset) ? proudOffset : 0.0;
        double safeRefZ = Double.isFinite(referenceDepthZ) ? referenceDepthZ : 0.0;
        if (safeMaxY < safeMinY) {
            double tmp = safeMinY;
            safeMinY = safeMaxY;
            safeMaxY = tmp;
        }
        double spanY = safeMaxY - safeMinY;
        if (spanY <= EPS) {
            double sampled = sampleExteriorTriangleZ(verts, sampleX, safeMaxY);
            double z = (Double.isFinite(sampled) ? sampled : markingDepth(safeMaxY)) + safeProud - safeRefZ;
            return List.of(
                    new VectorTextSurface.DepthSample(0.0, z),
                    new VectorTextSurface.DepthSample(1.0, z));
        }

        List<Double> rawVs = new ArrayList<>(DEFAULT_VERTICAL_SUBDIVISIONS + kinkHeights.length + 10);
        for (int i = 0; i <= DEFAULT_VERTICAL_SUBDIVISIONS; i++) {
            rawVs.add((double) i / DEFAULT_VERTICAL_SUBDIVISIONS);
        }
        for (double kinkY : kinkHeights) {
            if (kinkY > safeMinY + EPS && kinkY < safeMaxY - EPS) {
                rawVs.add((safeMaxY - kinkY) / spanY);
            }
        }
        collectMeshBreakVs(verts, sampleX, safeMinY, safeMaxY, spanY, rawVs);
        List<Double> sortedVs = dedupeAndClampVs(rawVs);

        List<VectorTextSurface.DepthSample> out = new ArrayList<>(sortedVs.size());
        for (double v : sortedVs) {
            double y = safeMaxY - v * spanY;
            double sampled = sampleExteriorTriangleZ(verts, sampleX, y);
            double depth = Double.isFinite(sampled) ? sampled : markingDepth(y);
            out.add(new VectorTextSurface.DepthSample(v, depth + safeProud - safeRefZ));
        }
        return List.copyOf(out);
    }

    private List<Double> collectAnalyticalSampleVs(double minY, double maxY, double spanY) {
        List<Double> rawVs = new ArrayList<>(DEFAULT_VERTICAL_SUBDIVISIONS + kinkHeights.length + 2);
        for (int i = 0; i <= DEFAULT_VERTICAL_SUBDIVISIONS; i++) {
            rawVs.add((double) i / DEFAULT_VERTICAL_SUBDIVISIONS);
        }
        for (double kinkY : kinkHeights) {
            if (kinkY > minY + EPS && kinkY < maxY - EPS) {
                rawVs.add((maxY - kinkY) / spanY);
            }
        }
        return dedupeAndClampVs(rawVs);
    }

    private static List<Double> dedupeAndClampVs(List<Double> rawVs) {
        Collections.sort(rawVs);
        List<Double> out = new ArrayList<>(rawVs.size());
        double prev = -1.0;
        for (double raw : rawVs) {
            double v = Math.max(0.0, Math.min(1.0, raw));
            if (prev < 0.0 || v - prev > EPS) {
                out.add(v);
                prev = v;
            }
        }
        if (out.isEmpty()) {
            out.add(0.0);
            out.add(1.0);
        } else {
            if (out.get(0) > EPS) {
                out.add(0, 0.0);
            } else {
                out.set(0, 0.0);
            }
            int last = out.size() - 1;
            if (out.get(last) < 1.0 - EPS) {
                out.add(1.0);
            } else {
                out.set(last, 1.0);
            }
        }
        return out;
    }

    private static void collectMeshBreakVs(List<PartTriangleSource.TriangleVertex> verts, double sampleX,
                                           double minY, double maxY, double spanY, List<Double> outVs) {
        List<Double> meshYs = new ArrayList<>();
        for (int i = 0; i + 2 < verts.size(); i += 3) {
            PartTriangleSource.TriangleVertex a = verts.get(i);
            PartTriangleSource.TriangleVertex b = verts.get(i + 1);
            PartTriangleSource.TriangleVertex c = verts.get(i + 2);
            if (!isOutwardExteriorTriangle(a, b, c)) continue;
            double triMinX = Math.min(a.pos().x(), Math.min(b.pos().x(), c.pos().x()));
            double triMaxX = Math.max(a.pos().x(), Math.max(b.pos().x(), c.pos().x()));
            if (sampleX < triMinX - EPS || sampleX > triMaxX + EPS) continue;
            addIfInsideY(a.pos().y(), minY, maxY, meshYs);
            addIfInsideY(b.pos().y(), minY, maxY, meshYs);
            addIfInsideY(c.pos().y(), minY, maxY, meshYs);
        }
        if (meshYs.isEmpty()) return;
        Collections.sort(meshYs);
        double lastAddedY = Double.NEGATIVE_INFINITY;
        int added = 0;
        for (double y : meshYs) {
            if (y - lastAddedY >= MESH_KINK_MERGE_Y) {
                outVs.add((maxY - y) / spanY);
                lastAddedY = y;
                if (++added >= MAX_MESH_BREAKS) break;
            }
        }
    }

    private static void addIfInsideY(double y, double minY, double maxY, List<Double> out) {
        if (Double.isFinite(y) && y > minY + EPS && y < maxY - EPS) {
            out.add(y);
        }
    }

    private static boolean isOutwardExteriorTriangle(
            PartTriangleSource.TriangleVertex a,
            PartTriangleSource.TriangleVertex b,
            PartTriangleSource.TriangleVertex c) {
        Vec pa = a.pos(), pb = b.pos(), pc = c.pos();
        double detXY = (pb.x() - pa.x()) * (pc.y() - pa.y()) - (pb.y() - pa.y()) * (pc.x() - pa.x());
        if (Math.abs(detXY) < 1e-12) return false;
        double avgNz = (a.normal().z() + b.normal().z() + c.normal().z()) / 3.0;
        return avgNz > 1e-4 || (Math.abs(avgNz) <= 1e-4 && detXY > 0.0);
    }

    /** Projects exterior-facing (+Z) triangles onto XY and returns maximum interpolated Z covering {@code (x, y)}. */
    private static double sampleExteriorTriangleZ(
            List<PartTriangleSource.TriangleVertex> verts, double x, double y) {
        double bestZ = Double.NEGATIVE_INFINITY;
        boolean hit = false;
        for (int i = 0; i + 2 < verts.size(); i += 3) {
            PartTriangleSource.TriangleVertex a = verts.get(i);
            PartTriangleSource.TriangleVertex b = verts.get(i + 1);
            PartTriangleSource.TriangleVertex c = verts.get(i + 2);
            Vec pa = a.pos(), pb = b.pos(), pc = c.pos();
            double abx = pb.x() - pa.x();
            double aby = pb.y() - pa.y();
            double acx = pc.x() - pa.x();
            double acy = pc.y() - pa.y();
            double detXY = abx * acy - aby * acx;
            if (Math.abs(detXY) < 1e-12) continue;
            double avgNz = (a.normal().z() + b.normal().z() + c.normal().z()) / 3.0;
            if (avgNz < -1e-4 || (avgNz <= 1e-4 && detXY <= 0.0)) continue;

            double triMinX = Math.min(pa.x(), Math.min(pb.x(), pc.x()));
            double triMaxX = Math.max(pa.x(), Math.max(pb.x(), pc.x()));
            if (x < triMinX - EPS || x > triMaxX + EPS) continue;
            double triMinY = Math.min(pa.y(), Math.min(pb.y(), pc.y()));
            double triMaxY = Math.max(pa.y(), Math.max(pb.y(), pc.y()));
            if (y < triMinY - EPS || y > triMaxY + EPS) continue;

            double px = x - pa.x();
            double py = y - pa.y();
            double u = (px * acy - py * acx) / detXY;
            double v = (abx * py - aby * px) / detXY;
            double w = 1.0 - u - v;
            if (u >= -EPS && v >= -EPS && w >= -EPS) {
                double z = w * pa.z() + u * pb.z() + v * pc.z();
                if (Double.isFinite(z) && z > bestZ) {
                    bestZ = z;
                    hit = true;
                }
            }
        }
        return hit ? bestZ : Double.NaN;
    }

    public static PanelMarkingProfile inferFromModelName(String modelName) {
        if (modelName != null && modelName.startsWith("crh1a_")) return CRH1A;
        if (modelName != null && modelName.startsWith("carriage25g_")) return CARRIAGE25G;
        return CRH2A;
    }
}
