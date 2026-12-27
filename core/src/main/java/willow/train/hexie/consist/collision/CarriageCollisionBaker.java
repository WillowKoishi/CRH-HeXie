package willow.train.hexie.consist.collision;

import static willow.train.hexie.consist.CarriagePartGeometry.isRightHinge;
import static willow.train.hexie.consist.CarriagePartGeometry.isUpperHalf;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog.DirectionalShape;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog.PlayerCollisionShell;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog.PlayerCollisionShells;
import willow.train.hexie.base.collision.CarriageCollisionVolume;
import willow.train.hexie.base.collision.ConvexShape;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.DoorCellData;
import willow.train.hexie.base.space.payload.StationDeviceCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.carbody.PartCellLayoutCatalog;
import willow.train.hexie.carbody.geometry.EmuDoorKinematics;
import willow.train.hexie.carbody.geometry.EmuDoorKinematics.Crh2DoorType;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog.HeadShellKind;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.carbody.geometry.PackShapeCatalog.BuiltinShape;
import willow.train.hexie.consist.CarriagePartGeometry;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;

/**
 * Pure-Java Z2/Z3 moving-carriage collision baker replacing legacy MC-bound {@code BakedCarriageCache}.
 *
 * <p>Consumes {@link CarriageBody} (and optional typed {@link CarriageAttachmentsMsg}) containing
 * strong-typed {@link BlockStateData} + {@code CellPayload} entries and produces an immutable,
 * greedy-merged, flat-grid-indexed {@link CarriageCollisionVolume} ready for arbitrary-angle 3D SAT
 * carriage-entity physics.
 *
 * <p>Preserves all legacy HeXie collision contracts:
 * <ul>
 *   <li>All 6 multi-block player collision shells ({@code crh2a_head}, {@code crh2a_endface},
 *       {@code crh1a_head}, {@code crh1a_endface}, {@code ss7d_head}, {@code carriage25g_endface_dc600}
 *       with {@code open}/{@code variant} AC vs non-AC roof shroud).</li>
 *   <li>{@code seat_yz} / {@code yz_seat22} dual collision ({@code PLAYER_COLLISION = 0..3/16} for
 *       player carriage physics vs {@code COLLISION = 0..6/16} for non-player entity physics).</li>
 *   <li>All 7 HeXie boarding-stair ladders ({@code ladder_25b/g/k/t/z_original*},
 *       {@code ladder_marshalled_cr200j}, {@code carriage25g_foldingdoor_ladder}) baked as walkable
 *       stair boxes and strictly excluded from {@code climbableCells}.</li>
 *   <li>Exact {@link EmuDoorKinematics} CRH1A 2-column plug-sliding doors, CRH2A sliding/cab doors,
 *       SS7D passable-when-open doors, HXD3D/DF11G cab doors, 25G folding doors, and 25B/G/K/T/Z doors.</li>
 *   <li>Exact {@link PartCellLayoutCatalog} 16-part modular panels/carports/skirts/floors and
 *       {@link PackShapeCatalog} pack shapes across all 9 rolling-stock packs.</li>
 *   <li>Typed {@code CellPayload} collision for {@code FreePlaceCellData} (exact 3D rotated OBBs),
 *       {@code ModelWorkbenchCellData} (deduplicated against {@code WorkbenchColliderCellData} proxies),
 *       {@code FreePaintPanelCellData}, {@code FreePaintRoofCellData}, {@code DoorCellData}, and
 *       {@code BogeyCellData} — with ZERO SNBT / MC / NeoForge / JOML dependencies.</li>
 * </ul>
 */
public final class CarriageCollisionBaker {

    private static final double CLIP_EPS = 1.0e-7;
    private static final List<AABB> UNIT_CUBE_LIST = List.of(CarriageCollisionShapeCatalog.UNIT_CUBE);

    /** Verbatim {@code EmuCollision.ForTestDrivingConsoleBlock} 2-box shape (full base + angled panel). */
    private static final DirectionalShape TEST_DRIVING_CONSOLE = DirectionalShape.ofTables(
            List.of(CarriageCollisionShapeCatalog.UNIT_CUBE, boxPx(0.32, 16, 10.24, 15.68, 27.52, 14.88)),
            List.of(CarriageCollisionShapeCatalog.UNIT_CUBE, boxPx(1.12, 16, 0.32, 5.76, 27.52, 15.68)),
            List.of(CarriageCollisionShapeCatalog.UNIT_CUBE, boxPx(0.32, 16, 1.12, 15.68, 27.52, 5.76)),
            List.of(CarriageCollisionShapeCatalog.UNIT_CUBE, boxPx(10.24, 16, 0.32, 14.88, 27.52, 15.68)));

    private static final String JANNEY_COUPLER_RESOURCE = "/data/hexie/general_janney_coupler_geometry.json";
    private static final String SCHARFENBERG_COUPLER_RESOURCE = "/data/hexie/scharfenberg_coupler_geometry.json";
    private static final String CRH2A_AUTO_COUPLER_RESOURCE = "/data/hexie/crh2a_auto_coupler_geometry.json";

    private static final AABB COUPLER_FALLBACK_BOX = boxPx(3, 5, 0, 13, 13, 16);
    private static final Map<String, CouplerBoxTable> COUPLER_CACHE = new ConcurrentHashMap<>();

    private static final Set<String> LADDER_25_PATHS = Set.of(
            "ladder_25b_original",
            "ladder_25g_original",
            "ladder_25k_original_sliding",
            "ladder_25t_original_sliding",
            "ladder_25z_original",
            "ladder_marshalled_cr200j"
    );

    private static final Set<String> STANDARD_TRAIN_DOOR_PATHS = Set.of(
            "original_25z_door",
            "marshalled_cr200j_door",
            "marshalled_cr200j_cabin_door",
            "marshalled_25_door",
            "original_25b_door",
            "original_25g_door",
            "original_25k_door",
            "original_25t_door",
            "df11g_cab_door"
    );

