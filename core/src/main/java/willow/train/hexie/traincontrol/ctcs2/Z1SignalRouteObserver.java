package willow.train.hexie.traincontrol.ctcs2;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.SignalAnchor;
import willow.train.hexie.track.engine.SignalPathIndex;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;
import willow.train.hexie.traincontrol.cab.CtcsProfile;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed;

/**
 * Pure-Java Z1 -> Z5 route observer feeding live {@link SignalPathIndex} signal windows and
 * downstream block-section track-edge occupancy directly into {@link Ctcs2TrainControlSystem}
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
        if (network == null || route == null || routeEdges == null || routeEdges.isEmpty()) {
            return ExternalDispatchFeed.RouteObservation.UNAVAILABLE;
        }
        Direction travel = cabDirection < 0 ? Direction.BACKWARD : Direction.FORWARD;

        // Reuse cached Z1 SignalPathIndex keyed by TrackNetwork topologyRevision + routeEdges
        SignalPathIndex index = cachedIndex(network, routeEdges);
        SignalPathIndex.Window window = index.new Window();
        SignalPathIndex.Delta delta = window.slide(
                headDistanceM,
                travel,
                DEFAULT_SIGHT_METERS,
                Math.abs(speedMps),
                v -> (v * v) / (2.0 * CTCS2_SERVICE_DECEL_MPS2),
                DEFAULT_MARGIN_METERS);

        // Collect ahead signal anchors whose facing matches our effective travel direction along that edge,
        // and simultaneously map any precise OccupiedTrackPoints onto route-space s coordinates.
        record DistAnchor(SignalAnchor anchor, double aheadDistanceM, double sOnRoute, int legIndex) {}
        List<DistAnchor> aheadAnchors = new ArrayList<>();
        List<Double> occupiedRouteCoords = (occupiedPoints != null && !occupiedPoints.isEmpty()) ? new ArrayList<>() : List.of();
        double edgeStartM = 0.0;
        for (int i = 0; i < routeEdges.size(); i++) {
            DirectedEdge de = routeEdges.get(i);
            double edgeLen = route.segmentLength(i);
            Direction effectiveEdgeTravel = (travel == Direction.FORWARD)
                    ? de.direction()
                    : de.direction().opposite();
            for (SignalAnchor a : delta.subscribe()) {
                if (a.edgeId() != de.edgeId()) continue;
                if (a.facing() != effectiveEdgeTravel) continue;
                double sOnRoute = edgeStartM + (de.direction() == Direction.FORWARD ? a.sM() : (edgeLen - a.sM()));
                double ahead = travel == Direction.FORWARD ? (sOnRoute - headDistanceM) : (headDistanceM - sOnRoute);
                if (ahead >= 0.0) {
                    aheadAnchors.add(new DistAnchor(a, ahead, sOnRoute, i));
                }
            }
            if (occupiedPoints != null && !occupiedPoints.isEmpty()) {
                for (OccupiedTrackPoint pt : occupiedPoints) {
                    if (pt == null || pt.edgeId() != de.edgeId()) continue;
                    double clampedS = Math.max(0.0, Math.min(edgeLen, pt.sM()));
                    double occOnRoute = edgeStartM + (de.direction() == Direction.FORWARD ? clampedS : (edgeLen - clampedS));
                    occupiedRouteCoords.add(occOnRoute);
                }
            }
            edgeStartM += edgeLen;
        }
        aheadAnchors.sort(Comparator.comparingDouble(DistAnchor::aheadDistanceM));

        List<CtcsControl.Section> sections = new ArrayList<>(aheadAnchors.size() + 1);
        int lastLeg = routeEdges.size() - 1;
        for (int k = 0; k < aheadAnchors.size(); k++) {
            DistAnchor da = aheadAnchors.get(k);
            boolean blocked = false;
            if (!occupiedRouteCoords.isEmpty()) {
                // Exact longitudinal block-section occupancy: [sig_k.sOnRoute, sig_{k+1}.sOnRoute) in travel direction
                double blockStart = da.sOnRoute();
                double blockEnd = (k + 1 < aheadAnchors.size())
                        ? aheadAnchors.get(k + 1).sOnRoute()
                        : (travel == Direction.FORWARD ? route.maximumDistance() : route.minimumDistance());
                for (double occS : occupiedRouteCoords) {
                    if (travel == Direction.FORWARD) {
                        if (occS >= blockStart - 1e-6 && (k + 1 < aheadAnchors.size() ? occS < blockEnd - 1e-6 : occS <= blockEnd + 1e-6)) {
                            blocked = true;
                            break;
                        }
                    } else {
                        if (occS <= blockStart + 1e-6 && (k + 1 < aheadAnchors.size() ? occS > blockEnd + 1e-6 : occS >= blockEnd - 1e-6)) {
                            blocked = true;
                            break;
                        }
                    }
                }
            } else if (occupiedEdgeIds != null && !occupiedEdgeIds.isEmpty()) {
                // Coarse edge-level occupancy (when sub-edge sM is unavailable): check this signal's leg and any
                // intermediate edges strictly ahead of the next signal's leg (or up to route end for the last signal).
                int startLeg = da.legIndex();
                if (travel == Direction.FORWARD) {
                    int endLeg = (k + 1 < aheadAnchors.size())
                            ? Math.max(startLeg, aheadAnchors.get(k + 1).legIndex() - 1)
                            : lastLeg;
                    for (int leg = startLeg; leg <= endLeg; leg++) {
                        if (occupiedEdgeIds.contains(routeEdges.get(leg).edgeId())) {
                            blocked = true;
                            break;
                        }
                    }
                } else {
                    int endLeg = (k + 1 < aheadAnchors.size())
                            ? Math.min(startLeg, aheadAnchors.get(k + 1).legIndex() + 1)
                            : 0;
                    for (int leg = startLeg; leg >= endLeg; leg--) {
                        if (occupiedEdgeIds.contains(routeEdges.get(leg).edgeId())) {
                            blocked = true;
                            break;
                        }
                    }
                }
            }
            sections.add(new CtcsControl.Section(
                    "sig_" + da.anchor().signalId(),
                    da.aheadDistanceM(),
                    blocked ? CtcsControl.Occupancy.BLOCKED : CtcsControl.Occupancy.CLEAR,
                    false));
        }

        // End-of-authority protection at the terminal end of the bound Z1 route
        double remainingToEnd = travel == Direction.FORWARD
                ? Math.max(0.0, route.maximumDistance() - headDistanceM)
                : Math.max(0.0, headDistanceM - route.minimumDistance());
        List<CtcsProfile.SpeedTarget> targets = new ArrayList<>();
        if (remainingToEnd < 16000.0) {
            if (sections.isEmpty() || sections.get(sections.size() - 1).distanceM() <= remainingToEnd) {
                sections.add(new CtcsControl.Section("eoa", remainingToEnd, CtcsControl.Occupancy.BLOCKED, false));
            }
            targets.add(new CtcsProfile.SpeedTarget(remainingToEnd, 0.0));
        }

        int km = (int) Math.floor(Math.max(0.0, headDistanceM) / 1000.0);
        int m = (int) Math.round(Math.max(0.0, headDistanceM) % 1000.0);
        if (m >= 1000) { km++; m = 0; }
        String kmMarker = String.format("K%d+%03d", km, m);

        return new ExternalDispatchFeed.RouteObservation(
                null,
                "",
                sections.isEmpty() ? "" : "CTCS2",
                trainNumber == null ? "" : trainNumber,
                clockTime == null ? "" : clockTime,
                kmMarker,
                sections,
                targets,
                !sections.isEmpty(),
                false,
                true,
                null,
                true);
    }
}
