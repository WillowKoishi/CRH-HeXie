package willow.train.hexie.traincontrol.customconsole;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig.ControlKind;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig.PlacedControl;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleMeshLibrary.DeskTriangle;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleMeshRaycaster.SurfaceFrame;

/**
 * Pure-Java automatic DMI cutout builder performing exact **3D 6-plane box CSG subtraction**
 * against the physical housing volume of {@code lkc_x_2000s.obj} ({@code 0.340m × 0.290m × 0.174m})
 * on BOTH built-in desk shells AND imported custom desk meshes.
 *
 * <p>Because every intersecting triangle is clipped against ALL 6 planes ({@code ±u, ±v, -depth..+front})
 * in DMI-local space with exact 3D position and UV interpolation, ONLY the exact footprint occupied by the
 * recessed DMI casing is removed — surrounding panel portions, tabletops, hoods, and back walls outside
 * the 3D housing volume remain 100% intact with zero whole-face deletion.</p>
 */
public final class CustomConsoleCutoutBuilder {
    /** Inner opening half-width tucked 3 mm inside the 0.170 m outer bezel flange so there is zero light leak. */
    public static final double DMI_HOLE_HALF_W = 0.167;
    /** Inner opening half-height tucked 3 mm inside the 0.145 m outer bezel flange. */
    public static final double DMI_HOLE_HALF_H = 0.142;
    /** Automatic recess cavity depth behind the mounting surface (matches lkc_x_2000s back depth 0.174 m). */
    public static final double DMI_CAVITY_DEPTH = 0.170;
    /** Tight front slab clearance catching only coplanar/flush mounting triangles without slicing overhangs in front. */
    public static final double DMI_FRONT_CLEARANCE = 0.008;

    private record CutVolume(
            Vec origin,
            Vec right,
            Vec up,
            Vec normal,
            double halfW,
            double halfH,
            double depth,
            double frontClearance
    ) {
        static CutVolume fromDmi(PlacedControl dmi) {
            SurfaceFrame frame = CustomConsoleMeshRaycaster.frameFromNormal(dmi.pos(), dmi.normal(), dmi.rotDeg());
            Vec up = new Vec(-frame.bitangent().x(), -frame.bitangent().y(), -frame.bitangent().z());
            double s = dmi.scale();
            return new CutVolume(
                    dmi.pos(),
                    frame.tangent(),
                    up,
                    frame.normal(),
                    DMI_HOLE_HALF_W * s,
                    DMI_HOLE_HALF_H * s,
                    DMI_CAVITY_DEPTH * s,
                    DMI_FRONT_CLEARANCE * s);
        }

        Vec toLocal(Vec p) {
            Vec d = p.subtract(origin);
            return new Vec(d.dot(right), d.dot(up), d.dot(normal));
        }
    }

    private record PolyVert(Vec pos, double u, double v, double lu, double lv, double lw) {
        double coord(int axis) {
            return switch (axis) {
                case 0 -> lu;
                case 1 -> lv;
                default -> lw;
            };
        }

        static PolyVert lerp(PolyVert a, PolyVert b, double t) {
            return new PolyVert(
                    new Vec(
                            a.pos.x() + (b.pos.x() - a.pos.x()) * t,
                            a.pos.y() + (b.pos.y() - a.pos.y()) * t,
                            a.pos.z() + (b.pos.z() - a.pos.z()) * t),
                    a.u + (b.u - a.u) * t,
                    a.v + (b.v - a.v) * t,
                    a.lu + (b.lu - a.lu) * t,
                    a.lv + (b.lv - a.lv) * t,
                    a.lw + (b.lw - a.lw) * t);
        }
    }

    private CustomConsoleCutoutBuilder() {}

    /**
     * Carves all DMI controls in {@code config} out of {@code sourceTriangles} (in NORTH console space)
     * via exact 3D 6-plane box subtraction and returns the resulting triangles in NORTH space.
     */
    public static List<DeskTriangle> carveDmiCutouts(List<DeskTriangle> sourceTriangles, CustomConsoleConfig config) {
        if (sourceTriangles == null || sourceTriangles.isEmpty()) return List.of();
        List<CutVolume> cuts = collectDmiCuts(config);
        if (cuts.isEmpty()) return sourceTriangles;

        List<DeskTriangle> current = sourceTriangles;
        for (CutVolume cut : cuts) {
            List<DeskTriangle> next = new ArrayList<>(current.size() + 32);
            for (DeskTriangle tri : current) {
                subtractCutFromTriangle(tri, cut, next);
            }
            current = next;
        }
        return current;
    }

