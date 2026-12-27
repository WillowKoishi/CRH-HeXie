package willow.train.hexie.traincontrol.customconsole;

import java.util.List;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleMeshLibrary.DeskTriangle;

/**
 * Pure-Java raw-mesh triangle raycaster and singularity-free face-normal orthonormal frame math.
 *
 * <p>Zero pre-authored attachment surfaces: controls follow the exact hit point and outward face
 * normal of ANY triangle on built-in desks OR imported custom models.</p>
 */
public final class CustomConsoleMeshRaycaster {
    private static final double EPS = 1e-8;

    public record MeshHit(Vec pos, Vec normal, double distance, DeskTriangle triangle) {}

    /**
     * Right-handed orthonormal basis anchored at a surface point:
     * <ul>
     *   <li>{@code tangent}: right axis (+X of control &amp; DMI)</li>
     *   <li>{@code normal}: outward surface normal (+Y of handle/button, +Z outward face of DMI)</li>
     *   <li>{@code bitangent}: forward-toward-driver axis (+Z of handle/button, -Y down of DMI)</li>
     * </ul>
     */
    public record SurfaceFrame(Vec pos, Vec tangent, Vec normal, Vec bitangent) {
        /**
         * Transform matrix for handles/switches/buttons whose OBJ has {@code +Y = up along normal},
         * {@code +X = right}, {@code +Z = toward driver}.
         */
        public Mat4 controlTransform(double scale) {
            double s = Math.max(0.05, scale);
            return new Mat4(new double[]{
                    tangent.x() * s,   tangent.y() * s,   tangent.z() * s,   0.0,
                    normal.x() * s,    normal.y() * s,    normal.z() * s,    0.0,
                    bitangent.x() * s, bitangent.y() * s, bitangent.z() * s, 0.0,
                    pos.x(),           pos.y(),           pos.z(),           1.0
            });
        }

        /**
         * Transform matrix for DMI housings ({@code lkc_x_2000s.obj}) whose screen faces {@code +Z},
         * screen top is {@code +Y}, and screen right is {@code +X}: maps {@code X -> tangent},
         * {@code Y -> -bitangent} (up along panel slope), {@code Z -> normal} (outward).
         */
        public Mat4 dmiTransform(double scale) {
            double s = Math.max(0.05, scale);
            Vec up = new Vec(-bitangent.x(), -bitangent.y(), -bitangent.z());
            return new Mat4(new double[]{
                    tangent.x() * s, tangent.y() * s, tangent.z() * s, 0.0,
                    up.x() * s,      up.y() * s,      up.z() * s,      0.0,
                    normal.x() * s,  normal.y() * s,  normal.z() * s,  0.0,
                    pos.x(),         pos.y(),         pos.z(),         1.0
            });
        }
    }

    private CustomConsoleMeshRaycaster() {}

    /**
     * Builds a singularity-free right-handed surface frame from {@code (pos, normal, spinDeg)}.
     *
     * <p>Guarantees {@code det([tangent, normal, bitangent]) = +1} and smooth orientation across
     * horizontal desks ({@code N=(0,1,0)}), sloped hoods ({@code N=(0,0.5,0.866)}), angled side wings,
     * and vertical walls ({@code N=(0,0,1)}).</p>
     */
    public static SurfaceFrame frameFromNormal(Vec pos, Vec rawNormal, double spinDeg) {
        Vec n = normalizeOrDefault(rawNormal, new Vec(0, 1, 0));
        // For sloped/angled/vertical panels (|ny| < 0.95), keep tangent strictly horizontal (tangent.y == 0)
        // using worldUp x n = (nz, 0, -nx), so DMIs & controls on angled wings (e.g. CRH2A) never roll sideways!
        // For flat horizontal tabletops (|ny| >= 0.95), align +bitangent toward driver (+Z).
        Vec baseT;
        if (Math.abs(n.y()) < 0.95) {
            baseT = normalizeOrDefault(new Vec(n.z(), 0.0, -n.x()), new Vec(1, 0, 0));
        } else {
            baseT = normalizeOrDefault(n.cross(new Vec(0, 0, 1)), new Vec(1, 0, 0));
        }
        Vec baseB = normalizeOrDefault(baseT.cross(n), new Vec(0, 0, 1));

        if (Math.abs(spinDeg) < 1e-6) {
            return new SurfaceFrame(pos, baseT, n, baseB);
        }
        double rad = Math.toRadians(spinDeg);
        double c = Math.cos(rad), s = Math.sin(rad);
        Vec t = new Vec(
                baseT.x() * c + baseB.x() * s,
                baseT.y() * c + baseB.y() * s,
                baseT.z() * c + baseB.z() * s);
        Vec b = new Vec(
                -baseT.x() * s + baseB.x() * c,
                -baseT.y() * s + baseB.y() * c,
                -baseT.z() * s + baseB.z() * c);
        return new SurfaceFrame(pos, normalizeOrDefault(t, baseT), n, normalizeOrDefault(b, baseB));
    }

