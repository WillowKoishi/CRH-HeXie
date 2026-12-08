package willow.train.hexie.base.collision;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.util.MiniJson;

/**
 * Pure-Java Z0 seat anchor, eye-height, console-alignment, mob-yield occupancy, and safe dismount solver
 * faithfully preserving original {@code H:\hexie} contracts:
 * <ul>
 *   <li>{@code RZSeatBlock.EYE_HEIGHT = 1.2}, {@code SeatYZBlock.EYE_HEIGHT = 1.2}, and FreePlace seat
 *       eye height {@code 1.2} ({@link #EYE_HEIGHT}).</li>
 *   <li>{@code DriverSeatGeometry.original()}: cushion top {@code (0.5, 0.875, 0.5)} + {@code 14/16}
 *       = {@code (0.5, 1.75, 0.5)}.</li>
 *   <li>{@code DriverSeatGeometry.cab()}: loaded from {@code /data/hexie/crh2a_cab_seat_geometry.json}
 *       with cushion top {@code (0.125, 0.8125, 0.71875)} + {@code 14/16} = {@code (0.125, 1.6875, 0.71875)},
 *       rotated horizontally by {@link BlockRotation#rotate(Vec, Face)}.</li>
 *   <li>{@code ConsoleSeatPlacement} / {@code DrivingConsoleSeats.consoleFacing}: horizontal scan
 *       {@code NORTH, EAST, SOUTH, WEST} matching an adjacent driving console facing outward from the seat.</li>
 *   <li>{@code TrainSeatDismount}: 1 block behind the operation point away from its driving console,
 *       validated for headroom and floor support over {@link BlockSpace} + {@link CarriageCollisionVolume},
 *       with deterministic aisle/neighbor fallback and a guaranteed above-seat top fallback (never inside
 *       a seat collision box).</li>
 *   <li>Mob-yield occupancy rule ({@code SnapshotCarriageSeats}, {@code PassengerSeatInteraction},
 *       {@code SeatBlockInteract}, {@code FreePlaceBlock}): a non-player mob yields its seat/quadrant to a
 *       boarding player, whereas another player is never displaced.</li>
 * </ul>
 */
public final class SeatDismountSolver {

    // =========================================================================
    // 1. Verbatim H:\hexie Seat & Eye-Height Constants
    // =========================================================================

    /** Verbatim {@code RZSeatBlock.EYE_HEIGHT} / {@code SeatYZBlock.EYE_HEIGHT} / FreePlace seat eye height (m). */
    public static final double EYE_HEIGHT = 1.2;
    /** Alias for {@link #EYE_HEIGHT} for passenger seats (RZ, YZ, FreePlace). */
    public static final double PASSENGER_EYE_HEIGHT = EYE_HEIGHT;
    /** Verbatim {@code DriverSeatGeometry.Bounds.northEye()} offset above seat cushion top ({@code 14.0 / 16.0} m). */
    public static final double DRIVER_EYE_ABOVE_CUSHION = 14.0 / 16.0;
    /** Verbatim {@code CRH2DriverSeatBlock.DRIVER_EYE_HEIGHT} = {@code 0.875 + 14.0 / 16.0} = {@code 1.75} m. */
    public static final double DRIVER_ORIGINAL_EYE_HEIGHT = 0.875 + DRIVER_EYE_ABOVE_CUSHION;
    /** Verbatim {@code crh2a_cab_seat_geometry.json} eye height = {@code 0.8125 + 14.0 / 16.0} = {@code 1.6875} m. */
    public static final double DRIVER_CAB_EYE_HEIGHT = 0.8125 + DRIVER_EYE_ABOVE_CUSHION;

    public static final String CAB_SEAT_GEOMETRY_RESOURCE = "/data/hexie/crh2a_cab_seat_geometry.json";

    /** Standard Minecraft standing player hitbox width (m) and height (m). */
    public static final double DEFAULT_PLAYER_WIDTH = 0.6;
    public static final double DEFAULT_PLAYER_HEIGHT = 1.8;

    /**
     * Minimum Y offset above integer cell floor when falling back onto a passenger seat cell
     * so feet are strictly above both YZ ({@code 0..0.375} / {@code 0..0.4375}) and RZ ({@code 0..0.50}) seat boxes.
     */
    public static final double PASSENGER_FALLBACK_Y_OFFSET = 0.52;
    /** Safety clearance margin added above a seat's known/baked top surface on fallback dismount. */
    public static final double TOP_CLEARANCE_EPS = 0.02;
    /** Verbatim {@code FreePlaceBlock.findSeatNear} squared distance threshold ({@code 0.2^2 = 0.04}). */
    public static final double FREE_PLACE_SEAT_MATCH_DIST_SQ = 0.04;

    // Known HeXie seat and driving-console block IDs
    public static final BlockId BLOCK_SEAT_RZ = BlockId.hexie("seat_rz");
    public static final BlockId BLOCK_SEAT_YZ = BlockId.hexie("seat_yz");
    public static final BlockId BLOCK_SEAT_YZ_22 = BlockId.hexie("yz_seat22");
    public static final BlockId BLOCK_CRH2A_DRIVER_SEAT = BlockId.hexie("crh2a_driver_seat");
    public static final BlockId BLOCK_CRH2A_CAB_SEAT = BlockId.hexie("crh2a_cab_seat");
    public static final BlockId BLOCK_FREE_PLACE = BlockId.hexie("free_place");
    public static final BlockId BLOCK_FREE_PLACE_SOFT_SEAT = BlockId.hexie("free_place_soft_seat");

    public static final BlockId BLOCK_CRH2A_DRIVING_CONSOLE = BlockId.hexie("crh2a_driving_console");
    public static final BlockId BLOCK_CRH2A_NONSTANDARD_DRIVING_CONSOLE = BlockId.hexie("crh2a_nonstandard_driving_console");
    public static final BlockId BLOCK_CRH1A_DRIVING_CONSOLE = BlockId.hexie("crh1a_driving_console");

    private static final String FREE_PLACE_HARD_SEAT_MODEL = "hard_seat";
    private static final String FREE_PLACE_SOFT_SEAT_MODEL = "soft_seat";

    /** Verbatim {@code FreePlaceConfig.HARD_SEAT_LOCAL_OFFSETS} relative to block center {@code (0.5, 0, 0.5)}. */
    private static final Vec[] FREE_PLACE_HARD_SEAT_OFFSETS = {
            new Vec(-0.25, 0.0, -0.3125),
            new Vec(0.25, 0.0, -0.3125),
            new Vec(0.25, 0.0, 0.3125),
            new Vec(-0.25, 0.0, 0.3125)
    };
    private static final Vec FREE_PLACE_SOFT_SEAT_OFFSET = new Vec(0.0, -0.5, 0.0);

    /** Verbatim MC {@code Direction.Plane.HORIZONTAL} iteration order ({@code NORTH, EAST, SOUTH, WEST}). */
    private static final Face[] HORIZONTALS = {Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST};

    private static final double BODY_SIDE_SHRINK = 0.002;
    private static final double BODY_BOTTOM_CLEARANCE = 0.002;
    private static final double BODY_TOP_CLEARANCE = 0.002;
    private static final double BODY_OVERLAP_EPS = 1.0e-4;
    private static final double FLOOR_SNAP_EPS = 1.0e-4;
    private static final double SEAT_Y_MATCH_TOL = 1.0e-3;
    private static final double SEAT_STEP_OVER_Y = 0.90;
    private static final double MAX_FLOOR_DROP = 0.75;
    private static final double MAX_AISLE_SURFACE_STEP = 0.30;
    private static final double MAX_SLAB_SURFACE_STEP = 0.55;
    private static final double PROBE_EXTRA_Y = 0.05;

    private static final Set<String> HAZARD_MINECRAFT_PATHS = Set.of(
            "lava", "fire", "soul_fire", "campfire", "soul_campfire",
            "magma_block", "cactus", "sweet_berry_bush", "wither_rose", "powder_snow"
    );

    private static final Set<String> PASSABLE_MINECRAFT_PATHS = Set.of(
            "air", "cave_air", "void_air", "light",
            "torch", "wall_torch", "soul_torch", "soul_wall_torch", "redstone_torch", "redstone_wall_torch",
            "lever", "tripwire", "string", "redstone_wire",
            "rail", "powered_rail", "detector_rail", "activator_rail",
            "short_grass", "tall_grass", "fern", "large_fern", "dead_bush",
            "vine", "glow_lichen", "sculk_vein", "structure_void"
    );

    private static final Set<String> PASSABLE_HEXIE_PATHS = Set.of(
            "train_no_block", "train_speed_block", "train_bottom_panel_block", "laquered_board_block",
            "crh2a_electronic_signage", "crh2a_carriage_number_display", "megaphone"
    );

    private static final DriverSeatData ORIGINAL_DRIVER_SEAT = buildOriginalDriverSeat();
    private static final DriverSeatData CAB_DRIVER_SEAT = loadCabDriverSeat();

    private SeatDismountSolver() {}

    // =========================================================================
    // 2. Public Value Types
    // =========================================================================

    /** Recognized seat archetypes for anchor, eye-height, and fallback top clearance computation. */
    public enum SeatKind {
        RZ,
        YZ,
        CRH2A_DRIVER,
        CRH2A_CAB,
        FREE_PLACE_HARD,
        FREE_PLACE_SOFT,
        GENERIC
    }

    /**
     * Pure-Java equivalent of {@code DriverSeatGeometry} holding north-facing support collision boxes,
     * decorative trim boxes, cushion top coordinate, and pre-rotated eye positions for all 4 horizontal facings.
     */
    public static final class DriverSeatData {
        private final List<AABB> northSupports;
        private final List<AABB> northTrim;
        private final Vec cushionTop;
        private final Vec northEye;
        private final double maxSupportTopY;
        private final Map<Face, Vec> eyes;
        private final Map<Face, List<AABB>> supportsByFacing;
        private final Map<Face, List<AABB>> outlinesByFacing;

        private DriverSeatData(List<AABB> northSupports, List<AABB> northTrim, Vec cushionTop) {
            this.northSupports = List.copyOf(northSupports);
            this.northTrim = List.copyOf(northTrim);
            this.cushionTop = Objects.requireNonNull(cushionTop, "cushionTop");
            this.northEye = new Vec(cushionTop.x(), cushionTop.y() + DRIVER_EYE_ABOVE_CUSHION, cushionTop.z());
            double maxY = cushionTop.y();
            for (AABB b : this.northSupports) {
                if (b.maxY() > maxY) maxY = b.maxY();
            }
            this.maxSupportTopY = maxY;

            EnumMap<Face, Vec> eyeMap = new EnumMap<>(Face.class);
            EnumMap<Face, List<AABB>> supMap = new EnumMap<>(Face.class);
            EnumMap<Face, List<AABB>> outMap = new EnumMap<>(Face.class);
            for (Face f : HORIZONTALS) {
                eyeMap.put(f, BlockRotation.rotate(this.northEye, f));
                List<AABB> rotSup = rotateBoxes(this.northSupports, f);
                List<AABB> rotAll = new ArrayList<>(rotSup.size() + this.northTrim.size());
                rotAll.addAll(rotSup);
                rotAll.addAll(rotateBoxes(this.northTrim, f));
                supMap.put(f, rotSup);
                outMap.put(f, List.copyOf(rotAll));
            }
            this.eyes = Map.copyOf(eyeMap);
            this.supportsByFacing = Map.copyOf(supMap);
            this.outlinesByFacing = Map.copyOf(outMap);
        }

