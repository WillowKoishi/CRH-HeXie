package willow.train.hexie.render.rendererbridge;

import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;

/** One instance's deformation; the shared rest mesh and other bogeys are never modified. */
final class BogeyPartDeformation {
    private long groupId, revision;
    private CompiledMesh mesh;
    private BogeyPartTransform.Linear residual;
    private ProceduralDeform frame;

    ProceduralDeform update(long group, CompiledMesh rest, BogeyPartTransform.Linear deformation) {
        if (deformation == null) {
            mesh = null; residual = null; frame = null;
            return null;
        }
        if (frame != null && groupId == group && mesh == rest && residual.approximately(deformation)) return frame;
        var vertices = new ArrayList<Vec>(rest.triangles().size() * 3);
        for (var triangle : rest.triangles()) {
            vertices.add(deformation.apply(triangle.a().pos()));
            vertices.add(deformation.apply(triangle.b().pos()));
            vertices.add(deformation.apply(triangle.c().pos()));
        }
        groupId = group; mesh = rest; residual = deformation;
        return frame = new ProceduralDeform(group, group, ++revision, vertices);
    }
}
