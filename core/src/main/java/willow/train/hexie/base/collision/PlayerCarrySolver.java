package willow.train.hexie.base.collision;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java carriage standing/carrying math faithfully preserving original HeXie's {@code CarriagePlayerSupport}:
 * - World contact inflate {@code 1e-5}; carriage contact inflate {@code 0.05} transforming all 8 box corners to local.
 * - World sweep block-hit detach threshold {@code 1e-12} (squared distance).
 * - 5-point feet floor probe: {@code radius = max(0, width * 0.5 - 0.015)}, ray {@code +0.08 -> -0.16}, {@code normal.y > 0.5}.
 * - Gangway transfer preserving {@code previousLocal} across adjacent carriage frames.
 */
public final class PlayerCarrySolver {
    public static final double WORLD_TOUCH_INFLATE = 1.0e-5;
    public static final double CARRIAGE_TOUCH_INFLATE = 0.05;
    public static final double WORLD_HIT_EPSILON_SQ = 1.0e-12;
    public static final double CARRIED_WORLD_BLOCK_DETACH_SQ = 0.02 * 0.02;
    public static final double FLOOR_PROBE_INSET = 0.015;
    public static final double FLOOR_PROBE_START_Y = 0.08;
    public static final double FLOOR_PROBE_END_Y = -0.16;
    public static final double FLOOR_NORMAL_MIN_Y = 0.5;

    private PlayerCarrySolver() {}

    public record CarryStepResult(Vec newWorldPos, Vec newVelocity, boolean detachedByWorldHit) {}

    /**
     * Advance a carried player across one carriage frame step, sweeping against real world blocks so a fast
     * carriage cannot push the player through a world wall, and rotating horizontal momentum with the curve.
     */
    public static CarryStepResult advanceCarriedPlayer(SupportFrame previousFrame, SupportFrame nextFrame,
                                                       Vec localPos, Vec currentWorldPos, Vec currentVelocity,
                                                       Function<Vec, Vec> worldSweepCollider) {
        return advanceCarriedPlayer(previousFrame, nextFrame, localPos, currentWorldPos, currentVelocity,
                worldSweepCollider, WORLD_HIT_EPSILON_SQ);
    }

    /**
     * Advance a carried player across one carriage frame step with a configurable squared residual
     * detach threshold (e.g. {@link #CARRIED_WORLD_BLOCK_DETACH_SQ} while floor-supported on a carriage).
     */
    public static CarryStepResult advanceCarriedPlayer(SupportFrame previousFrame, SupportFrame nextFrame,
                                                       Vec localPos, Vec currentWorldPos, Vec currentVelocity,
                                                       Function<Vec, Vec> worldSweepCollider,
                                                       double detachResidualSq) {
        Objects.requireNonNull(previousFrame, "previousFrame");
        Objects.requireNonNull(nextFrame, "nextFrame");
        Objects.requireNonNull(localPos, "localPos");
        Objects.requireNonNull(currentWorldPos, "currentWorldPos");
        Objects.requireNonNull(currentVelocity, "currentVelocity");
        Objects.requireNonNull(worldSweepCollider, "worldSweepCollider");

        if (nextFrame.equals(previousFrame)) {
            return new CarryStepResult(currentWorldPos, currentVelocity, false);
        }
        double thresholdSq = Double.isFinite(detachResidualSq) && detachResidualSq >= 0.0
                ? detachResidualSq
                : WORLD_HIT_EPSILON_SQ;
        Vec carried = nextFrame.world(localPos);
        Vec displacement = carried.subtract(currentWorldPos);
        Vec allowed = worldSweepCollider.apply(displacement);
        Vec residual = allowed.subtract(displacement);
        boolean worldHit = residual.x() * residual.x() + residual.y() * residual.y() + residual.z() * residual.z()
                > thresholdSq;
        Vec resolvedPos = worldHit ? currentWorldPos.add(allowed) : carried;
        Vec rotatedVelocity = worldHit ? currentVelocity : nextFrame.rotateHorizontalFrom(previousFrame, currentVelocity);
        return new CarryStepResult(resolvedPos, rotatedVelocity, worldHit);
    }

    /** Project player's own resolved world-space movement delta into carriage-local coordinates. */
    public static Vec integrateLocalDisplacement(Vec currentLocal, SupportFrame frame, Vec worldDisplacement) {
        double lenSq = worldDisplacement.x() * worldDisplacement.x()
                + worldDisplacement.y() * worldDisplacement.y()
                + worldDisplacement.z() * worldDisplacement.z();
        if (lenSq == 0.0) return currentLocal;
        return currentLocal.add(new Vec(
                dot(worldDisplacement, frame.x()),
                dot(worldDisplacement, frame.y()),
                dot(worldDisplacement, frame.z())));
    }

    /** Gangway handoff: express {@code oldPreviousLocal} from {@code previousFrame0} in {@code nextFrame0}. */
    public static Vec transferPreviousLocal(SupportFrame previousFrame0, SupportFrame nextFrame0, Vec oldPreviousLocal) {
        return nextFrame0.local(previousFrame0.world(oldPreviousLocal));
    }