        public List<AABB> northSupports() { return northSupports; }
        public List<AABB> northTrim() { return northTrim; }
        public Vec cushionTop() { return cushionTop; }
        public Vec northEye() { return northEye; }
        public double maxSupportTopY() { return maxSupportTopY; }

        /** Verbatim {@code DriverSeatGeometry.eye(facing)}: block-local rider eye position rotated by facing. */
        public Vec eye(Face facing) {
            return eyes.get(normalizeHorizontal(facing));
        }

        /** Verbatim {@code DriverSeatGeometry.collision(facing)}: rotated support collision boxes. */
        public List<AABB> supports(Face facing) {
            return supportsByFacing.get(normalizeHorizontal(facing));
        }

        /** Verbatim {@code DriverSeatGeometry.outline(facing)}: rotated support + trim outline boxes. */
        public List<AABB> outline(Face facing) {
            return outlinesByFacing.get(normalizeHorizontal(facing));
        }
    }

    /** Adjacent driving console aligned with a seat cell (matching {@code DrivingConsoleSeats.consoleFacing}). */
    public record AdjacentConsole(Cell consoleCell, Face consoleFacing, boolean simpleMode) {
        public AdjacentConsole {
            Objects.requireNonNull(consoleCell, "consoleCell");
            Objects.requireNonNull(consoleFacing, "consoleFacing");
        }
    }

    /**
     * Resolved seat mount specification produced by {@link #resolveMount} / {@link #tryResolveMount}.
     *
     * @param localEntityFeet seat entity spawn position in host/carriage-local coordinates
     *                        ({@code cell.y + 0.0} for standard seats; transformed cushion base for FreePlace seats)
     * @param eyeHeightOffset rider eye height above {@code localEntityFeet.y()}
     *                        ({@code 1.2} for RZ/YZ/FreePlace, {@code 1.75} for CRH2A driver, {@code 1.6875} for CRH2A cab)
     * @param isCab           {@code true} when an aligned driving console sits immediately in front of this seat
     * @param simpleMode      initial/current simple-control flag of the aligned driving console ({@code false} if not a cab)
     * @param consoleCell     aligned driving console cell when {@code isCab == true}, otherwise {@code null}
     * @param seatKind        classified seat archetype
     * @param seatFacing      resolved horizontal seat facing
     * @param slotIndex       selected seat slot ({@code 0..3} for YZ / FreePlace hard seat, {@code 0} for single seats)
     */
    public record SeatMountSpec(
            Vec localEntityFeet,
            double eyeHeightOffset,
            boolean isCab,
            boolean simpleMode,
            Cell consoleCell,
            SeatKind seatKind,
            Face seatFacing,
            int slotIndex
    ) {
        public SeatMountSpec {
            Objects.requireNonNull(localEntityFeet, "localEntityFeet");
            if (!isFinite(localEntityFeet)) {
                throw new IllegalArgumentException("Non-finite localEntityFeet: " + localEntityFeet);
            }
            if (!Double.isFinite(eyeHeightOffset)) {
                throw new IllegalArgumentException("Non-finite eyeHeightOffset: " + eyeHeightOffset);
            }
            seatKind = seatKind == null ? SeatKind.GENERIC : seatKind;
            seatFacing = normalizeHorizontal(seatFacing);
            if (slotIndex < 0) {
                throw new IllegalArgumentException("Negative slotIndex: " + slotIndex);
            }
        }

        /** Compact 5-argument constructor matching {@code Z3-C02} summary signature. */
        public SeatMountSpec(Vec localEntityFeet, double eyeHeightOffset,
                             boolean isCab, boolean simpleMode, Cell consoleCell) {
            this(localEntityFeet, eyeHeightOffset, isCab, simpleMode, consoleCell,
                    SeatKind.GENERIC, Face.NORTH, 0);
        }

        public Optional<Cell> consoleCellOptional() {
            return Optional.ofNullable(consoleCell);
        }

        /** Exact rider eye coordinate in host/carriage-local coordinates. */
        public Vec localEyePosition() {
            return new Vec(localEntityFeet.x(), localEntityFeet.y() + eyeHeightOffset, localEntityFeet.z());
        }
    }

    /** Current occupant of one seat spot (used for pure-Java mob-yield arbitration). */
    public record SeatOccupant(UUID occupantId, boolean isPlayer) {
        public SeatOccupant {
            Objects.requireNonNull(occupantId, "occupantId");
        }
    }

    /** Outcome of seat slot occupancy &amp; mob-yield arbitration. */
    public record SeatSlotSelection(SlotAction action, int slotIndex, UUID yieldedMobId) {
        public enum SlotAction {
            /** Rider may mount {@link #slotIndex()} (ejecting {@link #yieldedMobId()} first if non-null). */
            MOUNT,
            /** Player clicked their own/rider's currently occupied slot -> dismount cleanly. */
            DISMOUNT_SELF,
            /** Target rider is already seated in the chosen fallback slot -> no-op success. */
            ALREADY_SEATED,
            /** All eligible slots are occupied by other players -> refuse without displacing any player. */
            DENIED_OCCUPIED_BY_PLAYER
        }

        public SeatSlotSelection {
            Objects.requireNonNull(action, "action");
        }

        public boolean shouldMount() {
            return action == SlotAction.MOUNT;
        }

        public boolean hasYieldedMob() {
            return yieldedMobId != null;
        }
    }

    // =========================================================================
    // 3. Driver Seat Geometry (Verbatim DriverSeatGeometry.original & .cab)
    // =========================================================================

    /** Verbatim {@code DriverSeatGeometry.original()}: centered CRH2A driver chair with eye at {@code (0.5, 1.75, 0.5)}. */
    public static DriverSeatData driverSeatOriginal() {
        return ORIGINAL_DRIVER_SEAT;
    }

    /**
     * Verbatim {@code DriverSeatGeometry.cab()}: CRH2A cab seat loaded from {@code crh2a_cab_seat_geometry.json}
     * with north eye at {@code (0.125, 0.8125 + 14.0/16.0, 0.71875) = (0.125, 1.6875, 0.71875)}.
     */
    public static DriverSeatData driverSeatCab() {
        return CAB_DRIVER_SEAT;
    }

    /** Returns the block-local driver eye position rotated horizontally for {@code facing}. */
    public static Vec driverEyeOffset(boolean cabSeat, Face facing) {
        return (cabSeat ? CAB_DRIVER_SEAT : ORIGINAL_DRIVER_SEAT).eye(facing);
    }

    /** Parses a {@code crh2a_cab_seat_geometry.json}-schema document using pure-Java {@link MiniJson}. */
    public static DriverSeatData parseDriverSeatJson(String jsonText) throws IOException {
        Objects.requireNonNull(jsonText, "jsonText");
        MiniJson.Obj root = MiniJson.parseObject(jsonText);
        List<AABB> supports = parseBoxArray(requireArr(root, "supports"));
        List<AABB> trim = parseBoxArray(requireArr(root, "trim"));
        MiniJson.Arr cushionArr = requireArr(root, "cushionTop");
        if (cushionArr.size() < 3) {
            throw new IOException("Expected 3-element cushionTop array");
        }
        Vec cushionTop = new Vec(
                parseFiniteDouble(cushionArr.get(0)),
                parseFiniteDouble(cushionArr.get(1)),
                parseFiniteDouble(cushionArr.get(2)));
        return new DriverSeatData(supports, trim, cushionTop);
    }

    // =========================================================================
    // 4. Seat / Console Classification & ConsoleSeatPlacement
    // =========================================================================

    /** Classifies {@code state} into a sittable {@link SeatKind}, or {@link Optional#empty()} if not a seat. */
    public static Optional<SeatKind> classifySeat(BlockStateData state) {
        if (state == null || state.isAir()) {
            return Optional.empty();
        }
        BlockId id = state.blockId();
        if (BLOCK_SEAT_RZ.equals(id)) return Optional.of(SeatKind.RZ);
        if (BLOCK_SEAT_YZ.equals(id) || BLOCK_SEAT_YZ_22.equals(id)) return Optional.of(SeatKind.YZ);
        if (BLOCK_CRH2A_DRIVER_SEAT.equals(id)) return Optional.of(SeatKind.CRH2A_DRIVER);
        if (BLOCK_CRH2A_CAB_SEAT.equals(id)) return Optional.of(SeatKind.CRH2A_CAB);
        if (BLOCK_FREE_PLACE.equals(id) || BLOCK_FREE_PLACE_SOFT_SEAT.equals(id)) {
            String modelId = resolveFreePlaceModelId(state);
            if (FREE_PLACE_HARD_SEAT_MODEL.equals(modelId)) return Optional.of(SeatKind.FREE_PLACE_HARD);
            if (FREE_PLACE_SOFT_SEAT_MODEL.equals(modelId)) return Optional.of(SeatKind.FREE_PLACE_SOFT);
            return Optional.empty();
        }
        return Optional.empty();
    }

    public static boolean isSeatBlock(BlockStateData state) {
        return classifySeat(state).isPresent();
    }

    /** Returns {@code true} iff {@code state} is one of HeXie's driving console blocks ({@code CabSurfaceHost}). */
    public static boolean isDrivingConsole(BlockStateData state) {
        if (state == null || state.isAir()) {
            return false;
        }
        BlockId id = state.blockId();
        return BLOCK_CRH2A_DRIVING_CONSOLE.equals(id)
                || BLOCK_CRH2A_NONSTANDARD_DRIVING_CONSOLE.equals(id)
                || BLOCK_CRH1A_DRIVING_CONSOLE.equals(id);
    }

    /**
     * Resolves the {@code simple} mode flag of a driving console: reads live {@link ConsoleCellData#simple()}
     * when present, otherwise defaults to {@code true} for the standard {@code crh2a_driving_console}
     * and {@code false} for detailed consoles ({@code crh2a_nonstandard_driving_console},
     * {@code crh1a_driving_console}).
     */
    public static boolean resolveConsoleSimpleMode(BlockStateData consoleState) {
        if (consoleState == null) {
            return false;
        }
        Optional<ConsoleCellData> payload = consoleState.payloadAs(ConsoleCellData.class);
        if (payload.isPresent()) {
            return payload.get().simple();
        }
        return BLOCK_CRH2A_DRIVING_CONSOLE.equals(consoleState.blockId());
    }

    /**
     * Verbatim {@code DrivingConsoleSeats.consoleFacing}: probes horizontal neighbors of {@code seatCell}
     * in {@code NORTH, EAST, SOUTH, WEST} order for a driving console whose {@code facing} equals the
     * probe direction (pointing forward away from the seat).
     */
    public static Face findConsoleFacing(BlockSpace space, Cell seatCell) {
        if (space == null || seatCell == null) {
            return null;
        }
        for (Face facing : HORIZONTALS) {
            Cell probe = relative(seatCell, facing);
            if (!space.inBounds(probe)) continue;
            BlockStateData state = space.getBlock(probe);
            if (isDrivingConsole(state) && horizontalFacing(state) == facing) {
                return facing;
            }
        }
        return null;
    }

