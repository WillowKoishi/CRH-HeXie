package willow.train.hexie.carbody.geometry;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.util.MiniJson;

/**
 * Pure-Java single source of truth for ALL authored carbody &amp; rolling-stock pack collision/outline
 * shapes, migrated from legacy HeXie ({@code vehicle_part_shapes.json},
 * {@code carriage25/*.json}, {@code crh2a_cab_seat_geometry.json}, {@code CarriageCollisionShapes},
 * {@code LocoCollision}, {@code EmuCollision}, {@code FacilityCollision}, {@code SeatCollision},
 * {@code DriverSeatGeometry}, {@code PantographBlock}, and {@code CustomRenderedDoorBlock}).
 *
 * <p>Consumed by both thin platform VoxelShape converters ({@code PackCollisionShapes}) and
 * pure-Java moving-carriage collision baking ({@code CarriageCollisionBaker}).
 */
public final class PackShapeCatalog {
    public static final double PASSENGER_SEAT_EYE_HEIGHT = 1.20;
    public static final double DRIVER_SEAT_EYE_HEIGHT = 1.75;
    private static final double DRIVER_CUSHION_TO_EYE = 14.0 / 16.0;

    private static final AABB UNIT_BOX = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
    private static final List<AABB> UNIT_CUBE = List.of(UNIT_BOX);
    private static final Face[] HORIZONTALS = {Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST};

    public enum BuiltinShape {
        PANEL_THIN,
        PANEL_2PX,
        FLOOR_COLLISION,
        FLOOR_25G_OUTLINE,
        FLOOR_SLAB,
        TOP_PANEL_SLAB,
        HEAD_FLOOR,
        SS7D_FLOOR_OUTLINE,
        SS7D_FLOOR_COLLISION,
        SS7D_CARPORT_SIDE,
        SS7D_CARPORT_MID,
        CARPORT_25BGKZ,
        CARPORT_CENTRE,
        BSP25T_AC,
        DF11G_COWCATCHER,
        WINDOW_25Z_LEVEL,
        SEALED_WIDE_WINDOW_LEFT,
        SEALED_WIDE_WINDOW_RIGHT,
        LADDER_25,
        LADDER_25_CLOSED,
        LADDER_25_OPEN,
        ISOLATION_DOOR_25BG,
        ISOLATION_DOOR_25BG_OPEN,
        ENDFACE_25BG_CLOSED,
        ENDFACE_25BG_OPEN,
        ENDFACE_25KT_CLOSED,
        ENDFACE_25KT_OPEN,
        DF11G_ENDFACE_COLLISION,
        DF11G_ENDFACE_OUTLINE,
        EMU_ENDFACE_GANGWAY,
        HXD3D_CAB_DOOR_CLOSED,
        HXD3D_CAB_DOOR_OPEN_OUTLINE,
        HXD3D_CAB_DOOR_OPEN_COLLISION,
        DRIVING_CONSOLE,
        CRH2A_DRIVING_CONSOLE,
        CRH1A_DRIVING_CONSOLE,
        CARRIAGE25G_FOLDING_DOOR_PLATE,
        PANTOGRAPH_LOWERED,
        PANTOGRAPH_RAISED,
        CUSTOM_SLIDE_DOOR_OPEN_LEFT,
        CUSTOM_SLIDE_DOOR_OPEN_RIGHT,
        SEAT_YZ_OUTLINE,
        SEAT_YZ_PLAYER_COLLISION,
        SEAT_YZ_COLLISION,
        SEAT_RZ_OUTLINE,
        SEAT_RZ_COLLISION,
        SEAT_CRH2A_DRIVER_OUTLINE,
        SEAT_CRH2A_DRIVER_COLLISION,
        SEAT_CRH2A_CAB_OUTLINE,
        SEAT_CRH2A_CAB_COLLISION
    }

    private record SeatGeometry(List<AABB> supports, List<AABB> trim, Vec northEye) {}

    private record Carriage25ModelData(Map<String, List<AABB>[]> variants, AABB bounds) {}

    private static final SeatGeometry DRIVER_SEAT_ORIGINAL = buildOriginalDriverSeat();
    private static final SeatGeometry DRIVER_SEAT_CAB = loadCabDriverSeat();

    private static final Map<BuiltinShape, List<AABB>[]> BUILTINS = buildBuiltins();
    private static final List<AABB>[][][][] SS7D_DOOR_SHAPES = buildSs7dDoorShapes();
    private static final Map<String, Map<Face, List<AABB>>> JSON_PART_SHAPES = loadJsonPartShapes();
    private static final Map<String, Carriage25ModelData> CARRIAGE25_CACHE = new ConcurrentHashMap<>();
    private static final List<AABB>[][] CARRIAGE25_LADDER_SHAPES = loadCarriage25LadderShapes();

    // World outlines and assembled vehicle selection must use the same panel or jamb at each endpoint.
    private record Door(List<AABB>[] closed, List<AABB>[] left, List<AABB>[] right) {
        Door(BuiltinShape closed, BuiltinShape open) {
            this(BUILTINS.get(closed), BUILTINS.get(open), BUILTINS.get(open));
        }
    }

    private static final Door CAB = new Door(BuiltinShape.HXD3D_CAB_DOOR_CLOSED,
            BuiltinShape.HXD3D_CAB_DOOR_OPEN_OUTLINE);
    private static final Map<String, Door> DOORS = Map.of(
            "hxd3d_cab_door", CAB,
            "df11g_equip_room_door", CAB,
            "isolation_door_25bg", new Door(BuiltinShape.ISOLATION_DOOR_25BG, BuiltinShape.ISOLATION_DOOR_25BG_OPEN),
            "carriage25g_folding_door", new Door(BUILTINS.get(BuiltinShape.CARRIAGE25G_FOLDING_DOOR_PLATE),
                    rotateTableFromNorth(List.of(px(0, 0, -1, 2.5, 16, 2))),
                    rotateTableFromNorth(List.of(px(13.5, 0, -1, 16, 16, 2)))));

    public static boolean hasSpecialDoorOutline(String path) {
        return DOORS.containsKey(path);
    }

    public static List<AABB> specialDoorOutline(String path, boolean mirrored, boolean open, Face facing) {
        Door door = DOORS.get(path);
        if (door == null) return List.of();
        return (!open ? door.closed : mirrored ? door.right : door.left)[horizontalIndex(facing)];
    }

    private PackShapeCatalog() {}

