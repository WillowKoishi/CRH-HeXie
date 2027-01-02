package willow.train.hexie.consist;

import static willow.train.hexie.consist.CarriagePartGeometry.isRightHinge;
import static willow.train.hexie.consist.CarriagePartGeometry.isUpperHalf;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
import willow.train.hexie.base.collision.ConvexShape;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.picking.CarriagePickVolume;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.DoorCellData;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.SuitcaseCellData;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.LuggageRack;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.CollisionBox;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.CouplerSpec;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.NodeType;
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
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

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

    private static final AABB WORKBENCH_FALLBACK =
            new AABB(3.0 / 16.0, 3.0 / 16.0, 3.0 / 16.0, 13.0 / 16.0, 13.0 / 16.0, 13.0 / 16.0);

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
            Float progress = doorProgressByCell != null && "model_workbench".equals(state.blockId().path())
                    ? doorProgressByCell.get(cell) : null;
            appendCellVolumes(cells, cell, state, progress, false, out);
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
        appendCellVolumes(cells, cell, state, doorProgress, liveCoupler, result);
        return result;
    }

    private static void appendCellVolumes(
            Map<Cell, BlockStateData> cells,
            Cell cell,
            BlockStateData state,
            Float doorProgress,
            boolean liveCoupler,
            List<CarriagePickVolume> out) {
        Face facing = horizontalFacing(state);
        if (state.blockId().isHexie()
                && appendSpecialVolumes(out, cells, cell, state, facing, doorProgress, liveCoupler)) {
            return;
        }
        String path = state.blockId().path();
        List<ConvexShape> resolved = CarriageCollisionBaker.resolveCellShapes(cell, state, cells, false);
        if (state.blockId().isHexie() && needsThinCarbodyFallback(path, resolved, cell)) {
            appendThinCarbodyFallback(out, cell, path, facing);
            return;
        }
        for (ConvexShape shape : resolved) {
            if (shape != null) {
                out.add(new CarriagePickVolume(cell, PickSubPart.DEFAULT, shape.localBounds(), true));
            }
        }
    }

    /** True for an explicitly handled target, including intentionally empty proxy cells. */
    private static boolean appendSpecialVolumes(List<CarriagePickVolume> out, Map<Cell, BlockStateData> cells,
                                                 Cell cell, BlockStateData state, Face facing,
                                                 Float doorProgress, boolean liveCoupler) {
        switch (state.blockId().path()) {
            case "articulated_seat" -> addTranslatedAll(out, cell, PickSubPart.COUPLER_HEAD,
                    CarriageCollisionShapeCatalog.ARTICULATED_SEAT.get(facing), true);
            case "general_janney_coupler", "universal_coupler" ->
                    appendCoupler(out, cell, state, facing, STANDALONE_COUPLER_HEAD_NORTH, STANDALONE_COUPLER_ADAPTER_NORTH);
            case "scharfenberg_coupler" ->
                    appendCoupler(out, cell, state, facing, SCHARFENBERG_COUPLER_HEAD_NORTH, SCHARFENBERG_COUPLER_ADAPTER_NORTH);
            case "crh2a_auto_coupler" -> appendCrh2Coupler(out, cell, state, facing);
            case "carriage25g_endface_dc600" -> appendCarriage25End(out, cell, state, facing, liveCoupler);
            case "crh2a_endface", "crh1a_endface" -> appendEmuEnd(out, cell, state, facing, liveCoupler);
            case "crh1a_head" -> appendCrh1Head(out, cell, state, facing);
            case "ss7d_head" -> {
                addRotated(out, cell, PickSubPart.COUPLER_HEAD, SS7D_HEAD_COUPLER_NORTH, facing, true);
                addRotated(out, cell, PickSubPart.DEFAULT, SS7D_HEAD_BODY_UPPER_NORTH, facing, true);
                addRotated(out, cell, PickSubPart.DEFAULT, SS7D_HEAD_BODY_BASE_NORTH, facing, true);
            }
            case "crh1a_head_floor", "ss7d_head_floor" ->
                    addTranslated(out, cell, PickSubPart.DEFAULT, HEAD_FILLER_FLOOR_PLATE, true);
            case "crh2a_head_floor" -> appendCrh2Floor(out, cell, state, facing);
            case "model_workbench_collider" -> {
                return CarriagePartGeometry.hasWorkbenchAnchor(cells, cell, state);
            }
            case "model_workbench" -> {
                ModelWorkbenchCellData bench = state.payloadAs(ModelWorkbenchCellData.class).orElse(null);
                if (bench == null || (!bench.hasDoorRoots() && !bench.hasCouplerRoots())) return false;
                appendWorkbench(out, cell, state, bench, doorProgress, liveCoupler);
            }
            default -> {
                return appendDoor(out, cells, cell, state, facing) || appendEquipment(out, cell, state, facing);
            }
        }
        return true;
    }

    private static void appendCoupler(List<CarriagePickVolume> out, Cell cell, BlockStateData state,
                                      Face facing, AABB head, AABB adapter) {
        addRotated(out, cell, PickSubPart.COUPLER_HEAD, head, facing, true);
        if (hasAdapter(state)) addRotated(out, cell, PickSubPart.COUPLER_ADAPTER, adapter, facing, true);
    }

    private static void appendCrh2Coupler(List<CarriagePickVolume> out, Cell cell, BlockStateData state, Face facing) {
        if (!state.booleanProperty("open", false)) {
            addRotated(out, cell, PickSubPart.COUPLER_COVER, CRH2A_COVER_CLOSED_NORTH, facing, true);
        } else {
            addRotated(out, cell, PickSubPart.COUPLER_COVER, CRH2A_COVER_OPEN_LEFT_NORTH, facing, true);
            addRotated(out, cell, PickSubPart.COUPLER_COVER, CRH2A_COVER_OPEN_RIGHT_NORTH, facing, true);
        }
        appendCoupler(out, cell, state, facing, CRH2A_AUTO_HEAD_NORTH, CRH2A_AUTO_ADAPTER_NORTH);
    }

    private static void appendCarriage25End(List<CarriagePickVolume> out, Cell cell, BlockStateData state,
                                            Face facing, boolean liveCoupler) {
        if (!liveCoupler) {
            appendCoupler(out, cell, state, facing, ENDFACE_25G_COUPLER_HEAD_NORTH, ENDFACE_25G_COUPLER_ADAPTER_NORTH);
        }
        addRotated(out, cell, PickSubPart.ENDFACE_DOOR,
                state.booleanProperty("open", false) ? ENDFACE_25G_DOOR_OPEN_NORTH : PackHeadGeometryCatalog.CARRIAGE25G_DOOR_LEAF_NORTH,
                facing, true);
        addRotated(out, cell, PickSubPart.DEFAULT, PackHeadGeometryCatalog.CARRIAGE25G_WALL_LEFT_NORTH, facing, true);
        addRotated(out, cell, PickSubPart.DEFAULT, PackHeadGeometryCatalog.CARRIAGE25G_WALL_RIGHT_NORTH, facing, true);
        addRotated(out, cell, PickSubPart.DEFAULT, ENDFACE_25G_TOP_HEADER_NORTH, facing, true);
        addRotated(out, cell, PickSubPart.COUPLER_FLOOR, PackHeadGeometryCatalog.CARRIAGE25G_FLOOR_BOX_NORTH, facing, true);
    }

    private static void appendEmuEnd(List<CarriagePickVolume> out, Cell cell, BlockStateData state,
                                     Face facing, boolean liveCoupler) {
        // Both EMU end faces expose the entire central installation block as the coupler floor.
        addTranslated(out, cell, PickSubPart.COUPLER_FLOOR, UNIT_CUBE, true);
        if (!liveCoupler) {
            appendCoupler(out, cell, state, facing, EMU_ENDFACE_COUPLER_HEAD_NORTH, EMU_ENDFACE_COUPLER_ADAPTER_NORTH);
        }
        addRotated(out, cell, PickSubPart.DEFAULT, EMU_ENDFACE_FLANK_LEFT_NORTH, facing, true);
        addRotated(out, cell, PickSubPart.DEFAULT, EMU_ENDFACE_FLANK_RIGHT_NORTH, facing, true);
        addRotated(out, cell, PickSubPart.DEFAULT, EMU_ENDFACE_TOP_FRAME_NORTH, facing, true);
        addRotated(out, cell, PickSubPart.DEFAULT, EMU_ENDFACE_BOTTOM_SILL_NORTH, facing, true);
    }

    private static void appendCrh1Head(List<CarriagePickVolume> out, Cell cell, BlockStateData state, Face facing) {
        if (!state.booleanProperty("open", false)) {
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
    }

    private static void appendCrh2Floor(List<CarriagePickVolume> out, Cell cell, BlockStateData state, Face facing) {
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
    }

    private static boolean appendDoor(List<CarriagePickVolume> out, Map<Cell, BlockStateData> cells,
                                      Cell cell, BlockStateData state, Face facing) {
        String path = state.blockId().path();
        switch (path) {
            case "crh2a_passenger_door" -> appendCrh2DoorVolumes(out, cells, cell, state, Crh2DoorType.PASSENGER, facing);
            case "crh2a_passenger_door_wide" ->
                    appendCrh2DoorVolumes(out, cells, cell, state, Crh2DoorType.WIDE_PASSENGER, facing);
            case "crh2a_cab_door" -> appendCrh2DoorVolumes(out, cells, cell, state, Crh2DoorType.CAB, facing);
            case "crh1a_psg_door" -> appendCrh1DoorVolumes(out, cells, cell, state, facing);
            case "crh1a_psg_door_member" -> appendCrh1DoorMemberVolumes(out, cells, cell, state, facing);
            case "ss7d_door" -> appendSs7dDoorVolumes(out, cells, cell, state, facing);
            default -> {
                List<AABB> boxes;
                if (PackShapeCatalog.hasSpecialDoorOutline(path)) {
                    boolean open = state.booleanProperty("open", false);
                    String hinge = state.properties().get("hinge");
                    if (open && path.equals("carriage25g_folding_door") && !"left".equalsIgnoreCase(hinge)
                            && !"right".equalsIgnoreCase(hinge)) {
                        // A legacy single-cell folding door without hinge metadata exposes both jambs.
                        addRotated(out, cell, PickSubPart.DOOR_LEAF, FOLDING_DOOR_OPEN_FRAME_LEFT_NORTH, facing, true);
                        addRotated(out, cell, PickSubPart.DOOR_LEAF, FOLDING_DOOR_OPEN_FRAME_RIGHT_NORTH, facing, true);
                        return true;
                    }
                    boxes = PackShapeCatalog.specialDoorOutline(path, "right".equalsIgnoreCase(hinge), open, facing);
                } else if (CarriagePartGeometry.isCustomSlideDoor(path)) {
                    boxes = CarriagePartGeometry.customSlideDoorBoxes(state, facing);
                } else if (isDoorWithOpenProperty(path, state)) {
                    boxes = CarriageCollisionShapeCatalog.vanillaDoorBoxes(state);
                } else {
                    return false;
                }
                addTranslatedAll(out, cell, PickSubPart.DOOR_LEAF, boxes, true);
            }
        }
        return true;
    }

    private static boolean appendEquipment(List<CarriagePickVolume> out, Cell cell, BlockStateData state, Face facing) {
        String path = state.blockId().path();
        if (willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.isConsoleBlockPath(path)) {
            AABB consoleBox = switch (path) {
                case "crh1a_driving_console" -> CONSOLE_CRH1A_NORTH;
                case "crh2a_driving_console", "crh2a_nonstandard_driving_console" -> CONSOLE_CRH2A_NORTH;
                default -> CONSOLE_DEFAULT_NORTH;
            };
            addRotated(out, cell, PickSubPart.CONSOLE, consoleBox, facing, true);
        } else if (isSeatBlock(path)) {
            // Leave the upper half available to windows and signage.
            addRotated(out, cell, PickSubPart.SEAT, SEAT_LOWER_NORTH, facing, true);
        } else if (isBogeyBlock(path)) {
            appendBogey(out, cell, state);
        } else {
            switch (path) {
                case "carriage25g_floor_dc600" -> addTranslatedAll(out, cell, PickSubPart.DEFAULT,
                        PackShapeCatalog.builtin(BuiltinShape.FLOOR_25G_OUTLINE, facing), true);
                case "ss7d_floor" -> addTranslatedAll(out, cell, PickSubPart.DEFAULT,
                        PackShapeCatalog.builtin(BuiltinShape.SS7D_FLOOR_OUTLINE, facing), true);
                case "carriage25g_carport_mid", "carriage25g_carport_side" ->
                        appendCarriage25gCarportVolumes(out, cell, path, facing, state.booleanProperty("open", false));
                case "carriage25g_foldingdoor_ladder" -> {
                    List<AABB> boxes = state.booleanProperty("open", false)
                            ? PackShapeCatalog.carriage25LadderShape(isRightHinge(state) ? 2 : 1, facing)
                            : List.of(UNIT_CUBE);
                    addTranslatedAll(out, cell, PickSubPart.DEFAULT, boxes, true);
                }
                case "free_place_luggage_rack" -> {
                    var data = state.payloadAs(FreePlaceCellData.class).orElse(FreePlaceCellData.DEFAULT);
                    var pose = FreePlaceConfig.fromCellData(state.blockId(), data);
                    addTranslated(out, cell, PickSubPart.DEFAULT, pose.selectionBounds(), true);
                    if (!data.leftCargo().isEmpty()) addTranslated(out, cell, PickSubPart.DEFAULT, LuggageRack.itemBounds(pose, true), true);
                    if (!data.rightCargo().isEmpty()) addTranslated(out, cell, PickSubPart.DEFAULT, LuggageRack.itemBounds(pose, false), true);
                }
                case "yz_table" -> {
                    var table = state.payloadAs(willow.train.hexie.base.space.payload.TableMealData.class);
                    table.ifPresent(data -> {
                        double r = willow.train.hexie.base.space.payload.TableMealData.RADIUS;
                        for (var cup : data.cups())
                            addTranslated(out, cell, PickSubPart.DEFAULT, new AABB(
                                    (cup.x()-r)/16, 15./16, (cup.z()-r)/16,
                                    (cup.x()+r)/16, 18./16, (cup.z()+r)/16), true);
                    });
                    return false; // Also pick the table itself.
                }
                case "suitcase" -> {
                    SuitcaseCellData data = state.payloadAs(SuitcaseCellData.class).orElse(SuitcaseCellData.DEFAULT);
                    addTranslated(out, cell, PickSubPart.DEFAULT, data.selectionBounds(), true);
                }
                case "free_paint_omni" -> {
                    // Selectable even with collision disabled.
                    FreePaintOmniCellData data = state.payloadAs(FreePaintOmniCellData.class)
                            .orElse(FreePaintOmniCellData.DEFAULT);
                    addTranslated(out, cell, PickSubPart.DEFAULT,
                            CarriageCollisionShapeCatalog.computeFreePaintOmniBox(facing, data), true);
                }
                default -> { return false; }
            }
        }
        return true;
    }

    private static void appendBogey(List<CarriagePickVolume> out, Cell cell, BlockStateData state) {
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
    }

    /** Fallback while the bolster mesh loads. Leave the gap between the springs clear. */
    public static List<CarriagePickVolume> articulatedPlate(Cell cell, BogeyAttachmentPayload plate) {
        var shift = BogeyTuning.longitudinalDisplacement(plate.xAxis(), plate.bogey().longitudinal());
        double x = cell.x() + .5 + shift.x(), z = cell.z() + .5 + shift.z();
        if (BuiltinBogeyModel.byId(plate.bogey().bogeyTypeId()) == BuiltinBogeyModel.ARTICULATED_PLATE_AIR_SPRINGS) {
            return List.of(spring(cell, x, z, plate.xAxis(), -1), spring(cell, x, z, plate.xAxis(), 1));
        }
        return List.of(new CarriagePickVolume(cell, PickSubPart.COUPLER_HEAD, plateBounds(x, cell.y(), z), true));
    }

    private static CarriagePickVolume spring(Cell cell, double x, double z, boolean xAxis, int side) {
        double offset = side * 15.15 / 16;
        double dx = (xAxis ? 5 : 5.26) / 16, dz = (xAxis ? 5.26 : 5) / 16;
        if (xAxis) z += offset;
        else x += offset;
        return new CarriagePickVolume(cell, PickSubPart.COUPLER_HEAD,
                new AABB(x - dx, cell.y() + .5, z - dz, x + dx, cell.y() + 11.0 / 16, z + dz), true);
    }

    private static AABB plateBounds(double centerX, double bottomY, double centerZ) {
        double radius = 10.0 / 16;
        return new AABB(centerX - radius, bottomY + 8.0 / 16, centerZ - radius,
                centerX + radius, bottomY + 12.0 / 16, centerZ + radius);
    }

    private static void appendWorkbench(List<CarriagePickVolume> out, Cell cell, BlockStateData state,
                                        ModelWorkbenchCellData bench, Float liveProgress, boolean liveCoupler) {
        if (bench.hasDoorRoots()) {
            float progress = liveProgress != null ? liveProgress
                    : (state.booleanProperty("open", bench.doorOpen()) ? 1.0f : 0.0f);
            List<CollisionBox> doors = bench.doorCollisionBoxes(progress);
            if (doors.isEmpty()) {
                addTranslated(out, cell, PickSubPart.DOOR_LEAF, WORKBENCH_FALLBACK, true);
            } else {
                appendWorkbenchBoxes(out, cell, PickSubPart.DOOR_LEAF, doors);
            }
        }
        List<CollisionBox> boxes = new ArrayList<>();
        for (var root : bench.roots()) {
            if (!root.visible()) continue;
            boolean coupler = root.nodeType() == NodeType.COUPLER;
            if (!coupler && root.nodeType() != NodeType.STATIC) continue;
            boxes.clear();
            root.collectEnabledCollisionBoxes(boxes, 0);
            if (coupler && boxes.isEmpty() && !liveCoupler) {
                // Use the arm range only until the live mesh is ready.
                CouplerSpec spec = root.couplerSpec() != null ? root.couplerSpec() : CouplerSpec.DEFAULT;
                addTranslated(out, cell, PickSubPart.COUPLER_HEAD, couplerArmBox(spec), true);
            } else {
                appendWorkbenchBoxes(out, cell, coupler ? PickSubPart.COUPLER_HEAD : PickSubPart.DEFAULT, boxes);
            }
        }
    }

    private static void appendWorkbenchBoxes(List<CarriagePickVolume> out, Cell cell, PickSubPart part,
                                             List<CollisionBox> boxes) {
        for (CollisionBox box : boxes) addTranslated(out, cell, part, box.toAabb(), true);
    }

    private static AABB couplerArmBox(CouplerSpec spec) {
        double px = spec.pivotX() + 0.5, py = spec.pivotY(), pz = spec.pivotZ() + 0.5;
        double cx = spec.contactX() + 0.5, cy = spec.contactY(), cz = spec.contactZ() + 0.5;
        double minX = Math.min(px, cx) - 0.25, maxX = Math.max(px, cx) + 0.25;
        double minY = Math.min(py, cy) - 0.25, maxY = Math.max(py, cy) + 0.25;
        double minZ = Math.min(pz, cz) - 0.25, maxZ = Math.max(pz, cz) + 0.25;
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    // =========================================================================
    // Door Volume Builders (Authored EmuDoorKinematics & PackShapeCatalog Bounds)
    // =========================================================================

    private static void appendCrh2DoorVolumes(
            List<CarriagePickVolume> out,
            Map<Cell, BlockStateData> cells,
            Cell cell,
            BlockStateData state,
            Crh2DoorType type,
            Face facing) {
        boolean mirrored = isRightHinge(state);
        boolean upper = isUpperHalf(state);
        boolean reverse = state.payloadAs(DoorCellData.class)
                .map(DoorCellData::reverseSlide)
                .orElseGet(() -> state.booleanProperty("reverse", false));
        boolean doorOpen = isStackedDoorOpen(cells, cell, state, upper);
        boolean hasUpperCell = !upper && isSameHexieBlock(cells.get(new Cell(cell.x(), cell.y() + 1, cell.z())), state.blockId().path());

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
        boolean isModular = CarriagePartGeometry.isModularBodyPart(path);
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
        return CarriagePartGeometry.memberOwner(cell, state);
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
        return path.endsWith("_bogey");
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