    /** Finds the adjacent aligned driving console for {@code seatCell}, if any. */
    public static Optional<AdjacentConsole> findAdjacentConsole(BlockSpace space, Cell seatCell) {
        if (space == null || seatCell == null) {
            return Optional.empty();
        }
        for (Face facing : HORIZONTALS) {
            Cell probe = relative(seatCell, facing);
            if (!space.inBounds(probe)) continue;
            BlockStateData state = space.getBlock(probe);
            if (isDrivingConsole(state) && horizontalFacing(state) == facing) {
                return Optional.of(new AdjacentConsole(probe, facing, resolveConsoleSimpleMode(state)));
            }
        }
        return Optional.empty();
    }

    /**
     * Verbatim {@code ConsoleSeatPlacement.facing}: aligns a placed seat toward an adjacent driving console
     * when present, otherwise faces opposite {@code placerHorizontalFacing}.
     */
    public static Face resolvePlacementFacing(BlockSpace space, Cell seatCell, Face placerHorizontalFacing) {
        Face consoleFacing = findConsoleFacing(space, seatCell);
        if (consoleFacing != null) {
            return consoleFacing;
        }
        return normalizeHorizontal(placerHorizontalFacing).opposite();
    }

    // =========================================================================
    // 5. FreePlace Pure-Z0 Seat Anchors & Click Ordering
    // =========================================================================

    /**
     * Pure-Z0 port of {@code FreePlaceConfig.seatWorldPositions}: computes local seat anchor positions
     * (4 spots for {@code "hard_seat"}, 1 spot for {@code "soft_seat"}, empty for non-seat models)
     * transformed by YXZ Euler rotation {@code R_y(-yaw) * R_x(pitch) * R_z(roll)} and sub-block offset.
     */
    public static List<Vec> freePlaceSeatPositions(Cell cell, FreePlaceCellData data) {
        Objects.requireNonNull(cell, "cell");
        FreePlaceCellData cfg = data == null ? FreePlaceCellData.DEFAULT : data;
        String modelId = cfg.modelId();
        boolean isHard = FREE_PLACE_HARD_SEAT_MODEL.equals(modelId);
        boolean isSoft = FREE_PLACE_SOFT_SEAT_MODEL.equals(modelId);
        if (!isHard && !isSoft) {
            return List.of();
        }
        Quat q = Quat.fromEulerYXZ(
                Math.toRadians(-cfg.yaw()),
                Math.toRadians(cfg.pitch()),
                Math.toRadians(cfg.roll()));
        double cx = cell.x() + 0.5 + cfg.offsetX();
        double cy = cell.y() + 0.5 + cfg.offsetY();
        double cz = cell.z() + 0.5 + cfg.offsetZ();
        if (isHard) {
            List<Vec> out = new ArrayList<>(FREE_PLACE_HARD_SEAT_OFFSETS.length);
            for (Vec loc : FREE_PLACE_HARD_SEAT_OFFSETS) {
                Vec v = q.rotate(new Vec(loc.x(), -0.5 + loc.y(), loc.z()));
                out.add(new Vec(cx + v.x(), cy + v.y(), cz + v.z()));
            }
            return List.copyOf(out);
        }
        Vec v = q.rotate(FREE_PLACE_SOFT_SEAT_OFFSET);
        return List.of(new Vec(cx + v.x(), cy + v.y(), cz + v.z()));
    }

