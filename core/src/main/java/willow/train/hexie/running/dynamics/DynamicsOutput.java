package willow.train.hexie.running.dynamics;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.running.feedback.ConsistMotionStep;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;

/** Authoritative output produced by a {@link DynamicsSolver} for one simulation tick. */
public record DynamicsOutput(Solution placement,
                             DerailState derailState,
                             Map<UUID, Double> carriageSpeeds,
                             Map<UUID, Double> bogeySpeeds,
                             Map<UUID, Double> carriageDeltaS,
                             double consistDeltaS,
                             double consistSpeedMps,
                             boolean hitTrackEnd,
                             boolean collided,
                             UUID collidedWithTrainId,
                             Point3 collisionPoint,
                             double collisionCombinedSpeedMps,
                             List<ConsistMotionStep> feedbackSteps) {
    public DynamicsOutput {
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(derailState, "derailState");
        carriageSpeeds = Map.copyOf(carriageSpeeds);
        bogeySpeeds = Map.copyOf(bogeySpeeds);
        carriageDeltaS = Map.copyOf(carriageDeltaS);
        feedbackSteps = List.copyOf(feedbackSteps);
        if (!Double.isFinite(consistDeltaS) || !Double.isFinite(consistSpeedMps)
                || !Double.isFinite(collisionCombinedSpeedMps)) {
            throw new IllegalArgumentException("Non-finite dynamics output scalar");
        }
    }
}
