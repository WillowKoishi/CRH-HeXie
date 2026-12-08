package willow.train.hexie.render;

import java.util.Objects;

/**
 * Channel C — Reference to a static or registered model part within an {@link ActionGroupFrame}.
 */
public record ModelPartRef(
        String geometryId,
        String materialId,
        RenderPose localPose,
        InstanceParams params
) {
    public ModelPartRef {
        Objects.requireNonNull(geometryId, "geometryId");
        Objects.requireNonNull(materialId, "materialId");
        Objects.requireNonNull(localPose, "localPose");
        Objects.requireNonNull(params, "params");
        if (geometryId.isBlank()) throw new IllegalArgumentException("Blank geometryId");
    }

    public static ModelPartRef of(String geometryId, String materialId) {
        return new ModelPartRef(geometryId, materialId, RenderPose.IDENTITY, InstanceParams.DEFAULT);
    }

    public static ModelPartRef of(String geometryId, String materialId, RenderPose localPose) {
        return new ModelPartRef(geometryId, materialId, localPose, InstanceParams.DEFAULT);
    }
}