    /** Returns the immutable list of local-space AABBs for a built-in authored shape rotated to {@code facing}. */
    public static List<AABB> builtin(BuiltinShape shape, Face facing) {
        Objects.requireNonNull(shape, "shape");
        List<AABB>[] table = BUILTINS.get(shape);
        if (table == null) return UNIT_CUBE;
        return table[horizontalIndex(facing)];
    }

    /**
     * Returns the immutable list of local-space AABBs for a named entry in
     * {@code /data/hexie/vehicle_part_shapes.json} rotated (or explicitly overridden) for {@code facing}.
     */
    public static List<AABB> jsonPartShape(String shapeKey, Face facing) {
        if (shapeKey == null || shapeKey.isBlank()) return UNIT_CUBE;
        Map<Face, List<AABB>> map = JSON_PART_SHAPES.get(shapeKey);
        if (map == null) return UNIT_CUBE;
        return map.getOrDefault(normalizeHorizontal(facing), UNIT_CUBE);
    }

    /** Returns {@code true} if {@code shapeKey} is present in {@code vehicle_part_shapes.json}. */
    public static boolean hasJsonPartShape(String shapeKey) {
        return shapeKey != null && JSON_PART_SHAPES.containsKey(shapeKey);
    }

    /**
     * Parses a {@code vehicle_part_shapes.json} payload using {@link MiniJson}, honoring explicit
     * per-facing overrides ({@code east}/{@code south}/{@code west}) verbatim from {@code PartShapeDefinitions}.
     */
    public static Map<String, Map<Face, List<AABB>>> parsePartShapesJson(String json) throws IOException {
        Objects.requireNonNull(json, "json");
        MiniJson.Obj root = MiniJson.parseObject(json);
        Map<String, Map<Face, List<AABB>>> out = new HashMap<>();
        for (Map.Entry<String, MiniJson.Value> entry : root.entries().entrySet()) {
            if (!(entry.getValue() instanceof MiniJson.Obj obj)) continue;
            MiniJson.Arr northArr = obj.getArr("north");
            if (northArr == null) continue;
            List<AABB> northBoxes = parsePixelBoxArray(northArr);
            Map<Face, List<AABB>> byFace = new EnumMap<>(Face.class);
            for (Face f : HORIZONTALS) {
                String key = f.name().toLowerCase(Locale.ROOT);
                MiniJson.Arr override = obj.getArr(key);
                if (override != null) {
                    byFace.put(f, parsePixelBoxArray(override));
                } else {
                    byFace.put(f, rotateBoxes(northBoxes, f));
                }
            }
            out.put(entry.getKey(), Map.copyOf(byFace));
        }
        return Map.copyOf(out);
    }

    /**
     * Loads and caches a unit-box (0..1 scale) directional box array from
     * {@code /data/hexie/carriage25/<modelName>.json} for the requested array {@code variant}
     * (e.g., {@code "full"}, {@code "skeleton"}, {@code "open_collision"}).
     */
    public static List<AABB> carriage25Boxes(String modelName, String variant, Face facing) {
        if (modelName == null || modelName.isBlank() || variant == null || variant.isBlank()) {
            return UNIT_CUBE;
        }
        Carriage25ModelData data = CARRIAGE25_CACHE.computeIfAbsent(modelName, PackShapeCatalog::loadCarriage25Model);
        List<AABB>[] table = data.variants().get(variant);
        if (table == null) return UNIT_CUBE;
        return table[horizontalIndex(facing)];
    }

    /**
     * Returns the authored north-facing {@code "bounds"} or {@code "render_bounds"} AABB from
     * {@code /data/hexie/carriage25/<modelName>.json} (used by KLD29/KLD40 AC units and 25G boarding ladder).
     */
    public static AABB carriage25Bounds(String modelName) {
        if (modelName == null || modelName.isBlank()) return UNIT_BOX;
        Carriage25ModelData data = CARRIAGE25_CACHE.computeIfAbsent(modelName, PackShapeCatalog::loadCarriage25Model);
        return data.bounds() != null ? data.bounds() : UNIT_BOX;
    }

    /**
     * Returns the exact Carriage25G folding-door boarding ladder shape from
     * {@code /data/hexie/carriage25/carriage25g_foldingdoor_ladder.json}:
     * {@code variantIdx == 0} = stair-tread collision, {@code 1} = left-hinge open outline,
     * {@code 2} = right-hinge open outline.
     */
    public static List<AABB> carriage25LadderShape(int variantIdx, Face facing) {
        int v = (variantIdx >= 0 && variantIdx < 3) ? variantIdx : 0;
        return CARRIAGE25_LADDER_SHAPES[v][horizontalIndex(facing)];
    }

    /**
     * Returns the exact {@code LocoCollision.ForSS7DDoorBlock} outline boxes for
     * {@code (mirrored, open, upper, facing)}.
     */
    public static List<AABB> ss7dDoorShape(boolean mirrored, boolean open, boolean upper, Face facing) {
        return SS7D_DOOR_SHAPES[mirrored ? 1 : 0][open ? 1 : 0][upper ? 1 : 0][horizontalIndex(facing)];
    }

    /**
     * Returns the exact rider eye offset in block-local coordinates for the given seat kind and horizontal facing:
     * {@code RZ}/{@code YZ} = {@code (0.5, 1.20, 0.5)}, {@code CRH2A_DRIVER} = {@code (0.5, 1.75, 0.5)},
     * {@code CRH2A_CAB} = rotated {@code (0.125, 1.6875, 0.71875)} from {@code crh2a_cab_seat_geometry.json}.
     */
    public static Vec seatEyeOffset(String seatKind, Face facing) {
        if (seatKind == null) return new Vec(0.5, PASSENGER_SEAT_EYE_HEIGHT, 0.5);
        String key = seatKind.trim().toUpperCase(Locale.ROOT);
        if (key.equals("CRH2A_DRIVER") || key.equals("DRIVER") || key.equals("ORIGINAL")
                || key.equals("HEXIE:CRH2A_DRIVER_SEAT")) {
            return BlockRotation.rotate(DRIVER_SEAT_ORIGINAL.northEye(), normalizeHorizontal(facing));
        }
        if (key.equals("CRH2A_CAB") || key.equals("CAB") || key.equals("HEXIE:CRH2A_CAB_SEAT")) {
            return BlockRotation.rotate(DRIVER_SEAT_CAB.northEye(), normalizeHorizontal(facing));
        }
        return new Vec(0.5, PASSENGER_SEAT_EYE_HEIGHT, 0.5);
    }

