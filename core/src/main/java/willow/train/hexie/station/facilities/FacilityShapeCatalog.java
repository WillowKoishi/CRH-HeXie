package willow.train.hexie.station.facilities;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.Face;

/**
 * Pure-Java exact voxel AABB coordinate tables for all Z10 station facility, architecture, and
 * 3x3 ground station sign blocks, extracted verbatim from original {@code H:\hexie}
 * {@code FacilityCollision} and {@code SignCollision.ForGroundStationSignBlock}.
 *
 * <p>All {@link Box6} coordinates are expressed in Minecraft voxel sixteenth units
 * (identical to {@code Block.box(minX, minY, minZ, maxX, maxY, maxZ)}) so platform adapters can
 * build cached {@code VoxelShape} instances with zero coordinate drift.
 */
public final class FacilityShapeCatalog {
    public static final String KEY_ANGLE_BLOCK_22 = "angle_block_22";
    public static final String KEY_CEILING_SHELF = "ceiling_shelf";
    public static final String KEY_ELECTRIC_FENCE_DOOR = "electric_fence_door";
    public static final String KEY_ELECTRIC_FENCE_WALL = "electric_fence_wall";
    public static final String KEY_GREEN_FENCE = "green_fence";
    public static final String KEY_GREEN_FENCE_45 = "green_fence_45";
    public static final String KEY_THIN_PANEL = "thin_panel";
    public static final String KEY_PANEL_2 = "panel_2";
    public static final String KEY_PANEL_4 = "panel_4";
    public static final String KEY_PANEL_HALF = "panel_half";
    public static final String KEY_TICKET_VENDOR = "ticket_vendor";
    public static final String KEY_TURNSTILE = "turnstile";
    public static final String KEY_TURNSTILE_CR = "turnstile_cr";
    public static final String KEY_YZ_TABLE = "yz_table";
    public static final String KEY_GROUND_STATION_SIGN = "ground_station_sign";

