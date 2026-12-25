package willow.train.hexie.base.collision;

import java.util.List;
import willow.train.hexie.base.collision.ConvexShape.OrientedBox;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Local collision work for one QueryScratch. The direct path, step attempts and floor probe all
 * share the same candidate list. Only immutable slide results outlive a call.
 */
final class CarriageSlideSolver {
    private static final double SKIN = 1.0e-4;
    private static final double CONTACT_EPS = 1.0e-5;
    private static final double FLOOR_SEAM_MIN_DROP = 0.02;
    private static final double FLOOR_SNAP_PROBE_DEPTH = 0.08;
    private static final int MAX_SLIDE_ITERS = 6;
    private static final int MAX_DEPEN_ITERS = 6;

    record Slide(Vec displacement, Vec normal, boolean collided, boolean landed, boolean ceiling,
                 boolean horizontalHit, boolean pushed) {}

    private final List<ConvexShape> candidates;
    private final ConvexShape.SatScratch sat;
    private double nx, ny, nz, hitTime;
    private double remainingX, remainingY, remainingZ;

    CarriageSlideSolver(List<ConvexShape> candidates, ConvexShape.SatScratch sat) {
        this.candidates = candidates;
        this.sat = sat;
    }

    Slide slide(OrientedBox body, Vec move, SupportFrame frame, boolean onGround, Vec walk) {
        sat.start(body);
        return slide(move, frame, onGround, walk);
    }

    /** Lift, move across, then settle. Rebase each leg on the displacement actually achieved. */
    Slide step(OrientedBox body, Vec lift, Vec horizontal, SupportFrame frame, Slide direct) {
        Slide up = slide(body, lift, frame, false, null);
        if (up.displacement.lengthSquared() <= 1.0e-8) return null;
        sat.start(body);
        sat.translate(up.displacement);
        Slide across = slide(horizontal, frame, true, null);
        sat.start(body);
        sat.translate(up.displacement);
        sat.translate(across.displacement);
        Slide down = slide(up.displacement.scale(-1.0), frame, false, null);
        Vec stepped = up.displacement.add(across.displacement).add(down.displacement);
        Vec normal = across.horizontalHit ? across.normal : down.landed ? down.normal : direct.normal;
        return new Slide(stepped, normal, true, direct.landed || down.landed,
                direct.ceiling || up.ceiling, across.horizontalHit, false);
    }

