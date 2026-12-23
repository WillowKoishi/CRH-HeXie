package willow.train.hexie.traincontrol.cab;

import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import willow.train.hexie.consist.model.ConsistReadings;
import willow.train.hexie.traincontrol.ctcs2.CtcsControl;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.RouteObservation;
import willow.train.hexie.traincontrol.spi.SafetySpeed;

/** Projects consist physics and backend-supplied route observations into DMI readings. */
public final class TrainDisplayReadings {
    private TrainDisplayReadings() {}

    /** A route adapter supplies facts only; mode and actuator limits belong to the controller. */
    public record Route(DmiState.Target target, String station, double lineLimitKmh, String status,
                        CtcsProfile.Profile ctcs, StationStopControl.State stationStop) {
        public Route(DmiState.Target target, String station, double lineLimitKmh, String status) {
            this(target, station, lineLimitKmh, status, CtcsProfile.Profile.EMPTY);
        }

        public Route(DmiState.Target target, String station, double lineLimitKmh, String status, CtcsProfile.Profile ctcs) {
            this(target, station, lineLimitKmh, status, ctcs, StationStopControl.State.RUNNING);
        }

        public Route withStationStop(StationStopControl.State stop) {
            return new Route(target, station, lineLimitKmh, status, ctcs, stop);
        }

        public static Route observed(RouteObservation observation, StationStopControl.State stop) {
            var profile = CtcsControl.decode(observation);
            var endpoint = DmiState.Target.from(observation.stationTarget());
            // The route endpoint and nearer restrictions coexist. The common envelope
            // selects the governing target for the DMI without dropping a later station.
            String label = endpoint != null && endpoint.kind() == DmiState.TargetKind.STATION
                    ? endpoint.name() : observation.stationLabel();
            double limit = observation.effectiveLimitKmh();
            return new Route(endpoint, label, limit < 0 ? TrainControl.LINE_SPEED_LIMIT_KMH
                    : Math.min(limit, TrainControl.MAX_LINE_SPEED_KMH), observation.status(), profile, stop);
        }

        private DmiState.Target displayEndpoint() {
            return stationStop.waitingForDeparture()
                    ? new DmiState.Target(DmiState.TargetKind.STATION, stationStop.stationName(), 0, 0) : target;
        }

        private double currentLimitKmh() {
            if (stationStop.waitingForDeparture()) return 0;
            return lineLimitKmh >= 0 ? lineLimitKmh : TrainControl.LINE_SPEED_LIMIT_KMH;
        }

        public SafetySpeed safetySpeed(TrainControlLimits limits) {
            return ctcs.safetySpeed(displayEndpoint(), currentLimitKmh(), limits, limits == null ? 0 : limits.deceleration(0));
        }

        public static Route unavailable() { return new Route(null, "", -1, ""); }
    }

    public static CabDisplayState read(ConsistReadings readings, DmiState.Mode mode, Route route) {
        return read(readings, mode, route, "", "", "");
    }

    public static CabDisplayState read(ConsistReadings readings, DmiState.Mode mode, Route route,
                                       String trainNumber, String time, String kilometerMarker) {
        Objects.requireNonNull(readings, "readings");
        return read(readings, mode, route, trainNumber, time, kilometerMarker,
                route.safetySpeed(TrainControlLimits.fromCapabilities(readings.capabilities())));
    }

    public static CabDisplayState read(ConsistReadings readings, DmiState.Mode mode, Route route,
                                       String trainNumber, String time, String kilometerMarker, SafetySpeed safety) {
        return new CabDisplayState(readings.speed() * 3.6, Map.of(),
                project(mode, route, safety.limits().deceleration(0), readings.traction(), readings.brake(),
                        trainNumber, time, kilometerMarker, safety));
    }

    public static CabDisplayState withRoute(CabDisplayState base, DmiState.Mode mode, Route route) {
        return withRoute(base, mode, route, base.dmi().trainNumber());
    }

    public static CabDisplayState withRoute(CabDisplayState base, DmiState.Mode mode, Route route, String trainNumber) {
        var data = base.dmi();
        var safety = route.ctcs().safetySpeed(route.displayEndpoint(), route.currentLimitKmh(),
                data.limits(), data.serviceDeceleration());
        return new CabDisplayState(base.speedKmh(), base.lamps(), project(mode, route, data.serviceDeceleration(),
                data.traction(), data.brake(), trainNumber, data.time(), data.kilometerMarker(), safety),
                base.selectedSignalSource());
    }

    private static DmiState project(DmiState.Mode mode, Route route, double deceleration,
                                    double traction, double brake, String trainNumber, String time,
                                    String kilometerMarker, SafetySpeed safety) {
        String station = route.stationStop().waitingForDeparture()
                ? route.stationStop().stationName() : route.station();
        var selected = DmiState.Target.from(safety.target());
        var profile = route.ctcs();
        var endpoint = route.displayEndpoint();
        // The wire format carries a single named target. Keep every other endpoint
        // in the profile so the cab reconstructs the same curve at any distance.
        if (endpoint != null && !endpoint.equals(selected)) {
            var point = new CtcsProfile.SpeedTarget(endpoint.distanceM(), endpoint.speedKmh());
            if (!profile.targets().contains(point)) {
                var points = new ArrayList<>(profile.targets());
                points.add(point);
                profile = new CtcsProfile.Profile(profile.code(), points);
            }
        }
        return new DmiState(mode, selected, safety.lineLimitKmh(), deceleration, traction, brake,
                route.status(), station, trainNumber, time, kilometerMarker, profile,
                DmiSpeedReadings.forCtcs(mode, profile.code(), safety), safety.limits());
    }
}
