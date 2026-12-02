package willow.train.hexie.vehicle.kinematics;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static willow.train.hexie.vehicle.kinematics.VehicleConstraintSolver.*;
import willow.train.hexie.bridge.railway.TrackGeometryView;
import willow.train.hexie.bridge.railway.TrackGeometryView.Vector;
import willow.train.hexie.bridge.railway.TrackPathView;
import willow.train.hexie.bridge.vehicle.CouplingBridge;
import willow.train.hexie.core.api.bogey.BogeyModel;
import willow.train.hexie.core.api.vehicle.Point3;
import willow.train.hexie.vehicle.runtime.BogeyDefinition;
import willow.train.hexie.vehicle.runtime.CarriageDefinition;
import willow.train.hexie.vehicle.runtime.CouplingEndpoint;
import willow.train.hexie.vehicle.runtime.VehicleRuntime;

/** End-support suspension participates in the rigid pose; intermediate supports follow that pose. */
final class RigidCarriageSolver {
    private static final double TOLERANCE = 1e-8;
    private static final double ROUTE_END_TOLERANCE = 0.05;
    private static final int MAX_WHEELBASE_ITERATIONS = 6;
    private static final int MAX_COUPLER_ITERATIONS = 6;
    private static final int MAX_INTERMEDIATE_ITERATIONS = 4;
    private final TrackPathView path;
    private final Map<Double, TrackReference> trackCache = new HashMap<>();

    RigidCarriageSolver(TrackPathView path) { this.path = path; }

    /**
     * Solve strictly in unidirectional dependency order using bounded fixed-step iteration
     * (allowing non-convergence inside the route so curves/knots/high speed never stall):
     * 1. Carriage + End Bogeys on track (including bolsterless lateral sagitta travel)
     * 2. Carriage rigid BodyPose (symmetric midpoint between end attachments) + all BogeyPositions
     * 3. Couplers (computed, oriented, and break-limit checked solely from finalized BodyPoses)
     */
    Solution solve(CarriageDefinition car, List<VehicleRuntime.Connection> connections,
                   Map<UUID, Double> proposed, Map<UUID, Double> pinned, Solution previous, FixedEndpoint parent) {
        BogeyDefinition low = car.bogeys().stream().min(Comparator.comparingDouble(BogeyDefinition::offset)).orElseThrow();
        BogeyDefinition high = car.bogeys().stream().max(Comparator.comparingDouble(BogeyDefinition::offset)).orElseThrow();
        BogeyDefinition first = low, last = high;
        if (pinned.containsKey(high.id())) { first = high; last = low; }
        if (parent == null && !pinned.containsKey(first.id()))
            throw new IllegalArgumentException("The rigid carriage rail anchor must be an end support");
        CouplingEndpoint coupling = null;
        double parentLength = 0, ownLength = 0;
        double distance = parent == null ? pinned.get(first.id()) : proposed.get(first.id());
        CouplerClosure closure = null;
        if (parent != null) {
            var connection = connections.getFirst();
            UUID ownId = connection.first().equals(parent.definition().id()) ? connection.second() : connection.first();
            coupling = car.couplings().stream().filter(c -> c.id().equals(ownId)).findFirst().orElseThrow();
            // Propagate from the coupled end into the carriage, regardless of travel direction.
            if (length(vector(coupling.localPivot()).subtract(vector(high.mount().bodyPoint())))
                    < length(vector(coupling.localPivot()).subtract(vector(low.mount().bodyPoint())))) {
                first = high;
                last = low;
            }
            distance = proposed.get(first.id());
            if (coupling.kind() != CouplingBridge.CouplingEndpointKind.RIGID || parent.definition().kind() != CouplingBridge.CouplingEndpointKind.RIGID)
                throw new ConstraintFailure("Articulated joints require their registered constraint adapter");
            if (!coupling.matches(parent.definition()))
                throw new IllegalArgumentException("Coupler models do not match");
            parentLength = length(vector(parent.definition().effectiveComplete()).subtract(vector(parent.definition().axisPoint())));
            ownLength = length(vector(coupling.effectiveComplete()).subtract(vector(coupling.axisPoint())));
            Vector parentPivot = parent.body().transform(parent.definition().localPivot());
            Point3 ownPivot = coupling.localPivot();
            double linkLength = parentLength + ownLength;
            int branch = resolveBranch(car, parent, coupling, previous, proposed);
            closure = new CouplerClosure(parentPivot, ownPivot, linkLength,
                    coupling.maxExtension() + parent.definition().maxExtension(),
                    Math.max(1, car.frontExtent() + car.rearExtent()), branch);
        }

        // Stage 1 & 2: Solve end bogeys on track -> construct symmetric rigid carriage BodyPose
        CoupledShape coupled = closure == null ? new CoupledShape(shape(first, last, distance), false)
                : coupledShape(first, last, distance, closure);
        Shape shape = coupled.shape;
        if (parent != null && !coupled.broken) {
            EndpointPose a = endpoint(parent.definition(), parent.body()), b = endpoint(coupling, shape.pose);
            Vector separation = b.pivot().subtract(a.pivot());
            if (length(separation) > TOLERANCE) {
                a = orientedEndpoint(a, separation, parent.body());
                b = orientedEndpoint(b, separation.scale(-1), shape.pose);
            }
            // Enforce the exact registered coupler break limit consistently with checkpoint validation.
            if (length(a.complete().subtract(b.complete()))
                    > parent.definition().maxExtension() + coupling.maxExtension() + POSITION_TOLERANCE)
                coupled = new CoupledShape(shape, true);
        }
        if (coupled.broken) {
            // The released carriage keeps the independent reference prescribed by motion.
            // Never use the searched minimum as a new anchor or snap it toward the old parent.
            first = car.referenceBogey();
            last = first.id().equals(high.id()) ? low : high;
            shape = shape(first, last, proposed.get(first.id()));
        }

        // Stage 2 (cont.): Place all bogeys relative to the finalized rigid carriage BodyPose
        Placed placed = place(car, first, last, shape);
        var positions = placed.positions;

        // Stage 3: Compute and orient all couplers strictly from the finalized BodyPoses
        var endpoints = solveCouplers(car, shape.pose, parent, coupling, coupled.broken);
        return new Solution(Map.of(car.id(), shape.pose), positions, endpoints,
                coupled.broken ? List.of(connections.getFirst()) : List.of());
    }