    /**
     * Exact Möller–Trumbore ray intersection against raw desk triangles in console-local NORTH space.
     * Flips hit normal if the camera hits the back side of a thin single-sided sheet so controls always
     * face toward the user.
     */
    public static MeshHit raycast(Vec rayOrigin, Vec rayDir, List<DeskTriangle> triangles, double maxDist) {
        if (rayOrigin == null || rayDir == null || triangles == null || triangles.isEmpty()) {
            return null;
        }
        Vec dir = normalizeOrDefault(rayDir, new Vec(0, -1, 0));
        double bestDist = maxDist;
        DeskTriangle bestTri = null;
        Vec bestNormal = null;

        for (DeskTriangle tri : triangles) {
            Vec e1 = tri.b().subtract(tri.a());
            Vec e2 = tri.c().subtract(tri.a());
            Vec h = dir.cross(e2);
            double det = e1.dot(h);
            if (Math.abs(det) < EPS) continue;
            double invDet = 1.0 / det;
            Vec s = rayOrigin.subtract(tri.a());
            double u = invDet * s.dot(h);
            if (u < -1e-5 || u > 1.0 + 1e-5) continue;
            Vec q = s.cross(e1);
            double v = invDet * dir.dot(q);
            if (v < -1e-5 || u + v > 1.0 + 1e-5) continue;
            double t = invDet * e2.dot(q);
            if (t > 1e-4 && t < bestDist) {
                bestDist = t;
                bestTri = tri;
                Vec n = tri.normal();
                if (n.dot(dir) > 0.0) {
                    n = new Vec(-n.x(), -n.y(), -n.z());
                }
                bestNormal = n;
            }
        }
        if (bestTri == null) return null;
        Vec hitPos = new Vec(
                rayOrigin.x() + dir.x() * bestDist,
                rayOrigin.y() + dir.y() * bestDist,
                rayOrigin.z() + dir.z() * bestDist);
        return new MeshHit(hitPos, normalizeOrDefault(bestNormal, new Vec(0, 1, 0)), bestDist, bestTri);
    }

    /**
     * Snaps an existing point to the nearest point on any triangle of {@code triangles} (used when
     * switching desk styles so placed controls stay attached to the new desk shell).
     */
    public static MeshHit nearestSurfacePoint(Vec point, List<DeskTriangle> triangles) {
        if (point == null || triangles == null || triangles.isEmpty()) return null;
        double bestDistSq = Double.POSITIVE_INFINITY;
        Vec bestPos = null;
        DeskTriangle bestTri = null;
        for (DeskTriangle tri : triangles) {
            Vec closest = closestPointOnTriangle(point, tri.a(), tri.b(), tri.c());
            double dSq = closest.subtract(point).lengthSquared();
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                bestPos = closest;
                bestTri = tri;
            }
        }
        if (bestTri == null) return null;
        return new MeshHit(bestPos, bestTri.normal(), Math.sqrt(bestDistSq), bestTri);
    }

    /** Exact Ericson closest-point-on-triangle algorithm. */
    static Vec closestPointOnTriangle(Vec p, Vec a, Vec b, Vec c) {
        Vec ab = b.subtract(a);
        Vec ac = c.subtract(a);
        Vec ap = p.subtract(a);
        double d1 = ab.dot(ap), d2 = ac.dot(ap);
        if (d1 <= 0.0 && d2 <= 0.0) return a;

        Vec bp = p.subtract(b);
        double d3 = ab.dot(bp), d4 = ac.dot(bp);
        if (d3 >= 0.0 && d4 <= d3) return b;

        double vc = d1 * d4 - d3 * d2;
        if (vc <= 0.0 && d1 >= 0.0 && d3 <= 0.0) {
            double v = d1 / (d1 - d3);
            return new Vec(a.x() + ab.x() * v, a.y() + ab.y() * v, a.z() + ab.z() * v);
        }

        Vec cp = p.subtract(c);
        double d5 = ab.dot(cp), d6 = ac.dot(cp);
        if (d6 >= 0.0 && d5 <= d6) return c;

        double vb = d5 * d2 - d1 * d6;
        if (vb <= 0.0 && d2 >= 0.0 && d6 <= 0.0) {
            double w = d2 / (d2 - d6);
            return new Vec(a.x() + ac.x() * w, a.y() + ac.y() * w, a.z() + ac.z() * w);
        }

        double va = d3 * d6 - d5 * d4;
        if (va <= 0.0 && (d4 - d3) >= 0.0 && (d5 - d6) >= 0.0) {
            double w = (d4 - d3) / ((d4 - d3) + (d5 - d6));
            Vec bc = c.subtract(b);
            return new Vec(b.x() + bc.x() * w, b.y() + bc.y() * w, b.z() + bc.z() * w);
        }

        double denom = 1.0 / (va + vb + vc);
        double v = vb * denom;
        double w = vc * denom;
        return new Vec(
                a.x() + ab.x() * v + ac.x() * w,
                a.y() + ab.y() * v + ac.y() * w,
                a.z() + ab.z() * v + ac.z() * w);
    }

    private static Vec normalizeOrDefault(Vec v, Vec fallback) {
        if (v == null) return fallback;
        double len = v.length();
        if (!Double.isFinite(len) || len < 1e-8) return fallback;
        return new Vec(v.x() / len, v.y() / len, v.z() / len);
    }
}
