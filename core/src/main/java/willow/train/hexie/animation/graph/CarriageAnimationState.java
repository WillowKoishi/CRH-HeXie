package willow.train.hexie.animation.graph;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.render.DeformedMeshSubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.LightSubmission;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;

/**
 * Per-carriage Z4 non-motion animation and owned visual attachment state for one presentation frame.
 * Every moving part here is already evaluated at the exact frame {@code partialTick} inside Z4;
 * the renderer MUST NOT interpolate any of these subgroups.
 */
public record CarriageAnimationState(
        long bodyStructureRevision,
        List<ModelPartRef> bodyParts,
        InstanceParams bodyParams,
        Map<UUID, BogeyVisualState> bogeyVisuals,
        List<MovingPartState> movingParts,
        List<CouplerVisualState> couplers,
        List<AttachmentVisualState> attachments,
        List<DeformedMeshSubmission> deformedMeshes,
        List<LightSubmission> lights,
        List<VectorTextSurface> vectorTextSurfaces,
        List<OpeningCutoutSubmission> openings
) {
    public static final CarriageAnimationState EMPTY = body(1L, List.of());

    static CarriageAnimationState body(long revision, List<ModelPartRef> parts) {
        return new CarriageAnimationState(revision, parts, InstanceParams.DEFAULT, Map.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    /** Per-bogey visual state (wheel spin, suspension catalog key, QJ valve gear, model parts). */
    public record BogeyVisualState(
            long structureRevision,
            double wheelAngleDeg,
            boolean reversed,
            double modelYawDeg,
            String suspensionKey,
            List<ModelPartRef> staticParts,
            InstanceParams params
    ) {
        public BogeyVisualState {
            staticParts = staticParts == null ? List.of() : List.copyOf(staticParts);
            params = params == null ? InstanceParams.DEFAULT : params;
        }
    }

    /** Evaluated door / window / wiper / pantograph / cover / workbench-door subgroup owned by the carriage. */
    public record MovingPartState(
            String partKey,
            long structureRevision,
            RenderPose localPoseInCarriage,
            List<ModelPartRef> parts,
            InstanceParams params
    ) {
        public MovingPartState {
            Objects.requireNonNull(partKey, "partKey");
            Objects.requireNonNull(localPoseInCarriage, "localPoseInCarriage");
            parts = parts == null ? List.of() : List.copyOf(parts);
            params = params == null ? InstanceParams.DEFAULT : params;
        }
    }

    /** Evaluated coupler subgroup owned by the carriage (coupler arm, covers, head nose). */
    public record CouplerVisualState(
            String endpointKey,
            long structureRevision,
            RenderPose localPoseInCarriage,
            List<ModelPartRef> parts,
            InstanceParams params
    ) {
        public CouplerVisualState {
            Objects.requireNonNull(endpointKey, "endpointKey");
            Objects.requireNonNull(localPoseInCarriage, "localPoseInCarriage");
            parts = parts == null ? List.of() : List.copyOf(parts);
            params = params == null ? InstanceParams.DEFAULT : params;
        }
    }

    /** Static or custom attachment owned by the carriage (FreePaint, FreeSticker, FreePlace, Signage). */
    public record AttachmentVisualState(
            UUID attachmentId,
            long structureRevision,
            RenderPose localPoseInCarriage,
            List<ModelPartRef> parts,
            InstanceParams params
    ) {
        public AttachmentVisualState {
            Objects.requireNonNull(attachmentId, "attachmentId");
            Objects.requireNonNull(localPoseInCarriage, "localPoseInCarriage");
            parts = parts == null ? List.of() : List.copyOf(parts);
            params = params == null ? InstanceParams.DEFAULT : params;
        }
    }

    public CarriageAnimationState {
        bodyParts = bodyParts == null ? List.of() : List.copyOf(bodyParts);
        bodyParams = bodyParams == null ? InstanceParams.DEFAULT : bodyParams;
        bogeyVisuals = bogeyVisuals == null ? Map.of() : Map.copyOf(bogeyVisuals);
        movingParts = movingParts == null ? List.of() : List.copyOf(movingParts);
        couplers = couplers == null ? List.of() : List.copyOf(couplers);
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
        deformedMeshes = deformedMeshes == null ? List.of() : List.copyOf(deformedMeshes);
        lights = lights == null ? List.of() : List.copyOf(lights);
        vectorTextSurfaces = vectorTextSurfaces == null ? List.of() : List.copyOf(vectorTextSurfaces);
        openings = openings == null ? List.of() : List.copyOf(openings);
    }
}