    /** Rotates a north-facing local AABB clockwise around {@code (0.5, y, 0.5)} for {@code facing}. */
    public static AABB rotateBox(AABB b, Face facing) {
        Objects.requireNonNull(b, "b");
        if (facing == null) return b;
        return switch (facing) {
            case EAST -> new AABB(1.0 - b.maxZ(), b.minY(), b.minX(), 1.0 - b.minZ(), b.maxY(), b.maxX());
            case SOUTH -> new AABB(1.0 - b.maxX(), b.minY(), 1.0 - b.maxZ(), 1.0 - b.minX(), b.maxY(), 1.0 - b.minZ());
            case WEST -> new AABB(b.minZ(), b.minY(), 1.0 - b.maxX(), b.maxZ(), b.maxY(), 1.0 - b.minX());
            default -> b;
        };
    }

    /** Rotates a list of north-facing AABBs clockwise around {@code (0.5, y, 0.5)} for {@code facing}. */
    public static List<AABB> rotateBoxes(List<AABB> northBoxes, Face facing) {
        Objects.requireNonNull(northBoxes, "northBoxes");
        Face norm = normalizeHorizontal(facing);
        if (norm == Face.NORTH) return List.copyOf(northBoxes);
        List<AABB> out = new ArrayList<>(northBoxes.size());
        for (AABB b : northBoxes) {
            out.add(rotateBox(b, norm));
        }
        return List.copyOf(out);
    }

    /** Reflects a north-facing local AABB across {@code x = 0.5}. */
    public static AABB reflectX(AABB b) {
        Objects.requireNonNull(b, "b");
        return new AABB(1.0 - b.maxX(), b.minY(), b.minZ(), 1.0 - b.minX(), b.maxY(), b.maxZ());
    }

    // =========================================================================
    // Built-in shapes use the legacy vehicle coordinates.
    // =========================================================================