    /**
     * Axis-aligned bounding box in voxel sixteenth units ({@code 16.0 == 1.0} block).
     * Coordinates may exceed {@code [0, 16]} for tall/overhanging facilities, and {@code min == max}
     * is valid (e.g., open {@code electric_fence_door_block} flat plane at {@code y = 1}).
     */
    public record Box6(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        public Box6 {
            if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                    || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)) {
                throw new IllegalArgumentException("Box6 coordinates must be finite");
            }
            if (minX > maxX || minY > maxY || minZ > maxZ) {
                throw new IllegalArgumentException(
                        "Box6 min must be <= max: [" + minX + "," + minY + "," + minZ
                                + "]..[" + maxX + "," + maxY + "," + maxZ + "]");
            }
        }

        public double minXBlocks() { return minX / 16.0; }
        public double minYBlocks() { return minY / 16.0; }
        public double minZBlocks() { return minZ / 16.0; }
        public double maxXBlocks() { return maxX / 16.0; }
        public double maxYBlocks() { return maxY / 16.0; }
        public double maxZBlocks() { return maxZ / 16.0; }
    }

    private static Box6 box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return new Box6(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static final List<Box6> FULL_BLOCK = List.of(box(0, 0, 0, 16, 16, 16));

    // -------------------------------------------------------------------------
    // AngleBlock22 (smooth_quartz_angle_22_up) — verbatim FacilityCollision.ForAngleBlock22
    // -------------------------------------------------------------------------

    private static final List<Box6> ANGLE_22_NORTH = List.of(
            box(0.05, 0, 0, 15.95, 2, 6.75),
            box(0.05, 2, 0, 15.95, 4, 6),
            box(0.05, 4, 0, 15.95, 5, 5.5),
            box(0.05, 5, 0, 15.95, 7, 4.75),
            box(0.05, 7, 0, 15.95, 9, 3.75),
            box(0.05, 9, 0, 15.95, 11, 3),
            box(0.05, 11, 0, 15.95, 13, 2.25),
            box(0.05, 13, 0, 15.95, 15, 1.25),
            box(0.05, 15, 0, 15.95, 16, 1));

    private static final List<Box6> ANGLE_22_WEST = List.of(
            box(0, 0, 0.05, 6.75, 2, 15.95),
            box(0, 2, 0.05, 6, 4, 15.95),
            box(0, 4, 0.05, 5.5, 5, 15.95),
            box(0, 5, 0.05, 4.75, 7, 15.95),
            box(0, 7, 0.05, 3.75, 9, 15.95),
            box(0, 9, 0.05, 3, 11, 15.95),
            box(0, 11, 0.05, 2.25, 13, 15.95),
            box(0, 13, 0.05, 1.25, 15, 15.95),
            box(0, 15, 0.05, 1, 16, 15.95));

    private static final List<Box6> ANGLE_22_EAST = List.of(
            box(9.25, 0, 0.05000000000000071, 16, 2, 15.95),
            box(10, 2, 0.05, 16, 4, 15.95),
            box(10.5, 4, 0.05, 16, 5, 15.95),
            box(11.25, 5, 0.05, 16, 7, 15.95),
            box(12.25, 7, 0.05, 16, 9, 15.95),
            box(13, 9, 0.050, 16, 11, 15.95),
            box(13.75, 11, 0.050, 16, 13, 15.95),
            box(14.75, 13, 0.050, 16, 15, 15.95),
            box(15, 15, 0.050, 16, 16, 15.95));

    private static final List<Box6> ANGLE_22_SOUTH = List.of(
            box(0.05, 0, 9.25, 15.95, 2, 16),
            box(0.05, 2, 10, 15.95, 4, 16),
            box(0.05, 4, 10.5, 15.95, 5, 16),
            box(0.05, 5, 11.25, 15.95, 7, 16),
            box(0.05, 7, 12.25, 15.95, 9, 16),
            box(0.05, 9, 13, 15.95, 11, 16),
            box(0.05, 11, 13.75, 15.95, 13, 16),
            box(0.05, 13, 14.75, 15.95, 15, 16),
            box(0.05, 15, 15, 15.95, 16, 16));

    // -------------------------------------------------------------------------
    // CeilingShelfBlock, ElectricFenceDoor, ElectricFenceWall, TicketVendorBlock
    // -------------------------------------------------------------------------

    private static final List<Box6> CEILING_SHELF = List.of(box(0, 8, 0, 16, 16, 16));
    private static final List<Box6> ELECTRIC_FENCE_CLOSED = List.of(box(1, 1, 1, 15, 24, 15));
    private static final List<Box6> ELECTRIC_FENCE_DOOR_OPEN = List.of(box(1, 1, 1, 15, 1, 15));
    private static final List<Box6> TICKET_VENDOR = List.of(box(0, 0, 0, 16, 32, 16));

    // -------------------------------------------------------------------------
    // GreenInsulationFenceBlock (green_fence variant 0, green_fence_45 variant 1)
    // Verbatim FacilityCollision.ForGreenInsulationFenceBlock
    // -------------------------------------------------------------------------

    private static final List<Box6> GREEN_FENCE_SOUTH_RH = List.of(
            box(8, 0, 15, 16, 32, 16), box(0, 0, 15, 8, 32, 16),
            box(-16, 0, 15, -8, 32, 16), box(-8, 0, 15, 0, 32, 16),
            box(-16, 0, 16, -8, 32, 17), box(-8, 0, 16, 0, 32, 17),
            box(8, 0, 16, 16, 32, 17), box(0, 0, 16, 8, 32, 17),
            box(-16, 0, 17, -8, 32, 18), box(-8, 0, 17, 0, 32, 18),
            box(8, 0, 17, 16, 32, 18), box(0, 0, 17, 8, 32, 18),
            box(-16, 0, 14, -8, 32, 15), box(-8, 0, 14, 0, 32, 15),
            box(8, 0, 14, 16, 32, 15), box(0, 0, 14, 8, 32, 15));

    private static final List<Box6> GREEN_FENCE_EAST_RH = List.of(
            box(15, 0, 0, 16, 32, 8), box(15, 0, 8, 16, 32, 16),
            box(15, 0, 24, 16, 32, 32), box(15, 0, 16, 16, 32, 24),
            box(16, 0, 24, 17, 32, 32), box(16, 0, 16, 17, 32, 24),
            box(16, 0, 0, 17, 32, 8), box(16, 0, 8, 17, 32, 16),
            box(17, 0, 24, 18, 32, 32), box(17, 0, 16, 18, 32, 24),
            box(17, 0, 0, 18, 32, 8), box(17, 0, 8, 18, 32, 16),
            box(14, 0, 24, 15, 32, 32), box(14, 0, 16, 15, 32, 24),
            box(14, 0, 0, 15, 32, 8), box(14, 0, 8, 15, 32, 16));

    private static final List<Box6> GREEN_FENCE_NORTH_RH = List.of(
            box(0, 0, 0, 8, 32, 1), box(8, 0, 0, 16, 32, 1),
            box(24, 0, 0, 32, 32, 1), box(16, 0, 0, 24, 32, 1),
            box(24, 0, -1, 32, 32, 0), box(16, 0, -1, 24, 32, 0),
            box(0, 0, -1, 8, 32, 0), box(8, 0, -1, 16, 32, 0),
            box(24, 0, -2, 32, 32, -1), box(16, 0, -2, 24, 32, -1),
            box(0, 0, -2, 8, 32, -1), box(8, 0, -2, 16, 32, -1),
            box(24, 0, 1, 32, 32, 2), box(16, 0, 1, 24, 32, 2),
            box(0, 0, 1, 8, 32, 2), box(8, 0, 1, 16, 32, 2));

    private static final List<Box6> GREEN_FENCE_WEST_RH = List.of(
            box(0, 0, 8, 1, 32, 16), box(0, 0, 0, 1, 32, 8),
            box(0, 0, -16, 1, 32, -8), box(0, 0, -8, 1, 32, 0),
            box(-1, 0, -16, 0, 32, -8), box(-1, 0, -8, 0, 32, 0),
            box(-1, 0, 8, 0, 32, 16), box(-1, 0, 0, 0, 32, 8),
            box(-2, 0, -16, -1, 32, -8), box(-2, 0, -8, -1, 32, 0),
            box(-2, 0, 8, -1, 32, 16), box(-2, 0, 0, -1, 32, 8),
            box(1, 0, -16, 2, 32, -8), box(1, 0, -8, 2, 32, 0),
            box(1, 0, 8, 2, 32, 16), box(1, 0, 0, 2, 32, 8));

    private static final List<Box6> GREEN_FENCE_SOUTH_LH = List.of(
            box(24, 0, 15, 32, 32, 16), box(16, 0, 15, 24, 32, 16),
            box(0, 0, 15, 8, 32, 16), box(8, 0, 15, 16, 32, 16),
            box(0, 0, 16, 8, 32, 17), box(8, 0, 16, 16, 32, 17),
            box(24, 0, 16, 32, 32, 17), box(16, 0, 16, 24, 32, 17),
            box(0, 0, 17, 8, 32, 18), box(8, 0, 17, 16, 32, 18),
            box(24, 0, 17, 32, 32, 18), box(16, 0, 17, 24, 32, 18),
            box(0, 0, 14, 8, 32, 15), box(8, 0, 14, 16, 32, 15),
            box(24, 0, 14, 32, 32, 15), box(16, 0, 14, 24, 32, 15));

    private static final List<Box6> GREEN_FENCE_WEST_LH = List.of(
            box(0, 0, 24, 1, 32, 32), box(0, 0, 16, 1, 32, 24),
            box(0, 0, 0, 1, 32, 8), box(0, 0, 8, 1, 32, 16),
            box(-1, 0, 0, 0, 32, 8), box(-1, 0, 8, 0, 32, 16),
            box(-1, 0, 24, 0, 32, 32), box(-1, 0, 16, 0, 32, 24),
            box(-2, 0, 0, -1, 32, 8), box(-2, 0, 8, -1, 32, 16),
            box(-2, 0, 24, -1, 32, 32), box(-2, 0, 16, -1, 32, 24),
            box(1, 0, 0, 2, 32, 8), box(1, 0, 8, 2, 32, 16),
            box(1, 0, 24, 2, 32, 32), box(1, 0, 16, 2, 32, 24));

    private static final List<Box6> GREEN_FENCE_NORTH_LH = List.of(
            box(-16, 0, 0, -8, 32, 1), box(-8, 0, 0, 0, 32, 1),
            box(8, 0, 0, 16, 32, 1), box(0, 0, 0, 8, 32, 1),
            box(8, 0, -1, 16, 32, 0), box(0, 0, -1, 8, 32, 0),
            box(-16, 0, -1, -8, 32, 0), box(-8, 0, -1, 0, 32, 0),
            box(8, 0, -2, 16, 32, -1), box(0, 0, -2, 8, 32, -1),
            box(-16, 0, -2, -8, 32, -1), box(-8, 0, -2, 0, 32, -1),
            box(8, 0, 1, 16, 32, 2), box(0, 0, 1, 8, 32, 2),
            box(-16, 0, 1, -8, 32, 2), box(-8, 0, 1, 0, 32, 2));

    private static final List<Box6> GREEN_FENCE_EAST_LH = List.of(
            box(15, 0, -16, 16, 32, -8), box(15, 0, -8, 16, 32, 0),
            box(15, 0, 8, 16, 32, 16), box(15, 0, 0, 16, 32, 8),
            box(16, 0, 8, 17, 32, 16), box(16, 0, 0, 17, 32, 8),
            box(16, 0, -16, 17, 32, -8), box(16, 0, -8, 17, 32, 0),
            box(17, 0, 8, 18, 32, 16), box(17, 0, 0, 18, 32, 8),
            box(17, 0, -16, 18, 32, -8), box(17, 0, -8, 18, 32, 0),
            box(14, 0, 8, 15, 32, 16), box(14, 0, 0, 15, 32, 8),
            box(14, 0, -16, 15, 32, -8), box(14, 0, -8, 15, 32, 0));

    private static final List<Box6> GREEN_FENCE_45_NORTH_SOUTH = List.of(
            box(15, 0, 0, 16, 32, 1), box(14, 0, 1, 15, 32, 2),
            box(12, 0, 3, 13, 32, 4), box(13, 0, 2, 14, 32, 3),
            box(8, 0, 7, 9, 32, 8), box(9, 0, 6, 10, 32, 7),
            box(10, 0, 5, 11, 32, 6), box(11, 0, 4, 12, 32, 5),
            box(4, 0, 11, 5, 32, 12), box(5, 0, 10, 6, 32, 11),
            box(6, 0, 9, 7, 32, 10), box(7, 0, 8, 8, 32, 9),
            box(0, 0, 15, 1, 32, 16), box(1, 0, 14, 2, 32, 15),
            box(2, 0, 13, 3, 32, 14), box(3, 0, 12, 4, 32, 13));

    private static final List<Box6> GREEN_FENCE_45_WEST_EAST = List.of(
            box(0, 0, 0, 1, 32, 1), box(1, 0, 1, 2, 32, 2),
            box(3, 0, 3, 4, 32, 4), box(2, 0, 2, 3, 32, 3),
            box(7, 0, 7, 8, 32, 8), box(6, 0, 6, 7, 32, 7),
            box(5, 0, 5, 6, 32, 6), box(4, 0, 4, 5, 32, 5),
            box(11, 0, 11, 12, 32, 12), box(10, 0, 10, 11, 32, 11),
            box(9, 0, 9, 10, 32, 10), box(8, 0, 8, 9, 32, 9),
            box(15, 0, 15, 16, 32, 16), box(14, 0, 14, 15, 32, 15),
            box(13, 0, 13, 14, 32, 14), box(12, 0, 12, 13, 32, 13));

    // -------------------------------------------------------------------------
    // TurnstileBlock (turns_a_block) — verbatim FacilityCollision.ForTurnstileBlock
    // -------------------------------------------------------------------------

    private static final List<Box6> TURNSTILE_NORTH_OPEN = List.of(
            box(0, 0, 0, 1, 14, 16), box(12.5, 0, 0, 16, 14, 16));
    private static final List<Box6> TURNSTILE_SOUTH_OPEN = List.of(
            box(0, 0, 0, 3.5, 14, 16), box(15, 0, 0, 16, 14, 16));
    private static final List<Box6> TURNSTILE_EAST_OPEN = List.of(
            box(0, 0, 0, 16, 14, 1), box(0, 0, 12.5, 16, 14, 16));
    private static final List<Box6> TURNSTILE_WEST_OPEN = List.of(
            box(0, 0, 0, 16, 14, 3.5), box(0, 0, 15, 16, 14, 16));

    private static final List<Box6> TURNSTILE_NORTH_CLOSED = List.of(
            box(0, 0, 0, 1, 24, 16), box(12.5, 0, 0, 16, 24, 16),
            box(0, 0, 6, 16, 24, 10));
    private static final List<Box6> TURNSTILE_SOUTH_CLOSED = List.of(
            box(0, 0, 0, 3.5, 24, 16), box(15, 0, 0, 16, 24, 16),
            box(0, 0, 6, 16, 24, 10));
    private static final List<Box6> TURNSTILE_EAST_CLOSED = List.of(
            box(0, 0, 0, 16, 24, 1), box(0, 0, 12.5, 16, 24, 16),
            box(6, 0, 0, 10, 24, 16));
    private static final List<Box6> TURNSTILE_WEST_CLOSED = List.of(
            box(0, 0, 0, 16, 24, 3.5), box(0, 0, 15, 16, 24, 16),
            box(6, 0, 0, 10, 24, 16));

    // -------------------------------------------------------------------------
    // TurnstileCRBlock (turns_b_block) — verbatim FacilityCollision.ForTurnstileCRBlock
    // Preserves the exact original N/S swap (NORTH -> S_*, SOUTH -> N_*) per Override #1.
    // -------------------------------------------------------------------------

    private static final List<Box6> TURNSTILE_CR_S_OPEN = List.of(
            box(15, 0, -5, 16, 18, 21), box(0, 0, -5, 4, 18, 21));
    private static final List<Box6> TURNSTILE_CR_S_CLOSED = List.of(
            box(15, 0, -5, 16, 18, 21), box(0, 0, -5, 4, 18, 21),
            box(4, 0, 9, 15, 18, 10));

    private static final List<Box6> TURNSTILE_CR_N_OPEN = List.of(
            box(12, 0, -5, 16, 18, 21), box(0, 0, -5, 1, 18, 21));
    private static final List<Box6> TURNSTILE_CR_N_CLOSED = List.of(
            box(12, 0, -5, 16, 18, 21), box(0, 0, -5, 1, 18, 21),
            box(1, 0, 6, 12, 18, 7));

    private static final List<Box6> TURNSTILE_CR_E_OPEN = List.of(
            box(-5, 0, 15, 21, 18, 16), box(-5, 0, 0, 21, 18, 4));
    private static final List<Box6> TURNSTILE_CR_E_CLOSED = List.of(
            box(-5, 0, 15, 21, 18, 16), box(-5, 0, 0, 21, 18, 4),
            box(6, 0, 4, 7, 18, 15));

    private static final List<Box6> TURNSTILE_CR_W_OPEN = List.of(
            box(-5, 0, 0, 21, 18, 1), box(-5, 0, 12, 21, 18, 16));
    private static final List<Box6> TURNSTILE_CR_W_CLOSED = List.of(
            box(-5, 0, 0, 21, 18, 1), box(-5, 0, 12, 21, 18, 16),
            box(9, 0, 1, 10, 18, 12));

    // -------------------------------------------------------------------------
    // YZTableBlock (yz_table) — verbatim FacilityCollision.ForYZTableBlock
    // -------------------------------------------------------------------------

    private static final List<Box6> YZ_TABLE_NORTH = List.of(box(3, 14, 0, 13, 15, 8));
    private static final List<Box6> YZ_TABLE_SOUTH = List.of(box(3, 14, 8, 13, 15, 16));
    private static final List<Box6> YZ_TABLE_EAST = List.of(box(8, 14, 3, 16, 15, 13));
    private static final List<Box6> YZ_TABLE_WEST = List.of(box(0, 14, 3, 8, 15, 13));

    // -------------------------------------------------------------------------
    // GroundStationSignBlock (ground_station_sign) — verbatim SignCollision.ForGroundStationSignBlock
    // -------------------------------------------------------------------------

    private static final double[][] GROUND_STATION_SIGN_MEMBERS = {
            {-10, 0, -7, 40},
            {23, 0, 26, 40},
            {-7, 22, 23, 24},
            {-8, 24, 24, 43}
    };

    private FacilityShapeCatalog() {}

    /**
     * Unified lookup returning exact voxel sixteenth {@link Box6} lists for any Z10 facility key
     * (with or without a {@code "hexie:"} namespace prefix).
     *
     * <p>Parameter mapping for multi-attribute blocks:
     * <ul>
     *   <li>{@code electric_fence_door}: {@code open} selects open flat plane vs closed 24px barrier.</li>
     *   <li>{@code green_fence}: {@code partOrVariant} is {@code variantType} ({@code 0} straight, non-zero 45°),
     *       {@code open} is {@code rightHinge} ({@code true} = RIGHT, {@code false} = LEFT).</li>
     *   <li>{@code green_fence_45}: forces {@code variantType = 1}; {@code open} is {@code rightHinge}.</li>
     *   <li>{@code thin_panel}: {@code partOrVariant} is thickness in sixteenths (e.g., {@code 2}, {@code 4}, {@code 8}).</li>
     *   <li>{@code turnstile} / {@code turnstile_cr}: {@code open} selects open vs closed collision geometry
     *       (for {@code TurnstileBlock.getShape}, pass {@code open = true} or call {@link #turnstileOutline(Face)}).</li>
     *   <li>{@code ground_station_sign}: {@code partOrVariant} is 3x3 {@code part} index {@code 0..8}.</li>
     * </ul>
     */
    public static List<Box6> shapeBoxes(String facilityKey, Face facing, int partOrVariant, boolean open) {
        Objects.requireNonNull(facilityKey, "facilityKey");
        String key = normalizeKey(facilityKey);
        return switch (key) {
            case KEY_ANGLE_BLOCK_22, "smooth_quartz_angle_22_up" -> angleBlock22(facing);
            case KEY_CEILING_SHELF, "ceilin_shelf" -> ceilingShelf();
            case KEY_ELECTRIC_FENCE_DOOR, "electric_fence_door_block" -> electricFenceDoor(open);
            case KEY_ELECTRIC_FENCE_WALL, "electric_fence_wall_block" -> electricFenceWall();
            case KEY_GREEN_FENCE -> greenInsulationFence(partOrVariant, facing, open);
            case KEY_GREEN_FENCE_45 -> greenInsulationFence(1, facing, open);
            case KEY_THIN_PANEL -> thinPanel(partOrVariant, facing);
            case KEY_PANEL_2, "smooth_quartz_panel_2" -> thinPanel(2.0, facing);
            case KEY_PANEL_4, "smooth_quartz_panel_4" -> thinPanel(4.0, facing);
            case KEY_PANEL_HALF, "smooth_quartz_panel_half", "boiling_water_place" -> thinPanel(8.0, facing);
            case KEY_TICKET_VENDOR -> ticketVendor();
            case KEY_TURNSTILE, "turns_a_block" -> turnstile(facing, open);
            case KEY_TURNSTILE_CR, "turns_b_block" -> turnstileCr(facing, open);
            case KEY_YZ_TABLE -> yzTable(facing);
            case KEY_GROUND_STATION_SIGN -> groundStationSign(facing, partOrVariant);
            default -> throw new IllegalArgumentException("Unknown facilityKey: " + facilityKey);
        };
    }

    public static List<Box6> angleBlock22(Face facing) {
        if (facing == null) return ANGLE_22_EAST;
        return switch (facing) {
            case NORTH -> ANGLE_22_NORTH;
            case SOUTH -> ANGLE_22_SOUTH;
            case WEST -> ANGLE_22_WEST;
            default -> ANGLE_22_EAST;
        };
    }

    public static List<Box6> ceilingShelf() {
        return CEILING_SHELF;
    }

    public static List<Box6> electricFenceDoor(boolean open) {
        return open ? ELECTRIC_FENCE_DOOR_OPEN : ELECTRIC_FENCE_CLOSED;
    }

    public static List<Box6> electricFenceWall() {
        return ELECTRIC_FENCE_CLOSED;
    }

    public static List<Box6> greenInsulationFence(int variantType, Face facing, boolean rightHinge) {
        Face f = facing == null ? Face.EAST : facing;
        if (variantType == 0) {
            if (rightHinge) {
                return switch (f) {
                    case NORTH -> GREEN_FENCE_NORTH_RH;
                    case SOUTH -> GREEN_FENCE_SOUTH_RH;
                    case WEST -> GREEN_FENCE_WEST_RH;
                    default -> GREEN_FENCE_EAST_RH;
                };
            }
            return switch (f) {
                case NORTH -> GREEN_FENCE_NORTH_LH;
                case SOUTH -> GREEN_FENCE_SOUTH_LH;
                case WEST -> GREEN_FENCE_WEST_LH;
                default -> GREEN_FENCE_EAST_LH;
            };
        }
        if (rightHinge) {
            return (f == Face.EAST || f == Face.WEST) ? GREEN_FENCE_45_WEST_EAST : GREEN_FENCE_45_NORTH_SOUTH;
        }
        return (f == Face.EAST || f == Face.WEST) ? GREEN_FENCE_45_NORTH_SOUTH : GREEN_FENCE_45_WEST_EAST;
    }

    /** Exact horizontal rotation of {@code (0, 0, 0, 16, 16, thickness)} matching {@code DirectionalShape}. */
    public static List<Box6> thinPanel(double thicknessSixteenths, Face facing) {
        if (!Double.isFinite(thicknessSixteenths) || thicknessSixteenths < 0.0) {
            throw new IllegalArgumentException("Invalid thin panel thickness: " + thicknessSixteenths);
        }
        return List.of(rotateHorizontalSixteenths(box(0, 0, 0, 16, 16, thicknessSixteenths), facing));
    }

    /** Rotates an authored NORTH-facing box in sixteenth units identically to {@code DirectionalShape.rotate}. */
    public static Box6 rotateHorizontalSixteenths(Box6 northBox, Face facing) {
        Objects.requireNonNull(northBox, "northBox");
        if (facing == null) return northBox;
        return switch (facing) {
            case EAST -> box(16.0 - northBox.maxZ(), northBox.minY(), northBox.minX(),
                    16.0 - northBox.minZ(), northBox.maxY(), northBox.maxX());
            case SOUTH -> box(16.0 - northBox.maxX(), northBox.minY(), 16.0 - northBox.maxZ(),
                    16.0 - northBox.minX(), northBox.maxY(), 16.0 - northBox.minZ());
            case WEST -> box(northBox.minZ(), northBox.minY(), 16.0 - northBox.maxX(),
                    northBox.maxZ(), northBox.maxY(), 16.0 - northBox.minX());
            default -> northBox;
        };
    }

    public static List<Box6> ticketVendor() {
        return TICKET_VENDOR;
    }

    /** Collision shape for {@code turns_a_block} ({@code TurnstileBlock.getCollisionShape}). */
    public static List<Box6> turnstile(Face facing, boolean open) {
        if (facing == null) return FULL_BLOCK;
        return switch (facing) {
            case SOUTH -> open ? TURNSTILE_SOUTH_OPEN : TURNSTILE_SOUTH_CLOSED;
            case NORTH -> open ? TURNSTILE_NORTH_OPEN : TURNSTILE_NORTH_CLOSED;
            case EAST -> open ? TURNSTILE_EAST_OPEN : TURNSTILE_EAST_CLOSED;
            case WEST -> open ? TURNSTILE_WEST_OPEN : TURNSTILE_WEST_CLOSED;
            default -> FULL_BLOCK;
        };
    }

    /** Outline shape for {@code turns_a_block} ({@code TurnstileBlock.getShape}, always uses open side walls). */
    public static List<Box6> turnstileOutline(Face facing) {
        return turnstile(facing, true);
    }

    /**
     * Shape for {@code turns_b_block} ({@code TurnstileCRBlock.getShape}).
     * Explicitly preserves the verbatim original {@code H:\hexie} N/S swap
     * ({@code NORTH -> S_*}, {@code SOUTH -> N_*}, {@code default -> S_*}).
     */
    public static List<Box6> turnstileCr(Face facing, boolean open) {
        if (facing == null) return open ? TURNSTILE_CR_S_OPEN : TURNSTILE_CR_S_CLOSED;
        return switch (facing) {
            case NORTH -> open ? TURNSTILE_CR_S_OPEN : TURNSTILE_CR_S_CLOSED;
            case SOUTH -> open ? TURNSTILE_CR_N_OPEN : TURNSTILE_CR_N_CLOSED;
            case EAST -> open ? TURNSTILE_CR_E_OPEN : TURNSTILE_CR_E_CLOSED;
            case WEST -> open ? TURNSTILE_CR_W_OPEN : TURNSTILE_CR_W_CLOSED;
            default -> open ? TURNSTILE_CR_S_OPEN : TURNSTILE_CR_S_CLOSED;
        };
    }

    public static List<Box6> yzTable(Face facing) {
        if (facing == null) return YZ_TABLE_NORTH;
        return switch (facing) {
            case SOUTH -> YZ_TABLE_SOUTH;
            case EAST -> YZ_TABLE_EAST;
            case WEST -> YZ_TABLE_WEST;
            default -> YZ_TABLE_NORTH;
        };
    }

    /** Per-cell clipped structural members for 3x3 {@code ground_station_sign} ({@code part 0..8}). */
    public static List<Box6> groundStationSign(Face facing, int part) {
        if (part < 0 || part > 8) return List.of();
        Face f = facing == null ? Face.NORTH : facing;
        int x = (part % 3) - 1;
        int y = part / 3;
        List<Box6> out = new ArrayList<>(4);
        for (double[] member : GROUND_STATION_SIGN_MEMBERS) {
            double left = Math.max(0.0, member[0] - x * 16.0);
            double right = Math.min(16.0, member[2] - x * 16.0);
            double bottom = Math.max(0.0, member[1] - y * 16.0);
            double top = Math.min(16.0, member[3] - y * 16.0);
            if (left >= right || bottom >= top) continue;
            if (f == Face.SOUTH) {
                double old = left;
                left = 16.0 - right;
                right = 16.0 - old;
            }
            if (f == Face.NORTH || f == Face.SOUTH) {
                out.add(box(left, bottom, 6.0, right, top, 10.0));
            } else if (f == Face.WEST) {
                out.add(box(6.0, bottom, 16.0 - right, 10.0, top, 16.0 - left));
            } else {
                out.add(box(6.0, bottom, left, 10.0, top, right));
            }
        }
        return List.copyOf(out);
    }

    private static String normalizeKey(String raw) {
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        int colon = lower.indexOf(':');
        return colon >= 0 ? lower.substring(colon + 1) : lower;
    }
}
