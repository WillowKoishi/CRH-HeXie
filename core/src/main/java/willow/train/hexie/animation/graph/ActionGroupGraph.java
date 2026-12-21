package willow.train.hexie.animation.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.animation.bogey.BogeyLinkMath;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.bogey.BogeySuspensionCatalog;
import willow.train.hexie.animation.graph.CarriageAnimationState.BogeyVisualState;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.ActionGroupFrame.GroupKind;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BogeyPosition;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;

/**
 * Body and bogey groups carry tick endpoints. Couplers, moving parts and attachments
 * supplied by {@link CarriageAnimationState} already represent the requested frame.
 */
public final class ActionGroupGraph {
    private ActionGroupGraph() {}

    public static RenderSubmission buildConsistFrame(
            long frameId,
            float partialTick,
            ConsistTopology topology,
            Solution currentPlacement,
            Solution previousPlacement,
            Map<UUID, CarriageAnimationState> carriageStates,
            List<Long> removedGroupIds) {
        Map<UUID, CarriageAnimationState> states = carriageStates == null ? Map.of() : carriageStates;
        return build(RenderSubmission.DEFAULT_SOURCE, frameId, partialTick, topology,
                currentPlacement, previousPlacement, removedGroupIds,
                id -> states.getOrDefault(id, CarriageAnimationState.EMPTY));
    }

    /** Both live and precomputed visuals use the same hierarchy and motion samples. */
    interface Visuals {
        CarriageAnimationState carriage(UUID id);

        default ActionGroupFrame bogey(CarriageAnimationState state, Bogey motion) {
            BogeyVisualState visual = state.bogeyVisuals().get(motion.definition().id());
            if (visual == null) return motion.group(1, List.of(), InstanceParams.DEFAULT);
            return motion.group(visual.structureRevision(), motion.parts(visual), visual.params());
        }
    }

    static RenderSubmission build(String source, long frameId, float partialTick, ConsistTopology topology,
                                  Solution current, Solution previous, List<Long> removed, Visuals visuals) {
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(current, "currentPlacement");
        var builder = RenderSubmission.builder(source, frameId, partialTick);
        for (int index = 0; index < topology.carriageCount(); index++) {
            UUID id = topology.orderedCarriages().get(index);
            BodyPose pose = current.bodyPoses().get(id);
            if (pose == null) continue;
            var body = new Motion(partialTick, toRenderPose(pose), previous == null ? Optional.empty()
                    : Optional.ofNullable(previous.bodyPoses().get(id)).map(ActionGroupGraph::toRenderPose));
            long parent = ActionGroupId.forCarriageBody(id);
            CarriageAnimationState state = visuals.carriage(id);
            builder.addGroup(new ActionGroupFrame(parent, ActionGroupFrame.ROOT_PARENT, GroupKind.CARRIAGE_BODY,
                    state.bodyStructureRevision(), body.current, body.previous, state.bodyParts(), state.bodyParams()));
            for (BogeyDefinition def : topology.definition(id).bogeys()) {
                BogeyPosition position = current.bogeyPositions().get(def.id());
                if (position == null) continue;
                var wheel = new Motion(partialTick, toRenderPose(position), previous == null ? Optional.empty()
                        : Optional.ofNullable(previous.bogeyPositions().get(def.id())).map(ActionGroupGraph::toRenderPose));
                var bogey = new Bogey(ActionGroupId.forBogey(id, def.id()), def, topology.isReversedAt(index),
                        body, wheel);
                builder.addGroup(visuals.bogey(state, bogey));
            }
            children(builder, id, parent, state);
        }
        if (removed != null) {
            for (Long id : removed) if (id != null) builder.removeGroup(id);
        }
        return builder.build();
    }

    private static final class Motion {
        final RenderPose current;
        final Optional<RenderPose> previous;
        private final float partialTick;
        private RenderPose sample;

        Motion(float partialTick, RenderPose current, Optional<RenderPose> previous) {
            this.partialTick = partialTick;
            this.current = current;
            this.previous = previous;
        }

