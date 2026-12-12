package willow.train.hexie.render;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Channel D — Item, held-item, and GUI 3D viewport preview request (e.g., Bogey Selection preview,
 * Model Workbench 3D editor viewport, Harmony Floppy / Magneto-Optical Disc hologram preview).
 */
public record Viewport3DRequest(
        String requestId,
        Target target,
        int pixelWidth,
        int pixelHeight,
        double cameraDistance,
        double yawDeg,
        double pitchDeg,
        double fovDeg,
        Vec lookAt,
        LightingPreset lighting,
        List<ActionGroupFrame> groups,
        List<DeformedMeshSubmission> deforms,
        List<ProceduralMeshSpec> inlineMeshes,
        List<VectorTextSurface> inlineSurfaces,
        List<GizmoOverlaySubmission> inlineGizmos,
        double orthoHalfHeight
) {
    public enum Target { HELD_ITEM, GUI_SLOT, GUI_VIEWPORT }
    public enum LightingPreset { STUDIO, DAYLIGHT, NIGHT_CAB, FLAT_UI, MC_GUI }

    public Viewport3DRequest(
            String requestId,
            Target target,
            int pixelWidth,
            int pixelHeight,
            double cameraDistance,
            double yawDeg,
            double pitchDeg,
            double fovDeg,
            Vec lookAt,
            LightingPreset lighting,
            List<ActionGroupFrame> groups,
            List<DeformedMeshSubmission> deforms
    ) {
        this(requestId, target, pixelWidth, pixelHeight, cameraDistance, yawDeg, pitchDeg, fovDeg,
                lookAt, lighting, groups, deforms, List.of(), List.of(), List.of(), 0.0);
    }

    public Viewport3DRequest(
            String requestId,
            Target target,
            int pixelWidth,
            int pixelHeight,
            double cameraDistance,
            double yawDeg,
            double pitchDeg,
            double fovDeg,
            Vec lookAt,
            LightingPreset lighting,
            List<ActionGroupFrame> groups,
            List<DeformedMeshSubmission> deforms,
            List<ProceduralMeshSpec> inlineMeshes,
            List<VectorTextSurface> inlineSurfaces
    ) {
        this(requestId, target, pixelWidth, pixelHeight, cameraDistance, yawDeg, pitchDeg, fovDeg,
                lookAt, lighting, groups, deforms, inlineMeshes, inlineSurfaces, List.of(), 0.0);
    }

    public Viewport3DRequest(
            String requestId,
            Target target,
            int pixelWidth,
            int pixelHeight,
            double cameraDistance,
            double yawDeg,
            double pitchDeg,
            double fovDeg,
            Vec lookAt,
            LightingPreset lighting,
            List<ActionGroupFrame> groups,
            List<DeformedMeshSubmission> deforms,
            List<ProceduralMeshSpec> inlineMeshes,
            List<VectorTextSurface> inlineSurfaces,
            List<GizmoOverlaySubmission> inlineGizmos
    ) {
        this(requestId, target, pixelWidth, pixelHeight, cameraDistance, yawDeg, pitchDeg, fovDeg,
                lookAt, lighting, groups, deforms, inlineMeshes, inlineSurfaces, inlineGizmos, 0.0);
    }

    public Viewport3DRequest {
        Objects.requireNonNull(requestId, "requestId");
        if (requestId.isBlank()) throw new IllegalArgumentException("Blank requestId");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(lookAt, "lookAt");
        Objects.requireNonNull(lighting, "lighting");
        if (pixelWidth <= 0 || pixelHeight <= 0) {
            throw new IllegalArgumentException("Invalid viewport dimensions: " + pixelWidth + "x" + pixelHeight);
        }
        if (!Double.isFinite(cameraDistance) || cameraDistance <= 0.0
                || !Double.isFinite(yawDeg) || !Double.isFinite(pitchDeg)
                || !Double.isFinite(fovDeg) || fovDeg <= 0.0 || fovDeg >= 180.0
                || !Double.isFinite(orthoHalfHeight) || orthoHalfHeight < 0.0) {
            throw new IllegalArgumentException("Invalid viewport camera parameters");
        }
        groups = groups == null ? List.of() : List.copyOf(groups);
        deforms = deforms == null ? List.of() : List.copyOf(deforms);
        inlineMeshes = inlineMeshes == null ? List.of() : List.copyOf(inlineMeshes);
        inlineSurfaces = inlineSurfaces == null ? List.of() : List.copyOf(inlineSurfaces);
        inlineGizmos = inlineGizmos == null ? List.of() : List.copyOf(inlineGizmos);
    }
}
