package willow.train.hexie.base.collision;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Axis-swept AABB collision solver matching Minecraft's Entity.collideBoundingBox axis ordering
 * (Y first, then the larger horizontal axis, then the smaller horizontal axis, with optional step-up).
 * Uses 1e-7 separation tolerance so walking players neither penetrate nor jitter on flush surfaces.
 */
public final class AabbCollisionSolver {
    public static final double EPSILON = 1.0e-7;

    private AabbCollisionSolver() {}

    public static AABB inflate(AABB box, double margin) {
        return new AABB(
                new Vec(box.min().x() - margin, box.min().y() - margin, box.min().z() - margin),
                new Vec(box.max().x() + margin, box.max().y() + margin, box.max().z() + margin));
    }

    public static AABB translate(AABB box, double dx, double dy, double dz) {
        return new AABB(
                new Vec(box.min().x() + dx, box.min().y() + dy, box.min().z() + dz),
                new Vec(box.max().x() + dx, box.max().y() + dy, box.max().z() + dz));
    }

    public static boolean intersects(AABB a, AABB b) {
        return a.min().x() < b.max().x() && a.max().x() > b.min().x()
                && a.min().y() < b.max().y() && a.max().y() > b.min().y()
                && a.min().z() < b.max().z() && a.max().z() > b.min().z();
    }

    public static AABB expandTowards(AABB box, Vec delta) {
        double minX = box.min().x() + Math.min(0, delta.x());
        double minY = box.min().y() + Math.min(0, delta.y());
        double minZ = box.min().z() + Math.min(0, delta.z());
        double maxX = box.max().x() + Math.max(0, delta.x());
        double maxY = box.max().y() + Math.max(0, delta.y());
        double maxZ = box.max().z() + Math.max(0, delta.z());
        return new AABB(new Vec(minX, minY, minZ), new Vec(maxX, maxY, maxZ));
    }

    /** Sweep {@code entityBox} by {@code movement} against {@code obstacles}, matching Minecraft axis order. */
    public static Vec collide(AABB entityBox, Vec movement, List<AABB> obstacles) {
        Objects.requireNonNull(entityBox, "entityBox");
        Objects.requireNonNull(movement, "movement");
        Objects.requireNonNull(obstacles, "obstacles");
        if (obstacles.isEmpty() || (movement.x() == 0 && movement.y() == 0 && movement.z() == 0)) {
            return movement;
        }
        double dx = movement.x();
        double dy = movement.y();
        double dz = movement.z();
        AABB box = entityBox;

        if (dy != 0.0) {
            dy = collideY(box, dy, obstacles);
            if (dy != 0.0) box = translate(box, 0, dy, 0);
        }

        boolean zFirst = Math.abs(dx) < Math.abs(dz);
        if (zFirst && dz != 0.0) {
            dz = collideZ(box, dz, obstacles);
            if (dz != 0.0) box = translate(box, 0, 0, dz);
        }
        if (dx != 0.0) {
            dx = collideX(box, dx, obstacles);
            if (!zFirst && dx != 0.0) box = translate(box, dx, 0, 0);
        }
        if (!zFirst && dz != 0.0) {
            dz = collideZ(box, dz, obstacles);
        }
        return new Vec(dx, dy, dz);
    }

