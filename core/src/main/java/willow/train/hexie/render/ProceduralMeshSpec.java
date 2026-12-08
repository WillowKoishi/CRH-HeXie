package willow.train.hexie.render;

import java.util.List;
import java.util.Objects;

/**
 * Channel C — Pure-Java triangle mesh submitted across API-6 ({@code Core -> Renderer})
 * for procedural or authored geometry constructed inside {@code :core} (FreePaint panels &amp; roofs,
 * ModelWorkbench scenes, FreeSticker decals, ElectricFenceDoor leaf, curved signage overlays).
 */
public record ProceduralMeshSpec(
        String geometryId,
        long revision,
        List<Tri> triangles
) {
    public record Tri(
            int faceId,
            double ax, double ay, double az, double anx, double any, double anz, double au, double av,
            double bx, double by, double bz, double bnx, double bny, double bnz, double bu, double bv,
            double cx, double cy, double cz, double cnx, double cny, double cnz, double cu, double cv,
            String materialId,
            int argb,
            boolean translucent
    ) {
        public Tri {
            Objects.requireNonNull(materialId, "materialId");
        }
    }

    public ProceduralMeshSpec {
        Objects.requireNonNull(geometryId, "geometryId");
        if (geometryId.isBlank()) throw new IllegalArgumentException("Blank geometryId");
        triangles = triangles == null ? List.of() : List.copyOf(triangles);
    }

    public boolean isEmpty() {
        return triangles.isEmpty();
    }
}
