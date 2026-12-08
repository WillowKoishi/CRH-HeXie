package willow.train.hexie.base.picking;

import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;

/** Pure-Java ray with rigid inverse transform and exact Möller–Trumbore triangle intersection. */
public record SurfaceRay(Vec origin, Vec direction) {
    public record Intersection(double distance, double b, double c) {}

    public SurfaceRay local(Pose pose) {
        var q = pose.rotation();
        var inverse = new Quat(-q.x(), -q.y(), -q.z(), q.w());
        return new SurfaceRay(inverse.rotate(origin.subtract(pose.position())), inverse.rotate(direction));
    }

    public static double dot(Vec a, Vec b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    public Intersection hit(Vec a, Vec b, Vec c, double reach) {
        var e1 = b.subtract(a);
        var e2 = c.subtract(a);
        var h = direction.cross(e2);
        double det = dot(e1, h);
        if (det <= 1e-12) return null;
        var relative = origin.subtract(a);
        double u = dot(relative, h) / det;
        var q = relative.cross(e1);
        double v = dot(direction, q) / det;
        double t = dot(e2, q) / det;
        if (u < -1e-9 || v < -1e-9 || u + v > 1 + 1e-9 || t < 0 || t > reach) return null;
        u = MathClamp.clamp(u, 0.0, 1.0);
        return new Intersection(t, u, MathClamp.clamp(v, 0.0, 1.0 - u));
    }
}