        // A frame has one partial tick. All bogeys on the same body share its sample.
        RenderPose sample() {
            if (sample == null) sample = RenderPose.interpolateRigid(previous.orElseThrow(), current, partialTick);
            return sample;
        }
    }

    record Bogey(long id, BogeyDefinition definition, boolean carReversed,
                 Motion body, Motion wheel) {
        ActionGroupFrame group(long revision, List<ModelPartRef> parts, InstanceParams params) {
            return new ActionGroupFrame(id, ActionGroupFrame.ROOT_PARENT, GroupKind.BOGEY,
                    revision, wheel.current, wheel.previous, parts, params);
        }

        Mat4 bodyInBogey() {
            // A newly attached bogey may lack history. Use a matching pair of tick samples.
            boolean interpolate = body.previous.isPresent() && wheel.previous.isPresent();
            RenderPose support = interpolate ? wheel.sample() : wheel.current;
            RenderPose top = interpolate ? body.sample() : body.current;
            return BogeyLinkMath.relativeBodyInBogey(support.translation(), support.rotation(),
                    top.translation(), top.rotation());
        }

        private List<ModelPartRef> parts(BogeyVisualState visual) {
            String key = visual.suspensionKey();
            var suspension = key == null ? null : BogeySuspensionCatalog.byKey(key);
            if (suspension == null) return visual.staticParts();
            var parts = new ArrayList<ModelPartRef>(visual.staticParts().size() + suspension.parts().size());
            parts.addAll(visual.staticParts());
            for (var part : suspension.evaluate(bodyInBogey(), visual.reversed(), visual.modelYawDeg())) {
                parts.add(new ModelPartRef(part.geometryId(), "hexie:bogey",
                        RenderPose.ofAffine(part.localTransform()), visual.params()));
            }
            return parts;
        }
    }

    private static void children(RenderSubmission.Builder out, UUID id, long parent, CarriageAnimationState state) {
        for (var c : state.couplers()) {
            out.addGroup(new ActionGroupFrame(ActionGroupId.forCoupler(id, c.endpointKey()), parent,
                    GroupKind.COUPLER, c.structureRevision(), c.localPoseInCarriage(), Optional.empty(),
                    c.parts(), c.params()));
        }
        for (var p : state.movingParts()) {
            out.addGroup(new ActionGroupFrame(ActionGroupId.forMovingPart(id, p.partKey()), parent,
                    GroupKind.DOOR_OR_MOVING_PART, p.structureRevision(), p.localPoseInCarriage(), Optional.empty(),
                    p.parts(), p.params()));
        }
        for (var a : state.attachments()) {
            out.addGroup(new ActionGroupFrame(ActionGroupId.forAttachment(id, a.attachmentId()), parent,
                    GroupKind.ATTACHMENT, a.structureRevision(), a.localPoseInCarriage(), Optional.empty(),
                    a.parts(), a.params()));
        }
        state.deformedMeshes().forEach(out::addDeformedMesh);
        state.lights().forEach(out::addLight);
        state.vectorTextSurfaces().forEach(out::addVectorTextSurface);
        state.openings().forEach(out::addOpening);
    }

    /** Converts a Z3 {@link BodyPose} (R_y(yaw) * R_x(pitch) * R_z(roll)) to a rigid {@link RenderPose}. */
    public static RenderPose toRenderPose(BodyPose body) {
        Vec pos = body.worldPosition();
        Quat rot = Quat.fromEulerYXZ(body.yaw(), body.pitch(), body.roll());
        return RenderPose.rigid(pos, rot);
    }

    /**
     * Converts a Z3 {@link BogeyPosition} into a world-space rigid {@link RenderPose} aligned with
     * its track tangent and cant/up normal.
     */
    public static RenderPose toRenderPose(BogeyPosition bogey) {
        return BogeyRenderEmitter.mechanicalPose(bogey.worldPosition(), bogey.worldTangent(), bogey.worldUp(), 0);
    }
}
