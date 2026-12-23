package willow.train.hexie.traincontrol.spi;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.track.spi.SignalState;
import willow.train.hexie.traincontrol.cab.StationStopControl;

/** A route-relative snapshot. Distances are in metres from the leading reference in travel order. */
@FunctionalInterface
public interface ExternalDispatchFeed {
    enum Occupancy { CLEAR, BLOCKED, UNKNOWN }
    enum TargetKind { STATION, SIGNAL, SPEED_RESTRICTION }

    record Target(TargetKind kind, String name, double distanceM, double speedKmh) {
        public Target {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(name);
            validateTarget(distanceM, speedKmh);
        }
    }

    record SpeedTarget(double distanceM, double speedKmh) {
        public SpeedTarget { validateTarget(distanceM, speedKmh); }
    }

    private static void validateTarget(double distanceM, double speedKmh) {
        if (!Double.isFinite(distanceM) || distanceM < 0 || !Double.isFinite(speedKmh) || speedKmh < 0)
            throw new IllegalArgumentException("Invalid route target");
    }

    /** Consecutive linked entries form one protected route. An id identifies a block, not a track point. */
    record Section(String id, double distanceM, Occupancy occupancy, boolean linked) {
        public Section {
            Objects.requireNonNull(id);
            Objects.requireNonNull(occupancy);
            if (!Double.isFinite(distanceM) || distanceM < 0)
                throw new IllegalArgumentException("Invalid block distance");
        }
    }

    /** A physical, forward-facing running signal on this path. Not an insulated joint or a block id. */
    record SignalPoint(UUID id, double distanceM) {
        public SignalPoint {
            Objects.requireNonNull(id);
            if (!Double.isFinite(distanceM) || distanceM < 0) throw new IllegalArgumentException("Signal distance");
        }
    }

