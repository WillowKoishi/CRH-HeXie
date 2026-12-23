package willow.train.hexie.traincontrol.cab;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.TargetKind;
import willow.train.hexie.traincontrol.spi.SafetySpeed;

/** HeXie's automatic driving policy. Receives route facts, never a backend's throttle or desired velocity. */
public final class AutomaticTrainControl {
    private AutomaticTrainControl() {}

    /** The current permission is immutable while the driver anticipates future targets. */
    public record Target(int direction, double distanceM, double speedLimitMps, boolean station, boolean stop,
                         List<ExternalDispatchFeed.Target> constraints, double permittedMps) {
        public Target(int direction, double distanceM, double speedLimitMps, boolean station) {
            this(direction, distanceM, speedLimitMps, station, true);
        }

        public Target(int direction, double distanceM, double speedLimitMps, boolean station, boolean stop) {
            this(direction, distanceM, speedLimitMps, station, stop, List.of(), Double.POSITIVE_INFINITY);
        }

        public Target {
            if (Math.abs(direction) != 1 || !Double.isFinite(distanceM)
                    || Double.isNaN(speedLimitMps) || speedLimitMps < 0
                    || Double.isNaN(permittedMps) || permittedMps < 0) {
                throw new IllegalArgumentException("Invalid automatic route target");
            }
            constraints = List.copyOf(constraints);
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

    /** The frontmost braking restriction may differ from the station the service is driving to. */
    public static Target fromSupervision(SafetySpeed safety, int direction, boolean navigating,
                                         boolean waypointTransition, double speed) {
        Objects.requireNonNull(safety);
        if (!Double.isFinite(speed)) throw new IllegalArgumentException("Non-finite speed");
        if (!navigating && !waypointTransition) return null;
        double permitted = safety.permittedKmh() < 0 ? Double.POSITIVE_INFINITY : safety.permittedKmh() / 3.6;
        double limit = safety.lineLimitKmh() < 0 ? TrainControl.LINE_SPEED_LIMIT_MPS : safety.lineLimitKmh() / 3.6;
        if (!navigating) limit = Math.min(Math.abs(speed), limit);

        // Keep the station as a distinct endpoint for the final approach. Signal
        // stops retain the driver's reaction time and stopping margin.
        var endpoint = safety.target();
        for (var point : safety.targets()) {
            if (point.kind() == TargetKind.STATION && point.speedKmh() == 0) {
                endpoint = point;
                break;
            }
        }
        boolean stop = endpoint != null && endpoint.speedKmh() == 0;
        boolean station = endpoint != null && endpoint.kind() == TargetKind.STATION;
        var constraints = safety.targets();
        if (stop) {
            constraints = new ArrayList<>(constraints);
            constraints.remove(endpoint);
        }
        return new Target(direction, endpoint == null ? 0 : endpoint.distanceM(), limit, station, stop,
                constraints, permitted);
    }

    public static Target stationApproach(Target target) {
        if (target == null || !target.station() || !target.stop()) return target;
        return new Target(target.direction(), target.distanceM() + .25, target.speedLimitMps(),
                true, true, target.constraints(), target.permittedMps());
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
        double desired = Math.min(guidanceSpeed(anticipated, serviceDeceleration, curve), target.permittedMps());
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
        for (var point : target.constraints()) {
            desired = Math.min(desired, BrakingCurve.speed(point.speedKmh() / 3.6,
                    constraintDistance(target, point), deceleration));
        }
        return desired;
    }

    private static Target anticipate(Target target, double responseDistance) {
        var points = new ArrayList<ExternalDispatchFeed.Target>(target.constraints().size());
        for (var point : target.constraints()) {
            double distance = Math.max(0, point.distanceM()
                    - (isStationEndpoint(target, point) ? 0 : responseDistance));
            points.add(new ExternalDispatchFeed.Target(point.kind(), point.name(), distance, point.speedKmh()));
        }
        return new Target(target.direction(), target.station() && target.stop() ? target.distanceM()
                : Math.max(0, target.distanceM() - responseDistance), target.speedLimitMps(),
                target.station(), target.stop(), points, target.permittedMps());
    }

    private static double requiredDeceleration(Target target, double speed) {
        double required = target.stop() ? requiredDeceleration(speed, 0, stopDistance(target)) : 0;
        for (var point : target.constraints()) {
            required = Math.max(required, requiredDeceleration(speed, point.speedKmh() / 3.6,
                    constraintDistance(target, point)));
        }
        return required;
    }

    private static boolean descendingAt(Target target, double desired, double deceleration) {
        if (target.stop() && stopDistance(target) > 0
                && Math.abs(BrakingCurve.speed(0, stopDistance(target), deceleration) - desired) < 1e-7) return true;
        for (var point : target.constraints()) {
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

    private static double constraintDistance(Target target, ExternalDispatchFeed.Target point) {
        return Math.max(0, point.distanceM() - (point.speedKmh() == 0 && !isStationEndpoint(target, point) ? .5 : 0));
    }

    private static boolean isStationEndpoint(Target target, ExternalDispatchFeed.Target point) {
        return target.station() && target.stop() && point.speedKmh() == 0 && point.distanceM() == target.distanceM();
    }

    public static double planningDeceleration(double serviceDeceleration) {
        return PlanningCurve.DEFAULT.deceleration(serviceDeceleration);
    }
}
