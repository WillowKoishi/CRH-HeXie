package willow.train.hexie.base.math;

import java.util.Objects;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/** Turn north-facing block geometry about the horizontal centre (0.5, y, 0.5) of the block. */
public final class BlockRotation {
    private BlockRotation() {}

    public static Vec rotate(Vec point, Face facing) {
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(facing, "facing");
        double x = point.x() - 0.5;
        double z = point.z() - 0.5;
        return switch (facing) {
            case EAST -> new Vec(0.5 - z, point.y(), 0.5 + x);
            case SOUTH -> new Vec(0.5 - x, point.y(), 0.5 - z);
            case WEST -> new Vec(0.5 + z, point.y(), 0.5 - x);
            default -> point;
        };
    }

    /** Preserves normalized min <= max after horizontal 90-degree rotation. */
    public static AABB rotate(AABB box, Face facing) {
        Objects.requireNonNull(box, "box");
        Vec a = rotate(box.min(), facing);
        Vec b = rotate(box.max(), facing);
        return new AABB(
                new Vec(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z())),
                new Vec(Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z())));
    }
}