    private static Map<BuiltinShape, List<AABB>[]> buildBuiltins() {
        Map<BuiltinShape, List<AABB>[]> map = new EnumMap<>(BuiltinShape.class);

        // Isotropic / axis-symmetric slabs & bounds
        map.put(BuiltinShape.BSP25T_AC, allFacings(List.of(px(-16, 0, -16, 32, 8, 32))));
        map.put(BuiltinShape.DF11G_COWCATCHER, allFacings(List.of(px(-16, 8, -16, 32, 16, 32))));
        map.put(BuiltinShape.HEAD_FLOOR, allFacings(List.of(px(0, 0, 0, 16, 4, 16))));
        map.put(BuiltinShape.FLOOR_SLAB, allFacings(List.of(px(0, 0, 0, 16, 8, 16))));
        map.put(BuiltinShape.TOP_PANEL_SLAB, allFacings(List.of(px(0, 8, 0, 16, 16, 16))));
        map.put(BuiltinShape.FLOOR_25G_OUTLINE, allFacings(List.of(px(0, 11, 0, 16, 16, 16))));
        map.put(BuiltinShape.FLOOR_COLLISION, allFacings(List.of(px(0, 8, 0, 16, 16, 16))));
        map.put(BuiltinShape.SS7D_FLOOR_OUTLINE, allFacings(List.of(px(0, 12, 0, 16, 16, 16))));
        map.put(BuiltinShape.SS7D_FLOOR_COLLISION, allFacings(List.of(px(0, 8, 0, 16, 16, 16))));
        map.put(BuiltinShape.CARPORT_CENTRE, allFacings(List.of(px(0, 0, 0, 16, 4, 16))));
        map.put(BuiltinShape.SS7D_CARPORT_MID, allFacings(List.of(px(0, 10, 0, 16, 12.5, 16))));
        map.put(BuiltinShape.LADDER_25_CLOSED, allFacings(UNIT_CUBE));
        map.put(BuiltinShape.PANTOGRAPH_LOWERED, allFacings(List.of(px(0, 0, 0, 16, 8, 16))));
        map.put(BuiltinShape.SEAT_YZ_PLAYER_COLLISION, allFacings(List.of(px(0, 0, 0, 16, 3, 16))));
        map.put(BuiltinShape.SEAT_YZ_COLLISION, allFacings(List.of(px(0, 0, 0, 16, 6, 16))));

        // Panels & windows
        map.put(BuiltinShape.PANEL_THIN, rotateTableFromNorth(List.of(px(0, 0, -1, 16, 16, 1))));
        map.put(BuiltinShape.PANEL_2PX, rotateTableFromNorth(List.of(px(0, 0, 0, 16, 16, 2))));
        map.put(BuiltinShape.WINDOW_25Z_LEVEL, rotateTableFromNorth(List.of(px(-16, 0, -1, 32, 16, 1))));
        map.put(BuiltinShape.SEALED_WIDE_WINDOW_LEFT, rotateTableFromNorth(List.of(px(-16, 0, -1, 16, 16, 1))));
        map.put(BuiltinShape.SEALED_WIDE_WINDOW_RIGHT, rotateTableFromNorth(List.of(px(0, 0, -1, 32, 16, 1))));
        map.put(BuiltinShape.LADDER_25, rotateTableFromNorth(List.of(px(0, 0, 0, 16, 16, 2))));
        map.put(BuiltinShape.CARRIAGE25G_FOLDING_DOOR_PLATE, rotateTableFromNorth(List.of(px(0, 0, -1, 16, 16, 2))));

        // Verbatim CarriageCollisionShapes.ForCarPortBlockBGKZ (exact 4-facing boxes)
        map.put(BuiltinShape.CARPORT_25BGKZ, tableOf(
                List.of(
                        px(0.05, 0, 0, 15.95, 7, 1),
                        px(0, 7, -0.01, 16, 8, 7.33),
                        px(0, 0, 1, 16, 1, 16),
                        px(0.05, 1, 1, 15.95, 7, 8),
                        px(0.05, 1, 8, 15.95, 6, 11.75),
                        px(0.05, 1, 11.75, 15.95, 3.5, 14),
                        px(0.05, 3.5, 11.75, 15.95, 4.75, 13),
                        px(0.05, 6, 8, 15.95, 7, 9.75),
                        px(0.05, 0.5, 14, 15.95, 2.5, 15.25)),
                List.of(
                        px(15, 0, 0.05, 16, 7, 15.95),
                        px(8.67, 7, 0, 16, 8, 16),
                        px(0, 0, 0, 15, 1, 16),
                        px(8, 1, 0.05, 15, 7, 15.95),
                        px(4.25, 1, 0.05, 8, 6, 15.95),
                        px(2, 1, 0.05, 4.25, 3.5, 15.95),
                        px(3, 3.5, 0.05, 4.25, 4.75, 15.95),
                        px(6.25, 6, 0.05, 8, 7, 15.95),
                        px(0.75, 0.5, 0.05, 2, 2.5, 15.95)),
                List.of(
                        px(0.05, 0, 15, 15.95, 7, 16),
                        px(0, 7, 8.67, 16, 8, 16),
                        px(0, 0, 0, 16, 1, 15),
                        px(0.05, 1, 8, 15.95, 7, 15),
                        px(0.05, 1, 4.25, 15.95, 6, 8),
                        px(0.05, 1, 2, 15.95, 3.5, 4.25),
                        px(0.05, 3.5, 3, 15.95, 4.75, 4.25),
                        px(0.05, 6, 6.25, 15.95, 7, 8),
                        px(0.05, 0.5, 0.75, 15.95, 2.5, 2)),
                List.of(
                        px(0, 0, 0.05, 1, 7, 15.95),
                        px(-0.01, 7, 0, 7.33, 8, 16),
                        px(1, 0, 0, 16, 1, 16),
                        px(1, 1, 0.05, 8, 7, 15.95),
                        px(8, 1, 0.05, 11.75, 6, 15.95),
                        px(11.75, 1, 0.05, 14, 3.5, 15.95),
                        px(11.75, 3.5, 0.05, 13, 4.75, 15.95),
                        px(8, 6, 0.05, 9.75, 7, 15.95),
                        px(14, 0.5, 0.05, 15.25, 2.5, 15.95))));

        // Verbatim LocoCollision.ForSS7DCarportBlock.SIDE
        map.put(BuiltinShape.SS7D_CARPORT_SIDE, rotateTableFromNorth(List.of(
                px(0, 0, -1, 16, 7.5, 1),
                px(0, 5.5, 1, 16, 12.5, 6),
                px(0, 10, 6, 16, 12.5, 16))));

        // Verbatim CarriageCollisionShapes.ForTrainIsolationDoorBlock (closed vs 90-deg CCW open)
        List<AABB> isoNorth = List.of(px(0, 0, 14, 16, 32, 16));
        List<AABB> isoEast = List.of(px(0, 0, 0, 2, 32, 16));
        List<AABB> isoSouth = List.of(px(0, 0, 0, 16, 32, 2));
        List<AABB> isoWest = List.of(px(14, 0, 0, 16, 32, 16));
        map.put(BuiltinShape.ISOLATION_DOOR_25BG, tableOf(isoNorth, isoEast, isoSouth, isoWest));
        map.put(BuiltinShape.ISOLATION_DOOR_25BG_OPEN, tableOf(isoWest, isoNorth, isoEast, isoSouth));

        // Verbatim 19-box walkable open staircase from CarriageCollisionShapes.ForTrain25GLadderBlock
        map.put(BuiltinShape.LADDER_25_OPEN, rotateTableFromNorth(List.of(
                px(1, 0, 7, 15.5, 1, 15.5),
                px(1, 6, 3.5, 15.5, 7, 10.5),
                px(1, 12, 0.5, 15.5, 13, 5.5),
                px(0, 13.75, 0, 0.75, 16, 13.75),
                px(0, 9.5, 1.75, 0.75, 11.25, 4),
                px(0, 4.25, 4, 0.75, 13.75, 13.75),
                px(0, 0, 5.75, 0.75, 2.25, 15),
                px(0, 2, 5, 0.75, 4.25, 14.25),
                px(0, 7.25, 2.75, 0.75, 9.5, 4),
                px(0, 11.25, 1, 0.75, 13.75, 4),
                px(0, 10, 13.5, 2.5, 16, 15),
                px(13.5, 10, 13.5, 16, 16, 15),
                px(15.25, 13.75, 0, 16, 16, 13.75),
                px(15.25, 4.25, 4, 16, 13.75, 13.75),
                px(15.25, 11.25, 1, 16, 13.75, 4),
                px(15.25, 2, 5, 16, 4.25, 14.25),
                px(15.25, 0, 5.75, 16, 2.25, 15),
                px(15.25, 7.25, 2.75, 16, 9.5, 4),
                px(15.25, 9.5, 1.75, 16, 11.25, 4))));

        // Verbatim CarriageCollisionShapes.ForTrain25BGEndFaceBlock (10-box closed, 12-box open)
        map.put(BuiltinShape.ENDFACE_25BG_CLOSED, rotateTableFromNorth(List.of(
                px(-16, -16, -1, 32, 21, 1),
                px(-3, 18, -7.9, 19, 21, -5.15),
                px(-1, 17.75, -6.15, 17, 19, -1),
                px(15.5, -14, -7.9, 18.5, 18, -5.25),
                px(-0.2, -14, -6.15, 0.8, 18, -1),
                px(-2.5, -14, -7.9, 0.5, 18, -5.25),
                px(15.2, -14, -6.15, 16.2, 18, -1),
                px(-1, -18, -7.75, 17, -14, -6.15),
                px(-1, -18, -6.15, 17, -14, 1),
                px(1, 18, -1, 15, 21, 1))));

        map.put(BuiltinShape.ENDFACE_25BG_OPEN, rotateTableFromNorth(List.of(
                px(0, -14, 0, 2, 18, 14),
                px(-1, -18, -7.75, 17, -14, -6.15),
                px(15.5, -14, -7.9, 18.5, 18, -5.25),
                px(-2.5, -14, -7.9, 0.5, 18, -5.25),
                px(15.2, -14, -6.15, 16.2, 18, -1),
                px(-0.2, -14, -6.15, 0.8, 18, -1),
                px(-1, -18, -6.15, 17, -14, 1),
                px(-3, 18, -7.9, 19, 21, -5.15),
                px(-1, 17.75, -6.15, 17, 19, -1),
                px(-16, -16, -1, 1, 21, 1),
                px(1, 18, -1, 15, 21, 1),
                px(15, -16, -1, 32, 21, 1))));

        // Verbatim ForTrain25KTEndFaceBlock & ForOBJRenderableEndFaceBlock (9-box closed, 18-box open)
        map.put(BuiltinShape.ENDFACE_25KT_CLOSED, rotateTableFromNorth(List.of(
                px(-16, -16, -1, 32, 21, 1),
                px(-1, 17.75, -7.975, 17, 19, -1),
                px(15.2, -14, -7.975, 17.2, 18, -1),
                px(0, -16, -7.7, 2, -11, -1.25),
                px(-1.2, -14, -7.975, 0.8, 18, -1),
                px(-1, -18, -7.75, 17, -14, -6.15),
                px(-1, -18, -6.375, 17, -14, 1),
                px(1, 18, -1, 15, 21, 1),
                px(14, -16, -7.7, 16, -11, -1.25))));

        map.put(BuiltinShape.ENDFACE_25KT_OPEN, rotateTableFromNorth(List.of(
                px(15, -16, -1, 32, 21, 1),
                px(-16, -16, -1, 1, 21, 1),
                px(1, 18, -1, 15, 21, 1),
                px(-1, 17.75, -7.975, 17, 19, -1),
                px(15.2, -14, -7.975, 17.2, 18, -1),
                px(0, -16, -7.7, 2, -11, -1.25),
                px(-1.2, -14, -7.975, 0.8, 18, -1),
                px(-1, -18, -7.75, 17, -14, -6.15),
                px(-1, -18, -6.375, 17, -14, 1),
                px(14, -16, -7.7, 16, -11, -1.25),
                px(-6, -14, 1, 1, 1, 2),
                px(-4.75, 15, 1, -0.25, 18, 2),
                px(-0.25, 1, 1, 1, 18, 2),
                px(-6, 1, 1, -4.75, 18, 2),
                px(15, -14, 1, 22, 1, 2),
                px(16.25, 15, 1, 20.75, 18, 2),
                px(15, 1, 1, 16.25, 18, 2),
                px(20.75, 1, 1, 22, 18, 2))));

        // Verbatim LocoCollision.ForDF11GEndFaceBlock (raised gangway threshold at -15/16)
        map.put(BuiltinShape.DF11G_ENDFACE_COLLISION, rotateTableFromNorth(List.of(
                px(-1, -18, -8, 17, -15, 1),
                px(-16, -16, -8, 2, 21, 1),
                px(14, -16, -8, 32, 21, 1),
                px(-1, 20, -8, 17, 26, 1))));
        map.put(BuiltinShape.DF11G_ENDFACE_OUTLINE, rotateTableFromNorth(List.of(
                px(0, 0, -1, 16, 16, 1))));

        // Hollow EMU gangway corridor frame
        map.put(BuiltinShape.EMU_ENDFACE_GANGWAY, rotateTableFromNorth(List.of(
                px(-16, 0, 0, 1, 36, 3),
                px(15, 0, 0, 32, 36, 3),
                px(1, 32, 0, 15, 38, 3),
                px(-16, 0, 0, 32, 2, 3))));

        // Verbatim LocoCollision.ForHXD3DCabDoorBlock
        map.put(BuiltinShape.HXD3D_CAB_DOOR_CLOSED, rotateTableFromNorth(List.of(
                px(0, 0, -0.5, 16, 16, 0.5))));
        map.put(BuiltinShape.HXD3D_CAB_DOOR_OPEN_OUTLINE, rotateTableFromNorth(List.of(
                px(0, 0, -0.5, 4, 14.75, 0.5),
                px(11, 0, -0.5, 16, 14.75, 0.5))));
        map.put(BuiltinShape.HXD3D_CAB_DOOR_OPEN_COLLISION, rotateTableFromNorth(List.of(
                px(15, 0, 15.5, 16, 14.75, 16.5),
                px(0, 0, 15.5, 1, 14.75, 16.5))));

        // Driving consoles (generic + verbatim CRH1A & CRH2A)
        map.put(BuiltinShape.DRIVING_CONSOLE, rotateTableFromNorth(List.of(
                px(-2, 0, 2, 18, 13, 14),
                px(-2, 13, 4, 18, 18, 12))));
        map.put(BuiltinShape.CRH1A_DRIVING_CONSOLE, rotateTableFromNorth(List.of(
                box(-0.663, 0.0, -0.082, 0.125, 0.875, 0.919),
                box(0.875, 0.0, -0.082, 1.663, 0.875, 0.919),
                box(0.125, 0.0, -0.082, 0.875, 0.8125, 0.0))));
        map.put(BuiltinShape.CRH2A_DRIVING_CONSOLE, rotateTableFromNorth(List.of(
                box(-0.5125, 0.0, 0.45625, 0.125, 1.0, 0.9),
                box(0.125, 0.0, 0.45625, 0.875, 1.0, 0.525),
                box(0.875, 0.0, 0.45625, 1.5125, 1.0, 0.9))));

        // Verbatim LocoCollision.ForPantographBlock (raised 4-box shape)
        map.put(BuiltinShape.PANTOGRAPH_RAISED, rotateTableFromNorth(List.of(
                px(0, 0, -3, 16, 1, 16),
                px(6.5, 1, 5, 9.5, 16, 18),
                px(2.5, 16, 10, 13.5, 24, 18),
                px(-2.5, 24, 3, 18.5, 32, 10))));

        // Verbatim CarriageCollisionShapes.ForCustomRenderedDoorBlock (sliding doors open left/right)
        map.put(BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_LEFT, rotateTableFromNorth(List.of(
                px(-13, 0, 13, 3, 16, 16))));
        map.put(BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_RIGHT, rotateTableFromNorth(List.of(
                px(13, 0, 13, 29, 16, 16))));

        // Verbatim SeatCollision.ForSeatYZBlock
        map.put(BuiltinShape.SEAT_YZ_OUTLINE, rotateTableFromNorth(List.of(
                px(0, 4, 0, 16, 8, 16),
                px(0, 8, 6, 16, 23, 10))));

        // Verbatim SeatCollision.ForRZSeatBlock (6 collision boxes; 16 full outline boxes)
        List<AABB> rzCollision = List.of(
                box(0.8125, 0.0625, 0.375, 0.875, 0.25, 0.625),
                box(0.8125, 0.0, 0.1875, 0.875, 0.0625, 0.8125),
                box(0.125, 0.0625, 0.375, 0.1875, 0.25, 0.625),
                box(0.125, 0.0, 0.1875, 0.1875, 0.0625, 0.8125),
                box(0.1875, 0.0, 0.4375, 0.8125, 0.0625, 0.5625),
                box(0.125, 0.25, 0.0, 0.875, 0.5, 0.75));
        List<AABB> rzOutline = new ArrayList<>(rzCollision);
        rzOutline.addAll(List.of(
                box(0.125, 0.375, 0.578125, 0.875, 1.375, 0.828125),
                box(0.0, 0.25, 0.1875, 0.125, 0.6875, 0.8125),
                box(0.0, 0.25, 0.03125, 0.125, 0.4375, 0.1875),
                box(0.0, 0.6875, 0.0625, 0.125, 0.8125, 0.8125),
                box(0.875, 0.6875, 0.0625, 1.0, 0.8125, 0.8125),
                box(0.875, 0.25, 0.1875, 1.0, 0.6875, 0.8125),
                box(0.875, 0.25, 0.03125, 1.0, 0.4375, 0.1875),
                box(0.15625, 0.6875, 0.8125, 0.84375, 1.125, 0.84375),
                box(0.09375, 0.5625, 0.80625, 0.15625, 1.078125, 0.8375),
                box(0.84375, 0.5625, 0.80625, 0.90625, 1.078125, 0.8375)));
        map.put(BuiltinShape.SEAT_RZ_COLLISION, rotateTableFromNorth(rzCollision));
        map.put(BuiltinShape.SEAT_RZ_OUTLINE, rotateTableFromNorth(List.copyOf(rzOutline)));

        // Verbatim DriverSeatGeometry (CRH2A driver + cab seats)
        map.put(BuiltinShape.SEAT_CRH2A_DRIVER_COLLISION, rotateTableFromNorth(DRIVER_SEAT_ORIGINAL.supports()));
        map.put(BuiltinShape.SEAT_CRH2A_DRIVER_OUTLINE, rotateTableFromNorth(concat(DRIVER_SEAT_ORIGINAL.supports(), DRIVER_SEAT_ORIGINAL.trim())));
        map.put(BuiltinShape.SEAT_CRH2A_CAB_COLLISION, rotateTableFromNorth(DRIVER_SEAT_CAB.supports()));
        map.put(BuiltinShape.SEAT_CRH2A_CAB_OUTLINE, rotateTableFromNorth(concat(DRIVER_SEAT_CAB.supports(), DRIVER_SEAT_CAB.trim())));

        return Map.copyOf(map);
    }

