package willow.train.hexie.custom.freeplace;

import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Vec;

/** Rack coordinates before the free-place pose. The passenger looks from -Z towards the wall at +Z. */
public final class LuggageRack {
    public static final double DECK = RackProfile.DECK;
    public static final double SIZE = 5.75 / 16;

    private LuggageRack() {}

    public static AABB bounds(RackProfile profile) { return profile.bounds(); }

    /** Bottom centre and tilt of a rigid stack. At a fold, the stack bridges the two
     * contact points instead of sitting halfway through the raised edge. */
    public record Slot(double y, double z, double tilt, double size) {
        public AABB box(boolean left) {
            double half = size * .5;
            double x = centerX(left), dz = half * Math.cos(tilt), dy = half * Math.sin(tilt);
            return new AABB(x - half, y - dy, z - dz,
                    x + half, y + dy + size * Math.cos(tilt), z + dz + size * Math.sin(tilt));
        }
    }

    public static Slot slot(RackProfile profile) {
        double maxSine = Math.sin(Math.toRadians(profile.angle()));
        double size = Math.min(SIZE, (profile.depth() - .052) / (1 + maxSine));
        double d = (profile.depth() + maxSine * size) * .5;
        double half = size / 2;
        double back = profile.rise(d - half), front = profile.rise(d + half);
        double tilt = Math.atan2(front - back, size);
        return new Slot(DECK + (back + front) / 2 + .002, 1 - d, tilt, size);
    }

    public static double centerX(boolean left) {
        return left ? .75 : .25;
    }

    public static String contents(FreePlaceCellData data, boolean left) {
        return left ? data.leftCargo() : data.rightCargo();
    }

    public static FreePlaceCellData replace(FreePlaceCellData data, boolean left, String encoded) {
        return left ? data.withCargo(encoded, data.rightCargo()) : data.withCargo(data.leftCargo(), encoded);
    }

    /** Same inverse as the renderer, including non-cardinal yaw, roll and sub-block offsets. */
    public static boolean leftAt(FreePlaceConfig pose, Vec cellHit) {
        Vec relative = cellHit.subtract(new Vec(.5 + pose.offsetX(), .5 + pose.offsetY(), .5 + pose.offsetZ()));
        return pose.rotationQuat().conjugate().rotate(relative).x() >= -1e-7;
    }

    /** Contents are pickable, never extra collision for a walking passenger. */
    public static AABB itemBounds(FreePlaceConfig pose, boolean left) {
        return pose.transformedBounds(slot(pose.rackProfile()).box(left));
    }

    public static boolean canHit(FreePlaceConfig pose, FreePlaceCellData data, Vec hit) {
        return contains(pose.selectionBounds(), hit)
                || (!data.leftCargo().isEmpty() && contains(itemBounds(pose, true), hit))
                || (!data.rightCargo().isEmpty() && contains(itemBounds(pose, false), hit));
    }

    private static boolean contains(AABB box, Vec p) {
        // MC block use sends three floats relative to the owning cell.
        double epsilon = 1e-4;
        return p.x() >= box.minX() - epsilon && p.x() <= box.maxX() + epsilon
                && p.y() >= box.minY() - epsilon && p.y() <= box.maxY() + epsilon
                && p.z() >= box.minZ() - epsilon && p.z() <= box.maxZ() + epsilon;
    }
}
