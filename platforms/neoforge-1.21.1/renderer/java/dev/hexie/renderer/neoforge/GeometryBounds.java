package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Bounds;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import net.minecraft.world.phys.AABB;

/** Accumulate a group without allocating a box and a union for each vertex or block. */
final class GeometryBounds {
    private double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
    private double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;

    void include(Vec p) {
        include(p.x(), p.y(), p.z(), p.x(), p.y(), p.z());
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
            AABB b = transformBox(new AABB(lo.x(), lo.y(), lo.z(), hi.x(), hi.y(), hi.z()), pose);
            include(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
        }
    }

    Bounds bounds() {
        return minX > maxX ? null : new Bounds(new Vec(minX, minY, minZ), new Vec(maxX, maxY, maxZ));
    }

    AABB box() {
        return minX > maxX ? null : new AABB(minX, minY, minZ, maxX, maxY, maxZ);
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
