package willow.train.hexie.interaction;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import willow.train.hexie.base.collision.SeatLayout;
import willow.train.hexie.base.collision.SeatDismountSolver;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.carbody.CarbodyPartSwitches;
import willow.train.hexie.carbody.PartCellLayoutCatalog;
import willow.train.hexie.consist.CarriagePartGeometry;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistEnd;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceOccupancyPolicy;
import willow.train.hexie.packs.carriage25.Carriage25Pack;
import willow.train.hexie.packs.crh1a.Crh1aPack;
import willow.train.hexie.packs.crh2a.Crh2aPack;
import willow.train.hexie.packs.series25.Series25Pack;
import willow.train.hexie.packs.ss7d.Ss7dPack;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.WrenchProtocol;
import willow.train.hexie.running.bogey.WrenchSessionController;
import willow.train.hexie.running.coupler.ArticulatedCouplers;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.signage.PanelAttachmentPicker;
import willow.train.hexie.signage.PanelConversionCatalog;
import willow.train.hexie.signage.PanelDisplayLayout;
import willow.train.hexie.signage.PanelMarkingProfile;
import willow.train.hexie.signage.SignagePanelEnums.PanelAttachmentHitKind;
import willow.train.hexie.signage.SignagePanelEnums.PanelDisplayColumnKind;
import willow.train.hexie.signage.SignageToolService;
import willow.train.hexie.signage.SignageToolService.SignageEditorKind;
import willow.train.hexie.signage.SignageToolService.SignageTool;

/**
 * Pure-Java authoritative Z2 moving-carriage interaction router (leaf package {@code interaction}).
 *
 * <p>Unifies ALL moving-carriage right-click behaviors previously scattered across legacy Create
 * contraption handlers into one typed, server-authoritative pure-Java engine with zero MC/renderer
 * imports:
 * <ul>
 *   <li>The client resolves the hit in the displayed pose. The server applies interaction rules
 *       without projecting the ray into a later pose.</li>
 *   <li>All 5 Carriage25G moving interactions ({@code carriage25g_folding_door},
 *       {@code carriage25g_endface_dc600}, {@code carriage25g_foldingdoor_ladder},
 *       {@code carriage25g_carport_mid/side}, {@code carriage25g_floor_dc600}).</li>
 *   <li>All 4 SS7D moving interactions ({@code ss7d_carport_mid}, {@code ss7d_carport_side},
 *       {@code ss7d_floor}, {@code ss7d_door}) plus {@code ss7d_head} plate &amp; coupler picking.</li>
 *   <li>CRH1A moving interactions ({@code crh1a_psg_door_member}, {@code crh1a_psg_door},
 *       {@code crh1a_floor} lateral bogey skirts, {@code crh1a_head} 32-tick nose cover &amp;
 *       state-driven release + Scharfenberg coupler).</li>
 *   <li>CRH2A moving interactions ({@code crh2a_endface} 4-variant cycle + coupler,
 *       {@code crh2a_carport_mid_antenna} multi-cell alternate cycle, {@code crh2a_head}
 *       ColoredBrush-only number edit, {@code crh2a_passenger_door*} / {@code crh2a_cab_door},
 *       and {@code crh2a_head_floor part==17} integrated DT206 head bogey wrench).</li>
 *   <li>ModelWorkbench moving doors &amp; colliders resolving anchor directly via typed
 *       {@link WorkbenchColliderCellData#anchorOffset()} without brute-force search.</li>
 *   <li>FreePaint roof moving Harmony Wrench crown toggle ({@code free_paint_roof}).</li>
 *   <li>Seating ({@code seat_yz}/{@code yz_seat22} 4-quadrant {@link SeatLayout}, {@code seat_rz},
 *       {@code crh2a_driver_seat}/{@code crh2a_cab_seat}, and {@code free_place} via
 *       {@link FreePlaceOccupancyPolicy}).</li>
 *   <li>Couplers: two-click coupling ({@value #MAX_COUPLING_DISTANCE_M}m max distance,
 *       {@value #SELECTION_TIMEOUT_TICKS} ticks = 30s timeout, facing &amp; line-of-sight checks,
 *       all 4 {@link ConsistEnd} pairs), uncoupling, approach cancellation, reversible rescue
 *       adapter mounting &amp; unconditional Creative refund on unmount, and cover-vs-head
 *       classification.</li>
 *   <li>Harmony Wrench moving bogey sessions ({@code REVERSE}, {@code HEIGHT}, {@code LONGITUDINAL})
 *       and signage editors ({@code contentOnly=true}, White Brush strictly remove-only,
 *       ColoredBrush-only head/25G editors) plus carriage decal lease cleanup via
 *       {@link CustomAssetLifecyclePolicy}.</li>
 * </ul>
 */
public final class CarriageInteractionEngine {

    /** Range for standalone sticker removal requests. */
    public static final double MAX_INTERACT_REACH_M = 7.5;

    /** Maximum Euclidean distance between coupled endpoints in metres (verbatim {@code SnapshotCouplerInteraction}). */
    public static final double MAX_COUPLING_DISTANCE_M = 8.0;

    /** Two-click coupler selection expiry in ticks (30 seconds at 20 TPS). */
    public static final long SELECTION_TIMEOUT_TICKS = 20L * 30L;

    /** Standard YZ/RZ/FreePlace passenger eye height in metres. */
    public static final double SEAT_EYE_HEIGHT = SeatDismountSolver.EYE_HEIGHT;

    /** Exact CRH2A driver seat north-facing eye position ({@code DriverSeatGeometry.original}). */
    public static final Vec CRH2A_DRIVER_SEAT_NORTH_EYE = SeatDismountSolver.driverEyeOffset(false, Face.NORTH);

    /** Exact CRH2A cab seat north-facing eye position ({@code crh2a_cab_seat_geometry.json}). */
    public static final Vec CRH2A_CAB_SEAT_NORTH_EYE = SeatDismountSolver.driverEyeOffset(true, Face.NORTH);

    // ---- Sound Event IDs (pure strings; zero MC SoundEvent imports) ----
    public static final String SOUND_IRON_DOOR_OPEN = "minecraft:block.iron_door.open";
    public static final String SOUND_IRON_DOOR_CLOSE = "minecraft:block.iron_door.close";
    public static final String SOUND_WOODEN_DOOR_OPEN = "minecraft:block.wooden_door.open";
    public static final String SOUND_WOODEN_DOOR_CLOSE = "minecraft:block.wooden_door.close";
    public static final String SOUND_IRON_TRAPDOOR_OPEN = "minecraft:block.iron_trapdoor.open";
    public static final String SOUND_IRON_TRAPDOOR_CLOSE = "minecraft:block.iron_trapdoor.close";
    public static final String SOUND_WOOL_BREAK = "minecraft:block.wool.break";

    // ---- Canonical Block IDs ----
    private static final BlockId BLOCK_C25G_FOLDING_DOOR = BlockId.hexie("carriage25g_folding_door");
    private static final BlockId BLOCK_C25G_ENDFACE = Carriage25Pack.ENDFACE_ID;
    private static final BlockId BLOCK_C25G_LADDER = BlockId.hexie("carriage25g_foldingdoor_ladder");
    private static final BlockId BLOCK_C25G_CARPORT_MID = BlockId.hexie("carriage25g_carport_mid");
    private static final BlockId BLOCK_C25G_CARPORT_SIDE = BlockId.hexie("carriage25g_carport_side");
    private static final BlockId BLOCK_C25G_FLOOR = BlockId.hexie("carriage25g_floor_dc600");

    private static final BlockId BLOCK_SS7D_CARPORT_MID = BlockId.hexie("ss7d_carport_mid");
    private static final BlockId BLOCK_SS7D_CARPORT_SIDE = BlockId.hexie("ss7d_carport_side");
    private static final BlockId BLOCK_SS7D_FLOOR = BlockId.hexie("ss7d_floor");
    private static final BlockId BLOCK_SS7D_DOOR = BlockId.hexie("ss7d_door");
    private static final BlockId BLOCK_SS7D_HEAD = Ss7dPack.HEAD_ID;

    private static final BlockId BLOCK_CRH1A_PSG_DOOR = BlockId.hexie("crh1a_psg_door");
    private static final BlockId BLOCK_CRH1A_PSG_DOOR_MEMBER = BlockId.hexie("crh1a_psg_door_member");
    private static final BlockId BLOCK_CRH1A_FLOOR = BlockId.hexie("crh1a_floor");
    private static final BlockId BLOCK_CRH1A_HEAD = Crh1aPack.HEAD_ID;

    private static final BlockId BLOCK_CRH2A_ENDFACE = Crh2aPack.ENDFACE_ID;
    private static final BlockId BLOCK_CRH2A_ANTENNA = BlockId.hexie("crh2a_carport_mid_antenna");
    private static final BlockId BLOCK_CRH2A_HEAD = SignageToolService.BLOCK_CRH2A_HEAD;
    private static final BlockId BLOCK_CRH2A_PSG_DOOR = BlockId.hexie("crh2a_passenger_door");
    private static final BlockId BLOCK_CRH2A_PSG_DOOR_WIDE = BlockId.hexie("crh2a_passenger_door_wide");
    private static final BlockId BLOCK_CRH2A_CAB_DOOR = BlockId.hexie("crh2a_cab_door");

    private static final BlockId BLOCK_ISOLATION_DOOR_25BG = Series25Pack.ISOLATION_DOOR_25BG_ID;
    private static final BlockId BLOCK_WINDOW_25Z_LEVEL = BlockId.hexie("original_color_window_25z_level");
    private static final BlockId BLOCK_PANEL_25Z_MID = BlockId.hexie("panel_25z_original_mid");
    private static final BlockId BLOCK_PANTOGRAPH = BlockId.hexie("pantograph");

    static final BlockId BLOCK_MODEL_WORKBENCH = BlockId.hexie("model_workbench");
    static final BlockId BLOCK_MODEL_WORKBENCH_COLLIDER = BlockId.hexie("model_workbench_collider");
    private static final BlockId BLOCK_FREE_PAINT_ROOF = BlockId.hexie("free_paint_roof");