    private static final Set<String> CARPORT_25BGKZ_PATHS = Set.of(
            "carport_25bgzk",
            "carport_25bgzk_air_condition_all",
            "carport_25t",
            "carport_25t_toilet",
            "carport_25z",
            "carport_25z_ac",
            "carport_cr200j_marshalled"
    );

    private static final Set<String> LOWER_HALF_SLAB_PATHS = Set.of(
            "carport_25bgzkt_centre",
            "carport_25bgzkt_water_tank",
            "carport_bsp25t_centre",
            "carport_centre_25z",
            "ventiduct_25b",
            "carport_cr200j_marshalled_center",
            "hxd3d_carport_general"
    );

    private static final Set<String> TOP_PANEL_SLAB_PATHS = Set.of(
            "slab_25_marshalled_top",
            "direct_drainage_toilet_original_25b",
            "direct_drainage_toilet_original_25g",
            "direct_drainage_toilet_original_25k",
            "direct_drainage_toilet_original_25t",
            "direct_drainage_toilet_original_25z",
            "slab_25b_original_top",
            "slab_25g_original_top",
            "slab_25k_original_top",
            "slab_25t_original_top",
            "slab_25z_original_top",
            "direct_drainage_toilet_marshalled_cr200j",
            "slab_cr200j_marshalled_top",
            "hxd3d_slab"
    );

    private static final Set<String> PANEL_THIN_PATHS = Set.of(
            "ss7d_panel_bottom",
            "ss7d_panel_top",
            "end_face_25b_original_upper",
            "end_face_25b_original_upper_2",
            "end_face_25g_original_upper",
            "end_face_25g_original_upper_2",
            "end_face_25k_original_rubber_upper",
            "end_face_25k_original_rubber_upper_2",
            "end_face_25k_original_upper",
            "end_face_25k_original_upper_2",
            "end_face_25t_original_rubber_upper",
            "end_face_25t_original_rubber_upper_2",
            "end_face_25t_original_upper",
            "end_face_25t_original_upper_2",
            "end_face_25z_original_upper",
            "end_face_25z_original_upper_ac",
            "panel_25_marshalled_bottom",
            "panel_25_marshalled_bottom_line",
            "panel_25_marshalled_mid",
            "panel_25b_original_bottom",
            "panel_25b_original_mid",
            "panel_25g_original_bottom",
            "panel_25g_original_mid",
            "panel_25k_original_bottom",
            "panel_25k_original_bottom_line",
            "panel_25k_original_mid",
            "panel_25t_original_bottom",
            "panel_25t_original_mid",
            "panel_25z_original_bottom_line",
            "panel_25z_original_bottom_side",
            "panel_25z_original_bottom_symbol",
            "panel_25z_original_mid",
            "widepanel_bsp25t_original_mid"
    );

    private static final Set<String> EDGE_PANEL_1_PATHS = Set.of(
            "panel_25_marshalled_top",
            "panel_25_marshalled_top_b",
            "panel_25_marshalled_window",
            "panel_25b_marshalled_window",
            "panel_25b_original_top",
            "panel_25b_original_top_b",
            "panel_25b_original_window",
            "panel_25g_original_top",
            "panel_25g_original_window",
            "panel_25k_original_top",
            "panel_25k_original_window",
            "panel_25t_original_top",
            "panel_25t_original_top_b",
            "panel_25t_original_window",
            "panel_25z_original_top",
            "panel_xl25t_original_top",
            "panel_25t_marshalled_skirt",
            "panel_25t_original_skirt",
            "panel_25t_marshalled_skirt_side",
            "panel_25t_original_skirt_side",
            "panel_25t_original_mid_b",
            "marshalled_window_cr200j_sealed",
            "panel_marshalled_cr200j_skirt",
            "panel_marshalled_cr200j_skirt_side",
            "panel_cr200j_marshalled_top",
            "panel_cr200j_marshalled_top_3",
            "panel_cr200j_marshalled_middle_logo_cr",
            "df11g_panel_mid_front"
    );

    private static final Set<String> BOUNDARY_PANEL_2_PATHS = Set.of(
            "original_color_window_25g_sealed_small",
            "original_color_window_25k_sealed_small",
            "panel_25b_marshalled_symbol",
            "panel_25g_marshalled_symbol",
            "panel_25k_marshalled_symbol",
            "panel_25k_original_symbol",
            "panel_25t_original_bottom_b",
            "panel_25z_original_mid_side",
            "panel_cr200j_marshalled_bottom"
    );

    private static final Set<String> WINDOW_SINGLE_PATHS = Set.of(
            "original_color_window_25_sealed",
            "original_color_window_25t_sealed_blue",
            "original_color_window_25t_sealed_small",
            "original_color_window_25t_sealed_small_blue",
            "original_color_window_bsp25t_sealed_small_blue",
            "original_color_window_25",
            "original_color_window_25b",
            "original_color_window_25b_small",
            "original_color_window_25b_toilet",
            "original_color_window_25g_small",
            "original_color_window_25g_small_2",
            "original_color_window_25g_toilet",
            "original_color_window_25k_small",
            "original_color_window_25k_toilet",
            "original_color_window_25t_blue",
            "original_color_window_25t_small",
            "original_color_window_25t_small_blue",
            "original_color_window_25t_toilet",
            "original_color_window_25t_toilet_blue",
            "original_color_window_25z",
            "original_color_window_25z_small2",
            "original_color_window_25z_toilet",
            "original_color_window_bsp25t_small_blue",
            "original_color_window_bsp25t_toilet_blue",
            "marshalled_window_cr200j_toilet"
    );

    private static final Set<String> WINDOW_DOUBLE_HALF_PATHS = Set.of(
            "original_color_window_25b_wide",
            "original_color_window_25g_wide",
            "original_color_window_25k_wide",
            "original_color_window_25t_wide",
            "original_color_window_25t_wide_blue",
            "original_color_window_25z_wide",
            "original_color_window_bsp25t_wide_blue",
            "marshalled_window_cr200j_wide"
    );