    @SuppressWarnings("unchecked")
    private static List<AABB>[][][][] buildSs7dDoorShapes() {
        List<AABB>[][][][] shapes = (List<AABB>[][][][]) new List<?>[2][2][2][4];
        List<AABB>[] closed = rotateTableFromNorth(List.of(px(0, 0, -1, 16, 16, 1)));
        for (int mirrored = 0; mirrored < 2; mirrored++) {
            for (int upper = 0; upper < 2; upper++) {
                List<AABB> openNorth = List.of(
                        px(10, 0, -1, 16, 16, 1),
                        upper == 0 ? px(0, 0, -1, 10, 2, 1) : px(0, 14, -1, 10, 16, 1),
                        upper == 0 ? px(9.5, 2, -9.5, 11.5, 16, 0.5) : px(9.5, 0, -9.5, 11.5, 14, 0.5));
                if (mirrored == 1) {
                    List<AABB> reflected = new ArrayList<>(openNorth.size());
                    for (AABB b : openNorth) {
                        reflected.add(reflectX(b));
                    }
                    openNorth = List.copyOf(reflected);
                }
                shapes[mirrored][0][upper] = closed;
                shapes[mirrored][1][upper] = rotateTableFromNorth(openNorth);
            }
        }
        return shapes;
    }