    private static Map<UUID, EndpointPose> solveCouplers(CarriageDefinition car, BodyPose bodyPose,
                                                         FixedEndpoint parent, CouplingEndpoint coupling,
                                                         boolean broken) {
        var endpoints = new LinkedHashMap<UUID, EndpointPose>();
        for (CouplingEndpoint endpoint : car.couplings()) endpoints.put(endpoint.id(), endpoint(endpoint, bodyPose));
        if (parent != null && !broken) {
            EndpointPose a = endpoint(parent.definition(), parent.body()), b = endpoints.get(coupling.id());
            Vector separation = b.pivot().subtract(a.pivot());
            if (length(separation) > TOLERANCE) {
                Vector direction = separation.normalized();
                // Registered facing rotates the local points; it is not a joint-angle limit.
                // The visible arms keep their normal lengths even when the connection extends.
                endpoints.put(parent.definition().id(), orientedEndpoint(a, direction, parent.body()));
                endpoints.put(coupling.id(), orientedEndpoint(b, direction.scale(-1), bodyPose));
            }
        }
        return endpoints;
    }

    /** Reversible longitudinal branch from previous frame's solved route ordering (invariant to flips and travel direction). */
    private static int resolveBranch(CarriageDefinition car, FixedEndpoint parent, CouplingEndpoint coupling,
                                     Solution previous, Map<UUID, Double> proposed) {
        if (parent.parent() != null) {
            if (previous != null) {
                Double ownMean = meanSolvedDistance(car, previous);
                Double parentMean = meanSolvedDistance(parent.parent(), previous);
                if (ownMean != null && parentMean != null && Math.abs(ownMean - parentMean) > TOLERANCE)
                    return ownMean > parentMean ? 1 : -1;
            }
            Double ownProp = meanProposedDistance(car, proposed);
            Double parentProp = meanProposedDistance(parent.parent(), proposed);
            if (ownProp != null && parentProp != null && Math.abs(ownProp - parentProp) > TOLERANCE)
                return ownProp > parentProp ? 1 : -1;
        }
        return coupling.facing() == CouplingBridge.CouplingEndpointFacing.NORTH ? -1 : 1;
    }

    private static Double meanSolvedDistance(CarriageDefinition car, Solution solution) {
        double sum = 0;
        int count = 0;
        for (BogeyDefinition bogey : car.bogeys()) {
            BogeyPosition pos = solution.bogeyPositions().get(bogey.id());
            if (pos == null) return null;
            sum += pos.distance();
            count++;
        }
        return count == 0 ? null : sum / count;
    }