    private static final Set<String> SEALED_WIDE_WINDOW_PATHS = Set.of(
            "original_color_window_25b_wide_sealed",
            "original_color_window_25g_wide_sealed",
            "original_color_window_25k_wide_sealed",
            "original_color_window_25t_wide_sealed",
            "original_color_window_25t_wide_sealed_blue",
            "original_color_window_bsp25t_wide_sealed_blue"
    );

    private static final Set<String> DF11G_ROOF_PATHS = Set.of(
            "df11g_carport_general",
            "df11g_carport_louver",
            "df11g_carport_louver_2",
            "df11g_carport_louver_3"
    );

    private static final Set<String> DF11G_MIRRORED_ROOF_PATHS = Set.of(
            "carport_25bgzk_air_condition_side",
            "carport_25z_ac_side",
            "df11g_carport_1",
            "df11g_carport_2"
    );

    private static final Set<String> DF11G_PANEL_2PX_PATHS = Set.of(
            "df11g_panel_general",
            "df11g_panel_mid_general",
            "df11g_panel_mid_shades",
            "df11g_panel_mid_window",
            "df11g_panel_shades"
    );

    private static final Set<String> ENDFACE_25BG_PATHS = Set.of(
            "end_face_25b_original",
            "end_face_25g_original",
            "end_face_25k_original_rubber",
            "end_face_25t_original_rubber"
    );

    private static final Set<String> ENDFACE_25KT_PATHS = Set.of(
            "end_face_25k_original",
            "end_face_25t_original",
            "end_face_25z_original",
            "end_face_marshalled_cr200j",
            "end_face_marshalled_cr200j_2"
    );

    private CarriageCollisionBaker() {}

    // =========================================================================
    // 1. Public Baking Entry Points
    // =========================================================================

    /**
     * Bakes a complete player-targeted {@link CarriageCollisionVolume} from a {@link CarriageBody}
     * and optional {@link CarriageAttachmentsMsg}.
     */
    public static CarriageCollisionVolume bake(CarriageBody<?> body,
                                               Optional<CarriageAttachmentsMsg> attachments) {
        return bake(body, attachments, true);
    }

    /**
     * Bakes a {@link CarriageCollisionVolume} from a {@link CarriageBody} and optional
     * {@link CarriageAttachmentsMsg}, selecting player vs non-player entity collision rules
     * (e.g., {@code seat_yz} {@code 0..3/16} vs {@code 0..6/16} and player collision shells).
     */
    public static CarriageCollisionVolume bake(CarriageBody<?> body,
                                               Optional<CarriageAttachmentsMsg> attachments,
                                               boolean forPlayer) {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(attachments, "attachments");
        return bake(body.contentRevision(), body.cells(), attachments, forPlayer);
    }

    /** Convenience overload baking player collision from a {@link CarriageBody} with no attachments. */
    public static CarriageCollisionVolume bake(CarriageBody<?> body) {
        return bake(body, Optional.empty(), true);
    }

    /** Convenience overload baking player collision directly from a live {@link CarriageBlockSpace}. */
    public static CarriageCollisionVolume bake(CarriageBlockSpace space) {
        Objects.requireNonNull(space, "space");
        return bake(space.contentRevision(), space.cells(), Optional.empty(), true);
    }

    /** Convenience overload baking player collision from an explicit revision and cell map. */
    public static CarriageCollisionVolume bake(long contentRevision, Map<Cell, BlockStateData> cells) {
        return bake(contentRevision, cells, Optional.empty(), true);
    }

    /**
     * Core pure-Java baking routine converting carriage-local {@link BlockStateData} cells and
     * optional typed {@link CarriageAttachmentsMsg} into a greedy-merged, spatially indexed
     * {@link CarriageCollisionVolume}.
     */
    public static CarriageCollisionVolume bake(long contentRevision,
                                               Map<Cell, BlockStateData> cells,
                                               Optional<CarriageAttachmentsMsg> attachments,
                                               boolean forPlayer) {
        Objects.requireNonNull(cells, "cells");
        Objects.requireNonNull(attachments, "attachments");
        if (cells.isEmpty()) {
            return CarriageCollisionVolume.build(contentRevision, List.of(), Set.of());
        }

        List<ConvexShape> rawShapes = new ArrayList<>(cells.size() * 2);
        Set<Cell> climbableCells = new HashSet<>();

        for (Map.Entry<Cell, BlockStateData> entry : cells.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData state = entry.getValue();
            if (cell == null || state == null || state.isAir()) {
                continue;
            }

            // Skip redundant proxy cells whose owner already emits full unclipped carriage-local boxes
            // during this same bake pass, keeping greedy box merging maximally clean.
            if (isRedundantProxyInCarriage(cell, state, cells)) {
                continue;
            }

            List<ConvexShape> cellShapes = resolveCellShapes(cell, state, cells, forPlayer);
            if (!cellShapes.isEmpty()) {
                rawShapes.addAll(cellShapes);
            }

            // Authoritative climbable policy: all 7 HeXie boarding-stair ladders return false.
            if (CarriageCollisionShapeCatalog.isClimbable(state)) {
                climbableCells.add(cell);
            }
        }

        // Note: CarriageAttachmentsMsg currently holds zero-thickness visual surface attachments
        // (stickers & flush signage displays) which contribute no solid physical collision boxes.
        return CarriageCollisionVolume.build(contentRevision, rawShapes, climbableCells);
    }

