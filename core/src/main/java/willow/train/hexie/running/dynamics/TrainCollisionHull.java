package willow.train.hexie.running.dynamics;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;

/**
 * Other train's ordered carriage endpoints and solved world-space bogey positions in the same
 * dimension, used for Create-style carbody pass-through with bogey-overlap derailment checks.
 */
public record TrainCollisionHull(UUID trainId, String dimensionId, double speedMps,
                                 List<CarriageSegment> segments,
                                 List<Point3> bogeyPositions) {
    public record CarriageSegment(Point3 leading, Point3 trailing) {
        public CarriageSegment {
            Objects.requireNonNull(leading, "leading");
            Objects.requireNonNull(trailing, "trailing");
        }
    }

    public TrainCollisionHull(UUID trainId, String dimensionId, double speedMps,
                              List<CarriageSegment> segments) {
        this(trainId, dimensionId, speedMps, segments, List.of());
    }

    public TrainCollisionHull {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(dimensionId, "dimensionId");
        segments = List.copyOf(segments);
        bogeyPositions = bogeyPositions == null ? List.of() : List.copyOf(bogeyPositions);
        if (!Double.isFinite(speedMps)) throw new IllegalArgumentException("Non-finite speed");
    }
}