    private static Double meanProposedDistance(CarriageDefinition car, Map<UUID, Double> proposed) {
        double sum = 0;
        int count = 0;
        for (BogeyDefinition bogey : car.bogeys()) {
            Double dist = proposed.get(bogey.id());
            if (dist == null || !Double.isFinite(dist)) return null;
            sum += dist;
            count++;
        }
        return count == 0 ? null : sum / count;
    }

    private Placed place(CarriageDefinition car, BogeyDefinition first, BogeyDefinition last, Shape shape) {
        var positions = new LinkedHashMap<UUID, BogeyPosition>();
        for (BogeyDefinition bogey : car.bogeys()) {
            if (bogey.id().equals(first.id())) positions.put(bogey.id(), position(bogey, shape.first, shape.pose));
            else if (bogey.id().equals(last.id())) {
                positions.put(bogey.id(), position(bogey, shape.last, shape.pose));
            }
            else {
                Vector attachment = shape.pose.transform(bogey.mount().bodyPoint());
                double ratio = (bogey.offset() - first.offset()) / (last.offset() - first.offset());
                double guess = shape.first.distance - first.mount().trackPivot().z()
                        + ratio * (shape.last.distance - last.mount().trackPivot().z()
                        - shape.first.distance + first.mount().trackPivot().z()) + bogey.mount().trackPivot().z();
                // The body is already rigidly placed. Find only this support's animation reference;
                // its lateral/vertical departure cannot pull either end away from the chosen pose.
                positions.put(bogey.id(), position(bogey, projectedReference(bogey, attachment, guess,
                        Math.max(1, Math.abs(shape.last.distance - shape.first.distance))), shape.pose));
            }
        }
        return new Placed(shape, positions);
    }

    /** Fixed-step analytic projection for intermediate bogeys; allows non-convergence. */
    private RailPoint projectedReference(BogeyDefinition bogey, Vector attachment, double guess, double maximumStep) {
        double s = Math.clamp(guess, path.minimumDistance(), path.maximumDistance());
        RailPoint best = rail(bogey, s);
        double bestAbs = Math.abs(attachment.subtract(best.pivot).dot(best.sample.tangent()));
        for (int i = 0; i < MAX_INTERMEDIATE_ITERATIONS && bestAbs > TOLERANCE; i++) {
            double proj = attachment.subtract(best.pivot).dot(best.sample.tangent());
            double nextS = Math.clamp(s + Math.clamp(proj, -maximumStep, maximumStep),
                    path.minimumDistance(), path.maximumDistance());
            if (Math.abs(nextS - s) <= 1e-10) break;
            RailPoint next = rail(bogey, nextS);
            double nextAbs = Math.abs(attachment.subtract(next.pivot).dot(next.sample.tangent()));
            if (nextAbs < bestAbs) {
                s = nextS; best = next; bestAbs = nextAbs;
            } else {
                double halfS = Math.clamp(s + (nextS - s) * 0.5, path.minimumDistance(), path.maximumDistance());
                RailPoint half = rail(bogey, halfS);
                double halfAbs = Math.abs(attachment.subtract(half.pivot).dot(half.sample.tangent()));
                if (halfAbs < bestAbs) { s = halfS; best = half; bestAbs = halfAbs; }
                else break;
            }
        }
        return best;
    }

