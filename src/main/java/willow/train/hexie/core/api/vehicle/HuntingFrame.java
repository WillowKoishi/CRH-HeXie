package willow.train.hexie.core.api.vehicle;

import java.util.List;

/** Presentation-only offsets. The rail/body solution and gameplay coordinates stay authoritative. */
public record HuntingFrame(Pose body, List<Bogey> bogeys, double referenceSpeedMps, double strength) {
    public static final HuntingFrame NONE = new HuntingFrame(Pose.ZERO, List.of(), 0, 0);

    public HuntingFrame {
        bogeys = List.copyOf(bogeys);
        if (!Double.isFinite(referenceSpeedMps) || referenceSpeedMps < 0
                || !Double.isFinite(strength) || strength < 0) throw new IllegalArgumentException("Hunting frame");
    }

    /** Offset in the normalized north-facing body frame, including the rotation-pivot correction. */
    public record Pose(Point3 offset, double yaw, double pitch, double roll) {
        public static final Pose ZERO = new Pose(new Point3(0, 0, 0), 0, 0);
        public Pose(Point3 offset, double yaw, double roll) { this(offset, yaw, 0, roll); }
        public Pose {
            if (offset == null || !Double.isFinite(yaw) || !Double.isFinite(pitch) || !Double.isFinite(roll))
                throw new IllegalArgumentException("Hunting pose");
        }
        public Pose interpolate(Pose next, double fraction) {
            return new Pose(new Point3(mix(offset.x(), next.offset.x(), fraction),
                    mix(offset.y(), next.offset.y(), fraction), mix(offset.z(), next.offset.z(), fraction)),
                    mix(yaw, next.yaw, fraction), mix(pitch, next.pitch, fraction), mix(roll, next.roll, fraction));
        }
    }

    /** Phase and angular rate are transmitted instead of undersampling the faster bogey oscillation. */
    public record Bogey(double lateral, double yaw, double lateralAmplitude, double yawAmplitude,
                         double phase, double radiansPerSecond, double baseLateralAmplitude,
                         double baseYawAmplitude, double basePhase, double baseRadiansPerSecond) {
        public static final Bogey ZERO = new Bogey(0, 0, 0, 0, 0, 0);
        public Bogey(double lateral, double yaw, double lateralAmplitude, double yawAmplitude,
                     double phase, double radiansPerSecond) {
            this(lateral, yaw, lateralAmplitude, yawAmplitude, phase, radiansPerSecond, 0, 0, 0, 0);
        }
        public Bogey {
            if (!Double.isFinite(lateral) || !Double.isFinite(yaw) || !Double.isFinite(lateralAmplitude)
                    || !Double.isFinite(yawAmplitude) || !Double.isFinite(phase) || !Double.isFinite(radiansPerSecond)
                    || !Double.isFinite(baseLateralAmplitude) || !Double.isFinite(baseYawAmplitude)
                    || !Double.isFinite(basePhase) || !Double.isFinite(baseRadiansPerSecond))
                throw new IllegalArgumentException("Hunting bogey");
        }
        public Bogey sample(double seconds) {
            double angle = phase + radiansPerSecond * seconds;
            double baseAngle = basePhase + baseRadiansPerSecond * seconds;
            return new Bogey(lateral + lateralAmplitude * Math.sin(angle) + baseLateralAmplitude * Math.sin(baseAngle),
                    yaw + yawAmplitude * Math.cos(angle) + baseYawAmplitude * Math.cos(baseAngle), 0, 0, 0, 0);
        }
        public Bogey interpolate(Bogey next, double fraction) {
            return new Bogey(mix(lateral, next.lateral, fraction), mix(yaw, next.yaw, fraction), 0, 0, 0, 0);
        }
    }

    /** Evaluate both packet endpoints at the SAME playback instant before blending their parameters. */
    public static HuntingFrame interpolate(HuntingFrame from, HuntingFrame to, double fraction, double seconds) {
        double f = Math.clamp(fraction, 0, 1);
        var parts = new java.util.ArrayList<Bogey>(to.bogeys.size());
        for (int i = 0; i < to.bogeys.size(); i++) {
            Bogey b = to.bogeys.get(i).sample((f - 1) * seconds);
            Bogey a = i < from.bogeys.size() ? from.bogeys.get(i).sample(f * seconds) : Bogey.ZERO;
            parts.add(a.interpolate(b, f));
        }
        return new HuntingFrame(from.body.interpolate(to.body, f), parts,
                mix(from.referenceSpeedMps, to.referenceSpeedMps, f), mix(from.strength, to.strength, f));
    }

    public HuntingFrame sample() {
        return new HuntingFrame(body, bogeys.stream().map(b -> b.sample(0)).toList(), referenceSpeedMps, strength);
    }

    public Bogey bogey(int index) { return index >= 0 && index < bogeys.size() ? bogeys.get(index) : Bogey.ZERO; }
    private static double mix(double a, double b, double fraction) { return a + (b - a) * fraction; }
}