    /**
     * Builds a ready-to-submit API-6 Channel C {@link ProceduralMeshSpec} oriented to {@code facing}
     * (around block center {@code (0.5, y, 0.5)}).
     */
    public static ProceduralMeshSpec buildDeskProceduralMesh(
            String geometryId, long revision, boolean diskCacheable,
            List<DeskTriangle> northSpaceTriangles, Face facing) {
        Mat4 orient = ControlSurface.orientMatrix(facing);
        List<ProceduralMeshSpec.Tri> out = new ArrayList<>(northSpaceTriangles.size());
        int fid = 1;
        for (DeskTriangle t : northSpaceTriangles) {
            Vec a = orient.transformPosition(t.a());
            Vec b = orient.transformPosition(t.b());
            Vec c = orient.transformPosition(t.c());
            Vec n = orient.transformNormal(t.normal());
            out.add(new ProceduralMeshSpec.Tri(
                    fid++,
                    a.x(), a.y(), a.z(), n.x(), n.y(), n.z(), t.au(), t.av(),
                    b.x(), b.y(), b.z(), n.x(), n.y(), n.z(), t.bu(), t.bv(),
                    c.x(), c.y(), c.z(), n.x(), n.y(), n.z(), t.cu(), t.cv(),
                    t.materialId(), t.argb(), t.translucent()));
        }
        return new ProceduralMeshSpec(geometryId, revision, out, diskCacheable);
    }

    private static List<CutVolume> collectDmiCuts(CustomConsoleConfig config) {
        if (config == null || config.controls().isEmpty()) return List.of();
        List<CutVolume> cuts = new ArrayList<>();
        for (PlacedControl ctrl : config.controls()) {
            if (ctrl.kind() == ControlKind.DMI) {
                cuts.add(CutVolume.fromDmi(ctrl));
            }
        }
        return cuts;
    }

