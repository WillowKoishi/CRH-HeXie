package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.Vec;
import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.render.DeformedMeshSubmission;

/** Two consecutive local-space shapes of a coupled carriage end. Resting meshes stay instanced. */
record CarriageDeform(String model, DeformedMeshSubmission from, DeformedMeshSubmission to) {
    static CarriageDeform next(String model, DeformedMeshSubmission mesh, CarriageDeform previous) {
        boolean compatible = previous != null && model.equals(previous.model)
                && previous.to.groupId() == mesh.groupId()
                && previous.to.poseRevision() != mesh.poseRevision()
                && previous.to.vertices().size() == mesh.vertices().size()
                && previous.to.normals().size() == mesh.normals().size();
        return new CarriageDeform(model, compatible ? previous.to : null, mesh);
    }

    ProceduralDeform sample(float partialTick) {
        double t = Float.isFinite(partialTick) ? Math.clamp(partialTick, 0f, 1f) : 0;
        return new ProceduralDeform(to.groupId(), to.groupId(), to.poseRevision(),
                mix(from.vertices(), to.vertices(), t, false),
                mix(from.normals(), to.normals(), t, true));
    }

    private static List<Vec> mix(List<willow.train.hexie.base.spatial.model.Vec> a,
                                 List<willow.train.hexie.base.spatial.model.Vec> b, double t, boolean normal) {
        List<Vec> result = new ArrayList<>(b.size());
        for (int i = 0; i < b.size(); i++) {
            var p = a.get(i);
            var q = b.get(i);
            double x = p.x() + (q.x() - p.x()) * t;
            double y = p.y() + (q.y() - p.y()) * t;
            double z = p.z() + (q.z() - p.z()) * t;
            if (normal) {
                double len = Math.sqrt(x * x + y * y + z * z);
                if (len > 1e-12) {
                    x /= len;
                    y /= len;
                    z /= len;
                } else {
                    x = q.x();
                    y = q.y();
                    z = q.z();
                }
            }
            result.add(new Vec(x, y, z));
        }
        return result;
    }
}
