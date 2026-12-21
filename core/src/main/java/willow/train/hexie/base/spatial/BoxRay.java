package willow.train.hexie.base.spatial;

import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * One ray for repeated box tests in the same coordinate system. Each query reuses its
 * slab interval and the three direction reciprocals. Keep it local to a single pick.
 */
public final class BoxRay implements AabbTree.RayTest {
    private static final double PARALLEL_EPSILON = 1e-12;
    public record BoxHit(double t, Face face) {}

    private final Vec origin, direction;
    private final double invX, invY, invZ;
    private double enter, exit;
    private Face face;

    public BoxRay(Vec origin, Vec direction) {
        this.origin = origin;
        this.direction = direction;
        invX = reciprocal(direction.x());
        invY = reciprocal(direction.y());
        invZ = reciprocal(direction.z());
    }

    private static double reciprocal(double value) {
        return Math.abs(value) < PARALLEL_EPSILON ? 0.0 : 1.0 / value;
    }

    public Vec origin() { return origin; }
    public Vec direction() { return direction; }

    public Vec point(double t) {
        return origin.add(direction.scale(t));
    }

    /** Closed bounds, including a ray starting on a face and pointing out. */
    @Override
    public double entry(AABB box, double limit) {
        if (!clip(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())
                || exit < 0 || enter > limit) return Double.POSITIVE_INFINITY;
        return Math.max(0.0, enter);
    }

    /** Body picking also needs a face and ignores a ray merely leaving its starting surface. */
    public BoxHit intersect(AABB box, double limit) {
        return clip(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()) ? hit(limit) : null;
    }

    public BoxHit intersect(Cell cell, double limit) {
        return clip(cell.x(), cell.y(), cell.z(), cell.x() + 1.0, cell.y() + 1.0, cell.z() + 1.0) ? hit(limit) : null;
    }

    private BoxHit hit(double limit) {
        if (exit < 0 || (enter < 0 && exit == 0) || enter > limit) return null;
        if (enter < 0 || face == null) face = faceOpposingDirection(direction.x(), direction.y(), direction.z());
        return new BoxHit(Math.max(0.0, enter), face);
    }

    private boolean clip(double x0, double y0, double z0, double x1, double y1, double z1) {
        enter = Double.NEGATIVE_INFINITY;
        exit = Double.POSITIVE_INFINITY;
        face = null;
        return slab(origin.x(), invX, x0, x1, Face.WEST, Face.EAST)
                && slab(origin.y(), invY, y0, y1, Face.DOWN, Face.UP)
                && slab(origin.z(), invZ, z0, z1, Face.NORTH, Face.SOUTH);
    }

    // Strict comparison retains X, then Y, then Z at edge and corner ties.
    private boolean slab(double origin, double inverse, double low, double high, Face minFace, Face maxFace) {
        if (inverse == 0.0) return origin >= low && origin <= high;
        double a = (low - origin) * inverse;
        double b = (high - origin) * inverse;
        if (!Double.isFinite(a) || !Double.isFinite(b)) return false;
        double near = Math.min(a, b);
        if (near > enter) {
            enter = near;
            face = a > b ? maxFace : minFace;
        }
        exit = Math.min(exit, Math.max(a, b));
        return enter <= exit;
    }

    private static Face faceOpposingDirection(double dx, double dy, double dz) {
        double ax = Math.abs(dx);
        double ay = Math.abs(dy);
        double az = Math.abs(dz);
        if (ax >= ay && ax >= az) {
            return dx > 0.0 ? Face.WEST : Face.EAST;
        }
        if (ay >= az) {
            return dy > 0.0 ? Face.DOWN : Face.UP;
        }
        return dz > 0.0 ? Face.NORTH : Face.SOUTH;
    }
}
