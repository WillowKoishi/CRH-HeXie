package willow.train.hexie.traincontrol.cab;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import willow.train.hexie.traincontrol.spi.SafetySpeed;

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
        private final SafetySpeed safety;
        private static final double[] SAMPLE_GRID = sampleGrid();

        private static double[] sampleGrid() {
            double[] grid = new double[169];
            for (int i = 1; i <= 40; i++) grid[i] = i * 25d;
            for (int i = 1; i <= 128; i++) grid[40 + i] = 1000 * Math.pow(2, i / 32d);
            return grid;
        }

        private final double descentStart;

        private Resolved(DmiState data, SafetySpeed safety, DmiGuidance guidance) {
            this.data = data;
            this.target = DmiState.Target.from(safety.target());
            this.guidance = guidance;
            this.safety = safety;
            double firstDescent = Double.POSITIVE_INFINITY;
            if (safety.canBrake()) {
                for (var point : safety.targets()) firstDescent = Math.min(firstDescent, safety.descentStartM(point));
            }
            descentStart = Math.max(0, firstDescent);
        }

        public SafetySpeed safetySpeed() { return safety; }
        public DmiState data() { return data; }
        public DmiState.Target target() { return target; }
        public DmiGuidance guidance() { return guidance; }
        public boolean hasTargetCurve() { return target != null && safety.canBrake(); }
        public boolean targetMonitoring() { return safety.targetMonitoring(); }
        public double descentStartDistance() { return descentStart; }

        public double speedAtDistance(double aheadM) {
            return safety.permittedKmhAt(aheadM);
        }

        public List<CurvePoint> plotPoints(double rangeM) {
            if (!Double.isFinite(rangeM) || rangeM <= 0) throw new IllegalArgumentException("Invalid display range");
            double end = Math.min(rangeM, MAX_DISTANCE);
            var targets = safety.targets();
            for (var point : targets) if (point.speedKmh() == 0) end = Math.min(end, point.distanceM());

            // Retain the exact grid, target and descent breakpoints without a tree node per sample.
            int n = 0;
            while (n < SAMPLE_GRID.length && SAMPLE_GRID[n] < end) n++;
            double[] distances = Arrays.copyOf(SAMPLE_GRID, n + targets.size() * 2 + 1);
            for (var point : targets) {
                if (point.distanceM() < end) distances[n++] = point.distanceM();
                if (safety.canBrake()) {
                    double start = Math.max(0, safety.descentStartM(point));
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
        return resolve(state, supervision(state.dmi()));
    }

    /** Reuse the train's supervision unless the local display needs a lower ceiling. */
    public static Resolved resolve(CabDisplayState state, SafetySpeed safety) {
        double ceiling = DmiSpeedReadings.displayLimitKmh(state.dmi(), safety.lineLimitKmh());
        if (ceiling != safety.lineLimitKmh()) {
            safety = new SafetySpeed(ceiling, safety.targets(), safety.limits(), state.dmi().serviceDeceleration());
        }
        var target = safety.target();
        double permitted = safety.permittedKmh();
        if (target == null || !safety.canBrake()) {
            boolean known = permitted >= 0;
            return new Resolved(state.dmi(), safety, new DmiGuidance(known, known ? permitted : 0,
                    0, Double.POSITIVE_INFINITY, known && state.speedKmh() > permitted + .5));
        }
        double v = state.speedKmh() / 3.6, end = target.speedKmh() / 3.6;
        double distance = safety.brakingDistanceM(v, end);
        double seconds = v > 0 ? Math.max(0, target.distanceM() - distance) / v : Double.POSITIVE_INFINITY;
        return new Resolved(state.dmi(), safety, new DmiGuidance(true, permitted, distance, seconds,
                state.speedKmh() > permitted + .5 || v > end && distance >= target.distanceM()));
    }

    public static DmiGuidance from(CabDisplayState state) { return resolve(state).guidance(); }
    public static boolean hasTargetCurve(CabDisplayState state) { return resolve(state).hasTargetCurve(); }
    public static DmiState.Target target(CabDisplayState state) {
        return DmiState.Target.from(supervision(state.dmi()).target());
    }

    public static double speedAtDistance(CabDisplayState state, double aheadM) {
        return supervision(state.dmi()).permittedKmhAt(aheadM);
    }

    private static SafetySpeed supervision(DmiState data) {
        return data.ctcs().safetySpeed(data.target(), DmiSpeedReadings.displayLimitKmh(data, data.lineLimitKmh()),
                data.limits(), data.serviceDeceleration());
    }
}
