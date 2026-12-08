package willow.train.hexie.custom.sticker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java facing-plane coordinate math, 16x16 precision grid snapping, edge-distance calculation,
 * rounded-rectangle contour generation, and ray-plane intersection for Free Sticker gizmos.
 */
public final class StickerPlaneMath {
    private StickerPlaneMath() {}

    public record UV(double u, double v) {}

    public record PrecisionSnap(float snappedOffsetU, float snappedOffsetV,
                                int leftPx, int rightPx, int topPx, int bottomPx) {}

    public static Vec axisU(Face facing) {
        return StickerData.axisU(facing);
    }

    public static Vec axisV(Face facing) {
        return StickerData.axisV(facing);
    }

    public static Vec outward(Face facing) {
        return StickerData.faceNormal(facing);
    }

    public static Vec faceCenter(Cell pos, Face facing) {
        Vec n = outward(facing);
        return new Vec(pos.x() + 0.5 + n.x() * 0.5, pos.y() + 0.5 + n.y() * 0.5, pos.z() + 0.5 + n.z() * 0.5);
    }

    public static Vec unproject(Cell anchorPos, Face facing, double u, double v, double outwardOffset) {
        return faceCenter(anchorPos, facing)
                .add(axisU(facing).scale(u))
                .add(axisV(facing).scale(v))
                .add(outward(facing).scale(outwardOffset));
    }

    public static UV project(Cell anchorPos, Face facing, Vec worldPoint) {
        Vec delta = worldPoint.sub(faceCenter(anchorPos, facing));
        return new UV(delta.dot(axisU(facing)), delta.dot(axisV(facing)));
    }

    /** Intersects a world ray with the anchor block's facing plane (returns null if parallel or behind). */
    public static UV intersectPlane(Cell anchorPos, Face facing, Vec rayOrigin, Vec rayDir) {
        return intersectPlane(anchorPos, facing, 0.0, rayOrigin, rayDir);
    }

    /**
     * Intersects a world ray with the anchor block's facing plane shifted by {@code outwardOffset}
     * along {@link #outward(Face)} (returns null if parallel, behind, or non-finite).
     */
    public static UV intersectPlane(Cell anchorPos, Face facing, double outwardOffset, Vec rayOrigin, Vec rayDir) {
        if (anchorPos == null || facing == null || rayOrigin == null || rayDir == null
                || !Double.isFinite(outwardOffset)
                || !isFiniteVec(rayOrigin) || !isFiniteVec(rayDir)) {
            return null;
        }
        Vec n = outward(facing);
        double denom = rayDir.dot(n);
        if (!Double.isFinite(denom) || Math.abs(denom) < 1e-7) return null;
        Vec fc = faceCenter(anchorPos, facing).add(n.scale(outwardOffset));
        double t = fc.sub(rayOrigin).dot(n) / denom;
        if (!Double.isFinite(t) || t < 0d) return null;
        Vec rel = rayOrigin.add(rayDir.scale(t)).sub(fc);
        double u = rel.dot(axisU(facing));
        double v = rel.dot(axisV(facing));
        if (!Double.isFinite(u) || !Double.isFinite(v)) return null;
        return new UV(u, v);
    }

    private static boolean isFiniteVec(Vec v) {
        return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    /** Snaps a hit point on a block face to the 16x16 pixel grid and computes edge distances in 1/16 blocks. */
    public static PrecisionSnap snap16(Cell pos, Face facing, Vec hitWorld, float width, float height) {
        UV raw = project(pos, facing, hitWorld);
        int su = Math.max(0, Math.min(16, (int) Math.round((raw.u() + 0.5) * 16.0)));
        int sv = Math.max(0, Math.min(16, (int) Math.round((raw.v() + 0.5) * 16.0)));
        float offU = su / 16.0f - 0.5f;
        float offV = sv / 16.0f - 0.5f;
        int leftPx = Math.round((offU - width * 0.5f + 0.5f) * 16.0f);
        int rightPx = Math.round((0.5f - (offU + width * 0.5f)) * 16.0f);
        int bottomPx = Math.round((offV - height * 0.5f + 0.5f) * 16.0f);
        int topPx = Math.round((0.5f - (offV + height * 0.5f)) * 16.0f);
        return new PrecisionSnap(offU, offV, leftPx, rightPx, topPx, bottomPx);
    }

    /** Generates a CCW rounded-rectangle loop with {@code 4 * (stepsPerCorner + 1)} vertices. */
    public static List<UV> sampleRoundedRect(double cx, double cy, double hw, double hh, double radius, int stepsPerCorner) {
        double cr = Math.max(0.0, Math.min(radius, Math.min(hw, hh)));
        int steps = Math.max(1, stepsPerCorner);
        List<UV> pts = new ArrayList<>(4 * (steps + 1));
        double[] ccx = {cx + hw - cr, cx + hw - cr, cx - hw + cr, cx - hw + cr};
        double[] ccy = {cy - hh + cr, cy + hh - cr, cy + hh - cr, cy - hh + cr};
        double[] startAng = {-Math.PI * 0.5, 0.0, Math.PI * 0.5, Math.PI};
        for (int c = 0; c < 4; c++) {
            for (int i = 0; i <= steps; i++) {
                double a = startAng[c] + (Math.PI * 0.5) * i / steps;
                pts.add(new UV(ccx[c] + Math.cos(a) * cr, ccy[c] + Math.sin(a) * cr));
            }
        }
        return pts;
    }

    /** Ensures a 2D UV loop is wound counter-clockwise (signed shoelace area {@code >= 0}). */
    public static List<UV> ensureCcw(List<UV> pts) {
        if (pts == null || pts.size() < 3) return pts == null ? List.of() : pts;
        double area2 = 0.0;
        int n = pts.size();
        for (int i = 0; i < n; i++) {
            UV a = pts.get(i);
            UV b = pts.get((i + 1) % n);
            area2 += a.u() * b.v() - b.u() * a.v();
        }
        if (area2 >= 0.0) return pts;
        List<UV> rev = new ArrayList<>(pts);
        Collections.reverse(rev);
        return rev;
    }
}