    /**
     * Verbatim {@code FreePlaceBlock.trySit} candidate spot ordering: sorts indices {@code 0..n-1}
     * by ascending squared distance to {@code hitPoint} (stable on ties).
     */
    public static int[] freePlaceCandidateOrder(List<Vec> seatPositions, Vec hitPoint) {
        if (seatPositions == null || seatPositions.isEmpty()) {
            return new int[0];
        }
        int n = seatPositions.size();
        int[] order = new int[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        if (hitPoint == null || !isFinite(hitPoint)) {
            return order;
        }
        for (int i = 0; i < n - 1; i++) {
            for (int j = i + 1; j < n; j++) {
                double dj = distSq(seatPositions.get(order[j]), hitPoint);
                double di = distSq(seatPositions.get(order[i]), hitPoint);
                if (dj < di) {
                    int tmp = order[i];
                    order[i] = order[j];
                    order[j] = tmp;
                }
            }
        }
        return order;
    }

    // =========================================================================
    // 6. Seat Mount & Rider Position Resolution
    // =========================================================================

    /**
     * Resolves exact seat entity feet position, eye height offset, and cab console binding for a clicked seat.
     *
     * <p>Invariants:
     * <ul>
     *   <li>Standard seats ({@code RZ}, {@code YZ}, {@code CRH2A_DRIVER}, {@code CRH2A_CAB}) always spawn at
     *       {@code y = clickedCell.y() + 0.0}.</li>
     *   <li>{@code RZ} / {@code YZ} / {@code FreePlace}: {@code eyeHeightOffset = 1.2}.</li>
     *   <li>{@code CRH2A_DRIVER}: {@code (0.5, 0.0, 0.5)}, {@code eyeHeightOffset = 1.75}.</li>
     *   <li>{@code CRH2A_CAB}: {@code (eye.x, 0.0, eye.z)} rotated by facing, {@code eyeHeightOffset = 1.6875}.</li>
     * </ul>
     */
    public static Optional<SeatMountSpec> tryResolveMount(
            BlockSpace space, Cell clickedCell, BlockStateData state, Vec localHitPoint) {
        Objects.requireNonNull(clickedCell, "clickedCell");
        Optional<SeatKind> kindOpt = classifySeat(state);
        if (kindOpt.isEmpty()) {
            return Optional.empty();
        }
        SeatKind kind = kindOpt.get();
        int slotIndex = 0;
        if (kind == SeatKind.YZ && localHitPoint != null && isFinite(localHitPoint)) {
            Face facing = horizontalFacingOrNorth(state);
            slotIndex = SeatLayout.getPositionForHit(facing, clickedCell, localHitPoint);
        } else if (kind == SeatKind.FREE_PLACE_HARD && localHitPoint != null && isFinite(localHitPoint)) {
            FreePlaceCellData fp = resolveFreePlaceData(state);
            List<Vec> positions = freePlaceSeatPositions(clickedCell, fp);
            int[] order = freePlaceCandidateOrder(positions, localHitPoint);
            if (order.length > 0) {
                slotIndex = order[0];
            }
        }
        return tryResolveMountForSlot(space, clickedCell, state, slotIndex);
    }

    /** Convenience variant of {@link #tryResolveMount} returning {@code null} when {@code state} is not a seat. */
    public static SeatMountSpec resolveMount(
            BlockSpace space, Cell clickedCell, BlockStateData state, Vec localHitPoint) {
        return tryResolveMount(space, clickedCell, state, localHitPoint).orElse(null);
    }

    /**
     * Resolves the exact {@link SeatMountSpec} for an explicit occupancy-approved {@code slotIndex}
     * (quadrant {@code 0..3} for {@code YZ} or FreePlace hard seat, {@code 0} for single seats).
     */
    public static Optional<SeatMountSpec> tryResolveMountForSlot(
            BlockSpace space, Cell clickedCell, BlockStateData state, int slotIndex) {
        Objects.requireNonNull(clickedCell, "clickedCell");
        Optional<SeatKind> kindOpt = classifySeat(state);
        if (kindOpt.isEmpty()) {
            return Optional.empty();
        }
        SeatKind kind = kindOpt.get();
        Face facing = horizontalFacingOrNorth(state);
        Optional<AdjacentConsole> consoleOpt = findAdjacentConsole(space, clickedCell);
        boolean isCab = consoleOpt.isPresent();
        boolean simpleMode = isCab && consoleOpt.get().simpleMode();
        Cell consoleCell = isCab ? consoleOpt.get().consoleCell() : null;

        return switch (kind) {
            case RZ -> Optional.of(new SeatMountSpec(
                    new Vec(clickedCell.x() + 0.5, clickedCell.y(), clickedCell.z() + 0.5),
                    PASSENGER_EYE_HEIGHT,
                    isCab, simpleMode, consoleCell,
                    kind, facing, 0));
            case YZ -> {
                int clampedSlot = (slotIndex >= 0 && slotIndex < 4) ? slotIndex : 0;
                Vec offset = SeatLayout.getSeatCoordinates(facing, clampedSlot);
                yield Optional.of(new SeatMountSpec(
                        new Vec(clickedCell.x() + offset.x(), clickedCell.y(), clickedCell.z() + offset.z()),
                        PASSENGER_EYE_HEIGHT,
                        isCab, simpleMode, consoleCell,
                        kind, facing, clampedSlot));
            }
            case CRH2A_DRIVER -> {
                Vec eye = ORIGINAL_DRIVER_SEAT.eye(facing);
                yield Optional.of(new SeatMountSpec(
                        new Vec(clickedCell.x() + eye.x(), clickedCell.y(), clickedCell.z() + eye.z()),
                        eye.y(),
                        isCab, simpleMode, consoleCell,
                        kind, facing, 0));
            }
            case CRH2A_CAB -> {
                Vec eye = CAB_DRIVER_SEAT.eye(facing);
                yield Optional.of(new SeatMountSpec(
                        new Vec(clickedCell.x() + eye.x(), clickedCell.y(), clickedCell.z() + eye.z()),
                        eye.y(),
                        isCab, simpleMode, consoleCell,
                        kind, facing, 0));
            }
            case FREE_PLACE_HARD, FREE_PLACE_SOFT -> {
                FreePlaceCellData fp = resolveFreePlaceData(state);
                List<Vec> positions = freePlaceSeatPositions(clickedCell, fp);
                if (positions.isEmpty()) {
                    yield Optional.empty();
                }
                int clampedSlot = (slotIndex >= 0 && slotIndex < positions.size()) ? slotIndex : 0;
                Face fpFacing = yawToHorizontalFace(fp.yaw());
                yield Optional.of(new SeatMountSpec(
                        positions.get(clampedSlot),
                        PASSENGER_EYE_HEIGHT,
                        isCab, simpleMode, consoleCell,
                        kind, fpFacing, clampedSlot));
            }
            case GENERIC -> Optional.of(new SeatMountSpec(
                    new Vec(clickedCell.x() + 0.5, clickedCell.y(), clickedCell.z() + 0.5),
                    PASSENGER_EYE_HEIGHT,
                    isCab, simpleMode, consoleCell,
                    kind, facing, 0));
        };
    }

    /** Convenience variant of {@link #tryResolveMountForSlot} returning {@code null} when {@code state} is not a seat. */
    public static SeatMountSpec resolveMountForSlot(
            BlockSpace space, Cell clickedCell, BlockStateData state, int slotIndex) {
        return tryResolveMountForSlot(space, clickedCell, state, slotIndex).orElse(null);
    }

    /**
     * Verbatim {@code StandaloneHexieSeatEntity.positionRider} / {@code HexieSeatEntity.positionRider}:
     * places a seated passenger's feet at {@code (seatPos.x, seatPos.y + eyeHeightOffset - passengerEyeHeight, seatPos.z)}
     * so their camera eye lands at exact {@code seatPos.y + eyeHeightOffset}.
     */
    public static Vec riderFeetPosition(Vec seatPos, double eyeHeightOffset, double passengerEyeHeight) {
        Objects.requireNonNull(seatPos, "seatPos");
        if (!isFinite(seatPos) || !Double.isFinite(eyeHeightOffset) || !Double.isFinite(passengerEyeHeight)) {
            throw new IllegalArgumentException("Non-finite rider position parameters");
        }
        return new Vec(seatPos.x(), seatPos.y() + eyeHeightOffset - passengerEyeHeight, seatPos.z());
    }

    // =========================================================================
    // 7. Mob-Yield Rule (SnapshotCarriageSeats / PassengerSeatInteraction / FreePlace)
    // =========================================================================

    /**
     * Verbatim mob-yield predicate: a seat slot occupied by a non-player mob (or empty) may yield to
     * a boarding player, whereas another player's seat never yields.
     */
    public static boolean canYieldToPlayer(SeatOccupant occupant) {
        return occupant == null || !occupant.isPlayer();
    }

    /**
     * Resolves single-slot seat occupancy ({@code RZ}, {@code CRH2A_DRIVER}, {@code CRH2A_CAB}) matching
     * {@code SeatBlockInteract.useSingleSeat}:
     * <ul>
     *   <li>Empty -> {@link SeatSlotSelection.SlotAction#MOUNT}.</li>
     *   <li>Occupied by actor/rider -> {@link SeatSlotSelection.SlotAction#DISMOUNT_SELF}.</li>
     *   <li>Occupied by another player -> {@link SeatSlotSelection.SlotAction#DENIED_OCCUPIED_BY_PLAYER}.</li>
     *   <li>Occupied by a non-player mob -> {@link SeatSlotSelection.SlotAction#MOUNT} with {@code yieldedMobId}.</li>
     * </ul>
     */
    public static SeatSlotSelection resolveSingleSeatOccupancy(
            UUID actorPlayerId, UUID riderId, SeatOccupant currentOccupant) {
        if (currentOccupant == null) {
            return new SeatSlotSelection(SeatSlotSelection.SlotAction.MOUNT, 0, null);
        }
        if (isSelf(currentOccupant, actorPlayerId, riderId)) {
            return new SeatSlotSelection(SeatSlotSelection.SlotAction.DISMOUNT_SELF, 0, null);
        }
        if (currentOccupant.isPlayer()) {
            return new SeatSlotSelection(SeatSlotSelection.SlotAction.DENIED_OCCUPIED_BY_PLAYER, -1, null);
        }
        return new SeatSlotSelection(SeatSlotSelection.SlotAction.MOUNT, 0, currentOccupant.occupantId());
    }

    /**
     * Resolves 4-quadrant hard-seat occupancy ({@code seat_yz}, {@code yz_seat22}) faithfully unifying
     * {@code PassengerSeatInteraction.use} and {@code SnapshotCarriageSeats.availablePosition}:
     * <ol>
     *   <li>If clicked quadrant is empty -> mount clicked quadrant.</li>
     *   <li>If clicked quadrant holds actor/rider -> dismount cleanly.</li>
     *   <li>If clicked quadrant holds a non-player mob -> yield that mob and mount clicked quadrant.</li>
     *   <li>If clicked quadrant holds another player -> pick nearest empty (or self) quadrant via
     *       {@link SeatLayout#getNearestAvailablePosition}; if the bench is full, pick nearest mob-occupied
     *       quadrant and yield that mob; never displace another player.</li>
     * </ol>
     */
    public static SeatSlotSelection resolveHardSeatOccupancy(
            Face facing, int preferredQuadrant, UUID actorPlayerId, UUID riderId, SeatOccupant[] occupants4) {
        if (preferredQuadrant < 0 || preferredQuadrant >= 4 || occupants4 == null || occupants4.length < 4) {
            return new SeatSlotSelection(SeatSlotSelection.SlotAction.DENIED_OCCUPIED_BY_PLAYER, -1, null);
        }
        Face horiz = normalizeHorizontal(facing);
        SeatOccupant preferred = occupants4[preferredQuadrant];
        if (preferred == null) {
            return new SeatSlotSelection(SeatSlotSelection.SlotAction.MOUNT, preferredQuadrant, null);
        }
        if (isSelf(preferred, actorPlayerId, riderId)) {
            return new SeatSlotSelection(SeatSlotSelection.SlotAction.DISMOUNT_SELF, preferredQuadrant, null);
        }
        if (!preferred.isPlayer()) {
            return new SeatSlotSelection(SeatSlotSelection.SlotAction.MOUNT, preferredQuadrant, preferred.occupantId());
        }

        // Clicked quadrant is occupied by another player: first seek nearest unoccupied (or self) quadrant.
        boolean[] occupiedByOther = new boolean[4];
        for (int i = 0; i < 4; i++) {
            SeatOccupant occ = occupants4[i];
            occupiedByOther[i] = occ != null && !isSelf(occ, actorPlayerId, riderId);
        }
        int alt = SeatLayout.getNearestAvailablePosition(horiz, preferredQuadrant, occupiedByOther);
        if (alt >= 0) {
            SeatOccupant altOcc = occupants4[alt];
            if (altOcc != null && isSelf(altOcc, actorPlayerId, riderId)) {
                return new SeatSlotSelection(SeatSlotSelection.SlotAction.ALREADY_SEATED, alt, null);
            }
            return new SeatSlotSelection(SeatSlotSelection.SlotAction.MOUNT, alt, null);
        }

        // Bench is full: a full bench can yield a mob's quadrant, but never another player's.
        boolean[] occupiedByOtherPlayer = new boolean[4];
        for (int i = 0; i < 4; i++) {
            SeatOccupant occ = occupants4[i];
            occupiedByOtherPlayer[i] = occ != null && occ.isPlayer() && !isSelf(occ, actorPlayerId, riderId);
        }
        int mobSlot = SeatLayout.getNearestAvailablePosition(horiz, preferredQuadrant, occupiedByOtherPlayer);
        if (mobSlot >= 0) {
            SeatOccupant mobOcc = occupants4[mobSlot];
            if (mobOcc == null) {
                return new SeatSlotSelection(SeatSlotSelection.SlotAction.MOUNT, mobSlot, null);
            }
            if (!mobOcc.isPlayer()) {
                return new SeatSlotSelection(SeatSlotSelection.SlotAction.MOUNT, mobSlot, mobOcc.occupantId());
            }
        }
        return new SeatSlotSelection(SeatSlotSelection.SlotAction.DENIED_OCCUPIED_BY_PLAYER, -1, null);
    }

    /**
     * Resolves ordered multi-spot seat occupancy (verbatim {@code FreePlaceBlock.trySit}):
     * clicking own preferred spot dismounts; otherwise picks the nearest spot in {@code candidateOrder}
     * that is empty or occupied by a non-player mob (never displacing another player).
     */
    public static SeatSlotSelection resolveOrderedSeatOccupancy(
            int[] candidateOrder, UUID actorPlayerId, UUID riderId, SeatOccupant[] occupants) {
        if (candidateOrder == null || candidateOrder.length == 0 || occupants == null) {
            return new SeatSlotSelection(SeatSlotSelection.SlotAction.DENIED_OCCUPIED_BY_PLAYER, -1, null);
        }
        int preferred = candidateOrder[0];
        if (preferred >= 0 && preferred < occupants.length) {
            SeatOccupant prefOcc = occupants[preferred];
            if (prefOcc != null && isSelf(prefOcc, actorPlayerId, riderId)) {
                return new SeatSlotSelection(SeatSlotSelection.SlotAction.DISMOUNT_SELF, preferred, null);
            }
        }
        for (int idx : candidateOrder) {
            if (idx < 0 || idx >= occupants.length) continue;
            SeatOccupant occ = occupants[idx];
            if (occ == null) {
                return new SeatSlotSelection(SeatSlotSelection.SlotAction.MOUNT, idx, null);
            }
            if (isSelf(occ, actorPlayerId, riderId)) {
                return new SeatSlotSelection(SeatSlotSelection.SlotAction.ALREADY_SEATED, idx, null);
            }
            if (!occ.isPlayer()) {
                return new SeatSlotSelection(SeatSlotSelection.SlotAction.MOUNT, idx, occ.occupantId());
            }
        }
        return new SeatSlotSelection(SeatSlotSelection.SlotAction.DENIED_OCCUPIED_BY_PLAYER, -1, null);
    }

    /**
     * Verbatim {@code SnapshotCarriageSeats.availablePosition}: returns the first empty slot index,
     * or if all slots are full, the first slot occupied by a non-player mob (ignoring {@code excludeId}),
     * or {@code -1} if all slots are held by players.
     */
    public static int findMobYieldSlot(SeatOccupant[] occupants, UUID excludeId) {
        if (occupants == null || occupants.length == 0) {
            return -1;
        }
        for (int i = 0; i < occupants.length; i++) {
            if (occupants[i] == null) {
                return i;
            }
        }
        for (int i = 0; i < occupants.length; i++) {
            SeatOccupant occ = occupants[i];
            if (occ != null && !occ.isPlayer() && !occ.occupantId().equals(excludeId)) {
                return i;
            }
        }
        return -1;
    }

    // =========================================================================
    // 8. Dismount Resolution (TrainSeatDismount + Headroom/Floor Clearance + Safe Fallback)
    // =========================================================================

    /**
     * Verbatim {@code TrainSeatDismount.localBehind}: returns bottom-center of the cell 1 block behind
     * {@code seatCell} away from its adjacent driving console, or {@link Optional#empty()} if none.
     */
    public static Optional<Vec> localBehindConsole(BlockSpace space, Cell seatCell) {
        Face facing = findConsoleFacing(space, seatCell);
        if (facing == null) {
            return Optional.empty();
        }
        return Optional.of(bottomCenter(relative(seatCell, facing.opposite())));
    }

    /**
     * Verbatim {@code TrainSeatDismount.behind}: transforms {@link #localBehindConsole} into world
     * coordinates using {@code frame}.
     */
    public static Optional<Vec> worldBehindConsole(BlockSpace space, Cell seatCell, SupportFrame frame) {
        Objects.requireNonNull(frame, "frame");
        return localBehindConsole(space, seatCell).map(frame::world);
    }

    /**
     * Builds the deterministic, prioritized dismount candidate cell list (all strictly 1-block adjacent
     * to prevent skipping through intervening bulkhead walls):
     * <ol>
     *   <li>If an aligned driving console is present: 1 block behind the seat away from the console
     *       ({@code seatCell + opposite(consoleFacing)}, verbatim {@code TrainSeatDismount}), then
     *       left/right, then back-diagonals, then front-diagonals (skipping the console cell itself).</li>
     *   <li>Otherwise (passenger seat): cardinal neighbors ordered by proximity to {@code seatLocalPos}
     *       (tie-break {@code left, right, front, back}), followed by diagonal neighbors ordered by
     *       proximity to {@code seatLocalPos}.</li>
     * </ol>
     */
    public static List<Cell> safeDismountCandidates(
            BlockSpace space, Cell seatCell, Optional<Cell> consoleCell, Vec seatLocalPos) {
        Cell effectiveSeatCell = resolveEffectiveSeatCell(seatCell, seatLocalPos);
        Face consoleFacing = resolveConsoleFacing(space, effectiveSeatCell, consoleCell);
        Vec refPos = (seatLocalPos != null && isFinite(seatLocalPos))
                ? seatLocalPos
                : bottomCenter(effectiveSeatCell);

        Set<Cell> ordered = new LinkedHashSet<>(8);
        if (consoleFacing != null) {
            Face back = consoleFacing.opposite();
            Face left = rotateCCW(consoleFacing);
            Face right = rotateCW(consoleFacing);
            // Primary: 1 block behind console (TrainSeatDismount verbatim)
            ordered.add(relative(effectiveSeatCell, back));
            // Lateral cab clearance (prefer side closer to seat anchor, e.g. offset CRH2A cab seat)
            addOrderedByProximity(ordered, refPos,
                    relative(effectiveSeatCell, left),
                    relative(effectiveSeatCell, right));
            // Back diagonals (behind-left / behind-right)
            addOrderedByProximity(ordered, refPos,
                    offset(effectiveSeatCell, back.dx() + left.dx(), 0, back.dz() + left.dz()),
                    offset(effectiveSeatCell, back.dx() + right.dx(), 0, back.dz() + right.dz()));
            // Front diagonals (skip direct console cell)
            addOrderedByProximity(ordered, refPos,
                    offset(effectiveSeatCell, consoleFacing.dx() + left.dx(), 0, consoleFacing.dz() + left.dz()),
                    offset(effectiveSeatCell, consoleFacing.dx() + right.dx(), 0, consoleFacing.dz() + right.dz()));
            return List.copyOf(ordered);
        }

        // Passenger seat: anchor search on effectiveSeatCell for standard seats (avoiding float-drift
        // Math.floor(y - 1e-16) off-by-one) and around containingCell(seatLocalPos) for offset FreePlace seats.
        BlockStateData seatState = (space != null && space.inBounds(effectiveSeatCell))
                ? space.getBlock(effectiveSeatCell) : null;
        Cell originCell = resolvePassengerOriginCell(seatCell, effectiveSeatCell, seatState, seatLocalPos);
        Face seatFacing = seatState != null ? horizontalFacingOrNorth(seatState) : Face.NORTH;
        Face left = rotateCCW(seatFacing);
        Face right = rotateCW(seatFacing);
        Face back = seatFacing.opposite();

        // Cardinal neighbors ordered by proximity to exact seatLocalPos (tie-break: left, right, front, back)
        addOrderedByProximity(ordered, refPos,
                relative(originCell, left),
                relative(originCell, right),
                relative(originCell, seatFacing),
                relative(originCell, back));
        // Diagonal neighbors ordered by proximity to exact seatLocalPos
        addOrderedByProximity(ordered, refPos,
                offset(originCell, seatFacing.dx() + left.dx(), 0, seatFacing.dz() + left.dz()),
                offset(originCell, seatFacing.dx() + right.dx(), 0, seatFacing.dz() + right.dz()),
                offset(originCell, back.dx() + left.dx(), 0, back.dz() + left.dz()),
                offset(originCell, back.dx() + right.dx(), 0, back.dz() + right.dz()));
        return List.copyOf(ordered);
    }

    /**
     * Resolves a safe local standing feet position for dismounting a standard player
     * ({@code 0.6 x 1.8} m) from a seat in a static {@link BlockSpace} or moving carriage
     * ({@link BlockSpace} + {@link CarriageCollisionVolume}).
     */
    public static Vec resolveSafeDismountLocalFeet(
            BlockSpace space,
            CarriageCollisionVolume vol,
            Cell seatCell,
            Optional<Cell> consoleCell,
            Vec seatLocalPos) {
        return resolveSafeDismountLocalFeet(space, vol, seatCell, consoleCell, seatLocalPos,
                DEFAULT_PLAYER_WIDTH, DEFAULT_PLAYER_HEIGHT, new CarriageCollisionVolume.QueryScratch());
    }

    /** Overload with custom entity dimensions (width, height). */
    public static Vec resolveSafeDismountLocalFeet(
            BlockSpace space,
            CarriageCollisionVolume vol,
            Cell seatCell,
            Optional<Cell> consoleCell,
            Vec seatLocalPos,
            double playerWidth,
            double playerHeight) {
        return resolveSafeDismountLocalFeet(space, vol, seatCell, consoleCell, seatLocalPos,
                playerWidth, playerHeight, new CarriageCollisionVolume.QueryScratch());
    }

    /**
     * Full zero-allocation-scratch dismount solver:
     * <ol>
     *   <li>Probes the console-behind cell first (verbatim {@code TrainSeatDismount}) when seated at a console.</li>
     *   <li>Probes clear non-seat aisle/adjacent floor cells in {@link #safeDismountCandidates} order, verifying
     *       both standing headroom clearance and solid floor support against {@code vol} (exact SAT + 5-point
     *       floor probe) and/or {@code space}.</li>
     *   <li>If all adjacent cells are obstructed or lack floor, falls back strictly ABOVE the seat collision
     *       top ({@code floor(y) + 0.52} for passenger seats, {@code floor(y) + 0.8325} for CRH2A cab seat,
     *       {@code floor(y) + 0.895} for CRH2A driver seat, or baked volume top + {@code 0.02}), never inside
     *       the seat's collision box.</li>
     * </ol>
     */
    public static Vec resolveSafeDismountLocalFeet(
            BlockSpace space,
            CarriageCollisionVolume vol,
            Cell seatCell,
            Optional<Cell> consoleCell,
            Vec seatLocalPos,
            double playerWidth,
            double playerHeight,
            CarriageCollisionVolume.QueryScratch scratch) {
        double width = (Double.isFinite(playerWidth) && playerWidth > 0.05) ? playerWidth : DEFAULT_PLAYER_WIDTH;
        double height = (Double.isFinite(playerHeight) && playerHeight > 0.2) ? playerHeight : DEFAULT_PLAYER_HEIGHT;
        CarriageCollisionVolume.QueryScratch work = scratch != null ? scratch : new CarriageCollisionVolume.QueryScratch();

        Cell effectiveSeatCell = resolveEffectiveSeatCell(seatCell, seatLocalPos);
        boolean hasVolume = vol != null && !vol.isEmpty() && vol.localEnvelope() != null;
        Face consoleFacing = resolveConsoleFacing(space, effectiveSeatCell, consoleCell);

        // If neither BlockSpace nor CarriageCollisionVolume is available, still honor TrainSeatDismount when console is known.
        if (space == null && !hasVolume) {
            if (consoleFacing != null) {
                return bottomCenter(relative(effectiveSeatCell, consoleFacing.opposite()));
            }
            return fallbackAboveSeat(null, null, seatCell, effectiveSeatCell, seatLocalPos, width, height, work);
        }

        BlockStateData seatState = (space != null && space.inBounds(effectiveSeatCell))
                ? space.getBlock(effectiveSeatCell) : null;
        Cell originCell = consoleFacing != null
                ? effectiveSeatCell
                : resolvePassengerOriginCell(seatCell, effectiveSeatCell, seatState, seatLocalPos);
        List<Cell> candidates = safeDismountCandidates(space, seatCell, consoleCell, seatLocalPos);

        // Pass 1: Preferred clear aisle/console-behind floor (exact cell floor or thin carpet/head-floor <= +0.30,
        // or up to +0.55 on the console-behind primary cell). Always skips neighboring seat blocks, hazards,
        // and sealed 90-degree diagonal corners.
        for (int i = 0; i < candidates.size(); i++) {
            Cell candidate = candidates.get(i);
            boolean isPrimaryConsoleBehind = (consoleFacing != null && i == 0);
            double maxStep = isPrimaryConsoleBehind ? MAX_SLAB_SURFACE_STEP : MAX_AISLE_SURFACE_STEP;
            Vec safe = tryCandidateCell(space, vol, hasVolume, originCell, candidate, maxStep, width, height, work);
            if (safe != null) {
                return safe;
            }
        }

        // Pass 2: Allow half-slab floor elevation (up to +0.55) on non-seat adjacent cells if Pass 1 found none.
        for (int i = 0; i < candidates.size(); i++) {
            if (consoleFacing != null && i == 0) continue; // already tested at MAX_SLAB_SURFACE_STEP
            Cell candidate = candidates.get(i);
            Vec safe = tryCandidateCell(space, vol, hasVolume, originCell, candidate, MAX_SLAB_SURFACE_STEP, width, height, work);
            if (safe != null) {
                return safe;
            }
        }

        // Pass 3: Guaranteed safe above-seat top fallback (NEVER inside seat collision box).
        return fallbackAboveSeat(space, hasVolume ? vol : null, seatCell, effectiveSeatCell, seatLocalPos, width, height, work);
    }

    /** Convenience helper transforming {@link #resolveSafeDismountLocalFeet} into world space via {@code frame}. */
    public static Vec resolveSafeDismountWorldFeet(
            BlockSpace space,
            CarriageCollisionVolume vol,
            SupportFrame frame,
            Cell seatCell,
            Optional<Cell> consoleCell,
            Vec seatLocalPos) {
        Objects.requireNonNull(frame, "frame");
        return frame.world(resolveSafeDismountLocalFeet(space, vol, seatCell, consoleCell, seatLocalPos));
    }

    /**
     * Exact SAT headroom/body clearance test for a standing entity box at carriage-local {@code feetLocal}
     * against {@code vol}. Returns {@code true} when no shape penetrates the standing volume beyond
     * {@value #BODY_OVERLAP_EPS}, and {@code false} for null/non-finite coordinates or dimensions.
     */
    public static boolean isBodyClear(
            CarriageCollisionVolume vol,
            Vec feetLocal,
            double playerWidth,
            double playerHeight,
            CarriageCollisionVolume.QueryScratch scratch) {
        if (feetLocal == null || !isFinite(feetLocal)
                || !Double.isFinite(playerWidth) || !Double.isFinite(playerHeight)) {
            return false;
        }
        if (vol == null || vol.isEmpty() || vol.localEnvelope() == null) {
            return true;
        }
        double width = playerWidth > 0.05 ? playerWidth : DEFAULT_PLAYER_WIDTH;
        double height = playerHeight > 0.2 ? playerHeight : DEFAULT_PLAYER_HEIGHT;
        CarriageCollisionVolume.QueryScratch work = scratch != null
                ? scratch : new CarriageCollisionVolume.QueryScratch();
        return isBodyClearRange(vol, feetLocal.x(), feetLocal.z(),
                feetLocal.y() + BODY_BOTTOM_CLEARANCE,
                feetLocal.y() + height - BODY_TOP_CLEARANCE,
                width, work);
    }

    private static boolean isBodyClearRange(
            CarriageCollisionVolume vol,
            double cx,
            double cz,
            double minY,
            double maxY,
            double playerWidth,
            CarriageCollisionVolume.QueryScratch scratch) {
        if (!Double.isFinite(cx) || !Double.isFinite(cz)
                || !Double.isFinite(minY) || !Double.isFinite(maxY) || maxY <= minY) {
            return false;
        }
        double halfW = Math.max(0.05, playerWidth * 0.5 - BODY_SIDE_SHRINK);
        AABB bodyAabb = new AABB(
                cx - halfW, minY, cz - halfW,
                cx + halfW, maxY, cz + halfW);
        if (!AabbCollisionSolver.intersects(bodyAabb, vol.localEnvelope())) {
            return true;
        }
        List<ConvexShape> hits = vol.queryShapes(bodyAabb, scratch);
        if (hits.isEmpty()) {
            return true;
        }
        ConvexShape.OrientedBox mover = ConvexShape.OrientedBox.fromAabb(bodyAabb);
        for (int i = 0; i < hits.size(); i++) {
            if (ConvexShape.overlapMtv(mover, hits.get(i), scratch.sat)
                    && scratch.sat.bestDepth > BODY_OVERLAP_EPS) {
                return false;
            }
        }
        return true;
    }

    // =========================================================================
    // 9. Internal Candidate Clearance, Surface Probing & Fallback Helpers
    // =========================================================================

    private static Vec tryCandidateCell(
            BlockSpace space,
            CarriageCollisionVolume vol,
            boolean hasVolume,
            Cell originCell,
            Cell candidate,
            double maxStepUp,
            double playerWidth,
            double playerHeight,
            CarriageCollisionVolume.QueryScratch scratch) {
        if (isDiagonalBlockedByCorner(space, vol, hasVolume, originCell, candidate, playerWidth, playerHeight, scratch)) {
            return null;
        }
        if (space != null) {
            if (!space.inBounds(candidate)) {
                return null;
            }
            BlockStateData atFeet = space.getBlock(candidate);
            BlockStateData atHead = space.inBounds(offset(candidate, 0, 1, 0))
                    ? space.getBlock(offset(candidate, 0, 1, 0)) : BlockStateData.AIR;
            BlockStateData below = space.inBounds(offset(candidate, 0, -1, 0))
                    ? space.getBlock(offset(candidate, 0, -1, 0)) : BlockStateData.AIR;
            // Never dismount into hazards or onto a neighboring seat block during aisle search.
            if (isHazard(atFeet) || isHazard(atHead) || isHazard(below) || isSeatBlock(atFeet)) {
                return null;
            }
        }

        double fx = candidate.x() + 0.5;
        double fz = candidate.z() + 0.5;
        double baseY = candidate.y();

        if (hasVolume) {
            // Fast path: exact integer floor bottom-center (matches TrainSeatDismount verbatim)
            Vec direct = new Vec(fx, baseY, fz);
            if (isBodyClear(vol, direct, playerWidth, playerHeight, scratch)
                    && vol.hasFloor(direct, playerWidth, SupportFrame.IDENTITY, scratch)) {
                return direct;
            }
            // Surface-snap path for carpets, thin head floors, or half-slabs
            double surfaceY = findWalkableSurfaceY(vol, fx, fz, baseY, maxStepUp, MAX_FLOOR_DROP, playerWidth, scratch);
            if (Double.isFinite(surfaceY)) {
                Vec snapped = new Vec(fx, surfaceY, fz);
                if (isBodyClear(vol, snapped, playerWidth, playerHeight, scratch)
                        && vol.hasFloor(snapped, playerWidth, SupportFrame.IDENTITY, scratch)) {
                    return snapped;
                }
            }
            return null;
        }

        // BlockSpace-only path (static world or server without baked volume)
        if (space == null) {
            return null;
        }
        BlockStateData atFeet = space.getBlock(candidate);
        Cell headCell = offset(candidate, 0, 1, 0);
        if (!space.inBounds(headCell)) {
            return null;
        }
        BlockStateData atHead = space.getBlock(headCell);
        if (!isPassableHeadroomSpaceOnly(atHead)) {
            return null;
        }
        if (isCarpet(atFeet)) {
            Cell belowCell = offset(candidate, 0, -1, 0);
            if (space.inBounds(belowCell) && supportsFloorSpaceOnly(space.getBlock(belowCell))) {
                return new Vec(fx, baseY + 0.0625, fz);
            }
            return null;
        }
        if (!isPassableHeadroomSpaceOnly(atFeet)) {
            return null;
        }
        Cell belowCell = offset(candidate, 0, -1, 0);
        if (space.inBounds(belowCell) && supportsFloorSpaceOnly(space.getBlock(belowCell))) {
            return new Vec(fx, baseY, fz);
        }
        return null;
    }

    /**
     * Rejects a diagonal candidate {@code (dx != 0 && dz != 0)} relative to {@code originCell}
     * whenever BOTH orthogonal flanking cells {@code (ox + dx, oy, oz)} and {@code (ox, oy, oz + dz)}
     * are blocked by solid walls/obstacles (preventing corner clipping through sealed 90-degree bulkheads),
     * while allowing diagonals when at least one flanking cell is passable or a non-wall seat block.
     */
    private static boolean isDiagonalBlockedByCorner(
            BlockSpace space,
            CarriageCollisionVolume vol,
            boolean hasVolume,
            Cell originCell,
            Cell candidate,
            double playerWidth,
            double playerHeight,
            CarriageCollisionVolume.QueryScratch scratch) {
        int dx = candidate.x() - originCell.x();
        int dz = candidate.z() - originCell.z();
        if (dx == 0 || dz == 0) {
            return false;
        }
        Cell flankX = new Cell(originCell.x() + dx, originCell.y(), originCell.z());
        Cell flankZ = new Cell(originCell.x(), originCell.y(), originCell.z() + dz);
        return isFlankBlockedByWall(space, vol, hasVolume, originCell, flankX, candidate, playerWidth, playerHeight, scratch)
                && isFlankBlockedByWall(space, vol, hasVolume, originCell, flankZ, candidate, playerWidth, playerHeight, scratch);
    }

    private static boolean isFlankBlockedByWall(
            BlockSpace space,
            CarriageCollisionVolume vol,
            boolean hasVolume,
            Cell originCell,
            Cell flank,
            Cell candidate,
            double playerWidth,
            double playerHeight,
            CarriageCollisionVolume.QueryScratch scratch) {
        boolean flankIsSeat = false;
        if (space != null) {
            if (!space.inBounds(flank)) {
                return true;
            }
            Cell headCell = offset(flank, 0, 1, 0);
            if (!space.inBounds(headCell)) {
                return true;
            }
            BlockStateData atFeet = space.getBlock(flank);
            BlockStateData atHead = space.getBlock(headCell);
            if (isHazard(atFeet) || isHazard(atHead)) {
                return true;
            }
            flankIsSeat = isSeatBlock(atFeet);
            if (!hasVolume) {
                if (!isPassableHeadroomSpaceOnly(atHead)) {
                    return true;
                }
                return !flankIsSeat && !isPassableHeadroomSpaceOnly(atFeet);
            }
        }
        if (!hasVolume) {
            return false;
        }

        double oy = flank.y();
        double topY = oy + playerHeight - BODY_TOP_CLEARANCE;
        // Upper torso/head band clears all seat collision supports (max 0.875m) while catching
        // full blocks (1.0m), thin vertical carriage panels, closed doors, and driving consoles.
        double upperMinY = oy + Math.min(SEAT_STEP_OVER_Y, playerHeight * 0.5);
        double stepMinY = oy + Math.min(MAX_SLAB_SURFACE_STEP, playerHeight * 0.5);

        double ox = originCell.x() + 0.5;
        double oz = originCell.z() + 0.5;
        double fx = flank.x() + 0.5;
        double fz = flank.z() + 0.5;
        double cx = candidate.x() + 0.5;
        double cz = candidate.z() + 0.5;

        // 1. Portal crossing from originCell -> flank (upper band clears origin's own seat cushion)
        if (!isBodyClearRange(vol, (ox + fx) * 0.5, (oz + fz) * 0.5, upperMinY, topY, playerWidth, scratch)) {
            return true;
        }
        // 2. Flank interior: allow stepping past a seat block (upper band), otherwise require <= half-slab clearance
        double centerMinY = flankIsSeat ? upperMinY : stepMinY;
        if (!isBodyClearRange(vol, fx, fz, centerMinY, topY, playerWidth, scratch)) {
            return true;
        }
        // 3. Portal crossing from flank -> candidate (catches thin wall panels on the far face of flank)
        if (!isBodyClearRange(vol, (fx + cx) * 0.5, (fz + cz) * 0.5, centerMinY, topY, playerWidth, scratch)) {
            return true;
        }
        return false;
    }

    private static Vec fallbackAboveSeat(
            BlockSpace space,
            CarriageCollisionVolume vol,
            Cell explicitSeatCell,
            Cell effectiveSeatCell,
            Vec seatLocalPos,
            double playerWidth,
            double playerHeight,
            CarriageCollisionVolume.QueryScratch scratch) {
        boolean hasLocal = seatLocalPos != null && isFinite(seatLocalPos);
        double fx = hasLocal ? seatLocalPos.x() : effectiveSeatCell.x() + 0.5;
        double fz = hasLocal ? seatLocalPos.z() : effectiveSeatCell.z() + 0.5;

        BlockStateData seatState = (space != null && space.inBounds(effectiveSeatCell))
                ? space.getBlock(effectiveSeatCell) : null;
        double baseY;
        if (explicitSeatCell != null && (!hasLocal || !isFreePlaceSeat(seatState)
                || Math.abs(seatLocalPos.y() - explicitSeatCell.y()) < SEAT_Y_MATCH_TOL)) {
            baseY = effectiveSeatCell.y();
        } else if (hasLocal) {
            baseY = Math.floor(seatLocalPos.y() + FLOOR_SNAP_EPS);
        } else {
            baseY = effectiveSeatCell.y();
        }
        double minSafeY = computeSeatTopFallbackY(seatState, seatLocalPos, baseY);

        if (vol != null && !vol.isEmpty() && vol.localEnvelope() != null) {
            double probedTop = findWalkableSurfaceY(vol, fx, fz, baseY, 1.0, 0.1, playerWidth, scratch);
            if (Double.isFinite(probedTop)) {
                double aboveProbed = probedTop + TOP_CLEARANCE_EPS;
                if (aboveProbed > minSafeY && aboveProbed <= baseY + 1.05) {
                    Vec lifted = new Vec(fx, aboveProbed, fz);
                    if (isBodyClear(vol, lifted, playerWidth, playerHeight, scratch)) {
                        return lifted;
                    }
                }
            }
            Vec primary = new Vec(fx, minSafeY, fz);
            if (isBodyClear(vol, primary, playerWidth, playerHeight, scratch)) {
                return primary;
            }
            // Try exact seat block center if off-center quadrant clips an adjacent wall/armrest
            Vec centered = new Vec(effectiveSeatCell.x() + 0.5, minSafeY, effectiveSeatCell.z() + 0.5);
            if (isBodyClear(vol, centered, playerWidth, playerHeight, scratch)) {
                return centered;
            }
        }
        return new Vec(fx, minSafeY, fz);
    }

    private static double computeSeatTopFallbackY(BlockStateData seatState, Vec seatLocalPos, double baseY) {
        double fallback = baseY + PASSENGER_FALLBACK_Y_OFFSET;
        Optional<SeatKind> kindOpt = classifySeat(seatState);
        if (kindOpt.isEmpty()) {
            return fallback;
        }
        return switch (kindOpt.get()) {
            case CRH2A_DRIVER -> Math.max(fallback, baseY + ORIGINAL_DRIVER_SEAT.maxSupportTopY() + TOP_CLEARANCE_EPS);
            case CRH2A_CAB -> Math.max(fallback, baseY + CAB_DRIVER_SEAT.maxSupportTopY() + TOP_CLEARANCE_EPS);
            case FREE_PLACE_HARD, FREE_PLACE_SOFT -> {
                double anchorY = (seatLocalPos != null && isFinite(seatLocalPos)) ? seatLocalPos.y() : baseY;
                yield Math.max(fallback, anchorY + PASSENGER_FALLBACK_Y_OFFSET);
            }
            default -> fallback;
        };
    }

    /**
     * Five-point downward surface probe matching {@link PlayerCarrySolver#hasFloor} footprint:
     * finds the highest upward-facing ({@code normal.y > 0.5}) walkable surface Y in
     * {@code [baseY - maxDrop, baseY + maxStepUp]}, or {@link Double#NaN} if none found.
     */
    private static double findWalkableSurfaceY(
            CarriageCollisionVolume vol,
            double fx,
            double fz,
            double baseY,
            double maxStepUp,
            double maxDrop,
            double playerWidth,
            CarriageCollisionVolume.QueryScratch scratch) {
        double yMin = baseY - maxDrop;
        double yMax = baseY + maxStepUp;
        double yTop = yMax + PROBE_EXTRA_Y;
        double yBot = yMin - PROBE_EXTRA_Y;
        double radius = Math.max(0.0, playerWidth * 0.5 - PlayerCarrySolver.FLOOR_PROBE_INSET);

        double bestY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 5; i++) {
            double px = fx + (i == 0 ? 0.0 : (i <= 2 ? -radius : radius));
            double pz = fz + (i == 0 ? 0.0 : (i % 2 == 0 ? -radius : radius));
            AABB probeBox = new AABB(px - 1e-4, yBot, pz - 1e-4, px + 1e-4, yTop, pz + 1e-4);
            List<ConvexShape> hits = vol.queryShapes(probeBox, scratch);
            for (int j = 0; j < hits.size(); j++) {
                double yHit = rayDownWalkableSurfaceY(hits.get(j), px, pz, yTop, yBot);
                if (Double.isFinite(yHit) && yHit >= yMin && yHit <= yMax && yHit > bestY) {
                    bestY = yHit;
                }
            }
        }
        return bestY > Double.NEGATIVE_INFINITY ? bestY : Double.NaN;
    }

