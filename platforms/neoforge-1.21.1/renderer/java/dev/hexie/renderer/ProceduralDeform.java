package dev.hexie.renderer;

import java.util.List;

/** Final group-local LOD0 positions (and optional deformed vertex normals) shared by all consumers of this frame. */
public record ProceduralDeform(long groupId, long instanceId, long poseRevision,
                               List<Vec> frameVertices, List<Vec> frameNormals) {
    public ProceduralDeform {
        frameVertices = List.copyOf(frameVertices);
        frameNormals = frameNormals == null ? List.of() : List.copyOf(frameNormals);
        if (!frameNormals.isEmpty() && frameNormals.size() != frameVertices.size()) {
            throw new IllegalArgumentException("frameNormals size must match frameVertices");
        }
    }

    /** Pristine 4-argument constructor with empty {@link #frameNormals()}. */
    public ProceduralDeform(long groupId, long instanceId, long poseRevision, List<Vec> frameVertices) {
        this(groupId, instanceId, poseRevision, frameVertices, List.of());
    }

    public boolean hasFrameNormals() {
        return !frameNormals.isEmpty();
    }
}
