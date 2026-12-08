package willow.train.hexie.base.picking;

import java.util.Objects;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Carriage-local range-based picking volume with zero Minecraft {@code VoxelShape} or collision-box
 * dependency.
 *
 * @param ownerCell      owning carriage-local block cell
 * @param subPart        logical sub-part hit discriminator sent to the server in {@code InteractMsg}
 * @param localBox       carriage-local axis-aligned bounding box for this interactive range
 * @param occludesBehind whether hitting this volume occludes further volumes behind it along the ray
 */
public record CarriagePickVolume(
        Cell ownerCell,
        PickSubPart subPart,
        AABB localBox,
        boolean occludesBehind
) {
    public CarriagePickVolume {
        Objects.requireNonNull(ownerCell, "ownerCell");
        Objects.requireNonNull(subPart, "subPart");
        Objects.requireNonNull(localBox, "localBox");
    }
}
