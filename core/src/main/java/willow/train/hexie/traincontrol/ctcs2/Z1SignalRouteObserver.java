package willow.train.hexie.traincontrol.ctcs2;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.SignalPathIndex;
import willow.train.hexie.track.engine.SignalPathIndex.Occurrence;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed;

/**
 * Pure-Java Z1 -> Z5 route observer feeding live {@link SignalPathIndex} signal windows and
 * downstream block-section track-edge occupancy to the equipped on-board system
 * via {@link ExternalDispatchFeed.RouteObservation}.
 * Depends strictly on Z1 {@code track} and Z5 {@code traincontrol} (zero Z3 coupling).
 */
public final class Z1SignalRouteObserver {
    public static final double DEFAULT_SIGHT_METERS = 300.0;
    public static final double DEFAULT_MARGIN_METERS = 250.0;
    public static final double CTCS2_SERVICE_DECEL_MPS2 = 0.8;
    private static final int MAX_CACHED_ROUTES_PER_NETWORK = 64;

    private record CacheKey(long topologyRevision, List<DirectedEdge> routeEdges) {}

    private static final Map<TrackNetwork, Map<CacheKey, SignalPathIndex>> INDEX_CACHE = new WeakHashMap<>();

    private Z1SignalRouteObserver() {}

    private static SignalPathIndex cachedIndex(TrackNetwork network, List<DirectedEdge> routeEdges) {
        long rev = network.topologyRevision();
        List<DirectedEdge> keyEdges = List.copyOf(routeEdges);
        CacheKey key = new CacheKey(rev, keyEdges);
        synchronized (INDEX_CACHE) {
            Map<CacheKey, SignalPathIndex> perNet = INDEX_CACHE.computeIfAbsent(network, k ->
                    new LinkedHashMap<>(16, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(Map.Entry<CacheKey, SignalPathIndex> eldest) {
                            return size() > MAX_CACHED_ROUTES_PER_NETWORK;
                        }
                    });
            SignalPathIndex cached = perNet.get(key);
            if (cached != null) return cached;
            SignalPathIndex built = network.signalPathIndex(keyEdges, false);
            perNet.put(key, built);
            return built;
        }
    }

    /** Precise longitudinal occupancy position on a Z1 track edge (arc-length in meters along the edge's FORWARD direction). */
    public record OccupiedTrackPoint(long edgeId, double sM) {}

    /**
     * Observes upcoming Z1 signal anchors along {@code routeEdges} from {@code headDistanceM},
     * using coarse whole-edge occupancy IDs ({@code occupiedEdgeIds}).
     */
    public static ExternalDispatchFeed.RouteObservation observe(
            TrackNetwork network,
            TrackRoute route,
            List<DirectedEdge> routeEdges,
            double headDistanceM,
            double speedMps,
            int cabDirection,
            Set<Long> occupiedEdgeIds,
            String trainNumber,
            String clockTime) {
        return observeInternal(network, route, routeEdges, headDistanceM, speedMps, cabDirection,
                occupiedEdgeIds, null, trainNumber, clockTime);
    }

    /**
     * Observes upcoming Z1 signal anchors along {@code routeEdges} from {@code headDistanceM},
     * using exact sub-edge longitudinal occupancy coordinates ({@code occupiedPoints}) so trains
     * anywhere within {@code [signal_k, signal_{k+1})} — including upstream of the next signal on
     * {@code nextLeg} or between two signals sharing an edge — mark the exact protecting signal BLOCKED.
     */
    public static ExternalDispatchFeed.RouteObservation observePrecise(
            TrackNetwork network,
            TrackRoute route,
            List<DirectedEdge> routeEdges,
            double headDistanceM,
            double speedMps,
            int cabDirection,
            Collection<OccupiedTrackPoint> occupiedPoints,
            String trainNumber,
            String clockTime) {
        return observeInternal(network, route, routeEdges, headDistanceM, speedMps, cabDirection,
                null, occupiedPoints, trainNumber, clockTime);
    }