    private static SeatGeometry buildOriginalDriverSeat() {
        List<AABB> supports = List.of(
                box(0.5, 0.375, 0.3125, 0.625, 0.625, 0.75),
                box(0.375, 0.375, 0.3125, 0.5, 0.625, 0.75),
                box(0.125, 0.0, 0.152343750, 0.875, 0.375, 0.9375),
                box(0.125, 0.625, 0.125, 0.875, 0.875, 0.875));
        List<AABB> trim = List.of(
                box(0.125, 0.749869932, 0.597809015, 0.875, 1.769420322, 1.211462331),
                box(0.0, 0.625, 0.75, 0.125, 1.0625, 0.9375),
                box(0.0, 0.625, 0.15625, 0.125, 0.8125, 0.75),
                box(0.0, 1.0625, 0.1875, 0.125, 1.1875, 0.9375),
                box(0.875, 1.0625, 0.1875, 1.0, 1.1875, 0.9375),
                box(0.875, 0.625, 0.75, 1.0, 1.0625, 0.9375),
                box(0.875, 0.625, 0.15625, 1.0, 0.8125, 0.75),
                box(0.15625, 1.021865899, 0.959038950, 0.84375, 1.449980909, 1.184205422),
                box(0.09375, 0.912360386, 0.904953521, 0.15625, 1.406674056, 1.145581519),
                box(0.84375, 0.912360386, 0.904953521, 0.90625, 1.406674056, 1.145581519));
        return new SeatGeometry(supports, trim, new Vec(0.5, 0.875 + DRIVER_CUSHION_TO_EYE, 0.5));
    }

    private static SeatGeometry loadCabDriverSeat() {
        InputStream stream = openResource("/data/hexie/crh2a_cab_seat_geometry.json");
        if (stream != null) {
            try (InputStream in = stream) {
                MiniJson.Obj root = MiniJson.parseObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                List<AABB> supports = parseUnitBoxArray(root.getArr("supports"));
                List<AABB> trim = parseUnitBoxArray(root.getArr("trim"));
                MiniJson.Arr top = root.getArr("cushionTop");
                if (!supports.isEmpty() && top != null && top.size() >= 3) {
                    Vec eye = new Vec(
                            top.get(0).asDouble(),
                            top.get(1).asDouble() + DRIVER_CUSHION_TO_EYE,
                            top.get(2).asDouble());
                    return new SeatGeometry(supports, trim, eye);
                }
            } catch (IOException ignored) {
                // Fall back to embedded verbatim geometry below
            }
        }
        List<AABB> supports = List.of(
                box(-0.1875, 0.625, 0.4375, 0.4375, 0.8125, 1.0),
                box(-0.0625, 0.1875, 0.59375, 0.3125, 0.4375, 0.96875),
                box(0.0, 0.30311625, 0.65072125, 0.25, 0.57188375, 0.91177875),
                box(-0.0375, 0.43197125, 0.57186625, 0.2875, 0.69302875, 0.84063375));
        List<AABB> trim = List.of(
                box(-0.15625, 0.73125, 0.875, 0.40625, 1.525, 1.08125),
                box(-0.25, 0.8125, 0.5625, -0.125, 0.9375, 1.0),
                box(0.375, 0.8125, 0.5625, 0.5, 0.9375, 1.0),
                box(-0.1, 1.525, 0.94375, 0.35, 1.775, 1.05625));
        return new SeatGeometry(supports, trim, new Vec(0.125, 0.8125 + DRIVER_CUSHION_TO_EYE, 0.71875));
    }

