package willow.train.hexie.running.dynamics;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongPredicate;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;

/**
 * Optional binding between a {@link TrackRoute} and its underlying Z1 {@link TrackNetwork} directed edges.
 * Enables exact per-bogey edge/arc-length reporting in API-2 {@code ConsistMotionStep} and
 * {@code RegionPatch} missing-edge derailment detection.
 */
public record RouteBinding(String dimensionId, TrackRoute route, List<DirectedEdge> edges,
                           TrackNetwork network) {
    public record EdgePosition(long edgeId, double edgeArcLengthM, Direction direction) {}

    public RouteBinding {
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(route, "route");
        edges = List.copyOf(edges);
        if (edges.size() != route.segmentCount()) {
            throw new IllegalArgumentException("RouteBinding edges count must match TrackRoute segmentCount");
        }
    }

    /** Inclusive segment indices of the contiguous track belonging to the provider under the leading bogey. */
    public record Section(int first, int head, int last) {}

    /** Check existing directed joins against the live topology without selecting a different turnout. */
    public boolean connectedSpan(int first, int last) {
        if (network == null) return true;
        if (first == last) return network.hasEdge(edges.get(first).edgeId());
        for (int i = first + 1; i <= last; i++) {
            if (!network.isConnected(edges.get(i - 1), edges.get(i))) return false;
        }
        return true;
    }

    /** At a joint use the segment being entered, including when travelling backwards. */
    public Section sectionAt(double headDistanceM, int travelDirection, LongPredicate ownsEdge) {
        if (!Double.isFinite(headDistanceM)) return null;
        double d = MathClamp.clamp(headDistanceM, route.minimumDistance(), route.maximumDistance());
        int head = route.segmentIndex(d, travelDirection);
        if (!ownsEdge.test(edges.get(head).edgeId())) return null;
        int first = head;
        int last = head;
        while (first > 0 && ownsEdge.test(edges.get(first - 1).edgeId())) first--;
        while (last + 1 < edges.size() && ownsEdge.test(edges.get(last + 1).edgeId())) last++;
        return new Section(first, head, last);
    }

    /** Tests just the occupied span; unoccupied approach and departure track do not count. */
    public boolean ownsSpan(double minM, double maxM, LongPredicate ownsEdge) {
        if (!Double.isFinite(minM) || !Double.isFinite(maxM) || minM > maxM) return false;
        int first = route.segmentIndex(MathClamp.clamp(minM, route.minimumDistance(), route.maximumDistance()));
        int last = route.segmentIndex(MathClamp.clamp(maxM, route.minimumDistance(), route.maximumDistance()));
        for (int i = first; i <= last; i++) {
            if (!ownsEdge.test(edges.get(i).edgeId())) return false;
        }
        return true;
    }

    /** Visit only segments crossed by the leading wheel, including a stop on a segment joint. */
    public double firstStop(UUID trainId, double before, double after) {
        if (network == null || edges.isEmpty() || !Double.isFinite(before) || !Double.isFinite(after)
                || Math.abs(after - before) < 1e-10) return Double.NaN;
        int step = after > before ? 1 : -1;
        double start = MathClamp.clamp(before, route.minimumDistance(), route.maximumDistance());
        double end = MathClamp.clamp(after, route.minimumDistance(), route.maximumDistance());
        int first = route.segmentIndex(start, step);
        int last = route.segmentIndex(end, step);
        for (int i = first; i != last + step; i += step) {
            DirectedEdge edge = edges.get(i);
            var backend = network.backendHost().forEdge(edge.edgeId()).automationBackend().orElse(null);
            if (backend == null) continue;
            double length = route.segmentLength(i);
            double origin = route.segmentStart(i) + (step < 0 ? length : 0);
            double from = MathClamp.clamp(step * (start - origin), 0, length);
            double to = MathClamp.clamp(step * (end - origin), 0, length);
            double distance = backend.firstStopOnEdge(trainId, dimensionId, step > 0 ? edge : edge.reverse(),
                    length, from, to);
            if (Double.isFinite(distance) && distance >= from && distance <= to) return origin + step * distance;
        }
        return Double.NaN;
    }

    /** Maps route distance to the directed edge and distance from its canonical start, in metres. */
    public EdgePosition locateEdge(double routeDistanceM) {
        double clamped = MathClamp.clamp(routeDistanceM, route.minimumDistance(), route.maximumDistance());
        int segIdx = route.segmentIndex(clamped);
        DirectedEdge directed = edges.get(segIdx);
        double segLen = route.segmentLength(segIdx);
        double segStart = route.segmentStart(segIdx);
        double localOffset = MathClamp.clamp(clamped - segStart, 0.0, segLen);
        double edgeArcLength = directed.direction() == Direction.FORWARD ? localOffset : segLen - localOffset;
        return new EdgePosition(directed.edgeId(), edgeArcLength, directed.direction());
    }
}
