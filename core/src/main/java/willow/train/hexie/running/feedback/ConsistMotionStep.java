package willow.train.hexie.running.feedback;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.track.engine.Direction;

/**
 * Outbound API-2 motion step snapshot emitted by {@code running} after each dynamics tick.
 * External track/signaling layers (e.g. Create proxy trains, CEE, Railx, Simurail) consume this
 * read-only payload to advance passive projections and track reservations without ever owning
 * consist lifecycle or writing poses back.
 */
public record ConsistMotionStep(UUID trainId, long tickIndex, double dtSeconds,
                                double deltaS, double speedMps, int direction,
                                boolean stopped, boolean doorsReady,
                                DerailState derailState,
                                List<BogeyTrackSample> bogeySamples) {
    public record BogeyTrackSample(UUID bogeyId, UUID carriageId,
                                   long edgeId, double edgeArcLengthM, Direction edgeDirection,
                                   double routeDistanceM, Point3 worldPosition,
                                   Point3 tangent, Point3 normal,
                                   double wheelRpm, double driveRpm) {
        public BogeyTrackSample {
            Objects.requireNonNull(bogeyId, "bogeyId");
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(edgeDirection, "edgeDirection");
            Objects.requireNonNull(worldPosition, "worldPosition");
            Objects.requireNonNull(tangent, "tangent");
            Objects.requireNonNull(normal, "normal");
            if (!Double.isFinite(edgeArcLengthM) || !Double.isFinite(routeDistanceM)
                    || !Double.isFinite(wheelRpm) || !Double.isFinite(driveRpm)) {
                throw new IllegalArgumentException("Non-finite bogey track sample");
            }
        }
    }

    public ConsistMotionStep {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(derailState, "derailState");
        bogeySamples = List.copyOf(bogeySamples);
        if (!Double.isFinite(dtSeconds) || dtSeconds <= 0
                || !Double.isFinite(deltaS) || !Double.isFinite(speedMps)) {
            throw new IllegalArgumentException("Invalid ConsistMotionStep scalar values");
        }
    }
}
