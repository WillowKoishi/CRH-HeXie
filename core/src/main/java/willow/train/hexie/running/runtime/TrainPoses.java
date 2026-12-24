package willow.train.hexie.running.runtime;

import java.util.List;
import java.util.UUID;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyGeometry;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.sync.TrainMotionProtocol.FallbackBogeyPose;
import willow.train.hexie.running.sync.TrainMotionProtocol.FallbackCarriagePose;
import willow.train.hexie.track.graph.TrackGeometry.Vector;

/** World poses in canonical carriage order, shared by player support and both motion packet formats. */
record TrainPoses(ConsistTopology train, Solution placement, VehicleRuntime runtime, boolean reverseSecond) {
    private static final Vector UP = new Vector(0, 1, 0);
    private static final BodyPose ORIGIN = new BodyPose(new Vector(0, 0, 0), 0, 0, 0);

    boolean reversed(int index) {
        return train.isReversedAt(index) != reverseSecond;
    }

    BodyPose body(int index) {
        UUID id = train.orderedCarriages().get(index);
        if (train.derailState().isDerailed()) {
            var pose = train.derailState().derailedCarriages().get(id);
            if (pose != null) {
                var p = pose.position();
                // Detached poses have already been taken out of the shared approach frame.
                return orient(new BodyPose(new Vector(p.x(), p.y(), p.z()), pose.yaw(), pose.pitch(), pose.roll()),
                        train.isReversedAt(index));
            }
        }
        BodyPose body = placement == null ? null : placement.bodyPoses().get(id);
        return body == null ? ORIGIN : orient(body, reversed(index));
    }

    private static BodyPose orient(BodyPose body, boolean reverse) {
        // Right-multiplying YXZ by a half-turn on Y also inverts pitch and roll.
        return reverse ? new BodyPose(body.position(), body.yaw() + Math.PI, -body.pitch(), -body.roll()) : body;
    }

    record Bogey(Vector position, Vector tangent, Vector up, double rpm) {
        FallbackBogeyPose fallback(UUID id) {
            return new FallbackBogeyPose(id, position.x(), position.y(), position.z(),
                    (float) tangent.x(), (float) tangent.y(), (float) tangent.z(),
                    (float) up.x(), (float) up.y(), (float) up.z(), (float) rpm);
        }
    }

    Bogey bogey(int index, BodyPose body, BogeyDefinition def) {
        if (train.derailState().isDerailed()) {
            double yaw = body.yaw() + Math.toRadians(TrainSimulationWorld.createDerailSkewDegrees(def.id()));
            Vector mount = body.transform(def.mount().bodyPoint());
            return new Bogey(new Vector(mount.x(), mount.y() - def.mount().trackPivot().y(), mount.z()),
                    new Vector(-Math.sin(yaw), 0, -Math.cos(yaw)), UP, 0);
        }
        double sign = reversed(index) ? -1.0 : 1.0;
        var placed = placement == null ? null : placement.bogeyPositions().get(def.id());
        if (placed == null) return new Bogey(body.position(), new Vector(0, 0, -sign), UP, 0);
        Vector tangent = placed.track().tangent();
        double speed = runtime == null ? 0.0 : runtime.bogeySpeed(def.id());
        double rpm = BogeyGeometry.wheelRpm(speed * sign, def.geometry().wheelRadius());
        return new Bogey(placed.position(), sign < 0 ? tangent.scale(sign) : tangent, placed.track().normal(), rpm);
    }

    List<FallbackCarriagePose> fallback() {
        var cars = new FallbackCarriagePose[train.carriageCount()];
        for (int i = 0; i < train.carriageCount(); i++) {
            UUID id = train.orderedCarriages().get(i);
            BodyPose pose = body(i);
            var bogeys = train.definitions().get(id).bogeys();
            var samples = new FallbackBogeyPose[bogeys.size()];
            for (int j = 0; j < bogeys.size(); j++) {
                BogeyDefinition def = bogeys.get(j);
                samples[j] = bogey(i, pose, def).fallback(def.id());
            }
            Vector p = pose.position();
            cars[i] = new FallbackCarriagePose(id, p.x(), p.y(), p.z(),
                    (float) pose.yaw(), (float) pose.pitch(), (float) pose.roll(), List.of(samples));
        }
        return List.of(cars);
    }
}