    /** Exact downward ray intersection against a {@link ConvexShape} returning hit Y iff {@code normal.y > 0.5}. */
    private static double rayDownWalkableSurfaceY(
            ConvexShape shape, double px, double pz, double yTop, double yBot) {
        double dy = yBot - yTop; // negative
        if (shape instanceof ConvexShape.OrientedBox ob) {
            if (ob.isAxisAlignedBox()) {
                if (px < ob.cx - ob.hx || px > ob.cx + ob.hx || pz < ob.cz - ob.hz || pz > ob.cz + ob.hz) {
                    return Double.NaN;
                }
                double topY = ob.cy + ob.hy;
                return (yTop >= topY && yBot <= topY) ? topY : Double.NaN;
            }
            double rsx = px - ob.cx, rsy = yTop - ob.cy, rsz = pz - ob.cz;
            double sx = rsx * ob.xx + rsy * ob.xy + rsz * ob.xz;
            double sy = rsx * ob.yx + rsy * ob.yy + rsz * ob.yz;
            double sz = rsx * ob.zx + rsy * ob.zy + rsz * ob.zz;
            if (Math.abs(sx) < ob.hx && Math.abs(sy) < ob.hy && Math.abs(sz) < ob.hz) {
                return Double.NaN;
            }
            double d0 = dy * ob.xy;
            double d1 = dy * ob.yy;
            double d2 = dy * ob.zy;

            double tMin = 0.0;
            double tMax = 1.0;
            int hitAxis = -1;
            double hitSign = 0.0;
            for (int i = 0; i < 3; i++) {
                double si = i == 0 ? sx : (i == 1 ? sy : sz);
                double di = i == 0 ? d0 : (i == 1 ? d1 : d2);
                double hi = i == 0 ? ob.hx : (i == 1 ? ob.hy : ob.hz);
                if (Math.abs(di) < 1.0e-12) {
                    if (si < -hi || si > hi) return Double.NaN;
                } else {
                    double inv = 1.0 / di;
                    double t1 = (-hi - si) * inv;
                    double t2 = (hi - si) * inv;
                    double sign = -1.0;
                    if (t1 > t2) {
                        double tmp = t1; t1 = t2; t2 = tmp;
                        sign = 1.0;
                    }
                    if (t1 > tMin) {
                        tMin = t1;
                        hitAxis = i;
                        hitSign = sign;
                    }
                    if (t2 < tMax) tMax = t2;
                    if (tMin > tMax) return Double.NaN;
                }
            }
            if (hitAxis < 0) return Double.NaN;
            double normalY = switch (hitAxis) {
                case 0 -> ob.xy * hitSign;
                case 1 -> ob.yy * hitSign;
                default -> ob.zy * hitSign;
            };
            return normalY > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y ? (yTop + tMin * dy) : Double.NaN;
        }
        if (shape instanceof ConvexShape.ConvexPolyhedron poly) {
            double tEnter = 0.0;
            double tExit = 1.0;
            int enterIdx = -1;
            boolean strictlyInside = true;
            for (int i = 0; i < poly.fnx.length; i++) {
                double dist = poly.fnx[i] * px + poly.fny[i] * yTop + poly.fnz[i] * pz - poly.fOffset[i];
                if (dist >= 0.0) strictlyInside = false;
                double denom = poly.fny[i] * dy;
                if (Math.abs(denom) < 1.0e-12) {
                    if (dist > 0.0) return Double.NaN;
                } else {
                    double t = -dist / denom;
                    if (denom < 0.0) {
                        if (t > tEnter) {
                            tEnter = t;
                            enterIdx = i;
                        }
                    } else if (t < tExit) {
                        tExit = t;
                    }
                    if (tEnter > tExit) return Double.NaN;
                }
            }
            if (strictlyInside || enterIdx < 0) return Double.NaN;
            return poly.fny[enterIdx] > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y ? (yTop + tEnter * dy) : Double.NaN;
        }
        return Double.NaN;
    }

