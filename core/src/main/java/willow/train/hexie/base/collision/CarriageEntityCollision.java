package willow.train.hexie.base.collision;

import java.util.Objects;
import willow.train.hexie.base.collision.CarriageSlideSolver.Slide;
import willow.train.hexie.base.collision.ConvexShape.OrientedBox;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java client-side arbitrary-shape, arbitrary-angle entity collision solver (Immersive-Vehicles-style
 * independent vehicle physics, zero dependency on Minecraft's native {@code VoxelShape} / {@code Entity.collide}).
 *
 * <p>Uses zero-allocation {@link ConvexShape} 3D SAT MTV depenetration + continuous Swept SAT collide-and-slide
 * + world-up step-up against a pre-baked {@link CarriageCollisionVolume} inside any 3D {@link SupportFrame}.
 */
public final class CarriageEntityCollision {
    public static final double BROAD_PHASE_MARGIN = 0.65;
    public static final double FLOOR_SEAM_MAX_LIP = 0.06;
    private static final double[] STEP_HEIGHTS = {0.15, 0.32, Double.POSITIVE_INFINITY};

    public record Resolution(
            Vec resolvedWorldMovement,
            Vec contactWorldNormal,
            boolean collided,
            boolean landedOnFloor,
            boolean hitCeiling,
            boolean horizontalCollision
    ) {
        public static Resolution none(Vec movement) {
            return new Resolution(movement, Vec.ZERO, false, false, false, false);
        }
    }

    private CarriageEntityCollision() {}

    public static Resolution resolveAgainstVolume(
            AABB worldEntityBox,
            Vec worldMovement,
            SupportFrame prevFrame,
            SupportFrame currFrame,
            CarriageCollisionVolume volume,
            boolean carriedByThis,
            boolean onGround,
            double maxStepHeight) {
        return resolveAgainstVolume(worldEntityBox, worldMovement, prevFrame, currFrame,
                volume, carriedByThis, onGround, maxStepHeight, new CarriageCollisionVolume.QueryScratch());
    }

    /**
     * Resolves an entity's world-space movement against one carriage's cached {@link CarriageCollisionVolume}
     * using reusable {@code scratch} for minimal GC overhead.
     */
    public static Resolution resolveAgainstVolume(
            AABB worldEntityBox,
            Vec worldMovement,
            SupportFrame prevFrame,
            SupportFrame currFrame,
            CarriageCollisionVolume volume,
            boolean carriedByThis,
            boolean onGround,
            double maxStepHeight,
            CarriageCollisionVolume.QueryScratch scratch) {
        return resolveAgainstVolume(worldEntityBox, worldMovement, prevFrame, currFrame,
                null, null, volume, carriedByThis, onGround, maxStepHeight, scratch);
    }

    /**
     * Resolves an entity's world-space movement against one carriage's cached {@link CarriageCollisionVolume}.
     * When {@code !carriedByThis} and {@code carrierPrevFrame != null && carrierCurrFrame != null}
     * (player is carried by an adjacent carriage across a gangway), uses exact relative motion
     * {@code carMotion - carrierMotion}. A carried player stays upright relative to their own floor.
     */
    public static Resolution resolveAgainstVolume(
            AABB worldEntityBox,
            Vec worldMovement,
            SupportFrame prevFrame,
            SupportFrame currFrame,
            SupportFrame carrierPrevFrame,
            SupportFrame carrierCurrFrame,
            CarriageCollisionVolume volume,
            boolean carriedByThis,
            boolean onGround,
            double maxStepHeight,
            CarriageCollisionVolume.QueryScratch scratch) {
        return resolveAgainstVolume(worldEntityBox, worldMovement, prevFrame, currFrame, carrierPrevFrame,
                carrierCurrFrame, volume, carriedByThis, onGround, maxStepHeight, scratch, false);
    }

    /** For a player outside a moving carriage, distinguish the player's walk from a moving edge. */
    public static Resolution resolveAgainstVolume(
            AABB worldEntityBox,
            Vec worldMovement,
            SupportFrame prevFrame,
            SupportFrame currFrame,
            SupportFrame carrierPrevFrame,
            SupportFrame carrierCurrFrame,
            CarriageCollisionVolume volume,
            boolean carriedByThis,
            boolean onGround,
            double maxStepHeight,
            CarriageCollisionVolume.QueryScratch scratch,
            boolean exteriorPlayer) {
        Objects.requireNonNull(worldEntityBox, "worldEntityBox");
        Objects.requireNonNull(worldMovement, "worldMovement");
        Objects.requireNonNull(currFrame, "currFrame");
        if (volume == null || volume.isEmpty() || volume.localEnvelope() == null) {
            return Resolution.none(worldMovement);
        }

        Sweep sweep = carriedByThis
                ? onBoard(worldEntityBox, worldMovement, currFrame)
                : fromWorld(worldEntityBox, worldMovement, prevFrame, currFrame, carrierPrevFrame, carrierCurrFrame);
        return sweep.resolve(worldMovement, volume, onGround, maxStepHeight, scratch,
                exteriorPlayer && sweep.localStart != null && carrierPrevFrame == null && carrierCurrFrame == null);
    }

    private static Sweep onBoard(AABB box, Vec movement, SupportFrame frame) {
        // An upright local box avoids widening the player at 45° yaw or pushing them sideways on banked curves.
        double halfX = (box.maxX() - box.minX()) * 0.5;
        double halfZ = (box.maxZ() - box.minZ()) * 0.5;
        double height = box.maxY() - box.minY();
        Vec feet = frame.local(new Vec((box.minX() + box.maxX()) * 0.5, box.minY(), (box.minZ() + box.maxZ()) * 0.5));
        AABB localBox = new AABB(feet.x() - halfX, feet.y(), feet.z() - halfZ,
                feet.x() + halfX, feet.y() + height, feet.z() + halfZ);
        return new Sweep(OrientedBox.fromAabb(localBox), walkingMotion(frame, movement), frame, true, null, null);
    }

    private static Vec walkingMotion(SupportFrame frame, Vec move) {
        // Keep gravity and jumping on local Y. Preserve walking speed when projecting onto a tilted floor.
        double x = move.x(), z = move.z();
        double speedSq = x * x + z * z;
        if (speedSq <= 1.0e-18) return new Vec(0, move.y(), 0);
        double lx = x * frame.x().x() + z * frame.x().z();
        double lz = x * frame.z().x() + z * frame.z().z();
        double projectedSq = lx * lx + lz * lz;
        double scale = projectedSq > 1.0e-18 ? Math.sqrt(speedSq / projectedSq) : 1.0;
        return new Vec(lx * scale, move.y(), lz * scale);
    }

    private static Sweep fromWorld(AABB box, Vec movement, SupportFrame previous, SupportFrame current,
                                   SupportFrame carrierPrevious, SupportFrame carrierCurrent) {
        boolean onCarrier = carrierPrevious != null && carrierCurrent != null;
        if (previous == null || (!onCarrier && previous.equals(current))) {
            return new Sweep(OrientedBox.fromWorldAabbInFrame(box, current), worldVectorToLocal(current, movement),
                    current, false, null, null);
        }
        Vec center = box.min().add(box.max()).scale(0.5);
        Vec start = center;
        if (onCarrier) {
            // Undo the other carriage's movement before sweeping across the gangway.
            start = carrierPrevious.carryFrom(carrierCurrent, center);
            Vec shift = start.subtract(center);
            box = new AABB(box.min().add(shift), box.max().add(shift));
        }
        Vec localStart = previous.local(start);
        Vec move = current.local(center.add(movement)).subtract(localStart);
        return new Sweep(OrientedBox.fromWorldAabbInFrame(box, previous), move, current, false, localStart, center);
    }

    /** Only a sweep between frames needs the two reference points to reconstruct a world displacement. */
    private record Sweep(OrientedBox body, Vec move, SupportFrame frame, boolean carried, Vec localStart, Vec worldCenter) {
        Resolution resolve(Vec requested, CarriageCollisionVolume volume, boolean onGround, double maxStepHeight,
                           CarriageCollisionVolume.QueryScratch scratch, boolean exteriorPlayer) {
            AABB path = AabbCollisionSolver.inflate(AabbCollisionSolver.expandTowards(body.localBounds(), move),
                    BROAD_PHASE_MARGIN + Math.max(0.0, maxStepHeight));
            if (volume.queryShapes(path, scratch).isEmpty()) return Resolution.none(requested);

            CarriageSlideSolver solver = scratch.slides;
            Vec walk = exteriorPlayer ? frame.rotateVectorToLocal(requested) : null;
            Slide chosen = solver.slide(body, move, frame, onGround, walk);
            if (maxStepHeight > 0.0 && (onGround || chosen.landed()) && chosen.horizontalHit() && !chosen.pushed()) {
                chosen = trySteps(solver, chosen, requested, maxStepHeight);
            }
            // Snap only small downward gaps at crests. A jump must be free to leave the floor.
            if (carried && onGround && (!chosen.landed() || move.y() > 0.0)
                    && move.y() <= 0.02 && move.y() >= -0.10) {
                chosen = solver.snapToFloor(body, chosen, frame);
            }
            if (!chosen.collided()) return Resolution.none(requested);
            Vec displacement = localStart == null
                    ? frame.rotateVectorToWorld(chosen.displacement())
                    : frame.world(localStart.add(chosen.displacement())).subtract(worldCenter);
            Vec normal = chosen.normal().lengthSquared() > 1.0e-9
                    ? frame.rotateVectorToWorld(chosen.normal()) : Vec.ZERO;
            return new Resolution(displacement, normal, true, chosen.landed(), chosen.ceiling(), chosen.horizontalHit());
        }

        private Slide trySteps(CarriageSlideSolver solver, Slide direct, Vec requested, double maxHeight) {
            Vec horizontal = horizontalMove(requested);
            Slide best = direct;
            double bestDistanceSq = horizontalSquared(direct.displacement());
            // Try low thresholds first so a doorway lintel need not clear a full-height step.
            double previous = -1.0;
            for (double threshold : STEP_HEIGHTS) {
                double lift = Math.min(threshold, maxHeight);
                if (lift <= 1.0e-4 || Math.abs(lift - previous) < 1.0e-4) continue;
                previous = lift;
                Vec vertical = new Vec(0.0, lift, 0.0);
                Vec up = carried ? vertical : worldVectorToLocal(frame, vertical);
                Slide stepped = solver.step(body, up, horizontal, frame, direct);
                if (stepped == null) continue;
                double distanceSq = horizontalSquared(stepped.displacement());
                if (distanceSq > bestDistanceSq + 1.0e-6) {
                    bestDistanceSq = distanceSq;
                    best = stepped;
                    if (!best.horizontalHit()) break;
                }
            }
            return best;
        }

        private Vec horizontalMove(Vec requested) {
            if (carried) return new Vec(move.x(), 0, move.z());
            Vec world = localStart == null ? requested : frame.rotateVectorToWorld(move);
            return worldVectorToLocal(frame, new Vec(world.x(), 0, world.z()));
        }

        private double horizontalSquared(Vec displacement) {
            Vec world = frame.rotateVectorToWorld(displacement);
            return world.x() * world.x() + world.z() * world.z();
        }
    }

    /** Projects a world-space free vector (displacement/velocity) into a {@link SupportFrame}'s local basis. */
    public static Vec worldVectorToLocal(SupportFrame frame, Vec worldVec) {
        return frame.rotateVectorToLocal(worldVec);
    }
}
