package willow.train.hexie.render;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Channel C — Per-frame deformed LOD0 mesh vertices (and optional covector-transformed normals)
 * submitted for bellows gangways, end-face cables, and air hoses.
 */
public record DeformedMeshSubmission(
        long groupId,
        long instanceId,
        long poseRevision,
        List<Vec> vertices,
        List<Vec> normals
) {
    public DeformedMeshSubmission {
        Objects.requireNonNull(vertices, "vertices");
        normals = normals == null ? List.of() : List.copyOf(normals);
        vertices = List.copyOf(vertices);
        if (vertices.size() % 3 != 0) {
            throw new IllegalArgumentException("DeformedMeshSubmission vertices must be a multiple of 3: " + vertices.size());
        }
        if (!normals.isEmpty() && normals.size() != vertices.size()) {
            throw new IllegalArgumentException("Normals size (" + normals.size() + ") must match vertices (" + vertices.size() + ")");
        }
        for (Vec v : vertices) {
            if (v == null || !Double.isFinite(v.x()) || !Double.isFinite(v.y()) || !Double.isFinite(v.z())) {
                throw new IllegalArgumentException("Non-finite vertex in DeformedMeshSubmission");
            }
        }
        for (Vec n : normals) {
            if (n == null || !Double.isFinite(n.x()) || !Double.isFinite(n.y()) || !Double.isFinite(n.z())) {
                throw new IllegalArgumentException("Non-finite normal in DeformedMeshSubmission");
            }
        }
    }

    public int triangleCount() {
        return vertices.size() / 3;
    }
}
