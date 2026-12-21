package willow.train.hexie.consist;

import java.util.List;
import java.util.Map;
import java.util.Set;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.workbench.WorkbenchColliderPlanner;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.carbody.geometry.PackShapeCatalog.BuiltinShape;

/** Block-local rules shared by carriage collision and ray picking. */
public final class CarriagePartGeometry {
    private CarriagePartGeometry() {}

    private static final Set<String> PART16_MODULAR_PATHS = Set.of(
            "carriage25g_panel_bottom",
            "carriage25g_panel_upper",
            "crh1a_carport_mid",
            "crh1a_carport_side",
            "crh1a_skirt",
            "crh1a_panel_nowindow",
            "crh1a_panel_small_window",
            "crh1a_panel_wide_window",
            "crh2a_carport_side",
            "crh2a_carport_mid_antenna",
            "crh2a_skirt_forbogey",
            "crh2a_skirt_normal",
            "crh2a_panel_nowindow",
            "crh2a_panel_nowindow_thick",
            "crh2a_panel_small_window",
            "crh2a_panel_wide_window"
    );

    private static final Set<String> CUSTOM_SLIDE_DOOR_PATHS = Set.of(
            "original_25k_sliding_door",
            "original_25t_sliding_door",
            "marshalled_cr200j_door_2"
    );

    public static boolean isModularBodyPart(String path) {
        return PART16_MODULAR_PATHS.contains(path) || "crh2a_floor".equals(path) || "crh1a_floor".equals(path);
    }

    public static boolean isCustomSlideDoor(String path) {
        return CUSTOM_SLIDE_DOOR_PATHS.contains(path);
    }

    public static List<AABB> customSlideDoorBoxes(BlockStateData state, Face facing) {
        if (!state.booleanProperty("open", false)) {
            return CarriageCollisionShapeCatalog.vanillaDoorBoxes(state);
        }
        return PackShapeCatalog.builtin(isRightHinge(state)
                ? BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_RIGHT : BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_LEFT, facing);
    }

    public static boolean isRightHinge(BlockStateData state) {
        return "right".equalsIgnoreCase(state.propertyOrDefault("hinge", "left"));
    }

    public static boolean isUpperHalf(BlockStateData state) {
        return "upper".equalsIgnoreCase(state.propertyOrDefault("half", "lower"));
    }

    /** Missing offset components are centred. A zero offset cannot name a separate owner. */
    public static Cell memberOwner(Cell cell, BlockStateData state) {
        int bias = BlockStateData.OWNER_OFFSET_BIAS;
        int dx = state.intProperty("owner_x", bias) - bias;
        int dy = state.intProperty("owner_y", bias) - bias;
        int dz = state.intProperty("owner_z", bias) - bias;
        if (dx == 0 && dy == 0 && dz == 0) return null;
        return new Cell(cell.x() + dx, cell.y() + dy, cell.z() + dz);
    }

    /** The anchor emits the whole model. Its clipped proxy must not occlude door or coupler targets. */
    public static boolean hasWorkbenchAnchor(Map<Cell, BlockStateData> cells, Cell cell, BlockStateData proxy) {
        var data = proxy.payloadAs(WorkbenchColliderCellData.class).orElse(null);
        Cell anchor = WorkbenchColliderPlanner.resolveAnchorCell(cell, data).orElse(null);
        if (anchor == null) return false;
        BlockStateData state = cells.get(anchor);
        return state != null && state.blockId().isHexie() && "model_workbench".equals(state.blockId().path())
                && state.payloadAs(ModelWorkbenchCellData.class).isPresent();
    }
}
