package willow.train.hexie.traincontrol.spi;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.RouteObservation;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.SpeedTarget;

/** Measures restrictions along the chosen path, including repeated and reverse traversals of an edge. */
public final class RouteLimits {
    private RouteLimits() {}

    public static RouteObservation apply(RouteObservation base, TrackNetwork network, TrackRoute path,
                                         List<DirectedEdge> edges, double head, int direction) {
        if (network == null || !Double.isFinite(head) || head < 0 || head > path.length() || edges.isEmpty()) return base;
        int step = direction < 0 ? -1 : 1;
        int first = path.segmentIndex(head, step);
        double line = base.lineLimitKmh();
        List<SpeedTarget> targets = base.speedRestrictions();
        double previous = Double.NaN;
        for (int i = first; i >= 0 && i < edges.size(); i += step) {
            double kmh = network.edgeAttributes(edges.get(i).edgeId()).maxSpeedMps() * 3.6;
            if (i == first) {
                if (Double.isFinite(kmh)) line = line >= 0 ? Math.min(line, kmh) : kmh;
            } else if (Double.isFinite(kmh) && (!Double.isFinite(previous) || kmh < previous)) {
                double entry = path.segmentStart(i) + (step < 0 ? path.segmentLength(i) : 0);
                var target = new SpeedTarget(Math.max(0, step * (entry - head)), kmh);
                if (!targets.contains(target)) {
                    if (targets == base.speedRestrictions()) targets = new ArrayList<>(targets);
                    targets.add(target);
                }
            }
            previous = kmh;
        }
        if (targets == base.speedRestrictions() && Double.compare(line, base.lineLimitKmh()) == 0) return base;
        if (targets != base.speedRestrictions()) targets.sort(java.util.Comparator.comparingDouble(SpeedTarget::distanceM));
        return new RouteObservation(base.stationTarget(), base.stationLabel(), base.status(), base.trainNumber(),
                base.clockTime(), base.kilometerMarker(), base.sections(), targets, base.navigating(),
                base.waypointTransition(), base.departurePermitted(), base.stationObservation(),
                base.tractionPowerAvailable(), line, base.navigationDirection(), base.scheduleLimitKmh(), base.signal(), base.signalPoints(), base.trackSignal());
    }
}
