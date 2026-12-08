package willow.train.hexie.consist.model;

import java.util.Objects;

/** Lightweight control/display projection of a consist's current motion and commanded traction/brake. */
public record ConsistReadings(double speed, double massKg, double maximumBrakeForceN,
                              double traction, double brake, double brakingMultiplier,
                              ConsistCapabilities capabilities) {
    public ConsistReadings {
        Objects.requireNonNull(capabilities, "capabilities");
        if (!Double.isFinite(speed) || !Double.isFinite(massKg) || massKg <= 0
                || !Double.isFinite(maximumBrakeForceN) || maximumBrakeForceN < 0
                || !Double.isFinite(traction) || !Double.isFinite(brake)
                || !Double.isFinite(brakingMultiplier) || brakingMultiplier <= 0) {
            throw new IllegalArgumentException("Invalid consist readings");
        }
    }

    public double serviceDeceleration(double serviceLimit) {
        return massKg > 0 ? maximumBrakeForceN / massKg * brakingMultiplier * serviceLimit : 0;
    }
}
