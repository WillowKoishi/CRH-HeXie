package willow.train.hexie.track.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.EdgeGeometry;

/** Projects one query onto eligible polylines. Compare ties against the global extrema, never pairwise. */
final class TrackProjection {
    private static final double DISTANCE_SQUARED_TOLERANCE = 1e-12;
    private static final double ALIGNMENT_TOLERANCE = 1e-9;
    private final Point3 origin;
    private final Point3 heading;
    private final double radius;
    private final double radiusSquared;
    private final List<Candidate> candidates = new ArrayList<>(2);
    private double minimum = Double.POSITIVE_INFINITY;

    TrackProjection(Point3 origin, Point3 preferred, double radius) {
        this.origin = origin;
        this.heading = unit(preferred);
        this.radius = radius;
        radiusSquared = Math.nextUp(radius * radius);
    }

    private static Point3 unit(Point3 vector) {
        if (vector == null) return null;
        double length = Math.hypot(Math.hypot(vector.x(), vector.y()), vector.z());
        if (!Double.isFinite(length) || length < 1e-6) return null;
        return new Point3(vector.x() / length, vector.y() / length, vector.z() / length);
    }

    void include(EdgeGeometry geometry) {
        var points = geometry.samples();
        double arc = 0;
        for (int i = 1; i < points.size(); i++) {
            arc += project(geometry, i - 1, arc, points.get(i - 1), points.get(i));
        }
    }

    /** Always advance by the segment's length, even if its projection cannot win. */
    private double project(EdgeGeometry geometry, int segment, double arc, Point3 a, Point3 b) {
        double dx = b.x() - a.x(), dy = b.y() - a.y(), dz = b.z() - a.z();
        double lengthSquared = dx * dx + dy * dy + dz * dz;
        if (!Double.isFinite(lengthSquared)) return 0.0;
        double length = Math.sqrt(lengthSquared);
        if (lengthSquared < 1e-12) return length;

        double t = ((origin.x() - a.x()) * dx + (origin.y() - a.y()) * dy + (origin.z() - a.z()) * dz) / lengthSquared;
        if (!Double.isFinite(t)) return length;
        t = Math.max(0.0, Math.min(1.0, t));
        double px = a.x() + dx * t - origin.x();
        double py = a.y() + dy * t - origin.y();
        double pz = a.z() + dz * t - origin.z();
        double squared = px * px + py * py + pz * pz;
        if (!Double.isFinite(squared) || squared > radiusSquared || squared > minimum + DISTANCE_SQUARED_TOLERANCE
                || Math.sqrt(squared) > radius) return length;

        if (minimum > squared + DISTANCE_SQUARED_TOLERANCE) candidates.clear();
        minimum = Math.min(minimum, squared);
        double alignment = heading == null ? 0.0
                : dx / length * heading.x() + dy / length * heading.y() + dz / length * heading.z();
        candidates.add(new Candidate(geometry, segment, squared, arc + t * length, alignment, t, length));
        return length;
    }

    Optional<TrackNetwork.NearestEdgeHit> result(TrackNetwork network) {
        if (candidates.isEmpty()) return Optional.empty();
        Candidate best = candidates.get(0);
        if (candidates.size() > 1) best = breakTie();
        return Optional.of(best.hit(network.arcLength(best.geometry.edgeId()).length()));
    }

    private Candidate breakTie() {
        // A series of sub-tolerance improvements can leave old candidates outside the final band.
        double limit = minimum + DISTANCE_SQUARED_TOLERANCE;
        double alignment = 0;
        for (var c : candidates) {
            if (c.squared <= limit) alignment = Math.max(alignment, Math.abs(c.alignment));
        }
        Candidate best = null;
        for (var c : candidates) {
            if (c.squared > limit || Math.abs(c.alignment) < alignment - ALIGNMENT_TOLERANCE) continue;
            if (best == null || c.before(best)) best = c;
        }
        return best;
    }

    private record Candidate(EdgeGeometry geometry, int segment, double squared, double arc,
                             double alignment, double fraction, double segmentLength) {
        boolean before(Candidate other) {
            if (geometry.edgeId() != other.geometry.edgeId()) return geometry.edgeId() < other.geometry.edgeId();
            if (squared != other.squared) return squared < other.squared;
            return segment < other.segment;
        }

        TrackNetwork.NearestEdgeHit hit(double length) {
            var start = geometry.samples().get(segment);
            var delta = geometry.samples().get(segment + 1).minus(start);
            var point = start.plus(delta.scale(fraction));
            double offset = Math.max(0.0, Math.min(length, arc));
            boolean reverse = alignment < 0;
            var edge = new DirectedEdge(geometry.edgeId(), reverse ? Direction.BACKWARD : Direction.FORWARD);
            double divisor = reverse ? -segmentLength : segmentLength;
            var tangent = new Point3(delta.x() / divisor, delta.y() / divisor, delta.z() / divisor);
            return new TrackNetwork.NearestEdgeHit(edge, reverse ? length - offset : offset,
                    point, tangent, Math.sqrt(squared));
        }
    }
}
