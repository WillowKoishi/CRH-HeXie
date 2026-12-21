package willow.train.hexie.running.runtime;

import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.track.graph.TrackGeometry.Vector;

/** Conservative broad phase only. Coupler and bogey tests still decide whether two trains touch. */
final class TrainContactBounds {
    private static final double END_MARGIN = 24.0;
    private static final double PAIR_MARGIN = 16.0;
    private static final double LOOKAHEAD_SECONDS = 0.15;

    private double x, y, z, radius;

    boolean update(ConsistTopology train, Solution placement, double speed, double dt) {
        if (placement == null || train.orderedCarriages().isEmpty()) return false;
        var first = placement.bodyPoses().get(train.frontCarriageId());
        var last = placement.bodyPoses().get(train.rearCarriageId());
        if (first == null || last == null) return false;

        Vector a = first.position(), b = last.position();
        x = 0.5 * (a.x() + b.x());
        y = 0.5 * (a.y() + b.y());
        z = 0.5 * (a.z() + b.z());
        double halfSpan = 0.5 * Math.sqrt(square(a.x() - b.x()) + square(a.y() - b.y()) + square(a.z() - b.z()));

        // On a tight bend the middle of the consist can be much farther away than either end.
        // Also cover off-center bogeys and long couplers on custom vehicles.
        double reachSq = square(halfSpan + END_MARGIN);
        for (var bogey : placement.bogeyPositions().values()) {
            reachSq = Math.max(reachSq, distanceSq(bogey.position()));
        }
        for (var endpoint : placement.endpointPoses().values()) {
            reachSq = Math.max(reachSq, distanceSq(endpoint.complete()));
        }
        radius = Math.sqrt(reachSq) + Math.abs(speed) * Math.max(LOOKAHEAD_SECONDS, dt);
        return true;
    }

    boolean near(TrainContactBounds other) {
        double limit = radius + other.radius + PAIR_MARGIN;
        return square(x - other.x) + square(y - other.y) + square(z - other.z) <= limit * limit;
    }

    private double distanceSq(Vector point) {
        return square(x - point.x()) + square(y - point.y()) + square(z - point.z());
    }

    private static double square(double value) {
        return value * value;
    }
}
