package willow.train.hexie.mc.neoforge1211.custom.client;

import dev.hexie.renderer.parse.CompiledMesh;
import java.util.List;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;

/** Model faces for both the live grid and the carriage editor. Do not discard a
 * sloping eave's lower triangles just because the top projects further inboard. */
public final class RackSurfaceSampler {
    private RackSurfaceSampler() {}

    public static void collect(CompiledMesh mesh, Cell owner, Cell wall, Face front, List<SurfaceQuad> result) {
        if (mesh == null || mesh.isEmpty()) return;
        Vec direction = StickerPlaneMath.outward(front);
        Vec origin = StickerPlaneMath.faceCenter(wall, front);
        for (var triangle : mesh.triangles()) {
            Vec a = point(owner, triangle.a().pos());
            Vec b = point(owner, triangle.b().pos());
            Vec c = point(owner, triangle.c().pos());
            Vec normal = b.sub(a).cross(c.sub(a));
            double length = normal.length();
            if (length <= 1e-8 || normal.dot(direction) < .25 * length) continue;
            double da = a.sub(origin).dot(direction);
            double db = b.sub(origin).dot(direction);
            double dc = c.sub(origin).dot(direction);
            if (Math.max(da, Math.max(db, dc)) < -1.05 || Math.min(da, Math.min(db, dc)) > .85) continue;
            result.add(new SurfaceQuad(a, b, c, c, normal.scale(1 / length), (da + db + dc) / 3));
        }
    }

    private static Vec point(Cell owner, dev.hexie.renderer.Vec p) {
        return new Vec(owner.x() + p.x(), owner.y() + p.y(), owner.z() + p.z());
    }
}
