package willow.train.hexie.custom.sticker;

import java.util.List;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.payload.DecalFragment.Mesh;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ProceduralMeshSpec.Tri;

/** Static triangle expansion for the renderer. No projection or host geometry is needed here. */
public final class DecalMeshes {
    private DecalMeshes() {}

    public static void append(List<Tri> out, Mesh mesh, Mat4 placement, String material) {
        boolean mirror = placement.determinant3x3() < 0;
        for (int i = 0; i < mesh.indexCount(); i += 3) {
            int a = mesh.index(i), b = mesh.index(i + (mirror ? 2 : 1)), c = mesh.index(i + (mirror ? 1 : 2));
            Vec p = placement.transformPosition(mesh.position(a));
            Vec q = placement.transformPosition(mesh.position(b));
            Vec r = placement.transformPosition(mesh.position(c));
            Vec normal = q.subtract(p).cross(r.subtract(p));
            double length = normal.length();
            if (length < 1e-12) continue;
            Vec n = normal.scale(1 / length);
            out.add(new Tri(out.size(),
                    p.x(), p.y(), p.z(), n.x(), n.y(), n.z(), mesh.u(a), mesh.v(a),
                    q.x(), q.y(), q.z(), n.x(), n.y(), n.z(), mesh.u(b), mesh.v(b),
                    r.x(), r.y(), r.z(), n.x(), n.y(), n.z(), mesh.u(c), mesh.v(c),
                    material, 0xFFFFFFFF, true));
        }
    }

    public static double hit(SurfaceRay local, Mesh mesh, double limit) {
        return hit(local, mesh, limit, null);
    }

    @FunctionalInterface
    public interface PixelTest {
        boolean visible(double u, double v);
    }

    /** Only sample the source image after an actual triangle hit. */
    public static double hit(SurfaceRay local, Mesh mesh, double limit, PixelTest pixel) {
        double nearest = Double.POSITIVE_INFINITY;
        if (Double.isFinite(limit) && !mesh.intersectsSegment(local.origin(),
                local.origin().add(local.direction().scale(limit)))) return nearest;
        for (int i = 0; i < mesh.indexCount(); i += 3) {
            int a = mesh.index(i), b = mesh.index(i + 1), c = mesh.index(i + 2);
            var hit = local.hit(mesh.position(a), mesh.position(b), mesh.position(c), limit);
            if (hit == null) continue;
            if (pixel != null) {
                double x = 1 - hit.b() - hit.c();
                if (!pixel.visible(x * mesh.u(a) + hit.b() * mesh.u(b) + hit.c() * mesh.u(c),
                        x * mesh.v(a) + hit.b() * mesh.v(b) + hit.c() * mesh.v(c))) continue;
            }
            nearest = limit = hit.distance();
        }
        return nearest;
    }
}
