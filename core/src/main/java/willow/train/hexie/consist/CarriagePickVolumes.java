package willow.train.hexie.consist;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
import willow.train.hexie.base.collision.ConvexShape;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.picking.CarriagePickVolume;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.DoorCellData;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.geometry.EmuDoorKinematics;
import willow.train.hexie.carbody.geometry.EmuDoorKinematics.Crh2DoorType;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.carbody.geometry.PackShapeCatalog.BuiltinShape;
import willow.train.hexie.consist.collision.CarriageCollisionBaker;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Pure-Java 17 builder producing unified carriage-local {@link CarriagePickVolume} ranges from a
 * carriage's {@link BlockStateData} cell map with zero Minecraft {@code VoxelShape} dependency.
 *
 * <p>All block-local reference boxes are authored in canonical {@link Face#NORTH} orientation
 * (outward protrusion along {@code -Z}) and rotated cleanly to each cell's horizontal {@code facing}
 * property via {@link BlockRotation#rotate(AABB, Face)}. Structural panels, floors, carports,
 * skirts, windows, FreePaint blocks, ladders, and bogeys resolve directly from pure-Java
 * {@link CarriageCollisionShapeCatalog}, {@link PackShapeCatalog}, {@link EmuDoorKinematics},
 * {@link PackHeadGeometryCatalog}, and {@link CarriageCollisionBaker} so interior picking never
 * hits invisible {@code 1x1x1} air walls.
 */
public final class CarriagePickVolumes {

    private static final double EPS = 1.0e-6;

    // ---- Standalone couplers (NORTH = -Z outward; authored bounds from *_coupler_geometry.json) ----
    private static final AABB STANDALONE_COUPLER_HEAD_NORTH =
            new AABB(0.28, 0.42, 0.45, 0.72, 0.85, 1.11);
    private static final AABB SCHARFENBERG_COUPLER_HEAD_NORTH =
            new AABB(0.20, 0.35, -0.40, 0.80, 0.90, 1.0);
    private static final AABB STANDALONE_COUPLER_ADAPTER_NORTH =
            new AABB(0.28, 0.42, 0.12, 0.72, 0.85, 0.50);
    private static final AABB SCHARFENBERG_COUPLER_ADAPTER_NORTH =
            new AABB(0.20, 0.35, -0.75, 0.80, 0.90, -0.40);

    // ---- CRH2A auto coupler (covered; authored bounds from crh2a_auto_coupler_geometry.json) ----
    private static final AABB CRH2A_COVER_CLOSED_NORTH =
            new AABB(-0.57, 0.45, -0.43, 1.57, 1.46, 0.40);
    private static final AABB CRH2A_COVER_OPEN_LEFT_NORTH =
            new AABB(-0.85, 0.45, -0.39, 0.40, 1.46, 0.95);
    private static final AABB CRH2A_COVER_OPEN_RIGHT_NORTH =
            new AABB(0.60, 0.45, -0.39, 1.85, 1.46, 0.95);
    private static final AABB CRH2A_AUTO_HEAD_NORTH =
            new AABB(0.34, 0.60, -0.34, 0.66, 0.92, 0.08);
    private static final AABB CRH2A_AUTO_ADAPTER_NORTH =
            new AABB(0.34, 0.42, -0.52, 0.66, 0.92, -0.21);

    // ---- End-faces (25G / CRH1A / CRH2A) ----
    private static final AABB ENDFACE_25G_COUPLER_HEAD_NORTH =
            PackHeadGeometryCatalog.CARRIAGE25G_COUPLER_BOX_NORTH;
    private static final AABB ENDFACE_25G_COUPLER_ADAPTER_NORTH =
            PackHeadGeometryCatalog.CARRIAGE25G_ADAPTER_BOX_NORTH;
    /** Exact -90 deg swing of CARRIAGE25G_DOOR_LEAF_NORTH around hinge (0.95, y, -0.1640625). */
    private static final AABB ENDFACE_25G_DOOR_OPEN_NORTH =
            new AABB(0.825, 1.0, -1.0640625, 0.95, 3.0, -0.1640625);
    private static final AABB ENDFACE_25G_TOP_HEADER_NORTH =
            new AABB(0.05, 3.0, -0.38, 0.95, 3.685, 0.072);

    private static final AABB EMU_ENDFACE_COUPLER_HEAD_NORTH =
            new AABB(0.20, 0.30, -0.60, 0.80, 0.95, 0.50);
    private static final AABB EMU_ENDFACE_COUPLER_ADAPTER_NORTH =
            new AABB(0.20, 0.30, -0.95, 0.80, 0.95, -0.60);
    private static final AABB EMU_ENDFACE_FLANK_LEFT_NORTH =
            new AABB(-1.1875, 0.8125, -0.3125, 0.0, 3.5, 0.0);
    private static final AABB EMU_ENDFACE_FLANK_RIGHT_NORTH =
            new AABB(1.0, 0.8125, -0.3125, 2.1875, 3.5, 0.0);
    private static final AABB EMU_ENDFACE_TOP_FRAME_NORTH =
            new AABB(0.0, 3.0, -0.3125, 1.0, 3.5, 0.0);
    private static final AABB EMU_ENDFACE_BOTTOM_SILL_NORTH =
            new AABB(0.0, 0.8125, -0.3125, 1.0, 1.0, 0.0);

    // ---- Integrated coupler heads (CRH1A / SS7D) & low filler floors ----
    private static final AABB CRH1A_HEAD_COVER_CLOSED_NORTH =
            new AABB(-0.40, 0.10, -3.10, 1.40, 1.90, -1.35);
    private static final AABB CRH1A_HEAD_COUPLER_NORTH =
            new AABB(0.15, 0.25, -3.25, 0.85, 1.05, -1.35);
    private static final AABB CRH1A_HEAD_COVER_OPEN_UPPER_NORTH =
            new AABB(-0.40, 1.15, -2.85, 1.40, 2.15, -1.35);
    private static final AABB CRH1A_HEAD_COVER_OPEN_LOWER_NORTH =
            new AABB(-0.40, -0.15, -2.55, 1.40, 0.22, -1.35);
    private static final AABB CRH1A_HEAD_COVER_OPEN_LEFT_NORTH =
            new AABB(-0.45, 0.25, -2.85, 0.10, 1.15, -1.35);
    private static final AABB CRH1A_HEAD_COVER_OPEN_RIGHT_NORTH =
            new AABB(0.90, 0.25, -2.85, 1.45, 1.15, -1.35);

    private static final AABB SS7D_HEAD_COUPLER_NORTH =
            new AABB(0.20, 0.35, -1.85, 0.80, 0.76, -1.00);
    private static final AABB SS7D_HEAD_BODY_UPPER_NORTH =
            new AABB(-1.06, 0.76, -1.20, 2.06, 3.60, 1.0);
    private static final AABB SS7D_HEAD_BODY_BASE_NORTH =
            new AABB(0.0, 0.0, 0.0, 1.0, 0.76, 1.0);

    private static final double HEAD_FILLER_FLOOR_HEIGHT = 0.125;
    private static final AABB HEAD_FILLER_FLOOR_PLATE =
            new AABB(0.0, 0.0, 0.0, 1.0, HEAD_FILLER_FLOOR_HEIGHT, 1.0);
    private static final AABB HEAD_BOGEY_FLOOR_BOX =
            new AABB(0.0, 0.0, 0.0, 1.0, 0.5, 1.0);

    // ---- Folding door open jambs (exact CARRIAGE25G_FOLDING_DOOR_PLATE z plane [-1/16, 2/16]) ----
    private static final AABB FOLDING_DOOR_OPEN_LEFT_NORTH =
            new AABB(0.0, 0.0, -1.0 / 16.0, 2.5 / 16.0, 1.0, 2.0 / 16.0);
    private static final AABB FOLDING_DOOR_OPEN_RIGHT_NORTH =
            new AABB(13.5 / 16.0, 0.0, -1.0 / 16.0, 1.0, 1.0, 2.0 / 16.0);
    private static final AABB FOLDING_DOOR_OPEN_FRAME_LEFT_NORTH =
            new AABB(0.0, 0.0, -1.0 / 16.0, 2.0 / 16.0, 1.0, 2.0 / 16.0);
    private static final AABB FOLDING_DOOR_OPEN_FRAME_RIGHT_NORTH =
            new AABB(14.0 / 16.0, 0.0, -1.0 / 16.0, 1.0, 1.0, 2.0 / 16.0);

    // ---- Generic fallback doors (thin leaf when closed; narrow side jambs when open) ----
    private static final AABB DOOR_CLOSED_LEAF_NORTH =
            new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 0.20);
    private static final AABB DOOR_OPEN_LEFT_EDGE_NORTH =
            new AABB(0.0, 0.0, 0.0, 0.15, 1.0, 0.20);
    private static final AABB DOOR_OPEN_RIGHT_EDGE_NORTH =
            new AABB(0.85, 0.0, 0.0, 1.0, 1.0, 0.20);
    private static final AABB DOOR_OPEN_FRAME_LEFT_NORTH =
            new AABB(0.0, 0.0, 0.0, 0.12, 1.0, 0.20);
    private static final AABB DOOR_OPEN_FRAME_RIGHT_NORTH =
            new AABB(0.88, 0.0, 0.0, 1.0, 1.0, 0.20);

    // ---- Thin carbody headless fallbacks (match authored JSON bounds when pack resources are absent) ----
    private static final AABB THIN_PANEL_FALLBACK_NORTH =
            new AABB(0.0, 0.0, -0.0625, 1.0, 1.0, 0.1875);
    private static final AABB THIN_EMU_CARPORT_MID_FALLBACK =
            new AABB(0.0, 0.3125, 0.0, 1.0, 0.4875, 1.0);
    private static final List<AABB> THIN_EMU_CARPORT_SIDE_FALLBACK_NORTH = List.of(
            new AABB(0.0, 0.3125, 0.0, 1.0, 0.4375, 1.1625),
            new AABB(0.0, 0.0, 1.0546875, 1.0, 0.375, 1.1625));
    private static final AABB THIN_25G_CARPORT_MID_FALLBACK =
            new AABB(0.0, 0.45625, 0.0, 1.0, 1.0, 1.0);
    private static final List<AABB> THIN_25G_CARPORT_SIDE_FALLBACK_NORTH = List.of(
            new AABB(0.0, 0.0, -0.0625, 1.0, 0.5125, 0.1875),
            new AABB(0.0, 0.45625, 0.0, 1.0, 1.0, 1.0));
    private static final AABB THIN_FLOOR_FALLBACK =
            new AABB(0.0, 0.5, 0.0, 1.0, 1.0, 1.0);

    // ---- Driving consoles ----
    private static final AABB CONSOLE_CRH1A_NORTH =
            new AABB(-0.663, 0.0, -0.082, 1.663, 0.95, 0.919);
    private static final AABB CONSOLE_CRH2A_NORTH =
            new AABB(-0.5125, 0.0, 0.25, 1.5125, 1.0, 0.95);
    private static final AABB CONSOLE_DEFAULT_NORTH =
            new AABB(-0.125, 0.0, 0.05, 1.125, 1.125, 0.95);

    // ---- Seats (lower cushion band y+0.0..y+0.65 leaving upper window/signage clear) ----
    private static final AABB SEAT_LOWER_NORTH =
            new AABB(0.0, 0.0, 0.0, 1.0, 0.65, 1.0);

    private static final AABB UNIT_CUBE =
            new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);

    private static final Set<String> CUSTOM_SLIDE_DOOR_PATHS = Set.of(
            "original_25k_sliding_door",
            "original_25t_sliding_door",
            "marshalled_cr200j_door_2"
    );

    private static final Set<String> BOGEY_BLOCK_PATHS = Set.of(
            "hx_standard_bogey",
            "crh1a_motor_bogey",
            "crh1a_trailer_bogey",
            "dt206_bogey",
            "sktb200_bogey",
            "df11g_bogey",
            "df11g_backward_bogey",
            "qj_bogey",
            "qj_backward_bogey",
            "pk209p_bogey",
            "pk209p_no_motor_bogey",
            "pk209p_backward_bogey",
            "sw160_bogey",
            "sw220k_bogey",
            "sw220k_backward_bogey",
            "ss7d_front_bogey",
            "crh2a_physical_head_bogey"
    );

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

    private CarriagePickVolumes() {}

    /**
     * Builds all carriage-local range-based picking volumes for the supplied carriage cell map.
     * Air cells and null entries are ignored cleanly.
     */
    public static List<CarriagePickVolume> build(Map<Cell, BlockStateData> cells) {
        return build(cells, Map.of());
    }

    /**
     * Builds all carriage-local range-based picking volumes with optional per-cell live door animation
     * progress ({@code 0..1}) for animated {@code model_workbench} doors.
     */
    public static List<CarriagePickVolume> build(Map<Cell, BlockStateData> cells,
                                                 Map<Cell, Float> doorProgressByCell) {
        if (cells == null || cells.isEmpty()) {
            return List.of();
        }
        List<CarriagePickVolume> out = new ArrayList<>(cells.size() + 16);
        for (Map.Entry<Cell, BlockStateData> entry : cells.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData state = entry.getValue();
            if (cell == null || state == null || state.isAir()) {
                continue;
            }
            appendCellVolumes(cells, cell, state, doorProgressByCell, false, out);
        }
        return List.copyOf(out);
    }

    /** Resolve the original interaction ranges only for an owner reached by the ray. */
    public static List<CarriagePickVolume> forOwner(Map<Cell, BlockStateData> cells, Cell cell, BlockStateData state) {
        return forOwner(cells, cell, state, null);
    }

    public static List<CarriagePickVolume> forOwner(Map<Cell, BlockStateData> cells, Cell cell, BlockStateData state,
                                                   Float doorProgress) {
        return forOwner(cells, cell, state, doorProgress, false);
    }

    public static List<CarriagePickVolume> forOwner(Map<Cell, BlockStateData> cells, Cell cell, BlockStateData state,
                                                   Float doorProgress, boolean liveCoupler) {
        List<CarriagePickVolume> result = new ArrayList<>(4);
        appendCellVolumes(cells, cell, state, doorProgress == null ? Map.of() : Map.of(cell, doorProgress), liveCoupler, result);
        return result;
    }

    private static void appendCellVolumes(
            Map<Cell, BlockStateData> cells,
            Cell cell,
            BlockStateData state,
            Map<Cell, Float> doorProgressByCell,
            boolean liveCoupler,
            List<CarriagePickVolume> out) {
        BlockId id = state.blockId();
        boolean hexie = id.isHexie();
        String path = id.path();
        Face facing = horizontalFacing(state);
        boolean open = state.booleanProperty("open", false);
        boolean adapter = hasAdapter(state);

        if (hexie) {
            // 1. Standalone couplers
            if ("general_janney_coupler".equals(path) || "universal_coupler".equals(path)) {
                addRotated(out, cell, PickSubPart.COUPLER_HEAD, STANDALONE_COUPLER_HEAD_NORTH, facing, true);
                if (adapter) {
                    addRotated(out, cell, PickSubPart.COUPLER_ADAPTER, STANDALONE_COUPLER_ADAPTER_NORTH, facing, true);
                }
                return;
            }
            if ("scharfenberg_coupler".equals(path)) {
                addRotated(out, cell, PickSubPart.COUPLER_HEAD, SCHARFENBERG_COUPLER_HEAD_NORTH, facing, true);
                if (adapter) {
                    addRotated(out, cell, PickSubPart.COUPLER_ADAPTER, SCHARFENBERG_COUPLER_ADAPTER_NORTH, facing, true);
                }
                return;
            }
            if ("crh2a_auto_coupler".equals(path)) {
                if (!open) {
                    addRotated(out, cell, PickSubPart.COUPLER_COVER, CRH2A_COVER_CLOSED_NORTH, facing, true);
                } else {
                    addRotated(out, cell, PickSubPart.COUPLER_COVER, CRH2A_COVER_OPEN_LEFT_NORTH, facing, true);
                    addRotated(out, cell, PickSubPart.COUPLER_COVER, CRH2A_COVER_OPEN_RIGHT_NORTH, facing, true);
                }
                addRotated(out, cell, PickSubPart.COUPLER_HEAD, CRH2A_AUTO_HEAD_NORTH, facing, true);
                if (adapter) {
                    addRotated(out, cell, PickSubPart.COUPLER_ADAPTER, CRH2A_AUTO_ADAPTER_NORTH, facing, true);
                }
                return;
            }

            // 2. End-faces
            if ("carriage25g_endface_dc600".equals(path)) {
                if (!liveCoupler) {
                    addRotated(out, cell, PickSubPart.COUPLER_HEAD, ENDFACE_25G_COUPLER_HEAD_NORTH, facing, true);
                    if (adapter) {
                        addRotated(out, cell, PickSubPart.COUPLER_ADAPTER, ENDFACE_25G_COUPLER_ADAPTER_NORTH, facing, true);
                    }
                }
                addRotated(out, cell, PickSubPart.ENDFACE_DOOR,
                        open ? ENDFACE_25G_DOOR_OPEN_NORTH : PackHeadGeometryCatalog.CARRIAGE25G_DOOR_LEAF_NORTH,
                        facing, true);
                addRotated(out, cell, PickSubPart.DEFAULT, PackHeadGeometryCatalog.CARRIAGE25G_WALL_LEFT_NORTH, facing, true);
                addRotated(out, cell, PickSubPart.DEFAULT, PackHeadGeometryCatalog.CARRIAGE25G_WALL_RIGHT_NORTH, facing, true);
                addRotated(out, cell, PickSubPart.DEFAULT, ENDFACE_25G_TOP_HEADER_NORTH, facing, true);
                addRotated(out, cell, PickSubPart.COUPLER_FLOOR, PackHeadGeometryCatalog.CARRIAGE25G_FLOOR_BOX_NORTH, facing, true);
                return;
            }
            if ("crh2a_endface".equals(path) || "crh1a_endface".equals(path)) {
                // Both EMU end faces expose the entire central installation block as the coupler floor.
                addTranslated(out, cell, PickSubPart.COUPLER_FLOOR, UNIT_CUBE, true);
                if (!liveCoupler) {
                    addRotated(out, cell, PickSubPart.COUPLER_HEAD, EMU_ENDFACE_COUPLER_HEAD_NORTH, facing, true);
                    if (adapter) {
                        addRotated(out, cell, PickSubPart.COUPLER_ADAPTER, EMU_ENDFACE_COUPLER_ADAPTER_NORTH, facing, true);
                    }
                }
                addRotated(out, cell, PickSubPart.DEFAULT, EMU_ENDFACE_FLANK_LEFT_NORTH, facing, true);
                addRotated(out, cell, PickSubPart.DEFAULT, EMU_ENDFACE_FLANK_RIGHT_NORTH, facing, true);
                addRotated(out, cell, PickSubPart.DEFAULT, EMU_ENDFACE_TOP_FRAME_NORTH, facing, true);
                addRotated(out, cell, PickSubPart.DEFAULT, EMU_ENDFACE_BOTTOM_SILL_NORTH, facing, true);
                return;
            }

            // 3. Integrated coupler heads & invisible multi-block head filler floors
            if ("crh1a_head".equals(path)) {
                if (!open) {
                    addRotated(out, cell, PickSubPart.COUPLER_COVER, CRH1A_HEAD_COVER_CLOSED_NORTH, facing, true);
                    addRotated(out, cell, PickSubPart.COUPLER_COVER, UNIT_CUBE, facing, true);
                } else {
                    addRotated(out, cell, PickSubPart.COUPLER_HEAD, CRH1A_HEAD_COUPLER_NORTH, facing, true);
                    addRotated(out, cell, PickSubPart.COUPLER_COVER, CRH1A_HEAD_COVER_OPEN_UPPER_NORTH, facing, true);
                    addRotated(out, cell, PickSubPart.COUPLER_COVER, CRH1A_HEAD_COVER_OPEN_LOWER_NORTH, facing, true);
                    addRotated(out, cell, PickSubPart.COUPLER_COVER, CRH1A_HEAD_COVER_OPEN_LEFT_NORTH, facing, true);
                    addRotated(out, cell, PickSubPart.COUPLER_COVER, CRH1A_HEAD_COVER_OPEN_RIGHT_NORTH, facing, true);
                    addRotated(out, cell, PickSubPart.DEFAULT, UNIT_CUBE, facing, true);
                }
                return;
            }
            if ("ss7d_head".equals(path)) {
                addRotated(out, cell, PickSubPart.COUPLER_HEAD, SS7D_HEAD_COUPLER_NORTH, facing, true);
                addRotated(out, cell, PickSubPart.DEFAULT, SS7D_HEAD_BODY_UPPER_NORTH, facing, true);
                addRotated(out, cell, PickSubPart.DEFAULT, SS7D_HEAD_BODY_BASE_NORTH, facing, true);
                return;
            }
            if ("crh1a_head_floor".equals(path) || "ss7d_head_floor".equals(path)) {
                // Low thin floor plate only — never occludes protruding nose couplers (y = 0.25..1.05).
                addTranslated(out, cell, PickSubPart.DEFAULT, HEAD_FILLER_FLOOR_PLATE, true);
                return;
            }
            if ("crh2a_head_floor".equals(path)) {
                int part = state.intProperty("part", 0);
                if (part == HeadLayoutMath.CRH2A_BOGEY_PART) {
                    // Integrated HEAD_MOUNTED bogey cell interacted by Harmony Wrench
                    addTranslated(out, cell, PickSubPart.DEFAULT, HEAD_BOGEY_FLOOR_BOX, true);
                } else {
                    List<AABB> floorBoxes = PackHeadGeometryCatalog.crh2aFloorBoxes(part, facing);
                    for (AABB b : floorBoxes) {
                        if (b == null || b.minY() >= HEAD_FILLER_FLOOR_HEIGHT) continue;
                        double topY = Math.min(b.maxY(), HEAD_FILLER_FLOOR_HEIGHT);
                        if (topY > b.minY() + EPS) {
                            addTranslated(out, cell, PickSubPart.DEFAULT,
                                    new AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), topY, b.maxZ()), true);
                        }
                    }
                }
                return;
            }

            // 4. Doors (exact authored plane Z, full height for tall doors, open doorway unobstructed)
            if ("crh2a_passenger_door".equals(path)) {
                appendCrh2DoorVolumes(out, cells, cell, state, path, Crh2DoorType.PASSENGER, facing);
                return;
            }
            if ("crh2a_passenger_door_wide".equals(path)) {
                appendCrh2DoorVolumes(out, cells, cell, state, path, Crh2DoorType.WIDE_PASSENGER, facing);
                return;
            }
            if ("crh2a_cab_door".equals(path)) {
                appendCrh2DoorVolumes(out, cells, cell, state, path, Crh2DoorType.CAB, facing);
                return;
            }
            if ("crh1a_psg_door".equals(path)) {
                appendCrh1DoorVolumes(out, cells, cell, state, facing);
                return;
            }
            if ("crh1a_psg_door_member".equals(path)) {
                appendCrh1DoorMemberVolumes(out, cells, cell, state, facing);
                return;
            }
            if ("ss7d_door".equals(path)) {
                appendSs7dDoorVolumes(out, cells, cell, state, facing);
                return;
            }
            if ("hxd3d_cab_door".equals(path) || "df11g_equip_room_door".equals(path)) {
                BuiltinShape shape = open ? BuiltinShape.HXD3D_CAB_DOOR_OPEN_OUTLINE : BuiltinShape.HXD3D_CAB_DOOR_CLOSED;
                addTranslatedAll(out, cell, PickSubPart.DOOR_LEAF, PackShapeCatalog.builtin(shape, facing), true);
                return;
            }
            if ("carriage25g_folding_door".equals(path)) {
                appendFoldingDoorVolumes(out, cell, state, facing, open);
                return;
            }
            if ("isolation_door_25bg".equals(path)) {
                BuiltinShape shape = open ? BuiltinShape.ISOLATION_DOOR_25BG_OPEN : BuiltinShape.ISOLATION_DOOR_25BG;
                addTranslatedAll(out, cell, PickSubPart.DOOR_LEAF, PackShapeCatalog.builtin(shape, facing), true);
                return;
            }
            if (CUSTOM_SLIDE_DOOR_PATHS.contains(path)) {
                List<AABB> boxes = open
                        ? PackShapeCatalog.builtin(isRightHinge(state)
                                ? BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_RIGHT : BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_LEFT, facing)
                        : CarriageCollisionShapeCatalog.vanillaDoorBoxes(state);
                addTranslatedAll(out, cell, PickSubPart.DOOR_LEAF, boxes, true);
                return;
            }
            if (isDoorWithOpenProperty(path, state)) {
                addTranslatedAll(out, cell, PickSubPart.DOOR_LEAF,
                        CarriageCollisionShapeCatalog.vanillaDoorBoxes(state), true);
                return;
            }

            // 5. Driving consoles
            if ("driving_console".equals(path) || path.endsWith("_driving_console")) {
                AABB consoleBox = switch (path) {
                    case "crh1a_driving_console" -> CONSOLE_CRH1A_NORTH;
                    case "crh2a_driving_console", "crh2a_nonstandard_driving_console" -> CONSOLE_CRH2A_NORTH;
                    default -> CONSOLE_DEFAULT_NORTH;
                };
                addRotated(out, cell, PickSubPart.CONSOLE, consoleBox, facing, true);
                return;
            }

            // 6. Seats (lower band y+0.0..y+0.65 so upper windows/signage remain unblocked)
            if (isSeatBlock(path)) {
                addRotated(out, cell, PickSubPart.SEAT, SEAT_LOWER_NORTH, facing, true);
                return;
            }

            // 7. Standalone & head-mounted bogeys (always emit a compact pick box for Harmony Wrench)
            if (isBogeyBlock(path)) {
                BogeyCellData data = state.payloadAs(BogeyCellData.class).orElse(null);
                boolean xAxis = "x".equals(state.propertyOrDefault("axis", "z"));
                var shift = BogeyTuning.longitudinalDisplacement(xAxis, data == null ? 0 : data.longitudinal());
                double x = cell.x() + shift.x();
                double y = cell.y() - (data == null ? 0.0 : data.floorHeightOffset());
                double z = cell.z() + shift.z();
                out.add(new CarriagePickVolume(
                        cell,
                        PickSubPart.DEFAULT,
                        new AABB(x, y, z, x + 1.0, y + 0.75, z + 1.0),
                        true));
                return;
            }

            // 8. Carriage25G & SS7D thin outline floors, compact carports, and boarding ladder
            if ("carriage25g_floor_dc600".equals(path)) {
                addTranslatedAll(out, cell, PickSubPart.DEFAULT,
                        PackShapeCatalog.builtin(BuiltinShape.FLOOR_25G_OUTLINE, facing), true);
                return;
            }
            if ("ss7d_floor".equals(path)) {
                addTranslatedAll(out, cell, PickSubPart.DEFAULT,
                        PackShapeCatalog.builtin(BuiltinShape.SS7D_FLOOR_OUTLINE, facing), true);
                return;
            }
            if ("carriage25g_carport_mid".equals(path) || "carriage25g_carport_side".equals(path)) {
                appendCarriage25gCarportVolumes(out, cell, path, facing, open);
                return;
            }
            if ("carriage25g_foldingdoor_ladder".equals(path)) {
                List<AABB> boxes = open
                        ? PackShapeCatalog.carriage25LadderShape(isRightHinge(state) ? 2 : 1, facing)
                        : List.of(UNIT_CUBE);
                addTranslatedAll(out, cell, PickSubPart.DEFAULT, boxes, true);
                return;
            }

            // 8b. FreePaint Omni (always pickable even when noCollision == true)
            if ("free_paint_omni".equals(path)) {
                FreePaintOmniCellData data = state.payloadAs(FreePaintOmniCellData.class)
                        .orElse(FreePaintOmniCellData.DEFAULT);
                addTranslated(out, cell, PickSubPart.DEFAULT,
                        CarriageCollisionShapeCatalog.computeFreePaintOmniBox(facing, data), true);
                return;
            }

            // 8c. Model Workbench ("随心导"): unified door collisionBoxes move WITH the door (DOOR_LEAF),
            //     unified coupler collision+interact boxes expose COUPLER_HEAD, and sub-group boxes walk recursively.
            if ("model_workbench_collider".equals(path)) {
                var colOpt = state.payloadAs(willow.train.hexie.base.space.payload.WorkbenchColliderCellData.class);
                if (colOpt.isPresent() && colOpt.get().hasAnchor()) {
                    Cell off = colOpt.get().anchorOffset().get();
                    Cell anchorCell = new Cell(cell.x() + off.x(), cell.y() + off.y(), cell.z() + off.z());
                    BlockStateData anchorState = cells.get(anchorCell);
                    if (anchorState != null && anchorState.blockId().isHexie()
                            && "model_workbench".equals(anchorState.blockId().path())
                            && anchorState.payloadAs(willow.train.hexie.base.space.payload.ModelWorkbenchCellData.class).isPresent()) {
                        // Anchor model_workbench already emits full unclipped COUPLER_HEAD / DOOR_LEAF / DEFAULT volumes;
                        // skip duplicate proxy DEFAULT boxes so they never shadow coupler/door picking.
                        return;
                    }
                }
            }
            if ("model_workbench".equals(path)) {
                var wbOpt = state.payloadAs(willow.train.hexie.base.space.payload.ModelWorkbenchCellData.class);
                if (wbOpt.isPresent()) {
                    var wb = wbOpt.get();
                    boolean hasDoors = wb.hasDoorRoots();
                    boolean hasCouplers = wb.hasCouplerRoots();
                    if (hasDoors || hasCouplers) {
                        if (hasDoors) {
                            Float liveProgress = doorProgressByCell != null ? doorProgressByCell.get(cell) : null;
                            float doorProgress = liveProgress != null
                                    ? liveProgress
                                    : (state.booleanProperty("open", wb.doorOpen()) ? 1.0f : 0.0f);
                            List<willow.train.hexie.base.space.payload.ModelWorkbenchCellData.CollisionBox> dbs =
                                    wb.doorCollisionBoxes(doorProgress);
                            if (!dbs.isEmpty()) {
                                for (var cb : dbs) {
                                    addTranslated(out, cell, PickSubPart.DOOR_LEAF, cb.toAabb(), true);
                                }
                            } else {
                                addTranslated(out, cell, PickSubPart.DOOR_LEAF,
                                        new AABB(3.0 / 16.0, 3.0 / 16.0, 3.0 / 16.0, 13.0 / 16.0, 13.0 / 16.0, 13.0 / 16.0), true);
                            }
                        }
                        for (var r : wb.roots()) {
                            if (!r.visible()) continue;
                            if (r.nodeType() == willow.train.hexie.base.space.payload.ModelWorkbenchCellData.NodeType.COUPLER) {
                                List<willow.train.hexie.base.space.payload.ModelWorkbenchCellData.CollisionBox> cbs = new ArrayList<>();
                                r.collectEnabledCollisionBoxes(cbs, 0);
                                if (!cbs.isEmpty()) {
                                    for (var cb : cbs) {
                                        addTranslated(out, cell, PickSubPart.COUPLER_HEAD, cb.toAabb(), true);
                                    }
                                } else if (!liveCoupler) {
                                    // Keep authored interaction boxes. Only synthesize the arm range before the mesh is ready.
                                    var cs = r.couplerSpec() != null
                                            ? r.couplerSpec()
                                            : willow.train.hexie.base.space.payload.ModelWorkbenchCellData.CouplerSpec.DEFAULT;
                                    double px = cs.pivotX() + 0.5, py = cs.pivotY(), pz = cs.pivotZ() + 0.5;
                                    double cx = cs.contactX() + 0.5, cy = cs.contactY(), cz = cs.contactZ() + 0.5;
                                    double minX = Math.min(px, cx) - 0.25, maxX = Math.max(px, cx) + 0.25;
                                    double minY = Math.min(py, cy) - 0.25, maxY = Math.max(py, cy) + 0.25;
                                    double minZ = Math.min(pz, cz) - 0.25, maxZ = Math.max(pz, cz) + 0.25;
                                    addTranslated(out, cell, PickSubPart.COUPLER_HEAD,
                                            new AABB(minX, minY, minZ, maxX, maxY, maxZ), true);
                                }
                            } else if (r.nodeType() == willow.train.hexie.base.space.payload.ModelWorkbenchCellData.NodeType.STATIC) {
                                List<willow.train.hexie.base.space.payload.ModelWorkbenchCellData.CollisionBox> sbs = new ArrayList<>();
                                r.collectEnabledCollisionBoxes(sbs, 0);
                                for (var cb : sbs) {
                                    addTranslated(out, cell, PickSubPart.DEFAULT, cb.toAabb(), true);
                                }
                            }
                        }
                        return;
                    }
                }
            }
        }

        // 9. All other blocks (carbody panels/windows/carports/skirts/floors/slabs, FreePaint,
        //    FreePlace, signage, facilities, and vanilla blocks) resolved from pure-Java shape catalogs
        List<ConvexShape> resolved = CarriageCollisionBaker.resolveCellShapes(cell, state, cells, false);
        if (hexie && needsThinCarbodyFallback(path, resolved, cell)) {
            appendThinCarbodyFallback(out, cell, path, facing);
            return;
        }
        for (ConvexShape shape : resolved) {
            if (shape != null) {
                out.add(new CarriagePickVolume(cell, PickSubPart.DEFAULT, shape.localBounds(), true));
            }
        }
    }

    // =========================================================================
    // Door Volume Builders (Authored EmuDoorKinematics & PackShapeCatalog Bounds)
    // =========================================================================

    private static void appendCrh2DoorVolumes(
            List<CarriagePickVolume> out,
            Map<Cell, BlockStateData> cells,
            Cell cell,
            BlockStateData state,
            String path,
            Crh2DoorType type,
            Face facing) {
        boolean mirrored = isRightHinge(state);
        boolean upper = isUpperHalf(state);
        boolean reverse = state.payloadAs(DoorCellData.class)
                .map(DoorCellData::reverseSlide)
                .orElseGet(() -> state.booleanProperty("reverse", false));
        boolean doorOpen = isStackedDoorOpen(cells, cell, state, upper);
        boolean hasUpperCell = !upper && isSameHexieBlock(cells.get(new Cell(cell.x(), cell.y() + 1, cell.z())), path);

        List<AABB> boxes = (upper || hasUpperCell)
                ? EmuDoorKinematics.crh2DoorBoxes(type, facing, mirrored, upper, doorOpen, reverse, false)
                : EmuDoorKinematics.crh2InteractionBoxes(type, facing, mirrored, doorOpen, reverse);
        addTranslatedAll(out, cell, PickSubPart.DOOR_LEAF, boxes, true);

        // Keep opposite jamb edge clickable when passenger sliding door is open so players can close from either side
        if (type == Crh2DoorType.PASSENGER && doorOpen) {
            double topY = (upper || hasUpperCell) ? 1.0 : 2.0;
            AABB edgeNorth = new AABB(0.0, 0.0, 13.3 / 16.0, 0.10, topY, 14.7 / 16.0);
            if (mirrored) {
                edgeNorth = PackShapeCatalog.reflectX(edgeNorth);
            }
            addRotated(out, cell, PickSubPart.DOOR_LEAF, edgeNorth, facing, true);
        }
    }

    private static void appendCrh1DoorVolumes(
            List<CarriagePickVolume> out,
            Map<Cell, BlockStateData> cells,
            Cell cell,
            BlockStateData state,
            Face facing) {
        boolean mirrored = isRightHinge(state);
        boolean upper = isUpperHalf(state);
        boolean doorOpen = isStackedDoorOpen(cells, cell, state, upper);
        boolean hasUpperCell = !upper
                && isSameHexieBlock(cells.get(new Cell(cell.x(), cell.y() + 1, cell.z())), "crh1a_psg_door");
        Face rightDir = EmuDoorKinematics.clockwise(facing);
        boolean hasRightMember = isSameHexieBlock(
                cells.get(new Cell(cell.x() + rightDir.dx(), cell.y(), cell.z() + rightDir.dz())),
                "crh1a_psg_door_member");

        List<AABB> fullBoxes = hasRightMember
                ? EmuDoorKinematics.crh1ColumnBoxes(0, facing, mirrored, doorOpen ? 1.0f : 0.0f, false)
                : EmuDoorKinematics.crh1InteractionBoxes(facing, mirrored, doorOpen);
        List<AABB> boxes = (upper || hasUpperCell)
                ? EmuDoorKinematics.sliceCrh1Half(fullBoxes, upper)
                : fullBoxes;
        addTranslatedAll(out, cell, PickSubPart.DOOR_LEAF, boxes, true);
    }

    private static void appendCrh1DoorMemberVolumes(
            List<CarriagePickVolume> out,
            Map<Cell, BlockStateData> cells,
            Cell cell,
            BlockStateData state,
            Face facing) {
        Cell ownerCell = resolveMemberOwnerCell(cell, state);
        BlockStateData ownerState = ownerCell != null ? cells.get(ownerCell) : null;
        if (ownerState != null && isSameHexieBlock(ownerState, "crh1a_psg_door")) {
            boolean upper = cell.y() > ownerCell.y();
            Cell sourceCell = upper ? new Cell(ownerCell.x(), ownerCell.y() + 1, ownerCell.z()) : ownerCell;
            BlockStateData sourceState = cells.getOrDefault(sourceCell, ownerState);
            Face ownerFacing = horizontalFacing(ownerState);
            Face effFacing = sourceState.properties().containsKey("facing") ? horizontalFacing(sourceState) : ownerFacing;
            boolean mirrored = isRightHinge(sourceState.properties().containsKey("hinge") ? sourceState : ownerState);
            boolean ownerOpen = isStackedDoorOpen(cells, sourceCell, sourceState, upper);
            List<AABB> boxes = EmuDoorKinematics.crh1MemberOutlineBoxes(effFacing, mirrored, upper, ownerOpen);
            addTranslatedAll(out, cell, PickSubPart.DOOR_LEAF, boxes, true);
            return;
        }
        appendGenericDoorVolumes(out, cell, state, facing, isDoorMemberOwnerOpen(cells, cell, state));
    }

    private static void appendSs7dDoorVolumes(
            List<CarriagePickVolume> out,
            Map<Cell, BlockStateData> cells,
            Cell cell,
            BlockStateData state,
            Face facing) {
        boolean mirrored = isRightHinge(state);
        boolean upper = isUpperHalf(state);
        boolean doorOpen = isStackedDoorOpen(cells, cell, state, upper);
        boolean hasUpperCell = !upper
                && isSameHexieBlock(cells.get(new Cell(cell.x(), cell.y() + 1, cell.z())), "ss7d_door");

        addTranslatedAll(out, cell, PickSubPart.DOOR_LEAF,
                PackShapeCatalog.ss7dDoorShape(mirrored, doorOpen, upper, facing), true);
        if (!upper && !hasUpperCell) {
            Cell upperCell = new Cell(cell.x(), cell.y() + 1, cell.z());
            for (AABB b : PackShapeCatalog.ss7dDoorShape(mirrored, doorOpen, true, facing)) {
                if (b == null) continue;
                out.add(new CarriagePickVolume(
                        cell,
                        PickSubPart.DOOR_LEAF,
                        new AABB(upperCell.x() + b.minX(), upperCell.y() + b.minY(), upperCell.z() + b.minZ(),
                                upperCell.x() + b.maxX(), upperCell.y() + b.maxY(), upperCell.z() + b.maxZ()),
                        true));
            }
        }
    }

    private static void appendFoldingDoorVolumes(
            List<CarriagePickVolume> out,
            Cell cell,
            BlockStateData state,
            Face facing,
            boolean open) {
        if (!open) {
            addTranslatedAll(out, cell, PickSubPart.DOOR_LEAF,
                    PackShapeCatalog.builtin(BuiltinShape.CARRIAGE25G_FOLDING_DOOR_PLATE, facing), true);
            return;
        }
        String hinge = state.properties().get("hinge");
        if ("right".equalsIgnoreCase(hinge)) {
            addRotated(out, cell, PickSubPart.DOOR_LEAF, FOLDING_DOOR_OPEN_RIGHT_NORTH, facing, true);
        } else if ("left".equalsIgnoreCase(hinge)) {
            addRotated(out, cell, PickSubPart.DOOR_LEAF, FOLDING_DOOR_OPEN_LEFT_NORTH, facing, true);
        } else {
            addRotated(out, cell, PickSubPart.DOOR_LEAF, FOLDING_DOOR_OPEN_FRAME_LEFT_NORTH, facing, true);
            addRotated(out, cell, PickSubPart.DOOR_LEAF, FOLDING_DOOR_OPEN_FRAME_RIGHT_NORTH, facing, true);
        }
    }

    private static void appendGenericDoorVolumes(
            List<CarriagePickVolume> out,
            Cell cell,
            BlockStateData state,
            Face facing,
            boolean open) {
        if (!open) {
            addRotated(out, cell, PickSubPart.DOOR_LEAF, DOOR_CLOSED_LEAF_NORTH, facing, true);
            return;
        }
        String hinge = state.properties().get("hinge");
        if ("right".equalsIgnoreCase(hinge)) {
            addRotated(out, cell, PickSubPart.DOOR_LEAF, DOOR_OPEN_RIGHT_EDGE_NORTH, facing, true);
        } else if ("left".equalsIgnoreCase(hinge)) {
            addRotated(out, cell, PickSubPart.DOOR_LEAF, DOOR_OPEN_LEFT_EDGE_NORTH, facing, true);
        } else {
            addRotated(out, cell, PickSubPart.DOOR_LEAF, DOOR_OPEN_FRAME_LEFT_NORTH, facing, true);
            addRotated(out, cell, PickSubPart.DOOR_LEAF, DOOR_OPEN_FRAME_RIGHT_NORTH, facing, true);
        }
    }

    // =========================================================================
    // Compact Carport & Thin Carbody Fallback Helpers
    // =========================================================================

    private static void appendCarriage25gCarportVolumes(
            List<CarriagePickVolume> out,
            Cell cell,
            String path,
            Face facing,
            boolean open) {
        String variant = open ? "skeleton" : "full";
        List<AABB> boxes = PackShapeCatalog.carriage25Boxes(path, variant, facing);
        boolean isSide = "carriage25g_carport_side".equals(path);
        if (boxes.isEmpty() || (boxes.size() == 1 && isUnitCube(boxes.get(0)))) {
            if (isSide) {
                for (AABB b : THIN_25G_CARPORT_SIDE_FALLBACK_NORTH) {
                    addRotated(out, cell, PickSubPart.DEFAULT, b, facing, true);
                }
            } else {
                addTranslated(out, cell, PickSubPart.DEFAULT, THIN_25G_CARPORT_MID_FALLBACK, true);
            }
            return;
        }
        if (!isSide) {
            AABB merged = unionAll(boxes);
            if (merged != null) {
                addTranslated(out, cell, PickSubPart.DEFAULT, merged, true);
            }
            return;
        }
        // Compact 50+ side-carport roof slices into 2 tight volumes (lower eave + upper crown),
        // keeping the interior ceiling below y=0.45 completely unobstructed.
        AABB lowerEave = null;
        AABB upperCrown = null;
        for (AABB b : boxes) {
            if (b == null) continue;
            if (b.minY() < 0.45) {
                lowerEave = lowerEave == null ? b : union(lowerEave, b);
            } else {
                upperCrown = upperCrown == null ? b : union(upperCrown, b);
            }
        }
        if (lowerEave != null) {
            addTranslated(out, cell, PickSubPart.DEFAULT, lowerEave, true);
        }
        if (upperCrown != null) {
            addTranslated(out, cell, PickSubPart.DEFAULT, upperCrown, true);
        }
    }

    private static boolean needsThinCarbodyFallback(String path, List<ConvexShape> resolved, Cell cell) {
        if ("free_paint_panel".equals(path) || "free_paint_roof".equals(path) || "free_paint_omni".equals(path)) {
            return false;
        }
        boolean isModular = PART16_MODULAR_PATHS.contains(path)
                || "crh2a_floor".equals(path)
                || "crh1a_floor".equals(path);
        if (resolved.isEmpty()) {
            return isModular;
        }
        if (resolved.size() != 1 || !isUnitCubeAt(resolved.get(0).localBounds(), cell)) {
            return false;
        }
        return isModular || isThinCarbodyPath(path);
    }

    private static boolean isThinCarbodyPath(String path) {
        if (path.contains("head") || path.contains("endface") || path.contains("end_face")
                || path.contains("front") || path.contains("signage") || path.contains("display")) {
            return false;
        }
        return path.contains("panel")
                || path.contains("window")
                || path.contains("skirt")
                || path.contains("carport")
                || path.contains("roof")
                || path.contains("floor")
                || path.contains("slab");
    }

    private static void appendThinCarbodyFallback(
            List<CarriagePickVolume> out,
            Cell cell,
            String path,
            Face facing) {
        if (path.contains("carport") || path.contains("roof")) {
            if (path.contains("side")) {
                for (AABB b : THIN_EMU_CARPORT_SIDE_FALLBACK_NORTH) {
                    addRotated(out, cell, PickSubPart.DEFAULT, b, facing, true);
                }
            } else {
                addTranslated(out, cell, PickSubPart.DEFAULT, THIN_EMU_CARPORT_MID_FALLBACK, true);
            }
            return;
        }
        if (path.contains("floor") || path.contains("slab")) {
            addTranslated(out, cell, PickSubPart.DEFAULT, THIN_FLOOR_FALLBACK, true);
            return;
        }
        addRotated(out, cell, PickSubPart.DEFAULT, THIN_PANEL_FALLBACK_NORTH, facing, true);
    }

    // =========================================================================
    // Property & Geometry Utilities
    // =========================================================================

    private static boolean isDoorWithOpenProperty(String path, BlockStateData state) {
        return path.contains("door")
                && !path.endsWith("_ladder")
                && state.properties().containsKey("open");
    }

    private static boolean isStackedDoorOpen(
            Map<Cell, BlockStateData> cells,
            Cell cell,
            BlockStateData state,
            boolean upper) {
        if (state.properties().containsKey("open")) {
            return state.booleanProperty("open", false);
        }
        if (upper) {
            BlockStateData lower = cells.get(new Cell(cell.x(), cell.y() - 1, cell.z()));
            if (lower != null && !lower.isAir()) {
                return lower.booleanProperty("open", false);
            }
        }
        return false;
    }

    private static boolean isDoorMemberOwnerOpen(Map<Cell, BlockStateData> cells, Cell cell, BlockStateData state) {
        if (state.properties().containsKey("open")) {
            return state.booleanProperty("open", false);
        }
        Cell ownerCell = resolveMemberOwnerCell(cell, state);
        if (ownerCell != null) {
            BlockStateData ownerState = cells.get(ownerCell);
            if (ownerState != null && !ownerState.isAir()) {
                return ownerState.booleanProperty("open", false);
            }
        }
        return false;
    }

    private static Cell resolveMemberOwnerCell(Cell cell, BlockStateData state) {
        if (!state.properties().containsKey("owner_x")
                || !state.properties().containsKey("owner_y")
                || !state.properties().containsKey("owner_z")) {
            return null;
        }
        int dx = state.intProperty("owner_x", BlockStateData.OWNER_OFFSET_BIAS) - BlockStateData.OWNER_OFFSET_BIAS;
        int dy = state.intProperty("owner_y", BlockStateData.OWNER_OFFSET_BIAS) - BlockStateData.OWNER_OFFSET_BIAS;
        int dz = state.intProperty("owner_z", BlockStateData.OWNER_OFFSET_BIAS) - BlockStateData.OWNER_OFFSET_BIAS;
        if (dx == 0 && dy == 0 && dz == 0) {
            return null;
        }
        return new Cell(cell.x() + dx, cell.y() + dy, cell.z() + dz);
    }

    private static boolean isSameHexieBlock(BlockStateData state, String path) {
        return state != null && !state.isAir()
                && state.blockId().isHexie()
                && path.equals(state.blockId().path());
    }

    private static boolean isSeatBlock(String path) {
        return "seat_yz".equals(path)
                || "seat_rz".equals(path)
                || "yz_seat22".equals(path)
                || "crh2a_driver_seat".equals(path)
                || "crh2a_cab_seat".equals(path);
    }

    private static boolean isBogeyBlock(String path) {
        return BOGEY_BLOCK_PATHS.contains(path) || path.endsWith("_bogey");
    }

    private static boolean isRightHinge(BlockStateData state) {
        return "right".equalsIgnoreCase(state.propertyOrDefault("hinge", "left"));
    }

    private static boolean isUpperHalf(BlockStateData state) {
        return "upper".equalsIgnoreCase(state.propertyOrDefault("half", "lower"));
    }

    private static boolean hasAdapter(BlockStateData state) {
        return state.payloadAs(CouplerCellData.class)
                .flatMap(CouplerCellData::adapter)
                .isPresent();
    }

    private static Face horizontalFacing(BlockStateData state) {
        Face parsed = BlockStateData.parseHorizontalFace(state.properties().get("facing"));
        return parsed != null ? parsed : Face.NORTH;
    }

    private static boolean isUnitCube(AABB b) {
        return b != null
                && Math.abs(b.minX()) <= EPS
                && Math.abs(b.minY()) <= EPS
                && Math.abs(b.minZ()) <= EPS
                && Math.abs(b.maxX() - 1.0) <= EPS
                && Math.abs(b.maxY() - 1.0) <= EPS
                && Math.abs(b.maxZ() - 1.0) <= EPS;
    }

    private static boolean isUnitCubeAt(AABB b, Cell cell) {
        return b != null
                && Math.abs(b.minX() - cell.x()) <= EPS
                && Math.abs(b.minY() - cell.y()) <= EPS
                && Math.abs(b.minZ() - cell.z()) <= EPS
                && Math.abs(b.maxX() - (cell.x() + 1.0)) <= EPS
                && Math.abs(b.maxY() - (cell.y() + 1.0)) <= EPS
                && Math.abs(b.maxZ() - (cell.z() + 1.0)) <= EPS;
    }

    private static AABB unionAll(List<AABB> boxes) {
        AABB acc = null;
        for (AABB b : boxes) {
            if (b != null) {
                acc = acc == null ? b : union(acc, b);
            }
        }
        return acc;
    }

    private static AABB union(AABB a, AABB b) {
        return new AABB(
                Math.min(a.minX(), b.minX()),
                Math.min(a.minY(), b.minY()),
                Math.min(a.minZ(), b.minZ()),
                Math.max(a.maxX(), b.maxX()),
                Math.max(a.maxY(), b.maxY()),
                Math.max(a.maxZ(), b.maxZ()));
    }

    private static void addTranslated(
            List<CarriagePickVolume> out,
            Cell cell,
            PickSubPart subPart,
            AABB localBox,
            boolean occludesBehind) {
        if (localBox == null) return;
        out.add(new CarriagePickVolume(
                cell,
                subPart,
                new AABB(
                        cell.x() + localBox.minX(), cell.y() + localBox.minY(), cell.z() + localBox.minZ(),
                        cell.x() + localBox.maxX(), cell.y() + localBox.maxY(), cell.z() + localBox.maxZ()),
                occludesBehind));
    }

    private static void addTranslatedAll(
            List<CarriagePickVolume> out,
            Cell cell,
            PickSubPart subPart,
            List<AABB> localBoxes,
            boolean occludesBehind) {
        if (localBoxes == null || localBoxes.isEmpty()) return;
        for (AABB b : localBoxes) {
            addTranslated(out, cell, subPart, b, occludesBehind);
        }
    }

    private static void addRotated(
            List<CarriagePickVolume> out,
            Cell cell,
            PickSubPart subPart,
            AABB northLocalBox,
            Face facing,
            boolean occludesBehind) {
        AABB rotated = BlockRotation.rotate(northLocalBox, facing);
        addTranslated(out, cell, subPart, rotated, occludesBehind);
    }
}
