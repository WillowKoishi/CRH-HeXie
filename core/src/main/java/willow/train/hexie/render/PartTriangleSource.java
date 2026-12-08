package willow.train.hexie.render;

import java.util.List;
import java.util.Objects;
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
}