    /**
     * Fixed-step analytic coupler closure (allows non-convergence inside the route).
     * Any small residual on curves/knots is absorbed within the coupler's registered maxExtension;
     * exceeding maxExtension breaks the coupler cleanly instead of stalling the train.
     */
    private CoupledShape coupledShape(BogeyDefinition first, BogeyDefinition last, double guess, CouplerClosure closure) {
        if (!Double.isFinite(guess) || guess < path.minimumDistance() || guess > path.maximumDistance())
            throw new ConstraintFailure("Support cursor is outside the supplied route: " + guess);
        double s = guess;
        Shape bestShape = shape(first, last, s);
        Vector bestDiff = bestShape.pose.transform(closure.localPivot).subtract(closure.parentPivot);
        double bestDist = length(bestDiff);
        double bestErr = bestDist - closure.length;
        double bestSlope = bestDist > TOLERANCE
                ? bestDiff.scale(1.0 / bestDist).dot(bestShape.first.sample.tangent()) : closure.branch;

        for (int i = 0; i < MAX_COUPLER_ITERATIONS; i++) {
            if (Math.abs(bestErr) <= TOLERANCE && bestSlope * closure.branch > TOLERANCE) break;
            double step;
            if (bestSlope * closure.branch < 0.25) {
                step = closure.branch * Math.min(closure.maximumStep, Math.max(0.25, closure.length - bestDist + 0.1));
            } else {
                step = Math.clamp(-bestErr / bestSlope, -closure.maximumStep, closure.maximumStep);
            }
            double nextS = Math.clamp(s + step, path.minimumDistance(), path.maximumDistance());
            if (Math.abs(nextS - s) <= 1e-10) break;
            Shape nextShape = tryShape(first, last, nextS);
            if (nextShape == null) {
                nextS = (s + nextS) * 0.5;
                nextShape = tryShape(first, last, nextS);
                if (nextShape == null) break;
            }
            Vector nextDiff = nextShape.pose.transform(closure.localPivot).subtract(closure.parentPivot);
            double nextDist = length(nextDiff);
            double nextErr = nextDist - closure.length;
            double nextSlope = nextDist > TOLERANCE
                    ? nextDiff.scale(1.0 / nextDist).dot(nextShape.first.sample.tangent()) : closure.branch;
            boolean improvedBranch = bestSlope * closure.branch <= TOLERANCE && nextSlope * closure.branch > TOLERANCE;
            boolean improvedErr = (nextSlope * closure.branch > TOLERANCE || bestSlope * closure.branch <= TOLERANCE)
                    && Math.abs(nextErr) < Math.abs(bestErr);
            if (improvedBranch || improvedErr) {
                s = nextS; bestShape = nextShape; bestDiff = nextDiff;
                bestDist = nextDist; bestErr = nextErr; bestSlope = nextSlope;
            } else {
                double halfS = (s + nextS) * 0.5;
                Shape halfShape = tryShape(first, last, halfS);
                if (halfShape == null) break;
                Vector halfDiff = halfShape.pose.transform(closure.localPivot).subtract(closure.parentPivot);
                double halfDist = length(halfDiff);
                double halfErr = halfDist - closure.length;
                double halfSlope = halfDist > TOLERANCE
                        ? halfDiff.scale(1.0 / halfDist).dot(halfShape.first.sample.tangent()) : closure.branch;
                if (Math.abs(halfErr) < Math.abs(bestErr) && halfSlope * closure.branch > TOLERANCE) {
                    s = halfS; bestShape = halfShape; bestDiff = halfDiff;
                    bestDist = halfDist; bestErr = halfErr; bestSlope = halfSlope;
                } else {
                    break;
                }
            }
        }
        boolean hitRouteEnd = s <= path.minimumDistance() + TOLERANCE || s >= path.maximumDistance() - TOLERANCE;
        if (hitRouteEnd && Math.abs(bestErr) > closure.extension + ROUTE_END_TOLERANCE)
            throw new ConstraintFailure("Support cursor is outside the supplied route: " + s);
        return new CoupledShape(bestShape, bestErr > closure.extension + POSITION_TOLERANCE);
    }

    private Shape tryShape(BogeyDefinition first, BogeyDefinition last, double distance) {
        try { return shape(first, last, distance); }
        catch (ConstraintFailure ignored) { return null; }
    }

    private static BogeyPosition position(BogeyDefinition bogey, RailPoint point, BodyPose pose) {
        Vector attachment = pose.transform(bogey.mount().bodyPoint());
        Vector delta = attachment.subtract(point.pivot);
        Vector right = point.frame.rotate(new Point3(1, 0, 0));
        double lateral = delta.dot(right), vertical = delta.dot(point.sample.normal());
        double suspension = Math.clamp(lateral, -limit(bogey), limit(bogey));
        // Keep longitudinal departure too: dropping it disconnects the bogey from its body.
        Vector offset = delta.subtract(right.scale(suspension));
        return new BogeyPosition(point.distance, lateral, vertical, point.sample, add(point.pivot, offset),
                attachment, add(point.sample.position(), offset), suspension, offset);
    }

    private static double limit(BogeyDefinition bogey) {
        return bogey.mount().type() == BogeyModel.MountType.BOLSTERLESS ? bogey.mount().lateralLimit() : 0;
    }

