package willow.train.hexie.animation.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.animation.bogey.BogeyLinkMath;
import willow.train.hexie.animation.bogey.BogeySuspensionCatalog;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.ActionGroupFrame.GroupKind;
import willow.train.hexie.render.DeformedMeshSubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.LightSubmission;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BogeyPosition;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;

/**
 * Z4 Unified Action-Group Graph Builder.
 *
 * <p>Derives the entire hierarchical render submission directly from Z2 {@link ConsistTopology} +
 * Z3 {@link Solution} (current and optional previous tick placement) + Z4 {@link CarriageAnimationState}.
 * There is NO separate Action Group registration API: ownership is derived strictly from carriage, bogey,
 * coupler, moving-part, and attachment records.
 *
 * <p><strong>Motion-Only Interpolation Guarantee:</strong>
 * Only {@link GroupKind#CARRIAGE_BODY} and {@link GroupKind#BOGEY} populate {@code previousMotionPose};
 * all {@link GroupKind#COUPLER}, {@link GroupKind#DOOR_OR_MOVING_PART}, and {@link GroupKind#ATTACHMENT}
 * subgroups are evaluated in Z4 and emitted with {@code Optional.empty()}.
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
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(currentPlacement, "currentPlacement");
        Map<UUID, CarriageAnimationState> states = carriageStates == null ? Map.of() : carriageStates;
        RenderSubmission.Builder builder = RenderSubmission.builder(frameId, partialTick);

        for (UUID carriageId : topology.orderedCarriages()) {
            CarriageDefinition def = topology.definitions().get(carriageId);
            BodyPose currBody = currentPlacement.bodyPoses().get(carriageId);
            if (def == null || currBody == null) continue;

            long bodyGroupId = ActionGroupId.forCarriageBody(carriageId);
            CarriageAnimationState anim = states.getOrDefault(carriageId, CarriageAnimationState.EMPTY);

            RenderPose currBodyPose = toRenderPose(currBody);
            Optional<RenderPose> prevBodyPose = previousPlacement == null
                    ? Optional.empty()
                    : Optional.ofNullable(previousPlacement.bodyPoses().get(carriageId)).map(ActionGroupGraph::toRenderPose);

            // 1. Carriage body root action group (train-motion -> interpolation enabled)
            builder.addGroup(new ActionGroupFrame(
                    bodyGroupId,
                    ActionGroupFrame.ROOT_PARENT,
                    GroupKind.CARRIAGE_BODY,
                    anim.bodyStructureRevision(),
                    currBodyPose,
                    prevBodyPose,
                    anim.bodyParts(),
                    anim.bodyParams()
            ));

            // 2. Bogey action groups (train-motion -> interpolation enabled; world-space root so bogey
            //    tracks the rail independently from carriage body yaw/pitch/roll!)
            for (BogeyDefinition bogey : def.bogeys()) {
                BogeyPosition currBogey = currentPlacement.bogeyPositions().get(bogey.id());
                if (currBogey == null) continue;

                long bogeyGroupId = ActionGroupId.forBogey(carriageId, bogey.id());
                CarriageAnimationState.BogeyVisualState bv = anim.bogeyVisuals().get(bogey.id());
                RenderPose currBogeyPose = toRenderPose(currBogey);
                Optional<RenderPose> prevBogeyPose = previousPlacement == null
                        ? Optional.empty()
                        : Optional.ofNullable(previousPlacement.bogeyPositions().get(bogey.id()))
                        .map(ActionGroupGraph::toRenderPose);

                List<ModelPartRef> bogeyParts = new ArrayList<>();
                if (bv != null) {
                    bogeyParts.addAll(bv.staticParts());
                    if (bv.suspensionKey() != null && !bv.suspensionKey().isBlank()) {
                        BogeySuspensionCatalog.SuspensionModel susp = BogeySuspensionCatalog.byKey(bv.suspensionKey());
                        if (susp != null) {
                            boolean canInterpolate = prevBodyPose.isPresent() && prevBogeyPose.isPresent();
                            RenderPose evalBogeyPose = canInterpolate
                                    ? interpolateRigid(prevBogeyPose.get(), currBogeyPose, partialTick)
                                    : currBogeyPose;
                            RenderPose evalBodyPose = canInterpolate
                                    ? interpolateRigid(prevBodyPose.get(), currBodyPose, partialTick)
                                    : currBodyPose;
                            Mat4 bodyInBogey = BogeyLinkMath.relativeBodyInBogey(
                                    evalBogeyPose.translation(), evalBogeyPose.rotation(),
                                    evalBodyPose.translation(), evalBodyPose.rotation());
                            for (var eval : susp.evaluate(bodyInBogey, bv.reversed(), bv.modelYawDeg())) {
                                bogeyParts.add(new ModelPartRef(
                                        eval.geometryId(),
                                        "hexie:bogey",
                                        RenderPose.ofAffine(eval.localTransform()),
                                        bv.params()));
                            }
                        }
                    }
                }

                builder.addGroup(new ActionGroupFrame(
                        bogeyGroupId,
                        ActionGroupFrame.ROOT_PARENT,
                        GroupKind.BOGEY,
                        bv != null ? bv.structureRevision() : 1L,
                        currBogeyPose,
                        prevBogeyPose,
                        bogeyParts,
                        bv != null ? bv.params() : InstanceParams.DEFAULT
                ));
            }

            // 3. Coupler subgroups owned by carriage (non-motion -> NO renderer interpolation)
            for (var coupler : anim.couplers()) {
                long couplerGroupId = ActionGroupId.forCoupler(carriageId, coupler.endpointKey());
                builder.addGroup(new ActionGroupFrame(
                        couplerGroupId,
                        bodyGroupId,
                        GroupKind.COUPLER,
                        coupler.structureRevision(),
                        coupler.localPoseInCarriage(),
                        Optional.empty(),
                        coupler.parts(),
                        coupler.params()
                ));
            }

            // 4. Moving part subgroups (doors, windows, wipers, pantographs, covers, workbench doors)
            //    Owned by carriage body, evaluated at frame partialTick in Z4 -> NO renderer interpolation.
            for (var part : anim.movingParts()) {
                long partGroupId = ActionGroupId.forMovingPart(carriageId, part.partKey());
                builder.addGroup(new ActionGroupFrame(
                        partGroupId,
                        bodyGroupId,
                        GroupKind.DOOR_OR_MOVING_PART,
                        part.structureRevision(),
                        part.localPoseInCarriage(),
                        Optional.empty(),
                        part.parts(),
                        part.params()
                ));
            }

            // 5. Owned visual attachments (FreePaint, FreeSticker, FreePlace, Signage) -> NO interpolation
            for (var att : anim.attachments()) {
                long attGroupId = ActionGroupId.forAttachment(carriageId, att.attachmentId());
                builder.addGroup(new ActionGroupFrame(
                        attGroupId,
                        bodyGroupId,
                        GroupKind.ATTACHMENT,
                        att.structureRevision(),
                        att.localPoseInCarriage(),
                        Optional.empty(),
                        att.parts(),
                        att.params()
                ));
            }

            // 6. Per-frame deformed meshes (bellows & cables), dynamic lights, 2D vector text surfaces, openings
            for (DeformedMeshSubmission mesh : anim.deformedMeshes()) {
                builder.addDeformedMesh(mesh);
            }
            for (LightSubmission light : anim.lights()) {
                builder.addLight(light);
            }
            for (VectorTextSurface surface : anim.vectorTextSurfaces()) {
                builder.addVectorTextSurface(surface);
            }
            for (OpeningCutoutSubmission opening : anim.openings()) {
                builder.addOpening(opening);
            }
        }

        if (removedGroupIds != null) {
            for (Long id : removedGroupIds) {
                if (id != null) builder.removeGroup(id);
            }
        }
        return builder.build();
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
        Vec pos = bogey.worldPosition();
        Vec tangent = bogey.worldTangent();
        Vec up = bogey.worldUp();
        // North-forward (-Z) model coordinates: +Z back = -tangent, +Y up, +X right = up x back
        double tLen = tangent.length();
        Vec back = tLen > 1e-9 ? tangent.scale(-1.0 / tLen) : new Vec(0.0, 0.0, 1.0);
        double uLen = up.length();
        Vec uNorm = uLen > 1e-9 ? up.scale(1.0 / uLen) : new Vec(0.0, 1.0, 0.0);
        Vec rightRaw = uNorm.cross(back);
        double rLen = rightRaw.length();
        Vec right = rLen > 1e-9 ? rightRaw.scale(1.0 / rLen) : new Vec(1.0, 0.0, 0.0);
        Vec orthoUp = back.cross(right);
        return RenderPose.rigid(pos, Quat.fromBasis(right, orthoUp, back));
    }

    static RenderPose interpolateRigid(RenderPose prev, RenderPose curr, float partialTick) {
        double t = Math.max(0.0, Math.min(1.0, partialTick));
        Vec p0 = prev.translation();
        Vec p1 = curr.translation();
        Vec pos = new Vec(
                p0.x() + (p1.x() - p0.x()) * t,
                p0.y() + (p1.y() - p0.y()) * t,
                p0.z() + (p1.z() - p0.z()) * t);
        Quat rot = prev.rotation().slerp(curr.rotation(), t);
        return RenderPose.rigid(pos, rot);
    }
}
