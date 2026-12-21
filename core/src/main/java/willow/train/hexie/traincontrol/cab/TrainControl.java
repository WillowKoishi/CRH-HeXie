package willow.train.hexie.traincontrol.cab;

import willow.train.hexie.consist.model.ConsistCapabilities;
import willow.train.hexie.consist.model.TrainCommand;

/** Shared actuator limits. Does not perform ATP intervention or own route navigation. */
public final class TrainControl {
    /** Default for routes without an explicit speed limit. */
    public static final double LINE_SPEED_LIMIT_KMH = 300;
    public static final double LINE_SPEED_LIMIT_MPS = LINE_SPEED_LIMIT_KMH / 3.6;
    /** Upper bound for explicit route limits supplied by dispatch. */
    public static final double MAX_LINE_SPEED_KMH = 500;

    public enum Source {
        CAB_MANUAL(1, .9),
        CAB_AUTOMATIC(1, .9),
        CREATE_MANUAL(.8, .8),
        CREATE_AUTOMATIC(1, .9);

        private final double powerLimit;
        private final double serviceBrakeLimit;

        Source(double power, double brake) {
            powerLimit = power;
            serviceBrakeLimit = brake;
        }

        public double powerLimit() { return powerLimit; }
        public double serviceBrakeLimit() { return serviceBrakeLimit; }
    }

    private TrainControl() {}

    public static double serviceDeceleration(ConsistCapabilities capacity, Source source) {
        return capacity.massKg() > 0
                ? capacity.maximumBrakeForceN() / capacity.massKg()
                * capacity.brakingMultiplier() * source.serviceBrakeLimit() : 0;
    }

    public static TrainCommand service(Source source, double signedPower, double serviceBrake) {
        if (source == null || !Double.isFinite(signedPower) || Math.abs(signedPower) > 1
                || !Double.isFinite(serviceBrake) || serviceBrake < 0 || serviceBrake > 1) {
            throw new IllegalArgumentException("Invalid train control input");
        }
        return CabController.manual(new CabState.Input(Math.abs(signedPower) * source.powerLimit,
                serviceBrake * source.serviceBrakeLimit, (int) Math.signum(signedPower)));
    }

    public static double reservationDistance(double speedMps, double serviceDeceleration) {
        double speed = Math.abs(speedMps);
        double referenceDeceleration = Math.min(.6, serviceDeceleration * .5);
        double brakingDistance = referenceDeceleration > 0 ? speed * speed / (2 * referenceDeceleration) : 0;
        return Math.max(32, brakingDistance + speed * .75 + 8);
    }

    public static TrainCommand targetSpeed(Source source, double speed, double target, boolean braking) {
        if (!Double.isFinite(speed) || !Double.isFinite(target)) {
            throw new IllegalArgumentException("Non-finite speed target");
        }
        boolean slowing = braking || speed * target < 0 || Math.abs(speed) > Math.abs(target) + .05;
        return service(source, slowing || Math.abs(target - speed) < .05 ? 0 : Math.signum(target), slowing ? 1 : 0);
    }

    public static TrainCommand fullBrake() { return new TrainCommand(0, 1); }
}
