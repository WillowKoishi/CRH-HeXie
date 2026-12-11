package dev.hexie.renderer;

import dev.hexie.renderer.parse.CompiledMesh;
import java.util.List;

/**
 * Channel D — Standalone renderer 3D viewport scene descriptor for GUI previews,
 * held-item / slot rendering, and interactive 3D studio editors.
 */
public record ViewportScene(
        String sceneId,
        Vec lookAt,
        float yawDeg,
        float pitchDeg,
        float cameraDistance,
        float fovDeg,
        int backgroundArgb,
        LightingPreset lighting,
        List<Part> parts,
        List<GizmoOverlay> gizmos,
        float orthoHalfHeight
) {
    public enum LightingPreset {
        STUDIO_SOFT,
        DAYLIGHT,
        NIGHT_CAB,
        FLAT_UI,
        MC_GUI
    }

    /**
     * One renderable mesh part inside a {@link ViewportScene}.
     * Static parts are cached directly as GPU VBOs keyed by {@link CompiledMesh} identity;
     * parts with non-empty {@link #deformedVertices()} stream through an orphaned dynamic VBO
     * using {@link #deformedVertexOffset()} (or automatic contiguous slicing when sharing a group buffer).
     */
    public record Part(
            String partId,
            CompiledMesh mesh,
            Pose worldPose,
            InstanceStyle style,
            List<Vec> deformedVertices,
            int deformedVertexOffset,
            List<Vec> deformedNormals,
            long layerId
    ) {
        public Part {
            partId = partId == null ? "" : partId;
            mesh = mesh == null ? CompiledMesh.EMPTY : mesh;
            worldPose = worldPose == null ? Pose.IDENTITY : worldPose;
            style = style == null ? InstanceStyle.DEFAULT : style;
            deformedVertices = deformedVertices == null ? List.of() : deformedVertices;
            if (deformedVertexOffset < 0) {
                throw new IllegalArgumentException("Negative deformedVertexOffset: " + deformedVertexOffset);
            }
            deformedNormals = deformedNormals == null ? List.of() : deformedNormals;
        }

        public Part(String partId, CompiledMesh mesh, Pose worldPose, InstanceStyle style,
                    List<Vec> deformedVertices, int deformedVertexOffset, List<Vec> deformedNormals) {
            this(partId, mesh, worldPose, style, deformedVertices, deformedVertexOffset, deformedNormals, 0L);
        }

        public Part(String partId, CompiledMesh mesh, Pose worldPose, InstanceStyle style) {
            this(partId, mesh, worldPose, style, List.of(), 0, List.of(), 0L);
        }

        public Part(String partId, CompiledMesh mesh, Pose worldPose, InstanceStyle style,
                    List<Vec> deformedVertices) {
            this(partId, mesh, worldPose, style, deformedVertices, 0, List.of(), 0L);
        }

        public Part(String partId, CompiledMesh mesh, Pose worldPose, InstanceStyle style,
                    List<Vec> deformedVertices, int deformedVertexOffset) {
            this(partId, mesh, worldPose, style, deformedVertices, deformedVertexOffset, List.of(), 0L);
        }

        public boolean hasDeformation() {
            return !deformedVertices.isEmpty();
        }

        public boolean hasDeformedNormals() {
            return !deformedNormals.isEmpty();
        }
    }

    public ViewportScene {
        sceneId = sceneId == null ? "" : sceneId;
        lookAt = lookAt == null ? Vec.ZERO : lookAt;
        if (!Float.isFinite(yawDeg)) yawDeg = 0.0f;
        if (!Float.isFinite(pitchDeg)) pitchDeg = 0.0f;
        if (!Float.isFinite(cameraDistance) || cameraDistance <= 0.0f) cameraDistance = 2.0f;
        if (!Float.isFinite(fovDeg) || fovDeg <= 0.0f || fovDeg >= 180.0f) fovDeg = 40.0f;
        lighting = lighting == null ? LightingPreset.STUDIO_SOFT : lighting;
        parts = parts == null ? List.of() : List.copyOf(parts);
        gizmos = gizmos == null ? List.of() : List.copyOf(gizmos);
        if (!Float.isFinite(orthoHalfHeight) || orthoHalfHeight < 0.0f) orthoHalfHeight = 0.0f;
    }

    public ViewportScene(String sceneId, Vec lookAt, float yawDeg, float pitchDeg,
                         float cameraDistance, float fovDeg, int backgroundArgb,
                         LightingPreset lighting, List<Part> parts) {
        this(sceneId, lookAt, yawDeg, pitchDeg, cameraDistance, fovDeg, backgroundArgb,
                lighting, parts, List.of(), 0.0f);
    }

    public ViewportScene(String sceneId, Vec lookAt, float yawDeg, float pitchDeg,
                         float cameraDistance, float fovDeg, int backgroundArgb,
                         LightingPreset lighting, List<Part> parts, List<GizmoOverlay> gizmos) {
        this(sceneId, lookAt, yawDeg, pitchDeg, cameraDistance, fovDeg, backgroundArgb,
                lighting, parts, gizmos, 0.0f);
    }

    public boolean isOrthographic() {
        return orthoHalfHeight > 0.0f;
    }
}
