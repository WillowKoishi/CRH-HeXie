package willow.train.hexie.traincontrol.cab;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Advisory safety constraints. Automatic running plans never enter this calculation. */
public record DmiGuidance(boolean available, double speedKmh, double brakingDistanceM,
                          double secondsToBrake, boolean brakeNow) {
    public record CurvePoint(double distanceM, double speedKmh) {}

    /** One safety envelope is shared by the speedometer, target indicators and distance display. */
    public static final class Resolved {
        private static final double MAX_DISTANCE = 16000;
        private final DmiState data;
        private final DmiState.Target target;
        private final DmiGuidance guidance;
        private final List<CtcsProfile.SpeedTarget> targets;
        private static final double[] SAMPLE_GRID = sampleGrid();

        private static double[] sampleGrid() {
            double[] grid = new double[169];
            for (int i = 1; i <= 40; i++) grid[i] = i * 25d;
            for (int i = 1; i <= 128; i++) grid[40 + i] = 1000 * Math.pow(2, i / 32d);
            return grid;
        }

        private final double descentStart;

        public Resolved(DmiState data, DmiState.Target target, DmiGuidance guidance) {
            this.data = data;
            this.target = target;
            this.guidance = guidance;
            this.targets = constraints(data);
            double firstDescent = Double.POSITIVE_INFINITY;
            if (canBrake(data)) {
                for (var point : targets) firstDescent = Math.min(firstDescent, descentAt(point));
            }
            descentStart = firstDescent;
        }

        private double descentAt(CtcsProfile.SpeedTarget point) {
            return data.lineLimitKmh() < 0 ? 0 : Math.max(0, point.distanceM()
                    - brakingDistance(data, data.lineLimitKmh() / 3.6, point.speedKmh() / 3.6));
        }

        public DmiState data() { return data; }
        public DmiState.Target target() { return target; }
        public DmiGuidance guidance() { return guidance; }
        public boolean hasTargetCurve() { return target != null && canBrake(data); }
        public boolean targetMonitoring() {
            return hasTargetCurve() && (data.lineLimitKmh() < 0 || guidance.speedKmh() < data.lineLimitKmh());
        }
        public double descentStartDistance() { return descentStart; }

        public double speedAtDistance(double aheadM) {
            return envelope(data, aheadM);
        }

        public List<CurvePoint> plotPoints(double rangeM) {
            if (!Double.isFinite(rangeM) || rangeM <= 0) throw new IllegalArgumentException("Invalid display range");
            double end = Math.min(rangeM, MAX_DISTANCE);
            for (var point : targets) if (point.speedKmh() == 0) end = Math.min(end, point.distanceM());

            // Retain the exact grid, target and descent breakpoints without a tree node per sample.
            int n = 0;
            while (n < SAMPLE_GRID.length && SAMPLE_GRID[n] < end) n++;
            double[] distances = Arrays.copyOf(SAMPLE_GRID, n + targets.size() * 2 + 1);
            for (var point : targets) {
                if (point.distanceM() < end) distances[n++] = point.distanceM();
                if (canBrake(data)) {
                    double start = descentAt(point);
                    if (start < end) distances[n++] = start;
                }
            }
            distances[n++] = end;
            Arrays.sort(distances, 0, n);
            var points = new ArrayList<CurvePoint>(n);
            for (int i = 0; i < n; i++) {
                double distance = distances[i];
                if (i == 0 || Double.compare(distance, distances[i - 1]) != 0) {
                    points.add(new CurvePoint(distance, speedAtDistance(distance)));
                }
            }
            return List.copyOf(points);
        }
    }

    public static Resolved resolve(CabDisplayState state) {
        var data = state.dmi();
        var target = selectTarget(data);
        if (target == null || !canBrake(data)) {
            boolean known = data.lineLimitKmh() >= 0;
            return new Resolved(data, target, new DmiGuidance(known, known ? data.lineLimitKmh() : 0,
                    0, Double.POSITIVE_INFINITY, known && state.speedKmh() > data.lineLimitKmh() + .5));
        }
        double v = state.speedKmh() / 3.6, end = target.speedKmh() / 3.6;
        double distance = brakingDistance(data, v, end);
        double permitted = envelope(data, 0);
        double seconds = v > 0 ? Math.max(0, target.distanceM() - distance) / v : Double.POSITIVE_INFINITY;
        return new Resolved(data, target, new DmiGuidance(true, permitted, distance, seconds,
                state.speedKmh() > permitted + .5 || v > end && distance >= target.distanceM()));
    }

    public static DmiGuidance from(CabDisplayState state) { return resolve(state).guidance(); }
    public static boolean hasTargetCurve(CabDisplayState state) { return resolve(state).hasTargetCurve(); }
    public static DmiState.Target target(CabDisplayState state) { return selectTarget(state.dmi()); }

    private static DmiState.Target selectTarget(DmiState data) {
        var best = data.target();
        double reference = Math.max(0, data.lineLimitKmh()) / 3.6;
        if (best != null) reference = Math.max(reference, best.speedKmh() / 3.6);
        for (var point : data.ctcs().targets()) reference = Math.max(reference, point.speedKmh() / 3.6);
        double bound = best == null ? Double.POSITIVE_INFINITY
                : best.distanceM() - brakingDistance(data, reference, best.speedKmh() / 3.6);
        for (var point : data.ctcs().targets()) {
            double value = point.distanceM() - brakingDistance(data, reference, point.speedKmh() / 3.6);
            if (value < bound) {
                bound = value;
                best = new DmiState.Target(point.speedKmh() == 0 ? DmiState.TargetKind.SIGNAL
                        : DmiState.TargetKind.SPEED_RESTRICTION,
                        "", point.distanceM(), point.speedKmh());
            }
        }
        return best;
    }

    public static double speedAtDistance(CabDisplayState state, double aheadM) { return envelope(state.dmi(), aheadM); }

    private static double envelope(DmiState data, double aheadM) {
        if (!Double.isFinite(aheadM) || aheadM < 0) throw new IllegalArgumentException("Invalid look-ahead distance");
        double speed = data.limits() == null
                ? data.ctcs().speedAt(aheadM, data.serviceDeceleration(), data.lineLimitKmh())
                : data.ctcs().speedAt(aheadM, data.limits(), data.lineLimitKmh());
        if (data.target() != null && canBrake(data)) {
            var target = data.target();
            // The first CTCS target uses the very same ceiling for a known line speed.
            // Later targets can have tighter ceilings, so do not skip those comparisons.
            if (data.lineLimitKmh() >= 0 && !data.ctcs().targets().isEmpty()) {
                var first = data.ctcs().targets().get(0);
                if (first.distanceM() == target.distanceM() && first.speedKmh() == target.speedKmh()) return speed;
            }
            double curve = data.limits() == null
                    ? BrakingCurve.speed(target.speedKmh() / 3.6, target.distanceM() - aheadM, data.serviceDeceleration()) * 3.6
                    : data.limits().permittedSpeed(target.speedKmh() / 3.6, target.distanceM() - aheadM,
                    data.lineLimitKmh() >= 0 ? data.lineLimitKmh() / 3.6 : Double.POSITIVE_INFINITY) * 3.6;
            speed = speed >= 0 ? Math.min(speed, curve) : curve;
        }
        return speed;
    }

    private static boolean canBrake(DmiState data) {
        return data.limits() != null || data.serviceDeceleration() > 0;
    }

    private static double brakingDistance(DmiState data, double speedMps, double targetMps) {
        return data.limits() == null ? BrakingCurve.distance(speedMps, targetMps, data.serviceDeceleration())
                : data.limits().brakingDistance(speedMps, targetMps);
    }

    private static List<CtcsProfile.SpeedTarget> constraints(DmiState data) {
        if (data.target() == null) return data.ctcs().targets();
        var targets = new ArrayList<>(data.ctcs().targets());
        targets.add(new CtcsProfile.SpeedTarget(data.target().distanceM(), data.target().speedKmh()));
        return targets;
    }
}