    private static ExternalDispatchFeed.RouteObservation observeInternal(
            TrackNetwork network,
            TrackRoute route,
            List<DirectedEdge> routeEdges,
            double headDistanceM,
            double speedMps,
            int cabDirection,
            Set<Long> occupiedEdgeIds,
            Collection<OccupiedTrackPoint> occupiedPoints,
            String trainNumber,
            String clockTime) {
        if (network == null || route == null || routeEdges == null || routeEdges.isEmpty()
                || routeEdges.size() != route.segmentCount() || !Double.isFinite(headDistanceM) || !Double.isFinite(speedMps)) {
            return ExternalDispatchFeed.RouteObservation.UNAVAILABLE;
        }
        int step = cabDirection < 0 ? -1 : 1;
        double brakingM = speedMps * speedMps / (2.0 * CTCS2_SERVICE_DECEL_MPS2);
        double aheadM = Math.max(DEFAULT_SIGHT_METERS, brakingM + DEFAULT_MARGIN_METERS);
        int head = route.segmentIndex(Math.max(0, Math.min(route.maximumDistance(), headDistanceM)), step);

        // Stop at the first backend boundary, even if this backend owns more legs further ahead.
        var host = network.backendHost();
        var owner = host.forEdge(routeEdges.get(head).edgeId());
        int lastLeg = head;
        for (int i = head + step; i >= 0 && i < routeEdges.size(); i += step) {
            if (host.forEdge(routeEdges.get(i).edgeId()) != owner) break;
            lastLeg = i;
        }

        SignalPathIndex index = cachedIndex(network, routeEdges);
        List<Occurrence> signals = index.between(headDistanceM, headDistanceM + step * aheadM);
        int firstLeg = Math.min(head, lastLeg);
        int endLeg = Math.max(head, lastLeg);
        signals.removeIf(hit -> {
            int leg = hit.legIndex();
            if (leg < firstLeg || leg > endLeg) return true;
            Direction direction = routeEdges.get(leg).direction();
            return hit.anchor().facing() != (step > 0 ? direction : direction.opposite());
        });

        List<ExternalDispatchFeed.Section> sections = new ArrayList<>(signals.size());
        double occupied = firstOccupiedPosition(route, routeEdges, signals, head, lastLeg, step, occupiedPoints);
        for (int i = 0; i < signals.size(); i++) {
            Occurrence signal = signals.get(i);
            Occurrence next = i + 1 < signals.size() ? signals.get(i + 1) : null;
            // The exact block is [signal, next) in travel order. Stop at the first blocked signal.
            boolean blocked = occupiedEdgeIds != null
                    ? occupiedLeg(routeEdges, occupiedEdgeIds, signal, next, lastLeg, step)
                    : Double.isFinite(occupied) && (next == null || occupied < step * next.routeM() - 1e-6);
            sections.add(new ExternalDispatchFeed.Section(
                    "sig_" + signal.anchor().signalId(),
                    Math.abs(signal.routeM() - headDistanceM),
                    blocked ? ExternalDispatchFeed.Occupancy.BLOCKED : ExternalDispatchFeed.Occupancy.CLEAR,
                    false));
            if (blocked) break;
        }

        return new ExternalDispatchFeed.RouteObservation(
                null,
                "",
                sections.isEmpty() ? "" : "HeXie",
                trainNumber == null ? "" : trainNumber,
                clockTime == null ? "" : clockTime,
                "",
                sections,
                List.of(),
                false,
                false,
                true,
                null,
                true);
    }

    /** Measure in travel order so the same interval comparisons apply in both directions. */
    private static double firstOccupiedPosition(TrackRoute route, List<DirectedEdge> edges, List<Occurrence> signals,
                                                int head, int lastLeg, int step, Collection<OccupiedTrackPoint> points) {
        if (signals.isEmpty() || points == null || points.isEmpty()) return Double.POSITIVE_INFINITY;
        var byEdge = new HashMap<Long, List<OccupiedTrackPoint>>();
        for (var point : points) {
            if (point != null) byEdge.computeIfAbsent(point.edgeId(), id -> new ArrayList<>()).add(point);
        }
        double start = step * signals.get(0).routeM() - 1e-6;
        double closest = Double.POSITIVE_INFINITY;
        for (int i = head; i != lastLeg + step; i += step) {
            DirectedEdge edge = edges.get(i);
            double length = route.segmentLength(i);
            for (var point : byEdge.getOrDefault(edge.edgeId(), List.of())) {
                double s = Math.max(0, Math.min(length, point.sM()));
                if (edge.direction() == Direction.BACKWARD) s = length - s;
                double position = step * (route.segmentStart(i) + s);
                if (position >= start) closest = Math.min(closest, position);
            }
        }
        return closest;
    }

    private static boolean occupiedLeg(List<DirectedEdge> edges, Set<Long> occupied, Occurrence signal,
                                       Occurrence next, int lastLeg, int step) {
        if (occupied.isEmpty()) return false;
        // With only edge IDs, always include the signal's own leg, even when it also hosts the next signal.
        int first = signal.legIndex();
        int end = next == null ? lastLeg : next.legIndex() == first ? first : next.legIndex() - step;
        for (int i = first; i != end + step; i += step) {
            if (occupied.contains(edges.get(i).edgeId())) return true;
        }
        return false;
    }
}