    // Only parts with a wrench action can be targeted through cladding. Ordinary use (e.g. seating)
    // still requires a direct hit. Bogeys, including attached ones, are resolved separately.
    private static final Set<BlockId> BODY_SWITCHES = Set.of(
            BLOCK_C25G_LADDER, BLOCK_C25G_CARPORT_MID, BLOCK_C25G_CARPORT_SIDE, BLOCK_C25G_FLOOR,
            BLOCK_SS7D_CARPORT_MID, BLOCK_SS7D_FLOOR);
    private static final Set<BlockId> WRENCH_PARTS = Set.of(
            BLOCK_C25G_FOLDING_DOOR, BLOCK_C25G_ENDFACE, BLOCK_SS7D_DOOR, BLOCK_CRH1A_FLOOR,
            BLOCK_CRH2A_ENDFACE, BLOCK_CRH2A_ANTENNA, BLOCK_FREE_PAINT_ROOF);
    private static final Set<BlockId> SEATS = Set.of(
            SeatDismountSolver.BLOCK_SEAT_YZ, SeatDismountSolver.BLOCK_SEAT_YZ_22, SeatDismountSolver.BLOCK_SEAT_RZ,
            SeatDismountSolver.BLOCK_CRH2A_DRIVER_SEAT, SeatDismountSolver.BLOCK_CRH2A_CAB_SEAT);

    private static final List<String> SS7D_CENTER_CARPORT_APPEARANCES = List.of(
            "plain", "equipment_1", "equipment_2", "vent", "cables");
    private static final List<String> CRH2A_ENDFACE_VARIANTS = List.of(
            "original", "tilted", "horizontal_wired", "horizontal_plain");
    private static final List<String> CRH2A_ANTENNA_ALTERNATES = List.of(
            "false", "true", "cable", "flat");

    private static final double FACING_DOT_TOLERANCE = -1e-5;
    private static final double OVERLAP_DIST_SQ = 1e-8;

    private final ConsistManager consists;
    private final TrainSimulationWorld simulationWorld;
    private final CouplerInteractions couplers;
    private final BogeyRegistry bogeyRegistry;
    private final WrenchSessionController wrenchSessions;
    private final CustomAssetLifecyclePolicy assetLifecycle;

    // =========================================================================
    // Public API Types
    // =========================================================================

    /** Optional platform callback testing whether solid world terrain obstructs the segment between two couplers. */
    @FunctionalInterface
    public interface BlockObstructionChecker {
        boolean isObstructed(String dimensionId, Vec worldFrom, Vec worldTo);
    }

    /** Per-player pending two-click coupler selection (expires after {@link #SELECTION_TIMEOUT_TICKS} ticks). */
    public record CouplerSelection(
            UUID trainId,
            UUID carriageId,
            UUID endpointId,
            Cell localCell,
            String dimensionId,
            long selectedTick
    ) {
        public CouplerSelection {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(endpointId, "endpointId");
            Objects.requireNonNull(localCell, "localCell");
            Objects.requireNonNull(dimensionId, "dimensionId");
        }
    }

    /** Complete pure-Java input snapshot supplied by the platform adapter for one moving-carriage interaction. */
    public record InteractRequest(
            UUID playerId,
            String playerDimensionId,
            Vec playerEyeWorld,
            Vec playerLookDirWorld,
            boolean spectator,
            boolean creative,
            boolean mayBuild,
            CarriageInteractionProtocol.InteractMsg msg,
            BlockId mainHandItem,
            BlockId offHandItem,
            int selectedHotbarSlot,
            int heldToolIdentityHash,
            WrenchSessionController.Mode wrenchMode,
            int wrenchSettingValue,
            boolean[] yzSeatOccupied,
            int requestedYzQuadrant,
            List<FreePlaceOccupancyPolicy.SeatSlotState> freePlaceSeatSlots,
            long serverGameTick,
            BlockObstructionChecker obstructionChecker
    ) {
        public InteractRequest {
            wrenchMode = wrenchMode == null ? WrenchSessionController.Mode.HEIGHT : wrenchMode;
            yzSeatOccupied = yzSeatOccupied == null ? null : yzSeatOccupied.clone();
            freePlaceSeatSlots = freePlaceSeatSlots == null ? List.of() : List.copyOf(freePlaceSeatSlots);
        }

        /** Compact constructor for common callers and pure-Java tests. */
        public InteractRequest(
                UUID playerId,
                String playerDimensionId,
                Vec playerEyeWorld,
                boolean spectator,
                boolean creative,
                boolean mayBuild,
                CarriageInteractionProtocol.InteractMsg msg,
                BlockId mainHandItem,
                BlockId offHandItem,
                long serverGameTick) {
            this(playerId, playerDimensionId, playerEyeWorld, null,
                    spectator, creative, mayBuild, msg,
                    mainHandItem, offHandItem, 0, WrenchSessionController.NO_TOOL_IDENTITY,
                    WrenchSessionController.Mode.HEIGHT, BogeyTuning.DEFAULT_HEIGHT,
                    null, -1, List.of(), serverGameTick, null);
        }

        @Override
        public boolean[] yzSeatOccupied() {
            return yzSeatOccupied == null ? null : yzSeatOccupied.clone();
        }
    }

