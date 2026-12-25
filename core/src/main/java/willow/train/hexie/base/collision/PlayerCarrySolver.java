package willow.train.hexie.base.collision;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import willow.train.hexie.base.math.Quat;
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

    @FunctionalInterface
    public interface WorldSweep {
        Vec clip(Vec startFeet, Vec displacement);
    }

    /**
     * Follow the same local foot point throughout a turn. Translation is swept continuously,
     * so speed alone never requires per-block steps. Subdivide only when replacing the arc by
     * its chord could move the feet by more than 1/128 of a block. Always finish a clear path
     * at the exact projected foot point, without integrating round-off into the anchor.
     */
    public static Vec sweepCarriedFeet(SupportFrame previous, SupportFrame next, Vec local,
                                       Vec startFeet, WorldSweep world) {
        Vec target = next.world(local);
        double trace = previous.x().dot(next.x()) + previous.y().dot(next.y()) + previous.z().dot(next.z());
        double bend = 1.0 - Math.sqrt(Math.max(0.0, (1.0 + trace) * 0.25));
        final double tolerance = 1.0 / 128.0;
        if (bend <= 0 || bend * bend * local.lengthSquared() <= tolerance * tolerance) {
            return sweepSegment(world, startFeet, target);
        }
        int steps = Math.min(8, (int) Math.ceil(Math.sqrt(local.length() * bend / tolerance)));
        Quat a = Quat.fromBasis(previous.x(), previous.y(), previous.z());
        Quat b = Quat.fromBasis(next.x(), next.y(), next.z());
        Vec translation = next.origin().subtract(previous.origin());
        Vec feet = startFeet;
        for (int i = 1; i < steps; i++) {
            double t = (double) i / steps;
            Vec point = previous.origin().add(translation.scale(t)).add(a.slerp(b, t).rotate(local));
            feet = sweepSegment(world, feet, point);
        }
        return sweepSegment(world, feet, target);
    }

    private static Vec sweepSegment(WorldSweep world, Vec from, Vec target) {
        Vec requested = target.subtract(from);
        if (requested.lengthSquared() < WORLD_HIT_EPSILON_SQ) return target;
        Vec allowed = world.clip(from, requested);
        return allowed == requested || allowed.equals(requested) ? target : from.add(allowed);
    }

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
        boolean worldHit = residual.lengthSquared() > thresholdSq;
        Vec resolvedPos = worldHit ? currentWorldPos.add(allowed) : carried;
        Vec rotatedVelocity = worldHit ? currentVelocity : nextFrame.rotateHorizontalFrom(previousFrame, currentVelocity);
        return new CarryStepResult(resolvedPos, rotatedVelocity, worldHit);
    }

    /** Project player's own resolved world-space movement delta into carriage-local coordinates. */
    public static Vec integrateLocalDisplacement(Vec currentLocal, SupportFrame frame, Vec worldDisplacement) {
        if (worldDisplacement.lengthSquared() == 0.0) return currentLocal;
        return currentLocal.add(frame.rotateVectorToLocal(worldDisplacement));
    }

    /** Gangway handoff: express {@code oldPreviousLocal} from {@code previousFrame0} in {@code nextFrame0}. */
    public static Vec transferPreviousLocal(SupportFrame previousFrame0, SupportFrame nextFrame0, Vec oldPreviousLocal) {
        return nextFrame0.local(previousFrame0.world(oldPreviousLocal));
    }

    /** Transform all 8 corners of an inflated world bounding box into carriage-local space and compute its tight AABB. */
    public static AABB localBoundsForTouch(AABB worldBounds, SupportFrame frame) {
        AABB box = AabbCollisionSolver.inflate(worldBounds, CARRIAGE_TOUCH_INFLATE);
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) {
            Vec p = frame.local(new Vec(
                    (corner & 4) == 0 ? box.minX() : box.maxX(),
                    (corner & 2) == 0 ? box.minY() : box.maxY(),
                    (corner & 1) == 0 ? box.minZ() : box.maxZ()));
            if (p.x() < minX) minX = p.x();
            if (p.y() < minY) minY = p.y();
            if (p.z() < minZ) minZ = p.z();
            if (p.x() > maxX) maxX = p.x();
            if (p.y() > maxY) maxY = p.y();
            if (p.z() > maxZ) maxZ = p.z();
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

    static final int FLOOR_PROBE_COUNT = 5;

    static double floorProbeRadius(double width) {
        return Math.max(0.0, width * 0.5 - FLOOR_PROBE_INSET);
    }

    /** Center first, then the four inset corners. The ray runs from max to min along local Y. */
    static AABB floorProbe(Vec feet, double radius, int index) {
        double x = feet.x() + (index == 0 ? 0.0 : index <= 2 ? -radius : radius);
        double z = feet.z() + (index == 0 ? 0.0 : index % 2 == 0 ? -radius : radius);
        return new AABB(x, feet.y() + FLOOR_PROBE_END_Y, z, x, feet.y() + FLOOR_PROBE_START_Y, z);
    }

    /** A vertical ray through a local AABB can enter only through its top face. */
    public static boolean hasFloor(Vec feetWorld, double entityWidth, SupportFrame frame,
                                   CollisionProvider localCollider) {
        double radius = floorProbeRadius(entityWidth);
        Vec feet = frame.local(feetWorld);
        for (int i = 0; i < FLOOR_PROBE_COUNT; i++) {
            AABB ray = floorProbe(feet, radius, i);
            double x = ray.minX(), z = ray.minZ();
            double inverse = 1.0 / (ray.minY() - ray.maxY());
            for (AABB box : localCollider.collectCollisionBoxes(ray)) {
                if (x < box.minX() || x > box.maxX() || z < box.minZ() || z > box.maxZ()) continue;
                if (box.minY() >= box.maxY()) continue;
                double entry = (box.maxY() - ray.maxY()) * inverse;
                if (entry > 0.0 && entry <= 1.0) return true;
            }
        }
        return false;
    }
}
