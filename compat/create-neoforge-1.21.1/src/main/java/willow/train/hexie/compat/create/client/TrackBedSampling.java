package willow.train.hexie.compat.create.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import willow.train.hexie.compat.create.client.BallastMesh.Frame;
import willow.train.hexie.compat.create.client.BallastMesh.Point;

/** Simplifies dense curve frames within a tight geometric deviation bound. */
final class TrackBedSampling {
    private static final double MAX_DEVIATION = 1.0 / 64;
    static final double MAX_LENGTH = 4;
    private static final int MAX_STEPS = 16;

    private TrackBedSampling() {}

    record Sample(int[] indices, double[] stations, double maxStep, int maxStepEnd) {
        double length() {
            return stations.length == 0 ? 0 : stations[stations.length - 1];
        }

        List<Frame> retained(List<Frame> frames) {
            var result = new ArrayList<Frame>(indices.length);
            for (int index : indices) {
                result.add(frames.get(index));
            }
            return result;
        }
    }

    private static boolean validAxis(Point point) {
        double square = point.x() * point.x() + point.y() * point.y() + point.z() * point.z();
        return square > 0 && Double.isFinite(square);
    }

    static Sample sample(List<Frame> frames) {
        int size = frames.size();
        double[] distance = new double[size];
        double maxStep = 0;
        int maxStepEnd = 0;
        boolean valid = true;
        for (int i = 0; i < size; i++) {
            Frame frame = frames.get(i);
            valid &= validAxis(frame.side()) && validAxis(frame.up());
            if (i > 0) {
                double step = frame.center().sub(frames.get(i - 1).center()).length();
                // Double.compare also keeps the first NaN as the offending interval.
                if (Double.compare(step, maxStep) > 0) {
                    maxStep = step;
                    maxStepEnd = i;
                }
                distance[i] = distance[i - 1] + step;
            }
        }
        // The simplifier always retains a single raw interval. Check those intervals first,
        // including non-finite centers, before any distance can drive slab subdivision.
        if (size < 2 || !valid || !(maxStep <= MAX_LENGTH) || !(distance[size - 1] > 0)) {
            return new Sample(new int[0], distance, maxStep, maxStepEnd);
        }
        int[] indices = new int[size];
        int count = 1;
        int start = 0;
        while (start < size - 1) {
            int end = Math.min(start + MAX_STEPS, size - 1);
            while (end > start + 1 && (distance[end] - distance[start] > MAX_LENGTH
                    || !fits(frames, distance, start, end))) {
                end--;
            }
            indices[count++] = end;
            start = end;
        }
        return new Sample(Arrays.copyOf(indices, count), distance, maxStep, maxStepEnd);
    }

    private static boolean fits(List<Frame> frames, double[] distance, int start, int end) {
        Frame a = frames.get(start);
        Frame b = frames.get(end);
        double length = distance[end] - distance[start];
        for (int i = start + 1; i < end; i++) {
            double t = length > 0 ? (distance[i] - distance[start]) / length : (i - start) / (double) (end - start);
            Frame original = frames.get(i);
            double centerError = original.center().sub(a.center().lerp(b.center(), t)).length();
            double sideError = axisError(original.side(), a.side().lerp(b.side(), t));
            double upError = axisError(original.up(), a.up().lerp(b.up(), t));
            if (centerError + 2 * sideError + 0.5 * upError > MAX_DEVIATION) {
                return false;
            }
        }
        return true;
    }

    private static double axisError(Point original, Point interpolated) {
        return Math.max(original.sub(interpolated).length(), original.sub(interpolated.unit()).length());
    }
}