    /** Sealed outcome hierarchy returned by {@link #interact(InteractRequest)} without leaking MC types. */
    public sealed interface InteractOutcome permits
            InteractOutcome.NoOp,
            InteractOutcome.Handled,
            InteractOutcome.MountSeat,
            InteractOutcome.DismountSeat,
            InteractOutcome.BlockStateUpdated,
            InteractOutcome.CouplerAction,
            InteractOutcome.OpenEditor,
            InteractOutcome.SwitchWrenchMode,
            InteractOutcome.BeginWrenchUse,
            InteractOutcome.BogeyWrenchResult,
            InteractOutcome.StickerRemoved {

        boolean handled();

        /** A platform handler already applied the interaction. */
        enum Handled implements InteractOutcome {
            INSTANCE;
            @Override public boolean handled() { return true; }
        }

        /** No state change occurred (either non-interactive pass-through or security/rule rejection). */
        record NoOp(boolean rejected, String reason) implements InteractOutcome {
            public static final NoOp PASS = new NoOp(false, "pass");

            public NoOp {
                reason = reason == null ? "" : reason;
            }

            public static NoOp rejected(String reason) {
                return new NoOp(true, reason);
            }

            @Override
            public boolean handled() {
                return false;
            }
        }

        /** Platform adapter should mount the player into the carriage seat at {@code localSeatPos}. */
        record MountSeat(
                UUID carriageId,
                Cell localCell,
                Vec localSeatPos,
                int seatSlot,
                double eyeHeight,
                boolean detachStandingFirst,
                boolean evictNonPlayer
        ) implements InteractOutcome {
            public MountSeat {
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(localCell, "localCell");
                Objects.requireNonNull(localSeatPos, "localSeatPos");
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Platform adapter should dismount the player cleanly from their own FreePlace seat slot. */
        record DismountSeat(UUID carriageId, Cell localCell, int seatSlot) implements InteractOutcome {
            public DismountSeat {
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(localCell, "localCell");
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** One or more cells in {@link CarriageBlockSpace} were mutated atomically. */
        record BlockStateUpdated(
                UUID carriageId,
                List<Cell> changedCells,
                String soundEventId,
                float soundVolume,
                float soundPitch,
                boolean invalidateColliders,
                TextSpec actionBarMessage,
                boolean consumeBrushDurability,
                boolean brushHandOffhand
        ) implements InteractOutcome {
            public BlockStateUpdated {
                Objects.requireNonNull(carriageId, "carriageId");
                changedCells = changedCells == null ? List.of() : List.copyOf(changedCells);
            }

            public BlockStateUpdated(UUID carriageId, List<Cell> changedCells,
                                     String soundEventId, boolean invalidateColliders) {
                this(carriageId, changedCells, soundEventId, 1.0f, 1.0f, invalidateColliders, null, false, false);
            }

            public BlockStateUpdated(UUID carriageId, List<Cell> changedCells,
                                     String soundEventId, float soundVolume, float soundPitch,
                                     boolean invalidateColliders, TextSpec actionBarMessage) {
                this(carriageId, changedCells, soundEventId, soundVolume, soundPitch,
                        invalidateColliders, actionBarMessage, false, false);
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Result of a coupler interaction (select, deselect, couple, uncouple, cancel, adapter mount/unmount, reject). */
        record CouplerAction(
                UUID carriageId,
                UUID endpointId,
                Kind kind,
                TextSpec actionBarMessage,
                boolean consumeHeldAdapter,
                String refundAdapterItemId,
                List<Cell> changedCells
        ) implements InteractOutcome {
            public enum Kind {
                SELECTED,
                DESELECTED,
                COUPLED,
                UNCOUPLED,
                CANCELLED_APPROACH,
                MOUNTED_ADAPTER,
                UNMOUNTED_ADAPTER,
                REJECTED
            }

            public CouplerAction {
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(endpointId, "endpointId");
                Objects.requireNonNull(kind, "kind");
                refundAdapterItemId = refundAdapterItemId == null ? "" : refundAdapterItemId;
                changedCells = changedCells == null ? List.of() : List.copyOf(changedCells);
            }

            public static CouplerAction rejected(UUID carriageId, UUID endpointId, TextSpec message) {
                return new CouplerAction(carriageId, endpointId, Kind.REJECTED, message, false, "", List.of());
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Platform adapter should open a {@code contentOnly=true} moving-carriage signage editor. */
        record OpenEditor(
                SignageEditorKind editorKind,
                UUID carriageId,
                Cell rootCell,
                Cell clickedCell,
                int slot,
                boolean contentOnly
        ) implements InteractOutcome {
            public OpenEditor {
                Objects.requireNonNull(editorKind, "editorKind");
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(rootCell, "rootCell");
                Objects.requireNonNull(clickedCell, "clickedCell");
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Platform adapter should cycle the Harmony Wrench mode in {@code offhand ? OFF_HAND : MAIN_HAND}. */
        record SwitchWrenchMode(boolean offhand) implements InteractOutcome {
            @Override
            public boolean handled() {
                return true;
            }
        }

        /** The server bound the press to a running carriage cell or a specific bogey mount. */
        record BeginWrenchUse(
                WrenchSessionController.PendingTarget pendingTarget,
                WrenchProtocol.OpenSliderMsg openSliderMsg
        ) implements InteractOutcome {
            public BeginWrenchUse {
                Objects.requireNonNull(pendingTarget, "pendingTarget");
                Objects.requireNonNull(openSliderMsg, "openSliderMsg");
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Immediate or post-slider bogey wrench mutation result on a running carriage. */
        record BogeyWrenchResult(
                boolean success,
                UUID carriageId,
                Cell ownerCell,
                Cell mountCell,
                WrenchSessionController.Mode mode,
                int value,
                TextSpec actionBarMessage,
                List<Cell> changedCells
        ) implements InteractOutcome {
            public BogeyWrenchResult {
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(mode, "mode");
                changedCells = changedCells == null ? List.of() : List.copyOf(changedCells);
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Carriage-attached sticker/decal was explicitly removed and its asset lease released. */
        record StickerRemoved(
                UUID carriageId,
                UUID attachmentId,
                Set<String> releasedHashes,
                String soundEventId
        ) implements InteractOutcome {
            public StickerRemoved {
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(attachmentId, "attachmentId");
                releasedHashes = releasedHashes == null ? Set.of() : Set.copyOf(releasedHashes);
            }

            @Override
            public boolean handled() {
                return true;
            }
        }
    }

    // =========================================================================
    // Constructors & Accessors
    // =========================================================================

    public CarriageInteractionEngine(ConsistManager consists) {
        this(consists, null, null, CouplerCatalog.instance(), null, new WrenchSessionController(), null);
    }

    public CarriageInteractionEngine(
            ConsistManager consists,
            TrainSimulationWorld simulationWorld,
            CouplerRegistry couplerRegistry,
            BogeyRegistry bogeyRegistry,
            WrenchSessionController wrenchSessions,
            CustomAssetLifecyclePolicy assetLifecycle) {
        this(consists, simulationWorld, couplerRegistry, CouplerCatalog.instance(),
                bogeyRegistry, wrenchSessions, assetLifecycle);
    }

    public CarriageInteractionEngine(
            ConsistManager consists,
            TrainSimulationWorld simulationWorld,
            CouplerRegistry couplerRegistry,
            CouplerCatalog couplerCatalog,
            BogeyRegistry bogeyRegistry,
            WrenchSessionController wrenchSessions,
            CustomAssetLifecyclePolicy assetLifecycle) {
        this.consists = Objects.requireNonNull(consists, "consists");
        this.simulationWorld = simulationWorld;
        this.couplers = new CouplerInteractions(consists, simulationWorld, couplerRegistry, couplerCatalog);
        this.bogeyRegistry = bogeyRegistry;
        this.wrenchSessions = wrenchSessions != null ? wrenchSessions : new WrenchSessionController();
        this.assetLifecycle = assetLifecycle;
    }

    public WrenchSessionController wrenchSessions() {
        return wrenchSessions;
    }

    public static boolean isWrenchPart(BlockStateData state) {
        if (!state.blockId().isHexie()) return false;
        return BODY_SWITCHES.contains(state.blockId()) || WRENCH_PARTS.contains(state.blockId())
                || state.properties().containsKey("alternate")
                || PanelConversionCatalog.displayLayout(state).hasNumber();
    }

    public Optional<CouplerSelection> activeCouplerSelection(UUID playerId) {
        return couplers.selection(playerId);
    }

    /** Clears all per-player transient state (coupler selections + Harmony Wrench sessions) on disconnect. */
    public void clearPlayerState(UUID playerId) {
        if (playerId == null) return;
        couplers.clear(playerId);
        wrenchSessions.onPlayerDisconnect(playerId);
    }

    /** Clears all transient interaction state on server stop / world unload. */
    public void clearAll() {
        couplers.clearAll();
        wrenchSessions.onServerStopping();
    }

    // =========================================================================
    // Primary Moving-Carriage Interaction Dispatch
    // =========================================================================

    public InteractOutcome interact(InteractRequest req) {
        return interact(req, null);
    }

    public InteractOutcome interact(InteractRequest req,
            BiPredicate<CarriageBlockSpace, BlockStateData> platformHandler) {
        if (req == null || req.msg() == null || req.playerId() == null
                || req.playerDimensionId() == null || req.playerDimensionId().isBlank()) {
            return InteractOutcome.NoOp.rejected("invalid_request");
        }
        if (req.spectator()) {
            return InteractOutcome.NoOp.rejected("spectator");
        }

        CarriageInteractionProtocol.InteractMsg msg = req.msg();
        ConsistTopology topology = consists.consist(msg.trainId()).orElse(null);
        if (topology == null || !topology.containsCarriage(msg.carriageId())) {
            return InteractOutcome.NoOp.rejected("unknown_carriage");
        }
        if (!topology.isInDimension(req.playerDimensionId())) {
            return InteractOutcome.NoOp.rejected("dimension_mismatch");
        }

        CarriageBlockSpace space = consists.blockSpace(msg.carriageId()).orElse(null);
        CarriageDefinition def = topology.definition(msg.carriageId());
        if (space == null || def == null) {
            return InteractOutcome.NoOp.rejected("missing_carriage_state");
        }

        Cell localCell = msg.localCell();
        BlockStateData state = space.getBlock(localCell);
        if (state == null || state.isAir()) {
            return InteractOutcome.NoOp.rejected("empty_cell");
        }

        return new Click(req, topology, def, space, state).dispatch(platformHandler);
    }

    /** Validated hit. The displayed local cell stays fixed for every stage of this click. */
    private final class Click {
        private final InteractRequest req;
        private final CarriageInteractionProtocol.InteractMsg msg;
        private final ConsistTopology topology;
        private final CarriageDefinition def;
        private final CarriageBlockSpace space;
        private final Cell cell;
        private final BlockStateData state;
        private final BlockId id;
        private final BlockId activeItem;
        private final Optional<Boolean> wrenchHand;

        Click(InteractRequest req, ConsistTopology topology, CarriageDefinition def,
              CarriageBlockSpace space, BlockStateData state) {
            this.req = req;
            this.msg = req.msg();
            this.topology = topology;
            this.def = def;
            this.space = space;
            this.cell = msg.localCell();
            this.state = state;
            this.id = state.blockId();
            this.activeItem = activeHandItem(req);
            this.wrenchHand = toolHand(req, CarriageInteractionEngine::isHarmonyWrench);
        }

        InteractOutcome dispatch(BiPredicate<CarriageBlockSpace, BlockStateData> platformHandler) {
            if (toolHand(req, CarriageInteractionEngine::isWhiteBrush).isPresent()) return eraseSticker();
            // An attached plate can live on any floor, including one with its own native use action.
            if (wrenchHand.isEmpty() && msg.subPart() == PickSubPart.COUPLER_HEAD
                    && CouplingRules.isPlate(CouplerInteractions.findEndpoint(def, cell))) return coupler();
            if (couplers.isExternal(state, def, cell)) return coupler();
            if (platformHandler != null && platformHandler.test(space, state)) return InteractOutcome.Handled.INSTANCE;

            // Bogey supports take priority over the block underneath.
            if (wrenchHand.isPresent()) {
                var support = BogeySupportResolver.resolve(space, cell, bogeyRegistry);
                if (support.isPresent()) {
                    return handleBogeyWrench(req, topology, space, def, support.get(), wrenchHand.get());
                }
            }
            // Foreign blocks with a native handler may share property names with our doors and displays.
            return usePart(platformHandler == null || id.isHexie());
        }

        private InteractOutcome eraseSticker() {
            if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
            var decal = findDecalAtClick(space, cell, msg.hitFace());
            if (decal.isEmpty()) return InteractOutcome.NoOp.rejected("white_brush_locked_on_carriage");
            return removeCarriageSticker(msg.trainId(), msg.carriageId(), decal.get().attachmentId(),
                    req.playerId(), req.playerDimensionId(), req.spectator(), req.mayBuild());
        }

        private InteractOutcome coupler() {
            return couplers.interact(req, topology, space, def, cell, state);
        }

        private InteractOutcome usePart(boolean useProperties) {
            if (BLOCK_C25G_FOLDING_DOOR.equals(id) || BLOCK_SS7D_DOOR.equals(id)) {
                return handleHingedDoor(req, space, cell, state, wrenchHand);
            }
            if (BLOCK_C25G_ENDFACE.equals(id)) return endFace25g();
            if (BODY_SWITCHES.contains(id) || BLOCK_SS7D_CARPORT_SIDE.equals(id)) {
                return handleBodySwitch(req, space, cell, state, wrenchHand);
            }
            if (BLOCK_SS7D_HEAD.equals(id)) {
                if (msg.subPart().isCouplerTarget()) return coupler();
                return msg.subPart() == PickSubPart.SIGNAGE_SURFACE
                        ? headNumber(SignageEditorKind.SS7D_NUMBER) : InteractOutcome.NoOp.PASS;
            }
            if (BLOCK_CRH1A_PSG_DOOR_MEMBER.equals(id)) return handleCrh1aDoorMember(req, space, cell, state);
            if (BLOCK_CRH1A_PSG_DOOR.equals(id)) return handleSimpleDoubleDoor(req, space, cell);
            if (BLOCK_CRH1A_FLOOR.equals(id)) return handleCrh1aFloorSkirt(req, space, cell, state);
            if (BLOCK_CRH1A_HEAD.equals(id)) return crh1aHead();

            if (BLOCK_CRH2A_ENDFACE.equals(id)) return wrenchHand.isPresent() ? changeEndFaceVariant() : coupler();
            if (useProperties && wrenchHand.isPresent()
                    && (BLOCK_CRH2A_ANTENNA.equals(id) || state.properties().containsKey("alternate"))) {
                return handleVariantPartBlock(req, space, cell, state, wrenchHand.get());
            }
            if (BLOCK_CRH2A_HEAD.equals(id)) return headNumber(SignageEditorKind.CRH2A_HEAD_NUMBER);
            if (BLOCK_CRH2A_PSG_DOOR.equals(id) || BLOCK_CRH2A_PSG_DOOR_WIDE.equals(id) || BLOCK_CRH2A_CAB_DOOR.equals(id)) {
                return handleSimpleDoubleDoor(req, space, cell);
            }
            if (BLOCK_MODEL_WORKBENCH.equals(id) || BLOCK_MODEL_WORKBENCH_COLLIDER.equals(id)) return workbench();
            if (BLOCK_FREE_PAINT_ROOF.equals(id)) return handleFreePaintRoof(req, space, cell, state, wrenchHand);
            if (couplers.isCoupler(state)) return coupler();
            return useBody(useProperties);
        }

        private InteractOutcome useBody(boolean useProperties) {
            // Seats can be used without build permission. A priority tool can fall through to signage.
            if (SEATS.contains(id)) return handleSeat(req, cell, state, activeItem);
            if (SeatDismountSolver.BLOCK_FREE_PLACE.equals(id) || SeatDismountSolver.BLOCK_FREE_PLACE_SOFT_SEAT.equals(id)
                    || state.payloadAs(FreePlaceCellData.class).isPresent()) {
                InteractOutcome seat = handleFreePlaceSeat(req, msg.carriageId(), cell, state);
                if (seat != null) return seat;
            }
            if (useProperties || state.payloadAs(SignageCellData.VehicleMarkingPanel.class).isPresent()) {
                InteractOutcome signage = signage();
                if (signage != null) return signage;
            }
            if (useProperties) {
                InteractOutcome action = handleStandardCarbodySwitches(req, space, cell, state, activeItem);
                if (action != InteractOutcome.NoOp.PASS) return action;
            }
            return heightHandle();
        }

        private InteractOutcome heightHandle() {
            if (wrenchHand.isEmpty() || msg.subPart() != PickSubPart.DEFAULT
                    || !msg.sneaking() && req.wrenchMode() != WrenchSessionController.Mode.HEIGHT) {
                return InteractOutcome.NoOp.PASS;
            }
            if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
            // Check reach at the plain body cell even if the nearest bogey is at the other end.
            if (!isFiniteVec(req.playerEyeWorld())
                    || distanceToCell(space.worldPose(), cell, req.playerEyeWorld()) > MAX_INTERACT_REACH_M) {
                return InteractOutcome.NoOp.rejected("out_of_reach");
            }
            if (msg.sneaking()) return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            return beginCarriageWrench(req, topology, cell, wrenchHand.get(),
                    new WrenchSessionController.Slider(WrenchSessionController.Mode.HEIGHT, def.floorHeight()));
        }

        private InteractOutcome workbench() {
            boolean coupling = msg.subPart().isCouplerTarget();
            if (!coupling && (msg.offhand() || msg.sneaking())) return InteractOutcome.NoOp.PASS;
            var links = new WorkbenchDoorLinks(space);
            Cell anchor = links.ownerOf(cell, state);
            if (anchor == null) return InteractOutcome.NoOp.PASS;
            BlockStateData root = space.getBlock(anchor);
            if (!BLOCK_MODEL_WORKBENCH.equals(root.blockId())) return InteractOutcome.NoOp.PASS;
            var model = root.payloadAs(ModelWorkbenchCellData.class).orElse(null);
            if (model == null) return InteractOutcome.NoOp.PASS;
            if (coupling) {
                return model.hasCouplerRoots() ? couplers.interact(req, topology, space, def, anchor, root)
                        : InteractOutcome.NoOp.PASS;
            }
            if (!model.hasDoorRoots() || (model.hasManualDoorInteractBoxes() && msg.subPart() != PickSubPart.DOOR_LEAF)) {
                return InteractOutcome.NoOp.PASS;
            }
            return new InteractOutcome.BlockStateUpdated(msg.carriageId(), links.toggle(anchor, root, model), null, true);
        }

        private InteractOutcome endFace25g() {
            if (!msg.sneaking() && toolHand(req, CarriageInteractionEngine::isColoredBrush).isPresent()) {
                if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
                return editor(SignageEditorKind.END_FACE_25G, cell, 0);
            }
            if (wrenchHand.isPresent()) return changeEndFaceVariant();
            if (msg.subPart().isCouplerTarget()) return coupler();
            if (msg.subPart() != PickSubPart.ENDFACE_DOOR || msg.offhand() || msg.sneaking()
                    || couplers.resolveAdapter(activeItem).isPresent()) return InteractOutcome.NoOp.PASS;
            if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
            return updateCell(req, space, cell, toggle(state, "open"));
        }

        private InteractOutcome changeEndFaceVariant() {
            boolean crh2a = BLOCK_CRH2A_ENDFACE.equals(id);
            if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
            if (msg.sneaking()) return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            if (crh2a && CouplerInteractions.findEndpoint(def, cell) == null) return InteractOutcome.NoOp.PASS;
            String next = crh2a
                    ? cycleValue(CRH2A_ENDFACE_VARIANTS, state.propertyOrDefault("variant", "original"))
                    : "ac".equals(state.propertyOrDefault("variant", "ac")) ? "no_ac" : "ac";
            space.setBlock(cell, state.withProperty("variant", next));
            updateEndpointVariantVisual(topology.trainId(), msg.carriageId(), def, cell, next);
            String prefix = "block.hexie." + id.path() + ".variant.";
            TextSpec message = TextSpec.translatable(prefix + "changed", TextSpec.translatable(prefix + next));
            return new InteractOutcome.BlockStateUpdated(
                    msg.carriageId(), List.of(cell), null, 1.0f, 1.0f, true, message);
        }

        private InteractOutcome crh1aHead() {
            if (msg.subPart().isCouplerTarget()) return coupler();
            if (msg.subPart() != PickSubPart.COUPLER_COVER) return InteractOutcome.NoOp.PASS;
            if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
            boolean open = state.booleanProperty("open", false);
            // Release the coupling before starting the nose cover animation.
            if (open) couplers.releaseOnClose(topology.trainId(), def, cell);
            var head = state.payloadAs(HeadCellData.Crh1Head.class).orElse(HeadCellData.Crh1Head.DEFAULT);
            return updateCell(req, space, cell, toggle(state, "open").withPayload(head.beginAnimation(open, req.serverGameTick())));
        }

        private InteractOutcome.OpenEditor editor(SignageEditorKind kind, Cell root, int slot) {
            return new InteractOutcome.OpenEditor(kind, msg.carriageId(), root, cell, slot, true);
        }

        private boolean canEdit(SignageEditorKind kind, boolean hasLabel) {
            return SignageToolService.canOpenEditor(kind, SignageTool.fromItemId(activeItem),
                    SignageTool.fromItemId(otherHandItem(req)), msg.sneaking(), true,
                    req.mayBuild(), req.spectator(), hasLabel);
        }

        private InteractOutcome headNumber(SignageEditorKind kind) {
            return canEdit(kind, false) ? editor(kind, cell, 0) : InteractOutcome.NoOp.PASS;
        }

        /** A mounted display consumes the hit even when its tool cannot open an editor. */
        private InteractOutcome signage() {
            Cell root = resolveOwnerRoot(space, cell, state);
            BlockStateData panel = space.getBlock(root);
            if (panel.isAir()) {
                root = cell;
                panel = state;
            }
            PanelDisplayLayout display = PanelConversionCatalog.displayLayout(panel);
            if (wrenchHand.isPresent() && display.hasNumber()) {
                if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
                return editor(SignageEditorKind.ELECTRONIC_CARRIAGE_NUMBER, root, 0);
            }
            var legacy = SignageToolService.legacyEditorForBlock(panel.blockId()).orElse(null);
            if (legacy != null) return canEdit(legacy, false) ? editor(legacy, root, 0) : null;

            var marking = panel.payloadAs(SignageCellData.VehicleMarkingPanel.class).orElse(null);
            if (marking != null) {
                InteractOutcome action = markings(root, panel, display, marking);
                if (action != null) return action;
            }
            return display == PanelDisplayLayout.NONE ? null : InteractOutcome.NoOp.PASS;
        }

        private InteractOutcome markings(Cell root, BlockStateData panel, PanelDisplayLayout display,
                                         SignageCellData.VehicleMarkingPanel marking) {
            boolean text = PanelConversionCatalog.ITEM_PANEL_TEXT.equals(activeItem)
                    || (msg.sneaking() && isBothHandsEmpty(req));
            if (!text && !canEdit(SignageEditorKind.VEHICLE_MARKINGS, false)) return null;

            BlockId panelId = panel.blockId();
            var layout = PartCellLayoutCatalog.load(panelId.path());
            Face facing = horizontalFacingOrDefault(panel, Face.NORTH);
            var bounds = layout.northBounds();
            int clicked = PanelAttachmentPicker.markingSlot(facing, bounds,
                    PanelAttachmentPicker.markingSlots(bounds), root, msg.localHitPoint());
            if (!text) return editor(SignageEditorKind.VEHICLE_MARKINGS, root, clicked);

            // A running carriage only permits editing a label that is already present.
            var descriptor = PanelAttachmentPicker.PanelDescriptor.vehiclePanel(
                    root, panelId, facing, display != PanelDisplayLayout.NONE, display,
                    PanelDisplayColumnKind.fromName(panel.properties().get(PanelConversionCatalog.PROP_DISPLAY_COLUMN)),
                    true, layout.bounds(facing, CarriagePartGeometry.isRightHinge(panel)), bounds,
                    PanelMarkingProfile.inferFromModelName(panelId.path()), SignageToolService.fromCellData(marking));
            int slot = existingLabel(descriptor, clicked);
            return canEdit(SignageEditorKind.PANEL_TEXT, slot >= 0)
                    ? editor(SignageEditorKind.PANEL_TEXT, root, slot) : null;
        }

        private int existingLabel(PanelAttachmentPicker.PanelDescriptor panel, int clicked) {
            var hit = PanelAttachmentPicker.resolve(panel, msg.hitFace(), msg.localHitPoint());
            var markings = panel.markings();
            if (hit.kind() == PanelAttachmentHitKind.PANEL_TEXT) {
                return markings.panelText(hit.slot()).isEmpty() ? -1 : hit.slot();
            }
            if (!markings.panelText(clicked).isEmpty()) return clicked;
            for (int i = 0; i < panel.markingSlots(); i++) {
                if (!markings.panelText(i).isEmpty()) return i;
            }
            return -1;
        }
    }

    // =========================================================================
    // Post-Slider Authoritative Harmony Wrench Callbacks & Sticker Removal
    // =========================================================================

    /**
     * Authoritatively applies a confirmed/released floor height ({@code 10..30}) to an entire running
     * carriage across both {@link TrainSimulationWorld} (when attached) and {@link ConsistManager}
     * plus all typed bogey/CRH2A-head cell payloads.
     */
    public InteractOutcome.BogeyWrenchResult applyCarriageFloorHeight(UUID trainId, UUID carriageId, int floorHeight) {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(carriageId, "carriageId");
        if (!BogeyTuning.validHeight(floorHeight)) {
            throw new IllegalArgumentException("Floor height must be between 10 and 30: " + floorHeight);
        }
        ConsistTopology topo = consists.consist(trainId).orElse(null);
        CarriageBlockSpace space = consists.blockSpace(carriageId).orElse(null);
        if (topo == null || !topo.containsCarriage(carriageId) || space == null) {
            return new InteractOutcome.BogeyWrenchResult(false, carriageId, null, null,
                    WrenchSessionController.Mode.HEIGHT, floorHeight, null, List.of());
        }
        List<BogeySupportResolver.ResolvedSupport> supports =
                BogeySupportResolver.enumerateSupports(space, bogeyRegistry);
        if (simulationWorld != null && simulationWorld.runtimeState(trainId).isPresent()) {
            if (!simulationWorld.setCarriageFloorHeight(trainId, carriageId, floorHeight)) {
                return new InteractOutcome.BogeyWrenchResult(false, carriageId, null, null,
                        WrenchSessionController.Mode.HEIGHT, floorHeight, TextSpec.literal("无法调整地板高度"), List.of());
            }
        } else {
            consists.setCarriageFloorHeight(trainId, carriageId, floorHeight);
        }
        List<Cell> changed = new ArrayList<>(supports.size());
        for (BogeySupportResolver.ResolvedSupport s : supports) {
            changed.add(s.ownerCell());
        }
        Cell primaryOwner = supports.isEmpty() ? null : supports.get(0).ownerCell();
        Cell primaryMount = supports.isEmpty() ? null : supports.get(0).mountCell();
        return new InteractOutcome.BogeyWrenchResult(
                true, carriageId, primaryOwner, primaryMount,
                WrenchSessionController.Mode.HEIGHT, floorHeight,
                WrenchSessionController.appliedMessage(WrenchSessionController.Mode.HEIGHT, floorHeight),
                changed);
    }

    /**
     * Authoritatively applies a confirmed/released longitudinal offset ({@code -8..+8}) to one bogey
     * mount on a running carriage, rolling back cleanly with {@link WrenchSessionController#LONGITUDINAL_FAILED_MESSAGE}
     * if shifting would break an active coupling.
     */
    public InteractOutcome.BogeyWrenchResult applyCarriageBogeyLongitudinal(
            UUID trainId, UUID carriageId, Cell mountCell, int newLongitudinal) {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(mountCell, "mountCell");
        if (!BogeyTuning.validLongitudinal(newLongitudinal)) {
            throw new IllegalArgumentException("Bogey offset must be -8..8: " + newLongitudinal);
        }
        ConsistTopology topo = consists.consist(trainId).orElse(null);
        CarriageBlockSpace space = consists.blockSpace(carriageId).orElse(null);
        CarriageDefinition def = topo == null ? null : topo.definition(carriageId);
        if (topo == null || space == null || def == null) {
            return new InteractOutcome.BogeyWrenchResult(false, carriageId, null, mountCell,
                    WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                    WrenchSessionController.LONGITUDINAL_FAILED_MESSAGE, List.of());
        }
        Optional<BogeySupportResolver.ResolvedSupport> supportOpt =
                BogeySupportResolver.resolve(space, mountCell, bogeyRegistry);
        Optional<BogeySupportResolver.OwnedBogeyMount> ownedOpt =
                BogeySupportResolver.resolveCarriageMount(def, space, mountCell, bogeyRegistry);
        if (supportOpt.isEmpty() || ownedOpt.isEmpty()) {
            return new InteractOutcome.BogeyWrenchResult(false, carriageId, null, mountCell,
                    WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                    WrenchSessionController.LONGITUDINAL_FAILED_MESSAGE, List.of());
        }
        BogeySupportResolver.ResolvedSupport support = supportOpt.get();
        BogeySupportResolver.OwnedBogeyMount owned = ownedOpt.get();
        int oldLong = support.bogeyData().longitudinal();
        if (oldLong == newLongitudinal) {
            return new InteractOutcome.BogeyWrenchResult(true, carriageId, support.ownerCell(), support.mountCell(),
                    WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                    WrenchSessionController.appliedMessage(WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal),
                    List.of());
        }

        Point3 delta = BogeySupportResolver.longitudinalDelta(support.xAxis(), oldLong, newLongitudinal);
        try {
            if (simulationWorld != null && simulationWorld.runtimeState(trainId).isPresent()) {
                boolean shifted = simulationWorld.shiftCarriageBogeyMount(
                        trainId, carriageId, owned.bogeyIndex(), delta);
                if (!shifted) {
                    return new InteractOutcome.BogeyWrenchResult(false, carriageId, support.ownerCell(),
                            support.mountCell(), WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                            WrenchSessionController.LONGITUDINAL_FAILED_MESSAGE, List.of());
                }
            } else {
                consists.updateCarriageDefinition(carriageId,
                        def.withShiftedBogeyMount(owned.bogeyIndex(), delta));
            }
        } catch (RuntimeException ex) {
            return new InteractOutcome.BogeyWrenchResult(false, carriageId, support.ownerCell(),
                    support.mountCell(), WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                    WrenchSessionController.LONGITUDINAL_FAILED_MESSAGE, List.of());
        }

        BogeySupportResolver.writeLongitudinal(space, support, newLongitudinal);
        return new InteractOutcome.BogeyWrenchResult(
                true, carriageId, support.ownerCell(), support.mountCell(),
                WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                WrenchSessionController.appliedMessage(WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal),
                List.of(support.ownerCell()));
    }

    /**
     * Explicitly removes a carriage-attached sticker/decal attachment and releases its asset lease via
     * {@link CustomAssetLifecyclePolicy#releaseOwner(CustomAssetLifecyclePolicy.OwnerKey)} (never called on chunk unload).
     */
    public InteractOutcome removeCarriageSticker(
            UUID trainId,
            UUID carriageId,
            UUID attachmentId,
            UUID playerId,
            String playerDimensionId,
            boolean spectator,
            boolean mayBuild) {
        return removeCarriageStickerInternal(
                trainId, carriageId, attachmentId, playerId, playerDimensionId,
                null, false, spectator, mayBuild);
    }

    /**
     * Reach-validated entry point for removing a carriage-attached sticker/decal attachment and releasing its
     * asset lease via {@link CustomAssetLifecyclePolicy#releaseOwner(CustomAssetLifecyclePolicy.OwnerKey)}.
     */
    public InteractOutcome removeCarriageSticker(
            UUID trainId,
            UUID carriageId,
            UUID attachmentId,
            UUID playerId,
            String playerDimensionId,
            Vec playerEyeWorld,
            boolean spectator,
            boolean mayBuild) {
        return removeCarriageStickerInternal(
                trainId, carriageId, attachmentId, playerId, playerDimensionId,
                playerEyeWorld, true, spectator, mayBuild);
    }

    private InteractOutcome removeCarriageStickerInternal(
            UUID trainId,
            UUID carriageId,
            UUID attachmentId,
            UUID playerId,
            String playerDimensionId,
            Vec playerEyeWorld,
            boolean validateReach,
            boolean spectator,
            boolean mayBuild) {
        if (trainId == null || carriageId == null || attachmentId == null || playerId == null
                || playerDimensionId == null || playerDimensionId.isBlank()
                || (validateReach && !isFiniteVec(playerEyeWorld))) {
            return InteractOutcome.NoOp.rejected("invalid_request");
        }
        if (spectator || !mayBuild) {
            return InteractOutcome.NoOp.rejected(spectator ? "spectator" : "no_build_permission");
        }
        ConsistTopology topology = consists.consist(trainId).orElse(null);
        if (topology == null || !topology.containsCarriage(carriageId)) {
            return InteractOutcome.NoOp.rejected("unknown_carriage");
        }
        if (!topology.isInDimension(playerDimensionId)) {
            return InteractOutcome.NoOp.rejected("dimension_mismatch");
        }
        CarriageBlockSpace space = consists.blockSpace(carriageId).orElse(null);
        if (space == null) {
            return InteractOutcome.NoOp.rejected("missing_carriage_state");
        }
        Optional<AttachmentData> attOpt = space.attachment(attachmentId);
        if (attOpt.isEmpty()) {
            return InteractOutcome.NoOp.rejected("unknown_attachment");
        }
        AttachmentData att = attOpt.get();
        if (!AttachmentData.KIND_STICKER.equals(att.kind())
                && !(att.payload() instanceof StickerAttachmentPayload)) {
            return InteractOutcome.NoOp.rejected("not_a_sticker_attachment");
        }
        if (validateReach) {
            double reach = stickerReachDistance(space, att, playerEyeWorld);
            if (!Double.isFinite(reach) || reach > MAX_INTERACT_REACH_M) {
                return InteractOutcome.NoOp.rejected("out_of_reach");
            }
        }
        if (!space.removeAttachment(attachmentId)) {
            return InteractOutcome.NoOp.rejected("remove_failed");
        }
        Set<String> released = Set.of();
        if (assetLifecycle != null && !assetLifecycle.isClosed()) {
            released = assetLifecycle.releaseOwner(
                    new CustomAssetLifecyclePolicy.CarriageSticker(carriageId, attachmentId));
        }
        return new InteractOutcome.StickerRemoved(carriageId, attachmentId, released, null);
    }

    // =========================================================================
    // Harmony Wrench Bogey Handler
    // =========================================================================

    private InteractOutcome handleBogeyWrench(
            InteractRequest req,
            ConsistTopology topology,
            CarriageBlockSpace space,
            CarriageDefinition def,
            BogeySupportResolver.ResolvedSupport support,
            boolean wrenchOffhand) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (req.msg().sneaking()) {
            return new InteractOutcome.SwitchWrenchMode(wrenchOffhand);
        }
        UUID trainId = topology.trainId();
        UUID carriageId = req.msg().carriageId();

        if (req.wrenchMode() == WrenchSessionController.Mode.REVERSE) {
            Optional<BogeySupportResolver.OwnedBogeyMount> ownedOpt =
                    BogeySupportResolver.resolveCarriageMount(def, space, support.mountCell(), bogeyRegistry);
            if (ownedOpt.isEmpty()) {
                return InteractOutcome.NoOp.rejected("unknown_bogey_mount");
            }
            boolean nextReversed = !support.bogeyData().reversed();
            BogeySupportResolver.writeReversed(space, support, nextReversed);
            if (simulationWorld != null && simulationWorld.runtimeState(trainId).isPresent()) {
                simulationWorld.setCarriageBogeyReversed(trainId, carriageId, ownedOpt.get().bogeyIndex(), nextReversed);
            } else {
                consists.updateCarriageDefinition(carriageId,
                        def.withBogeyReversed(ownedOpt.get().bogeyIndex(), nextReversed));
            }
            return new InteractOutcome.BogeyWrenchResult(
                    true, carriageId, support.ownerCell(), support.mountCell(),
                    WrenchSessionController.Mode.REVERSE, nextReversed ? 1 : 0,
                    WrenchSessionController.appliedMessage(WrenchSessionController.Mode.REVERSE, 0),
                    List.of(support.ownerCell()));
        }

        WrenchSessionController.Mode sliderMode =
                req.wrenchMode() == WrenchSessionController.Mode.LONGITUDINAL
                        ? WrenchSessionController.Mode.LONGITUDINAL
                        : WrenchSessionController.Mode.HEIGHT;
        int initialValue = sliderMode == WrenchSessionController.Mode.HEIGHT
                ? def.floorHeight()
                : support.bogeyData().longitudinal();
        return beginCarriageWrench(req, topology, support.mountCell(), wrenchOffhand,
                new WrenchSessionController.Slider(sliderMode, initialValue));
    }

    private InteractOutcome beginCarriageWrench(InteractRequest req, ConsistTopology topology, Cell targetCell,
                                                boolean wrenchOffhand, WrenchSessionController.Slider slider) {
        int slot = wrenchOffhand ? WrenchSessionController.SLOT_OFFHAND : req.selectedHotbarSlot();
        WrenchSessionController.PendingTarget target = new WrenchSessionController.PendingTarget(
                wrenchOffhand,
                slot,
                req.heldToolIdentityHash(),
                topology.dimensionId(),
                req.msg().carriageId(),
                targetCell,
                slider,
                false);
        wrenchSessions.beginPending(req.playerId(), target);
        return new InteractOutcome.BeginWrenchUse(target, WrenchSessionController.createOpenSliderPacket(target));
    }

    // =========================================================================
    // 25G and SS7D
    // =========================================================================

    private InteractOutcome handleHingedDoor(
            InteractRequest req, CarriageBlockSpace space, Cell localCell,
            BlockStateData state, Optional<Boolean> wrenchHand) {
        if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
        List<Cell> pair = CarbodyPartSwitches.matchingDoorCells(space, localCell, true);
        if (pair.isEmpty()) return InteractOutcome.NoOp.PASS;
        if (wrenchHand.isPresent() && req.msg().sneaking()) {
            return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
        }
        if (BLOCK_C25G_FOLDING_DOOR.equals(state.blockId()) && wrenchHand.isEmpty()
                && (req.msg().offhand() || req.msg().sneaking())) {
            return InteractOutcome.NoOp.PASS;
        }
        return updateDoor(req, space, pair, wrenchHand.isPresent());
    }

    private static InteractOutcome updateDoor(
            InteractRequest req, CarriageBlockSpace space, List<Cell> pair, boolean mirrorHinge) {
        boolean changed = mirrorHinge
                ? CarbodyPartSwitches.mirrorDoorHinge(space, pair.get(0))
                : CarbodyPartSwitches.toggleDoor(space, pair.get(0));
        return changed ? new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(), pair, null, true)
                : InteractOutcome.NoOp.PASS;
    }

    private InteractOutcome handleBodySwitch(
            InteractRequest req, CarriageBlockSpace space, Cell cell,
            BlockStateData state, Optional<Boolean> wrenchHand) {
        if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
        BlockId id = state.blockId();
        // The SS7D side cover uses a colored brush instead of a wrench.
        if (BLOCK_SS7D_CARPORT_SIDE.equals(id)) {
            Optional<Boolean> brush = toolHand(req, CarriageInteractionEngine::isColoredBrush);
            if (brush.isPresent() && space.setBlock(cell, toggle(state, "open"))) {
                return new InteractOutcome.BlockStateUpdated(req.msg().carriageId(), List.of(cell), null,
                        1.0f, 1.0f, true, null, !req.creative(), brush.get());
            }
        } else if (wrenchHand.isPresent()) {
            if (req.msg().sneaking()) return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            return updateCell(req, space, cell, wrenchSwitchState(state, req.msg().hitFace()));
        }

        if (req.msg().offhand()) return InteractOutcome.NoOp.PASS;
        if (BLOCK_C25G_LADDER.equals(id)) {
            if (req.msg().sneaking()) return InteractOutcome.NoOp.PASS;
            BlockStateData next = toggle(state, "open");
            String sound = next.booleanProperty("open", false) ? SOUND_IRON_TRAPDOOR_OPEN : SOUND_IRON_TRAPDOOR_CLOSE;
            return updateCell(req, space, cell, next, sound);
        }
        if (BLOCK_SS7D_FLOOR.equals(id)) return InteractOutcome.NoOp.PASS;
        if (BLOCK_C25G_FLOOR.equals(id)) {
            if (!isEmptyItem(req.mainHandItem()) || state.intProperty("equipment", 0) == 0) {
                return InteractOutcome.NoOp.PASS;
            }
            return updateCell(req, space, cell, cycleIndex(state, "equipment_rotation", 4));
        }
        return isBothHandsEmpty(req)
                ? updateCell(req, space, cell, flipHinge(state)) : InteractOutcome.NoOp.PASS;
    }

    private static BlockStateData wrenchSwitchState(BlockStateData state, Face hit) {
        BlockId id = state.blockId();
        if (BLOCK_C25G_LADDER.equals(id)) return flipHinge(state);
        if (BLOCK_SS7D_CARPORT_MID.equals(id)) {
            String appearance = state.propertyOrDefault("appearance", "plain");
            return state.withProperty("appearance", cycleValue(SS7D_CENTER_CARPORT_APPEARANCES, appearance));
        }
        if (BLOCK_C25G_CARPORT_MID.equals(id) || BLOCK_C25G_CARPORT_SIDE.equals(id)) {
            return toggle(state, "open");
        }
        if (BLOCK_C25G_FLOOR.equals(id) && hit != Face.UP && hit != Face.DOWN) {
            Face facing = horizontalFacingOrDefault(state, Face.NORTH);
            if (hit == facing) return toggle(state, "side_beam_left");
            if (hit == facing.opposite()) return toggle(state, "side_beam_right");
            return state;
        }
        return cycleIndex(state, "equipment", 5);
    }

    private static BlockStateData flipHinge(BlockStateData state) {
        return state.withProperty("hinge", "left".equals(state.propertyOrDefault("hinge", "left")) ? "right" : "left");
    }

    private static BlockStateData toggle(BlockStateData state, String key) {
        return state.withProperty(key, Boolean.toString(!state.booleanProperty(key, false)));
    }

    private static BlockStateData cycleIndex(BlockStateData state, String key, int count) {
        return state.withProperty(key, Integer.toString((state.intProperty(key, 0) + 1) % count));
    }

    private static InteractOutcome updateCell(
            InteractRequest req, CarriageBlockSpace space, Cell cell, BlockStateData next) {
        return updateCell(req, space, cell, next, null);
    }

    private static InteractOutcome updateCell(
            InteractRequest req, CarriageBlockSpace space, Cell cell, BlockStateData next, String sound) {
        return space.setBlock(cell, next)
                ? new InteractOutcome.BlockStateUpdated(req.msg().carriageId(), List.of(cell), sound, true)
                : InteractOutcome.NoOp.PASS;
    }

    // =========================================================================
    // CRH1A door, floor and multi-cell variant handlers
    // =========================================================================

    private InteractOutcome handleCrh1aDoorMember(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state) {
        Cell rootCell = resolveOwnerRoot(space, localCell, state);
        BlockStateData rootState = space.getBlock(rootCell);
        if (!BLOCK_CRH1A_PSG_DOOR.equals(rootState.blockId())) {
            return InteractOutcome.NoOp.PASS;
        }
        return handleSimpleDoubleDoor(req, space, rootCell);
    }

    private InteractOutcome handleCrh1aFloorSkirt(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state) {
        if (!isHarmonyWrench(activeHandItem(req))) {
            return InteractOutcome.NoOp.PASS;
        }
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (state.intProperty("part", 0) != 0) {
            return InteractOutcome.NoOp.PASS;
        }
        if (req.msg().sneaking()) {
            return new InteractOutcome.SwitchWrenchMode(req.msg().offhand());
        }
        Face facing = horizontalFacingOrDefault(state, Face.NORTH);
        Face hitFace = req.msg().hitFace();
        String key;
        if (hitFace == rotateCcw(facing)) {
            key = "bogey_skirt";
        } else if (hitFace == rotateCw(facing)) {
            key = "bogey_skirt_right";
        } else {
            return InteractOutcome.NoOp.PASS;
        }
        return updateCell(req, space, localCell, toggle(state, key));
    }

    private InteractOutcome handleVariantPartBlock(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            boolean wrenchOffhand) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (req.msg().sneaking()) {
            return new InteractOutcome.SwitchWrenchMode(wrenchOffhand);
        }
        Face facing = horizontalFacingOrDefault(state, Face.NORTH);
        boolean right = CarriagePartGeometry.isRightHinge(state);

        PartCellLayoutCatalog.PartLayout layout = PartCellLayoutCatalog.load(state.blockId().path());
        int clickedPart = state.intProperty("part", 0);
        if (clickedPart < 0 || clickedPart >= layout.partCount()) {
            return InteractOutcome.NoOp.PASS;
        }
        Cell clickedOffset = layout.offset(clickedPart, facing, right);
        Cell rootCell = new Cell(
                localCell.x() - clickedOffset.x(),
                localCell.y() - clickedOffset.y(),
                localCell.z() - clickedOffset.z());
        BlockStateData rootState = space.getBlock(rootCell);
        if (!matchesPart(rootState, state.blockId(), facing, right, 0)) {
            return InteractOutcome.NoOp.PASS;
        }
        String expectedAlt = rootState.properties().get("alternate");
        String curAlt = expectedAlt != null ? expectedAlt : "false";
        String nextAlt = cycleValue(CRH2A_ANTENNA_ALTERNATES, curAlt);

        // Verify ALL part cells exist and match rootState before mutating (verbatim CreatePartVariantInteraction)
        List<Cell> targetCells = new ArrayList<>(layout.partCount());
        List<BlockStateData> targetStates = new ArrayList<>(layout.partCount());
        for (int i = 0; i < layout.partCount(); i++) {
            Cell off = layout.offset(i, facing, right);
            Cell cell = new Cell(rootCell.x() + off.x(), rootCell.y() + off.y(), rootCell.z() + off.z());
            BlockStateData partState = space.getBlock(cell);
            if (!matchesPart(partState, rootState.blockId(), facing, right, i)
                    || !Objects.equals(partState.properties().get("alternate"), expectedAlt)) {
                return InteractOutcome.NoOp.PASS;
            }
            targetCells.add(cell);
            targetStates.add(partState.withProperty("alternate", nextAlt));
        }

        space.runBulkStructureEdit(() -> {
            for (int i = 0; i < targetCells.size(); i++) {
                space.setBlock(targetCells.get(i), targetStates.get(i));
            }
        });
        return new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(), targetCells, null, true);
    }

    // =========================================================================
    // FreePaint Roof Handler (CreateFreePaintRoofInteraction 1:1)
    // =========================================================================

    private InteractOutcome handleFreePaintRoof(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        if (wrenchHand.isEmpty()) {
            return InteractOutcome.NoOp.PASS;
        }
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (req.msg().sneaking()) {
            return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
        }
        boolean nextOpen = !state.booleanProperty("open", false);
        space.setBlock(localCell, state.withProperty("open", Boolean.toString(nextOpen)));
        return new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(),
                List.of(localCell),
                nextOpen ? SOUND_IRON_TRAPDOOR_OPEN : SOUND_IRON_TRAPDOOR_CLOSE,
                0.7f,
                nextOpen ? 1.15f : 0.92f,
                true,
                null);
    }

    // =========================================================================
    // Seating Handlers (Allowed even when !mayBuild!)
    // =========================================================================

    private InteractOutcome handleSeat(InteractRequest req, Cell cell, BlockStateData state, BlockId activeItem) {
        if (req.msg().sneaking() || FreePlaceOccupancyPolicy.isCarriagePriorityToolId(activeItem)) {
            return InteractOutcome.NoOp.PASS;
        }
        int slot = 0;
        if (SeatDismountSolver.BLOCK_SEAT_YZ.equals(state.blockId())
                || SeatDismountSolver.BLOCK_SEAT_YZ_22.equals(state.blockId())) {
            Face facing = horizontalFacingOrDefault(state, Face.NORTH);
            int preferred = req.requestedYzQuadrant();
            if (preferred < 0 || preferred >= 4) {
                preferred = SeatLayout.getPositionForHit(facing, cell, req.msg().localHitPoint());
            }
            boolean[] occupied = req.yzSeatOccupied();
            slot = occupied == null || occupied.length < 4 ? preferred
                    : SeatLayout.getNearestAvailablePosition(facing, preferred, occupied);
            if (slot < 0) return InteractOutcome.NoOp.rejected("seat_full");
        }
        var mount = SeatDismountSolver.resolveMountForSlot(null, cell, state, slot);
        if (mount == null) return InteractOutcome.NoOp.PASS;
        return new InteractOutcome.MountSeat(req.msg().carriageId(), cell, mount.localEntityFeet(), mount.slotIndex(),
                mount.eyeHeightOffset(), true, false);
    }

    private InteractOutcome handleFreePlaceSeat(
            InteractRequest req, UUID carriageId, Cell localCell, BlockStateData state) {
        FreePlaceOccupancyPolicy.InteractionAction action =
                FreePlaceOccupancyPolicy.classifyCarriageInteraction(activeHandItem(req), req.msg().sneaking());
        if (action == FreePlaceOccupancyPolicy.InteractionAction.PASS_TO_CARRIAGE_TOOL) {
            return null; // Do not swallow click; allow downstream carriage tools to evaluate
        }
        if (action != FreePlaceOccupancyPolicy.InteractionAction.TRY_SIT) {
            return InteractOutcome.NoOp.PASS;
        }
        List<Vec> positions = FreePlaceConfig.seatPositions(state, localCell);
        if (positions.isEmpty()) {
            return InteractOutcome.NoOp.PASS;
        }
        List<FreePlaceOccupancyPolicy.SeatSlotState> slots;
        if (!req.freePlaceSeatSlots().isEmpty()) {
            slots = req.freePlaceSeatSlots();
        } else {
            List<FreePlaceOccupancyPolicy.SeatSlotState> generated = new ArrayList<>(positions.size());
            for (int i = 0; i < positions.size(); i++) {
                generated.add(FreePlaceOccupancyPolicy.SeatSlotState.empty(i, positions.get(i)));
            }
            slots = generated;
        }
        FreePlaceOccupancyPolicy.SeatDecision decision =
                FreePlaceOccupancyPolicy.decideSeat(slots, req.msg().localHitPoint(), req.playerId());
        if (decision instanceof FreePlaceOccupancyPolicy.SeatDecision.DismountOwn dismount) {
            return new InteractOutcome.DismountSeat(carriageId, localCell, dismount.slotIndex());
        }
        if (decision instanceof FreePlaceOccupancyPolicy.SeatDecision.SitInSlot sit) {
            int idx = sit.slotIndex();
            Vec seatPos = (idx >= 0 && idx < positions.size())
                    ? positions.get(idx)
                    : slots.get(Math.min(idx, slots.size() - 1)).position();
            return new InteractOutcome.MountSeat(
                    carriageId, localCell, seatPos, idx, SEAT_EYE_HEIGHT, true, sit.evictNonPlayer());
        }
        return InteractOutcome.NoOp.rejected("seat_full");
    }

    // =========================================================================
    // Standard Carbody Switches (Doors, Windows, End-Faces, Ladders, Pantograph)
    // =========================================================================

    private InteractOutcome handleStandardCarbodySwitches(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            BlockId activeItem) {
        BlockId blockId = state.blockId();
        String path = blockId.path();

        // Special 25Z level window (ColoredBrush toggles type 0<->1, empty hand toggles mirror)
        if (BLOCK_WINDOW_25Z_LEVEL.equals(blockId)) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            if (isColoredBrush(activeItem)) {
                int nextType = state.intProperty("type", 0) == 0 ? 1 : 0;
                return updateCell(req, space, localCell, state.withProperty("type", Integer.toString(nextType)));
            }
            if (!req.msg().offhand() && isEmptyItem(req.mainHandItem()) && !req.msg().sneaking()
                    && (state.properties().containsKey("open") || state.properties().containsKey("mirror"))) {
                // Today's 25Z calls the constant MIRROR but serializes it as "open".
                String key = state.properties().containsKey("open") ? "open" : "mirror";
                BlockStateData next = toggle(state, key);
                String sound = next.booleanProperty(key, false) ? SOUND_WOODEN_DOOR_OPEN : SOUND_WOODEN_DOOR_CLOSE;
                return updateCell(req, space, localCell, next, sound);
            }
            return InteractOutcome.NoOp.PASS;
        }

        // Special 25Z mid multi-type panel (ColoredBrush cycles type if present)
        if (BLOCK_PANEL_25Z_MID.equals(blockId) && isColoredBrush(activeItem)
                && state.properties().containsKey("type")) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            return updateCell(req, space, localCell, cycleIndex(state, "type", 3));
        }

        if (req.msg().offhand() || req.msg().sneaking()) {
            return InteractOutcome.NoOp.PASS;
        }

        if (BLOCK_PANTOGRAPH.equals(blockId)) {
            if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
            return CarbodyPartSwitches.togglePantograph(space, localCell)
                    ? new InteractOutcome.BlockStateUpdated(req.msg().carriageId(), List.of(localCell), null, true)
                    : InteractOutcome.NoOp.PASS;
        }
        if (!state.properties().containsKey("open")) return InteractOutcome.NoOp.PASS;
        if (BLOCK_ISOLATION_DOOR_25BG.equals(blockId)) {
            if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
            return CarbodyPartSwitches.toggleDoor(space, localCell)
                    ? new InteractOutcome.BlockStateUpdated(req.msg().carriageId(), List.of(localCell), null, true)
                    : InteractOutcome.NoOp.PASS;
        }
        String half = state.properties().get("half");
        if ("lower".equals(half) || "upper".equals(half)) return handleSimpleDoubleDoor(req, space, localCell);

        boolean endFace = path.startsWith("end_face_");
        boolean wooden = path.contains("window") || path.contains("fence_gate");
        boolean trapdoor = path.startsWith("ladder_") || path.contains("trapdoor") && !path.contains("iron_trapdoor");
        if (!endFace && !wooden && !trapdoor) return InteractOutcome.NoOp.PASS;
        if (!req.mayBuild()) return InteractOutcome.NoOp.rejected("no_build_permission");
        if (!CarbodyPartSwitches.toggleWindow(space, localCell)) return InteractOutcome.NoOp.PASS;
        boolean open = !state.booleanProperty("open", false);
        String sound = null;
        if (!endFace) {
            sound = wooden ? (open ? SOUND_WOODEN_DOOR_OPEN : SOUND_WOODEN_DOOR_CLOSE)
                    : (open ? SOUND_IRON_TRAPDOOR_OPEN : SOUND_IRON_TRAPDOOR_CLOSE);
        }
        return new InteractOutcome.BlockStateUpdated(req.msg().carriageId(), List.of(localCell), sound, true);
    }

    private InteractOutcome handleSimpleDoubleDoor(
            InteractRequest req, CarriageBlockSpace space, Cell localCell) {
        if (req.msg().offhand() || req.msg().sneaking()) {
            return InteractOutcome.NoOp.PASS;
        }
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        List<Cell> pair = CarbodyPartSwitches.matchingDoorCells(space, localCell, false);
        return pair.isEmpty() ? InteractOutcome.NoOp.PASS : updateDoor(req, space, pair, false);
    }

    // =========================================================================
    // Coupler readiness, appearance and clearance
    // =========================================================================

    public static boolean isCouplerReady(CarriageBlockSpace space, CouplingEndpoint endpoint, long serverGameTick) {
        Point3 center = endpoint.blockCenter();
        Cell cell = new Cell((int) Math.floor(center.x()), (int) Math.floor(center.y()), (int) Math.floor(center.z()));
        return isCouplerReady(space, cell, serverGameTick);
    }

    static boolean isCouplerReady(CarriageBlockSpace space, Cell cell, long serverGameTick) {
        BlockStateData state = space.getBlock(cell);
        if (!BLOCK_CRH1A_HEAD.equals(state.blockId())) {
            return true;
        }
        boolean open = state.booleanProperty("open", false);
        HeadCellData.Crh1Head crh1 = state.payloadAs(HeadCellData.Crh1Head.class)
                .orElse(HeadCellData.Crh1Head.DEFAULT);
        return crh1.ready(open, serverGameTick);
    }

    private void updateEndpointVariantVisual(
            UUID trainId, UUID carriageId, CarriageDefinition def, Cell localCell, String nextVariant) {
        CouplingEndpoint ep = CouplerInteractions.findEndpoint(def, localCell);
        if (ep == null || ep.visual() == null) return;
        CouplingEndpoint.Visual oldVis = ep.visual();
        CouplingEndpoint.RenderState fixed = updateVariantProp(oldVis.fixed(), nextVariant);
        CouplingEndpoint.RenderState shifted = updateVariantProp(oldVis.shiftedFixed(), nextVariant);
        if (Objects.equals(fixed, oldVis.fixed()) && Objects.equals(shifted, oldVis.shiftedFixed())) {
            return;
        }
        CouplingEndpoint.Visual updatedVis = new CouplingEndpoint.Visual(
                oldVis.facing(), fixed, shifted, oldVis.moving(), oldVis.origin(), oldVis.movingOffset());
        consists.updateCarriageDefinition(carriageId, def.withCouplingVisual(ep.id(), updatedVis));
        if (simulationWorld != null) {
            simulationWorld.runtimeState(trainId).ifPresent(st -> st.runtime().updateCouplerVisual(ep.id(), updatedVis));
        }
    }

    private static CouplingEndpoint.RenderState updateVariantProp(
            CouplingEndpoint.RenderState rs, String nextVariant) {
        if (rs == null) return null;
        Map<String, String> nextProps = new LinkedHashMap<>(rs.properties());
        nextProps.put("variant", nextVariant);
        return new CouplingEndpoint.RenderState(rs.block(), nextProps);
    }

    /** Shared by hand coupling and backend-operated track couplers. */
    public static TextSpec couplingObstruction(Pose firstPose, CouplingEndpoint firstEp, Pose secondPose,
            CouplingEndpoint ep, String dimension, BlockObstructionChecker obstruction) {
        return couplingObstruction(firstPose, firstEp, secondPose, ep, dimension, obstruction, false);
    }

    static TextSpec couplingObstruction(Pose firstPose, CouplingEndpoint firstEp, Pose secondPose,
            CouplingEndpoint ep, String dimension, BlockObstructionChecker obstruction, boolean canApproach) {
        Vec worldFirst = worldCompletePoint(firstPose, firstEp);
        Vec worldSecond = worldCompletePoint(secondPose, ep);
        Vec separation = worldSecond.subtract(worldFirst);
        double distSq = separation.lengthSquared();
        if (!Double.isFinite(distSq) || distSq > MAX_COUPLING_DISTANCE_M * MAX_COUPLING_DISTANCE_M) {
            return TextSpec.literal("两车钩相距超过8格");
        }

        Vec firstDir = worldFacingDir(firstPose, firstEp.facing());
        Vec secondDir = worldFacingDir(secondPose, ep.facing());
        boolean facingEachOther;
        if (!firstEp.kind().isRigid() || !ep.kind().isRigid()) {
            if (!CouplingRules.canCouple(firstEp, ep)) return TextSpec.literal("铰接座只能与铰接盘挂接");
            // Live trains check the rail path to the shared pin before starting the approach.
            if (!canApproach && !ArticulatedCouplers.aligned(separation.x(), separation.y(), separation.z())) {
                return TextSpec.literal("请将铰接盘与铰接座同高安装并对准中心");
            }
            facingEachOther = true;
        } else if (distSq <= OVERLAP_DIST_SQ) {
            facingEachOther = firstDir.dot(secondDir) <= -FACING_DOT_TOLERANCE;
        } else if (separation.dot(firstDir) >= -1e-5) {
            facingEachOther = true;
        } else if (firstDir.dot(secondDir) <= -0.5) {
            // Opposing couplers pressed nose-to-nose can slightly overlap past their contact planes
            // while their pivot pins remain properly ordered in front of each other.
            Vec pivotSep = worldPivotPoint(secondPose, ep).subtract(worldPivotPoint(firstPose, firstEp));
            double maxOverlap = Math.max(1.5, firstEp.maxExtension() + ep.maxExtension() + 0.5);
            facingEachOther = distSq <= maxOverlap * maxOverlap
                    && pivotSep.dot(firstDir) > 1e-4
                    && pivotSep.dot(secondDir) < -1e-4;
        } else {
            facingEachOther = false;
        }
        if (!facingEachOther) {
            return TextSpec.literal("目标不在车钩前方");
        }

        if (obstruction != null
                && obstruction.isObstructed(dimension, worldFirst, worldSecond)) {
            return TextSpec.literal("两车钩之间有方块阻挡");
        }

        return null;
    }

    private static Vec worldCompletePoint(Pose pose, CouplingEndpoint ep) {
        Point3 local = ep.localComplete();
        return pose.transform(new Vec(local.x(), local.y(), local.z()));
    }

    private static Vec worldPivotPoint(Pose pose, CouplingEndpoint ep) {
        Point3 local = ep.localPivot();
        return pose.transform(new Vec(local.x(), local.y(), local.z()));
    }

    private static Vec worldFacingDir(Pose pose, CouplingFacing facing) {
        Vec local = switch (facing) {
            case NORTH -> new Vec(0.0, 0.0, -1.0);
            case SOUTH -> new Vec(0.0, 0.0, 1.0);
            case EAST -> new Vec(1.0, 0.0, 0.0);
            case WEST -> new Vec(-1.0, 0.0, 0.0);
        };
        return pose.rotation().rotate(local);
    }

    // =========================================================================
    // Shared Structural, Geometry & Tool Utility Helpers
    // =========================================================================

    private static boolean matchesPart(BlockStateData state, BlockId id, Face facing, boolean right, int part) {
        return !state.isAir() && id.equals(state.blockId())
                && horizontalFacingOrDefault(state, null) == facing
                && CarriagePartGeometry.isRightHinge(state) == right
                && state.intProperty("part", -1) == part;
    }

    private static Cell resolveOwnerRoot(CarriageBlockSpace space, Cell pos, BlockStateData state) {
        Cell owner = CarriagePartGeometry.memberOwner(pos, state);
        if (owner != null) return space.getBlock(owner).isAir() ? pos : owner;
        int part = state.intProperty("part", 0);
        if (part <= 0) return pos;
        var layout = PartCellLayoutCatalog.load(state.blockId().path());
        if (part >= layout.partCount()) return pos;
        Face facing = horizontalFacingOrDefault(state, Face.NORTH);
        boolean right = CarriagePartGeometry.isRightHinge(state);
        Cell offset = layout.offset(part, facing, right);
        Cell root = new Cell(pos.x() - offset.x(), pos.y() - offset.y(), pos.z() - offset.z());
        return matchesPart(space.getBlock(root), state.blockId(), facing, right, 0) ? root : pos;
    }

    private static Vec inverseTransformPoint(Pose pose, Vec worldPoint) {
        Quat q = pose.rotation();
        Quat inv = new Quat(-q.x(), -q.y(), -q.z(), q.w());
        return inv.rotate(worldPoint.subtract(pose.position()));
    }

    static BlockId activeHandItem(InteractRequest req) {
        return req.msg().offhand() ? req.offHandItem() : req.mainHandItem();
    }

    private static BlockId otherHandItem(InteractRequest req) {
        return req.msg().offhand() ? req.mainHandItem() : req.offHandItem();
    }

    static boolean isEmptyItem(BlockId id) {
        return id == null || id.isAir();
    }

    private static boolean isBothHandsEmpty(InteractRequest req) {
        return isEmptyItem(req.mainHandItem()) && isEmptyItem(req.offHandItem());
    }

    static boolean isHarmonyWrench(BlockId id) {
        return PanelConversionCatalog.ITEM_HARMONY_WRENCH.equals(id)
                || PanelConversionCatalog.ITEM_FLOOR_SWITCHER_LEGACY.equals(id);
    }

    private static boolean isWhiteBrush(BlockId id) {
        return PanelConversionCatalog.ITEM_BRUSH.equals(id);
    }

    private static boolean isColoredBrush(BlockId id) {
        return PanelConversionCatalog.ITEM_COLORED_BRUSH.equals(id);
    }

    /** Only an empty main hand can delegate its click to a tool in the off hand. */
    private static Optional<Boolean> toolHand(InteractRequest req, Predicate<BlockId> tool) {
        if (tool.test(activeHandItem(req))) return Optional.of(req.msg().offhand());
        if (!req.msg().offhand() && isEmptyItem(req.mainHandItem()) && tool.test(req.offHandItem())) {
            return Optional.of(true);
        }
        return Optional.empty();
    }

    private static Face horizontalFacingOrDefault(BlockStateData state, Face fallback) {
        Face parsed = BlockStateData.parseHorizontalFace(state.properties().get("facing"));
        return parsed != null ? parsed : fallback;
    }

    private static Face rotateCw(Face f) {
        return switch (f) {
            case NORTH -> Face.EAST;
            case EAST -> Face.SOUTH;
            case SOUTH -> Face.WEST;
            case WEST -> Face.NORTH;
            default -> f;
        };
    }

    private static Face rotateCcw(Face f) {
        return switch (f) {
            case NORTH -> Face.WEST;
            case WEST -> Face.SOUTH;
            case SOUTH -> Face.EAST;
            case EAST -> Face.NORTH;
            default -> f;
        };
    }

    private static String cycleValue(List<String> values, String current) {
        int idx = values.indexOf(current);
        return values.get(idx < 0 ? 0 : (idx + 1) % values.size());
    }

    private static double distanceToCell(Pose worldPose, Cell cell, Vec worldEye) {
        Vec localEye = inverseTransformPoint(worldPose, worldEye);
        if (!isFiniteVec(localEye)) {
            return Double.POSITIVE_INFINITY;
        }
        Vec closest = new Vec(
                Math.max(cell.x(), Math.min(cell.x() + 1.0, localEye.x())),
                Math.max(cell.y(), Math.min(cell.y() + 1.0, localEye.y())),
                Math.max(cell.z(), Math.min(cell.z() + 1.0, localEye.z())));
        return ConsistPickTarget.distanceToLocalHit(worldPose, closest, worldEye);
    }

    private static double stickerReachDistance(CarriageBlockSpace space, AttachmentData att, Vec playerEyeWorld) {
        Cell anchor = space.attachmentCells().get(att.attachmentId());
        if (anchor == null) {
            anchor = att.anchorCell().orElse(null);
        }
        double minReach = Double.POSITIVE_INFINITY;
        if (anchor != null) {
            minReach = Math.min(minReach, distanceToCell(space.worldPose(), anchor, playerEyeWorld));
        }
        if (att.payload() instanceof StickerAttachmentPayload sticker) {
            minReach = Math.min(minReach, distanceToCell(space.worldPose(), sticker.anchorCell(), playerEyeWorld));
            for (Cell affected : sticker.footprint()) {
                minReach = Math.min(minReach, distanceToCell(space.worldPose(), affected, playerEyeWorld));
            }
        }
        return minReach;
    }

    private static Optional<AttachmentData> findDecalAtClick(
            CarriageBlockSpace space, Cell localCell, Face hitFace) {
        for (AttachmentData att : space.attachmentsAt(localCell)) {
            if (isMatchingDecal(att, hitFace)) {
                return Optional.of(att);
            }
        }
        for (AttachmentData att : space.allAttachments()) {
            if (!isMatchingDecal(att, hitFace)) {
                continue;
            }
            StickerAttachmentPayload sticker = att.payloadAs(StickerAttachmentPayload.class).orElse(null);
            if (sticker != null && (localCell.equals(sticker.anchorCell())
                    || sticker.footprint().contains(localCell))) {
                return Optional.of(att);
            }
        }
        return Optional.empty();
    }

    private static boolean isMatchingDecal(AttachmentData att, Face hitFace) {
        if (att == null || (!AttachmentData.KIND_STICKER.equals(att.kind())
                && !(att.payload() instanceof StickerAttachmentPayload))) {
            return false;
        }
        StickerAttachmentPayload sticker = att.payloadAs(StickerAttachmentPayload.class).orElse(null);
        return sticker != null
                && sticker.fragment() == null && sticker.kind() == StickerAttachmentPayload.Kind.DECAL
                && sticker.faceDir() == hitFace;
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }


}
