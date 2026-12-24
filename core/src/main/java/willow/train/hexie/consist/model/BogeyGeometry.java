package willow.train.hexie.consist.model;

import java.util.List;

/** A wheel-less articulation support has zero radius and no axles. */
public record BogeyGeometry(double wheelRadius, List<Double> axlePositions) {
    public BogeyGeometry {
        axlePositions = List.copyOf(axlePositions);
        if (!Double.isFinite(wheelRadius) || (axlePositions.isEmpty() ? wheelRadius != 0 : wheelRadius <= 0)) {
            throw new IllegalArgumentException("Only a wheel-less support has zero radius");
        }
        double previous = Double.NEGATIVE_INFINITY;
        for (double position : axlePositions) {
            if (!Double.isFinite(position) || position <= previous) {
                throw new IllegalArgumentException("Axle positions must be finite and strictly increasing");
            }
            previous = position;
        }
    }

    public boolean hasWheels() {
        return !axlePositions.isEmpty();
    }

    public double axleSpan() {
        if (!hasWheels()) return 0;
        return axlePositions.get(axlePositions.size() - 1) - axlePositions.get(0);
    }

    public static double wheelRpm(double speedMps, double radius) {
        return radius == 0 ? 0 : speedMps * 60.0 / (2.0 * Math.PI * radius);
    }

    public double[] axlePositionArray() {
        return axlePositions.stream().mapToDouble(Double::doubleValue).toArray();
    }
}