    private static Face resolveConsoleFacing(BlockSpace space, Cell seatCell, Optional<Cell> explicitConsoleCell) {
        if (explicitConsoleCell != null && explicitConsoleCell.isPresent() && seatCell != null) {
            Cell cCell = explicitConsoleCell.get();
            if (cCell.y() == seatCell.y()) {
                int dx = cCell.x() - seatCell.x();
                int dz = cCell.z() - seatCell.z();
                if (Math.abs(dx) + Math.abs(dz) == 1) {
                    Face dir = horizontalStepFace(dx, dz);
                    if (dir != null) {
                        if (space == null) {
                            return dir;
                        }
                        if (space.inBounds(cCell)) {
                            BlockStateData cs = space.getBlock(cCell);
                            if (isDrivingConsole(cs) && horizontalFacing(cs) == dir) {
                                return dir;
                            }
                        }
                    }
                }
            }
        }
        return findConsoleFacing(space, seatCell);
    }

    private static Face horizontalStepFace(int dx, int dz) {
        for (Face f : HORIZONTALS) {
            if (f.dx() == dx && f.dz() == dz) {
                return f;
            }
        }
        return null;
    }

    private static boolean isFreePlaceSeat(BlockStateData state) {
        Optional<SeatKind> kind = classifySeat(state);
        return kind.isPresent() && (kind.get() == SeatKind.FREE_PLACE_HARD || kind.get() == SeatKind.FREE_PLACE_SOFT);
    }