    /** A missing current transmission is distinct from a received unknown code. Negative limits are absent. */
    record RouteObservation(Target stationTarget,
                            String stationLabel,
                            String status,
                            String trainNumber,
                            String clockTime,
                            String kilometerMarker,
                            List<Section> sections,
                            List<SpeedTarget> speedRestrictions,
                            boolean navigating,
                            boolean waypointTransition,
                            boolean departurePermitted,
                            StationStopControl.StationObservation stationObservation,
                            boolean tractionPowerAvailable,
                            double lineLimitKmh,
                            int navigationDirection,
                            double scheduleLimitKmh,
                            SignalState signal, List<SignalPoint> signalPoints,
                            SignalState trackSignal) {
        public static final RouteObservation UNAVAILABLE = new RouteObservation(
                null, "", "", "", "", "", List.of(), List.of(), false, false, false, null, true, -1.0, 0);

        public RouteObservation(Target stationTarget,
                                String stationLabel,
                                String status,
                                String trainNumber,
                                String clockTime,
                                String kilometerMarker,
                                List<Section> sections,
                                List<SpeedTarget> speedRestrictions,
                                boolean navigating,
                                boolean waypointTransition,
                                boolean departurePermitted,
                                StationStopControl.StationObservation stationObservation,
                                boolean tractionPowerAvailable) {
            this(stationTarget, stationLabel, status, trainNumber, clockTime, kilometerMarker,
                    sections, speedRestrictions, navigating, waypointTransition, departurePermitted,
                    stationObservation, tractionPowerAvailable, -1.0, 0);
        }

        public RouteObservation(Target stationTarget,
                                String stationLabel,
                                String status,
                                String trainNumber,
                                String clockTime,
                                String kilometerMarker,
                                List<Section> sections,
                                List<SpeedTarget> speedRestrictions,
                                boolean navigating,
                                boolean waypointTransition,
                                boolean departurePermitted,
                                StationStopControl.StationObservation stationObservation,
                                boolean tractionPowerAvailable,
                                double lineLimitKmh) {
            this(stationTarget, stationLabel, status, trainNumber, clockTime, kilometerMarker,
                    sections, speedRestrictions, navigating, waypointTransition, departurePermitted,
                    stationObservation, tractionPowerAvailable, lineLimitKmh, 0);
        }

        public RouteObservation(Target stationTarget, String stationLabel, String status, String trainNumber,
                                String clockTime, String kilometerMarker, List<Section> sections,
                                List<SpeedTarget> speedRestrictions, boolean navigating, boolean waypointTransition,
                                boolean departurePermitted, StationStopControl.StationObservation stationObservation,
                                boolean tractionPowerAvailable, double lineLimitKmh, int navigationDirection) {
            this(stationTarget, stationLabel, status, trainNumber, clockTime, kilometerMarker, sections,
                    speedRestrictions, navigating, waypointTransition, departurePermitted, stationObservation,
                    tractionPowerAvailable, lineLimitKmh, navigationDirection, -1, null, List.of(), null);
        }

        public RouteObservation {
            Objects.requireNonNull(stationLabel, "stationLabel");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(trainNumber, "trainNumber");
            Objects.requireNonNull(clockTime, "clockTime");
            Objects.requireNonNull(kilometerMarker, "kilometerMarker");
            signalPoints = List.copyOf(signalPoints);
            sections = List.copyOf(sections);
            speedRestrictions = List.copyOf(speedRestrictions);
        }

        public RouteObservation withScheduleLimit(double limitKmh) {
            return new RouteObservation(stationTarget, stationLabel, status, trainNumber, clockTime, kilometerMarker,
                    sections, speedRestrictions, navigating, waypointTransition, departurePermitted, stationObservation,
                    tractionPowerAvailable, lineLimitKmh, navigationDirection, limitKmh, signal, signalPoints, trackSignal);
        }

        public RouteObservation withSignalPoints(List<SignalPoint> points) {
            return new RouteObservation(stationTarget, stationLabel, status, trainNumber, clockTime, kilometerMarker,
                    sections, speedRestrictions, navigating, waypointTransition, departurePermitted, stationObservation,
                    tractionPowerAvailable, lineLimitKmh, navigationDirection, scheduleLimitKmh, signal, points, trackSignal);
        }

        /** A native feed supplies both the track signal and the default cab transmission. */
        public RouteObservation withSignal(SignalState current) {
            return new RouteObservation(stationTarget, stationLabel, status, trainNumber, clockTime, kilometerMarker,
                    sections, speedRestrictions, navigating, waypointTransition, departurePermitted, stationObservation,
                    tractionPowerAvailable, lineLimitKmh, navigationDirection, scheduleLimitKmh, current, signalPoints, current);
        }

        /** Only limits applicable here. Future targets keep their distances for the on-board system. */
        public double effectiveLimitKmh() {
            double ceiling = Double.POSITIVE_INFINITY;
            if (lineLimitKmh >= 0) ceiling = Math.min(ceiling, lineLimitKmh);
            if (scheduleLimitKmh >= 0) ceiling = Math.min(ceiling, scheduleLimitKmh);
            if (trackSignal != null && trackSignal.ceilingSpeedMps() >= 0)
                ceiling = Math.min(ceiling, 3.6 * trackSignal.ceilingSpeedMps());
            if (signal != null && signal != trackSignal && signal.ceilingSpeedMps() >= 0)
                ceiling = Math.min(ceiling, 3.6 * signal.ceilingSpeedMps());
            return Double.isFinite(ceiling) ? ceiling : -1;
        }
    }

    /** Stable selection key. Existing anonymous feeds remain usable as unconfigured route providers. */
    default String sourceId() { return ""; }

    /** Pure capability probe for the current track, without acquiring a route or reserving a block. */
    default boolean supports(UUID trainId, int direction) { return false; }

    /** A receiver layered over another provider's track must be selected explicitly. */
    default boolean signalOnly() { return false; }

    /** A receiver can associate a transmission with points on the route already selected by dispatch. */
    default RouteObservation receive(UUID trainId, int direction, RouteObservation route) {
        return observe(trainId, direction);
    }

    RouteObservation observe(UUID trainId, int cabDirection);
}
