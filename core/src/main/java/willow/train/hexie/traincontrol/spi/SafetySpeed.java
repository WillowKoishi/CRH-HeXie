package willow.train.hexie.traincontrol.spi;

import java.util.List;
import willow.train.hexie.traincontrol.cab.BrakingCurve;
import willow.train.hexie.traincontrol.cab.TrainControlLimits;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.Target;

/**
 * Immutable speed supervision for one position and direction of travel. Distances are measured
 * from the leading bogey. The current ceiling and all endpoint speeds are in km/h. A missing
 * ceiling is -1. This calculation has no driving policy, reaction margin or control output.
 */
public final class SafetySpeed {
    private final double lineLimitKmh;
    private final List<Target> targets;
    private final TrainControlLimits limits;
    private final double serviceDeceleration;
    private final double permittedKmh;
    private final Target target;

    public SafetySpeed(double lineLimitKmh, List<Target> targets, TrainControlLimits limits) {
        this(lineLimitKmh, targets, limits, limits == null ? 0 : limits.deceleration(0));
    }

    /** Older snapshots may provide just a constant service deceleration in m/s². */
    public SafetySpeed(double lineLimitKmh, List<Target> targets, TrainControlLimits limits,
                       double serviceDeceleration) {
        this.lineLimitKmh = Double.isFinite(lineLimitKmh) && lineLimitKmh >= 0 ? lineLimitKmh : -1;
        this.targets = List.copyOf(targets);
        this.limits = limits;
        this.serviceDeceleration = Double.isFinite(serviceDeceleration) && serviceDeceleration > 0
                ? serviceDeceleration : 0;

        // When several ceilings coincide, prefer the first braking onset, keeping the
        // caller's named endpoint on a tie. Once a curve binds, its endpoint governs.
        double speed = this.lineLimitKmh;
        Target governing = null;
        double onset = Double.POSITIVE_INFINITY;
        for (Target point : this.targets) {
            // An increase above the current ceiling has no braking onset or distance-scale target.
            if (point.speedKmh() > 0 && this.lineLimitKmh >= 0 && point.speedKmh() >= this.lineLimitKmh) continue;
            // Use the same search ceiling for every endpoint. The DMI packet puts
            // the selected target first and may therefore reorder the constraints.
            double allowed = allowedKmh(point, 0, this.lineLimitKmh);
            if (governing == null || allowed < speed) {
                governing = point;
                speed = allowed;
                onset = descentStartM(point);
            } else if (allowed == speed && speed == this.lineLimitKmh) {
                double start = descentStartM(point);
                if (start < onset) {
                    governing = point;
                    onset = start;
                }
            }
        }
        this.permittedKmh = speed;
        this.target = governing;
    }

    public double lineLimitKmh() { return lineLimitKmh; }
    public List<Target> targets() { return targets; }
    public TrainControlLimits limits() { return limits; }
    public double permittedKmh() { return permittedKmh; }
    public Target target() { return target; }
    public boolean canBrake() { return limits != null || serviceDeceleration > 0; }
    public boolean targetMonitoring() {
        return target != null && canBrake() && (lineLimitKmh < 0 || permittedKmh < lineLimitKmh);
    }

    /** The same envelope at any offset along the route, with no automatic driving margins. */
    public double permittedKmhAt(double aheadM) {
        if (!Double.isFinite(aheadM) || aheadM < 0) throw new IllegalArgumentException("Invalid look-ahead distance");
        if (aheadM == 0) return permittedKmh;
        double speed = lineLimitKmh;
        for (Target point : targets) {
            double allowed = allowedKmh(point, aheadM, lineLimitKmh);
            speed = speed < 0 ? allowed : Math.min(allowed, speed);
        }
        return speed;
    }

    private double allowedKmh(Target point, double aheadM, double ceilingKmh) {
        if (!canBrake() || ceilingKmh >= 0 && ceilingKmh <= point.speedKmh()) return ceilingKmh;
        double remaining = point.distanceM() - aheadM;
        double ceiling = ceilingKmh >= 0 ? ceilingKmh / 3.6 : Double.POSITIVE_INFINITY;
        double allowed = limits == null
                ? BrakingCurve.speed(point.speedKmh() / 3.6, remaining, serviceDeceleration)
                : limits.permittedSpeed(point.speedKmh() / 3.6, remaining, ceiling);
        return allowed >= ceiling ? ceilingKmh : allowed * 3.6;
    }

    public double brakingDistanceM(double speedMps, double targetMps) {
        return limits == null ? BrakingCurve.distance(speedMps, targetMps, serviceDeceleration)
                : limits.brakingDistance(speedMps, targetMps);
    }

    public double descentStartM(Target point) {
        if (point.speedKmh() > 0 && lineLimitKmh >= 0 && point.speedKmh() >= lineLimitKmh)
            return Double.POSITIVE_INFINITY;
        return lineLimitKmh < 0 ? 0 : point.distanceM() - brakingDistanceM(lineLimitKmh / 3.6, point.speedKmh() / 3.6);
    }
}