    // =========================================================================
    // JSON loaders (MiniJson) with verbatim headless fallbacks
    // =========================================================================

    private static Map<String, Map<Face, List<AABB>>> loadJsonPartShapes() {
        InputStream stream = openResource("/data/hexie/vehicle_part_shapes.json");
        if (stream != null) {
            try (InputStream in = stream) {
                return parsePartShapesJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // Fall back to verbatim embedded defaults for headless :core unit tests
            }
        }
        return fallbackJsonPartShapes();
    }

    private static Map<String, Map<Face, List<AABB>>> fallbackJsonPartShapes() {
        Map<String, Map<Face, List<AABB>>> out = new HashMap<>();
        putRotatedPart(out, "centered_panel", List.of(px(0.0, 0.0, -0.5, 16.0, 16.0, 0.5)));
        putRotatedPart(out, "centered_wide_panel", List.of(px(-16.0, 0.0, -0.5, 32.0, 32.0, 0.5)));
        putRotatedPart(out, "centered_wide_single_panel", List.of(px(-16.0, 0.0, -0.5, 32.0, 16.0, 0.5)));
        putRotatedPart(out, "lower_half_slab", List.of(px(0.0, 0.0, 0.0, 16.0, 8.0, 16.0)));

        // df11g_tall_panel has explicit east & west overrides in vehicle_part_shapes.json
        List<AABB> df11gTallNorth = List.of(px(0.0, 0.0, -1.0, 16.0, 32.0, 1.25));
        out.put("df11g_tall_panel", Map.of(
                Face.NORTH, df11gTallNorth,
                Face.EAST, List.of(px(-1.0, 0.0, 0.0, 1.25, 32.0, 16.0)),
                Face.SOUTH, rotateBoxes(df11gTallNorth, Face.SOUTH),
                Face.WEST, List.of(px(14.75, 0.0, 0.0, 17.0, 32.0, 16.0))));

        putRotatedPart(out, "df11g_wide_panel", List.of(px(-16.0, 0.0, -0.25, 32.0, 16.0, 2.0)));

        // df11g_roof has explicit east & west overrides in vehicle_part_shapes.json
        List<AABB> df11gRoofNorth = List.of(
                px(0.0, 0.0, 0.0, 16.0, 8.0, 16.0),
                px(0.0, 8.0, 0.0, 16.0, 16.0, 8.0));
        out.put("df11g_roof", Map.of(
                Face.NORTH, df11gRoofNorth,
                Face.EAST, List.of(
                        px(0.0, 0.0, 0.0, 16.0, 8.0, 16.0),
                        px(0.0, 8.0, 0.0, 8.0, 16.0, 16.0)),
                Face.SOUTH, rotateBoxes(df11gRoofNorth, Face.SOUTH),
                Face.WEST, List.of(
                        px(0.0, 0.0, 0.0, 16.0, 8.0, 16.0),
                        px(8.0, 8.0, 0.0, 16.0, 16.0, 16.0))));

        List<AABB> df11gWideRoofNorth = List.of(
                px(-16.0, 0.0, 0.0, 32.0, 8.0, 16.0),
                px(-16.0, 8.0, 0.0, 32.0, 16.0, 8.0));
        putRotatedPart(out, "df11g_wide_roof", df11gWideRoofNorth);
        putRotatedPart(out, "df11g_mirrored_roof", df11gRoofNorth);
        putRotatedPart(out, "df11g_mirrored_tall_panel", df11gTallNorth);

        // df11g_mirrored_wide_roof has explicit east override (identical to north) in vehicle_part_shapes.json
        out.put("df11g_mirrored_wide_roof", Map.of(
                Face.NORTH, df11gWideRoofNorth,
                Face.EAST, df11gWideRoofNorth,
                Face.SOUTH, rotateBoxes(df11gWideRoofNorth, Face.SOUTH),
                Face.WEST, rotateBoxes(df11gWideRoofNorth, Face.WEST)));

        putRotatedPart(out, "edge_panel_1", List.of(px(0, 0, 0, 16, 16, 1)));
        putRotatedPart(out, "boundary_panel_2", List.of(px(0, 0, -1, 16, 16, 1)));
        putRotatedPart(out, "window_single", List.of(px(0, 0, 15, 16, 16, 17)));
        putRotatedPart(out, "window_double_right", List.of(px(0, 0, 15, 32, 16, 17)));
        putRotatedPart(out, "window_double_left", List.of(px(-16, 0, 15, 16, 16, 17)));
        return Map.copyOf(out);
    }

    private static void putRotatedPart(Map<String, Map<Face, List<AABB>>> out, String key, List<AABB> north) {
        out.put(key, Map.of(
                Face.NORTH, north,
                Face.EAST, rotateBoxes(north, Face.EAST),
                Face.SOUTH, rotateBoxes(north, Face.SOUTH),
                Face.WEST, rotateBoxes(north, Face.WEST)));
    }

    private static Carriage25ModelData loadCarriage25Model(String modelName) {
        InputStream stream = openResource("/data/hexie/carriage25/" + modelName + ".json");
        if (stream != null) {
            try (InputStream in = stream) {
                MiniJson.Obj root = MiniJson.parseObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                Map<String, List<AABB>[]> variants = new HashMap<>();
                AABB bounds = null;
                for (Map.Entry<String, MiniJson.Value> entry : root.entries().entrySet()) {
                    if (!(entry.getValue() instanceof MiniJson.Arr arr)) continue;
                    String key = entry.getKey();
                    if ((key.equals("bounds") || key.equals("render_bounds"))
                            && arr.size() >= 6 && arr.get(0).isPrimitive()) {
                        if (bounds == null || key.equals("bounds")) {
                            bounds = readUnitBox(arr);
                        }
                    } else if (arr.size() > 0 && arr.get(0).isArr()) {
                        List<AABB> north = parseUnitBoxArray(arr);
                        if (!north.isEmpty()) {
                            variants.put(key, rotateTableFromNorth(north));
                        }
                    }
                }
                return new Carriage25ModelData(Map.copyOf(variants), bounds != null ? bounds : UNIT_BOX);
            } catch (IOException ignored) {
                // Fall back below
            }
        }
        return fallbackCarriage25Model(modelName);
    }

