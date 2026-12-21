package willow.train.hexie.traincontrol.cab;

import java.util.ArrayList;
import java.util.Objects;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.consist.model.TrainCommand;

/** HeXie's automatic driving policy. Receives route facts, never a backend's throttle or desired velocity. */
public final class AutomaticTrainControl {
    private AutomaticTrainControl() {}

    /** SI units. Route constraints are observations, never the DMI's calculated speed envelope. */
    public record Target(int direction, double distanceM, double speedLimitMps, boolean station, boolean stop,
                         CtcsProfile.Profile constraints, TrainControlLimits limits) {
        public Target(int direction, double distanceM, double speedLimitMps, boolean station) {
            this(direction, distanceM, speedLimitMps, station, true);
        }

        public Target(int direction, double distanceM, double speedLimitMps, boolean station, boolean stop) {
            this(direction, distanceM, speedLimitMps, station, stop, CtcsProfile.Profile.EMPTY);
        }

        public Target(int direction, double distanceM, double speedLimitMps, boolean station, boolean stop,
                      CtcsProfile.Profile constraints) {
            this(direction, distanceM, speedLimitMps, station, stop, constraints, null);
        }

        public Target {
            if (Math.abs(direction) != 1 || !Double.isFinite(distanceM)
                    || Double.isNaN(speedLimitMps) || speedLimitMps < 0) {
                throw new IllegalArgumentException("Invalid automatic route target");
            }
            Objects.requireNonNull(constraints);
        }

        private double ceilingMps() {
            return Double.isFinite(speedLimitMps)
                    ? Math.min(TrainControl.MAX_LINE_SPEED_KMH / 3.6, speedLimitMps)
                    : TrainControl.LINE_SPEED_LIMIT_MPS;
        }
    }

    /** Daily driving policy only. Neither these parameters nor their results are display inputs. */
    public record PlanningCurve(double maximumDecelerationMps2, double serviceFraction) {
        public static final PlanningCurve DEFAULT = new PlanningCurve(.6, .5);

        public PlanningCurve {
            if (!Double.isFinite(maximumDecelerationMps2) || maximumDecelerationMps2 <= 0
                    || !Double.isFinite(serviceFraction) || serviceFraction <= 0 || serviceFraction > 1) {
                throw new IllegalArgumentException("Invalid automatic planning curve");
            }
        }

        public double deceleration(double serviceDeceleration) {
            return Math.min(maximumDecelerationMps2, serviceDeceleration * serviceFraction);
        }
    }

    public static Target fromRoute(TrainDisplayReadings.Route route, int direction, boolean navigating,
                                   boolean waypointTransition, double speed) {
        return fromRoute(route, direction, navigating, waypointTransition, speed, null);
    }

    public static Target fromRoute(TrainDisplayReadings.Route route, int direction, boolean navigating,
                                   boolean waypointTransition, double speed, TrainControlLimits limits) {
        Objects.requireNonNull(route);
        if (!Double.isFinite(speed)) throw new IllegalArgumentException("Non-finite speed");
        double limitMps = route.lineLimitKmh() < 0 ? TrainControl.LINE_SPEED_LIMIT_MPS : route.lineLimitKmh() / 3.6;
        if (!navigating) {
            return waypointTransition ? new Target(direction, 0, Math.min(Math.abs(speed), limitMps),
                    false, false, route.ctcs(), limits) : null;
        }
        var endpoint = route.target();
        var constraints = route.ctcs();
        if (endpoint != null && endpoint.speedKmh() > 0) {
            var point = new CtcsProfile.SpeedTarget(endpoint.distanceM(), endpoint.speedKmh());
            if (!constraints.targets().contains(point)) {
                var points = new ArrayList<>(constraints.targets());
                points.add(point);
                constraints = new CtcsProfile.Profile(constraints.code(), points);
            }
        }
        return new Target(direction, endpoint == null ? 0 : endpoint.distanceM(), limitMps,
                endpoint != null && endpoint.kind() == DmiState.TargetKind.STATION,
                endpoint != null && endpoint.speedKmh() == 0, constraints, limits);
    }

    public static Target stationApproach(Target target) {
        if (target == null || !target.station() || !target.stop()) return target;
        return new Target(target.direction(), target.distanceM() + .25, target.speedLimitMps(),
                true, true, target.constraints(), target.limits());
    }

    public static TrainCommand update(TrainControl.Source source, double speed,
                                      Target target, double serviceDeceleration) {
        return update(source, speed, target, serviceDeceleration, StationStopControl.State.RUNNING);
    }

    public static TrainCommand update(TrainControl.Source source, double speed,
                                      Target target, double serviceDeceleration,
                                      StationStopControl.State stationStop) {
        return update(source, speed, target, serviceDeceleration, stationStop, PlanningCurve.DEFAULT);
    }

    public static TrainCommand update(TrainControl.Source source, double speed,
                                      Target target, double serviceDeceleration, PlanningCurve curve) {
        return update(source, speed, target, serviceDeceleration, StationStopControl.State.RUNNING, curve);
    }