    /**
     * Stage 1 -> Stage 2: Fixed-step analytic wheelbase solve with bolsterless lateral sagitta travel
     * (allows non-convergence inside the route; pure deterministic function of distance so +/- travel
     * and swapping first <-> last are strictly reversible).
     */
    private Shape shape(BogeyDefinition first, BogeyDefinition last, double distance) {
        RailPoint a = rail(first, distance);
        if (first.id().equals(last.id())) {
            BodyPose frame = a.frame;
            BodyPose pose = new BodyPose(a.pivot.subtract(frame.rotate(first.mount().bodyPoint())), frame.yaw(), frame.pitch(), frame.roll());
            return new Shape(pose, a, a);
        }
        Vector localChord = vector(last.mount().bodyPoint()).subtract(vector(first.mount().bodyPoint()));
        double span = length(localChord);
        double direction = Math.signum(last.offset() - first.offset());
        if (direction == 0) throw new ConstraintFailure("End supports need a longitudinal separation");
        double start = distance - first.mount().trackPivot().z() + last.mount().trackPivot().z();
        double lower = direction > 0 ? Math.max(path.minimumDistance(), start + TOLERANCE) : path.minimumDistance();
        double upper = direction < 0 ? Math.min(path.maximumDistance(), start - TOLERANCE) : path.maximumDistance();
        if (lower >= upper) throw new ConstraintFailure("Support cursor is outside the supplied route: " + start);

        double maxStep = Math.max(1, span);
        double s = Math.clamp(start + last.offset() - first.offset(), lower, upper);
        RailPoint bestB = rail(last, s);
        EndAttachments bestAttached = attachments(first, last, a, bestB);
        double bestErr = length(bestAttached.last.subtract(bestAttached.first)) - span;
        for (int i = 0; i < MAX_WHEELBASE_ITERATIONS && Math.abs(bestErr) > TOLERANCE; i++) {
            Vector chord = bestAttached.last.subtract(bestAttached.first);
            double chordLen = length(chord);
            double slope = chordLen > TOLERANCE ? chord.scale(1.0 / chordLen).dot(bestB.sample.tangent()) : direction;
            if (Math.abs(slope) < 0.25) slope = Math.copySign(0.25, slope == 0 ? direction : slope);
            double step = Math.clamp(-bestErr / slope, -maxStep, maxStep);
            double nextS = Math.clamp(s + step, lower, upper);
            if (Math.abs(nextS - s) <= 1e-10) break;
            RailPoint nextB = rail(last, nextS);
            EndAttachments nextAttached = attachments(first, last, a, nextB);
            double nextErr = length(nextAttached.last.subtract(nextAttached.first)) - span;
            if (Math.abs(nextErr) < Math.abs(bestErr)) {
                s = nextS; bestB = nextB; bestAttached = nextAttached; bestErr = nextErr;
            } else {
                double halfS = Math.clamp(s + (nextS - s) * 0.5, lower, upper);
                RailPoint halfB = rail(last, halfS);
                EndAttachments halfAttached = attachments(first, last, a, halfB);
                double halfErr = length(halfAttached.last.subtract(halfAttached.first)) - span;
                if (Math.abs(halfErr) < Math.abs(bestErr)) {
                    s = halfS; bestB = halfB; bestAttached = halfAttached; bestErr = halfErr;
                } else {
                    break;
                }
            }
        }
        // Only reject on physical route-end overrun; numerical residual inside the route is allowed.
        boolean hitRouteEnd = (direction > 0 && s >= path.maximumDistance() - TOLERANCE)
                || (direction < 0 && s <= path.minimumDistance() + TOLERANCE);
        if (hitRouteEnd && Math.abs(bestErr) > ROUTE_END_TOLERANCE)
            throw new ConstraintFailure("Support cursor is outside the supplied route: " + s);

        Vector firstAttachment = bestAttached.first, lastAttachment = bestAttached.last;
        // Match the registered local support chord to the actual world chord. This also
        // preserves unequal mount heights and transverse offsets, not just a Z-axis wheelbase.
        Vector localForward = localChord.normalized();
        Vector localUp = perpendicular(new Vector(0, 1, 0), localForward);
        Vector localRight = cross(localForward, localUp);
        Vector forward = lastAttachment.subtract(firstAttachment).normalized();
        Vector up = perpendicular(add(a.sample.normal(), bestB.sample.normal()), forward);
        Vector right = cross(forward, up);
        Vector y = add(add(right.scale(localRight.y()), up.scale(localUp.y())), forward.scale(localForward.y()));
        Vector z = add(add(right.scale(localRight.z()), up.scale(localUp.z())), forward.scale(localForward.z()));
        Vector x = add(add(right.scale(localRight.x()), up.scale(localUp.x())), forward.scale(localForward.x()));
        BodyPose rotation = rotation(x, y, z);
        // Anchor body position at the symmetric midpoint of both end attachments so swapping
        // first <-> last produces the mathematically identical BodyPose.
        Vector midAttachment = add(firstAttachment, lastAttachment).scale(0.5);
        Point3 pFirst = first.mount().bodyPoint(), pLast = last.mount().bodyPoint();
        Point3 midBodyPoint = new Point3((pFirst.x() + pLast.x()) * 0.5,
                (pFirst.y() + pLast.y()) * 0.5, (pFirst.z() + pLast.z()) * 0.5);
        BodyPose pose = new BodyPose(midAttachment.subtract(rotation.rotate(midBodyPoint)),
                rotation.yaw(), rotation.pitch(), rotation.roll());
        return new Shape(pose, a, bestB);
    }