    private static Cell resolvePassengerOriginCell(
            Cell explicitSeatCell, Cell effectiveSeatCell, BlockStateData seatState, Vec seatLocalPos) {
        if (seatLocalPos == null || !isFinite(seatLocalPos)) {
            return effectiveSeatCell;
        }
        if (explicitSeatCell != null && !isFreePlaceSeat(seatState)) {
            return effectiveSeatCell;
        }
        Cell containing = containingCell(seatLocalPos);
        if (explicitSeatCell != null && Math.abs(seatLocalPos.y() - explicitSeatCell.y()) < SEAT_Y_MATCH_TOL) {
            return new Cell(containing.x(), effectiveSeatCell.y(), containing.z());
        }
        return containing;
    }

    private static Cell resolveEffectiveSeatCell(Cell seatCell, Vec seatLocalPos) {
        if (seatCell != null) {
            return seatCell;
        }
        if (seatLocalPos != null && isFinite(seatLocalPos)) {
            return containingCell(seatLocalPos);
        }
        throw new IllegalArgumentException("Either seatCell or finite seatLocalPos must be provided");
    }

    private static void addOrderedByProximity(Set<Cell> out, Vec refPos, Cell... cells) {
        Cell[] sorted = cells.clone();
        for (int i = 0; i < sorted.length - 1; i++) {
            for (int j = i + 1; j < sorted.length; j++) {
                double dj = horizontalDistSqToCellCenter(sorted[j], refPos);
                double di = horizontalDistSqToCellCenter(sorted[i], refPos);
                if (dj + 1.0e-9 < di) {
                    Cell tmp = sorted[i];
                    sorted[i] = sorted[j];
                    sorted[j] = tmp;
                }
            }
        }
        for (Cell c : sorted) {
            out.add(c);
        }
    }

    private static double horizontalDistSqToCellCenter(Cell c, Vec p) {
        double dx = (c.x() + 0.5) - p.x();
        double dz = (c.z() + 0.5) - p.z();
        return dx * dx + dz * dz;
    }

    // =========================================================================
    // 10. BlockSpace-Only Passability & Floor Classification Helpers
    // =========================================================================

    private static boolean isHazard(BlockStateData state) {
        if (state == null || state.isAir()) return false;
        BlockId id = state.blockId();
        return "minecraft".equals(id.namespace()) && HAZARD_MINECRAFT_PATHS.contains(id.path());
    }

    private static boolean isCarpet(BlockStateData state) {
        if (state == null || state.isAir()) return false;
        String path = state.blockId().path();
        return "directional_carpet".equals(path) || path.endsWith("_carpet") || "moss_carpet".equals(path);
    }

