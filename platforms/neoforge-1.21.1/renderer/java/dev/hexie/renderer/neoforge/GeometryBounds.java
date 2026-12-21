package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Bounds;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Triangle;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.DeformedTriangles;
import java.util.List;
import net.minecraft.world.phys.AABB;

/** Accumulate a group without allocating a box and a union for each vertex or block. */
final class GeometryBounds {
    private double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
    private double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;

    void clear() {
        minX = minY = minZ = Double.POSITIVE_INFINITY;
        maxX = maxY = maxZ = Double.NEGATIVE_INFINITY;
    }

    boolean isEmpty() { return minX > maxX; }
    double centerX() { return (minX + maxX) * 0.5; }
    double centerY() { return (minY + maxY) * 0.5; }
    double centerZ() { return (minZ + maxZ) * 0.5; }

    double radius() {
        double x = (maxX - minX) * 0.5, y = (maxY - minY) * 0.5, z = (maxZ - minZ) * 0.5;
        return Math.sqrt(x*x + y*y + z*z);
    }

    void include(Vec p) {
        include(p.x(), p.y(), p.z());
    }

    void include(double x, double y, double z) {
        include(x, y, z, x, y, z);
    }

    private void include(double x0, double y0, double z0, double x1, double y1, double z1) {
        minX = Math.min(minX, x0); minY = Math.min(minY, y0); minZ = Math.min(minZ, z0);
        maxX = Math.max(maxX, x1); maxY = Math.max(maxY, y1); maxZ = Math.max(maxZ, z1);
    }

    void include(Bounds bounds, Pose pose) {
        Vec lo = bounds.low(), hi = bounds.high();
        if (pose.isLinearIdentity()) {
            Vec t = pose.translation();
            include(lo.x() + t.x(), lo.y() + t.y(), lo.z() + t.z(),
                    hi.x() + t.x(), hi.y() + t.y(), hi.z() + t.z());
        } else {
            AABB b = transformBox(box(bounds), pose);
            include(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
        }
    }

    Bounds bounds() {
        return isEmpty() ? null : new Bounds(new Vec(minX, minY, minZ), new Vec(maxX, maxY, maxZ));
    }

    AABB box() {
        return isEmpty() ? null : new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    // A flexing gangway can extend past its rest shape. Use this frame's complete
    // positions before deciding whether the dynamic vertex upload is needed.
    static Bounds triangles(List<Triangle> triangles) {
        if (triangles instanceof DeformedTriangles sample) return sample.bounds();
        var box = new GeometryBounds();
        for (int i = 0, size = triangles.size(); i < size; i++) {
            Triangle t = triangles.get(i);
            box.include(t.a());
            box.include(t.b());
            box.include(t.c());
        }
        return box.bounds();
    }

    static AABB box(Bounds bounds) {
        Vec low = bounds.low(), high = bounds.high();
        return new AABB(low.x(), low.y(), low.z(), high.x(), high.y(), high.z());
    }

    static double intervalDistance(double value, double low, double high) {
        if (value < low) return low - value;
        if (value > high) return value - high;
        return 0.0;
    }

    /** Faces on the window boundary still cast shadows. */
    static boolean overlaps(AABB box, AABB window) {
        return box.maxX >= window.minX && box.minX <= window.maxX
                && box.maxY >= window.minY && box.minY <= window.maxY
                && box.maxZ >= window.minZ && box.minZ <= window.maxZ;
    }

    private static double extreme(AABB b, double x, double y, double z, boolean low) {
        return x * ((x >= 0) == low ? b.minX : b.maxX)
                + y * ((y >= 0) == low ? b.minY : b.maxY)
                + z * ((z >= 0) == low ? b.minZ : b.maxZ);
    }

    static AABB transformBox(AABB b, Pose pose) {
        if (pose == Pose.IDENTITY) return b;
        Vec t = pose.translation();
        if (pose.isLinearIdentity()) return b.move(t.x(), t.y(), t.z());
        var m = pose.toLinearMatrix();
        return new AABB(
                t.x() + extreme(b, m.c00(), m.c01(), m.c02(), true),
                t.y() + extreme(b, m.c10(), m.c11(), m.c12(), true),
                t.z() + extreme(b, m.c20(), m.c21(), m.c22(), true),
                t.x() + extreme(b, m.c00(), m.c01(), m.c02(), false),
                t.y() + extreme(b, m.c10(), m.c11(), m.c12(), false),
                t.z() + extreme(b, m.c20(), m.c21(), m.c22(), false));
    }
}
