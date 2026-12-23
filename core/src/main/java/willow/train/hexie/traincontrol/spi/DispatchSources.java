package willow.train.hexie.traincontrol.spi;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.spi.SignalState;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.RouteObservation;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.SpeedTarget;

/** A track's native blocks remain in force when a separate receiver supplies the cab code. */
public final class DispatchSources {
    private DispatchSources() {}

    public record Available(String id, boolean signalOnly) {}

    public static List<Available> available(List<ExternalDispatchFeed> feeds, UUID train, int direction) {
        return feeds.stream().filter(feed -> feed.supports(train, direction))
                .map(feed -> new Available(feed.sourceId(), feed.signalOnly())).distinct().toList();
    }

    public static RouteObservation observe(List<ExternalDispatchFeed> feeds, UUID train, int direction,
                                           AutomationConfig config) {
        ExternalDispatchFeed track = null, receiver = null;
        for (var feed : feeds) {
            if (feed.sourceId().isEmpty() || !feed.supports(train, direction)) continue;
            if (config != null && config.signalSource().equals(feed.sourceId())) receiver = feed;
            if (feed.signalOnly()) continue;
            if (track == null || config != null && config.scheduleSource().equals(feed.sourceId()))
                track = feed;
        }
        RouteObservation base = track == null ? null : track.observe(train, direction);
        if (base == null && track == null && config == null) {
            // Legacy third-party feeds predate source ids and capability probes.
            for (var feed : feeds) {
                if (!feed.sourceId().isEmpty() || feed.signalOnly()) continue;
                base = feed.observe(train, direction);
                if (base != null) break;
            }
        }
        if (base == null || config == null || config.signalSource().isEmpty() || receiver == track) return base;
        int travel = Math.abs(base.navigationDirection()) == 1 ? base.navigationDirection() : direction;
        RouteObservation overlay = receiver == null ? null : receiver.receive(train, travel, base);
        // Losing a receiver must not fabricate an on-board code from the underlying blocks.
        SignalState received = overlay == null ? null : overlay.signal();
        if (received == null) {
            received = new SignalState(-1, SignalState.ClearanceKind.UNKNOWN, Double.NaN, Double.NaN,
                    Double.NaN, Double.NaN, new Id("hexie", "unavailable"), "", Map.of("source", config.signalSource()));
        }
        return combine(base, received, overlay);
    }

    private static RouteObservation combine(RouteObservation base, SignalState received, RouteObservation overlay) {
        // Keep native line limits, section protection, the scheduled stop and any independent numeric targets.
        double limit = base.lineLimitKmh();
        var points = new LinkedHashSet<>(base.speedRestrictions());
        if (base.trackSignal() != null) {
            var nativeState = base.trackSignal();
            if (Double.isFinite(nativeState.targetDistanceM()) && Double.isFinite(nativeState.targetSpeedMps()))
                points.add(new SpeedTarget(nativeState.targetDistanceM(), nativeState.targetSpeedMps() * 3.6));
            if (Double.isFinite(nativeState.movementAuthorityM()))
                points.add(new SpeedTarget(nativeState.movementAuthorityM(), 0));
        }
        if (overlay != null) {
            points.addAll(overlay.speedRestrictions());
            if (overlay.lineLimitKmh() >= 0)
                limit = limit >= 0 ? Math.min(limit, overlay.lineLimitKmh()) : overlay.lineLimitKmh();
        }
        return new RouteObservation(base.stationTarget(), base.stationLabel(), base.status(), base.trainNumber(),
                base.clockTime(), base.kilometerMarker(), base.sections(),
                points.stream().sorted(Comparator.comparingDouble(SpeedTarget::distanceM)).toList(), base.navigating(),
                base.waypointTransition(), base.departurePermitted(), base.stationObservation(),
                base.tractionPowerAvailable(), limit, base.navigationDirection(), base.scheduleLimitKmh(), received,
                base.signalPoints(), base.trackSignal());
    }
}