    private Slide slide(Vec move, SupportFrame frame, boolean onGround, Vec walk) {
        double totalX = 0.0, totalY = 0.0, totalZ = 0.0;
        double wallX = 0, wallY = 0, wallZ = 0;
        boolean collided = false, landed = false, ceiling = false, horizontal = false;
        boolean pushed = false;
        double seamBudget = CarriageEntityCollision.FLOOR_SEAM_MAX_LIP;
        nx = ny = nz = 0.0;

        // Push out of the deepest overlap before sweeping the requested displacement.
        for (int iter = 0; iter < MAX_DEPEN_ITERS; iter++) {
            double depth = deepestOverlap();
            if (depth < CONTACT_EPS) break;
            double amount = depth + SKIN;
            double dx = nx * amount, dy = ny * amount, dz = nz * amount;
            sat.translate(dx, dy, dz);
            totalX += dx;
            totalY += dy;
            totalZ += dz;
            collided = true;
            double worldY = normalY(frame);
            if (worldY > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) landed = true;
            else if (worldY < -PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) ceiling = true;
            else {
                horizontal = true;
                wallX = nx;
                wallY = ny;
                wallZ = nz;
                pushed |= carriagePush(move, walk);
            }
        }

        double pushY = totalY;
        boolean sweepLanded = false;
        remainingX = move.x();
        remainingY = move.y();
        remainingZ = move.z();
        double prevX = 0, prevY = 0, prevZ = 0;
        for (int iter = 0; iter < MAX_SLIDE_ITERS; iter++) {
            double lengthSq = remainingX * remainingX + remainingY * remainingY + remainingZ * remainingZ;
            if (lengthSq < 1.0e-12) break;
            ConvexShape obstacle = firstHit(remainingX, remainingY, remainingZ);
            if (obstacle == null) {
                totalX += remainingX;
                totalY += remainingY;
                totalZ += remainingZ;
                break;
            }
            collided = true;
            double safeT = Math.max(0.0, hitTime - SKIN / Math.sqrt(lengthSq));
            double dx = remainingX * safeT, dy = remainingY * safeT, dz = remainingZ * safeT;
            sat.translate(dx, dy, dz);
            totalX += dx;
            totalY += dy;
            totalZ += dz;
            remainingX *= 1.0 - safeT;
            remainingY *= 1.0 - safeT;
            remainingZ *= 1.0 - safeT;

            double worldY = normalY(frame);
            boolean vehicleHit = Math.abs(worldY) <= PlayerCarrySolver.FLOOR_NORMAL_MIN_Y && carriagePush(move, walk);
            if (vehicleHit) {
                pushed = true;
                double offset = clearExteriorLip(obstacle, seamBudget);
                if (offset > 0) {
                    totalX += nx * offset;
                    totalY += ny * offset;
                    seamBudget -= offset;
                    worldY = normalY(frame);
                }
            }
            if (worldY > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) {
                landed = sweepLanded = true;
            } else if (worldY < -PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) {
                ceiling = true;
            } else {
                double lip = obstacle.localBounds().maxY() - sat.bottom();
                if (!vehicleHit && (onGround || landed)
                        && lip <= CarriageEntityCollision.FLOOR_SEAM_MAX_LIP && lip > -FLOOR_SEAM_MIN_DROP) {
                    double lift = Math.max(0.0, lip) + SKIN;
                    if (sat.liftIfClear(lift, candidates, CONTACT_EPS)) {
                        totalY += lift;
                        landed = sweepLanded = true;
                        nx = nz = 0.0;
                        ny = 1.0;
                        if (remainingY < 0) remainingY = 0.0;
                        continue;
                    }
                }
                horizontal = true;
                wallX = nx;
                wallY = ny;
                wallZ = nz;
            }
            slideAlongPlane(prevX, prevY, prevZ);
            prevX = nx;
            prevY = ny;
            prevZ = nz;
        }
        // Contact during the initial push does not keep a jumping player grounded.
        if (!sweepLanded && totalY - pushY > 0.02) landed = false;
        // Velocity projection needs the last blocking wall even if a floor or ceiling was hit later.
        Vec normal = horizontal ? new Vec(wallX, wallY, wallZ) : new Vec(nx, ny, nz);
        return new Slide(new Vec(totalX, totalY, totalZ), normal, collided, landed, ceiling, horizontal, pushed);
    }

    /** The relative motion contains both the player's walk and the inverse carriage motion. */
    private boolean carriagePush(Vec relative, Vec walk) {
        if (walk == null) return false;
        double walking = walk.x() * nx + walk.y() * ny + walk.z() * nz;
        double carriage = relative.x() * nx + relative.y() * ny + relative.z() * nz - walking;
        return carriage < -CONTACT_EPS && carriage < walking;
    }

    /**
     * A passing seam on the side or underside can present a leading Z face. Slide along the
     * adjacent X or lower Y face if a short, unobstructed correction clears it. A full-width
     * front, a blocked escape or a deeper overlap keeps the swept contact. All seams crossed
     * in this sweep share the same allowance.
     */
    private double clearExteriorLip(ConvexShape obstacle, double budget) {
        // At oblique yaw SAT may select an axis of the player's box. Compare closing
        // motion along the train with the other components on the actual contact normal.
        double along = remainingZ * nz;
        if (along >= -CONTACT_EPS || along >= remainingX * nx + remainingY * ny) return 0;
        var box = obstacle.localBounds();
        double left = sat.maxX() - box.minX();
        double right = box.maxX() - sat.minX();
        double below = sat.top() - box.minY();
        double side = Math.min(left, right);
        double depth = Math.min(side, below);
        if (depth < 0 || depth > budget || depth + SKIN >= Math.abs(remainingZ)) return 0;

        double sx = below < side ? 0 : (left < right ? -1 : 1);
        double sy = below < side ? -1 : 0;
        // Clear successive shallow ridges in one slide so a row of trim cannot consume
        // all slide iterations. A deeper obstacle will still be hit on the next sweep.
        double shift = depth + SKIN;
        for (int i = 0; i < candidates.size(); i++) {
            var candidate = candidates.get(i);
            var b = candidate.localBounds();
            double lip = sx < 0 ? sat.maxX() - b.minX() : sx > 0 ? b.maxX() - sat.minX() : sat.top() - b.minY();
            if (lip > shift && lip <= budget && sat.sweep(remainingX, remainingY, remainingZ, candidate, CONTACT_EPS)
                    && lip + SKIN < Math.abs(remainingZ) * (1 - sat.tFirst)) shift = lip + SKIN;
        }
        for (int i = 0; i < candidates.size(); i++) {
            if (sat.sweep(sx * shift, sy * shift, 0, candidates.get(i), CONTACT_EPS)) {
                if (shift * sat.tFirst <= depth + SKIN) return 0;
                shift = depth + SKIN;
            }
        }
        sat.translate(sx * shift, sy * shift, 0);
        nx = sx;
        ny = sy;
        nz = 0;
        return shift;
    }