    private static boolean isPassableHeadroomSpaceOnly(BlockStateData state) {
        if (state == null || state.isAir()) return true;
        if (isHazard(state) || isSeatBlock(state)) return false;
        BlockId id = state.blockId();
        if (id.isWater()) return true;
        String ns = id.namespace();
        String path = id.path();
        if ("minecraft".equals(ns)) {
            if (PASSABLE_MINECRAFT_PATHS.contains(path)
                    || path.endsWith("_button")
                    || path.endsWith("_pressure_plate")
                    || path.endsWith("_sign")
                    || path.endsWith("_banner")
                    || path.endsWith("_carpet")) {
                return true;
            }
            if ((path.endsWith("_door") || path.endsWith("_fence_gate")) && "true".equals(state.properties().get("open"))) {
                return true;
            }
            return false;
        }
        if (id.isHexie()) {
            if (PASSABLE_HEXIE_PATHS.contains(path) || "directional_carpet".equals(path)) {
                return true;
            }
            if (path.contains("door") && "true".equals(state.properties().get("open"))) {
                return true;
            }
        }
        return false;
    }

    private static boolean supportsFloorSpaceOnly(BlockStateData below) {
        if (below == null || below.isAir() || isHazard(below) || below.blockId().isWater()) {
            return false;
        }
        return !isPassableHeadroomSpaceOnly(below) || isSeatBlock(below);
    }

    // =========================================================================
    // 11. Driver Seat Geometry Loading & Small Pure-Java Utilities
    // =========================================================================

    private static DriverSeatData buildOriginalDriverSeat() {
        List<AABB> supports = List.of(
                new AABB(0.5, 0.375, 0.3125, 0.625, 0.625, 0.75),
                new AABB(0.375, 0.375, 0.3125, 0.5, 0.625, 0.75),
                new AABB(0.125, 0.0, 0.152343750, 0.875, 0.375, 0.9375),
                new AABB(0.125, 0.625, 0.125, 0.875, 0.875, 0.875));
        List<AABB> trim = List.of(
                new AABB(0.125, 0.749869932, 0.597809015, 0.875, 1.769420322, 1.211462331),
                new AABB(0.0, 0.625, 0.75, 0.125, 1.0625, 0.9375),
                new AABB(0.0, 0.625, 0.15625, 0.125, 0.8125, 0.75),
                new AABB(0.0, 1.0625, 0.1875, 0.125, 1.1875, 0.9375),
                new AABB(0.875, 1.0625, 0.1875, 1.0, 1.1875, 0.9375),
                new AABB(0.875, 0.625, 0.75, 1.0, 1.0625, 0.9375),
                new AABB(0.875, 0.625, 0.15625, 1.0, 0.8125, 0.75),
                new AABB(0.15625, 1.021865899, 0.959038950, 0.84375, 1.449980909, 1.184205422),
                new AABB(0.09375, 0.912360386, 0.904953521, 0.15625, 1.406674056, 1.145581519),
                new AABB(0.84375, 0.912360386, 0.904953521, 0.90625, 1.406674056, 1.145581519));
        return new DriverSeatData(supports, trim, new Vec(0.5, 0.875, 0.5));
    }

    private static DriverSeatData loadCabDriverSeat() {
        String json = readCabSeatGeometryText();
        if (json != null) {
            try {
                return parseDriverSeatJson(json);
            } catch (IOException ignored) {
                // Fall back to exact verbatim embedded crh2a_cab_seat_geometry.json constants
            }
        }
        return buildFallbackCabDriverSeat();
    }

    private static DriverSeatData buildFallbackCabDriverSeat() {
        List<AABB> supports = List.of(
                new AABB(-0.1875, 0.625, 0.4375, 0.4375, 0.8125, 1.0),
                new AABB(-0.0625, 0.1875, 0.59375, 0.3125, 0.4375, 0.96875),
                new AABB(0.0, 0.30311625, 0.65072125, 0.25, 0.57188375, 0.91177875),
                new AABB(-0.0375, 0.43197125, 0.57186625, 0.2875, 0.69302875, 0.84063375));
        List<AABB> trim = List.of(
                new AABB(-0.15625, 0.73125, 0.875, 0.40625, 1.525, 1.08125),
                new AABB(-0.25, 0.8125, 0.5625, -0.125, 0.9375, 1.0),
                new AABB(0.375, 0.8125, 0.5625, 0.5, 0.9375, 1.0),
                new AABB(-0.1, 1.525, 0.94375, 0.35, 1.775, 1.05625));
        return new DriverSeatData(supports, trim, new Vec(0.125, 0.8125, 0.71875));
    }

    private static String readCabSeatGeometryText() {
        try (InputStream direct = SeatDismountSolver.class.getResourceAsStream(CAB_SEAT_GEOMETRY_RESOURCE)) {
            if (direct != null) {
                return new String(direct.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException ignored) {
            // Try context classloader and dev workspace paths
        }
        String trimmed = CAB_SEAT_GEOMETRY_RESOURCE.substring(1);
        ClassLoader ctx = Thread.currentThread().getContextClassLoader();
        if (ctx != null) {
            try (InputStream fallback = ctx.getResourceAsStream(trimmed)) {
                if (fallback != null) {
                    return new String(fallback.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (IOException ignored) {
                // Try dev workspace paths
            }
        }
        Path[] candidates = {
                Path.of("..", "resources", "packs", "crh2a", trimmed),
                Path.of("resources", "packs", "crh2a", trimmed)
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                try {
                    return Files.readString(candidate, StandardCharsets.UTF_8);
                } catch (IOException ignored) {
                    // Try next candidate
                }
            }
        }
        return null;
    }

    private static MiniJson.Arr requireArr(MiniJson.Obj parent, String key) throws IOException {
        MiniJson.Arr arr = parent.getArr(key);
        if (arr == null) {
            throw new IOException("Missing JSON array field '" + key + "'");
        }
        return arr;
    }

    private static List<AABB> parseBoxArray(MiniJson.Arr arr) throws IOException {
        List<AABB> boxes = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            MiniJson.Value entry = arr.get(i);
            if (!entry.isArr()) {
                throw new IOException("Expected box array at index " + i);
            }
            MiniJson.Arr coords = entry.asArr();
            if (coords.size() < 6) {
                throw new IOException("Expected 6 coordinates in box at index " + i);
            }
            double x0 = parseFiniteDouble(coords.get(0));
            double y0 = parseFiniteDouble(coords.get(1));
            double z0 = parseFiniteDouble(coords.get(2));
            double x1 = parseFiniteDouble(coords.get(3));
            double y1 = parseFiniteDouble(coords.get(4));
            double z1 = parseFiniteDouble(coords.get(5));
            boxes.add(new AABB(
                    Math.min(x0, x1), Math.min(y0, y1), Math.min(z0, z1),
                    Math.max(x0, x1), Math.max(y0, y1), Math.max(z0, z1)));
        }
        return boxes;
    }

    private static double parseFiniteDouble(MiniJson.Value value) throws IOException {
        if (value == null || value.isNull() || !value.isPrimitive()) {
            throw new IOException("Expected numeric JSON value");
        }
        try {
            double d = value.asDouble();
            if (!Double.isFinite(d)) {
                throw new IOException("Non-finite coordinate in seat geometry JSON");
            }
            return d;
        } catch (RuntimeException ex) {
            throw new IOException("Invalid numeric coordinate in seat geometry JSON", ex);
        }
    }

    private static List<AABB> rotateBoxes(List<AABB> northBoxes, Face facing) {
        if (facing == Face.NORTH) {
            return northBoxes;
        }
        List<AABB> out = new ArrayList<>(northBoxes.size());
        for (AABB box : northBoxes) {
            out.add(BlockRotation.rotate(box, facing));
        }
        return List.copyOf(out);
    }

    private static String resolveFreePlaceModelId(BlockStateData state) {
        Optional<FreePlaceCellData> payload = state.payloadAs(FreePlaceCellData.class);
        if (payload.isPresent()) {
            return payload.get().modelId();
        }
        return BLOCK_FREE_PLACE_SOFT_SEAT.equals(state.blockId())
                ? FREE_PLACE_SOFT_SEAT_MODEL : FREE_PLACE_HARD_SEAT_MODEL;
    }

    private static FreePlaceCellData resolveFreePlaceData(BlockStateData state) {
        Optional<FreePlaceCellData> payload = state.payloadAs(FreePlaceCellData.class);
        if (payload.isPresent()) {
            return payload.get();
        }
        String defaultModel = BLOCK_FREE_PLACE_SOFT_SEAT.equals(state.blockId())
                ? FREE_PLACE_SOFT_SEAT_MODEL : FREE_PLACE_HARD_SEAT_MODEL;
        return new FreePlaceCellData(defaultModel, 0f, 0f, 0f, 0f, 0f, 0f);
    }

    private static boolean isSelf(SeatOccupant occupant, UUID actorPlayerId, UUID riderId) {
        UUID id = occupant.occupantId();
        return (actorPlayerId != null && id.equals(actorPlayerId))
                || (riderId != null && id.equals(riderId));
    }

    private static Face horizontalFacing(BlockStateData state) {
        if (state == null) return null;
        return BlockStateData.parseHorizontalFace(state.properties().get("facing"));
    }

    private static Face horizontalFacingOrNorth(BlockStateData state) {
        Face f = horizontalFacing(state);
        return f != null ? f : Face.NORTH;
    }

    private static Face normalizeHorizontal(Face facing) {
        if (facing == null) return Face.NORTH;
        return switch (facing) {
            case EAST, SOUTH, WEST -> facing;
            default -> Face.NORTH;
        };
    }

    private static Face rotateCW(Face facing) {
        return switch (normalizeHorizontal(facing)) {
            case NORTH -> Face.EAST;
            case EAST -> Face.SOUTH;
            case SOUTH -> Face.WEST;
            case WEST -> Face.NORTH;
            default -> Face.NORTH;
        };
    }

    private static Face rotateCCW(Face facing) {
        return switch (normalizeHorizontal(facing)) {
            case NORTH -> Face.WEST;
            case WEST -> Face.SOUTH;
            case SOUTH -> Face.EAST;
            case EAST -> Face.NORTH;
            default -> Face.NORTH;
        };
    }

    private static Face yawToHorizontalFace(float yawDeg) {
        int sector = Math.floorMod(Math.round(yawDeg / 90.0f), 4);
        return switch (sector) {
            case 1 -> Face.EAST;
            case 2 -> Face.SOUTH;
            case 3 -> Face.WEST;
            default -> Face.NORTH;
        };
    }

    private static Cell relative(Cell cell, Face face) {
        return new Cell(cell.x() + face.dx(), cell.y() + face.dy(), cell.z() + face.dz());
    }

    private static Cell offset(Cell cell, int dx, int dy, int dz) {
        return new Cell(cell.x() + dx, cell.y() + dy, cell.z() + dz);
    }

    private static Cell containingCell(Vec v) {
        return new Cell(
                (int) Math.floor(v.x()),
                (int) Math.floor(v.y() + FLOOR_SNAP_EPS),
                (int) Math.floor(v.z()));
    }

    private static Vec bottomCenter(Cell c) {
        return new Vec(c.x() + 0.5, c.y(), c.z() + 0.5);
    }

    private static boolean isFinite(Vec v) {
        return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    private static double distSq(Vec a, Vec b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
