package willow.train.hexie.base.collision;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java Z0 collision shape catalog, {@link DirectionalShape} rotation cache,
 * {@link PlayerCollisionShell} / {@link PlayerCollisionShells} registry, verbatim seat and
 * facility/sign/custom/vanilla collision tables, and authoritative climbable-block policy.
 *
 * <p>Faithfully preserves original {@code H:\hexie} contracts with zero Minecraft/NeoForge/JOML
 * dependencies and zero higher-zone imports:
 * <ul>
 *   <li>{@link DirectionalShape}: exact 4-facing cached rotations around {@code (0.5, y, 0.5)}
 *       matching {@code DirectionalShape.java} verbatim.</li>
 *   <li>{@link #SEAT_YZ_PLAYER_COLLISION} ({@code 0..3/16}) vs {@link #SEAT_YZ_COLLISION}
 *       ({@code 0..6/16}) matching {@code StandaloneSeatYZBlock} verbatim.</li>
 *   <li>{@link #driverSeatCollisionBoxes(boolean, Face)} and {@link #driverSeatOutlineBoxes(boolean, Face)}
 *       matching {@code DriverSeatGeometry.original()} &amp; {@code DriverSeatGeometry.cab()}.</li>
 *   <li>All 7 HeXie boarding-stair ladders ({@link #HEXIE_NON_CLIMBABLE_LADDER_PATHS}) are explicitly
 *       NON-climbable ({@link #isClimbable(BlockStateData)} always returns {@code false}).</li>
 *   <li>Typed {@code CellPayload} collision for {@link FreePaintPanelCellData},
 *       {@link FreePaintRoofCellData}, {@link FreePlaceCellData} (exact 3D rotated OBBs for
 *       non-seat equipment), {@link ModelWorkbenchCellData}, {@link WorkbenchColliderCellData},
 *       and {@link BogeyCellData}.</li>
 * </ul>
 */
public final class CarriageCollisionShapeCatalog {

    // =========================================================================
    // 1. Verbatim DirectionalShape, BaseCollision Cache & PlayerCollisionShell(s)
    // =========================================================================

    /**
     * Four cached horizontal rotations of authored north-facing geometry around {@code (0.5, y, 0.5)},
     * matching original {@code H:\hexie} {@code DirectionalShape} verbatim.
     */
    public static final class DirectionalShape {
        private final List<AABB>[] boxesByFacing;
        private final List<ConvexShape>[] shapesByFacing;

        public DirectionalShape(AABB northBox) {
            this(northBox == null ? List.of() : List.of(northBox));
        }

        @SuppressWarnings("unchecked")
        public DirectionalShape(List<AABB> northBoxes) {
            List<AABB> north = northBoxes == null ? List.of() : List.copyOf(northBoxes);
            this.boxesByFacing = (List<AABB>[]) new List<?>[4];
            this.shapesByFacing = (List<ConvexShape>[]) new List<?>[4];
            Face[] horizontals = {Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST};
            for (int i = 0; i < 4; i++) {
                List<AABB> rotated = i == 0 ? north : rotateAll(north, horizontals[i]);
                this.boxesByFacing[i] = rotated;
                this.shapesByFacing[i] = toConvexShapes(rotated);
            }
        }

        @SuppressWarnings("unchecked")
        private DirectionalShape(List<AABB> north, List<AABB> east, List<AABB> south, List<AABB> west) {
            this.boxesByFacing = (List<AABB>[]) new List<?>[]{
                    List.copyOf(north), List.copyOf(east), List.copyOf(south), List.copyOf(west)
            };
            this.shapesByFacing = (List<ConvexShape>[]) new List<?>[]{
                    toConvexShapes(this.boxesByFacing[0]),
                    toConvexShapes(this.boxesByFacing[1]),
                    toConvexShapes(this.boxesByFacing[2]),
                    toConvexShapes(this.boxesByFacing[3])
            };
        }

        /** Constructs a directional table with explicit per-facing box lists (for non-symmetric shapes). */
        public static DirectionalShape ofTables(List<AABB> north, List<AABB> east,
                                                List<AABB> south, List<AABB> west) {
            Objects.requireNonNull(north, "north");
            Objects.requireNonNull(east, "east");
            Objects.requireNonNull(south, "south");
            Objects.requireNonNull(west, "west");
            return new DirectionalShape(north, east, south, west);
        }

        public List<AABB> get(Face facing) {
            return boxesByFacing[horizontalIndex(facing)];
        }

        public List<ConvexShape> convexShapes(Face facing) {
            return shapesByFacing[horizontalIndex(facing)];
        }

        /**
         * Verbatim {@code DirectionalShape.rotate(AABB, Direction)}: rotates a north-facing
         * block-local box clockwise around {@code (0.5, y, 0.5)}.
         */
        public static AABB rotate(AABB b, Face facing) {
            Objects.requireNonNull(b, "box");
            if (facing == null) return b;
            return switch (facing) {
                case EAST -> new AABB(1.0 - b.maxZ(), b.minY(), b.minX(), 1.0 - b.minZ(), b.maxY(), b.maxX());
                case SOUTH -> new AABB(1.0 - b.maxX(), b.minY(), 1.0 - b.maxZ(), 1.0 - b.minX(), b.maxY(), 1.0 - b.minZ());
                case WEST -> new AABB(b.minZ(), b.minY(), 1.0 - b.maxX(), b.maxZ(), b.maxY(), 1.0 - b.minX());
                default -> b;
            };
        }

        public static List<AABB> rotateAll(List<AABB> northBoxes, Face facing) {
            Objects.requireNonNull(northBoxes, "northBoxes");
            Face norm = normalizeHorizontal(facing);
            if (norm == Face.NORTH || northBoxes.isEmpty()) return List.copyOf(northBoxes);
            List<AABB> out = new ArrayList<>(northBoxes.size());
            for (AABB b : northBoxes) {
                out.add(rotate(b, norm));
            }
            return List.copyOf(out);
        }

        /** Reflects a north-facing block-local box across {@code x = 0.5}. */
        public static AABB reflectX(AABB b) {
            Objects.requireNonNull(b, "box");
            return new AABB(1.0 - b.maxX(), b.minY(), b.minZ(), 1.0 - b.minX(), b.maxY(), b.maxZ());
        }
    }

    /**
     * Thread-safe directional shape cache keyed by {@link BlockId}, pure-Java equivalent of
     * {@code BaseCollision.ForHorizontalBlockBase}.
     */
    public static final class DirectionalShapeCache {
        private final Map<BlockId, DirectionalShape> entries = new ConcurrentHashMap<>();

        public void put(BlockId id, DirectionalShape shape) {
            entries.put(Objects.requireNonNull(id, "id"), Objects.requireNonNull(shape, "shape"));
        }

        public DirectionalShape get(BlockId id) {
            return id == null ? null : entries.get(id);
        }

        public List<AABB> boxes(BlockId id, Face facing) {
            DirectionalShape shape = get(id);
            return shape == null ? List.of() : shape.get(facing);
        }
    }

    /**
     * Coarse body-local player collision shell separate from occupied floor cells,
     * pure-Java equivalent of original {@code PlayerCollisionShell}.
     */
    @FunctionalInterface
    public interface PlayerCollisionShell {
        List<AABB> playerCollisionBoxes(BlockStateData state);
    }

    /**
     * Thread-safe registry of optional large player-only collision shells contributing to shared
     * space collision queries, pure-Java equivalent of original {@code PlayerCollisionShells}.
     */
    public static final class PlayerCollisionShells {
        @FunctionalInterface
        public interface ShellProvider {
            List<AABB> collisions(BlockSpace space, AABB query);
        }

        private static final List<ShellProvider> PROVIDERS = new CopyOnWriteArrayList<>();
        private static final Map<BlockId, PlayerCollisionShell> BLOCK_SHELLS = new ConcurrentHashMap<>();

        private PlayerCollisionShells() {}

        public static void register(ShellProvider provider) {
            PROVIDERS.add(Objects.requireNonNull(provider, "provider"));
        }

        public static boolean unregister(ShellProvider provider) {
            return provider != null && PROVIDERS.remove(provider);
        }

        public static void registerBlockShell(BlockId blockId, PlayerCollisionShell shell) {
            BLOCK_SHELLS.put(Objects.requireNonNull(blockId, "blockId"), Objects.requireNonNull(shell, "shell"));
        }

        public static Optional<PlayerCollisionShell> blockShell(BlockId blockId) {
            return blockId == null ? Optional.empty() : Optional.ofNullable(BLOCK_SHELLS.get(blockId));
        }

        public static List<AABB> collisions(BlockSpace space, AABB query) {
            Objects.requireNonNull(space, "space");
            Objects.requireNonNull(query, "query");
            if (PROVIDERS.isEmpty()) return List.of();
            List<AABB> result = new ArrayList<>();
            for (ShellProvider provider : PROVIDERS) {
                List<AABB> hits = provider.collisions(space, query);
                if (hits != null && !hits.isEmpty()) {
                    result.addAll(hits);
                }
            }
            return result;
        }

        /** Clears registered providers and block shells (intended for deterministic unit tests). */
        public static void clear() {
            PROVIDERS.clear();
            BLOCK_SHELLS.clear();
        }
    }

    /** Resolved carriage-local collision primitives and climbable flag for a single cell. */
    public record CellShape(List<ConvexShape> shapes, boolean climbable) {
        public static final CellShape EMPTY = new CellShape(List.of(), false);

        public CellShape {
            shapes = shapes == null || shapes.isEmpty() ? List.of() : List.copyOf(shapes);
        }
    }

    // =========================================================================
    // 2. Verbatim Seat, FreePlace & Climbable Constants
    // =========================================================================

    public static final String NAMESPACE_HEXIE = "hexie";
    public static final String NAMESPACE_MINECRAFT = "minecraft";

    public static final AABB UNIT_CUBE = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
    private static final List<AABB> UNIT_CUBE_LIST = List.of(UNIT_CUBE);
    private static final Vec HALF_PIVOT = new Vec(0.5, 0.5, 0.5);

    /** Verbatim {@code StandaloneSeatYZBlock.PLAYER_COLLISION}: {@code box(0, 0, 0, 16, 3, 16)} ({@code 0..3/16}). */
    public static final AABB SEAT_YZ_PLAYER_COLLISION = boxPx(0, 0, 0, 16, 3, 16);

    /** Verbatim {@code StandaloneSeatYZBlock.COLLISION}: {@code box(0, 0, 0, 16, 6, 16)} ({@code 0..6/16}). */
    public static final AABB SEAT_YZ_COLLISION = boxPx(0, 0, 0, 16, 6, 16);

    private static final List<AABB> SEAT_YZ_PLAYER_LIST = List.of(SEAT_YZ_PLAYER_COLLISION);
    private static final List<AABB> SEAT_YZ_ENTITY_LIST = List.of(SEAT_YZ_COLLISION);

    /** Verbatim {@code SeatCollision.ForSeatYZBlock} north/south outline boxes. */
    public static final List<AABB> SEAT_YZ_OUTLINE_SN = List.of(
            boxPx(0, 4, 0, 16, 8, 16),
            boxPx(0, 8, 6, 16, 23, 10));

    /** Verbatim {@code SeatCollision.ForSeatYZBlock} west/east outline boxes. */
    public static final List<AABB> SEAT_YZ_OUTLINE_WE = List.of(
            boxPx(0, 4, 0, 16, 8, 16),
            boxPx(6, 8, 0, 10, 23, 16));

    /** Verbatim {@code SeatCollision.ForRZSeatBlock} cushion + legs collision boxes (no backrest/armrests). */
    private static final DirectionalShape SEAT_RZ_COLLISION = DirectionalShape.ofTables(
            List.of(
                    new AABB(0.8125, 0.0625, 0.375, 0.875, 0.25, 0.625),
                    new AABB(0.8125, 0.0, 0.1875, 0.875, 0.0625, 0.8125),
                    new AABB(0.125, 0.0625, 0.375, 0.1875, 0.25, 0.625),
                    new AABB(0.125, 0.0, 0.1875, 0.1875, 0.0625, 0.8125),
                    new AABB(0.1875, 0.0, 0.4375, 0.8125, 0.0625, 0.5625),
                    new AABB(0.125, 0.25, 0.0, 0.875, 0.5, 0.75)),
            List.of(
                    new AABB(0.375, 0.0625, 0.8125, 0.625, 0.25, 0.875),
                    new AABB(0.1875, 0.0, 0.8125, 0.8125, 0.0625, 0.875),
                    new AABB(0.375, 0.0625, 0.125, 0.625, 0.25, 0.1875),
                    new AABB(0.1875, 0.0, 0.125, 0.8125, 0.0625, 0.1875),
                    new AABB(0.4375, 0.0, 0.1875, 0.5625, 0.0625, 0.8125),
                    new AABB(0.25, 0.25, 0.125, 1.0, 0.5, 0.875)),
            List.of(
                    new AABB(0.125, 0.0625, 0.375, 0.1875, 0.25, 0.625),
                    new AABB(0.125, 0.0, 0.1875, 0.1875, 0.0625, 0.8125),
                    new AABB(0.8125, 0.0625, 0.375, 0.875, 0.25, 0.625),
                    new AABB(0.8125, 0.0, 0.1875, 0.875, 0.0625, 0.8125),
                    new AABB(0.1875, 0.0, 0.4375, 0.8125, 0.0625, 0.5625),
                    new AABB(0.125, 0.25, 0.25, 0.875, 0.5, 1.0)),
            List.of(
                    new AABB(0.375, 0.0625, 0.125, 0.625, 0.25, 0.1875),
                    new AABB(0.1875, 0.0, 0.125, 0.8125, 0.0625, 0.1875),
                    new AABB(0.375, 0.0625, 0.8125, 0.625, 0.25, 0.875),
                    new AABB(0.1875, 0.0, 0.8125, 0.8125, 0.0625, 0.875),
                    new AABB(0.4375, 0.0, 0.1875, 0.5625, 0.0625, 0.8125),
                    new AABB(0.0, 0.25, 0.125, 0.75, 0.5, 0.875)));

    /** Verbatim {@code SeatCollision.ForRZSeatBlock} full outline boxes (cushion + legs + backrest + armrests). */
    private static final DirectionalShape SEAT_RZ_OUTLINE = buildSeatRzOutline();

    /** Verbatim {@code FreePlaceBlock.LOW_COLLISION}: {@code box(2, 0, 2, 14, 4, 14)}. */
    public static final AABB FREE_PLACE_LOW_COLLISION = boxPx(2, 0, 2, 14, 4, 14);

    /** Verbatim {@code FreePlaceBlock.DEFAULT_OUTLINE}: {@code box(2, 0, 2, 14, 12, 14)}. */
    public static final AABB FREE_PLACE_DEFAULT_OUTLINE = boxPx(2, 0, 2, 14, 12, 14);

    /** Verbatim KLD29 roof air-conditioner model bounds from {@code data/hexie/carriage25/carriage25g_ac_kld29.json}. */
    public static final AABB FREE_PLACE_AC_KLD29_BOUNDS =
            new AABB(-0.5562499999999999, 0.0, -0.5, 1.55625, 0.7015625, 1.5);

    /** Verbatim KLD40 roof air-conditioner model bounds from {@code data/hexie/carriage25/carriage25g_ac_kld40.json}. */
    public static final AABB FREE_PLACE_AC_KLD40_BOUNDS =
            new AABB(-0.5562499999999999, 0.0, -1.0, 1.55625, 0.7015625, 2.0);

    private static final String MODEL_ID_HARD_SEAT = "hard_seat";
    private static final String MODEL_ID_SOFT_SEAT = "soft_seat";
    private static final String MODEL_ID_AC_KLD29 = "hexie:carriage25g_ac_kld29";
    private static final String MODEL_ID_AC_KLD40 = "hexie:carriage25g_ac_kld40";

    /**
     * All 7 HeXie boarding-stair ladder block paths that are explicitly NON-climbable
     * (verbatim {@code H:\hexie}: walkable stair collision geometry, NEVER added to {@code climbableCells}).
     */
    public static final Set<String> HEXIE_NON_CLIMBABLE_LADDER_PATHS = Set.of(
            "ladder_25b_original",
            "ladder_25g_original",
            "ladder_25k_original_sliding",
            "ladder_25t_original_sliding",
            "ladder_25z_original",
            "ladder_marshalled_cr200j",
            "carriage25g_foldingdoor_ladder"
    );

    /** Genuine vanilla climbable blocks matching the {@code minecraft:climbable} block tag. */
    public static final Set<String> VANILLA_CLIMBABLE_PATHS = Set.of(
            "ladder",
            "vine",
            "scaffolding",
            "weeping_vines",
            "weeping_vines_plant",
            "twisting_vines",
            "twisting_vines_plant",
            "cave_vines",
            "cave_vines_plant"
    );

    // =========================================================================
    // 3. Verbatim FacilityCollision & SignCollision Precomputed Tables
    // =========================================================================

    private static final DirectionalShape ANGLE_BLOCK_22 = DirectionalShape.ofTables(
            List.of(
                    boxPx(0.05, 0, 0, 15.95, 2, 6.75),
                    boxPx(0.05, 2, 0, 15.95, 4, 6),
                    boxPx(0.05, 4, 0, 15.95, 5, 5.5),
                    boxPx(0.05, 5, 0, 15.95, 7, 4.75),
                    boxPx(0.05, 7, 0, 15.95, 9, 3.75),
                    boxPx(0.05, 9, 0, 15.95, 11, 3),
                    boxPx(0.05, 11, 0, 15.95, 13, 2.25),
                    boxPx(0.05, 13, 0, 15.95, 15, 1.25),
                    boxPx(0.05, 15, 0, 15.95, 16, 1)),
            List.of(
                    boxPx(9.25, 0, 0.05000000000000071, 16, 2, 15.95),
                    boxPx(10, 2, 0.05, 16, 4, 15.95),
                    boxPx(10.5, 4, 0.05, 16, 5, 15.95),
                    boxPx(11.25, 5, 0.05, 16, 7, 15.95),
                    boxPx(12.25, 7, 0.05, 16, 9, 15.95),
                    boxPx(13, 9, 0.05, 16, 11, 15.95),
                    boxPx(13.75, 11, 0.05, 16, 13, 15.95),
                    boxPx(14.75, 13, 0.05, 16, 15, 15.95),
                    boxPx(15, 15, 0.05, 16, 16, 15.95)),
            List.of(
                    boxPx(0.05, 0, 9.25, 15.95, 2, 16),
                    boxPx(0.05, 2, 10, 15.95, 4, 16),
                    boxPx(0.05, 4, 10.5, 15.95, 5, 16),
                    boxPx(0.05, 5, 11.25, 15.95, 7, 16),
                    boxPx(0.05, 7, 12.25, 15.95, 9, 16),
                    boxPx(0.05, 9, 13, 15.95, 11, 16),
                    boxPx(0.05, 11, 13.75, 15.95, 13, 16),
                    boxPx(0.05, 13, 14.75, 15.95, 15, 16),
                    boxPx(0.05, 15, 15, 15.95, 16, 16)),
            List.of(
                    boxPx(0, 0, 0.05, 6.75, 2, 15.95),
                    boxPx(0, 2, 0.05, 6, 4, 15.95),
                    boxPx(0, 4, 0.05, 5.5, 5, 15.95),
                    boxPx(0, 5, 0.05, 4.75, 7, 15.95),
                    boxPx(0, 7, 0.05, 3.75, 9, 15.95),
                    boxPx(0, 9, 0.05, 3, 11, 15.95),
                    boxPx(0, 11, 0.05, 2.25, 13, 15.95),
                    boxPx(0, 13, 0.05, 1.25, 15, 15.95),
                    boxPx(0, 15, 0.05, 1, 16, 15.95)));

    private static final List<AABB> CEILING_SHELF_BOXES = List.of(boxPx(0, 8, 0, 16, 16, 16));
    private static final List<AABB> ELECTRIC_FENCE_CLOSED = List.of(boxPx(1, 1, 1, 15, 24, 15));
    private static final List<AABB> TICKET_VENDOR_BOXES = List.of(boxPx(0, 0, 0, 16, 32, 16));
    private static final List<AABB> CARPET_BOXES = List.of(boxPx(0, 0, 0, 16, 1, 16));
    private static final List<AABB> TRAIN_SPEED_BOXES = List.of(boxPx(0, 8, 0, 16, 16, 16));

    private static final DirectionalShape THIN_PANEL_2 = new DirectionalShape(boxPx(0, 0, 0, 16, 16, 2));
    private static final DirectionalShape THIN_PANEL_4 = new DirectionalShape(boxPx(0, 0, 0, 16, 16, 4));
    private static final DirectionalShape THIN_PANEL_HALF = new DirectionalShape(boxPx(0, 0, 0, 16, 16, 8));

    private static final DirectionalShape SIGN_PLATE = DirectionalShape.ofTables(
            List.of(boxPx(0, 0, -1, 16, 16, 1)),
            List.of(boxPx(15, 0, 0, 17, 16, 16)),
            List.of(boxPx(0, 0, 15, 16, 16, 17)),
            List.of(boxPx(-1, 0, 0, 1, 16, 16)));

    /** Exact coalesced 2-wide green insulation fence bounds verbatim to {@code FacilityCollision.ForGreenInsulationFenceBlock}. */
    private static final DirectionalShape GREEN_FENCE_RIGHT = DirectionalShape.ofTables(
            List.of(boxPx(0, 0, -2, 32, 32, 2)),
            List.of(boxPx(14, 0, 0, 18, 32, 32)),
            List.of(boxPx(-16, 0, 14, 16, 32, 18)),
            List.of(boxPx(-2, 0, -16, 2, 32, 16)));

    private static final DirectionalShape GREEN_FENCE_LEFT = DirectionalShape.ofTables(
            List.of(boxPx(-16, 0, -2, 16, 32, 2)),
            List.of(boxPx(14, 0, -16, 18, 32, 16)),
            List.of(boxPx(0, 0, 14, 32, 32, 18)),
            List.of(boxPx(-2, 0, 0, 2, 32, 32)));

    private static final List<AABB> GREEN_FENCE_45_NS = buildDiagonalFence(true);
    private static final List<AABB> GREEN_FENCE_45_WE = buildDiagonalFence(false);

    private static final DirectionalShape TURNSTILE_A_OPEN = DirectionalShape.ofTables(
            List.of(boxPx(0, 0, 0, 1, 14, 16), boxPx(12.5, 0, 0, 16, 14, 16)),
            List.of(boxPx(0, 0, 0, 16, 14, 1), boxPx(0, 0, 12.5, 16, 14, 16)),
            List.of(boxPx(0, 0, 0, 3.5, 14, 16), boxPx(15, 0, 0, 16, 14, 16)),
            List.of(boxPx(0, 0, 0, 16, 14, 3.5), boxPx(0, 0, 15, 16, 14, 16)));

    private static final DirectionalShape TURNSTILE_A_CLOSED = DirectionalShape.ofTables(
            List.of(boxPx(0, 0, 0, 1, 24, 16), boxPx(12.5, 0, 0, 16, 24, 16), boxPx(0, 0, 6, 16, 24, 10)),
            List.of(boxPx(0, 0, 0, 16, 24, 1), boxPx(0, 0, 12.5, 16, 24, 16), boxPx(6, 0, 0, 10, 24, 16)),
            List.of(boxPx(0, 0, 0, 3.5, 24, 16), boxPx(15, 0, 0, 16, 24, 16), boxPx(0, 0, 6, 16, 24, 10)),
            List.of(boxPx(0, 0, 0, 16, 24, 3.5), boxPx(0, 0, 15, 16, 24, 16), boxPx(6, 0, 0, 10, 24, 16)));

    /**
     * Exact {@code FacilityCollision.ForTurnstileCRBlock} tables, preserving the original
     * {@code NORTH -> S_*}, {@code SOUTH -> N_*} mapping verbatim.
     */
    private static final DirectionalShape TURNSTILE_B_OPEN = DirectionalShape.ofTables(
            // NORTH -> S_OPEN
            List.of(boxPx(15, 0, -5, 16, 18, 21), boxPx(0, 0, -5, 4, 18, 21)),
            // EAST -> E_OPEN
            List.of(boxPx(-5, 0, 15, 21, 18, 16), boxPx(-5, 0, 0, 21, 18, 4)),
            // SOUTH -> N_OPEN
            List.of(boxPx(12, 0, -5, 16, 18, 21), boxPx(0, 0, -5, 1, 18, 21)),
            // WEST -> W_OPEN
            List.of(boxPx(-5, 0, 0, 21, 18, 1), boxPx(-5, 0, 12, 21, 18, 16)));

    private static final DirectionalShape TURNSTILE_B_CLOSED = DirectionalShape.ofTables(
            // NORTH -> S_CLOSED
            List.of(boxPx(15, 0, -5, 16, 18, 21), boxPx(0, 0, -5, 4, 18, 21), boxPx(4, 0, 9, 15, 18, 10)),
            // EAST -> E_CLOSED
            List.of(boxPx(-5, 0, 15, 21, 18, 16), boxPx(-5, 0, 0, 21, 18, 4), boxPx(6, 0, 4, 7, 18, 15)),
            // SOUTH -> N_CLOSED
            List.of(boxPx(12, 0, -5, 16, 18, 21), boxPx(0, 0, -5, 1, 18, 21), boxPx(1, 0, 6, 12, 18, 7)),
            // WEST -> W_CLOSED
            List.of(boxPx(-5, 0, 0, 21, 18, 1), boxPx(-5, 0, 12, 21, 18, 16), boxPx(9, 0, 1, 10, 18, 12)));

    private static final DirectionalShape YZ_TABLE = DirectionalShape.ofTables(
            List.of(boxPx(3, 14, 0, 13, 15, 8)),
            List.of(boxPx(8, 14, 3, 16, 15, 13)),
            List.of(boxPx(3, 14, 8, 13, 15, 16)),
            List.of(boxPx(0, 14, 3, 8, 15, 13)));

    private static final double[][] GROUND_STATION_SIGN_MEMBERS = {
            {-10, 0, -7, 40},
            {23, 0, 26, 40},
            {-7, 22, 23, 24},
            {-8, 24, 24, 43}
    };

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
            "ss7d_front_bogey"
    );

    // =========================================================================
    // 4. Vanilla Minecraft Collision Constants
    // =========================================================================

    private static final AABB VANILLA_DOOR_NORTH = boxPx(0, 0, 13, 16, 16, 16);
    private static final AABB VANILLA_DOOR_SOUTH = boxPx(0, 0, 0, 16, 16, 3);
    private static final AABB VANILLA_DOOR_WEST = boxPx(13, 0, 0, 16, 16, 16);
    private static final AABB VANILLA_DOOR_EAST = boxPx(0, 0, 0, 3, 16, 16);

    private static final AABB VANILLA_TRAPDOOR_BOTTOM = boxPx(0, 0, 0, 16, 3, 16);
    private static final AABB VANILLA_TRAPDOOR_TOP = boxPx(0, 13, 0, 16, 16, 16);

    private static final AABB VANILLA_SLAB_BOTTOM = boxPx(0, 0, 0, 16, 8, 16);
    private static final AABB VANILLA_SLAB_TOP = boxPx(0, 8, 0, 16, 16, 16);

    private static final AABB VANILLA_SCAFFOLDING_TOP = boxPx(0, 14, 0, 16, 16, 16);
    private static final AABB VANILLA_BED = boxPx(0, 0, 0, 16, 9, 16);
    private static final AABB VANILLA_CHEST = boxPx(1, 0, 1, 15, 14, 15);
    private static final AABB VANILLA_LANTERN_STANDING = boxPx(5, 0, 5, 11, 7, 11);
    private static final AABB VANILLA_LANTERN_HANGING = boxPx(5, 1, 5, 11, 8, 11);
    private static final AABB VANILLA_CHAIN_Y = boxPx(6.5, 0, 6.5, 9.5, 16, 9.5);
    private static final AABB VANILLA_CHAIN_X = boxPx(0, 6.5, 6.5, 16, 9.5, 9.5);
    private static final AABB VANILLA_CHAIN_Z = boxPx(6.5, 6.5, 0, 9.5, 9.5, 16);
    private static final AABB VANILLA_ROD_Y = boxPx(6, 0, 6, 10, 16, 10);
    private static final AABB VANILLA_ROD_X = boxPx(0, 6, 6, 16, 10, 10);
    private static final AABB VANILLA_ROD_Z = boxPx(6, 6, 0, 10, 10, 16);
    private static final AABB VANILLA_DAYLIGHT_DETECTOR = boxPx(0, 0, 0, 16, 6, 16);
    private static final AABB VANILLA_DIODE = boxPx(0, 0, 0, 16, 2, 16);
    private static final AABB VANILLA_CAMPFIRE = boxPx(0, 0, 0, 16, 7, 16);
    private static final AABB VANILLA_ENCHANTING_TABLE = boxPx(0, 0, 0, 16, 12, 16);
    private static final AABB VANILLA_STONECUTTER = boxPx(0, 0, 0, 16, 9, 16);
    private static final AABB VANILLA_FLOWER_POT = boxPx(5, 0, 5, 11, 6, 11);

    private static final Set<String> VANILLA_PASSABLE_EXACT = Set.of(
            "air", "cave_air", "void_air", "structure_void", "light",
            "water", "lava", "bubble_column", "fire", "soul_fire", "nether_portal", "end_portal",
            "cobweb", "powder_snow",
            "rail", "powered_rail", "detector_rail", "activator_rail",
            "lever", "tripwire", "tripwire_hook", "string", "redstone_wire",
            "torch", "wall_torch", "soul_torch", "soul_wall_torch", "redstone_torch", "redstone_wall_torch",
            "short_grass", "grass", "tall_grass", "fern", "large_fern", "dead_bush", "seagrass", "tall_seagrass",
            "kelp", "kelp_plant", "sugar_cane", "bamboo_sapling", "sweet_berry_bush", "glow_lichen",
            "sculk_vein", "hanging_roots", "small_dripleaf", "spore_blossom", "pink_petals",
            "vine", "weeping_vines", "weeping_vines_plant", "twisting_vines", "twisting_vines_plant",
            "cave_vines", "cave_vines_plant",
            "wheat", "carrots", "potatoes", "beetroots", "nether_wart", "melon_stem", "pumpkin_stem",
            "attached_melon_stem", "attached_pumpkin_stem", "pitcher_crop", "torchflower_crop",
            "dandelion", "poppy", "blue_orchid", "allium", "azure_bluet", "red_tulip", "orange_tulip",
            "white_tulip", "pink_tulip", "oxeye_daisy", "cornflower", "lily_of_the_valley", "wither_rose",
            "torchflower", "sunflower", "lilac", "rose_bush", "peony", "pitcher_plant",
            "brown_mushroom", "red_mushroom", "crimson_fungus", "warped_fungus", "crimson_roots", "warped_roots",
            "nether_sprouts", "frogspawn"
    );

    private CarriageCollisionShapeCatalog() {}

    // =========================================================================
    // 5. Public Query APIs (Seats, Climbables, Z0 Blocks & Vanilla Blocks)
    // =========================================================================

    /**
     * Returns exact {@code StandaloneSeatYZBlock} collision boxes:
     * {@code forPlayer == true -> [0, 0, 0, 1, 3/16, 1]} ({@link #SEAT_YZ_PLAYER_COLLISION}),
     * {@code forPlayer == false -> [0, 0, 0, 1, 6/16, 1]} ({@link #SEAT_YZ_COLLISION}).
     */
    public static List<AABB> seatYzCollisionBoxes(boolean forPlayer) {
        return forPlayer ? SEAT_YZ_PLAYER_LIST : SEAT_YZ_ENTITY_LIST;
    }

    /** Returns exact {@code SeatCollision.ForSeatYZBlock} outline boxes for {@code facing}. */
    public static List<AABB> seatYzOutlineBoxes(Face facing) {
        Face f = normalizeHorizontal(facing);
        return (f == Face.NORTH || f == Face.SOUTH) ? SEAT_YZ_OUTLINE_SN : SEAT_YZ_OUTLINE_WE;
    }

    /** Returns exact {@code SeatCollision.ForRZSeatBlock} cushion + legs collision boxes for {@code facing}. */
    public static List<AABB> seatRzCollisionBoxes(Face facing) {
        return SEAT_RZ_COLLISION.get(facing);
    }

    /** Returns exact {@code SeatCollision.ForRZSeatBlock} full outline boxes for {@code facing}. */
    public static List<AABB> seatRzOutlineBoxes(Face facing) {
        return SEAT_RZ_OUTLINE.get(facing);
    }

    /** Returns exact {@code DriverSeatGeometry} support collision boxes (delegated to Z0 {@link SeatDismountSolver}). */
    public static List<AABB> driverSeatCollisionBoxes(boolean cabSeat, Face facing) {
        return (cabSeat ? SeatDismountSolver.driverSeatCab() : SeatDismountSolver.driverSeatOriginal()).supports(facing);
    }

    /** Returns exact {@code DriverSeatGeometry} outline boxes (support + trim) for {@code facing}. */
    public static List<AABB> driverSeatOutlineBoxes(boolean cabSeat, Face facing) {
        return (cabSeat ? SeatDismountSolver.driverSeatCab() : SeatDismountSolver.driverSeatOriginal()).outline(facing);
    }

    /**
     * Returns {@code true} iff {@code state} is one of HeXie's 7 boarding-stair ladder blocks
     * (all 7 are walkable stairs and explicitly NON-climbable).
     */
    public static boolean isNonClimbableHexieLadder(BlockStateData state) {
        return state != null && isNonClimbableHexieLadder(state.blockId());
    }

    /** Returns {@code true} iff {@code blockId} is one of HeXie's 7 non-climbable boarding-stair ladders. */
    public static boolean isNonClimbableHexieLadder(BlockId blockId) {
        return blockId != null
                && NAMESPACE_HEXIE.equals(blockId.namespace())
                && HEXIE_NON_CLIMBABLE_LADDER_PATHS.contains(blockId.path());
    }

    /**
     * Authoritative climbable block test:
     * <ul>
     *   <li>Always returns {@code false} for all 7 HeXie boarding-stair ladders ({@link #HEXIE_NON_CLIMBABLE_LADDER_PATHS}).</li>
     *   <li>Returns {@code true} ONLY for genuine vanilla climbable blocks ({@link #VANILLA_CLIMBABLE_PATHS}).</li>
     * </ul>
     */
    public static boolean isClimbable(BlockStateData state) {
        return state != null && isClimbable(state.blockId());
    }

    /** Authoritative climbable test by {@link BlockId}. */
    public static boolean isClimbable(BlockId blockId) {
        if (blockId == null) return false;
        if (isNonClimbableHexieLadder(blockId)) return false;
        return NAMESPACE_MINECRAFT.equals(blockId.namespace())
                && VANILLA_CLIMBABLE_PATHS.contains(blockId.path());
    }

    /**
     * Computes exact carriage-local {@link ConvexShape} collision primitives for a Z0-managed
     * HeXie block (seats, FreePaint panel/roof, FreePlace, ModelWorkbench, station facilities,
     * signage, and bogeys).
     *
     * <p>Returns {@link Optional#empty()} if the block is not a Z0-managed HeXie block
     * (allowing higher-zone bakers such as {@code CarriageCollisionBaker} to resolve carbody,
     * pack, head-shell, modular-part, and coupler blocks cleanly).
     */
    public static Optional<List<ConvexShape>> resolveBaseHexieCollision(BlockStateData state, Cell cell,
                                                                        boolean forPlayer) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(cell, "cell");
        if (state.isAir()) return Optional.of(List.of());
        BlockId id = state.blockId();
        if (!NAMESPACE_HEXIE.equals(id.namespace())) {
            return Optional.empty();
        }
        String path = id.path();

        // --- Seats (verbatim PLAYER_COLLISION=0..3/16 vs COLLISION=0..6/16, RZ, Driver/Cab) ---
        switch (path) {
            case "seat_yz", "yz_seat22" -> {
                return Optional.of(translateToConvex(seatYzCollisionBoxes(forPlayer), cell));
            }
            case "seat_rz" -> {
                return Optional.of(translateToConvex(seatRzCollisionBoxes(horizontalFacing(state, Face.NORTH)), cell));
            }
            case "crh2a_driver_seat" -> {
                return Optional.of(translateToConvex(driverSeatCollisionBoxes(false, horizontalFacing(state, Face.NORTH)), cell));
            }
            case "crh2a_cab_seat" -> {
                return Optional.of(translateToConvex(driverSeatCollisionBoxes(true, horizontalFacing(state, Face.NORTH)), cell));
            }

            // --- FreePlace (随心放): exact OBB for non-seat equipment; LOW_COLLISION for seats ---
            case "free_place", "free_place_soft_seat", "carriage25g_ac_kld29", "carriage25g_ac_kld40" -> {
                return Optional.of(resolveFreePlaceCollision(state, cell, path));
            }

            // --- FreePaint Panel (随心涂方块): 6-facing exact thickness & depth offset ---
            case "free_paint_panel" -> {
                FreePaintPanelCellData cfg = state.payloadAs(FreePaintPanelCellData.class)
                        .orElse(FreePaintPanelCellData.DEFAULT);
                AABB local = computeFreePaintPanelBox(anyFacing(state, Face.NORTH), cfg);
                return Optional.of(List.of(ConvexShape.OrientedBox.fromAabb(translateBox(local, cell))));
            }

            // --- FreePaint Roof (随心涂车顶): exact 3-zone parametric boxes ---
            case "free_paint_roof" -> {
                FreePaintRoofCellData cfg = state.payloadAs(FreePaintRoofCellData.class)
                        .orElse(FreePaintRoofCellData.DEFAULT);
                Face facing = horizontalFacing(state, Face.EAST);
                boolean acCutoutOpen = state.booleanProperty("open", false);
                List<AABB> boxes = computeFreePaintRoofBoxes(facing, cfg, acCutoutOpen);
                return Optional.of(translateToConvex(boxes, cell));
            }

            // --- FreePaint Omni (随心涂万象方块): dynamic 3-axis cuboid or empty when noCollision ---
            case "free_paint_omni" -> {
                FreePaintOmniCellData cfg = state.payloadAs(FreePaintOmniCellData.class)
                        .orElse(FreePaintOmniCellData.DEFAULT);
                if (cfg.noCollision()) {
                    return Optional.of(List.of());
                }
                AABB local = computeFreePaintOmniBox(horizontalFacing(state, Face.NORTH), cfg);
                return Optional.of(List.of(ConvexShape.OrientedBox.fromAabb(translateBox(local, cell))));
            }

            // --- ModelWorkbench (anchor & standalone collider fallback) ---
            case "model_workbench" -> {
                return Optional.of(resolveModelWorkbenchCollision(state, cell));
            }
            case "model_workbench_collider" -> {
                return Optional.of(resolveWorkbenchColliderCollision(state, cell));
            }

            // --- Station & Facility blocks (verbatim FacilityCollision) ---
            case "smooth_quartz_angle_22_up" -> {
                return Optional.of(translateToConvex(ANGLE_BLOCK_22.get(horizontalFacing(state, Face.EAST)), cell));
            }
            case "ceilin_shelf" -> {
                return Optional.of(translateToConvex(CEILING_SHELF_BOXES, cell));
            }
            case "electric_fence_door_block" -> {
                boolean open = state.booleanProperty("open", false);
                return Optional.of(open ? List.of() : translateToConvex(ELECTRIC_FENCE_CLOSED, cell));
            }
            case "electric_fence_wall_block" -> {
                return Optional.of(translateToConvex(ELECTRIC_FENCE_CLOSED, cell));
            }
            case "green_fence" -> {
                boolean right = !"left".equalsIgnoreCase(state.propertyOrDefault("hinge", "right"));
                Face f = horizontalFacing(state, Face.EAST);
                return Optional.of(translateToConvex((right ? GREEN_FENCE_RIGHT : GREEN_FENCE_LEFT).get(f), cell));
            }
            case "green_fence_45" -> {
                boolean right = !"left".equalsIgnoreCase(state.propertyOrDefault("hinge", "right"));
                Face f = horizontalFacing(state, Face.NORTH);
                boolean eastWest = (f == Face.EAST || f == Face.WEST);
                List<AABB> diag = (right == eastWest) ? GREEN_FENCE_45_WE : GREEN_FENCE_45_NS;
                return Optional.of(translateToConvex(diag, cell));
            }
            case "smooth_quartz_panel_2" -> {
                return Optional.of(translateToConvex(THIN_PANEL_2.get(horizontalFacing(state, Face.NORTH)), cell));
            }
            case "smooth_quartz_panel_4" -> {
                return Optional.of(translateToConvex(THIN_PANEL_4.get(horizontalFacing(state, Face.NORTH)), cell));
            }
            case "smooth_quartz_panel_half", "boiling_water_place" -> {
                return Optional.of(translateToConvex(THIN_PANEL_HALF.get(horizontalFacing(state, Face.NORTH)), cell));
            }
            case "ticket_vendor" -> {
                return Optional.of(translateToConvex(TICKET_VENDOR_BOXES, cell));
            }
            case "turns_a_block" -> {
                boolean open = state.booleanProperty("open", false);
                Face f = horizontalFacing(state, Face.NORTH);
                return Optional.of(translateToConvex((open ? TURNSTILE_A_OPEN : TURNSTILE_A_CLOSED).get(f), cell));
            }
            case "turns_b_block" -> {
                boolean open = state.booleanProperty("open", false);
                Face f = horizontalFacing(state, Face.NORTH);
                return Optional.of(translateToConvex((open ? TURNSTILE_B_OPEN : TURNSTILE_B_CLOSED).get(f), cell));
            }
            case "yz_table" -> {
                return Optional.of(translateToConvex(YZ_TABLE.get(horizontalFacing(state, Face.NORTH)), cell));
            }
            case "original_25z_floor_carpet" -> {
                return Optional.of(translateToConvex(CARPET_BOXES, cell));
            }
            case "clay_slab" -> {
                return Optional.of(translateToConvex(vanillaSlabBoxes(state), cell));
            }
            case "clay_stairs" -> {
                return Optional.of(translateToConvex(vanillaStairBoxes(state), cell));
            }
            case "megaphone", "cr_logo" -> {
                return Optional.of(translateToConvex(UNIT_CUBE_LIST, cell));
            }

            // --- Signage blocks (verbatim SignCollision) ---
            case "ground_station_sign" -> {
                return Optional.of(translateToConvex(computeGroundStationSignBoxes(state), cell));
            }
            case "laquered_board_block", "train_no_block", "train_bottom_panel_block" -> {
                return Optional.of(translateToConvex(SIGN_PLATE.get(horizontalFacing(state, Face.EAST)), cell));
            }
            case "train_speed_block" -> {
                return Optional.of(translateToConvex(TRAIN_SPEED_BOXES, cell));
            }
            case "crh2a_electronic_signage", "crh2a_carriage_number_display" -> {
                return Optional.of(translateToConvex(UNIT_CUBE_LIST, cell));
            }

            // --- Bogey blocks (StandaloneBogeyBlock: head_mounted=true -> empty; else shifted unit cube) ---
            case "crh2a_physical_head_bogey" -> {
                return Optional.of(List.of());
            }
            default -> {
                if (BOGEY_BLOCK_PATHS.contains(path)) {
                    return Optional.of(resolveBogeyCollision(state, cell));
                }
                if (path.startsWith("weathering_resistant_steel") || path.startsWith("waxed_weathering_resistant_steel")) {
                    return Optional.of(translateToConvex(UNIT_CUBE_LIST, cell));
                }
                return Optional.empty();
            }
        }
    }

    /**
     * Resolves a cell against Z0 HeXie shapes first, then vanilla Minecraft shapes and full-cube fallback.
     * Higher-zone carbody/pack blocks are NOT resolved here — callers in Z2+ should use
     * {@code CarriageCollisionBaker}.
     */
    public static CellShape resolveBaseOrVanilla(BlockStateData state, Cell cell, boolean forPlayer) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(cell, "cell");
        if (state.isAir()) return CellShape.EMPTY;
        Optional<List<ConvexShape>> hexie = resolveBaseHexieCollision(state, cell, forPlayer);
        if (hexie.isPresent()) {
            return new CellShape(hexie.get(), false);
        }
        return resolveVanillaOrFallback(state, cell);
    }

    /** Pure-Java SPI allowing platform runtimes to supply exact {@code BlockState.getCollisionShape()} boxes. */
    @FunctionalInterface
    public interface ExternalBlockCollisionResolver {
        Optional<CellShape> resolve(BlockStateData state, Cell cell);
    }

    private static volatile ExternalBlockCollisionResolver externalCollisionResolver;

    public static void setExternalBlockCollisionResolver(ExternalBlockCollisionResolver resolver) {
        externalCollisionResolver = resolver;
    }

    public static Optional<CellShape> resolveExternalCollision(BlockStateData state, Cell cell) {
        ExternalBlockCollisionResolver r = externalCollisionResolver;
        if (r == null || state == null || cell == null || state.isAir()) {
            return Optional.empty();
        }
        return r.resolve(state, cell);
    }

    /**
     * Resolves vanilla and third-party/modded block collision shapes via the registered platform
     * {@link ExternalBlockCollisionResolver} (real {@code BlockState.getCollisionShape()} boxes) first,
     * falling back to pure-Java vanilla rules in headless tests.
     */
    public static CellShape resolveVanillaOrFallback(BlockStateData state, Cell cell) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(cell, "cell");
        if (state.isAir()) return CellShape.EMPTY;
        Optional<CellShape> external = resolveExternalCollision(state, cell);
        if (external.isPresent()) {
            return external.get();
        }
        boolean climbable = isClimbable(state);
        BlockId id = state.blockId();
        String path = id.path();

        if (NAMESPACE_MINECRAFT.equals(id.namespace())) {
            if ("ladder".equals(path)) {
                return new CellShape(translateToConvex(vanillaLadderBoxes(state), cell), true);
            }
            if ("scaffolding".equals(path)) {
                return new CellShape(translateToConvex(List.of(VANILLA_SCAFFOLDING_TOP), cell), true);
            }
            if (isVanillaPassable(path)) {
                return new CellShape(List.of(), climbable);
            }
            if ("snow".equals(path)) {
                int layers = state.intProperty("layers", 1);
                if (layers <= 1) return CellShape.EMPTY;
                int clamped = Math.min(8, layers);
                return new CellShape(translateToConvex(List.of(boxPx(0, 0, 0, 16, (clamped - 1) * 2, 16)), cell), false);
            }
            if (path.endsWith("_slab")) {
                return new CellShape(translateToConvex(vanillaSlabBoxes(state), cell), false);
            }
            if (path.endsWith("_stairs")) {
                return new CellShape(translateToConvex(vanillaStairBoxes(state), cell), false);
            }
            if (path.endsWith("_trapdoor")) {
                return new CellShape(translateToConvex(vanillaTrapdoorBoxes(state), cell), false);
            }
            if (path.endsWith("_door")) {
                return new CellShape(translateToConvex(vanillaDoorBoxes(state), cell), false);
            }
            if (path.endsWith("_fence_gate")) {
                return new CellShape(translateToConvex(vanillaFenceGateBoxes(state), cell), false);
            }
            if (path.endsWith("_fence")) {
                return new CellShape(translateToConvex(vanillaFenceBoxes(state), cell), false);
            }
            if (path.endsWith("_wall")) {
                return new CellShape(translateToConvex(vanillaWallBoxes(state), cell), false);
            }
            if (path.endsWith("_pane") || "iron_bars".equals(path)) {
                return new CellShape(translateToConvex(vanillaPaneBoxes(state), cell), false);
            }
            if (path.endsWith("_carpet") || "moss_carpet".equals(path)) {
                return new CellShape(translateToConvex(CARPET_BOXES, cell), false);
            }
            if (path.endsWith("_bed")) {
                return new CellShape(translateToConvex(List.of(VANILLA_BED), cell), false);
            }
            if ("chest".equals(path) || "trapped_chest".equals(path) || "ender_chest".equals(path)) {
                return new CellShape(translateToConvex(List.of(VANILLA_CHEST), cell), false);
            }
            if ("lantern".equals(path) || "soul_lantern".equals(path)) {
                AABB box = state.booleanProperty("hanging", false)
                        ? VANILLA_LANTERN_HANGING : VANILLA_LANTERN_STANDING;
                return new CellShape(translateToConvex(List.of(box), cell), false);
            }
            if ("chain".equals(path)) {
                return new CellShape(translateToConvex(List.of(vanillaAxialBox(state, VANILLA_CHAIN_X, VANILLA_CHAIN_Y, VANILLA_CHAIN_Z)), cell), false);
            }
            if ("end_rod".equals(path) || "lightning_rod".equals(path)) {
                Face f = anyFacing(state, Face.UP);
                AABB box = switch (f) {
                    case EAST, WEST -> VANILLA_ROD_X;
                    case NORTH, SOUTH -> VANILLA_ROD_Z;
                    default -> VANILLA_ROD_Y;
                };
                return new CellShape(translateToConvex(List.of(box), cell), false);
            }
            if ("daylight_detector".equals(path)) {
                return new CellShape(translateToConvex(List.of(VANILLA_DAYLIGHT_DETECTOR), cell), false);
            }
            if ("repeater".equals(path) || "comparator".equals(path)) {
                return new CellShape(translateToConvex(List.of(VANILLA_DIODE), cell), false);
            }
            if ("campfire".equals(path) || "soul_campfire".equals(path)) {
                return new CellShape(translateToConvex(List.of(VANILLA_CAMPFIRE), cell), false);
            }
            if ("enchanting_table".equals(path)) {
                return new CellShape(translateToConvex(List.of(VANILLA_ENCHANTING_TABLE), cell), false);
            }
            if ("stonecutter".equals(path)) {
                return new CellShape(translateToConvex(List.of(VANILLA_STONECUTTER), cell), false);
            }
            if ("flower_pot".equals(path) || path.startsWith("potted_")) {
                return new CellShape(translateToConvex(List.of(VANILLA_FLOWER_POT), cell), false);
            }
        }
        return new CellShape(translateToConvex(UNIT_CUBE_LIST, cell), climbable);
    }

    // =========================================================================
    // 6. Exact Parametric Shape Builders (FreePaint, FreePlace, Workbench, Vanilla)
    // =========================================================================

    /** Verbatim {@code FreePaintPanelBlock.computeShape(Direction, PanelConfig)} in block-local [0..1] units. */
    public static AABB computeFreePaintPanelBox(Face facing, FreePaintPanelCellData cfg) {
        FreePaintPanelCellData safe = cfg == null ? FreePaintPanelCellData.DEFAULT : cfg;
        Face f = facing == null ? Face.NORTH : facing;
        double min = safe.minAlongNormal();
        double max = safe.maxAlongNormal();
        return switch (f) {
            case SOUTH -> new AABB(0.0, 0.0, min, 1.0, 1.0, max);
            case NORTH -> new AABB(0.0, 0.0, 1.0 - max, 1.0, 1.0, 1.0 - min);
            case EAST -> new AABB(min, 0.0, 0.0, max, 1.0, 1.0);
            case WEST -> new AABB(1.0 - max, 0.0, 0.0, 1.0 - min, 1.0, 1.0);
            case UP -> new AABB(0.0, min, 0.0, 1.0, max, 1.0);
            case DOWN -> new AABB(0.0, 1.0 - max, 0.0, 1.0, 1.0 - min, 1.0);
        };
    }

    /**
     * Exact 3-zone parametric roof collision boxes matching {@code FreePaintRoofGeometry.computeCollisionBoxes}
     * verbatim without depending on higher zones.
     */
    public static List<AABB> computeFreePaintRoofBoxes(Face facing, FreePaintRoofCellData cfg, boolean acCutoutOpen) {
        FreePaintRoofCellData safe = cfg == null ? FreePaintRoofCellData.DEFAULT : cfg;
        Face dir = isHorizontal(facing) ? facing : Face.EAST;
        float h = safe.wallHeight();
        float vOff = safe.verticalOffset();
        float shift = (h - 5.0f) + vOff;
        List<AABB> boxes = new ArrayList<>(8);
        if (h > 0.0f) {
            boxes.add(roofOrientedBox(dir, 5.4, vOff, -8.0, 9.0, h + vOff, 8.0));
        }
        boxes.add(roofOrientedBox(dir, 4.0, 5.0 + shift, -8.0, 9.0, 8.2 + shift, 8.0));
        boxes.add(roofOrientedBox(dir, -16.0, 8.2 + shift, -8.0, 7.6, 11.0 + shift, 8.0));
        if (!acCutoutOpen) {
            boxes.add(roofOrientedBox(dir, -16.0, 11.0 + shift, -8.0, 4.0, 13.6 + shift, 8.0));
            boxes.add(roofOrientedBox(dir, -16.0, 13.6 + shift, -8.0, -1.5, 15.8 + shift, 8.0));
            boxes.add(roofOrientedBox(dir, -16.0, 15.8 + shift, -8.0, -7.0, 17.2 + shift, 8.0));
            boxes.add(roofOrientedBox(dir, -16.0, 17.2 + shift, -8.0, -12.0, 18.2 + shift, 8.0));
        }
        return List.copyOf(boxes);
    }

    /** Exact local AABB in block-local coordinates for {@code free_paint_omni} rotated by facing. */
    public static AABB computeFreePaintOmniBox(Face facing, FreePaintOmniCellData cfg) {
        FreePaintOmniCellData safe = cfg == null ? FreePaintOmniCellData.DEFAULT : cfg;
        Face fDir = facing == null ? Face.NORTH : facing;
        Face rDir = switch (fDir) {
            case SOUTH, UP, DOWN -> Face.EAST;
            case NORTH -> Face.WEST;
            case EAST -> Face.NORTH;
            case WEST -> Face.SOUTH;
        };
        Face uDir = switch (fDir) {
            case UP -> Face.NORTH;
            case DOWN -> Face.SOUTH;
            default -> Face.UP;
        };
        double halfR = safe.sizeX() / 32.0;
        double halfU = safe.sizeY() / 32.0;
        double halfF = safe.sizeZ() / 32.0;
        double cR = safe.offsetX() / 16.0;
        double cU = safe.offsetY() / 16.0;
        double cF = safe.offsetZ() / 16.0;
        double[] rs = {cR - halfR, cR + halfR};
        double[] us = {cU - halfU, cU + halfU};
        double[] fs = {cF - halfF, cF + halfF};
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (double r : rs) {
            for (double u : us) {
                for (double f : fs) {
                    double x = 0.5 + r * rDir.dx() + u * uDir.dx() + f * fDir.dx();
                    double y = 0.5 + r * rDir.dy() + u * uDir.dy() + f * fDir.dy();
                    double z = 0.5 + r * rDir.dz() + u * uDir.dz() + f * fDir.dz();
                    if (x < minX) minX = x;
                    if (y < minY) minY = y;
                    if (z < minZ) minZ = z;
                    if (x > maxX) maxX = x;
                    if (y > maxY) maxY = y;
                    if (z > maxZ) maxZ = z;
                }
            }
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** Exact vanilla {@code DoorBlock} collision slab (3/16 thick) rotated by {@code facing}, {@code open}, {@code hinge}. */
    public static List<AABB> vanillaDoorBoxes(BlockStateData state) {
        Face facing = horizontalFacing(state, Face.NORTH);
        boolean open = state.booleanProperty("open", false);
        boolean rightHinge = "right".equalsIgnoreCase(state.propertyOrDefault("hinge", "left"));
        return vanillaDoorBoxes(facing, open, rightHinge);
    }

    public static List<AABB> vanillaDoorBoxes(Face facing, boolean open, boolean rightHinge) {
        AABB box = switch (facing) {
            case EAST -> !open ? VANILLA_DOOR_EAST : (rightHinge ? VANILLA_DOOR_NORTH : VANILLA_DOOR_SOUTH);
            case SOUTH -> !open ? VANILLA_DOOR_SOUTH : (rightHinge ? VANILLA_DOOR_EAST : VANILLA_DOOR_WEST);
            case WEST -> !open ? VANILLA_DOOR_WEST : (rightHinge ? VANILLA_DOOR_SOUTH : VANILLA_DOOR_NORTH);
            default -> !open ? VANILLA_DOOR_NORTH : (rightHinge ? VANILLA_DOOR_WEST : VANILLA_DOOR_EAST);
        };
        return List.of(box);
    }

    /** Exact vanilla {@code SlabBlock} collision box ({@code bottom}, {@code top}, {@code double}). */
    public static List<AABB> vanillaSlabBoxes(BlockStateData state) {
        String type = state.propertyOrDefault("type", "bottom").toLowerCase(Locale.ROOT);
        return switch (type) {
            case "top" -> List.of(VANILLA_SLAB_TOP);
            case "double" -> UNIT_CUBE_LIST;
            default -> List.of(VANILLA_SLAB_BOTTOM);
        };
    }

    /** Exact vanilla {@code StairBlock} collision boxes ({@code facing}, {@code half}, {@code shape}). */
    public static List<AABB> vanillaStairBoxes(BlockStateData state) {
        Face facing = horizontalFacing(state, Face.NORTH);
        boolean top = "top".equalsIgnoreCase(state.propertyOrDefault("half", "bottom"));
        String shape = state.propertyOrDefault("shape", "straight").toLowerCase(Locale.ROOT);
        AABB base = top ? VANILLA_SLAB_TOP : VANILLA_SLAB_BOTTOM;
        double y0 = top ? 0.0 : 0.5;
        double y1 = top ? 0.5 : 1.0;

        List<AABB> out = new ArrayList<>(3);
        out.add(base);
        switch (shape) {
            case "outer_left" -> out.add(DirectionalShape.rotate(new AABB(0.0, y0, 0.0, 0.5, y1, 0.5), facing));
            case "outer_right" -> out.add(DirectionalShape.rotate(new AABB(0.5, y0, 0.0, 1.0, y1, 0.5), facing));
            case "inner_left" -> {
                out.add(DirectionalShape.rotate(new AABB(0.0, y0, 0.0, 1.0, y1, 0.5), facing));
                out.add(DirectionalShape.rotate(new AABB(0.0, y0, 0.5, 0.5, y1, 1.0), facing));
            }
            case "inner_right" -> {
                out.add(DirectionalShape.rotate(new AABB(0.0, y0, 0.0, 1.0, y1, 0.5), facing));
                out.add(DirectionalShape.rotate(new AABB(0.5, y0, 0.5, 1.0, y1, 1.0), facing));
            }
            default -> out.add(DirectionalShape.rotate(new AABB(0.0, y0, 0.0, 1.0, y1, 0.5), facing));
        }
        return List.copyOf(out);
    }

    /** Translates a list of block-local AABBs by {@code (cell.x, cell.y, cell.z)} into carriage-local {@link ConvexShape}s. */
    public static List<ConvexShape> translateToConvex(List<AABB> localBoxes, Cell cell) {
        if (localBoxes == null || localBoxes.isEmpty()) return List.of();
        List<ConvexShape> out = new ArrayList<>(localBoxes.size());
        for (AABB b : localBoxes) {
            if (b != null) {
                out.add(ConvexShape.OrientedBox.fromAabb(translateBox(b, cell)));
            }
        }
        return List.copyOf(out);
    }

    /** Translates a block-local AABB by {@code (cell.x, cell.y, cell.z)}. */
    public static AABB translateBox(AABB b, Cell cell) {
        return new AABB(
                b.minX() + cell.x(), b.minY() + cell.y(), b.minZ() + cell.z(),
                b.maxX() + cell.x(), b.maxY() + cell.y(), b.maxZ() + cell.z());
    }

    /** Extracts a horizontal {@link Face} from {@code state}'s {@code facing} property, with fallback. */
    public static Face horizontalFacing(BlockStateData state, Face fallback) {
        Face parsed = BlockStateData.parseHorizontalFace(state.properties().get("facing"));
        if (parsed != null) return parsed;
        Face normFallback = isHorizontal(fallback) ? fallback : Face.NORTH;
        return normFallback;
    }

    /** Extracts any 6-way {@link Face} from {@code state}'s {@code facing} property, with fallback. */
    public static Face anyFacing(BlockStateData state, Face fallback) {
        String raw = state.properties().get("facing");
        if (raw == null) return fallback == null ? Face.NORTH : fallback;
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "north" -> Face.NORTH;
            case "east" -> Face.EAST;
            case "south" -> Face.SOUTH;
            case "west" -> Face.WEST;
            case "up" -> Face.UP;
            case "down" -> Face.DOWN;
            default -> fallback == null ? Face.NORTH : fallback;
        };
    }

    // =========================================================================
    // 7. Internal Resolvers & Helpers
    // =========================================================================

    private static List<ConvexShape> resolveFreePlaceCollision(BlockStateData state, Cell cell, String path) {
        String defaultModel = switch (path) {
            case "carriage25g_ac_kld29" -> MODEL_ID_AC_KLD29;
            case "carriage25g_ac_kld40" -> MODEL_ID_AC_KLD40;
            case "free_place_soft_seat" -> MODEL_ID_SOFT_SEAT;
            default -> MODEL_ID_HARD_SEAT;
        };
        FreePlaceCellData cfg = state.payloadAs(FreePlaceCellData.class)
                .orElse(new FreePlaceCellData(defaultModel, 0f, 0f, 0f, 0f, 0f, 0f));
        String modelId = cfg.modelId().isEmpty() ? defaultModel : cfg.modelId();

        if (MODEL_ID_HARD_SEAT.equals(modelId) || MODEL_ID_SOFT_SEAT.equals(modelId)) {
            AABB shifted = new AABB(
                    FREE_PLACE_LOW_COLLISION.minX() + cell.x() + cfg.offsetX(),
                    FREE_PLACE_LOW_COLLISION.minY() + cell.y() + cfg.offsetY(),
                    FREE_PLACE_LOW_COLLISION.minZ() + cell.z() + cfg.offsetZ(),
                    FREE_PLACE_LOW_COLLISION.maxX() + cell.x() + cfg.offsetX(),
                    FREE_PLACE_LOW_COLLISION.maxY() + cell.y() + cfg.offsetY(),
                    FREE_PLACE_LOW_COLLISION.maxZ() + cell.z() + cfg.offsetZ());
            return List.of(ConvexShape.OrientedBox.fromAabb(shifted));
        }

        AABB localBounds = switch (modelId) {
            case MODEL_ID_AC_KLD29 -> FREE_PLACE_AC_KLD29_BOUNDS;
            case MODEL_ID_AC_KLD40 -> FREE_PLACE_AC_KLD40_BOUNDS;
            default -> FREE_PLACE_DEFAULT_OUTLINE;
        };
        Quat q = Quat.fromEulerYXZ(
                Math.toRadians(-cfg.yaw()),
                Math.toRadians(cfg.pitch()),
                Math.toRadians(cfg.roll()));
        Vec translation = new Vec(
                cell.x() + cfg.offsetX(),
                cell.y() + cfg.offsetY(),
                cell.z() + cfg.offsetZ());
        return List.of(ConvexShape.OrientedBox.fromLocalBoxTransformed(localBounds, HALF_PIVOT, q, translation));
    }

    private static List<ConvexShape> resolveModelWorkbenchCollision(BlockStateData state, Cell cell) {
        Optional<ModelWorkbenchCellData> opt = state.payloadAs(ModelWorkbenchCellData.class);
        if (opt.isEmpty()) {
            return List.of();
        }
        ModelWorkbenchCellData data = opt.get();
        boolean isOpen = state.booleanProperty("open", data.doorOpen());
        List<ModelWorkbenchCellData.CollisionBox> active = data.activeCollisionBoxes(isOpen);
        if (active.isEmpty()) {
            return List.of();
        }
        List<ConvexShape> out = new ArrayList<>(active.size());
        for (ModelWorkbenchCellData.CollisionBox cb : active) {
            out.add(ConvexShape.OrientedBox.fromAabb(translateBox(cb.toAabb(), cell)));
        }
        return List.copyOf(out);
    }

    private static List<ConvexShape> resolveWorkbenchColliderCollision(BlockStateData state, Cell cell) {
        Optional<WorkbenchColliderCellData> opt = state.payloadAs(WorkbenchColliderCellData.class);
        if (opt.isEmpty()) {
            return List.of();
        }
        WorkbenchColliderCellData data = opt.get();
        boolean isOpen = state.booleanProperty("open", false);
        List<AABB> staticBoxes = data.staticBoxes();
        List<AABB> doorBoxes = isOpen ? List.of() : data.doorBoxes();
        if (staticBoxes.isEmpty() && doorBoxes.isEmpty()) {
            return List.of();
        }
        List<ConvexShape> out = new ArrayList<>(staticBoxes.size() + doorBoxes.size());
        for (AABB b : staticBoxes) {
            out.add(ConvexShape.OrientedBox.fromAabb(translateBox(b, cell)));
        }
        for (AABB b : doorBoxes) {
            out.add(ConvexShape.OrientedBox.fromAabb(translateBox(b, cell)));
        }
        return List.copyOf(out);
    }

    private static List<ConvexShape> resolveBogeyCollision(BlockStateData state, Cell cell) {
        BogeyCellData data = state.payloadAs(BogeyCellData.class).orElse(null);
        boolean headMounted = state.booleanProperty("head_mounted", data != null && data.headMounted());
        if (headMounted) {
            return List.of();
        }
        // In a running carriage, BodyPose.y is already lifted by +floorOffset; keeping the bogey floor
        // collision flush with the carriage floor cell prevents double-shifting when floorHeight changes.
        AABB flush = new AABB(
                cell.x(), cell.y(), cell.z(),
                cell.x() + 1.0, cell.y() + 1.0, cell.z() + 1.0);
        return List.of(ConvexShape.OrientedBox.fromAabb(flush));
    }

    private static List<AABB> computeGroundStationSignBoxes(BlockStateData state) {
        int part = state.intProperty("part", 0);
        if (part < 0 || part > 8) return List.of();
        int x = (part % 3) - 1;
        int y = part / 3;
        Face facing = horizontalFacing(state, Face.NORTH);
        List<AABB> result = new ArrayList<>(4);
        for (double[] member : GROUND_STATION_SIGN_MEMBERS) {
            double left = Math.max(0.0, member[0] - x * 16.0);
            double right = Math.min(16.0, member[2] - x * 16.0);
            double bottom = Math.max(0.0, member[1] - y * 16.0);
            double top = Math.min(16.0, member[3] - y * 16.0);
            if (left >= right || bottom >= top) continue;
            if (facing == Face.SOUTH) {
                double old = left;
                left = 16.0 - right;
                right = 16.0 - old;
            }
            if (facing == Face.NORTH || facing == Face.SOUTH) {
                result.add(boxPx(left, bottom, 6.0, right, top, 10.0));
            } else if (facing == Face.WEST) {
                result.add(boxPx(6.0, bottom, 16.0 - right, 10.0, top, 16.0 - left));
            } else {
                result.add(boxPx(6.0, bottom, left, 10.0, top, right));
            }
        }
        return List.copyOf(result);
    }

    private static AABB roofOrientedBox(Face dir, double bx0, double by0, double bz0,
                                        double bx1, double by1, double bz1) {
        double[] p0 = roofToLocal(dir, bx0, by0, bz0);
        double[] p1 = roofToLocal(dir, bx1, by1, bz1);
        return new AABB(
                Math.min(p0[0], p1[0]), Math.min(p0[1], p1[1]), Math.min(p0[2], p1[2]),
                Math.max(p0[0], p1[0]), Math.max(p0[1], p1[1]), Math.max(p0[2], p1[2]));
    }

    private static double[] roofToLocal(Face dir, double bx, double by, double bz) {
        double dx = bx / 16.0;
        double dy = by / 16.0;
        double dz = bz / 16.0;
        return switch (dir) {
            case EAST -> new double[]{0.5 + dx, dy, 0.5 + dz};
            case SOUTH -> new double[]{0.5 - dz, dy, 0.5 + dx};
            case WEST -> new double[]{0.5 - dx, dy, 0.5 - dz};
            case NORTH -> new double[]{0.5 + dz, dy, 0.5 - dx};
            default -> new double[]{0.5 + dx, dy, 0.5 + dz};
        };
    }

    private static List<AABB> vanillaLadderBoxes(BlockStateData state) {
        Face f = horizontalFacing(state, Face.NORTH);
        return switch (f) {
            case SOUTH -> List.of(VANILLA_DOOR_SOUTH);
            case WEST -> List.of(VANILLA_DOOR_WEST);
            case EAST -> List.of(VANILLA_DOOR_EAST);
            default -> List.of(VANILLA_DOOR_NORTH);
        };
    }

    private static List<AABB> vanillaTrapdoorBoxes(BlockStateData state) {
        boolean open = state.booleanProperty("open", false);
        if (!open) {
            boolean top = "top".equalsIgnoreCase(state.propertyOrDefault("half", "bottom"));
            return List.of(top ? VANILLA_TRAPDOOR_TOP : VANILLA_TRAPDOOR_BOTTOM);
        }
        return vanillaLadderBoxes(state);
    }

    private static List<AABB> vanillaFenceGateBoxes(BlockStateData state) {
        if (state.booleanProperty("open", false)) return List.of();
        Face f = horizontalFacing(state, Face.NORTH);
        return (f == Face.EAST || f == Face.WEST)
                ? List.of(boxPx(6, 0, 0, 10, 24, 16))
                : List.of(boxPx(0, 0, 6, 16, 24, 10));
    }

    private static List<AABB> vanillaFenceBoxes(BlockStateData state) {
        List<AABB> out = new ArrayList<>(5);
        out.add(boxPx(6, 0, 6, 10, 24, 10));
        if (state.booleanProperty("north", false)) out.add(boxPx(6, 0, 0, 10, 24, 6));
        if (state.booleanProperty("south", false)) out.add(boxPx(6, 0, 10, 10, 24, 16));
        if (state.booleanProperty("west", false)) out.add(boxPx(0, 0, 6, 6, 24, 10));
        if (state.booleanProperty("east", false)) out.add(boxPx(10, 0, 6, 16, 24, 10));
        return List.copyOf(out);
    }

    private static List<AABB> vanillaWallBoxes(BlockStateData state) {
        List<AABB> out = new ArrayList<>(5);
        boolean north = isWallSideConnected(state.propertyOrDefault("north", "none"));
        boolean south = isWallSideConnected(state.propertyOrDefault("south", "none"));
        boolean west = isWallSideConnected(state.propertyOrDefault("west", "none"));
        boolean east = isWallSideConnected(state.propertyOrDefault("east", "none"));
        boolean up = state.booleanProperty("up", true);
        if (up || (!north && !south && !west && !east)) {
            out.add(boxPx(4, 0, 4, 12, 24, 12));
        }
        if (north) out.add(boxPx(5, 0, 0, 11, 24, 8));
        if (south) out.add(boxPx(5, 0, 8, 11, 24, 16));
        if (west) out.add(boxPx(0, 0, 5, 8, 24, 11));
        if (east) out.add(boxPx(8, 0, 5, 16, 24, 11));
        return List.copyOf(out);
    }

    private static boolean isWallSideConnected(String val) {
        return "low".equalsIgnoreCase(val) || "tall".equalsIgnoreCase(val) || "true".equalsIgnoreCase(val);
    }

    private static List<AABB> vanillaPaneBoxes(BlockStateData state) {
        List<AABB> out = new ArrayList<>(5);
        out.add(boxPx(7, 0, 7, 9, 16, 9));
        if (state.booleanProperty("north", false)) out.add(boxPx(7, 0, 0, 9, 16, 7));
        if (state.booleanProperty("south", false)) out.add(boxPx(7, 0, 9, 9, 16, 16));
        if (state.booleanProperty("west", false)) out.add(boxPx(0, 0, 7, 7, 16, 9));
        if (state.booleanProperty("east", false)) out.add(boxPx(9, 0, 7, 16, 16, 9));
        return List.copyOf(out);
    }

    private static AABB vanillaAxialBox(BlockStateData state, AABB xBox, AABB yBox, AABB zBox) {
        String axis = state.propertyOrDefault("axis", "y").toLowerCase(Locale.ROOT);
        return switch (axis) {
            case "x" -> xBox;
            case "z" -> zBox;
            default -> yBox;
        };
    }

    private static boolean isVanillaPassable(String path) {
        if (VANILLA_PASSABLE_EXACT.contains(path)) return true;
        return path.endsWith("_button")
                || path.endsWith("_pressure_plate")
                || path.endsWith("_sign")
                || path.endsWith("_wall_sign")
                || path.endsWith("_hanging_sign")
                || path.endsWith("_banner")
                || path.endsWith("_wall_banner")
                || path.endsWith("_sapling")
                || path.endsWith("_coral")
                || path.endsWith("_coral_fan")
                || path.endsWith("_coral_wall_fan");
    }

    private static DirectionalShape buildSeatRzOutline() {
        List<AABB> n = new ArrayList<>(SEAT_RZ_COLLISION.get(Face.NORTH));
        n.addAll(List.of(
                new AABB(0.125, 0.375, 0.578125, 0.875, 1.375, 0.828125),
                new AABB(0.0, 0.25, 0.1875, 0.125, 0.6875, 0.8125),
                new AABB(0.0, 0.25, 0.03125, 0.125, 0.4375, 0.1875),
                new AABB(0.0, 0.6875, 0.0625, 0.125, 0.8125, 0.8125),
                new AABB(0.875, 0.6875, 0.0625, 1.0, 0.8125, 0.8125),
                new AABB(0.875, 0.25, 0.1875, 1.0, 0.6875, 0.8125),
                new AABB(0.875, 0.25, 0.03125, 1.0, 0.4375, 0.1875),
                new AABB(0.15625, 0.6875, 0.8125, 0.84375, 1.125, 0.84375),
                new AABB(0.09375, 0.5625, 0.80625, 0.15625, 1.078125, 0.8375),
                new AABB(0.84375, 0.5625, 0.80625, 0.90625, 1.078125, 0.8375)));
        List<AABB> e = new ArrayList<>(SEAT_RZ_COLLISION.get(Face.EAST));
        e.addAll(List.of(
                new AABB(0.171875, 0.375, 0.125, 0.421875, 1.375, 0.875),
                new AABB(0.1875, 0.25, 0.0, 0.8125, 0.6875, 0.125),
                new AABB(0.8125, 0.25, 0.0, 0.96875, 0.4375, 0.125),
                new AABB(0.1875, 0.6875, 0.0, 0.9375, 0.8125, 0.125),
                new AABB(0.1875, 0.6875, 0.875, 0.9375, 0.8125, 1.0),
                new AABB(0.1875, 0.25, 0.875, 0.8125, 0.6875, 1.0),
                new AABB(0.8125, 0.25, 0.875, 0.96875, 0.4375, 1.0),
                new AABB(0.15625, 0.6875, 0.15625, 0.1875, 1.125, 0.84375),
                new AABB(0.1625, 0.5625, 0.09375, 0.19375, 1.078125, 0.15625),
                new AABB(0.1625, 0.5625, 0.84375, 0.19375, 1.078125, 0.90625)));
        List<AABB> s = new ArrayList<>(SEAT_RZ_COLLISION.get(Face.SOUTH));
        s.addAll(List.of(
                new AABB(0.125, 0.375, 0.171875, 0.875, 1.375, 0.421875),
                new AABB(0.875, 0.25, 0.1875, 1.0, 0.6875, 0.8125),
                new AABB(0.875, 0.25, 0.8125, 1.0, 0.4375, 0.96875),
                new AABB(0.875, 0.6875, 0.1875, 1.0, 0.8125, 0.9375),
                new AABB(0.0, 0.6875, 0.1875, 0.125, 0.8125, 0.9375),
                new AABB(0.0, 0.25, 0.1875, 0.125, 0.6875, 0.8125),
                new AABB(0.0, 0.25, 0.8125, 0.125, 0.4375, 0.96875),
                new AABB(0.15625, 0.6875, 0.15625, 0.84375, 1.125, 0.1875),
                new AABB(0.84375, 0.5625, 0.1625, 0.90625, 1.078125, 0.19375),
                new AABB(0.09375, 0.5625, 0.1625, 0.15625, 1.078125, 0.19375)));
        List<AABB> w = new ArrayList<>(SEAT_RZ_COLLISION.get(Face.WEST));
        w.addAll(List.of(
                new AABB(0.578125, 0.375, 0.125, 0.828125, 1.375, 0.875),
                new AABB(0.1875, 0.25, 0.875, 0.8125, 0.6875, 1.0),
                new AABB(0.03125, 0.25, 0.875, 0.1875, 0.4375, 1.0),
                new AABB(0.0625, 0.6875, 0.875, 0.8125, 0.8125, 1.0),
                new AABB(0.0625, 0.6875, 0.0, 0.8125, 0.8125, 0.125),
                new AABB(0.1875, 0.25, 0.0, 0.8125, 0.6875, 0.125),
                new AABB(0.03125, 0.25, 0.0, 0.1875, 0.4375, 0.125),
                new AABB(0.8125, 0.6875, 0.15625, 0.84375, 1.125, 0.84375),
                new AABB(0.80625, 0.5625, 0.84375, 0.8375, 1.078125, 0.90625),
                new AABB(0.80625, 0.5625, 0.09375, 0.8375, 1.078125, 0.15625)));
        return DirectionalShape.ofTables(n, e, s, w);
    }

    private static List<AABB> buildDiagonalFence(boolean northSouth) {
        List<AABB> out = new ArrayList<>(16);
        for (int i = 0; i < 16; i++) {
            if (northSouth) {
                int x = 15 - i;
                out.add(boxPx(x, 0, i, x + 1, 32, i + 1));
            } else {
                out.add(boxPx(i, 0, i, i + 1, 32, i + 1));
            }
        }
        return List.copyOf(out);
    }

    private static List<ConvexShape> toConvexShapes(List<AABB> boxes) {
        if (boxes.isEmpty()) return List.of();
        List<ConvexShape> out = new ArrayList<>(boxes.size());
        for (AABB b : boxes) {
            out.add(ConvexShape.OrientedBox.fromAabb(b));
        }
        return List.copyOf(out);
    }

    private static AABB boxPx(double x0, double y0, double z0, double x1, double y1, double z1) {
        return new AABB(
                Math.min(x0, x1) / 16.0, Math.min(y0, y1) / 16.0, Math.min(z0, z1) / 16.0,
                Math.max(x0, x1) / 16.0, Math.max(y0, y1) / 16.0, Math.max(z0, z1) / 16.0);
    }

    private static boolean isHorizontal(Face f) {
        return f == Face.NORTH || f == Face.EAST || f == Face.SOUTH || f == Face.WEST;
    }

    private static Face normalizeHorizontal(Face f) {
        return isHorizontal(f) ? f : Face.NORTH;
    }

    private static int horizontalIndex(Face f) {
        if (f == null) return 0;
        return switch (f) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
    }
}
