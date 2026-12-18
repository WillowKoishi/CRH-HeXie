package willow.train.hexie.render.scene;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;

/** Legacy visual description retained for callers of the structural scene API. */
@Deprecated
public record VisualRecipe(
        long nodeId,
        long parentNodeId,
        long structureRev,
        RenderPose localPose,
        List<ModelPartRef> modelRefs,
        List<String> materialSlots,
        List<Long> childNodeIds,
        List<Cell> dependencyCells,
        InstanceParams style,
        boolean transientPreview
) {
    public VisualRecipe {
        Objects.requireNonNull(localPose, "localPose");
        modelRefs = modelRefs == null || modelRefs.isEmpty() ? List.of() : List.copyOf(modelRefs);
        materialSlots = materialSlots == null || materialSlots.isEmpty() ? List.of() : List.copyOf(materialSlots);
        childNodeIds = childNodeIds == null || childNodeIds.isEmpty() ? List.of() : List.copyOf(childNodeIds);
        dependencyCells = dependencyCells == null || dependencyCells.isEmpty() ? List.of() : List.copyOf(dependencyCells);
        style = style == null ? InstanceParams.DEFAULT : style;
    }
}
