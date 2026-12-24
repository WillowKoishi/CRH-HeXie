package willow.train.hexie.running.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BogeyPosition;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;

/** The existing route segments to keep, with an exclusive end index. */
record RouteWindow(RouteBinding binding, int first, int end) {
    private static final double EXTEND_MARGIN_M = 64.0;
    private static final double EXTEND_CHUNK_M = 192.0;
    private static final double TRIM_THRESHOLD_M = 320.0;
    private static final double KEEP_MARGIN_M = 128.0;

    /** The distance shift keeps every saved bogey on its original world contact. */
    record Change(RouteBinding binding, double shift, int firstKept) {}

    static Change attach(String dimension, TrackNetwork network, List<DirectedEdge> edges, double lookahead) {
        List<DirectedEdge> before = network.walkBefore(edges.get(0), lookahead, 0, List.of());
        List<DirectedEdge> after = network.walkForward(edges.get(edges.size() - 1), lookahead, Set.of());
        List<DirectedEdge> ordered = join(before, edges, after);
        TrackRoute route = TrackRoute.directed(segments(network, ordered));
        return new Change(new RouteBinding(dimension, route, ordered, network),
                route.segmentStart(before.size()), before.size());
    }

    private record Bogeys(double min, double max) {
        static Bogeys span(Solution placement) {
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            for (BogeyPosition bp : placement.bogeyPositions().values()) {
                if (bp.seatDriven()) continue;
                min = Math.min(min, bp.distance());
                max = Math.max(max, bp.distance());
            }
            return Double.isFinite(min) && Double.isFinite(max) ? new Bogeys(min, max) : null;
        }

        RouteWindow retain(RouteBinding binding, double margin, boolean trimStart, boolean trimEnd) {
            TrackRoute route = binding.route();
            // At exact joints, keep the segment on the inside of the window.
            int first = trimStart ? route.segmentIndex(Math.max(0, min - margin), 1) : 0;
            int end = trimEnd ? route.segmentIndex(Math.min(route.length(), max + margin), -1) + 1
                    : route.segmentCount();
            return new RouteWindow(binding, first, end);
        }
    }

    static RouteWindow occupied(RouteBinding binding, Solution placement) {
        Bogeys span = Bogeys.span(placement);
        return span == null ? null : span.retain(binding, 0.5, true, true);
    }

    /** Extend near the ends. Trim the far side at the same time to avoid another rebind. */
    static Change slide(RouteBinding binding, Solution placement, double speed, int steer, List<DirectedEdge> plan) {
        Bogeys span = Bogeys.span(placement);
        if (span == null) return null;
        double extend = Math.max(EXTEND_MARGIN_M, Math.abs(speed) * 1.25);
        double keep = Math.max(KEEP_MARGIN_M, extend + 32.0);
        double trim = Math.max(TRIM_THRESHOLD_M, keep + EXTEND_CHUNK_M);
        double left = span.min() - binding.route().minimumDistance();
        double right = binding.route().maximumDistance() - span.max();
        boolean prepend = left < extend;
        boolean append = right < extend;
        boolean trimStart = left > trim || (append && left > keep);
        boolean trimEnd = right > trim || (prepend && right > keep);
        if (!prepend && !append && !trimStart && !trimEnd) return null;

        return span.retain(binding, keep, trimStart, trimEnd)
                .extend(prepend ? EXTEND_CHUNK_M : 0, append ? EXTEND_CHUNK_M : 0, steer, plan);
    }

    Change extend(double behind, double ahead, int steer, List<DirectedEdge> plan) {
        TrackNetwork network = binding.network();
        List<DirectedEdge> edges = binding.edges();
        List<DirectedEdge> before = behind > 0
                ? network.walkBefore(edges.get(first), behind, steer, plan) : List.of();
        List<DirectedEdge> after = ahead > 0
                ? network.walkForward(edges.get(end - 1), ahead, Set.of(), steer, plan) : List.of();
        if (first == 0 && end == edges.size() && before.isEmpty() && after.isEmpty()) return null;

        List<DirectedEdge> ordered = join(before, edges.subList(first, end), after);
        if (first == before.size() && ordered.equals(edges)) return null;

        // Keep the exact arc maps of the occupied span, including its cant and curve samples.
        TrackRoute route = binding.route().slice(first, end)
                .extendedDirected(segments(network, before), segments(network, after));
        double shift = route.segmentStart(before.size()) - binding.route().segmentStart(first);
        return new Change(new RouteBinding(binding.dimensionId(), route, ordered, network), shift, before.size());
    }

    private static List<DirectedEdge> join(
            List<DirectedEdge> before, List<DirectedEdge> kept, List<DirectedEdge> after) {
        if (before.isEmpty() && after.isEmpty()) return kept;
        List<DirectedEdge> result = new ArrayList<>(before.size() + kept.size() + after.size());
        result.addAll(before);
        result.addAll(kept);
        result.addAll(after);
        return result;
    }

    private static List<TrackRoute.DirectedSegment> segments(TrackNetwork network, List<DirectedEdge> edges) {
        if (edges.isEmpty()) return List.of();
        List<TrackRoute.DirectedSegment> out = new ArrayList<>(edges.size());
        for (DirectedEdge edge : edges) {
            out.add(new TrackRoute.DirectedSegment(
                    network.arcLength(edge.edgeId()), edge.direction() == Direction.BACKWARD));
        }
        return out;
    }
}