    Slide snapToFloor(OrientedBox body, Slide chosen, SupportFrame frame) {
        sat.start(body);
        sat.translate(chosen.displacement);
        double dy = -FLOOR_SNAP_PROBE_DEPTH;
        if (firstHit(0.0, dy, 0.0) == null || normalY(frame) <= PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) return chosen;
        double safeT = Math.max(0.0, hitTime - SKIN / FLOOR_SNAP_PROBE_DEPTH);
        Vec d = chosen.displacement;
        Vec normal = chosen.horizontalHit ? chosen.normal : new Vec(nx, ny, nz);
        return new Slide(new Vec(d.x(), d.y() + dy * safeT, d.z()), normal,
                true, true, chosen.ceiling, chosen.horizontalHit, chosen.pushed);
    }

    private double deepestOverlap() {
        double best = 0.0;
        for (int i = 0; i < candidates.size(); i++) {
            if (sat.overlap(candidates.get(i)) && sat.bestDepth > best) {
                best = sat.bestDepth;
                if (best >= CONTACT_EPS) recordNormal();
            }
        }
        return best;
    }

    /** Capture the first hit in candidate order, including shallow overlaps moving into a face. */
    private ConvexShape firstHit(double dx, double dy, double dz) {
        ConvexShape hit = null;
        hitTime = Double.POSITIVE_INFINITY;
        for (int i = 0; i < candidates.size(); i++) {
            ConvexShape candidate = candidates.get(i);
            if (sat.sweep(dx, dy, dz, candidate, CONTACT_EPS) && sat.tFirst < hitTime) {
                hitTime = sat.tFirst;
            } else if (sat.overlap(candidate) && sat.bestDepth > 0.0
                    && dx * sat.nx + dy * sat.ny + dz * sat.nz < -1.0e-12) {
                hitTime = 0.0;
            } else {
                continue;
            }
            hit = candidate;
            recordNormal();
            if (hitTime == 0.0) break;
        }
        return hit;
    }

    private void recordNormal() {
        nx = sat.nx;
        ny = sat.ny;
        nz = sat.nz;
    }

    private double normalY(SupportFrame frame) {
        return frame.x().y() * nx + frame.y().y() * ny + frame.z().y() * nz;
    }

    private void slideAlongPlane(double prevX, double prevY, double prevZ) {
        double intoPlane = remainingX * nx + remainingY * ny + remainingZ * nz;
        if (intoPlane < 0.0) {
            remainingX -= nx * intoPlane;
            remainingY -= ny * intoPlane;
            remainingZ -= nz * intoPlane;
        }
        // If the new direction runs back into the previous face, follow the crease between both.
        double intoPrevious = remainingX * prevX + remainingY * prevY + remainingZ * prevZ;
        if (intoPrevious >= -1.0e-9) return;
        double cx = prevY * nz - prevZ * ny;
        double cy = prevZ * nx - prevX * nz;
        double cz = prevX * ny - prevY * nx;
        double lengthSq = cx * cx + cy * cy + cz * cz;
        if (lengthSq > 1.0e-8) {
            double projection = (remainingX * cx + remainingY * cy + remainingZ * cz) / lengthSq;
            remainingX = cx * projection;
            remainingY = cy * projection;
            remainingZ = cz * projection;
        } else {
            remainingX = remainingY = remainingZ = 0.0;
        }
    }
}