    private static Carriage25ModelData fallbackCarriage25Model(String modelName) {
        return switch (modelName) {
            case "carriage25g_ac_kld29" -> new Carriage25ModelData(
                    Map.of(), box(-0.5562499999999999, 0.0, -0.5, 1.55625, 0.7015625, 1.5));
            case "carriage25g_ac_kld40" -> new Carriage25ModelData(
                    Map.of(), box(-0.5562499999999999, 0.0, -1.0, 1.55625, 0.7015625, 2.0));
            case "carriage25g_foldingdoor_ladder" -> new Carriage25ModelData(
                    Map.of("open_collision", rotateTableFromNorth(defaultLadderOpenCollision())),
                    box(-1.1102230246251565e-16, 0.06562500000000004, -0.05624999999999991, 1.0, 1.7515625, 1.0));
            default -> new Carriage25ModelData(Map.of(), UNIT_BOX);
        };
    }

    @SuppressWarnings("unchecked")
    private static List<AABB>[][] loadCarriage25LadderShapes() {
        List<AABB> steps = null;
        AABB cover = null;
        InputStream stream = openResource("/data/hexie/carriage25/carriage25g_foldingdoor_ladder.json");
        if (stream != null) {
            try (InputStream in = stream) {
                MiniJson.Obj data = MiniJson.parseObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                steps = parseUnitBoxArray(data.getArr("open_collision"));
                MiniJson.Arr cov = data.getArr("open_cover");
                if (cov != null && cov.size() >= 6) {
                    cover = readUnitBox(cov);
                }
            } catch (IOException ignored) {
                // Fall back to embedded verbatim coordinates below
            }
        }
        if (steps == null || steps.isEmpty()) {
            steps = defaultLadderOpenCollision();
        }
        if (cover == null) {
            cover = box(0.0703125, 1.0046875, -0.006249999999999978, 0.13281250000000006, 1.7515625, 0.5625);
        }
        List<AABB> left = new ArrayList<>(steps.size() + 1);
        left.addAll(steps);
        left.add(cover);
        List<AABB> right = new ArrayList<>(steps.size() + 1);
        right.addAll(steps);
        right.add(reflectX(cover));

        List<AABB>[][] out = (List<AABB>[][]) new List<?>[3][4];
        out[0] = rotateTableFromNorth(steps);
        out[1] = rotateTableFromNorth(List.copyOf(left));
        out[2] = rotateTableFromNorth(List.copyOf(right));
        return out;
    }

    private static List<AABB> defaultLadderOpenCollision() {
        return List.of(
                box(0, 0, 0.03125, 1, 0.13124999999999998, 1),
                box(0, 0, 0.1875, 1, 0.42500000000000004, 1),
                box(0, 0, 0.26250000000000007, 1, 0.6875, 1),
                box(0, 0, 0.5625, 1, 1.0, 1));
    }

    // =========================================================================
    // Low-level parsing & table helpers
    // =========================================================================

    private static InputStream openResource(String resourcePath) {
        InputStream stream = PackShapeCatalog.class.getResourceAsStream(resourcePath);
        if (stream != null) return stream;
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) return null;
        String relative = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
        return cl.getResourceAsStream(relative);
    }

    private static List<AABB> parsePixelBoxArray(MiniJson.Arr arr) {
        if (arr == null || arr.size() == 0) return List.of();
        List<AABB> out = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            MiniJson.Value v = arr.get(i);
            if (v.isArr() && v.asArr().size() >= 6) {
                MiniJson.Arr b = v.asArr();
                out.add(px(
                        b.get(0).asDouble(), b.get(1).asDouble(), b.get(2).asDouble(),
                        b.get(3).asDouble(), b.get(4).asDouble(), b.get(5).asDouble()));
            }
        }
        return List.copyOf(out);
    }

    private static List<AABB> parseUnitBoxArray(MiniJson.Arr arr) {
        if (arr == null || arr.size() == 0) return List.of();
        List<AABB> out = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            MiniJson.Value v = arr.get(i);
            if (v.isArr() && v.asArr().size() >= 6) {
                out.add(readUnitBox(v.asArr()));
            }
        }
        return List.copyOf(out);
    }

    private static AABB readUnitBox(MiniJson.Arr b) {
        return box(
                b.get(0).asDouble(), b.get(1).asDouble(), b.get(2).asDouble(),
                b.get(3).asDouble(), b.get(4).asDouble(), b.get(5).asDouble());
    }

    private static AABB px(double x0, double y0, double z0, double x1, double y1, double z1) {
        return box(x0 / 16.0, y0 / 16.0, z0 / 16.0, x1 / 16.0, y1 / 16.0, z1 / 16.0);
    }

    private static AABB box(double x0, double y0, double z0, double x1, double y1, double z1) {
        return new AABB(
                Math.min(x0, x1), Math.min(y0, y1), Math.min(z0, z1),
                Math.max(x0, x1), Math.max(y0, y1), Math.max(z0, z1));
    }

    private static List<AABB> concat(List<AABB> a, List<AABB> b) {
        List<AABB> out = new ArrayList<>(a.size() + b.size());
        out.addAll(a);
        out.addAll(b);
        return List.copyOf(out);
    }

    @SuppressWarnings("unchecked")
    private static List<AABB>[] allFacings(List<AABB> boxes) {
        List<AABB> copy = List.copyOf(boxes);
        return (List<AABB>[]) new List<?>[]{copy, copy, copy, copy};
    }

    @SuppressWarnings("unchecked")
    private static List<AABB>[] tableOf(List<AABB> north, List<AABB> east, List<AABB> south, List<AABB> west) {
        return (List<AABB>[]) new List<?>[]{
                List.copyOf(north), List.copyOf(east), List.copyOf(south), List.copyOf(west)
        };
    }

    @SuppressWarnings("unchecked")
    private static List<AABB>[] rotateTableFromNorth(List<AABB> north) {
        List<AABB> copy = List.copyOf(north);
        return (List<AABB>[]) new List<?>[]{
                copy,
                rotateBoxes(copy, Face.EAST),
                rotateBoxes(copy, Face.SOUTH),
                rotateBoxes(copy, Face.WEST)
        };
    }

    private static Face normalizeHorizontal(Face facing) {
        if (facing == Face.EAST || facing == Face.SOUTH || facing == Face.WEST) return facing;
        return Face.NORTH;
    }

    private static int horizontalIndex(Face facing) {
        if (facing == null) return 0;
        return switch (facing) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
    }
}