    /**
     * Exact 3D box subtraction {@code tri \ ([-halfW, +halfW] × [-halfH, +halfH] × [-depth, +frontClearance])}.
     * Splits the triangle sequentially across all 6 half-planes so every piece outside ANY face of the
     * DMI housing box is preserved verbatim with exact interpolated 3D vertices and UVs.
     */
    private static void subtractCutFromTriangle(DeskTriangle tri, CutVolume cut, List<DeskTriangle> out) {
        Vec la = cut.toLocal(tri.a());
        Vec lb = cut.toLocal(tri.b());
        Vec lc = cut.toLocal(tri.c());

        // Fast 3D broadphase AABB rejection in DMI-local space
        double minW = Math.min(la.z(), Math.min(lb.z(), lc.z()));
        double maxW = Math.max(la.z(), Math.max(lb.z(), lc.z()));
        if (maxW <= -cut.depth() + 1e-6 || minW >= cut.frontClearance() - 1e-6) {
            out.add(tri);
            return;
        }
        double minU = Math.min(la.x(), Math.min(lb.x(), lc.x()));
        double maxU = Math.max(la.x(), Math.max(lb.x(), lc.x()));
        if (maxU <= -cut.halfW() + 1e-6 || minU >= cut.halfW() - 1e-6) {
            out.add(tri);
            return;
        }
        double minV = Math.min(la.y(), Math.min(lb.y(), lc.y()));
        double maxV = Math.max(la.y(), Math.max(lb.y(), lc.y()));
        if (maxV <= -cut.halfH() + 1e-6 || minV >= cut.halfH() - 1e-6) {
            out.add(tri);
            return;
        }

        List<PolyVert> poly = List.of(
                new PolyVert(tri.a(), tri.au(), tri.av(), la.x(), la.y(), la.z()),
                new PolyVert(tri.b(), tri.bu(), tri.bv(), lb.x(), lb.y(), lb.z()),
                new PolyVert(tri.c(), tri.cu(), tri.cv(), lc.x(), lc.y(), lc.z())
        );

        // 1. Depth axis (lw): preserve everything strictly in front of +frontClearance or behind -depth!
        List<PolyVert> slab = poly;
        if (maxW > cut.frontClearance() + 1e-6) {
            emitPolygon(clipHalfPlane(slab, 2, cut.frontClearance(), true), tri, out); // lw >= +front
            slab = clipHalfPlane(slab, 2, cut.frontClearance(), false);                // lw <= +front
            if (slab.size() < 3) return;
        }
        if (minW < -cut.depth() - 1e-6) {
            emitPolygon(clipHalfPlane(slab, 2, -cut.depth(), false), tri, out);        // lw <= -depth
            slab = clipHalfPlane(slab, 2, -cut.depth(), true);                         // lw >= -depth
            if (slab.size() < 3) return;
        }

        // 2. Width axis (lu): preserve left & right outside strips
        emitPolygon(clipHalfPlane(slab, 0, -cut.halfW(), false), tri, out);            // lu <= -halfW
        List<PolyVert> remRight = clipHalfPlane(slab, 0, -cut.halfW(), true);          // lu >= -halfW
        if (remRight.size() < 3) return;

        emitPolygon(clipHalfPlane(remRight, 0, cut.halfW(), true), tri, out);          // lu >= +halfW
        List<PolyVert> centerBand = clipHalfPlane(remRight, 0, cut.halfW(), false);    // -halfW <= lu <= +halfW
        if (centerBand.size() < 3) return;

        // 3. Height axis (lv): preserve bottom & top outside strips; discard strict interior of the 3D box!
        emitPolygon(clipHalfPlane(centerBand, 1, -cut.halfH(), false), tri, out);      // lv <= -halfH
        emitPolygon(clipHalfPlane(centerBand, 1, cut.halfH(), true), tri, out);        // lv >= +halfH
    }

    /**
     * Clips a convex polygon against {@code coord >= threshold} ({@code keepGreater = true})
     * or {@code coord <= threshold} ({@code keepGreater = false}), interpolating exact 3D position, UV, and local coords.
     */
    private static List<PolyVert> clipHalfPlane(
            List<PolyVert> poly, int axis, double threshold, boolean keepGreater) {
        int n = poly.size();
        if (n < 3) return List.of();
        List<PolyVert> out = new ArrayList<>(n + 1);
        PolyVert prev = poly.get(n - 1);
        double prevVal = prev.coord(axis);
        boolean prevIn = keepGreater ? (prevVal >= threshold - 1e-7) : (prevVal <= threshold + 1e-7);

        for (int i = 0; i < n; i++) {
            PolyVert cur = poly.get(i);
            double curVal = cur.coord(axis);
            boolean curIn = keepGreater ? (curVal >= threshold - 1e-7) : (curVal <= threshold + 1e-7);

            if (curIn != prevIn) {
                double denom = curVal - prevVal;
                double t = Math.abs(denom) < 1e-10 ? 0.5 : Math.max(0.0, Math.min(1.0, (threshold - prevVal) / denom));
                out.add(PolyVert.lerp(prev, cur, t));
            }
            if (curIn) {
                out.add(cur);
            }
            prev = cur;
            prevVal = curVal;
            prevIn = curIn;
        }
        return out;
    }

    private static void emitPolygon(List<PolyVert> poly, DeskTriangle template, List<DeskTriangle> out) {
        if (poly.size() < 3) return;
        PolyVert v0 = poly.get(0);
        for (int i = 1; i + 1 < poly.size(); i++) {
            PolyVert v1 = poly.get(i);
            PolyVert v2 = poly.get(i + 1);
            double areaSq = v1.pos.subtract(v0.pos).cross(v2.pos.subtract(v0.pos)).lengthSquared();
            if (areaSq < 1e-12) continue;
            out.add(new DeskTriangle(
                    v0.pos, v0.u, v0.v,
                    v1.pos, v1.u, v1.v,
                    v2.pos, v2.u, v2.v,
                    template.normal(), template.materialId(), template.argb(), template.translucent()));
        }
    }
}
