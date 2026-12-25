package willow.train.hexie.custom.sticker;

import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.render.RenderPose;

/** Door variants whose baked model rotates by a quarter turn about the block center.
 * The model is already rotated in the mesh, so only the attachment uses this frame.
 * Separate leaf animations use their actual action group instead.
 */
public final class DecalDoor {
    public static final String HINGE = "@hinge";

    private DecalDoor() {}

    public static boolean hinged(BlockStateData state) {
        if (state == null) return false;
        String path = state.blockId().path();
        if ("minecraft".equals(state.blockId().namespace())) {
            return path.endsWith("_door") && state.properties().containsKey("hinge");
        }
        return state.blockId().isHexie() && switch (path) {
            case "marshalled_25_door", "original_25b_door", "original_25g_door",
                    "original_25k_door", "original_25t_door" -> true;
            default -> false;
        };
    }

    public static RenderPose pose(Cell cell, BlockStateData state) {
        if (!hinged(state)) return null;
        int turns = switch (state.propertyOrDefault("facing", "east")) {
            case "south" -> 1;
            case "west" -> 2;
            case "north" -> 3;
            default -> 0;
        };
        if ("true".equals(state.properties().get("open"))) {
            turns += "right".equals(state.properties().get("hinge")) ? -1 : 1;
        }
        return RenderPose.fromMat4(Mat4.translation(cell.x() + .5, cell.y(), cell.z() + .5)
                .mul(Mat4.rotationY(-(turns & 3) * Math.PI / 2)).translated(-.5, 0, -.5));
    }
}