    /** Sweep with vanilla-style step-up when grounded and horizontally blocked. */
    public static Vec collideWithStepUp(AABB entityBox, Vec movement, List<AABB> obstacles,
                                        boolean onGround, double maxStepHeight) {
        Vec direct = collide(entityBox, movement, obstacles);
        boolean xBlocked = movement.x() != direct.x();
        boolean zBlocked = movement.z() != direct.z();
        boolean landed = onGround || (movement.y() < 0 && movement.y() != direct.y());
        if (maxStepHeight <= 0 || !landed || (!xBlocked && !zBlocked)) {
            return direct;
        }
        Vec stepUp = collide(entityBox, new Vec(movement.x(), maxStepHeight, movement.z()), obstacles);
        double upOnly = collideY(
                expandTowards(entityBox, new Vec(movement.x(), 0.0, movement.z())), maxStepHeight, obstacles);
        if (upOnly > 0) {
            Vec horizAfterUp = collide(translate(entityBox, 0, upOnly, 0),
                    new Vec(movement.x(), 0, movement.z()), obstacles);
            double stepDistSq = stepUp.x() * stepUp.x() + stepUp.z() * stepUp.z();
            double upHorizSq = horizAfterUp.x() * horizAfterUp.x() + horizAfterUp.z() * horizAfterUp.z();
            if (upHorizSq > stepDistSq) {
                stepUp = new Vec(horizAfterUp.x(), upOnly, horizAfterUp.z());
            }
        }
        double directHorizSq = direct.x() * direct.x() + direct.z() * direct.z();
        double steppedHorizSq = stepUp.x() * stepUp.x() + stepUp.z() * stepUp.z();
        if (steppedHorizSq <= directHorizSq) {
            return direct;
        }
        double dropY = collideY(
                translate(entityBox, stepUp.x(), stepUp.y(), stepUp.z()), -stepUp.y() + movement.y(), obstacles);
        return new Vec(stepUp.x(), stepUp.y() + dropY, stepUp.z());
    }

    private static double collideX(AABB box, double dx, List<AABB> obstacles) {
        for (AABB obs : obstacles) {
            if (box.max().y() - EPSILON > obs.min().y() && box.min().y() + EPSILON < obs.max().y()
                    && box.max().z() - EPSILON > obs.min().z() && box.min().z() + EPSILON < obs.max().z()) {
                if (dx > 0.0 && box.max().x() <= obs.min().x() + EPSILON) {
                    double gap = obs.min().x() - box.max().x();
                    if (gap < dx) dx = gap;
                } else if (dx < 0.0 && box.min().x() >= obs.max().x() - EPSILON) {
                    double gap = obs.max().x() - box.min().x();
                    if (gap > dx) dx = gap;
                }
            }
        }
        return Math.abs(dx) < EPSILON ? 0.0 : dx;
    }

    private static double collideY(AABB box, double dy, List<AABB> obstacles) {
        for (AABB obs : obstacles) {
            if (box.max().x() - EPSILON > obs.min().x() && box.min().x() + EPSILON < obs.max().x()
                    && box.max().z() - EPSILON > obs.min().z() && box.min().z() + EPSILON < obs.max().z()) {
                if (dy > 0.0 && box.max().y() <= obs.min().y() + EPSILON) {
                    double gap = obs.min().y() - box.max().y();
                    if (gap < dy) dy = gap;
                } else if (dy < 0.0 && box.min().y() >= obs.max().y() - EPSILON) {
                    double gap = obs.max().y() - box.min().y();
                    if (gap > dy) dy = gap;
                }
            }
        }
        return Math.abs(dy) < EPSILON ? 0.0 : dy;
    }

    private static double collideZ(AABB box, double dz, List<AABB> obstacles) {
        for (AABB obs : obstacles) {
            if (box.max().x() - EPSILON > obs.min().x() && box.min().x() + EPSILON < obs.max().x()
                    && box.max().y() - EPSILON > obs.min().y() && box.min().y() + EPSILON < obs.max().y()) {
                if (dz > 0.0 && box.max().z() <= obs.min().z() + EPSILON) {
                    double gap = obs.min().z() - box.max().z();
                    if (gap < dz) dz = gap;
                } else if (dz < 0.0 && box.min().z() >= obs.max().z() - EPSILON) {
                    double gap = obs.max().z() - box.min().z();
                    if (gap > dz) dz = gap;
                }
            }
        }
        return Math.abs(dz) < EPSILON ? 0.0 : dz;
    }
}