    /** Transform all 8 corners of an inflated world bounding box into carriage-local space and compute its tight AABB. */
    public static AABB localBoundsForTouch(AABB worldBounds, SupportFrame frame) {
        AABB box = AabbCollisionSolver.inflate(worldBounds, CARRIAGE_TOUCH_INFLATE);
        double[] xs = {box.min().x(), box.max().x()};
        double[] ys = {box.min().y(), box.max().y()};
        double[] zs = {box.min().z(), box.max().z()};
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (double x : xs) {
            for (double y : ys) {
                for (double z : zs) {
                    Vec p = frame.local(new Vec(x, y, z));
                    if (p.x() < minX) minX = p.x();
                    if (p.y() < minY) minY = p.y();
                    if (p.z() < minZ) minZ = p.z();
                    if (p.x() > maxX) maxX = p.x();
                    if (p.y() > maxY) maxY = p.y();
                    if (p.z() > maxZ) maxZ = p.z();
                }
            }
        }
        return new AABB(new Vec(minX, minY, minZ), new Vec(maxX, maxY, maxZ));
    }

    public static boolean touchesCarriage(AABB worldBounds, SupportFrame frame, CollisionProvider localCollider) {
        AABB localBox = localBoundsForTouch(worldBounds, frame);
        List<AABB> shapes = localCollider.collectCollisionBoxes(localBox);
        for (AABB shape : shapes) {
            if (AabbCollisionSolver.intersects(shape, localBox)) return true;
        }
        return false;
    }

    /**
     * Five-point feet-only floor probe matching original {@code CarriagePlayerSupport.hasFloor}:
     * center + 4 corners at {@code radius = max(0, width * 0.5 - 0.015)}, probing from {@code +0.08} to {@code -0.16}
     * and accepting only surfaces whose world-space normal has {@code y > 0.5}.
     */
    public static boolean hasFloor(Vec feetWorld, double entityWidth, SupportFrame frame,
                                   CollisionProvider localCollider) {
        double radius = Math.max(0.0, entityWidth * 0.5 - FLOOR_PROBE_INSET);
        Vec localFeet = frame.local(feetWorld);
        for (int i = 0; i < 5; i++) {
            double ox = i == 0 ? 0.0 : (i <= 2 ? -radius : radius);
            double oz = i == 0 ? 0.0 : (i % 2 == 0 ? -radius : radius);
            Vec start = new Vec(localFeet.x() + ox, localFeet.y() + FLOOR_PROBE_START_Y, localFeet.z() + oz);
            Vec end = new Vec(localFeet.x() + ox, localFeet.y() + FLOOR_PROBE_END_Y, localFeet.z() + oz);
            AABB probeBox = new AABB(
                    new Vec(Math.min(start.x(), end.x()), Math.min(start.y(), end.y()), Math.min(start.z(), end.z())),
                    new Vec(Math.max(start.x(), end.x()), Math.max(start.y(), end.y()), Math.max(start.z(), end.z())));
            for (AABB shape : localCollider.collectCollisionBoxes(probeBox)) {
                Vec hitNormalLocal = rayEntryNormal(start, end, shape);
                if (hitNormalLocal != null) {
                    if (hitNormalLocal.y() > FLOOR_NORMAL_MIN_Y
                            || frame.rotateVectorToWorld(hitNormalLocal).y() > FLOOR_NORMAL_MIN_Y) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Segment-AABB entry normal (returns null if segment starts inside or misses box). */
    private static Vec rayEntryNormal(Vec start, Vec end, AABB box) {
        if (start.x() > box.min().x() && start.x() < box.max().x()
                && start.y() > box.min().y() && start.y() < box.max().y()
                && start.z() > box.min().z() && start.z() < box.max().z()) {
            return null; // Inside box -> !hit.isInside() rejects
        }
        double dx = end.x() - start.x();
        double dy = end.y() - start.y();
        double dz = end.z() - start.z();
        double tMin = 0.0;
        double tMax = 1.0;
        int hitAxis = -1;
        double hitSign = 0.0;

        double[] s = {start.x(), start.y(), start.z()};
        double[] d = {dx, dy, dz};
        double[] lo = {box.min().x(), box.min().y(), box.min().z()};
        double[] hi = {box.max().x(), box.max().y(), box.max().z()};

        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(d[axis]) < 1.0e-12) {
                if (s[axis] < lo[axis] || s[axis] > hi[axis]) return null;
            } else {
                double inv = 1.0 / d[axis];
                double t1 = (lo[axis] - s[axis]) * inv;
                double t2 = (hi[axis] - s[axis]) * inv;
                double sign = -1.0;
                if (t1 > t2) {
                    double tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                    sign = 1.0;
                }
                if (t1 > tMin) {
                    tMin = t1;
                    hitAxis = axis;
                    hitSign = sign;
                }
                if (t2 < tMax) tMax = t2;
                if (tMin > tMax) return null;
            }
        }
        if (hitAxis < 0) return null;
        return switch (hitAxis) {
            case 0 -> new Vec(hitSign, 0, 0);
            case 1 -> new Vec(0, hitSign, 0);
            default -> new Vec(0, 0, hitSign);
        };
    }

    private static double dot(Vec a, Vec b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }
}
