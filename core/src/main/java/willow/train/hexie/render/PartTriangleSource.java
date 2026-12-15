package willow.train.hexie.render;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.spatial.RayIndex;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java SPI allowing {@code :core} geometry emitters (such as end-face bellows/cable deformation
 * and curved panel marking profiling) to query authored part mesh triangles from the platform render
 * adapter without importing Minecraft or standalone renderer classes.
 */
@FunctionalInterface
public interface PartTriangleSource {
    /** Headless fallback source returning no triangles for any model part. */
    PartTriangleSource EMPTY = (modelId, materialId) -> List.of();

    /** One triangle corner position and authored surface normal in part-local coordinates. */
    record TriangleVertex(Vec pos, Vec normal) {
        public TriangleVertex {
            Objects.requireNonNull(pos, "pos");
            Objects.requireNonNull(normal, "normal");
            if (!Double.isFinite(pos.x()) || !Double.isFinite(pos.y()) || !Double.isFinite(pos.z())) {
                throw new IllegalArgumentException("Non-finite TriangleVertex position");
            }
            if (!Double.isFinite(normal.x()) || !Double.isFinite(normal.y()) || !Double.isFinite(normal.z())) {
                throw new IllegalArgumentException("Non-finite TriangleVertex normal");
            }
        }
    }

    /**
     * Returns a flat list of {@code 3 * N} triangle vertices ({@code a, b, c} per triangle) in the
     * exact vertex order matching the compiled part mesh registered for {@code (modelId, materialId)},
     * or an empty list if unavailable.
     */
    List<TriangleVertex> trianglesFor(String modelId, String materialId);

    record Hit(double distance, Vec normal) {}

    /** Built once per shared part mesh, in model coordinates. */
    final class Surface {
        private final RayIndex<Integer> triangles = new RayIndex<>();
        private final List<TriangleVertex> vertices;

        public Surface(List<TriangleVertex> vertices) {
            this.vertices = vertices;
            for (int i = 0; i + 2 < vertices.size(); i += 3) {
                Vec a = vertices.get(i).pos(), b = vertices.get(i + 1).pos(), c = vertices.get(i + 2).pos();
                triangles.add(new AABB(
                        Math.min(a.x(), Math.min(b.x(), c.x())), Math.min(a.y(), Math.min(b.y(), c.y())),
                        Math.min(a.z(), Math.min(b.z(), c.z())), Math.max(a.x(), Math.max(b.x(), c.x())),
                        Math.max(a.y(), Math.max(b.y(), c.y())), Math.max(a.z(), Math.max(b.z(), c.z()))), i);
            }
        }

        public Hit pick(SurfaceRay ray, double reach) {
            return triangles.nearest(ray, reach, (i, limit) -> {
                Vec a = vertices.get(i).pos(), b = vertices.get(i + 1).pos(), c = vertices.get(i + 2).pos();
                var hit = ray.hit(a, b, c, limit);
                if (hit == null) hit = ray.hit(a, c, b, limit);
                return hit == null ? null : new Hit(hit.distance(), b.subtract(a).cross(c.subtract(a)));
            }, Hit::distance);
        }
    }

    default Surface surface(String modelId, String materialId) {
        var vertices = trianglesFor(modelId, materialId);
        return vertices.isEmpty() ? null : new Surface(vertices);
    }
}