    public static TrainCommand update(TrainControl.Source source, double speed,
                                      Target target, double serviceDeceleration,
                                      StationStopControl.State stationStop, PlanningCurve curve) {
        Objects.requireNonNull(curve);
        if (!Double.isFinite(speed) || !Double.isFinite(serviceDeceleration) || serviceDeceleration < 0) {
            throw new IllegalArgumentException("Invalid automatic motion readings");
        }
        if (stationStop.waitingForDeparture() || target == null || serviceDeceleration <= 0) {
            return TrainControl.service(source, 0, 1);
        }
        double directedSpeed = speed * target.direction();
        if (directedSpeed < -.02 || target.stop() && target.distanceM() < 0) {
            return TrainControl.service(source, 0, 1);
        }
        var anticipated = anticipate(target, Math.max(0, directedSpeed) * .75);
        double plannedDeceleration = curve.deceleration(serviceDeceleration);
        double desired = Math.min(guidanceSpeed(anticipated, serviceDeceleration, curve), permittedSpeed(target));
        double error = desired - directedSpeed;
        double ceiling = target.ceilingMps();
        boolean descending = desired < ceiling - .02 && desired > 0
                && descendingAt(anticipated, desired, plannedDeceleration);
        double feedForward = descending ? plannedDeceleration
                * MathClamp.clamp(directedSpeed / desired, 0, 1) : 0;
        double deceleration = feedForward - error / 2;
        double required = requiredDeceleration(anticipated, Math.max(0, directedSpeed));
        if (required > plannedDeceleration) deceleration = Math.max(deceleration, required);
        if (deceleration > .02) {
            return TrainControl.service(source, 0, MathClamp.clamp(deceleration / serviceDeceleration, 0, 1));
        }
        if (desired == 0 && Math.abs(speed) < .02) return TrainControl.service(source, 0, 1);
        if (error > .02) {
            return TrainControl.service(source, target.direction() * MathClamp.clamp(error / .5, 0, 1), 0);
        }
        return TrainCommand.NEUTRAL;
    }

    public static double guidanceSpeed(Target target, double serviceDeceleration) {
        return guidanceSpeed(target, serviceDeceleration, PlanningCurve.DEFAULT);
    }

    public static double guidanceSpeed(Target target, double serviceDeceleration, PlanningCurve curve) {
        double desired = target.ceilingMps();
        double deceleration = curve.deceleration(serviceDeceleration);
        if (target.stop()) desired = Math.min(desired, BrakingCurve.speed(0, stopDistance(target), deceleration));
        for (var point : target.constraints().targets()) {
            desired = Math.min(desired, BrakingCurve.speed(point.speedKmh() / 3.6,
                    constraintDistance(target, point), deceleration));
        }
        return desired;
    }

    private static double permittedSpeed(Target target) {
        if (target.limits() == null) return Double.POSITIVE_INFINITY;
        double ceiling = target.ceilingMps();
        double permitted = target.constraints().speedAt(0, target.limits(), ceiling * 3.6) / 3.6;
        if (target.stop()) {
            permitted = Math.min(permitted,
                    target.limits().permittedSpeed(0, Math.max(0, target.distanceM()), ceiling));
        }
        return permitted;
    }

    private static Target anticipate(Target target, double responseDistance) {
        var points = new ArrayList<CtcsProfile.SpeedTarget>();
        for (var point : target.constraints().targets()) {
            points.add(new CtcsProfile.SpeedTarget(Math.max(0, point.distanceM()
                    - (isStationEndpoint(target, point) ? 0 : responseDistance)), point.speedKmh()));
        }
        return new Target(target.direction(), target.station() && target.stop() ? target.distanceM()
                : Math.max(0, target.distanceM() - responseDistance), target.speedLimitMps(),
                target.station(), target.stop(),
                new CtcsProfile.Profile(target.constraints().code(), points), target.limits());
    }

    private static double requiredDeceleration(Target target, double speed) {
        double required = target.stop() ? requiredDeceleration(speed, 0, stopDistance(target)) : 0;
        for (var point : target.constraints().targets()) {
            required = Math.max(required, requiredDeceleration(speed, point.speedKmh() / 3.6,
                    constraintDistance(target, point)));
        }
        return required;
    }

    private static boolean descendingAt(Target target, double desired, double deceleration) {
        if (target.stop() && stopDistance(target) > 0
                && Math.abs(BrakingCurve.speed(0, stopDistance(target), deceleration) - desired) < 1e-7) return true;
        for (var point : target.constraints().targets()) {
            double distance = constraintDistance(target, point), end = point.speedKmh() / 3.6;
            if (distance > 0 && desired > end
                    && Math.abs(BrakingCurve.speed(end, distance, deceleration) - desired) < 1e-7) return true;
        }
        return false;
    }

    private static double requiredDeceleration(double speed, double targetSpeed, double distance) {
        if (speed <= targetSpeed) return 0;
        return distance <= 0 ? Double.POSITIVE_INFINITY
                : (speed * speed - targetSpeed * targetSpeed) / (2 * distance);
    }

    private static double stopDistance(Target target) {
        return Math.max(0, target.distanceM() - (target.station() ? 0 : .5));
    }

    private static double constraintDistance(Target target, CtcsProfile.SpeedTarget point) {
        return Math.max(0, point.distanceM() - (point.speedKmh() == 0 && !isStationEndpoint(target, point) ? .5 : 0));
    }

    private static boolean isStationEndpoint(Target target, CtcsProfile.SpeedTarget point) {
        return target.station() && target.stop() && point.speedKmh() == 0 && point.distanceM() == target.distanceM();
    }

    public static double planningDeceleration(double serviceDeceleration) {
        return PlanningCurve.DEFAULT.deceleration(serviceDeceleration);
    }
}
