package willow.train.hexie.traincontrol.cab;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import willow.train.hexie.consist.model.ConsistReadings;
import willow.train.hexie.traincontrol.ctcs2.CtcsControl;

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

        public static Route observed(DmiState.Target station, String stationLabel, String status,
                                     List<CtcsControl.Section> sections) {
            return observed(station, stationLabel, status, sections, List.of());
        }

        public static Route observed(DmiState.Target station, String stationLabel, String status,
                                     List<CtcsControl.Section> sections, List<CtcsProfile.SpeedTarget> restrictions) {
            return observed(station, stationLabel, status, sections, restrictions, TrainControl.LINE_SPEED_LIMIT_KMH);
        }

        public static Route observed(DmiState.Target station, String stationLabel, String status,
                                     List<CtcsControl.Section> sections, List<CtcsProfile.SpeedTarget> restrictions,
                                     double lineLimitKmh) {
            var profile = CtcsControl.decode(sections, restrictions);
            var target = station;
            for (var point : profile.targets()) {
                if (target == null || point.distanceM() < target.distanceM()) {
                    target = new DmiState.Target(point.speedKmh() == 0
                            ? DmiState.TargetKind.SIGNAL : DmiState.TargetKind.SPEED_RESTRICTION,
                            "", point.distanceM(), point.speedKmh());
                }
            }
            double effectiveLimit = Double.isFinite(lineLimitKmh) && lineLimitKmh >= 0
                    ? Math.min(TrainControl.LINE_SPEED_LIMIT_KMH, lineLimitKmh)
                    : TrainControl.LINE_SPEED_LIMIT_KMH;
            return new Route(target, station == null ? stationLabel : station.name(),
                    effectiveLimit, status, profile);
        }

        public static Route unavailable() { return new Route(null, "", -1, ""); }
    }

    public static CabDisplayState read(ConsistReadings readings, DmiState.Mode mode, Route route) {
        return read(readings, mode, route, "", "", "");
    }

    public static CabDisplayState read(ConsistReadings readings, DmiState.Mode mode, Route route,
                                       String trainNumber, String time, String kilometerMarker) {
        Objects.requireNonNull(readings, "readings");
        var limits = TrainControlLimits.fromCapabilities(readings.capabilities());
        return new CabDisplayState(readings.speed() * 3.6, Map.of(),
                project(mode, route, limits.deceleration(0), readings.traction(), readings.brake(),
                        trainNumber, time, kilometerMarker, limits));
    }

    public static CabDisplayState withRoute(CabDisplayState base, DmiState.Mode mode, Route route) {
        return withRoute(base, mode, route, base.dmi().trainNumber());
    }

    public static CabDisplayState withRoute(CabDisplayState base, DmiState.Mode mode, Route route, String trainNumber) {
        var data = base.dmi();
        return new CabDisplayState(base.speedKmh(), base.lamps(), project(mode, route, data.serviceDeceleration(),
                data.traction(), data.brake(), trainNumber, data.time(), data.kilometerMarker(), data.limits()));
    }

    private static DmiState project(DmiState.Mode mode, Route route, double deceleration,
                                    double traction, double brake, String trainNumber, String time,
                                    String kilometerMarker, TrainControlLimits limits) {
        boolean waiting = route.stationStop().waitingForDeparture();
        var station = waiting ? route.stationStop().stationName() : route.station();
        var target = waiting ? new DmiState.Target(DmiState.TargetKind.STATION, station, 0, 0) : route.target();
        var profile = waiting ? new CtcsProfile.Profile(route.ctcs().code(),
                List.of(new CtcsProfile.SpeedTarget(0, 0))) : route.ctcs();
        double effectiveLimit = route.lineLimitKmh() >= 0
                ? route.lineLimitKmh()
                : TrainControl.LINE_SPEED_LIMIT_KMH;
        return new DmiState(mode, target, waiting ? 0 : effectiveLimit, deceleration, traction, brake,
                route.status(), station, trainNumber, time, kilometerMarker, profile, null, limits);
    }
}
