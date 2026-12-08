package willow.train.hexie.running.dynamics;

import java.util.List;
import java.util.Objects;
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

    /** Maps a route distance onto its exact directed edge and edge-local arc length in metres. */
    public EdgePosition locateEdge(double routeDistanceM) {
        double clamped = MathClamp.clamp(routeDistanceM, route.minimumDistance(), route.maximumDistance());
        TrackRoute.Location loc = route.locate(clamped);
        int segIdx = loc.segmentIndex();
        DirectedEdge directed = edges.get(segIdx);
        double segLen = route.segmentLength(segIdx);
        double segStart = route.segmentStart(segIdx);
        double localOffset = MathClamp.clamp(clamped - segStart, 0.0, segLen);
        double edgeArcLength = directed.direction() == Direction.FORWARD ? localOffset : segLen - localOffset;
        return new EdgePosition(directed.edgeId(), edgeArcLength, directed.direction());
    }
}
