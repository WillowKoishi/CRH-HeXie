package willow.train.hexie.animation.coupler;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.DeformedMeshSubmission;

/** Maps positions and their normals from the same rest pose. */
interface MeshDeformation {
    Vec deformVertex(Vec vertex);
    Vec deformNormal(Vec vertex, Vec normal);

    default DeformedMeshSubmission deformMesh(long groupId, long instanceId, long poseRevision,
                                               List<Vec> restVertices, List<Vec> restNormals) {
        List<Vec> vertices = new ArrayList<>(restVertices.size());
        List<Vec> normals = restNormals.isEmpty() ? List.of() : new ArrayList<>(restNormals.size());
        for (int i = 0; i < restVertices.size(); i++) {
            Vec vertex = restVertices.get(i);
            vertices.add(deformVertex(vertex));
            if (!restNormals.isEmpty()) normals.add(deformNormal(vertex, restNormals.get(i)));
        }
        return new DeformedMeshSubmission(groupId, instanceId, poseRevision, vertices, normals);
    }
}