    /**
     * Resolves carriage-local {@link ConvexShape} collision primitives for a single cell inside a
     * carriage snapshot, supporting multi-cell owners ({@code vehicle_part_member},
     * {@code crh1a_psg_door_member}), upper door halves, all 6 head/end-face player shells,
     * typed {@code CellPayload} blocks, Z0 facility/sign/seat shapes, and vanilla blocks.
     */
    public static List<ConvexShape> resolveCellShapes(Cell cell, BlockStateData state,
                                                      Map<Cell, BlockStateData> cells,
                                                      boolean forPlayer) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(state, "state");
        if (state.isAir()) return List.of();
        Map<Cell, BlockStateData> context = cells == null ? Map.of() : cells;
        List<ConvexShape> shell = resolveRegisteredPlayerShell(state.blockId(), state, cell, forPlayer);
        return combineShapes(primaryShapes(cell, state, context, forPlayer), shell);
    }

    private static List<ConvexShape> primaryShapes(Cell cell, BlockStateData state,
                                                   Map<Cell, BlockStateData> cells, boolean forPlayer) {
        if (!state.blockId().isHexie()) {
            return CarriageCollisionShapeCatalog.resolveVanillaOrFallback(state, cell).shapes();
        }
        var base = CarriageCollisionShapeCatalog.resolveBaseHexieCollision(state, cell, forPlayer);
        if (base.isPresent()) return base.get();

        String path = state.blockId().path();
        Face facing = CarriageCollisionShapeCatalog.horizontalFacing(state, Face.NORTH);
        return switch (path) {
            case "crh1a_psg_door_member" -> resolveCrh1DoorMemberCollision(cell, state, cells);
            case "vehicle_part_member" -> resolveVehiclePartMemberCollision(cell, state, cells, forPlayer);
            case "crh1a_psg_door" -> {
                boolean upper = isUpperHalf(state);
                boolean open = isEmuDoorFullyOpen(cells, cell, state, upper);
                List<AABB> boxes = EmuDoorKinematics.crh1CollisionCellBoxes(0, facing, isRightHinge(state), upper, open);
                yield CarriageCollisionShapeCatalog.translateToConvex(boxes, cell);
            }
            case "crh2a_passenger_door" -> resolveCrh2DoorCollision(Crh2DoorType.PASSENGER, cell, state, cells, facing);
            case "crh2a_passenger_door_wide" -> resolveCrh2DoorCollision(Crh2DoorType.WIDE_PASSENGER, cell, state, cells, facing);
            case "crh2a_cab_door" -> resolveCrh2DoorCollision(Crh2DoorType.CAB, cell, state, cells, facing);
            case "crh2a_head", "crh2a_physical_head" -> {
                // The CRH2A player shell already includes the root floor.
                List<AABB> boxes = forPlayer
                        ? PackHeadGeometryCatalog.playerShellBoxes(HeadShellKind.CRH2A_HEAD, facing)
                        : PackHeadGeometryCatalog.crh2aFloorBoxes(HeadLayoutMath.HEAD45_ROOT_PART, facing);
                yield CarriageCollisionShapeCatalog.translateToConvex(boxes, cell);
            }
            case "crh2a_endface" -> floorWithShell(cell, UNIT_CUBE_LIST, HeadShellKind.CRH2A_ENDFACE, facing, forPlayer);
            case "crh1a_endface" -> floorWithShell(cell, UNIT_CUBE_LIST, HeadShellKind.CRH1A_ENDFACE, facing, forPlayer);
            case "crh1a_head" -> floorWithShell(cell,
                    PackHeadGeometryCatalog.crh1aFloorBoxes(HeadLayoutMath.HEAD6_ROOT_PART, facing),
                    HeadShellKind.CRH1A_HEAD, facing, forPlayer);
            case "ss7d_head" -> floorWithShell(cell,
                    PackHeadGeometryCatalog.ss7dFloorBoxes(HeadLayoutMath.HEAD6_ROOT_PART, facing),
                    HeadShellKind.SS7D_HEAD, facing, forPlayer);
            case "carriage25g_endface_dc600" -> {
                boolean open = state.booleanProperty("open", false);
                boolean ac = !"no_ac".equalsIgnoreCase(state.propertyOrDefault("variant", "ac"));
                yield translateFloorAndOptionalShell(PackHeadGeometryCatalog.carriage25gEndFaceFloorBoxes(facing),
                        forPlayer ? PackHeadGeometryCatalog.carriage25gEndFaceShellBoxes(facing, open, ac) : List.of(), cell);
            }
            default -> resolvePackShapes(cell, path, state, facing);
        };
    }

    private static List<ConvexShape> floorWithShell(Cell cell, List<AABB> floor, HeadShellKind kind,
                                                    Face facing, boolean forPlayer) {
        if (!forPlayer) return CarriageCollisionShapeCatalog.translateToConvex(floor, cell);
        return translateFloorAndOptionalShell(floor, PackHeadGeometryCatalog.playerShellBoxes(kind, facing), cell);
    }

    private static List<ConvexShape> resolvePackShapes(Cell cell, String path, BlockStateData state, Face facing) {
        List<AABB> boxes = packBoxes(path, state, facing);
        if (boxes == null) {
            // A platform shape takes precedence over the solid cube fallback for unlisted blocks.
            var external = CarriageCollisionShapeCatalog.resolveExternalCollision(state, cell);
            if (external.isPresent()) return external.get().shapes();
            boxes = UNIT_CUBE_LIST;
        }
        return CarriageCollisionShapeCatalog.translateToConvex(boxes, cell);
    }

    /** Null means unlisted. An empty list is an authored passable block, e.g. an open door. */
    private static List<AABB> packBoxes(String path, BlockStateData state, Face facing) {
        return switch (path) {
            case "crh2a_head_floor" -> PackHeadGeometryCatalog.crh2aFloorBoxes(state.intProperty("part", 0), facing);
            case "crh1a_head_floor" -> PackHeadGeometryCatalog.crh1aFloorBoxes(state.intProperty("part", 0), facing);
            case "ss7d_head_floor" -> PackHeadGeometryCatalog.ss7dFloorBoxes(state.intProperty("part", 0), facing);
            case "ss7d_door" -> state.booleanProperty("open", false) ? List.of()
                    : PackShapeCatalog.ss7dDoorShape(isRightHinge(state), false, isUpperHalf(state), facing);
            case "hxd3d_cab_door", "df11g_equip_room_door" -> PackShapeCatalog.builtin(state.booleanProperty("open", false)
                    ? BuiltinShape.HXD3D_CAB_DOOR_OPEN_COLLISION : BuiltinShape.HXD3D_CAB_DOOR_CLOSED, facing);
            case "carriage25g_folding_door" -> state.booleanProperty("open", false) ? List.of()
                    : PackShapeCatalog.builtin(BuiltinShape.CARRIAGE25G_FOLDING_DOOR_PLATE, facing);
            case "isolation_door_25bg" -> PackShapeCatalog.builtin(state.booleanProperty("open", false)
                    ? BuiltinShape.ISOLATION_DOOR_25BG_OPEN : BuiltinShape.ISOLATION_DOOR_25BG, facing);
            case "carriage25g_foldingdoor_ladder" -> state.booleanProperty("open", false)
                    ? PackShapeCatalog.carriage25LadderShape(0, facing) : UNIT_CUBE_LIST;
            case "crh2a_floor", "crh1a_floor" -> {
                int part = state.intProperty("part", 0);
                yield part == 0 ? PackShapeCatalog.builtin(BuiltinShape.FLOOR_COLLISION, facing)
                        : PartCellLayoutCatalog.load(path).pieceBoxes(part, facing, isRightHinge(state));
            }
            case "carriage25g_floor_dc600" -> PackShapeCatalog.builtin(BuiltinShape.FLOOR_COLLISION, facing);
            case "carriage25g_carport_mid", "carriage25g_carport_side" -> PackShapeCatalog.carriage25Boxes(
                    path, state.booleanProperty("open", false) ? "skeleton" : "full", facing);
            case "universal_coupler", "general_janney_coupler" ->
                    loadCouplerBoxes(JANNEY_COUPLER_RESOURCE).get(facing, state.booleanProperty("open", true));
            case "scharfenberg_coupler" -> loadCouplerBoxes(SCHARFENBERG_COUPLER_RESOURCE).get(facing, false);
            case "crh2a_auto_coupler" ->
                    loadCouplerBoxes(CRH2A_AUTO_COUPLER_RESOURCE).get(facing, state.booleanProperty("open", false));
            case "pantograph" -> {
                boolean raised = state.properties().containsKey("raised")
                        ? state.booleanProperty("raised", false)
                        : state.booleanProperty("open", false);
                yield PackShapeCatalog.builtin(raised ? BuiltinShape.PANTOGRAPH_RAISED : BuiltinShape.PANTOGRAPH_LOWERED, facing);
            }
            case "crh1a_driving_console" -> PackShapeCatalog.builtin(BuiltinShape.CRH1A_DRIVING_CONSOLE, facing);
            case "crh2a_driving_console", "crh2a_nonstandard_driving_console" ->
                    PackShapeCatalog.builtin(BuiltinShape.CRH2A_DRIVING_CONSOLE, facing);
            case "test_driving_console" -> TEST_DRIVING_CONSOLE.get(facing);
            case "omni_console", "custom_driving_console" ->
                    PackShapeCatalog.builtin(BuiltinShape.DRIVING_CONSOLE, facing);
            case "air_condition_bsp25t" -> PackShapeCatalog.builtin(BuiltinShape.BSP25T_AC, facing);
            case "df11g_cowcatcher" -> PackShapeCatalog.builtin(BuiltinShape.DF11G_COWCATCHER, facing);
            case "df11g_end_face" -> PackShapeCatalog.builtin(BuiltinShape.DF11G_ENDFACE_COLLISION, facing);
            case "df11g_carport_hexie" -> PackShapeCatalog.jsonPartShape("df11g_wide_roof", facing);
            case "df11g_panel_hexie", "df11g_panel_cr" -> PackShapeCatalog.jsonPartShape("df11g_wide_panel", facing);
            case "df11g_panel_mid_front_2" -> PackShapeCatalog.jsonPartShape("df11g_mirrored_tall_panel", facing);
            case "ss7d_floor" -> PackShapeCatalog.builtin(BuiltinShape.SS7D_FLOOR_COLLISION, facing);
            case "ss7d_carport_mid" -> PackShapeCatalog.builtin(BuiltinShape.SS7D_CARPORT_MID, facing);
            case "ss7d_carport_side" -> PackShapeCatalog.builtin(BuiltinShape.SS7D_CARPORT_SIDE, facing);
            case "original_color_window_25z_level" ->
                    PackShapeCatalog.builtin(BuiltinShape.WINDOW_25Z_LEVEL, facing);
            case "panel_cr200j_marshalled_middle", "panel_cr200j_marshalled_top_2", "hxd3d_panel_red" ->
                    PackShapeCatalog.jsonPartShape("centered_panel", facing);
            case "widepanel_marshalled_cr200j", "widepanel_marshalled_cr200j_logo_cr", "hxd3d_panel_hexie" ->
                    PackShapeCatalog.jsonPartShape("centered_wide_panel", facing);
            case "widepanel_marshalled_cr200j_fu_xing" ->
                    PackShapeCatalog.jsonPartShape("centered_wide_single_panel", facing);
            default -> familyBoxes(path, state, facing);
        };
    }

    private static List<AABB> familyBoxes(String path, BlockStateData state, Face facing) {
        if (CarriagePartGeometry.isModularBodyPart(path)) {
            return PartCellLayoutCatalog.load(path).pieceBoxes(state.intProperty("part", 0), facing, isRightHinge(state));
        }
        if (LADDER_25_PATHS.contains(path)) {
            // Series 25 and CR200J boarding ladders are walkable stairs.
            return PackShapeCatalog.builtin(state.booleanProperty("open", false)
                    ? BuiltinShape.LADDER_25_OPEN : BuiltinShape.LADDER_25_CLOSED, facing);
        }
        if (CarriagePartGeometry.isCustomSlideDoor(path)) {
            return CarriagePartGeometry.customSlideDoorBoxes(state, facing);
        }
        if (STANDARD_TRAIN_DOOR_PATHS.contains(path)) return CarriageCollisionShapeCatalog.vanillaDoorBoxes(state);
        if (ENDFACE_25BG_PATHS.contains(path)) {
            return PackShapeCatalog.builtin(state.booleanProperty("open", false)
                    ? BuiltinShape.ENDFACE_25BG_OPEN : BuiltinShape.ENDFACE_25BG_CLOSED, facing);
        }
        if (ENDFACE_25KT_PATHS.contains(path)) {
            boolean defaultOpen = state.payloadAs(StationDeviceCellData.class).map(StationDeviceCellData::isDoorOpen).orElse(false);
            return PackShapeCatalog.builtin(state.booleanProperty("open", defaultOpen)
                    ? BuiltinShape.ENDFACE_25KT_OPEN : BuiltinShape.ENDFACE_25KT_CLOSED, facing);
        }
        if (CARPORT_25BGKZ_PATHS.contains(path)) return PackShapeCatalog.builtin(BuiltinShape.CARPORT_25BGKZ, facing);
        if (LOWER_HALF_SLAB_PATHS.contains(path)) return PackShapeCatalog.jsonPartShape("lower_half_slab", facing);
        if (TOP_PANEL_SLAB_PATHS.contains(path)) return PackShapeCatalog.builtin(BuiltinShape.TOP_PANEL_SLAB, facing);
        if (PANEL_THIN_PATHS.contains(path)) return PackShapeCatalog.builtin(BuiltinShape.PANEL_THIN, facing);
        if (EDGE_PANEL_1_PATHS.contains(path)) return PackShapeCatalog.jsonPartShape("edge_panel_1", facing);
        if (BOUNDARY_PANEL_2_PATHS.contains(path)) return PackShapeCatalog.jsonPartShape("boundary_panel_2", facing);
        if (WINDOW_SINGLE_PATHS.contains(path)) return PackShapeCatalog.jsonPartShape("window_single", facing);
        if (WINDOW_DOUBLE_HALF_PATHS.contains(path)) {
            String key = "top".equalsIgnoreCase(state.propertyOrDefault("half", "bottom"))
                    ? "window_double_right" : "window_double_left";
            return PackShapeCatalog.jsonPartShape(key, facing);
        }
        if (SEALED_WIDE_WINDOW_PATHS.contains(path)) {
            return PackShapeCatalog.builtin(isRightHinge(state)
                    ? BuiltinShape.SEALED_WIDE_WINDOW_RIGHT : BuiltinShape.SEALED_WIDE_WINDOW_LEFT, facing);
        }
        if (DF11G_ROOF_PATHS.contains(path)) return PackShapeCatalog.jsonPartShape("df11g_roof", facing);
        if (DF11G_MIRRORED_ROOF_PATHS.contains(path)) return PackShapeCatalog.jsonPartShape("df11g_mirrored_roof", facing);
        if (DF11G_PANEL_2PX_PATHS.contains(path)) return PackShapeCatalog.builtin(BuiltinShape.PANEL_2PX, facing);
        return null;
    }

    // =========================================================================
    // 3. Multi-Cell Owner / Door / Proxy Helpers
    // =========================================================================

    private static boolean isRedundantProxyInCarriage(Cell cell, BlockStateData state,
                                                      Map<Cell, BlockStateData> cells) {
        BlockId id = state.blockId();
        if (!id.isHexie()) {
            return false;
        }
        String path = id.path();
        if ("model_workbench_collider".equals(path)) {
            return CarriagePartGeometry.hasWorkbenchAnchor(cells, cell, state);
        }
        if ("vehicle_part_member".equals(path)) {
            Cell ownerCell = CarriagePartGeometry.memberOwner(cell, state);
            if (ownerCell == null) return true;
            BlockStateData ownerState = cells.get(ownerCell);
            if (ownerState == null || ownerState.isAir()) return true;
            // Owner cell already emits its full unclipped multi-cell boxes in carriage-local space.
            return !isPartMemberBlock(ownerState.blockId());
        }
        return false;
    }

    private static List<ConvexShape> resolveVehiclePartMemberCollision(Cell cell, BlockStateData state,
                                                                       Map<Cell, BlockStateData> cells,
                                                                       boolean forPlayer) {
        Cell ownerCell = CarriagePartGeometry.memberOwner(cell, state);
        if (ownerCell == null) return List.of();
        BlockStateData ownerState = cells.get(ownerCell);
        if (ownerState == null || ownerState.isAir() || isPartMemberBlock(ownerState.blockId())) {
            return List.of();
        }
        List<ConvexShape> ownerShapes = resolveCellShapes(ownerCell, ownerState, cells, forPlayer);
        if (ownerShapes.isEmpty()) return List.of();
        AABB memberBounds = new AABB(cell.x(), cell.y(), cell.z(), cell.x() + 1.0, cell.y() + 1.0, cell.z() + 1.0);
        List<ConvexShape> clipped = new ArrayList<>(ownerShapes.size());
        for (ConvexShape s : ownerShapes) {
            AABB ix = intersectBox(s.localBounds(), memberBounds);
            if (ix != null) {
                clipped.add(ConvexShape.OrientedBox.fromAabb(ix));
            }
        }
        return clipped.isEmpty() ? List.of() : List.copyOf(clipped);
    }

    private static List<ConvexShape> resolveCrh1DoorMemberCollision(Cell cell, BlockStateData state,
                                                                    Map<Cell, BlockStateData> cells) {
        Cell ownerCell = CarriagePartGeometry.memberOwner(cell, state);
        if (ownerCell == null) return List.of();
        BlockStateData ownerState = cells.get(ownerCell);
        if (ownerState == null
                || !ownerState.blockId().isHexie()
                || !"crh1a_psg_door".equals(ownerState.blockId().path())) {
            return List.of();
        }
        boolean upper = cell.y() > ownerCell.y();
        Cell sourceCell = upper ? new Cell(ownerCell.x(), ownerCell.y() + 1, ownerCell.z()) : ownerCell;
        BlockStateData sourceState = cells.get(sourceCell);
        if (sourceState == null
                || !sourceState.blockId().isHexie()
                || !"crh1a_psg_door".equals(sourceState.blockId().path())) {
            return List.of();
        }
        Face ownerFacing = CarriageCollisionShapeCatalog.horizontalFacing(ownerState, Face.NORTH);
        Face facing = CarriageCollisionShapeCatalog.horizontalFacing(sourceState, ownerFacing);
        boolean mirrored = isRightHinge(sourceState.properties().containsKey("hinge") ? sourceState : ownerState);
        boolean fullyOpen = isEmuDoorFullyOpen(cells, sourceCell, sourceState, upper);
        List<AABB> boxes = EmuDoorKinematics.crh1MemberCollisionBoxes(facing, mirrored, upper, fullyOpen);
        return CarriageCollisionShapeCatalog.translateToConvex(boxes, cell);
    }

    private static List<ConvexShape> resolveCrh2DoorCollision(Crh2DoorType type, Cell cell, BlockStateData state,
                                                              Map<Cell, BlockStateData> cells, Face facing) {
        boolean mirrored = isRightHinge(state);
        boolean upper = isUpperHalf(state);
        boolean fullyOpen = isEmuDoorFullyOpen(cells, cell, state, upper);
        List<AABB> boxes = EmuDoorKinematics.crh2DoorBoxes(type, facing, mirrored, upper, fullyOpen, false, true);
        return CarriageCollisionShapeCatalog.translateToConvex(boxes, cell);
    }

    /**
     * On moving carriages ({@code CarriageBlockSpace}), door animation runs client-side in
     * {@code DoorMotionChannel} and server-side {@link DoorCellData#progress()} is not ticked per tick;
     * therefore block-state {@code open} is the authoritative collision passability gate so open CRH1A/CRH2A
     * doors never remain solid walls.
     */
    private static boolean isEmuDoorFullyOpen(Map<Cell, BlockStateData> cells, Cell cell,
                                              BlockStateData state, boolean upper) {
        Cell lowerCell = upper ? new Cell(cell.x(), cell.y() - 1, cell.z()) : cell;
        BlockStateData rootState = cells.getOrDefault(lowerCell, state);
        return state.booleanProperty("open", rootState.booleanProperty("open", false));
    }

    private static boolean isPartMemberBlock(BlockId id) {
        if (!id.isHexie()) return false;
        String p = id.path();
        return "vehicle_part_member".equals(p) || "crh1a_psg_door_member".equals(p);
    }

    private static List<ConvexShape> resolveRegisteredPlayerShell(BlockId id, BlockStateData state,
                                                                  Cell cell, boolean forPlayer) {
        if (!forPlayer) return List.of();
        Optional<PlayerCollisionShell> opt = PlayerCollisionShells.blockShell(id);
        if (opt.isEmpty()) return List.of();
        List<AABB> shellBoxes = opt.get().playerCollisionBoxes(state);
        return CarriageCollisionShapeCatalog.translateToConvex(shellBoxes, cell);
    }

    private static List<ConvexShape> translateFloorAndOptionalShell(List<AABB> floorBoxes,
                                                                    List<AABB> shellBoxes,
                                                                    Cell cell) {
        int total = (floorBoxes == null ? 0 : floorBoxes.size()) + (shellBoxes == null ? 0 : shellBoxes.size());
        if (total == 0) return List.of();
        List<ConvexShape> out = new ArrayList<>(total);
        if (floorBoxes != null) {
            for (AABB b : floorBoxes) {
                if (b != null) out.add(ConvexShape.OrientedBox.fromAabb(CarriageCollisionShapeCatalog.translateBox(b, cell)));
            }
        }
        if (shellBoxes != null) {
            for (AABB b : shellBoxes) {
                if (b != null) out.add(ConvexShape.OrientedBox.fromAabb(CarriageCollisionShapeCatalog.translateBox(b, cell)));
            }
        }
        return List.copyOf(out);
    }

    private static List<ConvexShape> combineShapes(List<ConvexShape> primary, List<ConvexShape> extra) {
        if (extra == null || extra.isEmpty()) return primary;
        if (primary == null || primary.isEmpty()) return extra;
        List<ConvexShape> out = new ArrayList<>(primary.size() + extra.size());
        out.addAll(primary);
        out.addAll(extra);
        return List.copyOf(out);
    }

    // =========================================================================
    // 4. Lightweight Pure-Java Coupler Geometry Box Loader (Zero running dep)
    // =========================================================================

    private record CouplerBoxTable(DirectionalShape closed, DirectionalShape open) {
        List<AABB> get(Face facing, boolean isOpen) {
            return (isOpen ? open : closed).get(facing);
        }
    }

    private static CouplerBoxTable loadCouplerBoxes(String resourcePath) {
        return COUPLER_CACHE.computeIfAbsent(resourcePath, CarriageCollisionBaker::parseCouplerResource);
    }

    private static CouplerBoxTable parseCouplerResource(String resourcePath) {
        String jsonText = readClasspathText(resourcePath);
        if (jsonText == null) {
            DirectionalShape fallback = new DirectionalShape(COUPLER_FALLBACK_BOX);
            return new CouplerBoxTable(fallback, fallback);
        }
        try {
            MiniJson.Obj root = MiniJson.parseObject(jsonText);
            MiniJson.Obj boxesObj = root.getObj("boxes");
            if (boxesObj == null) {
                DirectionalShape fallback = new DirectionalShape(COUPLER_FALLBACK_BOX);
                return new CouplerBoxTable(fallback, fallback);
            }
            double[] coverAxis = readAxis2(root.getArr("cover_axis"));
            double[] knuckleAxis = readAxis2(root.getArr("knuckle_axis"));
            double openAngleRad = Math.toRadians(Math.max(0.0, root.getFloat("opening_angle", 0.0f)));
            double knuckleAngleRad = Math.toRadians(root.getFloat("knuckle_opening_angle", 0.0f));

            List<AABB> fixed = new ArrayList<>();
            fixed.addAll(parseUnitBoxes(boxesObj.getArr("head")));
            fixed.addAll(parseUnitBoxes(boxesObj.getArr("shaft")));
            fixed.addAll(parseUnitBoxes(boxesObj.getArr("base")));

            List<AABB> left = parseUnitBoxes(boxesObj.getArr("cover_left"));
            List<AABB> right = parseUnitBoxes(boxesObj.getArr("cover_right"));
            List<AABB> knuckle = parseUnitBoxes(boxesObj.getArr("knuckle"));

            List<AABB> closedNorth = new ArrayList<>(fixed.size() + left.size() + right.size() + knuckle.size());
            closedNorth.addAll(fixed);
            closedNorth.addAll(left);
            closedNorth.addAll(right);
            closedNorth.addAll(knuckle);

            List<AABB> openNorth = new ArrayList<>(closedNorth.size());
            openNorth.addAll(fixed);
            for (AABB b : left) {
                openNorth.add(rotatedBoxY(b, coverAxis[0], coverAxis[1], openAngleRad));
            }
            for (AABB b : right) {
                openNorth.add(rotatedBoxY(b, coverAxis[0], coverAxis[1], -openAngleRad));
            }
            for (AABB b : knuckle) {
                openNorth.add(rotatedBoxY(b, knuckleAxis[0], knuckleAxis[1], knuckleAngleRad));
            }
            if (closedNorth.isEmpty()) closedNorth.add(COUPLER_FALLBACK_BOX);
            if (openNorth.isEmpty()) openNorth.add(COUPLER_FALLBACK_BOX);
            return new CouplerBoxTable(new DirectionalShape(closedNorth), new DirectionalShape(openNorth));
        } catch (IOException | RuntimeException ignored) {
            DirectionalShape fallback = new DirectionalShape(COUPLER_FALLBACK_BOX);
            return new CouplerBoxTable(fallback, fallback);
        }
    }

    private static double[] readAxis2(MiniJson.Arr arr) {
        if (arr == null || arr.size() < 2) return new double[]{0.5, 0.5};
        double ax = arr.get(0).asDouble();
        double az = arr.get(1).asDouble();
        return (Double.isFinite(ax) && Double.isFinite(az)) ? new double[]{ax, az} : new double[]{0.5, 0.5};
    }

    private static List<AABB> parseUnitBoxes(MiniJson.Arr arr) {
        if (arr == null || arr.size() == 0) return List.of();
        List<AABB> out = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            MiniJson.Value v = arr.get(i);
            if (!v.isArr() || v.asArr().size() < 6) continue;
            MiniJson.Arr b = v.asArr();
            double x0 = b.get(0).asDouble(), y0 = b.get(1).asDouble(), z0 = b.get(2).asDouble();
            double x1 = b.get(3).asDouble(), y1 = b.get(4).asDouble(), z1 = b.get(5).asDouble();
            if (Double.isFinite(x0) && Double.isFinite(y0) && Double.isFinite(z0)
                    && Double.isFinite(x1) && Double.isFinite(y1) && Double.isFinite(z1)) {
                out.add(new AABB(
                        Math.min(x0, x1), Math.min(y0, y1), Math.min(z0, z1),
                        Math.max(x0, x1), Math.max(y0, y1), Math.max(z0, z1)));
            }
        }
        return out;
    }

    /** Tight AABB of {@code box} rotated by {@code angleRad} around vertical axis {@code (ax, az)}. */
    private static AABB rotatedBoxY(AABB box, double ax, double az, double angleRad) {
        if (Math.abs(angleRad) < 1.0e-9) return box;
        double cos = Math.cos(angleRad);
        double sin = Math.sin(angleRad);
        double minX = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        double[] xs = {box.minX(), box.maxX()};
        double[] zs = {box.minZ(), box.maxZ()};
        for (double x : xs) {
            for (double z : zs) {
                double dx = x - ax;
                double dz = z - az;
                double rx = ax + dx * cos + dz * sin;
                double rz = az + dz * cos - dx * sin;
                if (rx < minX) minX = rx;
                if (rx > maxX) maxX = rx;
                if (rz < minZ) minZ = rz;
                if (rz > maxZ) maxZ = rz;
            }
        }
        return new AABB(minX, box.minY(), minZ, maxX, box.maxY(), maxZ);
    }

    private static String readClasspathText(String resourcePath) {
        try (InputStream direct = CarriageCollisionBaker.class.getResourceAsStream(resourcePath)) {
            if (direct != null) {
                return new String(direct.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException ignored) {
            return null;
        }
        ClassLoader ctx = Thread.currentThread().getContextClassLoader();
        if (ctx != null) {
            String trimmed = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
            try (InputStream fallback = ctx.getResourceAsStream(trimmed)) {
                if (fallback != null) {
                    return new String(fallback.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (IOException ignored) {
                return null;
            }
        }
        return null;
    }

    // =========================================================================
    // 5. Small Property & Geometry Utilities
    // =========================================================================

    private static AABB intersectBox(AABB a, AABB b) {
        double minX = Math.max(a.minX(), b.minX());
        double minY = Math.max(a.minY(), b.minY());
        double minZ = Math.max(a.minZ(), b.minZ());
        double maxX = Math.min(a.maxX(), b.maxX());
        double maxY = Math.min(a.maxY(), b.maxY());
        double maxZ = Math.min(a.maxZ(), b.maxZ());
        if (maxX - minX <= CLIP_EPS || maxY - minY <= CLIP_EPS || maxZ - minZ <= CLIP_EPS) {
            return null;
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static AABB boxPx(double x0, double y0, double z0, double x1, double y1, double z1) {
        return new AABB(
                Math.min(x0, x1) / 16.0, Math.min(y0, y1) / 16.0, Math.min(z0, z1) / 16.0,
                Math.max(x0, x1) / 16.0, Math.max(y0, y1) / 16.0, Math.max(z0, z1) / 16.0);
    }
}