    /**
     * A bounded geometric suspension approximation, not an invented spring/force model.
     * The track's midpoint departs from the chord midpoint on a curve. Project that sagitta
     * into each end's own lateral axis, limited by its registered travel, so the body can
     * follow the bend while the bogey bases remain on rail. Both offsets are evaluated
     * inside the rigid-chord equation; reversing or swapping ends uses the same midpoint.
     * Intermediate supports do not contribute to this body-pose construction.
     */
    private EndAttachments attachments(BogeyDefinition first, BogeyDefinition last, RailPoint a, RailPoint b) {
        double firstLimit = limit(first), lastLimit = limit(last);
        if (firstLimit == 0 && lastLimit == 0) return new EndAttachments(a.pivot, b.pivot);
        var middle = track((a.distance + b.distance) * .5);
        Point3 firstPivot = first.mount().trackPivot(), lastPivot = last.mount().trackPivot();
        Point3 middlePivot = new Point3((firstPivot.x() + lastPivot.x()) * .5,
                (firstPivot.y() + lastPivot.y()) * .5, (firstPivot.z() + lastPivot.z()) * .5);
        Vector sagitta = middle.frame.transform(middlePivot).subtract(add(a.pivot, b.pivot).scale(.5));
        Vector firstRight = a.frame.rotate(new Point3(1, 0, 0));
        Vector lastRight = b.frame.rotate(new Point3(1, 0, 0));
        return new EndAttachments(add(a.pivot, firstRight.scale(Math.clamp(sagitta.dot(firstRight), -firstLimit, firstLimit))),
                add(b.pivot, lastRight.scale(Math.clamp(sagitta.dot(lastRight), -lastLimit, lastLimit))));
    }

    private RailPoint rail(BogeyDefinition bogey, double distance) {
        TrackReference reference = track(distance);
        return new RailPoint(distance, reference.sample, reference.frame, reference.frame.transform(bogey.mount().trackPivot()));
    }

    private TrackReference track(double distance) {
        if (!Double.isFinite(distance) || distance < path.minimumDistance() || distance > path.maximumDistance())
            throw new ConstraintFailure("Support cursor is outside the supplied route: " + distance);
        return trackCache.computeIfAbsent(distance, cursor -> {
            var sample = path.sample(cursor);
            return new TrackReference(sample, trackFrame(sample));
        });
    }

    private static BodyPose rotation(Vector x, Vector y, Vector z) {
        return new BodyPose(new Vector(0, 0, 0), Math.atan2(z.x(), z.z()),
                Math.asin(Math.clamp(-z.y(), -1, 1)), Math.atan2(x.y(), y.y()));
    }

    private static Vector perpendicular(Vector up, Vector forward) {
        return up.subtract(forward.scale(up.dot(forward))).normalized();
    }
    private static EndpointPose endpoint(CouplingEndpoint endpoint, BodyPose pose) {
        return new EndpointPose(pose.transform(endpoint.localPivot()), pose.transform(endpoint.localStart()),
                pose.transform(endpoint.localComplete()));
    }
    private record RailPoint(double distance, TrackGeometryView.Sample sample, BodyPose frame, Vector pivot) {}
    private record TrackReference(TrackGeometryView.Sample sample, BodyPose frame) {}
    private record Shape(BodyPose pose, RailPoint first, RailPoint last) {}
    private record EndAttachments(Vector first, Vector last) {}
    private record CoupledShape(Shape shape, boolean broken) {}
    private record Placed(Shape shape, Map<UUID, BogeyPosition> positions) {}
    private record CouplerClosure(Vector parentPivot, Point3 localPivot, double length, double extension,
                                  double maximumStep, int branch) {}
}
